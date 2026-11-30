package com.tidespot.core.data.water

import com.tidespot.core.data.local.CacheKeys
import com.tidespot.core.data.local.WaterBodyCacheDao
import com.tidespot.core.data.local.WaterBodyCacheEntity
import com.tidespot.core.domain.model.WaterBodyType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * 水体类型判定（SRS §6.9）。
 *
 * 红线（§5.8 坑 2）：判定**只看海洋字段是否非 null 与探针结果**，
 * 禁止用逆地理行政区结果反推水体类型（RG-A 在珠江口水面返回「深圳市/南山区」）。
 *
 * 探针演进（CHG-93，2026-11-30）：第 3 级探针由旧的 OSTIA（全球 SST，不具备湖陆判别力）
 * 改为 [WaterProbe]（矢量为主 + JRC 校验，可细分 OCEAN / INLAND_WATER / LAND / null）。
 * 判定树（v4）：
 * - 海洋字段非 null（marineHasValue=true）→ NEARSHORE（主判据，不触探针）；
 * - 否则（false / null）交由探针（若注入）：
 *   - [WaterBodyType.OCEAN]        → OCEAN（矢量 water.class=ocean，真实海面但海况字段缺失时兜底）；
 *   - [WaterBodyType.INLAND_WATER] → INLAND_WATER；
 *   - [WaterBodyType.LAND]         → LAND；
 *   - null（探针失败/无结论/未注入）→ UNKNOWN（§6.9 第 4 级「未知」，不落 LAND）。
 *
 * 缓存免迁移：读取时按 `waterBodyType == UNKNOWN` 判 24 h，其余 30 d（零 schema 变更）。
 */
class WaterBodyClassifier(
    private val waterBodyCacheDao: WaterBodyCacheDao,
    probe: WaterProbe? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** 探针未注入等异常状态的告警回调（默认空实现，M6 接日志系统）。 */
    private val onWarn: (String) -> Unit = {},
) {

    /** 运行期可切换探针（构造签名不变；@Volatile 保证跨线程可见）。 */
    @Volatile
    private var probeRef: WaterProbe? = probe

    /** 运行期切换探针（设置页保存/清除凭据后即时生效）；`null` = 探针禁用 → 判定走 UNKNOWN 降级。 */
    fun setProbe(probe: WaterProbe?) {
        probeRef = probe
    }

    /**
     * 判定（成功结果缓存 30 d/点、UNKNOWN 缓存 24 h/点，仅显式选点时查询，§12）。
     *
     * @param marineHasValue 海洋字段是否非 null（§6.9 主判据）：
     *   - `true` = 有值 → 近岸水域（不触探针）；
     *   - `false` / `null` = 无海况 / 未知 → 走探针细分湖/陆/海。
     * @param elevation Open-Meteo 海拔 m（§6.9 辅助判据，透出保留，不参与决策）。
     * @param force UI「重新判定」传 true：跳过缓存读并覆盖写。
     */
    suspend fun classify(
        lat: Double,
        lon: Double,
        marineHasValue: Boolean?,
        elevation: Double?,
        force: Boolean = false,
    ): WaterBodyType {
        val key = "${CacheKeys.spotKey(lat, lon)}#v$JUDGE_VERSION"
        if (!force) {
            waterBodyCacheDao.getByKey(key)?.let { e ->
                if (clock() - e.judgedAtEpochMs <= ttlMillisFor(e.waterBodyType)) {
                    return WaterBodyType.valueOf(e.waterBodyType)
                }
            }
        }
        // 探针读单次快照（运行期切换与判定并发安全）。
        val currentProbe = probeRef
        val probeResult: WaterBodyType? = when {
            marineHasValue == true -> null // 海洋有值即主判据，不触探针
            currentProbe == null -> {
                onWarn("WaterBodyClassifier: probe not injected, lat=$lat lon=$lon -> UNKNOWN")
                null
            }
            else -> currentProbe.probe(lat, lon)
        }
        val type = decide(marineHasValue = marineHasValue, elevation = elevation, probeResult = probeResult)
        waterBodyCacheDao.upsert(WaterBodyCacheEntity(spotKey = key, waterBodyType = type.name, judgedAtEpochMs = clock()))
        return type
    }

    companion object {
        /**
         * 判定**版本号**——参与缓存键（`spotKey#vN`）。
         *
         * v1：OSTIA 全球 SST 当湖泊掩膜 → 海域被误判 INLAND_WATER（30 d）。
         * v2：主判据改为真实 marineHasValue。
         * v3（CHG-92）：修正 OSTIA 恒 true 解析 bug；无掩膜值改判 null。
         * v4（CHG-93，2026-11-30）：探针换为矢量(OSM water)为主 + JRC 校验，支持 OCEAN 判定；
         *   旧 OSTIA 判定（falsely INLAND/LAND）全部自然失效，无需清库/迁移。
         */
        const val JUDGE_VERSION = 4

        /** §6.9：成功判定结果缓存 30 d/点。 */
        const val TTL_MILLIS = 30L * 24 * 3600 * 1000

        /** CHG-09②：UNKNOWN（探针失败/未注入）判定结果短 TTL 24 h，避免坏判定钉死 30 d。 */
        const val UNCERTAIN_TTL_MILLIS = 24L * 3600 * 1000

        /** 免迁移方案：按缓存行类型名判定 TTL——UNKNOWN = 24 h，其余 = 30 d。 */
        fun ttlMillisFor(waterBodyType: String): Long =
            if (waterBodyType == WaterBodyType.UNKNOWN.name) UNCERTAIN_TTL_MILLIS else TTL_MILLIS

        /**
         * 纯决策函数（§6.9 判定树 v4，抽出便于单测）：
         * - 海洋字段 true → NEARSHORE（主判据，忽略探针）；
         * - 否则采信探针的明确结果（OCEAN / INLAND_WATER / LAND）；
         * - 探针 null/未注入 → UNKNOWN（不落 LAND）。
         *
         * @param elevation 仅透出保留（不参与决策）。
         */
        fun decide(marineHasValue: Boolean?, elevation: Double?, probeResult: WaterBodyType?): WaterBodyType = when {
            marineHasValue == true -> WaterBodyType.NEARSHORE
            probeResult == WaterBodyType.OCEAN -> WaterBodyType.OCEAN
            probeResult == WaterBodyType.INLAND_WATER -> WaterBodyType.INLAND_WATER
            probeResult == WaterBodyType.LAND -> WaterBodyType.LAND
            else -> WaterBodyType.UNKNOWN
        }
    }
}
