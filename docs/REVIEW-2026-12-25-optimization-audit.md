# Raven 代码审查与优化点报告

- 审查日期：2026-12-25
- 审查范围：全仓 21 个 Gradle 模块 + Rust 工作区（3023 个 Kotlin 文件 / 464,024 行 + 158 个 .rs 文件）
- 审查方式：只读静态审查（未修改任何生产代码），分 5 个互斥区域并行深查，逐条复核证据
- 基线状态：审查开始时工作区干净（`git status` 无改动），`main` 领先 `origin/main` 10 个提交（本轮唯一新增文件即本报告）

## 0. 先说结论

**项目当前不是「没优化点」，而是「自动化闸门自身已经失守 + 迁移收口期留下三类结构性欠账」。**

1. **两个闸门级缺陷（必须先修）**：文档基线校验当前失败（CI 第一步即红）；偏好存储在两条真实路径下会永久挂起。
2. **平行概念大面积存在**：站点层 8 个重复簇、Rust 侧 V1/V2 双传输栈、Room 生产残留 2,759 行。这正是 AGENTS.md「零拷贝接入 / 不引入平行概念」两条红线被突破的地方。
3. **性能债集中在缓存淘汰与清单重读**：4 处 O(N²) 全量扫描、2 处重复 IO，均可定点修。

自动化红线闸门本身是干净的：`scripts/check-redlines.ps1` 执行通过（`!!`、空 catch、`Thread.sleep`、新建 OkHttpClient、跨模块 `when (siteId)`、未转义正则、裸 M3 组件均无违规，基线 `config/redlines-baseline.json` 为空数组）。因此本报告不重复这些项。

---

## 1. P0 — 闸门级缺陷（建议立刻处理）

### 1.1 文档基线校验失败 → CI static-gates 必红

**证据**（本地实跑，退出码 1）：

```
pwsh -File .\scripts\audit-stats.ps1 -Verify
  [FAIL] JVM 测试统计应为 3,759 处注解、716 个文件：README.md 未匹配 /\b3,759 处 JVM `@Test`(?:\*\*)?（716 个文件）/ 
  [FAIL] Android 测试统计应为 210 处注解、77 个文件：README.md 未匹配 /\b210 处 `androidTest` `@Test`(?:\*\*)?（77 个文件）/ 
  [FAIL] JVM 测试统计应为 3,759 处注解、716 个文件：docs/ONBOARDING.md 未匹配 ...
  [FAIL] Android 测试统计应为 210 处注解、77 个文件：docs/ONBOARDING.md 未匹配 ...
```

- README.md:109 仍写 **3,715 处 JVM `@Test`（700 个文件）** 与 **204 处 `androidTest`（76 个文件）**
- docs/ONBOARDING.md:146 同上
- 实测口径（脚本自算）：**3,759 / 716** 与 **210 / 77**

**为什么是问题**：CI `static-gates` job 的**第一个**步骤就是 `./scripts/audit-stats.ps1 -Verify`，失败即整个 job 失败，后续 detekt / 基线配置 / 红线 / R8 审计全部不会跑。也就是说，当前提交内容一旦推上去，CI 会在文档这一关卡住，真正的质量闸门反而得不到执行。

**建议改法**：把 README.md:109 与 docs/ONBOARDING.md:146 的四组数字更新为 3,759 / 716 / 210 / 77；顺带补上 ONBOARDING.md:175 的 Koin 数量（脚本实测 **17**，文档写「全仓共 `18` 个」，该项脚本当前不校验，属未覆盖漂移）。

**置信度**：高（脚本实跑复现）

---

### 1.2 偏好存储门控 fail-closed → 全局设置永久挂起

**证据**：

- `core/database/src/main/kotlin/com/raven/app/core/database/CoreDatabaseModule.kt:68-71`
  ```kotlin
  SwitchablePreferencesDataStore(
      legacyProvider = { error("Legacy Android DataStore is retired; use Rust preference store") },
      startGated = true,
  )
  ```
  （`startGated` 硬编码 `true`，**未跟随 `rustSqlite` 能力探测**）
- `.../datastore/SwitchablePreferencesDataStore.kt:42-44, 47-55` —— `ready = CompletableDeferred<Unit>()`；`data` 与 `updateData` 均先 `ready.await()`，**无超时**
- `.../datastore/SwitchablePreferencesDataStore.kt:64` —— `activateFallback()` 在 `src/main` 中**零生产调用点**（全仓仅定义处 + 文档注释两处命中）
- `app/src/main/kotlin/com/raven/app/RavenApplication.kt:116-127` —— 仅当 `BuildConfig.RUST_SQLITE` 才调 `activateSqlitePreferenceStore`，失败被 `.onFailure { RavenLog.w(TAG, "Preference import skipped", it) }` 吞成一行日志
- `app/build.gradle.kts:81` —— `rustSqlite = rustPlugins && (gradleProperty("raven.rustSqlite") ?: true)`，可被显式关闭

**为什么是问题**：两条路径都会让 `ready` **永不完成**：

- (a) Rust 偏好导入失败（导入校验失败、op 567 解码器不可用、偏好库打不开）→ 只记一条 warn 日志，`activateFallback()` 无人调用；
- (b) 以 `-Praven.rustSqlite=false` 构建 → `activateSqlitePreferenceStore` **根本不会被调用**，而门控仍然开着。

此时任何 `SettingsDataStore` 读写无限期挂起且没有超时：设置页永不出现、写入无法落盘，而旧后端已被 `error(...)` 封死，无法自救。这是一条「一次失败 = 全局设置永久不可用」的单点。

**建议改法**：`startGated` 改为跟随 `rustSqlite` 能力探测；导入失败分支显式调用 `activateFallback()`（保留 legacy 只读降级），并给 `ready.await()` 加超时兜底。

**置信度**：高（代码链路逐点核实）

---

## 2. P1 — 结构性重复与平行概念

AGENTS.md 有两条直接相关的红线：**「站点插件零拷贝接入…必须复用 `:core:*` 已有基建，严禁跨站点复制粘贴大段解析模板」** 与 **「设计功能优先复用仓库既有机制，不引入平行概念」**。以下 8 组是实测违例。

### 2.1 站点层 HTTP 状态码 → `SiteException` 映射 13 处独立实现

- `sites/comic/.../ComicCommon.kt:30-72`（模块级通用版 `throwIfNotSuccessful`）
- `sites/comic/.../NhentaiApi.kt:72-108`（**同一模块内又抄一遍**）
- `sites/comic/.../HitomiApi.kt:51-68`（**第三遍**）
- `sites/video/.../VideoSiteResponse.kt:110-152`
- `sites/gallery/.../DirectGalleryHttp.kt:30-48`、`WordPressPhotoEngineApi.kt:50-80`、`XxCosplaySitePlugin.kt:150-158`、`CosersloveSitePlugin.kt:377-385`、`CosplayteleVideoApi.kt:124-160`
- `sites/audio/.../Asmr100Transport.kt:85-107`
- `sites/novel/.../CopynovelApiClient.kt:288-297`、`LinovelibSitePlugin.kt:241-255`

**问题**：各份对 403/503 的挑战判定口径不同（video 额外判 `RegionRestricted`，gallery 不判），同一站点换入口后错误类型漂移，用户看到的提示与可重试性不一致；改一条风控规则要改 13 处。`core:site-spi` 目前一个对应工具都没有（`core/network/.../SiteHttpErrorMapper.kt` 只做 IOException → SiteException，不覆盖状态码）。

**建议**：在 `core/site-spi` 落 `SiteHttpResponse.toSiteException(siteId, displayName, challengePolicy)`，站点只提供「挑战判定策略」回调。

**置信度**：高

### 2.2 CopyManga 认证 / 传输编排三份重复，凭据投放规则只有一份有断言

- `sites/comic/.../CopyAppApiStrategy.kt:81-115`（登录跨节点循环）
- `sites/comic/.../RelamanhuaAuthSource.kt:52-84`（与上一处形状级连续重复 13 行，除文案逐字相同）
- `sites/novel/.../CopynovelApiClient.kt:188-215`（`postLoginAcrossHosts`）
- 节点故障转移：`CopyAppApiStrategy.kt:158-196` ↔ `CopynovelApiClient.kt:118-150`

已有基建：`core/site-spi/.../CopyAppProtocol.kt:136`（`buildCopyAppHeaders` / `accountHeaders` / `encodeLoginPassword` / `parseApiErrorOrNull` / `isPinnedApiHost`）。

**问题**：`CopyApiTransport.kt:42` 那条「非 pinned 主机不得带 Authorization/Cookie」的断言**只存在于 comic 一侧**，novel 侧靠 `CopynovelApiClient.kt:126` 独立实现 `takeIf { isPinnedApiHost(host) }`。将来收紧凭据边界要改三处，漏一处即 token 外泄——这是 AGENTS.md 凭据红线的直接风险面。

**建议**：把「登录跨节点 + 节点故障转移 + 凭据投放」抽成 `core/site-spi` 的模板类，三站点只传 host 列表 / header 工厂 / 路径前缀 / 文案。

**置信度**：高

### 2.3 挑战页 / 限流关键词表 5 份，且已出现漂移

- `sites/video/.../VideoSiteResponse.kt:30-43`（`rateLimitMarkers` 13 条）、`:47-56`（`isChallengeHtml`）
- `sites/video/.../R34vRestrictions.kt:16-36`（`rateLimitSignals` 18 条，前 13 条同源，**多出 5 条**，含更宽的 `"request limit"`）
- `sites/gallery/.../GalleryChallengeDetector.kt:13-64`
- `sites/comic/.../ComicCommon.kt:74-83` 与 `NhentaiApi.kt:124-131`（`cf-challenge` / `Just a moment` / `Checking your browser` / `DDoS-Guard` 四标记逐字重复）

**问题**：R34v 的表已比被拷贝方多 5 条，且 `"request limit"` 比 video 的 `"request limit exceeded"` 更宽 → 正文出现该短语即可能被误判限流；反之 video 新增的限流词不会回流。另 `R34vRestrictions.kt:78-82` 先调 `VideoSiteSupport.isRateLimitHtml(html)` 再用自己的表**再判一次**，同一份 HTML 被两套口径各判一次。

**建议**：标记表上提到 `core/site-spi`，站点只声明「有效内容标记」差异项。

**置信度**：高

### 2.4 Rust 侧 V1 / V2 两套传输栈并存，header 白名单逐字重复 28 项

- `crates/raven-core/src/network/https.rs:32` `static POOL: Mutex<VecDeque<(Route, Client)>>` 与 `crates/raven-core/src/network/transport_v2.rs:36` `static POOL_V2: Mutex<VecDeque<(RouteV2, Client)>>` —— 两套并行 Client 池
- `crates/raven-core/src/network/https.rs:44` `evict_older_generations()` 与 `transport_v2.rs:46` `evict_v2_older()` —— 成对重复
- `crates/raven-core/src/network/transport_v2.rs:138-174` `public_header` 28 项白名单，与 `https.rs` 中的对应白名单**逐字相同**
- `transport_v2.rs:175` `forbidden_hop_header` 只存在于 V2，V1 只能靠白名单兜底

两条链路都在生产使用（`openV1` / `openExchangeV1` 与 `openTransportV2`）。

**问题**：安全规则**双源**。要封禁某个 header 或调整 `Authorization` / `Cookie` 敏感标记，必须同时改两处；漏改就会出现「V1 仍放行 / V2 已拦截」的链路差异——凭据或追踪头泄漏。

**建议**：抽出 `network/header_policy.rs` 作为白名单与 hop-by-hop 集合的唯一来源，两条路径共用。

**置信度**：高（重复事实确定）

### 2.5 novel 残留本地 `safeInt/safeLong`，生产与测试命中不同实现

- `sites/novel/.../CopynovelJson.kt:8-18`：本地 `safeInt(key, fallback)` / `safeLong(key)`，**可解析字符串数字**
- `core/site-spi/.../JsonAccess.kt:36-44`：core `safeInt(name)`，**仅认真 JSON number**；该文件注释明确写「此前 comic / novel / audio 各自带一份近似副本，已合并」
- novel 生产代码未显式 import core 版，命中同包本地宽松版：`CopynovelCatalogSource.kt:161-162, 283-286`、`CopynovelApiClient.kt:276`、`CopynovelParsers.kt:90`
- 单测却**显式 import core 严格版**：`sites/novel/src/test/.../CopynovelRawResponseToCompleteResultTest.kt:12`
- comic 侧已全部走 core，无本地副本

**问题**：Kotlin 显式 import 优先于同包声明 → 同一模块内 `safeInt("code")` 在**生产**是宽松语义（`"210"` 也能解析成 210 并触发错误分支），在**单测**是严格语义。测试根本没覆盖生产路径；上游把 `code` 改成字符串时，测试通过而生产行为不同。这是「同一份代码两种真相」的典型形态。

**建议**：删除 `CopynovelJson.kt` 的本地实现，全模块显式 import `com.raven.app.core.sitespi.safeInt/safeLong`。零风险纯删除。

**置信度**：高（代码事实确定）

### 2.6 站点描述符 / 分区样板在 11+ 个插件文件逐字重复

- `sites/gallery/.../EveriaConfig.kt:26-97` ↔ `FourKupConfig.kt:22-116`：重复 56 行，最长连续 45 行
- `CosplayteleConfig.kt:14-81` ↔ `FourKupConfig.kt`：49 行；↔ `FourKhdConfig.kt:24-82`：34 行
- comic：`BaozimhSitePlugin.kt:129` / `Manwa2SitePlugin.kt:189` / `RelamanhuaSitePlugin.kt:133` / `MangacopySitePlugin.kt:212` / `HipmhSitePlugin.kt:114` 两两 28–51 行
- video：`MissavModels.kt:28` / `R34vModels.kt:22` / `PornhubSitePlugin.kt:60`；audio：`Asmr100Constants.kt:103`

共性块：`capabilities = setOf(...)`、`feedSorts`、`sections = listOf(SiteSectionSpec(...))`、`searchScopes`、`networkProfile(referer/mediaReferer)`。

**问题**：新增一项通用能力（例如 `LISTING_TAGS`、`ADVANCED_SEARCH`）要同步改 11+ 处，漏一处就是某站静默降级。

**建议**：`core/site-spi` 提供 `SiteDescriptorBuilder` 默认块，站点只写差异。

**置信度**：高

### 2.7 节点 / 镜像故障转移循环 5 份

`sites/video/.../VideoSiteHttp.kt:41-72`、`sites/audio/.../Asmr100Transport.kt:46-90`、`sites/comic/.../CopyAppApiStrategy.kt:158-196`、`sites/novel/.../CopynovelApiClient.kt:118-150`、`sites/comic/.../Manwa2Transport.kt:57-103`。

core 已有 `MirrorLeaseRouter.kt` 与 `CopyAppHostSelector.kt`（`reportHostSuccess` / `reportHostFailure` / `recordFailure` / `currentRouteKey`）。

**问题**：五份循环的重试次数、终止条件、错误分类各不相同（只有 `CopyAppApiStrategy` 用 `repeatedInvalidResponse` 做连续失效熔断），镜像租约时长与上报口径不统一，代理切换时行为无法预测。

**建议**：把「按有序 host 列表重试 + 成功/失败上报」做成 core 通用 helper。

**置信度**：高

### 2.8 feature 层「从链接打开」预览类型与标签映射三份

- `feature/browse/.../OpenFromLinkSheet.kt:43-48` `data class OpenLinkPreview(siteId, siteLabel, kindLabel, link)`
- `feature/library/.../LibraryHubState.kt:37-42` `data class ResolvedLinkPreview(siteId, siteLabel, kindLabel, link)` —— **字段完全相同**
- `ResolvedLink → 中文标签` 的 `when` 分支两份：`browse/OpenFromLinkSheet.kt:53-60` ↔ `library/LibraryHubViewModel.kt:190-197`；第三处粗化版在 `reader/.../ReaderQueueSheets.kt:154-158`
- 两份近乎同构的弹窗：`browse/OpenFromLinkSheet.kt:74-121` ↔ `library/LocalLibraryLinkSheet.kt:44-79`

**问题**：任一处新增 `ResolvedLink` 分支都会漏改，表现为标签空白或「未能识别」；两套等价 preview 类型让同一入口在两个 feature 表现不一致。

**建议**：preview 类型与映射下沉为 core 单一实现，两个 feature 共用同一 sheet 组件。

**置信度**：高

---

## 3. P2 — 性能债（可定点修）

### 3.1 缓存淘汰 O(N²)：每落一页就全量扫一次目录

- `core/media/.../reader/GalleryPageCache.kt:165` —— `disk.trim()` 在**每次** `storePage` 末尾调用
- `core/media/.../reader/GalleryReadingCacheStore.kt:73-88` —— `trim()` 遍历 `baseDir.listFiles()` 全部站点目录 → `flatMap(::imagesIn)` → `sortedBy { it.lastModified() }` → `sumOf(File::length)`；上限 `READING_CACHE_MAX_BYTES = 256MB`（`GalleryPageRepository.kt:274`）

**量级**：缓存 2000 页时每落一页触发 2000 次 `listFiles` + 2000 次 `lastModified` + 2000 次 `length` + 一次 O(N log N) 排序；下载一个 200 页图集即触发 200 次全量扫描 ≈ **80 万次 stat**，全程持 `trimLock` 与写入串行。

### 3.2 SR 增强缓存：同型 O(N²) + 无上限 map

- `core/media/.../reader/SrBitmapCache.kt:122` 写盘后即 `evictDisk()`；`:184-189` 全目录 `listFiles()` + `sumOf { it.length() }` + `sortedBy { it.lastModified() }`；磁盘预算 `DISK_BUDGET_BYTES = 100MB`
- `SrBitmapCache.kt:31, 109` `writeGenerations = mutableMapOf<String, Any>()`，**只在 `:97`（remove）与 `:172`（clear）清理**；键是「页面×模型×倍率」的 SHA-256 字符串，长会话可达数万项、数 MB 常驻

**量级**：批量超分 200 页 ≈ 4 万次系统调用。

### 3.3 本地库清单反复重读

- `core/media/.../storage/LocalLibraryCatalog.kt:90`（`listBooks()` 对每个目录调 `getBook`）、`:95-107`（`getBook` 内 `manifest.readText()` + JSON 解析）、`:116`（`book.files.all { File(dir, it).isFile }`）
- `:132, 138, 182` —— `toMediaItem()` 经 `thumbnailFile()` / `videoFile()` **各再触发一次** `getBook`
- `feature/library/.../LocalLibraryState.kt:77` —— 调用点未做 IO 调度包裹

**量级**：一次列表构建 = N 本 × (3 次 `book.json` 读 + 3 次 JSON 解析 + P 次 `isFile` stat)。50 本 × 200 页 ≈ 3 万次 stat。

### 3.4 Rust `fetchAndParse` 把响应体整包物化 3 次

`rust/raven-parsers/crates/raven-core/src/network/pipeline.rs`：

- `:105` `let mut body = Vec::new();`
- `:153` `body.extend_from_slice(&bytes);`（流式 chunk 被累加到整包）
- `:181-187` `let mut parse_input = Vec::with_capacity(total); parse_input.extend_from_slice(&body);`（第二份全量拷贝）
- `crates/raven-core/src/network/https.rs:429` `Ok(Some(bytes.to_vec()))`（第三份）
- 上限：`pipeline.rs:81-87` `MAX_BYTES`（16 MiB，`raven-core/src/lib.rs:32`）

**问题**：模块文档 `pipeline.rs:1-3` 自称 "streams one V2 transport response body"，但实际是整包累积 + 整包拷贝；16 MiB 页面瞬时 Rust RSS 可达 48–64 MiB，与「流式/零拷贝」的对外表述不符。

### 3.5 Rust 每次请求都重拷 + 重解析整套系统信任锚 DER

- `rust/raven-parsers/src/network/transport_v2.rs:45` `env.convert_byte_array(&roots)`（整份 roots 拷进 Rust）
- `crates/raven-core/src/network/transport_v2.rs:817` `decode_der_list(roots)` → `:201` 产出 `Vec<Vec<u8>>`（每张证书一个独立 Vec）；上限 `https.rs:23` `MAX_ROOTS = 4 MiB`
- Kotlin 侧本已缓存：`core/common/.../NativeHttpBridge.kt:196-204` `cachedDefaultRoots`

**量级**：Android 系统 CA 约 150–200 张（DER ~200–300 KB），每个请求额外 ≈0.5–1 MB 分配 + 拷贝 + DER 切片解析；批量抓 100 页即 50–100 MB 垃圾、CPU ~0.5–2 ms/请求。传输层已算出 `roots_hash`（`transport_v2.rs:192`）却只用作池键，未用于缓存解析结果。

### 3.6 滚动进度每帧重启协程

`feature/library/.../DownloadsScreen.kt:125-129` 与 `FavoritesScreen.kt:71-73`：

```kotlin
LaunchedEffect(embedded, scrollFraction, onScrollFractionChange) {
    if (embedded) { onScrollFractionChange?.invoke(scrollFraction) }
}
```

**问题**：`scrollFraction` 随滚动连续变化 → key 每帧变化 → Compose 每帧 cancel + launch 一个协程（约 60 次/秒），仅为了把一个 float 推给顶栏。另 `feature/browse/.../SiteFeedChrome.kt:35` 的 `sortedByDescending` 写在 LazyRow 内容体内，每次重组都新建 List 并让整条 LazyRow 重跑 item provider。

### 3.7 MP4 seek 缓存每次切会话整库清空 + 调用线程同步删盘

`core/media/.../playback/PlaybackTemporaryCaches.kt:47-56` —— `mp4SeekCache()` 取 `cache.keys.filter { it != sessionKey }` 后**同步** `removeStaleKeys`；同文件 `:32` 的 HLS 路径却是 `applicationScope.launch(dispatchers.io)` **异步**，两处策略不一致。上限 `DownloadCaches.kt:151` `MP4_SEEK_CACHE_MAX_BYTES = 64MB`。

**问题**：每次切播放会话都把整个 seek 缓存删空重建，命中率接近 0；删除在调用线程同步完成（`SimpleCache.removeResource` 会做磁盘 span 删除 + 元数据库写入），若调用方在主线程或播放准备路径上会有可见卡顿。**（置信度中：需确认 `PlaybackDataSources` 调用调度器才能定性为「主线程 IO」）**

---

## 4. P3 — 迁移遗留死代码与状态管理

### 4.1 Room 全栈留在生产源集，生产侧却零实例化

**证据**：

- `core/database/build.gradle.kts:36-38` —— `api(libs.androidx.room.runtime)`、`api(libs.androidx.room.ktx)`、`ksp(libs.androidx.room.compiler)`（**生产源集生效**，`alias(libs.plugins.androidx.room)` 也作用于生产）
- 生产代码 `src/main` 中 `databaseBuilder` / `Room.inMemoryDatabaseBuilder` **零命中**
- `src/main` 中 `RavenDatabase` 仅被当**常量**使用：`RavenApplication.kt:60-62`（`DATABASE_NAME`）、`ShelfRepository.kt:77`、`BackupSnapshotReader.kt:34`、`BackupShelfMerge.kt:71-94`（`DEFAULT_WATCH_LATER_NAME`）、`CoreDatabaseModule.kt:34`、`RavenDatabaseSeed.kt:16`（`SCHEMA_VERSION`）
- `core/database/src/main/.../dao` = **21 文件 / 1,941 行**；`entity` = **13 文件 / 818 行**；另加 `RavenDatabase.kt`、3 个 converter、`RavenDatabaseSeed`
- `src/main` 中 `checkNotNull(dao)` 共 **102 处 / 11 个仓储文件**（`LocalLibraryStores.kt:29,33`、`BackupPayloadWriter.kt` 33 处、`FavoriteFolderRepository.kt` 12 处、`ReadingSessionRepository.kt` 7 处等），生产 DI 零 Room DAO（`CoreDatabaseModule.kt:60-61` 只绑定两个 Rust 实现）→ 这些回退分支生产**不可达**

**问题**：KSP 每次构建都要生成 `RavenDatabase_Impl` 与全部 DAO 实现；`api(room.runtime)` 把 Room 泄漏到**所有下游模块**的编译与运行时类路径；2,759 行生产 DAO/实体是只服务测试对比回归的死代码。

**说明**：HANDOFF.md 已把「彻底移除 Room 依赖」列为 P4/P9 未完成项，因此这不是新发现，而是**给收口任务补上量化与明确的下游影响**。收口路径：把 `dao/`、`entity/`、`converter/`、`RavenDatabase` 迁到 `src/test` / `src/androidTest`，生产只保留三个常量，同时把 `api(room.runtime)` 降为 `compileOnly` 或移除。

### 4.2 reader 用 UI State 承载一次性提示，同文案提示被静默吞掉

- `feature/reader/.../ReaderEventEffects.kt:94-100`
  ```kotlin
  LaunchedEffect(uiState.snackbarMessage) {
      val msg = uiState.snackbarMessage
      if (!msg.isNullOrBlank()) {
          snackbarHostState.showSnackbar(msg)
          actions.panelActions.clearSnackbar()
      }
  }
  ```
- `feature/reader/.../ReaderSession.kt:101` `fun notice(message: String) = update { it.copy(snackbarMessage = message) }`
- `feature/reader/.../ReaderChapterPrefetcher.kt:294` —— **同一句文案可重复产生**（"下一话加载失败，连续滚动已暂停"）
- `feature/reader/.../GalleryDetailEffects.kt:58-64` + `GalleryDetailViewModel.kt:139` 同一写法
- 仓库内已有正确写法：`feature/library/.../LibraryActionFeedback.kt:32,40-45`（`MutableSharedFlow` 发射）、`feature/browse/.../BrowseFeedback.kt:48,59`（`BrowseActionMessage(id, text)` 以 **id** 作 key）

**问题**：`showSnackbar` 是挂起函数直到消失才返回，`clearSnackbar()` 在其后执行，期间 state 一直持有该文案。第二次产生**完全相同**文案 → state 值未变 → 无重组 → key 未变 → 协程不重启 → **第二次提示永不显示**；随后第一条的 `clearSnackbar()` 还会把这条待发提示一并抹掉。若第二次文案不同，key 变化会取消前一个协程，前一条被 `SnackbarHostState` 取消。连续滚动失败是可稳定复现的丢通知路径。

### 4.3 其余 Compose 状态管理反模式（均为 AGENTS.md 明令禁止的模式）

| # | 位置 | 模式 | 后果 |
|---|---|---|---|
| 1 | `feature/library/.../DownloadMetadataEditorSheet.kt:28-35` | `LaunchedEffect(state.isLoading, state.tags, state.author)` 把外部 state 灌回输入框 | 用户输入期间任意一次 state 变化都会**静默覆盖**已输入未保存的标签/作者 |
| 2 | `feature/library/.../SmartShelfFilters.kt:69-83` | `includeText` 与 `filter.includeTags` 双真值 + `LaunchedEffect` 反向同步 | 输入中间态（如尾部逗号）可能被回灌改写；`rememberSaveable(shelfKey)` 让旧片单残留文本闪现 |
| 3 | `feature/reader/.../ReaderThumbnailCell.kt:132-142` | `localThumb` 镜像 `loadedBitmap`，且把 `Bitmap` 放进 `remember` / `LaunchedEffect` key | 两个真值来源；上游换 Bitmap 实例即闪白 + 多余解码 |
| 4 | `feature/browse/.../HomeScreen.kt:131-146` | 私有子 Composable 内 `koinViewModel(key = "site_functions_<siteId>")`（注释却声明「ViewModel 只在 Screen 层持有」） | Koin 以宿主为作用域 → 39 站可累积数十个 VM 及其状态，直到宿主销毁才回收 |
| 5 | `feature/library/.../LibrarySearchRow.kt:164-166,193-209`、`feature/browse/.../SearchControlsPanel.kt:46-53` | `wasExpanded` / `wasVisible` 布尔镜像 + tick 计数器做「边沿检测」 | AGENTS.md 禁止的布尔补丁模式，且 library / browse 各写一遍 |
| 6 | `core/media/.../reader/ImageStructureValidator.kt:41` vs `playback/MediaArtworkDecoder.kt:46,64` vs `storage/LocalVideoThumbnail.kt:10,31` | 三套并行缩放/采样实现（像素预算 / 最长边 / 固定 480px） | 取整与上限规则互不一致，同一封面在三处得到不同尺寸位图，内存占用不可预测 |

### 4.4 Rust「解析失败」与「不支持该 op」同归 null → 静默二次解析

- `rust/raven-parsers/src/lib.rs:96-97` —— `None`（不支持）与 `None`（解析失败）都变成 null
- `crates/raven-core/src/lib.rs:118-127` `run_operation` 返回 `Option<Vec<u8>>`，各 parser 用 `?` 把畸形输入变成 `None`（例 `crates/raven-core/src/dom.rs:4` `document(html) -> Option<Html>`）
- 契约层其实已有 `Outcome::ParseError`（`crates/raven-core/src/contract.rs:15-27`，枚举项 `ParseError = 8` 在 `:24`），但 V1 路径完全不用它
- Kotlin 侧 `core/common/.../RustParsers.kt:382-383` —— `parseV1(...) ?: run { noteLegacyExecution(kind); return null }`

**问题**：远端返回畸形 HTML → Rust 静默返回 null → 宿主按「Rust 没结果」回退 Kotlin 解析器 → **同一响应被解析两遍（CPU 翻倍）**，且两侧行为可能不一致。这是 Kotlin 侧「禁止空 catch / 统一错误语义」红线在 Rust 侧的对偶缺口。

**建议**：`parseV1` 用不同 outcome tag 区分「unsupported」与「parse failed」，对解析失败 fail-closed 不回退。

---

## 5. P4 — 构建与工程效率

- `gradle.properties` 未开启 `org.gradle.configuration-cache=true`。CI 只在「safe JVM tasks」上验证过配置缓存可用（ci.yml 的 `Prove configuration cache works on safe JVM tasks`），但从未全局启用。Gradle 9.6 下的配置缓存是最大单项构建提速手段，建议逐模块灰度开启。
- `app/build.gradle.kts` 的 `api` 泄漏面（见 4.1）是构建图上最脏的一处：Room + DataStore 都被 `api` 暴露给全部下游。

---

## 6. 建议执行顺序

| 批次 | 内容 | 收益 | 风险 |
|---|---|---|---|
| **B1** | 修 README/ONBOARDING 四个测试计数 + Koin 数量（1.1） | CI static-gates 恢复绿灯，后续所有质量闸门才真正生效 | 极低 |
| **B2** | 偏好门控加能力探测 + 失败兜底 + 超时（1.2） | 消除「一次失败 = 全局设置永久不可用」 | 低（需覆盖 3 条启动路径） |
| **B3** | 站点层收敛：状态码映射 → core（2.1）、限流表 → core（2.3）、凭据投放统一（2.2）、节点重试 → core（2.7） | 凭据边界与风控口径单一来源，直接兑现「零拷贝接入」红线 | 中（需逐站回归） |
| **B4** | 删除 novel 本地 `safeInt/safeLong`（2.5） | 消除生产/测试语义分裂 | 极低 |
| **B5** | 缓存淘汰改增量 + 清单一次解析（3.1–3.3）+ 滚动进度改 `snapshotFlow`（3.6） | 去掉 4 处 O(N²) 与重复 IO | 中低 |
| **B6** | Rust：header 白名单单一来源（2.4）、`fetchAndParse` 少一次整包拷贝（3.4）、信任锚按 `roots_hash` 缓存（3.5） | 内存峰值与请求分配双降 | 中 |
| **B7** | Room 生产收口（4.1） | 去掉 KSP 生成与 `api` 泄漏，减构建时间与包体 | 中高（涉及 schema 迁移路径，须配真机升级演练） |
| **B8** | Compose 状态管理逐项整改（4.2、4.3） | 修掉丢提示、覆盖输入、VM 累积 | 中低 |

---

## 7. 本轮未覆盖 / 未验证

- **未实机验证**：所有性能量级（stat 次数、RSS、每帧协程数）均为静态推导，需平板（25079RPDCC）抓取 profiling 佐证；3.7 的「主线程 IO」定性需确认 `PlaybackDataSources` 调用调度器。
- **未审查**：`app` 模块的启动流程与 Manifest、`tools/plugin-bench`、`deploy/`（官网与更新通道）、`reference/copymanga-3.1.1`（第三方参考源码，非本项目产物）。
- **已排除的误报**：`sites/**` 全域无自带 `OkHttpClient`；日志无 token/cookie 落盘；无持有 Context / 未关闭 Response / 无上限流式响应；站点注册 39 条与实现一一对应，`SiteId.FROZEN` 与实际一致；Rust 生产路径无 `unwrap()` panic 风险、无 async 内阻塞 IO、无 `unsafe impl`、无 `panic = "abort"`；`src/` 与 `crates/raven-core/src/` 不是重复实现（前者是 JNI 薄壳）；designsystem 组件复用情况良好，未发现重复实现的骨架屏/空态。
- **未改动任何生产代码**：本轮为纯只读审查。

---

## 8. 综合优化执行跟踪（Wave 1–Wave 5）

综合本报告与另一轮全仓深度审查（涵盖 `:app` 启动、`tools/plugin-bench`、R8/APK 体积、播放器/阅读器重组、JNI 边界安全、Rust `Cargo.toml` 及核心层并发/索引）后，按 **Wave 1–Wave 5** 分波次推进：

- **Wave 1（已完成，2026-12-26）— CI 止血 + 低风险高收益快赢包**：
  - [x] **文档基线同步**：更新 `README.md` 与 `docs/ONBOARDING.md` 测试计数（`3,761 / 716`、`210 / 77`，`:app 142`）及 Koin 模块数（`17`）；`audit-stats.ps1 -Verify` 通过。
  - [x] **NetworkMonitor 清理线上 Rust V2 连接池**：`invalidateRoute()` 调用 `NativeHttpBridge.evictIdle()`，并补单测验证 `onDefaultNetworkAvailable` / `onProxyChanged` / `onDefaultNetworkLost` 递增 generation。
  - [x] **MediaTagCacheRepository 点查修复**：`loadExistingBySite()` 对 `RustConnectionTransactionRunner` 启用 `Select.TagRowsByIds`（op 536），并补单测覆盖 2 IDs / 去重 / 501 IDs 跨块。
  - [x] **全局磨砂玻璃缓存修复**：`RavenGlassRefractionLayer.kt` 将 `observer` 包入 `remember(shader)`。
  - [x] **协程取消规范与无痕 Fail-Closed**：修复 `AudioWorkViewModelActions.isIncognitoNow()`（异常 fail-closed 返回 `true`，并补单测）、`cacheDetailTagsIfAllowed()`、`PlayerLifecycle.kt`、`PlayerSleepTimer.kt`、`TagDictionarySyncer.kt`、`NovelReaderScreen.kt`（导出失败记录日志并经 `actionMessage` 提示）。
  - [x] **消除 `CopynovelJson.kt` 语义分裂**：删除 `CopynovelJson.kt`，在 `CopynovelApiClient` / `CopynovelCatalogSource` / `CopynovelParsers` 显式导入 `core.sitespi.safeInt/safeLong`。
  - [x] **ZXing 瘦身与冗余依赖清理**：`LanSyncQrCodec` 换为 `QRCodeReader`；删除 `app` 的 `coil.network.okhttp`、`feature:player` 与 `sites:audio` 的 `jsoup`、`sites:novel` 降为 `testImplementation(libs.jsoup)`、`core:network` 的 `coil.compose` 改为 `coil`；`libs.versions.toml` 移除零引用 `androidx-glance-material3`、`androidx-media3-datasource-okhttp`、`[plugins].kover`。
  - [x] **死 R8 规则与死 Rust JNI 清理 + Robolectric Configurer 补齐**：删除 `rust/raven-parsers/src/database/transaction.rs` 及 `proguard-rules.pro` 中的 `NativeRoomTransaction` 规则，补齐 `NativeHttpBridge` 与 `NcnnImageUpscalerBridge` 的 `native <methods>` keep，在 `RavenRustAndroidConfigurer.java` 补齐 7 个真实 JNI 类。
  - **验证结果**：`cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --features sqlite` 通过；`:core:network` / `:core:database` / `:core:designsystem` / `:sites:audio` / `:sites:novel` / `:feature:player` / `:feature:reader` / `:feature:settings` 单元测试 + `:app:compileDebugKotlin` 全部 `BUILD SUCCESSFUL`（6m 4s）；`check-redlines.ps1` 通过；`audit-stats.ps1 -Verify` 通过。
  - **留待后续核对**：`gradle/libs.versions.toml` 中 `coil-network-okhttp` 已零引用；`crates/raven-core/src/database/mod.rs` 仍保留 `pub mod transaction;`；`NcnnImageUpscalerBridge` 入参 `Task` 的 R8 keep 规则将在 Wave 3 R8 smoke 中确认。
- **Wave 2（已完成，2026-12-26）— 启动解耦 + 运行时 P0 性能/安全攻坚**：
  - [x] **偏好门控防永久挂起**：`SwitchablePreferencesDataStore.kt` 新增 `gateTimeoutMs = 10_000L`、`awaitReady()` 及幂等 `activateEmergencyInMemory()`（避开已退役 `legacyProvider = { error(...) }`）；`RavenApplication.kt` 在 `RUST_SQLITE` 失败或禁用时调 `activateEmergencyInMemory()`；补 3 项单测。
  - [x] **启动主线程解耦 + WorkManager 懒初始化 + KeyStore/Vault 缓存**：`RavenApplication.kt` 移除主线程同步 `PrivateSpaceCoordinator`、切 `onSettingsLoaded` 至 `dispatchers.io`（`AppLockSessionCoordinator.latestSettings` 补 `@Volatile`）、实现 `Configuration.Provider` 提供 `KoinWorkerFactory()`；`CoreDatabaseModule.kt` 对已 `SWITCHED` 库改为单次开库且跳过冗余 `seedCutoverDatabase`；`VaultCipher.kt` 缓存 `cachedKey`（`GeneralSecurityException` 失效重取并兼顾删钥测试契约）；`SessionVaultRecord.kt` 新增 `emptyAccounts` 负缓存并补单测；`libs.versions.toml` 移除零引用 `coil-network-okhttp`。
  - [x] **DB FTS 批处理 + IO 调度器 + 移除 `runBlocking`**：`DatabaseTransactionRunner.kt` 覆写 `runWithoutFtsTriggers()`（`DROP → block → REBUILD → INSTALL → COMMIT`，异常安全 `ROLLBACK` 保留原异常），`invoke`/`readLocked`/`readLockedSuspend` 切 `dispatchers.io`；`SqlitePreferenceDataStore.updateData` 切 `dispatchers.io`；`LibrarySearchRepository.search` 改用 `readLockedSuspend` 并移除 `runBlocking`；补 4 项单测。
  - [x] **媒体主线程 IO 解耦**：`VideoDownloadEngine.kt` 的 `setRequirements` 不再提前初始化 `SimpleCache`/`DownloadManager`，新增 `ensureManager()`（IO 预热 + Main 构造）；`PlaybackDataSources.onlineUpstream()` 延迟求值 `streamingCache` 至 `createDataSource()`；`PlaybackTemporaryCaches.mp4SeekCache()` 改异步 `dispatchers.io` 清理旧会话键并逐键检查 `activeSeekSessionKey`。
  - [x] **播放器重组风暴治理 + `DerivedStateFlow` 实时性修复**：`PlayerStateFlows.kt` / `AudioWorkViewModel.kt` 用结构态流隔离 150ms 进度与 500ms 睡眠定时倒计时，并新增 `DerivedStateFlow` 保持仅订阅 `structuralUiState` 时 `uiState.value` 依然实时最新；`LocalPlayerSleepTimerState` / `LocalAudioSleepTimerState` 局部订阅；`VideoPlayerScreen` 收窄 `detailActions` key；`PlayerFrame` 亮度采样改 `derivedStateOf`；`AudioQuickControlSheet` / `AudioLyricsScreen` 下沉进度、预格式化与二分查找 + `key`/`contentType`；补 2 项回归单测。
  - [x] **小说阅读器与 TTS 修复**：`NovelApiTtsPlayer.kt` 加 `playerLock`、跟踪 `speakJob`、写盘纳入 `try/catch`（放行 `CancellationException`）并增 `close()`；`NovelReaderScreen.kt` 改 `koinInject`；`NovelScrollContentView.kt` 修切章陈旧长度、`snapshotFlow` 去 `layoutInfo`、`withFrameNanos` + `dp.toPx()` 与 3 类 `contentType`；`NovelTtsVoiceSection.kt` 用 `AtomicBoolean` `disposed` 防竞态与失败泄露。
  - **验证结果**：`:core:security` / `:core:database`（240/240） / `:core:media` / `:feature:settings` / `:feature:reader` / `:feature:player`（全绿，含 `DerivedStateFlow` 修复） / `:app` 全部单元测试 `BUILD SUCCESSFUL`；`README.md` 与 `docs/ONBOARDING.md` 同步为 `3,771 / 716`；`check-redlines.ps1` 与 `audit-stats.ps1 -Verify` 通过。
  - **留待后续**：`VideoDownloadRequests.submit()` 首次 `enqueue()` 预热、`DownloadDiskReconciliation.sync()` 零任务触发时机、`PlayerModalActionBundles.playerDetailActions` 签名收窄为 `siteId: SiteId?`。
- **Wave 3（已完成，2026-12-26）— Rust/JNI 加固 + 网络/缓存性能 + 体积与门禁攻坚**：
  - [x] **Rust/JNI 边界安全加固 + 传输/契约热路径**：`src/contract.rs`（11 入口）、`src/network/transport_v2.rs`、`src/network/https.rs`、`src/media/image_structure.rs` 全量补齐 `catch_unwind`、`exception_check()` 与 `try_reserve_exact`；`readIntoV2` 改 `thread_local!` `READ_SCRATCH` 消除 64 KB 栈分配；新增 `DEFAULT_ROOTS` / `installDefaultRootsV2` / `NativeHttpBridge.defaultTrustAnchorsForNative()` 一次性根证书注册 + `client_v2_for` 无锁 TLS 构建；`pipeline.rs` 原地拼装消除 16 MiB 整包拷贝；新建 `network/header_policy.rs` 统一 V1/V2 24 项白名单与 11 项 hop-by-hop 集合；`dispatch_frame_mut` 原地切片、`FileJournal` 移出全局 `DISPATCHER` 锁、`LEGACY_FORBIDDEN` 改 `AtomicBool`、`TELEMETRY` 收口为 `#[cfg(any(test, feature = "device-metrics"))]`（仅宿主单测 `build.gradle.kts:137` 开启）；`src/http_body.rs` 与 `src/lan_http.rs` 循环外缓存 `JMethodID` 改 `call_method_unchecked`。
  - [x] **`Cargo.toml` 体积与特性精简 + 183 处 `Selector::parse` 缓存**：`rust/raven-parsers/Cargo.toml` 设 `opt-level = "s"` + `lto = "fat"`（保留 unwind，未开 `panic = "abort"`）；`raven-core` 精简 `regex` 为 5 项必需特性并将 4 项 Android 专属网络依赖移入 `target_os = "android"`；`dom.rs` 新增 `css!()` `LazyLock<Selector>` 宏替换 14 文件 183 处静态/动态 `Selector::parse`；`eh.rs:own_warning` 与 `jm_feed.rs:empty_notice` 去 `*` 遍历复用缓冲。
  - [x] **`:core:network` 并发、取消与 AVIF 硬解**：`RavenHttpClient.kt` 接入 `defaultTrustAnchorsForNative()`、自定义 trustManager `WeakHashMap` 缓存、有界 `ThreadPoolExecutor(8..64)` + `ElasticDispatchQueue` + per-host 上限 8、缓存前置 `Content-Length` 检查；`RavenCoilNetworkClient.kt` 改 `awaitResponse()` 并去 `runBlocking`；`RavenImageLoaderFactory.kt` 复用 `originCalls`；`AvifBitmapDecoder.kt` 放开 API 31+ 无锁并行硬解与磁盘直读、软解改 `Semaphore(2)`；`RavenHttpCache.kt` 改 `ReentrantReadWriteLock` + 16 槽分片锁。
  - [x] **`:core:media` 增量淘汰、本地库缓存与 Bitmap 回收**：`GalleryReadingCacheStore` / `GalleryPageCache` 增量记账与节流裁剪；`SrBitmapCache` 增量磁盘淘汰、引用计数清理 `writeGenerations`、内存分级（16/48 MiB）及 `trimMemory(level)`；`JmcomicBitmapUnscrambler` / `GalleryImageSupport` 及时 `recycle()`；`LocalLibraryCatalog` 加 `(id, mtime, length)` 清单缓存；`MediaTransportDataSourceFactory` 复用 `originCalls`；`RustMediaDataSource` 错误体上限 64 KiB。
  - [x] **`SessionCredentialStore` 判重与门禁升级**：`saveSecret()` 同值写入 no-op；`audit-apk-size.ps1` 修复总 `method_ids`（75k）与总 DEX 压缩体积（8 MB）门禁并拆出总 APK（32 MB）/ 非字体载荷（15.5 MB）预算；`audit-r8.ps1` 新增 `-MergedConfiguration` 扫描合并配置与 `host.pro`（均在 PS 5.1/7 实测通过）。
  - **验证结果**：`cargo test --workspace --locked --features sqlite` 全绿（`raven-core` 720/720、`sqlite_v20_schema` 6/6、`raven-ffi-c` 11/11，零警告）；`:core:common:test` / `:core:security:testDebugUnitTest` / `:core:network:testDebugUnitTest` / `:core:media:testDebugUnitTest` / `:app:compileDebugKotlin` 全部 `BUILD SUCCESSFUL`（5m 35s）；`check-redlines.ps1`、`audit-r8.ps1`、`audit-stats.ps1 -Verify`（`3,783 / 716`）全部通过。
  - **留待后续**：`SrBitmapCache.trimMemory(level)` 接入宿主 `onTrimMemory`；`Rust` `http_cache.rs` 并发 `trim_dir` 与写锁协调；`tools/site-canary/CanaryHttpClient.kt` 可复用 `defaultTrustAnchorsForNative()`；Wave 3 新 `.so` 体积待真机/Release 打包时对比实测。
- **Wave 4（已完成，2026-12-26）— UI 滚动/状态治理 + 站点层安全与重复基础设施收敛**：
  - [x] **设计系统 + browse/settings/player 重组与节流 + `onTrimMemory`**：`RavenSearchTopBarContracts.kt` 新增 `frostedFractionProvider: (() -> Float)? = null` 并由 `RavenExpandableSearchTopBar` 透传；`RavenSegmentedTabs.kt` 轨道背景改语义 token `colors.surface2.copy(alpha = 0.72f)`；`SiteDirectoryScreen` / `SettingsSearchList` 延迟读取滚动进度；`SiteFeedChrome` 补 `key`/`contentType` 与 `remember`；`ExploreScreen` `remember` 动作包并移出条件 branches 的 `channelAccess` 收集；`ExploreRecommendationsViewModel` 补 `.flowOn(dispatchers.default)` 与 `WhileSubscribed(5_000L)`；`BackupRestoreScreen` `remember` 动作包且子组件不再传 VM；`StorageMigrationViewModel` 进度回调加 `100ms` 节流；`PlayerEpisodes` 补 `key`/`contentType`/`remember`；`AudioWorkScreen.AudioWorkMessageEffect` 改收 `Flow<String>`；`RavenApplication.onTrimMemory` 安全无副作用地调用已创建 `SrBitmapCache.trimMemory(level)`。
  - [x] **`:feature:library` 滚动 `snapshotFlow` 解耦 + 图表/过滤/表单防覆盖**：`DownloadsScreen` / `FavoritesScreen` / `LocalLibraryScreen` / `LibraryHubShelfList` 改用 `snapshotFlow { ... }.distinctUntilChanged()` 消除每帧重启协程；`HistoryScreen` / `ShelfDetailScreen` / `StatsScreen` 移除顶层 `by` 解包滚动分数；`StatsCharts` 延迟读取动画并在 `remember(slices)` 缓存语义描述；`FavoriteFolderSheets` 改 `HashSet` 键集消除 O(N×M)；`DownloadMetadataEditorSheet` 加 `hydrated` 防覆盖用户输入；`SmartShelfFilters` 记录 `lastEmittedInclude`/`Exclude` 防回灌改写草稿。
  - [x] **`:feature:reader` Snackbar 防吞通知 + `ReaderThumbnailCell` + `ReaderViewportLayout`**：`ReaderUiState`/`GalleryDetailUiState` 新增自增 `snackbarEventId`（清空不归零），同步修齐 `ReaderSession`/`ReaderChapterPrefetcher`/`GalleryDetailViewModel`/`GalleryChapterController`/`clearSnackbar(eventId)` 及 Effects，补 2 项回归单测；`ReaderThumbnailCell` 移除镜像状态 `localThumb` 不再以 `Bitmap` 为 key；`ReaderViewportLayout` 用 `Box + onSizeChanged` 取代 `BoxWithConstraints`。
  - [x] **`:core:site-spi` 安全与零拷贝基建收敛 + `CanaryHttpClient`**：新建 `SiteHttpResponseSupport.kt`（统一挑战/限流关键词表与状态码映射）和 `SiteHostRetry.kt`；`CopyAppProtocol.kt` 新增 `assertPinnedCredentialHost`（非 pinned 主机禁带 `Authorization`/`Cookie` 硬断言）、`postAcrossHosts`、`requestAcrossHosts`；收敛 `R34vRestrictions`（消除漂移与双重判定）、`VideoSiteResponse`、`ComicCommon`、`NhentaiApi`、`HitomiApi`、`GalleryChallengeDetector`、`DirectGalleryHttp`、`WordPressPhotoEngineApi`、`XxCosplay`、`Coserslove`、`CosplayteleVideoApi`、`Asmr100Transport`、`CopynovelApiClient`、`LinovelibSitePlugin`、`CopyApiTransport`、`CopyAppApiStrategy`、`RelamanhuaAuthSource`、`VideoSiteHttp`、`Manwa2Transport`；`CanaryHttpClient` 切换 `defaultTrustAnchorsForNative()`；补 3 组 `:core:site-spi` 单测。
  - [x] **跨 Feature `SiteLinkPreview` 单一来源收敛**：新建 `SiteLinkPreview.kt`，`OpenFromLinkSheet` / `LibraryHubState` / `LibraryHubViewModel` / `ReaderQueueSheets` 共用统一模型与 exhaustive `displayKindLabel`，补 `SiteLinkPreviewTest`。
  - **验证结果**：14 个受影响模块（`:core:site-spi`、`:core:designsystem`、5 个 `:sites:*`、5 个 `:feature:*`、`:tools:site-canary`、`:app:compileDebugKotlin`）全部 `BUILD SUCCESSFUL`；`check-redlines.ps1` 与 `audit-stats.ps1 -Verify` 通过（`README.md` 与 `docs/ONBOARDING.md` 同步为 `3,796 / 719`）。
  - **留待 Wave 5 收尾**：9 个 `:feature:library` 伴生顶栏文件（`DownloadsTopBar`、`FavoritesTopBar` 等）可进一步透传 `frostedFractionProvider`；`SharedLinkSheet.kt:108-123` 文案映射收敛；`SrBitmapCache` 可考虑以伴生弱引用替代 `RavenApplication.onTrimMemory` 中的 `@KoinInternalApi`。
- **Wave 5（已完成，2026-12-26）— 收尾优化、顶栏延迟读数收齐、构建与文档/Detekt 卫生清理**：
  - [x] **SQL 模板热路径缓存**：`core/database/.../NativeQueries.kt` 新增有界 `ConcurrentHashMap<Long, String>`（上限 256）缓存已校验的 `Select.sql(count)` 模板（仅在 `RustParsers.available` 时命中），补 `NativeLibraryDatabaseTest` 覆盖。
  - [x] **移除 `RavenApplication.onTrimMemory` 的 `@KoinInternalApi`**：`core/media/.../reader/SrBitmapCache.kt` 新增 `AtomicReference<WeakReference<SrBitmapCache>?>` 与 `SrBitmapCache.trimActiveMemory(level)` 静态入口，替换 `RavenApplication.kt` 中 `@OptIn(KoinInternalApi::class)` 内部 API 调用，补 `SrBitmapCacheTest`。
  - [x] **`:feature:library` 顶栏延迟读数与 Hub 去 VM 传参收齐**：更新 `DownloadsScrollState`/`DownloadsCollection`/`DownloadsTopBar`/`DownloadsScreen`、`FavoritesTopBar`/`FavoritesScreen`、`LocalLibraryLayout`/`LocalLibraryScreen`、`HistoryToolbar`/`HistoryScreen`、`ShelfDetailActions`/`ShelfDetailBody`/`ShelfDetailTopBar`/`ShelfDetailScreen`、`DownloadsViewModel` 与 `LibraryHubScreen`（共 16 文件），将 9 个伴生顶栏全部接通 `() -> Float` 延迟提供者；`DownloadsViewModel` 新增结构化 `topBarSummary` 并移除 `rememberLibraryHubTopBarStates` 的 VM 参数。
  - [x] **Gradle 构建卫生与脚本健壮性**：根 `build.gradle.kts` 为 `detektSources` 补 `PathSensitivity.RELATIVE`、豁免 3 个零 Rust 模块（`:core:model` / `:core:designsystem` / `:feature:widget`）免挂 `buildRustHost` 与 5 个零 Robolectric 模块免挂 `robolectric-rust-configurer.jar`；`app/build.gradle.kts` 去除与 `RavenScreenshotsPlugin` 重复的 4 项测试/调试依赖，并将签名环境变量/系统属性读取迁至 `providers.*`（Configuration Cache 友好）；修复 `tools/plugin-bench/classify-native-misses.ps1` 硬编码 `.Split(...)[5]` 路径切片（PS 5.1/7 实测通过）。
  - [x] **文档漂移修复与 Detekt 规则增强**：同步 `README.md`、`docs/ARCHITECTURE.md`、`docs/ONBOARDING.md`（HarmonyOS 设计语言 v5.0、39 活跃 + 2 冻结站点、`:sites:gallery` 11、补齐 `:sites:novel`、移除已删 `NativeRoomTransaction`、消除 Drawer 矛盾、同步双预算 APK 门禁与 `JVM @Test` 基线 `3,798 / 719`）；`config/detekt/detekt.yml` 启用 5 项零误报轻模式规则（`EqualsAlwaysReturnsTrueOrFalse`、`EqualsWithHashCodeExist`、`InvalidRange`、`UselessPostfixExpression`、`WrongEqualsTypeParameter`）。
  - **验证结果**：`.\gradlew.bat detekt --no-daemon` 零告警通过；`:app:verifyBaselineProfile` 通过（27 条规则）；`:core:database:testDebugUnitTest` / `:core:media:testDebugUnitTest` / `:feature:library:testDebugUnitTest` / `:app:testDebugUnitTest` 全部 `BUILD SUCCESSFUL`；`check-redlines.ps1`、`audit-r8.ps1`、`audit-stats.ps1 -Verify`（`21 modules`、`35 tables v20`、`39 sites`、`22 repos`、`1.2.2/59`、`JVM @Test 3,798 / 719`、`androidTest 210 / 77`）全部通过；累计变更 `190 files changed, 5691 insertions(+), 2406 deletions(-)`。

---

## 9. Phase 2 独立专项清单（按风险有意延后，需独立分支 + 真机验证）

以下高风险结构工程涉及数据库版本迁移、大范围 Parity 契约测试改造、插件哈希重签或外部大包下载，未混入本轮热修，建议作为独立 PR 配合平板真机（25079RPDCC）专项推进：

1. **Room 生产彻底退场**：迁移 `core/database/src/main/.../{dao,entity,converter,RavenDatabase}` 至测试源集并移除 `api(libs.androidx.room.*)` 与 KSP（涉及 102 处回退与全量 Parity 测试改造）。
2. **69 文件死 Jsoup 代码与 `worker.dex` 清理**：需同步重签 `app/site-base.sha256` 并验证离线内置站点清单与动态插件兼容性。
3. **SQLite Schema v21 索引迁移 + WAL 只读连接池**：新增高频查询组合索引与读连接分离，须配套真机旧版数据库无损升级演练。
4. **Gradle Wrapper 切换 `bin.zip`**：避免离线/慢网环境重复触发 ~150 MB 发行包下载，在 CI 环境确认后统一切换。
5. **零星长尾收口**：合并重复 `HANDOFF.md`、修正 `ARCHITECTURE.md:23` 的 `queries.rs` 引用、对齐 `SharedLinkSheet.kt:108-123` 文案映射、Rust `http_cache.rs` 并发 `trim_dir` 与写锁协调、`VideoDownloadRequests.submit()` 首次 `enqueue()` 预热。
