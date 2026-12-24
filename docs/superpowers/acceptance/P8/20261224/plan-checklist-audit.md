# P0–P9 计划清单逐项深审 · 对照仓库实证（2026-12-24）

> 审计对象：[2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) 全部 55 个 `- [ ]` 复选框（含 P10 验收人 5 项）。
> 审计方式：只读 `grep` / `read` 实盘核对；所有路径与行号均为本次会话在磁盘上直接验证过的事实。未执行任何构建或测试（本任务禁止 `cargo` / `gradlew`）。
> 关联台账：[residual-boundary-audit](../../P9/20261224/residual-boundary-audit.md)、[fail-closed-and-build-matrix](../../P9/20261224/fail-closed-and-build-matrix.md)、[p6-p7-contracts](../../P6/20261224/p6-p7-contracts.md)、[backup-and-session-contracts](backup-and-session-contracts.md)、[updater-background-widget-contracts](updater-background-widget-contracts.md)。

## 一、计划点名测试核对（11 项全部在盘，无缺失）

| # | 计划点名测试 | 阶段 | 磁盘精确位置（文件:行） | 结论 |
|---|---|---|---|---|
| 1 | `stale_result_is_discarded` | P1 | `rust/raven-parsers/src/contract.rs:890` | ✅ 存在 |
| 2 | `write_is_not_replayed` | P1 | `rust/raven-parsers/src/contract.rs:907` | ✅ 存在 |
| 3 | `bad_frame_never_falls_back` | P1 | `rust/raven-parsers/src/contract.rs:961` | ✅ 存在 |
| 4 | `no_room_writer_after_cutover` | P4 | `core/database/src/test/kotlin/com/raven/app/core/database/CutoverDatabaseTest.kt:51` | ✅ 存在 |
| 5 | `raw_response_to_complete_result`（5 组全查） | P5 | 见下表 | ✅ 5 组全有 |
| 6 | `range_ignored_restarts_without_append` | P6 | `core/media/src/androidTest/kotlin/com/raven/app/core/media/download/file/AudioFileDownloadSourceStreamingAndroidTest.kt:138` | ✅ 存在 |
| 7 | `restart_claims_once` | P6 | `core/media/src/test/kotlin/com/raven/app/core/media/download/file/FileDownloadRecoveryContractTest.kt:44` | ✅ 存在 |
| 8 | `stale_player_callback_is_ignored` | P7 | `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackSessionContractTest.kt:28` | ✅ 存在 |
| 9 | `autoplay_keeps_window_mode` | P7 | `feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt:1118` | ✅ 存在 |
| 10 | `media_range_uses_rust` | P7 | `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackSessionContractTest.kt:103` | ✅ 存在 |
| 11 | `search_stale_page_cannot_merge` | P8 | `feature/browse/src/test/kotlin/com/raven/app/feature/browse/StaleSearchPaginationContractTest.kt:27`（同文件 :65 另有 `search_stale_site_switch_pagination_cannot_merge`） | ✅ 存在 |

`raw_response_to_complete_result` 按 5 组站点的在盘分布（armed，`RustContract.setLegacyForbidden(true)`）：

| 组 | 文件（相对仓库根，`sites/<组>/src/test/kotlin/com/raven/app/sites/<组>/`） | class 行号 |
|---|---|---|
| `:sites:audio` | `Asmr100RawResponseToCompleteResultTest.kt` | :30 |
| `:sites:comic` | `MangacopyRawResponseToCompleteResultTest.kt`(:28)、`MangacopyNativePluginFlowTest.kt`(:25)、`RelamanhuaRawResponseToCompleteResultTest.kt`(:19)、`WnacgRawResponseToCompleteResultTest.kt`(:19)、`JmcomicRawResponseToCompleteResultTest.kt`(:17)、`Manwa2RawResponseToCompleteResultTest.kt`(:17)、`HitomiRawResponseToCompleteResultTest.kt`(:13)、`NhentaiRawResponseToCompleteResultTest.kt`(:28)、`EhRawResponseToCompleteResultTest.kt`(:15) | — |
| `:sites:gallery` | `GalleryRawResponseToCompleteResultTest.kt`（CosWives + FoamGirl） | :22 |
| `:sites:novel` | `CopynovelRawResponseToCompleteResultTest.kt`(:31)、`CopynovelNativePluginFlowTest.kt`(:24)、`LinovelibRawResponseToCompleteResultTest.kt`(:21) | — |
| `:sites:video` | `VideoRawResponseToCompleteResultTest.kt`(:20)、`JavGuruRedirectRawResponseTest.kt`(:11) | — |

旁证（非站点模块但同为 armed 契约）：`feature/player/src/test/kotlin/com/raven/app/feature/player/DlsiteRawResponseToCompleteResultTest.kt:10`（op 726）。

**发现的一个计划点名缺口**：计划 P1 点名 `app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt`，**该文件在盘上不存在**（`ls` 证实）。其等价覆盖当前在 JVM：`core/common/src/test/kotlin/com/raven/app/core/common/RustContractNativeTest.kt:15`（握手、坏帧、旧代次、遥测、禁止旧业务模式 7 项）。设备侧无对应文件 → 记入 Batch 29 行动清单。

## 二、P5 冻结 / 退役 / ExHentai 不变量实证

### coserslove / cospie（退役双站）

| 断言要求 | 磁盘证据 |
|---|---|
| `get(id) == null` | `core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/FrozenSiteRegistryTest.kt:40`（`assertNull(registry.get(frozenId))`，frozenId=`RETIRED_COSERSLOVE` :20）；`core/media/src/test/kotlin/com/raven/app/core/media/reader/FrozenSiteGalleryRecordTest.kt:101` |
| `record(id) != null` | `FrozenSiteRegistryTest.kt:41`（`assertEquals(plugin, registry.record(frozenId))`）；`FrozenSiteGalleryRecordTest.kt:102`（`assertNotNull(registry.record(site))`） |
| `RETIRED_HOSTS` 身份 | `core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt:170-171`（`RETIRED_COSERSLOVE to "coserslove.com"`、`COSPIE to "cospie.xyz"`）；`core/model/src/test/kotlin/com/raven/app/core/model/SiteModelsTest.kt:67-68`（`COSPIE.isKnown && isRetired && isFrozen`、`RETIRED_HOSTS[COSPIE]=="cospie.xyz"`）、:87（`RETIRED_COSERSLOVE` 不在 `PHOTO_SITES`）、:132（`FROZEN == [RETIRED_COSERSLOVE, COSPIE]`） |
| 切站面板排除 | `feature/settings/src/test/kotlin/com/raven/app/feature/settings/FrozenSiteCatalogSyncTest.kt:39`（`stale active catalog never replaces or downloads a frozen site`）；`FrozenSiteRegistryTest.kt:44-47`（`allPlugins()` 为空、`size==0`） |
| 跨站搜索 / host 发现 / 链接解析排除 | `FrozenSiteRegistryTest.kt:55-60`（`findForHost`/`findForRequestHost`/`findForMediaHost`/`isRegisteredSiteHost`/`resolveLink`/`forRequest(null,…)` 全部 null）；生产侧 `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteRegistry.kt:73`（注册表强制 `ALL_LIVE + FROZEN`）与 :109（retired → `Unsupported`） |
| 预热排除 | `core/network/src/main/kotlin/com/raven/app/core/network/SiteConnectionWarmer.kt:46`（`if (!siteId.isLive) return`） |
| 历史收藏与离线可读 | `FrozenSiteGalleryRecordTest.kt:97-102`（离线加载 2 页 + 标题断言 + get/record 断言） |
| cospie 账号路由 | `feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccessStateTest.kt:52-56`（frozen 插件走 `SiteAccount` 冻结路由） |

### ExHentai（仅豁免真实授权）

| 断言要求 | 磁盘证据 |
|---|---|
| 无授权访问门槛 | `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt:143`（`exhentai auth gate blocks unauthenticated access and verifies cookies before persisting`：无 Cookie 请求被拦、Cookie 仓库保持为空） |
| 与 E-Hentai 共享路径 / 共享账号 epoch | `EhSitesPluginTest.kt:417`（ex tags 走共享 EHENTAI epoch）、:460（`eh and ex resolve one shared authEpoch`）、:107（descriptors 与 auth mode 契约） |
| 独立域名边界 | `core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt:228-229`（无会话时 ExHentai 仅收 `nw=1` 默认 Cookie，**永不落在 ehgt.org**）、:253-254（clearSite 后仍只有 nw=1） |
| 会话隔离 | `core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteSessionStoreTest.kt:36`（`in-memory session store isolates sites and increments auth epoch monotonically`，EXHENTAI 键独立存取） |
| 403 挑战语义 | `EhSitesPluginTest.kt:531`（`exhentai 403 challenge throws Forbidden`） |

### P5 CSV 状态（base vs update）

- `docs/superpowers/plans/2026-12-21-raven-rust-sites.csv`：41 站（39 活跃 + 2 冻结）；**所有行 `执行结论=未提交`、`独立验收=未验收`**（逐行核对）。
- `docs/superpowers/plans/2026-12-21-raven-rust-capabilities.csv`：共 **1730 数据行 = base 885 + update 845**（csv 解析核对）。
- 「证据」列：base 885/885 全部已填（无 `待提供`）；update 845 行中 839 行仍为 `待提供`。
- 「实际」列（诚实口径）：**base 仅 4 行有实测值**（mangacopy/copynovel「首页与频道」fixture/live/controlled 各行，真机 `OK (1 test)`），其余 **881 行 base 为 `未测`**；update 仅 **6 行实测**（hanime1/mangacopy/copynovel 链接解析真机 v99 signed update 回放），**839 行 `未测`**。即：台账的「已填」是指证据引用（JVM 测试符号），**逐能力的实际执行/引擎/回退三列绝大部分未回填** —— 这是 P5 关闭前的最大台账缺口。

## 三、P0–P9 复选框逐项审计

图例：✅ 已闭环（桌面/JVM/Rust）｜🔶 部分完成（附缺口）｜⏳ 待设备实测（模拟器/平板）｜❌ 尚未完成。
「剩余动作」标注归属：**B29 桌面** = 桌面/OMP 可做；**B29-AVD** = 可在本地模拟器 `RavenAudit34`（API 34 x86_64 + libndk_translation，见 [emulator-evidence](../../P4/20261223/emulator-evidence.md)）执行；**仅平板** = 严格阻塞于物理设备 `25079RPDCC`；**独立验收** = 只能由 P10 验收人执行。

### P0 锁定比较对象和覆盖分母

| 计划项（摘要） | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 记录提交/工作区/工具链/摘要/快照 | ✅ | [baseline.md](../../P0/20261221/baseline.md)、`boundary.csv`（345 行）、`miss-attribution.csv`（99 行）、`nativeRegression.log` | 无（快照已冻结） |
| 逐能力七元组记录与全源集扫描 | ✅ | 同上 `boundary.csv` 345 行 + [platform-bridges](../../P0/20261222/platform-bridges.md)（16 桥→现 11 规则） | 无 |
| 新增 `boundary_detects_hidden_execution` 扫描器负例自测 | ✅ | `tools/plugin-bench/check-rust-boundary.ps1:1005-1009`（`boundary_detects_hidden_execution PASSED/FAILED`）；`-SelfTest` 通过记录见 [build-matrix-and-boundary-audit](../../P9/20261224/build-matrix-and-boundary-audit.md) | 无 |
| CSV 展开 39 活跃 + 2 冻结 | ✅ | `plans/2026-12-21-raven-rust-sites.csv`（41 行）+ `capabilities.csv`（1730 行） | B29 桌面：把 base 881 行「实际/执行引擎/是否回退」由 nativeRegression/coverage 输出回填 |
| 迁移前基线分档跑通、失败不预填通过 | ✅ | `nativeRegression.log` + baseline.md 三档构建参数 | 无 |

### P1 JNI 契约、取消与可观测性

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 三契约测试先行 | ✅ | `contract.rs:890/907/961`；JVM 镜像 `RustContractNativeTest.kt:15`（7 项） | B29 桌面（可选）：补设备侧 androidTest 版本（见行动清单 #2） |
| V2 握手与明确结果集 | ✅ | `contract.rs` `VERSION=2`、Ok/Empty/…/ProtocolError 全集；[contract.md](../../P1/20261221/contract.md) | 无 |
| 写幂等 / 取消下沉 / 大文件分块 | 🔶 | 契约层 `FileJournal`、`cancel(requestId)`、协作式中断已落（contract.md）；**真实网络/下载流的取消下沉仅 P3/P6 部分覆盖**（contract.md「尚未完成」明示） | B29 桌面：P6 下载流取消下沉随 P6 状态机迁移推进 |
| 遥测 + 禁止旧业务模式 + 负例验证仪表 | 🔶 | `setLegacyForbiddenV2/legacyViolationV2/legacyCountsV2` 已落，armed 测试全站铺开；**遥测按操作号聚合、未记录调用方来源标签**（contract.md 明示）；重试观测未做 | B29 桌面：补来源标签或在台账明示豁免理由（行动清单 #1） |
| 保留可选构建、双跑规则、移除 V1 隐式业务回退 | 🔶 | `-Praven.rustPlugins=false` 回退构建可跑（`app/build.gradle.kts:79-81` 默认 true）；全仓 `kotlin_fallback=0`；**V1 帧仍为生产传输路径之一**（openV1），隐式业务回退已清但帧协议未退役 | B29 桌面：随 P9 收尾决定 V1 帧退役窗口 |

### P2 插件独立更新与原生代码分发

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 扩展 5 测试 + `installed_update_cannot_reintroduce_kotlin` | ✅ | `feature/settings/src/test/.../SiteCatalogSyncerTest.kt:459`（驼峰等价名 `installedUpdateCannotReintroduceKotlin`）；`FrozenSiteCatalogSyncTest.kt:39`；`app/src/test/.../SiteBaseAssetsContractTest.kt:26/31`；`app/src/androidTest/.../SiteIsolationTest.kt`、`WorkPluginIsolationTest.kt` 均在盘 | 无 |
| Rust 引擎随宿主分发、签名规则包受限解释 | ✅ | engine 声明强制执行（声明 rust-rules 无加载器即拒包）；`tools/site-canary/.../SiteBase.kt:37`（`rustRule`）；rust-rules op 262/264 端到端 + schema v3 双签（[p5-armed-and-update](../../P5/20261224/p5-armed-and-update.md)） | 无 |
| 本地通道：真规则更新/拒篡改/原子切换/回滚，覆盖重启离线旧客户端 | ✅ | [device-update-evidence.md](../../P2/20261221/device-update-evidence.md)（真机 `OK (1 test)`）；`SiteCatalogUpdateAndroidTest` 平板 v99 signed update 回放 + 篡改拒绝 + 重启恢复（2026-12-24） | B29-AVD：扩站重放（行动清单 #9） |
| 独立更新能力不缩水、旧 DEX 仅过渡 | ✅ | [update-inventory.md](../../P2/20261221/update-inventory.md)；`minHostVersion` 主机门槛用例 `SiteCatalogSyncerTest.kt:413` | 无 |
| 记录包来源/版本/摘要/引擎；基础包-only 设备受控更新 | ✅ | `SiteCatalogUpdateAndroidTest` 回放记录 + `-Praven.testInstalledBase` 基础包路径 | 无 |

### P3 Rust 实际联网

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 扩展 3 测试 + `transport_owner_by_request_kind` / `copy_route_isolated_across_redirects` | ✅ | `core/network/src/test/.../TransportOwnershipTest.kt:33`、`:90`；`NativeSiteExchangeTest.kt`（59 个测试函数，含 :1126 `rangeResponsesStayWithTheOldClient`）；设备侧 [device-evidence](../../P3/20261222/device-evidence.md) | 无 |
| 共享连接池/TLS/代理/重定向/流式/解压/重试 | ✅ | [HANDOFF.md](../../../../HANDOFF.md) P3 表（桌面证据逐项）+ [media-streaming](../../P3/20261224/media-streaming.md)（IMAGE/MEDIA/Range 流式，平板 `OK (2 tests)`/`OK (3 tests)`） | 无 |
| 16 类传输逐项核对 + 清点隐藏连接 + WebView 不做常规业务 | 🔶 | [transport-ownership-checklist](../../P3/20261222/transport-ownership-checklist.md)（16 类判定）；`java_network` 降至 12；**签名源、Cookie 会话、WebView 登录链路、LAN 仍走 OkHttp**（residual audit B 类 4 条 WebView） | B29 桌面：行动清单 #5（A 类 6 条）；WebView 登录替代设计需先出方案 |
| 直连默认关、仅两站 HTTPS 443 许可表、VPN 下其他站跟随 | 🔶 | `CopyDirectRouteGuardTest.kt`、`CopyDirectNetworkTest.kt` 在盘；平板 `splitRoutingAndCovers -e ravenVerifyCopyDirect true` 通过（2026-12-22）；**VPN 环境对照未做** | 仅平板/AVD：VPN 开启下其他站点路由对照（AVD 可初步覆盖并标注「模拟器」） |
| DNS/套接字绑定同一非 VPN 网络；开关/Wi-Fi/移动/断连矩阵 | 🔶 | `Ipv4FirstDnsTest.kt`、`HostPacerTest.kt`（JVM）；**真实网络切换、VPN 断连、并发封面矩阵待设备** | 仅平板（部分 AVD 可覆盖） |
| 拷贝双站对 v1.1.15 基础包 fixture+live 全链对照 | ✅ | [device-evidence](../../P3/20261222/device-evidence.md)：fixture `equal|2`、live `populated`；`LiveJourney` mangacopy 全链 ok、copynovel `novel|ok`；CSV base 4 行回填 | B29 桌面：relamanhua 其余链路与其余站点链路（归 P5 大盘） |
| 网络读取取消/中断/限流/超时分类 + 确定性故障注入 | 🔶 | `ReadFailureClassificationTest.kt` 在盘；**「历史两次中断证据不足」的确定性故障注入补做未完成** | B29 桌面：在 `NativeSiteExchangeTest` 增补注入用例 |

### P4 Rust 独占数据库与偏好

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 三命名测试 + 暴露 Room 依赖路径 | ✅ | `NativeLibraryDatabaseTest.kt:665`（rollback）、`:673`（power_loss）；`RavenDatabaseMigrationTest.kt:468`（androidTest power_loss）；`PersonalDataRetentionRoomTest.kt:376`（androidTest rollback）；`CutoverDatabaseTest.kt:51` | 无 |
| Rust SQLite 驱动 / v20 35 实体逐项核对 / 各 ABI | ✅ | [sqlite-driver-check](../../P4/20261222/sqlite-driver-check.md)、[rust-schema-bootstrap](../../P4/20261224/rust-schema-bootstrap.md)（op 566 v1→v20）、平板 `PlatformSqliteProbeAndroidTest` | 无 |
| 连接生命周期/绑定/事务/单写入方，禁双写 | ✅ | [connection-layer](../../P4/20261222/connection-layer.md)；平板 `RoomRustWriteComparisonAndroidTest OK (7 tests)`、`Room never opened` 日志（[rust-reads-room-closed](../../P4/20261224/rust-reads-room-closed.md)） | B29 桌面：`room_write` 11 条兼容入口退场（行动清单 #3） |
| 维护窗口阻止写入/WAL checkpoint/原子切换/强杀重启可重复 | 🔶 | `DatabaseCutover` + `maintenanceWindow` + 平板 cutover drill（`SWITCHED resumed=true`）；**迁移前/中/后三阶段强杀进程的可重复矩阵未逐项落证** | B29-AVD：三阶段强杀 drill（一次性测试库）；平板复跑 |
| 71 固定键 + 2 动态键偏好迁移、一次性可重入导入 | 🔶 | `prefs_store=1`（仅 `SettingsDataStore.kt:163` 旧数据导入工厂）；`SwitchablePreferencesDataStoreTest` 在盘 | B29 桌面：导入完成态验证后退出旧模式（行动清单 #4） |
| 回退演练（切换后新增收藏/进度经旧栈读回） | ✅ | `CutoverDatabaseTest` 9 项 + 2026-12-23 步骤 6 演练（`:core:database:nativeRegression` 218 项通过，[tablet-evidence](../../P4/20261223/tablet-evidence.md)） | 无 |

### P5 五组站点逐能力收口

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 每项 SPI 逐能力测试，未测不得填「不适用」 | 🔶 | 见上文 CSV 节：base 885 证据全填但 **「实际」881 行未测**；update 839/845 未回放 | B29 桌面回填 base 实测列；update 回放见行动清单 #9 |
| 旧提取器禁用下 `raw_response_to_complete_result` | ✅ | 5 组 13+ 文件 armed 全有（第一节表）；`check-site-coverage.ps1 -Fixtures -Strict` `Fixtures covered=19/19` | 无 |
| 站点清单唯一来源、共享分页/请求头/DOM/错误模型 | ✅ | `SiteRegistry.kt:73`（强制 `ALL_LIVE+FROZEN`）、`SiteBootstrap.kt:117`（插件序断言）；`R/sites.rs` 增量替换；运行时无第二份站点名单 | 无 |
| ExHentai 豁免边界（门槛/共享路径/域与会话隔离） | ✅ | 第二节 ExHentai 表全部命中；线上探测按 `-SkipExHentai` 跳过、未以 EH 实测冒充 | 独立验收：P10 复核豁免精确范围 |
| coserslove/cospie 退役不变量 | ✅ | 第二节退役表全部命中 | 无 |
| 分组复跑 + CSV 证据 + 19 种操作 35 次未返回针对性回归 | 🔶 | `allMissing=2`（仅 op 262 共享协议与历史单测 op 186）、19/19 追踪 op `0 Missing/0 Rejected`（residual audit）；**update 侧 CSV 待真机签名包重放** | 行动清单 #9/#10 |

### P6 下载、文件与后台任务

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 扩展 3 androidTest + 2 命名测试 + 三处杀进程终止检查 | 🔶 | 两个命名测试在盘（第一节表）；`VideoDownloadQueueAndroidTest` 平板 `OK (2 tests)`、`CompletedDownloadPlaybackAndroidTest` 平板通过；**下载一半/校验后/改名后杀进程三处终止矩阵未落证**（p6-p7-contracts 明示待真机） | 仅平板（部分可 AVD）：三处杀进程 drill |
| Rust 持久化下载状态机（唯一执行者/去重/断点/限速） | 🔶 | op 727 重试与唤醒调度已迁 Rust，`service_retry=4`（仅 WorkManager 平台桥）；**队列状态机、恢复、校验、清理仍由 Kotlin `DownloadCoordinator` 等决定**（p6-p7-contracts 边界说明） | B29 桌面：队列状态机决策逐项下沉 Rust（P6 主线） |
| 确定性响应矩阵（206/200/416/ETag/截断/路径/空间/SAF/损坏图） | 🔶 | [p6-p7-contracts](../../P6/20261224/p6-p7-contracts.md) P6 矩阵逐项落位（`gallery_download.rs` 3 缺陷已修）；**SAF 撤权、写入中磁盘满、真机完整性待实测** | 仅平板（`DownloadSpacePrecheckTest` 已锁零空间注入） |
| 隔离目录重启续传/队列优先级/离线可读可播 | 🔶 | `CompletedDownloadPlaybackAndroidTest` 平板通过（离线进入播放页）；**续传文件摘要、取消后无旧写入待真机** | 仅平板 |

### P7 播放、阅读、投屏和媒体服务

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 3 命名测试 + 扩展 NativeMediaCommands/NativeSource | ✅ | 第一节表 3 项全在盘；`NativeSourceAndroidTest` 平板 `3/3`（对齐断言后）；`NativeMediaCommandsAndroidTest` 在盘（含 `imageAuditRejectsTruncation…`、`interruptedHandoffReleasesRealMediaSessionAndPlayerListener`） | 无 |
| Rust 决定播放队列/音轨/恢复/源切换/缓存/进度/预取/投屏 | 🔶 | `media/{audio_playback,lifecycle,service,stall,stream}.rs`、`reading.rs` 决策单测在盘（p6-p7-contracts P7 矩阵 32 处引用）；**播放器内部默认 HTTP/缓存/自动重试绕回检查、Media3 真实执行待验** | B29 桌面：Media3 内部 HTTP 源核对；仅平板：真实焦点/PiP/锁屏 |
| 在线/拖动/离线/转音频/PiP/投屏断开/阅读/小说恢复 + 单会话 + 不全屏 | ⏳ | 桌面确定性矩阵已落（32 处引用 + `autoplay_keeps_window_mode`）；**真实 Media3、PiP 进出、锁屏控制、投屏断开续播全部待平板**（residual audit「P6/P7 手动检查」4 项未勾） | 仅平板：residual audit 已列 4 条手动清单 |

### P8 全仓剩余业务清零

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 浏览与片库固定输入输出 + `search_stale_page_cannot_merge` + Rust 管数据 | 🔶 | 命名测试 + 切站变体在盘（`:27`/`:65`）；`BrowseMediaSorting`/`SearchRules`/`GalleryCandidates` 回退已清（第九/十批）；**ViewModel/调度层映射仍未全部下沉** | B29 桌面：browse 域 22 仓储逐个回填 P0 归属 |
| 备份与账号（BackupCodec/SessionVault/恢复决策迁移） | 🔶 | [backup-and-session-contracts](backup-and-session-contracts.md) 全表落位（`database/backup.rs` 506/508/509 + 三 JVM 测试类在盘）；**历史客户端实物备份文件、Keystore 真机验证、Room 回滚中断注入待设备** | 仅平板（系统文件选择器/Keystore 流程） |
| 更新和后台（RavenUpdater/SiteCatalogSyncer/Worker/Widget 失败测试） | 🔶 | [updater-background-widget-contracts](updater-background-widget-contracts.md) 13 行台账 + 5 项 Worker 契约（[maintenance-worker-contract](maintenance-worker-contract.md)）；**WorkManager 唯一周期调度去重、真实 APK 安装交接、微件桌面重启渲染待设备** | 仅平板（清单已列 3 条） |
| 逐个复核 VM/Repo/UseCase/Service/Worker/Receiver/Provider + 词库/局域网/图片/设备偏好 | 🔶 | residual audit 29 条逐项台账（java_network 12、room_write 11、service_retry 4、prefs_store 1、native_load_fallback 1）；**未清零** | 行动清单 #3/#4/#5/#6 |

### P9 普通构建切换与旧路径退出

| 计划项 | 状态 | 实证 | 剩余动作 |
|---|---|---|---|
| 构建矩阵：不传参数即走 Rust；其他 ABI 不减面 | 🔶 | `app/build.gradle.kts:79-81` 默认 true；零参数 Debug/Release 仅 `arm64-v8a`（[default-rust-build-switch](../../P9/20261224/default-rust-build-switch.md)）；CI action 已接；**armeabi-v7a/x86 等其他 ABI 未逐项解决；Release 12/20 旧包缺 .so 待重建核验**（fail-closed doc） | B29 桌面：Release 重建核验（行动清单 #8）；ABI 决策记录 |
| 旧对照测试改造、对照包不进生产 | 🔶 | `RustCommitNotifier` 已移入 `app/src/androidTest`；DEX 对照边界保留测试源集；**Room 实体/兼容桥仍在生产（room_write 11）** | 行动清单 #3 |
| 隔离构建缺库/错 ABI/坏协议报错；禁用旧业务全通过 | 🔶 | `RustCoreStartupVerifier` fail-closed + 6 项单测 + `RustContractNativeTest` 负例；**独立测试包移除 .so 的设备启动失败验证未做**（fail-closed doc「边界与待验项」） | B29-AVD：移除 .so 负例（行动清单 #7） |
| 生产移除旧业务/隐式回退/反射入口，未归类为零 | 🔶 | `kotlin_fallback=0`、`kotlin_preparse=0` 双零（第 23 批起稳守）；**残余 29 条**（native_load_fallback 1 处 `RustParsers.kt:52` 旧调用未清） | 行动清单 #3/#4/#5/#6 |
| 文档更新 + 完整候选构建 + 无指标 Debug 冒烟 | 🔶 | HANDOFF/HANDOFF 详版/各 acceptance 持续更新；R8 冒烟 2m26s 通过；**Release 变体专属代码验证范围未记录** | B29 桌面：Release 重建后补验证范围说明 |

### P10 独立验收（计划第 302–308 行 5 项）

| 计划项 | 状态 |
|---|---|
| 验收人对照 P0 快照审查全部生产源集、正反路径 | ❌ 未开始 / 未验收 |
| 独立构建、重跑 A–D 与 P1–P8 新增用例、负例验证统计 | ❌ 未开始 / 未验收 |
| 核对 39 活跃站 + 2 冻结站 + ExHentai 精确豁免 | ❌ 未开始 / 未验收 |
| 数据库升级回退/分流/取消读断/媒体重启/崩溃隐私 | ❌ 未开始 / 未验收 |
| 五项自查复核并出独立意见 | ❌ 未开始 / 未验收 |

## 四、Batch 29 优先行动清单（非平板缺口，按杠杆率排序）

1. **【B29 桌面】P1 遥测来源标签**：`contract.rs` Telemetry 无调用方来源标签（P1 contract.md 明示缺口）。补 `source` 字段进遥测帧，或在 P1 台账写明豁免理由与复验口径。
2. **【B29 桌面→AVD】补齐计划点名缺失的 `NativeBoundaryAndroidTest.kt`**：`app/src/androidTest` 下不存在该文件；把 `RustContractNativeTest.kt`（现为 JVM）的 7 项契约以 androidTest 形式落 app 模块，供 `RavenAudit34` 与平板复跑。
3. **【B29 桌面】`room_write` 11 条退场**：`NativeRoomTransaction.kt:34`、`NativeWriter.kt:323/327`、`RavenDatabase.kt:195`、`RavenDatabaseSeed.kt:8/15`、`NativeSchemaMigration.kt:26`、`LibrarySearchIndex.kt:21/32/33/34`（residual audit 逐行台账）迁 Rust 事务或移入测试源集。
4. **【B29 桌面】`prefs_store=1` 退出**：`SettingsDataStore.kt:163` 导入标记/重启幂等/失败恢复验证后移除旧工厂（residual audit 退出条件原文）。
5. **【B29 桌面】`java_network` A 类 8 条迁 Rust**：`RavenOkHttpPool.kt:43/67`、`SignedOriginNetwork.kt:77/85/86`、`ExternalPublicHttp.kt:74`、`CanaryHttpClient.kt:41/138`；WebView 4 条（`GalleryUnlockActivity`、`SiteAuthSession.kt:71`、`WebViewChallengeHtmlTransport.kt:277`）先出登录链路替代设计再迁。
6. **【B29 桌面】`service_retry=4` 平台桥登记**：核对 `RavenBackgroundMaintenanceWorker.kt:97`、`GalleryRetryWakeupWorker.kt:70/71` 只执行 op 727 决策后登记 `rust-boundary-allowlist.json`。
7. **【B29-AVD】fail-closed 设备负例**：独立测试包移除 `libraven_parsers.so`，验证启动在 Koin 前抛 `RustCoreStartupException`（fail-closed doc 待验项；AVD 即可执行，标注「模拟器」）。
8. **【B29 桌面】Release 变体重建核验**：现存 12 月 20 日 Release 包缺 `libraven_parsers.so`，重建并核对唯一 `lib/arm64-v8a` 条目 + R8 冒烟，补记录 Release 专属验证范围（需协调者执行 gradlew）。
9. **【B29-AVD】P5 update 侧 CSV 回放扩站**：`SiteCatalogUpdateAndroidTest` 已在 AVD 通过（`emulator-SiteCatalogUpdate.txt`）；按签名 update 包逐站重放并回填 CSV，优先拷贝双站余 58 行与已覆盖 9 站。
10. **【B29 桌面】P5 base「实际/执行引擎/是否回退」881 行回填**：由 `:nativeRegression` + `check-site-coverage.ps1 -Fixtures -Strict` 的逐 op 输出批量生成回填，消除台账「证据已填但实际未测」的表里差。
11. **【B29 桌面】P3 确定性故障注入补做**：针对「历史两次中断证据不足」，在 `NativeSiteExchangeTest` 增补半截正文/重置连接注入用例（计划 P3 第 7 项明示要求）。

**严格阻塞于平板 `25079RPDCC` 或独立验收人、不得由 AVD 抵扣的项**：P6 三处杀进程与 SAF 撤权/磁盘满实测、P7 Media3/PiP/锁屏/投屏 4 条手动清单、P8 真实 APK 安装交接与微件 launcher 渲染、P3 VPN 真网对照、P2 独立更新扩站真机回归，以及 P10 全部 5 项（执行者不得代签）。

## 五、P10 诚实声明

**P10 独立验收状态：❌ 未开始 / 未验收。**
四项全局结论（业务全部 Rust、Kotlin 仅 UI、功能与用户数据、性能收益）在 `docs/superpowers/plans/2026-12-21-raven-rust-core.md` P10 表与 [residual-boundary-audit](../../P9/20261224/residual-boundary-audit.md) 中均为「未验收」。本审计为执行者侧自查，**执行者不得也不会在本文件签署任何验收结论**；`sites.csv` 41 行的「独立验收」列全部保持「未验收」，`capabilities.csv` 的独立验收列不存在已填行。独立验收只能由验收人独立构建、独立复跑 A–D 与 P1–P8 用例后签署。
