package com.tidespot.core.netopt

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 换网主动刷新监听（P2）：默认网络可用/切换时，去抖 [DEBOUNCE_MS] 后触发一次优选重测。
 *
 * 设计要点：
 * - 只在主开关开启时由 :app 调用 [start]；关闭时 [stop]。幂等（重复 start 不叠加回调）。
 * - 使用 registerDefaultNetworkCallback（默认网络=系统为 App 选择的网络），onAvailable/onLost
 *   都可能连续触发（切网常伴随一次 lost + 一次 available），故去抖合并为单次触发。
 * - 去抖窗口内的重复事件只保留最后一次；任务入队交给 [NetOptScheduler.triggerOnNetworkChange]
 *   （自身有联网约束 + 唯一名 REPLACE，天然去重）。
 * - 本类只决定「何时该刷新」，具体刷新逻辑仍在 [NetOptWorker]/[PoolOptimizer]。
 *
 * 容错：注册回调失败（极少数 ROM）静默忽略，退化为仅周期刷新。
 */
object NetworkChangeMonitor {

    /** 换网去抖窗口：合并连续 onLost/onAvailable 事件，避免频繁重测。 */
    const val DEBOUNCE_MS = 3_000L

    private var callback: ConnectivityManager.NetworkCallback? = null
    private var scope: CoroutineScope? = null
    private var pending: Job? = null
    private var appContext: Context? = null

    @Synchronized
    fun start(context: Context) {
        if (callback != null) return
        val app = context.applicationContext
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scheduleTrigger(app, s)
            }

            override fun onLost(network: Network) {
                // 切换过程中常有短暂 lost，同样安排一次去抖触发（若随后无网络，Worker 的
                // CONNECTED 约束会使其等待，不会造成无谓请求）。
                scheduleTrigger(app, s)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            callback = cb
            scope = s
            appContext = app
        } catch (_: Exception) {
            s.coroutineContext[Job]?.cancel()
        }
    }

    private fun scheduleTrigger(context: Context, s: CoroutineScope) {
        pending?.cancel()
        pending = s.launch {
            delay(DEBOUNCE_MS)
            NetOptScheduler.triggerOnNetworkChange(context)
        }
    }

    @Synchronized
    fun stop() {
        val cb = callback
        val app = appContext
        if (cb != null && app != null) {
            try {
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
                // 忽略
            }
        }
        pending?.cancel()
        pending = null
        scope?.coroutineContext?.get(Job)?.cancel()
        scope = null
        callback = null
        appContext = null
    }
}
