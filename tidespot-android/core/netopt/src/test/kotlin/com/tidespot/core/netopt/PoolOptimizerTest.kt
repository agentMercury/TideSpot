package com.tidespot.core.netopt

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PoolOptimizerTest {

    private class FakeResolver(private val byHost: Map<String, List<String>>) : DohResolver() {
        override suspend fun query(host: String): List<String> =
            byHost[host] ?: error("no DoH for " + host)
    }

    private class FakeProber(private val results: Map<String, ProbeResult>) : Prober() {
        override fun probeHttps(ip: String, probeUrl: String): ProbeResult =
            results[ip] ?: ProbeResult(-1, -1, -1, ok = false)

        override suspend fun probeAll(
            ips: List<String>,
            probeUrl: String,
            ioDispatcher: CoroutineDispatcher,
        ): List<Pair<String, ProbeResult>> = ips.map { it to probeHttps(it, probeUrl) }
    }

    @Test
    fun probesAndRanksKnownHost() = runTest {
        val resolver = FakeResolver(mapOf("api.open-meteo.com" to listOf("1.1.1.1", "2.2.2.2")))
        val prober = FakeProber(
            mapOf(
                "1.1.1.1" to ProbeResult(connectMs = 400, tlsMs = 200, ttfbMs = 600, ok = true),
                "2.2.2.2" to ProbeResult(connectMs = 30, tlsMs = 10, ttfbMs = 20, ok = true),
            ),
        )
        val opt = PoolOptimizer(resolver = resolver, prober = prober, topK = 2)
        val result = opt.optimize(hosts = setOf("api.open-meteo.com"))
        assertEquals(listOf("2.2.2.2", "1.1.1.1"), result.pool.addresses("api.open-meteo.com").map { it.hostAddress })
        assertTrue(result.scores["2.2.2.2"]!! > result.scores["1.1.1.1"]!!)
    }

    @Test
    fun noProbeTargetTakesDeclarationOrder() = runTest {
        val resolver = FakeResolver(
            mapOf("wmts.marine.copernicus.eu" to listOf("9.9.9.9", "8.8.8.8", "7.7.7.7")),
        )
        val opt = PoolOptimizer(resolver = resolver, prober = FakeProber(emptyMap()), topK = 2)
        val result = opt.optimize(hosts = setOf("wmts.marine.copernicus.eu"))
        assertEquals(listOf("9.9.9.9", "8.8.8.8"), result.pool.addresses("wmts.marine.copernicus.eu").map { it.hostAddress })
    }

    @Test
    fun dohFailureCarriesOverPreviousPool() = runTest {
        val prevPool = DnsPool.fromEntries(mapOf("photon.komoot.io" to listOf("5.5.5.5")))
        val resolver = FakeResolver(emptyMap()) // 所有 host 抛错
        val opt = PoolOptimizer(resolver = resolver, prober = FakeProber(emptyMap()), topK = 2)
        val result = opt.optimize(hosts = setOf("photon.komoot.io"), prevPool = prevPool)
        assertEquals(listOf("5.5.5.5"), result.pool.addresses("photon.komoot.io").map { it.hostAddress })
    }
}
