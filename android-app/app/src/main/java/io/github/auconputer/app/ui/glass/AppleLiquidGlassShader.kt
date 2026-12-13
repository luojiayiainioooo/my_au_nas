package io.github.auconputer.app.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Apple iOS 26 最高档位 Liquid Glass AGSL 光学折射着色器
 * - 圆角矩形 SDF 距离场 sdRoundedBox(p, b, r)
 * - 菲涅尔厚玻璃内部折射漫射与景深
 * - 双极镜面高光弧线（随 uLightX 实时流动）
 * - 极克制 0.6px 冷白-微青-微冰蓝棱镜色散（仅在最锐利 1.5px 边缘）
 * - 内层 3px~10px 微暗影凹陷立体水滴对比
 * - 顶部玻璃弧面穹顶反光
 */
private const val APPLE_LIQUID_GLASS_AGSL = """
uniform float2 uSize;
uniform float uRadius;
uniform float uLightX;
uniform float uIntensity;
uniform float uDark;

float sdRoundedBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 main(float2 fragCoord) {
    float2 safeSize = max(uSize, float2(2.0));
    float2 halfSize = safeSize * 0.5;
    float r = clamp(uRadius, 0.0, min(halfSize.x, halfSize.y));
    float2 p = fragCoord - halfSize;
    float d = sdRoundedBox(p, halfSize, r);

    float insideMask = 1.0 - smoothstep(-0.5, 0.65, d);
    if (insideMask <= 0.001) {
        return half4(0.0);
    }

    float distIn = max(-d, 0.0);
    float2 uv = clamp(fragCoord / safeSize, float2(0.0), float2(1.0));

    float dx = sdRoundedBox(p + float2(1.0, 0.0), halfSize, r)
             - sdRoundedBox(p - float2(1.0, 0.0), halfSize, r);
    float dy = sdRoundedBox(p + float2(0.0, 1.0), halfSize, r)
             - sdRoundedBox(p - float2(0.0, 1.0), halfSize, r);
    float2 grad = float2(dx, dy);
    float gradLen = length(grad);
    float2 n = gradLen > 0.0001 ? (grad / gradLen) : float2(0.0, -1.0);

    float lx = clamp(uLightX, 0.0, 1.0);
    float darkMode = clamp(uDark, 0.0, 1.0);
    float intensity = clamp(uIntensity, 0.4, 2.5);

    // 1. 厚玻璃内部折射漫射与景深 (Fresnel)
    float edgeWidth = mix(14.0, 22.0, clamp((intensity - 1.0) * 1.4, 0.0, 1.0));
    float fresnel = pow(clamp(1.0 - distIn / edgeWidth, 0.0, 1.0), 2.8);
    float fresnelAlpha = fresnel * mix(0.11, 0.055, darkMode) * min(intensity, 1.6);

    // 2. 内层 3px~10px 微暗影凹陷（凸起液态水滴立体对比）
    float innerBand = smoothstep(1.5, 4.5, distIn) * (1.0 - smoothstep(4.5, 11.0, distIn));
    float shadowBias = 0.55 + 0.45 * clamp(dot(n, normalize(float2(0.45, 0.89))) * 0.5 + 0.5, 0.0, 1.0);
    float shadowAlpha = innerBand * shadowBias * mix(0.08, 0.17, darkMode) * clamp(intensity, 0.7, 1.45);

    // 3. 顶部玻璃弧面穹顶反光 (Top Dome Specular)
    float domeY = clamp(1.0 - uv.y * 2.1, 0.0, 1.0);
    float domeFocus = 0.65 + 0.35 * exp(-pow((uv.x - lx) * 1.65, 2.0));
    float domeEdgeFade = smoothstep(0.0, 3.5, distIn);
    float domeAlpha = pow(domeY, 1.9) * domeFocus * domeEdgeFade * mix(0.20, 0.065, darkMode) * min(intensity, 1.55);

    // 4. 双极镜面高光弧线（主光源随 uLightX 流动 + 反向折射次高光）
    float2 lightDir1 = normalize(float2((lx - 0.5) * 2.0, -0.78));
    float2 lightDir2 = -lightDir1;
    float horizFocus = exp(-pow((uv.x - lx) * 1.85, 2.0));
    float oppFocus = exp(-pow((uv.x - (1.0 - lx)) * 1.6, 2.0));

    float spec1 = pow(max(dot(n, lightDir1), 0.0), 1.55) * (0.62 + 0.58 * horizFocus);
    float spec2 = pow(max(dot(n, lightDir2), 0.0), 2.0) * (0.42 + 0.36 * oppFocus);
    float baseRim = 0.16;

    float rimSharp = 1.0 - smoothstep(0.4, 1.65, distIn);
    float rimHalo  = 1.0 - smoothstep(0.6, 3.2, distIn);

    // 5. 极克制棱镜光学色散（仅在最锐利 1.5px 边缘做 0.6px R/G/B 偏移）
    float2 dispStep = n * 0.6;
    float dR = sdRoundedBox(p + dispStep, halfSize, r);
    float dB = sdRoundedBox(p - dispStep, halfSize, r);
    float edgeR = 1.0 - smoothstep(0.2, 1.5, max(-dR, 0.0));
    float edgeG = 1.0 - smoothstep(0.2, 1.5, distIn);
    float edgeB = 1.0 - smoothstep(0.2, 1.5, max(-dB, 0.0));
    float3 dispTint = mix(
        float3(edgeG),
        float3(edgeR * 0.92, edgeG * 0.99, edgeB * 1.07),
        0.38
    );
    float3 coolGlassWhite = mix(float3(0.95, 0.98, 1.0), float3(1.0, 1.0, 1.0), 1.0 - darkMode);

    // 预乘 Alpha SrcOver 物理光学层合成
    float3 outRgb = float3(0.0);
    float outAlpha = 0.0;

    float3 shadowRgb = mix(float3(0.08, 0.11, 0.16), float3(0.01, 0.02, 0.04), darkMode);
    outRgb = shadowRgb * shadowAlpha;
    outAlpha = shadowAlpha;

    float3 fresnelRgb = mix(float3(0.94, 0.97, 1.0), float3(0.82, 0.91, 1.0), darkMode);
    outRgb = outRgb * (1.0 - fresnelAlpha) + fresnelRgb * fresnelAlpha;
    outAlpha = outAlpha * (1.0 - fresnelAlpha) + fresnelAlpha;

    outRgb = outRgb * (1.0 - domeAlpha) + coolGlassWhite * domeAlpha;
    outAlpha = outAlpha * (1.0 - domeAlpha) + domeAlpha;

    float rimHaloStrength = clamp((baseRim * 0.5 + spec1 * 0.58 + spec2 * 0.35) * intensity * mix(0.45, 0.34, darkMode), 0.0, 0.72);
    float haloAlpha = rimHalo * rimHaloStrength;
    float3 haloRgb = mix(float3(0.86, 0.94, 1.0), float3(1.0), 0.45);
    outRgb = outRgb * (1.0 - haloAlpha) + haloRgb * haloAlpha;
    outAlpha = outAlpha * (1.0 - haloAlpha) + haloAlpha;

    float rimSharpStrength = clamp((baseRim + spec1 * 0.85 + spec2 * 0.48) * intensity * mix(0.75, 0.56, darkMode), 0.0, 0.94);
    float sharpAlpha = rimSharp * rimSharpStrength;
    float3 sharpRgb = clamp(dispTint * coolGlassWhite, float3(0.0), float3(1.0));
    outRgb = outRgb * (1.0 - sharpAlpha) + sharpRgb * sharpAlpha;
    outAlpha = outAlpha * (1.0 - sharpAlpha) + sharpAlpha;

    outRgb *= insideMask;
    outAlpha *= insideMask;
    outRgb = min(outRgb, float3(outAlpha));

    return half4(half3(outRgb), half(outAlpha));
}
"""

/**
 * Apple iOS 26 Liquid Glass 光学折射覆盖层修饰器
 * - API 33+：使用 AGSL RuntimeShader + ShaderBrush + drawWithCache 零 GC 分配、120Hz 满帧绘制
 * - API 31–32：自动优雅回退为多层光学高光描边与顶部穹顶反光
 */
fun Modifier.appleLiquidGlassOverlay(
    cornerRadius: Dp,
    lightX: Float = 0.25f,
    intensity: Float = 1.0f,
    isDark: Boolean = true,
    drawOverContent: Boolean = false
): Modifier = composed {
    val density = LocalDensity.current
    val radiusPx = with(density) { cornerRadius.toPx() }
    applyLiquidGlassOverlayInternal(
        radiusProvider = { _, _ -> radiusPx },
        lightX = lightX,
        intensity = intensity,
        isDark = isDark,
        drawOverContent = drawOverContent
    )
}

/**
 * 内部辅助：支持从任意 CornerBasedShape（如 CircleShape / RoundedCornerShape）动态解析像素圆角半径
 */
internal fun Modifier.appleLiquidGlassOverlay(
    shape: Shape,
    lightX: Float = 0.25f,
    intensity: Float = 1.0f,
    isDark: Boolean = true,
    drawOverContent: Boolean = false
): Modifier = composed {
    applyLiquidGlassOverlayInternal(
        radiusProvider = { size, density ->
            if (shape is CornerBasedShape) {
                shape.topStart.toPx(size, density)
            } else {
                with(density) { AppleCardRadius.toPx() }
            }
        },
        lightX = lightX,
        intensity = intensity,
        isDark = isDark,
        drawOverContent = drawOverContent
    )
}

@Composable
private fun Modifier.applyLiquidGlassOverlayInternal(
    radiusProvider: (Size, Density) -> Float,
    lightX: Float,
    intensity: Float,
    isDark: Boolean,
    drawOverContent: Boolean
): Modifier {
    val latestLightX by rememberUpdatedState(lightX.coerceIn(0f, 1f))
    val latestIntensity by rememberUpdatedState(intensity.coerceIn(0.4f, 2.5f))
    val latestIsDark by rememberUpdatedState(isDark)
    val latestRadiusProvider by rememberUpdatedState(radiusProvider)

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { RuntimeShader(APPLE_LIQUID_GLASS_AGSL) }
        val brush = remember(shader) { ShaderBrush(shader) }
        this.drawWithCache {
            val drawOverlay: DrawScope.() -> Unit = {
                if (size.width > 1f && size.height > 1f) {
                    val rPx = latestRadiusProvider(size, this)
                    shader.setFloatUniform("uSize", size.width, size.height)
                    shader.setFloatUniform("uRadius", rPx)
                    shader.setFloatUniform("uLightX", latestLightX)
                    shader.setFloatUniform("uIntensity", latestIntensity)
                    shader.setFloatUniform("uDark", if (latestIsDark) 1f else 0f)
                    drawRect(brush = brush)
                }
            }
            if (drawOverContent) {
                onDrawWithContent {
                    drawContent()
                    drawOverlay()
                }
            } else {
                onDrawBehind {
                    drawOverlay()
                }
            }
        }
    } else {
        this.drawWithCache {
            val drawFallback: DrawScope.() -> Unit = {
                if (size.width > 1f && size.height > 1f) {
                    drawApi31GlassFallback(
                        cornerRadiusPx = latestRadiusProvider(size, this)
                            .coerceIn(0f, min(size.width, size.height) * 0.5f),
                        lightX = latestLightX,
                        intensity = latestIntensity,
                        isDark = latestIsDark
                    )
                }
            }
            if (drawOverContent) {
                onDrawWithContent {
                    drawContent()
                    drawFallback()
                }
            } else {
                onDrawBehind {
                    drawFallback()
                }
            }
        }
    }
}

/**
 * Android 12 (API 31–32) 优雅降级：多层光学镜面高光弧线 + 顶部穹顶反光 + 内层厚度对比
 */
private fun DrawScope.drawApi31GlassFallback(
    cornerRadiusPx: Float,
    lightX: Float,
    intensity: Float,
    isDark: Boolean
) {
    val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
    val domeBrush = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = (if (isDark) 0.08f else 0.24f) * intensity.coerceAtMost(1.4f)),
            Color.White.copy(alpha = (if (isDark) 0.02f else 0.06f) * intensity.coerceAtMost(1.4f)),
            Color.Transparent
        ),
        startY = 0f,
        endY = size.height * 0.48f
    )
    drawRoundRect(brush = domeBrush, cornerRadius = corner)

    val focusX = size.width * lightX
    val outerRimAlpha = ((if (isDark) 0.44f else 0.82f) * intensity).coerceIn(0f, 0.92f)
    val oppRimAlpha = ((if (isDark) 0.24f else 0.46f) * intensity).coerceIn(0f, 0.72f)
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFEAF6FF).copy(alpha = outerRimAlpha),
            Color.White.copy(alpha = if (isDark) 0.09f else 0.14f),
            Color(0xFFD9EEFF).copy(alpha = oppRimAlpha)
        ),
        start = Offset(focusX - size.width * 0.35f, 0f),
        end = Offset(size.width - focusX + size.width * 0.35f, size.height)
    )
    val strokePx = 1.25.dp.toPx()
    drawRoundRect(
        brush = rimBrush,
        cornerRadius = corner,
        style = Stroke(width = strokePx)
    )

    if (size.width > 8f && size.height > 8f) {
        val inset = 2.dp.toPx()
        val innerCorner = CornerRadius(
            (cornerRadiusPx - inset).coerceAtLeast(0f),
            (cornerRadiusPx - inset).coerceAtLeast(0f)
        )
        drawRoundRect(
            color = (if (isDark) Color.Black else Color(0xFF1E293B)).copy(
                alpha = (if (isDark) 0.14f else 0.06f) * intensity.coerceAtMost(1.4f)
            ),
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = innerCorner,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
