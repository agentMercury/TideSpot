package com.tidespot.core.netopt

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NetOptStateTest {

    @AfterTest
    fun tearDown() = NetOptState.reset()

    @Test
    fun primeSetsPoolWithoutTimestamp() {
        NetOptState.reset()
        NetOptState.prime(DnsPool.fromEntries(mapOf("h" to listOf("1.2.3.4"))))
        assertEquals(1, NetOptState.pool.hostCount())
        assertEquals(0L, NetOptState.lastRunEpochMs)
    }

    @Test
    fun updateSetsPoolAndTimestamp() {
        NetOptState.reset()
        NetOptState.update(DnsPool.fromEntries(mapOf("h" to listOf("2.2.2.2"))), epochMs = 123L)
        assertEquals(1, NetOptState.pool.hostCount())
        assertEquals(123L, NetOptState.lastRunEpochMs)
    }
}
