package com.focusflow.app.design.glass

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.focusflow.app.design.theme.PulseColors

/** 液态玻璃材质：clear = 透明折射玻璃，tinted = 实色玻璃（带同一套边缘光照） */
enum class GlassMaterial { Clear, Tinted }

/**
 * 液态玻璃背景层：移植 https://www.shenduzhiyou.com（LiquidGlass，MIT）的光学模型。
 *
 * 从 [LocalAppBackdrop] 取整屏背景底片，在 AGSL 着色器中按自身屏幕位置做边缘折射、色散、
 * 边缘磨砂 / 中心锐利、顶部反射、内阴影、侧缘高光、菲涅尔与底部暖色焦散；文字与图标由调用方
 * 作为独立内容层绘制在玻璃之上，因此保持锐利清晰。
 *
 * 降级策略：
 *  - LITE 轻量档：不透明平面 + 发丝线（最省电）；
 *  - API < 33 或未录制到底片：参考组件库 CSS fallback 的纯绘制玻璃（半透明底 + 顶部微光 + 亮边）。
 */
@Composable
fun LiquidGlassBackdrop(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    material: GlassMaterial = GlassMaterial.Clear,
    tintColor: Color = Color.Unspecified,
    tintAlpha: Float = 0.6f,
    refraction: Float = 1f,
    dispersion: Float = 0.12f,
    blur: Dp = 0.dp,
    saturation: Float = 1f,
    strength: Float = 1f,
    edgeClear: Float = 0.2f,
    rim: Float = 1f,
    rimWidth: Float = 1f,
    fresnel: Float = 1f,
    inner: Float = 1f,
    reflection: Float = 1f,
    caustic: Float = 1f,
    shadowElevation: Dp = 0.dp
) {
    val colors = GlassTheme.colors
    val isLight = colors.tint.red > 0.5f
    val customTint = tintColor != Color.Unspecified
    val bodyTint = if (!customTint) {
        if (isLight) Color.White else Color.Black
    } else {
        tintColor
    }
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val backdrop: GraphicsLayer? = LocalAppBackdrop.current

    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var sizePx by remember { mutableStateOf(IntSize.Zero) }

    val quality = GlassTheme.quality
    val apiOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val useShader = quality != GlassQuality.LITE && apiOk && backdrop != null && sizePx.width > 0
    val density = LocalDensity.current.density
    val full = quality == GlassQuality.FULL
    val radiusPx = with(LocalDensity.current) { cornerRadius.toPx() }
    val blurPx = with(LocalDensity.current) { blur.toPx() }
    val effectiveStrength = strength * if (full) 1f else 0.92f

    val effect = remember(
        useShader, sizePx, radiusPx, density, material, bodyTint, tintAlpha, refraction, dispersion,
        blurPx, saturation, effectiveStrength, edgeClear, rim, rimWidth, fresnel, inner, reflection, caustic
    ) {
        if (!useShader) {
            null
        } else {
            LiquidGlassShader.createLiquidEffect(
                width = sizePx.width.toFloat(),
                height = sizePx.height.toFloat(),
                cornerRadiusPx = radiusPx,
                density = density,
                textured = material == GlassMaterial.Clear,
                tintColor = bodyTint,
                tintAlpha = tintAlpha,
                surfaceColor = PulseColors.bg,
                refraction = refraction,
                dispersion = dispersion,
                blurPx = blurPx,
                saturation = saturation,
                strength = effectiveStrength,
                edgeClear = edgeClear,
                rimTune = rim,
                rimWidth = rimWidth,
                fresnelTune = fresnel,
                innerTune = inner,
                reflectionTune = reflection,
                causticTune = caustic
            )
        }
    }

    val positioned = modifier.onGloballyPositioned { coords ->
        if (sizePx != coords.size) sizePx = coords.size
        val pos = coords.positionInRoot()
        if (rootPos != pos) rootPos = pos
    }
    val shadowed = if (shadowElevation > 0.dp) {
        positioned.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.42f),
            spotColor = Color.Black.copy(alpha = 0.52f)
        )
    } else {
        positioned
    }

    if (useShader && effect != null && backdrop != null) {
        Spacer(
            shadowed
                .graphicsLayer {
                    renderEffect = effect
                    clip = true
                    this.shape = shape
                }
                .drawBehind {
                    translate(left = -rootPos.x, top = -rootPos.y) {
                        drawLayer(backdrop)
                    }
                }
        )
    } else {
        Spacer(
            shadowed
                .clip(shape)
                .drawWithCache {
                    val r = CornerRadius(cornerRadius.toPx())
                    val stroke = 1.dp.toPx()
                    val lite = quality == GlassQuality.LITE
                    if (lite) {
                        val base = if (material == GlassMaterial.Tinted || customTint) {
                            Brush.verticalGradient(
                                listOf(bodyTint.copy(alpha = 0.90f), bodyTint.copy(alpha = 0.80f))
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(
                                    PulseColors.surfaceTint.copy(alpha = 0.96f),
                                    PulseColors.surfaceTint.copy(alpha = 0.92f)
                                )
                            )
                        }
                        onDrawBehind {
                            drawRoundRect(brush = base, cornerRadius = r)
                            drawRoundRect(
                                color = colors.hairline,
                                topLeft = Offset(stroke / 2f, stroke / 2f),
                                size = Size(size.width - stroke, size.height - stroke),
                                style = Stroke(stroke),
                                cornerRadius = r
                            )
                        }
                    } else {
                        // 参考库 CSS fallback：半透明底 + 顶部微光 + 亮边，克制不发光
                        val baseAlpha = if (material == GlassMaterial.Tinted) 0.96f else tintAlpha.coerceIn(0f, 0.94f)
                        val base = Brush.verticalGradient(
                            listOf(
                                bodyTint.copy(alpha = (baseAlpha * 0.96f).coerceIn(0f, 0.96f)),
                                bodyTint.copy(alpha = (baseAlpha * 0.90f).coerceIn(0f, 0.96f))
                            )
                        )
                        val sheen = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = if (isLight) 0.16f else 0.10f),
                            0.42f to Color.Transparent
                        )
                        val bottomShade = Brush.verticalGradient(
                            0.62f to Color.Transparent,
                            1f to Color.Black.copy(alpha = if (isLight) 0.05f else 0.16f)
                        )
                        val rimBrush = Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = if (isLight) 0.78f else 0.42f),
                                Color.Transparent,
                                Color.Black.copy(alpha = if (isLight) 0.08f else 0.22f)
                            )
                        )
                        onDrawBehind {
                            drawRoundRect(brush = base, cornerRadius = r)
                            drawRoundRect(brush = sheen, cornerRadius = r)
                            drawRoundRect(brush = bottomShade, cornerRadius = r)
                            drawRoundRect(
                                brush = rimBrush,
                                topLeft = Offset(stroke / 2f, stroke / 2f),
                                size = Size(size.width - stroke, size.height - stroke),
                                style = Stroke(stroke),
                                cornerRadius = r
                            )
                        }
                    }
                }
        )
    }
}
