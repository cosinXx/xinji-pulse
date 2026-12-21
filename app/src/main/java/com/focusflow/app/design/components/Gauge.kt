package com.focusflow.app.design.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.focusflow.app.design.theme.PulseColors
import kotlin.math.PI
import kotlin.math.sin

/**
 * 信号电平表：用一排高低起伏的竖条表达 0–100 的指数（替代千篇一律的圆环仪表盘）。
 * 未开始 / 无分数时全部为暗轨，不伪造数值。
 * 包络与条形几何在 drawWithCache 中一次性计算，动画值只在绘制阶段读取，避免每帧重组与对象分配。
 */
@Composable
fun SignalScale(
    score: Int?,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint,
    barCount: Int = 34
) {
    val target = ((score ?: 0).coerceIn(0, 100)) / 100f
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 130f),
        label = "signalScale"
    )
    val safeCount = barCount.coerceAtLeast(1)
    val envelope = remember(safeCount) {
        val last = (safeCount - 1f).coerceAtLeast(1f)
        FloatArray(safeCount) { i ->
            val frac = i / last
            0.34f + 0.66f * sin(PI * frac).toFloat()
        }
    }
    val barAlpha = remember(safeCount) {
        val last = (safeCount - 1f).coerceAtLeast(1f)
        FloatArray(safeCount) { i ->
            val frac = i / last
            (0.55f + 0.35f * sin(PI * frac).toFloat()).coerceIn(0f, 1f)
        }
    }
    Spacer(
        modifier = modifier.drawWithCache {
            val gap = 3.dp.toPx()
            val barW = ((size.width - gap * (safeCount - 1)) / safeCount).coerceAtLeast(1f)
            val step = barW + gap
            val barCorner = CornerRadius(barW / 2f)
            val activeColor = color
            val activeAlphas = Array(safeCount) { activeColor.copy(alpha = barAlpha[it]) }
            val trackColor = PulseColors.hairlineStrong
            val headColor = PulseColors.textPrimary
            val hasScore = score != null
            onDrawBehind {
                val current = progress
                for (i in 0 until safeCount) {
                    val frac = i / (safeCount - 1f).coerceAtLeast(1f)
                    val h = (size.height * envelope[i]).coerceAtLeast(2f)
                    val x = i * step
                    val active = hasScore && frac <= current
                    val headGlow = active && frac > current - 0.05f
                    drawRoundRect(
                        color = when {
                            !active -> trackColor
                            headGlow -> headColor
                            else -> activeAlphas[i]
                        },
                        topLeft = Offset(x, size.height - h),
                        size = Size(barW, h),
                        cornerRadius = barCorner
                    )
                }
            }
        }
    )
}
