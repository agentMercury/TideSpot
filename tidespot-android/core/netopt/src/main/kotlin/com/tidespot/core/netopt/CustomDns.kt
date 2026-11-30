package com.tidespot.core.netopt

import okhttp3.Dns
import java.net.InetAddress

/**
 * 自定义 [okhttp3.Dns]：仅当满足全部条件时用优选池 IP，否则一律回落 [fallback]（默认系统解析）。
 *
 * 生效条件（缺一即可回落系统）：
 * 1. [enabled] 为 true（设置开关开启）；
 * 2. [hostname] 命中 [allowHosts]（TideSpot 自有主机白名单，见 [DomainRegistry]）；
 * 3. [pool] 对该主机返回非空 IP 列表。
 *
 * 任何异常（池读取失败、IP 非法等）也一律回落系统解析——**宁可慢不可挂**，
 * 这是 P0「开关关/异常时零行为变化、回归全绿」的核心保证。
 */
class CustomDns(
    private val enabled: Boolean,
    private val pool: DnsPool,
    private val fallback: Dns = Dns.SYSTEM,
    private val allowHosts: Set<String> = DomainRegistry.hosts,
) : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        if (!enabled) return fallback.lookup(hostname)
        if (hostname !in allowHosts) return fallback.lookup(hostname)
        val pooled = try {
            pool.addresses(hostname)
        } catch (_: Exception) {
            emptyList()
        }
        return if (pooled.isNotEmpty()) pooled else fallback.lookup(hostname)
    }
}
