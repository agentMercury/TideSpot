package com.tidespot.app

import android.content.Context
import android.util.Log
import androidx.room.Room
import com.tidespot.core.data.geo.ReverseGeocoder
import com.tidespot.core.data.local.TideSpotDatabase
import com.tidespot.core.data.remote.GeocodingClient
import com.tidespot.core.data.remote.OpenMeteoClient
import com.tidespot.core.data.repo.TideSpotRepository
import com.tidespot.core.data.water.CopernicusAuthClient
import com.tidespot.core.data.water.CopernicusCredential
import com.tidespot.core.data.water.CopernicusCredentialStore
import com.tidespot.core.data.water.CopernicusCredentialValidator
import com.tidespot.core.data.water.CredentialCheck
import com.tidespot.core.data.water.FileCopernicusCredentialStore
import com.tidespot.core.data.water.JrcWaterProbe
import com.tidespot.core.data.water.OsmWaterProbe
import com.tidespot.core.data.water.WaterProbeChain
import com.tidespot.core.data.water.WaterBodyClassifier
import com.tidespot.core.data.water.WaterBodyReclassifier
import com.tidespot.core.domain.model.WaterBodyType
import com.tidespot.core.netopt.NetOptDns
import com.tidespot.core.netopt.NetOptScheduler
import com.tidespot.core.netopt.NetworkChangeMonitor
import com.tidespot.feature.map.geo.DataGeocoder
import com.tidespot.feature.map.geo.DataPlaceResolver
import com.tidespot.feature.map.geo.DataWaterBodyResolver
import com.tidespot.feature.map.geo.GeocoderApi
import com.tidespot.feature.map.geo.PlaceResolver
import com.tidespot.feature.map.geo.WaterBodyResolver
import com.tidespot.feature.map.location.LocationController
import com.tidespot.feature.settings.SettingsKeys
import com.tidespot.feature.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * 手工 DI 组装（M6 批次 3；无 DI 框架）：单例持有 Room / 各 Client / Repository。
 *
 * - Room：databaseBuilder 挂全量迁移 MIGRATION_1_2/2_3/3_4，DAO 全部注入
 *   （hourlyScoreDao/manualObservationDao/manualTideFitDao 为 M4/M6 必注入项，null 语义仅测试路径）；
 * - OkHttp：各 Client 内部经 `HttpCommon.tideSpotHttpClient` 自建（UA=`TideSpotUserAgent`、
 *   超时、重试、节流全部内置且冻结不可动），无构造注入点——:app 不另建实例、不重复组装；
 * - Copernicus 凭据：**不再从 BuildConfig 注入**；CHG-25 起由设置页手填并落
 *   `filesDir/copernicus.properties`，运行期 `setProbe` 切换（未配置 → 水体判定 UNKNOWN 降级）；
 * - 逆地理：RG 节流 ≤1 req/2s 由 [ReverseGeocoder] 内置（RU 口径不动）。
 */
class AppGraph(context: Context) {

    private val appContext: Context = context.applicationContext

    // ────────────── Room（v6 全量迁移） ──────────────

    private val db: TideSpotDatabase = Room.databaseBuilder(
        appContext,
        TideSpotDatabase::class.java,
        TideSpotDatabase.NAME,
    )
        .addMigrations(
            TideSpotDatabase.MIGRATION_1_2,
            TideSpotDatabase.MIGRATION_2_3,
            TideSpotDatabase.MIGRATION_3_4,
            TideSpotDatabase.MIGRATION_4_5,
            TideSpotDatabase.MIGRATION_5_6,
        )
        .build()

    // ────────────── 网络客户端（UA/节流内置不动） ──────────────

    // P0：DNS 优选（默认关 → 系统解析，零行为变化）

    /**
     * 早读开关：settingsStore 字段在客户端之后初始化，故此处单独读一次（只读一次，幂等）。
     * 默认关；关时 [netOptDns] 恒为 [okhttp3.Dns.SYSTEM]，注入与否对请求无影响。
     */
    private val netOptDnsEnabled: Boolean =
        SharedPreferencesSettingsStore(appContext)
            .readBoolean(SettingsKeys.NET_OPT_DNS_ENABLED, default = false)

    /** 注入各 HTTP 客户端的自定义 DNS（关闭时 = Dns.SYSTEM）。 */
    private val netOptDns: okhttp3.Dns = NetOptDns.create(appContext, netOptDnsEnabled)

    init {
        // 仅开关开启时接管 MapLibre 底层瓦片请求的 DNS；关闭时保持其默认客户端不变。
        if (netOptDnsEnabled) {
            NetOptDns.installMapLibre(appContext, netOptDns)
            // P2：监听默认网络变更，换网去抖后主动重测一次（尽快在新网络下重建优选池）。
            NetworkChangeMonitor.start(appContext)
        }
        // P1/P2：登记/取消后台优选刷新（换网 + 15 分钟周期）；关闭时取消以免后台耗电。
        NetOptScheduler.schedule(appContext, netOptDnsEnabled)
    }

    private val openMeteoClient = OpenMeteoClient(dns = netOptDns)

    val geocodingClient = GeocodingClient(dns = netOptDns)

    private val reverseGeocoder = ReverseGeocoder(
        reverseCacheDao = db.reverseCacheDao(),
        dns = netOptDns,
    )

    // ────────────── 凭据（CHG-25 P0-1：运行期外部存储，APK 内零凭据） ──────────────

    /**
     * Copernicus 凭据存储：App 私有目录 `filesDir/copernicus.properties`（0600 尽力收紧；
     * Manifest `allowBackup=false` 防云备份带出）。构建期 BuildConfig 注入已移除。
     */
    val credentialStore: CopernicusCredentialStore =
        FileCopernicusCredentialStore(File(appContext.filesDir, CREDENTIAL_FILE))

    private val credentialValidator = CopernicusCredentialValidator(
        authFactory = { CopernicusAuthClient(it.username, it.password, dns = netOptDns) },
    )

    // ────────────── 水体判定（CHG-09：凭据缺失/探针失败 → UNKNOWN 短 TTL） ──────────────

    /**
     * 水体判定探针（CHG-93「矢量为主 + JRC 校验」）：
     * - 主探针 [OsmWaterProbe]：OpenFreeMap 矢量瓦片 water 图层，可分 ocean/lake/river/pond 并判陆地；
     * - 校验探针 [JrcWaterProbe]：JRC 出现频率层，仅对 OSM 判陆地/无结论处补判内陆水体（只补不提）。
     * 两者都无需 Copernicus 凭据，故探针恒注入（不再依赖设置页凭据）。
     */
    private val waterBodyClassifier: WaterBodyClassifier = WaterBodyClassifier(
        waterBodyCacheDao = db.waterBodyCacheDao(),
        probe = WaterProbeChain(
            primary = OsmWaterProbe(dns = netOptDns),
            validator = JrcWaterProbe(dns = netOptDns),
        ),
        onWarn = { Log.w(TAG, it) },
    )

    /**
     * 校验并应用凭据（CHG-25 GWT）：仅 [CredentialCheck.Valid] 落库并即时切换探针（无需重启）；
     * 失败不落库、不改变现状（Invalid=凭据错误 / Unreachable=网络问题，均由 UI 提示）。
     * `credential == null` 或空凭据 = 清除。
     */
    suspend fun checkAndApply(credential: CopernicusCredential?, persist: Boolean = true): CredentialCheck {
        if (credential == null || credential.isBlank) {
            if (persist) credentialStore.clear()
            return CredentialCheck.Missing
        }
        val result = credentialValidator.check(credential)
        if (result is CredentialCheck.Valid) {
            if (persist) credentialStore.save(credential)
            Log.i(TAG, "Copernicus 凭据已保存（水体判定已改用矢量/JRC 探针，不再需要该凭据）") // i18n-exempt: 技术日志
        }
        return result
    }

    suspend fun hasCopernicusCredential(): Boolean = credentialStore.load() != null

    suspend fun clearCopernicusCredential() {
        credentialStore.clear()
    }

    // ────────────── Repository（M4/M6 DAO 全量注入 + D13 scoringDispatcher） ──────────────

    val repository = TideSpotRepository(
        client = openMeteoClient,
        spotDao = db.spotDao(),
        hourlyDao = db.hourlyMetricDao(),
        fetchLogDao = db.fetchLogDao(),
        hourlyScoreDao = db.hourlyScoreDao(),
        manualObservationDao = db.manualObservationDao(),
        manualTideFitDao = db.manualTideFitDao(),
        scoringDispatcher = Dispatchers.Default,
        // OPT-V11-12（P2/CHG-37）：批量删除/批量更新走单事务
        db = db,
    )

    // ────────────── :feature:map 装配面（DataWiring 适配） ──────────────

    val placeResolver: PlaceResolver = DataPlaceResolver(reverseGeocoder)

    val geocoder: GeocoderApi = DataGeocoder(geocodingClient)

    val waterBodyResolver: WaterBodyResolver =
        DataWaterBodyResolver(waterBodyClassifier) { lat, lon ->
            // CHG-35：§6.9 主判据——确认选点时先探真实海况（true→近岸，false→交由水体探针分湖/陆/海）
            repository.probeMarineHasValue(lat, lon)
        }

    /**
     * CHG-92：确认收藏对话框「重新判定」入口。
     *
     * 与 [waterBodyResolver] 同一判据（真实海况主判 + classifier 内部探针/缓存），唯一差异是
     * `force = true` **跳过判定缓存并覆盖写**——用户刚配好凭据或网络恢复后，不必等 24 h/30 d TTL。
     * 注意：湖/陆目前仍无可用湖掩膜数据源，重判结果可能依旧是 UNKNOWN（§6.9 第 4 级，不是失败）。
     */
    suspend fun reclassifyWaterBody(lat: Double, lon: Double): WaterBodyType =
        waterBodyClassifier.classify(
            lat = lat,
            lon = lon,
            marineHasValue = repository.probeMarineHasValue(lat, lon),
            elevation = null,
            force = true,
        )

    /**
     * CHG-93 v4 存量自愈：判定版本升级后，对历史收藏点批量重判并回写 spot.waterBodyType。
     *
     * 背景：水体判定口径随 JUDGE_VERSION 升级时只改变 classifier 内部缓存键，
     * 不会回写早已落库的 spot.waterBodyType 历史值——导致旧收藏点长期停留在过时的「待判定」。
     * 本方法在版本号提升后首次联网启动时执行一次（离线跳过、不前进版本号，下次联网再补），
     * 跑完写回版本号避免重复。
     *
     * @return 是否执行了重判（true 时调用方应刷新收藏列表）。
     */
    suspend fun reclassifyStaleWaterBodiesIfNeeded(): Boolean {
        val stored = settingsStore.readString(KEY_WATER_CLASSIFY_VERSION)?.toIntOrNull() ?: 0
        if (stored >= WaterBodyClassifier.JUDGE_VERSION) return false
        // 离线不重判、也不前进版本号：避免探针全线失败把已知水体误降级为 UNKNOWN 并钉死。
        if (!isNetworkAvailable()) return false
        val updated = runCatching {
            WaterBodyReclassifier(
                spotDao = db.spotDao(),
                classifier = waterBodyClassifier,
                marineProbe = { lat, lon -> repository.probeMarineHasValue(lat, lon) },
                onWarn = { Log.w(TAG, it) },
            ).run()
        }.getOrElse {
            Log.w(TAG, "水体存量重判异常: $it") // i18n-exempt: 技术日志
            0
        }
        Log.i(
            TAG,
            "水体判定版本升级 v$stored→v${WaterBodyClassifier.JUDGE_VERSION}：重判 $updated 个存量收藏点",
        ) // i18n-exempt: 技术日志
        settingsStore.writeString(KEY_WATER_CLASSIFY_VERSION, WaterBodyClassifier.JUDGE_VERSION.toString())
        return true
    }

    val locationController: LocationController = LocationController(appContext)

    // ────────────── 设置存储（N16 注入点） ──────────────

    val settingsStore: SettingsStore = SharedPreferencesSettingsStore(appContext)

    // ────────────── OPT-V11-05（P1）：收藏列表真预取 ──────────────

    /**
     * 真预取编排器：最近查看 5 条 / TTL 过半 / 全局 6 req/min 令牌 / 并发 ≤2 / 离线零请求；
     * 与手动刷新同一落库路径（`refreshSpotDetail`），失败静默（fetch_log 留痕）。
     */
    val prefetcher: com.tidespot.core.data.repo.DetailPrefetcher =
        com.tidespot.core.data.repo.DetailPrefetcher.from(repository) { isNetworkAvailable() }

    /**
     * P1：设置页开关切换时即时生效——登记/取消后台优选刷新，并对下一次连接热更新
     * （NetOptState 已由 NetOptDns.create 冷加载池；此处负责调度侧）。
     */
    fun applyNetOptSchedule(enabled: Boolean) {
        NetOptScheduler.schedule(appContext, enabled)
        if (enabled) {
            // P2：开启时监听换网并立即触发一次刷新（worker 每次都按最新底图开关选目标域）。
            NetworkChangeMonitor.start(appContext)
            NetOptScheduler.triggerOnNetworkChange(appContext)
        } else {
            NetworkChangeMonitor.stop()
        }
    }

    /** 联网判定（无权限/异常按离线处理；飞行模式 → 零请求）。 */
    fun isNetworkAvailable(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return@runCatching false
        val network = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    companion object {
        private const val TAG = "TideSpotApp"

        /** CHG-25：运行期凭据文件名（App 私有目录；不入库、不打包）。 */
        private const val CREDENTIAL_FILE = "copernicus.properties"

        /** CHG-93 v4：存量水体重判版本标记键（SharedPreferences；< JUDGE_VERSION 时触发一次）。 */
        private const val KEY_WATER_CLASSIFY_VERSION = "water.classify.version"
    }
}

/**
 * [SettingsStore] 的 SharedPreferences 实现（CHG-16⑱ 批次 3 落地）：仅键值读写，
 * 语义（收敛/清洗/默认值）全部在 AppSettings / SettingsLogic 纯函数层。
 */
class SharedPreferencesSettingsStore(context: Context) : SettingsStore {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun readString(key: String): String? = prefs.getString(key, null)

    override fun writeString(key: String, value: String?) {
        prefs.edit().putString(key, value).apply()
    }

    override fun readBoolean(key: String, default: Boolean): Boolean =
        prefs.getBoolean(key, default)

    override fun writeBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    companion object {
        private const val PREFS_NAME = "tidespot.settings"
    }
}
