package com.tidespot.core.netopt

import okhttp3.Dns
import java.net.InetAddress

/**
 * 自定义 okhttp3.Dns：仅当满足全部条件时用优选池 IP，否则一律回落 fallback（默认系统解析）。
 *
 * 生效条件（缺一即可回落系统）：
 * 1. enabled 为 true（设置开关开启）；
 * 2. hostname 命中 allowHosts（TideSpot 自有主机白名单，见 [DomainRegistry]）；
 * 3. 当前池（经 poolProvider 实时读取）对该主机返回非空 IP 列表。
 *
 * 池通过 poolProvider 实时读取（而非构造期快照），使后台探测刷新（[NetOptState]）
 * 无需重建 OkHttpClient 即在下一次连接生效——这是 P1 运行时热更优选池的关键。
 *
 * 任何异常（池读取失败、IP 非法等）也一律回落系统解析——宁可慢不可挂。
 *
 * P2：白名单内、开关开启时统计命中/回落次数到 [NetOptMetrics]（供 A/B 与量化门槛取证）。
 */
class CustomDns(
    private val enabled: Boolean,
    private val poolProvider: () -> DnsPool,
    private val fallback: Dns = Dns.SYSTEM,
    private val allowHosts: Set<String> = DomainRegistry.hosts,
) : Dns {

    /** 兼容旧用法（固定池；测试/一次性场景）：等价于 poolProvider = { pool }。 */
    constructor(
        enabled: Boolean,
        pool: DnsPool,
        fallback: Dns = Dns.SYSTEM,
        allowHosts: Set<String> = DomainRegistry.hosts,
    ) : this(enabled, { pool }, fallback, allowHosts)

    override fun lookup(hostname: String): List<InetAddress> {
        if (!enabled) return fallback.lookup(hostname)
        if (hostname !in allowHosts) return fallback.lookup(hostname)
        val pooled = try {
            poolProvider().addresses(hostname)
        } catch (_: Exception) {
            emptyList()
        }
        return if (pooled.isNotEmpty()) {
            NetOptMetrics.record(hit = true)
            pooled
        } else {
            NetOptMetrics.record(hit = false)
            fallback.lookup(hostname)
        }
    }
}
