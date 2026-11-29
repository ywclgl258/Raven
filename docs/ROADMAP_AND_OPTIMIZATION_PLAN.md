# Raven（渡鸦）项目深度调研、新功能规划、演进路线图与专项优化方案

> **调研基线日期**：2026-11-29  
> **源码基准**：`versionName = 0.9.6` / `versionCode = 19`（[release.properties](file:///d:/Raven/release.properties)，commit `ff11132`）  
> **适用范围**：`d:\Raven` 全仓 17 个业务模块、`build-logic` 与 `deploy/` 运维生态  
> **关联文档**：[AGENTS.md](file:///d:/Raven/AGENTS.md) · [ARCHITECTURE.md](file:///d:/Raven/docs/ARCHITECTURE.md) · [DESIGN_AND_UI_GUIDE.md](file:///d:/Raven/docs/DESIGN_AND_UI_GUIDE.md) · [SITE_PLUGIN_GUIDE.md](file:///d:/Raven/docs/SITE_PLUGIN_GUIDE.md) · [DATA_MEDIA_SECURITY.md](file:///d:/Raven/docs/DATA_MEDIA_SECURITY.md) · [HARMONYOS_SKIN_PLAN.md](file:///d:/Raven/docs/HARMONYOS_SKIN_PLAN.md) · [DEAD_CODE_AUDIT.md](file:///d:/Raven/DEAD_CODE_AUDIT.md)

---

## 1. 核心结论与战略定位（Executive Summary）

**Raven（渡鸦）已经完成了从旧版单模块单体应用（R34V）向 17 模块 Clean Architecture 的现代化重建，当前正处于 `v0.9.6 -> v1.0.0` 正式里程碑的收口期。**

从代码实测来看，项目底层工程底座已经非常扎实：
- **架构边界清晰**：Pure JVM 站点 SPI（`:core:model` / `:core:common` / `:core:site-spi`）与 3 个 Pure JVM 站点模块彻底解耦，13 个 Koin 模块显式装配，全局无 `SiteRegistry.current` 可变状态，业务层无跨站 `when (siteId)`。
- **数据与安全可靠**：Room v8 24 张表全响应式驱动、Preferences DataStore 统一配置、`SessionVault` / `WebDavCredentialStore` 基于 `AndroidKeyStore` AES-256-GCM 加密、`RVNBK01` 兼容旧版 `R34VBK01` 原子恢复、`LanSync` 局域网自动发现与加密同步已具备雏形。
- **多媒体与生态完整**：Media3 播放与 4 重 `SimpleCache` 隔离、4 模式漫画/写真阅读器、双引擎下载与双存储根迁移、官网 + VPS 更新通道 + 反馈后台 + QQ Bot 远程开发桥接已全线贯通。

因此，下一阶段研发的**核心矛盾不再是“搭建基础框架”**，而是聚焦以下四条战略主线：

1. **体验纵深闭环**：打通局域网投屏中继代理、Media3 真后台音频服务、连载追更与 WebDAV 自动同步闭环、阅读器滤镜/自动白边裁切/拖动缩略图预览等“最后一公里”体验断点。
2. **站点长期韧性**：针对 24 个外部站点易改版、易封锁域名的客观风险，建设“签名镜像清单热更新 + 定时 Canary 实网巡检 + 反馈后台自动告警”运维闭环。
3. **热点与视觉债务清零**：拆分剩余 5 个超 1,200 行核心大类（重点解耦 1,937 行的 `PlayerViewModel`），清零 `:feature:*` 剩余 100 处裸 Material 3 按钮，建立 Baseline Profile 与 Detekt/红线静态门禁。
4. **多端协作与系统级生态**：升级 `LanSync` 支持局域网离线漫画/视频加密快传，引入 Room v9 FTS 全局秒级检索与端侧推荐调权，补齐 App Shortcuts 与平板/桌面键鼠体验，并同步修正文档基线漂移。

---

## 2. 项目现状全量盘点（精确基线 + 实证短板）

### 2.1 精确源码静态基线

以下数据直接来自 `scripts/audit-stats.ps1`、源码文件与正则扫描实测结果：

| 维度 | 实测基线 | 依据 / 说明 |
|---|---|---|
| **版本与工具链** | `0.9.6` / `versionCode = 19`；Gradle `9.1.0` / AGP `9.0.1` / Kotlin `2.3.21` / KSP `2.3.14` / `compileSdk = 36` / `minSdk = 24` / JDK 17 | [release.properties](file:///d:/Raven/release.properties)、[libs.versions.toml](file:///d:/Raven/gradle/libs.versions.toml) |
| **模块与代码规模** | **17 业务模块** + `build-logic`（`raven.android.library` / `raven.compose.library`）；**513 个 `.kt` 文件 / 186,568 行**（含测试）；**13 个 Koin 模块** | `scripts/audit-stats.ps1` |
| **模块体量 Top 5** | `:feature:library`（47 文件 / 23,198 行）、`:feature:settings`（48 / 20,296）、`:feature:browse`（43 / 19,740）、`:feature:reader`（39 / 16,377）、`:core:media`（44 / 15,808） | `scripts/audit-stats.ps1` |
| **站点生态覆盖** | **24 在线站**：视频 7（`hanime1`、`r34v`、`iwara`、`missav`、`jable`、`rouvideo`、`pornhub`）、漫画 6（`ehentai`、`exhentai`、`nhentai`、`hitomi`、`wnacg`、`jmcomic`）、连载 6（`mangacopy`、`relamanhua`、`manwa2`、`baozimh`、`hipmh`、`guazimanhua`）、写真 5（`4khd`、`everia`、`4kup`、`galleryepic`、`cosplaytele`）；另有 `local` + 7 退役占位（`kbj`、`kbjfree`、`netflav`、`hdoujin`、`mh160`、`mycomic`、`vomic`） | [SiteModels.kt](file:///d:/Raven/core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt#L38-L118) |
| **持久化与路由** | **24 张 Room 表**（Schema v8，7 段迁移 `MIGRATION_1_2`..`MIGRATION_7_8`，导出 8 份 Schema JSON）、**14 个领域仓储**、**43 个固定 + 2 类动态 DataStore Key**、**30 个路由类型 / 29 个已注册目的地** | `scripts/audit-stats.ps1`、[RavenDatabase.kt](file:///d:/Raven/core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabase.kt#L61-L120) |
| **测试覆盖与 CI** | **713 处 JVM `@Test`**（126 文件）+ **27 处 `androidTest`**（6 文件）；GitHub Actions 双 Job（单测/Lint/编译 + API 34 模拟器仪器测试） | `scripts/audit-stats.ps1`、[ci.yml](file:///d:/Raven/.github/workflows/ci.yml) |
| **代码卫生指标** | `:feature:*` 硬编码 `Color(0x...)` = **0**；裸 `AlertDialog(` = **0**；`src/main` `@Deprecated` = **0**；`TODO/FIXME` = **0** | 全仓正则扫描 |
| **外围运维生态** | 静态官网（`deploy/website`）、Nginx+Python 原子验签更新通道（`deploy/update-server`）、双端脱敏反馈服务端（`deploy/feedback-server`）、QQ Bot 远程触发桥接（`deploy/qqbot-bridge`） | `deploy/` 目录 |

### 2.2 五大实证短板与隐性技术债

1. **核心热点大类职责仍过重**
   - `audit-stats.ps1` 检出 **5 个超过 1,200 行的文件**：
     - [PlayerViewModel.kt](file:///d:/Raven/feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt#L138-L160)（1,937 行，主构造函数注入 **21 个参数**，混杂详情拉取、队列管理、书签、标签操作、投屏、睡眠定时、倍速/手势状态与相似推荐）
     - [ReaderViewModel.kt](file:///d:/Raven/feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewModel.kt#L83-L101)（1,414 行，仍耦合连载章节匹配、队列推进、三级偏好覆盖与进度保存）
     - `PlayerViewModelTest.kt`（1,245 行，随 `PlayerViewModel` 膨胀而耦合）
     - [PlayerSessionController.kt](file:///d:/Raven/core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSessionController.kt#L140-L150)（1,240 行，同时管理 ExoPlayer 状态机、MediaSource 构造、轨道切换、A-B 循环与 MediaSession）
     - [MangacopySitePlugin.kt](file:///d:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/MangacopySitePlugin.kt)（1,210 行，三层容灾协议与 `210` 错误处理集中于单文件）
   - 另有 10+ 个 1,000–1,200 行次热点文件（如 `GalleryPageRepository.kt` 1,200 行、`ShelfDetailScreen.kt` 1,149 行、`PlayerControlsOverlay.kt` 1,132 行、`GalleryDetailViewModel.kt` 1,114 行、`SettingsScreen.kt` 1,097 行、`EhSharedEngine.kt` 1,086 行、`WordPressPhotoEngine.kt` 1,086 行、`SearchViewModel.kt` 1,083 行、`IwaraSitePlugin.kt` 1,081 行、`LanSyncEngine.kt` 1,081 行、`SiteSwitcherSheet.kt` 1,041 行、`HitomiSitePlugin.kt` 1,017 行）。

2. **设计系统收口尚留尾巴**
   - 尽管色彩（`Color(0x...)` = 0）和弹窗（裸 `AlertDialog` = 0）已严格收口，但 `feature/` 下仍残留 **100 处裸 Material 3 `Button` / `OutlinedButton` / `TextButton`**（`:feature:library` 43 处、`:feature:browse` 21 处、`:feature:reader` 17 处、`:feature:player` 12 处、`:feature:settings` 7 处），尚未完全切换至 [HARMONYOS_SKIN_PLAN.md](file:///d:/Raven/docs/HARMONYOS_SKIN_PLAN.md#L89-L115) 规定的 `RavenButton` 家族。

3. **后台任务与系统级媒体集成存在断点**
   - [RavenBackgroundMaintenanceWorker.kt](file:///d:/Raven/app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt#L32-L61) 当前每 12 小时仅做标签订阅同步、收件箱裁剪与临时文件清理：
     - 未接入 `series_follows` 连载追更后台同步；
     - 未接入 `WebDavSyncClient`（仅支持手动同步或设置页操作，未形成定时云同步闭环）；
     - 未配置 `Constraints(requiredNetworkType = NetworkType.CONNECTED)`，离线调度无意义空跑；
     - 无隐私安全的新更新系统通知推送。
   - [AndroidManifest.xml](file:///d:/Raven/app/src/main/AndroidManifest.xml#L5-L22) 未声明 `FOREGROUND_SERVICE_MEDIA_PLAYBACK` 与 Media3 `MediaSessionService`，当前 `background_audio_playback` 开启后仅靠普通 `PlayerActivity` 后台引擎维持，息屏或系统内存紧张时易被回收 `[INFERENCE]`；同时缺少 App Shortcuts 快捷入口。

4. **关键多媒体能力的“最后一公里”缺口**
   - **LAN 投屏局限**：[LanCastManager.kt](file:///d:/Raven/core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastManager.kt#L39-L51) 直接把视频 URL 塞入 DLNA `SetAVTransportURI`，导致**本地导入视频、已下载离线缓存（`DownloadCaches`）、需站点 Referer/UA 防盗链的流**以及 **`rou.video` PNG-HLS 封装流**无法被电视/机顶盒直接拉取 `[INFERENCE]`。
   - **拖动缩略图局限**：[LocalSeekPreviewDecoder.kt](file:///d:/Raven/core/media/src/main/kotlin/com/raven/app/core/media/playback/LocalSeekPreviewDecoder.kt#L20-L26) 仅支持本地文件与离线 MP4，未接管在线站点已解析出的 VTT 缩略图（如 `rou.video` 已解析 `thumbVTTUrl`）与离线 HLS。
   - **阅读器细节**：缺少实时色彩滤镜/护眼模式、自动白边裁切、底部滑块拖动时的页码缩略图浮窗（[audit-app-ux.md](file:///d:/Raven/docs/audit-app-ux.md#L200) 遗留痛点）以及条漫连载章节触底无缝衔接。

5. **工程门禁与文档基线漂移**
   - 工程门禁方面：尚未配置自定义 `baseline-prof.txt`（仅依赖上游 AAR 合并基础配置）、未接入 Detekt/ktlint（[DEAD_CODE_AUDIT.md](file:///d:/Raven/DEAD_CODE_AUDIT.md#L54) 已建议）、CI 未覆盖 R8 Release 混淆校验任务、缺少 Compose 截图回归测试（`androidTest` 仅 27 个）。
   - 文档基线漂移（源码实测核对）：
     - [AGENTS.md](file:///d:/Raven/AGENTS.md#L11) 仍标 `0.9.5 / versionCode = 18`（源码已升级为 `0.9.6 / 19`）。
     - [README.md](file:///d:/Raven/README.md#L74-L77) 与 [ARCHITECTURE.md](file:///d:/Raven/docs/ARCHITECTURE.md#L109-L111) 仍列有已退役站 `HDoujin`/`mh160`/`mycomic`，漏列 `relamanhua`/`manwa2`/`baozimh`（且写了漫画 7 + 连载 5，实际为 6 + 6）。
     - [SITE_PLUGIN_GUIDE.md](file:///d:/Raven/docs/SITE_PLUGIN_GUIDE.md#L144) 第 3 章标题写“全部 25 个在线站点”，而 `SiteId.ALL_LIVE` 为 24 站。
     - [DATA_MEDIA_SECURITY.md](file:///d:/Raven/docs/DATA_MEDIA_SECURITY.md#L29-L32) §1.1 仍写 21 张表 / Schema v7、§1.2 写 13 个仓储，与 §1.4 的 Schema v8 及 `RavenDatabase.kt`（24 表 / 14 仓储）不一致。

---

## 3. 高价值新功能详细设计方案（12 项核心提案）

> 所有提案均严格遵守 Raven 工程红线：**Obsidian `#09090B` + Crimson `#FF4D58`、禁止跨模块 `when (siteId)`、禁止自动播放自动全屏、禁止凭据泄露至 CDN/更新器/镜像配置、禁止收录强登录站点、新 `Regex` 转义字面量 `}`/`]`。**

### 3.1 播放与投屏体验升级

#### F1：LAN 投屏本地 HTTP 中继代理（`LanCastHttpProxy`）
- **痛点**：现有 DLNA 投屏仅转发原始远程 URL，本地导入视频、Media3 离线下载缓存、防盗链媒体与 `rou.video` PNG-HLS 均无法在电视端起播 `[INFERENCE]`。
- **涉及模块与类**：`:core:media`（`cast/LanCastHttpProxy.kt`、`cast/LanCastManager.kt`、`playback/DownloadCaches.kt`、`playback/MediaTransportDataSourceFactory.kt`）、`:feature:player`（`PlayerCastController.kt`）。
- **核心设计**：
  - 在投屏发起时启动嵌入式轻量 HTTP/1.1 ServerSocket 代理，绑定本机局域网 RFC1918 IPv4 接口（非 `0.0.0.0` 公开暴露，仅同网段可达）+ 随机端口 + 一次性 128-bit 随机路径 Token（如 `http://192.168.1.x:<port>/stream/<token>/media`）。
  - 内部通过统一 `DataSource` 桥接：
    - 离线/本地 MP4：直接读取 `DownloadCaches` 或 SAF/私有文件并完整响应 HTTP `206 Partial Content`（`Range` 拖动支持）。
    - 防盗链/封装在线流（含 `rou.video` PNG `roUd` 拆壳）：经 `MediaTransportDataSourceFactory` 透明附带非凭据 `Referer`/`UA` 与拆壳字节流；若为 `.m3u8` 主清单或分片清单，动态重写内部子分片 URI 为同会话代理路径。
- **安全与红线约束**：
  - Token 校验严格采用常量时间比对，拒绝任意路径遍历与非 RFC1918 来源 IP 请求。
  - **绝不向代理响应头或上游 CDN 透传 `Cookie` / `Authorization`**。
  - 投屏结束、切集或 `PlayerActivity` 销毁时立即关闭 ServerSocket 并销毁 Token。
- **验收标准**：离线 MP4、本地导入视频、防盗链站（如 `hanime1`）与 `rou.video` HLS 均可在局域网 DLNA 接收端正常起播与进度拖动，停止投屏后端口在 1 秒内释放。

#### F2：真后台音频与系统媒体控制（`RavenPlaybackService`）
- **痛点**：设置项已提供 `background_audio_playback`，但缺少独立 `MediaSessionService`，切后台/息屏长播放依赖 Activity 生命周期，缺少系统锁屏媒体卡片与蓝牙耳机规范接管 `[INFERENCE]`。
- **涉及模块与类**：`:core:media`（`playback/RavenPlaybackService.kt`、`playback/PlayerSessionController.kt`）、`:app`（`AndroidManifest.xml`、`PlayerActivity.kt`）。
- **核心设计**：
  - 新增继承自 Media3 `MediaSessionService` 的 `RavenPlaybackService`，Manifest 声明 `android:exported="false"` 与 `android:foregroundServiceType="mediaPlayback"`（补全 `FOREGROUND_SERVICE_MEDIA_PLAYBACK` 权限）。
  - 仅在用户开启 `background_audio_playback` 且正在播放视频切入后台（非 PiP 场景）时，由 `PlayerActivity` / `PlayerSessionController` 绑定并启动前台通知；关闭该开关时按现有逻辑后台自动暂停。
  - 通知栏隐私保护：当 `app_lock_enabled` 或 `incognito_mode` 开启时，媒体通知标题与封面自动脱敏（显示为“正在播放媒体”与默认图标）。
- **安全与红线约束**：
  - 退出后台音频恢复前台时，**严禁触发自动全屏**（继续严守 `!target.autoplay && prefs.autoFullscreen`）。
  - 处理 `AUDIOFOCUS_LOSS_TRANSIENT` 与拔出耳机/断开蓝牙 `ACTION_AUDIO_BECOMING_NOISY` 自动暂停。
- **验收标准**：开启后台音频后熄屏连续播放 30 分钟不被系统回收；锁屏界面与蓝牙耳机播停/快进退控制正常；隐私锁开启时锁屏通知不泄露封面与片名。

#### F3：全场景拖动缩略图预览（`SeekPreviewController` + WebVTT Sprite）
- **痛点**：当前拖动进度条仅本地文件和完整离线 MP4 能看到缩略帧预览，在线视频与离线 HLS 仅显示时间戳。
- **涉及模块与类**：`:core:model`（`VideoDetail` 新增可选 `seekPreviewVttUrl: String? = null`）、`:core:site-spi`（`WebVttSpriteParser`）、`:core:media`（`playback/SeekPreviewController.kt`、`LocalSeekPreviewDecoder.kt`）、`:feature:player`（`PlayerControlsOverlay.kt`）。
- **核心设计**：
  - 在 `:core:site-spi` 新增纯 Kotlin `WebVttSpriteParser`，解析标准 WebVTT 时间轴与雪碧图 `#xywh=x,y,w,h` 坐标。
  - 首先对接已提取出 `thumbVTTUrl` 的站点（如 `RouvideoSitePlugin`），其余支持 VTT 的站点按统一字段逐步接入；`SeekPreviewController` 按“本地/离线 MP4 帧解码 -> 在线 WebVTT 雪碧图裁切 -> 无预览回退纯时间胶囊”优先级调度。
  - 缓存雪碧图切块不超过 12 帧内存 LRU，复用 Coil `ImageLoader`（不破坏站点分区隔离与 Referer）。
- **验收标准**：`rou.video` 在线视频与本地/离线 MP4 拖动进度条时均能流畅显示 160×90 预览小窗；未提供 VTT 的在线站点零多余网络请求。

---

### 3.2 沉浸式阅读器专业化升级

#### F4：阅读器色彩滤镜与护眼调节
- **痛点**：夜间或长时间阅读黑白漫画/高饱和写真时，仅靠屏幕亮度难以缓解视觉疲劳。
- **涉及模块与类**：`:core:model`（`ReaderPreferences` 扩展滤镜枚举 `NONE` / `WARM_EYE_CARE` / `GRAYSCALE` / `INVERT` 与强度参数）、`:core:database`（`reader_preferences` 表新增列，纳入 Room v9 迁移）、`:feature:reader`（`ReaderPageCanvas.kt`、`ReaderSettingsSheets.kt`）。
- **核心设计**：
  - 在 Compose `Image` / `Canvas` 绘制阶段通过 GPU `ColorFilter.colorMatrix(ColorMatrix(...))` 应用色彩矩阵，**零额外 Bitmap 内存拷贝**。
  - 支持沿用既有三级偏好体系（全局 `*` → 分站 `<siteId>` → 单本 `<siteId, mediaId>`）。
- **验收标准**：切换滤镜即时生效、不重新解码图片、内存占用无波动；阅读设置支持一键恢复来源默认。

#### F5：自动白边裁切（Auto-Trim Margins）
- **痛点**：扫描版单行本/杂志常带大面积黑/白扫描边距，当前仅支持 0–20% 四边等比例手动裁边，不够贴合页面内容。
- **涉及模块与类**：`:core:media`（`reader/AutoMarginDetector.kt`）、`:core:model` / `:core:database`（`ReaderPreferences.autoTrimMargins: Boolean`）、`:feature:reader`（`ReaderViewModel.kt`、`ReaderPageCanvas.kt`）。
- **核心设计**：
  - 在 `ReaderBuffer` 解码完成当前页后，于后台低优先级线程对边缘按步长（如每 8px 采样 1 次）检测近似纯白/纯黑边界，输出归一化裁剪矩形 `NormalizedCropRect(left, top, right, bottom)`（最大裁切上限钳制在 22%，防止把极简构图整页裁没）。
  - 仅作用于 `ReaderGeometry` 视图矩阵展示，**绝不修改磁盘缓存原图**，与 `ReaderFit` 完美兼容。
- **验收标准**：纯 Kotlin/JVM 单元测试覆盖白边/黑边/彩图边缘样本；启用后漫画有效画面屏占比提升且翻页无闪烁。

#### F6：阅读器拖动进度条实时缩略图浮窗
- **痛点**：在百页以上的长篇漫画中拖动底部阅读进度条时仅见数字页码，难以精准定位目标场景（[audit-app-ux.md](file:///d:/Raven/docs/audit-app-ux.md#L200) 已记录该体验缺口）。
- **涉及模块与类**：`:feature:reader`（`ReaderControls.kt`、`ReaderViewModel.kt`）、`:core:designsystem`（毛玻璃预览胶囊样式）。
- **核心设计**：
  - 拖动底部 Slider 时在滑块上方浮现毛玻璃预览卡片（`tnum` 页码 + 百分比 + 缩略图）。
  - 缩略图仅优先命中 `ReaderBuffer` 内存缓存或 `GalleryPageRepository` 已落盘页的降采样位图（以及本地/离线页）；未缓存页显示紧凑骨架占位并节流 180ms 才触发轻预拉，避免快速划过 100 页时触发风暴请求或站点 429 限流。
- **验收标准**：已缓存/离线页拖动滑块 50ms 内出图；快速划过全书时不引发 `HostPacer` 拥塞或内存溢出。

#### F7：连载漫画章节无缝衔接与下一话预热
- **痛点**：连载漫画看完一话后需点击“下一话”按钮才能跳转，条漫连读沉浸感被打断。
- **涉及模块与类**：`:feature:reader`（`ReaderViewModel.kt`、`ReaderSerialChapterController.kt`、`ReaderPageCanvas.kt`）、`:core:database`（`series_follows`）。
- **核心设计**：
  - 当阅读连载漫画（`MediaKind.SERIAL_COMIC` 或带多章节列表的 `JMComic`）接近当前话末页（倒数第 3 页）时，在后台静默预解析下一话页表与首 3 页直链。
  - 条漫模式下触底继续上拉超过阈值（带清晰提示胶囊“继续上拉进入下一话：第 N 话”），松手后自动触发原位替换跳转（`popUpTo<Reader>(inclusive = true)`）并自动标记上一话为已读、更新 `series_follows`。
- **验收标准**：条漫连读可连续跨 3 话不断流，返回栈不堆叠多个 `Reader` 页面，`reading_progress` 与 `series_follows` 准确记录每话状态。

---

### 3.3 个人片库智能化与多设备协作闭环

#### F8：后台同步闭环（连载追更 + WebDAV 自动同步 + 隐私安全通知）
- **痛点**：现有 `RavenBackgroundMaintenanceWorker` 只检查标签订阅，连载追更（`series_follows`）与 WebDAV 自动云备份均未在后台自动流转。
- **涉及模块与类**：`:app`（`RavenBackgroundMaintenanceWorker.kt`）、`:feature:library`（新增 `SeriesFollowSyncRunner`）、`:feature:settings`（`WebDavSyncClient.kt`）、`:core:security`（`WebDavCredentialStore.kt`）。
- **核心设计**：
  - 为 `RavenBackgroundMaintenanceWorker` 增加 `Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()`。
  - 执行顺序：
    1. 标签订阅 + 保存搜索同步（已有）
    2. 连载追更检查（新增 `SeriesFollowSyncRunner`，按站点 `HostPacer` 限速并发 `<= 2` 检查新章节并写入 `update_inbox`）
    3. 若 `WebDavCredentialStore` 配置了自动同步且满足网络条件，执行增量备份导出并推送至 WebDAV（失败记录退避状态，不覆盖远端较新快照，冲突时在设置页提示人工预览合并）
    4. 裁剪 `update_inbox` 与临时缓存（已有）
  - 新增隐私安全通知通道 `raven-updates`：仅当新未读数 `> 0` 且用户开启更新通知时推送摘要；**开启应用锁或无痕模式时通知文案强制脱敏（不出现任何作品标题、标签或封面）**。
- **验收标准**：离线状态下 WorkManager 不唤醒空转；连载新章节更新能进入 `GlobalInbox`；开启应用锁时通知栏零敏感内容露出。

#### F9：Room v9 FTS 全局秒级检索 + 端侧推荐画像升级
- **痛点**：跨站搜索针对的是在线站点，而本地个人库（数千条收藏、历史、片单、书签备注、下载与本地书）随用户长期使用增长后，线性内存过滤变慢且无法按译名/备注模糊秒查。
- **涉及模块与类**：`:core:database`（`RavenDatabase.kt` 升级至 `SCHEMA_VERSION = 9`、`MIGRATION_8_9`、新增 `@Fts4` 虚拟表与 `LibraryFtsDao`、`LikeRecommendationEngine.kt`）、`:feature:library`。
- **核心设计**：
  - **Room v9 FTS4**：新增 `library_search_fts`（选用 FTS4 以原生兼容 `minSdk = 24`）索引作品标题、作者、片单名、书签备注与中文标签译名，配合 `DatabaseTransactionRunner` 在写入或 `MIGRATION_8_9` 时完成全量索引建表与触发器/仓储同步。
  - **端侧推荐画像升级**：在“资料库 / 发现”提供可选的「端侧口味画像」卡片，展示 `LikeRecommendationEngine` 计算出的 Top 标签与权重，支持用户“负向屏蔽/降低某标签权重”，全部运算在本地完成，**零数据上传**。
- **验收标准**：通过 `:core:database:connectedDebugAndroidTest` 验证 `v1..v8 -> v9` 全链迁移；万级记录全文检索耗时 `< 50ms` `[INFERENCE]`。
- **本地验证**：API 34 模拟器通过 v1–v8 到 v9 的全链迁移及新装索引测试。以 10,000 条片单记录和 15 次热查询测得，英文多词前缀搜索中位数 5.97 ms、最大值 9.86 ms，中文词内搜索中位数 5.44 ms、最大值 6.28 ms。计时涵盖 Room 查询及结果映射。

#### F10：`LanSync` 二期：差异预览与局域网离线媒体加密快传
- **痛点**：[LanSyncEngine.kt](file:///d:/Raven/feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt) 已跑通设备发现与库快照（进度/收藏/片单）加密同步，但手机已下载的几 GB 漫画/视频在平板上仍需重新从限流站点缓慢下载。
- **涉及模块与类**：`:feature:settings`（`lansync/LanSyncProtocol.kt`、`LanSyncEngine.kt`、`LanSyncViewModel.kt`）、`:core:media`（`storage/StorageRootManager.kt`、`download/DownloadCoordinator.kt`、`reader/GalleryExporter.kt`）。
- **核心设计**：
  - 在既有 `LanSyncProtocol` 的 PIN/信任配对与 AES-256-GCM AAD 帧加密信道基础上，新增两项能力：
    1. **同步前差异统计**：拉取预览时精确对比本地库，显示“新增 N 条收藏 / 进度更新 M 条 / 新增 P 个片单”。
    2. **离线媒体加密分块传输（`LanSyncMode.MEDIA_TRANSFER`）**：发送端列出已完成下载的图集与离线视频清单，接收端勾选后按 1 MiB 分块（逐块 AES-GCM 加密 + 整包 SHA-256 校验 + 断点续传）写入目标机 `StorageRootManager` 对应目录并写入 `DiskSidecarRecord` 与 `download_items`。
- **安全与红线约束**：严禁通过 `LanSync` 同步 `SessionVault` Cookie、JWT、WebDAV 凭据或加密密钥。
- **验收标准**：手机到平板局域网加密传书（含 `JMComic` 已还原页或原始图片）传输后可直接在离线阅读器打开，SHA-256 校验 100% 一致。

---

### 3.4 站点韧性与系统级生态

#### F11：签名远端镜像清单热更新（Signed Remote Mirror Config）
- **痛点**：`missav`、`jmcomic`、`mangacopy`、`relamanhua`、`manwa2`、`baozimh` 等站点高频更换可用镜像域名；当前域名写死在 Kotlin 源码中，每次上游换域必须发新 APK。
- **涉及模块与类**：`deploy/update-server/`、`:core:site-spi`（`MirrorLeaseRouter.kt`）、`:core:network` / `:feature:settings`（新增 `RemoteMirrorConfigSyncer`）、`:core:security`（签名验签器）。
- **核心设计**：
  - 复用 `deploy/update-server` 发布通道，托管一份静态 `mirrors.json` 与对应非对称签名 `mirrors.json.sig`（客户端内嵌只读公钥验签）。
  - `mirrors.json` **仅允许声明纯数据**：`schemaVersion`、`publishedAt`、`entries: Map<SiteId, MirrorPatch(hosts, apiHosts, disabledReason?)>`，**绝不包含正则、CSS 选择器、JS 脚本或可执行规则**。
  - 客户端在空闲阶段最多每 12 小时拉取一次（遵循 `HostPacer` 与 ETag 缓存），验签通过且所有域名均满足 HTTPS 格式校验后写入 DataStore overlay，热注入 `MirrorLeaseRouter`；任何验签/格式失败 **fail-closed 丢弃并回退内置默认镜像**。
- **安全与红线约束**：严禁向 `mirrors.json` 请求附带任何站点 Cookie 或设备隐私标识；禁止覆盖站点的 `authProvider` 登录域或证书校验策略。
- **验收标准**：篡改 `mirrors.json` 任意 1 字节即验签失败拒绝生效；有效更新可在无需更新 APK 的情况下使 `MirrorLeaseRouter` 优先探测新镜像。

#### F12：24 站定时 Canary 巡检 + 存储空间体检 + App Shortcuts / 宽屏键鼠
- **子项 A — 24 站定时 Canary 健康巡检**：
  - 在 `.github/workflows/` 或 VPS 新增独立定时工作流（如每日 1 次），复用 Pure JVM `:sites:video` / `:sites:comic` / `:sites:gallery` 插件对 24 个站点发起轻量公开页面探活（首页 + 搜索 + 1 条详情），输出各站响应耗时、HTTP 状态码与 `SiteException` 类型。
  - 发现连续故障站点时，通过现有 `deploy/qqbot-bridge` 或 `deploy/feedback-server` 自动生成待修复工单，不阻塞日常 PR CI。
- **子项 B — 存储空间体检页（`:feature:settings` / `:feature:library`）**：
  - 新增统一存储可视化拆解页，分别统计：已下载视频（`videoCacheDir`）、已下载图集（`galleryDownloads`）、本地导入库、阅读磁盘缓存（256 MiB 上限）、Coil 封面磁盘缓存（64 MiB）、流式与 Seek 缓存（512 + 64 + 32 MiB）、诊断日志占用，支持按类别或按“已看完超 30 天缓存”一键清理。
- **子项 C — App Shortcuts 与平板/桌面键鼠体验**：
  - 注册静态 + 动态 App Shortcuts（长按桌面图标直达「继续观看/阅读」「跨站搜索」「离线下载」「无痕模式开关」）。
  - 补全外接键盘快捷键（播放器：`Space` 播停、`Left/Right` 快退进、`Up/Down` 音量、`F` 全屏、`M` 静音、`[`/`]` 调倍速；阅读器：`Left/Right/PageUp/PageDown/Space` 翻页、`+`/`-` 缩放）与 `>= 840dp` 宽屏下的探索/资料库/设置 List-Detail 双栏布局。

---

## 4. 架构重构专项优化方案

### 4.1 四大超长热点文件拆分方案

| 目标文件 | 当前体量 | 核心问题 | 目标拆分结构 | 预期收益 |
|---|---|---|---|---|
| [PlayerViewModel.kt](file:///d:/Raven/feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt) | 1,937 行 / 21 个构造参数 | 详情加载、队列、7 个个人库仓储、进度与定时状态全部揉在一个 ViewModel 中 | 拆出 3 个纯协程协作者：<br>1. `PlayerMediaLoader`（详情解析、离线/本地兜底、过期流刷新、推荐排序）<br>2. `PlayerLibraryCoordinator`（封装收藏/点赞/片单/书签/订阅/屏蔽词/标签缓存 7 个仓储）<br>3. `PlayerProgressPolicy`（完播判断、5s 进度保存与连播倒计时状态机） | 主类降至 **< 800 行**，构造参数从 21 个减至 **<= 9 个**；单元测试可按职责拆分 |
| [ReaderViewModel.kt](file:///d:/Raven/feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewModel.kt) | 1,414 行 | 延续抽离 `ReaderPageBufferController` / `ReaderExportCoordinator` 后，仍承载连载选话与三级偏好 | 拆出 2 个协作者：<br>1. `ReaderSerialChapterController`（连载章节匹配、已读标记、下一未读与预热）<br>2. `ReaderPreferenceController`（全局→分站→单本三级覆写解析与恢复默认） | 主类降至 **< 800 行**，职责单一 |
| [PlayerSessionController.kt](file:///d:/Raven/core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSessionController.kt) | 1,240 行 | 媒体源构建、轨道筛选与 ExoPlayer/MediaSession 生命周期耦合 | 拆出 `PlayerMediaSourceAssembler`（组装 MP4/HLS/离线/PNG-HLS 媒体源）与 `PlayerTrackSelectorBridge`（音轨/字幕轨道提取与切换） | 主类降至 **< 750 行**，直接服务 `RavenPlaybackService` 接入 |
| [MangacopySitePlugin.kt](file:///d:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/MangacopySitePlugin.kt) | 1,210 行 | 官方 App API、热辣兜底、桌面端 HTML AES 三层逻辑与 `210` 状态流写在一起 | 拆出三层策略对象 `CopyAppApiStrategy`、`CopyHotFallbackStrategy`、`CopyDesktopHtmlStrategy` 及 `Copy210CooldownState` | 主类降至 **< 600 行**，便于单层容灾独立回归测试 |

### 4.2 设计系统按钮收口（清零 100 处裸 M3 按钮）

实测 `:feature:*` 下仍有 **100 处**直接调用 Material 3 `Button(...)` / `OutlinedButton(...)` / `TextButton(...)`：

| 模块 | 裸按钮数 | 统一替换规范 | 对应设计系统组件 |
|---|---:|---|---|
| `:feature:library` | 43 | 主操作/确认 → `RavenPrimaryButton`；次操作/边框按钮 → `RavenSecondaryButton`；轻量文字动作/查看全部 → `RavenTextButton`；破坏性操作 → `RavenDangerButton` | [RavenButton.kt](file:///d:/Raven/core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt) |
| `:feature:browse` | 21 | 同上（并行按钮使用 `RavenButtonRow` 统一宽度与 `12dp` 间距） | `RavenButton` / `RavenButtonRow` |
| `:feature:reader` | 17 | 同上（阅读控制面板与导出操作对齐 48dp 最小触控与 `ravenSpringPress`） | `RavenButton` |
| `:feature:player` | 12 | 同上（媒体 CTA 使用 `RavenPrimaryButton` CTA 变体，次按钮用 `RavenSecondaryButton`） | `RavenButton` |
| `:feature:settings` | 7 | 移除或替换为 `RavenButton` 家族，保持与 `SettingsCommonComponents.kt` 一致 | `RavenButton` |

收口完成后，全仓裸 M3 `Button`/`OutlinedButton`/`TextButton` 计数应归 **0**（`:core:designsystem` 内部实现除外）。

---

## 5. 运行时性能、内存与稳定性优化方案

1. **自定义 Baseline Profile & Startup Profile**
   - **现状**：仅由依赖库合并默认规则（`app/build/intermediates/.../baseline-prof.txt`），仓库内尚无自研基准配置文件。
   - **方案**：在 `:app`（或独立 `:benchmark` 仅按需运行）生成并提交 `app/src/main/baseline-prof.txt`，精准覆盖 4 条关键热路径：冷启动 `RavenApplication -> MainActivity -> HomeScreen`、瀑布流快速滚动、打开 `PlayerActivity` 起播、打开 `ReaderScreen` 翻页。
   - **预期收益**：减少首次安装后的冷启动时间与瀑布流/阅读器首次滑动的 JIT 编译掉帧 `[INFERENCE]`。

2. **冷启动并行初始化瘦身（[RavenApplication.kt](file:///d:/Raven/app/src/main/kotlin/com/raven/app/RavenApplication.kt#L88-L121)）**
   - **现状**：`onCreate` 在 `applicationScope` 中同时启动恢复校验、收藏/偏好监听、冷启动默认站点、更新检查、`StorageRootManager` + `DownloadCoordinator`、以及标签词典水合与 GitHub 远端词典同步。
   - **优化**：保留 `StorageRootManager.applyPendingOnColdStart()` 与 `BackupDataRepository.recoverPendingSettings()` 的高优串行秩序；将非首屏必需的 `runStartupUpdateCheck()` 与 `ehTagTranslationSyncer.syncIfDue()` 推迟到首帧渲染完成（或延迟 2–3 秒再调度），把冷启动阶段 CPU、磁盘与 OkHttp 连接池优先级全部让位给首页首屏加载。

3. **Compose 稳定性治理与按需重组审计**
   - **现状**：[compose_stability.conf](file:///d:/Raven/compose_stability.conf) 仅 15 行（覆盖 `core.model.*` 等部分模型）。
   - **优化**：在 `build-logic` 中增加可选 Gradle 参数 `-Praven.composeMetrics=true` 导出 Compose Compiler stability reports；定期排查 `:feature:*` 中携带 `List`/`Map`/`Set` 的 `UiState` 是否因跨模块集合参数被标记为 `Unstable`，及时补入稳定包装或 `compose_stability.conf` 白名单，重点消减 `HomeMasonry`、`DownloadsScreen` 与 `PlayerControlsOverlay` 的无效重组。

4. **阅读器动态内存与像素解码预算**
   - **已实现**：`GalleryPageRepository` 按 `ActivityManager.isLowRamDevice`、屏幕密度和最小宽度选择渲染解码上限。密度自 320 dpi 起使用较高档。低内存设备为 3–4 MP，最小宽度至少 600 dp 的非低内存设备为 6–8 MP，其余设备为 4 MP。单图下载上限仍为 24 MiB，阅读位图交由 GC 回收。

5. **网络与站点可观测性面板**
   - **已实现**：设置页「网络诊断」显示本次运行的限速等待次数、媒体重定向缓存命中率和按域名归并的镜像切换历史。

---

## 6. 工程质量、CI/CD 与文档治理方案

### 6.1 自动化静态门禁（将人工红线转化为 CI 强制检查）

在根项目引入 **Detekt**（渐进基线模式）配合 PowerShell / Kotlin 脚本校验，在 PR 阶段自动拦截以下违规：
1. `:feature:*` 中新增硬编码 `Color(0x...)`、裸 `AlertDialog(`、裸 M3 `Button`/`OutlinedButton`/`TextButton`。
2. `src/main` 中残留无引用 `@Deprecated` 或新增跨模块 `when (siteId)`。
3. `:core:network` / `:sites:*` 中误用 `Thread.sleep` 或在业务层新建 `OkHttpClient()`。
4. `Regex(...)` 中出现未转义的字面量 `}` 或 `]`（自动扫描提示，防止 Android ART ICU `PatternSyntaxException` 崩溃）。
5. 单个主源码文件超过软阈值（如 1,000 行）时输出警告或阻止新增超大文件。

### 6.2 CI 流水线增强（[ci.yml](file:///d:/Raven/.github/workflows/ci.yml)）

| 新增检查项 | 目的 | 触发频率 | 安全约束 |
|---|---|---|---|
| **R8 Release Shrink 预检** | 运行 `:app:minifyReleaseWithR8`（使用临时空配置或验证任务，不碰正式 Keystore），提前拦截 R8 误删 `kotlinx.serialization` 序列化器或反射类 | 每次 PR / Push `main` | **严禁在普通 PR CI 中注入真实 Release 密钥或签名** |
| **文档与基线校验** | 运行 `scripts/audit-stats.ps1` 比对模块数/表数/站点数，并检查 `AGENTS.md` / `README.md` 版本漂移 | 每次 PR | 只读校验 |
| **Compose 截图回归（Roborazzi/Paparazzi）** | 覆盖 Compact（360dp）、Medium（600dp）、Expanded（840dp）、Large（1200dp）与 200% 大字体状态 | PR 触发（Phase 4） | 纯 JVM 渲染，无需启动模拟器 |
| **24 站 Canary 巡检** | 独立工作流对 24 个 Pure JVM 站点运行轻量协议探活，异常汇报至 `deploy/qqbot-bridge` / `feedback-server` | 每日定时 / 手动触发 | 不依赖用户账号与真机，失败不卡死代码合入 |

### 6.3 反馈与诊断可观测性升级

利用现有 `deploy/feedback-server` 的双端脱敏日志体系，在 `RavenDiagnostics` 中新增**匿名聚合错误计数**（仅记录 `siteId`、`SiteException` 类型、错误发生时的镜像 host 与 HTTP 状态码，**绝不记录完整请求 URL、作品标题、搜索词或账号信息**），并在反馈表单中附带摘要，快速识别全网共性站点失效。

**已实现**：应用内反馈勾选「附带诊断日志」时，报告头部包含本次运行的匿名站点错误计数。共享站点 HTTP 客户端与阅读器图源请求记录已知镜像域名、错误类型与可用的 HTTP 状态码，报告沿用客户端和服务端日志脱敏。

### 6.4 现存文档漂移修复清单

应在 Phase 1 一并修正以下已核实的文档与源码不一致处：

| 文档文件 | 当前漂移内容 | 应修正为（与源码一致） |
|---|---|---|
| [AGENTS.md](file:///d:/Raven/AGENTS.md#L11) | 标明“当前源码为 `0.9.5` / `versionCode = 18`” | 更新为随 `release.properties` 动态为准，或同步至 `0.9.6` / `19` |
| [README.md](file:///d:/Raven/README.md#L74-L77) | 仍列出已退役的 `HDoujin`、`漫画160`、`MyComic`；写为漫画 7 + 连载 5 | 对齐 [SiteModels.kt](file:///d:/Raven/core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt)：漫画 **6** 站 + 连载 **6** 站（含 `拷贝漫画`、`热辣漫画`、`漫蛙2`、`包子漫画`、`嬉皮漫画`、`瓜子漫画`） |
| [ARCHITECTURE.md](file:///d:/Raven/docs/ARCHITECTURE.md#L109-L111) | `:sites:comic` 描述为 `7 standard + 5 serial`，仍含 `hdoujin` / `mh160` / `mycomic` | 更新为 `6 standard + 6 serial` 并列出当前 12 个在线漫画站 |
| [SITE_PLUGIN_GUIDE.md](file:///d:/Raven/docs/SITE_PLUGIN_GUIDE.md#L144) | `## 3. 全部 25 个在线站点维护总表` | 修正标题为 **24 个在线站点**（与正文表内 7+6+6+5 = 24 站一致） |
| [DATA_MEDIA_SECURITY.md](file:///d:/Raven/docs/DATA_MEDIA_SECURITY.md#L29-L32) | §1.1 标题写“21 张表”与“Room schema v7”，§1.2 写“13 个 Domain Repository”，与同文件 §1.4 Schema v8 冲突 | 统一更新为 **24 张表**、**Schema v8**、**14 个 Domain Repository**，补齐 `media_likes`、`backup_restore_journal`、`series_follows`、`inbox_dismissed` 与 `LikeRepository` 说明 |

---

## 7. 分阶段演进路线图（Roadmap）与里程碑排期

```mermaid
flowchart LR
    P1["Phase 1 · v0.9.7-0.9.9\n工程收敛与债务清零\n(预计 2-3 周)"] --> P2["Phase 2 · v1.0.0\n正式版体验闭环\n(预计 3-4 周)"]
    P2 --> P3["Phase 3 · v1.1.0\n站点韧性与智能片库\n(预计 4-6 周)"]
    P3 --> P4["Phase 4 · v1.2.0+\n多端协作与生态拓展\n(长期演进)"]
```

| 阶段 | 目标版本 | 周期估算 | 核心交付范围 | 前置依赖 | 量化验收标准 & 回滚策略 |
|---|---|---|---|---|---|
| **Phase 1：工程收敛** | `v0.9.7 – v0.9.9` | 2–3 周 | 1. 拆分 Top 4 热点大类（`PlayerViewModel` / `ReaderViewModel` / `PlayerSessionController` / `MangacopySitePlugin`）<br>2. 清零 100 处裸 M3 按钮为 `RavenButton`<br>3. 补齐 Baseline Profile、冷启动延迟非首屏同步、Compose 稳定性审计<br>4. 接入 Detekt + 红线门禁 + CI R8 Shrink 预检 + 全量修复文档漂移 | 无 | **验收**：所有生产单文件 `< 1,000` 行；裸 M3 按钮 `= 0`；713+ 单测与 Lint 全绿；R8 Shrink 通过。<br>**回滚**：按单模块 PR 独立回退，零数据库 Schema 变更 |
| **Phase 2：1.0 体验闭环** | `v1.0.0` | 3–4 周 | 1. **F1** `LanCastHttpProxy`（打通离线/防盗链/PNG-HLS 投屏）<br>2. **F2** `RavenPlaybackService` 真后台音频与锁屏控制<br>3. **F8** 后台追更 + WebDAV 自动同步 + 隐私安全通知<br>4. **F4 / F6 / F7** 阅读器滤镜、拖动缩略图浮窗与连载章节无缝衔接<br>5. **F12-B / C** 存储空间体检页 + App Shortcuts | Phase 1 拆分 `PlayerSessionController` 与 `ReaderViewModel` 完成 | **验收**：后台音频熄屏 30 分钟稳定不断线；离线/防盗链/`rou.video` 投屏实测可用；发布 `v1.0.0` 正式包并完成官网与 VPS 同步。<br>**回滚**：滤镜/自动同步等新开关均支持独立关闭降级 |
| **Phase 3：韧性与智能** | `v1.1.0` | 4–6 周 | 1. **F11** 签名 `mirrors.json` 热更新（复用 VPS 更新通道）<br>2. **F12-A** 24 站定时 Canary 巡检 + QQ Bot/反馈后台告警<br>3. **F9** Room v9 FTS4 全局秒级检索 + 端侧推荐画像调权<br>4. **F3 / F5** 全场景 VTT 拖动缩略图 + 自动白边裁切 | Phase 2 稳定运行；`RavenDatabase` 升级 v9 需过全量设备迁移测试 | **验收**：镜像换域零发版生效；万级记录 FTS 检索 `< 50ms` `[INFERENCE]`；Canary 巡检日跑全自动。<br>**回滚**：镜像热更新 fail-closed 自动回退内置域名；FTS 仅增虚表不破坏既有业务表 |
| **Phase 4：多端与生态** | `v1.2.0+` | 长期演进 | 1. **F10** `LanSync` 差异预览与局域网离线漫画/视频加密快传<br>2. 平板/折叠屏/桌面 `>= 840dp` List-Detail 双栏与全键盘快捷键<br>3. Compose 截图回归测试纳入 CI<br>4. 工具链评估升级至 Android API 37 + AGP 9.1+（**触发条件**：本机 SDK 与 CI 均安装 `platforms;android-37` 且 Compose/AndroidX BOM 稳定发布） | Phase 3 完成；API 37 SDK 环境就绪 | **验收**：手机↔平板离线包零流量加密互传 SHA-256 100% 校验通过；四断点截图零回归。<br>**回滚**：`LanSync` 保持与旧版本协议版本号向下兼容协商 |

---

## 8. 风险评估与防回归红线矩阵

| 风险类别 | 风险描述 | 发生概率 | 影响程度 | 硬性缓解措施与红线约束 |
|---|---|---|---|---|
| **上游反爬与封锁** | 站点高频改版、换域名或返回类似拷贝漫画 `210` 业务码限制 | 高 | 高 | 严守“不收录强制登录站”红线；Phase 3 上线签名 `mirrors.json` 热更新 + 每日 Canary 巡检提前暴露故障 |
| **LAN 本地代理暴露风险** | `LanCastHttpProxy` 开放局域网端口，可能被同 Wi-Fi 恶意设备扫描或跨站探测 | 中 | 高 | 仅绑定 RFC1918 私网接口，强制一次性 128-bit Token 校验 + 白名单媒体路由，**绝不附带任何 Cookie/JWT**，播放结束立即停服 |
| **Room v8 → v9 迁移损坏** | 新增 FTS4 虚表与 `reader_preferences` 列可能导致老用户升级崩溃 | 低 | 极高 | 严格按 [DATA_MEDIA_SECURITY.md](file:///d:/Raven/docs/DATA_MEDIA_SECURITY.md#L149-L152) 编写显式 `MIGRATION_8_9`，导出 `9.json`，在真机/模拟器运行 `MigrationTestHelper` 覆盖 v1–v8 全部升级路径 |
| **Android 15/16 前台服务超时与电量限制** | 新增 `RavenPlaybackService` 与后台同步可能触发 `ForegroundServiceDidNotStopInTimeException` 或后台被杀 | 中 | 中 | 仅在明确后台播放音频时启用 `mediaPlayback` 前台服务；WorkManager 强制加联网约束并严控并发 `<= 2`；严守 `dataSync` `onTimeout` 安全退出 |
| **镜像热更新供应链安全** | 若远端 `mirrors.json` 被篡改，可能引导客户端访问恶意钓鱼域名 | 低 | 极高 | 强制客户端公钥验签（fail-closed）+ 仅允许覆盖注册 `SiteId` 的 HTTPS 主机名，严禁下发代码、脚本、正则或覆盖登录域名 |
| **Windows 编译耗时瓶颈** | 本机 `kotlin.incremental=false` 导致修改单模块 Kotlin 时全量重编该模块 | 高 | 中 | 严格推进第 4 章大类拆分与最小模块变更半径；禁止引入全局 KSP 插件；保持多模块 DAG 无反向耦合 |
| **正式签名漂移风险** | 多版本并发开发期间误用 Debug 签名或改写 `release.properties` 证书指纹 | 低 | 极高 | 严守 [AGENTS.md](file:///d:/Raven/AGENTS.md#L26-L70) 五条绝对禁止项，仅通过 `.\gradlew.bat :app:validateReleaseSigning :app:assembleRelease` 构建并在交付前双范围运行 `apksigner verify` |

---

## 9. 附录：优先执行 Backlog（按 ROI 排序）

按“投入产出比（开发周期短、风险可控、收益立竿见影）”排列的 Top 10 可立即开工任务卡片：

| 优先级 | 任务编号 & 名称 | 所属阶段 | 预估工作量 | 涉及模块 | 核心验收命令 / 标准 |
|---:|---|---|---|---|---|
| **1** | **T1 · 全量修复文档基线漂移** | Phase 1 | 0.5 天 | `AGENTS.md`、`README.md`、`docs/*.md` | 与 `scripts/audit-stats.ps1` 及 `SiteModels.kt` 100% 对齐 |
| **2** | **T2 · 接入 Detekt + 红线 CI 检查 + R8 预检** | Phase 1 | 1–2 天 | 根 `build.gradle.kts`、`.github/workflows/ci.yml` | CI 自动拦截硬编码颜色、裸弹窗、ICU 未转义正则与 R8 裁剪异常 |
| **3** | **T3 · 清零 100 处裸 M3 按钮** | Phase 1 | 2 天 | `:feature:library/browse/reader/player/settings` | 源码检索 `feature/` 下裸 `Button`/`OutlinedButton`/`TextButton` `= 0`；`lintDebug` 通过 |
| **4** | **T4 · 拆分 `PlayerViewModel.kt`（1,937 行）** | Phase 1 | 2–3 天 | `:feature:player` | 主类 `< 800` 行，构造参数 `<= 9`；`:feature:player:testDebugUnitTest` 全绿 |
| **5** | **T5 · 冷启动延迟非首屏任务 + Baseline Profile** | Phase 1 | 2 天 | `:app` | 非首屏更新与词典同步后置首帧后；生成并提交 `app/src/main/baseline-prof.txt` |
| **6** | **T6 · 拆分 `ReaderViewModel` / `PlayerSessionController` / `MangacopySitePlugin`** | Phase 1 | 3–4 天 | `:feature:reader`、`:core:media`、`:sites:comic` | 全仓库超过 1,000 行生产文件大幅减少；单测全绿 |
| **7** | **T7 · 后台追更 + WebDAV 自动同步 + 隐私通知（F8）** | Phase 2 | 3 天 | `:app`、`:feature:library`、`:feature:settings` | 连载新话入收件箱，隐私锁模式下通知栏无作品信息泄露 |
| **8** | **T8 · `LanCastHttpProxy` 本地投屏中继（F1）** | Phase 2 | 3–4 天 | `:core:media`、`:feature:player` | 离线/本地/防盗链/`rou.video` 投屏成功，无 Cookie 泄露 |
| **9** | **T9 · `RavenPlaybackService` 真后台音频（F2）** | Phase 2 | 3 天 | `:core:media`、`:app`、`:feature:player` | 熄屏播放不断线，严格遵守自动播放不自动全屏规则 |
| **10** | **T10 · 签名 `mirrors.json` 热更新 + 24 站 Canary 巡检（F11 + F12-A）** | Phase 3 | 4–5 天 | `deploy/update-server`、`:core:site-spi`、`:core:security`、`.github/workflows/` | 篡改配置拒绝加载；24 站每日自动巡检并推送告警 |

---

## 10. 执行状态（2026-11-29 更新）

本文档规划范围的实现状态如下；条目仍然保留为设计与验收参考。

| 范围 | 状态 | 说明 |
|---|---|---|
| T1–T10 / Phase 1 工程收敛 | 已完成 | 文档基线、Detekt 与红线门禁、裸按钮清零、四大热点拆分、Baseline Profile、冷启动后置任务、后台追更/WebDAV/隐私通知、LAN 投屏中继、后台媒体服务、签名镜像与 Canary 巡检 |
| `PlayerViewModel` / `ReaderViewModel` / `PlayerSessionController` / `MangacopySitePlugin` | 已完成 | 778 / < 800 / 737 / 412 行；生产源码已全部低于 1,000 行 |
| F3 拖动缩略图 | 已完成 | 本地帧 → WebVTT 雪碧图 → 时间胶囊回退；未提供 VTT 的站点零预览请求 |
| F4 / F5 阅读滤镜与自动裁边 | 已完成 | GPU 色彩矩阵（零 Bitmap 拷贝）与后台边缘检测视图矩阵裁切，不修改磁盘缓存 |
| F6 / F7 阅读拖动预览与跨话连读 | 已完成 | 已缓存页即时缩略图、180 ms 节流、STRIP 触底跨话原位替换 |
| F9 Room v9 FTS 与端侧口味画像 | 已完成 | v1–v8 → v9 迁移通过；25 表、FTS4 索引、匿名本地调权 |
| F10 LanSync 离线媒体快传 | 已完成 | 图集按文件清单打包，视频按 Media3 span 打包；1 MiB AES-GCM 分块、整包 SHA-256、断点续传；协议版本仍为 1 |
| F11 / F12-A 镜像热更新与 24 站巡检 | 已完成 | 验签失败 fail-closed；定时工作流默认仅记录，配置反馈地址后才外发 |
| F12-B / F12-C 存储体检、快捷方式、键鼠与宽屏 | 已完成 | 840dp List-Detail、静态/动态快捷方式、播放器与阅读器键盘映射 |
| §5.3–§5.5 性能与可观测性 | 已完成 | `-Praven.composeMetrics=true`、设备分档解码预算、网络诊断面板 |
| §6.2 Compose 截图回归、§6.3 匿名错误聚合 | 已完成 | Roborazzi 四断点 + 200% 字体；反馈报告含脱敏错误计数 |
| Phase 4 API 37 / AGP 9.1 升级 | 未触发 | 本机与 CI 均未安装 `platforms;android-37`，按文档触发条件保留 |

**仍需人工设备验证**（不属于代码交付缺口）：真实 DLNA 电视/机顶盒起播与拖动、手机↔平板实体设备 LAN 快传、30 分钟熄屏音频浸泡、蓝牙/耳机焦点切换，以及生产环境 `mirrors.json` 发布与首个定时巡检结果。

**验证记录**：Room v9 迁移与新装索引在 API 34 模拟器通过；10,000 条记录 FTS 检索中位数约 6 ms；JVM 单测、Detekt、红线、文档基线与截图录制均以仓库脚本执行（见 `docs/ONBOARDING.md` §3.2–§3.5）。
