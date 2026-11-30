package com.tidespot.core.netopt

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * 后台优选刷新 Worker（P1 + P2）：换网/定时触发，执行 [PoolOptimizer] 刷新优选池并持久化。
 *
 * - 开关关闭 → 直接 success（不做任何网络/探测）；
 * - P2：默认仅优化业务 API 域（[DomainRegistry.apiHosts]）；底图子开关开启时才纳入底图域；
 * - P2：进程重启后从持久化恢复上次刷新时间（lastRunEpochMs），供换网去抖判断是否需要重测；
 * - 刷新失败或结果为空 → retry（指数退避）；成功 → 更新 [NetOptState] 并带时间戳持久化。
 */
class NetOptWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!NetOptPrefs.isEnabled(applicationContext)) return Result.success()
        return try {
            val store = FilePoolStore.default(applicationContext)
            val seed = DnsPool.fromAssets(applicationContext)
            val prevPool = NetOptState.pool
                .takeIf { !it.isEmpty() }
                ?: store.loadPool().takeIf { !it.isEmpty() }
                ?: seed
            if (NetOptState.lastRunEpochMs <= 0L) {
                val persisted = store.loadLastRunEpochMs()
                if (persisted > 0L) NetOptState.refreshLastRunEpochMs(persisted)
            }
            val prevScores = store.loadScores()
            val includeBasemap = NetOptPrefs.isBasemapEnabled(applicationContext)
            val hosts = if (includeBasemap) DomainRegistry.hosts else DomainRegistry.apiHosts
            val result = PoolOptimizer().optimize(hosts = hosts, prevScores = prevScores, prevPool = prevPool)
            if (result.pool.isEmpty()) {
                return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
            }
            val now = System.currentTimeMillis()
            NetOptState.update(result.pool, now)
            store.save(result.pool, result.scores, now)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
    }
}
