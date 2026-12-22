# Raven 全量 Rust 迁移与独立验收方案 · Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
>
> **交接约定**　以上为 Superpowers 的执行方式。其他工具可直接按本文的任务、测试和交付物执行。执行者填写自测结果，独立验收人复核源码、重新构建并在真机复测后填写验收列。本文件描述待办工作，所有方框初始均未勾选。

**Goal:** 让 Kotlin 只承担界面展示和交互，Rust 实际执行站点插件、网络、存储、下载、媒体策略及其余业务，保留现有功能、用户数据和站点独立更新能力。

**Architecture:** 沿用 21 个 Gradle 模块和现有 Rust crate。界面提交用户意图，Rust 持有业务状态，执行 I/O，返回可渲染的状态与必要的平台指令。Android 只执行受平台约束的操作，桥接代码逐项登记，单独核算。

**Tech Stack:** Kotlin、Jetpack Compose、Android SDK、JNI、Rust 2021（当前最低 1.88）、Tokio、reqwest、rustls、SQLite。Room、DataStore、OkHttp 及现有站点 DEX 是迁移阶段需要核对的依赖。

**Spec:** 先读 [AGENTS.md](../../../AGENTS.md)、[架构](../../ARCHITECTURE.md)、[插件契约](../../SITE_PLUGIN_GUIDE.md)、[站点能力](../../SITE_CHANNELS.md)、[数据与媒体](../../DATA_MEDIA_SECURITY.md)、[原生验证](../../NATIVE_SOURCE_VALIDATION.md)、[性能基线](../../PERFORMANCE.md)。逐站交付使用 [41 行验收台账](2026-12-21-raven-rust-sites.csv)。

## Global Constraints

- 保持 minSdk 24、targetSdk 36、compileSdk 37.1、JDK/JVM 17、AGP 内置 Kotlin。依赖按仓库目录和锁文件管理。禁止 kapt，KSP 仅限 `:core:database`。不恢复文件、函数、参数或复杂度上限。保留协议长度、内存、并发与安全防护。
- 保留 [设计规范](../../../DESIGN_GUIDE.md) 和现有交互。禁止视频自动全屏、跨模块 `when (siteId)`、全局可变 `SiteRegistry.current`、`Thread.sleep`、每次请求新建客户端、吞异常或取消、用假数据掩盖失败。
- 凭据经 SessionVault 加密。业务控制面只传不透明句柄，凭据仅在授权的目标请求内短暂使用。日志、测试夹具、备份、CDN、更新器及外发报告不得包含会话或私密内容。插件包不得带原生动态库。
- 只在 `com.raven.app.debug` 做真机调试。保护正式包 `com.raven.app`、签名、版本和现有用户数据。禁止清数据、卸载用户应用、触碰签名材料、推送、打标签、发布或分发。不得借迁移修改发布证书校验。
- 不因某站超时、授权不足、旧路径难迁而删除功能、放宽断言或缩小测试分母。保留旧版兼容样本，并明确区分已通过、未测、失败、受阻、不适用和用户豁免。

## Review Focus

1. VPN 开启时，拷贝站点按开关走指定网络。共享 CDN、重定向、网络切换不让其他请求离开系统路由。见 P3。
2. 翻页取消、切账号和迟到响应不会污染新页面或会话。真正的读取中断仍算失败。见 P1、P3。
3. 数据库升级在写入中断电，重新启动后只能看到完整旧状态或完整新状态，收藏、进度和下载记录可核对。见 P4。
4. 下载续传时服务端忽略 Range 或资源已变，不能拼出损坏文件。后台重启不会同时启动两份任务。见 P6。
5. 只要已启用的独立插件仍调用 Kotlin 业务，或旧包可让冻结站重回浏览列表，就不能通过。见 P2、P5、P9。

---

## 怎样交给其他工具

可把下面一段连同本文和 CSV 直接交给执行工具。

> 在 Raven 当前工作区按本方案实施。先交 P0 基线、P1 契约与 P2/P3 的拷贝双站样板，跑通后按依赖并行推进。每批先写能暴露旧行为的测试，保留失败依据，再实现、复测、提交可复现证据。不得覆盖工作区原有改动。不要把包装 JNI、保留隐式回退、减少站点或只跑模拟器算成完成。每批写明仍在 Kotlin 执行的逻辑。独立验收列留空或保留“未验收”，不发布。

### 交接时的实况

> **当前进度与未完成清单见 [交接记录](../HANDOFF.md)**（2026-12-22 更新）：P0、P1、P2 已完成，P3 进行中，P4–P9 未开始，P10 未开始；本文的方框是给执行者与验收人逐项打勾的追踪表，不作为进度结论的依据。向他人交代从哪里开始看、从哪里开始做时，直接引用该文件第 0.1 节的话术。

2026-12-21 的观察点为 `HEAD f7672c78`，版本 `1.1.15 / 56`。工作区含大量未提交及未跟踪源码。仅检出该提交或导出普通 `git diff` 会丢掉部分迁移成果。重新接手时以 P0 保存的实际文件为准。

| 范围 | 已经具备 | 距离目标还缺什么 |
|---|---|---|
| 构建与 JNI | 可选 `raven.rustPlugins`，V1 帧和操作统计 | 默认关闭，存在空返回和 Kotlin 回退。要证明普通构建及各进程实际使用的实现 |
| 插件 | 五组站点已有 Rust 解析和请求逻辑 | Kotlin 仍可预切 HTML、补字段、执行账号和媒体逻辑。独立插件和基础包要分别核验 |
| 网络 | Rust 可对符合条件的匿名无缓存 GET/HEAD 实际建连 | 有凭据、缓存、Range、图片、媒体、特殊路由等仍有 OkHttp 执行路径 |
| 数据库 | Rust 生成查询和变更，参与事务控制 | Room 仍掌握连接、绑定、执行、映射或通知，偏好设置另有存储 |
| 媒体与业务 | 已有下载、播放、排序、搜索、合并等原生操作 | 队列、恢复、服务决策、仓库和 ViewModel 仍需按调用链清点 |

### 两项结论必须分开

| 结论 | 允许留下 | 拒收条件 |
|---|---|---|
| **业务全部 Rust** | Kotlin 界面和逐项审过的 Android 薄桥 | Kotlin、Java、下载的 DEX、脚本或 SDK 回调仍自行决定站点规则、业务 I/O、队列、重试或持久化 |
| **Kotlin 仅 UI** | Compose、主题、导航展示、界面状态映射、输入事件、必要 UI 生命周期 | 上一项未通过，或生产 Kotlin 中还有非 UI 桥接、后台组件、业务 DTO 转换或决策。仍有薄桥时单列文件及原因，明确标为未达字面目标 |

Android 必需的系统接入可以保留。例如 Keystore 操作、网络句柄和绑定、SAF 文件描述符、通知显示、MediaSession、解码器和系统回调。优先从 Rust 通过稳定 NDK/JNI 接口调用。必须由 JVM 提供的 Android 入口可用最小的无策略平台适配器或生成绑定。逐个列出输入、输出、所在进程、平台依赖、为何不能移除及对应测试。禁止把业务换成 Java、藏进生成代码或移动目录充当迁移。

**决策归属的判断方法**　断开 UI 后，用同一条输入在 Rust 测试中能独立得出下一次请求、目标网络、数据库写入、下一个任务和错误状态。平台适配器只返回系统事实或执行明确指令，无法自行改变结果。最终检查还要追到实际套接字、数据库连接和文件写入者。

### 并行顺序与文件归属

文中路径从仓库根计算。`R/` 表示 `rust/raven-parsers/src/`。`K(模块)/` 表示该模块的 `src/main/kotlin/com/raven/app/` 加对应包路径，如 `K(core/network)/` 为 `core/network/src/main/kotlin/com/raven/app/core/network/`。`K(app)/` 直接到 `com/raven/app/`。站点 SPI 特例为 `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/`。测试文件将 `main` 换成 `test` 或 `androidTest`。下文标“新增”的测试名与文件名为建议实现，现有等价测试可直接扩展。

| 批次 | 可并行工作 | 汇合条件 |
|---|---|---|
| 0 | 集成人冻结基线与契约。各组只做盘点、样本和失败测试 | P0、P1 完成，明确每个入口的归属 |
| 1 | 插件组做 P2 兼容协议，网络组做 P3，存储组做 P4。先用拷贝漫画和拷贝轻小说贯通一条链 | 两站从 UI 到真实网络、Rust 解析、收藏落盘、重启读取均通过，普通站点对照不受分流影响 |
| 2 | 按站点组做 P5。媒体组用已确认的传输和存储契约做 P6、P7。功能组做 P8 | 每条生产调用链有证据，合并后重跑，消除临时双实现 |
| 3 | 集成人执行 P9，另由验收人独立完成 P10 | 两项结论、兼容性、真机和性能分别判定 |

仅集成人修改共享 JNI 操作表、`R/lib.rs`、`R/wire.rs`、Gradle、依赖锁、站点索引和公共测试入口。各组先约定独立文件和契约。漫画与小说共用协议只由一人维护。每批产出独立补丁或经授权的本地提交，附测试输入、先失败后通过的摘要、未迁项与回退操作。保留他人的改动。

## 执行清单

### P0　锁定比较对象和覆盖分母

涉及 `settings.gradle.kts`、`app/build.gradle.kts`、`app/site-base.sha256`、`app/src/main/assets/site-base-index.json`、`K(core/model)/SiteManifest.kt`、`SiteModels.kt`、`SitePlugin.kt` 和全部生产源集。建议新增 `tools/plugin-bench/check-rust-boundary.ps1` 与其自测夹具。

- [ ] 记录提交、工作区真实变更、未跟踪源码清单、工具链、构建参数、APK/原生库/基础包摘要、设备 API/ABI、网络条件。仅对明确的源码、资源与依赖清单做内容摘要。不得归档密钥、用户数据或整个工作目录。保存可复现的迁移前副本。
- [ ] 为每条能力记下 `模块 / 文件及符号 / 来源进程 / 操作 / 当前决策者 / 实际执行者 / 目标 / 测试 / 证据`。扫描 main、debug、release、变体、生成代码、反射、JNI 回调、插件包和启动时依赖注入。包括 `:core:common`、`:core:model`、`:core:designsystem` 中可能夹带的业务，列出纯构建工具和测试代码的排除依据。
- [ ] 新增 `boundary_detects_hidden_execution`。在临时样例中加入 Kotlin 预解析、Java 网络调用、Room 写入及服务自行重试，确认扫描器分别报错。删掉一站或一个能力、清空设备报告也必须失败。先在当前工作区运行并保留真实待迁清单。
- [ ] 对照注册表、基础包、实际启用版本和 [账号能力](../../RAVEN_ACCOUNT_ELIGIBILITY.md) 展开 CSV。每个站点的“能力差异清单”链接到逐能力记录，按 `站点 × 能力 × 插件来源 × 场景` 逐条对照。快照中应有 13 视频、6 漫画、6 连载、11 图库、1 音频、2 小说，另有 2 冻结。台账只用于验收，运行时不再维护第二份站点名单。
- [ ] 用下文命令先跑迁移前基线，分开保存普通构建、Rust 开启构建、正式版固定基础包对照和实际启用插件的结果。已有失败给出可复现步骤，不预填“通过”。

### P1　确定 JNI 契约、取消与可观测性

修改 `K(core/common)/RustParsers.kt`、`K(app)/RavenApplication.kt`、`R/{lib,wire,device_metrics}.rs`、`rust/raven-parsers/Cargo.toml` 和必要的测试构建入口。新增 Rust 契约测试与 `app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt`。

- [ ] 先写 `stale_result_is_discarded`、`write_is_not_replayed`、`bad_frame_never_falls_back`。模拟发出请求后切账号、写入成功但回包丢失、截断帧及 ABI 不匹配。确认旧接口无法稳定区分这些状态。
- [ ] 在 V1 旁引入版本握手和明确结果。建议契约如下，字段由一个清单生成或用双端金样锁定。保留已有操作号语义，禁止复用旧号表示另一项操作。

```text
dispatch(version, requestId, operation, sessionEpoch, routeEpoch, payload)
  -> Ok(value) | Empty | Unsupported | AuthRequired | Challenge
   | Cancelled | Timeout | NetworkError | ParseError | StorageError | ProtocolError
cancel(requestId) -> cancelled | alreadyFinished
```

- [ ] 写操作使用持久化幂等标识或可核对的提交状态。无法判断是否提交时先对账，禁止自动重发。取消向下传到任务、网络与流，释放句柄，过期响应不写新会话和 UI。验证截断、尾部多余字节、长度溢出、无效编码、重复关闭、panic 和 Java 异常。大文件走分块或文件描述符，禁止主线程阻塞与整文件跨 JNI 复制。
- [ ] 测试构建按请求记录来源、操作、实际执行引擎、重试、取消、回退、耗时和结果。禁止记录正文、完整 URL、凭据和个人标识。新增“禁止旧业务执行”测试模式，在所有旧执行入口计数并立即失败。用故意触发旧路径的负例验证仪表有效，随后复跑上面三项测试。
- [ ] 迁移中保留原有可选构建用于基线比较。只对离线输入双跑，联网写、下载、数据库变更及账号操作只准由一个实现执行。最终生产路径移除 V1 的隐式业务回退。

### P2　解决插件独立更新与原生代码分发

修改 `K(app)/{SiteBootstrap,PublicSitePlugin,IsolatedSiteRunner,SiteWorkerService}.kt`、`K(feature/settings)/SiteCatalogSyncer.kt`、`tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/SiteBase.kt`、SPI 的 `SiteRegistry.kt`、`R/sites.rs`。先用 `mangacopy`、`copynovel` 和一个无关站点验证，再接 P5。

- [ ] 扩展 `SiteCatalogSyncerTest`、`FrozenSiteCatalogSyncTest`、`SiteBaseAssetsContractTest`、`SiteIsolationTest` 和 `WorkPluginIsolationTest`。新增 `installed_update_cannot_reintroduce_kotlin`，固定相同站点分别从基础包、有效更新、过期更新、损坏包、旧 DEX 和不兼容宿主启动。先复现仅基础包测试发现不了的实现差异。
- [ ] 列出目前能独立更新的行为和旧客户端兼容要求。建议 Rust 引擎随宿主 APK 分发，签名站点包只携带版本化、受限的声明式规则和资源，由 Rust 解释。校验签名、摘要、宿主最低版本、能力集、站点和目标域。本地固定基础包与更新回滚沿用可信来源。规则无权任意联网、访问文件或读取凭据。保留现有隔离与权限边界。
- [ ] 在本地测试通道证明无需重装 APK 即可更新一条真实规则、拒绝篡改、原子切换并回退到上一个可信版本。覆盖进程重启、离线、旧用户已有的更新和老客户端仍读旧通道。不得直接改线上目录或让客户端自行下载 `.so`。
- [ ] 若新行为需要宿主新增能力，明确标出所需版本。旧 DEX 只可作为过渡兼容或测试对照。凡独立更新能力缩水、需要修改线上协议或旧包仍承接生产业务，列为待决事项，保留原功能并暂停该项切换。不得单方面取消独立更新。
- [ ] 记录每次实际解析到的包来源、包版本、摘要和运行引擎。设备若恰好只装了基础包，另用受控的可信测试更新验证覆盖路径，两次加载同一包不算双路径。

### P3　Rust 实际联网，先打通拷贝双站

修改 `R/network.rs`、`R/network/{https,exchange,cookies}.rs`、`R/http_body.rs`、`R/lan_http.rs`、`K(core/network)/{PublicHttpTransport,SiteHttpClient,SiteHttpExchange,RavenOkHttpPool,SignedOriginNetwork,SiteCookieJar,CopyDirectNetwork,NetworkMonitor,RavenImageLoaderFactory}.kt` 和 SPI 的 `CopyAppProtocol.kt`。

- [ ] 先扩展 `NativeSiteExchangeTest`、`RustTransportAndroidTest`、`CopyVersionComparisonAndroidTest`。新增 `transport_owner_by_request_kind` 与 `copy_route_isolated_across_redirects`。用受控服务端返回跳转、延迟首字节、半截正文、重置连接及不同 Range 响应。阻断旧客户端，确认当前未迁种类会被捕获。
- [ ] Rust 持有共享连接池、建连、TLS、代理协商、请求体、重定向、流式读取、解压、超时、缓存与重试。保留 EH/EX 共用账号、拷贝双站共用账号的既有映射，按账号、来源信任域、路由及网络代次隔离，网络变更淘汰旧池。Android 可提供系统代理、信任根、DNS 及指定网络绑定。保留证书、主机、目标地址、头部和响应长度校验。逐跳重新判定路由与凭据。
- [ ] 分别核对匿名读、认证读写、Cookie 更新、签名源、缓存协商、Range、图片与封面、Coil、Media3、下载、WebDAV、订阅、更新器、投屏中继和局域网通信。清点 WebView、其他 SDK 和后台预取的隐藏连接。用户操作的登录或验证页面按系统 UI 单列，禁止用 WebView 偷做常规业务请求。
- [ ] 直连开关默认关闭，保留现有用户选择。仅开启后、明确属于两站、HTTPS 443 且主机命中许可表时允许直连。无站点身份、仅共享 CDN、相似域名、其他站点全部服从系统路由。VPN 开启时验证其他站点确实跟随 VPN。无可用直连网络时返回可识别错误，遵守系统禁止绕行策略。
- [ ] DNS 与套接字绑定到同一已验证非 VPN 网络，连接前完成绑定。禁止进程级改网、仅凭禁用代理判直连或为了直连主动拉起移动数据。分别测试开关、Wi-Fi/移动网络变化、VPN 断连、跨域重定向、连接复用与并发封面。以脱敏网络选择及实际连接记录核实。
- [ ] 对照固定的 `v1.1.15` 基础包和当前实现，跑拷贝漫画、拷贝轻小说的相同夹具和同机实时测试。覆盖首页、二次打开、搜索、详情、目录、漫画图页、小说正文、封面。固定版本摘要按现有测试核验。可参照 [Kira](https://github.com/caolib/kira) 理解接口，行为依据是 Raven 基线和可复现响应。
- [ ] 网络读取报告把调用方取消且底层已取消、仍在使用时中断、长度不匹配、限流、超时分开。两端都有取消证据才能归入取消，缺一项需调查。历史两次中断保留为证据不足，补做确定性故障注入，不能靠成功重跑改写旧结论。

### P4　Rust 独占业务数据库和偏好设置

修改 `R/database.rs`、`R/database/{schema,queries,mutations,transaction,backup}.rs`，新增 `R/database/connection.rs`。核对 `K(core/database)/{RavenDatabase,CoreDatabaseModule}.kt`、`datastore/SettingsDataStore.kt`、`repository/`、DAO、导出的历史 schema 和 `core/database/src/main/java/com/raven/app/core/database/RoomWriterContext.java`。

- [ ] 先扩展 `RavenDatabaseMigrationTest`、`PersonalDataRetentionRoomTest`、`NativeLibraryDatabaseTest`。新增 `power_loss_keeps_one_complete_state`、`rollback_emits_no_rows` 和 `no_room_writer_after_cutover`。禁止 JVM 写入后，旧实现应暴露仍依赖 Room 的路径。
- [ ] 在一次性测试库验证 Rust SQLite 驱动及构建选项。按现有 v20 的 35 个实体逐一核对表、列、默认值、索引、约束、FTS4、分词器、触发器、内置片单、排序、空值、长整数和历史版本升级。验证各 ABI，记录 SQLite 链接方式与兼容性。保持既有数据语义，禁止破坏性重建。
- [ ] Rust 管理连接生命周期、参数绑定、预编译、游标、行映射、事务、并发、取消与提交后通知。先在同源的两个隔离副本上对比查询结果和写入后的完整逻辑状态，再切单一写入方。禁止 Room 和另一套 SQLite 同时写同一个库。离线对照包含空库、大库、重复写、锁争用、磁盘满、隐身模式和异常回滚。
- [ ] 在维护窗口阻止新写入，等待在途事务完成并关闭其他进程句柄。用 SQLite 一致性快照或安全 checkpoint 后的封闭副本处理 WAL。验证完整性、外键、FTS 检索和关键记录，再原子切换并记录恢复阶段。覆盖迁移前、中、后强杀进程重启，保证可重复执行。
- [ ] 以当前 71 个固定偏好键、2 类动态站点键为起点，迁移 DataStore、SharedPreferences 及各模块散落的偏好设置，保留默认值、用户分流开关、隐私设置、旧备份恢复日志和未完成下载。旧格式采用一次性、可重入导入，持久化校验成功才标记完成。Android Keystore 内密钥保持原位。
- [ ] 回退演练涵盖切换后新增的收藏和进度。优先保持旧版兼容的磁盘格式，不能无损回退时，先完成增量合并或向前修复。禁止用旧快照覆盖新写入。单独验证停用 Room 回调后真实查询、写入、订阅刷新和重启状态一致。

### P5　五组站点插件逐能力收口

每行可交给一组执行。入口类在 CSV，公共要求适用于每站，专项列只是容易漏测的部分。保留已有 `sites/<组>/src/test/` 样本和独立断言。

| 负责目录 | 活跃数 | 重点 Rust 文件 | 每组最少要追到的行为 |
|---|---:|---|---|
| `sites/video` | 13 | `R/video.rs`、`R/video/` | 目录、筛选、游标、旧结构、分集、播放源和鉴权状态 |
| `sites/comic` | 6 + 6 | `R/books.rs`、`R/books/`、`R/hitomi.rs` | 搜索索引、目录、锁定章节、图片顺序与处理、镜像和评论 |
| `sites/gallery` | 11 | `R/gallery.rs`、`R/gallery/` | 多页文章、首尾页去重、图源切换、跨域详情、图文混合视频 |
| `sites/audio` | 1 | `R/asmr100.rs`、`R/asmr100/` | 听单、账号、目录、标签、音轨、字幕和切源 |
| `sites/novel` | 2 | `R/books/`、`R/linovelib.rs` | 分卷、章节、正文分页、上下章、缓存和阅读进度 |

- [ ] 对每项 SPI 及扩展行为列出原始响应到完整结果的测试。涵盖首页多架、频道、下一页、搜索、详情、读播、链接、账号、写入、评论、媒体钩子、图片处理、限流、旧缓存和错误。原本不支持的能力提供描述符或基线证据。未测不能填“不适用”。
- [ ] 先在旧 Kotlin 提取器禁用时运行 `raw_response_to_complete_result`。将支持的 HTML、JSON、二进制或流直接送进 Rust，覆盖空页、残缺、未知结构、登录过期和挑战。对比请求方法、路径、参数、完整字段、排序、游标与错误。动态时间等例外逐字段说明。禁止 Kotlin 截片段、补字段或解析失败后伪造空列表。
- [ ] 统一站点清单的唯一来源，迁移域名归属、请求构造、协议、解析、路由及能力选择。保持现有生成物、审计脚本和插件工具读到相同结果。共享分页、请求头、DOM、模板与错误模型，避免各站复制。用 `R/sites.rs` 及各组已有实现增量替换。
- [ ] ExHentai 按用户要求只豁免真实授权。保留脱敏回放、与 E-Hentai 共享路径的契约、独立域名与会话边界、无授权访问门槛测试。不能把 E-Hentai 实测视作 ExHentai 实测，不能索取或导出真实凭据。
- [ ] `coserslove`、`cospie` 保留最后一版记录兼容行为和 `RETIRED_HOSTS` 身份，迁移相关业务，不重新上线。断言 `get(id) == null`、`record(id) != null`、历史收藏与离线下载可读。切站、跨站搜索、host 发现、预热、在线探测全排除。其他退役 ID 验证历史识别。
- [ ] 分组复跑 Rust、SPI、JVM、JNI 和真机。逐站填 CSV 证据，包含启用更新后的路径和回退次数。操作号变更时保留历史映射及同等断言。历史 19 种操作共 35 次未返回必须有针对性回归，不能只检查总次数。

### P6　下载、文件与后台任务

修改 `R/media/{download_batch,download_failure,file_download,gallery_download,video_download,range}.rs`、`R/gallery/downloads.rs`、`K(core/media)/download/` 下的 `DownloadCoordinator`、两类 Queue、Engine、Service、Worker 与重试入口。

- [ ] 扩展 `VideoDownloadQueueAndroidTest`、`CompletedDownloadPlaybackAndroidTest`、`NativeMediaCommandsAndroidTest`。新增 `range_ignored_restarts_without_append`、`restart_claims_once`。在下载一半、刚完成校验和改名后分别终止测试进程，检查文件与数据库。
- [ ] Rust 实现持久化状态机，负责入队去重、调序、并发、暂停、取消、额度、断点、限速、失败重试、恢复、文件校验与清理。每个任务只有一个有效执行者，处理失效回调和重复唤醒。WorkManager、前台服务及通知只传达系统事件与已决定的动作。
- [ ] 用确定性响应验证 206 区间连续、200 忽略 Range 时安全重建、416 对账、ETag 改变、临时文件截断、非法路径、空间不足、SAF 权限撤回和部分图片损坏。未校验文件不得标记完成，修复同一记录不得丢失收藏与进度。
- [ ] 在隔离目录重启并验证续传文件摘要、队列优先级、取消后无旧写入、已下载内容离线可读可播。网络由 P3 执行，状态由 P4 持久化。

### P7　播放、阅读、投屏和媒体服务

修改 `R/media.rs`、`R/media/{audio_playback,lifecycle,service,stall,stream}.rs`、`R/reading.rs`、`R/progress.rs`、`K(core/media)/playback/{AudioPlaybackService,AudioPlaybackController,PlayerSessionController,RavenPlaybackService,MediaTransportDataSourceFactory}.kt`、`reader/{GalleryPageDownloader,GalleryImageFetcher,GalleryPageRepository}.kt` 和 `feature/{player,reader}`。

- [ ] 先写 `stale_player_callback_is_ignored`、`autoplay_keeps_window_mode` 和 `media_range_uses_rust`。扩展 `NativeMediaCommandsAndroidTest` 和 `NativeSourceAndroidTest`，覆盖旧会话晚到、播放器切换中断、音频焦点丢失、耳机拔出、后台和锁屏控制。
- [ ] Rust 决定播放队列、下一集、音轨字幕、错误恢复、源切换、缓存、进度、阅读预取、投屏地址及中继规则。平台仅执行具体 Media3/MediaSession、硬件解码、Surface、音频焦点、通知和生命周期动作。检查播放器内部默认 HTTP、缓存和自动重试，避免绕回旧业务路径。
- [ ] 验证在线播放、拖动 Range、离线播放、视频转音频、画中画、投屏断开、阅读翻页、小说上下章与恢复。要求单一会话、释放监听器、无重复进度写入、自动播放不全屏。记录真实数据源、Rust 指令和平台执行结果。

### P8　全仓剩余业务清零

涉及 `R/{browse,library,search,recommend,merge,dictionary,natural}.rs`、`core/{model,common,security,database,site-spi}`、`feature/{browse,library,settings,player,reader,widget}` 和 `app`。以 P0 逐符号盘点收尾，覆盖当前 22 个领域仓储，表外业务同样必须迁移。

- [ ] 浏览与片库先固定跨站搜索、排序去重、历史、收藏、订阅、推荐、隐身和缓存失效的输入输出。新增 `search_stale_page_cannot_merge`，让迟到翻页在切站后返回。Rust 管理数据与调度，ViewModel 只映射 UI 状态和用户事件。
- [ ] 备份与账号从 `BackupDataRepository`、`BackupCodec`、`SessionVault` 追到设置页、WebDAV、局域网同步及恢复日志。用 `BackupCodecTest`、`SessionVaultMigrationTest` 和 `BackupRestoreViewModelTest` 先锁定旧备份、损坏输入、口令错误、重复恢复与中断恢复，再迁移校验、合并和恢复决策。保留既有安全格式、标准库和平台密钥边界。
- [ ] 更新和后台从 `RavenUpdater`、`SiteCatalogSyncer`、`RavenBackgroundMaintenanceWorker`、`RavenWidget` 追到全部任务入口。增加过期版本、包名或签名不符、无网络、进程重建的失败测试。Rust 决定来源、版本、校验、任务和展示数据，平台提供包信息、调度唤醒、安装 UI 和组件渲染。不执行实际发布。
- [ ] 逐个复核 ViewModel、Repository、UseCase、Service、Worker、Receiver、Provider、应用启动、定时器和依赖注入。对词库、局域网、图片处理、设备偏好及其他发现项补上负责人、失败测试和真实执行证明。所有发现项回填 P0，禁止只按目录名称归类。

### P9　普通构建切换与旧路径退出

涉及 `app/build.gradle.kts`、`tools/plugin-bench/`、`tools/site-canary/`、各模块生产依赖和构建变体、[架构](../../ARCHITECTURE.md)、[接手指南](../../ONBOARDING.md) 与 CI。

- [ ] 建立构建矩阵。迁移期分别跑现有开关关闭和开启，最后必须不传实验参数即可走 Rust。保留测试专用基线。现有正式构建仅 arm64，逐项解决 Debug、CI 和模拟器要求的其他 ABI，禁止悄悄减少支持面或让缺库的设备运行旧业务。
- [ ] 将依赖旧客户端、Room 对象、DEX 类加载器及基准旧实现的测试改为验证相同行为、来源和真实执行者。将只为对照保留的代码移入测试源集或冻结测试制品。对照包不进入生产 APK，不任意改动现有基础包摘要。
- [ ] 在隔离构建故意缺库、放入错误 ABI、破坏协议版本、禁用旧业务。前几项应在构建或启动时明确报错，后一项正常业务全通过。核查普通 APK 中的原生库、依赖图、DEX 内容及进程加载记录。检查传递依赖的可达性，不能凭依赖名或文件数判断。
- [ ] 生产移除旧业务实现、隐式回退、反射备用入口和无用依赖。用 P0 扫描器及人工审查对全部生产 Kotlin 和 Java 按职责分类，未归类项必须为零。清点平台适配文件并对非 UI Kotlin 单独计数。
- [ ] 更新构建、迁移、插件更新、数据库恢复与验收文档。将新增检查接入现有验证流程。运行完整候选构建和无指标的普通 Debug 冒烟，确认不依赖测试 DEX、调试服务或覆盖开关。若发布变体另有专属代码，记录验证范围，未验证部分不得宣称已验证。

## 可复现验证入口

以下为交接时已存在的入口，PowerShell 7 在仓库根目录执行。每段独立检查退出码及报告内容，失败保留原始轮次，禁止后续成功覆盖。新增测试随相应任务接入。首次执行前按[接手指南](../../ONBOARDING.md)准备 Android SDK、NDK、Rust 目标、cargo-ndk 和 ANDROID_HOME。旧入口因迁移需退役时，先提供等价的新命令、同一失败样本和覆盖映射，再更新本节。

### A　静态检查、Rust、JVM 与 JNI

```powershell
git status --short --untracked-files=all
git diff --check
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
pwsh -NoProfile -File scripts/check-redlines.ps1
$crate = 'rust/raven-parsers/Cargo.toml'
cargo fmt --manifest-path $crate -- --check
cargo test --manifest-path $crate --locked
cargo test --manifest-path $crate --locked --all-features
cargo clippy --manifest-path $crate --locked --all-targets --all-features -- -D warnings
.\gradlew.bat :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
.\gradlew.bat testDebugUnitTest :core:common:test :core:model:test :core:site-spi:test :sites:audio:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:novel:test :tools:site-canary:test :detekt --continue
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :nativeRegression
pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict
```

核对每个新测试确实执行，禁止使用上轮残留的 `build/native-tests/result.txt`。现有 `:nativeRegression` 只列出 14 个模块，部分模块另有类名过滤。夹具模式的 `-Strict` 主要检查历史操作有干净样本，需另外核查全部正常样本的 missing/rejected 和逐能力完整输出。畸形输入的预期拒绝单独成组。

### B　真机候选构建与安装

先用默认配置构建并保留独立的摘要和结果，再构建带指标的候选包。两者可能共用输出路径。不要从项目外部下载或重新签名安装包。

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle -I tools/plugin-bench/bench.init.gradle "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :tools:site-canary:pluginBenchDex :tools:site-canary:bundleSiteBase :app:assembleDebug :app:assembleDebugAndroidTest :core:database:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest
adb devices -l
```

确认目标是获准使用的 ARM64 实体设备。多设备时先将 `ANDROID_SERIAL` 设为目标设备。检查包名、签名一致性和设备空间。仅在测试数据隔离的 Debug 环境执行以下命令，签名不匹配时停止覆盖，不卸载。库测试 APK 的 runner 以安装后的实际列表为准。

```powershell
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.build.version.sdk
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb install -r -t core/database/build/outputs/apk/androidTest/debug/database-debug-androidTest.apk
adb install -r -t core/media/build/outputs/apk/androidTest/debug/media-debug-androidTest.apk
adb shell pm list instrumentation | Select-String 'com.raven.app'
```

### C　全站双路径与专项回归

```powershell
pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -RunDevice -SkipExHentai -StrictTransport -Strict
$runner = 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
$dir = New-Item -ItemType Directory -Force 'build/device-instrumentation/rust-next'
$report = Join-Path $dir.FullName ("installed-{0}.txt" -f (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
adb shell am instrument -w -r -e class com.raven.app.LiveSiteTimingAndroidTest -e ravenMetrics true -e ravenSites all -e ravenStrictNative true -e ravenSkipExHentai true $runner |
    Where-Object { $_ -match '^INSTRUMENTATION_STATUS: raven(Timing|Native|Window|Rejected|Read|Api)=' -or $_ -match '^(OK \(|Tests run:|Time: |INSTRUMENTATION_CODE:)' } |
    Set-Content -LiteralPath $report -Encoding utf8
if ($LASTEXITCODE -ne 0) { throw '设备测试中断' }
pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -DeviceReport $report -StrictTransport -Strict
```

第一条脚本固定 `ravenSource=base`，第二条省略该参数，走实际注册表。两份报告都要核对站点、来源、首次与再次加载、详情阶段和错误。现有 `-SkipExHentai` 会跳过整站线上探测，另跑 P5 无授权测试弥补。旧版测试还依赖 DexClassLoader。替换后需要验证等价的来源可信性。

```powershell
adb shell am instrument -w -r -e class 'com.raven.app.CopyVersionComparisonAndroidTest#comparePublicHome' -e ravenCopyCompare fixture -e ravenMetrics true -e ravenStrictNative true $runner
adb shell am instrument -w -r -e class 'com.raven.app.CopyVersionComparisonAndroidTest#comparePublicHome' -e ravenCopyCompare live -e ravenMetrics true $runner
adb shell am instrument -w -r -e class 'com.raven.app.CopyVersionComparisonAndroidTest#splitRoutingAndCovers' -e ravenVerifyCopyDirect true $runner
adb shell am instrument -w -r -e class com.raven.app.RustTransportAndroidTest -e ravenPublicTransport true $runner
adb shell am instrument -w -r -e class com.raven.app.SiteIsolationTest $runner
adb shell am instrument -w -r -e class com.raven.app.WorkPluginIsolationTest $runner
adb shell am instrument -w -r -e class com.raven.app.VideoDownloadQueueAndroidTest $runner
adb shell am instrument -w -r -e class com.raven.app.CompletedDownloadPlaybackAndroidTest $runner
```

- `RustTransportAndroidTest` 的冻结记录用例要求 Debug 私有缓存中有摘要匹配的固定基础包。先检查测试前置条件，缺包时按仓库已有的可信缓存流程准备，禁止修改固定摘要配合候选包。所有 `assumeTrue` 跳过项单列。
- 目前分流专项依赖设备已开启拷贝直连并配置系统 HTTP 代理，检查了 OkHttp 对象。迁移后改验真实绑定、DNS、连接与响应，另测 VPN 环境。未经允许不更改用户的系统设置。缺少前置条件标受阻。
- 用 `adb shell am instrument -w -r -e class <完整测试类名> <实际库测试runner>` 分别运行 `com.raven.app.core.database.RavenDatabaseMigrationTest`、`com.raven.app.core.database.PersonalDataRetentionRoomTest` 和 `com.raven.app.core.media.NativeMediaCommandsAndroidTest`，另跑 P1 至 P8 新用例。破坏性故障注入只操作一次性测试库和临时文件。
- 真机手动或自动操作一遍切站、跨站搜索、收藏后重启、阅读、播放、暂停恢复下载、断网再连、设置和备份恢复。覆盖系统返回、切后台与重进，检查崩溃、ANR、卡顿、隐私和残留任务。模拟器补 API 24 与其他兼容场景，不能代替真机。
- 现有 `OK (1 test)` 只说明测试方法结束。逐项比对预期阶段和有效数据。缓存快照、跳过、无可用站点、登录门槛、超时和网络错误分列。操作 811 有成功记录只能证明部分连接经过 Rust，不能推算全应用覆盖。确认没有缺阶段、没有非预期原生拒绝、没有活跃读取中断、没有旧业务回退。

### D　同机性能比较

```powershell
pwsh -NoProfile -File tools/plugin-bench/run.ps1 -Runs 3
```

现有脚本需要 B 中带基准 DEX、基础包和 ARM64 库的产物。保留其每项每种实现 3 轮共 180 个样本。原有微基准只证明对应计算路径。最终将 Kotlin 对照移到测试侧，保持同一输入、输出一致性断言和 JNI 成本。

- 分别比较纯计算、含 JNI 的完整解析、UI 首屏/详情、数据库批量查询写入、下载吞吐、首帧和拖动恢复。基线与候选使用同机、同编译优化、同夹具及相同缓存条件，冷热分开，交替顺序。固定回放与公网结果分表。
- 每项给出样本数、失败数、P50、P95、CPU、峰值内存及适用的吞吐量、首帧或掉帧数据。耗时加速倍数用基线 P50 除以候选 P50。报告中保留失败与超时，不能只比较幸存样本。
- 建议在 P0 用重复基线确定噪声区间。候选在同条件下持续超出区间变慢，须定位并复测。样本不足或差异落在噪声内写“未证明加速”。未经同机端到端测试不得宣称整机提速。功能正确、架构完成和性能收益分别出结论。

## P10　独立验收与交付

### 执行者交什么

每批在本地保存可复现证据，建议目录 `build/rust-acceptance/<批次>/<运行编号>/`。该目录可能在清理构建时消失，先把脱敏报告另存到双方可访问的本地位置。只交必要的补丁、索引、汇总与复测说明，不上传用户数据或 APK。

| 交付物 | 必须能回答的问题 |
|---|---|
| `baseline.md`、`changes.md` | 比较了哪两份源码、变体、库、插件，哪些文件由本批改动，如何重现与无损回退 |
| `boundary.csv`、`bridges.csv` | 每个非 UI 入口最终谁做决策、谁执行、谁可回退，所有剩余平台代码为何需要存在 |
| 回填后的站点台账、`capabilities.csv` | 每站每项能力的输入、预期、实际、来源、执行引擎、是否回退及证据位置 |
| `tests.md`、`device/` | 先失败后通过的用例、命令、版本、物理设备与网络条件，首次失败、补测、跳过和缺失项 |
| `storage.md`、`performance.csv` | 升级与恢复前后如何验证无损，哪些路径提速或退化，样本和原始记录在哪里 |

站点台账的“基础包索引版本”取自本次交接时的索引。换包时在能力表另记新版本与来源。每一行必须能追到证据，回退次数填实际计数，未采集写“未测”。新发现能力必须追加。执行者不得自行把“独立验收”改成“通过”。

### 验收人逐项复核

- [ ] 对照 P0 快照审查实际改动和全部生产源集。按站点、传输、SQLite、下载、播放和后台各追踪至少一条成功路径和一条失败路径，核实旧执行者确实退出。审查所有残余非 UI Kotlin，不以 Rust 文件数、JNI 调用次数或迁移百分比代替结论。
- [ ] 从交付源码独立构建，重跑 A 至 D 和 P1 至 P8 新增用例。用禁止旧业务的负例确认统计有效。检查基础包与实际启用更新、普通构建与指标构建一致，必要时在独立环境重放首轮故障。
- [ ] 核对全部 39 个活跃站的能力记录、2 个冻结站的兼容记录和 ExHentai 的精确豁免范围。无授权条件或上游不可用，保留已验证范围并逐项标为受阻。正式版对照不得覆盖用户正式安装。
- [ ] 检查数据库升级与回退、移动网络与 VPN 分流、取消与读断、媒体重启、应用崩溃和隐私边界。无真机、缺报告、缺来源、缺阶段、无数据完整性证据的项目均不得签为通过。
- [ ] 复核仓库五项自查，确认职责和复用、工程红线、空值与取消、变更范围、编译与静态检查。按下面格式给出独立意见，每个未通过项附文件及行号、复现命令、预期与实际、影响和复验要求。

| 验收结论 | 初始状态 | 通过依据 |
|---|---|---|
| 业务全部 Rust | 未验收 | 所有业务决策与实际执行链已核对，正常路径旧业务执行和回退为零 |
| Kotlin 仅 UI | 未验收 | 上项通过且生产 Kotlin 中非 UI 实现为零，平台适配无业务决策 |
| 功能与用户数据 | 未验收 | 全站、升级、兼容、恢复、更新机制、媒体和真机链路均有证据 |
| 性能收益 | 未验收 | 同条件按项给出更快、持平、变慢或证据不足，附置信依据和回归说明 |

**判定规则**　架构两项与功能数据项全部通过，且无待处理的性能回归，才可签为迁移完成。对性能提升另据实报告。任一业务仍靠 Kotlin、数据可能损坏、隐私路由越界、失去既有功能或发布保护受损，均退回对应批次修复。验收通过不包含发布授权。
