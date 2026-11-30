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
 * 优选刷新调度（P1）：开关开启时登记「唯一周期任务 + 立即一次」；关闭时取消全部。
 *
 * - 周期：最短 15 分钟（WorkManager 下限），联网约束，指数退避；
 * - 立即一次：开启/换网时尽快刷新一次（首次填充池）；
 * - 关闭：取消两个唯一任务，避免后台耗电。
 *
 * WorkManager 依赖 androidx.startup 自动初始化（work-runtime-ktx 自带 InitializationProvider）。
 */
object NetOptScheduler {

    const val UNIQUE_PERIODIC = "netopt-periodic"
    const val UNIQUE_ONESHOT = "netopt-oneshot"

    /** 周期刷新间隔（分钟，WorkManager 最小 15）。 */
    const val PERIOD_MINUTES = 15L

    fun schedule(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(UNIQUE_PERIODIC)
            wm.cancelUniqueWork(UNIQUE_ONESHOT)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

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
}
