package com.focusflow.app.design.glass

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.layer.GraphicsLayer

/**
 * 全局背景底片图层。
 *
 * 由 [com.focusflow.app.design.theme.AppBackground] 在绘制阶段把全局渐变 / 极光 / 点阵录制到
 * 一个静态 [GraphicsLayer] 中，并通过本 CompositionLocal 提供给液态玻璃组件。
 *
 * 玻璃卡片 / 底部导航从该图层中按自身屏幕位置取样，在 AGSL 着色器中完成真实的背景折射、
 * 色散与磨砂，而不是仅靠半透明色块模拟；图层只在尺寸或主题变化时重新录制，日常滚动不重录。
 */
val LocalAppBackdrop = staticCompositionLocalOf<GraphicsLayer?> { null }
