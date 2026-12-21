package com.focusflow.app.design.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusflow.app.algorithms.FocusResult
import com.focusflow.app.design.PulseMotion
import com.focusflow.app.design.glass.GlassQuality
import com.focusflow.app.design.glass.GlassTheme
import com.focusflow.app.design.theme.MonoFamily
import com.focusflow.app.design.theme.PulseColors
import com.focusflow.app.design.theme.SoraFamily
import kotlin.math.roundToInt

val MainScreenBottomSpace = 84.dp

/** 统一卡片圆角：主面板 24dp，紧凑面板 18dp，避免各页面圆角杂乱 */
val PanelCorner = 24.dp
val PanelCornerCompact = 18.dp

/**
 * 内容主面板：随「液态玻璃效果档位」呈现明显不同的材质（全部为纯绘制，无模糊/着色器/离屏层）：
 *  - FULL 完整：半透明通透玻璃底 + 品牌柔光 + 斜向高光 + 渐变双层描边；
 *  - BALANCED 均衡：微透底 + 顶部轻高光 + 细描边；
 *  - LITE 轻量：不透明深墨/纸感平面 + 发丝线，最省电。
 */
@Composable
fun InkPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = PanelCorner,
    contentPadding: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val interaction = remember { MutableInteractionSource() }
    val quality = GlassTheme.quality
    val glass = GlassTheme.colors
    val isLight = PulseColors.isLight
    val panelTop = PulseColors.panelTop
    val panelBottom = PulseColors.panelBottom
    val hairline = PulseColors.hairline
    val mint = PulseColors.mint

    val panelModifier = Modifier.drawWithCache {
        val r = CornerRadius(cornerRadius.toPx())
        val stroke = 1.dp.toPx()
        when (quality) {
            GlassQuality.FULL -> {
                // 通透玻璃底：保留底图极光透出
                val baseAlphaTop = if (isLight) 0.76f else 0.80f
                val baseAlphaBottom = if (isLight) 0.60f else 0.64f
                val base = Brush.verticalGradient(
                    colors = listOf(
                        panelTop.copy(alpha = baseAlphaTop),
                        panelBottom.copy(alpha = baseAlphaBottom)
                    )
                )
                // 左上品牌柔光
                val glow = Brush.radialGradient(
                    colors = listOf(mint.copy(alpha = if (isLight) 0.12f else 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.10f, 0f),
                    radius = size.width * 0.75f
                )
                // 斜向镜面高光
                val sheen = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isLight) 0.20f else 0.10f),
                        Color.Transparent
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.85f, size.height * 0.95f)
                )
                // 渐变外描边（上亮下淡）
                val rim = Brush.verticalGradient(
                    colors = listOf(
                        glass.rimTop.copy(alpha = if (isLight) 0.90f else 0.62f),
                        glass.rimBottom.copy(alpha = if (isLight) 0.55f else 0.30f)
                    )
                )
                onDrawBehind {
                    drawRoundRect(brush = base, cornerRadius = r)
                    drawRoundRect(brush = glow, cornerRadius = r)
                    drawRoundRect(brush = sheen, cornerRadius = r)
                    drawRoundRect(
                        brush = rim,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke),
                        cornerRadius = r
                    )
                    // 内层发丝线：玻璃厚度
                    drawRoundRect(
                        color = glass.hairline,
                        topLeft = Offset(stroke * 1.6f, stroke * 1.6f),
                        size = Size(
                            (size.width - stroke * 3.2f).coerceAtLeast(0f),
                            (size.height - stroke * 3.2f).coerceAtLeast(0f)
                        ),
                        style = Stroke(stroke * 0.5f),
                        cornerRadius = CornerRadius((cornerRadius.toPx() - stroke * 1.2f).coerceAtLeast(0f))
                    )
                }
            }
            GlassQuality.BALANCED -> {
                val base = Brush.verticalGradient(
                    colors = listOf(
                        panelTop.copy(alpha = if (isLight) 0.90f else 0.92f),
                        panelBottom.copy(alpha = if (isLight) 0.82f else 0.86f)
                    )
                )
                val sheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (isLight) 0.10f else 0.05f),
                    0.42f to Color.Transparent
                )
                onDrawBehind {
                    drawRoundRect(brush = base, cornerRadius = r)
                    drawRoundRect(brush = sheen, cornerRadius = r)
                    drawRoundRect(
                        color = hairline,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke),
                        cornerRadius = r
                    )
                }
            }
            GlassQuality.LITE -> {
                val base = Brush.verticalGradient(colors = listOf(panelTop, panelBottom))
                onDrawBehind {
                    drawRoundRect(brush = base, cornerRadius = r)
                    drawRoundRect(
                        color = hairline,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke),
                        cornerRadius = r
                    )
                }
            }
        }
    }

    Column(
        modifier = modifier
            .clip(shape)
            .then(panelModifier)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick
                ) else Modifier
            )
            .padding(contentPadding),
        content = content
    )
}

/** 发丝分割线 */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = PulseColors.hairline) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color)
    )
}

/** 等宽微型标签（全大写 / 宽字距），用于眉题、单位、坐标说明 */
@Composable
fun MicroLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.textMuted,
    fontSize: Int = 10
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontFamily = MonoFamily,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 1.4.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** 分区标题：小标签 + 可选的右侧操作 */
@Composable
fun SectionHeader(
    label: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            MicroLabel(text = label)
            if (title != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = title,
                    color = PulseColors.textPrimary,
                    fontFamily = SoraFamily,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (trailing != null) trailing()
    }
}

/** 页面大标题（编辑式排版：眉题 + 大标题 + 副标题） */
@Composable
fun PageHeader(
    eyebrow: String,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom
    ) {
        Column(Modifier.weight(1f)) {
            MicroLabel(text = eyebrow, color = PulseColors.mint.copy(alpha = 0.85f))
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                color = PulseColors.textPrimary,
                fontFamily = SoraFamily,
                fontSize = 28.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
                lineHeight = 32.sp
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = PulseColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
        if (trailing != null) {
            Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
    }
}

/** 主操作按钮：薄荷实心胶囊 + 按压缩放 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    color: Color = PulseColors.mint
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(0.6f, 700f), label = "btnScale")
    val bgBrush = remember(enabled, color) {
        if (!enabled) {
            Brush.horizontalGradient(listOf(PulseColors.surfaceTint, PulseColors.surfaceTint))
        } else {
            Brush.horizontalGradient(listOf(color, color.copy(alpha = 0.82f)))
        }
    }
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bgBrush)
            .then(
                if (!enabled) Modifier.border(1.dp, PulseColors.hairline, CircleShape) else Modifier
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 24.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) PulseColors.onAccent else PulseColors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = text,
                color = if (enabled) PulseColors.onAccent else PulseColors.textMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp
            )
        }
    }
}

/** 次级按钮：发丝描边胶囊 */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = PulseColors.textPrimary
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(0.6f, 700f), label = "ghostScale")
    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(PulseColors.surfaceTint)
            .border(1.dp, PulseColors.hairline, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text = text, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** 圆形图标按钮（发丝描边） */
@Composable
fun IconButtonGhost(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tint: Color = PulseColors.textSecondary
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(PulseColors.surfaceTint)
            .border(1.dp, PulseColors.hairline, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/** 状态胶囊：小圆点 + 文字（可点击） */
@Composable
fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.22f), CircleShape)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                ) else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
        } else {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(text = text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 下划线标签页（编辑式导航，替代廉价胶囊分段器） */
@Composable
fun UnderlineTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex.coerceAtLeast(0))
    val tabX = remember { mutableStateMapOf<Int, Float>() }
    val tabW = remember { mutableStateMapOf<Int, Float>() }
    val underlinePx = with(LocalDensity.current) { 18.dp.toPx() }
    val selectedW = tabW[safeIndex] ?: 0f
    val targetX = (tabX[safeIndex] ?: 0f) + ((selectedW - underlinePx) / 2f).coerceAtLeast(0f)
    val indicatorX by animateFloatAsState(
        targetValue = targetX,
        animationSpec = PulseMotion.springSnappy(),
        label = "tabIndicatorX"
    )
    Box(modifier = modifier) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { index, option ->
                key(index, option) {
                    val selected = index == safeIndex
                    val color by animateColorAsState(
                        if (selected) PulseColors.textPrimary else PulseColors.textMuted,
                        animationSpec = PulseMotion.tweenStandard(),
                        label = "tabColor"
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = interaction,
                                indication = null
                            ) { onSelected(index) }
                            .onGloballyPositioned { coords ->
                                tabX[index] = coords.positionInParent().x
                                tabW[index] = coords.size.width.toFloat()
                            }
                            .padding(top = 6.dp, bottom = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = option,
                            color = color,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        // 单一滑动下划线：在标签之间连续滑行，而不是每个标签各自显隐
        if (selectedW > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset { IntOffset(indicatorX.roundToInt(), 0) }
                    .width(18.dp)
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(PulseColors.mint)
            )
        }
    }
}

/** 紧凑分段选择器（面板内使用） */
@Composable
fun SegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(PulseColors.surfaceTint)
            .border(1.dp, PulseColors.hairline, RoundedCornerShape(12.dp))
            .padding(3.dp)
    ) {
        options.forEachIndexed { index, option ->
            key(index, option) {
                val selected = index == selectedIndex
                val bg by animateColorAsState(
                    if (selected) PulseColors.mint.copy(alpha = 0.14f) else Color.Transparent,
                    label = "segBg"
                )
                val fg by animateColorAsState(
                    if (selected) PulseColors.mint else PulseColors.textSecondary,
                    label = "segFg"
                )
                val interaction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(bg)
                        .clickable(
                            interactionSource = interaction,
                            indication = null
                        ) { onSelected(index) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = option,
                        color = fg,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** 指标块：小标签 + 大数字 + 单位（用于发丝网格，不用卡片） */
@Composable
fun StatBlock(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String = "",
    color: Color = PulseColors.textPrimary,
    valueSize: Int = 26
) {
    Column(modifier = modifier) {
        MicroLabel(text = label)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                color = color,
                fontFamily = SoraFamily,
                fontSize = valueSize.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                maxLines = 1
            )
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unit,
                    color = PulseColors.textMuted,
                    fontFamily = MonoFamily,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }
    }
}

/** 空状态 */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    icon: ImageVector? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (icon != null) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(PulseColors.surfaceTint),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = PulseColors.textMuted, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(10.dp))
        }
        Text(text = title, color = PulseColors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        if (hint != null) {
            Spacer(Modifier.height(4.dp))
            Text(text = hint, color = PulseColors.textMuted, fontSize = 11.sp, textAlign = TextAlign.Center)
        }
    }
}

/** 行内进度条 */
@Composable
fun ThinProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint,
    track: Color = PulseColors.track,
    height: Dp = 3.dp
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(track)
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(height)
                .clip(CircleShape)
                .background(color)
        )
    }
}

/** 极简图标按钮（透明底，仅图标） */
@Composable
fun IconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = PulseColors.textMuted
) {
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/**
 * 数字滚动过渡：旧值 → 新值的 tween 动画（约 320ms），仅文本重组，范围小。
 * 适合分数、百分比、BPM 等整数指标；时长字符串请直接用 Text。
 */
@Composable
fun AnimatedNumber(
    value: Int,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.textPrimary,
    fontSize: Int = 32,
    fontFamily: FontFamily = SoraFamily,
    fontWeight: FontWeight = FontWeight.SemiBold,
    letterSpacing: TextUnit = (-0.6).sp,
    format: (Int) -> String = { it.toString() }
) {
    val animated by animateFloatAsState(
        targetValue = value.toFloat(),
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "animatedNumber"
    )
    Text(
        text = format(animated.roundToInt()),
        color = color,
        fontFamily = fontFamily,
        fontSize = fontSize.sp,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        maxLines = 1
    )
}

/**
 * 渐变状态条：薄荷 → 琥珀 → 珊瑚的连续渐变刻度条 + 当前值指针（圆点 + 刻线），用于压力 / 心率 / 可信度等。
 * value 为 0..1；null 时仅显示暗淡刻度条（空态，不伪造指针）。
 */
@Composable
fun GradientStatusBar(
    value: Float?,
    modifier: Modifier = Modifier,
    gradient: List<Color> = listOf(PulseColors.mint, PulseColors.amber, PulseColors.coral),
    height: Dp = 6.dp
) {
    val animatedState = animateFloatAsState(
        targetValue = (value ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "gradientStatusBar"
    )
    Box(
        modifier = modifier.height(height * 3.4f),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(height * 3.4f)
                .drawWithCache {
                    val barH = height.toPx()
                    val top = (size.height - barH) / 2f
                    val active = value != null
                    val barBrush = Brush.horizontalGradient(
                        colors = if (active) gradient else gradient.map { it.copy(alpha = 0.25f) },
                        startX = 0f,
                        endX = size.width
                    )
                    val tickColor = PulseColors.textPrimary.copy(alpha = 0.55f)
                    val dotBg = PulseColors.ink
                    val dotFg = PulseColors.textPrimary
                    val tickPad = 2.dp.toPx()
                    val tickStroke = 1.2.dp.toPx()
                    onDrawBehind {
                        drawRoundRect(
                            brush = barBrush,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, barH),
                            cornerRadius = CornerRadius(barH / 2f)
                        )
                        if (active) {
                            val x = (size.width - barH) * animatedState.value + barH / 2f
                            drawLine(
                                color = tickColor,
                                start = Offset(x, top - tickPad),
                                end = Offset(x, top + barH + tickPad),
                                strokeWidth = tickStroke,
                                cap = StrokeCap.Round
                            )
                            drawCircle(color = dotBg, radius = barH * 0.95f, center = Offset(x, size.height / 2f))
                            drawCircle(color = dotFg, radius = barH * 0.62f, center = Offset(x, size.height / 2f))
                        }
                    }
                }
        )
    }
}

/** 专注力分项小指标：连续专注 / 有效专注时长 / 分心控制（无数据显示 —） */
@Composable
fun FocusSubMetric(
    label: String,
    score: Float?,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint
) {
    Column(modifier = modifier) {
        MicroLabel(label, color = PulseColors.textMuted, fontSize = 9)
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = score?.let { it.toInt().coerceIn(0, 100).toString() } ?: "—",
                color = if (score != null) color else PulseColors.textMuted,
                fontFamily = SoraFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            if (score != null) {
                Spacer(Modifier.width(2.dp))
                Text(
                    text = "分",
                    color = PulseColors.textMuted,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
    }
}

/** 统一的专注力分项行：连续专注 / 有效专注 / 分心控制（首页 / 专注页 / 算法实验室共用） */
@Composable
fun FocusSubMetricsRow(
    continuity: Float?,
    duration: Float?,
    distraction: Float?,
    modifier: Modifier = Modifier,
    color: Color = PulseColors.mint
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FocusSubMetric("连续专注", continuity, Modifier.weight(1f), color)
        FocusSubMetric("有效专注", duration, Modifier.weight(1f), color)
        FocusSubMetric("分心控制", distraction, Modifier.weight(1f), color)
    }
}

/** 统一展示文案：将算法层遗留的旧术语（学习行为分 / 辅助行为分 / 专注度）映射为 V6.3 术语，不改变数据本身 */
fun sanitizeLegacyTerms(text: String): String {
    if (text.isEmpty()) return text
    return text
        .replace("学习行为分", "专注力")
        .replace("辅助行为分", "行为信号专注力")
        .replace("专注度", "专注力")
}

/** 从专注力结果中提取三个分项得分：连续专注（任务连续性）/ 有效专注时长 / 分心控制 */
fun focusSubScores(result: FocusResult?): Triple<Float?, Float?, Float?> {
    val comps = result?.components.orEmpty()
    fun scoreOf(vararg labels: String): Float? = comps.firstOrNull { it.label in labels }?.score
    return Triple(
        scoreOf("任务连续性", "连续专注"),
        scoreOf("有效专注时长"),
        scoreOf("分心控制")
    )
}
