package com.tidespot.core.netopt

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NetOptMetricsTest {

    @AfterTest
    fun tearDown() = NetOptMetrics.reset()

    @Test
    fun recordsHitsAndMisses() {
        NetOptMetrics.reset()
        NetOptMetrics.record(hit = true)
        NetOptMetrics.record(hit = true)
        NetOptMetrics.record(hit = false)
        assertEquals(2L, NetOptMetrics.hitCount())
        assertEquals(1L, NetOptMetrics.missCount())
        assertEquals(2.0 / 3.0, NetOptMetrics.hitRate()!!, 1e-9)
    }

    @Test
    fun emptyHasNullHitRate() {
        NetOptMetrics.reset()
        assertNull(NetOptMetrics.hitRate())
        assertNull(NetOptMetrics.snapshot().hitRate)
    }

    @Test
    fun snapshotReflectsCounts() {
        NetOptMetrics.reset()
        NetOptMetrics.record(hit = true)
        val snap = NetOptMetrics.snapshot()
        assertEquals(1L, snap.hits)
        assertEquals(0L, snap.misses)
        assertEquals(1.0, snap.hitRate!!, 1e-9)
    }
}
