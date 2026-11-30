package com.tidespot.core.data.water

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * 极简 PNG 像素读取器（CHG-93）：仅用于 JRC Global Surface Water 瓦片（8-bit 真彩/灰度）。
 *
 * 支持 colorType 6(RGBA)/2(RGB)/0(灰度)、bitDepth 8；解析 IHDR + 拼接 IDAT + Inflater 解压 +
 * 逐扫描线反滤波（None/Sub/Up/Average/Paeth），最后取指定像素的**蓝通道**（JRC occurrence 编码于此）。
 *
 * 容错：任何解析异常返回 null（上层按「无结论」处理）；不做 CRC 校验（省时且非必需）。
 */
object PngPixelReader {

    /**
     * 取 (px,py) 处像素的蓝通道值（0..255）；解析失败/越界返回 null。
     * @param px 列（0-based），[py] 行（0-based，均相对整张瓦片左上角）。
     */
    fun blueAt(png: ByteArray, px: Int, py: Int): Int? = try {
        readBlue(png, px, py)
    } catch (_: Exception) {
        null
    }

    private fun readBlue(png: ByteArray, px: Int, py: Int): Int? {
        if (png.size < 8) return null
        // PNG signature: 89 50 4E 47 0D 0A 1A 0A
        val sig = intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        for (i in sig.indices) if ((png[i].toInt() and 0xff) != sig[i]) return null

        var pos = 8
        var width = 0
        var height = 0
        var bitDepth = 8
        var colorType = 6
        val idat = ByteArrayOutputStream()
        while (pos + 8 <= png.size) {
            val len = readU32(png, pos)
            val type = String(png, pos + 4, 4, Charsets.US_ASCII)
            val dataStart = pos + 8
            when (type) {
                "IHDR" -> {
                    width = readU32(png, dataStart)
                    height = readU32(png, dataStart + 4)
                    bitDepth = png[dataStart + 8].toInt() and 0xff
                    colorType = png[dataStart + 9].toInt() and 0xff
                }
                "IDAT" -> idat.write(png, dataStart, len)
                "IEND" -> break
            }
            pos = dataStart + len + 4 // skip data + CRC
        }
        if (width <= 0 || height <= 0 || bitDepth != 8) return null
        val channels = when (colorType) {
            6 -> 4
            2 -> 3
            0 -> 1
            4 -> 2
            else -> return null
        }
        if (px !in 0 until width || py !in 0 until height) return null

        val inflated = inflate(idat.toByteArray()) ?: return null
        val stride = width * channels
        val prev = ByteArray(stride)
        val cur = ByteArray(stride)
        var off = 0
        for (y in 0 until height) {
            if (off >= inflated.size) return null
            val filter = inflated[off++].toInt() and 0xff
            if (off + stride > inflated.size) return null
            for (x in 0 until stride) {
                val raw = inflated[off + x].toInt() and 0xff
                val a = if (x >= channels) cur[x - channels].toInt() and 0xff else 0
                val b = prev[x].toInt() and 0xff
                val c = if (x >= channels) prev[x - channels].toInt() and 0xff else 0
                cur[x] = when (filter) {
                    0 -> raw
                    1 -> (raw + a) and 0xff
                    2 -> (raw + b) and 0xff
                    3 -> (raw + ((a + b) ushr 1)) and 0xff
                    4 -> (raw + paeth(a, b, c)) and 0xff
                    else -> return null
                }.toByte()
            }
            if (y == py) {
                val base = px * channels
                return when (channels) {
                    1 -> cur[base].toInt() and 0xff            // 灰度：取灰度
                    else -> cur[base + 2].toInt() and 0xff     // RGB/RGBA：蓝通道
                }
            }
            System.arraycopy(cur, 0, prev, 0, stride)
            off += stride
        }
        return null
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun readU32(buf: ByteArray, at: Int): Int =
        ((buf[at].toInt() and 0xff) shl 24) or
            ((buf[at + 1].toInt() and 0xff) shl 16) or
            ((buf[at + 2].toInt() and 0xff) shl 8) or
            (buf[at + 3].toInt() and 0xff)

    private fun inflate(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return null
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size * 4)
            val buf = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
