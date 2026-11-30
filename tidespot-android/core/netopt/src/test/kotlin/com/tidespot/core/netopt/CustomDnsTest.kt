package com.tidespot.core.netopt

import okhttp3.Dns
import java.net.InetAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CustomDnsTest {

    @AfterTest
    fun resetMetrics() = NetOptMetrics.reset()

    private val systemSentinel: InetAddress = InetAddress.getByName("10.0.0.9")
    private val fakeFallback = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = listOf(systemSentinel)
    }

    private fun poolOf(vararg pairs: Pair<String, List<String>>): DnsPool =
        DnsPool.fromEntries(pairs.toMap())

    @Test
    fun enabledFalse_alwaysUsesFallback() {
        // 即使池里有该主机 IP，关闭时也必须恒走系统解析（零行为变化）
        val dns = CustomDns(
            enabled = false,
            pool = poolOf("api.open-meteo.com" to listOf("1.2.3.4")),
            fallback = fakeFallback,
        )
        assertEquals(listOf(systemSentinel), dns.lookup("api.open-meteo.com"))
    }

    @Test
    fun unknownHost_usesFallback() {
        val dns = CustomDns(
            enabled = true,
            pool = poolOf("api.open-meteo.com" to listOf("1.2.3.4")),
            fallback = fakeFallback,
            allowHosts = setOf("api.open-meteo.com"),
        )
        assertEquals(listOf(systemSentinel), dns.lookup("example.com"))
    }

    @Test
    fun knownHostWithPool_returnsPooledIp() {
        val dns = CustomDns(
            enabled = true,
            pool = poolOf("api.open-meteo.com" to listOf("1.2.3.4")),
            fallback = fakeFallback,
            allowHosts = setOf("api.open-meteo.com"),
        )
        val result = dns.lookup("api.open-meteo.com")
        assertEquals(1, result.size)
        assertEquals("1.2.3.4", result.single().hostAddress)
    }

    @Test
    fun knownHostEmptyPool_usesFallback() {
        val dns = CustomDns(
            enabled = true,
            pool = DnsPool.empty(),
            fallback = fakeFallback,
            allowHosts = setOf("api.open-meteo.com"),
        )
        assertEquals(listOf(systemSentinel), dns.lookup("api.open-meteo.com"))
    }

    @Test
    fun defaultAllowHosts_matchesDomainRegistry() {
        // 走默认 allowHosts（DomainRegistry.hosts）：白名单内主机若池有值则用池，否则回落
        val dns = CustomDns(
            enabled = true,
            pool = poolOf("api.open-meteo.com" to listOf("9.9.9.9")),
            fallback = fakeFallback,
        )
        assertEquals("9.9.9.9", dns.lookup("api.open-meteo.com").single().hostAddress)
        assertEquals(listOf(systemSentinel), dns.lookup("not-in-whitelist.example").let { it })
    }

    @Test
    fun recordsMetricsOnHitAndMiss() {
        NetOptMetrics.reset()
        val dns = CustomDns(
            enabled = true,
            pool = poolOf("api.open-meteo.com" to listOf("1.2.3.4")),
            fallback = fakeFallback,
            allowHosts = setOf("api.open-meteo.com"),
        )
        dns.lookup("api.open-meteo.com") // hit
        dns.lookup("api.open-meteo.com") // hit
        assertEquals(2L, NetOptMetrics.hitCount())
        assertEquals(0L, NetOptMetrics.missCount())

        // 白名单内但池为空 → miss
        val emptyPoolDns = CustomDns(
            enabled = true,
            pool = DnsPool.empty(),
            fallback = fakeFallback,
            allowHosts = setOf("api.open-meteo.com"),
        )
        emptyPoolDns.lookup("api.open-meteo.com")
        assertEquals(1L, NetOptMetrics.missCount())

        // 关闭态不计入 metrics（本就恒系统）
        val disabled = CustomDns(enabled = false, pool = DnsPool.empty(), fallback = fakeFallback)
        disabled.lookup("api.open-meteo.com")
        assertEquals(2L, NetOptMetrics.hitCount()) // 不变
        assertEquals(1L, NetOptMetrics.missCount()) // 不变
    }
}
