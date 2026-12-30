# Raven Architecture & Engineering Blueprint (`ARCHITECTURE.md`)

**当前入口** [MainActivityContent](../app/src/main/kotlin/com/raven/app/MainActivityContent.kt) 负责两个 Android 变体的正式版 Compose 界面。应用解锁、导航、隐私、主题和站点加载沿用 Android 主源集。原生库同时导出 JNI 和 UniFFI。详见[本轮记录](superpowers/acceptance/20261230-android-home/verification.md)。

> **Project**: Raven (`渡鸦`) · **Application ID**: `com.raven.app` (Debug: `com.raven.app.debug`)  
> **Architecture Baseline** Android · Kotlin / Jetpack Compose UI · Rust business core and plugins
> **Status** Rust migration accepted. Full Rust architecture cutover is the next engineering priority.

---

## Rust 迁移方向

**Rust 全量迁移已验收。** 下一阶段全面切换到 Rust 架构。Rust 持有业务状态，决定操作顺序、数据变更、重试、降级和错误语义。Kotlin / Compose 展示状态并提交用户意图。必须调用 Android 的操作由薄桥接层执行，再将结果返回 Rust。

执行顺序见[全面切换 Rust 架构](superpowers/plans/2026-12-28-raven-rust-cutover.md)。Android 宿主的 [Rust 业务核心](../rust/raven-parsers/crates/raven-core/src/)与 [JNI 入口](../rust/raven-parsers/src/)职责分开。[原生桥](v2/README.md)提供 UniFFI 绑定和单库构建。原[迁移方案](superpowers/plans/2026-12-21-raven-rust-core.md)和[逐站台账](superpowers/plans/2026-12-21-raven-rust-sites.csv)保留历史证据及具体场景的覆盖情况。

| 范围 | 当前状态 |
|---|---|
| [Android 进程启动](../app/src/main/kotlin/com/raven/app/DefaultAppStartup.kt) | Rust 574 在 Koin 与偏好路由创建前尝试取得进程级共享锁，575 关闭句柄。等待期间主页面与播放页保持防截屏，Worker 重试，媒体服务拒绝新命令。平台库保留 v20，Debug 共享业务数据使用独立 v21 库 |
| [应用锁](../rust/raven-parsers/crates/raven-core/src/security/app_lock.rs) | Rust 780 决定锁设置恢复、后台重锁时限、生物识别回调是否仍有效和窗口保护。Android 持有本机凭据、系统回调与窗口 |
| [双端差异检查](../rust/crates/raven-db/src/upgrade_copy/rollback.rs) | 新建的 v21 副本保存逐行摘要。v21 引擎持有目录租约直到最后一个引用关闭。Rust 检查时独占两端，读取已提交 WAL，按表返回两端各自的新增、更新和删除数。共享表另按主键比对结果，区分单边变化、一致、写入冲突、删除冲突和初始值不同。旧副本缺基线时拒绝判断 |
| [升级停写](../rust/raven-parsers/crates/raven-library/src/upgrade_gate.rs) | 两个内核共用数据库目录锁。默认连接和初始化取得共享访问，受控切换在复制前取得独占访问并持续到验证句柄关闭。普通快照仍走原接口。详见[停写与容量验证](superpowers/acceptance/20261229-write-gate/verification.md)。 |
| [双库副本准备](../rust/crates/raven-db/src/upgrade_copy.rs) | Rust 以只读事务读取 Android 片库和独立 SQLite 偏好，仅在暂存副本中升级到 v21 并修复全文索引，校验后发布到空闲的目标路径。保留 v20 双库。当前仅用于[隔离验证](superpowers/acceptance/20261229-db-copy/verification.md)，正式启动继续使用默认数据。 |
| [文件调度](../rust/crates/raven-ffi/src/audio/dispatch.rs) | 独立 Rust 服务实现私有音轨、小说任务的调度。主应用仍由原有 DownloadCoordinator 组织后台任务 |
| [浏览选路与播放](../rust/crates/raven-ffi/src/playback.rs) | UniFFI 接口可以校验作品可见性、播放选流和字幕。Android 正式界面沿用平台路由 |
| [小说阅读](../rust/crates/raven-ffi/src/reader/novel.rs) | Rust 接口校验章节身份并提供离线存取。界面仍由 Android 阅读模块负责 |
| [站点公共逻辑](../rust/raven-parsers/crates/raven-core/src/sites.rs) | 基于活跃站点快照建立域名索引、选择首页频道、构造分页、筛选目录、合并只读评论与 Copy 系列回复。冻结站点仍只用于历史记录 |
| [启动站点与可见性](../rust/raven-parsers/crates/raven-navigation/src/lib.rs) | Android 平台分支的 [JNI 操作 876](../app/src/main/kotlin/com/raven/app/StartupDefaultSite.kt)与[跨端 UniFFI](../rust/crates/raven-ffi/src/navigation.rs)共享选站逻辑。先排除隐藏站，再从首选站、上次站点和首个可见站中决定冷启动目标。预连接额外排除无痕站和兜底站。运行中保留仍可见的当前选择。Android 平台分支的置顶与使用频次排序独立处理 |
| [视频](../rust/raven-parsers/crates/raven-core/src/video.rs) | 13 站公开请求、列表和详情均接入 Rust，包括 Hanime1、Pornhub、R34v、Iwara、LeakGallery。按站点解析完整 HTML、JSON 或已校验的片段，已覆盖 RouVideo 新版列表与分类、MX 播放元数据、MissAV 搜索结果整页及游标、LeakGallery 新版详情、Iwara 匿名讨论、花子播放请求与分集筛选，另有视频列表日期和时长筛选、镜像排序与 429 重试判断。部分字段提取、播放授权及旧版结构由 Kotlin 处理 |
| [漫画和小说](../rust/raven-parsers/crates/raven-core/src/books.rs) | 12 个漫画站、2 个小说站分别接入搜索、路由、目录、排序或正文处理。拷贝与热辣的匿名列表、主次书架、节点冷却排序、拷贝轻小说章节导航、Hitomi 整册路由和 Linovelib 章节导航已迁入 Rust。Manwa2、Hipmh、包子漫画、瓜子漫画、Nhentai、WNACG、JM、Copynovel 已有整页列表、章节或详情入口。[Hitomi](../rust/raven-parsers/crates/raven-core/src/hitomi.rs) 使用二进制索引、节点查询与画廊元数据解析。Rust 还生成 EH/EX、CopyManga 与热辣的请求，解析 EH/EX 详情与评论、漫蛙图片顺序、瓜子排序与章节锁定、NH 搜索与评论、Hipmh 作者归档、WNACG 系列章节、JM 公开作品详情和阅读章节整页的图片排序与去重、Copynovel 书籍与分卷索引及搜索请求。部分 DOM 提取、授权及旧结构继续由 Kotlin 处理 |
| [图库](../rust/raven-parsers/crates/raven-core/src/gallery.rs) | 11 站接入列表、详情与图片解析，含 7 个 WordPress 站、XXCosplay、CosWives、PixiBB 和 BuonDua。WordPress 模板共用分页、图片、目录元数据与反向路由。额外处理 PixiBB 的目录与播放器、GalleryEpic 目录与按作者检索的作品列表、FoamGirl 搜索、WordPress 多段评论和 Cosplaytele 文章视频元数据。专属 HTML 片段和旧结构由宿主解析 |
| [音频](../rust/raven-parsers/crates/raven-core/src/asmr100.rs) | ASMR100 作品详情、音轨树、字幕与说明合并、公开列表的请求规划、节点切换、作品 JSON、标签别名、筛选与分页。另有作者与标签目录、音轨选择及字幕匹配。[目录](../rust/raven-parsers/crates/raven-core/src/asmr100/catalog.rs)还负责首页分区、听单校验、作者匹配和搜索回退。账号状态由宿主管理 |
| [网络](../rust/raven-parsers/crates/raven-core/src/network/mod.rs) | [RavenOkHttpPool](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt) 复用 [RavenHttpClient](../core/network/src/main/kotlin/com/raven/app/core/network/RavenHttpClient.kt)。站点、签名来源、图片、媒体和外部请求按用途隔离，经 [NativeHttpBridge](../core/common/src/main/kotlin/com/raven/app/core/common/NativeHttpBridge.kt) 调用 [Rust 传输](../rust/raven-parsers/crates/raven-core/src/network/transport_v2.rs)。Rust 操作 `656` 决定 [3xx 后续动作及媒体缓存查询](../rust/raven-parsers/crates/raven-core/src/network/http_redirect.rs)，`623` 决定 [HTTP 缓存读取](../rust/raven-parsers/crates/raven-core/src/network/http_cache.rs)，`604` 决定失效直链能否重试。宿主解析跳转地址、检查直连范围、清理凭据、关闭响应并接入系统代理和信任锚。设备 WebView 认证和挑战单独处理。投屏中继见[局域网 HTTP](../rust/raven-parsers/crates/raven-core/src/lan_http.rs) |
| [逐跳凭据](../rust/raven-parsers/crates/raven-core/src/network/credentials.rs)与[限流](../rust/raven-parsers/crates/raven-core/src/network/pacing.rs) | Rust 操作 `657` 决定是否启用账号 Cookie、注入站点凭据和读取同源验证会话。默认客户端与兼容拦截器共用[请求头处理](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt)和[逐跳检查](../core/network/src/main/kotlin/com/raven/app/core/network/CrossHostCredentialGuardInterceptor.kt)。`658` 决定并发资格、间隔抖动和冷却截止时间。[HostPacer](../core/network/src/main/kotlin/com/raven/app/core/network/HostPacer.kt)持有每个主机的互斥锁，锁外等待，取消随协程传播 |
| [智能书架](../rust/raven-parsers/crates/raven-library/src/lib.rs) | 两个 Rust 工作区共用章节归并、进度完成、规则和计数排序。Android 平台库的[操作 571–573](../rust/raven-parsers/crates/raven-core/src/database/catalog.rs)在 v20 连接内读取可见作品，合并来源，计算首页总数和最多三张封面，详情最多返回 500 项。DAO 兼容入口使用操作 83、96 和 20。旧标签、超限分页及隐私检查见[验收记录](superpowers/acceptance/20261229-native-catalog/verification.md) |
| [数据库](../rust/raven-parsers/crates/raven-core/src/database/mod.rs) | [生产依赖注入](../core/database/src/main/kotlin/com/raven/app/core/database/CoreDatabaseModule.kt)将业务事务绑定到 `RustConnectionTransactionRunner`。[Rust SQLite](../rust/raven-parsers/crates/raven-core/src/database/connection.rs) 独占主库，负责 [v1 到 v20 升级](../rust/raven-parsers/crates/raven-core/src/database/schema.rs)、FTS4、[查询](../rust/raven-parsers/crates/raven-core/src/database/queries.rs)和[写入](../rust/raven-parsers/crates/raven-core/src/database/mutations.rs)。[操作 569](../rust/raven-parsers/crates/raven-core/src/database/cutover.rs)在发布连接前处理启动、恢复、完整性校验与同目录替换。宿主传入应用私有路径和时钟。[查询桥](../core/database/src/main/kotlin/com/raven/app/core/database/RustNativeQueries.kt)直接传入 SQL 和参数，负责记录映射和订阅通知。[历史 Room 实现](../core/database/src/testFixtures/kotlin/com/raven/app/core/database/RavenDatabase.kt)及其代码生成只用于测试。生产记录和 DAO 契约是普通 Kotlin 类型 |
| [阅读](../rust/raven-parsers/crates/raven-core/src/reading.rs)、[字典](../rust/raven-parsers/crates/raven-core/src/dictionary.rs)与[备份](../rust/raven-parsers/crates/raven-core/src/merge.rs) | 追更和历史合并、阅读记录与注解归一、社区标签解析和反向索引、作品标签缓存分批编解码与去重、18 项备份合并操作。锁定私密空间时，导出筛选使用匿名关联编号统一决定书架封面、成员、智能书架、已保存搜索和关联收件箱条目的可见性。备份按下标回写宿主记录，凭据和密钥保留在原有安全边界内 |
| [搜索](../rust/raven-parsers/crates/raven-core/src/search.rs) 与 [浏览](../rust/raven-parsers/crates/raven-core/src/browse.rs) | 排除词、跨站标题、轮询聚合去重、双语翻页游标、搜索词改写、发布时间范围过滤、已加载作品筛选、多词匹配、追更去重以及日期和指标排序 |
| [书架](../rust/raven-parsers/crates/raven-core/src/library.rs) 与 [推荐](../rust/raven-parsers/crates/raven-core/src/recommend.rs) | 书架规则与限量排序、曝光过滤、标签时间衰减、优先标签、推荐区按需发起查询，对作者、标题及标签按搜索范围合并重复请求并保留各自的排序依据、兴趣匹配、推荐补位和智能推荐评分 |
| [进度](../rust/raven-parsers/crates/raven-core/src/progress.rs)与[下载](../rust/raven-parsers/crates/raven-core/src/gallery/downloads.rs) | 观看和阅读进度写入前归一化、续看列表筛选与稳定排序。图库任务选择、待重试清单、通知汇总、优先级重排、离线恢复与选页修复。[媒体规则](../rust/raven-parsers/crates/raven-core/src/media/mod.rs)处理 HLS 代理清单、清晰度选择、队列修改、重试时间与下载排序。下载筛选、分组和各站点的空间统计合并在一次遍历中，网址查询保留在宿主。Rust 还处理视频下载排队、图集并发与进度、音轨和小说断点恢复、重试截止、播放降档、音频淡出及后台服务交接决策。Rust 调度 Media3 服务交接、暂停与释放，决定视频下载队列重试、图集执行与通知可见性，并校验已下载图片文件。Android 承载服务、媒体会话、播放器与平台存储 API |
| [后台维护](../rust/raven-parsers/crates/raven-core/src/media/service.rs) | Rust 操作 `727` 依据订阅和追更的新增数决定是否重读设置，按最新隐私开关决定是否查询未读，再结合未读数与桌面图标伪装状态决定跳过、遮蔽或正常显示。[Worker](../app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt) 只查询公开未读数，[通知桥](../app/src/main/kotlin/com/raven/app/RavenUpdateNotifications.kt)检查系统权限、读取图标状态和提交系统通知。无效决策终止本次通知 |
| [音声和小说文件任务](../rust/raven-parsers/crates/raven-core/src/media/download_schedule.rs) | 操作 `858` 核对领取、继续、定时器和通知的代次。[操作 729](../rust/raven-parsers/crates/raven-core/src/media/file_download.rs)分配新代次并校验清单和文件名。Rust SQLite 变更 `704` 用代次、位置、状态和期限限制恢复写入。Android 持有协程、读写目录和实际传输对象 |
| [视频选流](../rust/raven-parsers/crates/raven-core/src/media/stream.rs) | 操作 `705` 根据来源、质量标签与尝试记录选流，同时提供带宽预算和缓冲档位。`730` 决定播放地址刷新额度的预约、释放和消耗。Android 保留签名地址和 Media3 轨道，按返回索引选择完整对象 |
| [播放恢复](../rust/raven-parsers/crates/raven-core/src/media/playback_recovery.rs)与[换源](../rust/raven-parsers/crates/raven-core/src/media/stream.rs) | Rust 操作 `728` 决定字幕重载、解码失败重试、缺少视频轨选择时的暂停与无首帧恢复。操作 `705` 选择备选流。Android 读取异常类型和轨道状态，执行 Media3 操作并显示提示。降低画质需要用户确认 |
| 本地媒体 | 自然排序、TXT 分章和 EPUB 正文、LRC 与字幕索引、离线清理候选和选页去重。删除前的再次检查仍由宿主执行 |
| [宿主 JNI 桥](../core/common/src/main/kotlin/com/raven/app/core/common/RustParsers.kt) | Android 宿主在 Koin 初始化前校验 APK 内与目标 ABI 匹配的原生库和契约版本，避免首次建库或长期订阅提前绑定兼容实现。解析调用使用有界数据帧。流式读写仅在本次同步调用内引用 JVM 流和取消回调。开始 IO 或执行 SQL 之后出现异常会直接上报，避免重复消费或写入 |
| [公开站点读取](../rust/raven-parsers/crates/raven-core/src/sites/public_route.rs) | 宿主 Rust 操作 `874` 为 [PublicSitePlugin](../app/src/main/kotlin/com/raven/app/PublicSitePlugin.kt) 选择执行方。指定类型的首页、渐进首页、受保护频道、已解锁图集和专用章节解码先检查是否直接由宿主处理。其余读取经过通用入口，成功后复核会话，失败时决定是否转交宿主或停用不兼容的工作进程。协程取消立即抛出，写操作不进入读回退 |
| [隔离插件请求](../rust/raven-parsers/crates/raven-core/src/sites/public_call.rs) | [SiteCallPolicy](../app/src/main/kotlin/com/raven/app/SiteCallPolicy.kt) 调用宿主 Rust 操作 `875`，决定请求上限、调用时限、索引资格、读取会话范围和断连重试。宿主校验 URL、请求头、写入目标及登录数据，扣减额度并检查取消。两项操作仅在宿主注册，不向决策报文写入账号、凭据、URL 或正文 |
| Kotlin 和 Android 边界 | Compose 交互、系统权限、Keystore、WebView、SAF、WorkManager 和 Media3 回调保留平台实现。专用入口选择已由 Rust 分派。数据库启动恢复由 Rust 执行。[数据库隔离检查](../core/database/build.gradle.kts)核对 v20 和生产依赖。应用中 WorkManager 保留自己的 Room 任务库 |

原生库随宿主构建和签名。站点独立更新可使用现有隔离工作进程和可下发解析器，不携带原生动态库。纯站点修复保持宿主版本、基础包固定摘要和最低宿主要求不变。确需新接口时单列宿主需求。JNI 帧变更须保持原调用兼容。每批对比完整结果、错误、取消和回退，再核对含 JNI 往返的[性能记录](PERFORMANCE.md)。

## 1. Branding, Identity & Toolchain

### 1.1 Application Identity & Launcher Assets
| Item | Release | Debug | Source / Notes |
|---|---|---|---|
| **English Name** | `Raven` | `Raven Debug` | `app/src/main/res/values/strings.xml` / `app/src/debug/res/values/strings.xml` |
| **Chinese Name** | `渡鸦` | `渡鸦 开发版` | `app/src/main/res/values-zh/strings.xml` / `app/src/debug/res/values-zh/strings.xml` |
| **Application ID** | `com.raven.app` | `com.raven.app.debug` | `app/build.gradle.kts` (`applicationIdSuffix = ".debug"`) |
| **Current Version** | `release.properties` (`versionName` / `versionCode`) | Same base version + `-debug` suffix | `release.properties` is the sole version metadata source |
| **Launcher Icon** | Adaptive Icon (API 26+) + legacy mipmaps | Same | **B 探头（高马尾头像）** (`app/src/main/res/drawable-xxxhdpi/raven_portrait_foreground.webp`, `raven_portrait_monochrome.webp`; lossless sources in `docs/icon-concepts/01-raven-portrait-android/`) |

**Adaptive Icon Specification** (from `docs/icon-concepts/01-raven-portrait-android/`):
- **Background layer**: Solid pure white `#FFFFFF` (`108dp × 108dp`, `viewport 108×108`, `ic_launcher_background.xml`).
- **Foreground layer**: Portrait bust with dark hair, bean eyes, and Raven Crimson `#FF4D58` feather accessory (`108dp × 108dp`, `raven_portrait_foreground.webp`).
- **Monochrome layer**: Matching white `#FFFFFF` cutout silhouette (`108dp × 108dp`, `raven_portrait_monochrome.webp`) for Android 13+ themed icons.

### 1.2 Toolchain Sources & SDK Baseline

The app compiles against Android API 37.1 and uses `targetSdk = 36` and `minSdk = 24`. The shared Android library convention compiles against the same SDK and supports the same minimum API. Guard Android 17 API calls at runtime to preserve API 24 support. The app follows Android 16 target SDK behavior and is subject to Android 17 changes that apply to all apps. [Android 17 SDK setup](https://developer.android.com/about/versions/17/setup-sdk) · [Android 17 behavior changes for all apps](https://developer.android.com/about/versions/17/behavior-changes-all)

The version catalog pins Kotlin `2.4.21` and supplies the plugin and dependency versions. The Wrapper properties define the Gradle distribution. The app build script and Android library convention define the SDK values. [Version catalog](../gradle/libs.versions.toml) · [Wrapper properties](../gradle/wrapper/gradle-wrapper.properties) · [App build script](../app/build.gradle.kts) · [Android library convention](../build-logic/src/main/kotlin/RavenAndroidLibraryPlugin.kt)

| Layer | Engineering contract |
|---|---|
| **Android build** | Use AGP built-in Kotlin with the catalog-backed Kotlin classpath. Keep `org.jetbrains.kotlin.android` and `kotlin-kapt` out of Android modules. Use JDK 17 and Java/Kotlin JVM target 17. |
| **SDK tooling** | Install `platforms;android-37.1` for the approved compile baseline. Choose an Android Studio release that supports the catalog’s AGP. Build Tools `36.0.0` is the AGP 9.5 minimum and default. See [AGP 9.5 compatibility](https://developer.android.com/build/releases/agp-9-5-0-release-notes). |
| **Persistence & DI** | Only the Room test fixtures in `:core:database` use the KSP processor. Koin handles dependency injection without global code generation. |
| **Dependencies** | Select the latest stable versions compatible with the approved SDK baseline and the resolved toolchain. Check AAR and Kotlin metadata, BOM alignment, and transitive dependencies before changing catalog pins. Preserve the shared OkHttp pool across network, Coil, and Media3. |
| **Runtime compatibility** | Keep code packaged from pure JVM modules compatible with API 24, including Java API availability. |

See the [onboarding compatibility checks](ONBOARDING.md#13-四大环境与工具链避坑红线) for the supported tooling ranges and project verification commands.

> **Local Environment Note**: `local.properties` sets `sdk.dir=D\:/Android/Sdk` and is git-ignored. `gradle.properties` enables parallel + build caching with `-Xmx4g` and **never** hardcodes localhost proxy ports.

---

## 2. 21-Module Android Baseline and Shared Development Modules

[settings.gradle.kts](../settings.gradle.kts) includes the 21 Android project modules and the native bridge.

Both Android variants use the original Compose screens. The only shared module, `:shared:core-bridge`, builds the native library, bindings and plugin assets.

[The Rust host](../rust/crates/raven-ffi/src/sessions.rs) selects page and API credentials by site, origin and request type. Browser cookies and Android API tokens remain outside the WASM session store. [The database](../rust/crates/raven-db/src/privacy_settings.rs) can combine a device privacy overlay with stored settings.

### 2.1 Android Platform Module Dependency DAG

```mermaid
flowchart TD
    app[":app<br/>Shell, Koin Root, NavHost, PiP & Auth Activities"]
    canary[":tools:site-canary<br/>CLI Site Health Probe · Pure JVM (not in APK)"]

    fb[":feature:browse"]
    fl[":feature:library"]
    fp[":feature:player"]
    fr[":feature:reader"]
    fs[":feature:settings"]
    fw[":feature:widget<br/>Glance Home-Screen Widget"]

    sv[":sites:video<br/>13 Video Plugins (11 Video + 2 Anime) · Pure JVM"]
    sc[":sites:comic<br/>12 Comic Plugins (6 + 6 Serial) · Pure JVM"]
    sg[":sites:gallery<br/>11 Photo Plugins · Pure JVM"]
    sn[":sites:novel<br/>2 Novel Plugins · Pure JVM"]
    sa[":sites:audio<br/>1 Audio/ASMR Plugin (asmr100) · Pure JVM"]

    cm[":core:media<br/>Media3, Audio, Reader Cache, Downloads, Storage"]
    cd[":core:designsystem<br/>Obsidian HIG Cinema Theme & Components"]
    cdb[":core:database<br/>Rust SQLite v20 (35 tables) + preference store"]
    cn[":core:network<br/>Rust HTTP, HostPacer, Cookies, Coil3"]
    csec[":core:security<br/>SessionVault, PrivacyLock, BackupCodec"]

    spi[":core:site-spi<br/>Pure JVM SPI, SiteRegistry, SitePacingPolicy, SiteKit"]
    com[":core:common<br/>Pure JVM Utils, TagDictionary"]
    mod[":core:model<br/>Pure JVM Domain Models & Exceptions"]

    app --> fb & fl & fp & fr & fs & fw
    app -.->|verified DEX · SiteBootstrap runtime load| base["Pinned site base on VPS"]
    canary -->|builds| base
    app --> cm & cd & cdb & cn & csec & spi & com & mod

    canary --> sv & sc & sg & sa & sn & spi & com & mod

    fb & fw --> cd & cdb & cn & spi & com & mod
    fl --> cm & cd & cdb & cn & spi & com & mod
    fp --> cm & cd & cdb & cn & spi & com & mod
    fr --> cm & cd & cdb & cn & spi & com & mod
    fs --> cm & cd & cdb & cn & csec & spi & com & mod

    sv & sc & sg & sa & sn --> spi & com & mod
    cm --> cdb & cn & spi & com & mod
    cn --> csec & spi & com & mod
    cdb --> com & mod
    cd --> com & mod
    csec --> spi & com & mod
    spi --> com & mod
    com --> mod
```

All five `:sites:*` modules (`:sites:video`, `:sites:comic`, `:sites:gallery`, `:sites:audio`, `:sites:novel`) are **Pure JVM** modules. Their Gradle project dependencies are limited to `:core:model`, `:core:site-spi`, and `:core:common`; they do **not** depend on `:core:network`. Production HTTP/session implementations are injected through SPI interfaces at the app boundary.

### 2.2 Module Catalog & Parallel Builder Ownership Rules

| # | Module | Type | Package / Namespace | Responsibility | Ownership & Mutation Boundary |
|---|---|---|---|---|---|
| 1 | `:core:model` | Pure JVM | `com.raven.app.core.model` | All `@Serializable` domain, feed, personal, backup models, `SiteCapability` (incl. `LISTING_TAGS`, `SERVER_EXCLUDE_TAGS`), `RavenRoute` (36 serializable types), `SiteException` | **LOCKED by Foundation Lead** — additive changes only with coordinator approval |
| 2 | `:core:common` | Pure JVM | `com.raven.app.core.common` | `AppDispatchers`, `NaturalSortComparator`, `UrlSanitizer`, `TagDictionary`, `TimestampParser`, `PageSelectionParser` | **LOCKED by Foundation Lead** |
| 3 | `:core:site-spi` | Pure JVM | `com.raven.app.core.sitespi` | Composable `SitePlugin` SPI, `SitePacingPolicy`, `HttpClientAdapter`, `SiteRegistry` with immutable catalog snapshots, pure-Kotlin `SiteKit` utilities | **LOCKED by Foundation Lead** |
| 4 | `:core:security` | Android Lib | `com.raven.app.core.security` | `SessionVault`, `PrivacyLockStore`, `WebDavCredentialStore`, `LanSyncCrypto`, `BackupCodec` (`RVNBK02` export and legacy restore) | Core Infra Builder |
| 5 | `:core:network` | Android Lib | `com.raven.app.core.network` | Shared `RavenOkHttpPool` with Rust-backed `RavenHttpClient` variants (8 primary clients: `page`/`api`/`image`/`media`/`probe`/`lan` + isolated `externalApi`/`externalDownload`), coroutine `HostPacer` (driven by `SitePacingPolicy`), `Ipv4FirstDns`, `SystemProxySelector`, `MediaRedirectCache`, encrypted `SiteCookieJar`, `SiteHttpClient`, single Coil3 `ImageLoader` | Core Infra Builder |
| 6 | `:core:database` | Android Lib (KSP for test fixtures) | `com.raven.app.core.database` | Rust SQLite, 35 Room entities in test fixtures (schema v20), FTS4 library index, 22 repositories, `PrivateLibraryAccess`, and `SettingsDataStore` with incognito write guards | Core Infra Builder |
| 7 | `:core:designsystem` | Android Lib + Compose | `com.raven.app.core.designsystem` | HarmonyOS Design v5.0 (HarmonyOS Sans SC, `4/8/16/20/32dp`, Immersive Light) × Raven original palette (Dark Obsidian `#09090B` / Crimson `#FF4D58`, Light `#F8F7FA` / `#A31C30`, AA `BrandFill`/`ErrorFill`/`InkTertiary`), unified floating Immersive Light bottom dock shell (across all window sizes, no permanent drawer + incognito `consumeWindowInsets`), `LocalSafeCoverMode` (Boss Key), `RavenFloatingToolbar`, `Modifier.ravenDragMultiSelect`, `extractAmbientCoverColor`, sheets & HUD | Design System Builder |
| 8 | `:core:media` | Android Lib | `com.raven.app.core.media` | Media3 `PlayerSessionController`, `AudioPlaybackController`, `LanCastManager`, `StreamSelection`, 4-tier caches, `UnwrappingMediaDataSource`, `GalleryPageRepository` (with in-memory incognito cache), `ImageUnscrambler` rendering, `DownloadCoordinator`, `OfflineAutoCleanup` (`pinnedKeep` + `sourceRoot` + series retention), `StorageRootManager`, `LocalLibraryImporter`, `DuplicateScanner` | Media & Download Builder |
| 9 | `:sites:video` | Pure JVM | `com.raven.app.sites.video` | 13 video plugins (11 video + 2 anime/serial) with JVM fixture tests | Video Sites Builder |
| 10 | `:sites:comic` | Pure JVM | `com.raven.app.sites.comic` | 12 comic plugins: 6 standard (`ehentai`, `exhentai`, `nhentai`, `hitomi`, `wnacg`, `jmcomic`) + 6 serial (`mangacopy`, `relamanhua`, `manwa2`, `baozimh`, `hipmh`, `guazimanhua`) + JVM fixture tests | Comic Sites Builder |
| 11 | `:sites:gallery` | Pure JVM | `com.raven.app.sites.gallery` | 11 photo and gallery plugins, shared `WordPressPhotoEngine`, and JVM fixture tests | Photo/Gallery Sites Builder |
| 12 | `:sites:audio` | Pure JVM | `com.raven.app.sites.audio` | 1 audio/ASMR plugin: `asmr100` (`MediaKind.AUDIO`) + JVM fixture tests | Audio Sites Builder |
| 13 | `:sites:novel` | Pure JVM | `com.raven.app.sites.novel` | 2 novel plugins (`linovelib`, `copynovel`) + JVM fixture tests | Novel Sites Builder |
| 14 | `:feature:browse` | Android Lib + Compose | `com.raven.app.feature.browse` | Video Cinema Home (Top 10/Shelves), Comic/Photo/Audio/Novel Masonry Home, Explore with advanced/date filters, Single/Cross-Site Search, Site Switcher Drawer, Site Functions, Directory | Browse Feature Builder |
| 15 | `:feature:library` | Android Lib + Compose | `com.raven.app.feature.library` | Grouped Profile hub, ranged `StatsScreen`, Library Hub, Shelves, Smart Shelves, Favorites/Downloads (`pinnedKeep` + drag multi-select + floating toolbar), Subscriptions (smart cadence prediction), Global Inbox, History, Image Favorites, Local Library | Library Feature Builder |
| 16 | `:feature:player` | Android Lib + Compose | `com.raven.app.feature.player` | Video Detail & Media3 Player UI, Audio Work Screen (`AudioWork`), Queue sheet, Tabletop foldable control deck (`PlayerTabletopControlDeck`), Visual Gestures HUD, `LoudnessEnhancer` volume boost, subtitle styling, intro/outro skip rules, PiP Host | Player Feature Builder |
| 17 | `:feature:reader` | Android Lib + Compose | `com.raven.app.feature.reader` | Gallery Detail (widescreen `>=840dp` dual-pane, embedded videos, shelf picker, recommendations) & 4-mode Reader (`STRIP`/`LTR`/`RTL`/`SPREAD`), Book Posture hinge avoidance, 4 tap-zone presets, strip gap, smart edge background, auto-webtoon detection, wide-page split, CBZ/Image Export | Reader Feature Builder |
| 18 | `:feature:settings` | Android Lib + Compose | `com.raven.app.feature.settings` | Settings, site accounts, storage migration, encrypted backup and WebDAV, LAN sync v2, privacy lock and updater | Settings Feature Builder |
| 19 | `:feature:widget` | Android Lib + Compose / Glance | `com.raven.app.feature.widget` | Glance home-screen widget (`RavenWidget`, `RavenWidgetProvider`) with quick-entry tiles | Widget Feature Builder |
| 20 | `:app` | Android App + Compose | `com.raven.app` | `RavenApplication` (Koin root + `RavenBackgroundMaintenanceWorker`), `MainActivity`, `PlayerActivity` (PiP), Type-Safe `NavHost` (34 destinations), `AudioMiniBar`, `network_security_config.xml` + `isrg_root_x1.pem` | App Integration Builder |
| 21 | `:tools:site-canary` | Pure JVM CLI | `com.raven.app.tools.sitecanary` | Standalone CLI site availability & protocol health canary (`CanaryRunner`, `CanaryHttpClient`); excluded from release APK | Tooling / Ops |
| 22 | `build-logic` | Included Build | — | Shared Gradle convention plugins for AGP built-in Kotlin, Android API 37.1 for compilation, `minSdk = 24`, and JVM target 17 | Build System |

### 2.3 Hard Architectural Invariants for Parallel Builders
1. **Zero global mutable site state**: The app-scoped `SiteRegistry` publishes immutable `SiteCatalog` snapshots after verification. The active site belongs to user preferences. Every model, database record, DAO query, ViewModel state, and Navigation route takes an explicit `SiteId`.
2. **Zero cross-site `when (siteId)` branching outside `:sites:*`**: All site-specific logic lives inside the plugin's `SiteDescriptor`, `SitePacingPolicy`, `AuthProvider`, `HostRouter`, `LinkResolver`, `MediaTransportHook`, `GallerySource`, or `ImageUnscrambler`. Static checks in `scripts/check-redlines.ps1` also block hardcoded live `SiteId.*` references and site domain literals inside `:core:network`.
3. **Site protocol ownership**. Keep protocol implementations with the owning plugin. `:core:site-spi` supplies `MediaTransportHook`, `ImageUnscrambler`, and shared tools such as `HtmlUrlCleaner`, `Base62Packer`, `JsExtractor`, `DualLanguageMerger`, `MirrorLeaseRouter`, and `LruCache`. Core consumers obtain site capabilities through `SiteRegistry`.
4. **Zero `Thread.sleep`**. Run `HostPacer` in the suspend layer before dispatching requests.
5. **Zero per-request client construction**. Reuse the configured `RavenHttpClient` instances and keep signed, authenticated and external requests isolated.
6. **Zero `AlertDialog` chaining or `revision++` force-recomposition**: All UI state flows reactively from repositories and observable preferences through `StateFlow<UiState>` ViewModels (`repeatOnLifecycle(STARTED)` for active pollers/timers); complex forms use single-page `ModalBottomSheet` or dedicated sub-routes.
7. **Zero credential leakage**: Cookies and Bearer tokens are encrypted in `SessionVault` for the 9 account-capable sites (`r34v`, `hanime1`, `iwara`, `ehentai`, `exhentai`, `mangacopy`, `relamanhua`, `asmr100`, `copynovel`), and are NEVER attached to media CDN or update-server requests.

---

## 3. Koin DI Module Conventions & Registration

Raven uses **Koin `4.2.2`** with explicit module exports (no reflection scanning, no global KSP).

### 3.1 Naming Convention
Each module exposes a single top-level `val <moduleName>Module: Module` inside its root package:

| Module | Exported Koin Module | Registered Bindings |
|---|---|---|
| `:core:security` | `coreSecurityModule` | `SessionVault`, `PrivacyLockStore` (Main + Decoy PIN, monotonic lockout), `WebDavCredentialStore`, `BackupCodec`, `BackupValidator` |
| `:core:network` | `coreNetworkModule` | `AppDispatchers`, `ApplicationScope`, `Ipv4FirstDns`, `SystemProxySelector`, `HostPacer`, `SiteCookieJar`, `RavenOkHttpPool` (`page`, `api`, `image`, `media`, `probe`, `lan` qualifiers + isolated `externalApiClient`/`externalDownloadClient`), `HttpClientAdapter` (`SiteHttpClient`), `ImageLoader` (Coil3), `NetworkDiagnostics` |
| `:core:database` | `coreDatabaseModule` | `DatabaseTransactionRunner` bound to `RustConnectionTransactionRunner`, maintenance queries, metadata and cleanup stores, `SwitchablePreferencesDataStore`, `SettingsDataStore` and repositories registered by `databaseRepositoriesModule`. No production Room connection or generated Room DAO bindings. |
| `:core:media` | `coreMediaModule` | `DownloadCaches`, `PlayerSessionController`, `AudioPlaybackController`, `LanCastManager`, `GalleryPageRepository`, `DownloadCoordinator`, `OfflineAutoCleanup`, `StorageRootManager`, `LocalLibraryImporter`, `DuplicateScanner`, WorkManager workers (`workerOf(...)`) |
| `:sites:video` | `videoSitesModule` | 13 video `SitePlugin` singletons (11 video + 2 anime) bound with `bind<SitePlugin>()` |
| `:sites:comic` | `comicSitesModule` | 12 comic `SitePlugin` singletons (6 standard + 6 serial) bound with `bind<SitePlugin>()` |
| `:sites:gallery` | `gallerySitesModule` | 11 gallery `SitePlugin` singletons bound with `bind<SitePlugin>()` |
| `:sites:audio` | `audioSitesModule` | 1 audio/ASMR `SitePlugin` singleton (`asmr100`) bound with `bind<SitePlugin>()` |
| `:sites:novel` | `novelSitesModule` | 2 novel `SitePlugin` singletons (`linovelib`, `copynovel`) bound with `bind<SitePlugin>()` |
| `:feature:*` | `browseFeatureModule`, `libraryFeatureModule`, `playerFeatureModule`, `readerFeatureModule`, `settingsFeatureModule` | Feature ViewModels (`viewModelOf(...)`) and feature-scoped UseCases (`:feature:widget` uses Glance entry points, no Koin module) |
| `:app` | `appModule` | `SiteRegistry(emptyList())`, `SiteBootstrap`, `AppNavigationCoordinator`, `AppUpdater` |

### 3.2 Plugin Multi-Binding Pattern (Zero Hardcoded Switch)

[RavenApplication](../app/src/main/kotlin/com/raven/app/RavenApplication.kt) starts SiteBootstrap for both Android variants. The bundled WASM catalog is available to the native bridge. Packaging a component alone does not route a screen to that component.

Starting with 1.1.1, the five Android site modules above are linked into a separate API 24+ DEX. The host registers an empty registry. Release `SiteBootstrap` verifies the cached or downloaded file against the SHA-256 pinned in the APK (streamed from the read-only copy in `noBackupFilesDir`), loads it by path with `DexClassLoader` so ART background dexopt can compile it, calls `SiteBase.create`, and installs the ordered baseline once. Only the pinned DEX runs with host access. Signed per-site updates continue to run in isolated processes on API 29+. Tests may still inject the site modules directly.
```kotlin
// In :sites:video
val videoSitesModule = module {
    single { R34vSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    single { HanimeSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    single { IwaraSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    // ... remaining video plugins
}

// In :app, after verifying and opening the baseline
registry.installBase(plugins)
```
The base entry point orders plugins by `SiteId.ALL_LIVE`. The host checks the complete list before exposing it.

---

## 4. HarmonyOS Design System & Adaptive Shell

All visual tokens, typography scales, shapes, spacing, motion timings, Immersive Light material tiers, and restraint rules live exclusively in `:core:designsystem` (`package com.raven.app.core.designsystem`) and follow the HarmonyOS Design v5.0 language (**One · Harmonious · Universe**, HarmonyOS Sans SC typography, radius `4/8/16/20/32dp`, five optical material tiers `ULTRA_THIN..ULTRA_THICK`) paired with Raven's original palette (Dark Obsidian `#09090B` + Raven Crimson `#FF4D58`, Light `#F8F7FA` + `#A31C30`). Feature modules **must never** hardcode `Color(0x...)` or duplicate theme branches. The authoritative specification is [DESIGN_GUIDE.md](../DESIGN_GUIDE.md); official resource provenance and font licensing live in [DESIGN_RESOURCES.md](DESIGN_RESOURCES.md).

- **Unified Floating Bottom Dock (`RavenAdaptiveScaffold`)**:
  - 5 top-level destinations: **首页 (Home)** · **发现 (Explore)** · **搜索 (Search)** · **鸦巢 (Library)** · **我的 (Profile)**.
  - Across all window sizes (phone, foldable, tablet, and desktop from `< 600dp` through `>= 1200dp`), navigation uses one unified centered floating Immersive Light bottom dock (`32dp` G2 capsule, max width `420dp`, `5dp` inset with concentric `27dp` spring indicator pill, `>= 56dp` touch height, crimson active icon tint, keyboard focus ring). No separate start rail or permanent drawer branch is used.

---

## 5. Type-Safe Navigation Compose Routes & Activity Strategy

### 5.1 Activity Topology (Eliminating Task-Stack Leaks)
Raven eliminates R34V's 4-Activity stacking leaks with a **clean 3-Activity boundary**:

1. **`MainActivity`** (`launchMode = "singleTop"`):
   - Hosts the entire adaptive shell, Browse, Search, Library, Profile, Gallery Detail, Reader, and Settings graphs inside one Type-Safe `NavHost`.
   - Receives `ACTION_SEND` (`text/plain`) and deep links cleanly via `onNewIntent`, resolving URLs through `SiteRegistry.resolveLinkFromText` without stacking duplicate `MainActivity` instances.
2. **`PlayerActivity`** (`launchMode = "singleTop"`, `supportsPictureInPicture = "true"`, `configChanges = "screenSize|smallestScreenSize|screenLayout|orientation"`):
   - Dedicated PiP-capable video playback shell so entering Picture-in-Picture never collapses the main browsing/reading shell, and clicking a related video switches media **in-place** inside `PlayerActivity` (zero unbounded Activity stacking!).
   - Navigating back to a tag/author feed fires `Intent(this, MainActivity::class.java).addFlags(FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP)`.
3. **`SiteAuthActivity`** (`FLAG_SECURE`, isolated WebView):
   - Dedicated secure Activity solely for `AuthMode.WebViewCookie` sites (E-Hentai / ExHentai 7-state official login FSM). Clears all WebView cookies on exit, disables JS bridge / file access / third-party cookies / mixed content, cancels all SSL errors, and enforces `allowedHosts` whitelist.

### 5.2 Type-Safe Navigation Compose Routes

`RavenRoute.kt` in `:core:model` declares 36 serializable classes and objects. The app registers 34 destinations. `ReaderParent` supplies a route argument and `VideoLookup` carries an internal navigation request. `VideoDetail` is a registered back-stack entry that relaunches `PlayerActivity` when the user returns to the video. [Route declarations](../core/model/src/main/kotlin/com/raven/app/core/model/RavenRoute.kt) · [Video detail return](../app/src/main/kotlin/com/raven/app/MediaDestinations.kt)

Selected route arguments:

```kotlin
sealed interface RavenRoute {
    // 5 Primary Top-Level Destinations
    @Serializable data object Home : RavenRoute
    @Serializable data object Explore : RavenRoute
    @Serializable data class Search(
        val initialQuery: String? = null,
        val crossSite: Boolean = false,
        val sourceSiteId: String? = null,
        val initialMediaKind: String? = null,
    ) : RavenRoute
    @Serializable data object Library : RavenRoute
    @Serializable data object Profile : RavenRoute

    // Browse & Site Detail Routes
    @Serializable data class SiteFeed(
        val siteId: String,
        val section: String? = null,
        val category: String? = null,
        val query: String? = null,
        val scope: String = "ALL",
        val title: String? = null,
        val sort: String? = null,
        val page: Int? = null,
        val mediaKind: String? = null,
        val includeTags: List<String> = emptyList(),
    ) : RavenRoute
    @Serializable data class SiteDirectory(val siteId: String, val section: String) : RavenRoute
    @Serializable data class SiteFunctions(val siteId: String) : RavenRoute

    // Media Detail, Reader & Audio Routes (Video opens PlayerActivity; Gallery/Reader/Audio stay in NavHost)
    @Serializable data class ReaderParent(val seriesId: String, val title: String = "", val url: String = "") : java.io.Serializable
    @Serializable data class GalleryDetail(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val offlineOnly: Boolean = false,
        val parent: ReaderParent? = null,
    ) : RavenRoute
    @Serializable data class Reader(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val startPage: Int = 0,
        val offlineOnly: Boolean = false,
        val queueToken: String? = null,
        val parent: ReaderParent? = null,
    ) : RavenRoute
    @Serializable data class AudioWork(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val title: String = "",
        val coverUrl: String = "",
    ) : RavenRoute

    // Library Sub-Routes (10)
    @Serializable data class Downloads(val siteId: String? = null) : RavenRoute
    @Serializable data class ShelfDetail(val shelfId: String) : RavenRoute
    @Serializable data class SmartShelfDetail(val smartShelfId: String) : RavenRoute
    @Serializable data class Favorites(val siteId: String? = null) : RavenRoute
    @Serializable data object History : RavenRoute
    @Serializable data object ImageFavorites : RavenRoute
    @Serializable data class Subscriptions(val siteId: String? = null) : RavenRoute
    @Serializable data object GlobalInbox : RavenRoute
    @Serializable data object LocalLibrary : RavenRoute
    @Serializable data object Stats : RavenRoute

    // Settings & Workflow Sub-Routes (10, zero chained dialogs)
    @Serializable data class Settings(val section: String? = null, val diagnosticsSiteId: String? = null) : RavenRoute
    @Serializable data class SiteAccount(val siteId: String) : RavenRoute
    @Serializable data class BlockedTerms(val siteId: String) : RavenRoute
    @Serializable data object TagDictionary : RavenRoute
    @Serializable data class BackupRestore(val showWebDav: Boolean = false) : RavenRoute
    @Serializable data object LanSync : RavenRoute
    @Serializable data object Feedback : RavenRoute
    @Serializable data object StorageMigration : RavenRoute
    @Serializable data object StorageHealth : RavenRoute
    @Serializable data object DuplicateScanner : RavenRoute
}
```

---

## 6. Persistence Architecture · Rust SQLite and preference keys

The production graph opens `raven.db` with Rust SQLite. The [cutover procedure](../core/database/src/main/kotlin/com/raven/app/core/database/DatabaseCutover.kt) checks for an interrupted migration before opening a new database. The exported Room schemas remain the compatibility reference.

### 6.1 SQLite database and Room compatibility schema (v20, 35 entities)

| Table Name | Primary Key | Key Indices | Purpose |
|---|---|---|---|
| `watch_progress` | `(site_id, media_id)` | `(updated_at DESC)`, `(site_id, updated_at DESC)` | Per-video watch position, duration, quality, completion |
| `reading_progress` | `(site_id, media_id)` | `(updated_at DESC)`, `(site_id, updated_at DESC)` | Per-comic/photo page, pixel offset, total pages, completion, and serial `series_id`/`series_title`/`series_url` |
| `favorites` | `(site_id, kind, target_id)` | `(added_at DESC)`, `(kind, added_at DESC)` | Works, tags, authors, characters across all sites |
| `shelves` | `id` | `(is_pinned DESC, modified_at DESC)` | Built-in `watch-later` + unlimited custom shelves (incl. `is_hidden` private space flag) |
| `shelf_items` | `(shelf_id, site_id, media_id)` | `(shelf_id, position ASC)`, `(shelf_id, added_at DESC)`, `(site_id, media_id)` | Ordered shelf memberships with FK cascade delete on `shelves.id` & `completion_changed_at` |
| `smart_shelves` | `id` | `(is_pinned DESC, created_at DESC)` | Dynamic rules (`UNFINISHED`, `OFFLINE_UNSEEN`, `RECENT`) + multi-site/tag `filter_json` |
| `page_bookmarks` | `id` | `(site_id, media_id, page)`, `(created_at DESC)` | Gallery/comic page + strip pixel-offset bookmarks |
| `time_bookmarks` | `id` | `(site_id, media_id, position_ms)`, `(created_at DESC)` | Video timestamp bookmarks & labeled clips (incl. optional `end_position_ms`) |
| `image_favorites` | `id` | `(site_id, media_id, page_index)`, `(added_at DESC)` | Single-page image favorites (1-based `page_index`, capped at 20,000) |
| `media_likes` | `(site_id, media_id)` | `(liked_at DESC)` | Liked works snapshotted with title/cover/author/tags for offline browsing |
| `series_follows` | `(site_id, series_id)` | `(site_id)` | Serial-comic follow records with seen chapter IDs, `auto_download`, and smart cadence columns (`avg_update_interval_ms`, `next_check_after_ms`) |
| `tag_subscriptions` | `(site_id, slug, scope)` | `(site_id, sort_order ASC)` | Per-site tag/author subscriptions with manual sort order and smart cadence columns (`last_checked_at`, `avg_update_interval_ms`, `next_check_after_ms`) |
| `saved_searches` | `id` | `(created_at DESC)` | Multi-site saved search recipes & filter snapshots |
| `update_inbox` | `id` | `(is_read, discovered_at DESC)`, `(source_kind, source_id)`, `(site_id, discovered_at DESC)` | Unified unread feed for tag subscriptions & saved searches |
| `inbox_dismissed` | `entry_key` | `(source_kind, source_id)` | Tombstones for inbox entries the user dismissed, so re-syncs never resurrect them |
| `blocked_terms` | `(site_id, term)` | `(site_id)` | Legacy records retained for backup and restore |
| `search_history` | `(site_id, query, scope)` | `(site_id, searched_at DESC)` | Recent 30 searches per site |
| `download_items` | `id` | `(status, priority DESC, updated_at DESC)`, `(site_id, media_id)` | Unified projection table for Video (Media3) & Gallery downloads, including `pinned_keep` and the recorded video source type |
| `playback_preferences` | `site_id` (`"*"` for global) | — | Per-site speed, long-press speed, seek step, sensitivity, quality |
| `reader_preferences` | `(site_id, media_id)` (`""` for site default) | `(site_id)` | 3-tier reader config: mode, fit, crop, color filter/intensity, auto-trim, auto-scroll speed, spread offset/shift & solo wide pages, `tap_zone_preset`, `strip_page_gap_dp`, `smart_edge_background`, `auto_webtoon_detect` |
| `browse_positions` | `position_key` | `(updated_at DESC)` | Last 32 cross-process scroll restoration anchors (`workId`, `throughPage`, `shelfId`) |
| `backup_restore_journal` | `id` (singleton row) | — | Single-row journal capturing settings + site-language snapshots inside the restore transaction for crash-safe replay |
| `tag_translations` | `(source, namespace, raw_slug)` | `(raw_slug)`, `(chinese_name)`, `(source)` | Synchronized community/user Chinese tag dictionary translations |
| `media_tag_cache` | `(site_id, media_id)` | `(updated_at DESC)` | Cached per-item tag metadata used for local filtering & blocking |
| `local_media_metadata` | `local_id` | — | Editable metadata (`title`, `author`, `series`, `language`, `tags_json`, `custom_cover_page`) for locally imported books (v10) |
| `series_skip_rules` | `(site_id, series_key)` | — | Offline per-series video intro/outro skip rules (`intro_start_ms`, `intro_end_ms`, `outro_start_ms`, `auto_skip`, v11) |
| `favorite_folders` | `id` | `(position)` | User-defined favorites folders, persisted even when empty (v14) |
| `favorite_folder_items` | `(folder_id, site_id, kind, target_id)` | `(site_id, kind, target_id)`, `(folder_id)` | Many-to-many favorites folder memberships with cascading FKs (v14) |
| `media_author_overrides` | `(site_id, media_id)` | — | User author-tag overrides superseding site-provided authors (v14) |
| `media_tag_overrides` | `(site_id, media_id)` | — | User per-work tag overrides replacing site tag cache for grouping/filtering/search (v15) |
| `library_search_fts` | `rowid` | FTS4 (`unicode61`, `prefix='2,3,4'`, `notindexed` incl. `sync_key`) | Local full-text search across 14 library source tables with transaction-safe triggers |
| `feed_events` | `id` (autoincrement) | `(site_id, media_id)`, `(occurred_at)` | Device-local recommendation event log (`IMPRESSION` / `PASS` / `SKIP` / `BLOCK`) for feed dedup and negative feedback; batched writes, 30-day/50k-row rolling cleanup with blocked rows exempt (own 2k budget), never part of the encrypted backup |
| `novel_annotations` | `id` (autoincrement) | `(site_id, media_id, chapter_id)`, `(created_at DESC)` | Per-work novel annotations (bookmarks/notes/highlights) with block/offset span and excerpt (v18) |
| `reading_sessions` | `id` (autoincrement) | `(media_kind ASC, started_at DESC)`, `(site_id ASC, media_id ASC, started_at DESC)` | Reading-time intervals per work (`media_kind`, `started_at`, `duration_ms`, `pages_read`) for stats (v18) |

After a successful commit, [RustConnectionTransactionRunner](../core/database/src/main/kotlin/com/raven/app/core/database/DatabaseTransactionRunner.kt) notifies observers of changed tables. Repositories expose flows that refresh affected queries and feed Compose through ViewModel state.

Rust bootstraps and upgrades the production schema. Tests execute the same Rust migration statements via Room and validate the resulting tables against the exported schemas. The Room processor exports the test schema to the build directory. `:core:database:verifyRoomIsolation` compares it with v20 and checks both production variants for Room and AndroidX SQLite dependencies. Schema v12 tracks the first successful saved search for each site and updates the audio-progress search index. Schema v13 records the selected video download source so retry can recover it from SQLite. Schema v14 adds favorites folders plus author-tag overrides; v15 adds per-work tag overrides; v16 adds persistent subtitle offset plus per-book novel typography; v17 aligns download-catalog and favorites indexes with their ORDER BY clauses; v18 adds novel annotations (`novel_annotations`), reading-time sessions (`reading_sessions`), and reader background palette/page animation/tap-zone actions; v19 adds the device-local feed interaction log (`feed_events`); v20 adds download tag snapshots (`download_items.tags_json`). Exported schemas `1.json` … `20.json` are present under `core/database/schemas/com.raven.app.core.database.RavenDatabase/`. [Migration history](DATA_MEDIA_SECURITY.md#14-当前-schema-v20-与迁移链)

### 6.2 Preferences and legacy DataStore import

[RavenApplication](../app/src/main/kotlin/com/raven/app/RavenApplication.kt) selects the separate Rust-backed `raven_preferences.db` before releasing waiting readers. [SettingsPreferenceImport](../core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsPreferenceImport.kt) handles legacy preference data. If activation fails, the app logs the failure and uses an emergency in-memory store. A successful write to this temporary store does not prove persistence.

The current source declares **71 fixed keys**, including **44** in `PORTABLE_BACKUP_KEYS`, and **2 dynamic per-site key families** (`site_language_<siteId>` and `site_explore_filter_<siteId>`).

| Key | Type | Default | Description |
|---|---|---|---|
| `active_site_id` | `String` | `"hanime1"` (`SiteId.HANIME1`) | Currently selected live site in Browse shell (in-memory only while incognito) |
| `startup_default_site_id` | `String` | absent = remember last used | Cold-start default site, applied once per process |
| `pinned_site_ids` | `String` (JSON list) | `"[]"` | Pinned sites at top of Site Switcher drawer |
| `dynamic_site_sorting` | `Boolean` | `true` | Order home sites by open frequency |
| `cross_search_site_ids` | `String` (JSON list) | `"[]"` (empty = all searchable) | Selected sites for multi-site search |
| `site_open_counts` | `String` (JSON map) | `"{}"` | Per-site open counters for dynamic sorting |
| `section_open_counts` | `String` (JSON map) | `"{}"` | Per-site section open counters |
| `translate_tags` | `Boolean` | `true` | Enable Chinese tag translation |
| `auto_fullscreen` | `Boolean` | `false` | Auto-enter fullscreen on manual play only; autoplay never auto-fullscreens |
| `preferred_quality` | `String` | `"auto"` | Default playback quality preference |
| `default_playback_speed` | `Float` | `1.0f` | Global default playback speed (`0.25..3.0`) |
| `stream_cache_enabled` | `Boolean` | `false` | Optional 512 MiB LRU Media3 stream cache (forced off in incognito) |
| `seek_cache_enabled` | `Boolean` | `true` | 64 MiB MP4 + 32 MiB HLS session seek caches (forced off in incognito) |
| `download_unmetered_only` | `Boolean` | `false` | Pause active downloads on metered links |
| `offline_cleanup_days` | `Int` | `0` (`OFF`) | Age-based offline auto-cleanup threshold (`0`/`7`/`14`/`30` days) |
| `series_auto_cache_count` | `Int` | `2` | Unread chapter auto-cache count for followed series (`1..5`) |
| `series_retention_max_chapters` | `Int` | `0` (disabled) | Max newest downloaded chapters retained per series (`0` = unlimited; always protects `pinnedKeep`) |
| `auto_delete_read_chapters` | `Boolean` | `false` | Automatically prune completed comic chapters after reading (protects `pinnedKeep`) |
| `download_view` | `String` (JSON) | `RECENT` / `NONE` / `false` | Download sort, grouping, and tag-match presentation preferences |
| `storage_location` | `String` | `"PRIVATE"` | `PRIVATE` (`filesDir`) vs `SHARED` (`/storage/emulated/0/Raven`) |
| `pending_storage_location` | `String` | `""` | Deferred storage root applied on next cold start |
| `theme_mode` | `String` | `"DARK"` | Theme mode (`DARK` / `LIGHT` / `SYSTEM`) |
| `dynamic_color_enabled` | `Boolean` | `false` | Optional Android 12+ Material You dynamic color toggle |
| `reduce_transparency` | `Boolean` | `false` | Replace optical materials with the dark fallback scrim |
| `ui_sound_effects_enabled` | `Boolean` | `true` | Enable UI sound effects |
| `reduce_motion` | `Boolean` | `false` | Reduce animations and spring motion (`snap()`) |
| `haptic_feedback` | `Boolean` | `true` | Enable tactile haptic feedback on controls |
| `rail_extended` | `Boolean` | `false` | Remember expanded/collapsed state of medium/expanded `NavigationRail` |
| `auto_update_check` | `Boolean` | `true` | Startup GitHub Release check with a 12-hour per-installation throttle |
| `site_switch_tutorial_seen` | `Boolean` | `false` | One-shot site switcher hint state |
| `seen_tutorials` | `String` (JSON list) | `"[]"` | One-shot tutorial IDs already consumed |
| `tag_dict_auto_sync` | `Boolean` | `true` | Enable automatic tag dictionary sync |
| `tag_dict_etag` | `String` | `""` | Tag dictionary HTTP ETag |
| `tag_dict_release_tag` | `String` | `""` | Tag dictionary release marker |
| `tag_dict_updated_at` | `Long` | `0L` | Tag dictionary sync timestamp |
| `block_tags_globally` | `Boolean` | `true` | Legacy scope preference retained for backup compatibility |
| `blocked_terms_enabled` | `Boolean` | `true` | Legacy filter preference retained for backup compatibility |
| `autoplay_video` | `Boolean` | `true` | Enable automatic video playback/continuation; does not override the no-auto-fullscreen rule |
| `auto_continue_queue` | `Boolean` | `false` | Continue the playback queue after the current item ends |
| `background_audio_playback` | `Boolean` | `false` | Enable background audio playback |
| `subtitle_font_scale` | `Float` | `1.0f` | Persisted subtitle font scale (`0.5..2.0`) |
| `subtitle_bottom_margin_fraction` | `Float` | `0.08f` | Persisted subtitle bottom margin fraction (`0.0..0.30`) |
| `subtitle_stroke_alpha` | `Float` | `0.75f` | Persisted subtitle outline/stroke opacity (`0.0..1.0`) |
| `default_resize_mode` | `String` | `"FIT"` | Persisted default video resize/aspect mode |
| `volume_boost_percent` | `Int` | `100` | `LoudnessEnhancer` software volume boost (`100..200%`) |
| `reader_tap_zones_enabled` | `Boolean` | `true` | Enable reader tap-zone navigation |
| `reader_show_status_bar` | `Boolean` | `false` | Show the system status bar in the reader |
| `reader_prefetch_pages` | `Int` | `3` | Reader forward prefetch count (`1..6`) |
| `reader_memory_budget_mb` | `Int` | `24` | Off-screen reader bitmap budget (`16..96` MiB; adaptive default floor) |
| `reader_auto_split_wide_pages` | `Boolean` | `false` | Split wide reader pages automatically |
| `image_load_concurrency` | `Int` | `3` | Image decode/load concurrency (`2..3`) |
| `background_subscription_sync` | `Boolean` | `true` | Enable 12-hour background subscription inbox sync |
| `privacy_screen_secure` | `Boolean` | `false` | Apply `FLAG_SECURE` to main/player windows |
| `app_lock_enabled` | `Boolean` | `false` | Require PIN / biometric unlock |
| `app_lock_timeout_seconds` | `Int` | `0` | Background re-lock grace timeout (`0..3600`) |
| `hidden_site_ids` | `Set<String>` | `emptySet()` | Sites hidden inside the Private Space until unlocked |
| `incognito_mode` | `Boolean` | `false` | Global incognito mode; blocks DB history/search/position/tag-cache and media disk-cache writes |
| `incognito_site_ids` | `Set<String>` | `emptySet()` | Per-site automatic incognito set enforced by the same DB/cache write guards |
| `webdav_last_sync_at` | `Long` | `0L` | Last WebDAV sync epoch milliseconds |
| `update_notifications_enabled` | `Boolean` | `false` | Enable background update notifications |
| `webdav_auto_sync_state` | `String` (JSON) | absent = default state | Device-local sync target and resource identifiers, fingerprints, conflict flag, failure count, and retry deadline |
| `legacy_portable_settings` | `String` (JSON) | absent = none | Legacy portable settings snapshot, consumed once during migration |
| `site_language_<siteId>` (dynamic) | `String` | absent = `ALL` | Per-site `ComicLanguage` |
| `site_explore_filter_<siteId>` (dynamic) | `String` (JSON) | absent = empty filter | Last Explore filter state per site (in-memory only while incognito) |

WebDAV `endpointUrl`, username, password, backup passphrase, remote filename, and auto-sync flag are encrypted by `WebDavCredentialStore` (AndroidKeyStore AES-256-GCM, `raven_webdav_vault_v1`), not stored as DataStore preference keys.

---

## 7. Security & Backup Compatibility Strategy

### 7.1 Credential & Transport Security (`:core:security` + `:core:network`)
- **Unified `SessionVault`**: Encrypts cookies and Bearer tokens for **all** auth-capable sites (`r34v`, `hanime1`, `iwara`, `ehentai`, `exhentai`, `mangacopy`, `relamanhua`, `asmr100`, `copynovel`) using `AndroidKeyStore` AES-256-GCM (12-byte random IV + 128-bit auth tag). **Zero plaintext fallback.**
- **Cookie & Token Isolation**: `SiteCookieJar` partitions cookies strictly by `SiteDescriptor.matchesHost(host)` and encodes host-only cookies explicitly (`h\u0001<host>\u0001<raw>` vs `d\u0001<raw>`). Media CDNs and update hosts never receive cookies or Bearer tokens.
- **TLS & Proxy Invariants**:
  - `network_security_config.xml`: `cleartextTrafficPermitted="false"` in Release, trusts `system` + bundled `res/raw/isrg_root_x1.pem` (API 24 compatibility), never trusts user-installed CAs.
  - `Ipv4FirstDns`: Sorts IPv4 ahead of IPv6 to prevent broken dual-stack AAAA timeouts (`everia.club` etc.).
  - `SystemProxySelector`: Selects first system/PAC proxy without silently falling back to `DIRECT`; network/proxy callbacks flush connection pools and increment `routeEpoch`.

### 7.2 Encrypted backup format

New exports use `RVNBK02\0`. Every version uses a 36-byte header with an 8-byte magic value, a 16-byte salt, and a 12-byte IV. AES-256-GCM authenticates this header as associated data and encrypts up to 16 MiB of UTF-8 JSON.

| Format | Operation | Key derivation |
|---|---|---|
| `RVNBK02\0` | Export and restore | Argon2id v1.3, 32 MiB, three passes, parallelism one |
| `RVNBK01\0` | Restore | PBKDF2-HMAC-SHA1, 600,000 iterations |
| `R34VBK01` | Restore and convert | PBKDF2-HMAC-SHA1, 600,000 iterations |

New exports and WebDAV uploads require a passphrase of at least 12 characters. Use the original passphrase to restore an older backup, including a WebDAV backup saved before the requirement changed.

- **Legacy R34V data**
  - Legacy JSON (`LibraryBackup`: `schema`, `at`, `sites[]`, `personal`, `settings`) is decoded via a dedicated `@Serializable` legacy DTO adapter inside `:core:security` and converted losslessly into `RavenBackupPayload`:
    * `SiteBackup.favorites/watches/readings/subscriptions/blocked/searches/language` -> flattened into explicit `siteId` collections.
    * `PersonalLibrary.shelves/bookmarks/imageFavorites/timeBookmarks/inboxes/savedSearches/readerModes` -> mapped to Raven equivalents (preserving `watch-later` shelf ID and retired `kbj`/`netflav` records as read-only historical entries).
    * `r34local://<sha256>` local URIs accepted alongside `ravenlocal://<sha256>`.
- **Validation & Atomic Merge Policy**:
  1. Never export or overwrite cookies, JWTs, encryption keys, download directories, or media files.
  2. Before mutating the library, validate schema version, collection bounds, HTTPS host ownership against `SiteRegistry` (+ retired hosts), and local hash format.
  3. Present a structured summary preview (`favorites`, `history`, `shelves`, `bookmarks`, `subscriptions`) to the user.
  4. [Merge the library and its pending preference journal in the same transaction](../core/database/src/main/kotlin/com/raven/app/core/database/repository/BackupDataRepository.kt). Apply preferences separately using the restore ID.
     - Watch/Reading progress: keep entry with newer `updatedAt`.
     - Shelf items: keep earliest `addedAt` and latest `completed` state.
     - Favorites, bookmarks, image favorites, blocked terms, subscriptions: deterministic union deduplicated by composite key.
     - Roll back failed library transactions. After a library commit, resume interrupted preference updates from the journal without overwriting subsequent changes.

---

## 8. 15 Non-Negotiable Site Protocol Invariants (Migration Checklist)

Every site builder in `:sites:video`, `:sites:comic`, `:sites:gallery`, `:sites:audio`, and `:sites:novel` must preserve these verified invariants:

1. **Global DNS**: `Ipv4FirstDns` prioritizes IPv4 ahead of IPv6.
2. **Global Proxy**: `SystemProxySelector` uses first proxy without silent `DIRECT` fallback; network/proxy events increment `routeEpoch` and flush pools.
3. **Global TLS**: Release disallows cleartext HTTP, embeds `isrg_root_x1.pem`, ignores user CAs.
4. **Credential Isolation**: Cookies/Bearer tokens NEVER sent to `mediaDomains` or update servers; logout clears only the target `SiteId`.
5. **Media Redirect Cache**: Network interceptor caches KVS `/get-file` 302 CDN redirects for 30 min and invalidates on `403/404/410`.
6. **`rou.video`**. `RouPngProtocol` in `:sites:video` recognizes `/api/hls/` and probes the response for a PNG prefix. `UnwrappingMediaDataSource` in `:core:media` reads wrapped responses from offset zero, delegates `roUd` decoding to the hook, and applies byte ranges to the decoded stream. Unwrapped responses stream through incrementally.
7. **`iwara`**: Search uses `type=videos`/`type=images` (never singular); `X-Version = SHA-1("${fileId}_${expires}_${salt}")` with dynamic salt hot-extraction; `Origin`/`x-site` headers; dynamic page count recalculation; `authEpoch` cancellation on logout/login.
8. **`missav` / `jable`**: MissAV uses `Base62Packer` single-pass decoding + `.ws`/`.media` mirror failover; Jable uses `jable.vip` primary (`jable.tv` mirror recognition), `JsExtractor.extractBraceObject(..., "player_aaaa")`, and `《...》` title extraction.
9. **`pornhub`**: Dual desktop (`li.pcVideoListItem`) + mobile (`li[data-video-vkey]`) DOM parsing and `mediaDefinitions` HLS/MP4 extraction.
10. **`ehentai` / `exhentai`**: 7-state `SiteAuthActivity` (`FLAG_SECURE`, no JS bridge, host whitelist, temp cookie cleanup), `nw=1` default cookie, `f_cats = 1023 xor catId`, `#unext` cursor paging, `?nl=` reload token on 403/TLS/cross-host redirect, `fullimg.php` original images, hard ExHentai auth gate.
11. **`nhentai`**: Public `/api/v2/*` endpoints with standard mobile browser UA, 60s LRU JSON cache + serialized requests, 1s page / 300ms site image pacing (`paceImageHosts`), 60s 429 cooldown, validated `/api/v2/cdn` servers reused across page retries, `HtmlUrlCleaner.deduplicateImageExtension`, and `DualLanguageMerger` for `CHINESE_AND_JAPANESE`.
12. **`hitomi`**: `.nozomi` HTTP 206 Range paging (`48B = 12 IDs`), SHA-256 464B disk B-Tree search, regex-only `gg.js` routing (zero JS eval), WebP URL bucket math.
13. **`wnacg` / `jmcomic`**. `:sites:comic` keeps WNACG's `DESKTOP_WINDOWS_UA`, `document.writeln` parsing, and `shoucang.jpg` filtering. JMComic uses `MirrorLeaseRouter` and implements `ImageUnscrambler` in `JmcomicStripMath`. The plugin computes the strip order, and `:core:media` renders the supplied plan.
14. **`cosplaytele` & Photo Sites**. `:sites:gallery` owns `WordPressPhotoEngine`, including its stateless `#flatIndex-contentPage-offset` addressing and 4-page drift tolerance. It also owns Cosplaytele's `#gallery-1` isolation and `CossoraAesProtocol` for embedded HLS decoding.
15. **`asmr100` & Declarative SPI Capabilities**: `:sites:audio` exposes `MediaKind.AUDIO` works via `AudioWork` route and foreground `AudioPlaybackService` with privacy-redacted notifications. Site-level pacing/cooldowns (`SitePacingPolicy.paceMediaRequests`, `rateLimitCooldownMs`) and tag filtering capabilities (`SiteCapability.LISTING_TAGS`, `SiteCapability.SERVER_EXCLUDE_TAGS`) are declared solely on plugins — never hard-coded inside `:core:network` or `:feature:*`.
