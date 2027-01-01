# Raven · 渡鸦

![GitHub release](https://img.shields.io/github/v/release/ywclgl258/Raven?label=latest)
![license](https://img.shields.io/badge/license-MIT-green)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-purple)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202026.11.01-blue)

> 原生 Android 多源媒体客户端 · 视频、漫画、连载漫画、写真、音声与轻小说 · 跨站搜索、离线下载、加密备份  
> **包名**：`com.raven.app`（Debug: `com.raven.app.debug`）· **当前版本**：`1.3.2`（`versionCode = 66`），以 [release.properties](release.properties) 为唯一版本元数据来源。

Raven（渡鸦）是一款基于 **21 模块 Clean Architecture** 构建的原生 Android 多源媒体应用，面向 **Android 7.0+（minSdk 24）**，目标 SDK 36，编译 SDK API 37.1，JDK 17。它把视频、漫画、连载漫画、写真、音声、轻小说与本地媒体库整合进一个客户端：跨站搜索想看的作品，接着上次的进度播放或阅读，把喜欢的内容收进“鸦巢”并下载到设备，留到离线时慢慢看。

界面遵循 **HarmonyOS 设计语言 v5.0（One · Harmonious · Universe，沉浸光感 Immersive Light）** 与 Raven 原品牌配色（深色 **Dark Obsidian `#09090B`** + 渡鸦绯红 **`#FF4D58`**，浅色 `#F8F7FA` + `#A31C30`）；支持深色/浅色/跟随系统主题、减弱动效、降低透明度与动态取色，全面适配手机、平板与折叠屏。

---

## Rust 架构

Rust 全量迁移已验收。后续主线是[全面切换 Rust 架构](docs/superpowers/plans/2026-12-28-raven-rust-cutover.md)，由 Rust 统一业务执行，Kotlin / Compose 负责界面与交互，Android 保留必要的平台桥接。

Android **Debug 和 Release 共用正式版 Kotlin / Jetpack Compose 界面**。首页、发现、搜索、鸦巢和我的沿用原有导航。Rust 核心通过统一的原生库提供业务逻辑、SQLite 和站点处理能力。

39 个活跃站点均有解析或路由在 Rust 执行。Rust 也负责公共匿名 HTTPS 流式读取、局域网投屏 TCP 与文件传输、数据库 v1 到 v20 原生建库与升级、偏好独立存储、全文检索、订阅合并和部分下载与播放调度。各模块的迁移范围和 Kotlin 剩余职责见[工程架构](docs/ARCHITECTURE.md)，历史真机数据见[性能记录](docs/PERFORMANCE.md)。

## [v1.3.2 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.3.2)

- WebView 验证与代理增强：同步 `System.getProperties()` 与 `ProxyController` 代理配置，放开第三方 Cookie、混合内容与正常校验跳转并增加 Chromium 低版本提示；新增 Hanime1 镜像切换（`hanimeone.me`）及 MissAV / ASMR-100 多镜像自动分流。
- 网络与诊断升级：新增可配置加密 DNS（AliDNS / DNSPod / Cloudflare）与实时测速、被动 302 域名轮换监控、Coil 失败响应不缓存、媒体 Referer 动态跟随镜像、近 10 分钟真实图源均耗、镜像延迟加权一键测速优选（含 `selectionRevision` 防覆盖）以及 Hanime1 备用媒体 CDN 切换。
- 阅读、听书与账号体验：拷贝漫画 / 拷贝轻小说新增 `/api/kb/web/login` 网页通道登录兜底与出口 IP 风控精准提示；轻小说听书新增免费内置 Edge 神经语音、前台 `MediaSession` 锁屏/耳机播控与拔耳机自动暂停；条漫与小说滚动阅读新增惯性刹停防误触；漫画详情页新增章节更新节奏时间线；播放器新增外部视频流播放器启动入口；问题反馈新增近期异常退出摘要，并补强设置页全局检索词典。
- 同步更新 39 站基础包与对应 Rust WASM 插件组件。

## [v1.3.1 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.3.1)

- 人机验证加固与保底机制：新增 Cloudflare 硬拦截（WAF 封禁）识别与切节点引导，修复验证通过后前台/后台会话门闩竞态，新增安全底部弹窗手动导入 `cf_clearance` 与可选 `User-Agent`，并让后台验证 WebView 接入系统静态 HTTP 代理。
- 修复 Hanime1 详情页 `<source data-src>` 视频流解析、漫蛙2 新主镜像 `www.mwli.cc` 跳转拦截、WNACG 阅读器 `p_enc` 反镜像编码解码（含 `photos-gallery` 回退）以及 BuonDua 详情页误抓页脚推荐缩略图的问题。
- 同步更新 39 站基础包与对应 Rust WASM 插件组件。

## [v1.3.0 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.3.0)

- 完成 Android 核心业务向统一 Rust 原生库的全面切换：数据库 v20 读写与迁移、偏好存储、HTTP/HTTPS 传输、39 站解析路由与核心调度统一由 Rust 执行。
- 新增 TLS 中间证书缓存与有界 AIA 补链，修复 HohoJ 主页封面图因 CDN 缺少中间证书而无法加载的问题。
- 修复 JavMenu 媒体域名白名单与播放域轮换，更新 JAV.GURU 的 VO 线路嵌入域。

## [v1.2.6 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.2.6)

- 移除所有站点首页的自动轮播和大图占位，打开首页即可看到账号入口、频道和作品列表。
- 调整手机和平板的首页布局，让首行内容避开顶部栏，恢复浏览位置时对准原来的作品。
- 站点暂时只返回推荐作品时，首页会将它们显示为普通卡片，避免页面空白。

## [v1.2.5 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.2.5)

- 作品详情页放大封面，标题移到封面下方，长标题可换行完整显示。
- 站点首页集中展示账号入口，移除继续观看和收听卡片。ASMR-100 登录后可直接查看收藏、听单和收听进度。
- 修复部分漫画和图集的图页预览不显示缩略图的问题，优化平板上的阅读和翻页体验。
- 在作品详情页点「已下载」，确认后即可单独删除这部作品的离线文件。
- 修复超分模型和引擎下载失败后立即重试无响应的问题。

## [v1.2.4 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.2.4)

- Android 10 及以上设备可通过签名插件更新站点解析器、公开频道和目录跳转。后续常见的页面改版、搜索和分页修复可单独下发。
- 修复部分视频站点列表空白、翻页重复和演员目录跳转问题，补充写真站点的人物、角色和热门分类。
- 修复部分漫画章节目录不完整、榜单及搜索异常，完善轻小说分榜和音频分类。
- 修复旧插件清单可能覆盖新版基础包的问题，保留历史收藏和下载记录的访问入口。

## [v1.2.3 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.2.3)

- 修复首页、发现偶发黑屏。即使本地浏览记录读取较慢，也会先显示已加载的内容，记录就绪后再恢复浏览位置。
- 搜索结果不再等待本地记录读取完成，减少页面空白等待。
- 优化音频下载续传。服务器忽略续传请求时会用完整响应替换旧片段，避免重复拼接。

## [v1.2.2 更新说明](https://github.com/ywclgl258/Raven/releases/tag/v1.2.2)

- 修复旧版本升级进入「鸦巢」闪退：老库经 `13 → 14` 历史迁移后，`media_tag_cache` 物理列序变为 `(site_id, media_id, tags_json, updated_at, authors_json)`，此前 Rust 查询使用 `SELECT *` 导致按固定下标映射抛出 `ClassCastException`。
- Rust SQL 查询全面显式列投影：将 `queries.rs` 中全部 32 张被查询表的 `SELECT *` / `p.*` / `d.*` 替换为严格对齐 v20 Schema 的显式列清单，保留 `SELECT COUNT(*)` 聚合查询。
- 补齐迁移回归测试：新增 Rust `20.json` 列清单强校验、v1→v2→v20 物理列序漂移查询测试，以及 Kotlin 端到端 JNI `RustNativeQueries` 映射回归测试。

## 核心能力

| 能力 | 说明 |
|---|---|
| **发现与搜索** | 按站点浏览分区与排行榜，支持指定多个来源同时搜索；切站面板按类型筛选、按站名或域名搜索，并可长按置顶常用站点。 |
| **视频播放器** | 画中画、手势调光/音量/快进、倍速、播放队列、A–B 循环、睡眠定时器、同清晰度自动换源和降画质确认，退出后回到上次播放进度。 |
| **阅读器** | 条漫、从左向右、从右向左、双页四种模式；连载漫画在条漫模式可预载下一话，持续向下阅读。 |
| **鸦巢与下载** | 收藏、稍后观看与本地内容统一管理；长按作品加入下载队列；支持导入本地视频、图片目录和 CBZ / ZIP 漫画包。 |
| **加密备份与同步** | 密码加密备份（可校验）、WebDAV 云同步（双向合并）、同一 Wi-Fi 下局域网自动发现设备的端到端加密同步；站点会话由设备端加密会话库单独管理。 |
| **隐私与安全** | 应用锁与防截屏（FLAG_SECURE）、无痕模式、隐私脱敏；官方网页登录隔离在独立 WebView，禁用 JS 桥接与本地文件访问。 |

---

## 支持的 39 个在线站点（+ 本地库）

开发版随包提供 39 个活跃站点的 WASM 组件和对应的本地平台站点基础包。从 v1.1.1 起，首次打开正式版需联网下载约 3.36 MiB 的站点基础包。APK 固定基础包的 SHA-256，校验通过后缓存在设备上。下载失败可以重试或先打开离线片库。Android 10 及以上还会获取经过双签名验证的独立站点更新包。[发布与维护](deploy/update-server/README.md#11-站点基础包)

| 类别 | 数量 | 站点列表 |
|---|---:|---|
| 视频 | 11 | R34Video · Hanime1 · Iwara（双媒体：视频 + 图集）· MissAV · Rou.video（PNG-HLS）· Pornhub · HohoJ · LeakGallery · JavMenu · JAV.GURU（AV）· Xasiat |
| 番剧 | 2 | 花子动漫 · MX动漫（支持分集、切换线路和原站播放）。花子动漫提供 Bangumi ID 时，可在已安装的 Animeko 中打开条目。 |
| 漫画 | 6 | E-Hentai · ExHentai（WebView 登录态门禁）· nhentai · Hitomi.la · WNACG · JMComic（镜像租约 + 条带还原） |
| 连载漫画 | 6 | 拷贝漫画（镜像 + API 列表）· 热辣漫画（HotManga 同源 API）· 漫蛙2（动态主机 + AES 图页）· 包子漫畫（多镜像 + 章节分页）· 嬉皮漫畫（双读图线路）· 瓜子漫画（章节图页直读） |
| 写真 / 图集 | 11 | 4KHD · Everia · 4KUP · GalleryEpic · CosplayTele（双媒体：图集 + Cossora AES HLS）· FoamGirl · XXCosplay · CosWives · CosBlay · BuonDua · PixiBB（写真和视频） |
| 音声 / ASMR | 1 | ASMR-100（音声专辑与在线 / 离线播放） |
| 轻小说 | 2 | 哔哩轻小说 · 拷贝轻小说（官方 3.1.1 签名通道、与拷贝漫画共享账号、分卷懒加载） |
| 本地库 | 1 | SAF 导入本地 CBZ / ZIP 漫画包、图片目录与视频文件，离线管理与阅读 |

> **冻结插件**　CosersLove 和 Cospie 仅用于已有收藏和下载记录。切站、跨站搜索和链接发现均已移除这两个站点。

---

## 下载与安装

| 渠道 | 链接 |
|---|---|
| **GitHub Release** | [最新版本 APK](https://github.com/ywclgl258/Raven/releases/latest) |
| **VPS 镜像** | [官网下载](https://ywclgl258.us.ci/#download) |
| **校验文件** | [SHA256SUMS.txt](https://github.com/ywclgl258/Raven/releases/latest/download/SHA256SUMS.txt) |

1. 下载 APK 后在 Android 设备上打开文件。
2. 系统提示时，在设置中允许当前浏览器或文件管理器安装该应用，再返回完成安装。
3. 已安装同签名的正式版时，直接覆盖升级即可保留本地资料；文件摘要请对照 SHA256SUMS.txt 核对。

---

## 快速构建（本地开发）

准备 JDK 17、Android SDK 37.1、Build Tools 36.0.0、[版本目录](gradle/libs.versions.toml)指定的 NDK、PowerShell 7 和 Rust 工具链。Windows 还需 MSVC x64 工具链。按[接手指南](docs/ONBOARDING.md)配置 `sdk.dir` 或 `ANDROID_HOME`，在仓库根目录执行以下命令。

```powershell
# 首次配置工具链
rustup target add wasm32-wasip2 aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked

# 构建 Debug APK
.\gradlew.bat :app:assembleDebug --no-daemon
```

默认 Debug 为 `arm64-v8a`、`armeabi-v7a` 和 `x86_64` 打包统一的 Rust 库。只需要 ARM64 时可用 `.\gradlew.bat :app:assembleDebug "-Praven.rustAbis=arm64-v8a"`。Gradle 按需准备原生库、UniFFI 绑定和站点组件。Android 的桥接与构建步骤见[原生核心说明](docs/v2/README.md)。现有 JVM 单测、Android 仪器测试、Lint 和本地门禁命令集中在[接手指南第 3 节](docs/ONBOARDING.md#3-常用命令速查表)。

---

## 工程概览

[默认开发构建](settings.gradle.kts)包含 21 个 Android 工程模块和原生桥接模块。

| 分组 | 模块 | 职责 |
|---|---|---|
| 应用 | :app | Debug 和 Release 使用同一个 Android 入口与 34 个类型安全的 Compose 导航目的地 |
| 原生桥 | :shared:core-bridge | 构建 Rust 单库、生成 UniFFI 绑定并暂存 WASM 插件，不含界面 |
| 站点插件 | :sites:video（13 个视频站点插件）/ :sites:comic（12 个漫画站点插件）/ :sites:gallery（11 个写真和图集站点插件）/ :sites:audio（1 个音声站点插件）/ :sites:novel（2 个轻小说站点插件） | 合计 39 个活跃 SitePlugin SPI 实现，由 VPS 分发，跨站公共协议与解析工具复用 :core:site-spi；基础包另带 2 个退役冻结插件（CosersLove、Cospie），只服务历史记录渲染 |
| 功能模块 | :feature:browse / :feature:library / :feature:player / :feature:reader / :feature:settings / :feature:widget | 发现、鸦巢下载、播放、阅读、设置与 Glance 桌面小组件 |
| 核心 | :core:model / :core:common / :core:site-spi / :core:security / :core:network / :core:database / :core:designsystem / :core:media | 领域模型、站点 SPI、加密会话库、OkHttp 连接池、Rust SQLite（兼容历史 Room 35 表，Schema v20）、设计系统令牌、Media3 播放与下载引擎 |
| 工具 | :tools:site-canary | 无登录态站点首页、搜索与详情可用性探测 |

核心依赖包括 Kotlin `2.4.21`、AGP `9.5.3`、Compose BOM `2026.11.01`、Room `2.8.5`（数据库回读测试）、Media3 `1.11.1`、Koin `4.2.2`、Coil 3 `3.6.3`、Glance `1.2.0`、DataStore `1.3.0`。源码含 4,062 处 JVM `@Test`（744 个文件）与 250 处 `androidTest` `@Test`（88 个文件）。注解统计范围为原 21 个模块，共享与桌面模块另计。Roborazzi 截图基线由各模块的 Gradle 测试源集引入。实际执行、跳过及通过情况以本地或 CI 测试报告为准。构建与发布版本来自 [release.properties](release.properties)。

---

## 文档索引

| 文档 | 定位 |
|---|---|
| [AGENTS.md](AGENTS.md) | 仓库协作与发布红线（Agent / IDE / CI 必读）：签名指纹锁定、包名边界、Debug/Release 隔离、强制验签清单 |
| [DESIGN_GUIDE.md](DESIGN_GUIDE.md) | 设计手册 v5.0（HarmonyOS 设计语言）：色彩、字阶、圆角、间隔、布局、沉浸光感、动效与红线 |
| [docs/DESIGN_RESOURCES.md](docs/DESIGN_RESOURCES.md) | 设计资源指南：HarmonyOS 官方资源入口、已引入字体资源与许可、更新流程 |
| [docs/ONBOARDING.md](docs/ONBOARDING.md) | 新开发者接手与日常开发指南（环境、AGP 9、API 37.1 红线、8 条代码红线） |
| [HANDOFF.md](HANDOFF.md) | 当前架构方向、验证结果和下一批工作 |
| [docs/superpowers/HANDOFF.md](docs/superpowers/HANDOFF.md) | Rust 迁移历史批次、原计划与证据索引 |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 系统架构与工程蓝图，含 Android 主工程 21 模块依赖图、共享模块、Koin 装配、加密备份与站点协议 |
| [docs/SITE_PLUGIN_GUIDE.md](docs/SITE_PLUGIN_GUIDE.md) | 39 站维护与新站接入：组合式 SitePlugin SPI 与可选能力、跨站工具、站点总表、排障与契约测试 |
| [docs/SIGNING.md](docs/SIGNING.md) | 正式版签名、备份、CI 注入与验签实操 |
| [docs/SITE_CHANNELS.md](docs/SITE_CHANNELS.md) | 39 站频道与能力速查：各原生站点的「本站频道」、目录索引与支持能力对应说明 |
| [39 站本地验收记录](docs/archive/RAVEN_39_VALIDATION.md) | 各站路径、回归用例、账号和原站操作的验证边界 |
| [docs/DATA_MEDIA_SECURITY.md](docs/DATA_MEDIA_SECURITY.md) | 数据、媒体内核、加密备份与更新器 |

---

## 已知限制

以下能力经评估后暂不提供，避免以半成品或破坏性改造交付：

- **界面语言**：当前仅中文单语，未接入完整 i18n 资源抽取；部分字符串仍为内联中文。
- **投屏**：仅支持局域网 DLNA（含暂停、拖动、音量与进度读取），不引入 Google Cast SDK，保持应用零 GMS 依赖。
- **电视 / Android Auto / Wear**：未提供专用自适应界面与清单声明。
- **评论互动**：仅拷贝漫画、拷贝轻小说等站点支持在已登录态下发表评论、回复与单话吐槽，其余站点均为只读抓取，仅展示评论。
- **小说导出**：支持 TXT 导出；EPUB 需要额外容器与 XHTML 生成，暂未实现。
- **音频均衡器**：仅提供 LoudnessEnhancer 音量增强，不提供多段均衡器。
- **小说批注**：已支持书内搜索、命中高亮与跳转；划线笔记尚未实现。
- **桌面小组件**：Glance 小组件提供快捷入口，暂不展示继续观看缩略图。

---

## 发布红线（节选自 AGENTS.md）

- 正式版 APK / AAB 必须且只能通过仓库 Gradle Wrapper 构建：`.\gradlew.bat :app:validateReleaseSigning :app:assembleRelease --no-daemon`
- 签名配置来自仓库外部 RAVEN_SIGNING_HOME（或 %USERPROFILE%\.raven\signing\signing.properties），signing.properties 与 Keystore **严禁进入 Git 仓库**
- 发布证书 SHA-256 锁定为 1F9407377D2D3AB5C04527CF6E587F0B789BA8B971D60AD8F99360D05CA52F3A（CN=Raven，RSA 4096，PKCS12）
- 每次正式发布必须严格递增 versionCode 并更新 versionName；Debug 包名 com.raven.app.debug 严禁作为正式版交付
- 正式 APK 发布前必须执行 apksigner verify（v2 / v3 + 强制 API 23 的 v1），证书摘要、包名与版本号三项核对通过后方可交付；发布后必须同步官网与 VPS 更新通道

---

## 许可证

本项目基于 [MIT 许可证](LICENSE) 开源。

Copyright (c) 2026 Raven Contributors
