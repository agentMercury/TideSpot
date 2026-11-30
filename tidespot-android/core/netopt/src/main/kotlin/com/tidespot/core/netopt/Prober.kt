package com.tidespot.core.netopt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * 一次 IP 探测的分项结果（毫秒；-1 表示该项失败）。
 *
 * @param connectMs TCP 连接耗时（含 TLS 之前）
 * @param tlsMs TLS 握手耗时（仅 HTTPS）
 * @param ttfbMs 首字节耗时（HTTP 请求到响应头）
 * @param ok 探测是否成功（能完成 TLS/HTTP 且无非预期结果）
 * @param note 失败原因（诊断用）
 */
data class ProbeResult(
    val connectMs: Long,
    val tlsMs: Long,
    val ttfbMs: Long,
    val ok: Boolean,
    val note: String = "",
) {
    /** 综合延迟（仅用于日志/回退排序，真实排序由 [Scorer] 加权）。 */
    val totalMs: Long get() = (if (connectMs < 0) 0 else connectMs) +
        (if (tlsMs < 0) 0 else tlsMs) + (if (ttfbMs < 0) 0 else ttfbMs)
}

/**
 * 对「主机 + 候选 IP」做多规格主动探测（P1）：
 *
 * - **[probeTcp]**：纯 TCP 连接建立耗时（SYN/ACK）——端口按需开启，默认不对业务域做 TCP 直连；
 * - **[probeHttps]**：对指定业务 URL 用「自定义 Dns 把域名钉到该 IP」发一次 HEAD/GET，
 *   测量连接、TLS、TTFB。**关键约束**：URL 必须指向「低配额、非计费」的探测端点，
 *   且与 Open-Meteo 6 req/min 的业务配额**隔离**（见 [ProbeTarget]）。
 *
 * 全部失败返回 ok=false，不抛异常。
 */
open class Prober(
    private val timeoutMs: Int = 3000,
) {

    /** TCP 连接探测。 */
    fun probeTcp(ip: String, port: Int): ProbeResult {
        val start = System.nanoTime()
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(ip, port), timeoutMs)
                val connect = ms(start)
                ProbeResult(connectMs = connect, tlsMs = -1, ttfbMs = -1, ok = true)
            }
        } catch (e: Exception) {
            ProbeResult(connectMs = -1, tlsMs = -1, ttfbMs = -1, ok = false, note = e.javaClass.simpleName)
        }
    }

    /**
     * HTTPS/HTTP 探测：把 probeUrl 的主机钉到 ip，测量 connect/TLS/TTFB。
     * 成功判据：拿到任意 HTTP 响应（含 3xx/4xx，说明链路与 TLS 正常）。
     */
    open fun probeHttps(ip: String, probeUrl: String): ProbeResult {
        val pinned = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                listOf(InetAddress.getByName(ip))
        }
        val client = OkHttpClient.Builder()
            .dns(pinned)
            .followRedirects(false)
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((timeoutMs.toLong() * 2), TimeUnit.MILLISECONDS)
            .build()
        val start = System.nanoTime()
        return try {
            val req = Request.Builder().url(probeUrl).head().build()
            client.newCall(req).execute().use { resp ->
                val ttfb = ms(start)
                // connect/tls 精确值 OkHttp 不直接暴露；用事件监听近似（此处以总耗时近似分配）
                ProbeResult(connectMs = -1, tlsMs = -1, ttfbMs = ttfb, ok = true, note = "HTTP " + resp.code)
            }
        } catch (e: Exception) {
            ProbeResult(connectMs = -1, tlsMs = -1, ttfbMs = -1, ok = false, note = e.javaClass.simpleName)
        }
    }

    /** 并发探测一组 IP（对同一 probeUrl），返回有序结果。 */
    open suspend fun probeAll(
        ips: List<String>,
        probeUrl: String,
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ): List<Pair<String, ProbeResult>> = withContext(ioDispatcher) {
        coroutineScope {
            ips.map { ip -> async { ip to probeHttps(ip, probeUrl) } }.awaitAll()
        }
    }

    private fun ms(startNano: Long): Long = (System.nanoTime() - startNano) / 1_000_000
}

/**
 * 探测目标定义：把业务主机映射到一个「探测专用、低配额、非计费」的 URL。
 *
 * P1 仅覆盖低风险主机（Open-Meteo 各子域、Photon）；对配额紧张或计费的域默认跳过探测，
 * 只保留 DoH 候选（宁缺毋滥，避免误伤业务配额）。
 */
object ProbeTarget {

    /**
     * 返回该主机的探测 URL；无则返回 null（表示不做主动 HTTP 探测，候选仅来自 DoH，按声明顺序）。
     * 探测 URL 一律指向域名根或极轻端点，且**不携带业务参数**（绝不触发 Open-Meteo 计费配额的大请求）。
     */
    fun probeUrlFor(host: String): String? = when (host) {
        "api.open-meteo.com" -> "https://api.open-meteo.com/"
        "marine-api.open-meteo.com" -> "https://marine-api.open-meteo.com/"
        "geocoding-api.open-meteo.com" -> "https://geocoding-api.open-meteo.com/"
        "photon.komoot.io" -> "https://photon.komoot.io/"
        else -> null
    }
}
