# NetOpt（应用内 DNS 优选）P3 A/B 实测评估

> 结论先行：**在测试环境下 DNS 优选没有带来延迟收益，反而在部分主机的 IPv6 直连上更慢。**
> 因此 netopt 维持「**实验性、默认关闭（opt-in）**」定位，**不设为默认开启**。
> 本文是 P3「量化门槛」的取证记录，供将来在新网络/新区域复测或决定是否保留该模块。

- 日期：2026-11-30
- 分支：`feat/netopt-app-dns`（P0–P2 已实现，默认关，零基线影响）
- 设备：AAK-AN00（Android，麒麟/华为；1272×2800）
- 构建：debug APK（P2 代码，临时加审计日志测完即回退；见文末「取证方法」）

---

## 1. 测什么、怎么算「值」

netopt 的假设是：**应用内自建 DoH 解析 + 主动探测打分 + 优选 IPv4 IP 池**，
比系统 DNS 选出的解析结果更快、更稳。

量化门槛（预设）：

| 指标 | 门槛（预期收益需满足） |
|---|---|
| 业务请求起步延迟（TTFB） | 优选池 IP 相比系统解析 **至少快 10%** |
| DNS 解析本身 | 系统解析若已 < 5ms，则无可优化空间 |
| 失败切换 / 崩溃 | 0 崩溃；池空/异常必须回落系统 |

---

## 2. 方法（同机、同网、同时刻、交错采样）

在同一台手机、同一网络下，对同一业务 URL 用两种方式各打 8 次，取 **p50**：

- **DEFAULT（系统解析）**：`curl https://host/` —— 用系统 DNS 选出的地址（常为运营商优选，含 IPv6）。
- **PINNED（优选池 IP）**：`curl --resolve host:443:<池内 IPv4> https://host/` —— 强制用 netopt 池里的 IPv4。

对照组与实验组交错打点，抵消时间漂移。测的是 TTFB（`time_starttransfer`，含 DNS+TCP+TLS+首字节）。

> 说明：DoH 解析本身（2–5s/主机）在 App 内完成，不在请求关键路径上，故下表 TTFB 不含 DoH；
> 但 App 的实际启动路径确实要先跑这一步才能预热池，这点在 §4 计入成本。

---

## 3. 结果

### 3.1 蜂窝网（移动数据，Wi-Fi 关闭）

| 主机 | 系统解析地址 | DEFAULT p50 | PINNED p50 | 优选池变化 |
|---|---|---|
| api.open-meteo.com | 51.81.167.44（IPv4） | **649 ms** | 677 ms | **+4.3%（更慢）** |
| marine-api.open-meteo.com | IPv6 `2a0a:4cc0:…` | **1000 ms** | 1280 ms（IPv4 152.53.84.37） | **+28%（明显更慢）** |

### 3.2 Wi-Fi（CMCC-5G，移动数据关闭）

| 主机 | 系统解析地址 | DEFAULT p50 | PINNED p50 | 优选池变化 |
|---|---|---|
| api.open-meteo.com | 51.81.167.44（IPv4） | **654 ms** | 652 ms | ≈ 0% |
| marine-api.open-meteo.com | IPv6 `2a0a:4cc0:…` | **968 ms** | 1310 ms（IPv4 152.53.84.37） | **+35%（明显更慢）** |

### 3.3 解析耗时

- 系统 DNS 解析：`time_namelookup` **≈ 1.2 ms**（运营商本地缓存命中）。
- 应用内 DoH 竞速解析：单主机 **2–5 s**（阿里/腾讯/Cloudflare/Google 多端点竞速）。

---

## 4. 结论

1. **DNS 不是瓶颈。** 系统解析 ~1ms，即便换成「最快」的自建 DoH，也省不出东西；反而 DoH 本身要 2–5s。
2. **钉死 IPv4 普遍更慢。** `marine-api` 的系统 IPv6 直连在两张网都更快（-28% / -35%）；
   被优选池里的 IPv4 反超系统解析。原因是运营商 IPv6 回程/对等优于这些 VPS 的公网 IPv4。
3. **api.open-meteo.com 二者相当**（+4% / 0%），没有收益也没有明显损失 —— 但也没有理由为它付出 DoH 成本。
4. **失败切换/稳定性 OK**：换网（Wi-Fi↔蜂窝）时 `NetworkChangeMonitor` 在去抖窗口内（数秒）正确触发一次性刷新，
   全程 **0 崩溃**；池空/异常均回落系统解析。

**净结论：在测试覆盖的网络与主机上，netopt 带来的延迟是 0 收益乃至负收益。
不应默认开启。**

---

## 5. 决策与后续

- **保持默认关闭**（`settings.netOptDnsEnabled=false` 为出厂默认），保留为「实验/设置项」，
  供愿意尝试的用户 opt-in；不做默认开启、不投入进一步 P3 打磨（三网长跑/量化门槛已达负结论）。
- 若要将来重估，需满足新前提：① 所在网络系统 DNS 明显慢或不可靠（如部分劣化回程、DNS 被劫持/污染）；
  ② 候选 IP 与系统同族（IPv4 vs IPv4、IPv6 vs IPv6）比较，避免族间不可比；③ 用 App 内 `NetOptMetrics` 命中率佐证。
- 代码保持 P0–P2 现状（`feat/netopt-app-dns`），不改默认值。

---

## 6. 取证方法（可复现）

App 内临时加审计日志（测完已回退，仓库无残留）：

- `CustomDns`：命中/回落时打印 host 与实际使用的 IP 列表。
- `NetOptWorker`：打印 `includeBasemap/hosts/prevPoolHosts` 与总耗时。
- `NetworkChangeMonitor`：打印 onAvailable/onLost 与去抖后触发时刻。
- `PoolOptimizer`：打印每主机探测结果、排序 top-K，以及「池内最优 vs 系统解析」同刻对照（`AB` 行）。

系统侧对照：`adb shell curl --max-time … -w '%{time_namelookup} %{time_starttransfer} %{remote_ip}'`，
PINNED 组用 `--resolve host:443:<池内 IP>`。8 次交错取 p50。
