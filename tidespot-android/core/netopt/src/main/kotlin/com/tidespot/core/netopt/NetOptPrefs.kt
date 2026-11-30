package com.tidespot.core.netopt

import android.content.Context

/**
 * 读取设置开关的最薄封装（供后台 Worker 在无 :app/:feature:settings 依赖时自查开关状态）。
 *
 * 常量必须与 :app 的 SharedPreferencesSettingsStore.PREFS_NAME 与
 * :feature:settings 的 SettingsKeys.* 保持一致（单一事实仍在上层，此处仅为跨模块读取镜像）。
 * 两个开关默认均关。
 */
object NetOptPrefs {
    const val PREFS_NAME = "tidespot.settings"

    /** 主开关：是否启用 App 内 DNS 优选（默认关）。 */
    const val KEY_ENABLED = "settings.netOptDnsEnabled"

    /** P2 子开关：是否把底图 CDN 域也纳入优选（默认关；需主开关同时开启才生效）。 */
    const val KEY_BASEMAP_ENABLED = "settings.netOptBasemapDnsEnabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun isBasemapEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BASEMAP_ENABLED, false)
}
