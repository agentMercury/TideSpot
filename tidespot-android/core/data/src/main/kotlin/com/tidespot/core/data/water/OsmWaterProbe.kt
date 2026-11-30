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
 * 主水体探针：OpenFreeMap 矢量瓦片（OpenMapTiles schema）的 `water` 图层（CHG-93）。
 *
 * 取 z14（矢量瓦片原生最大 zoom，z15+ 为空 overzoom）瓦片，解析其中的水体多边形，
 * 用奇偶规则判断坐标点是否落在水体内、并读取 `class`：`ocean` → [WaterBodyType.OCEAN]，
 * 其余（lake/river/pond/swimming_pool…）→ [WaterBodyType.INLAND_WATER]；点在所有水体多边形外
 * → [WaterBodyType.LAND]；瓦片请求/解析失败 → `null`（无结论）。
 *
 * 与现役底图同源（均为 OpenFreeMap / OSM），用户所见蓝面即所判水体，可解释性强；
 * 域名 tiles.openfreemap.org 国内可达、已在 netopt 白名单。
 */
class OsmWaterProbe(
    private val planetBase: String = TideSpotUrls.OPENFREEMAP_PLANET_URL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val zoom: Int = TideSpotUrls.WATER_VECTOR_MAX_ZOOM,
    dns: Dns = Dns.SYSTEM,
) : WaterProbe {

    private val http = tideSpotHttpClient(callTimeoutSec = 10, dns = dns)

    override suspend fun probe(lat: Double, lon: Double): WaterBodyType? = try {
        val tp = TideSpotUrls.waterTilePixel(lat, lon, zoom)
        val url = TideSpotUrls.openFreeMapPlanetTile(planetBase, tp.zoom, tp.x, tp.y)
        val (code, bytes) = httpExecuteBytes(http, getRequest(url), ioDispatcher)
        if (code != 200) null else classifyPoint(MvtDecoder.decodeWaterLayer(bytes), tp.fracX, tp.fracY)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun classifyPoint(
        layer: MvtDecoder.WaterLayer?,
        fracX: Double,
        fracY: Double,
    ): WaterBodyType? {
        if (layer == null) return null                       // 解析失败 -> 无结论
        // MVT 几何坐标为瓦片本地 integer 网格（extent，通常 4096），按归一化位置换算。
        val px = fracX * layer.extent
        val py = fracY * layer.extent
        val hit = MvtDecoder.hitAt(layer, px, py)
            ?: return WaterBodyType.LAND                     // 有水体图层但点不在水体内 -> 陆地
        val klass = hit.klass?.lowercase()
        return if (klass == "ocean") WaterBodyType.OCEAN else WaterBodyType.INLAND_WATER
    }
}
