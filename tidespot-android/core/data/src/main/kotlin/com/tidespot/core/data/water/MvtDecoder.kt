package com.tidespot.core.data.water

/**
 * 极简 Mapbox Vector Tile（MVT / protobuf）解码器（CHG-93）：只解码 `water` 图层的多边形，
 * 供 [OsmWaterProbe] 判断坐标点是否落在水体内并读取 `class`（ocean/lake/river/pond/swimming_pool）。
 *
 * 仅覆盖本需求所需子集：
 * - 外层重复 field 3 = Layer；Layer：name(1,string) / features(2,message) / keys(3,string) /
 *   values(4,message) / extent(5,varint，默认 4096)；
 * - Feature：type(3,varint：1=point/2=line/3=polygon) / tags(2,packed uint32，键值索引对) /
 *   geometry(4,packed uint32，命令流)；
 * - geometry：command-integer = (count<<3)|cmd；cmd 1=MoveTo/2=LineTo/7=ClosePath；
 *   坐标为 zigzag 编码的相对增量（每点 x、y 各一）。
 *
 * 容错：结构化异常（越界/非法线型/非法命令）一律吞掉并按「本图层解析失败」返回 null，绝不向上抛。
 * 性能：水体多边形点数不多，逐环射线法足够；调用频率极低（仅显式选点 + 30d 缓存）。
 */
object MvtDecoder {

    /** 命中的水体多边形属性。 */
    class WaterHit(val klass: String?)

    /** 解码后的 water 图层：多边形（若干环，integer 网格坐标）+ 每多边形 class。 */
    class WaterLayer(
        internal val extent: Int,
        internal val polygons: List<List<IntArray>>,
        internal val classes: List<String?>,
    )

    /** 解码 [bytes] 中的 `water` 图层；无该图层/解析失败返回 null。 */
    fun decodeWaterLayer(bytes: ByteArray): WaterLayer? = try {
        var waterLayer: WaterLayer? = null
        forEachField(bytes, 0, bytes.size) { fn, wt, valueStart, valueLen, valueVarint ->
            if (fn == 3 && wt == 2 && waterLayer == null) {
                val parsed = parseLayer(bytes, valueStart, valueLen)
                if (parsed != null) waterLayer = parsed
            }
        }
        waterLayer
    } catch (_: Exception) {
        null
    }

    /** 点 [px],[py]（integer 网格坐标）是否落在水体内；命中返回 [WaterHit]（含 class），否则 null。 */
    fun hitAt(layer: WaterLayer, px: Double, py: Double): WaterHit? {
        for (i in layer.polygons.indices) {
            if (pointInRingsEvenOdd(layer.polygons[i], px, py)) {
                return WaterHit(layer.classes.getOrNull(i))
            }
        }
        return null
    }

    // ────────────────── protobuf 基础读取 ──────────────────

    private fun parseLayer(buf: ByteArray, start: Int, len: Int): WaterLayer? {
        val end = start + len
        var name = ""
        var extent = 4096
        val featureRanges = ArrayList<IntArray>()
        val keys = ArrayList<String>()
        val valuesClass = ArrayList<String?>()
        forEachField(buf, start, end) { fn, wt, vStart, vLen, vVarint ->
            when {
                fn == 1 && wt == 2 -> name = String(buf, vStart, vLen, Charsets.UTF_8)
                fn == 2 && wt == 2 -> featureRanges.add(intArrayOf(vStart, vLen))
                fn == 3 && wt == 2 -> keys.add(String(buf, vStart, vLen, Charsets.UTF_8))
                fn == 4 && wt == 2 -> valuesClass.add(parseValueClass(buf, vStart, vLen))
                fn == 5 && wt == 0 -> extent = vVarint.toInt()
            }
        }
        if (name != "water") return null
        val polygons = ArrayList<List<IntArray>>()
        val classes = ArrayList<String?>()
        for (range in featureRanges) {
            val feature = parseFeature(buf, range[0], range[1], keys, valuesClass) ?: continue
            if (feature.polygonRings.isNotEmpty()) {
                polygons.add(feature.polygonRings)
                classes.add(feature.klass)
            }
        }
        return WaterLayer(extent, polygons, classes)
    }

    private class Feature(val polygonRings: List<IntArray>, val klass: String?)

    private fun parseFeature(
        buf: ByteArray, start: Int, len: Int, keys: List<String>, values: List<String?>,
    ): Feature? {
        val end = start + len
        var type = 0
        var tags: IntArray = IntArray(0)
        var geom: IntArray = IntArray(0)
        forEachField(buf, start, end) { fn, wt, vStart, vLen, vVarint ->
            when {
                fn == 3 && wt == 0 -> type = vVarint.toInt()
                fn == 2 && wt == 2 -> tags = readPackedU32(buf, vStart, vLen)
                fn == 4 && wt == 2 -> geom = readPackedU32(buf, vStart, vLen)
            }
        }
        if (type != 3 || geom.isEmpty()) return null
        var klass: String? = null
        var t = 0
        while (t + 1 < tags.size) {
            val keyIdx = tags[t]
            val valIdx = tags[t + 1]
            if (keyIdx in keys.indices && keys[keyIdx] == "class" && valIdx in values.indices) {
                klass = values[valIdx]
            }
            t += 2
        }
        val rings = decodePolygonRings(geom) ?: return null
        if (rings.isEmpty()) return null
        return Feature(rings, klass)
    }

    /** Value 消息：仅取字符串(fn1)；class 恒为字符串值。 */
    private fun parseValueClass(buf: ByteArray, start: Int, len: Int): String? {
        val end = start + len
        var result: String? = null
        forEachField(buf, start, end) { fn, wt, vStart, vLen, _ ->
            if (fn == 1 && wt == 2 && result == null) {
                result = String(buf, vStart, vLen, Charsets.UTF_8)
            }
        }
        return result
    }

    private fun readPackedU32(buf: ByteArray, start: Int, len: Int): IntArray {
        val end = start + len
        val out = ArrayList<Int>()
        var pos = start
        while (pos < end) {
            var result = 0L
            var shift = 0
            while (true) {
                val b = buf[pos++].toInt() and 0xff
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
                if (pos >= end) break
            }
            out.add(result.toInt())
        }
        return out.toIntArray()
    }

    /** 把 MVT 命令流解码为若干环（integer 网格坐标）。非法命令 -> null。 */
    private fun decodePolygonRings(geom: IntArray): List<IntArray>? {
        val rings = ArrayList<IntArray>()
        var cur = ArrayList<Int>()
        var cx = 0
        var cy = 0
        var i = 0
        var open = false
        fun flush() {
            if (cur.size >= 6) rings.add(cur.toIntArray())
            cur = ArrayList()
        }
        while (i < geom.size) {
            val cmdInt = geom[i++]
            val id = cmdInt and 0x7
            val count = cmdInt ushr 3
            when (id) {
                1 -> { // MoveTo：开始一个新环
                    if (open) flush()
                    open = true
                    for (k in 0 until count) {
                        if (i + 1 >= geom.size) return null
                        cx += zigZag(geom[i++])
                        cy += zigZag(geom[i++])
                        cur.add(cx)
                        cur.add(cy)
                    }
                }
                2 -> { // LineTo：追加点
                    if (!open) open = true
                    for (k in 0 until count) {
                        if (i + 1 >= geom.size) return null
                        cx += zigZag(geom[i++])
                        cy += zigZag(geom[i++])
                        cur.add(cx)
                        cur.add(cy)
                    }
                }
                7 -> { /* ClosePath：环已隐含闭合 */ }
                else -> return null
            }
        }
        if (open) flush()
        return rings
    }

    private fun zigZag(n: Int): Int = (n ushr 1) xor (-(n and 1))

    /** 奇偶规则（even-odd）点是否在多环内（环以 [x,y,x,y,...] 存储）。 */
    private fun pointInRingsEvenOdd(rings: List<IntArray>, px: Double, py: Double): Boolean {
        var inside = false
        for (ring in rings) {
            val n = ring.size / 2
            var j = n - 1
            for (k in 0 until n) {
                val x1 = ring[2 * k].toDouble()
                val y1 = ring[2 * k + 1].toDouble()
                val x2 = ring[2 * j].toDouble()
                val y2 = ring[2 * j + 1].toDouble()
                val intersect = ((y1 > py) != (y2 > py)) &&
                    (px < (x2 - x1) * (py - y1) / (y2 - y1) + x1)
                if (intersect) inside = !inside
                j = k
            }
        }
        return inside
    }

    // ────────────────── protobuf wire 遍历 ──────────────────

    /** 遍历 [start,end) 的 protobuf 字段；varint 值回调为 Long，LEN 值回调 buffer 区间。 */
    private inline fun forEachField(
        buf: ByteArray,
        start: Int,
        end: Int,
        crossinline onField: (fn: Int, wt: Int, valueStart: Int, valueLen: Int, valueVarint: Long) -> Unit,
    ) {
        var pos = start
        while (pos < end) {
            val key = readVarint(buf, pos)
            pos = key.second
            val fn = (key.first ushr 3).toInt()
            val wt = (key.first and 0x7L).toInt()
            when (wt) {
                0 -> {
                    val v = readVarint(buf, pos)
                    pos = v.second
                    onField(fn, wt, pos, 0, v.first)
                }
                2 -> {
                    val lenv = readVarint(buf, pos)
                    pos = lenv.second
                    val vStart = pos
                    val vLen = lenv.first.toInt()
                    pos += vLen
                    onField(fn, wt, vStart, vLen, 0L)
                }
                5 -> pos += 4
                1 -> pos += 8
                else -> throw IllegalArgumentException("unsupported wire type")
            }
        }
    }

    private fun readVarint(buf: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = start
        while (true) {
            val b = buf[pos++].toInt() and 0xff
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 63) throw IllegalArgumentException("varint too long")
        }
        return result to pos
    }
}
