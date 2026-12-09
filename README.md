# Raven · 渡鸦

> **多源原生媒体浏览、影院级播放与沉浸式阅读 Android 客户端**  
> Package: `com.raven.app`（Debug: `com.raven.app.debug`） · Kotlin `2.4.21` · Jetpack Compose · Material 3 Adaptive · Media3 `1.11.1` · Room `2.8.5` · Koin `4.2.2`
> 当前版本：`1.0.3`（`versionCode = 33`），以 [release.properties](release.properties) 为唯一版本元数据来源。

Raven（**渡鸦**）是一款采用 **21 模块 Clean Architecture** 构建的原生 Android 多源媒体应用，将 **Dark Obsidian（纯黑曜石 OLED）× Apple HIG Precision（苹果级克制与精致）× Netflix Cinema（流媒体影院氛围）** 设计语言贯通至 37 个视频、漫画、连载漫画、写真、音声与轻小说站点，提供统一的沉浸浏览、离线下载、个人资料库、全能播放器与多模式阅读器体验。

---

## 开发与接手文档索引

| 文档 | 定位 | 适用场景 / 核心内容 |
|---|---|---|
| **[AGENTS.md](AGENTS.md)** | 仓库协作与发布红线（Agent / IDE / CI 必读） | 核心工程不变量、正式版统一打包与签名一致性红线、锁定 SHA-256 指纹、Debug/Release 边界、交付前 `apksigner` 强制验签清单 |
| **[DESIGN_SYSTEM.md](DESIGN_SYSTEM.md)** | 视觉语言与设计系统 v3.1 唯一权威规范入口 | 路线 B 色阶、深浅双主题、15 档排版字阶、五档宽/三档高断点、WCAG 2.2 双通道规则与组件状态机规范 |
| **[docs/SIGNING.md](docs/SIGNING.md)** | 正式发布签名与覆盖安装操作指南 | 签名一致性原因、外部 `RAVEN_SIGNING_HOME/signing.properties` 占位模板、密钥备份清单、多机与 GitHub Actions CI 注入、`validateReleaseSigning` + `RavenUpdater` 双重校验与 `apksigner` 验签步骤 |
| **[docs/ONBOARDING.md](docs/ONBOARDING.md)** | 新开发者接手与日常开发指南 | 5 分钟环境配置、Windows `kotlin.incremental=false` / AGP 9 / API 37.1 红线、21 模块全景地图、常用命令速查、8 条代码红线（含 ICU `PatternNative` 正则与自动播放不自动全屏）、新增页面/Feature 7 步 SOP、Git 与 Release 签名规范 |
| **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** | 系统架构与工程蓝图 | 21 模块依赖 DAG、Koin 装配约定、设计令牌、34 个已注册目的地、Room 34 表、DataStore 偏好、加密备份与站点协议 |
| **[docs/SITE_PLUGIN_GUIDE.md](docs/SITE_PLUGIN_GUIDE.md)** | 37 站维护与新站接入 | 组合式 `SitePlugin` SPI 与可选能力、跨站工具、站点总表、排障与契约测试 |
| **[docs/SITE_CHANNELS.md](docs/SITE_CHANNELS.md)** | 37 站频道与能力速查 | 各原生站点的「本站频道」、目录索引与支持能力的对应说明 |
| **[docs/DESIGN_AND_UI_GUIDE.md](docs/DESIGN_AND_UI_GUIDE.md)** | 设计系统与 UI 架构手册 | 对齐 Design System v3.1 路线 B、深浅双主题与无障碍规则、自适应图标（`0.68` 安全区缩放）、`:core:designsystem` 组件目录、3-Activity 导航架构与 `testTag` 规范 |
| **[docs/DATA_MEDIA_SECURITY.md](docs/DATA_MEDIA_SECURITY.md)** | 数据、网络、媒体内核与安全备份手册 | Room 迁移、OkHttp 和 Coil 3、Media3、阅读器、下载、`SessionVault`、加密备份与签名更新器 |
| **[docs/ROADMAP_AND_OPTIMIZATION_PLAN.md](docs/ROADMAP_AND_OPTIMIZATION_PLAN.md)** | 历史路线图参考（`v0.9.6` 基线） | `v0.9.6` 全仓基线与短板盘点、12 项新功能设计（LAN 代理投屏/真后台音频/阅读器增强/后台同步闭环/FTS/镜像热更新等）及 Phase 1–4 实施状态留档 |
| **[docs/DEAD_CODE_AUDIT.md](docs/DEAD_CODE_AUDIT.md)** | 历史审计：无用代码审计归档 | 已清理符号记录与待遥测确认的兼容层保留清单 |
| **[docs/audit-env.md](docs/audit-env.md)** | 历史审计：构建环境与工具链基线 | JDK 17、Android SDK API 36、Gradle 缓存、Windows 增量编译与 API 37 依赖断层实测依据 |
| **[docs/audit-app-ux.md](docs/audit-app-ux.md)** | 历史审计：应用架构与 UX 重构输入 | 旧版 R34V 功能盘点与 Raven 现代化重构对比基线 |
| **[docs/audit-sites.md](docs/audit-sites.md)** | 历史审计：19 站网络协议规范基准（新增站点未覆盖） | 19 个在线站点的抓包/协议细节与边界条件基线 |

---

## 核心亮点

- **Dark Obsidian × Apple HIG × Netflix Cinema 设计系统（v3.1）**
  - 纯黑曜石画布 `#09090B` + **路线 B** 三级暗色表面阶梯（`#16151A` / `#23232B` / `#33333E`）+ `0.5dp` Translucent Hairline 与可交互控件描边 `ControlStroke #72727E` + 三分离品牌绯红令牌（**Raven Crimson `#FF4D58`** / `CrimsonFill #D02835` / `CrimsonText #FF8A92`），支持深浅/跟随系统主题（`theme_mode`）与无障碍开关（`reduce_motion`、`reduce_transparency`、`dynamic_color_enabled`）。
  - **视频站点首页**：全出血 Hero Banner 轮播 + 顶部毛玻璃/暗色顶栏 + 继续观看（`2.5dp` 绯红进度条）+ Top 10 排行 + 横向片单货架。
  - **漫画与写真站点首页**：无边框原生宽高比瀑布流（`2–6` 列自适应）+ 置顶续读卡 + 多本未读完“继续阅读”横排 + 单行语言筛选栏。
  - **Apple HIG 分组内嵌列表 & 单屏表单**：设置、高级筛选、播放偏好与阅读覆盖全面采用圆角分组卡片与单屏 `ModalBottomSheet`，彻底杜绝递归弹窗。
  - **五档宽 × 三档高自适应导航壳**：手机 `< 600dp` 采用极简底部导航栏，平板 `600–839dp` 切换 `72dp` `NavigationRail`，`840–1199dp` 切换 `96dp` Extended Rail，`>= 1200dp` 展开 `NavigationDrawer`，并结合 `RavenHeightClass` 适配短高窗口；支持无痕模式提示条、应用 PIN/生物识别锁（`RavenAppLockOverlay`）与隐私防截屏保护（`FLAG_SECURE`）。
- **3-Activity 无堆栈泄漏边界**
  - `MainActivity`（`singleTop`）承载 34 个类型安全的 Compose 导航目的地、分享链接待确认状态、SAF 文档操作与阅读器硬件按键。
  - `PlayerActivity`（`singleTop` + API 26+ PiP）：独立画中画播放壳，相关视频与队列切换全程 **in-place** 切换，支持完整队列面板/任意跳转/移除、可取消的自动连播倒计时、手势调光/音量/快进、倍速、A-B 循环、睡眠定时器与清晰度自动降级。
  - `SiteAuthActivity`（`FLAG_SECURE`）：隔离式 WebView 官方登录状态机，禁用 JS 桥接与本地文件访问、强制拒绝无效 SSL 证书、退出彻底清空 WebView 缓存与 Cookie。
- **全链路安全、离线与数据迁移**
  - `SessionVault`（AndroidKeyStore AES-256-GCM）统一加密隔离全部登录态，凭据绝不发往媒体 CDN 或更新服务器。
  - 统一 `DownloadCoordinator` 支持视频（Media3 HLS/MP4）与图集（含 JMComic 条带还原 / 完整性审计修复）离线缓存，支持 `/storage/emulated/0/Raven` 公共目录迁移与重装自动接管。
  - 新备份使用 `RVNBK02`（Argon2id 与 AES-256-GCM），恢复支持旧版 Raven `RVNBK01` 和 R34V `R34VBK01`。所选数据在 Room 事务内合并。

---

## 21 模块架构总览

| 层级 | 模块 | 核心职责 |
|---|---|---|
| **App Shell** | `:app` | `RavenApplication`（Koin 装配、单例 Coil 3、后台维护）、`MainActivity`（34 个导航目的地与隐私锁）、`PlayerActivity`（PiP）、自适应图标与网络安全配置 |
| **Feature UI** | `:feature:browse` | 影院/瀑布流首页、多本继续阅读、发现高级与日期筛选、全站最近搜索、单站/跨站搜索与来源分页、站点切换搜索、站点功能与目录 |
| | `:feature:library` | 我的（内容/订阅/本地/账号分组入口）、资料库总览与统计、资料库全文搜索（FTS4）、端侧口味画像与标签调权、订阅设置与订阅更新（单/多/全站点标签组、瀑布流/列表切换）、下载与收藏（统一瀑布流/列表切换）、自定义/智能片单、历史、单图收藏、本地导入与关联清理、标签订阅与全局更新收件箱 |
| | `:feature:player` | Media3 视频详情与播放器界面、完整播放队列与任意切项、自动连播倒计时、可视化手势 HUD、拖动缩略图预览（本地帧 / WebVTT 雪碧图）、分组控制 Sheet、音轨字幕切换、局域网投屏（`LanCastManager` 本地中继）与 PiP 宿主 |
| | `:feature:reader` | 图集详情（内嵌视频、片单、底部相似推荐、标签/作者长按菜单）与 4 模式沉浸阅读器（条漫 / 左到右 / 右到左 / 双页）、色彩滤镜与自动白边裁切、拖动页码缩略图浮窗、连载跨话连读、连载选话/已读标记/下一未读、三区翻页、宽图拆分、缩放裁边、缩略图总览、书签与 CBZ/图片导出 |
| | `:feature:settings` | Apple HIG 分组设置、多站点账号管理、`SiteAuthActivity`、存储迁移、存储空间体检、重复作品清理、加密备份恢复、WebDAV 云同步、网络诊断、局域网离线媒体快传、隐私锁与 GitHub Release 签名校验更新器 |
| | `:feature:widget` | Glance 桌面小组件，提供继续阅读、离线下载与跨站搜索快捷入口 |
| **Site Plugins** | `:sites:video` | 12 个视频站点插件 |
| | `:sites:comic` | 12 个漫画站点插件（普通漫画 6 + 连载漫画 6，独立多绑定 `SitePlugin`） |
| | `:sites:gallery` | 9 个写真和图集站点插件 |
| | `:sites:audio` | 1 个音声站点插件，提供作品和音轨列表 |
| | `:sites:novel` | 3 个轻小说站点插件（哔哩轻小说 / 拷贝轻小说 / SF轻小说） |
| **Core Engine** | `:core:media` | Media3 播放控制器、4 级缓存、`UnwrappingMediaDataSource`、局域网投屏、图集页缓存与条带重组、统一视频/图集下载引擎、存储迁移与去重扫描 |
| | `:core:designsystem` | Dark Obsidian × Apple HIG × Netflix Cinema 令牌、等宽数字排版、`RavenAdaptiveScaffold`（支持 `>= 1200dp` Drawer）、影院/图集卡片、分组列表与底部表单 |
| | `:core:database` | Room 34 表（Schema v18，含片库 FTS4 索引、片头跳过规则、小说阅读偏好、划线与阅读时长）、Preferences DataStore 与领域仓储 |
| | `:core:network` | 共享 OkHttp 连接池、IPv4 优先 DNS、系统代理监听、`HostPacer` 协程限速、302 媒体重定向缓存、加密 CookieJar、单实例分站 Coil 3 `ImageLoader` |
| | `:core:security` | `SessionVault`、`PrivacyLockStore`、`WebDavCredentialStore`、`BackupCodec` 与 `BackupValidator` |
| **Pure JVM SPI** | `:core:site-spi` | 组合式 `SitePlugin`、不可变 `SiteRegistry`、`MediaTransportHook`、`ImageUnscrambler` 与跨站通用工具（`Base62Packer`、`MirrorLeaseRouter` 等）。各站点协议实现位于所属插件模块。 |
| | `:core:common` | 协程调度器、自然排序、URL 净化与中英标签词典 |
| | `:core:model` | `@Serializable` 领域模型、类型安全导航契约与结构化 `SiteException` |
| **Tools** | `:tools:site-canary` | 无登录态的站点首页、搜索和详情可用性探测 |

---

## 支持的 37 个在线站点（+ 本地库）

| 类别 | 数量 | 站点列表 |
|---|---|---|
| **视频（Video）** | 12 | `R34Video` · `Hanime1` · `Iwara`（双媒体：视频 + 图集）· `MissAV` · `Jable` · `Rou.video`（PNG-HLS 协议）· `Pornhub` · `HohoJ` · `LeakGallery` · `JavMenu` · `Cospie` · `ASMRPleasure`（ASMR 视频） |
| **漫画（Comic）** | 6 | `E-Hentai` · `ExHentai`（官方 WebView 登录态门禁）· `nhentai` · `Hitomi.la`（Nozomi + B-Tree）· `WNACG` · `JMComic`（镜像租约 + 条带还原） |
| **连载漫画（Serial Comic）** | 6 | `拷贝漫画`（镜像 + API 列表）· `热辣漫画`（HotManga 同源 API）· `漫蛙2`（动态主机 + AES 图页）· `包子漫畫`（多镜像 + 章节分页）· `嬉皮漫畫`（双读图线路）· `瓜子漫画`（章节图页直读） |
| **写真（Photo / Gallery）** | 9 | `4KHD` · `Everia` · `4KUP` · `GalleryEpic` · `CosplayTele`（双媒体：图集 + Cossora AES HLS）· `FoamGirl` · `XXCosplay` · `CosWives` · `CosBlay` |
| **音声（Audio / ASMR）** | 1 | `ASMR-100`（音声专辑与在线/离线播放） |
| **轻小说（Novel）** | 3 | `哔哩轻小说` · `拷贝轻小说`（官方 3.1.1 签名通道、与拷贝漫画共享账号、分卷懒加载） · `SF轻小说`（站内搜索、月票榜与免费章节） |
| **本地源（Local）** | 1 | 支持通过 SAF 导入本地 CBZ / ZIP 漫画包、图片目录与视频文件离线管理 |

CosersLove（`coserslove.com`）的 HTML 路由受 Cloudflare 安全验证保护。首次打开图集时点击「打开安全验证」在官方页面完成一次人工验证，应用会自动保存加密会话并在有效期内复用；图床 `img.coserslove.com` 的 md/lg/xl.avif 直连读取。

首页、发现和单站搜索的切站面板展示原生站点，支持按类型筛选、搜索站名或域名，以及长按置顶。

排除标签仅在原站支持的单站搜索范围内提供，由站点按原生搜索规则处理。E-Hentai 和 ExHentai 的账号页面可打开原站 My Tags，管理隐藏标签。

---

## 构建与测试

使用 **JDK 17**。SDK 基线为 `minSdk = 24`、`targetSdk = 36`、`compileSdk` 使用 API 37.1。本地 SDK 安装要求见 [接手指南](docs/ONBOARDING.md#11-工具链与-sdk-基线)。插件与依赖版本以 [版本目录](gradle/libs.versions.toml) 为准，Gradle 发行版以 [Wrapper 配置](gradle/wrapper/gradle-wrapper.properties) 为准。首次构建需在根目录创建 `local.properties` 指定 `sdk.dir`（已纳入 `.gitignore`）。

`build-logic/` 是独立的 Gradle included build，集中管理 SDK、JDK 17、单测和 Compose 配置。21 个项目模块来自 `settings.gradle.kts`。

```powershell
# 运行全部 21 模块的 JVM 单元测试，包含 9 个纯 JVM 模块和 12 个 Android 模块
.\gradlew.bat :core:model:test :core:common:test :core:site-spi:test :sites:audio:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:novel:test :tools:site-canary:test testDebugUnitTest --no-daemon

# 仅运行单模块单测（推荐日常开发，适配 Windows kotlin.incremental=false 环境）
.\gradlew.bat :feature:player:testDebugUnitTest --no-daemon

# 构建 Debug APK（输出至 app/build/outputs/apk/debug/app-debug.apk）
.\gradlew.bat :app:assembleDebug --no-daemon

# 运行全部 Android 模块 Lint 静态检查
.\gradlew.bat lintDebug --no-daemon

# 在已连接的测试设备或模拟器上运行 Android 仪器测试
.\gradlew.bat :app:connectedDebugAndroidTest :core:database:connectedDebugAndroidTest :core:media:connectedDebugAndroidTest --no-daemon

# 运行本地门禁（Quick：文档基线 + 静态红线 + Detekt；Full：含全量单测、Lint 与 Debug APK）
.\scripts\local-gate.ps1 -Mode Quick
.\scripts\local-gate.ps1 -Mode Full

# 单独运行静态红线、Detekt 与文档基线校验
pwsh -File .\scripts\check-redlines.ps1
.\gradlew.bat detekt --no-daemon
pwsh -File .\scripts\audit-stats.ps1 -Verify
```

> 模块源码有 **1,920 处 JVM `@Test`** 和 **118 处 `androidTest` `@Test`**。JVM 注解统计涵盖各模块的 `src/test` 和 `src/testDebug`。Roborazzi 共用测试由各模块的 Gradle 测试源集引入。实际执行、跳过及通过情况以本地或 CI 测试报告为准。构建与发布版本来自 [release.properties](release.properties)。首次接手请参阅 [docs/ONBOARDING.md](docs/ONBOARDING.md)。

---

## 已知限制

以下能力经评估后暂不提供，避免以半成品或破坏性改造交付：

- **界面语言**：当前仅中文单语，未接入完整 i18n 资源抽取；设置与少数下载字符串已使用资源文件，其余文案仍为内联中文。
- **投屏**：仅支持局域网 DLNA（含暂停、拖动、音量与进度读取），不引入 Google Cast SDK，保持应用零 GMS 依赖。
- **电视 / Android Auto / Wear**：未提供专用自适应界面与清单声明。
- **评论互动**：站点均为只读抓取，支持展示评论但不支持发表或回复。
- **小说导出**：支持 TXT 导出；EPUB 需要额外容器与 XHTML 生成，暂未实现。
- **音频均衡器**：仅提供 `LoudnessEnhancer` 音量增强，不提供多段均衡器。
- **小说批注**：已支持书内搜索、命中高亮与跳转；划线笔记尚未实现。
- **桌面小组件**：Glance 小组件提供快捷入口，暂不展示继续观看缩略图。
