package com.tidespot.core.netopt

import android.content.Context
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.util.concurrent.TimeUnit

/**
 * DNS 优选工厂与 MapLibre 安装入口。
 *
 * - 开关关（enabled = false）时 [create] 直接返回 [Dns.SYSTEM]——调用方无需分支；
 * - 开关开时返回「实时读取 [NetOptState.pool]」的 [CustomDns]，并在构造时冷加载
 *   （持久化池优先，缺失回退内置种子）回填 [NetOptState]，使后台刷新（[NetOptWorker]）
 *   对下一次连接立即生效。
 *
 * P2：底图域是否纳入白名单由 includeBasemap 决定（对应设置页「底图 DNS 优选」开关，
 * 默认关——底图 CDN 优选收益不确定，且可能因跨域/证书细节带来负收益，故默认更保守）。
 */
object NetOptDns {

    /**
     * 生产入口：冷加载持久化池/种子并返回实时 [CustomDns]（开关关时 = 系统解析）。
     *
     * 说明：白名单用 [DomainRegistry.hosts]（API ∪ 底图）。底图是否真正被优选，由后台
     * [NetOptWorker] 按「底图子开关」决定是否优化底图域——未被优化的主机池内无条目，
     * [CustomDns] 自然回落系统解析。这样底图开关可运行期即时生效，无需重建客户端。
     */
    fun create(context: Context, enabled: Boolean): Dns {
        if (!enabled) return Dns.SYSTEM
        val persisted = FilePoolStore.default(context).loadPool()
        val initial = if (!persisted.isEmpty()) persisted else DnsPool.fromAssets(context)
        NetOptState.prime(initial)
        return CustomDns(true, { NetOptState.pool })
    }

    /** 测试/无 Context 入口：空池（等价于「仅启用但无优选 IP」）。 */
    fun create(enabled: Boolean): Dns =
        if (!enabled) Dns.SYSTEM else CustomDns(true, { NetOptState.pool })

    /** 构造携带自定义 DNS 的 OkHttpClient（供 MapLibre 底层瓦片请求复用）。 */
    fun okHttpClient(dns: Dns): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(true)
            .callTimeout(30, TimeUnit.SECONDS)
            .dns(dns)
            .build()

    /**
     * 把携带自定义 DNS 的 OkHttpClient 安装给 MapLibre 全局 HTTP 栈（HttpRequestUtil.setOkHttpClient）。
     * 仅在开关开启时调用；关闭时保持 MapLibre 默认客户端不变（零行为变化）。
     *
     * 注意：MapLibre 必须在 setOkHttpClient 之前完成初始化，否则 HttpRequestImpl 静态块
     * 触发 MapLibre.getApplicationContext 抛 MapLibreConfigurationException（真机实测复现）。
     * MapLibre.getInstance 幂等，与 MapScreen 里的调用兼容。
     */
    fun installMapLibre(context: Context, dns: Dns) {
        MapLibre.getInstance(context)
        HttpRequestUtil.setOkHttpClient(okHttpClient(dns))
    }
}
