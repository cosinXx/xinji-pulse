package com.focusflow.app.design.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import com.focusflow.app.design.glass.LocalAppBackdrop
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusflow.app.R

/** 调色板：同一套设计系统在暗色「夜航仪器」与亮色「晨间纸感」之间的映射 */
data class PulsePalette(
    val bg: Color,
    val bgDeep: Color,
    val ink: Color,
    val inkElevated: Color,
    val panelTop: Color,
    val panelBottom: Color,
    val hairline: Color,
    val hairlineStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val mint: Color,
    val mintDeep: Color,
    val amber: Color,
    val coral: Color,
    val onAccent: Color,
    /** 低对比填充（次级按钮 / 图标底 / 选项底） */
    val surfaceTint: Color,
    /** 进度条轨道 */
    val track: Color,
    val bgGradient: List<Color>,
    val auroraMint: Color,
    val auroraDeep: Color,
    val auroraAmber: Color,
    val dotColor: Color
)

private val DarkPalette = PulsePalette(
    bg = Color(0xFF04090A),
    bgDeep = Color(0xFF020607),
    ink = Color(0xFF0A1416),
    inkElevated = Color(0xFF0E1B1E),
    panelTop = Color(0xFF0D1A1D),
    panelBottom = Color(0xFF081214),
    hairline = Color(0x14FFFFFF),
    hairlineStrong = Color(0x2BFFFFFF),
    textPrimary = Color(0xFFF2FAF7),
    textSecondary = Color(0xFF9DB3AE),
    textMuted = Color(0xFF5F7772),
    mint = Color(0xFF7CF2C8),
    mintDeep = Color(0xFF2FB894),
    amber = Color(0xFFFFC97A),
    coral = Color(0xFFFF7A85),
    onAccent = Color(0xFF04120E),
    surfaceTint = Color(0x0DFFFFFF),
    track = Color(0x12FFFFFF),
    bgGradient = listOf(Color(0xFF050B0C), Color(0xFF061315), Color(0xFF030708)),
    auroraMint = Color(0x387CF2C8),
    auroraDeep = Color(0x2E1D8F7A),
    auroraAmber = Color(0x1FFFC97A),
    dotColor = Color(0x0FFFFFFF)
)

private val LightPalette = PulsePalette(
    bg = Color(0xFFF3F8F6),
    bgDeep = Color(0xFFE7F0ED),
    ink = Color(0xFFFFFFFF),
    inkElevated = Color(0xFFF1F7F5),
    panelTop = Color(0xFFFFFFFF),
    panelBottom = Color(0xFFF4FAF8),
    hairline = Color(0x140F2E2A),
    hairlineStrong = Color(0x290F2E2A),
    textPrimary = Color(0xFF0B1B18),
    textSecondary = Color(0xFF3D5852),
    textMuted = Color(0xFF738A84),
    mint = Color(0xFF0C9B78),
    mintDeep = Color(0xFF087A5E),
    amber = Color(0xFFC07A16),
    coral = Color(0xFFD24754),
    onAccent = Color(0xFFFFFFFF),
    surfaceTint = Color(0x0D0B1B18),
    track = Color(0x140B1B18),
    bgGradient = listOf(Color(0xFFF8FCFA), Color(0xFFEAF4F0), Color(0xFFF1F7F4)),
    auroraMint = Color(0x2E2FBF98),
    auroraDeep = Color(0x1F1D9F86),
    auroraAmber = Color(0x1ACF8B2E),
    dotColor = Color(0x0F0B1B18)
)

/**
 * 心迹 PULSE 设计系统 —— 「夜航仪器 / Nocturnal Instrument」：
 * 深墨青黑底 + 单一荧光薄荷主色 + 琥珀/珊瑚辅色；玻璃只用于浮动层，内容靠排版与发丝线建立层级。
 * v3.1 起支持亮色主题（「晨间纸感」），通过 [setLight] 全局切换，所有读取颜色的地方会自动重组。
 */
object PulseColors {
    private var palette by mutableStateOf(DarkPalette)

    val isLight: Boolean get() = palette === LightPalette

    fun setLight(light: Boolean) {
        val next = if (light) LightPalette else DarkPalette
        if (palette !== next) palette = next
    }

    val bg: Color get() = palette.bg
    val bgDeep: Color get() = palette.bgDeep
    val ink: Color get() = palette.ink
    val inkElevated: Color get() = palette.inkElevated
    val panelTop: Color get() = palette.panelTop
    val panelBottom: Color get() = palette.panelBottom
    val hairline: Color get() = palette.hairline
    val hairlineStrong: Color get() = palette.hairlineStrong

    val textPrimary: Color get() = palette.textPrimary
    val textSecondary: Color get() = palette.textSecondary
    val textMuted: Color get() = palette.textMuted

    /** 主信号色：薄荷青 */
    val mint: Color get() = palette.mint
    val mintDeep: Color get() = palette.mintDeep
    /** 压力 / 里程碑：暖琥珀 */
    val amber: Color get() = palette.amber
    /** 心率 / 警示：珊瑚红 */
    val coral: Color get() = palette.coral
    val onAccent: Color get() = palette.onAccent

    /** 次级填充 / 轨道 */
    val surfaceTint: Color get() = palette.surfaceTint
    val track: Color get() = palette.track
    val bgGradient: List<Color> get() = palette.bgGradient
    val auroraMint: Color get() = palette.auroraMint
    val auroraDeep: Color get() = palette.auroraDeep
    val auroraAmber: Color get() = palette.auroraAmber
    val dotColor: Color get() = palette.dotColor
}

/** 展示字体 Sora（数字 / 拉丁字母），中文自动回退系统字体 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val SoraFamily = FontFamily(
    Font(R.font.sora, weight = FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.sora, weight = FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.sora, weight = FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.sora, weight = FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700)))
)

/** 等宽字体 JetBrains Mono（微型大写标签、单位、时间码） */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val MonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, weight = FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.jetbrains_mono, weight = FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500)))
)

private val PulseDarkColors = darkColorScheme(
    primary = DarkPalette.mint,
    onPrimary = DarkPalette.onAccent,
    secondary = DarkPalette.amber,
    background = DarkPalette.bg,
    onBackground = DarkPalette.textPrimary,
    surface = DarkPalette.ink,
    onSurface = DarkPalette.textPrimary,
    surfaceVariant = DarkPalette.inkElevated,
    onSurfaceVariant = DarkPalette.textSecondary,
    outline = DarkPalette.hairlineStrong,
    error = DarkPalette.coral
)

private val PulseLightColors = lightColorScheme(
    primary = LightPalette.mint,
    onPrimary = LightPalette.onAccent,
    secondary = LightPalette.amber,
    background = LightPalette.bg,
    onBackground = LightPalette.textPrimary,
    surface = LightPalette.ink,
    onSurface = LightPalette.textPrimary,
    surfaceVariant = LightPalette.inkElevated,
    onSurfaceVariant = LightPalette.textSecondary,
    outline = LightPalette.hairlineStrong,
    error = LightPalette.coral
)

private val PulseTypography = Typography(
    displayLarge = TextStyle(fontFamily = SoraFamily, fontSize = 52.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1.2).sp),
    displayMedium = TextStyle(fontFamily = SoraFamily, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontFamily = SoraFamily, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontFamily = SoraFamily, fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontFamily = SoraFamily, fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontFamily = MonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.2.sp),
    labelSmall = TextStyle(fontFamily = MonoFamily, fontSize = 10.sp, fontWeight = FontWeight.Normal, letterSpacing = 1.0.sp)
)

@Composable
fun FocusFlowTheme(
    light: Boolean = PulseColors.isLight,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (light) PulseLightColors else PulseDarkColors,
        typography = PulseTypography,
        content = content
    )
}

/**
 * 全局背景：墨色渐变 + 极光光晕（薄荷 / 深青 / 暖琥珀）+ 仪器感点阵。
 *
 * V6.7 起背景不再只是装饰：它会被录制进一个静态 [GraphicsLayer]（仅在尺寸 / 主题变化时重录），
 * 通过 [LocalAppBackdrop] 提供给液态玻璃组件作为真实底片——玻璃卡片与底部导航在着色器中
 * 折射 / 磨砂 / 色散的是这张真实背景，而不是半透明色块。
 */
@Composable
fun AppBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val backdropLayer = rememberGraphicsLayer()
    // 记录上次录制的尺寸与主题，避免每帧重复录制底片
    val recorded = remember { intArrayOf(0, 0, -1) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithContent {
                val width = size.width
                val height = size.height
                val themeKey = if (PulseColors.isLight) 1 else 0
                if (recorded[0] != width.toInt() || recorded[1] != height.toInt() || recorded[2] != themeKey) {
                    recorded[0] = width.toInt()
                    recorded[1] = height.toInt()
                    recorded[2] = themeKey

                    val bgBrush = Brush.verticalGradient(PulseColors.bgGradient)
                    val mintColor = PulseColors.auroraMint
                    val deepColor = PulseColors.auroraDeep
                    val amberColor = PulseColors.auroraAmber
                    val dotColor = PulseColors.dotColor
                    val strokeWidth = 1.4.dp.toPx()

                    val mintCenter = Offset(width * 0.08f, height * 0.04f)
                    val mintRadius = width * 0.95f
                    val auroraMintBrush = Brush.radialGradient(
                        colors = listOf(mintColor, Color.Transparent),
                        center = mintCenter,
                        radius = mintRadius
                    )
                    val deepCenter = Offset(width * 1.02f, height * 0.34f)
                    val deepRadius = width * 0.82f
                    val auroraDeepBrush = Brush.radialGradient(
                        colors = listOf(deepColor, Color.Transparent),
                        center = deepCenter,
                        radius = deepRadius
                    )
                    val amberCenter = Offset(width * 0.12f, height * 0.86f)
                    val amberRadius = width * 0.72f
                    val auroraAmberBrush = Brush.radialGradient(
                        colors = listOf(amberColor, Color.Transparent),
                        center = amberCenter,
                        radius = amberRadius
                    )

                    val step = 32.dp.toPx()
                    val cols = if (step > 0f) ((width - step / 2f) / step).toInt().coerceAtLeast(0) + 1 else 0
                    val rows = if (step > 0f) ((height - step / 2f) / step).toInt().coerceAtLeast(0) + 1 else 0
                    val points = ArrayList<Offset>(cols * rows)
                    var y = step / 2f
                    while (y < height) {
                        var x = step / 2f
                        while (x < width) {
                            points.add(Offset(x, y))
                            x += step
                        }
                        y += step
                    }

                    backdropLayer.record(
                        density = this,
                        layoutDirection = layoutDirection,
                        size = IntSize(width.toInt().coerceAtLeast(1), height.toInt().coerceAtLeast(1))
                    ) {
                        drawRect(brush = bgBrush, size = Size(width, height))
                        drawCircle(brush = auroraMintBrush, radius = mintRadius, center = mintCenter)
                        drawCircle(brush = auroraDeepBrush, radius = deepRadius, center = deepCenter)
                        drawCircle(brush = auroraAmberBrush, radius = amberRadius, center = amberCenter)
                        drawPoints(
                            points = points,
                            pointMode = PointMode.Points,
                            color = dotColor,
                            strokeWidth = strokeWidth
                        )
                    }
                }
                drawLayer(backdropLayer)
                drawContent()
            }
    ) {
        CompositionLocalProvider(LocalAppBackdrop provides backdropLayer) {
            content()
        }
    }
}
