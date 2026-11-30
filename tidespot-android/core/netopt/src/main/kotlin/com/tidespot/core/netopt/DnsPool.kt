package com.tidespot.core.netopt

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress

/**
 * 主机 → 优选 IP 列表的本地池（P0 仅内置种子 `assets/dns-seed.json`，尚无远程签名种子）。
 *
 * 种子文件格式（JSON 对象）：
 * ```
 * { "api.open-meteo.com": ["1.2.3.4", "5.6.7.8"] }
 * ```
 * 值为 IP 字面量列表；解析失败的条目安全丢弃（池为空则该主机回落系统解析）。
 *
 * 设计要点：
 * - **不可变**：构造后只读，线程安全；
 * - P0 默认种子为空 `{}`，即 [CustomDns] 永远回落 [okhttp3.Dns.SYSTEM]（零行为变化）。
 */
class DnsPool private constructor(
    private val map: Map<String, List<InetAddress>>,
) {

    /** 返回该主机的优选 IP（可能为空）。 */
    fun addresses(host: String): List<InetAddress> = map[host].orEmpty()

    /** 池是否为空（无任何可用主机条目）。 */
    fun isEmpty(): Boolean = map.isEmpty()

    companion object {

        /** 空池（P0 基线，[CustomDns] 恒回落系统解析）。 */
        fun empty(): DnsPool = DnsPool(emptyMap())

        /** 由「主机 → IP 字符串列表」构造；无效 IP 安全丢弃。 */
        fun fromEntries(entries: Map<String, List<String>>): DnsPool {
            val parsed = entries.mapValues { (_, ips) ->
                ips.mapNotNull { ip ->
                    runCatching { InetAddress.getByName(ip) }.getOrNull()
                }
            }.filterValues { it.isNotEmpty() }
            return DnsPool(parsed)
        }

        /** 解析种子 JSON；任何解析错误 → 空池（不抛异常，保证基线安全）。 */
        fun fromJson(json: String): DnsPool = try {
            val root = Json.parseToJsonElement(json).jsonObject
            val entries = root.mapValues { (_, value) ->
                (value as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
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
