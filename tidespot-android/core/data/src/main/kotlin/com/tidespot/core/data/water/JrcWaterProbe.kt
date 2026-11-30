package com.tidespot.core.data.water

import com.tidespot.core.data.remote.TideSpotUrls
import com.tidespot.core.data.remote.getRequest
import com.tidespot.core.data.remote.httpExecuteBytes
import com.tidespot.core.data.remote.tideSpotHttpClient
import com.tidespot.core.domain.model.WaterBodyType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.Dns

/**
 * 校验/兜底探针：JRC Global Surface Water 2021 出现频率层（CHG-93）。
 *
 * 取 z13（JRC 原生最大 zoom，z14+ 404）`occurrence` 瓦片，读单像素蓝通道=水体出现频率（0..100）。
 * **只提供正向「有水」证据**：蓝通道 ≥ [occurrenceThreshold] → [WaterBodyType.INLAND_WATER]；
 * 否则 / 请求失败 / 解析失败 → `null`（无结论）。
 *
 * 之所以只补不提：JRC 是 1984–2021 静态卫星快照，新建水库/海岸填海会与现势 OSM 冲突，
 * 故不允许它把 OSM 的「有水」推翻为陆地；仅当 OSM 判陆地/无结论但 JRC 高出现频率时补判为内陆水体。
 * JRC 无法区分海洋/内陆，且 0 值=无数据或陆地并不可靠，故不做陆地/海洋判定。
 */
class JrcWaterProbe(
    private val tilesBase: String = TideSpotUrls.JRC_GSW_TILES_BASE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val zoom: Int = TideSpotUrls.JRC_MAX_ZOOM,
    private val occurrenceThreshold: Int = DEFAULT_OCCURRENCE_THRESHOLD,
    dns: Dns = Dns.SYSTEM,
) : WaterProbe {

    private val http = tideSpotHttpClient(callTimeoutSec = 10, dns = dns)

    override suspend fun probe(lat: Double, lon: Double): WaterBodyType? = try {
        val tp = TideSpotUrls.waterTilePixel(lat, lon, zoom)
        val url = TideSpotUrls.jrcSurfaceWaterTile(tilesBase, LAYER_OCCURRENCE, tp.zoom, tp.x, tp.y)
        val (code, bytes) = httpExecuteBytes(http, getRequest(url), ioDispatcher)
        if (code != 200) {
            null
        } else {
            val px = (tp.fracX * TideSpotUrls.WEB_MERCATOR_TILE_SIZE).toInt()
            val py = (tp.fracY * TideSpotUrls.WEB_MERCATOR_TILE_SIZE).toInt()
            val occurrence = PngPixelReader.blueAt(bytes, px, py)
            if (occurrence != null && occurrence >= occurrenceThreshold) WaterBodyType.INLAND_WATER else null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        /** JRC 图层名（出现频率，蓝通道 0..100）。 */
        const val LAYER_OCCURRENCE = "occurrence"

        /** 出现频率阈值：≥ 视为稳定水体（0..100）。50 兼顾季节性小水域与误判。 */
        const val DEFAULT_OCCURRENCE_THRESHOLD = 50
    }
}
