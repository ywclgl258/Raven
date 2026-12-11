> **已归档（2026-12-11）**：本文是历史规划记录，其中的版本号、站点数、表数与行数基线均已与当前源码脱节，**不可作为施工依据**。
> 若本文出现要求修改 `AGENTS.md` / `README.md` 基线的条目，一律以仓库当前值为准；当前事实来源见 [AGENTS.md](../../AGENTS.md)、[README.md](../../README.md)、[ARCHITECTURE.md](../ARCHITECTURE.md) 与 [ONBOARDING.md](../ONBOARDING.md)。

---

# Raven（渡鸦）信息架构重构、N1–N6 新功能与 CosersLove 接入总方案

> **状态**：已拍板定稿（待分阶段启动实施）  
> **文档日期**：2026-11-29  
> **源码基线**：`versionName = 0.9.6` / `versionCode = 19`（[release.properties](../release.properties)），Room Schema `v9`（25 表），18 模块，24 在线站（原路线图 T1–T10 与 F1–F12 已于 `ac11128` / `0ff7bc5` 完成）  
> **关联文档**：[AGENTS.md](../AGENTS.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [DESIGN_AND_UI_GUIDE.md](DESIGN_AND_UI_GUIDE.md) · [SITE_PLUGIN_GUIDE.md](SITE_PLUGIN_GUIDE.md) · [DATA_MEDIA_SECURITY.md](DATA_MEDIA_SECURITY.md) · [ROADMAP_AND_OPTIMIZATION_PLAN.md](ROADMAP_AND_OPTIMIZATION_PLAN.md)

---

## 0. 已拍板决策基线

| 决策项 | 已锁定结论 |
|---|---|
| **1. 菜单、子项与页面重构** | **方案 A**：保留 5 个一级 Tab（`首页 / 发现 / 搜索 / 片库(鸦巢) / 我的`），彻底正交分工消除重复入口；「智能推荐」迁入发现页；「从链接打开」迁入搜索页；「站点功能页」降级为轻量底部弹窗 `SiteQuickPrefsSheet`；设置页重组为 8 个无混装分组 |
| **2. 新功能研发范围** | **N1 – N6 全量实施**：追更工作台与组合条件智能片单、播放器外挂字幕与画面增强、阅读器条漫平滑滚屏与双页纠偏、桌面伪装图标与私密隐藏空间、本地元数据刮削与跨站互查、离线策略引擎 |
| **3. 新增写真站 `https://coserslove.com/`** | **策略 C1 + 策略 D1**：引入通用可见 WebView 人工过检通道 + 仅限同站媒体域的受控 `cf_clearance` 透传；集成开源原生 AVIF 解码器以兼容 API 24–36；在 `:sites:gallery` 实现 `CosersloveSitePlugin`（在线站 `24 → 25`） |
| **工程红线（强制不变）** | 严守 Dark Obsidian `#09090B` + Raven Crimson `#FF4D58`；零硬编码 `Color(0x...)` / 零裸 `AlertDialog` / 零裸 M3 按钮；零全局可变站点态与零跨模块 `when (siteId)`；视频自动播放绝不自动全屏；凭据绝不泄露至 CDN / 更新器 / 备份；新 `Regex` 字面量 `}`/`]` 显式转义；绝不自动绕过 Cloudflare 人机验证；未经明确指令禁止推送、打 Tag 或发布 Release |

---

## 一、菜单、子项与页面信息架构（IA）重构细案

### 1.1 现状问题诊断（源码实证）

当前主壳共有 **5 个顶层 Tab**（[RavenAdaptiveScaffold.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt)）和 **28 个已注册导航路由**（[RavenRoute.kt](../core/model/src/main/kotlin/com/raven/app/core/model/RavenRoute.kt)），杂乱根因如下：

1. **「鸦巢 (`LibraryHubScreen`)」与「我的 (`ProfileScreen`)」大面积重叠**：
   - [LibraryHubScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt) 与 [ProfileScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt) 同时塞入了 **下载、收藏、稍后看、历史、订阅更新、标签订阅、单图收藏、本地内容、统计** 9 项重复入口。
   - 「本地内容」出现在 3 处（鸦巢本地分栏、鸦巢底部更多库管理、我的-我的内容），而自定义片单与智能片单反而缺乏主层级入口。
2. **「智能推荐」放错层级**：目前作为分栏塞在资料库（鸦巢）中，割裂了“发现新内容”与“管理已存资产”的心智。
3. **「站点功能 (`SiteFunctionsScreen`)」三方撞车**：[SiteFunctionsScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFunctionsScreen.kt) 混装了搜索、站点分区/目录索引、本站收藏/下载/订阅、站点偏好与账号，与发现页、片库页和设置页多头重复。
4. **「设置 (`SettingsScreen`)」7 大分组混装**：
   - [SettingsPreferenceGroups.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt) 的「外观与阅读」混入视频自动全屏/自动播放/后台音频 3 个播放器开关；
   - [SettingsScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt) 的「下载与存储」混入订阅后台同步与通知开关；
   - 缓存清理散落在「播放与缓存」，存储体检却在「下载与存储」；
   - 「问题反馈」塞在「数据与备份」而非「关于」。

### 1.2 五大一级 Tab 正交职责矩阵（方案 A）

| 一级 Tab | 核心心智定位 | 顶栏控件 | 页内核心结构 | 清理 / 迁移项 |
|---|---|---|---|---|
| **1. 首页** (`Home`) | 当前站点沉浸消费 | 左：`RavenSiteSwitcherPill`<br>右：站点快捷偏好按钮（唤起 `SiteQuickPrefsSheet`） | 视频影院 Home / 漫画写真瀑布流 + 续看卡 + 语言条 | 移除整页跳转的 `SiteFunctionsScreen` 入口 |
| **2. 发现** (`Explore`) | 探索新内容（站点筛选 + 端侧推荐） | 左：`RavenSiteSwitcherPill`<br>右：刷新 / 重置筛选 | 顶部双分栏：<br>• **站点发现**：分类 / 排序 / 高级筛选 / 日期 / 目录索引<br>• **猜你喜欢**：从鸦巢迁入的端侧口味画像调权 + 智能推荐瀑布流 | 移除顶栏重复的站点功能入口 |
| **3. 搜索** (`Search`) | 全网检索与外部链接直达 | 左：单站 / 跨站模式切换<br>右：**从链接打开**（唤起 `OpenFromLinkBottomSheet`） | 搜索框 + 中文词典联想 + 高级筛选 + 搜索历史 + **保存的搜索** | 从鸦巢迁入“从链接打开”；从「我的」移除重复的保存搜索芯片 |
| **4. 片库 / 鸦巢** (`Library`) | 纯粹的个人资产与离线管理中心 | 左：标题 + **本地库 FTS4 全局秒搜入口**<br>右：瀑布流/列表切换 + 批量管理 | 顶部 4 分栏（`RavenSegmentedTabs`，`>=840dp` 复用 `RavenListDetailLayout`）：<br>1. **收藏与片单**：置顶「稍后看」+ 自定义片单 / 智能片单横排（支持新建与编辑）+ 全部收藏（支持站点/媒体类型筛选）<br>2. **离线下载**：内嵌 `DownloadsScreen`（进行中 / 已完成 / 磁盘同步）<br>3. **本地导入**：合并 `LocalLibraryScreen`（导入 CBZ/ZIP/目录/本地视频 + 网格管理）<br>4. **单图收藏**：单页高光画廊（分组、幻灯片与导出） | **删除**顶部统计磁贴与底部「更多库管理」5 行重复入口；**迁出**智能推荐（→发现）、历史/更新/统计（→我的）、从链接打开（→搜索） |
| **5. 我的** (`Profile`) | 个人动态、消费足迹与系统工具入口 | 左：标题（无痕 / 隐藏空间状态标识）<br>右：设置齿轮 | 1. **继续观看与阅读**（Hero 续看卡 + 横排未完成，点「全部」进历史）<br>2. **动态与追踪**：`订阅与更新（含未读红点）`、`观看与阅读历史`、`观看与阅读统计`<br>3. **站点与规则**：`站点账号管理`、`屏蔽词管理`、`标签中文词典`<br>4. **数据与工具**：`存储空间体检`、`局域网多设备同步`、`加密备份与恢复` | **彻底移除**与片库重复的「我的收藏」「下载管理」「单图收藏」「本地内容」「稍后看横排」「保存搜索」「当前站点账号/偏好」 |

### 1.3 二级页面收口与路由兼容规则

| 原页面 / 路由 | 重构动作 | 重构后形态与兼容性保障 |
|---|---|---|
| `SiteFunctionsScreen` (`RavenRoute.SiteFunctions`) | **降级为底部弹窗并瘦身** | 改为 `SiteQuickPrefsSheet`（`:feature:browse`），仅保留：漫画语言筛选、站点默认阅读模式、账号状态直达、本站屏蔽词直达、镜像/网络诊断快捷态、设为启动默认站点；删除重复的搜索、分区、目录、本站收藏/下载/订阅 |
| `SubscriptionsScreen` + `GlobalInboxScreen` | **合并为「订阅与更新」双分栏页** | 分栏 1 `更新收件箱`（标签 / 保存搜索 / 连载新话统一汇总与一键已读）；分栏 2 `订阅与追更`（连载追更工作台 N1 / 标签订阅组 / 保存的搜索）。保留 `RavenRoute.GlobalInbox` 与 `RavenRoute.Subscriptions` 路由别名直达对应分栏，保证通知与快捷方式不失效 |
| `DownloadsFavoritesScreen` / `LocalLibraryScreen` / `RavenRoute.Favorites` | **收口至片库主分栏** | `RavenRoute.Library` 支持可选 `initialTab` 与 `siteId` 预筛参数；旧深链与桌面快捷方式无缝落入片库对应分栏，消除二级套娃页面 |

### 1.4 设置页（`SettingsScreen`）8 分组正交重组

同步更新 `SettingsGroup` 枚举，兼顾手机单栏与 `>=840dp` `RavenListDetailLayout` 左栏分组导航：

| 新分组 | 包含设置项 | 变更要点 |
|---|---|---|
| **1. 通用与外观** | 启动默认站点、减少透明效果、交互短音效、中文标签词典开关与词库管理、重置功能新手引导 | 移出原混装的视频播放与阅读器项 |
| **2. 视频播放** | 默认清晰度、全局默认倍速、自动播放详情页视频、视频自动全屏（仅手动触发策略）、后台音频播放、512 MiB 流式缓存开关、Seek 会话缓存开关、外挂字幕默认样式（N2） | 聚合全部播放行为与流缓冲开关 |
| **3. 漫画与写真阅读** | 三段点击翻页、阅读器底部状态栏进度、双页宽图自动分割、阅读预加载页数、阅读内存解码上限、图集并发加载线程、条漫自动滚屏默认速度（N3） | 独立成组，不再与外观混排 |
| **4. 下载、存储与缓存** | 仅非计费网络下载、离线自动清理策略（N6）、存储位置管理、存储空间体检、重复漫画检查、统一缓存仪表盘与分项清理（阅读 / 流媒体与 Seek / 封面缩略图 / 一键清理） | 回收原“播放与缓存”内的全部缓存清理项；移出订阅同步通知 |
| **5. 通知与后台同步** | 后台检查订阅与追更、追更自动预缓存策略（N6）、收件箱更新通知、系统通知权限、WebDAV 自动同步配置与冲突提示 | 后台周期同步与通知独立成组 |
| **6. 站点、过滤与网络** | 站点账号管理（当前站点置顶高亮，移除重复独立行）、站点安全验证会话管理（C1）、站点屏蔽词管理 + 全局过滤开关、网络诊断与签名镜像热更新状态 | 移除“当前站点快捷偏好”与“当前站点账号”重复行 |
| **7. 隐私与安全** | 无痕模式、全局防截屏 `FLAG_SECURE`、应用启动 PIN 锁与后台超时、**桌面伪装图标（N4）**、**私密隐藏空间设置（N4）** | 纯粹隐私与伪装边界 |
| **8. 数据与关于** | 加密备份与恢复、局域网多设备同步 (`LanSync`)、当前版本与自动/手动更新检查、**问题反馈与诊断日志**、开源许可与免责说明 | 问题反馈归位至关于与支持 |

---

## 二、N1 – N6 全量新功能详细工程方案

### N1：追更工作台 + 组合条件智能片单
- **涉及模块**：`:core:model`、`:core:database`、`:feature:library`
- **核心设计**：
  1. **组合条件智能片单**：保留原有 `SmartShelfRule` 枚举（`UNFINISHED` / `OFFLINE_UNSEEN` / `RECENT`）向后兼容，新增可序列化筛选规格 `SmartShelfFilterSpec`（存至 `smart_shelves.filter_json`），支持组合配置 `includeTags`、`excludeTags`、`siteIds`、`mediaKinds`、`offlineOnly`、`completedState`、`updatedWithinDays`。在单页分组表单 `SmartShelfEditorBottomSheet` 中配置并实时预览命中条数，结合 `LibraryFtsDao` 与 `media_tag_cache` 响应式评估。
  2. **连载追更工作台**：作为「订阅与更新 → 订阅与追更」的一等视图展示全部 `series_follows`，按未读话数与最新更新时间排序，支持一键续读下一未读话、批量缓存全部未读新话（遵循仅非计费网络）、以及单作开启自动预缓存（联动 N6）。
- **验收标准**：旧智能片单 100% 向下兼容；新建复合条件智能片单后，收藏/阅读状态变动可在 300ms 内响应式刷新；追更批量缓存严格遵守 `downloadUnmeteredOnly`。

### N2：播放器外挂字幕（SAF）+ 画面增强 + 片段书签
- **涉及模块**：`:core:model`、`:core:database`、`:core:media`、`:feature:player`
- **核心设计**：
  1. **外挂字幕加载**：在 `PlayerDeviceSheets` / 轨道面板提供「加载本地字幕」SAF 入口（支持 `.srt` / `.vtt` / `.ass` / `.ssa`），在 `PlayerMediaSourceAssembler` 中通过 Media3 `MergingMediaSource` + `MediaItem.SubtitleConfiguration` 挂载，按作品记录最近字幕 URI 并在授权失效时优雅降级。提供字幕字号、底部边距与 `-10.0s .. +10.0s`（步进 `0.2s`）同步偏移微调。
  2. **画面比例与翻转**：新增 5 档画面比例（自适应 / 裁切充满 / 拉伸 / 16:9 / 4:3）与水平镜像翻转（Compose `graphicsLayer { scaleX = -1f }`）。
  3. **片段书签**：`TimeBookmark` 新增可选 `endPositionMs: Long? = null`，支持保存 A-B 区间并一键回放循环，随 `RVNBK01` 备份导出导入。
- **验收标准**：本地视频与在线视频均可挂载 `.srt`/`.vtt`/`.ass` 字幕并实时调偏移；切换画面比例不重建播放器实例且不触发自动全屏；片段书签可准确复原 A-B 循环。

### N3：阅读器条漫平滑滚屏 + 双页错位纠偏 + 单图画册升级
- **涉及模块**：`:core:model`、`:core:database`、`:feature:reader`、`:feature:library`
- **核心设计**：
  1. **条漫平滑自动滚屏**：在 `ReaderMode.STRIP` 中提供「平滑连续滚动」选项，基于 `withFrameNanos` 按速度档位（`20–300 dp/s`）驱动 `LazyColumn.scrollBy`，手指按下即停、支持松手暂停或延时 1.5s 恢复，遵循 `LocalMotionReduced`。
  2. **双页智能纠偏**：`ReaderPreferences` 新增 `spreadPageOffset: Int`（`0` 或 `1`）与 `spreadSoloWidePages: Boolean`（自动检测宽图独占一屏），阅读器底部工具栏支持一键「偏移 +1 页」修正跨页对齐，继承全局 → 分站 → 单本三级偏好覆盖。
  3. **单图收藏画册升级**：在「片库 → 单图收藏」分栏支持按站点/作品分组、标签筛选、全屏无 HUD 幻灯片轮播与多选批量导出至系统相册。
- **验收标准**：条漫平滑滚屏在长图中无卡顿且触控介入零延迟；双页偏移切换即时重排且刷新进度保持当前页不跳飞。

### N4：桌面伪装图标（`activity-alias`）+ 私密隐藏空间
- **涉及模块**：`:app`、`:core:security`、`:core:database`、`:feature:library`、`:feature:settings`
- **核心设计**：
  1. **桌面伪装图标**：改造 [AndroidManifest.xml](../app/src/main/AndroidManifest.xml)——将 `MAIN / LAUNCHER` 迁至默认 `<activity-alias android:name=".LauncherDefault" android:enabled="true">`，`MainActivity` 保留 `ACTION_SEND` 分享入口不受切换影响；新增 3 个默认禁用的伪装 `<activity-alias>`（`LauncherNotes` 笔记 / `LauncherCalc` 计算器 / `LauncherReader` 阅读），通过 `PackageManager.setComponentEnabledSetting(..., DONT_KILL_APP)` 互斥切换并同步验证 [RavenShortcuts.kt](../app/src/main/kotlin/com/raven/app/RavenShortcuts.kt) 动态快捷方式可用性。**不修改 `applicationId` 与签名**。
  2. **私密隐藏空间**：`ShelfEntity` 新增 `isHidden: Boolean = false`，`SettingsDataStore` 新增 `hiddenSiteIds: Set<SiteId>`；解锁态 `hiddenSpaceUnlocked` 仅驻留内存并在应用切后台时自动复锁。锁定状态下，片库、历史、`LibraryFtsDao` 全文检索、观看统计与动态 App Shortcuts 均强制过滤隐藏片单与隐藏站点条目；经生物识别或独立 PIN 验证后在当次会话可见。
- **验收标准**：切换任意伪装图标后桌面入口、系统分享与快捷方式正常且覆盖升级无损；隐藏空间锁定时 FTS 搜索、历史、统计与快捷方式零信息泄漏；独立 PIN 绝不进入备份文件。

### N5：本地库元数据刮削 + 跨站同作互查
- **涉及模块**：`:core:model`、`:core:database`、`:core:media`、`:feature:reader`、`:feature:browse`
- **核心设计**：
  1. **本地元数据解析与编辑**：`LocalLibraryImporter` 导入 CBZ/ZIP/目录时安全读取根目录 `ComicInfo.xml`（显式禁用 XML 外部实体防 XXE）与 `info.json`（上限 `256 KiB`），自动解析标题、作者、系列、语言与标签写入 `local_media_metadata` 并同步至 `library_search_fts`；本地详情页提供「编辑元数据」BottomSheet，支持手动编辑与指定任意内页作为封面。
  2. **跨站同作 / 同作者 / 同 Coser 互查**：在视频详情页与图集详情页新增「跨站找同作」动作，自动清洗标题噪音（如 `[汉化]`、`(C105)` 等括号标识）或选取首位作者/Coser，跳入 `RavenRoute.Search(initialQuery = ..., crossSite = true)` 并默认预选同媒体类型站点组。
- **验收标准**：含 `ComicInfo.xml` 的 CBZ 导入后可被本地 FTS 按作者与标签秒级检出；恶意 XXE 样本被安全拒绝；跨站互查能正确预选同类型站点。

### N6：离线策略引擎（追更自动缓存 + 完播自动清理）
- **涉及模块**：`:core:media`、`:core:database`、`:app`、`:feature:settings`
- **核心设计**：
  1. **追更自动缓存**：`RavenBackgroundMaintenanceWorker` 的 `SeriesFollowSyncRunner` 发现新话后，仅对已开启 `autoDownload = true` 的连载，在同时满足 **非计费网络 + 非低电量 + 剩余空间 `> 2 GiB`** 时，按 `HostPacer` 速率自动入队下载最新 `N` 话（默认 `2`，可配 `1–5`）。
  2. **完播 / 读完自动清理**：新增默认关闭的可选策略 `OfflineAutoCleanupPolicy`（`7 / 14 / 30 天`），定期清理已完成（`completed = true`）且超过期限的离线视频与离线图集；**强保护白名单**：已收藏、位于置顶片单、位于隐藏空间或 `pinned_keep = true` 的离线条目绝不自动删除；「存储空间体检」页支持预览待清理列表与预计释放空间。
- **验收标准**：计费网络或低电量下绝不触发自动下载；自动清理单测验证全部 4 类受保护条目 100% 豁免。

---

## 三、新增写真网站 `https://coserslove.com/` 完整接入方案（策略 C1 + D1）

### 3.1 站点实测画像与协议蓝图

- **实测概况**：Astro `v6.3.1` 站点，中文主站（含 `/en`、`/ja`），约 7,697 套图集、376,057 张照片、378 个分类、2,655 个标签，分页至 `/page/321`。
- **模型注册**：在 [SiteModels.kt](../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt) 新增 `val COSERSLOVE = SiteId("coserslove")`，加入 `PHOTO_SITES`（在线站 `24 → 25`）。
- **站点插件（Pure JVM：`sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt`）**：
  - `displayName = "Cosers爱"` / `shortName = "CosersLove"`
  - `defaultHost = "coserslove.com"` / `mediaDomains = setOf("img.coserslove.com")`
  - `referer = "https://coserslove.com/"` / `mediaReferer = "https://coserslove.com/"`
  - `pageIntervalMs = 600L`、`imageIntervalMs = 150L`
  - **已确认页面与选择器**：
    - 首页 / 分页：`/`、`/page/{n}`；卡片 `div.masonry-grid article.masonry-item`，图集链接 `a[href^="/album/"]`（UUID 作稳定 ID），标题 `h3` / `img[alt]`，封面 `https://img.coserslove.com/pic/{albumUuid}/{imgUuid}/md.avif`，总页数取自 `nav[aria-label="Pagination"]`。
    - 分区：最新图集（`/`）、含视频图集（`/albums/with-video`）、发现精选（`/games`）；支持按分类 `/category/{slug}`、按标签 `/tag/{slug}`、按 Coser `/coser/{uuid}` 浏览。
    - 目录（`DirectorySource`）：暴露 `cosers`（`/cosers`）、`categories`（`/categories`）、`tags`（`/tags`）。
    - 搜索（`SearchSource`）：`/search?q={query}`（分页参数在合法过检获取搜索页样本后精确锁定）。
    - 详情与双媒预留：在获取合法过检的 `/album/{uuid}` 与 `/albums/with-video` 详情样本后，精确锁定高清图列表与最高画质变体；若确含可直连播放的 MP4/HLS 视频，则参照 `CosplayteleSitePlugin` 暴露 `GalleryDetail.embeddedVideos` + `VideoSource` 并声明 `SiteCapability.DUAL_MEDIA`。

### 3.2 策略 C1：通用可见 WebView 人工安全验证通道（合规架构）

> **实测约束**：首页 `/` 命中 Cloudflare 边缘缓存返回 `200 OK`，但 `/album/*`、`/albums/with-video`、`/categories`、`/cosers`、`/tags` 与 `img.coserslove.com` 返回 `403 Forbidden + Cf-Mitigated: challenge`。**绝不编写任何自动求解或绕过人机验证的脚本**，改为向用户提供受控可见 WebView 人工验证通道：

1. **隔离会话存储（`:core:site-spi` / `:core:security`）**：
   - 在 `SiteSessionStore` 与 [SessionVault.kt](../core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt) 新增独立的非账号会话记录 `ChallengeSession(clearanceCookie: String, userAgent: String, updatedAt: Long)`，经 `AndroidKeyStore` AES-256-GCM 加密，与登录账号凭据彻底隔离，绝不纳入备份。
2. **可见 WebView 验证页（`:feature:settings`）**：
   - 复用 [SiteAuthActivity.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt) 的安全隔离基座（`FLAG_SECURE`、严格 `allowedHosts` 白名单、退出清 Cookie、拒绝 SSL 错误），新增 `VerificationMode.CHALLENGE`。
   - 当页面遇到 `SiteException.Forbidden(isChallenge = true)` 时，在错误态卡片展示明确操作按钮 **「打开安全验证」**；由用户本人在可见 WebView 中完成站点的 Cloudflare 检查；验证通过后读取 `cf_clearance` 与该 WebView 实例精确 `User-Agent` 加密写入 `SessionVault`，返回原页自动重试。
3. **极窄白名单受控透传（`:core:network`）**：
   - `SiteHttpClient`：发往站点 `allHosts` 的 PAGE/API 请求附带对应 `ChallengeSession.clearanceCookie` 与匹配的 `User-Agent`。
   - `SiteImageHeadersInterceptor`（Coil 3）与 `GalleryPageRepository`：继续严格剥离 `Authorization` 与所有账号 Cookie；**仅当站点声明 `SiteCapability.CHALLENGE_VERIFICATION` 且目标域名命中该站 `mediaDomains`（如 `img.coserslove.com`）时**，仅允许注入键名精确等于 `cf_clearance` 的单个非身份 Cookie 及匹配 `User-Agent`。

### 3.3 策略 D1：全版本 AVIF 图片解码兼容（API 24–36）

> **实测约束**：`img.coserslove.com` 全站图源为 `.avif`，而当前 [libs.versions.toml](../gradle/libs.versions.toml) 仅含 `coil-compose`、`coil-network-okhttp`、`coil-gif`，Android 原生仅 API 31+ 支持 AVIF。

1. **依赖选型与合规核验**：引入轻量开源原生 AVIF 解码组件（基于 `libavif/dav1d`），核验满足 `minSdk = 24`、[当前编译 SDK 基线（API 37.1）](ONBOARDING.md#11-工具链与-sdk-基线)、16 KB 页对齐与 R8 规则。
2. **双链路统一接入**：
   - **Coil 3 封面与头像链路（`:core:network`）**：在 `ImageLoader.Builder.components` 注册 AVIF `Decoder.Factory`（API 31+ 可优先系统 `ImageDecoder`，API 24–30 走软件 AVIF 解码）。
   - **阅读器原图 / 缩略图 / 导出链路（`:core:media`）**：在 [GalleryPageRepository.kt](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryPageRepository.kt) 解码入口嗅探 ISO-BMFF `ftypavif` / `ftypavis` 魔数并分派至 AVIF 解码器，遵循既有动态像素预算（3–8 MP），确保阅读滤镜（F4）、自动白边裁边（F5）、缩略图胶囊（F6）与 CBZ 导出全链可用。

---

## 四、统一数据库演进（Room v9 → v10）与分阶段交付排期

### 4.1 单次合并迁移 `MIGRATION_9_10`（[RavenDatabase.kt](../core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabase.kt)）

将 N1–N6 的持久化扩展合并为一次 `SCHEMA_VERSION = 10` 迁移，导出 `core/database/schemas/com.raven.app.core.database.RavenDatabase/10.json` 并通过 `v1..v9 -> v10` 全链迁移测试：

| 表名 | 变更方式 | 归属功能 | 新增列 / 表结构 |
|---|---|---|---|
| `smart_shelves` | `ALTER TABLE ADD COLUMN` | N1 | `filter_json TEXT NOT NULL DEFAULT ''` |
| `time_bookmarks` | `ALTER TABLE ADD COLUMN` | N2 | `end_position_ms INTEGER`（可空，区间书签） |
| `reader_preferences` | `ALTER TABLE ADD COLUMN` | N3 | `auto_scroll_speed_dp INTEGER NOT NULL DEFAULT 80`、`spread_page_offset INTEGER NOT NULL DEFAULT 0`、`spread_solo_wide_pages INTEGER NOT NULL DEFAULT 1` |
| `shelves` | `ALTER TABLE ADD COLUMN` | N4 | `is_hidden INTEGER NOT NULL DEFAULT 0` |
| `series_follows` | `ALTER TABLE ADD COLUMN` | N6 | `auto_download INTEGER NOT NULL DEFAULT 0` |
| `download_items` | `ALTER TABLE ADD COLUMN` | N6 | `pinned_keep INTEGER NOT NULL DEFAULT 0` |
| `local_media_metadata` | `CREATE TABLE` | N5 | `local_id TEXT PRIMARY KEY, title TEXT, author TEXT, series TEXT, language TEXT, tags_json TEXT, custom_cover_page INTEGER, updated_at INTEGER`（同步接入 `library_search_fts`） |

### 4.2 五阶段交付排期（每阶段独立编译、独立回归、独立可回滚）

| 阶段 | 交付内容 | 主要涉及模块 | 阶段验收标准 |
|---|---|---|---|
| **Phase A：IA 与菜单/设置重构** | 5 Tab 正交重构；智能推荐迁入发现页；从链接打开迁入搜索页；片库 4 分栏（收藏与片单 / 离线下载 / 本地导入 / 单图收藏）；我的页去重瘦身；`SiteFunctionsScreen` 降级为 `SiteQuickPrefsSheet`；合并订阅与更新双分栏；设置页 8 分组重划 | `:core:model`、`:core:designsystem`、`:feature:browse`、`:feature:library`、`:feature:settings`、`:app` | 5 Tab 零重复入口；所有深链/快捷方式/通知跳转正常；更新 Roborazzi 四断点截图基线通过；`check-redlines.ps1` 与 Detekt 全绿 |
| **Phase B：Room v10 + N1 & N3** | `MIGRATION_9_10` 全链迁移；N1（追更工作台 + 组合条件智能片单）；N3（条漫平滑滚屏 + 双页纠偏 + 单图画册升级） | `:core:model`、`:core:database`、`:feature:library`、`:feature:reader` | Room `v1..v9 -> v10` 仪器迁移测试全绿；条漫滚屏触控即停无掉帧；双页纠偏三级偏好持久化生效 |
| **Phase C：N2 + N4 + N5 + N6** | N2（SAF 外挂字幕 + 画面比例/翻转 + 片段书签）；N4（`activity-alias` 伪装图标 + 隐藏空间）；N5（`ComicInfo.xml` 刮削 + 跨站同作互查）；N6（追更自动缓存 + 完播自动清理） | `:app`、`:core:security`、`:core:media`、`:feature:player`、`:feature:reader`、`:feature:settings` | `.srt/.vtt/.ass` 渲染与偏移生效；切图标后分享与快捷方式正常；隐藏空间锁定态 FTS/历史/统计零泄漏；自动清理豁免受保护条目 |
| **Phase D：安全过检 (C1) + AVIF (D1) + `CosersLove`** | 通用可见 WebView 人工过检通道与受控 `cf_clearance` 透传；双链路接入 AVIF 解码器（API 24–36）；实现 `CosersloveSitePlugin`、脱敏 Fixture 单测与 `tools/site-canary` 接入 | `:core:model`、`:core:site-spi`、`:core:security`、`:core:network`、`:core:media`、`:sites:gallery`、`:feature:settings`、`:tools:site-canary`、`:app` | `CosersloveSitePluginTest` 全绿；API 24–30 与 API 31+ 均正常解码 `.avif`；`AppDiGraphTest` 与 `SitePluginContractTest` 校验 25 站通过；`SiteImageHeadersInterceptor` 单测验证零账号凭据泄露 |
| **Phase E：文档收口与发布前门禁** | 更新 `docs/ARCHITECTURE.md`、`docs/SITE_PLUGIN_GUIDE.md`、`docs/DATA_MEDIA_SECURITY.md`、`README.md`；跑通全仓 JVM 单测、Detekt、红线门禁、R8 Release 预检与真机回归 | 全仓 + `docs/` | `audit-stats.ps1 -Verify` 零漂移；正式版本发布严格等待用户明确指令，按 `AGENTS.md` 执行版本递增、签包验签及同步官网/VPS |

---

## 五、核心风险与防回归门禁

| 风险点 | 缓解措施 |
|---|---|
| **`activity-alias` 导致快捷方式或系统分享失效** | `ACTION_SEND` 固定留在 `MainActivity`，仅 `MAIN / LAUNCHER` 使用互斥 `activity-alias`，并在模拟器/真机验证 4 种图标切换与热更新覆盖安装 |
| **`cf_clearance` 透传破坏凭据隔离红线** | 仅对声明 `SiteCapability.CHALLENGE_VERIFICATION` 的站点且仅限精确键名 `cf_clearance` 发往同站 `mediaDomains`；继续硬剥离 `Authorization` 与所有账号 Cookie，并写单元测试锁定 |
| **AVIF 软件解码库增大 APK 体积或引入 16 KB 页不兼容** | 优先核验原生 `.so` 的 16 KB ELF 页对齐与 ABI 拆分策略，接入后运行 R8 预检与 APK 体积对比 |
| **隐藏空间遗漏过滤入口** | 过滤逻辑下沉至仓储 / DAO 与 `LibraryFtsDao` 统一出口，避免在各 UI 页面分散判断导致遗漏 |
| **单文件膨胀与编译耗时** | 严控单文件 `< 1,000` 行，新增能力按协作者/控制器拆分，严禁把新逻辑重新堆回 `PlayerViewModel`、`ReaderViewModel` 或 `LibraryHubScreen` |

---

## 六、执行状态（2026-11-30 最终收口更新）

| 范围 | 状态 | 说明 |
|---|---|---|
| Phase A：IA 与菜单/设置重构 | **已完成** | 5 Tab 正交、片库 4 分栏、我的页瘦身（后续 Wave 3 进一步移除与设置重复的 6 项入口）、`SiteQuickPrefsSheet`、订阅与更新合并页、设置 8 分组全部落地 |
| Phase B：Room v10 + N1/N3 | **已完成** | `MIGRATION_9_10`（现已继续演进至 Schema `v11` / 27 表 / `11.json`）；组合条件智能片单（含三态标签点选）、连载追更工作台、条漫平滑滚屏与双页纠偏、单图画册全部落地 |
| Phase C：N2/N4/N5/N6 | **已完成** | SAF 外挂字幕（含样式持久化）/ 画面比例与镜像 / A-B 片段书签；`activity-alias` 伪装图标（含 `<monochrome>` 单色层）与私密隐藏空间（`PrivateSpaceSettings` 隐藏片单与隐藏站点开关已开放并完成 DB/FTS/历史/统计/搜索/清理纵深闭环，且新增访客 PIN 与 Boss Key）；`ComicInfo.xml`/`info.json` 刮削与跨站找同作；追更自动缓存与完播自动清理（四类强保护 + `sourceRoot` 修复 + 连载留存策略） |
| Phase D：策略 C1 + 策略 D1 + `CosersLove` | **已完成（含正式注册与全链路闭环）** | • **策略 D1（AVIF）已完成**：官方 `libavif`（`dav1d`）Coil 与阅读器双链路兼容 API 24–36。<br>• **策略 C1（可见人工过检通道）已完成**：新增 `SiteCapability.CHALLENGE_VERIFICATION`、`ChallengeSession`、`SessionVault` 独立加密桶、`SiteRequestHeaderInterceptor` / `CrossHostCredentialGuardInterceptor` / `SiteImageHeadersInterceptor` 极窄 `cf_clearance` + `User-Agent` 透传、`SiteAuthActivity` `VerificationMode.CHALLENGE` 可见人工过检、设置页第 6 组「站点安全验证会话」管理，以及 Browse（首页/发现/分区/目录/单站搜索）与 Reader（图集详情/阅读器）全路径错误态「打开安全验证」直达入口。<br>• **`CosersloveSitePlugin` 已正式注册进 `SiteId.PHOTO_SITES` / `ALL_LIVE`（26 在线站）与 `GallerySitesModule`**：补齐 `FeedSource` / `GallerySource` / `SearchSource` / `DirectorySource` / `LinkResolver` 与脱敏 Astro Fixture 单元测试；受 Cloudflare 保护的 `/album/*`、`/search` 与目录页遵循 C1 人工过检通道并在真机完成过检后即可继续细化选择器边界 |
| Phase E：文档与门禁 | **已完成** | `scripts/check-redlines.ps1`、`pwsh -File .\scripts\audit-stats.ps1 -Verify`（19 模块 / 26 在线站 / 27 表 / Schema v11 / 16 仓储）与 `:tools:site-canary:test` 全部归零通过 |
