package com.tidespot.core.data.water

import com.tidespot.core.domain.model.WaterBodyType

/**
 * 水体探针组合（CHG-93「矢量为主 + JRC 校验」）：
 *  - 先问 [primary]（OSM 矢量）：OCEAN / INLAND_WATER 直接采信；
 *  - [primary] 判 LAND 时问 [validator]（JRC）：若 JRC 有正向水体证据则补判 INLAND_WATER（OSM 漏画的小/季节性水体），
 *    否则维持 LAND；
 *  - [primary] 无结论（null）时同样用 [validator] 正向证据兜底，仍无则返回 null（上层 UNKNOWN）。
 *
 * 规则「只补不提」：任何探针都不得把已确认的水体推翻为陆地/海洋，避免静态快照与现势数据冲突。
 */
class WaterProbeChain(
    private val primary: WaterProbe,
    private val validator: WaterProbe? = null,
) : WaterProbe {

    override suspend fun probe(lat: Double, lon: Double): WaterBodyType? {
        val p = primary.probe(lat, lon)
        if (p != null && p != WaterBodyType.UNKNOWN) {
            if (p == WaterBodyType.LAND && validator != null &&
                validator.probe(lat, lon) == WaterBodyType.INLAND_WATER
            ) {
                return WaterBodyType.INLAND_WATER
            }
            return p
        }
        if (validator != null && validator.probe(lat, lon) == WaterBodyType.INLAND_WATER) {
            return WaterBodyType.INLAND_WATER
        }
        return p
    }
}
