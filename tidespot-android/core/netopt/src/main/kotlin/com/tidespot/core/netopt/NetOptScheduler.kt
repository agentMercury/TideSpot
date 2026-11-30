package com.tidespot.core.netopt

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * 优选刷新调度（P1 + P2 换网触发）：开关开启时登记「唯一周期任务 + 立即一次」；关闭时取消全部。
 *
 * - 周期：最短 15 分钟（WorkManager 下限），联网约束，指数退避；
 * - 立即一次：开启时尽快刷新一次（首次填充池）；
 * - 换网触发（P2）：[triggerOnNetworkChange] 由 [NetworkChangeMonitor] 在默认网络变更去抖后调用，
 *   以一次性 REPLACE 任务尽快在新网络下重测（复用同一 UNIQUE_NETWORK 唯一名，天然去重）；
 * - 关闭：取消全部唯一任务，避免后台耗电。
 *
 * WorkManager 依赖 androidx.startup 自动初始化（work-runtime-ktx 自带 InitializationProvider）。
 */
object NetOptScheduler {

    const val UNIQUE_PERIODIC = "netopt-periodic"
    const val UNIQUE_ONESHOT = "netopt-oneshot"

    /** P2：换网触发的一次性任务唯一名（与开关开启的一次性任务分开，避免互相覆盖约束意图）。 */
    const val UNIQUE_NETWORK = "netopt-network"

    /** 周期刷新间隔（分钟，WorkManager 最小 15）。 */
    const val PERIOD_MINUTES = 15L

    fun schedule(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(UNIQUE_PERIODIC)
            wm.cancelUniqueWork(UNIQUE_ONESHOT)
            wm.cancelUniqueWork(UNIQUE_NETWORK)
            return
        }
        val constraints = networkConstraints()

        val periodic = PeriodicWorkRequestBuilder<NetOptWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, periodic)

        val oneShot = OneTimeWorkRequestBuilder<NetOptWorker>()
            .setConstraints(constraints)
            .build()
        wm.enqueueUniqueWork(UNIQUE_ONESHOT, ExistingWorkPolicy.REPLACE, oneShot)
    }

    /**
     * 换网后在当前网络下尽快重测一次（一次性 REPLACE；联网约束）。
     * 未开启时无副作用（调用方可先判断开关，但本方法也做了兜底判断）。
     */
    fun triggerOnNetworkChange(context: Context) {
        if (!NetOptPrefs.isEnabled(context)) return
        val wm = WorkManager.getInstance(context)
        val req = OneTimeWorkRequestBuilder<NetOptWorker>()
            .setConstraints(networkConstraints())
            .build()
        wm.enqueueUniqueWork(UNIQUE_NETWORK, ExistingWorkPolicy.REPLACE, req)
    }

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
}
