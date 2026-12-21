package com.focusflow.app.design.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

/**
 * 液态玻璃着色器兼容入口。
 *
 * V6.3 轻量化：全局移除 AGSL 折射 / 色散 / 多点模糊着色器与 RuntimeShader 编译，
 * 玻璃质感统一由轻量渐变 + 细描边绘制（见 [LiquidGlassSurface] / [LiquidGlassNavBar]），
 * 避免每帧离屏采样与着色器带来的 GPU 开销。
 *
 * 保留 [createEffect] 原签名以兼容既有调用方；始终返回 null，调用方走轻量渐变降级分支。
 */
object LiquidGlassShader {

    @Suppress("UNUSED_PARAMETER")
    fun createEffect(
        width: Float,
        height: Float,
        cornerRadius: Float,
        refraction: Float,
        chroma: Float,
        blurRadius: Float,
        tint: Color,
        tintAlpha: Float,
        rimColor: Color,
        rimStrength: Float,
        sweep: Float,
        sweepStrength: Float
    ): ComposeRenderEffect? = null
}
