package com.interdesk.android.viewer.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.interdesk.android.viewer.ui.theme.InterDeskAccent
import com.interdesk.android.viewer.ui.theme.InterDeskTextPrimary
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Immutable
data class LiquidGlassMenuOption(
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit
)

@Immutable
data class LiquidGlassMenuRequest(
    val anchorBoundsInRoot: Rect,
    val options: List<LiquidGlassMenuOption>
)

@Stable
class LiquidGlassMenuController {
    var activeRequest by mutableStateOf<LiquidGlassMenuRequest?>(null)
        private set

    fun show(anchorBoundsInRoot: Rect, options: List<LiquidGlassMenuOption>) {
        activeRequest = LiquidGlassMenuRequest(anchorBoundsInRoot, options)
    }

    fun dismiss() {
        activeRequest = null
    }
}

val LocalLiquidGlassMenuController = staticCompositionLocalOf<LiquidGlassMenuController?> { null }

/**
 * iOS 26 Liquid Glass Popover Menu AGSL shader:
 * - Outer rounded-rect bevel (cornerRadius uniform): real 3D Snell-law rim refraction + delicate
 *   diamond-prism dispersion + razor-sharp Fresnel specular highlights along the curved borders.
 * - Flat interior: creamy 3-ring 17-tap Gaussian optical blur + luminous crystal glaze so menu text
 *   stays 100% crisp & readable while the underlying page subtly glows and refracts through the rim.
 */
private const val LIQUID_GLASS_MENU_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float isDark;

float sdRoundedBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half3 sampleCreamy(float2 uv, float r, float2 uvMin, float2 uvMax) {
    if (r < 0.75) {
        return content.eval(clamp(uv, uvMin, uvMax)).rgb;
    }
    half3 acc = content.eval(clamp(uv, uvMin, uvMax)).rgb * half(0.14);
    float r1 = r * 0.34;
    float r2 = r * 0.66;
    float r3 = r;
    float a1 = r1 * 0.7071;
    acc += content.eval(clamp(uv + float2( a1,  a1), uvMin, uvMax)).rgb * half(0.085);
    acc += content.eval(clamp(uv + float2(-a1,  a1), uvMin, uvMax)).rgb * half(0.085);
    acc += content.eval(clamp(uv + float2( a1, -a1), uvMin, uvMax)).rgb * half(0.085);
    acc += content.eval(clamp(uv + float2(-a1, -a1), uvMin, uvMax)).rgb * half(0.085);
    float h2x = r2 * 0.8660;
    float h2y = r2 * 0.5000;
    acc += content.eval(clamp(uv + float2( r2,   0.0), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2(-r2,   0.0), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2( h2x,  h2y), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2(-h2x,  h2y), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2( h2x, -h2y), uvMin, uvMax)).rgb * half(0.055);
    acc += content.eval(clamp(uv + float2(-h2x, -h2y), uvMin, uvMax)).rgb * half(0.055);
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
    float rad = min(cornerRadius, min(halfSize.x, halfSize.y));
    float2 p = fragCoord - halfSize;

    float d = sdRoundedBox(p, halfSize, rad);
    float distEdge = max(0.0, -d);

    // Crisp 3D crystal bevel around the menu perimeter (outer ~42px)
    float bevelW = clamp(rad * 0.65, 22.0, 48.0);
    float t = clamp(distEdge / bevelW, 0.0, 1.0);
    float u = 1.0 - t;

    float eps = 1.2;
    float nx = sdRoundedBox(p + float2(eps, 0.0), halfSize, rad) - sdRoundedBox(p - float2(eps, 0.0), halfSize, rad);
    float ny = sdRoundedBox(p + float2(0.0, eps), halfSize, rad) - sdRoundedBox(p - float2(0.0, eps), halfSize, rad);
    float2 edgeN = normalize(float2(nx, ny) + float2(0.0001, 0.0));

    float uCurved = clamp(pow(max(u, 0.0001), 1.35) * 0.92, 0.0, 0.91);
    float nz = sqrt(max(0.005, 1.0 - uCurved * uCurved));
    float3 N = normalize(float3(edgeN * uCurved, nz));

    // Real 3D Snell refraction along menu glass edges + subtle refined crystal dispersion
    float3 I = float3(0.0, 0.0, -1.0);
    float3 rR = refract(I, N, 0.674);
    float3 rG = refract(I, N, 0.658);
    float3 rB = refract(I, N, 0.642);

    float thickness = clamp(rad * 1.45, 42.0, 96.0);
    float2 dispR = rR.xy * (thickness / max(0.30, -rR.z));
    float2 dispG = rG.xy * (thickness / max(0.30, -rG.z));
    float2 dispB = rB.xy * (thickness / max(0.30, -rB.z));

    // Razor-sharp curved glass edge refraction -> creamy optical blur inside menu body
    float blurR = smoothstep(0.14, 0.88, t) * clamp(rad * 0.24, 10.0, 22.0);
    float2 uvMin = float2(1.0, 1.0);
    float2 uvMax = res - float2(1.0, 1.0);

    half r = sampleCreamy(fragCoord + dispR, blurR, uvMin, uvMax).r;
    half g = sampleCreamy(fragCoord + dispG, blurR, uvMin, uvMax).g;
    half b = sampleCreamy(fragCoord + dispB, blurR, uvMin, uvMax).b;
    half3 col = half3(r, g, b);

    half luma = dot(col, half3(0.299, 0.587, 0.114));
    col = mix(half3(luma), col, half(1.20));

    float fresnel = pow(clamp(1.0 - nz, 0.0001, 1.0), 1.9);
    float3 H1 = normalize(float3(-0.24, -0.82, 0.52));
    float3 H2 = normalize(float3( 0.24,  0.82, 0.52));
    float specTop = pow(clamp(dot(N, H1), 0.0001, 1.0), 14.0);
    float specBot = pow(clamp(dot(N, H2), 0.0001, 1.0), 18.0);
    float rimLip = smoothstep(0.0, 1.6, distEdge) * (1.0 - smoothstep(1.6, 5.5, distEdge));
    float topMask = smoothstep(-0.25, 0.95, -edgeN.y);
    float botMask = smoothstep(-0.20, 0.95,  edgeN.y);

    float clearRim = smoothstep(0.15, 0.88, u);
    if (isDark > 0.5) {
        float glaze = mix(0.62, 0.24, clearRim);
        col = mix(col * half(0.75), half3(0.12, 0.14, 0.19), half(glaze));
        col += half3(0.95, 0.98, 1.0) * half(specTop * 0.42 + specBot * 0.20 + fresnel * 0.16);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.34 * topMask + 0.16 * botMask + 0.08));
    } else {
        float glaze = mix(0.66, 0.22, clearRim);
        col = mix(col, half3(0.992, 0.995, 1.0), half(glaze));
        float innerDepth = smoothstep(0.08, 0.34, t) * (1.0 - smoothstep(0.34, 0.72, t));
        col -= half3(0.025, 0.03, 0.04) * half(innerDepth * 0.50);
        col += half3(1.0, 1.0, 1.0) * half(specTop * 0.52 + specBot * 0.26 + fresnel * 0.20);
        col += half3(1.0, 1.0, 1.0) * half(rimLip * (0.52 * topMask + 0.28 * botMask + 0.10));
    }

    return half4(clamp(col, half3(0.0), half3(1.0)), half(1.0));
}
"""

/**
 * Full-screen root overlay host rendering iOS 26 Liquid Glass anchored popover menus
 * inside the same GPU window as backdropLayer (pixel-exact live Snell refraction + spring pop).
 */
@Composable
fun LiquidGlassMenuHost(
    controller: LiquidGlassMenuController,
    backdropLayer: GraphicsLayer,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val activeReq = controller.activeRequest
    var renderedReq by remember { mutableStateOf<LiquidGlassMenuRequest?>(null) }
    val animProgress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val view = LocalView.current

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var measuredMenuHeightPx by remember { mutableStateOf(0) }

    val menuShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_GLASS_MENU_AGSL) }.getOrNull()
        } else null
    }

    LaunchedEffect(activeReq) {
        if (activeReq != null) {
            renderedReq = activeReq
            measuredMenuHeightPx = 0
            animProgress.snapTo(0f)
            animProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = 520f
                )
            )
        } else if (renderedReq != null) {
            animProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(140, easing = FastOutSlowInEasing)
            )
            renderedReq = null
        }
    }

    val req = renderedReq
    if (req == null) return

    BackHandler(enabled = activeReq != null) {
        controller.dismiss()
    }

    val menuWidthDp = 218.dp
    val cornerRadiusDp = 22.dp
    val maxMenuHeightDp = 396.dp
    val menuWidthPx = with(density) { menuWidthDp.toPx() }
    val cornerRadiusPx = with(density) { cornerRadiusDp.toPx() }
    val endMarginPx = with(density) { 18.dp.toPx() }
    val topSafePx = with(density) { 52.dp.toPx() }
    val bottomSafePx = with(density) { 42.dp.toPx() }
    val rowEstPx = with(density) { 44.dp.toPx() }
    val maxHpx = with(density) { maxMenuHeightDp.toPx() }
    val estMenuHeightPx = if (measuredMenuHeightPx > 0) {
        measuredMenuHeightPx.toFloat()
    } else {
        (req.options.size * rowEstPx + with(density) { 12.dp.toPx() }).coerceAtMost(maxHpx)
    }

    val rootW = rootSize.width.toFloat().coerceAtLeast(menuWidthPx + endMarginPx * 2f)
    val rootH = rootSize.height.toFloat().coerceAtLeast(estMenuHeightPx + topSafePx + bottomSafePx)

    // Align to right edge beside the tapped row's value/chevron; flip upward cleanly if near bottom
    val menuLeftPx = (rootW - endMarginPx - menuWidthPx).coerceAtLeast(endMarginPx)
    val spaceBelow = rootH - bottomSafePx - req.anchorBoundsInRoot.top
    val opensUpward = spaceBelow < estMenuHeightPx && (req.anchorBoundsInRoot.bottom - topSafePx) > spaceBelow
    val rawTopPx = if (opensUpward) {
        req.anchorBoundsInRoot.bottom - estMenuHeightPx + with(density) { 4.dp.toPx() }
    } else {
        req.anchorBoundsInRoot.top - with(density) { 4.dp.toPx() }
    }
    val menuTopPx = rawTopPx.coerceIn(topSafePx, (rootH - bottomSafePx - estMenuHeightPx).coerceAtLeast(topSafePx))

    val p = animProgress.value
    val scale = 0.78f + 0.22f * p
    val alpha = p.coerceIn(0f, 1f)
    val pivotY = if (opensUpward) 0.90f else 0.10f

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { rootSize = it }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { controller.dismiss() }
            )
    ) {
        val menuShape = RoundedCornerShape(cornerRadiusDp)

        Box(
            modifier = Modifier
                .offset { IntOffset(menuLeftPx.roundToInt(), menuTopPx.roundToInt()) }
                .width(menuWidthDp)
                .heightIn(max = maxMenuHeightDp)
                .onSizeChanged { measuredMenuHeightPx = it.height }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                    transformOrigin = TransformOrigin(0.90f, pivotY)
                }
                .shadow(
                    elevation = 22.dp,
                    shape = menuShape,
                    ambientColor = Color.Black.copy(alpha = if (isDarkTheme) 0.55f else 0.15f),
                    spotColor = Color.Black.copy(alpha = if (isDarkTheme) 0.65f else 0.20f)
                )
                .clip(menuShape)
                // Consume clicks inside the menu surface so they don't dismiss unintentionally
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            // LAYER 1: Live GPU 3D Snell-refracting Liquid Glass menu surface
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && menuShader != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            clip = true
                            shape = menuShape
                            menuShader.setFloatUniform("resolution", size.width.coerceAtLeast(4f), size.height.coerceAtLeast(4f))
                            menuShader.setFloatUniform("cornerRadius", cornerRadiusPx)
                            menuShader.setFloatUniform("isDark", if (isDarkTheme) 1f else 0f)
                            renderEffect = AndroidRenderEffect
                                .createRuntimeShaderEffect(menuShader, "content")
                                .asComposeRenderEffect()
                        }
                        .drawWithContent {
                            translate(left = -menuLeftPx, top = -menuTopPx) {
                                drawLayer(backdropLayer)
                            }
                        }
                )
            } else {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            if (isDarkTheme) Color(0xFF1E232D).copy(alpha = 0.95f)
                            else Color.White.copy(alpha = 0.95f)
                        )
                )
            }

            // LAYER 2: Crisp Fresnel specular bevel rim around menu perimeter
            Canvas(modifier = Modifier.matchParentSize()) {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = if (isDarkTheme) {
                            listOf(
                                Color.White.copy(alpha = 0.34f),
                                Color.White.copy(alpha = 0.08f),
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
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                    style = Stroke(width = stroke)
                )
            }

            // LAYER 3: Crisp iOS 26 Menu Option Rows (left check slot + clean dividers)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 5.dp)
            ) {
                val dividerColor = if (isDarkTheme) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
                req.options.forEachIndexed { idx, opt ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                opt.onClick()
                                scope.launch { controller.dismiss() }
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (opt.selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = InterDeskAccent,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = opt.label,
                            fontSize = 14.5.sp,
                            fontWeight = if (opt.selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (opt.selected) InterDeskAccent else InterDeskTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (idx < req.options.lastIndex) {
                        HorizontalDivider(
                            color = dividerColor,
                            thickness = 0.6.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                }
            }
        }
    }
}
