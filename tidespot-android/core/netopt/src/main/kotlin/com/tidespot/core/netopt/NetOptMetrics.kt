package com.tidespot.core.netopt

import java.util.concurrent.atomic.AtomicLong

/**
 * 优选命中率度量（P2）：无锁累计 [CustomDns] 的「用池 IP」次数（hit）与「回落系统」次数（miss）。
 *
 * 用途：真机 A/B 与 P3 量化门槛（命中率、失败回落频率）取证；也便于设置页/日志展示。
 * 仅统计白名单内、开关开启且池为空的回落；关闭态与白名单外主机不计入（它们本就恒走系统）。
 * 进程级单例，重启归零。
 */
object NetOptMetrics {

    private val hits = AtomicLong(0)
    private val misses = AtomicLong(0)

    fun record(hit: Boolean) {
        if (hit) hits.incrementAndGet() else misses.incrementAndGet()
    }

    fun hitCount(): Long = hits.get()

    fun missCount(): Long = misses.get()

    /** 命中率 0..1；无样本时返回 null（避免除零，语义「尚无数据」）。 */
    fun hitRate(): Double? {
        val h = hits.get()
        val m = misses.get()
        val total = h + m
        return if (total <= 0) null else h.toDouble() / total
    }

    /** 供日志/UI 展示的快照。 */
    fun snapshot(): Snapshot = Snapshot(hits.get(), misses.get())

    data class Snapshot(val hits: Long, val misses: Long) {
        val hitRate: Double? get() {
            val t = hits + misses
            return if (t <= 0) null else hits.toDouble() / t
        }
    }

    fun reset() {
        hits.set(0)
        misses.set(0)
    }
}
