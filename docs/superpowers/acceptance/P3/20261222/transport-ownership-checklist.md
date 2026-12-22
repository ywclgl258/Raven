# P3 逐类传输归属核对表（2026-12-22）

> 对应计划 [2026-12-21-raven-rust-core.md](../../plans/2026-12-21-raven-rust-core.md) P3 第三条：
> 「分别核对匿名读、认证读写、Cookie 更新、签名源、缓存协商、Range、图片与封面、Coil、Media3、下载、WebDAV、订阅、更新器、投屏中继和局域网通信。清点 WebView、其他 SDK 和后台预取的隐藏连接。用户操作的登录或验证页面按系统 UI 单列，禁止用 WebView 偷做常规业务请求。」
>
> 本表逐类给出 **原生 / OkHttp / 不适用 / 未测** 判定。判定以代码为准，不以文档表述为准；与既有文档冲突处在第 4 节列出。
>
> 桌面证据：`TransportOwnershipTest.transport_owner_by_request_kind`（`core/network/src/test/kotlin/com/raven/app/core/network/TransportOwnershipTest.kt:33`）、
> `NativeSiteExchangeTest.unmigratedKindsAreCaughtByTheOldClient`（`core/network/src/test/kotlin/com/raven/app/core/network/NativeSiteExchangeTest.kt:974`）。
> 设备侧复跑仍缺（平板离线），见第 6 节。

## 0. 判定依据：什么请求会进入原生读

原生读只有一个入口：`PublicHttpTransport.intercept`（`core/network/src/main/kotlin/com/raven/app/core/network/PublicHttpTransport.kt:49`）。
必须**同时**满足下列条件才会走 Rust，否则回退 OkHttp：

| # | 条件 | 代码位置 |
|---|---|---|
| 1 | 请求被 Rust 规划器标记为 `public_read` | `rust/raven-parsers/src/network.rs:90-96`、`core/network/.../SiteHttpExchange.kt:82-88` |
| 2 | `kind ∈ {PAGE, API, PROBE}` | `PublicHttpTransport.kt:175`、`rust/raven-parsers/src/network.rs:95` |
| 3 | 有站点身份、无会话、无挑战会话、Cookie 为空 | `PublicHttpTransport.kt:52-66`、`SiteHttpExchange.kt:45-47` |
| 4 | 非签名源、非 `authEpoch`、非隔离会话 | `PublicHttpTransport.kt:55`、`SiteHttpExchange.kt:83-85` |
| 5 | `GET`/`HEAD`、HTTPS、无凭据头、无 `Range`、无正文 | `PublicHttpTransport.kt:181-185` |
| 6 | 不可缓存（`allowCache` 为假，或非 `PROBE` 的可缓存读） | `PublicHttpTransport.kt:60-63` |
| 7 | 共享客户端使用 `SystemProxySelector` + `Ipv4FirstDns` | `PublicHttpTransport.kt:57` |

Rust 侧 `public_read` 的计算式（`rust/raven-parsers/src/network.rs:90-96`）：

```text
public_read = site && !scoped && !active && !challenge && !has_body
              && kind ∈ {PAGE, API, PROBE}
```

即：**有站点身份、匿名、无凭据、无正文**的 `PAGE`/`API`/`PROBE` 读。

## 1. 站点业务读（按 `SiteRequestKind`）

| 类别 | 判定 | 执行者 | 证据 |
|---|---|---|---|
| 匿名页面读（`PAGE`） | **原生** | Rust `raven-https` | `PublicHttpTransport.kt:175`、`rust/raven-parsers/src/network.rs:95`、`TransportOwnershipTest.kt:44-50` |
| 匿名接口读（`API`） | **原生** | Rust `raven-https` | 同上 |
| 站点连通性探测（`PROBE`，带站点身份且匿名） | **原生** | Rust `raven-https` | `NetworkDiagnostics.kt:111` 走 `SiteHttpClient` → `SiteHttpExchange`；`rust/raven-parsers/src/network.rs:95` 含 `PROBE` |
| 预热探测（`SiteConnectionWarmer` 的 favicon HEAD） | **OkHttp** | `probeClient` | `SiteConnectionWarmer.kt:129-133` 直接构造 `Request`，不带 `SiteRequestTag`，不进 `SiteHttpExchange`，因此不经过原生规划 |
| 图片读（`IMAGE`） | **OkHttp** | `imageClient` | `RavenOkHttpClientVariants.kt:81-97`（`imageClient` 未挂 `publicHttp` 拦截器）；`TransportOwnershipTest.kt:52-58` 断言 `IMAGE` 保持 OkHttp |
| 媒体读（`MEDIA`） | **OkHttp** | `mediaClient` | 同上；`RavenOkHttpClientVariants.kt:99-115` |

## 2. 计划要求逐类核对的 16 项

| # | 类别 | 判定 | 执行者与依据 |
|---|---|---|---|
| 1 | 匿名读 | **原生** | `PAGE`/`API`/`PROBE` 在条件满足时由 Rust 建连、读流、解压、限长；`PublicHttpTransport.kt:49-125` |
| 2 | 认证读写 | **OkHttp** | 有会话、挑战会话、`authEpoch` 或隔离会话时一律 `chain.proceed`；`PublicHttpTransport.kt:52-57`、`SiteHttpExchange.kt:45-47`；`TransportOwnershipTest.kt:60-73` 断言带 `authEpoch` 的所有 kind 都拿不到原生预算 |
| 3 | Cookie 更新 | **原生**（响应头）/ **OkHttp**（Cookie 注入与写库） | 原生读在响应头到达时解析 `Set-Cookie` 并交回 `chain.cookieJar.saveFromResponse`；`PublicHttpTransport.kt:88-95`。Cookie 注入仍由 `SiteCookieJar` 在 JVM 侧完成，故带 Cookie 的请求不进入原生读（条件 3） |
| 4 | 签名源 | **OkHttp** | `SignedOriginNetwork.kt:77-89` 按 `catalog.signedOrigins` 把请求改道到隔离客户端；`SiteHttpExchange.kt:82-84` 的 `publicRead()` 明确 `check(!signed)`，签名请求拿不到原生标签 |
| 5 | 缓存协商 | **原生**（条件请求）/ **OkHttp**（可缓存读） | Rust 接受 `If-None-Match`、`If-Modified-Since` 并原样返回验证头；`rust/raven-parsers/src/network/https.rs:904`。可缓存读仍归 OkHttp 磁盘缓存；`PublicHttpTransport.kt:60-63` 在 `cacheable` 为真时直接 `chain.proceed` |
| 6 | Range | **OkHttp** | `Request.isPublicRead()` 要求无 `Range` 头；`PublicHttpTransport.kt:183`。Rust 侧同样拒绝 `Range`；`rust/raven-parsers/src/network/https.rs:904` 的拒绝清单含 `Range` |
| 7 | 图片与封面 | **OkHttp** | `GalleryImageFetcher.kt:201`（`imageClient`）、`RavenMediaBitmapLoader.kt:122`（`imageClient`）、`MediaArtworkRequest.kt:103`（`IMAGE` kind） |
| 8 | Coil | **OkHttp** | 单例 `ImageLoader` 用 `imageClient`；`RavenImageLoaderFactory.kt:194-210`、`CoreNetworkModule.kt:123,156` |
| 9 | Media3 | **OkHttp** | `MediaTransportDataSourceFactory.kt:189` 用 `mediaClient`；`:98-110` 派生 `lanCastClient` 复用同一 `ConnectionPool`；`:214` 为 `OkHttpDataSource` |
| 10 | 下载 | **OkHttp** | 视频下载经 `MediaTransportDataSourceFactory`（`VideoDownloadEngine.kt:38` 注入 `transportFactory`）走 `mediaClient`；封面与图库下载走 `imageClient` |
| 11 | WebDAV | **OkHttp** | `WebDavSyncHttp.kt:117` 用 `syncClient`（`externalApiClient` 派生）；`SettingsServicesModule.kt:113`。只带用户自己的 Basic 凭据，不带站点 Cookie |
| 12 | 订阅（站点基础包/目录更新） | **OkHttp** | `SiteCatalogSyncer.kt:132` 注入 `externalApiClient`；`AppModule.kt:85`。索引、签名与包体统一走 `SignedChannel`（`SignedChannel.kt:57-80` 强制 `NO_COOKIES`/`Authenticator.NONE`/不跟随重定向） |
| 13 | 更新器 | **OkHttp** | `RavenUpdater.kt:21-22` 用 `metadataClient`/`downloadClient`（`externalApiClient`/`externalDownloadClient`）；`SettingsServicesModule.kt:76-77` |
| 14 | 投屏中继 | **OkHttp**（媒体流） / **Rust + Socket**（控制面） | 媒体流：`MediaTransportDataSourceFactory.kt:90,98-137` 用 `lanCastClient`（`Proxy.NO_PROXY`、只允许公网地址）。控制面：`LanCastControlTransport.kt:44-66` 优先走 Rust `NativeLanHttp.request`/`exchange`（`NativeLanHttp.kt:13-43`），Rust 不可用时回退裸 `Socket()` 手写 HTTP/1.1 |
| 15 | 局域网通信 | **Socket**（裸实现） / **OkHttp**（投屏） | 局域网同步：`feature/settings/.../lansync/LanSyncClient.kt:107-113`、`LanSyncListener.kt:141,148`、`LanSyncUdpDiscovery.kt:55,65` 用 `java.net.Socket`/`ServerSocket`/`DatagramSocket` + `LanSyncNsdDiscovery`（Android NSD）。投屏发现：`LanCastDiscovery.kt:31` 用 `DatagramSocket` 发 SSDP；`LanCastHttpProxy.kt:37` 用 `ServerSocket` 在本机喂流。`lanClient`（`RavenOkHttpClientVariants.kt:118-127`）只服务投屏控制 |
| 16 | 隐藏连接清点（WebView / SDK / 后台预取） | 见第 3 节 | — |

## 3. 隐藏连接清点

### 3.1 WebView（系统 UI，单列，不纳入迁移）

用户操作的登录与验证页面按计划单列；WebView 自带网络栈不经 `:core:network` 的任何客户端。

| 位置 | 用途 | 携带站点凭据 | 说明 |
|---|---|---|---|
| `feature/settings/.../auth/SiteAuthBrowser.kt:31` | 创建隔离 WebView（官方登录页/挑战页） | 否 | 用 WebView 自己的 CookieManager，profile `raven_site_auth`；`:43` 禁三方 Cookie，`:52` `LOAD_NO_CACHE` |
| `feature/settings/.../auth/SiteAuthNavigationClient.kt:15` | `WebViewClient` | 否 | `:17` `shouldInterceptRequest` 非白名单一律 403；`:196` `onReceivedSslError` 无条件取消 |
| `feature/settings/.../auth/SiteAuthSession.kt:71` | 唯一主框架导航入口 `web.loadUrl(url)` | 否 | 登录页/目标页/挑战页都从这里进 |
| `feature/settings/.../auth/SiteAuthActivity.kt:34`、`SiteAuthContent.kt:110` | 入口 Activity 与 Compose `AndroidView` 承载 | 否 | — |
| `app/.../MainActivity.kt:198` | `launchWebViewAuth()` / `launchChallengeVerification()` / `launchGalleryUnlock()` | 否 | 导航入口 |
| `feature/settings/.../auth/WebViewChallengeHtmlTransport.kt:277,336,371` | 挑战页抓取 | 是（profile 内 `cf_clearance`） | `:371` 注入 `__ravenFetch` JS 桥，`:394` 3 分钟空闲销毁 |
| `feature/settings/.../auth/ChallengeFetchScript.kt:33` | 注入页面的同源 `fetch(url, {credentials:"include"})` | **是（站点会话 Cookie）** | **站点业务 GET/POST 走 WebView 栈**，见第 4 节 |
| `feature/settings/.../auth/SiteAuthChallengeBridge.kt:19,52` | 把 WebView 的 `cf_clearance`+UA 写进 Raven 会话库 | 写入 Raven 会话 | `:52` 回写 WebView profile；`:61,75` `evaluateJavascript` 取回已验证页面 HTML |
| `feature/settings/.../auth/SiteAuthVerification.kt:55,69,122` | `captureChallengeClientHints()` / `scheduleChallengeAutoSave()` | 是 | `:122` `collectLoginCookies()` 把 WebView Cookie 交给 `authProvider.importCookies` |
| `feature/settings/.../auth/GalleryUnlockActivity.kt:97,189` | 图库解锁页与翻页 | 是（profile cookie） | `:132,157,204` `evaluateJavascript` |
| `feature/settings/.../auth/GalleryUnlockScripts.kt:42,85` | 页内 JS 点站点「继续阅读」并抓全部图片 URL | 是 | 抓到的 URL 存入 `core/site-spi/.../GalleryUnlockCache.kt:33`；图片本体随后由 `imageClient` 下载 |
| `feature/settings/.../auth/SiteAuthProxy.kt:46` | 把系统代理套到 WebView | — | — |
| `feature/settings/.../auth/SiteAuthBrowserData.kt:71,139-141` | profile 与 CookieManager 绑定；`ServiceWorkerController.blockNetworkLoads=true` | — | 挑战模式用常驻 profile `raven_site_challenge` |

判定：**系统 UI 单列，不适用**。但 `ChallengeFallbackHttpClient`（`core/network/.../ChallengeFallbackHttpClient.kt:32-80`）在 JVM 侧决定「是否改走浏览器通道」，
以及 `SiteAuthChallengeBridge` 把 WebView 的 clearance 写回 Raven 会话库，这两处决策仍属 P5/P7 待迁项。

### 3.2 第三方服务（非站点业务请求）

| 位置 | 目标服务 | 客户端 | 携带站点凭据 |
|---|---|---|---|
| `feature/reader/.../NovelApiTtsSynthesizer.kt:47` | 用户自配的 TTS/OpenAI 兼容端点 | `apiClient`（`NetworkQualifiers.API`，`ReaderFeatureModule.kt:29`） | 否（只带第三方 `Authorization: Bearer`）。**用站点 `apiClient` 而非 `externalApiClient`**，见第 4 节 |
| `feature/reader/.../novel/NovelApiTtsPlayer.kt:78,82` | 朗读队列预取下一段 TTS 音频 | `apiClient` | 否 |
| `feature/player/.../DlsiteDetailClient.kt:289` | DLsite 作品页 | `externalApiClient` | 否 |
| `feature/settings/.../FeedbackClient.kt:75` | 反馈上报 | `externalApiClient` | 否 |
| `feature/settings/.../TagDictionarySyncer.kt:96,172` | 社区词库元数据与资产 | `externalApiClient` | 否 |
| `feature/settings/.../RemoteMirrorConfigSyncer.kt:31,73,81` | 站点镜像清单 + 签名 | `externalApiClient` → `SignedChannel` | 否 |
| `feature/settings/.../UpdateReleaseDiscovery.kt:128`、`UpdateApkFiles.kt:58` | 更新元数据与 APK | `externalApiClient`/`externalDownloadClient` | 否 |
| `feature/settings/.../SiteBaseCache.kt:20,39` | 站点基础包 DEX | `externalDownloadClient`（`AppModule.kt:75`） | 否 |
| `feature/settings/.../WebDavSyncHttp.kt:117` | 用户自有 WebDAV 服务器 | `syncClient`（`externalApiClient` 派生） | 否（`NO_COOKIES`，只带 WebDAV Basic Auth） |
| `core/media/.../UpscaleModelManager.kt:148`、`UpscaleEngineInstaller.kt:158` | AI 超分模型包与原生引擎 | `imageClient`（`CoreMediaModule.kt:100-110` 注入） | 否 |
| `tools/site-canary/.../CanaryHttpClient.kt:41,138` | 站点金丝雀基准（离线工具） | 自建 OkHttpClient | 否 |
| `feature/reader/.../OriginalArchiveDownloadAction.kt:23,35` | 原图压缩包 | 系统外部浏览器 Intent | 否（请求在浏览器进程内发起） |

判定：这些请求**不进入原生读**，因为不带 `SiteRequestTag`、不经 `SiteHttpExchange` 规划。归属计划 P8（更新与后台、备份与账号）。

### 3.3 后台预取与预热

| 位置 | 触发时机 | 目标内容 | 判定 |
|---|---|---|---|
| `core/network/.../SiteConnectionWarmer.kt:50,96,112,121` | 站点切换面板打开、应用启动、切换站点 | 候选站 DNS + `HEAD https://<host>/favicon.ico` | **OkHttp**（`probeClient`，不进原生读） |
| `app/.../RavenApplication.kt:119`、`HomeViewModel.kt:194`、`ExploreViewModel.kt:216`、`SiteSwitcherSheet.kt:45` | 启动/切站/开面板 | 站点预热 | **OkHttp**（`probeClient`） |
| `core/media/.../reader/ReaderBuffer.kt:114-131` | 翻页后（`PREFETCH_AHEAD=3`） | 后续页图片 | **OkHttp**（`imageClient`） |
| `feature/reader/.../ReaderChapterPrefetcher.kt:208,260` | 条漫接近章末、翻页 | 下一话详情 + 前 3 页链接 | 站点 HTTP → `SiteHttpClient`（匿名时进原生读）+ `imageClient` |
| `feature/reader/.../novel/NovelPrefetch.kt:32` | 当前章读完 | 下一章正文 | 站点 HTTP → `SiteHttpClient`（匿名时进原生读） |
| `app/.../RavenApplication.kt:128,167,180,196` | 首帧后 / 前台恢复（12h 或 7 天节流） | 站点包索引、更新检查、镜像清单、词库 | **OkHttp**（`externalApiClient` / `SignedChannel`） |
| `app/.../RavenApplication.kt:187` | 冷启动 | 后台下载队列补齐 | **OkHttp**（`mediaClient`/`imageClient`） |
| `app/.../RavenBackgroundMaintenanceWorker.kt:33,34,35,45` | 12 小时周期任务 | 订阅同步、系列追更、未读集补齐、WebDAV 同步 | 前两项走站点 HTTP；后两项分别走下载队列与 `syncClient` |
| `app/.../SiteBootstrap.kt:37,71,75,77` | 应用启动 | 站点基础包 DEX（缺失才下载） | **OkHttp**（`externalDownloadClient`） |

判定：预热与第三方同步均为 **OkHttp**；站点内容的预取（ReaderBuffer、ReaderChapterPrefetcher、NovelPrefetch）走 `SiteHttpClient`，
匿名条件下与普通页面读走同一条原生路径。

### 3.4 其它 JVM 网络出口

生产代码中**没有** `HttpURLConnection`、Retrofit、`java.net.URL`/`URLConnection` 的直接用法（`app`、`core/*`、`feature/*`、`sites/*`、`tools/*` 的 `src/main` 全量检索无命中）。

实际存在的非 OkHttp 出口：

| 位置 | 用途 | 网络栈 | 携带凭据 |
|---|---|---|---|
| `core/media/.../cast/LanCastControlTransport.kt:44-66` | 局域网 DLNA 渲染器控制面 | Rust `NativeLanHttp` 优先，回退裸 `Socket()` 手写 HTTP/1.1 | 否 |
| `core/media/.../cast/LanCastDiscovery.kt:31` | SSDP M-SEARCH 组播发现 | `java.net.DatagramSocket` | 否 |
| `core/media/.../cast/LanCastHttpProxy.kt:37` | 本机起 HTTP 服务把媒体喂给渲染器 | `java.net.ServerSocket` | 否（一次性随机 token 路径） |
| `feature/settings/.../lansync/LanSyncClient.kt:107` | 局域网设备同步 | `java.net.Socket` + `LanSyncHandshake` | 仅 LAN 配对码/共享密钥，非站点凭据 |
| `feature/settings/.../lansync/LanSyncListener.kt:141,148` | 监听局域网同步端口 | `java.net.ServerSocket` | 同上 |
| `feature/settings/.../lansync/LanSyncUdpDiscovery.kt:55,65` | 局域网 UDP 广播发现 | `java.net.DatagramSocket` | 否 |
| `feature/settings/.../lansync/LanSyncNsdDiscovery.kt` | 局域网 NSD（mDNS） | Android NSD（系统组件） | 否 |
| `core/media/.../cast/NativeLanHttp.kt:13-43` | 投屏中继与控制面的原生 HTTP | Rust JNI（`relayV1`/`exchangeV1`/`requestV1`） | 否 |

## 4. 与既有文档的差异

### 4.1 PROBE 的两条路径

`docs/DATA_MEDIA_SECURITY.md` 2.1.1 的表格写「站点镜像连通探测 → `probeClient` → OkHttp → 未迁」。
按代码，实际存在两条不同的探测路径：

| 路径 | 判定 | 依据 |
|---|---|---|
| `NetworkDiagnostics.diagnose`（设置页「网络诊断」） | **原生** | `NetworkDiagnostics.kt:107-118` 构造 `SiteRequestKind.PROBE` 并走 `SiteHttpClient`；Rust 侧 `PROBE` 属于 `public_read` 集合（`rust/raven-parsers/src/network.rs:95`）；`PublicHttpTransport.kt:175` 同样把 `PROBE` 列入 `publicKinds` |
| `SiteConnectionWarmer.preconnectHost`（预热 favicon） | **OkHttp** | `SiteConnectionWarmer.kt:129-133` 直接构造 `Request`，无 `SiteRequestTag`，不进 `SiteHttpExchange` |

`TransportOwnershipTest.transport_owner_by_request_kind`（`TransportOwnershipTest.kt:44-50`）已把 `PROBE` 断言在原生归属集合内，
说明代码侧行为是「PROBE 归原生」，文档表格描述的是预热探测那条路径。该差异是文档表述不精确，不是代码缺陷。

### 4.2 用站点 `apiClient` 打第三方服务

`NovelApiTtsSynthesizer`（`feature/reader/.../NovelApiTtsSynthesizer.kt:47`）与 `NovelApiTtsPlayer`（`:78,82`）
用的是站点 `apiClient`（`NetworkQualifiers.API`），不是 `externalApiClient`。当前不携带站点 Cookie（只带第三方 Bearer），
`SiteCookieJar` 也只对注册站点 host 生效（`core/network/.../SiteCookieJar.kt:69-73`），因此不会混入站点凭据。
但这两处是**站点客户端打第三方端点**，与 `externalApiClient` 的既有隔离约定不一致，迁移时必须改判。

### 4.3 WebView 栈承载站点业务请求

`ChallengeFetchScript.kt:57` 向页面注入同源 `fetch(url, {credentials:"include"})`，
`WebViewChallengeHtmlTransport.kt:371` 注入 `__ravenFetch` JS 桥承接它 —— **站点业务 GET/POST 实际走 WebView 栈**，
不经 `:core:network` 的 8 个客户端。计划 P3 明确「禁止用 WebView 偷做常规业务请求」，这条路径属 P5/P7 待迁项，
不是本轮可判定为「原生」或「OkHttp」的常规读。

## 5. 本表未覆盖的迁移动作

本表只判定「现在谁执行传输」，不判定「谁决定业务」。仍属待迁的关键决策点：

- `ChallengeFallbackHttpClient`（`core/network/.../ChallengeFallbackHttpClient.kt:32-80`）在 JVM 侧决定是否改走浏览器通道 —— P5/P7。
- WebView 同源 fetch 桥（`ChallengeFetchScript.kt:57`）承载站点业务读写 —— P5/P7。
- `MediaRedirectCache`（`core/network/.../MediaRedirectCache.kt`）在 JVM 侧决定 CDN 改写与失效 —— P7。
- `HostPacer`（`core/network/.../HostPacer.kt`）在 JVM 侧决定节流与冷却 —— P5。
- `SiteCookieJar`/`SiteCookieStore` 的 Cookie 作用域与 epoch 判定 —— P4。
- `LanCastControlTransport` 的裸 `Socket` 回退分支（`LanCastControlTransport.kt:48-66`）—— P7。
- 局域网同步（`lansync/`）的裸 Socket 栈 —— P8。
- 拷站直连的网络绑定与路由判定 —— P3 剩余（直连路径目前不进入原生读，`CopyDirectNetwork.kt:200` 摘除 `PublicHttpTransport`）。

## 6. 设备侧证据（2026-12-22 设备在线后已复跑）

写本表时平板离线；当日设备恢复后按下表复跑，原始输出与包摘要见
[device-evidence.md](device-evidence.md)：

| 用例 | 位置 | 状态 |
|---|---|---|
| `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` | `app/src/androidTest/kotlin/com/raven/app/RustTransportAndroidTest.kt` | ✅ `OK (1 test)` |
| `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions`（`-e ravenCopyCompare controlled`） | `app/src/androidTest/kotlin/com/raven/app/CopyVersionComparisonAndroidTest.kt` | ✅ `OK (1 test)` |
| `RustTransportAndroidTest#publicPageOpensANativeConnection`（`-e ravenPublicTransport true`） | 同上 | ✅ `OK (1 test)` |
| `LiveSiteTimingAndroidTest` 拷贝双站（首页 H1/H2、详情 D1/D2） | `app/src/androidTest/kotlin/com/raven/app/LiveSiteTimingAndroidTest.kt` | ✅ 8 阶段 `ok`；一次两层取消的读（`ravenRead=...cancelled`，802/809 各 1 miss，规则自洽） |
| `CopyVersionComparisonAndroidTest#comparePublicHome`（fixture / live，1.1.15 与当前实现） | 同上 | ✅ fixture 两站 `equal|2`；live 两站 `populated` 且 current `matched` |
| `LiveJourneyAndroidTest#searchToContent` 拷贝双站 | `app/src/androidTest/kotlin/com/raven/app/LiveJourneyAndroidTest.kt` | 🔶 mangacopy 搜索→详情→章节→阅读 `ok`；copynovel 停在 `detail|catalog`（分卷懒加载），未进入小说正文 |

仍未由设备运行覆盖：copynovel 小说正文（见上）、封面直连（需用户开启直连开关并配置系统代理，本次不改用户设置）、
目录/漫画图页的独立逐页断言。这些保留为未测，判定维持桌面证据。
