package com.interdesk.android.viewer.ui.remote

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.interdesk.android.viewer.media.RemoteCursorVisual
import com.interdesk.android.viewer.transport.NormalizedPoint
import com.interdesk.android.viewer.transport.VirtualMouseButtonLayout
import com.interdesk.protocol.RemoteStandardCursorType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class CursorRippleKind { LEFT, RIGHT, MIDDLE }

data class CursorClickRipple(
    val id: Long,
    val kind: CursorRippleKind,
    val positionPx: Offset
)

/**
 * 0ms single-pointer local cursor overlay rendered directly at screen coordinates:
 * - Custom bitmap cursors (`cmd = 110 / 112`) scale accurately by `effectiveLogicalDim * videoDisplayScale`
 *   (compatible with macOS Retina 2x bitmaps & Windows DPI scaling, clamped 9.5–16.5dp on phones).
 * - Standard vector cursors scale by `0.58 * videoDisplayScale` (6.2–13.5dp base on phones) with
 *   bright white outer halo on `I_BEAM` / `CROSS` so they never disappear in dark terminals/IDEs.
 * - Includes animated click ripples (Left=Blue, Right=Orange, Middle=Purple) and a pulsing drag ring.
 */
@Composable
fun RemoteCursorOverlay(
    visual: RemoteCursorVisual,
    screenPositionPx: Offset,
    videoDisplayScale: Float,
    cursorScale: Float,
    isDragging: Boolean,
    clickRipple: CursorClickRipple?,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val isTablet = config.smallestScreenWidthDp >= 600
    val userScale = cursorScale.coerceIn(0.5f, 1.6f)
    val safeVideoScale = videoDisplayScale.coerceIn(0.15f, 4.0f)

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Click Ripple Feedback (240ms, 3dp -> 11dp expanding fade)
        if (clickRipple != null) {
            val rippleProgress = remember(clickRipple.id) { Animatable(0f) }
            LaunchedEffect(clickRipple.id) {
                rippleProgress.snapTo(0f)
                rippleProgress.animateTo(1f, tween(durationMillis = 240))
            }
            val p = rippleProgress.value
            if (p < 0.99f) {
                val rippleColor = when (clickRipple.kind) {
                    CursorRippleKind.LEFT -> Color(0xFF388AFF)
                    CursorRippleKind.RIGHT -> Color(0xFFFF9500)
                    CursorRippleKind.MIDDLE -> Color(0xFFA855F7)
                }
                val radiusPx = with(density) { (3f + 8f * p).dp.toPx() }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = rippleColor.copy(alpha = (1f - p) * 0.85f),
                        radius = radiusPx,
                        center = clickRipple.positionPx,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = rippleColor.copy(alpha = (1f - p) * 0.20f),
                        radius = radiusPx * 0.72f,
                        center = clickRipple.positionPx
                    )
                }
            }
        }

        // 2. Dragging Pulse Ring around Hotspot (550ms reverse 0.88 <-> 1.24)
        if (isDragging && visual.isVisible) {
            val infiniteTransition = rememberInfiniteTransition(label = "dragPulse")
            val pulseScale by infiniteTransition.animateFloat(
                initialValue = 0.88f,
                targetValue = 1.24f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 550),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dragPulseScale"
            )
            val baseRadiusPx = with(density) { 6.dp.toPx() }
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = Color(0xFF388AFF).copy(alpha = 0.80f),
                    radius = baseRadiusPx * pulseScale,
                    center = screenPositionPx,
                    style = Stroke(width = 1.8.dp.toPx())
                )
                drawCircle(
                    color = Color(0xFF388AFF).copy(alpha = 0.16f),
                    radius = baseRadiusPx * pulseScale,
                    center = screenPositionPx
                )
            }
        }

        if (!visual.isVisible) return@Box

        // 3. Cursor Bitmap or Crisp Vector Glyph
        val customBmp = visual.customBitmap
        if (customBmp != null) {
            val effectiveLogicalDim = maxOf(visual.effectiveLogicalWidth, visual.effectiveLogicalHeight).coerceAtLeast(1)
            val baseDesiredDp = (effectiveLogicalDim * safeVideoScale) / density.density
            val baseClampedDp = baseDesiredDp.coerceIn(
                if (isTablet) 14f else 9.5f,
                if (isTablet) 24f else 16.5f
            )
            val clampedMaxDp = (baseClampedDp * userScale).coerceIn(6f, if (isTablet) 38f else 26f)
            val clampedMaxPx = clampedMaxDp * density.density
            val maxPixDim = maxOf(visual.pixelWidth, visual.pixelHeight).coerceAtLeast(1).toFloat()
            val renderScale = clampedMaxPx / maxPixDim
            val drawWPx = visual.pixelWidth * renderScale
            val drawHPx = visual.pixelHeight * renderScale
            val drawWDp = (drawWPx / density.density).dp
            val drawHDp = (drawHPx / density.density).dp
            val hotXPx = visual.hotspotX * renderScale
            val hotYPx = visual.hotspotY * renderScale

            Image(
                bitmap = customBmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (screenPositionPx.x - hotXPx).roundToInt(),
                            (screenPositionPx.y - hotYPx).roundToInt()
                        )
                    }
                    .size(width = drawWDp, height = drawHDp)
            )
        } else {
            val baseHeightDp = ((maxOf(visual.effectiveLogicalHeight, 32) * safeVideoScale * 0.58f) / density.density)
                .coerceIn(if (isTablet) 10.5f else 6.2f, if (isTablet) 20f else 13.5f)
            val sizeDp = (baseHeightDp * userScale).coerceIn(4.5f, if (isTablet) 32f else 22f).dp
            val sizePx = with(density) { sizeDp.toPx() }
            val (hotXRatio, hotYRatio) = when (visual.standardType) {
                RemoteStandardCursorType.I_BEAM,
                RemoteStandardCursorType.CROSS,
                RemoteStandardCursorType.SIZE_WE,
                RemoteStandardCursorType.SIZE_NS,
                RemoteStandardCursorType.SIZE_NWSE,
                RemoteStandardCursorType.SIZE_NESW,
                RemoteStandardCursorType.SIZE_ALL,
                RemoteStandardCursorType.WAIT,
                RemoteStandardCursorType.NO -> 0.5f to 0.5f
                RemoteStandardCursorType.HAND -> 0.35f to 0.08f
                else -> 0.08f to 0.06f
            }
            val arrowFill = if (isDragging) Color(0xFFB8DEFF) else Color.White

            Canvas(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (screenPositionPx.x - sizePx * hotXRatio).roundToInt(),
                            (screenPositionPx.y - sizePx * hotYRatio).roundToInt()
                        )
                    }
                    .size(sizeDp)
            ) {
                val w = size.width
                val h = size.height
                val haloStroke = (w * 0.14f).coerceIn(2.2f, 4.8f)
                val coreStroke = (w * 0.075f).coerceIn(1.2f, 2.4f)

                when (visual.standardType) {
                    RemoteStandardCursorType.I_BEAM -> {
                        val cx = w * 0.5f
                        // Bold white outer glow so I-beam stays clearly visible in dark editors/terminals
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(cx, h * 0.08f), Offset(cx, h * 0.92f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(w * 0.26f, h * 0.08f), Offset(w * 0.74f, h * 0.08f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(w * 0.26f, h * 0.92f), Offset(w * 0.74f, h * 0.92f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(cx, h * 0.10f), Offset(cx, h * 0.90f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(w * 0.30f, h * 0.10f), Offset(w * 0.70f, h * 0.10f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(w * 0.30f, h * 0.90f), Offset(w * 0.70f, h * 0.90f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                    }

                    RemoteStandardCursorType.CROSS, RemoteStandardCursorType.SIZE_ALL -> {
                        val cx = w * 0.5f
                        val cy = h * 0.5f
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(cx, h * 0.08f), Offset(cx, h * 0.92f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(w * 0.08f, cy), Offset(w * 0.92f, cy), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(cx, h * 0.11f), Offset(cx, h * 0.89f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(w * 0.11f, cy), Offset(w * 0.89f, cy), strokeWidth = coreStroke, cap = StrokeCap.Round)
                    }

                    RemoteStandardCursorType.SIZE_WE -> {
                        val cy = h * 0.5f
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(w * 0.08f, cy), Offset(w * 0.92f, cy), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(w * 0.10f, cy), Offset(w * 0.90f, cy), strokeWidth = coreStroke, cap = StrokeCap.Round)
                    }

                    RemoteStandardCursorType.SIZE_NS -> {
                        val cx = w * 0.5f
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(cx, h * 0.08f), Offset(cx, h * 0.92f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(cx, h * 0.10f), Offset(cx, h * 0.90f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                    }

                    RemoteStandardCursorType.SIZE_NWSE -> {
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(w * 0.14f, h * 0.14f), Offset(w * 0.86f, h * 0.86f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(w * 0.16f, h * 0.16f), Offset(w * 0.84f, h * 0.84f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                    }

                    RemoteStandardCursorType.SIZE_NESW -> {
                        drawLine(Color.White.copy(alpha = 0.92f), Offset(w * 0.86f, h * 0.14f), Offset(w * 0.14f, h * 0.86f), strokeWidth = haloStroke, cap = StrokeCap.Round)
                        drawLine(Color.Black, Offset(w * 0.84f, h * 0.16f), Offset(w * 0.16f, h * 0.84f), strokeWidth = coreStroke, cap = StrokeCap.Round)
                    }

                    RemoteStandardCursorType.HAND -> {
                        val path = Path().apply {
                            moveTo(w * 0.35f, h * 0.08f)
                            lineTo(w * 0.48f, h * 0.08f)
                            lineTo(w * 0.48f, h * 0.42f)
                            lineTo(w * 0.78f, h * 0.48f)
                            lineTo(w * 0.74f, h * 0.88f)
                            lineTo(w * 0.30f, h * 0.88f)
                            lineTo(w * 0.16f, h * 0.56f)
                            lineTo(w * 0.35f, h * 0.52f)
                            close()
                        }
                        drawPath(path, arrowFill)
                        drawPath(path, Color.Black, style = Stroke(width = coreStroke.coerceAtLeast(1.4f), join = StrokeJoin.Round))
                    }

                    else -> {
                        val arrow = Path().apply {
                            moveTo(w * 0.08f, h * 0.06f)
                            lineTo(w * 0.08f, h * 0.84f)
                            lineTo(w * 0.30f, h * 0.64f)
                            lineTo(w * 0.48f, h * 0.94f)
                            lineTo(w * 0.60f, h * 0.88f)
                            lineTo(w * 0.42f, h * 0.58f)
                            lineTo(w * 0.72f, h * 0.58f)
                            close()
                        }
                        drawPath(arrow, arrowFill)
                        drawPath(
                            arrow,
                            Color.Black,
                            style = Stroke(width = coreStroke.coerceAtLeast(1.4f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Floating draggable mouse assist controls (Left / Right / Middle + vertical scroll thumb slider).
 * Visible in BOTH Trackpad and Direct Touch modes; each button uses a single unified `awaitEachGesture`
 * state machine so long-press repositioning NEVER fires stray remote clicks!
 */
private enum class MouseButtonHighlight { LEFT, RIGHT, MIDDLE }

@Composable
fun FloatingMouseAssistOverlay(
    layout: VirtualMouseButtonLayout,
    hapticEnabled: Boolean,
    naturalScroll: Boolean,
    scrollSensitivity: Float,
    bottomChromeInsetPx: Float,
    topSafeInsetPx: Float,
    onLayoutChanged: (VirtualMouseButtonLayout) -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
    onMiddleClick: () -> Unit,
    onScrollDelta: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val currentLayout by rememberUpdatedState(layout)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val maxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val usableH = (maxH - bottomChromeInsetPx).coerceAtLeast(120f)
        val isLandscape = maxW > maxH
        val mainBtnSize = if (isLandscape) 48.dp else 54.dp
        val midBtnSize = if (isLandscape) 44.dp else 48.dp

        DraggableMouseButton(
            highlight = MouseButtonHighlight.LEFT,
            diameter = mainBtnSize,
            normalizedPos = layout.leftButton,
            containerWidthPx = maxW,
            usableHeightPx = usableH,
            topSafeInsetPx = topSafeInsetPx,
            hapticEnabled = hapticEnabled,
            onPositionSaved = { pos -> onLayoutChanged(currentLayout.copy(leftButton = pos)) },
            onClick = onLeftClick
        )

        DraggableMouseButton(
            highlight = MouseButtonHighlight.RIGHT,
            diameter = mainBtnSize,
            normalizedPos = layout.rightButton,
            containerWidthPx = maxW,
            usableHeightPx = usableH,
            topSafeInsetPx = topSafeInsetPx,
            hapticEnabled = hapticEnabled,
            onPositionSaved = { pos -> onLayoutChanged(currentLayout.copy(rightButton = pos)) },
            onClick = onRightClick
        )

        DraggableMouseButton(
            highlight = MouseButtonHighlight.MIDDLE,
            diameter = midBtnSize,
            normalizedPos = layout.middleButton,
            containerWidthPx = maxW,
            usableHeightPx = usableH,
            topSafeInsetPx = topSafeInsetPx,
            hapticEnabled = hapticEnabled,
            onPositionSaved = { pos -> onLayoutChanged(currentLayout.copy(middleButton = pos)) },
            onClick = onMiddleClick
        )

        DraggableScrollSlider(
            normalizedPos = layout.scrollSlider,
            containerWidthPx = maxW,
            usableHeightPx = usableH,
            topSafeInsetPx = topSafeInsetPx,
            hapticEnabled = hapticEnabled,
            naturalScroll = naturalScroll,
            scrollSensitivity = scrollSensitivity,
            onPositionSaved = { pos -> onLayoutChanged(currentLayout.copy(scrollSlider = pos)) },
            onScrollDelta = onScrollDelta
        )
    }
}

@Composable
private fun DraggableMouseButton(
    highlight: MouseButtonHighlight,
    diameter: Dp,
    normalizedPos: NormalizedPoint,
    containerWidthPx: Float,
    usableHeightPx: Float,
    topSafeInsetPx: Float,
    hapticEnabled: Boolean,
    onPositionSaved: (NormalizedPoint) -> Unit,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestOnClick by rememberUpdatedState(onClick)
    val latestOnSaved by rememberUpdatedState(onPositionSaved)
    val latestHapticEnabled by rememberUpdatedState(hapticEnabled)

    val btnSizePx = with(density) { diameter.toPx() }
    val sideMarginPx = with(density) { 8.dp.toPx() }
    val bottomMarginPx = with(density) { 12.dp.toPx() }
    val topMarginPx = topSafeInsetPx + with(density) { 44.dp.toPx() }
    val cancelHoldDistPx = with(density) { 10.dp.toPx() }
    val maxClickDistPx = with(density) { 14.dp.toPx() }

    val minX = sideMarginPx
    val maxX = (containerWidthPx - btnSizePx - sideMarginPx).coerceAtLeast(minX)
    val minY = topMarginPx
    val maxY = (usableHeightPx - btnSizePx - bottomMarginPx).coerceAtLeast(minY)

    var xPx by remember(normalizedPos, containerWidthPx, usableHeightPx) {
        mutableFloatStateOf((normalizedPos.x * containerWidthPx - btnSizePx / 2f).coerceIn(minX, maxX))
    }
    var yPx by remember(normalizedPos, containerWidthPx, usableHeightPx) {
        mutableFloatStateOf((normalizedPos.y * usableHeightPx - btnSizePx / 2f).coerceIn(minY, maxY))
    }
    var isRepositioning by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            isPressed = false
            isRepositioning = false
        }
    }

    val scale by animateFloatAsState(
        targetValue = when {
            isRepositioning -> 1.12f
            isPressed -> 0.93f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.76f, stiffness = 420f),
        label = "mouseBtnScale"
    )

    Box(
        modifier = Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .size(diameter)
            .systemGestureExclusion()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (isRepositioning) 10.dp else 4.dp,
                shape = CircleShape,
                ambientColor = if (isRepositioning) Color(0xFF3B82F6).copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.45f),
                spotColor = if (isRepositioning) Color(0xFF3B82F6).copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.45f)
            )
            .clip(CircleShape)
            .background(
                when {
                    isRepositioning -> Color(0xFF424247).copy(alpha = 0.94f)
                    isPressed -> Color(0xFF47474D).copy(alpha = 0.94f)
                    else -> Color(0xFF26262A).copy(alpha = 0.92f)
                }
            )
            .border(
                width = if (isRepositioning) 2.dp else if (isPressed) 1.4.dp else 0.8.dp,
                color = when {
                    isRepositioning -> Color(0xFF22D3EE)
                    isPressed -> Color(0xFF388AFF)
                    else -> Color.White.copy(alpha = 0.12f)
                },
                shape = CircleShape
            )
            .pointerInput(containerWidthPx, usableHeightPx, topSafeInsetPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isPressed = true
                    var movedTotal = 0f
                    var repositioning = false
                    var holdCancelled = false
                    var holdJob: Job? = scope.launch {
                        delay(400L)
                        if (!holdCancelled) {
                            repositioning = true
                            isRepositioning = true
                            if (latestHapticEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    }

                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val delta = change.positionChange()
                            if (delta != Offset.Zero) {
                                change.consume()
                                if (repositioning) {
                                    xPx = (xPx + delta.x).coerceIn(minX, maxX)
                                    yPx = (yPx + delta.y).coerceIn(minY, maxY)
                                } else {
                                    movedTotal += hypot(delta.x, delta.y)
                                    if (movedTotal > cancelHoldDistPx && !holdCancelled) {
                                        holdCancelled = true
                                        holdJob?.cancel()
                                    }
                                }
                            }
                        }
                    } finally {
                        holdCancelled = true
                        holdJob?.cancel()
                        holdJob = null
                        isPressed = false
                        if (repositioning) {
                            isRepositioning = false
                            latestOnSaved(
                                NormalizedPoint(
                                    ((xPx + btnSizePx / 2f) / containerWidthPx).coerceIn(0.06f, 0.94f),
                                    ((yPx + btnSizePx / 2f) / usableHeightPx).coerceIn(0.10f, 0.94f)
                                )
                            )
                        } else if (movedTotal <= maxClickDistPx) {
                            if (latestHapticEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            latestOnClick()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        MouseButtonVectorGlyph(
            highlight = highlight,
            isActive = isPressed || isRepositioning
        )
    }
}

/** Custom vector mouse silhouette matching iOS MouseButtonGlyph (blue L/R/M highlight on soft-gray mouse body). */
@Composable
private fun MouseButtonVectorGlyph(
    highlight: MouseButtonHighlight,
    isActive: Boolean
) {
    val activeBlue = Color(0xFF388AFF)
    val baseGray = Color(0xFFB8B8BE)
    val wheelDark = Color(0xFF38383D)

    Canvas(
        modifier = Modifier
            .width(19.dp)
            .height(25.dp)
            .graphicsLayer {
                val s = if (isActive) 1.08f else 1f
                scaleX = s
                scaleY = s
            }
    ) {
        val w = size.width
        val h = size.height
        val r = 9.dp.toPx()
        val gap = 1.dp.toPx()
        val topHalfH = h * 0.44f

        drawRoundRect(
            color = baseGray,
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(r, r)
        )

        if (highlight == MouseButtonHighlight.LEFT) {
            val leftPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, (w - gap) * 0.5f, topHalfH),
                        topLeft = CornerRadius(r, r),
                        topRight = CornerRadius.Zero,
                        bottomRight = CornerRadius.Zero,
                        bottomLeft = CornerRadius.Zero
                    )
                )
            }
            drawPath(leftPath, activeBlue)
        }

        if (highlight == MouseButtonHighlight.RIGHT) {
            val rightPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect((w + gap) * 0.5f, 0f, w, topHalfH),
                        topLeft = CornerRadius.Zero,
                        topRight = CornerRadius(r, r),
                        bottomRight = CornerRadius.Zero,
                        bottomLeft = CornerRadius.Zero
                    )
                )
            }
            drawPath(rightPath, activeBlue)
        }

        val wheelW = if (highlight == MouseButtonHighlight.MIDDLE) 4.5.dp.toPx() else 2.2.dp.toPx()
        val wheelH = if (highlight == MouseButtonHighlight.MIDDLE) 7.5.dp.toPx() else 5.dp.toPx()
        val wheelTop = 3.dp.toPx()
        drawRoundRect(
            color = if (highlight == MouseButtonHighlight.MIDDLE) activeBlue else wheelDark,
            topLeft = Offset((w - wheelW) * 0.5f, wheelTop),
            size = Size(wheelW, wheelH),
            cornerRadius = CornerRadius(wheelW * 0.5f, wheelW * 0.5f)
        )
    }
}

private enum class ScrollSliderGestureMode { PENDING, SCROLLING, REPOSITIONING }

@Composable
private fun DraggableScrollSlider(
    normalizedPos: NormalizedPoint,
    containerWidthPx: Float,
    usableHeightPx: Float,
    topSafeInsetPx: Float,
    hapticEnabled: Boolean,
    naturalScroll: Boolean,
    scrollSensitivity: Float,
    onPositionSaved: (NormalizedPoint) -> Unit,
    onScrollDelta: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestNaturalScroll by rememberUpdatedState(naturalScroll)
    val latestScrollSensitivity by rememberUpdatedState(scrollSensitivity)
    val latestHapticEnabled by rememberUpdatedState(hapticEnabled)
    val latestOnSaved by rememberUpdatedState(onPositionSaved)
    val latestOnScrollDelta by rememberUpdatedState(onScrollDelta)

    val wDp = 34.dp
    val hDp = 114.dp
    val wPx = with(density) { wDp.toPx() }
    val hPx = with(density) { hDp.toPx() }
    val maxThumbTravelPx = with(density) { 32.dp.toPx() }
    val sideMarginPx = with(density) { 8.dp.toPx() }
    val bottomMarginPx = with(density) { 12.dp.toPx() }
    val topMarginPx = topSafeInsetPx + with(density) { 44.dp.toPx() }
    val scrollStartThresholdPx = with(density) { 6.dp.toPx() }
    val scrollNotchStepPx = with(density) { 18.dp.toPx() }

    val minX = sideMarginPx
    val maxX = (containerWidthPx - wPx - sideMarginPx).coerceAtLeast(minX)
    val minY = topMarginPx
    val maxY = (usableHeightPx - hPx - bottomMarginPx).coerceAtLeast(minY)

    var xPx by remember(normalizedPos, containerWidthPx, usableHeightPx) {
        mutableFloatStateOf((normalizedPos.x * containerWidthPx - wPx / 2f).coerceIn(minX, maxX))
    }
    var yPx by remember(normalizedPos, containerWidthPx, usableHeightPx) {
        mutableFloatStateOf((normalizedPos.y * usableHeightPx - hPx / 2f).coerceIn(minY, maxY))
    }
    var isRepositioning by remember { mutableStateOf(false) }
    val thumbOffsetY = remember { Animatable(0f) }

    DisposableEffect(Unit) {
        onDispose {
            isRepositioning = false
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (isRepositioning) 1.08f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "scrollSliderScale"
    )

    Box(
        modifier = Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .width(wDp)
            .height(hDp)
            .systemGestureExclusion()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (isRepositioning) 10.dp else 4.dp,
                shape = RoundedCornerShape(10.dp),
                ambientColor = if (isRepositioning) Color(0xFF3B82F6).copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.45f),
                spotColor = if (isRepositioning) Color(0xFF3B82F6).copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.45f)
            )
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isRepositioning) Color(0xFF38383E).copy(alpha = 0.94f)
                else Color(0xFF1F1F24).copy(alpha = 0.92f)
            )
            .border(
                width = if (isRepositioning) 2.dp else 0.8.dp,
                color = if (isRepositioning) Color(0xFF22D3EE) else Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp)
            )
            .pointerInput(containerWidthPx, usableHeightPx, topSafeInsetPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var mode = ScrollSliderGestureMode.PENDING
                    var movedTotal = 0f
                    var scrollAccum = 0f
                    var totalThumbDy = 0f
                    var holdJob: Job? = scope.launch {
                        delay(420L)
                        if (mode == ScrollSliderGestureMode.PENDING) {
                            mode = ScrollSliderGestureMode.REPOSITIONING
                            isRepositioning = true
                            if (latestHapticEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    }

                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val delta = change.positionChange()
                            if (delta != Offset.Zero) {
                                change.consume()
                                when (mode) {
                                    ScrollSliderGestureMode.PENDING -> {
                                        movedTotal += hypot(delta.x, delta.y)
                                        if (movedTotal > scrollStartThresholdPx) {
                                            holdJob?.cancel()
                                            mode = ScrollSliderGestureMode.SCROLLING
                                            totalThumbDy += delta.y
                                            val nextOff = (totalThumbDy * 0.48f).coerceIn(-maxThumbTravelPx, maxThumbTravelPx)
                                            scope.launch { thumbOffsetY.snapTo(nextOff) }
                                            val dir = if (latestNaturalScroll) 1f else -1f
                                            scrollAccum += delta.y * dir * latestScrollSensitivity * 5.2f
                                        }
                                    }

                                    ScrollSliderGestureMode.SCROLLING -> {
                                        totalThumbDy += delta.y
                                        val nextOff = (totalThumbDy * 0.48f).coerceIn(-maxThumbTravelPx, maxThumbTravelPx)
                                        scope.launch { thumbOffsetY.snapTo(nextOff) }
                                        val dir = if (latestNaturalScroll) 1f else -1f
                                        scrollAccum += delta.y * dir * latestScrollSensitivity * 5.2f
                                        if (abs(scrollAccum) >= scrollNotchStepPx) {
                                            val notches = (scrollAccum / scrollNotchStepPx).toInt()
                                            scrollAccum -= notches * scrollNotchStepPx
                                            if (notches != 0) {
                                                latestOnScrollDelta(notches * 45)
                                                if (latestHapticEnabled) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        }
                                    }

                                    ScrollSliderGestureMode.REPOSITIONING -> {
                                        xPx = (xPx + delta.x).coerceIn(minX, maxX)
                                        yPx = (yPx + delta.y).coerceIn(minY, maxY)
                                    }
                                }
                            }
                        }
                    } finally {
                        holdJob?.cancel()
                        holdJob = null
                        if (mode == ScrollSliderGestureMode.REPOSITIONING) {
                            isRepositioning = false
                            latestOnSaved(
                                NormalizedPoint(
                                    ((xPx + wPx / 2f) / containerWidthPx).coerceIn(0.06f, 0.94f),
                                    ((yPx + hPx / 2f) / usableHeightPx).coerceIn(0.12f, 0.90f)
                                )
                            )
                        }
                        if (thumbOffsetY.value != 0f) {
                            scope.launch {
                                thumbOffsetY.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(0, thumbOffsetY.value.roundToInt()) }
                .width(24.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFFC8C8CE)),
            contentAlignment = Alignment.Center
        ) {
            val blue = Color(0xFF3380FA)
            Canvas(modifier = Modifier.size(width = 10.dp, height = 22.dp)) {
                val w = size.width
                val h = size.height
                val triH = 5.dp.toPx()
                val up = Path().apply {
                    moveTo(w * 0.5f, 0f)
                    lineTo(w, triH)
                    lineTo(0f, triH)
                    close()
                }
                drawPath(up, blue)
                drawCircle(color = blue, radius = 2.4.dp.toPx(), center = Offset(w * 0.5f, h * 0.5f))
                val down = Path().apply {
                    moveTo(0f, h - triH)
                    lineTo(w, h - triH)
                    lineTo(w * 0.5f, h)
                    close()
                }
                drawPath(down, blue)
            }
        }
    }
}
