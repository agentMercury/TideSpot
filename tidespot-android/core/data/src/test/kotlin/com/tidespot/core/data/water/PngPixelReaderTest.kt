package com.tidespot.core.data.water

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * PNG 像素读取（CHG-93）：用真实 JRC GSW occurrence z13 瓦片 fixture 验证 IHDR/IDAT/反滤波 + 蓝通道取值。
 * 西湖水面点 (8,94) 蓝通道 = 249（水体出现频率高），远高于阈值。
 */
class PngPixelReaderTest {

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/water/$name")) { "missing fixture: $name" }
            .use { it.readBytes() }

    @Test
    fun `西湖JRC瓦片_蓝通道水体出现频率高`() {
        val png = fixture("jrc_occurrence_xihu_z13.png")
        val blue = PngPixelReader.blueAt(png, 8, 94)
        assertNotNull(blue, "西湖点应读到像素")
        assertTrue(blue >= 200, "西湖水面蓝通道 >=200（实测 249），实际=$blue")
    }

    @Test
    fun `越界坐标_返回null`() {
        val png = fixture("jrc_occurrence_xihu_z13.png")
        assertNull(PngPixelReader.blueAt(png, 99999, 99999))
        assertNull(PngPixelReader.blueAt(png, -1, 0))
    }

    @Test
    fun `非PNG字节_返回null_不抛异常`() {
        assertNull(PngPixelReader.blueAt(ByteArray(32) { it.toByte() }, 0, 0))
    }
}
