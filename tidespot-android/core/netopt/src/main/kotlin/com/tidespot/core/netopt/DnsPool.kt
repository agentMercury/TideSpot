package com.tidespot.core.netopt

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetAddress

/**
 * 主机到优选 IP 列表的本地池。
 *
 * 数据来源（P1）：
 * - 远程优选结果：DoH 竞速 + 探测打分后由 [FilePoolStore] 持久化到 filesDir/netopt-pool.json；
 * - 内置种子 assets/dns-seed.json（P0 起保留，作为首次无网/冷启动兜底）。
 *
 * 种子/持久化文件格式（JSON 对象，值为 IP 字面量列表，顺序即优先级）：
 *   { "api.open-meteo.com": ["1.2.3.4", "5.6.7.8"] }
 *
 * 设计要点：
 * - 不可变：构造后只读，线程安全（写入用整体替换引用而非原地修改，见 [NetOptState]）；
 * - IP 顺序即 OkHttp 连接尝试顺序（靠前者优先）。
 */
class DnsPool private constructor(
    private val map: Map<String, List<InetAddress>>,
) {

    /** 返回该主机的优选 IP（可能为空），顺序即优先级。 */
    fun addresses(host: String): List<InetAddress> = map[host].orEmpty()

    /** 池是否为空（无任何可用主机条目）。 */
    fun isEmpty(): Boolean = map.isEmpty()

    /** 已优化的主机数量。 */
    fun hostCount(): Int = map.size

    /** 条目快照（主机到 IP 字符串列表，保持顺序），用于持久化。 */
    fun entries(): Map<String, List<String>> =
        map.entries.associate { (host, ips) -> host to ips.map { it.hostAddress } }

    /** 序列化为 JSON（entries() 的等价表示）。 */
    fun toJson(): String = buildJsonObject {
        for ((host, ips) in entries()) {
            put(host, JsonArray(ips.map { JsonPrimitive(it) }))
        }
    }.toString()

    companion object {

        /** 空池（基线，[CustomDns] 恒回落系统解析）。 */
        fun empty(): DnsPool = DnsPool(emptyMap())

        /** 由主机到 IP 字符串列表构造；无效 IP 安全丢弃，保留输入顺序（LinkedHashMap）。 */
        fun fromEntries(entries: Map<String, List<String>>): DnsPool {
            val parsed = LinkedHashMap<String, List<InetAddress>>()
            for ((host, ips) in entries) {
                val list = ips.mapNotNull { ip -> runCatching { InetAddress.getByName(ip) }.getOrNull() }
                if (list.isNotEmpty()) parsed[host] = list
            }
            return DnsPool(parsed)
        }

        /** 解析种子/持久化 JSON；任何解析错误 → 空池（不抛异常，保证基线安全）。 */
        fun fromJson(json: String): DnsPool = try {
            val root = Json.parseToJsonElement(json).jsonObject
            val entries = LinkedHashMap<String, List<String>>()
            for ((host, value) in root) {
                (value as? JsonArray)?.let { arr ->
                    entries[host] = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                }
            }
            fromEntries(entries)
        } catch (_: Exception) {
            empty()
        }

        /** 从 APK 内置 assets 读取种子；缺失/异常 → 空池。 */
        fun fromAssets(context: Context, path: String = DEFAULT_ASSET): DnsPool = try {
            context.assets.open(path).bufferedReader(Charsets.UTF_8).use { fromJson(it.readText()) }
        } catch (_: Exception) {
            empty()
        }

        /** 内置种子文件名（位于 core:netopt assets）。 */
        const val DEFAULT_ASSET = "dns-seed.json"
    }
}
