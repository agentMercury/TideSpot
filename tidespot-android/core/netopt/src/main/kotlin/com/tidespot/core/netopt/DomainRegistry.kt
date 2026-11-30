package com.tidespot.core.netopt

import com.tidespot.core.data.remote.TideSpotUrls
import java.net.URI

/**
 * TideSpot 自有外部主机的白名单（P0 仅内置种子，无远程下发）。
 *
 * 主机集合一律从 [TideSpotUrls] 的 URL 常量派生，避免出现第二处主机字面量
 * （与 CHG-08 ②「URL 单点收敛」约束一致）。[CustomDns] 只对白名单内的主机尝试使用
 * 优选池 IP，其余（含未登记域名、第三方重定向等）一律回落系统解析。
 *
 * 说明：CARTO 底图当前国内网络不可达（见 TideSpotUrls KDoc），仍纳入白名单以保持
 * 与「可切换提供方」的产品能力一致；是否真正启用由上层开关控制。
 */
object DomainRegistry {

    /** 由若干 URL 派生主机名（解析失败的安全忽略，不抛异常）。 */
    private fun hostsOf(vararg urls: String): List<String> =
        urls.mapNotNull { runCatching { URI(it).host }.getOrNull() }
            .filter { it.isNotBlank() }
            .distinct()

    private val sourceUrls: List<String> = listOf(
        TideSpotUrls.WEATHER_BASE,
        TideSpotUrls.MARINE_BASE,
        TideSpotUrls.GEOCODING_BASE,
        TideSpotUrls.BIG_DATA_CLOUD_BASE,
        TideSpotUrls.PHOTON_BASE,
        TideSpotUrls.COPERNICUS_AUTH_BASE,
        TideSpotUrls.WMTS_BASE,
        TideSpotUrls.OPENFREEMAP_COLOR_STYLE_URL,
        TideSpotUrls.OPENFREEMAP_PLAIN_STYLE_URL,
        TideSpotUrls.OPENFREEMAP_DARK_STYLE_URL,
        TideSpotUrls.CARTO_COLOR_STYLE_URL,
        TideSpotUrls.CARTO_PLAIN_STYLE_URL,
        TideSpotUrls.CARTO_DARK_STYLE_URL,
    )

    /** 白名单主机集合（不可变）。 */
    val hosts: Set<String> = hostsOf(*sourceUrls.toTypedArray()).toSet()
}
