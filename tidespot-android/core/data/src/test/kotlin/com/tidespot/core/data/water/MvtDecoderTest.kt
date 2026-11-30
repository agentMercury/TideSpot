package com.tidespot.core.data.water

import com.tidespot.core.data.remote.TideSpotUrls
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * MVT 解码（CHG-93）：用真实 OpenFreeMap z14 瓦片 fixture 验证 protobuf/几何解码 + 点落水判定。
 * - 西湖瓦片（水点落在 lake 多边形内）→ HIT class=lake；
 * - 天河瓦片（陆地，水体多边形不含点）→ 解码成功但 hitAt=null。
 */
class MvtDecoderTest {

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/water/$name")) { "missing fixture: $name" }
            .use { it.readBytes() }

    @Test
    fun `西湖水体瓦片_解码water图层_命中lake`() {
        val layer = MvtDecoder.decodeWaterLayer(fixture("vector_water_xihu_z14.pbf"))
        assertNotNull(layer, "西湖瓦片应解出 water 图层")
        assertEquals(4096, layer.extent, "OpenMapTiles 默认瓦片 extent=4096")

        // 经纬度 → 瓦片内 integer 网格坐标（与 OsmWaterProbe 同路径）。
        val tp = TideSpotUrls.waterTilePixel(30.245, 120.148, 14)
        assertEquals(13660, tp.x, "瓦片列号与下载 fixture 一致")
        assertEquals(6746, tp.y, "瓦片行号与下载 fixture 一致")
        val hit = MvtDecoder.hitAt(layer, tp.fracX * 4096, tp.fracY * 4096)
        assertNotNull(hit, "西湖水面点应落在 water 多边形内")
        assertEquals("lake", hit.klass, "西湖 class=lake")
    }

    @Test
    fun `天河陆地瓦片_解码成功_点不在水体`() {
        val layer = MvtDecoder.decodeWaterLayer(fixture("vector_land_tianhe_z14.pbf"))
        assertNotNull(layer, "天河瓦片仍含 water 图层（其余水体多边形）")
        val tp = TideSpotUrls.waterTilePixel(23.131, 113.322, 14)
        assertEquals(13349, tp.x)
        assertEquals(7109, tp.y)
        assertNull(
            MvtDecoder.hitAt(layer, tp.fracX * 4096, tp.fracY * 4096),
            "天河点不在任何水体多边形内 → hitAt=null（上层判 LAND）",
        )
    }

    @Test
    fun `空字节_返回null_不抛异常`() {
        assertNull(MvtDecoder.decodeWaterLayer(ByteArray(0)))
    }

    @Test
    fun `脏字节_返回null_不抛异常`() {
        val garbage = ByteArray(64) { (it * 37 + 11).toByte() }
        assertNull(MvtDecoder.decodeWaterLayer(garbage), "非法 protobuf 应吞掉并返回 null")
    }
}
