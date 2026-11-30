package com.tidespot.core.netopt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一次优选结果：新池 + 更新后的分数表。
 */
data class OptimizationResult(
    val pool: DnsPool,
    val scores: Map<String, Double>,
    val perHostCount: Int = 0,
)

/**
 * 优选编排（P1；P2 默认仅 API 域，调用方按底图开关选择 hosts）：对每个目标主机执行
 * 「DoH 竞速取候选 → 主动探测打分 → top-K 排序」，汇总为新的 [DnsPool]。
 * 单主机失败时保留其旧池条目（不打断其他主机）。
 *
 * 探测配额隔离：仅对 [ProbeTarget.probeUrlFor] 有映射的主机做主动探测；其余主机
 * （Copernicus/CDN 等）仅采用 DoH 返回顺序，不发业务请求。
 *
 * 默认 hosts 取 [DomainRegistry.apiHosts]（底图域默认不参与；由 [NetOptWorker] 按底图
 * 子开关在开启时才传入 [DomainRegistry.hosts]）。
 */
class PoolOptimizer(
    private val resolver: DohResolver = DohResolver(),
    private val prober: Prober = Prober(),
    private val topK: Int = 2,
) {

    suspend fun optimize(
        hosts: Set<String> = DomainRegistry.apiHosts,
        prevScores: Map<String, Double> = emptyMap(),
        prevPool: DnsPool = DnsPool.empty(),
    ): OptimizationResult = withContext(Dispatchers.IO) {
        val newEntries = LinkedHashMap<String, List<String>>()
        val newScores = HashMap<String, Double>(prevScores)

        for (host in hosts) {
            val candidates = try {
                resolver.query(host)
            } catch (_: Exception) {
                emptyList()
            }
            if (candidates.isEmpty()) {
                carryOver(prevPool, host, newEntries)
                continue
            }
            val probeUrl = ProbeTarget.probeUrlFor(host)
            if (probeUrl == null) {
                // 无探测端点：按 DoH 顺序取前 topK
                newEntries[host] = candidates.take(topK)
                continue
            }
            val results = prober.probeAll(candidates, probeUrl)
            val map = results.associate { (ip, res) -> ip to (res to prevScores[ip]) }
            val (rankedIps, updated) = Scorer.rank(map, topK)
            newScores.putAll(updated)
            if (rankedIps.isNotEmpty()) newEntries[host] = rankedIps
            else carryOver(prevPool, host, newEntries)
        }

        OptimizationResult(
            pool = DnsPool.fromEntries(newEntries),
            scores = newScores,
            perHostCount = newEntries.size,
        )
    }

    private fun carryOver(prevPool: DnsPool, host: String, out: MutableMap<String, List<String>>) {
        val prev = prevPool.addresses(host).map { it.hostAddress }
        if (prev.isNotEmpty()) out[host] = prev
    }
}
