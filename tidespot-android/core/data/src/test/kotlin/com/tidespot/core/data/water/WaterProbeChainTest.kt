package com.tidespot.core.data.water

import com.tidespot.core.domain.model.WaterBodyType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 探针组合（CHG-93「矢量为主 + JRC 校验」，只补不提）：
 * primary 明确结果优先；primary 判陆地/无结论时用 validator 的正向水体证据兜底；
 * validator 永不得把已确认水体推翻为陆地/海洋。
 */
class WaterProbeChainTest {

    private class FakeProbe(private val result: WaterBodyType?) : WaterProbe {
        var calls = 0
        override suspend fun probe(lat: Double, lon: Double): WaterBodyType? {
            calls++
            return result
        }
    }

    private fun chain(p: WaterBodyType?, v: WaterBodyType?) = WaterProbeChain(
        primary = FakeProbe(p),
        validator = FakeProbe(v),
    )

    @Test
    fun `primary判海洋_采信且不查validator`() = runTest {
        val primary = FakeProbe(WaterBodyType.OCEAN)
        val validator = FakeProbe(WaterBodyType.INLAND_WATER)
        assertEquals(WaterBodyType.OCEAN, WaterProbeChain(primary, validator).probe(0.0, 0.0))
        assertEquals(0, validator.calls, "primary 明确结果不触发 validator")
    }

    @Test
    fun `primary判内陆_采信`() = runTest {
        assertEquals(WaterBodyType.INLAND_WATER, chain(WaterBodyType.INLAND_WATER, null).probe(0.0, 0.0))
    }

    @Test
    fun `primary判陆地但validator有水体证据_补判内陆`() = runTest {
        assertEquals(WaterBodyType.INLAND_WATER, chain(WaterBodyType.LAND, WaterBodyType.INLAND_WATER).probe(0.0, 0.0))
    }

    @Test
    fun `primary判陆地且validator无证据_维持陆地`() = runTest {
        assertEquals(WaterBodyType.LAND, chain(WaterBodyType.LAND, null).probe(0.0, 0.0))
    }

    @Test
    fun `primary无结论但validator有水体证据_补判内陆`() = runTest {
        assertEquals(WaterBodyType.INLAND_WATER, chain(null, WaterBodyType.INLAND_WATER).probe(0.0, 0.0))
    }

    @Test
    fun `primary无结论且validator无证据_返回null`() = runTest {
        assertNull(chain(null, null).probe(0.0, 0.0))
    }

    @Test
    fun `validator不得把海洋推翻`() = runTest {
        assertEquals(WaterBodyType.OCEAN, chain(WaterBodyType.OCEAN, WaterBodyType.LAND).probe(0.0, 0.0))
    }

    @Test
    fun `primary为UNKNOWN时走validator兜底`() = runTest {
        assertEquals(WaterBodyType.INLAND_WATER, chain(WaterBodyType.UNKNOWN, WaterBodyType.INLAND_WATER).probe(0.0, 0.0))
    }
}
