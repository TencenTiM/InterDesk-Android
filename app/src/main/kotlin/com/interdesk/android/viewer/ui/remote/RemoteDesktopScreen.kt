package com.interdesk.android.viewer.ui.remote

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.transport.CustomShortcutItem
import com.interdesk.android.viewer.transport.PendingPasswordPrompt
import com.interdesk.android.viewer.transport.PendingTrustPrompt
import com.interdesk.android.viewer.transport.SessionPhase
import com.interdesk.android.viewer.transport.TouchInteractionMode
import com.interdesk.android.viewer.transport.VideoFillMode
import com.interdesk.android.viewer.ui.components.LiquidGlassSwitch
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskBg
import com.interdesk.android.viewer.ui.theme.InterDeskGreen
import com.interdesk.android.viewer.ui.theme.InterDeskOrange
import com.interdesk.android.viewer.ui.theme.InterDeskRed
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.InterDeskTextSecondary
import com.interdesk.protocol.WindowsVirtualKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Full-screen ZStack remote desktop viewport strictly aligned with iOS v1.0.46 (`RemoteDesktopView.swift`):
 * - Layer 0: Pure `#000000` full-bleed canvas (no outer Column squeezing the video when keyboard opens).
 * - Layer 1: Zero-copy `SurfaceView` + full multi-touch physics engine (S-curve trackpad acceleration,
 *   weighted pan damping & edge resistance, friction inertia, 120Hz-safe anchored pinch-zoom 1.0–4.5×,
 *   1-finger aim + 2nd-finger quick click, 3/4-finger gestures, edge auto-follow & drag auto-scroll,
 *   automatic keyboard occlusion viewport lift) + 0ms single-pointer cursor overlay with ripples & drag pulse.
 * - Layer 2: Floating draggable mouse 4-key overlay (visible in BOTH Trackpad & Direct Touch modes).
 * - Layer 3: Compact-by-default top-left signal HUD + independent status pills + capsule toast.
 * - Layer 4: Bottom chrome (scrim only for operation drawer with 320ms dismiss guard; NO scrim over canvas
 *   when keyboard is open; persistent 4-icon bar preserved during reconnect when drawer is open).
 * - Layer 5: Connecting / Disconnected overlay (hidden whenever password or trust sheet is visible).
 * - Layer 6: Modern dark graphite `#17181D` password / trust / shortcut / file / port-forward sheets.
 */
@Composable
fun RemoteDesktopScreen(coordinator: AppCoordinator) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val session = coordinator.session
    val state by session.uiState.collectAsState()
    val prefs by coordinator.preferences.state.collectAsState()
    val decodedSize by session.videoDecoder.decodedSize.collectAsState()
    val isViewOnly by coordinator.isViewOnlySession.collectAsState()
    val pendingOpenFt by coordinator.pendingOpenFileTransfer.collectAsState()

    // Menus, overlays, and guard states
    var showOperationDrawer by remember { mutableStateOf(false) }
    var drawerOpenEpoch by remember { mutableIntStateOf(0) }
    var showKeyboard by remember { mutableStateOf(false) }
    var showFileTransfer by remember { mutableStateOf(false) }
    var showPortForward by remember { mutableStateOf(false) }
    var showShortcutManager by remember { mutableStateOf(false) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    var showExpandedHud by remember { mutableStateOf(false) } // Default collapsed per §3.1!

    // 320ms dismiss guard to prevent stray taps when closing drawer
    var menuDismissGuardUntilMs by remember { mutableLongStateOf(0L) }
    var keyboardTopRootY by remember { mutableFloatStateOf(0f) }

    // Viewport transform & cursor state
    var cursorX by remember { mutableFloatStateOf(0.5f) }
    var cursorY by remember { mutableFloatStateOf(0.5f) }
    var isLeftDragging by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    val panAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var inertiaJob by remember { mutableStateOf<Job?>(null) }
    var edgeScrollJob by remember { mutableStateOf<Job?>(null) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var clickRipple by remember { mutableStateOf<CursorClickRipple?>(null) }
    var rippleSeq by remember { mutableLongStateOf(0L) }

    fun emitClickRipple(kind: CursorRippleKind, posPx: Offset) {
        rippleSeq++
        clickRipple = CursorClickRipple(rippleSeq, kind, posPx)
    }

    fun forceReleaseDragIfNeeded() {
        if (isLeftDragging) {
            isLeftDragging = false
            session.sendMouseLeftUp(cursorX, cursorY)
        }
        edgeScrollJob?.cancel()
        edgeScrollJob = null
    }

    fun dismissDrawerWithGuard() {
        if (showOperationDrawer) {
            showOperationDrawer = false
            menuDismissGuardUntilMs = SystemClock.elapsedRealtime() + 320L
        }
        forceReleaseDragIfNeeded()
    }

    fun openDrawerSafely() {
        forceReleaseDragIfNeeded()
        session.releaseAllTrackedKeys(includeAutomated = false)
        showKeyboard = false
        keyboardTopRootY = 0f
        drawerOpenEpoch++
        showOperationDrawer = true
    }

    // Audio permission launcher for voice uplink
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            session.toggleVoiceUplink(prefs.voiceUplinkTargetMode)
        } else {
            session.showToast("未授予麦克风权限，无法开启语音通话")
        }
    }

    fun handleVoiceToggle() {
        if (state.isVoiceUplinkActive) {
            session.toggleVoiceUplink(prefs.voiceUplinkTargetMode)
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            session.toggleVoiceUplink(prefs.voiceUplinkTargetMode)
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Rule #10: On disconnect/reconnect, NEVER close showOperationDrawer; only close keyboard so reconnect card stays clear!
    LaunchedEffect(state.phase) {
        if (state.phase is SessionPhase.Connected) {
            if (pendingOpenFt) {
                coordinator.consumePendingOpenFileTransfer()
                session.attachFileTransfer()
                showFileTransfer = true
            }
        } else {
            forceReleaseDragIfNeeded()
            if (showKeyboard) {
                showKeyboard = false
                keyboardTopRootY = 0f
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            inertiaJob?.cancel()
            edgeScrollJob?.cancel()
            forceReleaseDragIfNeeded()
            session.releaseAllTrackedKeys(includeAutomated = false)
        }
    }

    BackHandler {
        when {
            showShortcutManager -> showShortcutManager = false
            showFileTransfer -> showFileTransfer = false
            showPortForward -> showPortForward = false
            showKeyboard -> {
                showKeyboard = false
                keyboardTopRootY = 0f
            }
            showOperationDrawer -> dismissDrawerWithGuard()
            else -> showDisconnectConfirm = true
        }
    }

    // =========================================================================
    // LAYER 0–4: FULL-SCREEN ZSTACK VIEWPORT
    // =========================================================================
    val topStatusInsetPx = WindowInsets.statusBars.getTop(density).toFloat()
    val topCutoutInsetPx = WindowInsets.displayCutout.getTop(density).toFloat()
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val containerW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val isLandscape = maxWidth > maxHeight
        val topSafeInsetPx = maxOf(topStatusInsetPx, topCutoutInsetPx)

        val showBottomBar = !showKeyboard && (state.phase is SessionPhase.Connected || showOperationDrawer)
        val bottomBarBodyPx = if (showBottomBar) {
            with(density) { (if (isLandscape) 34.dp else 60.dp).toPx() }
        } else 0f
        val bottomChromeInsetPx = bottomBarBodyPx + (if (showBottomBar) navBarBottomPx else 0f)
        val keyboardOcclusionHeightPx = if (showKeyboard && keyboardTopRootY > 1f) {
            (containerH - keyboardTopRootY).coerceAtLeast(0f)
        } else 0f

        val minVisibleH = with(density) { 72.dp.toPx() }
        val normalTop = if (isLandscape) 0f else topSafeInsetPx
        val normalBottom = (containerH - bottomChromeInsetPx).coerceAtLeast(normalTop + minVisibleH)
        val normalViewportRect = Rect(0f, normalTop, containerW, normalBottom)
        val normalCenter = normalViewportRect.center

        val effectiveBottomOcclusion = maxOf(bottomChromeInsetPx, keyboardOcclusionHeightPx)
        val visibleBottom = (containerH - effectiveBottomOcclusion).coerceAtLeast(normalTop + minVisibleH)
        val visibleViewportRect = Rect(0f, normalTop, containerW, visibleBottom)

        val remoteW = decodedSize.first.coerceAtLeast(1).toFloat()
        val remoteH = decodedSize.second.coerceAtLeast(1).toFloat()
        val remoteAspect = remoteW / remoteH
        val normalAspect = (normalViewportRect.width / normalViewportRect.height.coerceAtLeast(1f)).coerceAtLeast(0.1f)

        val (baseW, baseH) = when (prefs.videoFillMode) {
            VideoFillMode.ASPECT_FIT -> {
                if (normalAspect > remoteAspect) {
                    (normalViewportRect.height * remoteAspect) to normalViewportRect.height
                } else {
                    normalViewportRect.width to (normalViewportRect.width / remoteAspect)
                }
            }
            VideoFillMode.ASPECT_FILL -> {
                if (normalAspect > remoteAspect) {
                    normalViewportRect.width to (normalViewportRect.width / remoteAspect)
                } else {
                    (normalViewportRect.height * remoteAspect) to normalViewportRect.height
                }
            }
        }

        val scaledW = baseW * zoomScale
        val scaledH = baseH * zoomScale
        val videoDisplayScale = (scaledW / remoteW).coerceIn(0.15f, 4.0f)

        fun computePanBounds(forScale: Float): Pair<ClosedFloatingPointRange<Float>, ClosedFloatingPointRange<Float>> {
            val sW = baseW * forScale
            val sH = baseH * forScale
            val maxPanX = ((sW - visibleViewportRect.width) / 2f).coerceAtLeast(0f)
            val xRange = -maxPanX..maxPanX

            val yRange = if (sH <= visibleViewportRect.height) {
                val liftedY = visibleViewportRect.center.y - normalCenter.y
                liftedY..liftedY
            } else {
                val minY = visibleViewportRect.bottom - normalCenter.y - sH / 2f
                val maxY = visibleViewportRect.top - normalCenter.y + sH / 2f
                minOf(minY, maxY)..maxOf(minY, maxY)
            }
            return xRange to yRange
        }

        fun clampPan(offset: Offset, forScale: Float = zoomScale): Offset {
            val (xr, yr) = computePanBounds(forScale)
            return Offset(
                offset.x.coerceIn(xr.start, xr.endInclusive),
                offset.y.coerceIn(yr.start, yr.endInclusive)
            )
        }

        val rawPan = panAnim.value
        val clampedPan = clampPan(rawPan)
        val videoLeft = normalCenter.x - scaledW / 2f + clampedPan.x
        val videoTop = normalCenter.y - scaledH / 2f + clampedPan.y

        fun cursorScreenOffset(nx: Float = cursorX, ny: Float = cursorY, pan: Offset = clampedPan, sc: Float = zoomScale): Offset {
            val sW = baseW * sc
            val sH = baseH * sc
            val vl = normalCenter.x - sW / 2f + pan.x
            val vt = normalCenter.y - sH / 2f + pan.y
            return Offset(vl + nx * sW, vt + ny * sH)
        }

        fun screenToNormalized(sx: Float, sy: Float): Pair<Float, Float> {
            val nx = ((sx - videoLeft) / scaledW).coerceIn(0f, 1f)
            val ny = ((sy - videoTop) / scaledH).coerceIn(0f, 1f)
            return nx to ny
        }

        fun autoPanViewportForCursor(centerVerticallyIfClipped: Boolean = false) {
            val curPan = clampPan(panAnim.value)
            val pos = cursorScreenOffset(cursorX, cursorY, curPan, zoomScale)
            var dx = 0f
            var dy = 0f
            val marginX = minOf(with(density) { 56.dp.toPx() }, visibleViewportRect.width * 0.16f)
            val marginY = minOf(with(density) { 44.dp.toPx() }, visibleViewportRect.height * 0.22f)

            if (pos.x < visibleViewportRect.left + marginX) {
                dx = (visibleViewportRect.left + marginX) - pos.x
            } else if (pos.x > visibleViewportRect.right - marginX) {
                dx = (visibleViewportRect.right - marginX) - pos.x
            }

            if (centerVerticallyIfClipped) {
                val clipped = pos.y < visibleViewportRect.top + marginY || pos.y > visibleViewportRect.bottom - marginY
                if (clipped || scaledH <= visibleViewportRect.height) {
                    dy = visibleViewportRect.center.y - pos.y
                }
            } else {
                if (pos.y < visibleViewportRect.top + marginY) {
                    dy = (visibleViewportRect.top + marginY) - pos.y
                } else if (pos.y > visibleViewportRect.bottom - marginY) {
                    dy = (visibleViewportRect.bottom - marginY) - pos.y
                }
            }

            val target = clampPan(Offset(curPan.x + dx, curPan.y + dy))
            if (hypot(target.x - curPan.x, target.y - curPan.y) > 0.5f) {
                scope.launch {
                    if (centerVerticallyIfClipped) {
                        panAnim.animateTo(target, spring(dampingRatio = 0.88f, stiffness = 420f))
                    } else {
                        panAnim.snapTo(target)
                    }
                }
            }
        }

        fun resetZoomAndPan() {
            inertiaJob?.cancel()
            zoomScale = 1f
            val target = clampPan(Offset.Zero, forScale = 1f)
            scope.launch {
                panAnim.animateTo(target, spring(dampingRatio = 0.88f, stiffness = 420f))
            }
        }

        // Smoothly lift viewport when keyboard opens or occlusion changes
        var prevOccluding by remember { mutableStateOf(false) }
        LaunchedEffect(keyboardOcclusionHeightPx, visibleViewportRect) {
            val isOccluding = keyboardOcclusionHeightPx > 1f
            if (isOccluding) {
                autoPanViewportForCursor(centerVerticallyIfClipped = !prevOccluding)
            } else if (prevOccluding) {
                val clamped = clampPan(panAnim.value)
                panAnim.animateTo(clamped, spring(dampingRatio = 0.88f, stiffness = 420f))
            }
            prevOccluding = isOccluding
        }

        // Keep up-to-date references for the multi-touch pointerInput coroutine
        val latestPrefs by rememberUpdatedState(prefs)
        val latestViewOnly by rememberUpdatedState(isViewOnly)
        val latestIsMac by rememberUpdatedState(state.isMacHost)
        val latestDrawerOpen by rememberUpdatedState(showOperationDrawer)
        val latestVisibleRect by rememberUpdatedState(visibleViewportRect)
        val latestNormalCenter by rememberUpdatedState(normalCenter)
        val latestBaseW by rememberUpdatedState(baseW)
        val latestBaseH by rememberUpdatedState(baseH)
        val latestRemoteW by rememberUpdatedState(remoteW)
        val latestRemoteH by rememberUpdatedState(remoteH)

        // =====================================================================
        // LAYER 1A: Hardware Zero-Copy SurfaceView Canvas
        // =====================================================================
        Box(
            modifier = Modifier
                .offset { IntOffset(videoLeft.roundToInt(), videoTop.roundToInt()) }
                .size(
                    width = with(density) { scaledW.toDp() },
                    height = with(density) { scaledH.toDp() }
                )
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        keepScreenOn = true
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                session.videoDecoder.attachSurface(holder.surface)
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                session.videoDecoder.attachSurface(holder.surface)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                session.videoDecoder.attachSurface(null)
                            }
                        })
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // =====================================================================
        // LAYER 1B: Full Multi-Touch Physics & Gesture Engine (§7.1 & §7.2)
        // =====================================================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(containerW, containerH) {
                    val dpPx = density.density
                    val moveSlopPx = 5.5f * dpPx
                    val secondaryTapSlopPx = 12f * dpPx
                    val edgeZonePx = 36f * dpPx
                    val dragEdgeScrollZonePx = 46f * dpPx
                    val threeFingerSwipePx = 48f * dpPx
                    val fourFingerDownPx = 52f * dpPx

                    fun axisResistance(current: Float, delta: Float, minVal: Float, maxVal: Float): Float {
                        if (delta == 0f) return 1f
                        val distToEdge = if (delta > 0f) (maxVal - current) else (current - minVal)
                        return if (distToEdge < edgeZonePx) {
                            0.52f + 0.48f * (distToEdge / edgeZonePx).coerceIn(0f, 1f)
                        } else 1f
                    }

                    fun applyDampedPanDelta(delta: Offset) {
                        val (xr, yr) = computePanBounds(zoomScale)
                        val cur = panAnim.value
                        val rx = axisResistance(cur.x, delta.x, xr.start, xr.endInclusive)
                        val ry = axisResistance(cur.y, delta.y, yr.start, yr.endInclusive)
                        val next = Offset(
                            (cur.x + delta.x * 0.68f * rx).coerceIn(xr.start, xr.endInclusive),
                            (cur.y + delta.y * 0.68f * ry).coerceIn(yr.start, yr.endInclusive)
                        )
                        scope.launch { panAnim.snapTo(next) }
                    }

                    fun launchPanInertia(rawVelPxPerSec: Offset, lastMoveMs: Long) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastMoveMs > 65L) return
                        val speedDp = hypot(rawVelPxPerSec.x, rawVelPxPerSec.y) / dpPx
                        if (speedDp <= 160f) return
                        val maxSpeedPx = 900f * dpPx
                        val scaledSpeedPx = (hypot(rawVelPxPerSec.x, rawVelPxPerSec.y) * 0.62f).coerceAtMost(maxSpeedPx)
                        val dirX = rawVelPxPerSec.x / hypot(rawVelPxPerSec.x, rawVelPxPerSec.y).coerceAtLeast(1f)
                        val dirY = rawVelPxPerSec.y / hypot(rawVelPxPerSec.x, rawVelPxPerSec.y).coerceAtLeast(1f)
                        var vx = dirX * scaledSpeedPx
                        var vy = dirY * scaledSpeedPx
                        val stopSpeedPx = 28f * dpPx

                        inertiaJob?.cancel()
                        inertiaJob = scope.launch {
                            var lastFrameNs = 0L
                            while (hypot(vx, vy) >= stopSpeedPx) {
                                withFrameNanos { frameNs ->
                                    if (lastFrameNs != 0L) {
                                        val dt = ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                                        val decay = 0.0018.pow(dt.toDouble()).toFloat()
                                        vx *= decay
                                        vy *= decay
                                        val (xr, yr) = computePanBounds(zoomScale)
                                        val cur = panAnim.value
                                        val nx = (cur.x + vx * dt).coerceIn(xr.start, xr.endInclusive)
                                        val ny = (cur.y + vy * dt).coerceIn(yr.start, yr.endInclusive)
                                        if (nx == xr.start || nx == xr.endInclusive) vx = 0f
                                        if (ny == yr.start || ny == yr.endInclusive) vy = 0f
                                        scope.launch { panAnim.snapTo(Offset(nx, ny)) }
                                    }
                                    lastFrameNs = frameNs
                                }
                            }
                        }
                    }

                    fun startDirectDragEdgeAutoScroll(getFingerPos: () -> Offset) {
                        edgeScrollJob?.cancel()
                        edgeScrollJob = scope.launch {
                            var lastNs = 0L
                            val maxSpeedPx = 240f * dpPx
                            while (isLeftDragging) {
                                withFrameNanos { ns ->
                                    if (lastNs != 0L) {
                                        val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                                        val fp = getFingerPos()
                                        val vr = latestVisibleRect
                                        var panDx = 0f
                                        var panDy = 0f
                                        if (fp.x < vr.left + dragEdgeScrollZonePx) {
                                            val f = 1f - ((fp.x - vr.left) / dragEdgeScrollZonePx).coerceIn(0f, 1f)
                                            panDx = maxSpeedPx * f * dt
                                        } else if (fp.x > vr.right - dragEdgeScrollZonePx) {
                                            val f = 1f - ((vr.right - fp.x) / dragEdgeScrollZonePx).coerceIn(0f, 1f)
                                            panDx = -maxSpeedPx * f * dt
                                        }
                                        if (fp.y < vr.top + dragEdgeScrollZonePx) {
                                            val f = 1f - ((fp.y - vr.top) / dragEdgeScrollZonePx).coerceIn(0f, 1f)
                                            panDy = maxSpeedPx * f * dt
                                        } else if (fp.y > vr.bottom - dragEdgeScrollZonePx) {
                                            val f = 1f - ((vr.bottom - fp.y) / dragEdgeScrollZonePx).coerceIn(0f, 1f)
                                            panDy = -maxSpeedPx * f * dt
                                        }
                                        if (panDx != 0f || panDy != 0f) {
                                            val (xr, yr) = computePanBounds(zoomScale)
                                            val cur = panAnim.value
                                            val next = Offset(
                                                (cur.x + panDx).coerceIn(xr.start, xr.endInclusive),
                                                (cur.y + panDy).coerceIn(yr.start, yr.endInclusive)
                                            )
                                            if (next != cur) {
                                                scope.launch { panAnim.snapTo(next) }
                                                val sW = latestBaseW * zoomScale
                                                val sH = latestBaseH * zoomScale
                                                val vl = latestNormalCenter.x - sW / 2f + next.x
                                                val vt = latestNormalCenter.y - sH / 2f + next.y
                                                cursorX = ((fp.x - vl) / sW).coerceIn(0f, 1f)
                                                cursorY = ((fp.y - vt) / sH).coerceIn(0f, 1f)
                                                session.sendMouseMove(cursorX, cursorY)
                                            }
                                        }
                                    }
                                    lastNs = ns
                                }
                            }
                        }
                    }

                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downTimeMs = SystemClock.elapsedRealtime()

                        // 320ms dismiss guard & drawer lock: ignore new gestures cleanly
                        if (latestDrawerOpen || downTimeMs < menuDismissGuardUntilMs) {
                            return@awaitEachGesture
                        }

                        inertiaJob?.cancel()
                        val mode = latestPrefs.touchInteractionMode
                        val viewOnly = latestViewOnly
                        val isDoubleTapCandidate = (downTimeMs - lastTapMs) < (if (mode == TouchInteractionMode.TRACKPAD) 260L else 280L)

                        val primaryId = firstDown.id
                        var latestPrimaryPos = firstDown.position
                        var maxPointers = 1
                        var primaryMoved = 0f
                        var smoothedSpeedDp = 0f
                        var lastMoveEventMs = downTimeMs
                        var isSingleFingerPanning = false
                        var singlePanVelocity = Offset.Zero
                        var lastPanSampleMs = downTimeMs
                        var rightClickLongPressFired = false
                        var multiSwipeFired = false

                        // Trackpad 1-finger aim + secondary-finger quick-tap left-click tracking
                        var secondaryPointerId: Long? = null
                        var secondaryDownMs = 0L
                        var secondaryMoved = 0f
                        var secondaryQuickClickConsumed = false

                        // 2/3/4 finger tracking
                        var prevTwoCentroid: Offset? = null
                        var prevTwoSpan: Float? = null
                        var twoFingerFirstCentroid: Offset? = null
                        var twoFingerMoved = 0f
                        var twoFingerPanVelocity = Offset.Zero
                        var twoFingerDidPan = false
                        var scrollAccumY = 0f
                        var scrollAccumX = 0f
                        var multiStartCentroid: Offset? = null
                        var multiLastCentroid: Offset? = null

                        // Long-press timer: Trackpad 260ms -> left drag; Direct Touch 420ms -> right click
                        var holdJob: Job? = if (!viewOnly) {
                            scope.launch {
                                val holdMs = if (mode == TouchInteractionMode.TRACKPAD) 260L else 420L
                                delay(holdMs)
                                if (maxPointers == 1 && primaryMoved < moveSlopPx && !latestDrawerOpen) {
                                    if (mode == TouchInteractionMode.TRACKPAD) {
                                        if (!isLeftDragging) {
                                            isLeftDragging = true
                                            if (latestPrefs.hapticFeedbackEnabled) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                            session.sendMouseLeftDown(cursorX, cursorY)
                                        }
                                    } else {
                                        rightClickLongPressFired = true
                                        val (nx, ny) = screenToNormalized(latestPrimaryPos.x, latestPrimaryPos.y)
                                        cursorX = nx
                                        cursorY = ny
                                        session.sendMouseMove(nx, ny)
                                        session.sendMouseRightClick(nx, ny)
                                        emitClickRipple(CursorRippleKind.RIGHT, latestPrimaryPos)
                                        if (latestPrefs.hapticFeedbackEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    }
                                }
                            }
                        } else null

                        try {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                val nowMs = SystemClock.elapsedRealtime()
                                val active = ev.changes.filter { it.pressed }

                                // Check if secondary finger just lifted for Trackpad 1-finger aim + 2nd-finger quick click!
                                if (secondaryPointerId != null && mode == TouchInteractionMode.TRACKPAD && !viewOnly && maxPointers == 2) {
                                    val secChange = ev.changes.firstOrNull { it.id.value == secondaryPointerId }
                                    if (secChange != null && !secChange.pressed) {
                                        val secDur = nowMs - secondaryDownMs
                                        if (secDur < 240L && secondaryMoved < secondaryTapSlopPx && primaryMoved >= moveSlopPx) {
                                            // Instant left-click without interrupting primary aiming!
                                            session.sendMouseLeftClick(cursorX, cursorY)
                                            emitClickRipple(CursorRippleKind.LEFT, cursorScreenOffset())
                                            if (latestPrefs.hapticFeedbackEnabled) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            secondaryQuickClickConsumed = true
                                            maxPointers = 1
                                            prevTwoCentroid = null
                                            prevTwoSpan = null
                                        }
                                        secondaryPointerId = null
                                    }
                                }

                                if (active.isEmpty()) break
                                if (active.size > maxPointers) {
                                    maxPointers = active.size
                                    holdJob?.cancel()
                                    if (active.size == 2 && mode == TouchInteractionMode.TRACKPAD && !viewOnly && primaryMoved >= moveSlopPx) {
                                        val sec = active.firstOrNull { it.id != primaryId }
                                        if (sec != null) {
                                            secondaryPointerId = sec.id.value
                                            secondaryDownMs = nowMs
                                            secondaryMoved = 0f
                                        }
                                    }
                                    if (active.size >= 3) {
                                        val cx = active.map { it.position.x }.average().toFloat()
                                        val cy = active.map { it.position.y }.average().toFloat()
                                        multiStartCentroid = Offset(cx, cy)
                                        multiLastCentroid = Offset(cx, cy)
                                    }
                                }

                                // ---- 1-FINGER ----
                                if (active.size == 1 && maxPointers == 1) {
                                    val ch = active.first()
                                    latestPrimaryPos = ch.position
                                    if (ch.positionChanged()) {
                                        val delta = ch.position - ch.previousPosition
                                        val dist = hypot(delta.x, delta.y)
                                        primaryMoved += dist
                                        if (primaryMoved >= moveSlopPx) holdJob?.cancel()
                                        ch.consume()

                                        val dtSec = ((nowMs - lastMoveEventMs) / 1000f).coerceIn(1f / 240f, 0.1f)
                                        lastMoveEventMs = nowMs

                                        val (xr, yr) = computePanBounds(zoomScale)
                                        val canPanCanvas = zoomScale > 1.03f ||
                                            (xr.endInclusive - xr.start) > 4f ||
                                            (yr.endInclusive - yr.start) > 4f

                                        if (viewOnly) {
                                            if (canPanCanvas) {
                                                isSingleFingerPanning = true
                                                applyDampedPanDelta(delta)
                                                singlePanVelocity = Offset(delta.x / dtSec, delta.y / dtSec)
                                                lastPanSampleMs = nowMs
                                            }
                                        } else if (mode == TouchInteractionMode.TRACKPAD) {
                                            // Double-tap-and-drag
                                            if (isDoubleTapCandidate && !isLeftDragging && primaryMoved >= moveSlopPx) {
                                                isLeftDragging = true
                                                session.sendMouseLeftDown(cursorX, cursorY)
                                            }
                                            // Exact iOS S-Curve dynamic acceleration + isotropic scaling + zoom damping (§7.2.1)
                                            val instantSpeedDp = (dist / dpPx) / dtSec
                                            smoothedSpeedDp = if (smoothedSpeedDp == 0f) instantSpeedDp
                                            else smoothedSpeedDp * 0.55f + instantSpeedDp * 0.45f

                                            val accelGain = if (!latestPrefs.trackpadAccelerationEnabled) 1.0f else when {
                                                smoothedSpeedDp <= 80f -> 0.62f
                                                smoothedSpeedDp <= 380f -> 0.62f + ((smoothedSpeedDp - 80f) / 300f) * (1.38f - 0.62f)
                                                smoothedSpeedDp <= 1150f -> 1.38f + ((smoothedSpeedDp - 380f) / 770f) * (2.55f - 1.38f)
                                                else -> 2.55f
                                            }
                                            val baseSpan = minOf(containerW, containerH).coerceAtLeast(1f)
                                            val remoteMinDim = minOf(latestRemoteW, latestRemoteH).coerceAtLeast(1f)
                                            val remotePerPx = remoteMinDim / baseSpan
                                            val zoomDamp = if (zoomScale > 1.02f) zoomScale.pow(0.72f) else 1.0f
                                            val totalGain = latestPrefs.trackpadSensitivity * accelGain / zoomDamp

                                            cursorX = (cursorX + (delta.x * totalGain * remotePerPx) / latestRemoteW).coerceIn(0f, 1f)
                                            cursorY = (cursorY + (delta.y * totalGain * remotePerPx) / latestRemoteH).coerceIn(0f, 1f)
                                            session.sendMouseMove(cursorX, cursorY)
                                            autoPanViewportForCursor(centerVerticallyIfClipped = false)
                                        } else {
                                            // DIRECT_TOUCH mode
                                            if (!isLeftDragging && isDoubleTapCandidate && primaryMoved >= moveSlopPx) {
                                                val (nx, ny) = screenToNormalized(ch.position.x, ch.position.y)
                                                cursorX = nx
                                                cursorY = ny
                                                isLeftDragging = true
                                                session.sendMouseMove(nx, ny)
                                                session.sendMouseLeftDown(nx, ny)
                                                startDirectDragEdgeAutoScroll { latestPrimaryPos }
                                            } else if (isLeftDragging) {
                                                val (nx, ny) = screenToNormalized(ch.position.x, ch.position.y)
                                                cursorX = nx
                                                cursorY = ny
                                                session.sendMouseMove(nx, ny)
                                            } else if (canPanCanvas && primaryMoved >= moveSlopPx) {
                                                isSingleFingerPanning = true
                                                applyDampedPanDelta(delta)
                                                singlePanVelocity = Offset(delta.x / dtSec, delta.y / dtSec)
                                                lastPanSampleMs = nowMs
                                            } else if (primaryMoved >= moveSlopPx) {
                                                val (nx, ny) = screenToNormalized(ch.position.x, ch.position.y)
                                                cursorX = nx
                                                cursorY = ny
                                                isLeftDragging = true
                                                session.sendMouseMove(nx, ny)
                                                session.sendMouseLeftDown(nx, ny)
                                                startDirectDragEdgeAutoScroll { latestPrimaryPos }
                                            }
                                        }
                                    }
                                }
                                // ---- 2-FINGER (Pinch Anchor Zoom + Pan/Scroll + Secondary Quick Click) ----
                                else if (active.size == 2 && maxPointers == 2) {
                                    // If tracking secondary quick click in trackpad mode, keep aiming primary!
                                    if (secondaryPointerId != null && mode == TouchInteractionMode.TRACKPAD && !viewOnly) {
                                        val prim = active.firstOrNull { it.id == primaryId }
                                        val sec = active.firstOrNull { it.id.value == secondaryPointerId }
                                        if (sec != null && sec.positionChanged()) {
                                            val sd = sec.position - sec.previousPosition
                                            secondaryMoved += hypot(sd.x, sd.y)
                                            if (secondaryMoved >= secondaryTapSlopPx) {
                                                // Upgrade to standard 2-finger gesture
                                                secondaryPointerId = null
                                            }
                                        }
                                        if (secondaryPointerId != null) {
                                            if (prim != null && prim.positionChanged()) {
                                                val delta = prim.position - prim.previousPosition
                                                val baseSpan = minOf(containerW, containerH).coerceAtLeast(1f)
                                                val remotePerPx = minOf(latestRemoteW, latestRemoteH).coerceAtLeast(1f) / baseSpan
                                                val zoomDamp = if (zoomScale > 1.02f) zoomScale.pow(0.72f) else 1.0f
                                                val totalGain = latestPrefs.trackpadSensitivity / zoomDamp
                                                cursorX = (cursorX + (delta.x * totalGain * remotePerPx) / latestRemoteW).coerceIn(0f, 1f)
                                                cursorY = (cursorY + (delta.y * totalGain * remotePerPx) / latestRemoteH).coerceIn(0f, 1f)
                                                session.sendMouseMove(cursorX, cursorY)
                                            }
                                            active.forEach { it.consume() }
                                            continue
                                        }
                                    }

                                    if (isLeftDragging) {
                                        forceReleaseDragIfNeeded()
                                    }
                                    val p0 = active[0].position
                                    val p1 = active[1].position
                                    val centroid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                                    val span = hypot(p0.x - p1.x, p0.y - p1.y).coerceAtLeast(1f)
                                    if (twoFingerFirstCentroid == null) twoFingerFirstCentroid = centroid

                                    val prevC = prevTwoCentroid
                                    val prevS = prevTwoSpan
                                    if (prevC != null && prevS != null) {
                                        val cDelta = centroid - prevC
                                        val spanRatio = span / prevS
                                        twoFingerMoved += hypot(cDelta.x, cDelta.y)

                                        val dtSec = ((nowMs - lastMoveEventMs) / 1000f).coerceIn(1f / 240f, 0.1f)
                                        lastMoveEventMs = nowMs

                                        // Exact 120Hz-safe two-finger midpoint anchor zoom (§7.2.3)
                                        val isPinching = abs(spanRatio - 1f) > 0.0035f
                                        if (isPinching) {
                                            val oldZoom = zoomScale
                                            val newZoom = (oldZoom * spanRatio).coerceIn(1.0f, 4.5f)
                                            if ((spanRatio < 1.0f && newZoom <= 1.02f) || newZoom <= 1.0005f) {
                                                zoomScale = 1.0f
                                                val targetPan = if (latestPrefs.videoFillMode == VideoFillMode.ASPECT_FIT && keyboardOcclusionHeightPx <= 1f) {
                                                    Offset.Zero
                                                } else clampPan(panAnim.value, forScale = 1.0f)
                                                scope.launch { panAnim.snapTo(targetPan) }
                                            } else {
                                                val ratio = newZoom / oldZoom
                                                val offsetFromCenter = Offset(
                                                    centroid.x - latestNormalCenter.x,
                                                    centroid.y - latestNormalCenter.y
                                                )
                                                val curPan = panAnim.value
                                                val anchoredPan = Offset(
                                                    offsetFromCenter.x - (offsetFromCenter.x - curPan.x) * ratio + cDelta.x * 0.72f,
                                                    offsetFromCenter.y - (offsetFromCenter.y - curPan.y) * ratio + cDelta.y * 0.72f
                                                )
                                                zoomScale = newZoom
                                                scope.launch { panAnim.snapTo(clampPan(anchoredPan, forScale = newZoom)) }
                                            }
                                        } else {
                                            val (xr, yr) = computePanBounds(zoomScale)
                                            val canPanCanvas = zoomScale > 1.03f ||
                                                (xr.endInclusive - xr.start) > 4f ||
                                                (yr.endInclusive - yr.start) > 4f

                                            if (mode == TouchInteractionMode.TRACKPAD && canPanCanvas) {
                                                twoFingerDidPan = true
                                                applyDampedPanDelta(cDelta)
                                                twoFingerPanVelocity = Offset(cDelta.x / dtSec, cDelta.y / dtSec)
                                                lastPanSampleMs = nowMs
                                            } else if (!viewOnly) {
                                                // Smooth vertical & horizontal wheel scrolling (|dx| > |dy| * 1.35 -> horizontal cmd=209)
                                                val dir = if (latestPrefs.naturalScrollDirection) 1f else -1f
                                                val sens = latestPrefs.scrollSensitivity
                                                if (abs(cDelta.x) > abs(cDelta.y) * 1.35f) {
                                                    scrollAccumX += cDelta.x * dir * sens
                                                    val stepPx = 14f * dpPx
                                                    if (abs(scrollAccumX) >= stepPx) {
                                                        val steps = (scrollAccumX / stepPx).toInt()
                                                        scrollAccumX -= steps * stepPx
                                                        session.sendMouseHorizontalWheel(steps * 45)
                                                    }
                                                } else {
                                                    scrollAccumY += cDelta.y * dir * sens
                                                    val stepPx = 10f * dpPx
                                                    if (abs(scrollAccumY) >= stepPx) {
                                                        val steps = (scrollAccumY / stepPx).toInt()
                                                        scrollAccumY -= steps * stepPx
                                                        session.sendMouseWheel(steps * 45)
                                                    }
                                                }
                                            }
                                        }
                                        active.forEach { it.consume() }
                                    }
                                    prevTwoCentroid = centroid
                                    prevTwoSpan = span
                                }
                                // ---- 3-FINGER & 4-FINGER GESTURES ----
                                else if (active.size >= 3) {
                                    if (isLeftDragging) forceReleaseDragIfNeeded()
                                    val cx = active.map { it.position.x }.average().toFloat()
                                    val cy = active.map { it.position.y }.average().toFloat()
                                    val curC = Offset(cx, cy)
                                    val startC = multiStartCentroid ?: curC.also { multiStartCentroid = it }
                                    multiLastCentroid = curC
                                    val dx = curC.x - startC.x
                                    val dy = curC.y - startC.y

                                    if (!multiSwipeFired) {
                                        if (maxPointers == 3 && hypot(dx, dy) >= threeFingerSwipePx) {
                                            multiSwipeFired = true
                                            if (!viewOnly) {
                                                if (abs(dy) >= abs(dx)) {
                                                    if (dy < 0f) {
                                                        // 3-finger swipe up: All Windows / Mission Control
                                                        if (latestIsMac) session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL), WindowsVirtualKey.UP)
                                                        else session.sendKeyCombo(listOf(WindowsVirtualKey.LEFT_WIN), WindowsVirtualKey.TAB)
                                                    } else {
                                                        // 3-finger swipe down: Show Desktop
                                                        if (latestIsMac) session.sendKeyCombo(emptyList(), 0x7Au)
                                                        else session.sendKeyCombo(listOf(WindowsVirtualKey.LEFT_WIN), 0x44u)
                                                    }
                                                } else {
                                                    // 3-finger swipe left/right: Switch Window / Virtual Desktop
                                                    if (latestIsMac) {
                                                        val arrow = if (dx < 0f) WindowsVirtualKey.RIGHT else WindowsVirtualKey.LEFT
                                                        session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL), arrow)
                                                    } else {
                                                        val arrow = if (dx < 0f) WindowsVirtualKey.RIGHT else WindowsVirtualKey.LEFT
                                                        session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL, WindowsVirtualKey.LEFT_WIN), arrow)
                                                    }
                                                }
                                                if (latestPrefs.hapticFeedbackEnabled) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            }
                                        } else if (maxPointers >= 4 && dy >= fourFingerDownPx && abs(dy) > abs(dx)) {
                                            multiSwipeFired = true
                                            resetZoomAndPan()
                                            session.showToast("已还原缩放与视野")
                                            if (latestPrefs.hapticFeedbackEnabled) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        }
                                    }
                                    active.forEach { it.consume() }
                                }
                            }
                        } finally {
                            holdJob?.cancel()
                            // CRITICAL RULE #9: NEVER drop left-up release even if canvas became locked mid-drag!
                            if (isLeftDragging) {
                                forceReleaseDragIfNeeded()
                            }

                            val durationMs = SystemClock.elapsedRealtime() - downTimeMs

                            // Pan inertia on release
                            if (isSingleFingerPanning) {
                                launchPanInertia(singlePanVelocity, lastPanSampleMs)
                            } else if (twoFingerDidPan) {
                                launchPanInertia(twoFingerPanVelocity, lastPanSampleMs)
                            }

                            // Handle taps only if canvas was not dismissed/locked
                            if (!latestDrawerOpen && !rightClickLongPressFired && !secondaryQuickClickConsumed && !multiSwipeFired) {
                                when {
                                    maxPointers == 1 && primaryMoved < moveSlopPx && durationMs < 420L -> {
                                        if (viewOnly) {
                                            session.showToast("当前为仅观看模式，点顶部「仅观看」可恢复操控")
                                        } else {
                                            if (mode == TouchInteractionMode.DIRECT_TOUCH) {
                                                val (nx, ny) = screenToNormalized(latestPrimaryPos.x, latestPrimaryPos.y)
                                                cursorX = nx
                                                cursorY = ny
                                                session.sendMouseMove(nx, ny)
                                            }
                                            session.sendMouseLeftClick(cursorX, cursorY)
                                            emitClickRipple(
                                                CursorRippleKind.LEFT,
                                                if (mode == TouchInteractionMode.DIRECT_TOUCH) latestPrimaryPos else cursorScreenOffset()
                                            )
                                            lastTapMs = SystemClock.elapsedRealtime()
                                        }
                                    }

                                    maxPointers == 2 && twoFingerMoved < secondaryTapSlopPx && durationMs < 380L && !viewOnly -> {
                                        if (mode == TouchInteractionMode.DIRECT_TOUCH) {
                                            val mid = twoFingerFirstCentroid ?: latestPrimaryPos
                                            val (nx, ny) = screenToNormalized(mid.x, mid.y)
                                            cursorX = nx
                                            cursorY = ny
                                            session.sendMouseMove(nx, ny)
                                            session.sendMouseRightClick(nx, ny)
                                            emitClickRipple(CursorRippleKind.RIGHT, mid)
                                        } else {
                                            session.sendMouseRightClick(cursorX, cursorY)
                                            emitClickRipple(CursorRippleKind.RIGHT, cursorScreenOffset())
                                        }
                                    }

                                    maxPointers == 3 && durationMs < 360L && !viewOnly -> {
                                        val mid = multiLastCentroid ?: multiStartCentroid ?: latestPrimaryPos
                                        if (mode == TouchInteractionMode.DIRECT_TOUCH) {
                                            val (nx, ny) = screenToNormalized(mid.x, mid.y)
                                            cursorX = nx
                                            cursorY = ny
                                            session.sendMouseMove(nx, ny)
                                            session.sendMouseMiddleClick(nx, ny)
                                            emitClickRipple(CursorRippleKind.MIDDLE, mid)
                                        } else {
                                            session.sendMouseMiddleClick(cursorX, cursorY)
                                            emitClickRipple(CursorRippleKind.MIDDLE, cursorScreenOffset())
                                        }
                                    }

                                    maxPointers >= 4 && durationMs < 380L && !viewOnly -> {
                                        showOperationDrawer = false
                                        showKeyboard = !showKeyboard
                                        if (!showKeyboard) keyboardTopRootY = 0f
                                    }
                                }
                            }
                        }
                    }
                }
        )

        // =====================================================================
        // LAYER 1C: 0ms Single-Pointer Cursor Overlay (§7.3)
        // =====================================================================
        val forceShowRemoteCursor = !isViewOnly && (
            state.isSingleCursorModeActive ||
                state.remoteCursorEmbeddedInVideo == false ||
                (!state.isMacHost && state.remoteCursorEmbeddedInVideo != true)
            )
        val showLocalCursorArrow = state.phase is SessionPhase.Connected && when (prefs.touchInteractionMode) {
            TouchInteractionMode.TRACKPAD -> prefs.showLocalTrackpadCursor || forceShowRemoteCursor
            TouchInteractionMode.DIRECT_TOUCH -> forceShowRemoteCursor && state.remoteCursorVisual.isVisible
        }
        if (showLocalCursorArrow || clickRipple != null) {
            RemoteCursorOverlay(
                visual = if (showLocalCursorArrow) state.remoteCursorVisual else state.remoteCursorVisual.copy(isVisible = false),
                screenPositionPx = cursorScreenOffset(),
                videoDisplayScale = videoDisplayScale,
                cursorScale = prefs.cursorScale,
                isDragging = isLeftDragging,
                clickRipple = clickRipple
            )
        }

        // =====================================================================
        // LAYER 2: Floating Draggable Mouse 4-Key Assist (BOTH Trackpad & Direct Touch!)
        // =====================================================================
        val showFloatingMouseKeys = !isViewOnly &&
            state.phase is SessionPhase.Connected &&
            prefs.showVirtualMouseControls &&
            !showKeyboard &&
            !showOperationDrawer

        if (showFloatingMouseKeys) {
            FloatingMouseAssistOverlay(
                layout = prefs.virtualMouseLayout,
                hapticEnabled = prefs.hapticFeedbackEnabled,
                naturalScroll = prefs.naturalScrollDirection,
                scrollSensitivity = prefs.scrollSensitivity,
                bottomChromeInsetPx = bottomChromeInsetPx,
                topSafeInsetPx = topSafeInsetPx,
                onLayoutChanged = { newLayout ->
                    coordinator.preferences.update { it.copy(virtualMouseLayout = newLayout) }
                },
                onLeftClick = {
                    session.sendMouseLeftClick(cursorX, cursorY)
                    emitClickRipple(CursorRippleKind.LEFT, cursorScreenOffset())
                },
                onRightClick = {
                    session.sendMouseRightClick(cursorX, cursorY)
                    emitClickRipple(CursorRippleKind.RIGHT, cursorScreenOffset())
                },
                onMiddleClick = {
                    session.sendMouseMiddleClick(cursorX, cursorY)
                    emitClickRipple(CursorRippleKind.MIDDLE, cursorScreenOffset())
                },
                onScrollDelta = { delta -> session.sendMouseWheel(delta) }
            )
        }

        // =====================================================================
        // LAYER 3: Top-Left Signal HUD + Independent Status Capsules + Toast (§3)
        // =====================================================================
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 6.dp, start = 12.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val rtt = state.latencyMs
            val sigColor = latencyIndicatorColor(rtt)
            val barCount = when {
                rtt == null -> 3
                rtt < 100 -> 3
                rtt < 200 -> 2
                else -> 1
            }
            val routeColor = routeBadgeTintColor(state.routeBadge)

            // Main Signal HUD Pill (Default collapsed; tap to expand/collapse)
            Surface(
                color = Color(0xFF1A1B1E).copy(alpha = 0.84f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showExpandedHud = !showExpandedHud }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = if (showExpandedHud) 9.dp else 7.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 3-bar vertical signal meter strictly driven by real RTT
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(sigColor)
                        )
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(8.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(if (barCount >= 2) sigColor else Color.White.copy(alpha = 0.25f))
                        )
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(11.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(if (barCount >= 3) sigColor else Color.White.copy(alpha = 0.25f))
                        )
                    }

                    if (showExpandedHud) {
                        Text(
                            text = state.targetDeviceName.ifBlank { "ArcDeck" },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = routeColor.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            Text(
                                text = state.routeBadge.shortLabel,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = routeColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                        if (rtt != null) {
                            Text(
                                text = "${rtt}ms",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                                color = sigColor
                            )
                        }
                        Text(
                            text = "·",
                            fontSize = 11.sp,
                            color = Color.White.copy(alpha = 0.40f)
                        )
                        Text(
                            text = "${state.activeCodecName} ${state.currentFps}fps ${String.format("%.1f", state.bandwidthMbps)}M",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    } else {
                        Text(
                            text = state.routeBadge.compactLabel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = routeColor
                        )
                    }
                }
            }

            // Independent Right-Side Status Pills (Always visible even when HUD is collapsed!)
            if (isViewOnly) {
                TopStatusCapsule(
                    text = "仅观看",
                    bgColor = Color(0xFF3380FF).copy(alpha = 0.90f),
                    textColor = Color.White,
                    onClick = {
                        coordinator.setViewOnlySession(false)
                        session.showToast("已恢复远控操作")
                    }
                )
            }

            if (state.privacyScreenEnabled) {
                TopStatusCapsule(
                    text = "隐私黑屏中",
                    bgColor = Color(0xFF8B5CF6).copy(alpha = 0.88f),
                    textColor = Color.White,
                    onClick = { session.togglePrivacyScreen() }
                )
            }

            if (state.isVoiceUplinkActive) {
                Surface(
                    color = (if (state.voiceUplinkMuted) Color(0xFFFF9500) else Color(0xFF34C759)).copy(alpha = 0.88f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { session.setVoiceUplinkMuted(!state.voiceUplinkMuted) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = if (state.voiceUplinkMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (state.voiceUplinkMuted) "静音" else "通话中",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }
            }

            if (isLeftDragging) {
                TopStatusCapsule(
                    text = "拖拽中",
                    bgColor = Color(0xFF3380FF).copy(alpha = 0.85f),
                    textColor = Color.White,
                    onClick = { forceReleaseDragIfNeeded() }
                )
            }

            if (zoomScale > 1.05f) {
                Surface(
                    color = Color.Black.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { resetZoomAndPan() }
                ) {
                    Text(
                        text = "${String.format("%.1f", zoomScale)}× 还原",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Floating Capsule Toast (§3.2)
        AnimatedVisibility(
            visible = state.toastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 46.dp)
        ) {
            state.toastMessage?.let { msg ->
                Surface(
                    color = Color(0xFF1F2024).copy(alpha = 0.88f),
                    shape = CircleShape,
                    border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // =====================================================================
        // LAYER 4: Bottom Chrome Stack (Scrim for Drawer ONLY + Drawer/Keyboard + 4-Icon Bar)
        // =====================================================================
        if (showOperationDrawer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { dismissDrawerWithGuard() }
                    )
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            val drawerMaxHeight = if (isLandscape) this@BoxWithConstraints.maxHeight * 0.68f else this@BoxWithConstraints.maxHeight * 0.60f

            // Inline Slide-Up Operation Drawer (flush directly above 4-icon bar)
            AnimatedVisibility(
                visible = showOperationDrawer,
                enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = 460f)) { it } + fadeIn(),
                exit = slideOutVertically(spring(dampingRatio = 0.90f, stiffness = 520f)) { it } + fadeOut()
            ) {
                RemoteOperationDrawerPanel(
                    coordinator = coordinator,
                    state = state,
                    prefs = prefs,
                    isLandscape = isLandscape,
                    isViewOnly = isViewOnly,
                    showExpandedHud = showExpandedHud,
                    drawerOpenEpoch = drawerOpenEpoch,
                    maxHeight = drawerMaxHeight,
                    onToggleExpandedHud = { showExpandedHud = it },
                    onResetZoom = { resetZoomAndPan() },
                    onRequestVoiceToggle = { handleVoiceToggle() },
                    onOpenFileTransfer = {
                        dismissDrawerWithGuard()
                        showFileTransfer = true
                    },
                    onOpenPortForward = {
                        dismissDrawerWithGuard()
                        showPortForward = true
                    },
                    onOpenShortcutManager = {
                        dismissDrawerWithGuard()
                        showShortcutManager = true
                    },
                    onDisconnect = {
                        showOperationDrawer = false
                        coordinator.exitRemoteSession()
                    },
                    onDismiss = { dismissDrawerWithGuard() }
                )
            }

            // Unified 3-Tab Keyboard Bar (NO scrim over canvas above!)
            if (showKeyboard) {
                RemoteKeyboardBar(
                    shortcuts = prefs.customShortcuts,
                    isMacHost = state.isMacHost,
                    hostSupportsUnicodeText = state.hostSupportsUnicodeText,
                    imePreferDirectInput = prefs.imePreferDirectInput,
                    macMapsCtrlToCmd = prefs.macHostMapsControlToCommand,
                    hapticEnabled = prefs.hapticFeedbackEnabled,
                    onToggleImePreferDirect = {
                        val next = !prefs.imePreferDirectInput
                        coordinator.preferences.update { it.copy(imePreferDirectInput = next) }
                        session.showToast(if (next) "已切换为 ASCII 直输模式" else "已切换为剪贴板同步发送")
                    },
                    onToggleMacCtrlToCmd = {
                        val next = !prefs.macHostMapsControlToCommand
                        coordinator.preferences.update { it.copy(macHostMapsControlToCommand = next) }
                        session.showToast(if (next) "已开启 Mac ⌘ 映射" else "已关闭 Mac ⌘ 映射")
                    },
                    onSendText = { session.sendTextDirect(it) },
                    onSendKeyDown = { session.sendKeyDown(it) },
                    onSendKeyUp = { session.sendKeyUp(it) },
                    onSendKeyCombo = { mods, vk -> session.sendKeyCombo(mods, vk) },
                    onReleaseAllManualKeys = { session.releaseAllTrackedKeys(includeAutomated = false) },
                    onDeleteShortcut = { item ->
                        coordinator.preferences.update { p ->
                            p.copy(customShortcuts = p.customShortcuts.filterNot { it.id == item.id })
                        }
                    },
                    onOpenShortcutManager = { showShortcutManager = true },
                    onOcclusionTopYChanged = { topY -> keyboardTopRootY = topY },
                    onClose = {
                        showKeyboard = false
                        keyboardTopRootY = 0f
                    }
                )
            }

            // Persistent 4-Icon Dark Bottom Bar (stays visible during reconnect if drawer is open!)
            if (showBottomBar) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0A0A0D))
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.6.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (isLandscape) 6.dp else 9.dp, bottom = if (isLandscape) 6.dp else 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PersistentBottomBarItem(
                            title = "展开所有窗口",
                            glyph = PersistentBarGlyph.ALL_WINDOWS,
                            active = false,
                            compact = isLandscape,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isViewOnly) {
                                session.showToast("当前为仅观看模式")
                            } else if (state.isMacHost) {
                                session.sendKeyCombo(listOf(WindowsVirtualKey.CONTROL), WindowsVirtualKey.UP)
                            } else {
                                session.sendKeyCombo(listOf(WindowsVirtualKey.LEFT_WIN), WindowsVirtualKey.TAB)
                            }
                        }
                        PersistentBottomBarItem(
                            title = "显示桌面",
                            glyph = PersistentBarGlyph.SHOW_DESKTOP,
                            active = false,
                            compact = isLandscape,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isViewOnly) {
                                session.showToast("当前为仅观看模式")
                            } else if (state.isMacHost) {
                                session.sendKeyCombo(emptyList(), 0x7Au)
                            } else {
                                session.sendKeyCombo(listOf(WindowsVirtualKey.LEFT_WIN), 0x44u)
                            }
                        }
                        PersistentBottomBarItem(
                            title = "键盘",
                            glyph = PersistentBarGlyph.KEYBOARD,
                            active = showKeyboard,
                            compact = isLandscape,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isViewOnly) {
                                session.showToast("当前为仅观看模式")
                            } else {
                                showOperationDrawer = false
                                showKeyboard = true
                            }
                        }
                        PersistentBottomBarItem(
                            title = "操作",
                            glyph = PersistentBarGlyph.OPERATIONS,
                            active = showOperationDrawer,
                            compact = isLandscape,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (showOperationDrawer) {
                                dismissDrawerWithGuard()
                            } else {
                                openDrawerSafely()
                            }
                        }
                    }
                }
            }
        }

        // =====================================================================
        // LAYER 5: Connecting / Disconnected Overlay (Hidden while Password/Trust Sheet is open!)
        // =====================================================================
        val hasBlockingSheet = state.pendingPasswordPrompt != null || state.pendingTrustPrompt != null
        if (!hasBlockingSheet) {
            when (val phase = state.phase) {
                is SessionPhase.Connecting -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(InterDeskBg.copy(alpha = if (showOperationDrawer) 0.45f else 0.88f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.padding(28.dp)
                        ) {
                            CircularProgressIndicator(color = InterDeskAccent)
                            Text(
                                text = if (state.isHostUpdating) {
                                    "${state.targetDeviceName.ifBlank { "远端主机" }} · 正在更新"
                                } else {
                                    state.targetDeviceName.ifBlank { "正在连接远程桌面" }
                                },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = InterDeskTextPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = phase.status,
                                fontSize = 13.sp,
                                color = InterDeskTextSecondary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            if (state.isHostUpdating) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(
                                        onClick = { session.triggerImmediateUpdateReconnect() },
                                        colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("立即重连")
                                    }
                                    OutlinedButton(onClick = { coordinator.exitRemoteSession() }) {
                                        Text("退出远控")
                                    }
                                }
                            } else {
                                OutlinedButton(onClick = { coordinator.exitRemoteSession() }) {
                                    Text("取消连接")
                                }
                            }
                        }
                    }
                }

                is SessionPhase.Disconnected -> {
                    if (!showOperationDrawer) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(InterDeskBg.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(28.dp)
                            ) {
                                Text(
                                    text = "连接已断开",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InterDeskTextPrimary
                                )
                                Text(
                                    text = phase.reason ?: "与远端主机的会话已结束",
                                    fontSize = 13.sp,
                                    color = InterDeskTextSecondary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(
                                        onClick = { session.reconnectLastSession() },
                                        colors = ButtonDefaults.buttonColors(containerColor = InterDeskAccent)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("重新连接")
                                    }
                                    OutlinedButton(onClick = { coordinator.exitRemoteSession() }) {
                                        Text("返回列表")
                                    }
                                }
                            }
                        }
                    }
                }

                else -> Unit
            }
        }
    }

    // =========================================================================
    // LAYER 6: Modal Sheets & Confirmations
    // =========================================================================
    if (showFileTransfer) {
        FileTransferSheet(
            client = session.fileTransferClient,
            onDismiss = { showFileTransfer = false }
        )
    }

    if (showPortForward) {
        PortForwardSheet(
            manager = session.portForwardManager,
            onDismiss = { showPortForward = false }
        )
    }

    if (showShortcutManager) {
        CustomShortcutManagerSheet(
            shortcuts = prefs.customShortcuts,
            isMacHost = state.isMacHost,
            macMapsCtrlToCmd = prefs.macHostMapsControlToCommand,
            onAddShortcut = { newItem ->
                coordinator.preferences.update { p -> p.copy(customShortcuts = p.customShortcuts + newItem) }
                session.showToast("已添加快捷键「${newItem.title}」")
            },
            onDeleteShortcut = { item ->
                coordinator.preferences.update { p ->
                    p.copy(customShortcuts = p.customShortcuts.filterNot { it.id == item.id })
                }
            },
            onResetDefaults = {
                coordinator.preferences.update { p -> p.copy(customShortcuts = CustomShortcutItem.defaultItems()) }
                session.showToast("已恢复默认快捷键")
            },
            onTestShortcut = { mods, vk -> session.sendKeyCombo(mods, vk) },
            onDismiss = { showShortcutManager = false }
        )
    }

    state.pendingPasswordPrompt?.let { prompt ->
        RemotePasswordPromptSheet(
            prompt = prompt,
            onSubmit = { pwd, remember -> session.submitPasswordPrompt(pwd, remember) },
            onCancel = { session.submitPasswordPrompt(null, false) }
        )
    }

    state.pendingTrustPrompt?.let { trustPrompt ->
        RemoteTrustChangedSheet(
            prompt = trustPrompt,
            onAccept = { session.submitTrustPrompt(true) },
            onReject = { session.submitTrustPrompt(false) }
        )
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            containerColor = Color(0xFF1C1E24),
            title = { Text("断开远程连接", color = Color.White) },
            text = { Text("确定要断开与「${state.targetDeviceName}」的远程桌面连接吗？", color = Color.White.copy(alpha = 0.78f)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = InterDeskRed),
                    onClick = {
                        showDisconnectConfirm = false
                        coordinator.exitRemoteSession()
                    }
                ) { Text("断开") }
            },
            dismissButton = { TextButton(onClick = { showDisconnectConfirm = false }) { Text("继续控制") } }
        )
    }
}

@Composable
private fun TopStatusCapsule(
    text: String,
    bgColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

// =========================================================================
// Modern Dark Graphite Password Input BottomSheet (§8.2)
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemotePasswordPromptSheet(
    prompt: PendingPasswordPrompt,
    onSubmit: (String, Boolean) -> Unit,
    onCancel: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pwd by remember(prompt) { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var rememberPwd by remember { mutableStateOf(true) }
    var isFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(prompt) {
        delay(120L)
        runCatching { focusRequester.requestFocus() }
    }

    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState,
        containerColor = Color(0xFF17181D),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.18f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(top = 6.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 52x52 blue gradient lock badge
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }

            Text(
                text = "输入连接密码",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            // Device capsule pill
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xFF202229))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(InterDeskGreen)
                )
                Text(
                    text = "${prompt.deviceName} · ${prompt.targetLabel}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White.copy(alpha = 0.80f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Error banner (only when errorMessage != null)
            prompt.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFFF3B30).copy(alpha = 0.14f))
                        .border(0.8.dp, Color(0xFFFF3B30).copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = Color(0xFFFF453A),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = err,
                        fontSize = 12.5.sp,
                        color = Color(0xFFFF6961)
                    )
                }
            }

            // Focused-ring password slot (50dp height, 13dp radius, #202229)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color(0xFF202229))
                    .border(
                        width = if (isFocused) 1.2.dp else 0.8.dp,
                        color = if (isFocused) Color(0xFF388AFF) else Color.White.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(13.dp)
                    )
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (pwd.isEmpty()) {
                        Text(
                            text = "请输入远控访问密码",
                            fontSize = 14.5.sp,
                            color = Color.White.copy(alpha = 0.36f)
                        )
                    }
                    BasicTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        cursorBrush = SolidColor(Color(0xFF388AFF)),
                        visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (pwd.isNotEmpty()) onSubmit(pwd, rememberPwd) }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { isFocused = it.isFocused }
                    )
                }
                IconButton(onClick = { showPwd = !showPwd }) {
                    Icon(
                        imageVector = if (showPwd) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showPwd) "隐藏密码" else "显示密码",
                        tint = Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Remember password row (#202229, 13dp radius)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color(0xFF202229))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "记住此设备密码",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassSwitch(
                    checked = rememberPwd,
                    onCheckedChange = { rememberPwd = it },
                    surroundingColor = Color(0xFF202229),
                    activeTrackColor = Color(0xFF3380FF)
                )
            }

            // Full-width primary button (48dp height, 13dp radius)
            Button(
                onClick = { onSubmit(pwd, rememberPwd) },
                enabled = pwd.isNotEmpty(),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF3380FF),
                    disabledContainerColor = Color.White.copy(alpha = 0.12f),
                    contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("连接", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
            }

            TextButton(onClick = onCancel) {
                Text("取消连接", fontSize = 14.sp, color = Color.White.copy(alpha = 0.62f))
            }
        }
    }
}

// =========================================================================
// Certificate Fingerprint Change Warning Sheet (ONLY on mismatch! §8.3)
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteTrustChangedSheet(
    prompt: PendingTrustPrompt,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onReject,
        sheetState = sheetState,
        containerColor = Color(0xFF17181D),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Color(0xFFFF3B30).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = Color(0xFFFF453A), modifier = Modifier.size(26.dp))
            }
            Text("设备证书指纹已变更", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(
                text = "「${prompt.deviceName}」(${prompt.targetLabel}) 的安全指纹与历史记录不一致。若对方重装了系统或重建证书可继续信任，否则请取消连接。",
                fontSize = 12.5.sp,
                color = Color.White.copy(alpha = 0.72f)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF202229))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("原指纹", fontSize = 11.sp, color = Color.White.copy(alpha = 0.50f))
                Text(prompt.expectedFingerprint, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color.White.copy(alpha = 0.85f))
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                Text("新指纹", fontSize = 11.sp, color = Color(0xFFFF6961))
                Text(prompt.actualFingerprint, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFFF6961))
            }
            Button(
                onClick = onAccept,
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF3B30)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("更新信任并继续连接", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            TextButton(onClick = onReject) {
                Text("取消连接", fontSize = 14.sp, color = Color.White.copy(alpha = 0.68f))
            }
        }
    }
}

// =========================================================================
// Persistent 4-Icon Bottom Bar Thin-Stroke SF-Symbol Vector Glyphs
// =========================================================================

private enum class PersistentBarGlyph {
    ALL_WINDOWS, SHOW_DESKTOP, KEYBOARD, OPERATIONS
}

@Composable
private fun PersistentBottomBarGlyphIcon(
    glyph: PersistentBarGlyph,
    tint: Color,
    contentDesc: String,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier.semantics { contentDescription = contentDesc }
    ) {
        val w = size.width
        val h = size.height
        val sw = (w * 0.082f).coerceAtLeast(1.35.dp.toPx())
        val stroke = Stroke(width = sw, cap = StrokeCap.Round)

        when (glyph) {
            PersistentBarGlyph.ALL_WINDOWS -> {
                val pad = w * 0.08f
                val gap = w * 0.14f
                val cell = (w - pad * 2f - gap) / 2f
                val cr = CornerRadius(cell * 0.24f, cell * 0.24f)
                listOf(
                    Offset(pad, pad),
                    Offset(pad + cell + gap, pad),
                    Offset(pad, pad + cell + gap),
                    Offset(pad + cell + gap, pad + cell + gap)
                ).forEach { topLeft ->
                    drawRoundRect(
                        color = tint,
                        topLeft = topLeft,
                        size = Size(cell, cell),
                        cornerRadius = cr,
                        style = stroke
                    )
                }
            }

            PersistentBarGlyph.SHOW_DESKTOP -> {
                val top = h * 0.13f
                val boxH = h * 0.74f
                val left = w * 0.05f
                val boxW = w * 0.90f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = stroke
                )
                val dotY = top + boxH * 0.26f
                val dotR = w * 0.042f
                listOf(0.22f, 0.35f, 0.48f).forEach { frac ->
                    drawCircle(color = tint, radius = dotR, center = Offset(left + boxW * frac, dotY))
                }
            }

            PersistentBarGlyph.KEYBOARD -> {
                val top = h * 0.16f
                val boxH = h * 0.68f
                val left = w * 0.04f
                val boxW = w * 0.92f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                    style = stroke
                )
                val dotR = w * 0.040f
                val row1Y = top + boxH * 0.28f
                val row2Y = top + boxH * 0.52f
                listOf(0.18f, 0.34f, 0.50f, 0.66f, 0.82f).forEach { frac ->
                    drawCircle(tint, dotR, Offset(left + boxW * frac, row1Y))
                }
                listOf(0.22f, 0.36f, 0.50f, 0.64f, 0.78f).forEach { frac ->
                    drawCircle(tint, dotR, Offset(left + boxW * frac, row2Y))
                }
                val spaceY = top + boxH * 0.76f
                drawLine(
                    color = tint,
                    start = Offset(left + boxW * 0.28f, spaceY),
                    end = Offset(left + boxW * 0.72f, spaceY),
                    strokeWidth = sw * 1.05f,
                    cap = StrokeCap.Round
                )
            }

            PersistentBarGlyph.OPERATIONS -> {
                val pad = w * 0.07f
                val side = w - pad * 2f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(pad, pad),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(side * 0.22f, side * 0.22f),
                    style = stroke
                )
                val y1 = pad + side * 0.35f
                val y2 = pad + side * 0.65f
                val xL = pad + side * 0.20f
                val xR = pad + side * 0.80f
                val knob1X = pad + side * 0.62f
                val knob2X = pad + side * 0.38f
                val knobR = side * 0.095f
                val lineW = sw * 0.92f
                drawLine(tint, Offset(xL, y1), Offset(knob1X - knobR, y1), strokeWidth = lineW, cap = StrokeCap.Round)
                drawLine(tint, Offset(knob1X + knobR, y1), Offset(xR, y1), strokeWidth = lineW, cap = StrokeCap.Round)
                drawCircle(tint, knobR, Offset(knob1X, y1), style = Stroke(width = lineW))
                drawLine(tint, Offset(xL, y2), Offset(knob2X - knobR, y2), strokeWidth = lineW, cap = StrokeCap.Round)
                drawLine(tint, Offset(knob2X + knobR, y2), Offset(xR, y2), strokeWidth = lineW, cap = StrokeCap.Round)
                drawCircle(tint, knobR, Offset(knob2X, y2), style = Stroke(width = lineW))
            }
        }
    }
}

@Composable
private fun PersistentBottomBarItem(
    title: String,
    glyph: PersistentBarGlyph,
    active: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tint = if (active) Color(0xFF3D8FFF) else Color.White.copy(alpha = 0.86f)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        if (compact) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PersistentBottomBarGlyphIcon(
                    glyph = glyph,
                    tint = tint,
                    contentDesc = title,
                    modifier = Modifier.size(17.dp)
                )
                Text(text = title, fontSize = 11.5.sp, color = tint, fontWeight = FontWeight.Medium)
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PersistentBottomBarGlyphIcon(
                    glyph = glyph,
                    tint = tint,
                    contentDesc = title,
                    modifier = Modifier.size(21.dp)
                )
                Text(text = title, fontSize = 10.5.sp, color = tint, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}
