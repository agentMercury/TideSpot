package com.tidespot.core.netopt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScorerTest {

    @Test
    fun failedProbeScoresZero() {
        val r = ProbeResult(connectMs = -1, tlsMs = -1, ttfbMs = -1, ok = false)
        assertEquals(0.0, Scorer.scoreOnce(r))
    }

    @Test
    fun fasterProbeScoresHigher() {
        val fast = ProbeResult(connectMs = 50, tlsMs = 20, ttfbMs = 80, ok = true)
        val slow = ProbeResult(connectMs = 500, tlsMs = 300, ttfbMs = 900, ok = true)
        assertTrue(Scorer.scoreOnce(fast) > Scorer.scoreOnce(slow))
        assertTrue(Scorer.scoreOnce(fast) <= 1.0)
        assertTrue(Scorer.scoreOnce(fast) > 0.0)
    }

    @Test
    fun ewmaSmoothsTowardNew() {
        val smoothed = Scorer.ewma(old = 0.9, new = 0.1, alpha = 0.5)
        assertEquals(0.5, smoothed, 1e-9)
        assertEquals(0.3, Scorer.ewma(old = null, new = 0.3), 1e-9)
    }

    @Test
    fun rankOrdersByScoreAndTakesTopK() {
        val results = mapOf(
            "1.1.1.1" to (ProbeResult(connectMs = 300, tlsMs = 100, ttfbMs = 400, ok = true) to null),
            "2.2.2.2" to (ProbeResult(connectMs = 30, tlsMs = 10, ttfbMs = 20, ok = true) to null),
            "3.3.3.3" to (ProbeResult(connectMs = -1, tlsMs = -1, ttfbMs = -1, ok = false) to null),
        )
        val (top, scores) = Scorer.rank(results, topK = 2)
        assertEquals(listOf("2.2.2.2", "1.1.1.1"), top)
        assertTrue(scores["3.3.3.3"] == 0.0)
    }
}
