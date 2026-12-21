package com.focusflow.app.design.glass

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 底部导航项：图标 + 文字 */
data class GlassNavItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector? = null
)

private val BarHeight = 62.dp
private val BarCornerRadius = 31.dp
private val PillHorizontalInset = 3.dp
private val PillVerticalInset = 5.dp
private val PillCornerRadius = 24.dp

/** 拖拽超过该比例（以 tab 宽度计）即切换，否则弹回 */
private const val DragSwitchThreshold = 0.30f
/** 快速轻扫切换的触发速度（dp/s） */
private const val FlingThresholdDp = 420f
/** 药丸吸附弹簧：柔和跟手，几乎不回弹 */
private const val PillSpringDamping = 0.80f
private const val PillSpringStiffness = 400f

/**
 * 心迹 PULSE 底部导航（悬浮轻量玻璃胶囊浮窗，V6.3 轻量化）：
 *
 * 结构（自下而上，全部纯绘制，零离屏层 / 零模糊 / 零着色器 / 无 elevation 阴影）：
 *  1. 玻璃底：半透明主题色垂直渐变 + 顶部微反光 + 极淡底部内阴影（LITE 档位省略品牌柔光）；
 *  2. 0.9dp 渐变细描边（drawWithCache 静态缓存，零每帧分配）；
 *  3. 滑动药丸：品牌色渐变 + 顶部高光 + 细描边，仅通过 graphicsLayer 做位移/缩放（绘制阶段，零重组）；
 *  4. 四个 tab：图标 + 文字（maxLines = 1），缩放动画读取于 graphicsLayer 内。
 *
 * 手势与方向：
 *  - 手指向右滑 = 滑块向右滑（跟手同向，彻底消除镜像感）；
 *  - 拖拽中药丸 1:1 跟手（使用 Animatable 在绘制阶段读取，不触发重组），松手按位移/速度弹簧吸附；
 *  - 取消/被接管的手势回弹到当前选中项；
 *  - 点击按按下点 x 坐标精确命中 tab；快速连点/连切做幂等去重，最后一次意图生效。
 */
@Composable
fun LiquidGlassNavBar(
    items: List<GlassNavItem>,
    selectedIndex: Int,
    onItemSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GlassTheme.colors
    val quality = GlassTheme.quality
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val count = items.size
    val lastIndex = (count - 1).coerceAtLeast(0)
    val shape = remember { RoundedCornerShape(BarCornerRadius) }

    // —— 绘制阶段状态：只被 graphicsLayer / onDrawBehind 的绘制 lambda 读取，拖拽时零重组 ——
    // 药丸所在的「tab 位置」：0f..lastIndex，小数表示位于两个 tab 之间
    val pillPos = remember {
        Animatable(
            initialValue = selectedIndex.coerceIn(0, lastIndex).toFloat(),
            visibilityThreshold = 0.0005f
        )
    }
    // 拖拽抬起程度（0 = 静止，1 = 按住拖拽），驱动药丸轻微放大（绘制阶段读取，零重组）
    val lift = remember { Animatable(0f) }
    // 拖拽中的实时位置（只在绘制阶段读取，手势协程内同步写入，不触发重组）
    val dragPos = remember { mutableFloatStateOf(selectedIndex.coerceIn(0, lastIndex).toFloat()) }
    // 仅手势协程与 LaunchedEffect 读取，不参与组合
    val draggingState = remember { mutableStateOf(false) }

    // —— 手势闭包始终读取最新值，pointerInput(Unit) 不因 selectedIndex 变化而重启 ——
    val latestSelected = rememberUpdatedState(selectedIndex)
    val latestCount = rememberUpdatedState(count)
    val latestOnSelected = rememberUpdatedState(onItemSelected)
    // 最近一次已派发的目标 tab，用于快速连点/连切去重
    val lastRequested = remember { mutableIntStateOf(-1) }

    val pillSpring = remember {
        spring<Float>(dampingRatio = PillSpringDamping, stiffness = PillSpringStiffness)
    }
    val liftSpring = remember {
        spring<Float>(dampingRatio = 0.68f, stiffness = 420f)
    }

    // 外部（返回键 / 程序导航）改变选中项时，药丸弹簧吸附到目标 tab；
    // 点击 / 拖拽释放已在向同一目标动画（targetValue 相同）时不重复启动。
    LaunchedEffect(selectedIndex) {
        val pending = lastRequested.intValue
        if (pending != -1 && pending != selectedIndex &&
            pillPos.isRunning && pillPos.targetValue == pending.toFloat()
        ) {
            // 快速连切时上一次导航回传的中间态：忽略，以最后一次意图为准
            return@LaunchedEffect
        }
        lastRequested.intValue = selectedIndex
        if (!draggingState.value) {
            val target = selectedIndex.toFloat()
            if (pillPos.targetValue != target) pillPos.animateTo(target, pillSpring)
        }
    }

    fun dispatchSelection(target: Int) {
        val current = latestSelected.value
        if (target == current || target == lastRequested.intValue) return
        lastRequested.intValue = target
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        latestOnSelected.value(target)
        // 乐观动画：不等 selectedIndex 回传，药丸立即从当前位置弹簧吸附到目标
        scope.launch { pillPos.animateTo(target.toFloat(), pillSpring) }
    }

    fun settleBackToSelected() {
        val current = latestSelected.value.coerceIn(0, (latestCount.value - 1).coerceAtLeast(0))
        scope.launch { pillPos.animateTo(current.toFloat(), pillSpring) }
    }

    // 玻璃底：纯绘制轻量玻璃（零离屏层 / 零模糊 / 零着色器）。
    // V6.3 精简为「渐变底 + 顶部反光 + 极淡内阴影 + 细描边」；LITE 档位再省略品牌柔光层。
    // Brush 全部在 drawWithCache 中只构建一次，避免每帧分配。
    val isLight = colors.tint.red > 0.5f
    val lite = quality == GlassQuality.LITE
    val full = quality == GlassQuality.FULL
    val glassBase = Modifier.drawWithCache {
        val corner = CornerRadius(BarCornerRadius.toPx())
        val stroke = 0.9.dp.toPx()
        // 三档明显不同的玻璃通透度：完整最通透（能看到底图极光），均衡适中，轻量最实
        val baseAlpha = when (quality) {
            GlassQuality.FULL -> if (isLight) 0.74f else 0.60f
            GlassQuality.LITE -> if (isLight) 0.94f else 0.86f
            else -> if (isLight) 0.86f else 0.72f
        }
        val base = Brush.verticalGradient(
            colors = listOf(
                colors.tint.copy(alpha = baseAlpha.coerceAtMost(0.96f)),
                colors.tint.copy(alpha = (baseAlpha - 0.10f).coerceAtMost(0.96f))
            )
        )
        // 左上品牌柔光：完整档最强，均衡档保留，轻量档关闭
        val brandGlow = if (!lite) {
            Brush.radialGradient(
                colors = listOf(
                    colors.brand.copy(
                        alpha = if (full) (if (isLight) 0.22f else 0.26f) else (if (isLight) 0.14f else 0.16f)
                    ),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.14f, 0f),
                radius = size.width * if (full) 0.58f else 0.50f
            )
        } else {
            null
        }
        // 完整档额外：右上冷色折射高光（模拟玻璃边缘色散）
        val coolGlow = if (full) {
            Brush.radialGradient(
                colors = listOf(
                    Color(0xFFB8FFF0).copy(alpha = if (isLight) 0.22f else 0.16f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.88f, 0f),
                radius = size.width * 0.42f
            )
        } else {
            null
        }
        // 顶部玻璃反光：完整档带斜向镜面反射，轻量档几乎无高光
        val sheen = if (full) {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (isLight) 0.34f else 0.22f),
                    Color.Transparent
                ),
                start = Offset(size.width * 0.08f, 0f),
                end = Offset(size.width * 0.72f, size.height)
            )
        } else {
            Brush.verticalGradient(
                0f to colors.rimTop.copy(alpha = if (lite) (if (isLight) 0.18f else 0.10f) else (if (isLight) 0.44f else 0.30f)),
                0.38f to Color.Transparent
            )
        }
        // 底部极淡内阴影（玻璃厚度感）
        val bottomShade = Brush.verticalGradient(
            0.70f to Color.Transparent,
            1f to Color.Black.copy(alpha = if (full) 0.16f else if (lite) 0.05f else 0.10f)
        )
        // 描边：完整档更亮更立体
        val rim = Brush.verticalGradient(
            colors = listOf(
                colors.rimTop.copy(
                    alpha = when (quality) {
                        GlassQuality.FULL -> if (isLight) 0.95f else 0.88f
                        GlassQuality.LITE -> if (isLight) 0.40f else 0.28f
                        else -> if (isLight) 0.85f else 0.70f
                    }
                ),
                colors.rimTop.copy(alpha = if (full) 0.36f else 0.20f),
                colors.rimBottom.copy(alpha = if (full) 0.62f else 0.40f)
            )
        )
        onDrawBehind {
            drawRoundRect(brush = base, cornerRadius = corner)
            if (brandGlow != null) drawRoundRect(brush = brandGlow, cornerRadius = corner)
            if (coolGlow != null) drawRoundRect(brush = coolGlow, cornerRadius = corner)
            drawRoundRect(brush = sheen, cornerRadius = corner)
            drawRoundRect(brush = bottomShade, cornerRadius = corner)
            drawRoundRect(
                brush = rim,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(stroke),
                cornerRadius = corner
            )
            if (full) {
                // 完整档：内层发丝线 + 顶部镜面高光条，玻璃层次最丰富
                drawRoundRect(
                    color = colors.hairline,
                    topLeft = Offset(stroke * 2f, stroke * 2f),
                    size = Size(
                        (size.width - stroke * 4f).coerceAtLeast(0f),
                        (size.height - stroke * 4f).coerceAtLeast(0f)
                    ),
                    style = Stroke(stroke * 0.6f),
                    cornerRadius = CornerRadius((BarCornerRadius.toPx() - stroke * 1.5f).coerceAtLeast(0f))
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = if (isLight) 0.50f else 0.34f),
                            Color.Transparent
                        ),
                        startX = size.width * 0.18f,
                        endX = size.width * 0.62f
                    ),
                    topLeft = Offset(size.width * 0.18f, stroke * 1.8f),
                    size = Size(size.width * 0.44f, stroke * 0.9f),
                    cornerRadius = CornerRadius(stroke * 0.45f)
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(top = 6.dp, bottom = 12.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(BarHeight)
                // V6.3：去掉 Modifier.shadow（elevation 阴影会额外创建渲染层并绘制模糊阴影）；
                // 悬浮层次改由半透明渐变底 + 顶部反光 + 0.9dp 细描边 + 极淡底部内阴影承担
                .clip(shape)
                .then(glassBase)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val currentCount = latestCount.value
                        if (currentCount <= 0) return@awaitEachGesture
                        val tabWidth = size.width.toFloat() / currentCount
                        if (tabWidth <= 0f) return@awaitEachGesture

                        val downX = down.position.x
                        val downY = down.position.y
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)

                        var dragging = false
                        var pointerUp = false
                        var baseVisual = 0f
                        var baseSlot = 0
                        var lastVisual = 0f
                        var lastTickSlot = -1

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    pointerUp = true
                                    break
                                }
                                // 按下后尚未拖拽就被其它手势消费：让出，不做点击
                                if (change.isConsumed && !dragging) break
                                tracker.addPosition(change.uptimeMillis, change.position)

                                val dx = change.position.x - downX
                                val dy = change.position.y - downY
                                if (!dragging) {
                                    if (abs(dx) > viewConfiguration.touchSlop && abs(dx) >= abs(dy)) {
                                        dragging = true
                                        draggingState.value = true
                                        baseVisual = pillPos.value
                                        baseSlot = baseVisual.roundToInt()
                                            .coerceIn(0, (latestCount.value - 1).coerceAtLeast(0))
                                        lastTickSlot = baseSlot
                                        scope.launch { lift.animateTo(1f, liftSpring) }
                                    } else if (abs(dy) > viewConfiguration.touchSlop && abs(dy) > abs(dx)) {
                                        // 竖向滑动：不抢手势，交由页面 / 系统处理
                                        break
                                    }
                                }
                                if (dragging) {
                                    change.consume()
                                    // 跟手同向：手指向右滑（dx > 0）滑块向右走，向左滑（dx < 0）滑块向左走
                                    val navOffset = dx
                                    val visual = (baseVisual + navOffset / tabWidth)
                                        .coerceIn(0f, (latestCount.value - 1).coerceAtLeast(0).toFloat())
                                    lastVisual = visual
                                    // 直接在绘制阶段生效：不写组合状态、不触发重组
                                    dragPos.floatValue = visual
                                    val slot = visual.roundToInt()
                                    if (slot != lastTickSlot) {
                                        lastTickSlot = slot
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                            }
                        } finally {
                            if (dragging) {
                                val total = latestCount.value.coerceAtLeast(1)
                                val maxIdx = total - 1
                                val current = latestSelected.value
                                val velocityNav = if (pointerUp) tracker.calculateVelocity().x else 0f
                                val fling = abs(velocityNav) > FlingThresholdDp.dp.toPx()
                                val visual = lastVisual
                                val nearest = visual.roundToInt().coerceIn(0, maxIdx)
                                val delta = visual - baseVisual
                                val target = if (!pointerUp) {
                                    // 取消 / 被接管：回弹到当前选中项
                                    current
                                } else when {
                                    abs(delta) >= DragSwitchThreshold -> {
                                        if (nearest == baseSlot) {
                                            (baseSlot + if (delta > 0f) 1 else -1).coerceIn(0, maxIdx)
                                        } else {
                                            nearest
                                        }
                                    }
                                    fling -> (nearest + if (velocityNav > 0f) 1 else -1)
                                        .coerceIn(0, maxIdx)
                                    else -> nearest
                                }
                                draggingState.value = false
                                scope.launch { lift.animateTo(0f, liftSpring) }
                                val settleTarget = if (pointerUp && target != current) target else current
                                if (pointerUp && target != current && target != lastRequested.intValue) {
                                    // 派发选中回调（幂等去重），随后从松手位置弹簧吸附到目标 tab
                                    lastRequested.intValue = target
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    latestOnSelected.value(target)
                                }
                                scope.launch {
                                    pillPos.snapTo(lastVisual.coerceIn(0f, maxIdx.toFloat()))
                                    pillPos.animateTo(settleTarget.toFloat(), pillSpring)
                                }
                            } else if (pointerUp) {
                                // 纯点击：按按下点 x 坐标精确命中 tab
                                val total = latestCount.value
                                if (total > 0) {
                                    val idx = (downX / (size.width.toFloat() / total))
                                        .toInt()
                                        .coerceIn(0, total - 1)
                                    dispatchSelection(idx)
                                }
                            }
                        }
                    }
                }
        ) {
            if (count > 0) {
                // 滑动玻璃药丸：位于图标 / 文字之下，位移与缩放全部在绘制阶段完成
                Box(
                    modifier = Modifier
                        .fillMaxWidth(1f / count)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val pos = if (draggingState.value) dragPos.floatValue else pillPos.value
                            translationX = pos.coerceIn(0f, lastIndex.toFloat()) * size.width
                            val s = 1f + 0.035f * lift.value
                            scaleX = s
                            scaleY = s
                        }
                        .padding(horizontal = PillHorizontalInset, vertical = PillVerticalInset)
                        .drawWithCache {
                            val r = CornerRadius(PillCornerRadius.toPx())
                            val stroke = 1.dp.toPx()
                            // 凸起镜片玻璃：档位越高越通透、高光与描边越丰富；轻量档为简单色块
                            val fillTop = when (quality) {
                                GlassQuality.FULL -> if (isLight) 0.42f else 0.44f
                                GlassQuality.LITE -> if (isLight) 0.22f else 0.20f
                                else -> if (isLight) 0.30f else 0.32f
                            }
                            val fill = Brush.verticalGradient(
                                colors = listOf(
                                    colors.brand.copy(alpha = fillTop),
                                    colors.brand.copy(alpha = fillTop * 0.45f)
                                )
                            )
                            val topSheen = if (lite) null else Brush.verticalGradient(
                                0f to colors.rimTop.copy(
                                    alpha = if (full) (if (isLight) 0.88f else 0.72f) else (if (isLight) 0.72f else 0.56f)
                                ),
                                0.50f to Color.Transparent
                            )
                            val rim = if (lite) {
                                Brush.verticalGradient(
                                    colors = listOf(
                                        colors.brand.copy(alpha = 0.45f),
                                        colors.brand.copy(alpha = 0.18f)
                                    )
                                )
                            } else {
                                Brush.verticalGradient(
                                    colors = listOf(
                                        colors.rimTop.copy(alpha = if (full) 1.0f else 0.90f),
                                        colors.brand.copy(alpha = if (full) 0.60f else 0.44f),
                                        colors.brand.copy(alpha = if (full) 0.32f else 0.20f)
                                    )
                                )
                            }
                            onDrawBehind {
                                drawRoundRect(brush = fill, cornerRadius = r)
                                if (topSheen != null) drawRoundRect(brush = topSheen, cornerRadius = r)
                                drawRoundRect(
                                    brush = rim,
                                    topLeft = Offset(stroke / 2f, stroke / 2f),
                                    size = Size(size.width - stroke, size.height - stroke),
                                    style = Stroke(stroke),
                                    cornerRadius = r
                                )
                                if (full) {
                                    // 完整档：镜片内层反光边 + 顶部高光条
                                    drawRoundRect(
                                        color = Color.White.copy(alpha = if (isLight) 0.36f else 0.22f),
                                        topLeft = Offset(stroke * 1.8f, stroke * 1.8f),
                                        size = Size(
                                            (size.width - stroke * 3.6f).coerceAtLeast(0f),
                                            (size.height - stroke * 3.6f).coerceAtLeast(0f)
                                        ),
                                        style = Stroke(stroke * 0.6f),
                                        cornerRadius = CornerRadius((PillCornerRadius.toPx() - stroke * 1.4f).coerceAtLeast(0f))
                                    )
                                    drawRoundRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.White.copy(alpha = if (isLight) 0.65f else 0.48f),
                                                Color.Transparent
                                            ),
                                            startX = size.width * 0.22f,
                                            endX = size.width * 0.78f
                                        ),
                                        topLeft = Offset(size.width * 0.22f, stroke * 1.6f),
                                        size = Size(size.width * 0.56f, stroke * 0.9f),
                                        cornerRadius = CornerRadius(stroke * 0.45f)
                                    )
                                }
                            }
                        }
                )
            }

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, item ->
                    NavTab(
                        item = item,
                        selected = index == selectedIndex,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun NavTab(
    item: GlassNavItem,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = GlassTheme.colors
    val tint by animateColorAsState(
        targetValue = if (selected) colors.brand else colors.textInactive,
        animationSpec = tween(durationMillis = 150),
        label = "navTabTint"
    )
    // 读取放在 graphicsLayer 内（绘制阶段），缩放动画不触发重组
    val scale = animateFloatAsState(
        targetValue = if (selected) 1f else 0.93f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "navTabScale"
    )

    Column(
        modifier = modifier.graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (selected) item.selectedIcon ?: item.icon else item.icon,
            contentDescription = item.label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = item.label,
            color = tint,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
