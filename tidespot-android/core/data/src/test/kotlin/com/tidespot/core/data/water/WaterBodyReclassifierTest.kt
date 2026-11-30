package com.tidespot.core.data.water

import com.tidespot.core.data.local.SpotEntity
import com.tidespot.core.data.mock.FakeSpotDao
import com.tidespot.core.data.mock.FakeWaterBodyCacheDao
import com.tidespot.core.domain.model.WaterBodyType
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 存量收藏点水体批量重判（CHG-93 v4 存量自愈）：
 * - 已是水体（NEARSHORE/OCEAN）直接跳过、不探针；
 * - 其余点 marine=true → NEARSHORE；否则 classifier(force=true) 重判；
 * - 探针异常 → 保持原值、不崩溃；
 * - 仅回写发生变化的点位。
 */
class WaterBodyReclassifierTest {

    private class FakeProbe(var result: WaterBodyType?) : WaterProbe {
        var calls = 0
        override suspend fun probe(lat: Double, lon: Double): WaterBodyType? {
            calls++
            return result
        }
    }

    private fun newClassifier(probe: WaterProbe): WaterBodyClassifier = WaterBodyClassifier(
        waterBodyCacheDao = FakeWaterBodyCacheDao(),
        probe = probe,
        clock = { 0L },
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    private fun spot(
        id: Long,
        lat: Double,
        lon: Double,
        type: WaterBodyType,
        elevation: Double? = null,
    ): SpotEntity = SpotEntity(
        id = id, lat = lat, lon = lon, name = "s$id",
        elevation = elevation, waterBodyType = type.name,
    )

    @Test
    fun `跳过已是水体的点_不探针不回写`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 22.27, 114.20, WaterBodyType.NEARSHORE))
        dao.insert(spot(2, 23.10, 113.40, WaterBodyType.OCEAN))
        val probe = FakeProbe(WaterBodyType.LAND)
        var marineCalls = 0
        val r = WaterBodyReclassifier(dao, newClassifier(probe), marineProbe = { _, _ -> marineCalls++; false })

        assertEquals(0, r.run(), "全是水体点 → 无变化")
        assertEquals(0, probe.calls, "水体点不触探针")
        assertEquals(0, marineCalls, "水体点不探海况")
        assertEquals(WaterBodyType.NEARSHORE.name, dao.rows[1L]!!.waterBodyType)
        assertEquals(WaterBodyType.OCEAN.name, dao.rows[2L]!!.waterBodyType)
    }

    @Test
    fun `marine有值_存量UNKNOWN回写NEARSHORE`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 23.13, 113.32, WaterBodyType.UNKNOWN))
        val probe = FakeProbe(WaterBodyType.LAND) // 即使探针判陆地，marine=true 主判据优先
        val r = WaterBodyReclassifier(dao, newClassifier(probe), marineProbe = { _, _ -> true })

        assertEquals(1, r.run())
        assertEquals(WaterBodyType.NEARSHORE.name, dao.rows[1L]!!.waterBodyType)
        assertEquals(0, probe.calls, "marine=true 主判据 → 不触探针")
    }

    @Test
    fun `marine无值_存量UNKNOWN按探针重判为陆地`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 23.13, 113.32, WaterBodyType.UNKNOWN))
        val probe = FakeProbe(WaterBodyType.LAND)
        val r = WaterBodyReclassifier(dao, newClassifier(probe), marineProbe = { _, _ -> false })

        assertEquals(1, r.run())
        assertEquals(WaterBodyType.LAND.name, dao.rows[1L]!!.waterBodyType)
        assertEquals(1, probe.calls)
    }

    @Test
    fun `重判结果与旧值相同_不计数不回写`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 23.13, 113.32, WaterBodyType.LAND))
        val probe = FakeProbe(WaterBodyType.LAND)
        val r = WaterBodyReclassifier(dao, newClassifier(probe), marineProbe = { _, _ -> false })

        assertEquals(0, r.run(), "结果一致 → 无变化")
        assertEquals(WaterBodyType.LAND.name, dao.rows[1L]!!.waterBodyType)
    }

    @Test
    fun `marine探针异常_保持原值不崩溃`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 23.13, 113.32, WaterBodyType.UNKNOWN))
        val probe = FakeProbe(WaterBodyType.INLAND_WATER)
        val warnings = mutableListOf<String>()
        val r = WaterBodyReclassifier(
            dao, newClassifier(probe),
            marineProbe = { _, _ -> throw RuntimeException("boom") },
            onWarn = { warnings += it },
        )
        // marineProbe 抛错 → getOrNull() = null → 走 classifier 探针（INLAND_WATER），正常回写
        assertEquals(1, r.run())
        assertEquals(WaterBodyType.INLAND_WATER.name, dao.rows[1L]!!.waterBodyType)
    }

    @Test
    fun `探针也异常_保持旧值`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 23.13, 113.32, WaterBodyType.UNKNOWN))
        val throwingProbe = object : WaterProbe {
            override suspend fun probe(lat: Double, lon: Double): WaterBodyType? = throw RuntimeException("probe boom")
        }
        val warnings = mutableListOf<String>()
        val r = WaterBodyReclassifier(
            dao, newClassifier(throwingProbe),
            marineProbe = { _, _ -> false },
            onWarn = { warnings += it },
        )
        assertEquals(0, r.run(), "探针与分类全失败 → 保持原值、无变化")
        assertEquals(WaterBodyType.UNKNOWN.name, dao.rows[1L]!!.waterBodyType)
        assertEquals(1, warnings.size, "失败应告警")
    }

    @Test
    fun `多点混合_仅回写变化的点`() = runTest {
        val dao = FakeSpotDao()
        dao.insert(spot(1, 23.13, 113.32, WaterBodyType.UNKNOWN))   // → LAND（变化）
        dao.insert(spot(2, 22.27, 114.20, WaterBodyType.NEARSHORE)) // 跳过
        dao.insert(spot(3, 29.00, 116.60, WaterBodyType.LAND))      // → LAND（不变）
        dao.insert(spot(4, 30.00, 120.00, WaterBodyType.UNKNOWN))   // marine=true → NEARSHORE（变化）
        val probe = FakeProbe(WaterBodyType.LAND)
        val r = WaterBodyReclassifier(dao, newClassifier(probe), marineProbe = { lat, _ ->
            lat == 30.00 // 只有点 4 有海况
        })

        assertEquals(2, r.run(), "点 1、4 变化")
        assertEquals(WaterBodyType.LAND.name, dao.rows[1L]!!.waterBodyType)
        assertEquals(WaterBodyType.NEARSHORE.name, dao.rows[2L]!!.waterBodyType)
        assertEquals(WaterBodyType.LAND.name, dao.rows[3L]!!.waterBodyType)
        assertEquals(WaterBodyType.NEARSHORE.name, dao.rows[4L]!!.waterBodyType)
    }
}
