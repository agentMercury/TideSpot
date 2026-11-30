package com.tidespot.core.data.water

import com.tidespot.core.data.local.CacheKeys
import com.tidespot.core.data.mock.FakeWaterBodyCacheDao
import com.tidespot.core.domain.model.WaterBodyType
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 水体类型判定（SRS §6.9 / CHG-93 v4）：decide 判定表全覆盖 + classify 缓存/降级路径。
 * v4：探针改为 [WaterProbe]（矢量为主 + JRC 校验），可细分 OCEAN/INLAND_WATER/LAND；
 * 海洋字段 true 优先判 NEARSHORE；探针 null/未注入 → UNKNOWN（不落 LAND）+ 24h 短 TTL。
 */
class WaterBodyClassifierTest {

    private class FakeProbe(var result: WaterBodyType?) : WaterProbe {
        var calls = 0
        override suspend fun probe(lat: Double, lon: Double): WaterBodyType? {
            calls++
            return result
        }
    }

    private fun TestScope.newClassifier(
        probe: WaterProbe?,
        vNow: Long,
        dao: FakeWaterBodyCacheDao,
        onWarn: (String) -> Unit = {},
    ): WaterBodyClassifier = WaterBodyClassifier(
        waterBodyCacheDao = dao,
        probe = probe,
        clock = { vNow },
        ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        onWarn = onWarn,
    )

    // ────────────────── decide 纯决策表 ──────────────────

    @Test
    fun `decide判定表_全覆盖`() {
        val D = WaterBodyClassifier.Companion::decide
        // 海洋有值 → 近岸（主判据，忽略探针）
        assertEquals(WaterBodyType.NEARSHORE, D(true, 285.0, null))
        assertEquals(WaterBodyType.NEARSHORE, D(true, null, WaterBodyType.INLAND_WATER), "海洋有值优先，忽略探针")
        assertEquals(WaterBodyType.NEARSHORE, D(true, null, WaterBodyType.LAND))
        // 探针明确结果 → 采信
        assertEquals(WaterBodyType.INLAND_WATER, D(false, 285.0, WaterBodyType.INLAND_WATER))
        assertEquals(WaterBodyType.LAND, D(false, 285.0, WaterBodyType.LAND))
        assertEquals(WaterBodyType.OCEAN, D(false, 285.0, WaterBodyType.OCEAN), "矢量 class=ocean → OCEAN")
        // 探针 null/未注入 → UNKNOWN（不落 LAND）
        assertEquals(WaterBodyType.UNKNOWN, D(false, 285.0, null))
        assertEquals(WaterBodyType.UNKNOWN, D(false, null, null))
        assertEquals(WaterBodyType.UNKNOWN, D(null, null, null), "marine 未知 + 探针无结论 → UNKNOWN")
        // marine 未知但探针有明确结果 → 仍可判
        assertEquals(WaterBodyType.INLAND_WATER, D(null, 99.0, WaterBodyType.INLAND_WATER))
        assertEquals(WaterBodyType.OCEAN, D(null, 0.0, WaterBodyType.OCEAN))
    }

    // ────────────────── classify 缓存与降级路径 ──────────────────

    @Test
    fun `classify_成功判定缓存30d内命中不重探_TTL过期重新探针`() = runTest {
        val probe = FakeProbe(result = WaterBodyType.INLAND_WATER)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)

        assertEquals(
            WaterBodyType.INLAND_WATER,
            classifier.classify(29.55, 118.95, marineHasValue = false, elevation = 285.0),
        )
        assertEquals(1, probe.calls)
        assertEquals(1, dao.upserts, "判定结果入库（30 d/点）")

        val cached = classifier.classify(29.55, 118.95, marineHasValue = false, elevation = 285.0)
        assertEquals(WaterBodyType.INLAND_WATER, cached)
        assertEquals(1, probe.calls, "缓存命中 → 不再探针")
        assertEquals(1, dao.upserts)
    }

    @Test
    fun `classify_探针无结论_UNKNOWN不返回LAND`() = runTest {
        val probe = FakeProbe(result = null)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)

        assertEquals(
            WaterBodyType.UNKNOWN,
            classifier.classify(29.55, 118.95, marineHasValue = false, elevation = 99.0),
            "探针无结论 → §6.9 第 4 级 UNKNOWN，不得误判 LAND",
        )
        assertEquals(1, probe.calls)
        assertEquals(
            "UNKNOWN",
            dao.rows["${CacheKeys.spotKey(29.55, 118.95)}#v${WaterBodyClassifier.JUDGE_VERSION}"]!!.waterBodyType,
            "UNKNOWN 判定同样入库（供短 TTL 判定；缓存键带判定版本号）",
        )
    }

    @Test
    fun `classify_探针判OCEAN_返回OCEAN`() = runTest {
        val probe = FakeProbe(result = WaterBodyType.OCEAN)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)
        assertEquals(
            WaterBodyType.OCEAN,
            classifier.classify(36.06, 120.38, marineHasValue = false, elevation = 0.0),
            "海洋字段全 null 但矢量判 ocean → OCEAN",
        )
        assertEquals(1, probe.calls)
    }

    @Test
    fun `classify_探针判LAND_返回LAND`() = runTest {
        val probe = FakeProbe(result = WaterBodyType.LAND)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)
        assertEquals(
            WaterBodyType.LAND,
            classifier.classify(30.0, 120.0, marineHasValue = false, elevation = 2.0),
        )
        assertEquals(1, probe.calls)
    }

    @Test
    fun `classify_UNKNOWN短TTL_24h过期重判_成功判定仍30d`() = runTest {
        var vNow = 0L
        val probe = FakeProbe(result = null)
        val dao = FakeWaterBodyCacheDao()
        val classifier = WaterBodyClassifier(
            dao, probe,
            clock = { vNow },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        assertEquals(WaterBodyType.UNKNOWN, classifier.classify(29.55, 118.95, false, 285.0))
        assertEquals(1, probe.calls)

        vNow += WaterBodyClassifier.UNCERTAIN_TTL_MILLIS - 1
        classifier.classify(29.55, 118.95, false, 285.0)
        assertEquals(1, probe.calls, "UNKNOWN 缓存 24h 内 → 不重判")
        vNow += 2
        classifier.classify(29.55, 118.95, false, 285.0)
        assertEquals(2, probe.calls, "UNKNOWN 短 TTL 24h 过期 → 重新探针")

        probe.result = WaterBodyType.INLAND_WATER
        vNow += WaterBodyClassifier.UNCERTAIN_TTL_MILLIS + 10_000
        assertEquals(WaterBodyType.INLAND_WATER, classifier.classify(29.55, 118.95, false, 285.0))
        assertEquals(3, probe.calls, "UNKNOWN 过期 → 重判成功（probe=INLAND_WATER）")
        vNow += WaterBodyClassifier.TTL_MILLIS - 20_000
        classifier.classify(29.55, 118.95, false, 285.0)
        assertEquals(3, probe.calls, "成功判定 30d 内不重判")
    }

    @Test
    fun `classify_探针未注入_UNKNOWN并告警`() = runTest {
        val dao = FakeWaterBodyCacheDao()
        val warnings = mutableListOf<String>()
        val classifier = newClassifier(null, vNow = 0L, dao = dao, onWarn = { warnings += it })

        assertEquals(
            WaterBodyType.UNKNOWN,
            classifier.classify(29.55, 118.95, marineHasValue = null, elevation = null),
            "probe 未注入（null）→ UNKNOWN",
        )
        assertEquals(1, warnings.size, "探针未注入 → onWarn 告警回调")
        assertTrue(warnings[0].contains("probe"), "告警内容含 probe 标识")
    }

    @Test
    fun `classify_marine未知也查探针_可判内陆`() = runTest {
        // v4：marine 状态未知（null）时仍查探针（矢量有独立判别力，不同于旧 SST 图层）。
        val probe = FakeProbe(result = WaterBodyType.INLAND_WATER)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)

        assertEquals(
            WaterBodyType.INLAND_WATER,
            classifier.classify(29.6, 119.0, marineHasValue = null, elevation = 99.0),
        )
        assertEquals(1, probe.calls, "marine 未知 → 仍查探针")
    }

    @Test
    fun `classify_marine有值不触探针`() = runTest {
        val probe = FakeProbe(result = WaterBodyType.INLAND_WATER)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)

        assertEquals(
            WaterBodyType.NEARSHORE,
            classifier.classify(36.06, 120.38, marineHasValue = true, elevation = 285.0),
        )
        assertEquals(0, probe.calls, "海洋有值即主判据，不查探针")
    }

    @Test
    fun `classify_force重判跳过缓存并覆盖写`() = runTest {
        val probe = FakeProbe(result = null)
        val dao = FakeWaterBodyCacheDao()
        val classifier = newClassifier(probe, vNow = 0L, dao = dao)

        assertEquals(WaterBodyType.UNKNOWN, classifier.classify(29.55, 118.95, false, 99.0))
        assertEquals(1, probe.calls)
        assertEquals(
            WaterBodyType.UNKNOWN,
            classifier.classify(29.55, 118.95, false, 99.0),
            "默认仍命中 24h 短 TTL 缓存",
        )
        assertEquals(1, probe.calls)

        probe.result = WaterBodyType.INLAND_WATER
        assertEquals(
            WaterBodyType.INLAND_WATER,
            classifier.classify(29.55, 118.95, false, 99.0, force = true),
            "force=true 跳过缓存，按当前探针结果重算",
        )
        assertEquals(2, probe.calls)
        assertEquals(
            "INLAND_WATER",
            dao.rows["${CacheKeys.spotKey(29.55, 118.95)}#v${WaterBodyClassifier.JUDGE_VERSION}"]!!.waterBodyType,
            "重判结果覆盖同一缓存键（不产生第二行）",
        )
    }
}
