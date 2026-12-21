package com.focusflow.app.design.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 液态玻璃材质容器（V6.3 轻量版）。
 *
 * 旧版会录制调用方 backdrop 到 GraphicsLayer，并用 AGSL 折射着色器 / RenderEffect 高斯模糊
 * 重绘背景，存在离屏图层与逐帧模糊开销。V6.3 起统一改为纯绘制轻量玻璃：
 *  - 半透明垂直渐变底（保留透底层次）；
 *  - 顶部斜向微高光（LITE 档位关闭）；
 *  - 1dp 渐变细描边 + 可选发丝内线（仅 FULL 档位）；
 * 零离屏层、零 RenderEffect、零着色器。
 *
 * 所有旧参数（backdrop / refraction / chroma / blurRadius / sweep 等）保持签名兼容，
 * 仅作为视觉/档位语义保留，不再触发高成本渲染。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    backdrop: GraphicsLayer? = null,
    cornerRadius: Dp = 28.dp,
    tint: Color = GlassTheme.colors.tint,
    tintAlpha: Float = 0.16f,
    refraction: Float = 0.10f,
    chroma: Float = 0.035f,
    blurRadius: Dp = 14.dp,
    rimStrength: Float = 0.9f,
    sweep: Float = -1f,
    sweepStrength: Float = 0f,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val colors = GlassTheme.colors
    val quality = GlassTheme.quality
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val r = CornerRadius(cornerRadius.toPx())
                val stroke = 1.dp.toPx()
                // 半透明渐变底：上亮下淡，保持玻璃透底感
                val base = Brush.verticalGradient(
                    colors = listOf(
                        tint.copy(alpha = (tintAlpha + 0.10f).coerceAtMost(0.9f)),
                        tint.copy(alpha = (tintAlpha * 0.7f + 0.04f).coerceAtMost(0.9f))
                    )
                )
                // 渐变细描边：上亮下淡
                val rimAlpha = rimStrength.coerceIn(0.35f, 1f)
                val rim = Brush.verticalGradient(
                    colors = listOf(
                        colors.rimTop.copy(alpha = colors.rimTop.alpha * rimAlpha),
                        colors.rimBottom
                    )
                )
                // 顶部微高光：仅均衡 / 完整档位保留，LITE 档位直接省略
                val sheen = if (quality != GlassQuality.LITE) {
                    Brush.linearGradient(
                        colors = listOf(Color.White.copy(alpha = 0.08f), Color.Transparent),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.7f, size.height * 0.9f)
                    )
                } else {
                    null
                }
                onDrawBehind {
                    drawRoundRect(brush = base, cornerRadius = r)
                    if (sheen != null) drawRoundRect(brush = sheen, cornerRadius = r)
                    drawRoundRect(
                        brush = rim,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(
                            (size.width - stroke).coerceAtLeast(0f),
                            (size.height - stroke).coerceAtLeast(0f)
                        ),
                        style = Stroke(stroke),
                        cornerRadius = r
                    )
                    if (quality == GlassQuality.FULL) {
                        drawRoundRect(
                            color = colors.hairline,
                            topLeft = Offset(stroke, stroke),
                            size = Size(
                                (size.width - stroke * 2f).coerceAtLeast(0f),
                                (size.height - stroke * 2f).coerceAtLeast(0f)
                            ),
                            style = Stroke(stroke * 0.5f),
                            cornerRadius = r
                        )
                    }
                }
            }
    ) {
        content()
    }
}

/**
 * 兼容旧调用方的简易玻璃容器（无背景捕获，走渐变玻璃 + 细描边）。
 * 新代码优先使用 [LiquidGlassSurface]。
 */
@Composable
fun LiquidGlassBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 28.dp,
    highlighted: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {}
) {
    LiquidGlassSurface(
        modifier = modifier,
        cornerRadius = cornerRadius,
        tint = if (highlighted) GlassTheme.colors.tintStrong else GlassTheme.colors.tint,
        tintAlpha = if (highlighted) 0.34f else 0.22f,
        rimStrength = if (highlighted) 1.1f else 0.8f,
        content = content
    )
}
