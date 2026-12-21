package com.focusflow.app.design.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.focusflow.app.design.theme.PulseColors

/**
 * 液态玻璃性能档位（V6.3 起统一为纯绘制轻量玻璃，不再使用着色器 / 模糊 / 离屏层）：
 * FULL 完整层次（额外发丝内线）/ BALANCED 均衡（默认）/ LITE 轻量（省略额外高光与柔光层）。
 */
enum class GlassQuality { FULL, BALANCED, LITE }

fun glassQualityOf(mode: String): GlassQuality = when (mode) {
    "full" -> GlassQuality.FULL
    "lite" -> GlassQuality.LITE
    else -> GlassQuality.BALANCED
}

/** 液态玻璃色板（心迹 PULSE 深墨薄荷主题） */
data class GlassColors(
    /** 玻璃底色 */
    val tint: Color,
    /** 选中 / 凸起镜头玻璃底色 */
    val tintStrong: Color,
    /** 玻璃边缘高光（上亮下暗） */
    val rimTop: Color,
    val rimBottom: Color,
    /** 发丝线 */
    val hairline: Color,
    /** 镜面高光 / 色散高光 */
    val specular: Color,
    val brand: Color,
    val brandSoft: Color,
    /** 未选中图标 / 文字 */
    val textInactive: Color,
    val bg: Color,
    val err: Color
)

val PulseGlassColors = GlassColors(
    tint = Color(0xFF0C1A1C),
    tintStrong = Color(0xFF143230),
    rimTop = Color(0x66FFFFFF),
    rimBottom = Color(0x14FFFFFF),
    hairline = Color(0x24FFFFFF),
    specular = Color(0xFFE8FFF7),
    brand = Color(0xFF7CF2C8),
    brandSoft = Color(0x247CF2C8),
    textInactive = Color(0xFF6E8580),
    bg = Color(0xFF04090A),
    err = Color(0xFFFF7A85)
)

/** 亮色玻璃色板（晨间纸感） */
val PulseGlassLightColors = GlassColors(
    tint = Color(0xE6FFFFFF),
    tintStrong = Color(0xFFE3F5EF),
    rimTop = Color(0xB3FFFFFF),
    rimBottom = Color(0x140F2E2A),
    hairline = Color(0x1F0F2E2A),
    specular = Color(0xFFFFFFFF),
    brand = Color(0xFF0C9B78),
    brandSoft = Color(0x1F0C9B78),
    textInactive = Color(0xFF637C76),
    bg = Color(0xFFF3F8F6),
    err = Color(0xFFD24754)
)

val LocalGlassColors = staticCompositionLocalOf { PulseGlassColors }
val LocalGlassQuality = staticCompositionLocalOf { GlassQuality.BALANCED }

object GlassTheme {
    val colors: GlassColors
        @Composable get() = LocalGlassColors.current
    val quality: GlassQuality
        @Composable get() = LocalGlassQuality.current
}

@Composable
fun LiquidGlassTheme(
    colors: GlassColors = if (PulseColors.isLight) PulseGlassLightColors else PulseGlassColors,
    quality: GlassQuality = GlassQuality.BALANCED,
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalGlassQuality provides quality,
        content = content
    )
}
