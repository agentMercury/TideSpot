package com.tidespot.core.netopt

import com.tidespot.core.data.remote.TideSpotUrls
import java.net.URI

/**
 * TideSpot 自有外部主机的白名单（P0 内置种子；P2 拆分为业务 API 域与底图域两组）。
 *
 * 主机集合一律从 [TideSpotUrls] 的 URL 常量派生，避免出现第二处主机字面量
 * （与 CHG-08 ②「URL 单点收敛」约束一致）。[CustomDns] 只对白名单内的主机尝试使用
 * 优选池 IP，其余（含未登记域名、第三方重定向等）一律回落系统解析。
 *
 * P2 拆分：[apiHosts] 为业务 API 域（默认工程优化目标），[basemapHosts] 为底图 CDN 域
 * （国内可达性不稳、收益不确定，故默认不参与优选，需设置页「底图 DNS 优选」开关单独开启）。
 * [hosts] 保留为两者并集以保持向后兼容（旧测试/旧调用仍成立）。
 */
object DomainRegistry {

    /** 由若干 URL 派生主机名（解析失败的安全忽略，不抛异常）。 */
    private fun hostsOf(vararg urls: String): List<String> =
        urls.mapNotNull { runCatching { URI(it).host }.getOrNull() }
            .filter { it.isNotBlank() }
            .distinct()

    /** 业务 API 域：天气/海洋/正地理/逆地理/BigDataCloud/Copernicus 认证/WMTS。 */
    val apiHosts: Set<String> = hostsOf(
        TideSpotUrls.WEATHER_BASE,
        TideSpotUrls.MARINE_BASE,
        TideSpotUrls.GEOCODING_BASE,
        TideSpotUrls.BIG_DATA_CLOUD_BASE,
        TideSpotUrls.PHOTON_BASE,
        TideSpotUrls.COPERNICUS_AUTH_BASE,
        TideSpotUrls.WMTS_BASE,
    ).toSet()

    /** 底图 CDN 域（OpenFreeMap / CARTO）：默认不参与优选（收益不确定，单独开关）。 */
    val basemapHosts: Set<String> = hostsOf(
        TideSpotUrls.OPENFREEMAP_COLOR_STYLE_URL,
        TideSpotUrls.OPENFREEMAP_PLAIN_STYLE_URL,
        TideSpotUrls.OPENFREEMAP_DARK_STYLE_URL,
        TideSpotUrls.CARTO_COLOR_STYLE_URL,
        TideSpotUrls.CARTO_PLAIN_STYLE_URL,
        TideSpotUrls.CARTO_DARK_STYLE_URL,
    ).toSet()

    /** 白名单主机全集（= API ∪ 底图；向后兼容旧调用者）。 */
    val hosts: Set<String> = apiHosts + basemapHosts
}
