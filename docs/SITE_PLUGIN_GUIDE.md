# Raven（渡鸦）站点插件架构、39 站维护手册与新站接入指南

> 适用范围包括 `:core:model`、`:core:site-spi`、五个 `:sites:*` 模块及 `:app` 的 Koin 装配。
> [站点频道与能力总表](SITE_CHANNELS.md) · [架构](ARCHITECTURE.md) · [接手指南](ONBOARDING.md) · [数据、媒体与安全](DATA_MEDIA_SECURITY.md)

---

## 1. 插件化 SPI 架构详解

Raven 的站点层采用**组合式能力接口（Composable Capability SPI）**设计：核心业务模块（`:feature:*`、`:core:media`、`:core:network`）只依赖 `:core:model` 与 `:core:site-spi`，严禁出现跨模块的 `when (siteId)` 硬编码或可变全局单例（如 `SiteRegistry.current`）。

```mermaid
flowchart LR
    subgraph Core["核心契约层 (:core:model / :core:site-spi)"]
        SP["SitePlugin"]
        SD["SiteDescriptor / SiteNetworkProfile"]
        SR["SiteRegistry (目录快照)"]
        HTTP["HttpClientAdapter"]
        SESS["SiteSessionStore"]
        SK["SiteKit 公共协议库"]
    end

    subgraph Sites["Pure JVM 站点实现层 (:sites:*)"]
        SV[":sites:video (13 站)\nvideoSitesModule"]
        SC[":sites:comic (12 站 = 6 + 6)\ncomicSitesModule"]
        SG[":sites:gallery (11 站)\ngallerySitesModule"]
        SA[":sites:audio (1 站)\naudioSitesModule"]
        SN[":sites:novel (2 站)\nnovelSitesModule"]
    end

    subgraph Runtime["生产实现层 (:core:network / :core:security / :app)"]
        SHC["SiteHttpClient"]
        SVLT["SessionVault (Keystore AES-GCM)"]
        APP["SiteBase.create → SiteRegistry.installBase"]
    end

    SHC -.实现.-> HTTP
    SVLT -.实现.-> SESS
    SV & SC & SG & SA & SN -->|"bind SitePlugin::class"| APP
    APP --> SR
    SV & SC & SG & SA & SN --> HTTP & SESS & SK
    SP --> SD
```

五个 `:sites:*` 均为纯 JVM 模块，站点协议通过 SPI 访问 HTTP 和会话接口。各模块可在桌面 JVM 上运行契约测试。

### 1.1 核心入口：`SitePlugin` 与 `SiteDescriptor`

- **`SitePlugin`**（`core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SitePlugin.kt`）  
  每个站点实现一个 `SitePlugin`，通过不可变的 `descriptor: SiteDescriptor` 声明元数据，并按需提供能力。可选能力的默认值为 `null` 或 `None`。
  ```kotlin
  interface SitePlugin {
      val descriptor: SiteDescriptor
      val id: SiteId get() = descriptor.id

      val feedSource: FeedSource? get() = null
      val videoSource: VideoSource? get() = null
      val gallerySource: GallerySource? get() = null
      val novelSource: NovelSource? get() = null
      val searchSource: SearchSource? get() = null
      val directorySource: DirectorySource? get() = null
      val seriesSource: SeriesSource? get() = null
      val commentSource: WorkCommentSource? get() = null
      suspend fun workFeatures(): WorkFeatures = WorkFeatures(comments = commentSource)
      val authProvider: AuthProvider get() = AuthProvider.None
      val linkResolver: LinkResolver? get() = null
      val hostRouter: HostRouter get() = HostRouter.Standard(descriptor.allHosts)
      val mediaTransportHook: MediaTransportHook get() = MediaTransportHook.None
      val imageUnscrambler: ImageUnscrambler get() = ImageUnscrambler.None
      val pacingPolicy: SitePacingPolicy get() = SitePacingPolicy.Default
  }
  ```

- **`SiteDescriptor` 与 `SiteNetworkProfile`**（`core/model/src/main/kotlin/com/raven/app/core/model/SiteDescriptor.kt`）
  声明式描述一个站点的全部静态元信息，驱动站点切换器、探索分区、搜索过滤、网络限速与域名隔离：
  - `id: SiteId`：`@JvmInline value class`，`ALL_LIVE` 包含 39 个原生站点（13 视频（含 2 个番剧站）、6 漫画、6 连载漫画、11 写真、1 音声、2 轻小说），首站为 `HANIME1`。`SiteId.LOCAL` 和 `RETIRED_HOSTS` 中的退役标识继续用于片库和备份识别。
  - **新站收录硬约束**：切站面板收录提供原生浏览及播放或阅读的站点。今后**不再收录必须登录才能浏览或阅读正文内容的站点**（此前如 `vomic` 因正文章节强制要求登录而被移除并迁入退役列表）。
  - `primaryKind` 和 `supportedKinds` 描述视频、漫画、连载漫画、写真、音声或轻小说。Iwara、Cosplaytele、XXCosplay 和 PixiBB 同时支持 `VIDEO` 和 `PHOTO`。JMComic 主类型是漫画，也提供连载章节。
  - `defaultHost` / `mirrorHosts` / `allHosts`：主域名与镜像域名列表；提供 `matchesHost(hostname)`、`matchesRequestHost(hostname)`（含 `apiHosts`）、`matchesMediaHost(hostname)`（含 `mediaDomains` 及其子域）。
  - `capabilities` 声明浏览、搜索、目录、标签、登录、原图和多媒体等能力。详情可展示解析得到的作者、角色、评论和相关推荐。
  - `sections: List<SiteSectionSpec>` 声明频道 ID、默认排序、分类、媒体类型与目录属性。`featuredSectionIds` 排列首页快捷入口，`requiresAuth` 标明单个频道的账号要求，`groupTitle` 为一组相关内容频道设置名称。
  - `feedSorts`、`searchScopes` 和 `supportedFilters` 提供排序、搜索范围与筛选选项。`accessNote` 说明访问条件。
  - `nativeTagSettingsUrl` 指向站点账号中的原站标签设置。E-Hentai 和 ExHentai 的账号入口打开各自的 `/mytags` 页面。单站搜索根据 `SearchSource.supportsExcludeTags(scope)` 提供排除标签，并由站点处理参数。
  - `networkProfile: SiteNetworkProfile`：指定 `userAgent`（默认 `DEFAULT_MOBILE_UA`、桌面 `DESKTOP_WINDOWS_UA`）、`referer`、`mediaReferer`、`apiBase`、`apiHosts`、`mediaDomains`、`pageIntervalMs`（默认 `400L`）、`imageIntervalMs`（默认 `150L`）、`disableFeedSnapshot`（`ExHentai` 为 `true`）、`requiresAuthGate`。

### 1.2 能力接口速查

接口位于 `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/`。大部分接口在 `SiteCapabilities.kt` 中。`NovelSource`、`MediaTransportHook` 与 `ImageUnscrambler` 各自有同名文件。

| 序号 | 接口名 | 默认值 | 核心方法 / 属性 | 典型用途 |
|---:|---|---|---|---|
| 1 | `FeedSource` | `null` | `supportedHomeKinds`, `loadHome(language)`, `loadHome(language, mediaKind)`, `loadFeed(request)`, `supportedSorts(request)` | 首页榜单和主列表、分页、分区与排序。仅返回推荐作品时，首页按普通卡片展示 |
| 2 | `VideoSource` | `null` | `playbackDetails(url)`, `loadVideoDetail(url)`, `retryPlaybackSource(url, sourceId)`, `refreshStreams(url)`, `refreshDownloadStreams(url)` | 播放时可分批返回可用线路。完整详情、播放及下载地址刷新仍一次返回 |
| 3 | `GallerySource` | `null` | `loadGalleryDetail(url)`, `loadGalleryPage(detail, pageIndex, forceReload)`, `resolvePageImage(pageUrl, preferOriginal, forceReload)`, `reloadUrlOnError(cause, page)`, `rejectCrossHostImageRedirect` | 漫画/写真详情、按页解析、原图切换、跨站重定向拒收与错误换线自愈（EH `?nl=`） |
| 4 | `SearchSource` | `null` | `search(request)`, `supportedMediaKinds`, `supportedScopes`, `supportedFilters`, `supportsExcludeTags`, `isDirectorySearch` | 关键字/标签/作者/角色搜索、高级筛选与目录式搜索（GalleryEpic） |
| 5 | `DirectorySource` | `null` | `loadDirectory(section, page, query)`, `directorySections()`, `loadedOnly(section)` | 分类、标签、作者/女优/演员、Coser、作品/系列目录页 |
| 6 | `AuthProvider` | `AuthProvider.None` | `mode: AuthMode`（`None` / `FormCredentials` / `JwtBearer` / `WebViewCookie` / `CookieImport` / `AgeConfirmation`）, `requiresAuthGate`, `loginWithCredentials`, `importCookies`, `logout`, `currentAuthState`, `defaultCookies(host)`, `decorateRequestHeaders(request, host)` | 账号登录、Cookie 导入、常驻 Cookie（EH `nw=1`）、按主机严格隔离请求头（Iwara Bearer JWT） |
| 7 | `LinkResolver` | `null` | `canHandle(url)`, `canonicalize(url)`, `resolve(url): ResolvedLink?` | 分享链接 / 剪贴板 / 站内链接路由为 `ResolvedLink.Feed` / `Video` / `Gallery` / `Directory` / `Novel` |
| 8 | `HostRouter` | `HostRouter.Standard(allHosts)` | `activeHost(routeKey)`, `candidateHosts()`, `rewriteUrl(url, host)`, `reportHostFailure`, `reportHostSuccess` | 多镜像站点的路由选择与故障切换（MissAV、JMComic 使用 `MirrorLeaseRouter`） |
| 9 | `MediaTransportHook` | `MediaTransportHook.None` | `isHlsUrl(url)`, `requiresFullResponseUnwrap(url)`, `responseProbeBytes`, `shouldBufferResponse(prefix, contentLength)`, `unwrapMediaBytes(url, bytes)`, `extraMediaHeaders(url)` | 对候选响应判断是否缓冲和解包，并提供媒体请求头。`contentLength` 为 `null` 时表示长度未知。 |
| 10 | `ImageUnscrambler` | `ImageUnscrambler.None` | `computeStripCount(chapterId, scrambleId, filenameStem)`, `computeSlicePlan(imageHeight, stripCount)` | 纯 Kotlin 图页条带反混淆几何计算（JMComic `JmcomicStripMath`） |
| 11 | `SeriesSource` | `null` | `loadChapters(seriesId)` | 读取连载章节目录，供详情选集与作品订阅刷新使用 |
| 12 | `NovelSource` | `null` | `loadNovelDetail(url)`, `loadVolumeChapters(volumeUrl)`, `loadChapterContent(chapterUrl)` | 读取书籍、按需展开分卷、加载章节正文与插图 |
| 13 | `WorkCommentSource` | `null` | `loadComments(url, offset)` | 作品和单话评论分别分页。宿主从 `workFeatures()` 读取布局和评论能力 |

有原站视频或音轨文件的插件声明 `NATIVE_VIDEO_DOWNLOADS` 或 `NATIVE_AUDIO_DOWNLOADS`，在作品的 `downloadStreams` 中用 `isSiteDownload` 标记站点提供的文件。`refreshDownloadStreams` 应返回刷新后的同类文件，以便保留任务原先的下载方式。图集支持原图时声明 `ORIGINAL_IMAGES`。如果直接下载原图需要独立的原站请求，可通过 `GallerySource.originalImageSource` 提供给明确选择原图的下载任务。有原站归档确认页时声明 `NATIVE_GALLERY_ARCHIVES` 并提供 `archiveDownloadUrl`。 [用户入口](SITE_CHANNELS.md#下载)

### 1.3 传输、会话与错误契约

- **`HttpClientAdapter`**（`core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttp.kt`）  
  站点插件唯一允许使用的 HTTP 传输接口（生产由 `:core:network` 的 `SiteHttpClient` 实现，单测由 `FakeHttpClientAdapter` 实现）。提供底层 `execute(request: SiteHttpRequest): SiteHttpResponse`、`currentRouteKey(urls)` 以及便捷方法 `getText`、`getBytes`、`postForm`、`postJson`。  
  `SiteHttpRequest` 携带 `siteId`、`method`（`GET`/`POST`/`HEAD`）、`kind`（`PAGE`/`API`/`IMAGE`/`MEDIA`/`PROBE`）、`headers`、`body`、`followRedirects`、`allowCookies`、`allowCache`、`allowRetry`、`rangeHeader`、`authEpoch`、`timeoutMs` 和可选的 `maxResponseBytes`。`SiteHttpResponse` 自带 `bodyText()`、大小写无关 `header()`/`headers()`、`contentRange`、`retryAfterSeconds`（同时解析秒数与 RFC HTTP-date）。
- **`SiteSessionStore`**（`core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteSessionStore.kt`）  
  按 `SiteId` 严格隔离的凭证存储接口（生产由 `:core:security` 的 `SessionVault` 实现，单测用 `InMemorySiteSessionStore`）。支持 Cookie（`getCookies`/`saveCookies`/`removeCookies`/`replaceCookies`）、Bearer Token、Username、通用 Secret，以及**每次凭证变更单调递增的 `authEpoch(siteId)`**，用于在并发登录/登出场景下终止过期的在途请求。
- **`SiteException`**（`core/model/src/main/kotlin/com/raven/app/core/model/SiteException.kt`）  
  强类型异常体系，取代易碎的字符串匹配：`Network`、`RateLimited(retryAfterSeconds)`、`AuthRequired`、`Forbidden(isChallenge)`、`NotFound`、`QuotaExceeded`、`ParseError`、`TlsError`、`Unsupported`、`Cancelled`。通过 `toDownloadErrorCategory()` 直接映射给下载重试调度器。

### 1.4 `SiteRegistry` 目录快照与 Koin 自动装配

- **`SiteRegistry`**（`core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteRegistry.kt`）：
  - 构造时构建有序不可变快照，检测到重复 `SiteId` 直接 `require` 失败。
  - **刻意不保存任何可变 `current` 站点**；当前激活站点由 `SettingsDataStore` 与 UI ViewModel 响应式状态管理。
  - 提供查询：`allPlugins()`、`allDescriptors()`、`get(siteId)`（仅活跃站点）、`record(siteId)`（含随基础包分发的冻结站点）、`require(siteId)`（对退役站点自动抛出带提示的 `SiteException.Unsupported`）、`byPrimaryKind(kind)`、`supportingKind(kind)`、`withCapability(cap)`、`findForHost`、`findForRequestHost`、`findForMediaHost`、`isRegisteredSiteHost`、`resolveLink(url)`、`resolveLinkFromText(text)`。
- **Koin Multi-binding 自动装配**：
  1. 五个站点模块各自通过 `bind SitePlugin::class` 注册单例。
     - `sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSitesModule.kt`（`videoSitesModule`，13 站，首站默认 `hanime1`）
     - `sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicSitesModule.kt`（`comicSitesModule`，12 站：6 漫画 + 6 连载漫画）
     - `sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GallerySitesModule.kt`（`gallerySitesModule`，11 站）
     - `sites/audio/src/main/kotlin/com/raven/app/sites/audio/AudioSitesModule.kt`（`audioSitesModule`，1 站）
     - `sites/novel/src/main/kotlin/com/raven/app/sites/novel/NovelSitesModule.kt`（`novelSitesModule`，2 站）
  2. 从 v1.1.1 开始，五个模块在 VPS 分发的基础包中经 `SiteBase.create` 组装。宿主的 `SiteBootstrap` 验证 APK 固定的摘要，再由 `SiteRegistry.installBase` 一次安装全部插件，按 `SiteId.ALL_LIVE` 严格排序并校验**零缺失、零重复、顺序完全一致**。
  3. `RavenApplication` 加载 `allRavenKoinModules`（共 10 个宿主 Koin 模块），并由 `AppDiGraphTest` 在纯 JVM 单测中持续守卫。

---

### 1.5 启动同步与站点热更新

APK 固定 39 站基础包的索引和摘要。`SiteBootstrap` 通过 `SiteBaseCache` 校验本机缓存，缺失或损坏时才下载基础包。首次安装且没有可验证的缓存时，离线模式仅提供本地内容。加载基础包后再恢复可用目录。

首帧后和应用重新进入前台时先检查 [GitHub 签名目录](https://github.com/ywclgl258/Raven-Plugins/tree/main/android/v1)，主源不可用或无法通过校验时，尝试 VPS 的 `/raven/sites/index.json`。清单未改动时使用 ETag 和本地缓存。只下载本地缺失或损坏的包，校验清单签名、版本和包摘要后，整批写入不参与备份的 DataStore，再更新 `SiteRegistry.catalog`。每次从同一个来源获取清单、签名和所需包，两个来源的 ETag 不混用。同步失败保留上次可用目录。

- `active` 正常显示。临时维护或停用用 `maintenance` 或 `disabled`，恢复时改回 `active`。永久退役用 `retired`，保留原有 ID 和离线记录。省略旧站 ID 会导致整个更新被拒绝。
- Android 10 及以上可执行独立签名的 DEX。站点解析、允许的 API 请求和已有密码登录流程可随清单更新。新增站点仅开放受限的匿名能力。Android 7 至 9 继续使用已校验的基础包实现、状态清单和兼容的 JSON 规则。
- 域名授权、账号权限、浏览器验证、年龄确认、加密存储、下载和播放引擎由宿主管理。新增凭据接收地址、鉴权方式或媒体协议仍需更新宿主。
- 构建、双签名、模拟器验证以及新增独立站点见[更新服务手册第 8 至 10 节](../deploy/update-server/README.md)。

#### 站点改版的独立交付

从 1.2.4（61）起，Android 10 及以上的插件可携带由 Rust 源码构建的 WebAssembly 解析器。宿主在隔离进程内提供解释器，模块不导入系统函数，不携带原生动态库。插件请求仍经过宿主的域名、会话和资源限制。双签名清单同时绑定共享运行库与各站 DEX。

- 调整页面结构、分页、搜索、公开频道和目录跳转时，优先修改站点插件及其共享解析器。新解析操作放入 `site_ops.rs` 或现有站点分发函数，让基础实现与可下发模块执行相同代码。插件携带解析器新增的操作，宿主无需增加对应的 JNI 入口。
- 公开频道随共享运行库发布。更新及离线恢复时，宿主按已验签的运行库摘要各读取一次频道表，保留账号入口，拒绝重名覆盖。带完整签名描述的站点按其签名描述处理。目录项可指定同站列表目标。受挑战会话、强制登录、年龄确认或专用宿主适配器限制的路径继续使用原有处理流程。
- 纯站点维护保持 `release.properties`、`app/site-base.sha256` 和宿主兼容下限不变。执行 `:tools:site-canary:workerTest`，为改动添加不依赖宿主解析回退的样例，再按[双清单步骤](../deploy/update-server/README.md#同时准备常规和-v3-清单)验证完整更新。确实需要新系统权限、账号授权或播放协议时，另列宿主需求并说明原因。

#### 账号列表和听单的独立更新

宿主使用随 APK 构建的 `account-reads.json` 授权原站只读请求。授权包含已有账号列表、请求路径、可选筛选参数和默认菜单。首次接入的 ASMR 使用原有收藏状态接口和听单目录，旧基础包也能读取全部收藏与全部听单。

- 已支持此协议的宿主在更新和离线恢复时，向已验签的隔离插件发送 `inspect / account-menu-v1`。插件可用 `AccountReadMenu` 调整入口名称、列表类型、排列和筛选值。老插件没有菜单时沿用 APK 默认值。使用独立签名来源的站点不会继承原站账号权限。
- 仅宿主侧的原站适配器读取会话、发起请求并解析私有响应。列表可以省略筛选值，或者使用长度不超过 64 的字母、数字、下划线和连字符。插件不能通过该协议指定域名、路径、请求头、分页参数名或写入操作。听单内容继续通过当前账号的临时分组标识访问。
- 发布前运行 `:tools:site-canary:workerTest` 和账号列表契约测试。设备脚本先核对 Debug APK 内的 DEX、摘要和构建输出。`compatibility` 套件另用 `app/site-base.sha256` 校验正式版基础包，在隔离类加载器下检查收藏、分组、退出登录与冻结记录。离线运行可预先将同摘要 DEX 放在 `build/device-site-base/<摘要>.dex`。

设备端的 `runtime` 套件使用真实隔离运行库和四个站点 DEX，测试服务器仅监听设备本机。CI 自动准备这些测试文件。Windows 开发环境已安装 `wasm32-unknown-unknown` 目标时，可在仓库根目录运行以下命令复现。

```powershell
.\gradlew.bat :tools:site-canary:bundleSites '-Psite=mangacopy,copynovel,hanime1,asmr100'
$fixtures = New-Item -ItemType Directory -Force -Path build/device-site-fixtures
foreach ($name in 'worker','mangacopy','copynovel','hanime1','asmr100') {
    Copy-Item -LiteralPath "tools/site-canary/build/site-plugins/$name.dex" -Destination $fixtures.FullName
}
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest '-Praven.siteTestAssets=../build/device-site-fixtures'
pwsh -File .\scripts\ci-device-suite.ps1 -Suite runtime
```

上述按站点选择的构建只生成测试子集。准备完整插件清单前，按发布手册重新执行全量构建。

### 1.6 作品详情和阅读设置

站点只需提供 `commentSource` 即可使用宿主默认的漫画、图集和小说评论入口。若需要调整模块，覆盖 `workFeatures()` 并返回宿主支持的标识。以下示例让小说先展示标签，再展示简介，把主题设置放到一级工具栏，按指定顺序排列「更多设置」。

```kotlin
override suspend fun workFeatures() = WorkFeatures(
    layout = WorkLayout(
        detail = listOf(WorkSection.TAGS, WorkSection.DESCRIPTION, WorkSection.COMMENTS),
        menu = ReaderMenuLayout(
            top = listOf(ReaderTopAction.SEARCH, ReaderTopAction.BOOKMARK, ReaderTopAction.LISTEN),
            toolbar = listOf(ReaderSection.CATALOG, ReaderSection.COMMENTS, ReaderSection.THEME, ReaderSection.SETTINGS),
            more = listOf(ReaderSection.TYPOGRAPHY, ReaderSection.READING, ReaderSection.TTS, ReaderSection.EXPORT),
            left = ReaderSection.PREVIOUS,
            right = ReaderSection.NEXT,
            sideRow = ReaderSideRow.PROGRESS,
        ),
        discussion = DiscussionLayout(avatar = CommentAvatar.SMALL, dividers = false),
    ),
    comments = commentSource,
)
```

`detail` 和 `reader` 分别控制详情和阅读菜单。省略或传 `null` 保留原顺序。显式列表只展示所选的可用模块，按各自区域内的相对顺序排列。宿主保留返回、阅读设置入口和必需的章节、音轨。菜单没有可用设置项时恢复本地设置分类。相同标识不可重复，未知标识会使本次声明回退到基础实现。

| 区域 | 宿主支持的标识 |
|---|---|
| 简介区 | `DESCRIPTION`、`TAGS` |
| 正文区 | `VIDEOS`、`CHAPTERS`、`PREVIEWS`、`TRACKS`、`COMMENTS`、`RELATED`，按媒体类型取可用项。小说目录和宽屏音轨保持原有位置 |
| 漫画和图集设置 | `SCOPE`、`LAYOUT`、`APPEARANCE`、`CONTROLS`、`FILTER`、`DISPLAY`、`AUTO_PAGE`、`EXPORT` |
| 小说设置 | `TYPOGRAPHY`、`THEME`、`READING`、`TTS` |
| 漫画和小说一级工具栏 | `COMMENTS` 控制在线评论入口。漫画在支持单话评论时也显示话末预览 |

#### 阅读器菜单

`WorkLayout.menu` 接受 [ReaderMenuLayout](../core/model/src/main/kotlin/com/raven/app/core/model/ReaderMenuLayout.kt)。插件只选择宿主已有组件，不能提供可执行界面、任意网址或颜色。所有列表按声明排序，省略时沿用宿主默认值。不适用的功能自动略过，如图集没有连载目录、单页模式没有双页偏移、离线阅读没有在线评论。

| 字段 | 控制范围 |
|---|---|
| `top` | 顶栏使用 `ReaderTopAction`。漫画和图集可选 `DETAIL`、`BOOKMARK`、`FAVORITE`。小说可选 `BOOKMARK`、`SEARCH`、`AUTO_SCROLL`、`LISTEN`。正在滚屏或听书时始终保留停止操作 |
| `toolbar`、`more` | 一级和二级菜单使用 `ReaderSection`。可选上表设置项及 `CATALOG`、`COMMENTS`、`PREVIOUS`、`NEXT`、`SETTINGS`。漫画和图集另有 `MODE`、`SPREAD`、`THUMBNAILS`、`BOOKMARKS`。小说的 `EXPORT` 导出文本 |
| `left`、`right` | 两侧按钮也可用上述标识，默认为上一章和下一章。传 `null` 隐藏对应按钮。左右不能指定同一个操作 |
| `sideRow`、`progressBelow` | `PROGRESS` 把两侧按钮放在进度条旁，`TOOLBAR` 放在工具栏旁。`DEFAULT` 对漫画和图集采用前者，对小说采用后者。`progressBelow = true` 将进度条放在工具栏下方 |

两侧按钮、一级菜单、二级菜单依次占用入口。一级最多五项，与侧边按钮同排时最多四项，超出项自动移入二级菜单。若二级菜单没有可用项，恢复可用的本地分类。一级设置快捷方式直达对应页面。旧字段 `reader` 仍决定默认设置分类和阅读器评论总开关，显式指定 `reader` 时需包含 `COMMENTS` 才能查看阅读器评论。单独隐藏工具栏入口可改 `toolbar`，保留条漫画末预览。

现有阅读站点把常用操作放在下面这些位置。宿主会根据当前作品和阅读模式过滤不可用的按钮，双页偏移只在双页模式下出现。

| 插件 | 常用操作 |
|---|---|
| E-Hentai、ExHentai、nhentai | 缩略图、作品评论、阅读模式、双页偏移 |
| 禁漫天堂 | 目录、相册评论、阅读模式、双页偏移 |
| Hitomi、WNACG | 缩略图、阅读模式、色彩滤镜、双页偏移 |
| 包子漫画、嬉皮漫画、漫蛙2 | 目录、阅读模式、自动翻页、双页偏移 |
| 瓜子漫画、热辣漫画 | 目录、阅读模式、排版与画面、双页偏移 |
| 4KHD、Everia | 缩略图、色彩滤镜、导出、阅读模式 |
| 4KUP | 缩略图、作品评论、自动翻页、阅读模式 |
| XXCosplay、Cosplaytele | 缩略图、自动翻页、双页偏移、阅读模式 |
| GalleryEpic、FoamGirl、Cosblay、Coswives、BuonDua、PixiBB | 缩略图、自动翻页、导出、阅读模式 |
| 哔哩轻小说 | 目录、排版、导出。首页的最近更新支持翻页，可分别打开文库分类、周榜、月榜和完结精选。 |

#### 评论显示与交互

`WorkLayout.discussion` 接受 `DiscussionLayout`，同一配置用于话末预览、评论面板和作品详情中的评论列表。

| 字段 | 默认与范围 |
|---|---|
| `previewCount`、`previewLines`、`collapsed` | 每话最多预览 6 条，允许 0 至 20，0 关闭预览。可查看更多时每条最多 3 行，允许 1 至 10。默认展开，折叠时等用户展开再加载 |
| `avatar`、`style` | 头像可选 `HIDDEN`、`SMALL`、`MEDIUM`、`LARGE`，默认 `MEDIUM`。正文字号和间距可选 `COMPACT`、`STANDARD`、`RELAXED`，默认 `STANDARD` |
| `showTime`、`showLikes`、`dividers` | 默认显示已有时间、点赞数及列表分隔线。点赞数只控制展示 |
| `detailCount` | 详情内嵌列表默认预览 15 条，允许 1 至 50 |

`workFeatures()` 只声明能力，禁止在声明期间发起网络请求。Android 10 及以上客户端先用 `inspect` 或 `inspect-public` 请求 `work-v3`。若旧运行库返回站点描述，按顺序尝试 `work-v2` 和 `work-v1`，仍无声明时沿用基础能力。向旧宿主返回声明时，运行库会隐藏依赖扩展选项的交互。相同插件实例复用检查结果。

- `WorkFeatures.comments` 获取整部作品的评论。即使详情页收到章节链接，也要解析到所属作品。
- `WorkFeatures.chapterComments` 可选。阅读器优先使用该来源，条漫默认在每话末尾按需展示前 6 条评论。入口和预览均使用当前章节地址，直接从作品地址开始阅读时，插件可通过 `item.extra["chapterUrl"]` 提供实际章节地址。单话无评论或失败时，不能混入作品评论。
- `work-comments` 请求的 `chapter` 默认为 `false`，仅向声明支持单话评论的运行库发送 `true`。作品或章节 URL 必须属于本站，首个偏移量为 0，每页最多 100 条，ID 和正文不能为空，头像需匹配允许的媒体域名。下一页偏移量必须递增，末页返回 `null`。有可靠总数时可返回 `total`。

使用 `WorkFeatures.interactions` 分别声明作品和单话的站点操作。仅在站点提供对应接口时启用 `CommentAction.POST`、`REPLY` 或 `LIKE`。发送时通过 `work-interact` 传递 `CommentCommand`，回复和站点点赞必须携带目标 ID。正文有 1000 个 UTF-16 代码单元的传输上限。插件通过 `CommentOptions` 进一步限制去除首尾空白后的 Unicode 码位数。

- 在 `WorkCommentPage.targets` 中返回稳定的作品或章节编号 `subjectId`，以及可操作评论的 ID 和回复数。没有稳定 ID 的行仅展示。楼中楼通过 `WorkReplySource` 分页读取，`work-comments` 传递根评论的 `replyId`。发送回复时使用用户选中的那条评论 ID。
- `CommentOptions.localLikes` 启用独立的「本机喜欢」。宿主在 `noBackupFilesDir` 下按站点、作品或单话、评论 ID 保存选择。可取消，无需登录，操作不经过站点插件或网络，记录不参与站点点赞统计。插件无法读取本机喜欢。
- 拷贝漫画和轻小说的作品区可发评论和回复，漫画单话可发吐槽，三者都启用本机喜欢。正文为 3–200 个码位。表单参考 Kira 的[漫画与单话实现](https://github.com/caolib/kira/blob/f4f71fab7b4a7175d4ee34433ee4b906c40978f2/lib/api/manga/manga_api.dart#L650-L757)和[小说实现](https://github.com/caolib/kira/blob/f4f71fab7b4a7175d4ee34433ee4b906c40978f2/lib/api/novel/novel_api.dart#L507-L545)。
- 隔离插件使用临时会话标记。宿主只为同站、固定 API 域名、与当前操作精确匹配的评论表单附加登录凭据。每次操作限一次 POST，禁用 Cookie、重定向、重试和回退重发。拷贝要求 HTTP 2xx 且响应明确返回业务码 200。独立新增站点仍为匿名只读。

首次启用需要支持此协议的宿主和共享运行库。后续可单独发布站点 DEX，按现有流程递增站点版本和清单修订号，并验证两份签名。布局声明不改变清单格式、账号权限或网络策略。调整已支持的操作开关、字数限制、楼中楼解析或阅读布局可以更新插件。涉及新增登录写入路径或表单权限、原生组件、本机存储方式时，仍需更新宿主。可参考 [独立测试站点](../tools/site-canary/src/siteTest/kotlin/com/raven/app/sites/portable/SampleSitePlugin.kt) 和 [隔离进程测试](../app/src/androidTest/kotlin/com/raven/app/WorkPluginIsolationTest.kt)。

#### 只读评论和视频评论

通过 `readOnlyDiscussion` 声明浏览和本机喜欢。它不开放发布、回复或站点点赞。HTML 列表可用 `discussionPage` 去重并分段返回，每次最多 100 条。仅将有稳定编号的行放入 `CommentTargets.replyCounts`。内嵌视频评论缺少稳定编号时使用 `positionalCommentId`，宿主会跳过喜欢按钮。

| 站点 | 评论来源与边界 |
|---|---|
| E-Hentai、ExHentai | 从画廊页读取，页面提供同画廊的展开链接时读取完整列表。ExHentai 沿用登录和访问检查。 |
| nhentai | 通过公开的 `/api/v2/galleries/{id}/comments?page=N` 分页，按 `gallery_id` 校验归属并按评论编号去重。阅读页和图集共用作品评论。 |
| 禁漫天堂 | 读取相册评论。章节链接须包含所属相册，不把相册讨论标成单话讨论。 |
| 4KUP | 读取图集第一页返回的 WordPress 评论和嵌套回复，受页面解析上限约束。 |
| Iwara | 视频和图集分别按 `video/id`、`image/id` 分组。分页按原始条数推进。 |
| Hanime1、R34V、Pornhub | 展开详情已有评论，不推断额外分页地址。 |

播放器在展开后加载分页数据，离线时只用现有预览。视频和阅读器共用评论翻页、去重与本机喜欢。热辣漫画仍保留原有详情解析，不声明未经验证的评论入口。

### 1.7 站点列表的本机筛选

站点频道右上角的筛选仅匹配当前列表。多个关键词取交集。筛选期间暂停自动翻页，可手动再载一页。清除后恢复原列表，筛选结果不覆盖原浏览位置。筛选词不写入搜索历史，不发送给站点。

- 复用作品的时长、页数、评分、语言、标签、作者及阅读权限等字段。缺失数据不参与分组。连载章数不会被算作画廊页数。
- 插件可用 `MediaItem.extra["filter.维度名"]` 提供短选项，例如 `filter.文库`、`filter.字幕` 或 `filter.榜单变化`。每项最多读取 6 个扩展字段，维度名最多 12 字符，选项最多 32 字符。使用可公开显示的分类文字，避免标识符、链接、登录信息和个人数据。
- ASMR100 可搜索声优，按单人或多人、字幕、评分和时长筛选。哔哩轻小说取书卡上的文库和连载状态。热辣漫画按本期和上期排名显示新上榜、上升、持平或下降，同时保留阅读权限提示。
- nhentai 的关键词匹配包含日文原题。Hitomi 支持按作品类型筛选，WNACG 识别合集和连载中标记。
- 只展示能区分已加载作品的维度。单个维度再次点选可取消。不同维度同时生效。视频标注画质来自列表，播放时仍以实际返回的流为准。

目录的查询范围由插件声明。单页快照使用 `DirectorySource.loadedOnly`，不请求第二页。仅支持分页浏览的目录使用 `filterLoadedPages`，在已加载的所有页内筛选，清空筛选后继续翻页。两者都不会把筛选词发送给站点。支持真实目录查询的插件继续实现 `loadDirectory` 的查询参数。

### 1.8 详情页关联作品

JAV.GURU、Xasiat 只读取详情 HTML 已有的作品卡片。沿用列表的域名与作品地址校验，同一作品只保留一条，排除当前作品，最多展示 24 条。缺少可识别的卡片时隐藏推荐区。

### 1.9 退役站点与冻结插件

已退役站点只剩身份（`SiteId.RETIRED_*` 与 `RETIRED_HOSTS`），实现全部移除：历史条目显示「已归档」，无法再打开。

少数站点需要继续展示用户**已经收藏或下载**的作品（当前为 CosersLove 和 Cospie）。这类站点登记在 `SiteId.FROZEN` 中，最后一版实现照常随基础包分发，但：

- `SiteRegistry.get()` 只返回活跃站点，冻结站点**永远不会**进入切站面板、跨站搜索、host 发现与链接解析；
- `SiteRegistry.record()` 额外返回冻结实现，仅供阅读器、片库与封面/媒体等**记录链路**按显式站点 ID 解析；
- `SiteCatalog.active` 无条件排除冻结站点，因此离线未同步目录时同样不会被列出；
- 远端目录中该站条目保持 `retired`，版本、摘要与历史包不再更新。

冻结插件由所属模块以顶层工厂提供（例：`:sites:gallery` 的 `frozenGallerySitePlugins`），再由 `:tools:site-canary` 的 `SiteBase.create` 显式追加到基础包清单，**不进** `bind SitePlugin::class` 多绑定，也不计入在线站点数。

## 2. `SiteKit` 公共协议工具库参考

所有跨站共享的纯 Kotlin 协议算法均沉淀在 `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/`，**零 Android / OkHttp 依赖**，可直接在 JVM 单测中做字节级往返测试。

| 工具类 | 源码路径（相对 `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/`） | 核心能力与公开 API | 使用站点 / 消费者 |
|---|---|---|---|
| `Base62Packer` | `Base62Packer.kt` | Dean Edwards `eval(function(p,a,c,k,e,...)` 纯 Kotlin 解包器；支持 2–62 进制，单遍（single-pass）token 替换防止字典值被二次展开；API：`unpack(source)`、`unpackAll(html)`、`encodeBaseToken(value, base)` | `MissavSitePlugin` |
| `DualLanguageMerger` | `DualLanguageMerger.kt` | 无原生 `OR` 语种语法时的双流归并分页器；通过 `DualCursor(pageA, indexA, pageB, indexB)` 编码为 `"pA,iA,pB,iB"` 字符串游标，支持 `DualMergeStrategy.DESCENDING_NUMERIC_ID`（按数字 ID 降序合并最新流）和 `INTERLEAVED`（热门流交替归并），自动跨流去重 | `NhentaiSitePlugin`、`HitomiSitePlugin`、`WnacgSitePlugin` |
| `MirrorLeaseRouter` | `MirrorLeaseRouter.kt` | 实现 `HostRouter` 的路由键控镜像租约路由器；默认租约 10 分钟（`DEFAULT_LEASE_DURATION_MS = 600_000L`）、故障冷却 2 分钟（`DEFAULT_FAILURE_COOLDOWN_MS = 120_000L`）；当网络切换/代理变化导致 `routeKey` 变更或当前节点失败时，通过 `Mutex` 串行探活并自动切至健康镜像；支持 `invalidate()` | `MissavSitePlugin`、`JmcomicSitePlugin` |
| `LruCache` | `LruCache.kt` | 线程安全（`synchronized`）有界 LRU 缓存，支持可选全局/单条 TTL 过期、懒淘汰与主动 `evictExpired()`；API：`get`、`put`、`getOrPut`、`getOrPutSuspend`、`remove`、`clear`、`size` | `IwaraSitePlugin`、`EhSharedEngine`、`NhentaiSitePlugin`、`HitomiSitePlugin`、`WnacgSitePlugin`、`JmcomicSitePlugin`、`WordPressPhotoEngine` |
| `HtmlUrlCleaner` | `HtmlUrlCleaner.kt` | 纯 Kotlin HTML 文本清理与 URL 编解码；API：`cleanText`（清零宽字符/BOM/NBSP/合并空白）、`decodeBasicHtmlEntities`、`encodePathSegment`（空格编码为 `%20`）、`encodeQueryParam`、`decodeUrlComponent`、`deduplicateImageExtension`（修复 `1.webp.webp`）、`stripFragment`（移除 `#fragment` 保持 Referer 洁净） | 站点插件 |

以下实现在所属站点模块内。核心层通过 `SiteRegistry` 获取站点提供的能力接口。

| 模块 | 实现 | 职责 |
|---|---|---|
| `:sites:comic` | [ManwaImageAesProtocol.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ManwaImageAesProtocol.kt) | 漫蛙2 图页解包。插件提供 `MediaTransportHook`，读图和网络层通过钩子处理候选图页。 |
| `:sites:comic` | [JmcomicStripMath.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicStripMath.kt) | 计算 JMComic 的条带数量和重组计划，由 `ImageUnscrambler` 提供。`JmcomicBitmapUnscrambler` 按计划渲染并约束位图尺寸和输出体积。 |
| `:sites:video` | [RouPngProtocol.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/RouPngProtocol.kt) | 解析 SSR `ev`，识别 PNG 前缀，再从 `roUd` 块解包播放清单或分片。 |
| `:sites:gallery` | [CossoraAesProtocol.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CossoraAesProtocol.kt) | 解析 Cosplaytele 的内嵌视频信息并解包 HLS 播放地址。 |

> 站点模块内的共享工具位于各自模块包中。
> - `:sites:video`：`VideoSiteSupport`（统一 429 重试与 `Retry-After` 退避、镜像重试 `fetchHtmlWithMirror`、CF/DDoS-Guard 挑战检测、时长/播放量/星级解析、本地筛选与首页 `HomeFeed` 组装）。
> - `:sites:comic`：`EhSharedEngine`（共享给 E-Hentai 与 ExHentai）、`CopyHotApiSupport`（拷贝与热辣漫画共享官方 3.1.1 签名头生成、设备身份派生、响应体/章节乱序重组解析）、`ComicUrl`（无 OkHttp 依赖的 RFC 感知 URL 构建/解析器，自动转义非 ASCII 与引号）；连载漫画（6 站）复用同一 `ComicUrl` 做主机校验与路径解析。
> - `:sites:gallery` 的 `WordPressPhotoEngine`、`PhotoSiteConfig`、`PhotoPageAddress` 和 `GalleryUrlUtils` 负责写真列表与详情的解析和路由。
> - `:sites:audio` 的 `Asmr100QueryBuilder` 和 `Asmr100Parsers` 分别处理查询构造与响应解析。

---

## 3. 全部 39 个在线站点维护总表

按 `SiteManifest.entries` 的次序排列。插件文件位于各模块的 `src/main/kotlin/com/raven/app/sites/<模块>/`。主机列给出默认主机及部分相关域名，完整授权范围由描述符和宿主共同约束。退役站点不计入现役表。

能力列列出实际提供的可选接口。`Video` 也为音声提供播放详情，`Auth` 表示存在非空的访问或登录模式，年龄确认、网页验证、私人频道授权分别判断。各站共用的路由与限速策略不重复列出。`SiteGuideContractTest` 会用生产注册表核对表格顺序、实现、主机、认证模式和能力。

### 3.1 视频站点（`:sites:video`，13 站）

| `SiteId` | 实现 | 主机 | 认证模式 | 能力 | 维护要点 |
|---|---|---|---|---|---|
| `hanime1` | `HanimeSitePlugin.kt` | `hanime1.me`（无镜像）；媒体：`*.hanime1.me`, `*.hembed.com` | `WebViewCookie`，导入会话后解析用户 ID，供账号频道使用 | `Feed`, `Video`, `Search`, `Link`, `Auth` | Laravel SSR，公开浏览与搜索使用 `/search`，账号列表使用 `/user/<uid>/…`。详情优先读 `video#player source[src]`（按 `size` 标清晰度），兜底 `JsExtractor.extractJsStringVar(html, "source")`。支持多标签包含 |
| `r34v` | `R34vSitePlugin.kt` | `rule34video.com`（无镜像） | `FormCredentials`（`GET /login/` 取 `remember_me_csrf_token`，`POST /login/`，校验 `PHPSESSID`） | `Feed`, `Video`, `Search`, `Directory`, `Link`, `Auth` | KVS SSR；`div[data-video-card-id]` / `div.item.thumb` 卡片；详情用 `JsExtractor.extractBraceObject(..., "flashvars")` 提取 `video_url` / `video_alt_url[2..4]` 多清晰度 MP4 + `a[href*=download=true]` 下载流；支持 `categories`/`works`/`artists`/`models`/`tags` 目录，空频道目录仅保留旧链接；时长/评分支持本地后置过滤 |
| `iwara` | `IwaraSitePlugin.kt` | `www.iwara.tv` / `iwara.tv`；API：`apiq.iwara.tv`, `api.iwara.tv`；媒体：`*.iwara.tv`（图片 `i.iwara.tv`，片源 `files[q].iwara.tv`） | `JwtBearer`（邮箱登录后由宿主交换访问令牌（`/user/login`、`/user/token`）；**`Authorization: Bearer` 严格仅发往 `API_HOSTS`**；`Origin`/`x-site` 发往 Iwara 域） | `Feed`, `Video`, `Gallery`, `Search`, `Link`, `Auth` | REST JSON；0-based 分页（`page = request.page - 1`, `limit = 20`），每次响应动态重算 `totalPages`；搜索参数 `type` **强制复数** `videos`/`images`；`files*.iwara.tv` 必须附 `X-Version = SHA-1("${fileId}_${expires}_${salt}")`，缺失 `Source` 时热拉 `/main.*.js` 刷新盐值（10 分钟冷却、5 秒超时）；订阅、喜欢与播放列表校验 `authEpoch` 防串号；`GallerySource` 自动剔除图集内的视频附件 |
| `missav` | `MissavSitePlugin.kt` | `missav.ws` / 镜像 `missav.media`；媒体：`*.mrstcdn.store` | `None` | `Feed`, `Video`, `Search`, `Directory`, `Link` | `MirrorLeaseRouter` 驱动 `.ws`/`.media` 自动切镜像；链接规范化去除语言前缀（`/cn/`、`/ja/`）；详情用 `Base62Packer.unpackAll(html)` 单遍解包提取 UUID `playlist.m3u8`；目录支持 `/genres` 与 `/actresses` |
| `rouvideo` | `RouvideoSitePlugin.kt` | `rou.video`；媒体：`rn221.xyz`, `rn252.xyz` | `None` | `Feed`, `Video`, `Search`, `Directory`, `Link`, `MediaTransportHook` | TanStack Start SSR；详情页用 `RouPngProtocol.extractEvFromHtml` + `decodeEv`（Base64 后逐字节减偏移 `k`）解出 `/api/hls/<id>` 与 `thumbVTTUrl`；**挂载 `RouPngProtocol.transportHook`**，由播放器 DataSource 透明剥离 PNG `roUd` 壳并 zlib 解压 m3u8/TS |
| `pornhub` | `PornhubSitePlugin.kt` | `www.pornhub.com` / `pornhub.com`；媒体：`*.phncdn.com` | `None` | `Feed`, `Video`, `Search`, `Directory`, `Link` | 双 DOM 解析：优先桌面端 `li.pcVideoListItem`，自动回退移动端 `li[data-video-vkey]`；详情从 `flashvars_*` 的 `mediaDefinitions` 数组（`JsExtractor.extractBalanced(..., '[', ']')` + 正则兜底）提取多档 HLS/MP4，排序 HLS 优先、高分辨率优先；目录支持分类、演员、频道及公开播放列表 |
| `hohoj` | `HohojSitePlugin.kt` | `hohoj.tv`，媒体域 `cdn-1.ggjav.com`、`video-7.ggjav.com` 与 `video-8.ggjav.com` | `None` | `Feed`, `Video`, `Search`, `Directory`, `Link` | 分类与演员目录，`p` 分页，验证同源播放器及作品 ID 后读取 HLS 清单 |
| `leakgallery` | `LeakGallerySitePlugin.kt` | `leakgallery.com`，媒体域 `cdn.leakgallery.com` | `None` | `Feed`, `Video`, `Search`, `Directory`, `Link` | 匿名读取首页、关键词和标签首批。详情优先使用原站播放器。仅遇到浏览器验证时，允许用同一作品公开卡片中明确给出的 MP4 和基础资料，详见第 5.2 节。 |
| `javmenu` | `JavMenuSitePlugin.kt` | `javmenu.com`，主播放器使用 `2608.xbv2608.com` HLS，兼容旧 `*.cdn2020.com` | `None` | `Feed`, `Video`, `Search`, `Directory`, `Link` | 首页使用有码在线分区，另有华语、动画和 AI 短剧。四个分区均提供在线、日、周、月榜。有码、无码、欧美另提供演员榜和系列目录。详情可进入同编号前缀的作品列表。分类按 `page` 翻页，关键词用 `/search?wd=`。详情按作品核对主播放器，只有元数据时保留详情。封面图床不能用作 HLS 来源。 |
| `javguru` | `VideoArchiveSites.kt` 中的 `JavGuruSitePlugin` | `jav.guru`，封面 `cdn.javguru.cc`，媒体域见 `GuruMirror` | `None` | `Feed`, `Video`, `Search`, `Link` | AV 分组。数字作品 ID。优先使用作品页直接声明的媒体，否则按按钮解析 [六路原生源](JAV_GURU_MIRRORS.md)，保留原站选源 |
| `xasiat` | `VideoArchiveSites.kt` 中的 `XasiatSitePlugin` | `www.xasiat.com` 及站内媒体子域，图床 `pic.xascdn.li` | `None` | `Feed`, `Video`, `Search`, `Link` | 最新、热门和高分频道分别分页。公开搜索可能拒绝单字符，检查时可用完整词复核。识别 MP4 或 HLS，无直链时保留原站入口。 |
| `huazidm` | `HuaziSitePlugin.kt` 中的 `HuaziSitePlugin` | `www.huazidm.com` | `None` | `Feed`, `Video`, `Search`, `Link` | 目录和选集走公开接口，仅请求所选集的播放地址。搜索可能需要验证。 |
| `mxfuns` | `MxFunsSitePlugin.kt` 中的 `MxFunsSitePlugin` | `www.mxfuns.com` | `None` | `Feed`, `Video`, `Search`, `Link` | 分类页分页，解析分集和原站播放页公开的媒体地址，保留网页入口。 |

### 3.2 漫画站点（`:sites:comic`，6 站）

| `SiteId` | 实现 | 主机 | 认证模式 | 能力 | 维护要点 |
|---|---|---|---|---|---|
| `ehentai` | `EhentaiSitePlugin.kt` | `e-hentai.org`；媒体：`*.ehgt.org`, `*.hath.network` | `WebViewCookie`（可选登录） | `Feed`, `Gallery`, `Search`, `Link`, `Auth` | 共享 `EhSharedEngine`；UA 用标准移动浏览器 UA；默认注入 `nw=1`；分类采用位掩码 `f_cats = 1023 xor categoryBit`；列表强制 `inline_set=dm_l` 并通过 `a#unext[href]` 游标翻页；详情分页预览缓存（`previewPageCache` 64 桶）；支持 `fullimg.php` 原图、`509.gif` 配额检测、`rejectCrossHostImageRedirect = true` 与 `?nl=<token>` 换线自愈 |
| `exhentai` | `ExhentaiSitePlugin.kt` | `exhentai.org`；媒体：`*.ehgt.org`, `*.hath.network` | `WebViewCookie`（要求本人登录） | `Feed`, `Gallery`, `Search`, `Link`, `Auth` | 共享 `EhSharedEngine`；导入 Cookie 前**必须实测能拉取并解析真实画廊列表**才持久化，防止 Sad Panda / 白屏脏会话写入；401/403、重定向循环（`ProtocolException("follow-up")`）或缺少 `.itg`/`#gn`/`#img` 均转为 `SiteException.AuthRequired`；详情预览与列表缩略图解析时将 `exhentai.org/t/` 与 `s.exhentai.org/t/` 改写为无需 Cookie 的 `ehgt.org` 镜像路径 |
| `nhentai` | `NhentaiSitePlugin.kt` | `nhentai.net`；媒体：`*.nhentai.net`（动态下发） | `None` | `Feed`, `Gallery`, `Search`, `Link` | 评论使用单独的分页接口，列表保留日文原题。公共 `/api/v2/` REST API（`Cache-Control: no-cache`），使用标准移动浏览器 UA；API JSON 采用 60 秒 LRU 缓存与互斥串行请求，列表/图片按站点配置分别间隔 1 秒与 300ms（`paceImageHosts` 将 `*.nhentai.net` 图床纳入站点图片节流），429 冷却 60 秒；调用 `/api/v2/cdn`（30 分钟缓存）并严格正则白名单 `^[it]\\d*\\.nhentai\\.net$` 校验图片与缩略图主机；路径经 `HtmlUrlCleaner.deduplicateImageExtension` 消除 `.webp.webp` 并校验 `^galleries/<mediaId>/...`；`CHINESE_AND_JAPANESE` 通过 `DualLanguageMerger` 合并中文与 `-language:chinese` 日文流；图页换线/重试复用缓存的画廊与 CDN 列表，不再重复请求 API |
| `hitomi` | `HitomiSitePlugin.kt` | `hitomi.la`；API/索引：`ltn.gold-usergeneratedcontent.net`；媒体：`*.gold-usergeneratedcontent.net` | `None` | `Feed`, `Gallery`, `Search`, `Link` | 纯二进制静态索引协议：**零远程 JS 执行**。分页通过 HTTP 206 `Range` 请求读取 4 字节大端 `.nozomi`（每次 `12 * 4 = 48B`，校验 `Content-Range`）；关键词检索使用 `SHA-256` 前 4 字节遍历 464B 磁盘 B-Tree（上限 16 层 + 环检测）；`gg.js` 仅用正则提取 `b` 前缀、`var o` 与 `case` 桶映射（10 分钟缓存），算出 `w{1+server}`/`atn` 或 `btn` URL；元数据并发 `Semaphore(3)` |
| `wnacg` | `WnacgSitePlugin.kt` | `www.wnacg.com`；封面：`t2/t3.wnimg1.ru`, `t4.qy0.ru`；图源：`img2/img5.wnimg1.ru`, `img5.qy0.ru` | `None` | `Feed`, `Gallery`, `Search`, `Series`, `Link` | 桌面页面按语言映射分类。系列按链接中的 `sid` 核对归属，按 `aid` 提取章节。新版阅读页读取 `mReader.initData` 图页数组。旧版读取 `document.writeln` 中的 `imglist` 并剔除末尾收藏提示图。检查图床和声明页数。 |
| `jmcomic` | `JmcomicSitePlugin.kt` | `jmcomic-zzz.one` / 镜像 `18comic.ink`, `jmcomic-zzz.org`, `18comic.vip`；CDN：`cdn-msp[2\|3].(18comic.ink\|jmcomic-zzz.one)` | `None` | `Feed`, `Gallery`, `Search`, `Series`, `Link`, `ImageUnscrambler` | 4 镜像 10 分钟租约 `MirrorLeaseRouter`（按 `routeKey` 变更自动失效，单次探活 5s、手动限 3 次重定向校验同站点）；支持多章节漫画（`#chapters` 虚拟流）；阅读页解析脚本变量 `scramble_id`/`aid`/`speed`，通过 `JmcomicStripMath` 计算 `stripCount` 与 `unscrambleSeed`（`"$chapterId:$scrambleId:$filenameStem"`），由 `:core:media` 的 `JmcomicBitmapUnscrambler` 重组位图。旧版阅读链接与章节优先。新版阅读菜单须与作品编号一致，且封面指向同一作品的阅读页。跳转到站内 `/login` 时报告 `AuthRequired`，不跟随登录页或改用其他镜像。 |

### 3.3 连载漫画站点（`:sites:comic`，6 站）

| `SiteId` | 实现 | 主机 | 认证模式 | 能力 | 维护要点 |
|---|---|---|---|---|---|
| `mangacopy` | `MangacopySitePlugin.kt` | `www.mangacopy.com`；镜像 `copymanga.com` / `www.copy4000.com`；API：`api.copy202601.com` 等（`MirrorLeaseRouter` 动态刷新 `network2`）；热辣兜底簇：`mapi.hotmangasg.com` 等；桌面 HTML AES 兜底 | `JwtBearer`（`POST /api/v3/login` 密码加盐后传参，token 附带 `Token <token>`） | `Feed`, `Gallery`, `Search`, `Directory`, `Series`, `Link`, `Auth` | 复刻 CopyManga 3.1.1（85）完整握手头（`COPY/3.1.1`、`X-Auth-Timestamp`/`X-Auth-Signature` HMAC-SHA256、`umstring`、`dt`、稳定 `device`/`pseudoid`）；三层抗 210 容灾链：官方 App API（`chapter2` 按 `words` 索引重排）→ 热辣同源 API 簇 → 桌面端 HTML AES-CBC；内置 `LruCache` 缓减高频限流，按 [Kira 漫画接口](https://github.com/caolib/kira/blob/0716f48f46b8cf17636fc6f8ec0a1607a728c4b5/lib/api/manga/manga_api.dart) 区分 `h5/homeIndex2`、`update/newest` 和 `comics`。更新分页从首页实际消耗的原始行数继续，旧列表回退保留自己的游标。COPY 专用首页和更新请求不转发到 HOT |
| `relamanhua` | `RelamanhuaSitePlugin.kt` | `m.relamanhua.org`；镜像 `www.relamanhua.com` / `www.hotmangasd.com` / `2024manga.com`；API：`mapi.hotmangasg.com` / `api.manga2026.xyz` / `mapi.fgjfghkk.club`（`MirrorLeaseRouter`） | `JwtBearer` | `Feed`, `Gallery`, `Search`, `Series`, `Link`, `Auth` | 与拷贝同源的热辣漫画（HotManga）独立插件，复刻 HotManga 客户端签名头；支持 `discoverIndex` 首页、`freeComic`/更新/人气/题材/推荐分区、直接 `/chapter/` JSON 免重排读图、作者/关键字搜索、登录与 `LruCache` |
| `manwa2` | `Manwa2SitePlugin.kt` | `manwauu.cc`，镜像含 `manwari.cc`、`manwaan.cc` | `None` | `Feed`, `Gallery`, `Search`, `Series`, `Link`, `MediaTransportHook` | 进入前先通过 302 跳转解析真实可用主机，避免 `POST /api/cate` 被重定向为 `GET 405`；支持 `/api/cate` 与 HTML 兜底、`/api/search`、详情/章节/图页 JSON、`base.js` 动态提取 `AES_KEY`、多 CDN 线路自动轮换（`reloadUrlOnError`），并通过 `ManwaImageAesProtocol` 在 `:core:network` 透明解密 `/en_images/` AES-256-CBC 图页 |
| `baozimh` | `BaozimhSitePlugin.kt` | `tw.webmota.com` / `www.baozimh.com` / `cn.baozimh.com` / `www.twmanga.com`（`MirrorLeaseRouter`） | `None` | `Feed`, `Gallery`, `Search`, `Series`, `Link` | 支持 25 个题材、4 个地区和 2 种连载状态。详情标签和 `/classify` 组合链接可还原 `/api/bzmhq/amp_comic_list` 的筛选条件，历史 `type_rexue` 入口映射到现用的 `rexie`。另有 `/list/new` 与 `/search`；对 `page_direct` 缩略图规整与多分页章节（`章节_N.html`）自动拼接；遇到 `404` 自动尝试 `CHAPTER_FALLBACK_HOSTS`（`www.webmota.com` 等）；支持阅读图源 CDN 自动切线与人机验证拦截显式报错（不绕过） |
| `hipmh` | `HipmhSitePlugin.kt` | `m.hipmh.com` / `hipmh.com`，API `hipapi1.s3file.top`，阅读器 `reader.hipmh.top` | `None` | `Feed`, `Gallery`, `Search`, `Directory`, `Series`, `Link` | 作者页读取作者作品卡片。标签与题材页读取各自编号再分页请求 `/v1/mangas`，列表展示作者和统计数据。关键词优先走 `/v1/search`。旧 `weekly` 请求继续走人气列表。章节目录可跨页读取，图源出错时可切换 `hip-tx-*` 与 `hip-cf-*` 线路 |
| `guazimanhua` | `GuazimanhuaSitePlugin.kt` | `www.guazimanhua.com`；图源 `img.guazicdn.com` | `None` | `Feed`, `Gallery`, `Search`, `Series`, `Link` | 通过 `/top.php` 提供日、周、月、总人气和新作、收藏、畅销榜。列表 `/category.php` 支持大类 `cid`、细分标签 `tid` 与连载状态，搜索链接兼容 `/search.php`；详情 `/comic.php?id=` 用 `application/ld+json` 递归抽取章节目录；阅读页 `/chapter.php?id=` 图页 URL 内嵌 HTML，直接正则收集并按序分页 |

### 3.4 写真站点（`:sites:gallery`，11 站）

| `SiteId` | 实现 | 主机 | 认证模式 | 能力 | 维护要点 |
|---|---|---|---|---|---|
| `4khd` | `FourKhdSitePlugin.kt` | `www.4khd.com`；媒体：`i0.wp.com`, `pic.4khd.com` | `None` | `Feed`, `Gallery`, `Search`, `Link` | `PhotoRouteScheme.QueryParamWithPathSearch`：列表/分类用 `?query-3-page=N`，搜索用 `/search/<q>/page/N`（规避搜索页 query 参数恒返第 1 页的站点缺陷）；帖子路径 `/content/<yearBucket>/<slug>.html[/<page>]` 取 `<slug>` 作稳定 ID；`ul.page-links li.numpages` 多内容页经 `PhotoPageAddress` 扁平化；图片限定含 `pic.4khd.com` 或 `/4KHD-beautifulGirls`；`GalleryUrlUtils.isChallengeHtml` 避免被站点被动 Cloudflare JS 检测脚本误判 |
| `everia` | `EveriaSitePlugin.kt` | `everia.club`；媒体域**刻意留空**（每帖轮换 `fujibox.top`/`karubox.top` 等外链图床） | `None` | `Feed`, `Gallery`, `Search`, `Link` | 标准 `PhotoRouteScheme.WordPressPath`；日期路径 `/YYYY/MM/DD/<slug>[/<page>]/`；`div.rt-holder` 卡片；多页 `div.page-links`；因图床域不固定，`mediaDomains` 与 `allowedUrlSubstrings` 均留空，靠 `figure img` 精准排除站点头像与广告。必需的图集续页仅在请求超时时重试该页一次，仍失败时保留错误，不返回残缺图集。 |
| `4kup` | `FourKupSitePlugin.kt` | `4kup.net`；媒体：`blogger.googleusercontent.com` | `None` | `Feed`, `Gallery`, `Search`, `Directory`, `Link` | 标准 `PhotoRouteScheme.WordPressPath`；GeneratePress 单页文章 `/<slug>/`；文章 `img[src]` 多为 `data:image/gif` 占位图，高清原图在 `a.thumb-photo[href]`，启用 `preferAnchorHref = true` 与 `allowedUrlSubstrings = setOf("googleusercontent.com")` |
| `galleryepic` | `GalleryEpicSitePlugin.kt` | `galleryepic.com`；媒体：`static.galleryepic.xyz` | `None` | `Feed`, `Gallery`, `Search`, `Directory`, `Link` | Next.js 站点，`PhotoRouteScheme.GalleryEpicRoutes`（`/en/cosplays/N`、`/en/coser/<id>/N`、`/en/character/<id>`、`/en/parody/<id>`）；`SearchSource.isDirectorySearch = true`，搜索查 `/en/cosers/N?coserName=<q>`；详情用 `ImageExtractionSpec.NextJsRscUuidPayload` 从 RSC `"images":[...]` 抽出全部 UUID 拼为 `https://static.galleryepic.xyz/image/<uuid>`；`<dl><dt>/<dd>` 抽 Cosplayer/Character/Series/Contents；Coser 分页器严格限定前缀 `/en/coser/<id>/` |
| `cosplaytele` | `CosplayteleSitePlugin.kt` | `cosplaytele.com`；媒体：`*.cossora.stream`（视频） | `None` | `Feed`, `Video`, `Gallery`, `Search`, `Directory`, `Link`, `MediaTransportHook` | 标准 `WordPressPath`；`strictPrimaryContainer = true` 锁定 `div#gallery-1` 隔离底部 `.crp_related` 推荐缩略图；`blockquote` 解析 Cosplayer/Character/Series；内置 `CossoraAesProtocol` 扫描并解密 `https://cossora.stream/embed/<uuid>` AES-256-CBC 加密的 HLS 视频，通过 `GalleryDetail.embeddedVideos` 独立呈现，并通过 `VideoSource` + `MediaTransportHook`（补 `Referer: https://cossora.stream/`）在播放器中直接播放 |
| `foamgirl` | `FoamGirlSitePlugin.kt` | `foamgirl.net`，媒体域 `cdn.foamgirl.net` | `None`（可能需要网页验证） | `Feed`, `Gallery`, `Search`, `Link` | 关键词走 `?post_type=post&s=`，按 `/page/N` 读取同一查询，图集用 `/<id>_<page>.html` 分页。兼容 `#image_div` 与 `#content`，仅返回页面可见的图片，遇到站点验证时提示用户。 |
| `xxcosplay` | `XxCosplaySitePlugin.kt` | `xxcosplay.com`，媒体域 `media.xxcosplay.com` | `None` | `Feed`, `Video`, `Gallery`, `Search`, `Directory`, `Link` | `/albums/<slug>` 作品：灯箱图片按原站顺序成为图页，灯箱内 `<video>` 成为 `GalleryDetail.embeddedVideos`。仅含视频的作品在列表中以 `VIDEO` 条目出现并带 `#video-N` 片段，经 `VideoSource` 在视频详情页播放（补 `Referer: https://xxcosplay.com/`）；图文混合作品保留图集入口并带「含视频」角标。`/search?q=` 支持分页。视频 ID 由作品标识和片段序号共同确定。 |
| `coswives` | `CoswivesSitePlugin.kt` | `coswives.com`，图片 `media.coswives.com`、`coswives-cdn.b-cdn.net` | `None` | `Feed`, `Gallery`, `Search`, `Directory`, `Link` | 列表按 `?page=N` 翻页，`/popular` 为热门榜。关键词 `/?q=` 与标签 `/?tag=` 与 `/cosplayer/<slug>` 作者、`/character/<slug>` 角色各自独立。详情只启用有站内链接的署名，并保留关联作品。详情从 RSC `imagesArray` 读取正文，只接受两个媒体主机下的 HTTPS `/collections/` 图片。 |
| `cosblay` | `CosblaySitePlugin.kt` | `cosblay.com`；媒体：`c1.cosblay.com` | `None` | `Feed`, `Gallery`, `Search`, `Link` | GeneratePress 写真站，列表 `div.inside-article` + `a.page-numbers` 翻页，分类 `/category/<slug>`。文章路径 `/<id>.html`，多内容页 `/<id>.html/<page>` 由 `.post-page-numbers` 驱动；正文图限定 `cosblay.com/wp-content/uploads/`。关键词搜索使用 `/?s=` 和 `/page/N/?s=`，不把文章分页当作搜索翻页。 |
| `buondua` | `BuonDuaSitePlugin.kt` | `buondua.com` 及其图床子域 | `None` | `Feed`, `Gallery`, `Search`, `Link` | 最新、热门、`/?search=` 和 `/tag/<slug>` 各自按 `start` 翻页，详情提供标签和相关图集，按 `page` 分页。页数和张数匹配时按需加载正文，使用 `PhotoPageAddress` 恢复原图位置 |
| `pixibb` | `PixiBBSitePlugin.kt` | `hub.pixibb.com`、`cosplay.pixibb.com`、`sexy.pixibb.com`、`www.pixieugirls.com` | `None` | `Feed`, `Video`, `Gallery`, `Search`, `Directory`, `Link` | 主分类为写真。`/models/` 支持目录翻页和完整名称查找。写真、视频详情保留模特、标签和相关作品，`/model/` 与 `/tag/` 分开翻页。作品按域名、路径和媒体类型区分。写真合并正文分页，视频从站点的播放列表提取外部分集入口 |

### 3.5 音声站点（`:sites:audio`，1 站）

| `SiteId` | 实现 | 主机 | 认证模式 | 能力 | 维护要点 |
|---|---|---|---|---|---|
| `asmr100` | `Asmr100SitePlugin.kt` | `www.asmr-100.com`，API 含 `api.asmr-200.com` | `JwtBearer` | `Feed`, `Video`, `Search`, `Directory`, `Link`, `Auth` | 作品详情与音轨树分开读取。按文件夹和格式整理音轨，区分在线播放与原站下载。纯图片作品可显示元数据，不能算音轨播放成功。 |

### 3.6 轻小说站点（`:sites:novel`，2 站）

| `SiteId` | 实现 | 主机 | 认证模式 | 能力 | 维护要点 |
|---|---|---|---|---|---|
| `linovelib` | `LinovelibSitePlugin.kt` | `www.linovelib.com` / `linovelib.com` | `None` | `Feed`, `Novel`, `Link` | 从书页进入目录和章节，合并正文分页与插图。使用 `ResolvedLink.Novel` 恢复章节位置，未提供站内搜索。 |
| `copynovel` | `CopynovelSitePlugin.kt` | `www.mangacopy.com` | `JwtBearer` | `Feed`, `Novel`, `Search`, `Directory`, `Link`, `Auth` | 书籍详情按卷展示，选卷后再加载章节。[Kira 小说接口](https://github.com/caolib/kira/blob/0716f48f46b8cf17636fc6f8ec0a1607a728c4b5/lib/api/novel/novel_api.dart)使用 `books` 的热门和更新两种排序，每页 18 条。小说仅访问 COPY 节点，不转到 HOT。账号归属和拷贝漫画共享，书籍路由及章节访问权限单独校验。 |

---

## 4. 关键协议深度速记

### 4.1 `rou.video`：SSR `ev` 载荷 + PNG `roUd` 壳解包

```mermaid
sequenceDiagram
    participant P as RouvideoSitePlugin
    participant M as UnwrappingMediaDataSource
    participant R as RouPngProtocol（sites:video）
    participant Exo as Media3 ExoPlayer

    P->>P: fetchHtml(/v/&lt;id&gt;) → extractEvFromHtml() → decodeEv()
    P-->>Exo: VideoStream（/api/hls/ 地址，HLS）
    Exo->>M: open(DataSpec)
    M->>R: shouldBufferResponse(prefix, contentLength)
    alt PNG 前缀
        M->>M: 从偏移零读取包装响应，最多缓冲 64 MiB
        M->>R: unwrapMediaBytes(url, rawPngBytes)
        R-->>M: 解压 roUd 并返回内容类型
        M-->>Exo: 解包后应用字节范围和响应头
    else 非 PNG 响应
        M-->>Exo: 给出前缀和后续流
    end
```

`MediaTransportDataSourceFactory` 从 `SiteRegistry` 获取该站点的 `MediaTransportHook`。新站可在自己的模块实现钩子，让核心处理缓冲上限和 Media3 范围语义。

### 4.2 `Iwara`：SHA-1 签名盐值自愈与凭据主机隔离

1. **签名公式**：访问 `files.iwara.tv` / `filesq.iwara.tv` 的 `/file/<fileId>?expires=<ts>` 时必须携带 `X-Version = sha1Hex("${fileId}_${expires}_${salt}")`。
2. **盐值热刷新**：若首次返回的片源数组缺失 `"Source"` 档位，`fetchSignedSources` 在 `saltMutex` 锁保护下（冷却 10 分钟、超时 5 秒）拉取 `https://www.iwara.tv` 首页 -> 正则定位 `/main.<hex>.js` -> 正则提取新 salt -> 重试片源接口；**仅当重试结果确实包含 `"Source"` 才覆盖内存中的 `currentSalt`**。
3. **凭据隔离与 `authEpoch`**：`decorateRequestHeaders` 保证 `Authorization: Bearer <jwt>` **只**注入 `apiq.iwara.tv` / `api.iwara.tv`，绝不泄露给 CDN 或普通网页域；订阅流 `/subscriptions/videos` 在发请求前与返回后两次比对 `sessionStore.authEpoch(SiteId.IWARA)`，防止切换账号导致串数据。

### 4.3 `Hitomi`：`.nozomi` + 464B B-Tree + 正则 `gg.js`

- **列表分页**：`index-<lang>.nozomi` 与 `popular/year-<lang>.nozomi` 为 4 字节 Big-Endian Int32 ID 数组；按 `Range: bytes=<offset>-<offset+47>` 每次拉取 12 条（48B），并校验 HTTP `206` 与 `Content-Range` 精确匹配。
- **关键词检索**：读取 `galleriesindex/version` -> 计算关键词 `SHA-256` 前 4 字节 -> 从 `galleries.<ver>.index` 偏移 `0` 开始每次 Range 读取 `464` 字节 B-Tree 节点（最多 16 层，含 `visited` 环检测）-> 命中后按 `(offset, length)` 读取 `galleries.<ver>.data` 得到画廊 ID 集合。
- **`gg.js` 路由**：严禁运行远端 JS。`parseGgRouting` 用正则解析 `b: '<num>/'`、`var o = 0|1;` 与 `case <bucket>: o = 0|1; break;`。单图路由桶由图片 64 位 SHA-256 hash 尾部计算：`bucket = (hash.takeLast(1) + hash.takeLast(3).take(2)).toInt(16)`。

### 4.4 `E-Hentai` / `ExHentai`：`f_cats`、`#unext` 与 `?nl=` 自愈

- **分类掩码**：总掩码 `ALL_CATEGORIES_MASK = 1023`，选中某分类 bit 时计算 `f_cats = 1023 xor categoryBit`（EH 协议中为排除位）。
- **翻页游标**：列表页提取 `a#unext[href]` 作为 `FeedPage.nextCursor`，下次请求直接带入 `FeedRequest.cursor`（经严格 HTTPS + 同域 + 路径白名单校验）。
- **图片坏节点自愈**：阅读页提取 `nl('<token>')` 存入 `GalleryPage.reloadToken`。当 `GalleryPageRepository` 遇到跨站跳转（`rejectCrossHostImageRedirect = true`）、非挑战 403、TLS 或网络异常时，调用 `reloadUrlOnError(cause, page)` 自动拼出 `?nl=<token>` 重拉单页 HTML 以切换 H@H 节点。

### 4.5 `WordPressPhotoEngine` 与无状态分页 `PhotoPageAddress`

多页写真文章（如 4KHD、Everia）各内容页的图片数量不固定。`PhotoPageAddress` 把每个逻辑页编码为无状态 URL：

```text
https://www.4khd.com/content/2026/sample.html/2#15-2-4
                                                │  │ └─ offset: 第 2 内容页内第 5 张（0-based）
                                                │  └─── contentPage: 文章第 2 个内容分页（1-based）
                                                └────── flatIndex: 整本写真第 15 页（1-based）
```

即使应用进程重启或离线续传恢复，阅读器/下载器无需缓存整本页表即可精确定位任意单页；若远端站点调整分页导致图片后移，`PhotoPageAddress.resolveImage` 会自动向后容错扫描最多 `MAX_DRIFT_PAGES = 4` 个内容页并保持 `flatIndex` 不变。

---

## 5. 上游站点改版排障手册

### 5.1 如何区分插件错误和站点限制

1. 先跑 `:tools:site-canary:test` 与对应站点模块的契约测试。`SiteGuideContractTest` 在无网络的条件下加载五个模块，核对第 3 节、媒体类型、能力声明、搜索范围与认证门槛。示例代码需要按第 6 节单独编译。
2. 运行 `:tools:site-canary:run` 时指定报告输出路径。每站分别记录首页、搜索、详情，详情使用新插件实例和可用的公开条目。结果要检查 JSON 中的 `outcome`、`reason` 与 HTTP 状态。进程正常退出只代表报告已生成。遇到短词被拒时，探针仅对视频搜索的单字符 404 或漫画的单字符 `Unsupported` 换词一次，保留两次请求记录并标记 `alternate-query`。
3. 根据首页提供的请求或首个可用分区，用 `nextPage` 和 `nextCursor` 复核下一页是否产生新的有效条目。没有续页、没有可复用请求、遇到门槛分别记录。频道筛选和账号列表应另行测试。
4. 登录、年龄确认和网页验证保留原有门槛。没有可播放源、只含元数据或图片的样本不能证明播放成功。若服务器直接拒绝详情请求，记录实际状态，禁止将空页视为成功。公开检查不验证媒体字节、登录态、私人列表、下载完成或后台播放。

历史逐站核验明细已归档至仓外，当前各站路径与回归边界见 [39 站本地验收记录](archive/RAVEN_39_VALIDATION.md)；网站状态会随时间和网络环境变化。

### 5.2 LeakGallery 详情页返回浏览器验证

正常详情必须同时匹配最终作品编号、页面规范链接（如有）、媒体记录和播放器文件。验证页以外的 403、作品错配、无效播放器等错误保持原样。列表页正常 HTML 也可能包含防护服务名称，不能仅凭该字符串判断验证失败。

仅当 `isChallenge` 为真时，插件才查询已读的匿名卡片。每个实例最多短存 128 条，5 分钟后过期。没有记录时，最多重新读取一次公开首页。只接受相同规范链接、相同编号、唯一且标为视频的记录。`file_path` 必须是`cdn.leakgallery.com` 下的相对 MP4 路径。不根据预览图或标题推测文件地址，不接受外域、查询参数和路径穿越。

公开卡片仅提供标题、封面、时长等基础资料，播放源标为“公开列表”。没有可匹配记录时保留原验证提示。冷启动时不在首页的搜索或标签作品仍可能需要本人访问原站。插件不保存验证凭据，也不使用账号态。排障时应分别记录详情页响应、是否使用公开卡片和独立的媒体响应头检查，避免将网页验证误报为已解除。

**平板实播复测（仅 Debug，API 26 及以上）**

1. 按[基础包构建说明](../deploy/update-server/README.md#11-站点基础包)生成 DEX，核对 `sha256.txt`、`app/site-base.sha256` 和 Debug APK 的 `SITE_BASE_SHA256`。离线部署时，将同一 DEX 以只读方式放在 Debug 应用私有目录 `no_backup/site-base/<摘要>.dex`，宿主仍按 APK 内固定的摘要校验。
2. 使用 `.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest -Praven.testInstalledBase=true` 构建，分别安装 Debug APK 和测试 APK。此开关只用于基础包测试，避免测试包中的站点类遮蔽宿主动态加载的实现。执行常规仪器测试时去掉开关，重新构建测试包。
3. 仅在允许访问公开站点、串流真实媒体的测试设备上执行 `adb shell am instrument -w -r -e class com.raven.app.LeakGalleryPlaybackAndroidTest -e ravenLivePlayback true com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`。默认跳过。该测试确认 41 个基础实现来自同一个内存 DEX 加载器，分别记录独立更新的站点，并确认生效的 LeakGallery 仍为基础实现，取首页前两条标注时长至少 20 秒的作品实播，再仅对第一条的详情请求模拟验证页，核对同一作品的公开列表流。播放器静音输出到屏外 Surface，检查首帧、持续出帧和中点跳转后续播。结果不包含画面或媒体地址。
4. 前台实播使用 `adb shell am instrument -w -r -e class com.raven.app.LeakGalleryScreenAndroidTest -e ravenVisiblePlayback true com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`。会在屏幕上播放并沿用系统音量。使用已解锁、允许播放的专用测试设备。选择公开列表中时长至少 340 秒、最接近 680 秒的视频。默认连续播放 600 秒，距片尾只剩 5 秒时提前结束。可用 `-e ravenPlaySeconds 30` 短测，`-e ravenSample 1` 选择第二条符合条件的作品。
5. 两项测试都先启动 Debug 桌面入口，避免平板冻结后台进程或拒绝后台拉起播放器。前台测试必须让 Compose 在采样之间完成界面更新，才能把 Media3 交给 `PlayerView`。通过 `RavenScreenTest` 日志检查窗口可见性、视频表面的时间戳、解码计数、音轨和拖动后续播。播放时钟前进不足以证明视频已显示。设备静音、切到后台、缺少视频或音轨时应保留测试失败原因，不替用户调整系统设置。

### 5.3 已处理问题：拷贝漫画第三方客户端业务码 210（2026-11-26）

- **实测环境**：Android 17 平板，正式包 `0.6.0` / `versionCode 10`。
- **触发路径**：拷贝漫画主页「继续阅读」进入第 02 话，阅读后返回作品详情；详情已显示第 02 话和 31 页，但选集区域显示「暂无章节」，下方展示上游错误与「重试」。
- **上游原意**：接口返回业务码 `210`，提示第三方/破解客户端受到限制，要求安装官方最新版并等待 1 小时；提示中包含 `copy4000.com/download`。这不是 HTTP 429，当前证据也不能证明是 Raven 请求频率导致。
- **已落地修复**：`MangacopySitePlugin.kt` 的 `api()` 已将业务码 `210` 独立建模为 `SiteException.Forbidden(isChallenge = true)`（与 JSON 解析错误分离）；`loadChapters()` 已透传 `CancellationException` 与全部章节组失败错误，且已补齐 `210` 响应、章节报错透传、`loadGalleryPage` 规范 URL 与异常 hex 回归测试。
- **后续实网排查点**：仍需在真机/实网核对触发 210 的具体 API 路径、请求头、镜像与账号/网络条件，并在 UI 评估章节失败状态下的重试频控提示。

当某个在线站点突然加载失败、空列表或无法播放时，按“**异常类型 -> 根因定位 -> 最小修复 -> 契约测试回归**”四步处理：

| 现象 / 报错类型 | 高概率根因 | 优先排查文件与定位手法 | 标准修复动作 |
|---|---|---|---|
| `SiteException.ParseError`（列表空 / 缺播放源 / 缺页码） | 上游 HTML CSS 选择器、JS 变量名或 JSON 字段改版 | 1. 用浏览器/curl 抓取目标页源码<br>2. 对照插件中的 `parseCards` / `parseDetail` / `extractStreams` 选择器与正则<br>3. 检查 `looksEmpty` 避免误把真实空搜索当成改版 | 更新选择器/字段解析，优先使用 `JsExtractor` 平衡提取；**把新页面脱敏片段补充进对应 `*PluginTest.kt` 夹具** |
| `SiteException.Forbidden(isChallenge = true)` | Cloudflare / DDoS-Guard 拦截或被动脚本误判 | 检查响应头 `cf-mitigated` 及 HTML 是否含真实正文标记；查看 `VideoSiteSupport.isChallengeHtml` / `GalleryUrlUtils.isChallengeHtml` | 若为被动脚本误判（如 4KHD），在 `contentMarkers` 补入稳定的页面特征标记；若为真实挑战，引导用户切换网络/代理或等待冷却 |
| `SiteException.AuthRequired`（尤其 `exhentai`、`iwara`、`r34v`、`hanime1`） | 登录表单字段变更、CSRF 名称改名、Cookie 过期或 Sad Panda | 检查 `loginWithCredentials` / `importCookies` 的校验逻辑（如 `hanime1` 是否仍以 `GET /login -> 404` 判成功、`r34v` CSRF 字段名、`eh` `ALLOWED_SESSION_COOKIES`） | 更新表单字段/成功判定；切勿降低 `ExHentai` 的实测验证门槛 |
| 图片加载 403 / 裂图 / 白屏 | 防盗链 `Referer`、新增图床 CDN 域名或图片路径规则变化 | 核对插件 `SiteDescriptor.networkProfile.mediaDomains` 与 `mediaReferer`；核对 `NhentaiSitePlugin.ALLOWED_CDN_HOST_REGEX`、`WnacgSitePlugin.IMAGE_HOSTS`/`COVER_HOSTS`、`JmcomicSitePlugin.CDN_HOSTS` | 在对应 `mediaDomains` 与站点白名单常量中补充经核实的新 CDN 域名；确保 `RavenImageExtras.SiteIdKey` 正确透传 |
| 视频无法起播 / 仅低画质 / HTTP 403 | 片源 URL 过期、签名盐值更新、容器解包变化 | 1. `iwara` 检查 `DEFAULT_SALT` 与 `mainScriptRegex`/`saltRegex`<br>2. `rou.video` 检查 `ev` 正则和 `roUd` 块标志<br>3. `cosplaytele` 检查 `CossoraAesProtocol` 的解析规则<br>4. 播放中过期时检查 `VideoSource.refreshStreams` | 在协议所属的 `:sites:*` 模块补充 JVM 夹具，核心解包和字节范围由 `UnwrappingMediaDataSourceAndroidTest` 覆盖。 |
| 镜像站全部超时 / 404（MissAV / JMComic） | 旧镜像域名失效或切换新域 | 检查 `MissavSitePlugin.DESCRIPTOR.mirrorHosts`、`JmcomicSitePlugin.ALL_HOSTS` 及 `MirrorLeaseRouter` 探活路径（如 JMComic `/albums?o=mr`） | 替换或追加已实测可达的新镜像域名（优先放 `ALL_HOSTS` 头部），并同步更新 `CDN_HOSTS` 与 `LinkResolver` 单测 |
| 仅在真机/模拟器崩溃，JVM 单测全绿 | **Android ART ICU `PatternNative` 严格正则语法报错** | 查看 Logcat `PatternSyntaxException` 堆栈对应的 `Regex(...)` 常量 | 立即转义所有字面量 `}`、`]`（见第 6.4 节）并运行真机/模拟器烟测 |

**快速单测回归命令**（Windows PowerShell）：
```powershell
$env:ANDROID_HOME = "D:\Android\Sdk"
.\gradlew.bat :core:site-spi:test :sites:video:test :sites:comic:test :sites:gallery:test :app:testDebugUnitTest --no-daemon
```

---

## 6. 实战教程：从零接入一个新站点

### 6.1 完整 6 步接入清单

> **站点清单唯一来源**：`core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt`。
> `SiteId.VIDEO_SITES` 等分组列表、站点切换器分组、`check-redlines.ps1` 的站点与域名白名单、
> `audit-stats.ps1` 统计的站点数全部从该表派生。**不要在任何其他地方再维护一份站点清单。**

1. **注册强类型 `SiteId` 并在 manifest 登记一行**（两处都要改，缺一处测试会红）  
   1) 在 `SiteModels.kt` 的 `SiteId.companion` 中新增常量（如 `val EXAMPLE = SiteId("example")`）；  
   2) 在 `SiteManifest.kt` 的 `entries` 中加入一行：  
   ```kotlin
   entry(SiteId.EXAMPLE, SiteGroup.VIDEO, "example.invalid", "cdn.example.invalid")
   ```  
   第三个参数是主域名（用于派生硬编码域名红线），其后可变参数是镜像 / API / 媒体域。
   `ALL_LIVE`、各分组列表、`LIBRARY_SOURCES` 与前端分组会自动跟着变。连载漫画站用
   `SiteGroup.SERIAL_COMIC`，并把 `primaryKind` 设为 `MediaKind.SERIAL_COMIC`。
2. **实现 `SitePlugin` 插件类**（放到对应模块 `sites/video`、`sites/comic`、`sites/gallery`、`sites/audio` 或 `sites/novel`）
   - 仅依赖 `:core:model`、`:core:common`、`:core:site-spi` 与 `jsoup` / `kotlinx.serialization`，**禁止引入 Android Framework、OkHttp、Room 或其他站点实现类**。
   - **写真站快捷通道**：若新站是标准 WordPress 或 Next.js 写真站，无需重写抓取逻辑，直接编写一个 `PhotoSiteConfig` 委托给 `WordPressPhotoEngine`（参考 `EveriaSitePlugin.kt`，约 100 行代码即可完整支持列表、分页、搜索、详情、无状态页码与外链解析）。
3. **注册到对应 Koin 模块**  
   在 `VideoSitesModule.kt` / `ComicSitesModule.kt` / `GallerySitesModule.kt` / `NovelSitesModule.kt` / `AudioSitesModule.kt` 中新增一行：
   ```kotlin
   single { ExampleVideoSitePlugin(http = get()) } bind SitePlugin::class
   ```
   重建并[发布基础包](../deploy/update-server/README.md#11-站点基础包)及其对应的 APK 后，`SiteBase.create` 会按 `SiteId.ALL_LIVE` 顺序装配插件。协议 v2 的独立匿名站点另受宿主和设备版本约束，详见[独立站点解析包](../deploy/update-server/README.md#9-独立站点解析包协议-v2)。
4. **编写纯 JVM 契约单测**  
   使用模块内的测试适配器（如 `FakeHttpClientAdapter`）与按需创建的 `InMemorySiteSessionStore` 覆盖：URL 构建、列表/空列表/改版错误解析、详情与媒体源解析、链接 `canHandle`/`canonicalize`/`resolve`、404/429/403 挑战异常处理。
5. **更新既有数量断言并跑自检**  
   `SiteManifestTest` 会自动校验「分组列表 = manifest 声明」，无需改。仍需手工同步的是：
   `app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt` 的注册表数量断言、对应模块测试里的
   插件数断言、本手册第 3 节的注册表行，以及 README / `docs` 中的站点数（站点数由 `audit-stats.ps1 -Verify` 逐项核对，
   报错即说明漏改）。跑 `pwsh -File .\scripts\audit-stats.ps1 -Verify` 与
   `pwsh -File .\scripts\check-redlines.ps1` 一次性暴露所有漏项。
6. **运行全量单测 + Android 设备/模拟器实测验证**  
   先跑通 JVM 单测与 `:app:lintDebug`，再安装 Debug APK 到真机/模拟器，验证新站切换、列表、详情播放/阅读，**特别验证所有新增 `Regex` 在 Android ART ICU 下不会抛出 `PatternSyntaxException`**。

### 6.2 新视频站点骨架代码

以下骨架严格对齐当前 `:core:site-spi` 与 `:core:model` 真实签名：

```kotlin
package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import org.jsoup.Jsoup

class ExampleVideoSitePlugin(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val feedSource: FeedSource = object : FeedSource {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed {
            val latestReq = FeedRequest(siteId = SITE_ID, section = "latest", sort = FeedSort.NEWEST, language = language)
            val page = loadFeed(latestReq)
            return VideoSiteSupport.buildHomeFeed(
                siteId = SITE_ID,
                primaryTitle = "最新更新",
                primaryPage = page,
                primarySeeAll = latestReq,
            )
        }

        override suspend fun loadFeed(request: FeedRequest): FeedPage {
            val url = resolveFeedUrl(request)
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SITE_ID,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            if (response.finalUrl != url) throw SiteException.ParseError("列表地址不匹配", SITE_ID)
            val doc = Jsoup.parse(html, url)
            val items = doc.select("article.video-card").mapNotNull { card ->
                val a = card.selectFirst("a[href*=/watch/]") ?: return@mapNotNull null
                val href = VideoSiteSupport.resolveAbsolute(BASE_URL, a.attr("href"))
                val id = extractId(href) ?: return@mapNotNull null
                val title = HtmlUrlCleaner.cleanText(a.text())
                if (title.isBlank()) return@mapNotNull null
                MediaItem(
                    siteId = SITE_ID,
                    id = id,
                    url = "$BASE_URL/watch/$id",
                    kind = MediaKind.VIDEO,
                    title = title,
                    coverUrl = mediaUrl(card.selectFirst("img")?.attr("src")),
                )
            }.distinctBy { it.id }

            if (items.isEmpty() && !html.contains("No results", ignoreCase = true)) {
                throw SiteException.ParseError("列表结构不可识别，站点可能已改版", siteId = SITE_ID)
            }
            val current = request.page.coerceAtLeast(1)
            val hasMore = doc.selectFirst("a.next-page[href]") != null
            return FeedPage(
                items = items,
                nextPage = if (hasMore) current + 1 else null,
                hasMore = hasMore,
                title = request.query?.takeIf { it.isNotBlank() } ?: "最新更新",
                fromCache = response.fromCache,
            )
        }

        override fun supportedSorts(request: FeedRequest): List<FeedSort> = descriptor.feedSorts
    }

    override val searchSource: SearchSource = object : SearchSource {
        override suspend fun search(request: FeedRequest): FeedPage = feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL)
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val id = extractId(url)
                ?: throw SiteException.ParseError("无法识别视频地址", siteId = SITE_ID)
            val canonical = "$BASE_URL/watch/$id"
            val (response, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SITE_ID,
                url = canonical,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            if (extractId(response.finalUrl) != id) throw SiteException.ParseError("作品地址不匹配", SITE_ID)
            val doc = Jsoup.parse(html, canonical)
            val streamUrl = doc.selectFirst("video source[src]")?.attr("src").orEmpty()
                .let(::mediaUrl)
            if (streamUrl.isBlank()) {
                throw SiteException.ParseError("详情页缺少播放地址", siteId = SITE_ID)
            }
            val isHls = streamUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty()).ifBlank { "Video $id" }
            return VideoDetail(
                item = MediaItem(
                    siteId = SITE_ID,
                    id = id,
                    url = canonical,
                    kind = MediaKind.VIDEO,
                    title = title,
                    coverUrl = mediaUrl(doc.selectFirst("meta[property=og:image]")?.attr("content")),
                ),
                streams = listOf(
                    VideoStream(
                        quality = if (isHls) "auto" else "原画",
                        label = if (isHls) "自动" else "原画",
                        url = streamUrl,
                        isHls = isHls,
                        mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
                    ),
                ),
            )
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean = extractId(url) != null

        override fun canonicalize(url: String): String? = extractId(url)?.let { "$BASE_URL/watch/$it" }

        override fun resolve(url: String): ResolvedLink? = extractId(url)?.let { id ->
            ResolvedLink.Video(SITE_ID, id, "$BASE_URL/watch/$id")
        }
    }

    companion object {
        // 第 1 步在 SiteModels.kt 新增 SiteId.EXAMPLE 后替换此处
        val SITE_ID: SiteId = SiteId("example")
        const val BASE_URL: String = "https://example.invalid"
        private val WATCH_PATH_REGEX = Regex("/watch/([A-Za-z0-9_-]+)/?")

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "ExampleVideo",
            shortName = "Example",
            primaryKind = MediaKind.VIDEO,
            supportedKinds = setOf(MediaKind.VIDEO),
            defaultHost = "example.invalid",
            capabilities = setOf(SiteCapability.FEED, SiteCapability.SEARCH),
            feedSorts = listOf(FeedSort.NEWEST),
            sections = listOf(SiteSectionSpec("latest", "最新更新", defaultSort = FeedSort.NEWEST)),
            searchScopes = listOf(SearchScope.ALL),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = setOf("cdn.example.invalid"),
            ),
        )

        fun resolveFeedUrl(request: FeedRequest): String {
            val page = request.page.coerceAtLeast(1)
            val q = request.query?.trim().orEmpty()
            return if (q.isNotEmpty()) {
                "$BASE_URL/search?q=${HtmlUrlCleaner.encodeQueryParam(q)}&page=$page"
            } else {
                "$BASE_URL/latest?page=$page"
            }
        }

        private fun trustedUri(raw: String) = UrlSanitizer.parseUriOrNull(raw)?.takeIf {
            it.scheme.equals("https", ignoreCase = true) && it.rawUserInfo == null &&
                (it.port == -1 || it.port == 443)
        }

        private fun mediaUrl(raw: String?): String {
            val url = VideoSiteSupport.resolveAbsolute(BASE_URL, raw)
            val host = trustedUri(url)?.host?.lowercase() ?: return ""
            return url.takeIf { host in DESCRIPTOR.networkProfile.mediaDomains }.orEmpty()
        }

        fun extractId(raw: String): String? {
            val uri = trustedUri(raw) ?: return null
            if (!DESCRIPTOR.matchesHost(uri.host.orEmpty())) return null
            return WATCH_PATH_REGEX.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
        }
    }
}
```

### 6.3 `FakeHttpClientAdapter` 纯 JVM 契约测试模板

下例使用 [视频模块测试适配器](../sites/video/src/test/kotlin/com/raven/app/sites/video/FakeHttpClientAdapter.kt) 和 `runTest`。两个代码块分别放入视频模块的主源码和测试目录即可离线运行，无需向示例域名发送请求。其他模块沿用各自的测试适配器。

```kotlin
package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExampleVideoSitePluginTest {

    @Test
    fun `parses feed detail and link resolution cleanly`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet(
            url = "https://example.invalid/latest?page=1",
            body = """
                <html><body>
                  <article class="video-card">
                    <a href="/watch/vid-001">Demo Title</a>
                    <img src="https://cdn.example.invalid/thumb.jpg" />
                  </article>
                  <a class="next-page" href="/latest?page=2">Next</a>
                </body></html>
            """.trimIndent(),
        )
        fakeHttp.onGet(
            url = "https://example.invalid/watch/vid-001",
            body = """
                <html>
                  <head><meta property="og:image" content="https://cdn.example.invalid/poster.jpg"/></head>
                  <body>
                    <h1>Demo Title</h1>
                    <video><source src="https://cdn.example.invalid/hls/master.m3u8"/></video>
                  </body>
                </html>
            """.trimIndent(),
        )

        val plugin = ExampleVideoSitePlugin(http = fakeHttp, rateLimitBackoffMs = 0L)
        val feed = plugin.feedSource.loadFeed(FeedRequest(siteId = ExampleVideoSitePlugin.SITE_ID))
        assertEquals(1, feed.items.size)
        assertEquals("vid-001", feed.items.first().id)
        assertTrue(feed.hasMore)
        assertEquals(2, feed.nextPage)
        fakeHttp.onGet("https://example.invalid/latest?page=2", body = "<p>No results</p>")
        val last = plugin.feedSource.loadFeed(FeedRequest(siteId = ExampleVideoSitePlugin.SITE_ID, page = 2))
        assertTrue(last.items.isEmpty() && !last.hasMore)

        val detail = plugin.videoSource.loadVideoDetail("https://example.invalid/watch/vid-001")
        assertEquals(1, detail.streams.size)
        assertTrue(detail.streams.first().isHls)

        val resolved = plugin.linkResolver.resolve("https://example.invalid/watch/vid-001?ref=share")
        assertTrue(resolved is ResolvedLink.Video)
    }

    @Test
    fun rejectsUnrelatedLinksAndMedia() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = ExampleVideoSitePlugin(http, rateLimitBackoffMs = 0L)
        val watch = "https://example.invalid/watch/123"
        listOf("$watch/extra", "https://other.invalid/watch/123", "http://example.invalid/watch/123",
            "https://user@example.invalid/watch/123", "https://example.invalid:8443/watch/123").forEach {
            assertTrue(!plugin.linkResolver.canHandle(it) && plugin.linkResolver.resolve(it) == null)
        }
        http.onGet(watch, body = """<video><source src="https://other.invalid/a.mp4"></video>""")
        val failure = runCatching { plugin.videoSource.loadVideoDetail(watch) }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)
    }

    @Test
    fun preservesStatusAndVerificationErrors() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = ExampleVideoSitePlugin(http, rateLimitBackoffMs = 0L)
        val url = "https://example.invalid/latest?page=1"
        val request = FeedRequest(siteId = ExampleVideoSitePlugin.SITE_ID)
        http.onGet(url, code = 404)
        assertTrue(runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.NotFound)
        http.onGet(url, code = 429)
        assertTrue(runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.RateLimited)
        http.onGet(url, code = 403, body = "Checking your browser")
        val error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
    }

    @Test
    fun `raises ParseError when markup changes unexpectedly`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet(url = "https://example.invalid/latest?page=1", body = "<html><body><div>Changed Layout</div></body></html>")
        val plugin = ExampleVideoSitePlugin(http = fakeHttp, rateLimitBackoffMs = 0L)
        try {
            plugin.feedSource.loadFeed(FeedRequest(siteId = ExampleVideoSitePlugin.SITE_ID))
            fail("Expected SiteException.ParseError")
        } catch (expected: SiteException.ParseError) {
            assertEquals(ExampleVideoSitePlugin.SITE_ID, expected.siteId)
        }
    }
}
```

### 6.4 红线警示：Android ART ICU `PatternNative` 正则转义

> [!CAUTION]
> **切勿仅凭 JVM 单元测试通过就假设 `Regex(...)` 在 Android 真机上安全！**

桌面 JVM（OpenJDK `java.util.regex`）对未转义的字面量右花括号 `}` 和右方括号 `]` 持宽松态度，但 **Android ART 底层使用 ICU `PatternNative` 引擎**，遇到未转义的孤立 `}` 或 `]` 会直接在类初始化（`<clinit>`）阶段抛出 `java.util.regex.PatternSyntaxException`，导致应用在切换站点或启动解析时立即闪退。

本项目曾在真实集成测试（commit `8d4a7b3`）中踩过该坑并统一修复：

| 位置 | 错误写法（JVM 通过，Android 闪退） | 正确写法（双端安全） |
|---|---|---|
| `JsExtractor.kt` | `Regex("""self\.__next_f\.push\(\[\s*1\s*,\s*"((?:\\.\|[^"\\])*)"\s*]\)""")` | `Regex("""self\.__next_f\.push\(\[\s*1\s*,\s*"((?:\\.\|[^"\\])*)"\s*\]\)""")` |
| `:sites:video` 的 `RouPngProtocol.kt` | `Regex("""ev:\s*\${'$'}R\[\d+]\s*=\s*\{d:"([^"]+)",k:(\d+)}""")` | `Regex("""ev:\s*\${'$'}R\[\d+\]\s*=\s*\{d:"([^"]+)",k:(\d+)\}""")` |
| `WordPressPhotoEngine.kt` | `Regex("\"images\"\\s*:\\s*\\[(.*?)]", ...)` | `Regex("\"images\"\\s*:\\s*\\[(.*?)\\]", ...)` |

**编写站点正则的硬性规范**：
1. 凡是匹配字面量 `{`、`}`、`[`、`]`，**左、右符号必须成对转义**（`\{` / `\}`、`\[` / `\]`），切勿只转义左侧而省略右侧。
2. 优先使用 `JsExtractor.extractBraceObject` / `extractBalanced` 处理嵌套 JSON/JS 对象，少写复杂多层花括号正则。
3. 任何新增或修改过 `Regex(...)` 的站点插件，合入前务必在 Android 模拟器或真机上触发一次该类的初始化路径（或运行 `:app:connectedDebugAndroidTest`）。
