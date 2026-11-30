package com.tidespot.core.netopt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DnsPoolTest {

    @Test
    fun emptyPool_hasNoAddresses() {
        val pool = DnsPool.empty()
        assertTrue(pool.isEmpty())
        assertTrue(pool.addresses("api.open-meteo.com").isEmpty())
    }

    @Test
    fun fromJson_parsesEntries() {
        val json = """{"api.open-meteo.com":["1.2.3.4","5.6.7.8"]}"""
        val pool = DnsPool.fromJson(json)
        assertEquals(2, pool.addresses("api.open-meteo.com").size)
    }

    @Test
    fun fromJson_malformed_returnsEmpty() {
        assertTrue(DnsPool.fromJson("not-json").isEmpty())
    }

    @Test
    fun fromEntries_dropsInvalidIps() {
        val pool = DnsPool.fromEntries(mapOf("h" to listOf("###not-an-ip###")))
        assertTrue(pool.isEmpty())
    }
}
