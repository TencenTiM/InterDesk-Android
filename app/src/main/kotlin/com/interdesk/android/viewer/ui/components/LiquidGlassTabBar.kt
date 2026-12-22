package com.interdesk.android.viewer.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.MainTab
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class LiquidGlassTabItem(
    val tab: MainTab,
    val icon: ImageVector,
    val label: String
)

/**
 * Physically-inspired iOS 26 Liquid Glass AGSL shader for the outer floating dock capsule.
 * Receives RAW, UNBLURRED live backdrop pixels directly (NO blurry pre-pass destroying optical lines!):
 * - Outer 20% curved quarter-circle glass bevel: ZERO blur + steep 3D Snell-law refraction
 *   (compressing/wrapping card borders & wallpapers around the curved rim!) + crisp RGB chromatic
 *   dispersion + low glaze opacity so the rim gleams like genuine transparent crystal glass.
 * - Flat center interior: smooth 13-tap 2-ring optical diffusion + airy glass glaze so tab icons
 *   and labels stay effortlessly readable over any scrolling content.
 */
private const val OUTER_LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float isDark;

float sdRoundedBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half3 sampleOptical(float2 uv, float r, float2 uvMin, float2 uvMax) {
    if (r < 0.75) {
        return content.eval(clamp(uv, uvMin, uvMax)).rgb;
    }
    // Smooth 3-ring golden-angle Gaussian disk blur (zero ghosting / bokeh ringing on crisp text!)
    half3 acc = content.eval(clamp(uv, uvMin, uvMax)).rgb * half(0.14);
    float r1 = r * 0.34;
    float r2 = r * 0.66;
    float r3 = r;
    // Ring 1 (4 taps, 45 deg offset)
    float a1 = r1 * 0.7071;
    acc += content.eval(clamp(uv + float2( a1,  a1), uvMin, uvMax)).rgb * half(0.085);
    acc += content.eval(clamp(uv + float2(-a1,  a1), uvMin, uvMax)).rgb * half(0.085);
    acc += content.eval(clamp(uv + float2( a1, -a1), uvMin, uvMax)).rgb * half(0.085);
    acc += content.eval(clamp(uv + float2(-a1, -a1), uvMin, uvMax)).rgb * half(0.085);
    // Ring 2 (6 taps, hexagonal)
    float h2x = r2 * 0.8660;
    float h2y = r2 * 0.5000;
    acc += content.eval(clamp(uv + float2( r2,   0.0), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2(-r2,   0.0), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2( h2x,  h2y), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2(-h2x,  h2y), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2( h2x, -h2y), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2(-h2x, -h2y), uvMin, uvMax)).rgb * half(0.055);
    // Ring 3 (6 taps, rotated 30 deg from Ring 2)
    float h3x = r3 * 0.5000;
    float h3y = r3 * 0.8660;
    acc += content.eval(clamp(uv + float2( 0.0,   r3), uvMin, uvMax)).rgb * half(0.0316);
    acc += content.eval(clamp(uv + float2( 0.0,  -r3), uvMin, uvMax)).rgb * half(0.0316);
    acc += content.eval(clamp(uv + float2( h3x,  h3y), uvMin, uvMax)).rgb * half(0.0316);
    acc += content.eval(clamp(uv + float2(-h3x,  h3y), uvMin, uvMax)).rgb * half(0.0316);
    acc += content.eval(clamp(uv + float2( h3x, -h3y), uvMin, uvMax)).rgb * half(0.0316);
    acc += content.eval(clamp(uv + float2(-h3x, -h3y), uvMin, uvMax)).rgb * half(0.0316);
    return acc;
}

half4 main(float2 fragCoord) {
    float2 res = max(resolution, float2(4.0, 4.0));
    float2 halfSize = res * 0.5;
    float radius = halfSize.y;
    float2 p = fragCoord - halfSize;

    float d = sdRoundedBox(p, halfSize, radius);
    float distEdge = max(0.0, -d);

    // Tight, punchy quarter-circle glass bevel (outer 22% of capsule height)
    float bevelW = max(18.0, res.y * 0.22);
    float t = clamp(distEdge / bevelW, 0.0, 1.0); // 0 at outer rim, 1 in flat interior
    float u = 1.0 - t; // 1 at outer rim -> 0 in flat interior

    // Outward 2D surface normal
    float eps = 1.2;
    float nx = sdRoundedBox(p + float2(eps, 0.0), halfSize, radius) - sdRoundedBox(p - float2(eps, 0.0), halfSize, radius);
    float ny = sdRoundedBox(p + float2(0.0, eps), halfSize, radius) - sdRoundedBox(p - float2(0.0, eps), halfSize, radius);
    float2 edgeN = normalize(float2(nx, ny) + float2(0.0001, 0.0));

    // True circular-arc bevel normal: curves steeply near outer lip!
    float uCurved = clamp(pow(max(u, 0.0001), 1.35) * 0.94, 0.0, 0.93);
    float nz = sqrt(max(0.004, 1.0 - uCurved * uCurved));
    float3 N = normalize(float3(edgeN * uCurved, nz));

    // Real 3D Snell refraction with refined crystal chromatic dispersion (delicate diamond prism, zero garish yellow lines)
    float3 I = float3(0.0, 0.0, -1.0);
    float3 rR = refract(I, N, 0.674);
    float3 rG = refract(I, N, 0.658);
    float3 rB = refract(I, N, 0.642);

    float thickness = res.y * 0.64;
    float2 dispR = rR.xy * (thickness / max(0.30, -rR.z));
    float2 dispG = rG.xy * (thickness / max(0.30, -rG.z));
    float2 dispB = rB.xy * (thickness / max(0.30, -rB.z));

    // Sharp zero-blur crystal rim -> creamy optical diffusion in flat interior!
    float blurR = smoothstep(0.18, 0.92, t) * max(8.5, res.y * 0.072);
    float2 uvMin = float2(1.0, 1.0);
    float2 uvMax = res - float2(1.0, 1.0);

    half r = sampleOptical(fragCoord + dispR, blurR, uvMin, uvMax).r;
    half g = sampleOptical(fragCoord + dispG, blurR, uvMin, uvMax).g;
    half b = sampleOptical(fragCoord + dispB, blurR, uvMin, uvMax).b;
    half3 col = half3(r, g, b);

    // Lively crystal vibrancy
    half luma = dot(col, half3(0.299, 0.587, 0.114));
    col = mix(half3(luma), col, half(1.22));

    // Fresnel + directional specular lighting + crisp white glass meniscus lip
    float fresnel = pow(clamp(1.0 - nz, 0.0001, 1.0), 1.9);
    float3 H1 = normalize(float3(-0.24, -0.82, 0.52));
    float3 H2 = normalize(float3( 0.24,  0.82, 0.52));
    float specTop = pow(clamp(dot(N, H1), 0.0001, 1.0), 14.0);
    float specBot = pow(clamp(dot(N, H2), 0.0001, 1.0), 18.0);
    float rimLip = smoothstep(0.0, 1.6, distEdge) * (1.0 - smoothstep(1.6, 6.0, distEdge));
    float topMask = smoothstep(-0.25, 0.95, -edgeN.y);
    float botMask = smoothstep(-0.20, 0.95,  edgeN.y);

    // Crucial Liquid Glass secret: LESS glaze at the curved bevel rim so refraction shines through crystal-clear!
    float clearRimFactor = smoothstep(0.18, 0.88, u);
    if (isDark > 0.5) {
        float glaze = mix(0.44, 0.16, clearRimFactor);
        col = mix(col * half(0.78), half3(0.09, 0.11, 0.16), half(glaze));
        col += half3(0.95, 0.98, 1.0) * half(specTop * 0.45 + specBot * 0.22 + fresnel * 0.18);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.34 * topMask + 0.18 * botMask + 0.08));
    } else {
        float glaze = mix(0.48, 0.14, clearRimFactor);
        col = mix(col, half3(0.99, 0.995, 1.0), half(glaze));
        // Subtle dark glass thickness contour right inside the specular lip
        float innerDepth = smoothstep(0.08, 0.34, t) * (1.0 - smoothstep(0.34, 0.72, t));
        col -= half3(0.035, 0.04, 0.055) * half(innerDepth * 0.60);
        col += half3(1.0, 1.0, 1.0) * half(specTop * 0.55 + specBot * 0.28 + fresnel * 0.22);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.55 * topMask + 0.30 * botMask + 0.12));
    }

    return half4(clamp(col, half3(0.0), half3(1.0)), half(1.0));
}
"""

/**
 * Pure 100% CRYSTAL-CLEAR 3D Water-Droplet Magnifying Lens AGSL shader:
 * Samples ONLY the RAW, UNBLURRED live backdropLayer (ZERO milky white dock fog!).
 * - Center: crisp convex water-lens magnification (1.16x) with nearly zero fog (true transparent water drop!).
 * - Outer 28% curved bead rim: dramatic 3D Snell-law refraction (wrapping & stretching underlying cards/wallpapers!)
 *   + authentic RGB chromatic prism dispersion + glassy dark meniscus depth + bright Fresnel specular highlights!
 */
private const val DROPLET_CRYSTAL_LENS_AGSL = """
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

    // Steep rounded crystal-bead rim (outer 30% curves sharply like a physical water droplet)
    float bevelW = max(20.0, res.y * 0.30);
    float t = clamp(distEdge / bevelW, 0.0, 1.0);
    float u = 1.0 - t;

    float eps = 1.2;
    float nx = sdRoundedBox(p + float2(eps, 0.0), halfSize, radius) - sdRoundedBox(p - float2(eps, 0.0), halfSize, radius);
    float ny = sdRoundedBox(p + float2(0.0, eps), halfSize, radius) - sdRoundedBox(p - float2(0.0, eps), halfSize, radius);
    float2 edgeN = normalize(float2(nx, ny) + float2(0.0001, 0.0));

    float uCurved = clamp(pow(max(u, 0.0001), 1.25) * 0.95, 0.0, 0.94);
    float nz = sqrt(max(0.003, 1.0 - uCurved * uCurved));
    float3 N = normalize(float3(edgeN * uCurved, nz));

    // Convex magnifying dome in center + strong 3D Snell refraction & refined Apple crystal prism along curved rim!
    float2 magCoord = halfSize + p / (1.0 + 0.15 * intensity);
    float3 I = float3(0.0, 0.0, -1.0);
    float3 rR = refract(I, N, 0.676);
    float3 rG = refract(I, N, 0.656);
    float3 rB = refract(I, N, 0.636);

    float thickness = res.y * 0.72 * intensity;
    float2 dispR = rR.xy * (thickness / max(0.28, -rR.z));
    float2 dispG = rG.xy * (thickness / max(0.28, -rG.z));
    float2 dispB = rB.xy * (thickness / max(0.28, -rB.z));

    float2 uvMin = float2(1.0, 1.0);
    float2 uvMax = res - float2(1.0, 1.0);

    // Whisper-soft center clarity (2.5px) so crisp icons stay effortlessly legible, razor-sharp 0px at curved rim!
    float softR = smoothstep(0.25, 0.95, t) * max(2.2, res.y * 0.018);
    half r, g, b;
    if (softR < 0.8) {
        r = content.eval(clamp(magCoord + dispR, uvMin, uvMax)).r;
        g = content.eval(clamp(magCoord + dispG, uvMin, uvMax)).g;
        b = content.eval(clamp(magCoord + dispB, uvMin, uvMax)).b;
    } else {
        float2 pR = magCoord + dispR;
        float2 pG = magCoord + dispG;
        float2 pB = magCoord + dispB;
        r = (content.eval(clamp(pR, uvMin, uvMax)).r * half(0.4) +
             content.eval(clamp(pR + float2(softR, 0.0), uvMin, uvMax)).r * half(0.15) +
             content.eval(clamp(pR - float2(softR, 0.0), uvMin, uvMax)).r * half(0.15) +
             content.eval(clamp(pR + float2(0.0, softR), uvMin, uvMax)).r * half(0.15) +
             content.eval(clamp(pR - float2(0.0, softR), uvMin, uvMax)).r * half(0.15));
        g = (content.eval(clamp(pG, uvMin, uvMax)).g * half(0.4) +
             content.eval(clamp(pG + float2(softR, 0.0), uvMin, uvMax)).g * half(0.15) +
             content.eval(clamp(pG - float2(softR, 0.0), uvMin, uvMax)).g * half(0.15) +
             content.eval(clamp(pG + float2(0.0, softR), uvMin, uvMax)).g * half(0.15) +
             content.eval(clamp(pG - float2(0.0, softR), uvMin, uvMax)).g * half(0.15));
        b = (content.eval(clamp(pB, uvMin, uvMax)).b * half(0.4) +
             content.eval(clamp(pB + float2(softR, 0.0), uvMin, uvMax)).b * half(0.15) +
             content.eval(clamp(pB - float2(softR, 0.0), uvMin, uvMax)).b * half(0.15) +
             content.eval(clamp(pB + float2(0.0, softR), uvMin, uvMax)).b * half(0.15) +
             content.eval(clamp(pB - float2(0.0, softR), uvMin, uvMax)).b * half(0.15));
    }
    half3 col = half3(r, g, b);

    // Crystal vibrancy boost (makes refracted wallpapers pop like wet glass!)
    half luma = dot(col, half3(0.299, 0.587, 0.114));
    col = mix(half3(luma), col, half(1.26));

    // Real optical Fresnel rim + internal glass thickness shading + dual bright specular crescents
    float fresnel = pow(clamp(1.0 - nz, 0.0001, 1.0), 1.65);
    float3 H1 = normalize(float3(-0.22, -0.84, 0.50));
    float3 H2 = normalize(float3( 0.22,  0.84, 0.50));
    float specTop = pow(clamp(dot(N, H1), 0.0001, 1.0), 14.0);
    float specBot = pow(clamp(dot(N, H2), 0.0001, 1.0), 14.0);
    float rimLip = smoothstep(0.0, 1.8, distEdge) * (1.0 - smoothstep(1.8, 6.5, distEdge));
    float topMask = smoothstep(-0.25, 0.95, -edgeN.y);
    float botMask = smoothstep(-0.25, 0.95,  edgeN.y);

    // Subtle darkened glass refraction band right inside the curved meniscus (real thick glass look!)
    float glassBand = smoothstep(0.06, 0.30, t) * (1.0 - smoothstep(0.30, 0.72, t));

    if (isDark > 0.5) {
        // Pure dark crystal droplet — nearly transparent so refracted content gleams vividly!
        col = mix(col * half(0.88), half3(0.14, 0.17, 0.23), half(0.18 * intensity));
        col += half3(0.96, 0.98, 1.0) * half((specTop * 0.62 + specBot * 0.34 + fresnel * 0.26) * intensity);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.50 * topMask + 0.28 * botMask + 0.12) * intensity);
    } else {
        // Crystal-clear water droplet with subtle luminous sheen (high refraction clarity + crisp icon legibility)
        float dropGlaze = mix(0.24, 0.08, smoothstep(0.15, 0.85, u));
        col = mix(col, half3(1.0, 1.0, 1.0), half(dropGlaze * intensity));
        col -= half3(0.055, 0.065, 0.09) * half(glassBand * 0.65 * intensity);
        col += half3(1.0, 1.0, 1.0) * half((specTop * 0.68 + specBot * 0.40 + fresnel * 0.30) * intensity);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.64 * topMask + 0.36 * botMask + 0.14) * intensity);
    }

    return half4(clamp(col, half3(0.0), half3(1.0)), half(1.0));
}
"""

/**
 * True iOS 26-style Liquid Glass floating tab bar:
 * - Outer capsule: RAW unblurred backdrop -> quarter-circle 3D Snell refraction & prismatic rim
 *   (sharp bent refraction right around the bevel!) + smooth silky center diffusion.
 * - Floating crystal droplet: on press, tap-switch, or finger-drag, bulges 5dp ABOVE & BELOW
 *   the dock rim, sampling RAW unblurred live pixels directly through a 3D convex crystal water-lens
 *   shader with dramatic magnification, Snell edge wrap, and prismatic shimmer — zero milky egg fog!
 * - Crisp icons & labels float cleanly on top, smoothly magnifying & illuminating as the droplet glides under.
 */
@Composable
fun LiquidGlassTabBar(
    items: List<LiquidGlassTabItem>,
    selectedTab: MainTab,
    isDarkTheme: Boolean,
    backdropLayer: GraphicsLayer,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val selectedIndex = remember(items, selectedTab) {
        items.indexOfFirst { it.tab == selectedTab }.coerceAtLeast(0)
    }

    val indicatorPos = remember { Animatable(selectedIndex.toFloat()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    var tapPulseActive by remember { mutableStateOf(false) }
    var scrubHoverIndex by remember { mutableIntStateOf(selectedIndex) }
    var lastFramePos by remember { mutableFloatStateOf(selectedIndex.toFloat()) }

    var containerOffsetInRoot by remember { mutableStateOf(Offset.Zero) }
    var dockOffsetInRoot by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(selectedIndex, isScrubbing) {
        if (!isScrubbing) {
            if (abs(indicatorPos.value - selectedIndex.toFloat()) > 0.05f) {
                tapPulseActive = true
            }
            indicatorPos.animateTo(
                targetValue = selectedIndex.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = 280f
                )
            )
            tapPulseActive = false
        }
    }

    val currentPos = indicatorPos.value
    val velocityMag = abs(indicatorPos.velocity)
    val inFlight = abs(currentPos - selectedIndex.toFloat()) > 0.03f
    val targetLift = when {
        isScrubbing -> 1.0f
        isPressed -> 0.90f
        tapPulseActive || inFlight -> 0.96f
        else -> 0.0f
    }
    val lensIntensity by animateFloatAsState(
        targetValue = targetLift,
        animationSpec = spring(
            dampingRatio = 0.64f,
            stiffness = 380f
        ),
        label = "liquidDropletLift"
    )
    val stretchTarget = ((velocityMag * 0.045f).coerceIn(0f, 0.24f) +
        if (isScrubbing) (abs(currentPos - lastFramePos) * 0.64f).coerceIn(0f, 0.18f) else 0f)
        .coerceIn(0f, 0.26f)
    val liquidStretchX by animateFloatAsState(
        targetValue = stretchTarget,
        animationSpec = spring(
            dampingRatio = 0.58f,
            stiffness = 460f
        ),
        label = "liquidDropletStretch"
    )

    val outerShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(OUTER_LIQUID_GLASS_AGSL) }.getOrNull()
        } else null
    }
    val dropletShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(DROPLET_CRYSTAL_LENS_AGSL) }.getOrNull()
        } else null
    }
    val api31BlurFallback = remember(density) {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.S || Build.VERSION.SDK_INT == Build.VERSION_CODES.S_V2) {
            val r = with(density) { 8.dp.toPx() }
            AndroidRenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
        } else null
    }

    val containerW = 308.dp
    val containerH = 80.dp
    val dockW = 290.dp
    val dockH = 60.dp
    val dockMarginX = (containerW - dockW) / 2

    val dockWPx = with(density) { dockW.toPx() }
    val dockHPx = with(density) { dockH.toPx() }
    val containerWPx = with(density) { containerW.toPx() }
    val containerHPx = with(density) { containerH.toPx() }
    val dockMarginXPx = with(density) { dockMarginX.toPx() }
    val insetHPx = with(density) { 5.dp.toPx() }
    val insetVPx = with(density) { 4.dp.toPx() }
    val count = items.size.coerceAtLeast(1)

    val trackWPx = (dockWPx - insetHPx * 2f).coerceAtLeast(1f)
    val slotWPx = trackWPx / count

    // Lifted crystal droplet geometry (bulges 5dp ABOVE & BELOW the 60dp dock capsule!)
    val liftedW = slotWPx * (1f + 0.10f * lensIntensity + liquidStretchX)
    val liftedH = dockHPx * (0.86f + 0.31f * lensIntensity) * (1f - liquidStretchX * 0.16f)
    val rawDropletCenterXInDock = insetHPx + slotWPx * (currentPos + 0.5f)
    val minCenterInDock = insetHPx + liftedW * 0.44f
    val maxCenterInDock = (dockWPx - insetHPx - liftedW * 0.44f).coerceAtLeast(minCenterInDock)
    val dropletCenterXInContainer = dockMarginXPx + rawDropletCenterXInDock.coerceIn(minCenterInDock, maxCenterInDock)
    val dropletLeftInContainer = (dropletCenterXInContainer - liftedW * 0.5f).coerceIn(0f, (containerWPx - liftedW).coerceAtLeast(0f))
    val dropletTopInContainer = ((containerHPx - liftedH) * 0.5f).coerceIn(0f, (containerHPx - liftedH).coerceAtLeast(0f))

    Box(
        modifier = modifier
            .width(containerW)
            .height(containerH)
            .onGloballyPositioned { coords ->
                val b = coords.boundsInRoot()
                containerOffsetInRoot = Offset(b.left, b.top)
            }
            .pointerInput(items, selectedIndex) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun xToContinuousSlot(xInContainer: Float): Float {
                        val xInDock = xInContainer - dockMarginXPx
                        val raw = ((xInDock - insetHPx) / slotWPx) - 0.5f
                        return when {
                            raw < 0f -> raw * 0.24f
                            raw > (count - 1).toFloat() -> (count - 1).toFloat() + (raw - (count - 1).toFloat()) * 0.24f
                            else -> raw
                        }
                    }

                    fun xToIndex(xInContainer: Float): Int {
                        val xInDock = xInContainer - dockMarginXPx
                        return (((xInDock - insetHPx) / slotWPx).toInt()).coerceIn(0, count - 1)
                    }

                    isPressed = true
                    var dragged = false
                    var dragAccumX = 0f
                    var lastX = down.position.x
                    scrubHoverIndex = xToIndex(down.position.x)

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        val dx = change.positionChange().x
                        dragAccumX += abs(dx)
                        lastX = change.position.x

                        if (!dragged && dragAccumX > viewConfiguration.touchSlop * 0.42f) {
                            dragged = true
                            isScrubbing = true
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }

                        if (dragged) {
                            change.consume()
                            val targetPos = xToContinuousSlot(lastX)
                            lastFramePos = indicatorPos.value
                            scope.launch { indicatorPos.snapTo(targetPos) }
                            val hover = targetPos.roundToInt().coerceIn(0, count - 1)
                            if (hover != scrubHoverIndex) {
                                scrubHoverIndex = hover
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    }

                    isPressed = false
                    val finalIndex = if (dragged) {
                        indicatorPos.value.roundToInt().coerceIn(0, count - 1)
                    } else {
                        xToIndex(lastX)
                    }
                    isScrubbing = false

                    if (finalIndex != selectedIndex) {
                        tapPulseActive = true
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelectTab(items[finalIndex].tab)
                    } else {
                        scope.launch {
                            delay(90)
                            tapPulseActive = false
                        }
                    }
                    scope.launch {
                        indicatorPos.animateTo(
                            targetValue = finalIndex.toFloat(),
                            animationSpec = spring(
                                dampingRatio = 0.68f,
                                stiffness = 280f
                            )
                        )
                        tapPulseActive = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // =========================================================================
        // LAYER 1: OUTER LIQUID GLASS DOCK CAPSULE (RAW backdrop -> sharp rim refraction!)
        // =========================================================================
        Box(
            modifier = Modifier
                .width(dockW)
                .height(dockH)
                .onGloballyPositioned { coords ->
                    val b = coords.boundsInRoot()
                    dockOffsetInRoot = Offset(b.left, b.top)
                }
                .shadow(
                    elevation = if (isDarkTheme) 16.dp else 12.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = if (isDarkTheme) 0.55f else 0.12f),
                    spotColor = Color.Black.copy(alpha = if (isDarkTheme) 0.65f else 0.16f)
                )
                .clip(CircleShape)
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && outerShader != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            clip = true
                            shape = CircleShape
                            outerShader.setFloatUniform("resolution", size.width.coerceAtLeast(4f), size.height.coerceAtLeast(4f))
                            outerShader.setFloatUniform("isDark", if (isDarkTheme) 1f else 0f)
                            renderEffect = AndroidRenderEffect
                                .createRuntimeShaderEffect(outerShader, "content")
                                .asComposeRenderEffect()
                        }
                        .drawWithContent {
                            translate(left = -dockOffsetInRoot.x, top = -dockOffsetInRoot.y) {
                                drawLayer(backdropLayer)
                            }
                        }
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && api31BlurFallback != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            clip = true
                            shape = CircleShape
                            renderEffect = api31BlurFallback.asComposeRenderEffect()
                        }
                        .drawWithContent {
                            translate(left = -dockOffsetInRoot.x, top = -dockOffsetInRoot.y) {
                                drawLayer(backdropLayer)
                            }
                        }
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            if (isDarkTheme) Color(0xFF141820).copy(alpha = 0.56f)
                            else Color.White.copy(alpha = 0.60f)
                        )
                )
            } else {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            if (isDarkTheme) Color(0xFF1B2029).copy(alpha = 0.92f)
                            else Color.White.copy(alpha = 0.92f)
                        )
                )
            }

            // Calm resting glass pill + razor-thin crystalline outer specular rim
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height

                val restingAlpha = (1f - lensIntensity).coerceIn(0f, 1f)
                if (restingAlpha > 0.01f) {
                    val pillW = slotWPx
                    val pillH = h - insetVPx * 2f
                    val pillCx = insetHPx + slotWPx * (currentPos + 0.5f)
                    val pillLeft = (pillCx - pillW * 0.5f).coerceIn(insetHPx, (w - insetHPx - pillW).coerceAtLeast(insetHPx))
                    val r = CornerRadius(pillH * 0.5f, pillH * 0.5f)

                    drawRoundRect(
                        color = if (isDarkTheme) {
                            Color.White.copy(alpha = 0.14f * restingAlpha)
                        } else {
                            Color(0xFF0F172A).copy(alpha = 0.068f * restingAlpha)
                        },
                        topLeft = Offset(pillLeft, insetVPx),
                        size = Size(pillW, pillH),
                        cornerRadius = r
                    )
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = if (isDarkTheme) {
                                listOf(Color.White.copy(alpha = 0.24f * restingAlpha), Color.Transparent)
                            } else {
                                listOf(Color.White.copy(alpha = 0.85f * restingAlpha), Color.Transparent)
                            },
                            startY = insetVPx,
                            endY = insetVPx + pillH
                        ),
                        topLeft = Offset(pillLeft, insetVPx),
                        size = Size(pillW, pillH),
                        cornerRadius = r,
                        style = Stroke(width = 0.9.dp.toPx())
                    )
                }

                val stroke = 1.dp.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = if (isDarkTheme) {
                            listOf(
                                Color.White.copy(alpha = 0.36f),
                                Color.White.copy(alpha = 0.07f),
                                Color.White.copy(alpha = 0.20f)
                            )
                        } else {
                            listOf(
                                Color.White.copy(alpha = 0.96f),
                                Color(0xFF0F172A).copy(alpha = 0.08f),
                                Color.White.copy(alpha = 0.78f)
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

        // =========================================================================
        // LAYER 2: PURE CRYSTAL-CLEAR 3D WATER DROPLET LENS (RAW UNBLURRED BACKDROP!)
        //          Zero milky dock fog — genuinely refracts & magnifies live content!
        // =========================================================================
        if (lensIntensity > 0.02f) {
            val dropletWdp = with(density) { liftedW.toDp() }
            val dropletHdp = with(density) { liftedH.toDp() }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        IntOffset(dropletLeftInContainer.roundToInt(), dropletTopInContainer.roundToInt())
                    }
                    .width(dropletWdp)
                    .height(dropletHdp)
                    .shadow(
                        elevation = (11f * lensIntensity).dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = (if (isDarkTheme) 0.55f else 0.16f) * lensIntensity),
                        spotColor = Color.Black.copy(alpha = (if (isDarkTheme) 0.65f else 0.22f) * lensIntensity)
                    )
                    .clip(CircleShape)
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dropletShader != null) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                alpha = lensIntensity.coerceIn(0f, 1f)
                                clip = true
                                shape = CircleShape
                                dropletShader.setFloatUniform("resolution", size.width.coerceAtLeast(4f), size.height.coerceAtLeast(4f))
                                dropletShader.setFloatUniform("isDark", if (isDarkTheme) 1f else 0f)
                                dropletShader.setFloatUniform("intensity", lensIntensity)
                                renderEffect = AndroidRenderEffect
                                    .createRuntimeShaderEffect(dropletShader, "content")
                                    .asComposeRenderEffect()
                            }
                            .drawWithContent {
                                // Directly sample RAW unblurred live screen pixels!
                                translate(
                                    left = -(containerOffsetInRoot.x + dropletLeftInContainer),
                                    top = -(containerOffsetInRoot.y + dropletTopInContainer)
                                ) {
                                    drawLayer(backdropLayer)
                                }
                            }
                    )
                }

                // Crisp glossy glass meniscus bevel rim around the floating crystal droplet
                Canvas(modifier = Modifier.matchParentSize()) {
                    val w = size.width
                    val h = size.height
                    val stroke = 1.25.dp.toPx()
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = if (isDarkTheme) {
                                listOf(
                                    Color.White.copy(alpha = 0.68f * lensIntensity),
                                    Color.White.copy(alpha = 0.10f * lensIntensity),
                                    Color.White.copy(alpha = 0.36f * lensIntensity)
                                )
                            } else {
                                listOf(
                                    Color.White.copy(alpha = 0.98f * lensIntensity),
                                    Color(0xFF0F172A).copy(alpha = 0.13f * lensIntensity),
                                    Color.White.copy(alpha = 0.88f * lensIntensity)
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

        // =========================================================================
        // LAYER 3: RAZOR-SHARP TAB ICONS & LABELS (smoothly magnified over droplet)
        // =========================================================================
        Row(
            modifier = Modifier
                .width(dockW)
                .height(dockH)
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val activeColor = InterDeskAccent
            val inactiveColor = InterDeskTextPrimary.copy(alpha = 0.88f)

            items.forEachIndexed { index, item ->
                val distance = abs(currentPos - index.toFloat()).coerceIn(0f, 1f)
                val activeFraction = (1f - distance).coerceIn(0f, 1f)
                val tintColor = lerp(inactiveColor, activeColor, activeFraction)
                val scale = 1f + (0.04f * activeFraction) + (0.12f * activeFraction * lensIntensity)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = selectedTab == item.tab
                            contentDescription = item.label
                            onClick {
                                onSelectTab(item.tab)
                                true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = tintColor,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = item.label,
                            fontSize = 10.sp,
                            fontWeight = if (activeFraction > 0.5f) FontWeight.SemiBold else FontWeight.Medium,
                            color = tintColor,
                            lineHeight = 12.sp
                        )
                    }
                }
            }
        }
    }
}
