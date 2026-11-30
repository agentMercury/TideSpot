package com.tidespot.core.data.water

import com.tidespot.core.domain.model.WaterBodyType

/**
 * 水体探针（CHG-93，矢量为主 + JRC 校验）：返回 **明确的** [WaterBodyType]，
 *  - [WaterBodyType.OCEAN]          = 海洋（矢量 water.class=ocean）；
 *  - [WaterBodyType.INLAND_WATER]   = 内陆水体（湖/河/塘/水库…）；
 *  - [WaterBodyType.LAND]           = 确认非水体；
 *  - `null`                         = 查询失败 / 无结论（上层降级 UNKNOWN「待判定」）。
 *
 * 实现方约定：**任何失败/超时/解析异常返回 null，绝不抛异常**（探针故障不得阻塞选点）。
 * 取代旧的 [InlandWaterProbe]（仅布尔，无法区分海洋/内陆，且 OSTIA SST 图层不具备湖陆判别力）。
 */
interface WaterProbe {
    suspend fun probe(lat: Double, lon: Double): WaterBodyType?
}
