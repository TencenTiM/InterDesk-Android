package com.interdesk.android.viewer.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.ui.theme.InterDeskSurface
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import com.interdesk.android.viewer.ui.theme.LocalInterDeskColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared 3D Snell-law crystal liquid glass pill AGSL shader for iOS 26 switches & segmented controls.
 * Samples RAW unblurred underlying track graphicsLayer so crisp track edges visibly curve, refract,
 * and catch subtle prismatic specular sheen inside the crystal-clear elongated pill!
 */
private const val LIQUID_CONTROL_DROPLET_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float isDark;
uniform float intensity;

float sdRoundedBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 main(float2 fragCoord) {
    float2 res = max(resolution, float2(4.0, 4.0));
    float2 halfSize = res * 0.5;
    float radius = halfSize.y;
    float2 p = fragCoord - halfSize;

    float d = sdRoundedBox(p, halfSize, radius);
    float distEdge = max(0.0, -d);

    // Sleek crystal bevel along the outer 30% rim of the pill
    float bevelW = max(10.0, res.y * 0.30);
    float t = clamp(distEdge / bevelW, 0.0, 1.0);
    float u = 1.0 - t;

    float eps = 1.0;
    float nx = sdRoundedBox(p + float2(eps, 0.0), halfSize, radius) - sdRoundedBox(p - float2(eps, 0.0), halfSize, radius);
    float ny = sdRoundedBox(p + float2(0.0, eps), halfSize, radius) - sdRoundedBox(p - float2(0.0, eps), halfSize, radius);
    float2 edgeN = normalize(float2(nx, ny) + float2(0.0001, 0.0));

    float uCurved = clamp(pow(max(u, 0.0001), 1.25) * 0.94, 0.0, 0.93);
    float nz = sqrt(max(0.004, 1.0 - uCurved * uCurved));
    float3 N = normalize(float3(edgeN * uCurved, nz));

    // Gentle convex magnification + crisp 3D Snell rim refraction & refined crystal prism dispersion
    float2 magCoord = halfSize + p / (1.0 + 0.14 * intensity);
    float3 I = float3(0.0, 0.0, -1.0);
    float3 rR = refract(I, N, 0.678);
    float3 rG = refract(I, N, 0.658);
    float3 rB = refract(I, N, 0.638);

    float thickness = res.y * 0.68 * intensity;
    float2 dispR = rR.xy * (thickness / max(0.28, -rR.z));
    float2 dispG = rG.xy * (thickness / max(0.28, -rG.z));
    float2 dispB = rB.xy * (thickness / max(0.28, -rB.z));

    float2 uvMin = float2(1.0, 1.0);
    float2 uvMax = res - float2(1.0, 1.0);

    half r = content.eval(clamp(magCoord + dispR, uvMin, uvMax)).r;
    half g = content.eval(clamp(magCoord + dispG, uvMin, uvMax)).g;
    half b = content.eval(clamp(magCoord + dispB, uvMin, uvMax)).b;
    half3 col = half3(r, g, b);

    // Vivid glass clarity
    half luma = dot(col, half3(0.299, 0.587, 0.114));
    col = mix(half3(luma), col, half(1.18));

    float fresnel = pow(clamp(1.0 - nz, 0.0001, 1.0), 1.65);
    float3 H1 = normalize(float3(-0.22, -0.84, 0.50));
    float3 H2 = normalize(float3( 0.22,  0.84, 0.50));
    float specTop = pow(clamp(dot(N, H1), 0.0001, 1.0), 14.0);
    float specBot = pow(clamp(dot(N, H2), 0.0001, 1.0), 14.0);
    float rimLip = smoothstep(0.0, 1.5, distEdge) * (1.0 - smoothstep(1.5, 5.0, distEdge));
    float topMask = smoothstep(-0.25, 0.95, -edgeN.y);
    float botMask = smoothstep(-0.25, 0.95,  edgeN.y);
    float glassBand = smoothstep(0.05, 0.26, t) * (1.0 - smoothstep(0.26, 0.62, t));

    if (isDark > 0.5) {
        col = mix(col * half(0.92), half3(0.20, 0.24, 0.30), half(0.18 * intensity));
        col += half3(0.96, 0.98, 1.0) * half((specTop * 0.64 + specBot * 0.34 + fresnel * 0.24) * intensity);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.55 * topMask + 0.30 * botMask + 0.12) * intensity);
    } else {
        float glaze = mix(0.20, 0.06, smoothstep(0.15, 0.85, u));
        col = mix(col, half3(1.0, 1.0, 1.0), half(glaze * intensity));
        col -= half3(0.05, 0.06, 0.08) * half(glassBand * 0.55 * intensity);
        col += half3(1.0, 1.0, 1.0) * half((specTop * 0.72 + specBot * 0.42 + fresnel * 0.28) * intensity);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.70 * topMask + 0.38 * botMask + 0.15) * intensity);
    }

    return half4(clamp(col, half3(0.0), half3(1.0)), half(1.0));
}
"""

/**
 * Exact iOS 26.5 Liquid Glass Toggle Switch (measured directly from iOS 26.5 Simulator):
 * - Track: 63dp x 28dp pure vivid Apple Green (#34C759) / crisp neutral gray (#CECED2), zero muddy shadows.
 * - Resting thumb: elongated 37dp x 24dp pure white pill (2dp inset).
 * - On press, tap-toggle, or drag: inflates smoothly as a sleek elongated crystal pill (45dp x 32dp,
 *   bulging 2dp above & below the 28dp track) that refracts the vivid green/gray track edges through
 *   real 3D Snell liquid glass!
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    surroundingColor: Color = InterDeskSurface,
    activeTrackColor: Color = Color(0xFF34C759),
    inactiveTrackColor: Color? = null
) {
    val isDark = LocalInterDeskColors.current.isDark
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val slidePos = remember { Animatable(if (checked) 1f else 0f) }
    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var togglePulse by remember { mutableStateOf(false) }
    var lastFramePos by remember { mutableFloatStateOf(if (checked) 1f else 0f) }
    var visualChecked by remember { mutableStateOf(checked) }

    val trackLayer = rememberGraphicsLayer()
    val dropletShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_CONTROL_DROPLET_AGSL) }.getOrNull()
        } else null
    }

    LaunchedEffect(checked, isDragging) {
        if (!isDragging) {
            visualChecked = checked
            val target = if (checked) 1f else 0f
            if (abs(slidePos.value - target) > 0.05f) {
                togglePulse = true
            }
            slidePos.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = 340f
                )
            )
            togglePulse = false
        }
    }

    // Crisp iOS 26 threshold track color transition (never murky olive-gray halfway!)
    val offTrackColor = inactiveTrackColor ?: if (isDark) Color(0xFF4B4D54) else Color(0xFFCECED2)
    val liveTrackColor by animateColorAsState(
        targetValue = if (visualChecked) activeTrackColor else offTrackColor,
        animationSpec = tween(160),
        label = "switchTrackColor"
    )

    val inFlight = abs(slidePos.value - (if (checked) 1f else 0f)) > 0.04f
    val targetGlass = when {
        isDragging -> 1.0f
        isPressed -> 0.96f
        togglePulse || inFlight -> 0.96f
        else -> 0.0f
    }
    val glassIntensity by animateFloatAsState(
        targetValue = targetGlass,
        animationSpec = spring(
            dampingRatio = 0.66f,
            stiffness = 420f
        ),
        label = "switchGlassLift"
    )
    val stretchTarget = ((abs(slidePos.velocity) * 0.040f).coerceIn(0f, 0.16f) +
        if (isDragging) (abs(slidePos.value - lastFramePos) * 0.45f).coerceIn(0f, 0.14f) else 0f)
        .coerceIn(0f, 0.18f)
    val stretchX by animateFloatAsState(
        targetValue = stretchTarget,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 480f),
        label = "switchStretchX"
    )

    // Exact iOS 26.5 measurements: 63x28dp track, 37x24dp resting pill, 45x32dp lifted elongated crystal pill!
    val containerW = 73.dp
    val containerH = 38.dp
    val trackW = 63.dp
    val trackH = 28.dp

    val containerWPx = with(density) { containerW.toPx() }
    val containerHPx = with(density) { containerH.toPx() }
    val trackWPx = with(density) { trackW.toPx() }
    val trackHPx = with(density) { trackH.toPx() }
    val trackLeftPx = (containerWPx - trackWPx) * 0.5f
    val trackTopPx = (containerHPx - trackHPx) * 0.5f

    val restThumbWPx = with(density) { 37.dp.toPx() }
    val restThumbHPx = with(density) { 24.dp.toPx() }
    val insetPx = with(density) { 2.dp.toPx() }

    // Sleek elongated iOS 26 glass pill (45x32dp when lifted — bulges 2dp past track, never turns into a fat circle!)
    val thumbWPx = (restThumbWPx + with(density) { 8.dp.toPx() } * glassIntensity) * (1f + stretchX)
    val thumbHPx = (restThumbHPx + with(density) { 8.dp.toPx() } * glassIntensity) * (1f - stretchX * 0.14f)

    val minCx = trackLeftPx + insetPx + restThumbWPx * 0.5f
    val maxCx = trackLeftPx + trackWPx - insetPx - restThumbWPx * 0.5f
    val thumbCx = minCx + (maxCx - minCx) * slidePos.value.coerceIn(-0.08f, 1.08f)
    val thumbLeftPx = (thumbCx - thumbWPx * 0.5f).coerceIn(0f, (containerWPx - thumbWPx).coerceAtLeast(0f))
    val thumbTopPx = ((containerHPx - thumbHPx) * 0.5f).coerceIn(0f, (containerHPx - thumbHPx).coerceAtLeast(0f))

    Box(
        modifier = modifier
            .width(containerW)
            .height(containerH)
            .semantics {
                role = Role.Switch
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                onClick {
                    onCheckedChange(!checked)
                    true
                }
            }
            .pointerInput(checked) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    var dragged = false
                    var accumX = 0f
                    visualChecked = checked
                    val startPos = slidePos.value
                    val travelPx = (maxCx - minCx).coerceAtLeast(1f)

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        val dx = change.positionChange().x
                        accumX += abs(dx)
                        if (!dragged && accumX > viewConfiguration.touchSlop * 0.35f) {
                            dragged = true
                            isDragging = true
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        if (dragged) {
                            change.consume()
                            val deltaNorm = (change.position.x - down.position.x) / travelPx
                            val raw = startPos + deltaNorm
                            val elastic = when {
                                raw < 0f -> raw * 0.22f
                                raw > 1f -> 1f + (raw - 1f) * 0.22f
                                else -> raw
                            }
                            lastFramePos = slidePos.value
                            scope.launch { slidePos.snapTo(elastic) }
                            val nowOn = elastic >= 0.5f
                            if (nowOn != visualChecked) {
                                visualChecked = nowOn
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    }

                    isPressed = false
                    val newChecked = if (dragged) slidePos.value >= 0.5f else !checked
                    isDragging = false
                    visualChecked = newChecked
                    if (newChecked != checked) {
                        togglePulse = true
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onCheckedChange(newChecked)
                    } else {
                        scope.launch {
                            delay(80)
                            togglePulse = false
                        }
                    }
                    scope.launch {
                        slidePos.animateTo(
                            targetValue = if (newChecked) 1f else 0f,
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 340f)
                        )
                        togglePulse = false
                    }
                }
            }
    ) {
        // LAYER 1: Pure vibrant flat iOS 26 capsule track (recorded for crisp crystal edge refraction!)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    trackLayer.record {
                        this@drawWithContent.drawContent()
                    }
                    drawLayer(trackLayer)
                }
        ) {
            drawRect(color = surroundingColor)
            val trackRadius = CornerRadius(trackHPx * 0.5f, trackHPx * 0.5f)
            drawRoundRect(
                color = liveTrackColor,
                topLeft = Offset(trackLeftPx, trackTopPx),
                size = Size(trackWPx, trackHPx),
                cornerRadius = trackRadius
            )
        }

        // LAYER 2: Sleek elongated 37x24dp white pill -> Morphs into 45x32dp crystal-clear 3D glass pill!
        val thumbWdp = with(density) { thumbWPx.toDp() }
        val thumbHdp = with(density) { thumbHPx.toDp() }

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(thumbLeftPx.roundToInt(), thumbTopPx.roundToInt()) }
                .width(thumbWdp)
                .height(thumbHdp)
                .shadow(
                    elevation = (2.5f + 6.5f * glassIntensity).dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.12f + 0.08f * glassIntensity),
                    spotColor = Color.Black.copy(alpha = 0.18f + 0.10f * glassIntensity)
                )
                .clip(CircleShape)
        ) {
            if (glassIntensity > 0.02f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dropletShader != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            alpha = glassIntensity.coerceIn(0f, 1f)
                            clip = true
                            shape = CircleShape
                            dropletShader.setFloatUniform("resolution", size.width.coerceAtLeast(4f), size.height.coerceAtLeast(4f))
                            dropletShader.setFloatUniform("isDark", if (isDark) 1f else 0f)
                            dropletShader.setFloatUniform("intensity", glassIntensity)
                            renderEffect = AndroidRenderEffect
                                .createRuntimeShaderEffect(dropletShader, "content")
                                .asComposeRenderEffect()
                        }
                        .drawWithContent {
                            translate(left = -thumbLeftPx, top = -thumbTopPx) {
                                drawLayer(trackLayer)
                            }
                        }
                )
            }

            val opaqueRestAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dropletShader != null) {
                (1f - glassIntensity * 0.96f).coerceIn(0f, 1f)
            } else {
                (1f - glassIntensity * 0.35f).coerceIn(0.65f, 1f)
            }
            if (opaqueRestAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.White.copy(alpha = opaqueRestAlpha))
                )
            }

            // Crisp specular glass rim on lifted crystal pill
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val stroke = (0.65.dp + 0.55.dp * glassIntensity).toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.96f),
                            Color(0xFF0F172A).copy(alpha = 0.04f + 0.08f * glassIntensity),
                            Color.White.copy(alpha = 0.45f + 0.42f * glassIntensity)
                        )
                    ),
                    topLeft = Offset(stroke * 0.5f, stroke * 0.5f),
                    size = Size(w - stroke, h - stroke),
                    cornerRadius = CornerRadius(h * 0.5f, h * 0.5f),
                    style = Stroke(width = stroke)
                )
            }
        }
    }
}

/**
 * Exact iOS 26.5 Liquid Glass Segmented Control (measured directly from iOS 26.5 Simulator):
 * - Slim 32dp airy light-gray capsule track (#EEEEEF in light, #24272F in dark) with zero heavy shadows or dividers.
 * - Pure white 28dp pill (2dp inset) at rest; on touch/tap/drag inflates smoothly to 38dp crystal-clear
 *   3D Snell-refracting glass pill (bulging 3dp above & below track) while keeping labels crisp & readable!
 */
@Composable
fun LiquidGlassSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    surroundingColor: Color = InterDeskSurface
) {
    val isDark = LocalInterDeskColors.current.isDark
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val count = options.size.coerceAtLeast(1)
    val clampedSelected = selectedIndex.coerceIn(0, count - 1)

    val indicatorPos = remember { Animatable(clampedSelected.toFloat()) }
    var isPressed by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var tapPulse by remember { mutableStateOf(false) }
    var scrubHover by remember { mutableIntStateOf(clampedSelected) }
    var lastFramePos by remember { mutableFloatStateOf(clampedSelected.toFloat()) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }

    val trackLayer = rememberGraphicsLayer()
    val dropletShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_CONTROL_DROPLET_AGSL) }.getOrNull()
        } else null
    }

    LaunchedEffect(clampedSelected, isScrubbing) {
        if (!isScrubbing) {
            if (abs(indicatorPos.value - clampedSelected.toFloat()) > 0.05f) {
                tapPulse = true
            }
            indicatorPos.animateTo(
                targetValue = clampedSelected.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = 300f
                )
            )
            tapPulse = false
        }
    }

    val currentPos = indicatorPos.value
    val inFlight = abs(currentPos - clampedSelected.toFloat()) > 0.03f
    val targetGlass = when {
        isScrubbing -> 1.0f
        isPressed -> 0.90f
        tapPulse || inFlight -> 0.96f
        else -> 0.0f
    }
    val glassIntensity by animateFloatAsState(
        targetValue = targetGlass,
        animationSpec = spring(
            dampingRatio = 0.64f,
            stiffness = 400f
        ),
        label = "segmentedGlassLift"
    )
    val stretchTarget = ((abs(indicatorPos.velocity) * 0.040f).coerceIn(0f, 0.18f) +
        if (isScrubbing) (abs(currentPos - lastFramePos) * 0.55f).coerceIn(0f, 0.15f) else 0f)
        .coerceIn(0f, 0.20f)
    val stretchX by animateFloatAsState(
        targetValue = stretchTarget,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 480f),
        label = "segmentedStretchX"
    )

    // Exact iOS 26.5 measurements: 32dp track, 28dp resting pill (2dp inset), 38dp lifted glass pill (+3dp bulge!)
    val containerH = 42.dp
    val trackH = 32.dp
    val containerHPx = with(density) { containerH.toPx() }
    val trackHPx = with(density) { trackH.toPx() }
    val trackTopPx = (containerHPx - trackHPx) * 0.5f
    val insetPx = with(density) { 2.dp.toPx() }

    val safeContainerW = containerWidthPx.coerceAtLeast(1f)
    val innerTrackW = (safeContainerW - insetPx * 2f).coerceAtLeast(1f)
    val slotW = innerTrackW / count

    val restPillH = trackHPx - insetPx * 2f
    val pillW = (slotW * (1f + 0.03f * glassIntensity + stretchX)).coerceAtMost(safeContainerW)
    val pillH = (restPillH + with(density) { 10.dp.toPx() } * glassIntensity) * (1f - stretchX * 0.12f)

    val rawCx = insetPx + slotW * (currentPos + 0.5f)
    val minCx = insetPx + pillW * 0.48f
    val maxCx = (safeContainerW - insetPx - pillW * 0.48f).coerceAtLeast(minCx)
    val pillCx = rawCx.coerceIn(minCx, maxCx)
    val pillLeft = (pillCx - pillW * 0.5f).coerceIn(0f, (safeContainerW - pillW).coerceAtLeast(0f))
    val pillTop = ((containerHPx - pillH) * 0.5f).coerceIn(0f, (containerHPx - pillH).coerceAtLeast(0f))

    val trackBgColor = if (isDark) Color(0xFF24272F) else Color(0xFFEEEEEF)
    val restingPillColor = if (isDark) Color(0xFF393E4A) else Color.White

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(containerH)
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
            .pointerInput(options, clampedSelected) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val totalW = size.width.toFloat().coerceAtLeast(1f)
                    val trackInner = (totalW - insetPx * 2f).coerceAtLeast(1f)
                    val sW = trackInner / count

                    fun xToContinuous(x: Float): Float {
                        val raw = ((x - insetPx) / sW) - 0.5f
                        return when {
                            raw < 0f -> raw * 0.22f
                            raw > (count - 1).toFloat() -> (count - 1).toFloat() + (raw - (count - 1).toFloat()) * 0.22f
                            else -> raw
                        }
                    }

                    fun xToIdx(x: Float): Int = (((x - insetPx) / sW).toInt()).coerceIn(0, count - 1)

                    isPressed = true
                    var dragged = false
                    var accumX = 0f
                    var lastX = down.position.x
                    scrubHover = xToIdx(down.position.x)

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        accumX += abs(change.positionChange().x)
                        lastX = change.position.x
                        if (!dragged && accumX > viewConfiguration.touchSlop * 0.4f) {
                            dragged = true
                            isScrubbing = true
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        if (dragged) {
                            change.consume()
                            val pos = xToContinuous(lastX)
                            lastFramePos = indicatorPos.value
                            scope.launch { indicatorPos.snapTo(pos) }
                            val hover = pos.roundToInt().coerceIn(0, count - 1)
                            if (hover != scrubHover) {
                                scrubHover = hover
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    }

                    isPressed = false
                    val finalIdx = if (dragged) {
                        indicatorPos.value.roundToInt().coerceIn(0, count - 1)
                    } else {
                        xToIdx(lastX)
                    }
                    isScrubbing = false

                    if (finalIdx != clampedSelected) {
                        tapPulse = true
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelect(finalIdx)
                    } else {
                        scope.launch {
                            delay(80)
                            tapPulse = false
                        }
                    }
                    scope.launch {
                        indicatorPos.animateTo(
                            targetValue = finalIdx.toFloat(),
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 300f)
                        )
                        tapPulse = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // LAYER 1: Clean airy iOS 26.5 #EEEEEF capsule track (no murky gradient, no dividers!)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    trackLayer.record {
                        this@drawWithContent.drawContent()
                    }
                    drawLayer(trackLayer)
                }
        ) {
            val w = size.width
            drawRect(color = surroundingColor)
            val trackR = CornerRadius(trackHPx * 0.5f, trackHPx * 0.5f)
            drawRoundRect(
                color = trackBgColor,
                topLeft = Offset(0f, trackTopPx),
                size = Size(w, trackHPx),
                cornerRadius = trackR
            )
        }

        // LAYER 2: Crisp pure-white 28dp resting pill -> Morphs into 38dp crystal-clear 3D glass pill!
        if (containerWidthPx > 1f) {
            val pillWdp = with(density) { pillW.toDp() }
            val pillHdp = with(density) { pillH.toDp() }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(pillLeft.roundToInt(), pillTop.roundToInt()) }
                    .width(pillWdp)
                    .height(pillHdp)
                    .shadow(
                        elevation = (1.5f + 7.5f * glassIntensity).dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.42f else (0.08f + 0.08f * glassIntensity)),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.52f else (0.12f + 0.10f * glassIntensity))
                    )
                    .clip(CircleShape)
            ) {
                if (glassIntensity > 0.02f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dropletShader != null) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                alpha = glassIntensity.coerceIn(0f, 1f)
                                clip = true
                                shape = CircleShape
                                dropletShader.setFloatUniform("resolution", size.width.coerceAtLeast(4f), size.height.coerceAtLeast(4f))
                                dropletShader.setFloatUniform("isDark", if (isDark) 1f else 0f)
                                dropletShader.setFloatUniform("intensity", glassIntensity)
                                renderEffect = AndroidRenderEffect
                                    .createRuntimeShaderEffect(dropletShader, "content")
                                    .asComposeRenderEffect()
                            }
                            .drawWithContent {
                                translate(left = -pillLeft, top = -pillTop) {
                                    drawLayer(trackLayer)
                                }
                            }
                    )
                }

                val restAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dropletShader != null) {
                    (1f - glassIntensity * 0.94f).coerceIn(0f, 1f)
                } else {
                    (1f - glassIntensity * 0.30f).coerceIn(0.70f, 1f)
                }
                if (restAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(restingPillColor.copy(alpha = restAlpha))
                    )
                }

                Canvas(modifier = Modifier.matchParentSize()) {
                    val w = size.width
                    val h = size.height
                    val stroke = (0.65.dp + 0.50.dp * glassIntensity).toPx()
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = if (isDark) {
                                listOf(
                                    Color.White.copy(alpha = 0.20f + 0.44f * glassIntensity),
                                    Color.White.copy(alpha = 0.05f),
                                    Color.White.copy(alpha = 0.10f + 0.24f * glassIntensity)
                                )
                            } else {
                                listOf(
                                    Color.White.copy(alpha = 0.98f),
                                    Color(0xFF0F172A).copy(alpha = 0.04f + 0.09f * glassIntensity),
                                    Color.White.copy(alpha = 0.55f + 0.35f * glassIntensity)
                                )
                            }
                        ),
                        topLeft = Offset(stroke * 0.5f, stroke * 0.5f),
                        size = Size(w - stroke, h - stroke),
                        cornerRadius = CornerRadius(h * 0.5f, h * 0.5f),
                        style = Stroke(width = stroke)
                    )
                }
            }
        }

        // LAYER 3: Crisp dark iOS 26.5 labels
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackH)
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val inactiveLabelColor = InterDeskTextPrimary.copy(alpha = if (isDark) 0.78f else 0.80f)
            options.forEachIndexed { idx, label ->
                val dist = abs(currentPos - idx.toFloat()).coerceIn(0f, 1f)
                val activeFrac = (1f - dist).coerceIn(0f, 1f)
                val textColor = lerp(inactiveLabelColor, InterDeskTextPrimary, activeFrac)
                val textScale = 1f + (0.02f * activeFrac) + (0.05f * activeFrac * glassIntensity)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = clampedSelected == idx
                            onClick {
                                onSelect(idx)
                                true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (activeFrac > 0.5f) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            scaleX = textScale
                            scaleY = textScale
                        }
                    )
                }
            }
        }
    }
}
