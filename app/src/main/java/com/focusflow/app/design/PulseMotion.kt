package com.focusflow.app.design

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * 全局动效规范（V6.6 一镜到底）：
 * 页面转场、指示器滑动、分段开关与内容切换共用同一组时长/缓动曲线，
 * 让所有交互像同一条连续运动，而不是各页面各自动画。
 * 所有动效只做位移/缩放/透明度变换，不引入模糊、着色器或离屏图层。
 */
object PulseMotion {
    /** 快速退场（旧内容淡出） */
    const val FAST_MS = 160

    /** 标准过渡（页面淡入、颜色/数值变化） */
    const val STANDARD_MS = 220

    /** 入场位移/缩放 */
    const val ENTER_MS = 240

    val Easing: Easing = FastOutSlowInEasing

    fun <T> tweenFast() = tween<T>(FAST_MS, easing = Easing)

    fun <T> tweenStandard() = tween<T>(STANDARD_MS, easing = Easing)

    fun <T> tweenEnter() = tween<T>(ENTER_MS, easing = Easing)

    /** 跟手吸附弹簧：柔和、几乎不回弹，用于标签下划线、分段开关药丸等 */
    fun <T> springSnappy() = spring<T>(dampingRatio = 0.82f, stiffness = 420f)
}
