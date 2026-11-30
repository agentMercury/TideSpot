# 水体类型「待判定（UNKNOWN）」排查存档

> 归档日期：2026-11-30　｜　触发：用户反馈部分收藏点水体类型显示「待判定」
> 状态：**已排查、结论明确，暂不开发**（用户要求先存档，继续网络优化任务）。后续若要根治，从此文接。

## 1. 现象
收藏点中内陆/城市点水体类型显示「待判定」（`WaterBodyType.UNKNOWN` → `ts_water_body_unknown`）。
香港海点正常判为 `NEARSHORE`。

## 2. 判定逻辑（现状）
`WaterBodyClassifier.decide`：
- `marineHasValue == true` → `NEARSHORE`
- `lakeProbe == true` → `INLAND_WATER`；`lakeProbe == false` → `LAND`
- 否则 → `UNKNOWN`（待判定）

`classify()` 在 `marineHasValue == null` 或 `probe == null` 时 `lakeProbe = null` → `UNKNOWN`。
`JUDGE_VERSION = 3`；`classify(force = true)` 用于「重新判定」，跳过缓存立即重判。

## 3. 两层根因
1. **凭据缺失**（已解决）：未配 Copernicus 凭据 → `probe == null`（`AppGraph`: `probe = stored?.let { OstiaLakeProbe(...) }`）→ 内陆点一律 `UNKNOWN`。
   - 已用 `cm账号.txt`（michael2106 / OceanData!2026Sg）配置到设备 `files/copernicus.properties`，token 实测 200 有效，设置页显示「已配置」，探针已启用。
2. **图层选错**（未解决，根治点）：`OstiaLakeProbe` 用的 Copernicus 图层是**全球 SST（海表温度）**，不是湖泊掩膜（源码 CHG-92 注释已写明）。配了账号也只是让「有明显水温的大湖」判出内陆水体，无法区分普通城市点。

## 4. 实测证据（真 token + WMTS GetFeatureInfo，z=7，图层 SST.../analysed_sst）
| 点 | value |
|---|---|
| 青海湖 / 太湖 / 洪泽湖 / 巢湖 / 微山湖 / 呼伦湖 / 博斯腾湖 | 有值 277.8 / 285.0 / 284.1 / 285.6 / 281.9 / 273.6 / 279.5 |
| 香港海域 / 南海深海 | 有值 296.7 / 300.4 |
| 鄱阳湖面（多点 29.0–29.3,116.2–116.3）/ 洞庭湖面（多点） | 全 null |
| 用户三点：鄱阳县城 28.992,116.668 / 体育西 23.131,113.322 / 环球贸易中心 23.099,113.338 | 全 null（z7、z8 均 null） |
| 天安门 / 人民广场 / 广州塔（陆地） | 全 null |

结论：海洋必有值（温度）、部分大湖有值，鄱阳湖/洞庭湖（云覆盖/时效）与城市点全 null → **SST 图层无法可靠区分湖/陆**。
另测 Photon 反查：湖面多返回空、拿不到 `water` 类型标签；Nominatim 当前环境访问被拦。

## 5. 根治路线（待选型）
1. **换/加真正静态水体掩膜**：OSM 水体多边形 / ESA WorldCover / JRC Global Surface Water 离线掩膜。精度最高、彻底；需新增数据源+判定逻辑+升 `JUDGE_VERSION`，工程量最大。
2. **SST 保留做温度校验 + 另加 OSM 水体查询**：点选时查是否落在 OSM `natural=water` 多边形内。**注意工程红线禁 overpass 域名**，需换通道（Nominatim/Polygon 索引）并先确认 app 端可访问。
3. **暂不追求湖/陆精确区分**：仅把「待判定」文案改得更准确（如「内陆水体（未细判）」），话术兜底，不做真判定。

## 6. 关联源码
- `core/data/.../water/OstiaLakeProbe.kt`（图层常量 `OSTIA_LAYER` 在 `TideSpotUrls`）
- `core/data/.../water/WaterBodyClassifier.kt`（`decide` / `classify` / `JUDGE_VERSION`）
- `app/.../AppGraph.kt`（probe 装配；`reclassifyWaterBody` @ ~line193）
- UI：`core/ui/.../titles/WaterBodyTabTitles.kt`、`core/ui/.../res/values/strings.xml`（`ts_water_body_unknown`）
