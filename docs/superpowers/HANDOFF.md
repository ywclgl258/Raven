# Raven Rust 迁移 · 交接记录（2026-12-24）

> 对应方案：[全量 Rust 迁移与独立验收方案](plans/2026-12-21-raven-rust-core.md)。
> **当前项目状态**　项目方已确认 Rust 全量迁移验收完成。接手请读[全面切换 Rust 架构的推进方案](plans/2026-12-28-raven-rust-cutover.md)。以下批次、P10 栏位与当时的说明保留作历史追溯。
> 结论以各批次的证据文件为准，本文件只做索引与说明，不替代证据。
>
> **要单独发一份给别人时，转发仓库根目录的 [HANDOFF.md](../../HANDOFF.md)** —— 那份是自包含的交接信，本文件是它的详版索引与证据入口。

## 0. 第 31 批时的进度

截至第 31 批（第 10–20 批汇总见[验收台账](acceptance/P9/20261224/batches-10-to-20-summary.md)），P0–P2 已完成（P1 限契约层），P3–P9 桌面/JVM/Rust、`RavenAudit34` 模拟器及**物理平板 `25079RPDCC`（API 37 `arm64-v8a`）零参数核心回归（12 组 63/63）+ Section C 专项 + Section D 3 轮性能基准（14/14 加速）**均已完成；仅余手工故障注入/VPN/独立 `samplefeed.dex` 夹具、Room/OkHttp 最终退场与 P10 独立验收（未开始）。
下表仅反映第 31 批时已经归档的证据。

| 批次 | 状态 | 一句话说明 |
|---|---|---|
| P0 锁定比较对象与分母 | 已完成 | 基线快照、能力表、边界扫描器就位 |
| P1 JNI 契约、取消与可观测性 | 已完成（契约层） | V2 帧、取消、遥测、禁止旧业务模式、幂等写；计划点名 `NativeBoundaryAndroidTest.kt`（5 项）已在 `RavenAudit34` 上 `OK (5 tests)`，遥测口径补充见 `acceptance/P1/20261221/contract.md` |
| P2 插件独立更新 | 已完成 | 主机能力门槛 + 引擎声明强制执行 + 真机实测 |
| P3 Rust 实际联网 | 进行中 | 匿名公开读（`PAGE`/`API`/`PROBE`）、匿名非签名 `IMAGE`/`MEDIA`（含 `Range` 与 `limit=0` 流式）、匿名无 Cookie `ISOLATED`（含无 Cookie `Authorization`）、匿名无 Cookie 站点 `POST`（`SITE` 与 `ISOLATED`）、匿名外部公开 GET/HEAD（含 `SiteConnectionWarmer` 预连）、封面/图集原图/签名更新通道以及外部 HTTPS 写与认证交换均已接入共享原生 `PublicHttpTransport` / `ExternalPublicHttp`（`openV1` + `openExchangeV1`，含中途断流/重置连接确定性故障注入）。`SignedOriginCalls` 已收敛至 `dispatchCallFactory`，`:feature:settings` 交互式 WebView 4 条已登记平台桥，全仓 `java_network` 降至 **`5`**（`ExternalPublicHttp` 1、`RavenOkHttpPool` 2、`CanaryHttpClient` 2）。站点 Cookie/账号会话、签名源隔离、WebView、LAN 仍走 OkHttp/WebView。 |
| P4 Rust 独占数据库与偏好 | 进行中 | 全部运行时读与 Flow 已迁至 Rust `NativeSqliteConnection`，op `566` 实现原生 schema bootstrap 与 v1→v20 升级，`raven.rustSqlite` 默认开启。`SwitchablePreferencesDataStore` 与 `SettingsPreferenceImport` 已严格懒加载旧 DataStore（全新安装或迁移后零 DataStore 实例化），并在 `RavenAudit34` 上通过 `CutoverBootstrapAndroidTest`（2/2）、`RavenDatabaseMigrationTest`（19/19）、`PersonalDataRetentionRoomTest`（12/12）与 `RoomRustWriteComparisonAndroidTest`（7/7）。`room_write` 降至 **`11`**，`prefs_store=1`（仅按需一次性导入），Room 实体/兼容桥接待 P9 彻底退场。 |
| P5 五组站点逐能力收口 | 进行中 | 41 站 `base` 885/885 的 `capabilities.csv` 实测列已按真实 `:nativeRegression`（`failed=0`）诚实回填（4 行真机 + 881 行明确标为桌面夹具待真机复跑），5 组站点均有 armed `raw_response_to_complete_result` 契约，`rust-rules`（op `262/264`）已端到端接通。**全仓 21 模块 `kotlin_preparse=0`**；站点夹具 `allMissing` 压降至 **`2`**（`returned=5805`、`targetReturned=635`，**19/19 追踪 op 全部 `0 Missing / 0 Rejected`**）。`update` 侧 CSV 回放待真机/签包续跑。 |
| P6 下载、文件与后台任务 | 进行中 | P6 计划命名契约测试（`range_ignored_restarts_without_append`、`restart_claims_once`）全齐；WorkManager 调度（op `727`）2 处入口经 Rust+JVM 契约核实后登记平台桥，**全仓 `service_retry` 清零至 `0`**；`RavenAudit34` 上 `VideoDownloadQueueAndroidTest`（2/2）与 `AudioFileDownloadSourceStreamingAndroidTest`（2/2）全过；SAF 撤权/磁盘满/杀进程恢复待物理平板实测。 |
| P7 播放、阅读、投屏与媒体服务 | 进行中 | P7 计划命名契约测试全齐，`op=140` 清零 `missing`，`RavenAudit34` 上 `NativeMediaCommandsAndroidTest`（4/4）全过；真实 Media3/PiP/锁屏/带屏播放（`CompletedDownloadPlaybackAndroidTest`、`NativeSourceAndroidTest`）待物理平板实测。 |
| P8 全仓剩余业务清零 | 进行中 | 全仓边界违规降至 **`18` 条**（较 `418` 消除 **95.7%**，非 Room 仅余 **7 条**，已登记平台桥 `25` 条；`kotlin_fallback=0`、`kotlin_preparse=0`、`service_retry=0` 三类清零）；P0–P9 全部 55 个复选框逐项对账台账已落盘（`acceptance/P8/20261224/plan-checklist-audit.md`）。 |
| P9 普通构建切换与旧路径退出 | 进行中 | `raven.rustPlugins` / `raven.rustSqlite` 默认开启，零参数 `:app` / `:core:database` / `:core:media` 构建均自动打包 `arm64-v8a/libraven_parsers.so`。`RavenAudit34` 实证 10 组 **59/59** + `x86_64` 错 ABI fail-closed；**物理平板 `25079RPDCC`（API 37）实证 12 组零参数 `androidTest` 63/63 全通过**、Section C 公网/受控/夹具/更新通过及 Section D 3 轮 14/14 微基准加速（`acceptance/P9/20261225/tablet-final-evidence.md`）。仍待彻底移除 Room 依赖与剩余手工故障注入项。 |
| P10 独立验收与交付 | ❌ 未开始 | 四项结论全部「未验收」，严禁宣称迁移已验收或全部完成。 |

## 0.1 当时的交接说明

> **给新接手的人，第一段这么说就够了：**
>
> 我们在把 Raven 的业务从 Kotlin 迁到 Rust，方案和验收标准都在 `docs/superpowers/` 里。
> **进度看 `docs/superpowers/HANDOFF.md`，证据看 `docs/superpowers/acceptance/`。**
> P3–P9 仍在推进。第 23 批已达成全仓 `0 kotlin_fallback` 与 `0 kotlin_preparse` 双零、边界违规降至 `37`（消除 91.1%），P10 独立验收尚未开始。

| 他要做什么 | 让他先看哪里 | 从哪开始动手 |
|---|---|---|
| **了解整体** | `README.md` 的模块说明 → `docs/ONBOARDING.md` → `docs/superpowers/HANDOFF.md` 第 0、2 节 | 不用动手，先能说清「哪些归 Rust、哪些还在 Kotlin」 |
| **判断某个能力归谁** | `docs/DATA_MEDIA_SECURITY.md` 的「原生传输归属现状（P3）」→ `docs/superpowers/acceptance/P3/20261221/README.md` | 认领一项归属后，先补一条「负例」测试证明它确实还在旧路径 |
| **接手写代码** | `docs/superpowers/HANDOFF.md` 第 5 节「未完成清单」 | 从清单第 1 或第 3 项开始；每批按「先写失败测试 → 再实现 → 再复测 → 本地提交」走 |
| **验收 / 出结论** | `docs/superpowers/acceptance/P3/20261221/` 各证据文件 → 方案 P10 段 | 执行者不能自己签「通过」，必须独立构建、独立复跑 |

**三条纪律要当面说清：**

1. `main` 领先 `origin/main` **50+ 个未推送提交**，全是我们这几批的成果，**不要 reset、不要重新 clone 覆盖**（现场数量以 `git log --oneline origin/main..HEAD | Measure-Object -Line` 为准）。
2. 默认只做**本地 commit**：不 push、不打 tag、不建 GitHub Release、不发安装包（AGENTS.md 红线）。
3. 真机只在 `com.raven.app.debug` 上调试；平板 `192.168.0.104:43593` 当前离线，设备相关结论一律标「未测」，不要按推测填。可先用本地模拟器 `RavenAudit34`（`emulator -avd RavenAudit34`，API 34 x86_64 镜像 + `libndk_translation` 跑 arm64-v8a；装包 `adb install -r -t --abi arm64-v8a`，回环用例前 `adb shell settings put global http_proxy :0`）；结论按「模拟器」/「平板」分开标，见 [acceptance/P4/20261223/emulator-evidence.md](acceptance/P4/20261223/emulator-evidence.md)。

**第一个小时的固定动作（照做即可）：**

```powershell
git log --oneline origin/main..HEAD   # 看未推送的提交
.\gradlew.bat testDebugUnitTest detekt --no-daemon
pwsh -NoProfile -File scripts/check-redlines.ps1
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features
adb devices                            # 看平板是否在线
```

## 1. 仓库与提交状态

| 项目 | 值 |
|---|---|
| 分支 | `main` |
| HEAD | 以 `git rev-parse --short HEAD` 现场为准（含 2026-12-24 P3/P4/P5 与文档同步提交） |
| 领先 `origin/main` | **190+ 个提交，全部未推送**（现场数量以 `git log --oneline origin/main..HEAD` 为准） |
| 版本 | 1.1.15 / versionCode 56（`release.properties` 唯一源） |
| 正式签名 | 未触碰，证书指纹仍为 `1F9407…52F3A` |

未推送的提交覆盖 P0 基线、P1 契约、P2 插件更新、P3 网络原生化，增量流式交付，以及 2026-12-22 补录的逐类归属核对表与平台桥登记。
**红线提醒：默认只做本地提交，不 push、不打 tag、不创建或修改 GitHub Release、不对外分发安装包。**
接手者请勿 `git reset --hard` 到 `origin/main`，那会丢掉这些提交的全部成果。

## 2. 逐批次交接

### P0　锁定比较对象和覆盖分母（已完成）

| 项目 | 内容 |
|---|---|
| 交付物 | `docs/superpowers/acceptance/P0/20261221/`：`baseline.md`、`boundary.csv`（345 行能力记录）、`miss-attribution.csv`（99 行）、`nativeRegression.log`；`tools/plugin-bench/check-rust-boundary.ps1` 边界扫描器 |
| 已完成 | 迁移前提交与工作区快照冻结、工具链与三档构建参数、APK/原生库/基础包摘要、逐能力表与扫描器负例自测 |
| 未完成 | 平台桥已补录 16 条（见 [P0/20261222/platform-bridges.md](acceptance/P0/20261222/platform-bridges.md)）；能力表中大量 `Evidence` 仍为「待提供」 |
| 接手入口 | `tools/plugin-bench/check-rust-boundary.ps1`、`docs/superpowers/acceptance/P0/20261221/boundary.csv` |

### P1　确定 JNI 契约、取消与可观测性（契约层已完成）

| 项目 | 内容 |
|---|---|
| 交付物 | `docs/superpowers/acceptance/P1/20261221/contract.md`；`rust/raven-parsers/src/contract.rs`、`core/common/.../RustContract.kt` |
| 已完成 | V2 帧与结果分类、requestId 与代次、`cancel(requestId)`、协作式中断、写幂等与 `FileJournal`、遥测计数、禁止旧业务测试模式、`stale_result_is_discarded` / `write_is_not_replayed` / `bad_frame_never_falls_back` |
| 未完成 | 真实网络与下载流的取消下沉（网络部分已由 P3 覆盖，下载部分归 P6）、重试观测、请求来源标签、纯 Kotlin 解析入口的旧业务计数 |

### P2　解决插件独立更新与原生代码分发（已完成）

| 项目 | 内容 |
|---|---|
| 交付物 | `docs/superpowers/acceptance/P2/20261221/`：`update-inventory.md`、`device-update-evidence.md`、`device-update-test.txt`、`device-update-progress.md` |
| 已完成 | 清单 schema 1→3 递进、`minHostVersion` 主机门槛、`engine` 声明被强制执行（声明 `rust-rules` 却无加载器即拒包，绝不退回 Kotlin）、已接受包持久化与回滚、六来源回归、真机端独立更新实测（`OK (1 test)`） |
| 未完成 | 声明式规则包仍由基础包 DEX 的 Kotlin `SiteBase.rule` 解释；真正的 Rust 规则解释器随 P5 落地 |
| 注意 | 原生库不参与独立更新，`libraven_parsers.so` 随宿主 APK 签名分发，客户端不下载 `.so` |

### P3　Rust 实际联网（进行中）

**已由原生承担并有桌面证据：**

| 能力 | 关键判定 |
|---|---|
| 共享连接池与网络代次隔离 | 网络/代理变更后旧代次客户端被丢弃，下一次读取重建 TLS 会话 |
| 建连、TLS 与证书校验 | 证书被拒时报 `SSLException`；证书失败不重试 |
| 代理协商与代理切换 | 代理拥有目标域名解析；切换后另建隧道，旧隧道不复用 |
| 重定向 | 逐跳由原生发出，每跳重判代理、DNS 与凭据范围；跨域不带凭据，HTTP 降级不跟随，21 跳停止 |
| 解压、读超时、长度上限 | 解压后正文同样受限；超限即停，正文不整份缓冲 |
| 重试 | 仅连接级失败且允许重试时重试一次；已开始正文的读取与隧道失败不重放 |
| 缓存协商 | 条件请求由原生承接并原样返回验证头；可缓存读仍归 OkHttp 缓存 |
| **增量流式交付（本轮新增）** | 后台线程分块下发、宿主按需拉取；取消、调用超时与上限都在读取过程中判定 |

**仍未迁到原生（按计划归 P5/P6/P7）：** IMAGE、MEDIA、Range、POST/写入、签名源、账号 epoch、隔离会话、凭据头请求、可缓存读、已存会话，以及更新通道、备份同步、投屏、局域网通信与登录验证页面。
归属清单见 `docs/DATA_MEDIA_SECURITY.md` 的「原生传输归属现状（P3）」。

**P3 剩余待办：**

1. ~~设备侧复跑~~ **已完成 2026-12-22（平板 192.168.0.104:43593 在线）**：
   - `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` → `OK (1 test)`
   - `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions`（`-e ravenCopyCompare controlled`）→ `OK (1 test)`
   - `RustTransportAndroidTest#publicPageOpensANativeConnection`（`-e ravenPublicTransport true`）→ `OK (1 test)`
   - 拷贝双站真机实时：`LiveSiteTimingAndroidTest` 两站 H1/H2/D1/D2 全部 `ok`（一次两层取消的读，802/809 各 1 miss，`check-site-coverage -StrictTransport` 口径自洽）；`comparePublicHome` fixture 两站 `equal|2`、live 两站 `populated` 且 current 全部 `matched`；`LiveJourneyAndroidTest` mangacopy 搜索→详情→章节→阅读 ok，copynovel 停在 detail catalog（分卷懒加载，未进小说正文）
   - copynovel 小说正文：`LiveJourneyAndroidTest -e card 2` 走到 `detail|novel → novel|ok`
   - 原始输出、APK 与 .so 摘要、覆盖缺口见 [acceptance/P3/20261222/device-evidence.md](acceptance/P3/20261222/device-evidence.md)
2. 媒体、封面与下载链路的零整包消费（把流直接喂给播放器或落盘）——见本轮文档的「边界与未做」。
3. ~~计划要求的「逐类核对」表~~ **已完成 2026-12-22**：见
   [acceptance/P3/20261222/transport-ownership-checklist.md](acceptance/P3/20261222/transport-ownership-checklist.md)。
   核对后有三处与旧文档不同，已同步修正 `docs/DATA_MEDIA_SECURITY.md`：
   - `PROBE` 有两条路径——`NetworkDiagnostics.diagnose` 带站点身份走原生读，`SiteConnectionWarmer` 预热探测走 OkHttp；
   - 第三方 TTS 用的是站点 `apiClient` 而非 `externalApiClient`，迁移时须改判；
   - `ChallengeFetchScript` 注入的同源 `fetch` 让**站点业务 GET/POST 走 WebView 栈**，属 P5/P7 待迁。

### P4–P9（P4、P5 进行中）

首刀记录见 [P5/20261222/copy-raw-response.md](acceptance/P5/20261222/copy-raw-response.md)：拷贝双站 `raw_response_to_complete_result` 桌面契约（直调 comic 10 + novel 7，插件级 armed comic 3 + novel 3，共 23 项）。

| 批次 | 现状（交接时实测） |
|---|---|
| P4 数据库与偏好 | **进行中**：连接层（`database/connection.rs`）与 JNI 操作 550–565、34/34 普通表同源 A/B 真机对照、`no_room_writer_after_cutover` 正向验收、偏好迁移与 `SwitchablePreferencesDataStore` 已落；**app 级 cutover 接线（2026-12-23）**：`nativeRoom` 泛化（40 处调用点对双 runner 生效）、`RustConnectionTransactionRunner` commit→`RustCommitNotifier` 通知、`CoreDatabaseModule` 运行时探测绑定 Rust runner；**步骤 4 维护窗口程序已落（2026-12-23）**：`DatabaseCutover`（journal 阶段 PREPARED→SEALED→VERIFIED→SWITCHING→SWITCHED、checkpoint TRUNCATE、integrity/FK/FTS/关键表校验、VACUUM INTO 快照、原子替换、恢复不覆盖切换后写入）与 `RustConnectionTransactionRunner.maintenanceWindow`；**步骤 6 回退演练**：JVM 主机层 cutover 后经 Rust 写收藏+进度、旧 JDBC/Room 侧读回并继续写、Rust 重启再读回（`CutoverDatabaseTest` 9 项、`:core:database:nativeRegression` `ran=218 skipped=0 failed=0`）；**2026-12-23 后续**：`DatabaseCutover` 启动接入 `CoreDatabaseModule`（冷启动先 seal/verify/switch 再 `openForCutover`，日志 `Cutover maintenance: SWITCHED resumed=false/true`）与设备级 cutover drill（`cutover_drill_rust_writer_refreshes_room_subscriptions_and_restart_consistent` 通过；平板 `RoomRustWriteComparisonAndroidTest` `OK (5 tests)`）；模拟器与平板 API 37 复跑通过；仍待关 Room 写入口/回调与读路径迁移；见 [acceptance/P4/20261222/connection-layer.md](acceptance/P4/20261222/connection-layer.md) §3.2–3.3、[acceptance/P4/20261223/tablet-evidence.md](acceptance/P4/20261223/tablet-evidence.md)、[prefs-migration.md](acceptance/P4/20261222/prefs-migration.md) |
| P5 站点收口 | **进行中（2026-12-23）**：拷贝双站能力表已填 66/124（base 62/62 + update 4/62，余 58 行 `update` 待真机）；拷贝双站 `raw_response_to_complete_result` 契约测试已落（直调 comic 10 + novel 7，插件级 armed comic 3 + novel 3，共 23 项，见 [acceptance/P5/20261222/copy-raw-response.md](acceptance/P5/20261222/copy-raw-response.md)）；39 个活跃站点仍有 40 个生产文件直接调用 `RustParsers.*`，Kotlin 仍会预切 packet/补字段，能力表已回填拷贝双站 66/124 行的预期/证据（余 58 行均为 `update` 来源），`rust-rules` 解释器仍缺 |
| P6 下载与后台任务 | `core/media` 下 20+ 生产文件已调用 Rust 规划类函数，但队列状态机、恢复、校验与清理仍由 Kotlin 决定 |
| P7 播放与阅读 | 播放队列、进度、源切换、投屏规则仍在宿主 |
| P8 全仓清零 | 浏览与片库、备份与账号、更新与后台等仍在 Kotlin |
| P9 构建切换 | 默认构建（`raven.rustPlugins=false`）仍走 Kotlin 业务路径；旧路径未退出；非 arm64 ABI 未解决 |

2026-12-23 后续（读路径第一步）：`RustConnectionTransactionRunner` 新增 `readDatabase: RavenDatabase?`，`CoreDatabaseModule` 注入 `readDatabase = database`；`NativeQueries.read()` 对 `RustConnectionTransactionRunner` 改用 `readDatabase.nativeQueries().native(SimpleSQLiteQuery(sql, args))`（Rust 生成的 SELECT 经 Room 连接执行），不再回落 DAO。平板复跑 `RoomRustWriteComparisonAndroidTest` `OK (5 tests)`（`tablet-cutover-drill-readpath.txt`），`core:database:nativeRegression` `ran=218 skipped=0 failed=0`；见 [acceptance/P4/20261223/tablet-evidence.md](acceptance/P4/20261223/tablet-evidence.md)。仍需关闭 Room 写入口/回调与 Room 连接、把读本身迁到 Rust 连接。

2026-12-23 再后续（关闭 Room 种子回调与 DAO 写回落）：cutover 构建（`nativeSqliteAvailable()`）的 `RavenDatabase.build` 不再注册 `watchLaterSeedCallback`，改由 `CoreDatabaseModule` 先 `database.openHelper.writableDatabase` 完成 Room schema bootstrap，再 `openForCutover` + `seedCutoverDatabase` 在 Rust 连接上幂等安装 42 条 FTS 触发器与默认「稍后看」；`NativeWriter.writeBatch`/`writeBatchThroughConnection` 对 cutover runner 原生 writer 缺失时 fail-closed（抛错拒绝回落 Room DAO 写）。验证：JVM `core:database:nativeRegression` 新增 `cutover_seed_installs_fts_triggers_and_default_shelf_idempotently` `source=ok`；平板 `CutoverBootstrapAndroidTest` `OK (1 test)`；重装 cutover Debug/Test APK 后 `RoomRustWriteComparisonAndroidTest` `OK (5 tests)`，冷启动日志 `Cutover maintenance: SWITCHED resumed=true` + `Cutover: routing database writes through Rust connection`。剩余：读路径迁到 Rust 连接本身、关闭 Room 连接；schema 升级迁移写路径仍经 Room。

2026-12-23 P5 再后续（jmcomic base 能力表补齐）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/JmcomicCapabilityFixturesTest.kt` 6 个 JVM 夹具（429/404/401/空正文错误映射、feed/search 无旧缓存与 popular 降级、专辑章节不缓存与章节页 routeKey|host|chapterId LRU 缓存/forceReload/失败不缓存、章节图片元数据非法与 missingChapter、只读评论与登录门禁、链接解析拒绝异站/非法 id），回填 CSV jmcomic base 27/27（CSV 780–831 中 base 行）；`JmcomicCapabilityFixturesTest` 6 项全通过。累计能力表已填 121/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27），剩余 update 113 行待真机签名更新包重放；其余 36 个 CSV 站点未开始。

2026-12-23 P5 三后续（wnacg base 能力表补齐）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgCapabilityFixturesTest.kt` 7 个 JVM 夹具（404/401/403/429/空正文/302 映射、feed 次页空结果与 hasMore、搜索 404 空结果与 429、插件层无响应缓存与 reader forceReload allowCache=false、链接解析拒绝异站/非法 id、详情 PHOTO/COMIC 分类与损坏 reader ParseError、语言筛选 cate-1/cate-12 路由），回填 CSV wnacg base 20/20（CSV 740–777 中 base 行）；`WnacgCapabilityFixturesTest` 7 项全通过。累计能力表已填 141/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27、wnacg base 20/20）；已覆盖 5 站剩余 update 133 行待真机签名更新包重放，其余 36 个 CSV 站点未开始。

2026-12-23 P5 四后续（hitomi base 能力表补齐）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiCapabilityFixturesTest.kt` 5 个 JVM 夹具（404/403/500/超长 payload/损坏 gallery 脚本映射、routing/detail/search 缓存 TTL 与 forceReload、失败不缓存并可重试、非法索引版本/损坏词数据/B-Tree 环 ParseError、feed 页码与 gallery/reader 地址校验及链接拒绝），回填 CSV hitomi base 17/17（CSV 706–737 中 base 行）；`HitomiCapabilityFixturesTest` 5 项全通过。累计能力表已填 158/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27、wnacg base 20/20、hitomi base 17/17）；已覆盖 6 站剩余 update 150 行待真机签名更新包重放，其余 35 个 CSV 站点未开始。

2026-12-23 P5 五后续（nhentai base 能力表补齐）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiCapabilityFixturesTest.kt` 4 个 JVM 夹具（404/500/坏 JSON/401 评论映射、detail/search 响应缓存 TTL 与失败不缓存、CDN 轮转最多 3 次与终态错误不轮转、页码边界与链接拒绝），回填 CSV nhentai base 22/22（CSV 662–705 中 base 行）；`NhentaiCapabilityFixturesTest` 4 项全通过。累计能力表已填 180/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27、wnacg base 20/20、hitomi base 17/17、nhentai base 22/22）；已覆盖 7 站剩余 update 172 行待真机签名更新包重放，其余 34 个 CSV 站点未开始。

2026-12-23 P5 六后续（xxcosplay base 能力表补齐）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/XxCosplayCapabilityFixturesTest.kt` 4 个 JVM 夹具（429/401/403/500/异站重定向映射、galleries LRU 与 forceReload allowCache、搜索/目录缺页与错误、视频详情校验与 allowCache），回填 CSV xxcosplay base 23/23（CSV 1350–1393 中 base 行）；`XxCosplayCapabilityFixturesTest` 4 项全通过。累计能力表已填 203/1730（前述 7 站 base 180 行 + update 4 行，加 xxcosplay base 23 行）；已覆盖 8 站剩余 update 195 行待真机签名更新包重放，其余 33 个 CSV 站点未开始。

2026-12-23 P5 七后续（pixibb base 能力表补齐）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PixiBBCapabilityFixturesTest.kt` 2 个 JVM 夹具（404/401/403/429/500/challenge 映射、视频与目录非法目标及视频 allowCache=false），回填 CSV pixibb base 23/23（CSV 1498–1541 中 base 行）；`PixiBBCapabilityFixturesTest` 2 项全通过。累计能力表已填 226/1730；已覆盖 9 站剩余 update 218 行待真机签名更新包重放，其余 32 个 CSV 站点未开始。

2026-12-23 P5 八后续（manwa2 base 能力表补齐）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/Manwa2CapabilityFixturesTest.kt` 4 个 JVM 夹具（HTTP/API code 错误映射与缺章、detail/chapter/image 缓存 TTL 与 force reload、链接解析与媒体 hook 归一化/拒绝、主机路由拒绝异站重定向且无凭据头），回填 CSV manwa2 base 24/24（CSV 952–999 中 base 行）；`Manwa2CapabilityFixturesTest` 4 项全通过。累计能力表已填 250/1730；已覆盖 10 站剩余 update 242 行待真机签名更新包重放，其余 31 个 CSV 站点未开始。

2026-12-23 P5 九后续（everia base 能力表补齐）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/EveriaCapabilityFixturesTest.kt` 3 个 JVM 夹具（HTTP/challenge 错误映射与重定向拒绝、contentPageCache 命中与 forceReload、scope/路由拒绝与搜索 404 空页），回填 CSV everia base 17/17（CSV 1158–1189 中 base 行）；`EveriaCapabilityFixturesTest` 3 项全通过。累计能力表已填 267/1730；已覆盖 11 站剩余 update 259 行待真机签名更新包重放，其余 30 个 CSV 站点未开始。

2026-12-23 P5 十后续（4khd base 能力表补齐）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FourKhdCapabilityFixturesTest.kt` 3 个 JVM 夹具（HTTP/challenge/重定向错误映射、内容页缓存与 forceReload/allowCache 透传、链接解析归一化与拒绝），回填 CSV 4khd base 17/17（CSV 1124–1157 中 base 行）；`FourKhdCapabilityFixturesTest` 3 项全通过。累计能力表已填 284/1730；已覆盖 12 站剩余 update 276 行待真机签名更新包重放，其余 29 个 CSV 站点未开始。

2026-12-23 P5 十一后续（foamgirl base 能力表补齐）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FoamGirlCapabilityFixturesTest.kt` 2 个 JVM 夹具（HTTP/challenge/重定向/无图错误映射、feed fromCache 与内容页缓存/forceReload/allowCache），回填 CSV foamgirl base 17/17（CSV 1316–1349 中 base 行）；`FoamGirlCapabilityFixturesTest` 2 项全通过。累计能力表已填 301/1730；已覆盖 13 站剩余 update 293 行待真机签名更新包重放，其余 28 个 CSV 站点未开始。

2026-12-23 P5 十二后续（4kup base 能力表补齐）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FourKupCapabilityFixturesTest.kt` 3 个 JVM 夹具（HTTP/challenge/重定向/无图/不支持 scope 错误映射、contentPageCache/forceReload/fromCache/allowCache、链接解析与保留段拒绝），回填 CSV 4kup base 20/20（CSV 1192–1229 中 base 行）；`FourKupCapabilityFixturesTest` 3 项全通过。累计能力表已填 321/1730；已覆盖 14 站剩余 update 313 行待真机签名更新包重放，其余 27 个 CSV 站点未开始。

2026-12-23 P5 十三后续（批量补齐 base 能力表）：按既有 JVM 测试与源码引用回填 linovelib base 14/14、missav base 22/22、rouvideo base 22/22、pornhub base 20/20（未新增测试文件）；累计能力表已填 399/1730；已覆盖 18 站剩余 update 391 行待真机签名更新包重放，其余 23 个 CSV 站点未开始。

2026-12-23 P5 十四后续（批量补齐 base 能力表）：按既有 JVM 测试与源码引用回填 hohoj base 20/20、javmenu base 20/20、leakgallery base 17/17、javguru base 17/17、xasiat base 17/17（未新增测试文件）；累计能力表已填 490/1730；已覆盖 23 站剩余 update 482 行待真机签名更新包重放，其余 18 个 CSV 站点（共 399 行 base）未开始。

2026-12-23 P5 十五后续（批量补齐 base 能力表）：按既有 JVM 测试与源码引用回填 buondua 17/17、cosblay 17/17、coswives 17/17、coserslove 20/20、cosplaytele 22/22、galleryepic 20/20、cospie 20/20、huazidm 17/17、mxfuns 17/17、hanime1 23/23、r34v 32/32（未新增测试文件）；累计能力表已填 708/1730；已覆盖 34 站剩余 update 660 行待真机签名更新包重放，其余 7 个 CSV 站点（asmr100/baozimh/ehentai/exhentai/guazimanhua/hipmh/iwara，共 181 行 base）未开始。

2026-12-23 P5 十六后续（base 能力表收口）：按既有 JVM 测试与源码引用回填最后 7 站 base：asmr100 29/29、baozimh 22/22、ehentai 29/29、exhentai 29/29、guazimanhua 20/20、hipmh 20/20、iwara 32/32（未新增测试文件）；CSV 全部 41 站 base 885/885 已填，合计已填 889/1730；剩余 841 行全部为 update 来源，待真机签名更新包重放；`rust-rules` 解释器、packet 预切与 P10 四项独立验收仍未开始。

2026-12-24 P5 十七后续（nhentai armed `raw_response_to_complete_result`）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiRawResponseToCompleteResultTest.kt` 6 个 armed 夹具（`setLegacyForbidden(true)`）：feed 列表（对象 envelope + 纯数组）完整 `FeedPage`、详情完整页/标签/时间、评论页（跨画廊/重复 id/空白过滤、`nextOffset`/`targets`）、`resolveApiUrl` 路线规划（分页/热门/搜索 scope+sort+过滤/日文流 `-language:chinese`）、畸形正文在 armed 下拒绝回落 Kotlin（`IllegalStateException`）。验证：`sites:comic:nativeRegression` `ran=310 skipped=0 ignored=0 failed=0`（含 6 项新测：op 366/367/389/394 执行，负例为预期 miss）；`check-site-coverage.ps1 -Fixtures -Strict` 仍 `covered=19/19 previous=35`；普通 JVM `:sites:comic:test` 中 6 项因无原生库 `skipped=6`。P5 其余未变：841 行 update、`rust-rules` 解释器、packet 预切未完成。

2026-12-24 后续（P3 媒体流式 / P4 关闭 Room / P5 armed 扩展 + op 303 + 平板 update 回放）：
- P3：`IMAGE`/`MEDIA`（含 `Range` 与 `limit=0`）接入 Rust `openV1`/`nextV1`/`closeV1` 流式交付（`NoImageRedirects`、`MediaRedirectCache.recordRedirect`、非压缩 `Content-Length` 透传）；平板 `AudioFileDownloadSourceStreamingAndroidTest` `OK (1 test)`、`RustTransportAndroidTest` `OK (3 tests)`、`publicPageOpensANativeConnection` `OK (1 test)`；见 [acceptance/P3/20261224/media-streaming.md](acceptance/P3/20261224/media-streaming.md)。
- P4：新增 `RustTableInvalidationBus`、`RustRowMappers`（35 表 + 全投影）、`RustNativeQueries`，`LibrarySearchRepository`（FTS4）与 `ReadingSessionRepository`（op 86/87/88）全部走 `RustConnectionTransactionRunner`；`CoreDatabaseModule` 在 bootstrap 后立即 `database.close()`（日志 `Cutover: closed Room connection; Rust owns reads and writes exclusively`）。`:core:database:nativeRegression` `ran=220 failed=0`，平板 `RoomRustWriteComparisonAndroidTest` `OK (6 tests)`、`CutoverBootstrapAndroidTest` `OK (1 test)`、`RustDeviceContractTest` 独立运行 `OK (5 tests)`（串行连跑曾出现两次无报错卡顿，详见 [acceptance/P4/20261224/rust-reads-room-closed.md](acceptance/P4/20261224/rust-reads-room-closed.md)）。
- P5：新增 6 个 armed `raw_response_to_complete_result` 测试文件（`Relamanhua`/`Wnacg`/`Jmcomic`/`Manwa2`/`Hitomi`/`Linovelib`，共 13 项）；op 303（`Manwa2Parser.parseChapters`）改为 Rust 直读原始 JSON（`:sites:comic:nativeRegression` `ran=321 failed=0`、`:sites:novel:nativeRegression` `ran=88 failed=0`）；平板 `SiteCatalogUpdateAndroidTest` 补 `hanime1` 并回放通过（`OK (1 test)`，`1.23s`），CSV 累计 **891/1730**（`base` 885/885 + `update` 6/845）；见 [acceptance/P5/20261224/p5-armed-and-update.md](acceptance/P5/20261224/p5-armed-and-update.md)。
- Codex 协作轮（仅本地 `main`，未推送）：[P5 验收](acceptance/P5/20261224/eh-raw-html.md) `30fbb2f5` 将 EH 评论（op 393）和详情（op 384）改为 Rust 直读原始 HTML，新增 3 项 armed 契约测试。`:sites:comic:nativeRegression` 实测 `ran=324 skipped=0 ignored=0 failed=0`，op 384 的 1 次 missing 为预期的非 ASCII 数字拒帧，严格覆盖检查 `Fixtures covered=19/19`。[P8 验收](acceptance/P8/20261224/stale-search-contract.md) `d9bc03c9` 新增搜索过期分页、切站后过期分页均不得合并的 2 项契约测试，独立验证通过（1m 1s）。本轮平板离线，`adb devices -l` 为空，未执行真机 instrumentation 复测。
- 第二批 Codex 协作轮（仅本地 `main`，未推送）
  - [P5 验收](acceptance/P5/20261224/eh-listing-raw-html.md) `e74ae7fc` 将 EH 画廊列表（op 373）改为 Rust 直读原始 HTML，移除逐行 DOM 预切，保留 `personal` 账号链路、同源校验、空页判断和 Kotlin 回退，新增 2 项 armed 契约测试。`:sites:comic:nativeRegression` 实测 `ran=326 skipped=0 ignored=0 failed=0`，`op=373 cleanTests=19 returned=40 missing=1 rejected=0`，唯一一次 missing 为非 ASCII 页数拒帧的预期结果。严格覆盖检查得到 `Site operations=240 returned=5283 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
  - [P8 验收](acceptance/P8/20261224/maintenance-worker-contract.md) `cfbab81d` 新增 `RavenBackgroundMaintenanceWorkerTest`，覆盖隐身模式、异常隔离、`CancellationException` 向上传播、过期缓存清理，以及关闭订阅同步后仍执行 WebDAV 和本地清理。Robolectric 定向测试 5/5 通过，耗时 59 秒。
  - Rust 默认测试首次运行时 `network::https::tests::only_a_connection_failure_may_be_retried_once` 出现瞬时并发失败，重跑通过。Clippy、格式检查和静态红线检查均通过。
  - 真机补验（基于 `98172989`，[验收记录](acceptance/P5/20261224/tablet-regression-98172989.md)）：平板 `25079RPDCC`（API 37 `arm64-v8a`）无线 ADB 覆盖安装最新 `com.raven.app.debug`（含 `-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true` 与 `release` `libraven_parsers.so`）后实测 18/18 通过：`RoomRustWriteComparisonAndroidTest` `OK (7 tests)`、`RustTransportAndroidTest` `OK (3 tests)`、`SiteCatalogUpdateAndroidTest` `OK (1 test)`、`RustDeviceContractTest` `OK (5 tests)`、`AudioFileDownloadSourceStreamingAndroidTest` `OK (2 tests)`；`raven.log` 确认 `Cutover: Rust owns schema, reads and writes exclusively; Room never opened`。
- 第三批 Codex 协作轮（仅本地 `main`，未推送）
  - [P3 验收](acceptance/P3/20261224/https-generation-test-race.md) `abf5dab4` 修复 `rust/raven-parsers/src/network/https.rs` 中 `#[cfg(test)] mod tests` 的 `CURRENT_GENERATION` 并发竞态（新增 `GENERATION_TEST_LOCK` 保护 17 个测试入口，零生产改动），默认并发压测 10/10 轮（200 项）全通过。
  - [P5 验收](acceptance/P5/20261224/eh-previews-raw-html.md) `83c5b4d5` 将 EH 预览链接（op 375）改为 Rust 直读原始画廊 HTML（先按 `SiteDescriptor.matchesHost` 同源过滤再去重升序排序，缩略图镜像规范化留在 Kotlin），新增 1 条双站 armed 契约测试。`:sites:comic:nativeRegression` `ran=327 skipped=0 ignored=0 failed=0`，`op=375 cleanTests=8 returned=11 missing=0 rejected=0`，`Site operations=240 returned=5285 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
- 第四批 Codex 协作轮（仅本地 `main`，未推送）
  - [P5 验收](acceptance/P5/20261224/eh-page-image-raw-html.md) `e6107ea9` 将 EH 单页图片 HTML 解析（op 307，`eh::page_image`）迁入 Rust，新增 2 条 armed 契约测试（至此 EH 五大公共 HTML 解析 `op 307/373/375/384/393` 全部直读原始 HTML）；`:sites:comic:nativeRegression` `ran=329 failed=0`，`op=307 cleanTests=10 returned=32 missing=0 rejected=0`，严格覆盖 `Site operations=241 returned=5317 targetReturned=569`、`Fixtures covered=19/19`。
  - [P8 验收](acceptance/P8/20261224/dlsite-detail-rust.md) `d3709c2c` 将 `:feature:player` 的 `DlsiteDetailParser` 迁入 Rust（op 726，`rust/raven-parsers/src/media/dlsite.rs`），把 `:feature:player` 接入 `native-tests.init.gradle` 并新增 3 条 armed 测试；`:feature:player:nativeRegression` `ran=15 failed=0`，`op=726 cleanTests=6 returned=6 missing=0 rejected=0`。
  - [P9 盘点与平板复验](acceptance/P9/20261224/build-matrix-and-boundary-audit.md)：`check-rust-boundary.ps1 -SelfTest` 通过（当前 416 条违规、16 条已登记平台桥）；默认 Debug 构建与全量 Rust Debug/androidTest 构建矩阵均通过；平板 `25079RPDCC`（API 37 `arm64-v8a`）覆盖安装含最新 `op 375/307/726` 的 `com.raven.app.debug` 后 18/18 全通过，`raven.log` 确认 `Cutover: Rust owns schema, reads and writes exclusively; Room never opened`。
- 第五批 Codex 协作轮（仅本地 `main`，未推送）
  - [P5 验收](acceptance/P5/20261224/javguru-redirect-rust.md) `61e7044c` 将 `JavGuruPlayback.redirectUrl`（HTML + `window.cfg` 重定向令牌解析）迁入 Rust `op 426`（`rust/raven-parsers/src/video/javguru.rs`），新增 4 项 Rust 单测与 1 项 armed 契约测试；`:sites:video:nativeRegression` `ran=249 skipped=0 ignored=0 failed=0`，`op=426 cleanTests=13 returned=63 missing=0 rejected=0`，严格覆盖 `Site operations=242 returned=5380 targetReturned=569`。
  - [P9 验收](acceptance/P9/20261224/rust-startup-verifier.md) `863c2c8e` 新增启动期原生校验门禁 `RustCoreStartupVerifier` 并接入 `RavenApplication.onCreate()`（启用 `RUST_PLUGINS`/`RUST_SQLITE` 时缺库、ABI/符号链接失败或协议不匹配立即抛 `RustCoreStartupException`），新增 6 项单元测试；`:core:common:nativeRegression` `ran=82 failed=0`。平板 `25079RPDCC` 覆盖安装后 18/18 全通过，`raven.log` 实拍 `RustCoreStartup: Rust native contract version 2 verified` 与 `Cutover: Rust owns schema, reads and writes exclusively; Room never opened`。
- 第六批 P9 默认构建切换（仅本地 `main`，未推送）
  - [P9 默认切换验收](acceptance/P9/20261224/default-rust-build-switch.md)：`app/build.gradle.kts` 将 `raven.rustPlugins` 与 `raven.rustSqlite` 切换为默认 `true`（传 `-Praven.rustPlugins=false` 联动关闭回退）；Debug 与 Release 默认均仅打包 `arm64-v8a`（本地 `x86_64` 模拟器或 CI 模拟器 job 显式传 `-Praven.rustAbis=x86_64`），均挂 JNI 合并与 Lint 任务而不挂 `preBuild`（零参数 `:app:testDebugUnitTest` 不触发 NDK）；补齐 `app/proguard-rules.pro`（`RustParsers` 全量 `native <methods>`、`NativeWriter`、`NativeImageStructure`），更新 `native-tests.init.gradle` 并新增 `.github/actions/setup-rust-android/action.yml` 接入 `ci.yml` / `release-verify.yml`。
  - 实测：零参数 `:app:testDebugUnitTest` `1m 32s`、回退构建 `34s`（`.so` 计数 0）、R8 冒烟 `2m 26s`（仅 `arm64-v8a` 10.75 MB）、**零参数默认 `:app:assembleDebug`** 仅打包 `arm64-v8a`（10.75 MB，不含 `x86_64`）。零参数默认 APK 安装平板 `25079RPDCC` 后 `RoomRustWriteComparisonAndroidTest` 7/7、`SiteCatalogUpdateAndroidTest` 1/1、`RustDeviceContractTest` 5/5、`AudioFileDownloadSourceStreamingAndroidTest` 2/2 全通过，`raven.log` 确认 `Rust native contract version 2 verified` 与 `Room never opened`。
- 第七批 P9 过渡期旧路径清理与平板专项测试对齐（仅本地 `main`，未推送）
  - 平板专项测试修复（`57415a2b`）：定位 `CompletedDownloadPlaybackAndroidTest` 与 `NativeSourceAndroidTest` 失败均源于既有功能变更（`0957ac2b` 离线视频从下载页进入默认 `autoplay = false` 停在详情页；`55320df8` 有 `playbackSources` 时线路芯片显示 `"$id · 可播放"` 与 `"原站选源"` 行；`6cf041ff` UI v4.0 进度条快速甩手按 `160ms` 惯性投射），而非 Rust 回归。对齐测试断言并改用停顿释手的拖动后，平板 `25079RPDCC` 复测全绿。
  - P9 过渡期旧路径清理：移除 `RustParsers.kt` 中 12 处旧版 ABI 静默回退 `catch (UnsatisfiedLinkError)` 与 `NativeWriter.kt` / `NativeRoomTransaction.kt` 中同类回退（缺符号改为快速失败，交由 `RustCoreStartupVerifier` 报 `ABI_OR_LINK_ERROR`）；将仅用于对照测试的 `RustCommitNotifier`（Room 2.8.5 反射）从生产 `:core:database` 移入 `app/src/androidTest`；移除 `RustConnectionTransactionRunner` 废弃参数 `readDatabase`；收紧 `NativeQueries.read` 与 `seedCutoverDatabase` 在 cutover 模式下拒绝静默回退 Room/Kotlin SQL；复用 `nativeSqliteAvailable()` 并登记 `RustCoreStartupVerifier` 平台桥。边界扫描从 `418` 降至 `404`（`native_load_fallback` `15 -> 1`），生产源码文件 `2227 -> 2226`；`:core:common:nativeRegression` `82/82`、`:core:database:nativeRegression` `221/221`、平板 `25079RPDCC` 6 组共 `20/20` 通过（`CompletedDownloadPlaybackAndroidTest` 1/1、`NativeSourceAndroidTest` 3/3、`RoomRustWriteComparisonAndroidTest` 7/7、`RustDeviceContractTest` 5/5、`VideoDownloadQueueAndroidTest` 2/2、`BackgroundPlaybackAndroidTest` 2/2），默认 APK 仅含 `lib/arm64-v8a/libraven_parsers.so`。
- 第八批 P9 默认 JVM 宿主 Rust 测试接线与首批解析器回退清理（仅本地 `main`，未推送）
  - 宿主机默认原生测试接线（`ed3bba30` + Robolectric `RavenRustAndroidConfigurer`）：根 `build.gradle.kts` 注册配置缓存安全的 `buildRustHost`（`cargo build --locked --features sqlite`）并在默认 JVM `Test` 任务注入 `java.library.path` 与 `raven.rustAutoLoad=true`；通过 `tools/plugin-bench/robolectric/RavenRustAndroidConfigurer.java` 打包 JAR 挂入 Android 模块 `testRuntimeOnly`，让 Robolectric 沙箱与普通 JUnit 共享父 ClassLoader 上的 `RustParsers` / `NativePublicRead` / `NativeImageStructure`，彻底避免重复装载 `raven_parsers.dll`。
  - 移除 11 个已验证生产文件的 Kotlin 回退与 Jsoup 预解析（净删约 420 行）：`DlsiteDetailClient`（op 726）、`JavGuruPlayback`（op 426）、`EhGalleryComments`（op 393）、`EhHtmlParser`（op 375/307）、`Manwa2Parser`（op 392/303）、`CopyHotParsers`（op 302）、`CopyCatalogFeedRequests`（op 335/380）、`CopynovelParsers`（op 379/322/301）、`CrossSiteWorkQuery`（op 11）、`SearchQueryTerms`（op 10）、`TagDictionaryLayers`（op 71/72）。
  - 实测：边界扫描进一步从 `404` 降至 **`385`**（`kotlin_fallback` `160 -> 147`、`kotlin_preparse` `65 -> 59`）；`--configuration-cache`、21 模块全量 JVM 单测（3,679 项）、`:detekt`、15 模块 `:nativeRegression`、严格站点覆盖（`Site operations=242 returned=5382`、`Fixtures covered=19/19`）、红线与文档基线全通过；默认仅 `arm64-v8a` Debug APK 平板 `25079RPDCC` 6 组 `20/20` 全通过，`raven.log` 确认 `Rust native contract version 2 verified` 与 `Room never opened`。
- 第九批 P9 核心与业务模块回退收口（3 路并行 Codex 协作，仅本地 `main`，未推送）
  - `:core:database`（15 文件）：移除 `BackupHistoryMerge` / `BackupMergeCollections` / `BackupMergePlan` / `BackupMerger` / `BackupSettingsMerge` / `BackupShelfMerge` / `BackupSubscriptionMerge` / `CompletionPolicy` / `FeedExposureFilter` / `ReadingPlans` / `ReadingRowBatches` / `DownloadQueueSnapshot` / `ShelfSummaryFlow` / `LibraryFtsDao` / `NativeLibrarySearch` 在有效包体范围内的 Kotlin 回退；保留 `TagDictionaryRepository` 非法 UTF-16 测试契约与超大包体分批守卫。
  - `:core:media` + `:core:site-spi`（10 文件）：移除 `DownloadNotice`（725）、`DownloadPlanning`（241/242/253/704）、`GalleryDownloadRetry`（703）、`GalleryExecution`（724）、`PlaybackQueueMutations`（702）、`PlayerSubtitleDocuments`（141）、`CopyAppHostSelector`（397）、`NumberedFeedPagination`（15）、`SiteChannels`（14）、`SiteHostIndex`（13）的 Kotlin 回退；保留 `LanCastByteRange`、`NovelHtmlTextExtractor`、`TxtNovelParser`、`CopyAppProtocol` 的超限/非 ASCII/畸形回退边界。
  - `:core:network` + `:feature:browse` / `:feature:reader`（10 文件）：移除 `HostPacer`（41/42/611）、`HttpRecovery`（602–604）、`Ipv4FirstDns`（608/609）、`SiteCookiePersistence`（606/607）、`SiteHttpClient`（43）、`SiteHttpErrorMapper`（605）、`SiteHttpExchange`（612/801 前置）、`BrowseMediaSorting`（16）、`SearchRules`（12/17）、`GalleryCandidates`（94/95）的 Kotlin 回退；保留 `EhTagParsing` 2 MiB 超限回退与对照测试依赖的参考函数。
  - 实测：边界扫描从 `385` 降至 **`333`**（`-52`；`kotlin_fallback` **`147 -> 96`**、`service_retry` `8 -> 7`）；`--configuration-cache` 复用命中、全 21 模块 3,679 项 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、严格站点覆盖（`Site operations=242 returned=5382`、`Fixtures covered=19/19`）、红线与文档基线全通过；默认仅 `arm64-v8a` Debug APK 平板 `25079RPDCC` 6 组 `20/20` 通过，`raven.log` 确认 `Rust native contract version 2 verified` 与 `Room never opened`。
- 第十批 P9 五组站点模块回退收口（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `:sites:audio` + `:sites:novel`（9 文件）：移除 `Asmr100Api`（37/38）、`Asmr100Lookup`（39）、`Asmr100Transport`（34）、`LinovelibParsers`（317 及 Jsoup 排行榜回退）等过渡回退，收紧 `Asmr100NativeWorks`（33）、`CopynovelModels`（300/334）、`CopynovelParsers`（322）；保留 `Asmr100Sources`（36）/ `Asmr100TrackParser`（31）2 MiB 边界、`CopynovelModels` 纯模型输入与 `LinovelibParsers`（316/332）缺失正文容器兼容边界。
  - `:sites:comic`（12 文件）：移除 `EhFeedQuery`（310）、`HitomiParser`（368）、`HitomiProtocol`（312/313/318/319）、`JmcomicFeed`（314）、`Manwa2Catalogue`（350/353）、`Manwa2Chapters`（386）、`NhentaiComments`（394）、`NhentaiFeed`（389）、`WnacgFeed`（315）回退，并收窄 `BaozimhParser`（305）/ `GuaziParser`（304）/ `GuaziRouting`（388）至非 ASCII 边界；保留 `GuaziChapterImages`（365）、`HipmhParser`（371）、`NhentaiResponses`（366/367）兼容边界。
  - `:sites:gallery`（7 文件）：移除 `BuonDuaSitePlugin`（216）、`FoamGirlConfig`（212/239）、`GalleryEpicDirectory`（232）、`PhotoPageAddress`（211）、`PixiBBSitePlugin`（217）、`WordPressPhotoCardParser`（213/214）、`WordPressPhotoDetailParser`（215）回退；保留 `CoswivesParsers`、`GalleryUrlUtils`、`PhotoPageAddress`（210）、`RscUuidImageExtractor`、`WordPressPhotoDetailParser`（218）、`XxCosplayParser` 的明确 Rust 上限/语法兼容边界。
  - `:sites:video`（9 文件）：移除 `AnimeSite`（109）、`CospieParser`（131/179）、`HohojParser`（124）、`JavMenuParser`（132）、`LeakGalleryParser`（130/180）、`R34vParser`（112）、`VideoArchiveSites`（128）、`VideoSiteFilters`（106）、`VideoSiteParsing`（100–104）共 15 处回退；保留 `HuaziSitePlugin`、`MissavStreams`、`MxFunsSitePlugin`、`RouvideoCatalog` 的 16 MiB/2 MiB/非 ASCII/base-href 边界。
  - 实测：边界扫描首次跌破 300，从 `333` 降至 **`291`**（`-42`；`kotlin_fallback` **`96 -> 56`**、`kotlin_preparse` **`59 -> 57`**）；5 组 `:sites:*:test` + `:detekt`、15 模块 `:nativeRegression`、严格站点覆盖（`Site operations=242 returned=5382`、`Fixtures covered=19/19`）、21 模块全量 JVM 单测（3,679 项）、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 均全通过；零参数 Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest`（`CompletedDownloadPlaybackAndroidTest` 1/1、`NativeSourceAndroidTest` 3/3、`RoomRustWriteComparisonAndroidTest` 7/7、`RustDeviceContractTest` 5/5、`VideoDownloadQueueAndroidTest` 2/2，共 18/18）全通过（`BackgroundPlaybackAndroidTest` 熄屏阶段触发设备自动锁屏导致无线 ADB 断开与 `Restore the initially unlocked keyguard` 清理断言失败，非本次 `:sites:*` 改动引起）。
- 第十一批 P9 Rust + Kotlin 联动升级消除 16 处 `kotlin_preparse`（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `Linovelib`（`linovelib.rs` + `books/linovelib_nav.rs` + `LinovelibParsers.kt`）：op 316/332 支持缺失 `#TextContent` 仍返回标题与导航，op 320 支持缺标题空占位，op 4 支持过滤后空目录；移除 `parseNovelDetail` / `chapterStep` / `parseChapterPage` / `parseCatalog` 生产路径 `Jsoup.parse` 与回退（新增 3 项 Rust 单测）。
  - `Baozimh` + `Hipmh`（`books/baozi.rs` + `books/hipmh_work.rs` + `BaozimhParser.kt` + `HipmhParser.kt`）：支持 `.empty_chapters_tips` 空章节提示、嵌套/空卡片、异常 AMP JSON 恢复、`<base href>` / `<title>` 标题兜底及首页空作者归档识别；摘除两份解析器全部 5 处 `Jsoup.parse`（新增 6 项 Rust 单测）。
  - `Guazi` + `Wnacg`（`books/guazi.rs` + `books/wnacg.rs` + `GuaziFeedSource.kt` / `GuaziParser.kt` / `GuaziChapterImages.kt` / `WnacgGalleryParsers.kt` / `WnacgParsers.kt`）：原生承接结构化空列表/空搜索、多分支 JSON-LD、旧版 CDN 图片扫描与元数据解析，同时保持损坏/未识别页面的 `None` 拒绝与 `ParseError`；摘除 5 个生产文件的全部 `Jsoup.parse`（新增 7 项 Rust 单测）。
  - `Hohoj` + `R34v` + `Rouvideo`（`video/listings.rs` + `HohojSitePlugin.kt` / `R34vParser.kt` / `RouvideoFeedSource.kt`）：op 152/170/171 原生识别合法空列表并保持未识别页面返回 `None`，摘除 3 处列表 `Jsoup.parse`（新增 3 项 Rust 单测）。
  - 实测：Rust 单测增至 **`399`（`--locked`） / `429 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描从 `291` 降至 **`277`**（`kotlin_preparse` **`57 -> 41`**，`-16`）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`returned=5397`、`targetReturned=585`、`allMissing` `232 -> 207`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 重编验证仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.549s`）。
- 第十二批 P9 Rust + Kotlin 联动升级再消 15 处 `kotlin_preparse`（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `Hanime` + `Pornhub` 播放详情页（`video/listings/player.rs` + `HanimeSources.kt` + `PornhubVideoSource.kt`）：op 194 支持 JS `source` 流回退并保持空 `<video>` 拒绝契约，op 196 支持非标准 JS 媒体定义与 M3U8 回退；移除两处详情页 `Jsoup.parse`（新增 3 项 Rust 单测）。
  - `Missav` + `Pornhub` 列表与 `Missav` 详情（`video/listings.rs` + `video/metadata.rs` + `MissavSitePlugin.kt` + `PornhubFeedSource.kt`）：op 151/153 原生输出合法空列表帧（含 Missav Recombee 占位与 Pornhub 推荐架排除），op 169 容忍畸形 JSON-LD 并回退 HTML 元数据；移除 4 处 `Jsoup.parse`（新增 4 项 Rust 单测）。
  - `R34v` + `Missav` + `Pornhub` 目录（`video/listings/directory.rs` + `R34vDirectoryParser.kt` + `MissavDirectorySource.kt` + `PornhubDirectorySource.kt`）：op 145 支持 Unicode 数字统计，op 142/143 复用卡片扫描并保留 op 142 `<base href>` 拒绝契约；移除 5 处目录 `Jsoup.parse`（新增 3 项 Rust 单测）。
  - `E-Hentai` 详情与评论（`books/eh.rs` + `EhGalleryDetailParser.kt` + `EhGallerySource.kt` + `EhGalleryComments.kt`）：op 384 补全详情字段并保持非 ASCII 数字拒绝契约，op 393 直读原始 HTML 提取评论与 `hc=1` 展开链接，op 307 补齐单图反链；移除 4 处 `Jsoup.parse`（新增 4 项 Rust 单测）。
  - 实测：Rust 单测增至 **`413`（`--locked`） / `443 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描从 `277` 降至 **`263`**（`kotlin_preparse` **`41 -> 26`**，`-15`）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`returned=5405`、`targetReturned=585`、`allMissing` `207 -> 203`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 重编验证仅含 `lib/arm64-v8a/libraven_parsers.so`（本批结束时平板 `25079RPDCC` 息屏离线，未复跑本批 `androidTest`）。
- 第十三批 P5/P6/P9 多线并行推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `:sites:video`（`video.rs` + 新增 `video/extra.rs` ops `427 / 428 / 429` + 8 个 Kotlin 文件）：下沉 `R34vDetailParser`、`RouvideoDirectorySource`、`JavGuruMedia`、`HuaziSitePlugin`、`HanimeAuthProvider`、`HanimeRoutes`、`R34vAuthProvider`、`VideoAccountWriters` 全部 **10 处** `Jsoup.parse`（新增 9 项 Rust 单测）。
  - `:sites:comic` E-Hentai（`books.rs` + `books/eh.rs` ops `308 / 309 / 373` + `EhFavoriteWriter` / `EhFeedSource` / `EhFeedParser`）：下沉收藏表单、收藏分组、访问/账号校验与公开/个人列表解析，保持非 ASCII 页数拒绝契约，移除全部 **3 处** `Jsoup.parse`（新增 5 项 Rust 单测）。
  - `:sites:gallery` P5 `rust-rules` 校验器与 `Cosplaytele`（`gallery.rs` + 新增 `gallery/rules.rs` ops `262 / 263` + `PhotoRulePlugin` / `CosplayteleParsers`）：将声明式规则 JSON + 主机 + `scraper::Selector` 校验与 Cosplaytele 引用块 HTML 解析下沉 Rust，移除 **2 处** `Jsoup.parse`（新增 5 项 Rust 单测）。
  - P6 下载重试与唤醒调度策略（`media.rs` + `media/service.rs` + `media/download_failure.rs` op `727` + `DownloadErrorClassifier` / `GalleryDownloadRetry` / `GalleryRetryWakeupWorker` / `RavenBackgroundMaintenanceWorker`）：将退避延迟、自动等待上限、周期/约束与维护计划决策下沉 Rust，仅保留薄 WorkManager 平台桥接（新增 7 项 Rust 单测）。
  - 实测：Rust 单测增至 **`439`（`--locked`） / `469 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描首次跌破 250，从 `263` 降至 **`249`**（`kotlin_preparse` **`26 -> 11`**，其中 4 处为退役 `Coserslove`、1 处为测试直调 `Linovelib.kotlinCatalog`，活跃站点仅余 **6 处**；`service_retry` **`7 -> 5`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=246 returned=5493 targetReturned=585`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.435s`）。
- 第十四批 P3/P5/P6/P9 四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P3 原生传输加固（`network/https.rs` + `PublicHttpTransport.kt` + `SiteHttpExchange.kt`）：核实 `NativeSiteExchangeTest:1027` 锁定 `ISOLATED` 与 POST 负例契约，在保持 `openV1` 帧兼容前提下补齐 `Accept-Encoding: identity`、配对 `If-Range`、重复/异常头拒绝、重定向提前关闭流与取消防重复关闭句柄（新增 3 项 Rust HTTPS 单测）。
  - P5 `rust-rules` 声明式执行引擎（`gallery.rs` + `gallery/rules.rs` op `264` + `PhotoRulePlugin.kt`）：原生实现 FEED / DETAIL CSS 选择器执行引擎（相对 URL、懒加载、原图链接、去重、分页与域名安全校验）及 `RustRuleEngine` Kotlin 桥接（新增 3 组 Rust 单测）。
  - 活跃站点剩余 `kotlin_preparse` 收口（`video/listings.rs` op 150 + `video/extra.rs` op 429 mode 8 + `HanimeSources.kt`；`books/jm_feed.rs` + `books/jm_chapter.rs` + `JmcomicRouting.kt` + `JmcomicFeed.kt`）：`HanimeSources.kt` 彻底移除 Jsoup（公开空页与账号身份/列表全走 Rust），`JmcomicRouting.kt` 移除 `fetchDocument()` 并补齐原生镜像探测、空搜索与付费提示链接提取（新增 6 项 Rust 单测）。
  - P6/P7/P9 核心回退升级（`natural.rs` + `media/range.rs` + `reading.rs` + `NaturalSortComparator` / `LanCastByteRange` / `PlaybackQueueMutations` / `ReadingPlans` / `NativeLibrarySearch`）：`natural.rs` op 5 扩展 Unicode 分词，`media/range.rs` ops 708–710 解除 ASCII 限制并移除 `LanCastByteRange.kt` 全部 3 处生产回退，`reading.rs` op 80 支持空 ID，`NativeLibrarySearch.kt` 修复截断代理对并去重隐藏站点（新增 4 项 Rust 单测）。
  - 实测：Rust 单测增至 **`455`（`--locked`） / `485 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`246`**（`kotlin_preparse` **`11 -> 10`**，活跃站点仅余 **5 处**；`kotlin_fallback` **`62 -> 60`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5538 targetReturned=605`、`allMissing=200`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.614s`）。
- 第十五批 P3/P4/P5/P9 四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P5 `rust-rules` 端到端闭环（`SiteBase.kt` + `SiteBootstrap.kt` + `AppModule.kt` + `PhotoRulePlugin.kt` + `WordPressPhotoEngine.kt`）：打通 `SiteBase.rustRule -> SiteBootstrap.loadRustRule -> AppModule -> SiteCatalogSyncer` 装载链路并在 `WordPressPhotoEngine` 接入 op `262 + 264` 原生规则执行，同时完整保留 P2 `loadRustRule == null` 拒包契约。
  - P3 匿名无 Cookie `ISOLATED` 正式切入 Rust HTTPS（`network/https.rs` + `PublicHttpTransport.kt` + `SiteHttpExchange.kt` + `NativeSiteExchangeTest.kt` + `docs/DATA_MEDIA_SECURITY.md`）：匿名 `ISOLATED` GET/HEAD 正式由 Rust 原生执行（首跳及重定向均不读写 `CookieJar`、不查站点会话），新增 2 项 Rust 零 Cookie 隔离单测，同步更新 `docs/DATA_MEDIA_SECURITY.md` 归属表。
  - P4 辅助 `prefs_store` 清理（`RavenDiagnostics.kt` + `PlayerSubtitleDocuments.kt` + `CopyDirectNetwork.kt` + `ExploreTastePreferences.kt`）：4 处辅助偏好全部迁出 DataStore / SharedPreferences 改走原子文件并兼容旧数据一次性导入，`prefs_store` 从 `8` 减半至 **`4`**。
  - P5/P9 `:sites:gallery` Rust 升级与回退清理（`gallery/{coswives,images,xxcosplay}.rs` + `CoswivesParsers.kt` + `RscUuidImageExtractor.kt` + `XxCosplayParser.kt` + `BuonDuaSitePlugin.kt`）：op 225/226/208/209/220/221 原生补齐空搜索、文档级图片数组、多层 JS 转义、懒加载与 srcset 排序，新增 6 项 Rust 单测，目标文件 `kotlin_fallback` 6 处全部清零。
  - 实测：Rust 单测增至 **`463`（`--locked`） / `493 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`236`**（`-10`；`kotlin_fallback` **`60 -> 54`**、`prefs_store` **`8 -> 4`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5539 targetReturned=605`、`allMissing` 首次跌破 200 至 **`199`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.381s`）。
- 第十六批 P4/P5/P9 四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P4 `:app` `prefs_store` 收口（`AlbumCountCache.kt` + `AppModule.kt` + `SiteBootstrap.kt`）：抽取共享 `atomicPreferencesDataStore(file)`（基于 `PreferencesFileSerializer` + `AtomicFiles` + `Mutex` + `MutableStateFlow`），替换 `site_catalog.preferences_pb` 与 `album-counts.preferences_pb` 的 `PreferenceDataStoreFactory.create`，`prefs_store` 从 `4` 降至 **`2`**（仅余 `SettingsDataStore` 旧数据一次性导入与 `CoreDatabaseModule` `LocalCommentLikes`）。
  - P5/P9 `:sites:comic` 升级与清理（`books/nhentai.rs` + 9 个 Kotlin 文件）：op 366 新增单条坏记录跳过（`truncate`）并保持损坏 JSON 返回 `None` 与 armed 拒退契约（新增 3 项 Rust 单测）；清理 10 处严格 fail-closed Elvis 误报，保留 `NhentaiResponses.kt:55,78` 两处真实回退。
  - P5/P9 `:sites:video` 升级与清理（`video/{api,catalog,listings}.rs` + 8 个 Kotlin 文件）：op 176 补齐 Huazi 空/null 列表，op 133 补齐 MxFuns Unicode 十进制数字，op 185 补齐 MxFuns `<base href>` 与大小写无关播放列表链接（新增 4 项 Rust 单测）；移除 `HuaziSitePlugin:111`、`MxFunsSitePlugin:213,246` Kotlin 回退并清理 4 处 fail-closed Elvis 误报，保留 3 处 2/16 MiB 容量上限回退。
  - P3 审计与 `CopyAppProtocol` / `Linovelib` / `RustContract` 收口（`books/copy_feed.rs` + `CopyAppProtocol.kt` + `LinovelibParsers.kt` + `RustContract.kt`）：op 333 对缺失/畸形配置输出空帧（新增 1 项 Rust 单测）并移除 `CopyAppProtocol.kt` Kotlin JSON 回退；清理 `LinovelibParsers.kt` 2 处与 `RustContract.kt` 5 处 fail-closed 误报；核实 `SiteConnectionWarmer.kt:153` 因 `https.rs` 按 `connect_ms` 分池（3s 探针 vs 5s 页面/API）及 `SiteHttpClientTest:270` 池预热契约暂保留在 OkHttp。
  - 实测：Rust 单测突破 500，增至 **`471`（`--locked`） / `501 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描大幅降至 **`210`**（`-26`，较基线 `418` 累计消除 50%；`kotlin_fallback` **`54 -> 30`**、`prefs_store` **`4 -> 2`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5544 targetReturned=605`、`allMissing` **`199 -> 194`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.599s`）。
- 第十七批 P4/P5/P9 四路并发突破 200 项大关（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P4 `prefs_store` 收口至 1 项与 `:core:database` 清理（新增 `AtomicPreferencesDataStore.kt` + `CoreDatabaseModule.kt` / `AlbumCountCache.kt` / `AppModule.kt` / `SiteBootstrap.kt` / `NativeSqliteConnection.kt` / `SettingsPreferenceImport.kt` / `SwitchablePreferencesDataStoreTest.kt`）：抽出共享 `atomicPreferencesDataStore(file, publishFile)` 并将 `LocalCommentLikes` 迁出 DataStore（`prefs_store` **`2 -> 1`**，全仓仅余 `SettingsDataStore` 旧数据一次性导入）；清理 `NativeSqliteConnection.kt` 3 处 fail-closed `?: error(...)` 与 `SettingsPreferenceImport.kt` 参数 `openConnection -> connect`（消除 `:core:database` `java_network` 误报）。
  - P5/P9 `:sites:gallery` 彻底收口（`gallery/{xxcosplay,images}.rs` + `XxCosplayParser.kt` / `GalleryUrlUtils.kt` / `PhotoPageAddress.kt` / `WordPressPhotoDetailParser.kt`）：op `219/224` 原生支持空搜索/分类页识别与缺失标题/无媒体/纯视频详情校验，移除 `XxCosplayParser.kt` `Jsoup.parse`（`kotlin_preparse` `-1`）；升级 op `207`（Unicode 空白与大列表 srcset）、op `210`（分页表 Rust 分批续传）、op `218`（JNI 限额内分批提交并跨批去重），移除 `:sites:gallery` 全部 3 处 `kotlin_fallback`（新增 6 项 Rust 单测）。
  - P5/P9 `:sites:video` `Hohoj` 收口与误报清理（`video/listings/public_page.rs` + `HohojSitePlugin.kt` / `HohojParser.kt` / `JavGuruMedia.kt` / `R34vParser.kt` / `VideoAccountWriters.kt`）：升级 op `198`（缺失/重复播放器返回空帧）并补齐 4 项 HohoJ Rust 单测，彻底移除 `HohojSitePlugin.kt` `Jsoup.parse` 与 `detail.document`/`embed.document` 回退（`kotlin_preparse` `-1`）；抽取 `voeSettingsScript` / `parseNativeFeed` / `parseR34vFavouriteState` 清理 3 处严格 fail-closed 误报。
  - P9 `:core:media` 小说与 `:sites:audio` Asmr100 升级收口（`books/local.rs` + `asmr100{.rs,/catalog.rs,/works.rs}` + `NovelHtmlTextExtractor.kt` / `TxtNovelParser.kt` / `Asmr100NativeWorks.kt` / `Asmr100Sources.kt` / `Asmr100TrackParser.kt`）：升级 ops `340–343`（空 TXT、Unicode 分隔符、代理对安全截断、UTF-16 BOM）与 ops `31/33/36`（宽容字段解析、路径表压缩、空白匹配，新增 5 项 Rust 单测）；常规输入全走 Rust fail-closed，仅对真实超限（64 MiB TXT / 20 MiB EPUB / GB18030 / 超 2 MiB JSON 包）保留诚实边界。
  - 实测：Rust 单测增至 **`486`（`--locked`） / `516 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描**首次跌破 200 项至 `195`**（`-15`，较基线 `418` 累计消除 **53.3%**；`kotlin_fallback` **`30 -> 19`**、`kotlin_preparse` **`10 -> 8`** 活跃站点仅余 3 处包装器、`prefs_store` **`2 -> 1`**、`java_network` **`31 -> 30`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5543 targetReturned=605`、`allMissing` **`194 -> 192`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest`（含 `LocalCommentLikesAndroidTest`）**19/19 全通过**（`26.577s`）。
- 第十八批 P3/P5/P9 16 MiB 协议扩容与四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `110 / 127 / 366 / 367 / 372 / 395 / 396 / 701` 开放 `largeRequest` / `largeText`（16 MiB 上限），其余操作继续保持 2 MiB 安全边界。
  - P3 匿名外部公开 GET 切入 Rust HTTPS（新增 `ExternalPublicHttp.kt` + `PublicHttpTransport.kt` / `RavenOkHttpClientVariants.kt` + `DlsiteDetailClient` / `TagDictionarySyncer` / `UpdateReleaseDiscovery` / `UpdateApkFiles` / `UpscaleModelManager` / `UpscaleEngineInstaller` + `docs/DATA_MEDIA_SECURITY.md`）：新增 `NativeExternalRead` 与 `executeExternalPublicGet`，6 个外部客户端共 7 处公开 GET 经共享 `PublicHttpTransport` 走 Rust HTTPS 流式执行（`java_network` **`30 -> 24`**，`-6`）。
  - P5 `:sites:comic` `Jmcomic` 移除 `Jsoup.parse`（`books/{jm_feed,jm_chapter}.rs` + `JmcomicRouting.kt` / `JmcomicFeed.kt` / `JmcomicHtmlParser.kt` / `JmcomicChapterParser.kt`）：ops `372/395/396` 升级至 16 MiB `largeRequest`，原生返回完整图片候选与结构化错误状态，彻底移除 `JmcomicRouting.kt` `Jsoup.parse` 与全部 3 处生产 `page.document()` 调用（`kotlin_preparse` **`8 -> 7`**，活跃站点仅余 2 处包装器）。
  - P9 `:feature:settings` + `:sites:comic` 清零 `kotlin_fallback`（`dictionary.rs` + `books/nhentai.rs` + `EhTagParsing.kt` + `NhentaiResponses.kt`）：op `73` 改动态 UTF-8 字节分包并修复孤立代理字符，ops `366/367` 升级 16 MiB `largeText` 并保留原始行数/缺页占位与页码，移除全部 3 处 `kotlin_fallback`（两模块均清零）。
  - P9 `:core:media` + `:sites:video` 清零回退（`media.rs` + `video/{streams,catalog}.rs` + `PlaybackQueueMutations.kt` / `MissavStreams.kt` / `RouvideoCatalog.kt` / `HuaziSitePlugin.kt`）：ops `701/110/127` 升级 16 MiB 与单遍结构遍历，op `129` 改为有界分片并保持绝对集数偏移与跨源去重，移除全部 4 处 `kotlin_fallback`（`:sites:video` 清零）。
  - 实测：Rust 单测增至 **`495`（`--locked`） / `525 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`181`**（`-14`，较基线 `418` 累计消除 **56.7%**；`java_network` **`30 -> 24`**、`kotlin_fallback` **`19 -> 12`** 较 160 消除 **92.5%**、`kotlin_preparse` **`8 -> 7`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5553 targetReturned=605`、`allMissing` **`192 -> 182`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest` **19/19 全通过**（`26.209s`）。
- 第十九批 P3/P5/P9 四路并发（`kotlin_fallback` 进个位数、Rust `--locked` 破 500，仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `80 / 82 / 83` 开放 `largeRequest`（16 MiB 上限）。
  - P3 封面/图集原图/签名更新通道切入共享原生传输（`ExternalPublicHttp.kt` + `PublicHttpTransport.kt` + `RavenMediaBitmapLoader.kt` / `GalleryImageFetcher.kt` / `SignedChannel.kt` + `SiteHttpClientTest.kt` + `docs/DATA_MEDIA_SECURITY.md`）：扩展 `NativeExternalRead` 支持 `followRedirects` 与单次调用超时，移除 3 处业务模块直接 `.newCall`（`java_network` **`24 -> 21`**），并在既有受控测试中补齐重定向实证。
  - P9 `:core:database` `ReadingPlans.kt` 清零回退（`reading.rs` + `ReadingPlans.kt`）：ops `80 / 82 / 83` 全面切至 16 MiB `largeRequest` 并新增 2 项大包/同时间戳 Rust 单测，移除全部 3 处回退，全仓 `kotlin_fallback` **首次进入个位数（`12 -> 9`，较 160 消除 94.4%）**。
  - P5 `:sites:video` 消除 `Cospie` / `LeakGallery` / `Rouvideo` 全部 13 处 `.document` 调用（`video/listings/albums.rs` + `video/extra.rs` + 6 个 Kotlin 文件）：升级 ops `190/191/192/193` 与 op `429` mode 9，原生覆盖年龄确认、空列表、详情与异常元数据，`:sites:video` 仅余 3 个文件触及 `.document`。
  - P5 `:sites:gallery` 消除 `Coswives` / `FourKup` / `PixiBB` / `PagedAlbumSite` / `DirectGalleryHttp` 全部 7 处 `.document()` 调用（`gallery/{coswives,article,paged,wordpress}.rs` + 6 个 Kotlin 文件）：升级 ops `209/223/234/235/260` 并删除无调用方的 `fetchGalleryDocument`，`:sites:gallery` 仅余 WordPress 引擎侧 4 组文件触及 `.document()`。
  - 实测：Rust 单测再创新高，**`--locked` 首次破 500 达 `508/508`**、**`--all-features` `538 + 6`**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`175`**（`-6`，非 Room 项仅余 **44** 条；`java_network` **`24 -> 21`**、`kotlin_fallback` **`12 -> 9`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5568 targetReturned=606`、`allMissing` **`182 -> 181`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest` **19/19 全通过**（`18.276s`）。
- 第二十批 P5/P9 四路并发实现**活跃 39 站 0 `Jsoup.parse`** 与 **5 组站点模块 0 `kotlin_fallback`**（仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `31 / 33 / 36` 开放 `largeRequest`（16 MiB 上限）。
  - P5 `:sites:video` 清零 `Jsoup.parse`（`video/{listings,extra}.rs` + `video/listings/public_page.rs` + `JavMenu` / `MxFuns` / `VideoArchiveSites` / `VideoHtmlDocument.kt` + 新增测试辅助 `VideoHtmlPageTestSupport.kt`）：补齐 JavMenu/MX/JavGuru/Xasiat 空搜索、验证拦截、详情及播放源解析（新增 7 项 Rust 单测），删除生产 `VideoHtmlPage.document` 与 `fetchVideoDocument`，`:sites:video` 达成 **0 `kotlin_preparse`**。
  - P5 `:sites:gallery` 清零全部活跃站 `Jsoup.parse`（`gallery/{paged,article,listing,wordpress,directory}.rs` + `AlbumDocument` / `CosplayteleVideoApi` / `FoamGirlSitePlugin` / `WordPressPhotoEngine{Api,Detail,Feed,Page}.kt` + 新增测试辅助 `GalleryHttpPageTestSupport.kt`）：补齐 AlbumDocument、Cosplaytele、FoamGirl、GalleryEpic（含无 `<script>` 原始 HTML UUID 扫描）与分页空帧（新增 9 项 Rust 单测），删除生产 `GalleryHttpPage.document()` 与 `fetchDocument()`，**全仓 39 个活跃站点达成 0 `Jsoup.parse`**（`kotlin_preparse` 仅余退役 `Coserslove` 4 处与测试直调 `Linovelib.kotlinCatalog` 1 处）。
  - P9 `:sites:audio` `Asmr100` 清零 `kotlin_fallback`（`asmr100{.rs,/catalog.rs,/works.rs}` + `Asmr100{NativeWorks,Sources,TrackParser}.kt`）：ops `31 / 33 / 36` 升 16 MiB `largeRequest` 并新增 3 项超 2 MiB Rust 回归测试，移除全部回退，**5 组站点模块 `kotlin_fallback` 全部清零**（全仓仅余 6 处容量/编码守卫，较 160 累计消除 **96.3%**）。
  - 实测：Rust 单测增至 **`527`（`--locked`） / `557 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`170`**（`-5`，非 Room 仅余 **39** 条；`kotlin_preparse` **`7 -> 5`**、`kotlin_fallback` **`9 -> 6`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5612 targetReturned=606`、`allMissing` **`181 -> 174`**、`Fixtures covered=19/19`）；同步 `README.md` / `docs/ONBOARDING.md` JVM 测试文件数（`687 -> 689`），全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest` **19/19 全通过**（`26.5s`）。
- 第二十一批 P3/P5/P6/P9 边界收口、受控 TLS 与真机 `rust-rules` 实测（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P3 `:core:media` `java_network` 清零与 `ExternalPublicHttp` 受控 TLS 验证（`ExternalPublicHttp.kt` + `MediaTransportDataSourceFactory.kt` + `NativeSiteExchangeTest.kt`）：在 `:core:network` 集中提供 `openCall` / `taggedMediaCallFactory`，消除 `:core:media` 唯一直接 `.newCall`（`java_network` **`21 -> 20`**，`:core:media` 达成 **0 `java_network`**）；在受控 HTTPS 回归中实证 `executeExternalPublicGet` 返回 `NativePublicBody`、累加原生 op `811`、处理 `If-None-Match` 304 / `followRedirects=false` 302 及跨域跳转不泄漏 `Cookie`/`Authorization`。
  - P5/P6/P9 遗留非生产与误报边界清零（`LinovelibParsers.kt` / `LinovelibParsersTest.kt` / `tools/plugin-bench/kotlin/ParserBench.kt` + `DownloadErrorClassifier.kt` / `DownloadClassificationBenchmarkTest.kt`）：将仅用于测试对比的 `LinovelibParsers.kotlinCatalog` 与 Jsoup 导入移出生产源码（`kotlin_preparse` **`5 -> 4`**，全仓仅余退役 `CosersloveSitePlugin` 4 处）；同步基准脚本；将已完全下沉 Rust op `727` 的 `backoffMs` 更名为 `exponentialWaitMs`（`service_retry` **`5 -> 4`**，全仓仅余 4 处 Android WorkManager 平台桥）。
  - P5 `rust-rules` Schema v3 双签校验与平板 arm64 真机契约验证（`SiteCatalogSyncerTest.kt` + `RustDeviceContractTest.kt`）：补齐真实 schema v3 签名清单经 op `262` 校验及非法跨主机规则拒收回归；在真机 `RustDeviceContractTest` 增补 `verifyRustRuleEngineOnDevice()`，于 arm64 硬件现场验证契约版本 2、op `262` 规则校验、op `264` FEED/DETAIL 解析与非法 CSS 选择器拒收。
  - 文档交接表刷新与验收台账（`HANDOFF.md` + `docs/superpowers/HANDOFF.md` + 新增 `docs/superpowers/acceptance/P9/20261224/batches-10-to-20-summary.md`）：同步顶层 P3–P9 状态表并归档第 10–20 批指标曲线与 P10 剩余缺口。
  - 实测：Rust `cargo fmt --check` / `cargo test --locked`（**`527/527`**）通过；边界扫描降至 **`167`**（`-3`，较基线 `418` 累计消除 **60.0%**，非 Room 仅余 **36** 条：`java_network=20`、`kotlin_fallback=6`、`kotlin_preparse=4`、`service_retry=4`、`prefs_store=1`、`native_load_fallback=1`）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=247 returned=5612 targetReturned=606`、`allMissing=174`、`Fixtures covered=19/19`）、红线与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest`（含新增真机 `verifyRustRuleEngineOnDevice()`）**`OK (19 tests)`**（`26.52s`）。
- 第二十二批 P3/P5/P9 四路并发实现**全仓 0 `kotlin_preparse`**、**外部 HTTPS 写入/认证接入 Rust** 与 **`:core:database`/`:core:media` `kotlin_fallback` 双清零**（仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `342 / 343 / 512` 开放 16 MiB `largeText` / `largeRequest`。
  - P3 外部 HTTPS 写与认证 API 接入 Rust（`network/https.rs` + `PublicHttpTransport.kt` + `ExternalPublicHttp.kt` + `NativeSiteExchangeTest.kt` + `NovelApiTtsSynthesizer.kt` + `FeedbackClient.kt` + `WebDavSyncHttp.kt` + `docs/DATA_MEDIA_SECURITY.md`）：保留 `openV1` 兼容并新增 `openExchangeV1`（支持 HTTPS `GET`/`HEAD`/`POST`/`PUT`/`PROPFIND`/`DELETE`、32 MiB 请求体、`Authorization`/`Content-Type`/`Depth`/`If-Match`、写请求禁重试、无 CookieJar）；3 个特性模块全部移除直接 `.newCall`（`:feature:reader` 0 `java_network`、`:feature:settings` 0 非 WebView `java_network`，全仓 `java_network` **`20 -> 17`**），受控 TLS 回归实证 POST/PROPFIND/PUT 走 `NativePublicBody` 并累加 op `811`（新增 Rust 单测）。
  - P5 冻结站 `CosersloveSitePlugin` 4 处 `Jsoup.parse` 下沉 Rust（`gallery.rs` + 新增 `gallery/coserslove.rs` ops `265–267` + `CosersloveSitePlugin.kt` + `CosersloveParsers.kt`）：卡片列表、图集元数据与视频反链全量下沉 Rust fail-closed（新增 7 项 Rust 单测），**全仓 21 模块达成 0 `kotlin_preparse`**（`65 -> 0`，100% 消除）。
  - P9 `:core:database` 清零 `kotlin_fallback`（`dictionary.rs` + `database/search_pages.rs` + `TagDictionaryRepository.kt` + `NativeLibrarySearch.kt` + `TagDictionaryBatchTest.kt`）：op `70` 加固简繁无冒号/命名空间裁剪并改动态 UTF-8 字节分批与孤立代理安全转义；op `512` 切 16 MiB `largeRequest` 与 fail-closed，移除 2 处回退。
  - P9 `:core:media` 清零 `kotlin_fallback`（`books/local.rs` + `TxtNovelParser.kt` + `NovelHtmlTextExtractor.kt` + `NovelTextDecoding.kt` + `NovelImportParsersTest.kt`）：ops `342/343` 升级 16 MiB `largeText`，新增 `isNativeDecodableBytes` 精准路由 UTF-8/UTF-16（ops `340/341` fail-closed）与 GB18030（16 MiB 内全走 Rust ops `342/343`），移除 2 处回退，全仓 `kotlin_fallback` **`6 -> 2`**（较 160 消除 **98.8%**）。
  - 实测：Rust 单测增至 **`541`（`--locked`） / `571 + 6`（`--all-features`）**（`+14`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`156`**（`-11`，较基线 `418` 累计消除 **62.7%**，非 Room 仅余 **25** 条：`java_network=17`、`service_retry=4`、`kotlin_fallback=2`、`prefs_store=1`、`native_load_fallback=1`，`kotlin_preparse=0`）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=249 returned=5633 targetReturned=606`、`allMissing=174`、`Fixtures covered=19/19`）、红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（含交叉编译 `aarch64-linux-android`）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（本批验收时平板 `25079RPDCC` 无线 ADB 离线，`androidTest` 诚实标注未复跑）。
- 第二十三批 P3/P4/P6/P9 四路并发达成**全仓 `0 kotlin_fallback` + `0 kotlin_preparse` 双零**与**总边界违规断崖跌至 `37`（消除 91.1%）**（仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 op `5`（自然排序）开放 16 MiB `largeRequest`。
  - P9 全仓最后 2 条 `kotlin_fallback` 清零（`natural.rs` + `NaturalSortComparator.kt` + `CommonUtilitiesTest.kt`）：新增无损 UTF-16 分词帧（`TOKENIZED_UTF16`，支持孤立代理项、Emoji、全角数字与超长键），前置包长判定后 fail-closed 调 Rust，**全仓 `kotlin_fallback` 从 `160` 清零至 `0`**。
  - P3 站点匿名无 Cookie `POST` 与无 Cookie `ISOLATED` `Authorization` 接入 Rust `openExchangeV1`（`SiteHttpExchange.kt` + `PublicHttpTransport.kt` + `NativeSiteExchangeTest.kt` + `docs/DATA_MEDIA_SECURITY.md`）：直接复用 `SiteHttpRequest.body` 避免触碰 `SingleUseRequestBody`，集中使用 `openCall` 消除 `SiteHttpExchange.kt` `java_network`（全仓 **`17 -> 16`**），受控 TLS 验证 POST 上传、重定向剥离 `Authorization` 与零 Cookie 隔离。
  - P4/P9 移除生产源集遗留 Kotlin Room DDL 回退（`LibrarySearchIndex.kt` + `RavenDatabaseSeed.kt` + `NativeSchemaMigration.kt` + `RavenDatabase.kt` + 删除 9 个历史迁移回退文件 + `NativeSchemaMigrationTest.kt`）：`MIGRATION_1_2`..`MIGRATION_19_20` 保留为 fail-closed Rust op `507` 别名，历史 Kotlin DDL 整体迁入 `NativeSchemaMigrationTest.kt` 保持字节级对照（JVM 测试文件数与 `@Test` 数零变化），**`room_write` 从 `131` 断崖降至 `15`（`-116`）**。
  - P6 下载完整性与恢复确定性矩阵加固（`media/{file_download,gallery_download,video_download}.rs` + `FileDownloadRecoveryContractTest.kt` + `docs/superpowers/acceptance/P6/20261224/p6-p7-contracts.md`）：修复 `gallery_download.rs` 32 位长度溢出、零字节审核与整本缺页误完成 3 处缺陷，扩展非法路径零写入与截断文件恢复契约，补齐确定性验收矩阵并诚实标注待真机项。
  - 实测：Rust 单测增至 **`551`（`--locked`） / `581 + 6`（`--all-features`）**（`+10`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`37`**（`-119`，较基线 `418` 累计消除 **91.1%**：`java_network=16`、`room_write=15`、`service_retry=4`、`prefs_store=1`、`native_load_fallback=1`，**`kotlin_fallback=0`、`kotlin_preparse=0`**）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=249 returned=5633 targetReturned=606`、`allMissing=174`、`Fixtures covered=19/19`）、红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:core:database:compileDebugAndroidTestKotlin`、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（交叉编译 `aarch64-linux-android`）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十四批 P5/P7/P8/P9 四路并发深水区收口（Rust `--all-features` 突破 **600 项测试**、`allMissing` 直降 20 项至 `154`，仅本地 `main`，未推送）
  - P9 缺库 / 错 ABI / 坏协议 fail-closed 加固（`RustParsers.kt` + `RustCoreStartupVerifier.kt` + `RustCoreStartupVerifierTest.kt` + `RustContractNativeTest.kt` + 新增 `docs/superpowers/acceptance/P9/20261224/fail-closed-and-build-matrix.md`）：新增 `RustParsers.loadOrThrow()` 并接入启动校验保留原始 `UnsatisfiedLinkError` 根因；收紧 V2 帧长校验并验证坏协议版本、截断帧与零 legacy 计数；建立 P9 构建矩阵与 fail-closed 台账。
  - P8 备份与账号凭据恢复契约加固（`database/backup.rs` + `BackupCodecTest.kt` + `SessionVaultMigrationTest.kt` + `BackupRestoreViewModelTest.kt` + 新增 `docs/superpowers/acceptance/P8/20261224/backup-and-session-contracts.md`）：锁定旧 v1→v2 备份兼容、错误口令、篡改/截断密文、重复恢复幂等、中断恢复不破坏本地数据及 `SessionVault` 损坏记录与跨站 AAD 隔离。
  - P5 热点 `missing` 收口（`books/{baozi,guazi,wnacg}.rs` + `BaozimhParser.kt` + `GuaziParser.kt` + `WnacgReader.kt`）：ops `359 / 363 / 370` 改用显式空页与结构化错误码帧，移除 Kotlin 滑片解析回退，三项操作 `Missing` 全部清零（`12 -> 0`、`4 -> 0`、`4 -> 0`），`allMissing` **`174 -> 154`**（`-20`），`targetReturned` **`606 -> 626`**。
  - P7 播放与会话生命周期矩阵加固（`media/{audio_playback,lifecycle,stall,stream}.rs` + `PlaybackSessionContractTest.kt` + `docs/superpowers/acceptance/P6/20261224/p6-p7-contracts.md`）：补齐音频焦点、耳机拔出、轮询去重、单会话替换、监听释放、卡顿降级上限与源切换耗尽单测；追加含 32 处精确测试引用的 P7 确定性验收矩阵并诚实标注待平板项。
  - 实测：Rust 单测增至 **`564`（`--locked`） / `594 + 6 = 600`（`--all-features`）**（`+13`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描稳守 **`37`**（`0 kotlin_fallback`、`0 kotlin_preparse`）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=249 returned=5653 targetReturned=626`、`allMissing=154`、`Fixtures covered=19/19`）、红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十五批 P5/P8 四路并发大幅压缩 `allMissing`（**`154 -> 61`，单批 `-93`**）与更新/后台/微件契约落盘（仅本地 `main`，未推送）
  - P5 `:sites:comic` 热点 `missing` 收口（`books/{chapters,copy_hot,wnacg}.rs` + `HipmhChapterApi.kt` + `CopyHotParsers.kt` + `WnacgParsers.kt`）：ops `306`（21）、`398 / 328`（14）、`321`（8）改用显式状态/拒绝帧，保持 `TruncatedCatalog` 与 `ParseError` 契约且零回退。
  - P5 `:sites:gallery` 热点 `missing` 收口（`gallery/{links,wordpress}.rs` + `WordPressPhotoRoutes.kt` + `FoamGirlConfig.kt` + `WordPressArticle.kt`）：ops `238`（10）、`239`（6）、`236`（9）、`261`（1）改用显式零帧/未匹配帧，ops `223/231` 契约不变。
  - P5 `:sites:novel` + `:sites:video` 热点 `missing` 收口（`books/copy_novel.rs` + `CopynovelParsers.kt` + `video/{listings,api,listings/albums}.rs` + `HanimeSources.kt` + `HuaziSitePlugin.kt` + `LeakGalleryParser.kt`）：ops `361`（16）、`150`（4）、`176`（3）、`192`（2）改用显式空页/错误帧（`192` `CleanTests 9 -> 11`）。
  - P8 更新器/启动检查/后台维护/微件契约加固（`RavenUpdaterTest.kt` + `StartupUpdateCheckTest.kt` + `RavenBackgroundMaintenanceWorkerTest.kt` + `FeatureWidgetContractTest.kt` + 新增 `docs/superpowers/acceptance/P8/20261224/updater-background-widget-contracts.md`）：锁定降级版本、包名/签名指纹不符、离线失败与进程重建幂等（保持纯 JVM 与 `@Test` 计数 `13/8/5/6` 不变，核对全部 13 处台账引用）。
  - 实测：Rust 单测增至 **`569`（`--locked`） / `599 + 6 = 605`（`--all-features`）**（`+5`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；`check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=249 returned=5746 targetReturned=628`，**`allMissing` 从 `154` 骤降至 `61`（`-93`）**，`Fixtures covered=19/19`；边界扫描稳守 **`37`**（`0 kotlin_fallback`、`0 kotlin_preparse`）；红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十六批 P5 四路并发将五组站点夹具 `allMissing` 从 **`61` 压降至 `6`（单批 `-55`）**，全部 **19/19 追踪 op 达成 `0 Missing / 0 Rejected`**（仅本地 `main`，未推送）
  - P5 `:sites:audio` 全清零（`asmr100.rs` + `asmr100/{catalog,track_tree,works,works/detail}.rs` + `Asmr100{DirectoryParsers,Lookup,NativeTracks,NativeWorks}.kt`）：ops `2/3, 30, 33, 39, 44, 46` 全部改用显式状态/无效帧，`:sites:audio` 10 处 `missing` 清零（`0 missing / 0 rejected`），追踪 `op=33` `CleanTests 15 -> 18`。
  - P5 `:sites:comic` 14 项 op 收口（`books/{nhentai,hitomi_info,copy_hot,eh,jm_feed,catalog,hipmh_work,wnacg}.rs` + 对应 10 个 Kotlin 解码器）：ops `394, 352, 329, 368, 377, 324, 330, 351, 354, 372, 373, 384, 385, 391` 全部改用显式拒绝/空状态帧（`-22` `missing`，追踪 `op=372` `CleanTests 15 -> 16`），仅余 Hitomi 二进制索引 `op=1`（3）与 `op=319`（1）。
  - P5 `:sites:gallery` + `:sites:novel` 收口（`gallery/{images,wordpress,coswives}.rs` + `linovelib.rs` + `books/copy_novel.rs` + 对应 6 个 Kotlin 解码器）：`:sites:gallery` ops `211, 222, 225, 226, 236` 与 `:sites:novel` ops `317, 322, 323` 全部改用显式空/错误帧（`:sites:novel` 达成 `0 missing / 0 rejected`，追踪 `op=222` `CleanTests 32 -> 33`）；`op=262` 因被 `RustDeviceContractTest` 与 `SiteCatalogSyncerTest` 直接调用而保持原线格式。
  - P5 `:sites:video` 收口（`video/{api,listings,listings/directory,listings/player,listings/public_page}.rs` + `NativeVideoResult.kt` + 8 个 Kotlin 解码器）：ops `134, 138, 142, 148, 171, 174, 175, 177, 194, 423` 全部改用显式状态/空帧（`-13` `missing`，追踪 `op=171` `CleanTests 5 -> 6`、`op=175` 保留 2 处预期 `rejected`）；仅历史单测直调的 `op=186` 保持原线格式（不以未消费字节制造假 `rejected`）。
  - 实测：Rust 单测增至 **`582`（`--locked`） / `612 + 6 = 618`（`--all-features`）**（`+13`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；`check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=249 returned=5801 targetReturned=635`，**`allMissing` 从 `61` 降至 `6`（`-55`）**，`allRejected=29` 零新增，`Fixtures covered=19/19` 且全部 `0 Missing / 0 Rejected`；边界扫描稳守 **`37`**（`0 kotlin_fallback`、`0 kotlin_preparse`）；红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（含 ARM64 交叉编译）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十七批 P3/P4/P5/P7/P9 四路并发将**全仓边界违规首次压破 30（`37 -> 29`，消除 `93.1%`）**、站点 `allMissing` 压至 **`2`**、`:core:database` 940 处 `missing` 清零（仅本地 `main`，未推送）
  - P4 `room_write` 压降与 DB 查询清 miss（`LibrarySearchIndex.kt` + `NativeQueries.kt` + `rust/raven-parsers/src/database/queries.rs`）：移除 4 个死迁移方法 `migrateFrom8..11`（`room_write` **`15 -> 11`**，`RoomTransactionRunner` 与 `dropTriggers`/`rebuildIndex` 因 `RustDeviceContractTest` 显式覆盖而保留）；ops `500/504` 对不支持 `(op, count)` 返回显式空帧并经 `NativeSql` 解包，`:core:database` `op=500`（`missing 912 -> 0`）与 `op=504`（`missing 28 -> 0`）共 **940 处 `missing` 全部清零**（`0 rejected`）。
  - P3 `:core:network` `java_network` 压降（`SiteConnectionWarmer.kt` + `SiteTagBridgingCallFactory.kt` + `NativeSiteExchangeTest.kt`）：匿名 `HEAD` 预连改经 `executeExternalPublicGet` 走 `PublicHttpTransport`（真正预热 Rust 连接池），`SiteTagBridgingCallFactory` 复用 `taggedMediaCallFactory`，**`java_network` 从 `16` 降至 `12`（`-4`）**，并在现有 `@Test` 中补齐 HEAD 原生预连/禁跳转/取消/无 Cookie 断言（`@Test` 计数不变）。
  - P5 Hitomi 二进制索引清 miss（`rust/raven-parsers/src/hitomi.rs` + `HitomiSearch.kt` + `HitomiProtocol.kt`）：`op=1`（3 次）与 `op=319`（1 次）改用显式错误状态帧，`:sites:comic` 达成 `0 missing`，全站 `allMissing` 从 **`6` 压降至 `2`**（`allRejected=29` 零新增）。
  - P7 `:core:media` `op=140` 清 miss 与 P9 残余边界台账（`rust/raven-parsers/src/video/subtitles.rs` + `AudioSubtitleTimeline.kt` + 新增 `docs/superpowers/acceptance/P9/20261224/residual-boundary-audit.md`）：`op=140` 改用显式状态帧移除生产 Kotlin 回退（`missing 3 -> 0`、`0 rejected`）；落盘全部残余边界逐项台账与平板上线补测清单。
  - 实测：Rust 单测增至 **`587`（`--locked`） / `617 + 6 = 623`（`--all-features`）**（`+5`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；`check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=249 returned=5805 targetReturned=635`，**`allMissing=2`**、`allRejected=29`、`Fixtures covered=19/19`；边界扫描降至 **`29`**（`java_network=12`、`room_write=11`、`service_retry=4`、`prefs_store=1`、`native_load_fallback=1`，`kotlin_fallback=0`、`kotlin_preparse=0`）；红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（含 ARM64 交叉编译）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十八至三十批 OMP 并行收口与 `RavenAudit34` 本地模拟器全套回归（边界违规压至 **`18` 条 / 消除 `95.7%`**，三类清零；模拟器 10 组 **59/59 全通过** + P9 缺库实机 fail-closed 实证，仅本地 `main`，未推送）
  - **Batch 28**：`SignedOriginCalls` 收敛至 `ExternalPublicHttp.dispatchCallFactory`（`-3 java_network`）并同步 `docs/DATA_MEDIA_SECURITY.md`；严格核验并登记 2 条 WorkManager（op `727`）与 3 个交互式 WebView 平台桥（`rust-boundary-allowlist.json` + `platform-bridges.md`），**全仓边界违规从 `29` 降至 `18`**（`service_retry=0`、`kotlin_fallback=0`、`kotlin_preparse=0`，`java_network=5`、`room_write=11`、`prefs_store=1`、`native_load_fallback=1`，已登记平台桥 `25` 条）；新增 `acceptance/P8/20261224/plan-checklist-audit.md` 逐项核对 11 个计划点名测试与 55 个 P0–P9 复选框。
  - **Batch 29**：`SwitchablePreferencesDataStore` / `SettingsPreferenceImport` / `CoreDatabaseModule` 改为严格懒加载旧 DataStore（全新安装或已迁移后零实例化）；新增计划点名 P1 设备测试 `app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt`（5 项，`androidTest` 计数同步更新为 **204 处 / 74 文件**）；`NativeSiteExchangeTest` 补齐中途断流/重置连接确定性故障注入，`NativeDownloadFailureTest` 补齐 `GalleryRetryWakeupWorker` op `727` `WAKEUP/RESUMED` JVM 断言；`2026-12-21-raven-rust-capabilities.csv` 881 行 `base` 实测列按 `:nativeRegression` 诚实回填（保留 4 行真机与 845 行 `update`），`P1/20261221/contract.md` 补齐遥测口径说明。
  - **Batch 30（模拟器实测与 P9 库级构建修复）**：修复 `core/database/build.gradle.kts` 与 `core/media/build.gradle.kts` 使零参数库级 `androidTest` APK 默认打包 `arm64-v8a/libraven_parsers.so`，为 `RavenDatabaseMigrationTest` / `PersonalDataRetentionRoomTest` / `NativeMediaCommandsAndroidTest` 补齐 `@Before RustParsers.loadOrThrow()`，并修正 `NativeBoundaryAndroidTest` 重放写 `Outcome.Empty` 断言。在本地模拟器 `RavenAudit34`（API 34 `arm64-v8a`）上零参数实测 10 组核心 `androidTest` **59/59 全通过**，并以 `--abi x86_64` 实证缺库 fail-closed 立即抛出 `RustCoreStartupException`（详见 `acceptance/P9/20261224/emulator-full-regression.md`；物理平板 `25079RPDCC` 仍离线，诚实标为待真机补测）。
  - **Batch 31（物理平板 `25079RPDCC` 最终实测与 Section B/C/D 收口，仅本地 `main`，未推送）**：无线 TLS ADB 恢复连接 `25079RPDCC`（API 37 `arm64-v8a`，`PROXY=null`）。12 组零参数核心 `androidTest` **63/63 全通过**（含带屏 `CompletedDownloadPlaybackAndroidTest` `5.932s` 与 `NativeSourceAndroidTest` 3/3 `17.942s`）；修复 `tools/site-canary/build.gradle.kts` 挂载 `:buildRustHost`、`tools/plugin-bench/kotlin/ParserBench.kt` 适配 `source.location` 与 `select().firstOrNull()`，并修复 `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` 与 `SiteConnectionWarmer` 启动 op `811` 预连的竞态。Section C 公网 `publicPage`、受控 `controlledServer`、拷贝双站 `controlled` + `fixture`（零 miss）与 `SiteCatalogUpdateAndroidTest` 全通过（`SiteIsolationTest`/`WorkPluginIsolationTest` 因缺外部 `samplefeed.dex` 跳过）；Section D `tools/plugin-bench/run.ps1 -Runs 3`（每项每种实现 180 样本）14/14 项 P50 全部加速（`1.31x–25.96x`，零回归）。随后恢复零参数 `arm64-v8a` Debug APK 装回平板（详见 `acceptance/P9/20261225/tablet-final-evidence.md`）。

### P10　独立验收与交付（未开始）

四项结论目前全部是「未验收」：业务全部 Rust、Kotlin 仅 UI、功能与用户数据、性能收益。
独立验收需要另取交付源码独立构建、重跑 A–D 段命令与 P1–P8 新用例，并由验收人复核——执行者不得自行改成「通过」。

## 3. 本轮新增：跨线程后台原生读的增量流式交付

**目标**　把「原生一次性读完整份正文再返回」改成「后台线程读 + 消费方按需拉取」。

| 环节 | 归属 | 说明 |
|---|---|---|
| `openV1(packet)` | 调用线程 | 校验请求包、加载平台信任根、登记句柄即返回；返回 0 表示发包前不可用，宿主回退 OkHttp |
| 后台读取 | Rust 运行时线程 | 响应流在 `raven-https` 线程读取，正文切成 ≤64KB 投递块，经深度 4 的有界队列下发 |
| `nextV1(handle, waitMs)` | 消费线程 | 拉取 pending / head / chunk / done / failed；宿主每 50ms 轮询取消标记 |
| `closeV1(handle)` | 任一线程 | 释放句柄并中止后台任务（Tokio 任务句柄） |

| 证据 | 位置 |
|---|---|
| 设计与判定 | `docs/superpowers/acceptance/P3/20261221/incremental-delivery.md` |
| 迁移前失败依据 | `docs/superpowers/acceptance/P3/20261221/incremental-delivery-before.txt`（`ran=176 failed=3`） |
| 场景矩阵 | `docs/superpowers/acceptance/P3/20261221/controlled-server-scenarios.md` |
| 最新原生回归 | `ran=181 skipped=0 ignored=0 failed=0`；op 811 成功 42/失败 11，812/813/814/815 失败 4/1/2/4 |

**接手者必须知道的语义变化：**

1. `readV1` 已删除，改为 `openV1` / `nextV1` / `closeV1`；Rust 请求包**末尾新增一个整数字段**（本跳剩余调用超时）。改包格式必须 Kotlin 与 Rust 两端同步，否则解析会被判为不可用并静默回退 OkHttp。
2. 流式正文的 `ResponseBody.contentLength()` 返回 `-1`，长度上限由 Rust 在读取过程中执行，Kotlin 侧按同一上限兜底。
3. 响应头里的 `Set-Cookie` 现在随响应头到达即入库（与 OkHttp `BridgeInterceptor` 一致）；此前正文截断会连带丢弃该 Cookie。
4. 页面读取的消费方仍把正文收成 `ByteArray`（`SiteHttpResponse.body` 契约未变）。**本轮没有测量峰值内存，不要引用内存收益结论。**

## 4. 门禁与复现命令

四道门禁（提交前必跑）：

```powershell
.\gradlew.bat testDebugUnitTest detekt --no-daemon
pwsh -NoProfile -File scripts/check-redlines.ps1
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features
cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings
```

原生回归（需先构建宿主原生库）：

```powershell
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :core:network:nativeRegression --no-daemon
```

当前基线数字：Rust `cargo test --locked` **587** 单测；`--all-features` **617** 单测 + **6** 集成（含 `sqlite` 特性下的驱动/schema/连接层）；JVM `@Test` **3679** 处（689 个文件）、`androidTest` `@Test` **204** 处（74 个文件）；模块 21、Room 表 35、活跃站点 39、领域仓储 22、版本 1.1.15/56。

## 5. 未完成清单（建议接手顺序）

| # | 事项 | 阻塞 | 验收标准 |
|---|---|---|---|
| 1 | ~~P3 设备侧复跑四项用例~~ **已完成 2026-12-22** | — | 逐项 `OK (1 test)`；原始输出与摘要见 [acceptance/P3/20261222/device-evidence.md](acceptance/P3/20261222/device-evidence.md)。含 copynovel 小说正文（`novel|ok`）。未覆盖：封面直连、目录逐页断言 |
| 2 | 媒体/封面/下载零整包消费 | 依赖 1 的设备证据与播放链路 | 流直接进播放器与落盘，进程被中断后不产生半份文件 |
| 3 | ~~P3 逐类传输归属核对表~~ **已完成 2026-12-22** | — | [acceptance/P3/20261222/transport-ownership-checklist.md](acceptance/P3/20261222/transport-ownership-checklist.md)：16 类逐项判定，附隐藏连接清点 |
| 4 | P5 站点逐能力收口（先拷贝双站）— **进行中，2026-12-22 首刀** | — | 已落：拷贝双站 `raw_response_to_complete_result` 桌面契约（直调 comic 10 + novel 7，插件级 armed comic 3 + novel 3，共 23 项，全部 `setLegacyForbidden`）；376/377/381/302/300/334 已改 Rust 直读原始 JSON（拷贝双站 packet 预切清零，Rust 单测 367→368）。见 [acceptance/P5/20261222/copy-raw-response.md](acceptance/P5/20261222/copy-raw-response.md)。能力 CSV 已回填拷贝双站 66/124 行（base 62/62 + update 4/62；余 58 行 `update`）的预期/证据，口径见 [P5/20261222/copy-raw-response.md](acceptance/P5/20261222/copy-raw-response.md) §4.2）；仍待：其余能力与 relamanhua 其余链路、能力 CSV 余行、P5 逐能力真机基线；其他站点 packet 预切属后续批次 |
| 5 | P4 数据库与偏好独占 | 风险最高，需先做回退演练 | 停用 Room 回调后查询/写入/订阅/重启一致，旧数据无损。开工盘点见 [acceptance/P4/20261222/status.md](acceptance/P4/20261222/status.md) |
| 6 | P6/P7 下载与播放状态机 | 依赖 4、5 | 续传不拼出损坏文件；后台重启不重复起两份任务 |
| 7 | P8 全仓清零 | 依赖 4–6 | `boundary.csv` 中未归类项为零 |
| 8 | P9 构建切换与旧路径退出 | 依赖 7 | 不传实验参数即走 Rust；缺库/错 ABI/坏协议版本明确报错 |
| 9 | P10 独立验收 | 依赖 8，且须由验收人执行 | 四项结论分别签署，不得由执行者代签 |
| 10 | ~~补齐 `bridges.csv`~~ **已完成 2026-12-22** | — | 登记 10 条规则条目（16 个位置），违规 427 → 411（同版扫描器）；同时修正 `kotlin_fallback` 规则（移除 33 条误报、补回 98 条真实回退，自测新增三组夹具）；见 [acceptance/P0/20261222/platform-bridges.md](acceptance/P0/20261222/platform-bridges.md) |

## 6. 接手者红线与注意事项

- 只做本地 commit；不 push、不打 tag、不创建或修改 GitHub Release、不分发安装包。
- 只在 `com.raven.app.debug` 上做真机调试；不触碰正式包 `com.raven.app`、发布证书、签名材料与用户数据；不清数据、不卸载用户应用。
- 不因某站超时、授权不足或旧路径难迁而删功能、放宽断言或缩小测试分母。
- 不启用 `org.jetbrains.kotlin.android` 与 `kotlin-kapt`；KSP 仅限 `:core:database`；插件与依赖版本以 `gradle/libs.versions.toml` 为准。
- 每批先写能暴露旧行为的测试并保留失败依据，再实现、复测、提交可复现证据；每批写明仍在 Kotlin 执行的逻辑。
- 增删 `@Test` 必须同步 `README.md` 与 `docs/ONBOARDING.md` 的计数，并用 `scripts/audit-stats.ps1 -Verify` 复核。
- 正则字面量 `}` 与 `]` 必须转义为 `\}` / `\]`；`Regex` 在 ART 上的崩溃只会在真机复现。
- 视频自动播放绝不自动全屏；禁止跨模块 `when (siteId)`、全局可变 `SiteRegistry.current`、`Thread.sleep`、每请求新建 `OkHttpClient`、吞异常、硬编码 `Color(0x...)`、套娃 `AlertDialog`。

## 7. 建议的第一个小时

1. 读 `AGENTS.md`、本文件、`docs/superpowers/acceptance/P3/20261221/README.md`。
2. `git log --oneline origin/main..HEAD` 看清未推送的提交，不要 reset。
3. 跑第 4 节的四道门禁，确认基线是绿的。
4. `adb devices` 看平板是否在线；在线则先补第 5 节第 1 项的四条设备用例。
5. 平板仍离线时，启动本地模拟器 `RavenAudit34` 跑设备用例（步骤与证据见 [acceptance/P4/20261223/emulator-evidence.md](acceptance/P4/20261223/emulator-evidence.md)）；收尾等平板在线再复跑一遍。
