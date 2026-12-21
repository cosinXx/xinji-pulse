package com.focusflow.app.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * 后台常驻相关设置：
 *  - 忽略电池优化（系统标准 API，可检测状态并跳转授权页）；
 *  - 自启动 / 后台运行（Android 无统一 API，按常见厂商入口尝试跳转，失败则回退到应用详情页）。
 * 分心实时检测依赖使用情况访问与前台服务持续运行，因此需要这两项设置保持后台不被清理。
 */
object BackgroundPermissions {

    /** 是否已忽略电池优化（即允许应用在后台持续运行、不被省电策略限制） */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    /** 跳转「忽略电池优化」授权页；失败时回退到电池优化设置列表或应用详情页 */
    fun openBatteryOptimizationSettings(context: Context) {
        val pkg = context.packageName
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$pkg")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!tryStart(context, direct)) {
            if (!tryStart(context, list)) openAppDetailsSettings(context)
        }
    }

    /** 尝试跳转厂商自启动管理页；无对应入口时回退到应用详情页 */
    fun openAutoStartSettings(context: Context) {
        val pkg = context.packageName
        val candidates = listOf(
            // 小米 / 红米
            Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            ),
            // 华为 / 荣耀
            Intent().setComponent(
                ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                )
            ),
            // OPPO / 一加 / 真我
            Intent().setComponent(
                ComponentName(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                )
            ),
            Intent().setComponent(
                ComponentName(
                    "com.oplus.safecenter",
                    "com.oplus.safecenter.permission.startup.StartupAppListActivity"
                )
            ),
            // vivo
            Intent().setComponent(
                ComponentName(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                )
            ),
            // 三星
            Intent().setComponent(
                ComponentName(
                    "com.samsung.android.lool",
                    "com.samsung.android.sm.ui.battery.BatteryActivity"
                )
            )
        ).onEach { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        for (intent in candidates) {
            if (tryStart(context, intent)) return
        }
        openAppDetailsSettings(context)
    }

    fun openAppDetailsSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    private fun tryStart(context: Context, intent: Intent): Boolean =
        runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
}
