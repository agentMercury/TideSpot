package com.tidespot.core.netopt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DnsPoolJsonTest {

    @Test
    fun toJsonRoundTrips() {
        val pool = DnsPool.fromEntries(
            linkedMapOf(
                "api.open-meteo.com" to listOf("1.2.3.4", "5.6.7.8"),
                "photon.komoot.io" to listOf("9.9.9.9"),
            ),
        )
        val round = DnsPool.fromJson(pool.toJson())
        assertEquals(listOf("1.2.3.4", "5.6.7.8"), round.addresses("api.open-meteo.com").map { it.hostAddress })
        assertEquals(listOf("9.9.9.9"), round.addresses("photon.komoot.io").map { it.hostAddress })
        assertEquals(2, round.hostCount())
    }

    @Test
    fun entriesPreserveOrder() {
        val pool = DnsPool.fromEntries(linkedMapOf("h" to listOf("3.3.3.3", "1.1.1.1")))
        assertEquals(listOf("3.3.3.3", "1.1.1.1"), pool.entries()["h"])
    }

    @Test
    fun emptyToJsonParsesBackEmpty() {
        assertTrue(DnsPool.fromJson(DnsPool.empty().toJson()).isEmpty())
    }
}
