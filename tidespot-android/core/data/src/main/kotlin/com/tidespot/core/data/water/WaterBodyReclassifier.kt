package com.tidespot.core.data.water

import com.tidespot.core.data.local.SpotDao
import com.tidespot.core.domain.model.WaterBodyType

/**
 * 存量收藏点水体批量重判（CHG-93 v4 存量自愈）。
 *
 * 背景：水体判定口径随 [WaterBodyClassifier.JUDGE_VERSION] 升级时，仅改变 classifier 内部缓存键，
 * **不会**回写早已落库的 spot.waterBodyType 历史值——导致旧收藏点长期显示过时的「待判定」。
 * 本类在判定版本升级后首次启动时（由上层按版本号打标记、一次性触发）对存量点重跑探针并回写，
 * 使历史残值随判定口径升级自动更新，无需用户逐点手动「重新判定」。
 *
 * 口径：
 * - 已是水体（NEARSHORE/OCEAN）的点直接跳过，不做无谓网络探测；
 * - 其余点（INLAND_WATER/LAND/UNKNOWN）先探真实海况：true → NEARSHORE（主判据）；
 * - 否则交 [WaterBodyClassifier.classify]（force=true 跳过缓存）重判，取矢量/JRC 探针结果；
 * - 探针失败仅告警、保持原值（不误删、不落错误 LAND）。
 */
class WaterBodyReclassifier(
    private val spotDao: SpotDao,
    private val classifier: WaterBodyClassifier,
    /** 真实海况探测（§6.9 主判据）；生产传 repository.probeMarineHasValue。 */
    private val marineProbe: suspend (Double, Double) -> Boolean?,
    private val onWarn: (String) -> Unit = {},
) {

    /**
     * 重判所有存量收藏点并回写变了的水体类型。
     *
     * @return 实际发生变化的点位数（用于日志/触发列表刷新口径）。
     */
    suspend fun run(): Int {
        var updated = 0
        for (spot in spotDao.getAll()) {
            val current = runCatching { WaterBodyType.valueOf(spot.waterBodyType) }.getOrNull()
            // 已明确为水体（近岸/海面）→ 无需重判（无谓网络探测）。
            if (current == WaterBodyType.NEARSHORE || current == WaterBodyType.OCEAN) continue

            val marine = runCatching { marineProbe(spot.lat, spot.lon) }.getOrNull()
            val type: WaterBodyType = if (marine == true) {
                WaterBodyType.NEARSHORE
            } else {
                runCatching {
                    classifier.classify(
                        lat = spot.lat,
                        lon = spot.lon,
                        marineHasValue = marine,
                        elevation = spot.elevation,
                        force = true,
                    )
                }.getOrElse { e ->
                    onWarn("WaterBodyReclassifier: id=${spot.id} 重判失败: $e")
                    current ?: WaterBodyType.UNKNOWN
                }
            }
            if (type != current) {
                spotDao.updateWaterBody(spot.id, type.name, null, null)
                updated++
            }
        }
        return updated
    }
}
