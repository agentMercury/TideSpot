package com.tidespot.core.netopt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 一个 DoH（RFC 8484）端点描述。
 *
 * @param id 短标识（日志用）
 * @param resolveUrl 构造查询 URL 的函数（不同供应商 query 参数名不同）
 * @param parseStyle JSON 风格：ALI 用 Answer[].data，GOOGLE/Cloudflare 用 Answer[].data 且 status==0
 * @param seedIps 该 DoH 端点的「硬编码种子 IP」：其主机名用系统解析可能失败，故用 IP 直连建立 TLS
 *   （SNI/Host 仍用真实域名，证书校验不受影响）——解决「用 DNS 查 DNS」的鸡蛋问题。
 */
data class DohEndpoint(
    val id: String,
    val resolveUrl: (String) -> String,
    val parseStyle: ParseStyle = ParseStyle.GOOGLE,
    val seedIps: List<String> = emptyList(),
) {
    enum class ParseStyle { ALI, GOOGLE }
}

/**
 * DoH 多端点竞速解析器：并发向多个 DoH 端点查询 A 记录，任一成功即可返回候选 IP。
 *
 * - 每个端点优先用其 seedIp 直连（避免自举问题），失败再回退系统解析其主机名；
 * - 结果去重并剔除环回/链路本地/通配等无效地址；
 * - 全部端点失败 → 抛异常（调用方 [PoolOptimizer] 捕获后保留旧池，保证「宁可慢不可挂」）。
 */
open class DohResolver(
    private val endpoints: List<DohEndpoint> = DEFAULT_ENDPOINTS,
    private val callTimeoutSec: Long = 5,
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .callTimeout(callTimeoutSec, TimeUnit.SECONDS)
        .build()

    /** 并发竞速查询指定主机的 A 记录，返回去重后的候选 IP（字符串）。全部失败抛异常。 */
    open suspend fun query(host: String): List<String> = withContext(ioDispatcher) {
        coroutineScope {
            val results = endpoints.map { ep -> async { queryOne(ep, host) } }.awaitAll()
            val merged = LinkedHashSet<String>()
            for (r in results) merged.addAll(r)
            if (merged.isEmpty()) error("DoH 全部端点失败：$host")
            merged.toList()
        }
    }

    private fun queryOne(ep: DohEndpoint, host: String): List<String> {
        // 该端点的候选 IP：种子 + 系统解析（去重）
        val candidateIps = LinkedHashSet<String>()
        candidateIps.addAll(ep.seedIps)
        runCatching { Dns.SYSTEM.lookup(ep.resolveUrlHost()).map { it.hostAddress } }
            .getOrNull()?.let { candidateIps.addAll(it) }

        for (ip in candidateIps) {
            val list = runCatching { queryAtIp(ep, host, ip) }.getOrNull()
            if (!list.isNullOrEmpty()) return list
        }
        return emptyList()
    }

    private fun DohEndpoint.resolveUrlHost(): String =
        runCatching { java.net.URI(resolveUrl("x")).host }.getOrNull() ?: ""

    private fun queryAtIp(ep: DohEndpoint, host: String, ip: String): List<String> {
        val url = ep.resolveUrl(host)
        // 用 IP 直连：把 URL 的 host 替换为 IP，并通过 Host 头保持真实域名（TLS SNI 由 url host 决定 ->
        // 因此这里改为对真实域名发请求、但用自定义 Dns 把域名钉到该 IP，实现 IP 直连且 SNI 正确）。
        val pinnedDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                listOf(InetAddress.getByName(ip))
        }
        val client = http.newBuilder().dns(pinnedDns).build()
        val req = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("DoH HTTP " + resp.code)
            val body = resp.body?.string().orEmpty()
            return parseIps(body, ep.parseStyle)
        }
    }

    private fun parseIps(body: String, style: DohEndpoint.ParseStyle): List<String> =
        parseAnswerIps(body, style)

    companion object {

        /** 解析 DoH JSON 响应（RFC 8484 application/dns-json 结构），返回可用 IPv4 列表。 */
        internal fun parseAnswerIps(body: String, style: DohEndpoint.ParseStyle): List<String> {
            val root = Json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
            if (style == DohEndpoint.ParseStyle.GOOGLE) {
                val status = (root["Status"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                if (status != 0) return emptyList()
            }
            val answer = root["Answer"] as? JsonArray ?: return emptyList()
            val ips = ArrayList<String>()
            for (el in answer) {
                val obj = el as? JsonObject ?: continue
                val type = (obj["type"] as? JsonPrimitive)?.content?.toIntOrNull()
                // type 1 = A；部分供应商不带 type 字段则按 data 是否为 IPv4 判断
                val data = (obj["data"] as? JsonPrimitive)?.content ?: continue
                if (type == null || type == 1) {
                    if (isUsableIpv4(data)) ips.add(data)
                }
            }
            return ips.distinct()
        }

        /** 判断是否为可用 IPv4（排除 0.0.0.0/环回/链路本地/组播）。 */
        fun isUsableIpv4(s: String): Boolean = runCatching {
            val a = InetAddress.getByName(s)
            a is java.net.Inet4Address &&
                !a.isAnyLocalAddress && !a.isLoopbackAddress &&
                !a.isLinkLocalAddress && !a.isMulticastAddress
        }.getOrDefault(false)

        private fun enc(host: String): String =
            URLEncoder.encode(host, "UTF-8").replace("+", "%20")

        /** 默认端点集：阿里 DoH（国内低延迟）、DNSPod、Cloudflare、Google（含硬编码 seed IP）。 */
        val DEFAULT_ENDPOINTS: List<DohEndpoint> = listOf(
            DohEndpoint(
                id = "alidns",
                resolveUrl = { h -> "https://dns.alidns.com/resolve?type=A&name=" + enc(h) },
                parseStyle = DohEndpoint.ParseStyle.ALI,
                seedIps = listOf("223.5.5.5", "223.6.6.6"),
            ),
            DohEndpoint(
                id = "dnspod",
                resolveUrl = { h -> "https://doh.pub/dns-query?type=A&name=" + enc(h) },
                parseStyle = DohEndpoint.ParseStyle.GOOGLE,
                seedIps = listOf("119.29.29.29", "1.12.12.12"),
            ),
            DohEndpoint(
                id = "cloudflare",
                resolveUrl = { h -> "https://cloudflare-dns.com/dns-query?type=A&name=" + enc(h) },
                parseStyle = DohEndpoint.ParseStyle.GOOGLE,
                seedIps = listOf("1.1.1.1", "1.0.0.1"),
            ),
            DohEndpoint(
                id = "google",
                resolveUrl = { h -> "https://dns.google/resolve?type=A&name=" + enc(h) },
                parseStyle = DohEndpoint.ParseStyle.GOOGLE,
                seedIps = listOf("8.8.8.8", "8.8.4.4"),
            ),
        )
    }
}
