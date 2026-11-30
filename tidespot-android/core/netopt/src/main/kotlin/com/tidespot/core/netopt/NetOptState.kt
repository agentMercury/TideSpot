package com.tidespot.core.netopt

/**
 * 进程内当前生效优选池的单一可变引用（@Volatile 保证跨线程可见）。
 *
 * - [CustomDns] 经 provider 实时读取 [pool]，后台探测完成后 [update] 即对下一次连接生效，
 *   无需重建 OkHttpClient；
 * - 值整体替换（不可变 [DnsPool]），读侧无锁；
 * - 进程重启后由 [NetOptDns.create] 从 [FilePoolStore] 冷加载回填（[prime]，不更新刷新时间戳）。
 * - [refreshLastRunEpochMs]：让「池已冷加载但时间戳未知」的 Worker 能从持久化恢复上次刷新时间，
 *   避免每次换网/进程重启都重复探测（P2 主动刷新去抖依据）。
 *
 * 说明：单用户单进程（WorkManager 默认与宿主同进程）场景下作为进程级共享状态是安全的。
 */
object NetOptState {

    @Volatile
    var pool: DnsPool = DnsPool.empty()
        private set

    /** 上次成功联网刷新时间（epoch 毫秒；0 表示尚未联网刷新）。 */
    @Volatile
    var lastRunEpochMs: Long = 0L
        private set

    /** 冷启动回填（从持久化/种子加载）：只替换池，不改变联网刷新时间戳。 */
    fun prime(initial: DnsPool) {
        pool = initial
    }

    /** 从持久化恢复上次刷新时间戳（不改池）。 */
    fun refreshLastRunEpochMs(epochMs: Long) {
        lastRunEpochMs = epochMs
    }

    /** 联网刷新成功后替换当前生效池并记录时间。 */
    fun update(newPool: DnsPool, epochMs: Long = System.currentTimeMillis()) {
        pool = newPool
        lastRunEpochMs = epochMs
    }

    /** 测试用：重置。 */
    fun reset() {
        pool = DnsPool.empty()
        lastRunEpochMs = 0L
    }
}
