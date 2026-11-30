package com.tidespot.core.netopt

import android.content.Context
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.util.concurrent.TimeUnit

/**
 * P0 DNS 优选工厂与 MapLibre 安装入口。
 *
 * 开关关（[enabled] = false）时 [create] 直接返回 [Dns.SYSTEM]——调用方无需分支；
 * 开关开时返回读取内置种子的 [CustomDns]（P0 种子为空 → 实际仍回落系统解析）。
 */
object NetOptDns {

    /** 生产入口：从 APK assets 读取种子构建 DNS。 */
    fun create(context: Context, enabled: Boolean): Dns =
        if (!enabled) Dns.SYSTEM else CustomDns(true, DnsPool.fromAssets(context))

    /** 测试/无 Context 入口：使用空池（等价于「仅启用但无优选 IP」）。 */
    fun create(enabled: Boolean): Dns =
        if (!enabled) Dns.SYSTEM else CustomDns(true, DnsPool.empty())

    /** 构造携带自定义 DNS 的 OkHttpClient（供 MapLibre 底层瓦片请求复用）。 */
    fun okHttpClient(dns: Dns): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(true)
            .callTimeout(30, TimeUnit.SECONDS)
            .dns(dns)
            .build()

    /**
     * 把携带自定义 DNS 的 OkHttpClient 安装给 MapLibre 全局 HTTP 栈
     * （[HttpRequestUtil.setOkHttpClient]，Call.Factory）。**仅在开关开启时调用**，
     * 关闭时保持 MapLibre 默认客户端不变（零行为变化）。
     */
    fun installMapLibre(context: Context, dns: Dns) {
        // MapLibre 必须在 setOkHttpClient 之前完成初始化：否则 HttpRequestImpl 静态块
        // 触发 HttpIdentifier.getIdentifier → MapLibre.getApplicationContext 抛
        // MapLibreConfigurationException（真机实测复现）。MapLibre.getInstance 幂等，
        // 与 MapScreen 里的调用兼容。
        MapLibre.getInstance(context)
        HttpRequestUtil.setOkHttpClient(okHttpClient(dns))
    }
}
