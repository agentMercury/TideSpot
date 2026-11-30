package com.tidespot.core.netopt

import okhttp3.Dns
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class CustomDnsLivePoolTest {

    private val sentinel: InetAddress = InetAddress.getByName("10.0.0.9")
    private val fallback = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = listOf(sentinel)
    }

    @Test
    fun hotSwapsPoolWithoutRebuild() {
        var live: DnsPool = DnsPool.fromEntries(mapOf("api.open-meteo.com" to listOf("1.1.1.1")))
        val dns = CustomDns(enabled = true, poolProvider = { live }, fallback = fallback)
        assertEquals("1.1.1.1", dns.lookup("api.open-meteo.com").single().hostAddress)

        // 模拟后台刷新替换池
        live = DnsPool.fromEntries(mapOf("api.open-meteo.com" to listOf("2.2.2.2", "3.3.3.3")))
        assertEquals(
            listOf("2.2.2.2", "3.3.3.3"),
            dns.lookup("api.open-meteo.com").map { it.hostAddress },
        )
    }

    @Test
    fun emptyLivePoolFallsBack() {
        val dns = CustomDns(enabled = true, poolProvider = { DnsPool.empty() }, fallback = fallback)
        assertEquals(listOf(sentinel), dns.lookup("api.open-meteo.com"))
    }
}
