# P5 拷贝双站 `raw_response_to_complete_result`（2026-12-22，桌面 JNI）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P5：
> 「先在旧 Kotlin 提取器禁用时运行 `raw_response_to_complete_result`」。本文件记录 P5 的第一刀：
> 拷贝双站（`mangacopy`/`relamanhua`，`copynovel`）的原始响应→完整结果契约测试。
> **P5 其余部分未完成**，见第 4 节。

## 1. 交付物

| 文件 | 用例数 | 覆盖 |
|---|---:|---|
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/MangacopyRawResponseToCompleteResultTest.kt` | 10 | 首页五架（329/330）、列表游标与总数（398）、无游标搜索（398）、章节页去重/偏移（377）、章节图序置换（302）、详情元数据/描述/分类（381）、403/210 类型化错误、畸形与未知结构不伪造空页、真实空页 |
| `sites/novel/src/test/kotlin/com/raven/app/sites/novel/CopynovelRawResponseToCompleteResultTest.kt` | 7 | 目录响应→完整 `FeedPage`（361）、空目录页、非成功与畸形输入、分卷详情（322，`txt_addr` 不下发原生）、书籍详情+分卷（379）、目录请求规划（326）、插件级题材目录（362） |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/MangacopyNativePluginFlowTest.kt` | 3 | 插件级 armed 流程：首页五架（329）+ 作者搜索（382/398）+ 详情/章节图序（381/302）+ 请求方法与参数断言；列表路由与游标续页（380/335/398）；210 挑战与 401 登录过期的类型化错误 |
| `sites/novel/src/test/kotlin/com/raven/app/sites/novel/CopynovelNativePluginFlowTest.kt` | 3 | 插件级 armed 流程：首页（361）+ 搜索（326/361）+ 书籍详情（379）+ 分卷章节分组（322/300）+ 401 登录过期类型化错误 |

## 2. 禁用旧 Kotlin 提取器的做法

测试体内统一用 `RustContract.setLegacyForbidden(true)`（`finally` 复位）：

- 旧路径（原生返回空帧后 Kotlin 自行解析）会被 `RustParsers.noteLegacyExecution` 直接抛 `IllegalStateException`；
- 因此「原生未覆盖却静默回退 Kotlin」在启用该模式的用例里＝失败，而不是被对比测试掩盖；
- 负例（非成功码 403/210、畸形 HTML/JSON）分两类断言：
  - 有类型化失败的（403/210）走原生帧内 `checkStatus`，测试断言 `SiteException.Forbidden`（`isChallenge` 分辨 403/210）；
  - 无成功帧的畸形输入断言原生返回 `null`（不伪造空列表），且不与 armed 模式混用（armed 下 `null` 也会被算作违例并抛出）。

> 说明：armed 模式是**运行期证伪**（证明原生路径被真实执行），并不等于已删除 Kotlin 回退代码；
> 回退代码的删除在 P9 清理阶段。

## 3. 验证命令与结果（2026-12-22 本机桌面）

```powershell
# 原生回归（加载宿主 dll，计 265 / 81 项）
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :sites:comic:nativeRegression :sites:novel:nativeRegression --no-daemon

# 夹具覆盖
pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict
```

| 检查 | 结果 |
|---|---|
| `:sites:comic:nativeRegression` | `ran=265 skipped=0 ignored=0 failed=0` |
| `:sites:novel:nativeRegression` | `ran=81 skipped=0 ignored=0 failed=0` |
| 新增契约测试（原生加载时） | comic 10 + 3 = 13 项、novel 7 + 3 = 10 项，`skipped=0` |
| 纯 JVM `:sites:comic:test :sites:novel:test`（无原生库） | BUILD SUCCESSFUL；原生用例按 `assumeTrue` 跳过，负例在无原生库下按 `RustParsers.available` 分支断言 `null` |
| `check-site-coverage.ps1 -Fixtures -Strict` | `covered=19/19 previous=35`，`allMissing` 184→196（新增负例的预期 miss） |

夹具覆盖里 `missing` 增量来自负例（403/210/畸形/空结构/非对象行）：原生对这些输入返回空帧是**期望行为**，
不计为漏迁；但 `check-site-coverage.ps1` 在非夹具模式的 `-Strict` 下会把 `missing` 视为欠覆盖，届时需按负例分组看待。

## 3.1 后续增量：消除 376 / 377 / 381 / 302 / 300 / 334 的 Kotlin packet 预切（2026-12-22）

操作号语义不变（376 列表摘要、377 章节页、381 详情元数据、302 图序重排、300 分卷分组、334 选章），输入编码从 Kotlin 拼的 packet 改为**原始 JSON**
（输出帧同步调整，Kotlin 与 Rust 同提交更新；`NativeSuite` 覆盖计数与既有断言保持）。

| 操作号 | 之前 | 现在（Rust 直读原始 JSON） | 输出帧变化 |
|---|---|---|---|
| 376 `summaries` | Kotlin 逐行抽 slug/name/popular/date/sort/credits 成 packet | `rows.toString()` 数组直入；Rust 复用 `write_rows(..., hot=true)` | 每行新增 `locked`+`cover`，去掉行索引号 |
| 381 `metadata` | Kotlin 抽 display/alias/brief/credits 并 `cleanText` 成 packet | `comic.toString()` 对象直入；Rust 做字段提取、`clean_text`、描述拼接、作者与标签 | 不变 |
| 302 `image_order` | Kotlin 抽 `contents[].url` 与 `words[]` 成 int packet | `chapterObj.toString()` 直入；Rust 完成 URL 收集、置换校验与回退原序、返回有序 URL | 由 `indices(IntArray)` 改为 `count + urls` |
| 377 `chapters` | Kotlin 逐行抽 `uuid`/`name`/`datetime_created` 成 packet | 仅保留 4 个分页标量参数，行数组以 `rows.toString()` 直入；Rust 解析 JSON、去重、输出 `locked` | 每行去掉行索引，新增 `locked` 标志 |
| 300 `group_volume` | Kotlin 从 `CopyVolumeSummary` 打包 name/contents 成 packet | 原始卷 JSON（`id/name/prev/next/contents`）直入；Rust 做 `clean_text` 与 `content_type` 解析 | 不变（index/size/title/urls） |
| 334 `selected_chapter` | Kotlin 打包 target/openLast/id/prev/next/contents | 只保留 `target`/`openLast` 两个标量，卷 JSON 以 `text(volumeJson)` 直入 | 不变（flag/prev/next + group） |

Rust 单测：`cargo test --locked` 与 `--all-features` 各 **368** 项通过（原 367，新增 `metadata_reads_the_raw_comic_object_without_a_host_packet`，
并改写 `rank_first_author_and_tag_deduplication_are_stable` 与 `image_order_requires_complete_permutation` 为 JSON 输入 + 回退分支断言）。
桌面 JNI：comic `ran=265`、novel `ran=81`，新增桌面用例后 `op=376 cleanTests=7 returned=19`、`op=381 14/19`、`op=302 7/7`；
`check-site-coverage.ps1 -Fixtures -Strict` 仍 `covered=19/19 previous=35`，`allMissing=196` 不变。

## 4. 仍未完成（P5 剩余）

1. **拷贝双站的 packet 预切已清零**：`nativeSummaries`（376）、`nativeChapterPage`（377）、`nativeMetadata`（381）、
   `orderChapterImages`（302）、`CopyHotParsers` 原有直读（329/330/328/398）、`rustBooks`（361/362）、`readBook`（379）、
   `parseVolumeDetail`（322，仅过滤 `txt_addr`）、`CopynovelModels.groupVolumeEntries`/`selectChapter`（300/334，经
   `CopyVolumeDetail.volumeJson` 与 `parseNovelDetail` 对齐的行 JSON 传入）。仍以 Kotlin 对象模型（frame 解码）打底的：
   `readEntry(volume)` 回填 `GroupedEntry` 时查 `volume.contents[index]`（模型来自 322/379 的 frame 解码）。
   其他站点（`baozi`/`guazi`/`eh`/`jm`/`wnacg` 等）仍有 packet 形式，属 P5 后续批次。
2. **能力表部分回填（2026-12-22）**：`docs/superpowers/plans/2026-12-21-raven-rust-capabilities.csv` 的
   mangacopy/copynovel 共 124 行中已填 66 行的「预期」（base 62/62 + `update` 4/62；其中 4 行另有真机固定 DEX 证据）：
   - 首页与频道 base 正常/错误 × 两站（4 行）：1.1.15 固定 DEX 对照真机证据（`comparePublicHome` fixture 断言条目一致；
     live 仅 `populated`+稳定请求头 `matched`；`controlledServerMatchesBothVersions` 覆盖重定向/延迟/截断/连接重置）；
   - 连载目录与章节 / 搜索 / 图集与看图（mangacopy）与 目录 / 小说正文与章节（copynovel）base 正常（5 行）：
     填预期与桌面 armed 契约证据，实际/执行引擎/是否回退保持未测（桌面实例不等于 base DEX 设备实测）；
   - 另 39 行（主机路由、限流、错误、评论、账号写入、链接解析、登录与验证、搜索、旧缓存、章节/正文错误）
     按现有 JVM/SPI 契约测试（`CopyAppApiStrategyTest`、`NewSerialComicSitesPluginTest`、`MangacopyChapterCatalogTest`、
     `CopyShelfWriter`/`AccountWriterTest`、`CopynovelModelsTest`、`CopynovelSitePluginTest` 等）填「预期/证据/备注」，
     实际/执行引擎/是否回退保持未测。
   - `update` 来源 4 行（链接解析 正常/错误 × 两站）：真机 `SiteCatalogUpdateAndroidTest` 签名通道激活
     （v99、origin=update、摘要=基础包索引）前后对 `registry.get(id).linkResolver` 重放合法/异站 URL，
     解析结果与 base 逐项一致；见 [device-update-linkresolver-20261222.txt](device-update-linkresolver-20261222.txt)
     与 [logcat](device-update-linkresolver-logcat-20261222.txt)。`PublicSitePlugin` 以 `SitePlugin by host` 委托宿主
     linkResolver，故未证明 worker 内独立 resolver 执行。该用例未启用 `setLegacyForbidden`/`legacyCounts`，
     回退次数保持「未测」（计划第 300 行口径：回退次数填实际计数，未采集写未测）。
   - 2026-12-23 再补 1 行 base「搜索 / 错误」：`MangacopyChapterCatalogTest#searchSurfacesATypedErrorForAMalformedResponse`
     （仅 `/api/v3/search/comic` 返回 200 非 JSON → `SiteException.Network`，不返回空列表；断言请求命中该路径且带 `q=orbit`）。
   - 2026-12-23 再补 2 行 base「评论 / 未授权」：新增 JVM 夹具 `MangacopyChapterCatalogTest#commentWritesWithoutLoginAreRejectedBeforeAnyRequest`
     与 `CopynovelSitePluginTest#comment writes without a session token fail as unauthorized before any request`
     （`workFeatures().interactions.submit(POST)` 无会话 token → `SiteException.AuthRequired` 且 0 请求）。
   - 2026-12-23 再补 1 行 base「图集与看图 / 错误」（CSV 875）：`MangacopyNativePluginFlowTest#galleryDetailSurfacesATypedErrorWhenTheComicResponseIsMalformed`
     （仅 `/api/v3/comic2/demo-work` 返回 200 非 JSON → `SiteException.Network`，不返回空图集）。
   - 2026-12-23 再补 1 行 base「目录 / 错误」（CSV 1659）：`CopynovelSitePluginTest#directorySurfacesATypedErrorWhenTheThemeResponseIsMalformed`
     （仅 `theme/book/count` 返回 200 非 JSON → `SiteException.Network`，不返回空目录）。
   - 2026-12-23 再补 1 行 base「图集与看图 / 旧缓存」（CSV 876）：`MangacopyNativePluginFlowTest#chapterImageListIsCachedWithinTheTtlAndBypassedByForceReloadOrExpiry`
     （图页列表 LRU+TTL 30 分钟：TTL 内命中不重取、`forceReload=true` 绕过、过期后重取）。
   - 2026-12-23 再补 1 行 base「目录 / 旧缓存」（CSV 1660）：`CopynovelSitePluginTest#theme directory is cached within the ttl and refetched after expiry`
     （题材目录 themes LRU+TTL 30 分钟：TTL 内命中不重取、过期后重取；只统计 `theme/book/count` 请求）。
   - 2026-12-23 再补 1 行 base「连载目录与章节 / 旧缓存」（CSV 858）：`NewSerialComicSitesPluginTest#mangacopy caches the chapter list for five minutes and refetches after expiry`
     （章节列表 LRU+TTL 5 分钟：TTL 内命中不重取、过期后重取）。
   - 2026-12-23 再补 1 行 base「搜索 / 旧缓存」（CSV 1654）：`CopynovelSitePluginTest#search bypasses a cached error reply and refetches the same URL`
     （`/api/v3/search/books` 的 fromCache 坏响应绕过缓存重取一次：`allowCache` 序列 `[true, false]`、同 URL 去重 1）。
   - 2026-12-23 再补 1 行 base「首页与频道 / 旧缓存」（CSV 852）：`MangacopyNativePluginFlowTest#homeRefetchesUncachedWhenACachedHomeReplyIsNotAJsonObject`
     （`homeIndex2` 缓存返回非 JSON 对象时绕过缓存重取一次：同 URL 的 `allowCache` 序列 `[true, false]`，取回新 banner `fresh-banner`）。
   - 2026-12-23 再补 4 行 base「限流 / 正常」「错误 / 正常」（CSV 884、892、1680、1688）：引用既有正常流程夹具
     `NewSerialComicSitesPluginTest#mangacopy sends official 3_1_1 signed headers, reorders chapter2 words, and supports home, author search, and login`
     与 `CopynovelSitePluginTest#loads home feed search and theme directory using Copy app headers`
     （正常响应不触发限流/错误映射，正常返回条目；实际/执行引擎/是否回退保持未测）。
   其余 58 行仍「待采集/未测/待提供」（均为 `update` 来源；base 场景缺口 0 行）。
   - 2026-12-23 另补 relamanhua base 15 行（CSV 896/900/901/902/912/914/918/924/930/936/937/940/941/948/949）：引用既有夹具
     `NewSerialComicSitesPluginTest#relamanhua loads home, list, author search, detail chapters, chapter images, login, and links`、
     `#mangacopy and relamanhua never cache or report a truncated chapter list`、
     `#mangacopy and relamanhua bind authEpoch to API requests and cancel on mid-flight logout`、
     `#relamanhua maps business code 210 to challenge Forbidden and HTTP 429 to RateLimited`（新增夹具），
     以及共享 `ComicCommon.kt:30-60`/`CopyApiTransport.kt:67-68`/`CopyAppProtocol.kt:268-307` 与 `RelamanhuaLinkResolver.kt:28-30`。口径（Codex 咨询结论）：
   base=当前内建基础包 DEX，update=签名校验后实际启用的更新包；基线行为=迁移前同输入观测。
   - 2026-12-23 补齐 relamanhua 剩余 base 13 行（CSV 897/906/907/908/913/919/920/925/926/931/932/944/945）：
     `ComicSiteRequestCompatibilityTest#eachAccountDecoratesOnlyItsOwnPinnedHostsAndRejectsItsOldEpoch`、
     `app/src/test/kotlin/com/raven/app/AccountWriteContractTest.kt#threeShelvesUseNativeWorkIdsAndTheirOwnPinnedHosts`、
     `app/src/test/kotlin/com/raven/app/AccountWriteContractTest.kt#missingAccountFlagsAndMismatchedTargetsNeverOfferAChange`（扩展覆盖 relamanhua）、
     `AccountListsContractTest#memberListsNeverFallBackToGuestOrAnotherSite`、
     `AccountListsContractTest#delayedLoginAndLogoutCannotReplaceASharedAccount`、
     `CopyHotRestrictedPreviewTest`、`SerialDiscoveryTest#relaLockedPreviewIsNeitherACompleteChapterNorALoginPromise`，
     以及新增 JVM 夹具（均在 `sites/comic` 的 `NewSerialComicSitesPluginTest`）：
     `#relamanhua login rejects blank credentials and a response without a token`、
     `#relamanhua home refetches uncached when a cached reply is not a json object`、
     `#relamanhua search surfaces a typed error for a malformed response`、
     `#relamanhua caches the chapter list for five minutes and refetches after expiry`、
     `#relamanhua caches chapter images for thirty minutes and bypasses force reload`、
     `#relamanhua caches the resolved author slug across pages`。
     relamanhua base 28/28 已填（`update` 28 行仍待真机签名更新包重放）；实际/执行引擎/是否回退保持未测（base 真机未采集）。
3. **未覆盖能力**：`CopyCommentBook` 的 362/393 以外评论区写入、封面与图片处理、媒体钩子未测；
   `relamanhua` 与 `copynovel` 阅读正文（章节 TXT 解码与 301 段落过滤）未由插件级流程覆盖；
   2026-12-23 jmcomic base 27/27 补齐（CSV 780–831 的 base 行）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/JmcomicCapabilityFixturesTest.kt` 6 个 JVM 夹具
   （`#jmcomic maps rate limit not found forbidden and empty bodies to typed errors`、
   `#jmcomic feed and search never serve stale cached responses and home degrades when popular fails`、
   `#jmcomic album chapter list is fresh while photo chapter cache follows route key and force reload`、
   `#jmcomic rejects malformed chapter image metadata and reports a missing album chapter`、
   `#jmcomic comments load read-only from album pages and reject non-album or login-gated contexts`、
   `#jmcomic link resolver rejects foreign hosts and malformed resource links`），
   并引用既有 `WnacgAndJmcomicPluginTest`、`ComicSitesUpgradeTest`、`WaveABatch3AFixesTest`、`ComicAccessRegressionTest`、`JmcomicReadingLinkTest`、`JmcomicStripMathTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 wnacg base 20/20 补齐（CSV 740–777 的 base 行）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgCapabilityFixturesTest.kt` 7 个 JVM 夹具
   （`#wnacg maps 404 401 429 and empty bodies to typed errors and stops after one request`、
   `#wnacg search maps typed errors and explicit empty page to empty results`、
   `#wnacg feeds search and galleries never serve stale cached responses`、
   `#wnacg feed recovers when the next page link is missing and reports hasMore from pagination`、
   `#wnacg links reject foreign hosts, malformed ids, and unrelated resource pages`、
   `#wnacg detail classifies serial albums and rejects damaged slide readers with ParseError`、
   `#wnacg language filters and sort params build deterministic feed routes`），
   并引用既有 `WnacgAndJmcomicPluginTest`、`WnacgReaderTest`、`ComicDiscoveryTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 hitomi base 17/17 补齐（CSV 706–737 的 base 行）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiCapabilityFixturesTest.kt` 5 个 JVM 夹具
   （`#hitomi maps 404 403 500 oversized payload and malformed gallery scripts to typed errors`、
   `#hitomi routing detail and search caches honor ttl and force reload`、
   `#hitomi failed routing gallery and search responses are not cached and recover on retry`、
   `#hitomi rejects invalid index versions corrupt word data and btree cycles`、
   `#hitomi validates feed page bounds and rejects malformed gallery urls and links`），
   并引用既有 `HitomiSitePluginTest`、`ComicDiscoveryTest`、`ComicSitesUpgradeTest`、`WaveABatch3AFixesTest`、`PublicComicParserParityTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 nhentai base 22/22 补齐（CSV 662–705 的 base 行）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiCapabilityFixturesTest.kt` 4 个 JVM 夹具
   （`#nhentai maps 404 500 malformed json and unauthorized comments to typed errors`、
   `#nhentai detail and search response caches honor ttl and failed responses are not cached`、
   `#nhentai cdn reload rotates at most three times and skips terminal errors`、
   `#nhentai page bounds and link resolver reject malformed and foreign targets`），
   并引用既有 `NhentaiSitePluginTest`、`SiteDiscussionTest`、`ComicSitesUpgradeTest`、`WaveABatch3AFixesTest`、`CatalogInteropTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 xxcosplay base 23/23 补齐（CSV 1350–1393 的 base 行）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/XxCosplayCapabilityFixturesTest.kt` 4 个 JVM 夹具
   （`#xxcosplay maps 429 401 403 500 and foreign redirects to typed errors`、
   `#xxcosplay gallery cache serves pages without refetch and force reload bypasses it`、
   `#xxcosplay search and directory handle missing pages and typed errors`、
   `#xxcosplay video detail validates clips and keeps allowCache on repeated reads`），
   并引用既有 `XxCosplaySitePluginTest`、`XxCosplayArchiveTest`、`GalleryBatch4FixesTest`、`NativeGalleryPagesTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 pixibb base 23/23 补齐（CSV 1498–1541 的 base 行）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PixiBBCapabilityFixturesTest.kt` 2 个 JVM 夹具
   （`#pixibb maps 404 401 403 429 500 and challenge to typed errors`、
   `#pixibb video and directory reject invalid targets and video fetches bypass cache`），
   并引用既有 `PagedAlbumSiteTest`、`GalleryDiscoveryTest`、`PixiBBDirectoryFallbackTest`、`NativeGalleryPagesTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 manwa2 base 24/24 补齐（CSV 952–999 的 base 行）：新增 `sites/comic/src/test/kotlin/com/raven/app/sites/comic/Manwa2CapabilityFixturesTest.kt` 4 个 JVM 夹具
   （`#manwa2 maps http statuses api codes and missing chapters to typed errors`、
   `#manwa2 detail chapter and image caches honor ttl and force reload`、
   `#manwa2 link resolver and media hook normalize and reject invalid targets`、
   `#manwa2 host routing ignores foreign redirects and sends no auth headers`），
   并引用既有 `Manwa2ChapterPaginationTest`、`NewSerialComicSitesPluginTest`、`ComicSitesUpgradeTest`、`WaveBBatch3BFixesTest`、`SortAndPaginationSemanticsTest`、`CatalogInteropTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 everia base 17/17 补齐（CSV 1158–1189 的 base 行）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/EveriaCapabilityFixturesTest.kt` 3 个 JVM 夹具
   （`#everia maps http errors and challenge to typed errors`、
   `#everia content page cache hits without refetch and force reload bypasses it`、
   `#everia rejects unsupported scope and invalid routes and keeps 404 search empty`），
   并引用既有 `GallerySitesPluginsTest`、`GallerySitesUpgradesTest`、`GalleryBatch4FixesTest`、`PhotoPageAddressTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 4khd base 17/17 补齐（CSV 1124–1157 的 base 行）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FourKhdCapabilityFixturesTest.kt` 3 个 JVM 夹具
   （`#fourkhd maps http errors challenge and redirects to typed errors`、
   `#fourkhd caches content pages honors force reload and forwards cache flags`、
   `#fourkhd link resolver normalizes and rejects unsupported paths`），
   并引用既有 `FourKhdLargeAlbumTest`、`GallerySitesPluginsTest`、`PhotoPageAddressTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 foamgirl base 17/17 补齐（CSV 1316–1349 的 base 行）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FoamGirlCapabilityFixturesTest.kt` 2 个 JVM 夹具
   （`#foamgirl maps http errors redirects and malformed detail to typed errors`、
   `#foamgirl content page cache hits without refetch and force reload bypasses it`），
   并引用既有 `FoamGirlSitePluginTest`、`GalleryBatch4FixesTest`、`NativeGalleryPagesTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 4kup base 20/20 补齐（CSV 1192–1229 的 base 行）：新增 `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FourKupCapabilityFixturesTest.kt` 3 个 JVM 夹具
   （`#fourkup maps http errors redirects and unsupported scopes to typed errors`、
   `#fourkup caches content pages and honors force reload and cache flags`、
   `#fourkup link resolver accepts site routes and rejects foreign or reserved paths`），
   并引用既有 `GallerySitesPluginsTest`、`GallerySitesUpgradesTest`、`GalleryContinuityTest`、`GalleryBatch4FixesTest`；实际/执行引擎/是否回退保持未测（base 真机未采集）。
   2026-12-23 批量补齐：linovelib base 14/14、missav base 22/22、rouvideo base 22/22、pornhub base 20/20、hohoj base 20/20、javmenu base 20/20、leakgallery base 17/17、javguru base 17/17、xasiat base 17/17 按既有 JVM 测试与源码引用回填（未新增测试文件）。
   2026-12-23 第二批批量补齐：buondua base 17/17、cosblay base 17/17、coswives base 17/17、coserslove base 20/20、cosplaytele base 22/22、galleryepic base 20/20、cospie base 20/20、huazidm base 17/17、mxfuns base 17/17、hanime1 base 23/23、r34v base 32/32 按既有 JVM 测试与源码引用回填（未新增测试文件）。
   2026-12-23 第三批批量补齐：asmr100 base 29/29、baozimh base 22/22、ehentai base 29/29、exhentai base 29/29、guazimanhua base 20/20、hipmh base 20/20、iwara base 32/32 按既有 JVM 测试与源码引用回填（未新增测试文件）；全部 41 站 base 885/885 已完成，余 841 行 update 来源待真机。
   packet 预切与 `rust-rules` 解释器仍缺。
**已覆盖**：插件级 armed 流程（`MangacopyNativePluginFlowTest`、`CopynovelNativePluginFlowTest`）——
首页/列表分页游标/作者搜索/详情/章节图序/书籍详情/分卷分组，请求方法、路径与查询参数已断言。
拷贝双站 base 62/62（+ `update` 4/62）、`relamanhua` base 28/28、`jmcomic` base 27/27、`wnacg` base 20/20、`hitomi` base 17/17、`nhentai` base 22/22、`xxcosplay` base 23/23、`pixibb` base 23/23、`manwa2` base 24/24、`everia` base 17/17、`4khd` base 17/17、`foamgirl` base 17/17、`4kup` base 20/20、`linovelib` base 14/14、`missav` base 22/22、`rouvideo` base 22/22、`pornhub` base 20/20、`hohoj` base 20/20、`javmenu` base 20/20、`leakgallery` base 17/17、`javguru` base 17/17、`xasiat` base 17/17、`buondua` base 17/17、`cosblay` base 17/17、`coswives` base 17/17、`coserslove` base 20/20、`cosplaytele` base 22/22、`galleryepic` base 20/20、`cospie` base 20/20、`huazidm` base 17/17、`mxfuns` base 17/17、`hanime1` base 23/23、`r34v` base 32/32、`asmr100` base 29/29、`baozimh` base 22/22、`ehentai` base 29/29、`exhentai` base 29/29、`guazimanhua` base 20/20、`hipmh` base 20/20 与 `iwara` base 32/32 均按 JVM 证据补齐；
   全部 41 站 base 885/885 完成（CSV 已填 889/1730），余 841 行全部为 `update` 来源仍待真机签名更新包通道采集。
   2026-12-24 nhentai armed `raw_response_to_complete_result`（`NhentaiRawResponseToCompleteResultTest`，6 项）：`setLegacyForbidden(true)` 下验证 feed listing（对象/数组）、gallery detail、comment page、路线规划（分页/热门/搜索 scope+sort+过滤/日文分流域）与畸形响应拒绝 Kotlin 回落；`:sites:comic:nativeRegression` `ran=310 skipped=0 ignored=0 failed=0`（op 366/367/389/394 均有执行，负例为预期 miss），`check-site-coverage.ps1 -Fixtures -Strict` 仍 `covered=19/19 previous=35`；普通无原生库 JVM 测试中该 6 项按 `assumeTrue` 跳过（`skipped=6`）。
   2026-12-24 第二批 armed `raw_response_to_complete_result` + op 303 原 JSON + 平板 `update` 回放：新增 `Relamanhua`/`Wnacg`/`Jmcomic`/`Manwa2`/`Hitomi`/`Linovelib` 共 6 个测试文件 13 项；op 303（`Manwa2Parser.parseChapters`）改为 Rust 直读原始 JSON（`:sites:comic:nativeRegression` `ran=321 skipped=0 ignored=0 failed=0`，`op=303 cleanTests=1 returned=1 missing=0 rejected=0`；`:sites:novel:nativeRegression` `ran=88 skipped=0 ignored=0 failed=0`）；平板 `SiteCatalogUpdateAndroidTest` 扩展 `hanime1` 并回放通过（`OK (1 test)`），CSV 已填 **891/1730**（`base` 885/885 + `update` 6/845），详见 [p5-armed-and-update.md](../20261224/p5-armed-and-update.md)。
   2026-12-24 全 5 组站点 armed 补齐：新增 `Asmr100RawResponseToCompleteResultTest`（3）、`GalleryRawResponseToCompleteResultTest`（3）、`VideoRawResponseToCompleteResultTest`（4），详见 [all-five-groups-armed.md](../20261224/all-five-groups-armed.md)。

4. **真机**：平板 2026-12-22 恢复在线；P3 设备用例与 `LiveSiteTimingAndroidTest` 拷贝双站已跑（见
   [P3/20261222/device-evidence.md](../../P3/20261222/device-evidence.md)）。copynovel 小说正文已由第二轮
   `LiveJourneyAndroidTest -e card 2` 覆盖（`detail|novel → novel|ok`）。仍未覆盖：封面直连（需用户开启直连并配系统代理）、
   目录逐页断言；P5 的逐能力真机基线（base/update 双来源）尚未采集。
5. **退役站兼容**：`coserslove`/`cospie` 的 `RETIRED_HOSTS` 断言等属 P5 另一条，不在本次范围。
