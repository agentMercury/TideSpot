package com.tidespot.core.netopt

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * 后台优选刷新 Worker（P1）：换网/定时触发，执行 [PoolOptimizer] 刷新优选池并持久化。
 *
 * - 开关关闭 → 直接 success（不做任何网络/探测）；
 * - 刷新失败或结果为空 → retry（指数退避）；
 * - 成功 → 更新 [NetOptState] 并 [FilePoolStore.save]（下一次连接即生效，无需重建 OkHttpClient）。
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
            val prevScores = store.loadScores()
            val result = PoolOptimizer().optimize(prevScores = prevScores, prevPool = prevPool)
            if (result.pool.isEmpty()) {
                return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
            }
            NetOptState.update(result.pool)
            store.save(result.pool, result.scores)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
    }
}
