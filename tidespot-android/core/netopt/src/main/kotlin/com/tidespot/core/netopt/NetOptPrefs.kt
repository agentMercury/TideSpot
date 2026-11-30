package com.tidespot.core.netopt

import android.content.Context

/**
 * 读取设置开关的最薄封装（供后台 Worker 在无 :app/:feature:settings 依赖时自查开关状态）。
 *
 * 常量必须与 :app 的 SharedPreferencesSettingsStore.PREFS_NAME 与
 * :feature:settings 的 SettingsKeys.NET_OPT_DNS_ENABLED 保持一致（单一事实仍在上层，
 * 此处仅为跨模块读取镜像）。默认关。
 */
object NetOptPrefs {
    const val PREFS_NAME = "tidespot.settings"
    const val KEY_ENABLED = "settings.netOptDnsEnabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
}
