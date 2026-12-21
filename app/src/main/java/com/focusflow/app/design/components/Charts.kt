package com.focusflow.app.design.components

import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusflow.app.core.TimeUtils
import com.focusflow.app.design.theme.PulseColors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** 图表数据点（时间戳 + 数值） */
data class ChartPoint(val timestamp: Long, val value: Float)

/** 降采样：点数过多时按桶平均，保证绘制流畅 */
fun downsamplePoints(points: List<ChartPoint>, maxPoints: Int): List<ChartPoint> {
    if (points.size <= maxPoints || maxPoints < 4) return points
    val bucket = points.size.toFloat() / maxPoints
    val result = ArrayList<ChartPoint>(maxPoints)
    var i = 0
    while (i < points.size) {
        val end = ((i + bucket).toInt()).coerceAtMost(points.size).coerceAtLeast(i + 1)
        var sum = 0f
        var count = 0
        for (j in i until end) {
            sum += points[j].value
            count++
        }
        if (count > 0) result.add(ChartPoint(points[(i + end) / 2].timestamp, sum / count))
        i = end
    }
    return result
}

/** 浮点序列降采样：限制采样点数，避免 Canvas 每帧遍历过长数组 */
private fun downsampleFloats(values: List<Float>, maxPoints: Int): List<Float> {
    if (values.size <= maxPoints || maxPoints < 4) return values
    val bucket = values.size.toFloat() / maxPoints
    val result = ArrayList<Float>(maxPoints)
    var i = 0
    while (i < values.size) {
        val end = (i + bucket).toInt().coerceAtMost(values.size).coerceAtLeast(i + 1)
        var sum = 0f
        var count = 0
        for (j in i until end) {
            sum += values[j]
            count++
        }
        if (count > 0) result.add(sum / count)
        i = end
    }
    return result
}

/** 折线图分段缓存几何：路径与填充只构建一次，绘制阶段仅读取动画/选中状态 */
private class LineSegmentGeometry(
    val linePath: Path,
    val fillPath: Path?,
    val single: Offset?
)

/**
 * 平滑折线图：贝塞尔曲线 + 渐变填充 + 进入动画 + 点击/拖动交互提示。
 * 空数据时显示空状态文案（由调用方传入 emptyText）。
 * 几何、画笔、渐变与坐标文字在 drawWithCache 中缓存，每帧只做路径绘制。
 */
@Composable
fun LineChart(
    points: List<ChartPoint>,
    modifier: Modifier = Modifier,
    lineColor: Color = PulseColors.mint,
    valueRange: ClosedFloatingPointRange<Float>? = null,
    unit: String = "",
    valueFormatter: (Float) -> String = { it.toInt().toString() },
    timeFormatter: (Long) -> String = { TimeUtils.formatClockTime(it) },
    showGrid: Boolean = true,
    maxPoints: Int = 160,
    emptyText: String = "暂无数据",
    /** 相邻点时间间隔超过该值时断开曲线，真实展示数据缺口（不连线伪造连续性） */
    gapMs: Long = 45_000L,
    /** 在最新数据点上绘制高亮圆点（带光晕），让「当前值」一眼可见 */
    highlightLast: Boolean = false
) {
    if (points.size < 2) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(text = emptyText, color = PulseColors.textMuted, fontSize = 12.sp)
        }
        return
    }
    val sampled = remember(points, maxPoints) { downsamplePoints(points, maxPoints) }
    val segments = remember(sampled, gapMs) {
        val result = ArrayList<List<ChartPoint>>()
        var current = ArrayList<ChartPoint>()
        for (p in sampled) {
            if (current.isNotEmpty() && p.timestamp - current.last().timestamp > gapMs) {
                result.add(current)
                current = ArrayList()
            }
            current.add(p)
        }
        if (current.isNotEmpty()) result.add(current)
        result
    }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(650))
    }
    var selected by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(sampled) { selected = null }
    LaunchedEffect(selected) {
        if (selected != null) {
            delay(3500)
            selected = null
        }
    }

    Box(
        modifier = modifier
            .pointerInput(sampled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun pick(x: Float) {
                        val width = size.width.toFloat()
                        if (sampled.isEmpty() || width <= 0f) return
                        val padL = 6.dp.toPx()
                        val padR = 6.dp.toPx()
                        val plotW = (width - padL - padR).coerceAtLeast(1f)
                        val tMin = sampled.first().timestamp
                        val tMax = sampled.last().timestamp
                        val frac = ((x - padL) / plotW).coerceIn(0f, 1f)
                        val t = tMin + (frac * (tMax - tMin)).toLong()
                        selected = sampled.indices.minByOrNull { abs(sampled[it].timestamp - t) }
                    }
                    pick(down.position.x)
                    down.consume()
                    drag(down.id) { change ->
                        pick(change.position.x)
                        change.consume()
                    }
                }
            }
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val padL = 6.dp.toPx()
                    val padR = 6.dp.toPx()
                    val padT = 14.dp.toPx()
                    val padB = 20.dp.toPx()
                    val plotW = (size.width - padL - padR).coerceAtLeast(1f)
                    val plotH = (size.height - padT - padB).coerceAtLeast(1f)

                    val dataMin = sampled.minOf { it.value }
                    val dataMax = sampled.maxOf { it.value }
                    val vMin: Float
                    val vMax: Float
                    if (valueRange != null) {
                        vMin = valueRange.start
                        vMax = valueRange.endInclusive
                    } else {
                        val span = (dataMax - dataMin).coerceAtLeast(1f)
                        vMin = dataMin - span * 0.12f
                        vMax = dataMax + span * 0.12f
                    }
                    val vSpan = (vMax - vMin).coerceAtLeast(0.0001f)
                    val tMin = sampled.first().timestamp
                    val tMax = sampled.last().timestamp
                    val tSpan = (tMax - tMin).toFloat()
                    fun xOf(t: Long): Float =
                        padL + if (tSpan == 0f) plotW / 2f else ((t - tMin) / tSpan) * plotW
                    fun yOf(v: Float): Float =
                        padT + (1f - ((v - vMin) / vSpan)) * plotH

                    val xs = FloatArray(sampled.size) { xOf(sampled[it].timestamp) }
                    val ys = FloatArray(sampled.size) { yOf(sampled[it].value) }

                    val geometries = ArrayList<LineSegmentGeometry>(segments.size)
                    for (seg in segments) {
                        if (seg.size == 1) {
                            val p = seg[0]
                            geometries.add(
                                LineSegmentGeometry(
                                    linePath = Path(),
                                    fillPath = null,
                                    single = Offset(xOf(p.timestamp), yOf(p.value))
                                )
                            )
                            continue
                        }
                        val linePath = Path()
                        seg.forEachIndexed { i, p ->
                            val x = xOf(p.timestamp)
                            val y = yOf(p.value)
                            if (i == 0) {
                                linePath.moveTo(x, y)
                            } else {
                                val prevX = xOf(seg[i - 1].timestamp)
                                val prevY = yOf(seg[i - 1].value)
                                val midX = (prevX + x) / 2f
                                linePath.cubicTo(midX, prevY, midX, y, x, y)
                            }
                        }
                        val fillPath = Path().apply {
                            addPath(linePath)
                            lineTo(xOf(seg.last().timestamp), padT + plotH)
                            lineTo(xOf(seg.first().timestamp), padT + plotH)
                            close()
                        }
                        geometries.add(LineSegmentGeometry(linePath, fillPath, null))
                    }

                    val fillBrush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.26f), lineColor.copy(alpha = 0.0f)),
                        startY = padT,
                        endY = padT + plotH
                    )
                    val lineStroke = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val axisPaint = Paint().apply {
                        isAntiAlias = true
                        color = android.graphics.Color.parseColor(
                            if (PulseColors.isLight) "#738A84" else "#7E8B9C"
                        )
                        textSize = 9.sp.toPx()
                    }
                    val bubblePaint = Paint().apply {
                        isAntiAlias = true
                        color = if (PulseColors.isLight) {
                            android.graphics.Color.parseColor("#0B1B18")
                        } else {
                            android.graphics.Color.WHITE
                        }
                        textSize = 11.sp.toPx()
                        textAlign = Paint.Align.CENTER
                    }
                    val gridColor = PulseColors.hairline
                    val inkColor = PulseColors.ink
                    val inkElevated = PulseColors.inkElevated
                    val vMaxLabel = valueFormatter(vMax)
                    val vMinLabel = valueFormatter(vMin)
                    val tMinLabel = timeFormatter(tMin)
                    val tMaxLabel = timeFormatter(tMax)
                    val topLabelY = padT + 10.sp.toPx()
                    val bottomLabelY = padT + plotH - 2f
                    val timeLabelY = size.height - 4.dp.toPx()
                    val gridEndX = size.width - padR
                    val singleRadius = 2.4.dp.toPx()
                    val lineColorAlpha35 = lineColor.copy(alpha = 0.35f)
                    val lineColorAlpha25 = lineColor.copy(alpha = 0.25f)
                    val lineColorAlpha20 = lineColor.copy(alpha = 0.20f)
                    val lastPoint = if (highlightLast && sampled.isNotEmpty()) {
                        Offset(xs.last(), ys.last())
                    } else null

                    onDrawBehind {
                        if (showGrid) {
                            for (i in 0..2) {
                                val y = padT + plotH * i / 2f
                                drawLine(
                                    color = gridColor,
                                    start = Offset(padL, y),
                                    end = Offset(gridEndX, y),
                                    strokeWidth = 1f
                                )
                            }
                            axisPaint.textAlign = Paint.Align.LEFT
                            drawContext.canvas.nativeCanvas.drawText(vMaxLabel, padL + 2f, topLabelY, axisPaint)
                            drawContext.canvas.nativeCanvas.drawText(vMinLabel, padL + 2f, bottomLabelY, axisPaint)
                        }
                        // 横轴首尾时间
                        axisPaint.textAlign = Paint.Align.LEFT
                        drawContext.canvas.nativeCanvas.drawText(tMinLabel, padL, timeLabelY, axisPaint)
                        axisPaint.textAlign = Paint.Align.RIGHT
                        drawContext.canvas.nativeCanvas.drawText(tMaxLabel, gridEndX, timeLabelY, axisPaint)

                        val revealValue = reveal.value
                        // 曲线路径：按数据缺口分段绘制，断连处不连线
                        clipRect(right = size.width * revealValue) {
                            for (g in geometries) {
                                if (g.single != null) {
                                    drawCircle(color = lineColor, radius = singleRadius, center = g.single)
                                } else {
                                    g.fillPath?.let { drawPath(path = it, brush = fillBrush) }
                                    drawPath(path = g.linePath, color = lineColor, style = lineStroke)
                                }
                            }
                        }

                        // 选中点：竖线 + 圆点 + 气泡
                        val idx = selected
                        if (idx != null && idx in sampled.indices) {
                            val p = sampled[idx]
                            val x = xs[idx]
                            val y = ys[idx]
                            drawLine(
                                color = lineColorAlpha35,
                                start = Offset(x, padT),
                                end = Offset(x, padT + plotH),
                                strokeWidth = 1.dp.toPx()
                            )
                            drawCircle(color = lineColorAlpha25, radius = 9.dp.toPx(), center = Offset(x, y))
                            drawCircle(color = lineColor, radius = 4.5.dp.toPx(), center = Offset(x, y))
                            drawCircle(color = inkColor, radius = 2.dp.toPx(), center = Offset(x, y))

                            val text = "${valueFormatter(p.value)}$unit · ${timeFormatter(p.timestamp)}"
                            val textW = bubblePaint.measureText(text)
                            val bubbleW = textW + 18.dp.toPx()
                            val bubbleH = 24.dp.toPx()
                            val bubbleX = (x - bubbleW / 2f).coerceIn(padL, size.width - padR - bubbleW)
                            val bubbleY = padT
                            drawRoundRect(
                                color = inkElevated.copy(alpha = 0.96f),
                                topLeft = Offset(bubbleX, bubbleY),
                                size = Size(bubbleW, bubbleH),
                                cornerRadius = CornerRadius(12.dp.toPx())
                            )
                            drawRoundRect(
                                color = lineColorAlpha35,
                                topLeft = Offset(bubbleX, bubbleY),
                                size = Size(bubbleW, bubbleH),
                                cornerRadius = CornerRadius(12.dp.toPx()),
                                style = Stroke(width = 1.dp.toPx())
                            )
                            drawContext.canvas.nativeCanvas.drawText(
                                text,
                                bubbleX + bubbleW / 2f,
                                bubbleY + bubbleH / 2f + 4.dp.toPx(),
                                bubblePaint
                            )
                        }

                        // 最新点高亮：光晕 + 圆点 + 内芯
                        if (lastPoint != null && revealValue >= 0.99f) {
                            drawCircle(color = lineColorAlpha20, radius = 8.dp.toPx(), center = lastPoint)
                            drawCircle(color = lineColor, radius = 4.2.dp.toPx(), center = lastPoint)
                            drawCircle(color = inkColor, radius = 1.8.dp.toPx(), center = lastPoint)
                        }
                    }
                }
        )
    }
}

/** 柱状图（每日学习时长等）：渐变改为缓存纯色，几何与画笔在 drawWithCache 中一次性构建 */
@Composable
fun BarChart(
    values: List<Float>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    barColor: Color = PulseColors.mint,
    valueFormatter: (Float) -> String = { it.toInt().toString() }
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(600))
    }
    val maxValue = remember(values) { (values.maxOrNull() ?: 0f).coerceAtLeast(1f) }
    val highlightIndex = remember(values) { values.indexOfLast { it > 0f } }
    val highlightLabel = remember(values, highlightIndex, valueFormatter) {
        if (highlightIndex in values.indices) valueFormatter(values[highlightIndex]) else ""
    }
    Spacer(
        modifier = modifier.drawWithCache {
            val padBottom = 20.dp.toPx()
            val padTop = 16.dp.toPx()
            val plotH = (size.height - padBottom - padTop).coerceAtLeast(1f)
            val count = values.size
            val slot = if (count > 0) size.width / count else 0f
            val barW = (slot * 0.46f).coerceAtMost(22.dp.toPx())
            val trackW = 1.dp.toPx()
            val trackCorner = CornerRadius(trackW / 2f)
            val barCorner = CornerRadius(barW / 2f)
            val labelPaint = Paint().apply {
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                color = android.graphics.Color.parseColor(
                    if (PulseColors.isLight) "#738A84" else "#7E8B9C"
                )
                textSize = 10.sp.toPx()
            }
            val valuePaint = Paint().apply {
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                color = android.graphics.Color.parseColor(
                    if (PulseColors.isLight) "#0B1B18" else "#F2FAF7"
                )
                textSize = 10.sp.toPx()
            }
            val trackColor = PulseColors.track
            val normalColor = barColor.copy(alpha = 0.62f)
            val highlightColor = barColor
            val labelY = size.height - 4.dp.toPx()
            val valueYOffset = 5.dp.toPx()
            val minValueY = 10.sp.toPx()
            onDrawBehind {
                if (count == 0) return@onDrawBehind
                val rv = reveal.value
                val canvas = drawContext.canvas.nativeCanvas
                for (i in 0 until count) {
                    val v = values[i]
                    val cx = slot * i + slot / 2f
                    val h = (v / maxValue) * plotH * rv
                    val top = padTop + plotH - h
                    val left = cx - barW / 2f
                    val highlighted = i == highlightIndex
                    // 轨道：即使当天没有学习也画一根极细的底线，保持节奏感
                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset(cx - trackW / 2f, padTop),
                        size = Size(trackW, plotH),
                        cornerRadius = trackCorner
                    )
                    if (h > 0.5f) {
                        drawRoundRect(
                            color = if (highlighted) highlightColor else normalColor,
                            topLeft = Offset(left, top),
                            size = Size(barW, h),
                            cornerRadius = barCorner
                        )
                        if (highlighted) {
                            canvas.drawText(
                                highlightLabel,
                                cx,
                                (top - valueYOffset).coerceAtLeast(minValueY),
                                valuePaint
                            )
                        }
                    }
                    if (i < labels.size) {
                        canvas.drawText(labels[i], cx, labelY, labelPaint)
                    }
                }
            }
        }
    )
}

/** 迷你趋势线（卡片内使用，无坐标轴） */
@Composable
fun Sparkline(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint,
    strokeWidth: Dp = 1.8.dp
) {
    val sampled = remember(values) { downsampleFloats(values, 120) }
    Spacer(
        modifier = modifier.drawWithCache {
            val strokePx = strokeWidth.toPx()
            val strokeStyle = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val emptyColor = color.copy(alpha = 0.25f)
            val linePath: Path? = if (sampled.size >= 2) {
                val minV = sampled.min()
                val maxV = sampled.max()
                val span = (maxV - minV).coerceAtLeast(0.001f)
                val padY = strokePx
                val plotH = (size.height - padY * 2f).coerceAtLeast(1f)
                val stepX = size.width / (sampled.size - 1)
                fun yOf(v: Float): Float = padY + (1f - (v - minV) / span) * plotH
                val path = Path()
                sampled.forEachIndexed { i, v ->
                    val x = i * stepX
                    val y = yOf(v)
                    if (i == 0) {
                        path.moveTo(x, y)
                    } else {
                        val prevX = (i - 1) * stepX
                        val prevY = yOf(sampled[i - 1])
                        val midX = (prevX + x) / 2f
                        path.cubicTo(midX, prevY, midX, y, x, y)
                    }
                }
                path
            } else null
            onDrawBehind {
                if (linePath == null) {
                    drawLine(
                        color = emptyColor,
                        start = Offset(0f, size.height / 2f),
                        end = Offset(size.width, size.height / 2f),
                        strokeWidth = strokePx
                    )
                } else {
                    drawPath(path = linePath, color = color, style = strokeStyle)
                }
            }
        }
    )
}

/** 单周期心电波形查找表（512 点），绘制时线性插值，避免每帧多次 exp 计算 */
private const val ECG_LUT_SIZE = 512

private fun buildEcgLut(): FloatArray = FloatArray(ECG_LUT_SIZE) { i ->
    ecgShape(i.toFloat() / ECG_LUT_SIZE)
}

private fun sampleEcgLut(lut: FloatArray, pos: Float): Float {
    val wrapped = pos - kotlin.math.floor(pos)
    val idx = wrapped * lut.size
    val i0 = idx.toInt() % lut.size
    val i1 = (i0 + 1) % lut.size
    val frac = idx - idx.toInt()
    return lut[i0] + (lut[i1] - lut[i0]) * frac
}

/** 动画心电波形（心率为 0 / 未连接时保持低幅呼吸曲线；动画值仅在绘制阶段读取，零每帧重组） */
@Composable
fun HeartWave(
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint,
    active: Boolean = true
) {
    val phaseState = if (active) {
        val transition = rememberInfiniteTransition(label = "heartWave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "phase"
        )
    } else null
    val path = remember { Path() }
    val lut = remember { buildEcgLut() }
    Spacer(
        modifier = modifier.drawWithCache {
            val glowStroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val mainStroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glowColor = color.copy(alpha = 0.18f)
            val mainColor = color
            val isActive = active
            onDrawBehind {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@onDrawBehind
                val mid = h * 0.55f
                val amp = if (isActive) h * 0.42f else h * 0.12f
                val cycles = 2f
                val phase = phaseState?.value ?: 0f
                path.reset()
                val steps = 160
                for (i in 0..steps) {
                    val fx = i.toFloat() / steps
                    val t = ((fx * cycles + phase) % 1f)
                    val y = mid - amp * sampleEcgLut(lut, t)
                    val x = fx * w
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                // 光晕 + 主线
                drawPath(path = path, color = glowColor, style = glowStroke)
                drawPath(path = path, color = mainColor, style = mainStroke)
            }
        }
    )
}

/** 单个心动周期的简化波形：P 波 + QRS 波群 + T 波 */
private fun ecgShape(t: Float): Float {
    fun gauss(center: Float, width: Float): Float {
        val d = (t - center) / width
        return exp(-(d * d))
    }
    return (-0.12f * gauss(0.16f, 0.035f) +
        0.10f * gauss(0.34f, 0.012f) -
        0.22f * gauss(0.385f, 0.012f) +
        1.0f * gauss(0.42f, 0.016f) -
        0.45f * gauss(0.455f, 0.018f) +
        0.10f * gauss(0.50f, 0.02f) +
        0.22f * gauss(0.68f, 0.055f))
}

/** 绘制一条带光晕的圆弧（供仪表盘复用） */
internal fun DrawScope.drawGlowArc(
    startAngle: Float,
    sweepAngle: Float,
    topLeft: Offset,
    arcSize: Size,
    color: Color,
    strokeWidth: Float
) {
    if (sweepAngle <= 0f) return
    drawArc(
        color = color.copy(alpha = 0.16f),
        startAngle = startAngle,
        sweepAngle = sweepAngle,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = strokeWidth * 2.2f, cap = StrokeCap.Round)
    )
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = sweepAngle,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
    )
}

/**
 * 环形进度：渐变弧 + 圆头端点 + 端点光晕 + 入场描边动画，中心为内容插槽。
 * progress 允许大于 1（视觉上封顶 1，中心数字由调用方自行展示真实值）。
 */
@Composable
fun RingProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 9.dp,
    colors: List<Color> = listOf(PulseColors.mint, PulseColors.mintDeep),
    trackColor: Color = PulseColors.track,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "ringProgress"
    )
    val sweepBrush = remember(colors) { Brush.sweepGradient(colors = colors) }
    val glowColor = colors.first().copy(alpha = 0.16f)
    val endGlowColor = colors.last().copy(alpha = 0.25f)
    val endColor = colors.last()
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val stroke = strokeWidth.toPx()
                    val diameter = min(size.width, size.height) - stroke * 1.6f
                    val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                    val arcSize = Size(diameter, diameter)
                    val cx = topLeft.x + diameter / 2f
                    val cy = topLeft.y + diameter / 2f
                    val radius = diameter / 2f
                    val trackStroke = Stroke(width = stroke, cap = StrokeCap.Round)
                    val glowStroke = Stroke(width = stroke * 2.1f, cap = StrokeCap.Round)
                    val mainStroke = Stroke(width = stroke, cap = StrokeCap.Round)
                    val endGlowRadius = stroke * 0.95f
                    val endRadius = stroke * 0.5f
                    onDrawBehind {
                        if (diameter <= 0f) return@onDrawBehind
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = trackStroke
                        )
                        val a = animated
                        if (a > 0.004f) {
                            val sweep = 360f * a
                            drawArc(
                                color = glowColor,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = glowStroke
                            )
                            drawArc(
                                brush = sweepBrush,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = mainStroke
                            )
                            // 端点圆头
                            val angleRad = Math.toRadians((-90f + sweep).toDouble())
                            val endX = cx + radius * cos(angleRad).toFloat()
                            val endY = cy + radius * sin(angleRad).toFloat()
                            drawCircle(color = endGlowColor, radius = endGlowRadius, center = Offset(endX, endY))
                            drawCircle(color = endColor, radius = endRadius, center = Offset(endX, endY))
                        }
                    }
                }
        )
        content()
    }
}

/**
 * 迷你趋势波形：平滑贝塞尔折线 + 渐变面积填充 + 末点圆点 + 入场展开动画。
 * 数据不足时绘制一条极淡的静态呼吸曲线作为优雅空态（不伪造数据）。
 */
@Composable
fun MiniWaveform(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.coral,
    fillAlpha: Float = 0.22f,
    strokeWidth: Dp = 1.8.dp
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
    }
    val sampled = remember(values) { downsampleFloats(values, 120) }
    Spacer(
        modifier = modifier.drawWithCache {
            val stroke = strokeWidth.toPx()
            val padY = stroke * 1.5f
            val plotH = (size.height - padY * 2f).coerceAtLeast(1f)
            val mid = size.height / 2f
            val strokeStyle = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val emptyColor = color.copy(alpha = 0.16f)
            if (sampled.size < 2) {
                // 空态：淡静态波纹，仅示意「等待真实数据」
                val path = Path()
                val steps = 48
                for (i in 0..steps) {
                    val fx = i.toFloat() / steps
                    val x = fx * size.width
                    val y = mid - plotH * 0.16f * sin(fx * 2f * Math.PI.toFloat() * 1.5f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                onDrawBehind {
                    drawPath(
                        path = path,
                        color = emptyColor,
                        style = strokeStyle
                    )
                }
            } else {
                val minV = sampled.min()
                val maxV = sampled.max()
                val span = (maxV - minV).coerceAtLeast(0.001f)
                val stepX = size.width / (sampled.size - 1)
                fun yOf(v: Float): Float = padY + (1f - (v - minV) / span) * plotH
                val linePath = Path()
                sampled.forEachIndexed { i, v ->
                    val x = i * stepX
                    val y = yOf(v)
                    if (i == 0) {
                        linePath.moveTo(x, y)
                    } else {
                        val prevX = (i - 1) * stepX
                        val prevY = yOf(sampled[i - 1])
                        val midX = (prevX + x) / 2f
                        linePath.cubicTo(midX, prevY, midX, y, x, y)
                    }
                }
                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                val fillBrush = Brush.verticalGradient(
                    colors = listOf(color.copy(alpha = fillAlpha), color.copy(alpha = 0f)),
                    startY = padY,
                    endY = size.height
                )
                val lastX = (sampled.size - 1) * stepX
                val lastY = yOf(sampled.last())
                val dotGlowColor = color.copy(alpha = 0.22f)
                onDrawBehind {
                    val rv = reveal.value
                    clipRect(right = size.width * rv) {
                        drawPath(path = fillPath, brush = fillBrush)
                        drawPath(path = linePath, color = color, style = strokeStyle)
                    }
                    // 末点圆点
                    if (rv >= 0.99f) {
                        drawCircle(color = dotGlowColor, radius = 5.dp.toPx(), center = Offset(lastX, lastY))
                        drawCircle(color = color, radius = 2.6.dp.toPx(), center = Offset(lastX, lastY))
                    }
                }
            }
        }
    )
}

/**
 * 实时心率全宽波形（心电监护仪风格）：
 * - active=true（设备已连接且有新鲜实时数据）：滚动的心电图式波形 + 扫描高光。纯绘制动效，
 *   只重绘不重组；波形为视觉示意，不改变真实心率数值。
 * - active=false（未连接设备 / 无实时数据）：灰色静态平直基线，不跳动、不伪造心跳。
 */
@Composable
fun LiveHeartWaveform(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.coral,
    strokeWidth: Dp = 2.dp,
    active: Boolean = true
) {
    if (!active) {
        Spacer(
            modifier = modifier.drawWithCache {
                val stroke = strokeWidth.toPx()
                val grey = PulseColors.textMuted
                val grid = grey.copy(alpha = 0.10f)
                val lineColor = grey.copy(alpha = 0.45f)
                val gridStroke = 0.8.dp.toPx()
                onDrawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@onDrawBehind
                    val mid = h / 2f
                    drawLine(grid, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = gridStroke)
                    drawLine(grid, Offset(0f, h * 2f / 3f), Offset(w, h * 2f / 3f), strokeWidth = gridStroke)
                    drawLine(
                        color = lineColor,
                        start = Offset(0f, mid),
                        end = Offset(w, mid),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            }
        )
        return
    }

    val transition = rememberInfiniteTransition(label = "liveHeartWave")
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "ecgSweep"
    )
    // 单周期 ECG 波形查找表：只计算一次，每帧仅做线性插值，显著降低绘制线程 CPU 开销
    val lut = remember { buildEcgLut() }
    val trace = remember { Path() }
    Spacer(
        modifier = modifier.drawWithCache {
            val stroke = strokeWidth.toPx()
            val padY = stroke * 2f + 3.dp.toPx()
            val grid = color.copy(alpha = 0.06f)
            val gridStroke = 0.8.dp.toPx()
            val glowStroke = Stroke(width = stroke * 3.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val mainStroke = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val scanWhiteStroke = Stroke(width = stroke * 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val scanMainStroke = Stroke(width = stroke * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val glowColor = color.copy(alpha = 0.14f)
            val mainColor = color.copy(alpha = 0.92f)
            val scanWhite = Color.White.copy(alpha = 0.55f)
            val headGlowColor = color.copy(alpha = 0.18f)
            val headMidColor = color.copy(alpha = 0.38f)
            val headWhite = Color.White.copy(alpha = 0.92f)
            onDrawBehind {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@onDrawBehind
                val mid = h / 2f
                val amp = (h - padY * 2f).coerceAtLeast(1f) * 0.46f
                val phase = phaseState.value

                // 极淡水平参考线：心电监护屏质感
                drawLine(grid, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = gridStroke)
                drawLine(grid, Offset(0f, h * 2f / 3f), Offset(w, h * 2f / 3f), strokeWidth = gridStroke)

                val cycles = 3f
                val scanX = phase * w
                val scanHalf = 30.dp.toPx()
                val steps = (w / 2.4.dp.toPx()).toInt().coerceIn(90, 160)
                val baseline = mid + amp * 0.12f

                trace.reset()
                for (i in 0..steps) {
                    val fx = i.toFloat() / steps
                    val x = fx * w
                    val y = baseline - amp * sampleEcgLut(lut, fx * cycles + phase * cycles)
                    if (i == 0) trace.moveTo(x, y) else trace.lineTo(x, y)
                }
                // 外层柔光 + 主线
                drawPath(path = trace, color = glowColor, style = glowStroke)
                drawPath(path = trace, color = mainColor, style = mainStroke)
                // 扫描高亮：经过的区段加亮，形成实时流动感
                clipRect(
                    left = (scanX - scanHalf).coerceAtLeast(0f),
                    right = (scanX + scanHalf).coerceAtMost(w)
                ) {
                    drawPath(path = trace, color = scanWhite, style = scanWhiteStroke)
                    drawPath(path = trace, color = color, style = scanMainStroke)
                }
                // 扫描头光点
                val headFx = (scanX / w).coerceIn(0f, 1f)
                val headY = baseline - amp * sampleEcgLut(lut, headFx * cycles + phase * cycles)
                drawCircle(color = headGlowColor, radius = 6.dp.toPx(), center = Offset(scanX, headY))
                drawCircle(color = headMidColor, radius = 3.4.dp.toPx(), center = Offset(scanX, headY))
                drawCircle(color = headWhite, radius = 1.5.dp.toPx(), center = Offset(scanX, headY))
            }
        }
    )
}

/**
 * 0–100 刻度仪表弧：240° 渐变弧 + 外圈刻度 + 端点光晕 + 中心内容插槽 + 入场动画。
 * value 为 null 时仅显示暗轨与刻度（空态），不伪造数值。
 * 刻度几何、画笔与渐变在 drawWithCache 中缓存，动画值只在绘制阶段读取。
 */
@Composable
fun GaugeArc(
    value: Int?,
    modifier: Modifier = Modifier,
    colors: List<Color> = listOf(PulseColors.mint, PulseColors.mintDeep),
    trackColor: Color = PulseColors.track,
    strokeWidth: Dp = 10.dp,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val target = ((value ?: 0).coerceIn(0, 100)) / 100f
    val animated by animateFloatAsState(
        targetValue = if (value == null) 0f else target,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "gaugeArc"
    )
    val sweepBrush = remember(colors) { Brush.sweepGradient(colors = colors) }
    val glowColor = colors.first().copy(alpha = 0.16f)
    val endGlowColor = colors.last().copy(alpha = 0.28f)
    val endColor = colors.last()
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val stroke = strokeWidth.toPx()
                    val diameter = min(size.width, size.height) - stroke * 2.2f
                    val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                    val arcSize = Size(diameter, diameter)
                    val startAngle = 150f
                    val totalSweep = 240f
                    val cx = topLeft.x + diameter / 2f
                    val cy = topLeft.y + diameter / 2f
                    val outerR = diameter / 2f + stroke * 0.95f
                    val tickCount = 25
                    val tickX1 = FloatArray(tickCount)
                    val tickY1 = FloatArray(tickCount)
                    val tickX2 = FloatArray(tickCount)
                    val tickY2 = FloatArray(tickCount)
                    val tickFrac = FloatArray(tickCount)
                    val tickMajor = BooleanArray(tickCount)
                    for (i in 0 until tickCount) {
                        val frac = i / (tickCount - 1f)
                        val ang = Math.toRadians((startAngle + totalSweep * frac).toDouble())
                        val cosA = cos(ang).toFloat()
                        val sinA = sin(ang).toFloat()
                        val major = i % 6 == 0
                        val len = if (major) stroke * 0.9f else stroke * 0.5f
                        tickFrac[i] = frac
                        tickMajor[i] = major
                        tickX1[i] = cx + outerR * cosA
                        tickY1[i] = cy + outerR * sinA
                        tickX2[i] = cx + (outerR + len) * cosA
                        tickY2[i] = cy + (outerR + len) * sinA
                    }
                    val hasValue = value != null
                    val hairlineStrong = PulseColors.hairlineStrong
                    val tickActiveColor = hairlineStrong.copy(alpha = 0.9f)
                    val tickInactiveColor = hairlineStrong.copy(alpha = 0.35f)
                    val majorWidth = 1.6.dp.toPx()
                    val minorWidth = 1.dp.toPx()
                    val trackStroke = Stroke(width = stroke, cap = StrokeCap.Round)
                    val glowStroke = Stroke(width = stroke * 1.9f, cap = StrokeCap.Round)
                    val mainStroke = Stroke(width = stroke, cap = StrokeCap.Round)
                    val endGlowRadius = stroke * 0.9f
                    val endRadius = stroke * 0.45f
                    onDrawBehind {
                        if (diameter <= 0f) return@onDrawBehind
                        drawArc(
                            color = trackColor,
                            startAngle = startAngle,
                            sweepAngle = totalSweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = trackStroke
                        )
                        // 外圈刻度
                        val a = animated
                        for (i in 0 until tickCount) {
                            drawLine(
                                color = if (hasValue && tickFrac[i] <= a) tickActiveColor else tickInactiveColor,
                                start = Offset(tickX1[i], tickY1[i]),
                                end = Offset(tickX2[i], tickY2[i]),
                                strokeWidth = if (tickMajor[i]) majorWidth else minorWidth
                            )
                        }
                        if (hasValue && a > 0.004f) {
                            val sweep = totalSweep * a
                            drawArc(
                                color = glowColor,
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = glowStroke
                            )
                            drawArc(
                                brush = sweepBrush,
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = mainStroke
                            )
                            val endAng = Math.toRadians((startAngle + sweep).toDouble())
                            val endX = cx + (diameter / 2f) * cos(endAng).toFloat()
                            val endY = cy + (diameter / 2f) * sin(endAng).toFloat()
                            drawCircle(color = endGlowColor, radius = endGlowRadius, center = Offset(endX, endY))
                            drawCircle(color = endColor, radius = endRadius, center = Offset(endX, endY))
                        }
                    }
                }
        )
        content()
    }
}
