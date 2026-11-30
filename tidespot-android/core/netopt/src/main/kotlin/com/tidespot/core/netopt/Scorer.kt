package com.tidespot.core.netopt

/**
 * 探测结果打分与 EWMA 平滑（P1）。
 *
 * - 单次打分：失败 = 0；成功按 connect/tls/ttfb 加权得到「越快越高」的分数（0..1，下限 0.01）；
 * - EWMA 平滑：新分数 = alpha*new + (1-alpha)*old（alpha 默认 0.4），抑制抖动；
 * - 排序：分数高者靠前；同分按 totalMs 升序、再按 IP 字典序，保证确定性（便于测试）。
 *
 * 纯函数、无副作用（历史分数由调用方传入/回写 [ScoreTable]）。
 */
object Scorer {

    /** 权重：连接建立最重要，其次 TTFB，TLS 握手次之。 */
    private const val W_CONNECT = 0.5
    private const val W_TTFB = 0.3
    private const val W_TLS = 0.2

    /**
     * 单次探测打分（0..1）。connect/tls/ttfb 为 -1 的项视为「未测量」，用其余项归一。
     * 失败返回 0.0。
     */
    fun scoreOnce(result: ProbeResult, timeoutMs: Int = 3000): Double {
        if (!result.ok) return 0.0
        val parts = ArrayList<Pair<Double, Double>>() // (weight, normalizedLatency01)
        if (result.connectMs >= 0) parts.add(W_CONNECT to norm(result.connectMs, timeoutMs))
        if (result.ttfbMs >= 0) parts.add(W_TTFB to norm(result.ttfbMs, timeoutMs))
        if (result.tlsMs >= 0) parts.add(W_TLS to norm(result.tlsMs, timeoutMs))
        if (parts.isEmpty()) {
            // 只有近似总耗时的情况：用 totalMs 近似
            parts.add(1.0 to norm(result.totalMs, timeoutMs))
        }
        val wSum = parts.sumOf { it.first }
        val latency = parts.sumOf { it.first * it.second } / wSum
        // 归一延迟越低越好 -> 分数 = 1 - 归一延迟，下限 0.01 保证成功者恒 > 失败者(0)
        return (1.0 - latency).coerceIn(0.01, 1.0)
    }

    /** 归一化：0ms=0，timeoutMs=1（截断）。 */
    private fun norm(ms: Long, timeoutMs: Int): Double =
        (ms.toDouble() / timeoutMs.toDouble()).coerceIn(0.0, 1.0)

    /** EWMA 平滑（old 为 null 时直接取 new）。 */
    fun ewma(old: Double?, new: Double, alpha: Double = 0.4): Double {
        if (old == null) return new
        return alpha * new + (1.0 - alpha) * old
    }

    /** 一条候选的排序键：分数降序、totalMs 升序、IP 升序。 */
    data class Ranked(val ip: String, val score: Double, val totalMs: Long)

    /**
     * 对候选打分并按优先级排序，返回前 [topK] 个 IP。
     *
     * @param results ip 到 (ProbeResult, 历史 EWMA 分数) 的映射
     */
    fun rank(
        results: Map<String, Pair<ProbeResult, Double?>>,
        topK: Int,
        alpha: Double = 0.4,
        timeoutMs: Int = 3000,
    ): Pair<List<String>, Map<String, Double>> {
        val updatedScores = LinkedHashMap<String, Double>()
        val ranked = ArrayList<Ranked>()
        for ((ip, pair) in results) {
            val (res, old) = pair
            val single = scoreOnce(res, timeoutMs)
            val smooth = if (res.ok) ewma(old, single, alpha) else (old ?: 0.0)
            updatedScores[ip] = smooth
            ranked.add(Ranked(ip, smooth, if (res.ok) res.totalMs else Long.MAX_VALUE))
        }
        val sorted = ranked
            .filter { it.score > 0.0 }
            .sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.totalMs }.thenBy { it.ip })
        return sorted.take(topK.coerceAtLeast(0)).map { it.ip } to updatedScores
    }
}
