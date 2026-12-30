# Raven Rust 迁移 · 交接说明

## 最新状态 · 2026-12-30 路线 A 最终收口 + 第四/五批平板验收通过

项目方确认采用 **路线 A**：正式版 Android 保持唯一 Kotlin/Compose UI，以统一 `libraven_core.so` + 既有 JNI 操作号 + Rust SQLite `raven.db` v20 + Rust `transport_v2.rs` + 39 个 `.wasm` 站点组件作为最终生产架构（不将主应用强切至独立 `raven-v2.db`）。

- **最终清理与边界扫描**：移除 [RavenImageLoaderFactory.kt](core/network/src/main/kotlin/com/raven/app/core/network/RavenImageLoaderFactory.kt) 未使用的 `import okhttp3.OkHttpClient` 并修正 KDoc；全仓生产代码 `OkHttpClient` 实例化数为 **`0`**。`& .\tools\plugin-bench\check-rust-boundary.ps1 -Strict` 退出码 **`0`**（22 模块 / 2,270 文件，**边界违规 `0` 条**，已登记平台桥 `27` 条，报告 `D:\Raven\build\rust-acceptance\P0\boundary-20261230-084745`）。
- **增量构建**：`:app:assembleDebug :app:compileReleaseKotlin --no-daemon "-Praven.rustAbis=arm64-v8a" "-Pkotlin.compiler.execution.strategy=in-process"` → `BUILD SUCCESSFUL in 1m 18s`。
- **第四 + 五批合并平板验收（`25079RPDCC`，API 37 `arm64-v8a`）**：见 [verification.md](docs/superpowers/acceptance/20261230-rust-cutover-final/verification.md)、[build.json](docs/superpowers/acceptance/20261230-rust-cutover-final/build.json)、[tablet.json](docs/superpowers/acceptance/20261230-rust-cutover-final/tablet.json)。单次覆盖安装成功（APK SHA-256 `20e2f4a9e79abaa27522b5b0dbedd8320dcad5b015d5970682ed0a5695f28d1d`，`libraven_core.so` `b6fab6b2...`），`appId=10381` 与 `firstInstallTime` 不变，冷启动 `930ms`（`PID=997`），五页遍历（`发现 → 搜索 → 鸦巢 → 我的 → 首页`）及 `鸦巢`/`我的`/`首页` 子区块渲染正常、零崩溃零 Rust 错误，正式版与测试包摘要完好，电源 `Awake`。

---

## 前一批次 · 2026-12-30 第五批（最终代码收口与严格边界归零）

已完成第五批 4 条互斥任务，**全仓严格边界扫描已彻底归零（22 模块 / 2,270 生产源码文件，违规 `0` 条）**，并通过 Rust 单测、5 模块定向 JVM 单测、ARM64 Debug/Release 构建与 `:app:lintDebug`（**待用户授权后执行第四+五批合并平板验收**，未启动模拟器，未提交/推送或修改 `release.properties`）：

- **执行分工与审核**：启动 1 个 `omp` Worker 处理 `:app` WorkManager 统一桥接与 `:feature:player` `PlayerProgressPolicy.kt`，满 `600s` 超时且未落盘本批改动，随后由主审直接完成并验证；其余 3 条互斥模块（`:feature:settings`、`:feature:library`、`:feature:reader`）同步并行完成。
- **`:app`（清零最后 1 条 `service_retry` 边界违规）**：[RavenBackgroundMaintenanceWorker.kt](app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt) 新增 `cancelPeriodicMaintenance` 复用已登记的 WorkManager 平台桥；[AndroidSubscriptionWorker.kt](app/src/v2/kotlin/com/raven/app/v2/AndroidSubscriptionWorker.kt) 改为调用该桥接并移除 `WorkManager` 直接引用。
- **`:feature:player`（op `731` 扩展）**：[player_rules.rs](rust/raven-parsers/crates/raven-core/src/media/player_rules.rs) 新增 `PROGRESS_SHOULD_SAVE`（含 P0-13 零位置防覆写、5s 节流与 `abs_diff` 防溢出）；[PlayerProgressPolicy.kt](feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerProgressPolicy.kt) 已切换 fail-closed。
- **`:feature:settings`（op `783` 扩展）**：[auth_policy.rs](rust/raven-parsers/crates/raven-core/src/security/auth_policy.rs) 新增 `IS_HCAPTCHA_HOST` / `ALLOWS_AUTH_RESOURCE` / `AUTH_DOCUMENT_POLICIES`（完整 CSP 生成）；[SiteAuthWebPolicy.kt](feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthWebPolicy.kt) 已切换 fail-closed。
- **`:feature:library`（op `733` 扩展）**：[library_rules.rs](rust/raven-parsers/crates/raven-core/src/media/library_rules.rs) 新增 `FAVORITE_TAG_INDEX` / `FAVORITE_BUCKET_GROUPS` / `IMAGE_FAVORITES_FILTER` / `SHELF_DETAIL_FILTER_SORT`；[FavoritesGrouping.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesGrouping.kt)、[ImageFavoritesFiltering.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesFiltering.kt) 与 [ShelfDetailStateProjection.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailStateProjection.kt) 已切换 fail-closed（`TITLE_AZ` 复用 Rust 自然排序 `sortedByNaturalName`）。
- **`:feature:reader`（op `89` 扩展）**：[page_rules.rs](rust/raven-parsers/crates/raven-core/src/reading/page_rules.rs) 新增 `TAG_SUBSCRIPTION_SLUG` / `FAVORITE_KIND_OF`；[GalleryTagRules.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryTagRules.kt) 已切换 fail-closed。

### 本批验证结果

- **严格边界扫描**：`& .\tools\plugin-bench\check-rust-boundary.ps1 -Strict` 退出码 `0` — `模块 22 个，生产源码文件 2270 个`（默认 21 模块 2,245 个，可选 v2 25 个），**`边界违规 0 条`，已登记平台桥 27 条，覆盖分母检查通过**（报告：`D:\Raven\build\rust-acceptance\P0\boundary-20261230-025148`）。
- **Rust 单测**：`cargo test --manifest-path d:\Raven\rust\raven-parsers\Cargo.toml -p raven-core --locked -- media::player_rules:: security::auth_policy:: media::library_rules:: reading::page_rules::` → **`24 passed; 0 failed`**（`0.01s`）。
- **JVM 单测 + ARM64 构建 + Lint**：`task-770` 完成 `:app:compileDebugKotlin` / `:app:compileReleaseKotlin` 与 `:feature:player`（2 类）/ `:feature:settings`（2 类）单测（仅因误传不存在的 reader 类名报错）；修正类名后 `task-777` 完成 `:app`（1 类）、`:feature:library`（5 类）、`:feature:reader`（4 类）+ `:app:assembleDebug :app:lintDebug` → **`BUILD SUCCESSFUL in 5m 29s`**（`523 actionable tasks: 22 executed, 501 up-to-date`）。
- **最新 Debug APK**：`app/build/outputs/apk/debug/app-debug.apk` SHA-256 为 `e3b0059a072713008d9ed0350da0b9c2f8fb06aa632fd3b0d35978aee7c6a798`（上一次平板验收仍对应第三批 `09085b06...`）。

---

## 前一批次 · 2026-12-30 第四批（app/settings/library/browse 迁移收口）

已完成第四批 4 个互斥模块任务并通过 Rust 单测、4 模块定向 JVM 单测及 ARM64 构建（**尚未执行第四批平板安装验收**，未启动模拟器，未提交/推送或修改 `release.properties`）：

- **执行分工与审核**：启动 1 个 `omp` Worker 处理 `:app`（`BiometricAuthPolicy.kt` + `app_lock.rs`），满 `600s` 超时且未落盘任何修改，随后由主审直接完成并验证；其余 3 条互斥模块（`:feature:settings`、`:feature:library`、`:feature:browse`）同步并行完成。
- **`:app`（op `780` modes `10..=14`）**：[app_lock.rs](rust/raven-parsers/crates/raven-core/src/security/app_lock.rs) 新增生物识别能力策略/可用性/错误过滤/标题脱敏与活动音声路由前置检查（保留既有 `1..=4` 与 `5` 拒包断言）；[BiometricAuthPolicy.kt](app/src/main/kotlin/com/raven/app/BiometricAuthPolicy.kt) 已切换 fail-closed（保持 `allowsMedia` 短路）。
- **`:feature:settings`（op `783` 新增）**：新建 [auth_policy.rs](rust/raven-parsers/crates/raven-core/src/security/auth_policy.rs) 并在 [security/mod.rs](rust/raven-parsers/crates/raven-core/src/security/mod.rs) 注册（`SESSION_ALTERNATIVES` / `MAIN_FRAME_NAV` / `ALLOWS_MAIN_FRAME_REQUEST` / `SHOULD_AUTO_ADVANCE` / `HANDLES_MAIN_FRAME_ERROR` / `HANDLES_SSL_ERROR` / `IS_SAFE_COOKIE_VALUE` / `PARSE_FILTER_COOKIES` / `VALIDATE_REQUIRED_COOKIES`，自动复用 `zeroize_bytes`）；[SiteAuthFsm.kt](feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthFsm.kt) 已切换 fail-closed。
- **`:feature:library`（op `733` 扩展）**：[library_rules.rs](rust/raven-parsers/crates/raven-core/src/media/library_rules.rs) 新增 `civil_month_day_from_utc_days` 及 `STATS_MEDIA_KIND_SHARES` / `STATS_DAILY_ACTIVITY` / `STATS_READING_DAILY` / `STATS_READING_KIND_SHARES` / `SERIES_FOLLOW_ROWS`；[StatsAggregation.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/StatsAggregation.kt) 与 [SeriesFollowWorkbench.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/SeriesFollowWorkbench.kt) 已切换 fail-closed。
- **`:feature:browse`（op `877` 扩展）**：[home.rs](rust/raven-parsers/crates/raven-core/src/home.rs) 新增 `SITE_DIR_CAN_PAGINATE` / `SITE_DIR_BEGIN_REFRESH` / `SITE_DIR_FAILED_KEEP` / `SITE_DIR_DEDUP` / `SITE_DIR_PROJECT`；[SiteDirectoryModel.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryModel.kt) 与 [SiteDirectoryQuery.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryQuery.kt) 已切换 fail-closed。

### 本批验证结果

- `cargo test --manifest-path d:\Raven\rust\raven-parsers\Cargo.toml -p raven-core --locked -- security::app_lock:: security::auth_policy:: media::library_rules:: home::`：`31 passed; 0 failed`（`0.00s`；首轮修复 [library_rules.rs](rust/raven-parsers/crates/raven-core/src/media/library_rules.rs#L724-L728) 两处 `vec![]` 类型推断后通过）。
- `:app:testDebugUnitTest`（2 类）、`:feature:settings:testDebugUnitTest`（3 类）、`:feature:library:testDebugUnitTest`（5 类）、`:feature:browse:testDebugUnitTest`（2 类）+ `:app:assembleDebug :app:compileReleaseKotlin --no-daemon "-Praven.rustAbis=arm64-v8a" "-Pkotlin.compiler.execution.strategy=in-process"`：`BUILD SUCCESSFUL in 3m 48s`（`453 actionable tasks: 49 executed, 1 from cache, 403 up-to-date`）。
- 新 `app/build/outputs/apk/debug/app-debug.apk` SHA-256：`29ffa3ce8f5b8028e62577288e3f34b470566857d2e9648cb74dce6a269724ac`（上一批平板验收仍对应 `09085b06...`）。

---

## 前一批次 · 2026-12-30 第三批（browse/player/settings/library 迁移收口 + 平板冒烟验收通过）

已完成第三批 4 个互斥模块任务，通过 Rust 单测、4 模块定向 JVM 单测、ARM64 构建及 API 37 平板覆盖安装与五页冒烟验收（未启动模拟器，未提交/推送或修改 `release.properties`）：

- **平板验收（`25079RPDCC`，API 37 `arm64-v8a`）**：见 [verification.md](docs/superpowers/acceptance/20261230-rust-cutover-batch3/verification.md)、[build.json](docs/superpowers/acceptance/20261230-rust-cutover-batch3/build.json)、[tablet.json](docs/superpowers/acceptance/20261230-rust-cutover-batch3/tablet.json)。单次 `adb install -r` 覆盖安装成功，`appId=10381` 与 `firstInstallTime` 不变，已安装 APK SHA-256 精确匹配 `09085b06...`（39 个 `.wasm`，仅映射 `libraven_core.so` SHA-256 `20b0c343...`）；依次切换 `发现 → 搜索 → 鸦巢 → 我的 → 首页` 全程 `PID=17924` 无崩溃、`logcat` 零 FATAL/Rust 错误，正式版与 Debug 测试包摘要未变，电源状态维持 `Awake`。未实操 Cookie 导入文件、局域网互传、音轨播放及小说下载。

- **执行分工与审核**：按混合并行策略仅启动 1 个 `omp` Worker 处理 `:feature:browse`（`SiteFeedLoader.kt` + `home.rs`），耗时 `38s` 退出码 `0`，diff 审核 1:1 通过；其余 3 条互斥模块（`:feature:player`、`:feature:settings`、`:feature:library`）由主审同步并行完成。
- **`:feature:browse`（op `877` 扩展，OMP B3-W1）**：[home.rs](rust/raven-parsers/crates/raven-core/src/home.rs) 新增 `SITE_FEED_TAB_SAVE` / `SITE_FEED_BEGIN_REFRESH` / `SITE_FEED_FAILED` / `SITE_FEED_CAN_PAGINATE` 及逐项守卫/截断/尾随/非法标志单测；[SiteFeedLoader.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedLoader.kt) 已切换 fail-closed（保留 `eligibleKey` 副作用顺序不变）。
- **`:feature:player`（op `731` 扩展）**：[player_rules.rs](rust/raven-parsers/crates/raven-core/src/media/player_rules.rs) 新增 `AUDIO_FOLDER_NORMALIZE` / `AUDIO_DEFAULT_FOLDER` / `AUDIO_TRACK_ENTRY` / `AUDIO_LOCAL_REPLACEMENTS`；[AudioWorkState.kt](feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkState.kt)（使用 `OptionalTextResult` 非空包装）与 [AudioWorkOfflineDetail.kt](feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkOfflineDetail.kt) 已切换。
- **`:feature:settings`（op `781` / `782` 新增）**：新建 [lan_address.rs](rust/raven-parsers/crates/raven-core/src/security/lan_address.rs)（op `781`：`IS_LAN_IPV4`、`PARSE_MANUAL_ENDPOINT`）与 [cookie_import.rs](rust/raven-parsers/crates/raven-core/src/security/cookie_import.rs)（op `782`：JSON / Netscape / 粘贴 Header 解析与域/路径/过期/安全校验），在 [security/mod.rs](rust/raven-parsers/crates/raven-core/src/security/mod.rs) 注册（自动复用 `zeroize_bytes`）；[LanSyncAddressValidator.kt](feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncAddressValidator.kt) 与 [BrowserCookieImport.kt](feature/settings/src/main/kotlin/com/raven/app/feature/settings/BrowserCookieImport.kt) 已切换 fail-closed。
- **`:feature:library`（op `733` 新增）**：新建 [library_rules.rs](rust/raven-parsers/crates/raven-core/src/media/library_rules.rs) 并在 [media/mod.rs](rust/raven-parsers/crates/raven-core/src/media/mod.rs) 注册 op `733`（`AGGREGATE_DOWNLOAD_STATUS`、`OFFLINE_PREP_SUMMARY`、`SUBSCRIPTION_GROUPS`）；[ShelfOfflineSummary.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfOfflineSummary.kt) 与 [SubscriptionProjections.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionProjections.kt) 已切换 fail-closed。

### 本批验证结果

- `cargo test --manifest-path d:\Raven\rust\raven-parsers\Cargo.toml -p raven-core --locked -- home:: media::player_rules:: media::library_rules:: security::lan_address:: security::cookie_import::`：`26 passed; 0 failed`（`0.01s`；首轮发现 1 处测试断言未计入 `rawLabel.trim()` 对 `"SE有 ·   "` 的预裁剪，已修正并重跑通过）。
- `:feature:browse:testDebugUnitTest`（2 类）、`:feature:player:testDebugUnitTest`（4 类）、`:feature:settings:testDebugUnitTest`（4 类）、`:feature:library:testDebugUnitTest`（4 类）+ `:app:assembleDebug :app:compileReleaseKotlin --no-daemon "-Praven.rustAbis=arm64-v8a" "-Pkotlin.compiler.execution.strategy=in-process"`：`BUILD SUCCESSFUL in 3m 29s`（`454 actionable tasks: 42 executed, 412 up-to-date`，统一 Rust 库 `libraven_core.so` 已重编打包）。
- 新 `app/build/outputs/apk/debug/app-debug.apk` SHA-256：`09085b06c5615590b97893772757d2dff3e3227ac5e3b93b40d47d39cd274232`。

---

## 前一批次 · 2026-12-30 第二批（reader/novel/browse/settings 迁移收口）

已完成第二批 4 个互斥任务并通过 Rust 单测、3 模块定向 JVM 单测及 ARM64 构建（**尚未执行新的平板安装验收**，未启动模拟器，未提交/推送或修改 `release.properties`）：

- **执行分工与审核**：使用 `cmd /c "omp -p --no-session --no-tools --tools read,edit,write,grep,glob --thinking=low --max-time 600 ... < prompt.md"` 派发 4 个互斥 Worker。**B2-W3（`:feature:browse`）** 1m11s 完成（退出码 `0`），审核通过并修正其单测 `explore_retain_blocks_every_guard` 的一处断言笔误；**B2-W1 / B2-W2 / B2-W4** 达 600s 上限未落盘，随后由主审直接完成。
- **`:feature:browse`（op `877` 扩展，OMP B2-W3）**：[home.rs](rust/raven-parsers/crates/raven-core/src/home.rs) 新增 `PAGE_SNAPSHOT` / `EXPLORE_RETAIN` / `EXPLORE_FAILED`；[FeedPageSnapshotStore.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/FeedPageSnapshotStore.kt) 与 [ExploreFeedLoader.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreFeedLoader.kt) 已切换（fail-closed）。
- **`:feature:reader`（op `89` 扩展）**：[page_rules.rs](rust/raven-parsers/crates/raven-core/src/reading/page_rules.rs) 新增 `LOGICAL_PAGES` / `FIND_LOGICAL_PAGE` / `SPREAD_REALIGN` / `SPREAD_RTL` / `MATCH_SERIAL_CHAPTER` / `NEXT_UNREAD_CHAPTER`；[ReaderPageOrdering.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageOrdering.kt) 与 [SerialChapterMatcher.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/SerialChapterMatcher.kt) 已切换（可空返回值用 `-1` 哨兵解包）。
- **`:feature:reader/novel`（op `732` 新增）**：新建 [novel_rules.rs](rust/raven-parsers/crates/raven-core/src/media/novel_rules.rs) 并在 [media/mod.rs](rust/raven-parsers/crates/raven-core/src/media/mod.rs) 注册 op `732`（`FORMAT_PARAGRAPH` / `PAGINATE` / `SEARCH`，按 UTF-16 偏移对齐，折叠搜索完整消费输入帧）；[NovelReaderPagination.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/novel/NovelReaderPagination.kt) 与 [NovelSearchEngine.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/novel/NovelSearchEngine.kt) 已切换。
- **`:feature:settings`（op `631` 扩展）**：[sync_policy.rs](rust/raven-parsers/crates/raven-core/src/network/sync_policy.rs) 新增 `mode = 2`（解析）与 `mode = 3`（比较）；[UpdateReleaseDiscovery.kt](feature/settings/src/main/kotlin/com/raven/app/feature/settings/UpdateReleaseDiscovery.kt) 已移除重复 Kotlin SemVer 实现（`parseSemVer` 使用 `ParsedVersionResult` 非空包装避免 `checkNotNull` 误判合法 `null`）。`EhTagParsing.cleanMarkdownText` 语义与 op `73` 不同，按计划保留。

### 本批验证结果

- `cargo test -p raven-core --locked -- reading::page_rules:: media::novel_rules:: home:: network::sync_policy::`：`23 passed; 0 failed`（`0.01s`）。
- `:feature:reader:testDebugUnitTest`（4 类）、`:feature:browse:testDebugUnitTest`（4 类）、`:feature:settings:testDebugUnitTest`（`RavenUpdaterTest`）+ `:app:assembleDebug :app:compileReleaseKotlin --no-daemon "-Praven.rustAbis=arm64-v8a" "-Pkotlin.compiler.execution.strategy=in-process"`：`BUILD SUCCESSFUL in 3m 15s`（统一 Rust 库 `libraven_core.so` 已重编打包）。
- 新 `app/build/outputs/apk/debug/app-debug.apk` SHA-256：`71ad7b99f26e5f1d944b042867b85422b44a4beafbbb79aa0404469f01cafea2`。

---

## 前一批次 · 2026-12-30（browse/library 兜底收口 + reader op 89 + player op 731）

在上一批（op `877`、`727 DOWNLOAD_NETWORK`、`878`）基础上，已完成正式版页面第二批并行收口并通过 Rust 单测、4 模块定向 JVM 单测及 ARM64 构建（**尚未执行新的平板安装验收**，未启动模拟器，未提交/推送或修改 `release.properties`）：

- **执行分工与审核**：派发 4 个互斥 `omp` Worker 并行（仅开放 `read,edit,write,grep,glob`，禁用 `bash`/`lsp`）。Worker 2（`:feature:library`）退出码 0，经 `git diff` 审核通过；Worker 1、3、4 达到 600 秒上限退出且未落盘改动，随后由主审直接完成并验证。
- **`:feature:browse`（op `92`/`91`/`90`/`29`）**：[filters.rs](rust/raven-parsers/crates/raven-core/src/search/filters.rs) op `92` 新增 `has_author` 标志位区分 `author == null` 与 `author.name == ""`（不改 op `91`）；[LoadedFeedFilters.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/LoadedFeedFilters.kt)、[ExploreInterests.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreInterests.kt)、[ExploreRecommendationState.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendationState.kt) 移除 Kotlin 兜底并改为 fail-closed；[BrowseRefinementTest.kt](feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseRefinementTest.kt) 补齐空名创作者区分测试。
- **`:feature:library`（op `706`/`707`，OMP Worker 2）**：[DownloadsProjection.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsProjection.kt) 移除 `kotlinProjection`（迁至 [DownloadsTagSnapshotTest.kt](feature/library/src/test/kotlin/com/raven/app/feature/library/DownloadsTagSnapshotTest.kt) 的 `testProjection`）与 `RustParsers.available` 早退；[DownloadsStateProjection.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsStateProjection.kt) 改为 `checkNotNull`；[DownloadsFiltering.kt](feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFiltering.kt) 将 surrogate/非 ASCII 数字平台比较器守卫显式收敛在 `sortDownloads`，其余走 op `706` fail-closed。
- **`:feature:reader`（op `89` + `GalleryCandidates` 清理）**：[GalleryCandidates.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryCandidates.kt) 的 `kotlinPlan`/`kotlinMerge` 迁至 [GalleryCandidatesTest.kt](feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryCandidatesTest.kt)；新建 [page_rules.rs](rust/raven-parsers/crates/raven-core/src/reading/page_rules.rs) 并在 [reading.rs](rust/raven-parsers/crates/raven-core/src/reading.rs) 注册 op `89`（`SPREAD_LAYOUT`、`NEAREST_PAGE`、`INITIAL_PAGE`），[ReaderPageRules.kt](feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageRules.kt) 已切换。
- **`:feature:player`（op `731`）**：新建 [player_rules.rs](rust/raven-parsers/crates/raven-core/src/media/player_rules.rs) 并在 [media/mod.rs](rust/raven-parsers/crates/raven-core/src/media/mod.rs) 注册 op `731`（`SERIES_KEY`、`SKIP_PROMPT`、`QUEUE_CAN_ADVANCE`、`QUEUE_ADVANCE_INDEX`）；[PlayerSkipRuleEngine.kt](feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSkipRuleEngine.kt) 与 [PlayerQueueController.kt](feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerQueueController.kt) 已切换。验证期间修复了 `evaluatePrompt` 的 `read` 块合法返回 `null` 被 `checkNotNull` 误判的问题（改用 `SkipPromptDecision` 包装）。

### 本批验证结果

- `cargo test -p raven-core --locked -- search::filters:: reading::page_rules:: media::player_rules::`：`9 passed; 0 failed`（`0.01s`）。
- `:feature:browse:testDebugUnitTest`（5 类）、`:feature:library:testDebugUnitTest`（2 类）、`:feature:reader:testDebugUnitTest`（3 类）：全部通过。
- `:feature:player:testDebugUnitTest --tests "com.raven.app.feature.player.PlayerUpgradesAndAudioWorkTest"` + `:app:assembleDebug :app:compileReleaseKotlin --no-daemon "-Praven.rustAbis=arm64-v8a" "-Pkotlin.compiler.execution.strategy=in-process"`：`BUILD SUCCESSFUL in 2m 55s`。
- 新 `app/build/outputs/apk/debug/app-debug.apk` SHA-256：`e686fe85c4502df7b3c5523883235988cfc85e67718e1394c9010b99a293e5a4`。

---

## 停工交接 · 2026-12-30（已接手并完成编译/单测收口）

原停工交接的 4 项未完成工作已全部落地并完成 Rust/JVM 单测及 Android ARM64 编译验证（**尚未执行新的平板安装验收**，待用户授权；未启动模拟器，未提交/推送/发正式包，未修改 `release.properties`）：

1. **首页操作 877 已接通两端并补测。** [home.rs](rust/raven-parsers/crates/raven-core/src/home.rs) 补齐 `PROJECT` / `DISK` / `SNAPSHOT` / `RETAIN` / `LOAD_FAILED` 单元测试；[HomeFeedLoader.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeFeedLoader.kt) 接通 `PROJECT`（帧内 `HashMap<String, Int>` 无碰撞映射、`source >= 0` 取原始 `home.sections[source].items`）、`RETAIN`、`LOAD_FAILED`（均 fail-closed `checkNotNull`）；[HomeFeedSnapshotStore.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeFeedSnapshotStore.kt) 接通 `DISK` 与 `SNAPSHOT`，隐身/认证/私有站点限制未放宽；[HomeSpeedOptimizationsTest.kt](feature/browse/src/test/kotlin/com/raven/app/feature/browse/HomeSpeedOptimizationsTest.kt) 新增受限频道阻断与刷新/登录失败恢复测试。
2. **下载操作 727 `DOWNLOAD_NETWORK` 已核验并补测。** 已核对 [DownloadPolicyController.kt](core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadPolicyController.kt) 与 [service.rs](rust/raven-parsers/crates/raven-core/src/media/service.rs) 的 `(connected, metered, unmetered_only)` 顺序、断网拒绝与 `currentPolicy()` 热路径快照更新逻辑。Rust 单测覆盖全部 8 组合及截断/尾随/非法标志；[DownloadCoordinationTest.kt](core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt) 扩充为全 8 组合真值表与实例启停/`setUnmeteredOnly` 测试（`NetworkMonitor` 的回调方法为 `:core:network` `internal`，未改动其生产可见性，跨模块单测未直接模拟实时断网/计费切换）。
3. **搜索与未读追更去兜底，排序回退迁入 Rust 操作 878。** [SearchResultsMerge.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultsMerge.kt)（op `28`）、[SearchUiStateFactory.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchUiStateFactory.kt)（op `27`）、[SearchTagRanking.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchTagRanking.kt)（op `26`，已删 `rankTrendingTags`）和 [HomeFeedStateFlow.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeFeedStateFlow.kt)（op `93`）均移除 Kotlin 兜底，保留 `NativePageWindow` 分页不变。新增非 WASM 宿主操作 `878`（[sort.rs](rust/raven-parsers/crates/raven-core/src/search/sort.rs)、[search.rs](rust/raven-parsers/crates/raven-core/src/search.rs)、[lib.rs](rust/raven-parsers/crates/raven-core/src/lib.rs)），[SearchServerSort.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchServerSort.kt) 与 [SearchSortOptions.kt](feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchSortOptions.kt) 已切换，同步更新 [WaveBBatch1BFixesTest.kt](feature/browse/src/test/kotlin/com/raven/app/feature/browse/WaveBBatch1BFixesTest.kt) 与 [SearchResultIsolationTest.kt](feature/browse/src/test/kotlin/com/raven/app/feature/browse/SearchResultIsolationTest.kt)。
4. **文档已对齐 5.9。** [主计划](docs/superpowers/plans/2026-12-28-raven-rust-cutover.md)“目标与当前起点”已更新为当前 Android 单界面 + 统一 Rust 库现状。

### 本轮验证结果

- `cargo test -p raven-core --locked -- home:: media::service:: search::`：`32 passed; 0 failed`（`0.01s`）。
- `:core:media:testDebugUnitTest --tests "com.raven.app.core.media.download.DownloadCoordinationTest"`：通过（随后 `:feature:browse:compileDebugUnitTestKotlin` 补齐 `FeedSort` import）。
- `:feature:browse:testDebugUnitTest`（`HomeFeedProjectionTest`、`HomeSpeedOptimizationsTest`、`HomeViewModelTest`、`SearchResultIsolationTest`、`WaveBBatch1BFixesTest`、`BrowseRefinementTest`、`SearchViewModelTest`）：`BUILD SUCCESSFUL`（`2m 4s`）。
- `:app:assembleDebug :app:compileReleaseKotlin --no-daemon "-Praven.rustAbis=arm64-v8a" "-Pkotlin.compiler.execution.strategy=in-process"`：`BUILD SUCCESSFUL`（`3m 9s`），`:shared:core-bridge:buildRavenAndroidCore` 已重新编译统一 Rust 库；新 `app/build/outputs/apk/debug/app-debug.apk` SHA-256 为 `4cd9ee7ab05534a08bc3619c1b79319a5c7b09e48cef0426a59fba0c1d59d6a5`。
- 未运行新的平板安装验收（5.9 的 [构建摘要](docs/superpowers/acceptance/20261230-android-home/build.json) / [平板摘要](docs/superpowers/acceptance/20261230-android-home/tablet.json) 仍对应前一个 APK `2edf6e68...`）。

---

## 原停工交接记录 · 2026-12-30 00:34

用户已清除持续任务，要求记录进度后交给其他 AI。当前分支 `main`，HEAD 为 `9be4c633`。实际进度在本机工作树，约 560 条修改和未跟踪记录，包含新 Rust 源文件和验收记录。请保留整个工作树，单独检出 HEAD 会遗失这些工作。未提交、推送或发布正式包。

### 已验证的节点

- 仅开发 Android。Rust 全量迁移基线已获用户验收，全面架构切换仍未完成。正式版 Kotlin / Compose 是唯一界面。替代界面、7 个共享 UI 模块、专用测试、切换开关、桌面应用和这些模块的构建目录已清除。保留原 21 个工程模块和 `:shared:core-bridge`。不要重新引入共享首页、Windows、旧版本兼容或体积优化工作。
- [5.9 验收记录](docs/superpowers/acceptance/20261230-android-home/verification.md)对应最后一次成功的 ARM64 Debug 打包和 Release Kotlin 编译。平板仅覆盖 `com.raven.app.debug` 一次并打开一次，五个原版导航项可见，统一 Rust 库已加载，正式版和测试包摘要未变化。该授权已用完。未卸载或清数据。未启动模拟器。
- [构建摘要](docs/superpowers/acceptance/20261230-android-home/build.json)与[平板摘要](docs/superpowers/acceptance/20261230-android-home/tablet.json)中的 APK SHA-256 均为 `2edf6e68314d20b0b95ec6f91667a1c28d5681394a43d54c9219369e40a5c915`。它们记录的是下述四个文件变更之前的版本。当前 APK 未包含这四项源码修改。
- 39 个 WASM 组件已核对包内摘要。此前[独立包记录](docs/superpowers/acceptance/20261229-single-core/verification.md)显示 39 个组件均完成离线 ping，后续 Hitomi 隐藏站断言失败，权限校验顺序已修，未复测。原版页面仍经 SiteBootstrap、既有 JNI 和 `raven.db` 工作。不能据以上结果认定所有页面已使用新 UniFFI 服务或 39 站联网功能均已验收。没有合并独立引擎数据库。

### 停下时的工作树 · 未编译，未安装

1. **首页仅写了 Rust 端。** [home.rs](rust/raven-parsers/crates/raven-core/src/home.rs) 和 [lib.rs](rust/raven-parsers/crates/raven-core/src/lib.rs) 新增非 WASM 宿主操作 877，包含 `PROJECT`、`DISK`、`SNAPSHOT`、`RETAIN`、`LOAD_FAILED`。Android 尚无调用。接手先核对帧契约，再接 [HomeFeedLoader](feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeFeedLoader.kt) 的投影、保留与错误恢复，以及 [HomeFeedSnapshotStore](feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeFeedSnapshotStore.kt) 的快照准入。PROJECT 使用整数表示同一帧内相同的 browseKey，需无碰撞映射，保留原卡片、请求对象及分页进度。隐身、认证、私有站点限制不得放宽。
2. **下载已写两端，未核验。** [DownloadPolicyController.kt](core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadPolicyController.kt) 和 [service.rs](rust/raven-parsers/crates/raven-core/src/media/service.rs) 增加操作 727 的 `DOWNLOAD_NETWORK`。先核对联网、计费和仅非计费网络三个输入的顺序、断网时的结果，以及热路径快照在网络变化时的更新。不应按已完成项处理。
3. **搜索只定位，未改代码。** 在 `feature/browse/src/main/kotlin/com/raven/app/feature/browse/` 下，重点看 SearchResultsMerge、SearchUiStateFactory、SearchTagRanking 的操作 26、27、28 和排序回退。HomeFeedStateFlow 的未读追更已有操作 93，仍有 Kotlin 兜底。Android 端已有 NativePageWindow 负责分页，避免重复造一套。
4. **文档与验收。** [主计划](docs/superpowers/plans/2026-12-28-raven-rust-cutover.md)的“目标与当前起点”仍有已删除入口的旧描述，以此交接和 5.9 为准。后续重点是核实正式页面的实际业务调用，登录、在线播放、长时间后台和逐站联网均未在本次首页验收覆盖。

接手后按用户要求并行开发，合并后再集中编译。此前通过的任务为 `:app:assembleDebug :app:compileReleaseKotlin`，ARM64、`--no-daemon`、Kotlin 进程内编译。用户要求每轮最多一次经授权的平板验证，不跑模拟器，不重复测试。此次停工未启动任何新构建或设备操作。

## 当前主线 · 2026-12-30

[Android 唯一首页](docs/superpowers/acceptance/20261230-android-home/verification.md) 使用正式版 Kotlin 界面。替代界面、切换分支、桌面应用及其专用测试已经移除。Rust 业务通过单库接入。后续直接对接现有 Android 页面背后的数据与服务，禁止另起一套 UI。

前序记录包括 [5.4 新入口](docs/superpowers/acceptance/20261229-rust-home/verification.md)、[5.5 系统请求](docs/superpowers/acceptance/20261229-launch/verification.md)和 [5.6 跨站搜索、收件箱与活动音频](docs/superpowers/acceptance/20261229-discovery/verification.md)。后续只推进新架构。还需主应用真实登录、后台通知和媒体交互的端到端证据，正式安装包也未在本轮发布。[5.8](docs/superpowers/acceptance/20261229-single-core/verification.md)已将两套 ARM64 库合并，同口径压缩后减少约 3.57 MB。正式 APK 去字体体积和 DEX 仍需单独核对。

项目方要求优先交付核心功能。独立任务并行，集中编译，简短汇报结果与阻碍。体积和压缩不作为开发目标，不为此延迟功能。保留必要的安全、签名和安装校验。

每轮只在获准的平板上验收一次，不跑模拟器。本轮授权仅为覆盖 Debug 并打开修正后的首页一次，禁止卸载或清数据。历史记录不能替代新的设备授权。

## 当前主线 · 全面切换 Rust 架构

**项目方已确认 Rust 全量迁移验收完成。** 下一阶段以 Rust 统一业务状态、规则、执行与错误处理。Kotlin / Compose 负责界面和交互，Android 桥接层执行系统调用。具体顺序、完成条件和回退方式见[架构切换方案](docs/superpowers/plans/2026-12-28-raven-rust-cutover.md)。

默认 Android 路径的后台更新通知已切换到 Rust 操作 `727`。订阅和追更新增、同步后的隐私设置、未读数及桌面伪装共同决定是否发送和遮蔽。Android 负责取数、权限与展示。Rust 工作区 840 项、通知及应用壳 JVM 24 项、开启遥测的 API 34 模拟器原生边界测试 6 项通过。

[PublicSitePlugin.attempt](app/src/main/kotlin/com/raven/app/PublicSitePlugin.kt) 的通用只读选路已切换到 [Rust 操作 874](rust/raven-parsers/crates/raven-core/src/sites/public_route.rs)。[签名回放](docs/superpowers/acceptance/20261228-routing/verification.md)记录了 170 项的执行方、回退和请求数。写入继续禁止自动回退。

默认客户端的重定向、媒体直链查询资格和 HTTP 缓存读取已切换到 Rust 操作 `656`、`623`。[网络验证](docs/superpowers/acceptance/20261228-http/verification.md)确认四站正常读取多出的 8 次调用全部来自匿名镜像和版本探测，保留原隔离策略。

首页、受保护频道、已解锁图集及专用章节解码的入口由操作 `874` 选择。[操作 875](rust/raven-parsers/crates/raven-core/src/sites/public_call.rs)决定隔离请求的额度、超时、索引资格、读取会话与首次断连重试。[本批验证](docs/superpowers/acceptance/20261228-entry/verification.md)覆盖 Rust 工作区 855 项、JVM 71 项，并新增签名更新后的小说正文、缓存及登录限制检查。

[逐跳凭据和限流](docs/superpowers/acceptance/20261228-network/verification.md)已接入 Rust 操作 `657`、`658`，请求规划、响应分类、传输失败和浏览器头的 Kotlin 对照实现移至测试侧。

[播放恢复](docs/superpowers/acceptance/20261228-playback/verification.md)已接入 Rust 操作 `728`，同清晰度换源和降画质候选统一走 `705`。

[文件恢复与初始选流](docs/superpowers/acceptance/20261228-file-stream/verification.md)已接入 Rust 操作 `729`、`858`、`705`、`730` 和 SQLite 变更 `704`。独立媒体测试包通过三种进程中断恢复。

[数据库启动和故障恢复](docs/superpowers/acceptance/20261228-database/verification.md)已切到操作 `569`。Rust 负责判定缺库、封存日志、校验 v20、修复 FTS、恢复和原子替换。

[数据库依赖隔离](docs/superpowers/acceptance/20261228-room/verification.md)已完成。生产数据库模块的编译和运行依赖不含 Room、AndroidX SQLite。历史实体、DAO 和 KSP 生成器只用于测试，应用中的 WorkManager 保留自己的任务库。三个 Android API 各通过 47 项独立测试，API 34 另通过 21 项应用对照和 5 项 R8 检查。

第五批先完成了[跨端收藏、隐私、订阅与插件对照](docs/superpowers/acceptance/20261228-v2/verification.md)。Windows 与 Android API 24、25、34 共用输入，验证两次重开、慢订阅者恢复及 39 个 WASM 组件的离线调用。默认入口和 v20 库保持不变。

[冷启动与浏览选站](docs/superpowers/acceptance/20261228-navigation/verification.md)已接入同一个 Rust 库。默认 Android 的操作 `876` 决定预连接、选站和是否切换活动站点。多平台从同一站点表生成身份和类别，按清单顺序展示，保留上次普通选择。每台测试模拟器逐项对照 123 组偏好与隐藏组合。

[多平台浏览](docs/superpowers/acceptance/20261228-feed/verification.md)已接到 Rust 的 `browse_page`。首页、列表、搜索、过滤、分页和去重共用一个入口。六类代表插件离线回放通过。Windows、三台模拟器和 API 37 ARM64 平板逐项核对了 39 个插件，平板只运行[独立测试包](docs/v2/README.md#平板独立测试)。默认应用壳与 v20 数据未切换。

[片库历史记录与下载队列](docs/superpowers/acceptance/20261228-records/verification.md)已接到 Rust。可选壳中的收藏、已完成下载及对应搜索结果可以打开本地作品。两个冻结站没有可用的本地下载时仅显示历史资料。API 37 平板独立包验证了图片解码、视频取帧、文件缺失、拒绝访问和恢复。默认入口和原应用安装保持不变。

[普通书架、智能书架和订阅](docs/superpowers/acceptance/20261228-collections/verification.md)已接到 Rust。可选壳从一次读取取得收藏、书架关系、智能规则的收藏匹配、下载、订阅与统计。隐藏书架可从管理入口恢复。站点和来源类型共同限定已读范围。v21 的独立汇总表只保存缺少逐条收件记录的外部摘要，不改 v20 表。

[阅读进度与正文](docs/superpowers/acceptance/20261228-reader/verification.md)已接入可选壳。Rust 按站点、作品和章节保存与恢复页码，屏蔽无痕写入和隐藏记录。条漫与双页共用恢复位置。在线页在需要显示时调用 WASM 解析，再由 Rust 请求正文。已完成真实插件离线回放和本地文件重开，尚未验证真实 CDN 链路与平板完整阅读界面。

[本地图集与文档授权](docs/superpowers/acceptance/20261228-documents/verification.md)已接入可选壳。Android 与 Windows 在片库关联图片、目录或 CBZ，Rust 共用索引、校验、进度和撤权检查。API 24、25、34 用系统选择器跨进程恢复到第 2 页。API 37 平板用独立包验证目录与 CBZ 授权，未改已有应用和屏幕状态。

[文件续传与中断恢复](docs/superpowers/acceptance/20261228-transfer/verification.md)已共用 Rust 断点规则。默认 Android 直传音频在 API 24、34 强停后按范围续传，多平台音频和小说执行器已验证跨进程恢复、校验、暂停、重复领取和重试期限。旧断点缺少本地摘要，未完成单元首次从头下载。

[可选壳音轨下载](docs/superpowers/acceptance/20261228-audio/verification.md)已接通插件下载音轨、片库控制、Windows 运行时及 Android 唤醒。Rust 根据作品和音轨顺序重新取址并核验，数据库不存临时链接。默认 Android 和多平台调度共用 Rust 操作 `727` 的平台桥，默认策略保持原值。

[音轨连续验证](docs/superpowers/acceptance/20261228-audio-live/verification.md)修复了播放代理未共用引擎 HTTP 池的问题。API 24、34 的只读模拟器通过真实插件和本地 HTTPS，验证界面入队、403 换址、强停后重开、原 WorkManager 请求续传及离线切歌。断网下由测试投递一次无联网约束的请求。

[旧智能书架的未收藏下载](docs/superpowers/acceptance/20261229-smart-offline/verification.md)已接入。可见的已完成下载由 Rust 合并和选择打开目标。API 24、34 均验证了零收藏、强停重开、书架内点击、双轨播放和隐藏时拒绝读取。

[跨来源智能书架](docs/superpowers/acceptance/20261229-smart-catalog/verification.md)补齐了仅有进度、普通书架关系或未完成任务的作品。两个 Rust 工作区共用章节归并、完成判断与筛选计数。API 24、34 验证 503 项命中、500 项展示和未收藏音频从在线进度到本地播放。

[默认片库直接读取](docs/superpowers/acceptance/20261229-native-catalog/verification.md)通过操作 571–573 在 v20 的同一连接上合并候选、计算首页数量和封面、筛选详情。默认端补齐小说收藏和标签。两端统一音轨识别。API 24、34 分别跑过独立包十项，含标签的完整读取中位耗时均低于等价分表对照。仅测操作 96 的内存合并时，API 24 仍以 Kotlin 较快。

[小说阅读与整本下载](docs/superpowers/acceptance/20261229-novel/verification.md)接入可选壳。Rust 校验目录和章节，保存段落位置，复用文件队列下载并校验正文与插图。API 24、34 经智能书架、阅读器和后台任务下载三章，进程重开后离线恢复第二章，切章和取图无额外请求。另在第 3 章下载中途强停，重开后验证了原工作请求恢复和前两章复用。平板系统取消安装独立包，原安装摘要和休眠状态均未变化。

[文件队列调度](docs/superpowers/acceptance/20261229-file-dispatch/verification.md)已进入 Rust。Windows 运行时在等待任务时可以取消，进程中断和主动关闭后均能恢复小说下载。Android 按任务 ID 唤醒，Rust 判断是否要执行、等候或结束。同一目录由另一个实例持锁时，竞争者在请求站点前退出。工作区 151 项 Rust 测试通过。

[作品选路和播放](docs/superpowers/acceptance/20261229-live-work/verification.md)已接入 Rust。默认操作 705 与可选壳共用画质选择算法，保留各自的默认策略。API 37 平板已补跑文件调度批次独立包，11 项通过，测试结束后核对原有三套 APK 摘要和屏幕状态一致。

[双库升级副本](docs/superpowers/acceptance/20261229-db-copy/verification.md)已通过 API 24、34 各 9 项应用测试，39 个插件与桌面一致。Rust 从两份只读事务复制 v20 主库和当前 SQLite 偏好，保留源库以便旧版回读。初次准备与多平台引擎打开互斥，旧内核用独占创建和文件头最后写入保护目标。默认入口和正式数据保持原样。

[双库停写与空间检查](docs/superpowers/acceptance/20261229-write-gate/verification.md)已接入两套 Rust 内核。默认连接与恢复入口持共享锁，切换句柄取得独占锁并维持到关闭。API 24、34 各 10 项通过，另有 SQLite 空间不足与进程异常退出测试。正式入口仍用 v20。

[启动保护与平板回归](docs/superpowers/acceptance/20261229-startup/verification.md)已把应用锁策略和目录准入交给 Rust。共享租约与默认进程同寿命，切换需在建立 Koin 之前决定。API 37 ARM64 独立包 12 项通过，39 个插件与桌面一致，既有安装保留。真实低空间与大库性能仍待验证。

[回退前差异检查](docs/superpowers/acceptance/20261229-rollback/verification.md)已归档，旧版本迁移、回退与第三份合并候选不再推进。

下一批继续核对 ARM64 大片库读取、峰值内存和隐私变化，补验生产联网约束解除、授权来源与锁屏长任务，继续验证小说长目录性能、Windows 桌面交互、在线图片、取消和限流。正式数据、默认应用壳和后台调度仍分开验证。历史 P10 表格保留原批次记录。

### 2026-12-28 增量核对

[本批验证与复现](docs/superpowers/acceptance/20261228-next/verification.md) · [独立复核](docs/superpowers/acceptance/20261228-next/independent-review.md) · [签名回放](docs/superpowers/acceptance/20261228-next/replay.csv) · [未覆盖的更新项](docs/superpowers/acceptance/20261228-next/pending.csv)

- 默认 Android 集成检查通过。API 24、25、34 模拟器与 ARM64 平板各通过 6 项数据库切换测试。平板只运行独立测试包，30 分钟锁屏播放在 API 36 模拟器上完成。见[设备方法表](docs/superpowers/acceptance/20261228-next/device.csv)。
- 旧库保护与常用站点分类随宿主单独评审。HohoJ 多图修订后重新构建双清单，v2、v3 各 8 项通过，[复测摘要](docs/superpowers/acceptance/20261228-next/recheck.json)列出新包。真实账号、线上封面与受阻入口仍需复验。
- 首帧 P95 在首批 180 个样本中触发复查。[分段复测](docs/superpowers/acceptance/20261228-next/cooled.json)另取 180 个样本，两轮增量均小于基线校准差。保留两组数据，暂不承诺提速。
- 当前基线为 1.2.6 / 63，默认 Android 21 模块、Schema v20，另有可选 9 模块。业务数据库由 Rust 打开。Room 实体、生成器及迁移对照仍需保留。可选多平台内核继续使用单独的 `raven-v2.db`。
- 边界扫描检查了 2,346 份生产源文件，命中 25 处登记的平台桥，规则外命中 0 处。桥接范围包括工作调度、动态库加载与契约、平台安全存储、可见登录或解锁页面和 WebView 验证。规则未覆盖的 Kotlin 业务决策见独立复核。
- 对 6 站补齐 24 个目录键后，共 1,754 项，含基础包 897 项和更新包 857 项。更新包本批在 API 34 的离线签名回放核验 166 项，另有 4 项受阻、687 项未覆盖。回退量只计从隔离进程返回 APK 的次数。成功记录不代表插件内部所有路径都由 Rust 执行。
- 继续保留当前数据版本、站点基础包固定摘要及默认 Android 入口。下文保留 2026-12-25 第 32 批及以前的当时结论，旧批次中的数量和验收状态不可直接套用于本批。

---

## 1. 历史交接快照（第 32 批及以前）

我们在把 Raven（渡鸦）Android 客户端的业务逻辑从 Kotlin 迁到 Rust：**界面和交互留在 Kotlin，站点插件、网络、存储、下载、媒体策略等业务执行迁到 Rust**。方案与验收标准在 `docs/superpowers/plans/2026-12-21-raven-rust-core.md`。

截至第 31 批（第 10–20 批汇总见[验收台账](docs/superpowers/acceptance/P9/20261224/batches-10-to-20-summary.md)），P0–P2 已完成（P1 限契约层），P3–P9 桌面/JVM/Rust、`RavenAudit34` 模拟器及**物理平板 `25079RPDCC`（API 37 `arm64-v8a`）零参数核心回归（12 组 63/63）+ Section C 专项 + Section D 3 轮性能基准（14/14 加速）**均已完成；仅余手工故障注入/VPN/独立 `samplefeed.dex` 夹具、Room/OkHttp 最终退场与 P10 独立验收（未开始）。

| 批次 | 内容 | 状态 |
|---|---|---|
| P0 | 锁定比较对象、覆盖分母、边界扫描器 | ✅ 已完成 |
| P1 | JNI 契约、取消、可观测性 | ✅ 已完成（契约层）。计划点名设备测试 `NativeBoundaryAndroidTest.kt`（5 项 V2 契约）已补齐并在 `RavenAudit34` ARM64 上 `OK (5 tests)`；遥测聚合口径补充已记入 `docs/superpowers/acceptance/P1/20261221/contract.md`。 |
| P2 | 插件独立更新与原生代码分发 | ✅ 已完成 |
| P3 | Rust 实际联网 | 🔶 进行中（代码已清零待独立验收）。全仓生产代码已切换至共享 Rust `transport_v2.rs` + `:core:common` `NativeHttpBridge` + `:core:network` `RavenHttpClient`（含 `RustCoilNetworkClient`、`RustMediaDataSource`、`CanaryHttpClient`、拷贝直连 `android_setsocknetwork` 与签名源隔离），**全仓 `java_network` 边界违规降至 `0`**（4 条 WebView 保留为已登记平台桥）。 |
| P4 | Rust 独占业务数据库与偏好设置 | 🔶 进行中（代码已清零待独立验收）。生产 DI 已全切 Rust SQLite + `SettingsPreferenceImport`（op `567` proto3 解码器），移除 `native_load_fallback` 静默降级，`RavenDatabase` 与 Room 迁移仅保留在测试源集中用于对比回归；**全仓 `room_write=0`、`prefs_store=0`、`native_load_fallback=0`**。 |
| P5 | 五组站点插件逐能力收口 | 🔶 进行中。41 站 `base` 885/885 的 `capabilities.csv` 实测列已按真实 `:nativeRegression`（`failed=0`）诚实回填（4 行真机 + 881 行明确标为桌面夹具待真机复跑），5 组站点均有 armed `raw_response_to_complete_result` 契约，`rust-rules`（op `262/264`）已端到端接通。**全仓 21 模块 `kotlin_preparse=0`**；站点夹具 `allMissing` 压降至 **`2`**（`returned=5805`、`targetReturned=635`，**19/19 追踪 op 全部 `0 Missing / 0 Rejected`**）。`update` 侧 CSV 回放待真机/签包续跑。 |
| P6 | 下载、文件与后台任务 | 🔶 进行中。P6 计划命名契约测试（`range_ignored_restarts_without_append`、`restart_claims_once`）全齐；WorkManager 调度（op `727`）2 处入口经 Rust+JVM 契约核实后登记平台桥，**全仓 `service_retry` 清零至 `0`**；`RavenAudit34` 上 `VideoDownloadQueueAndroidTest`（2/2）与 `AudioFileDownloadSourceStreamingAndroidTest`（2/2）全过；SAF 撤权/磁盘满/杀进程恢复待物理平板实测。 |
| P7 | 播放、阅读、投屏与媒体服务 | 🔶 进行中。P7 计划命名契约测试全齐，`op=140` 清零 `missing`，`RavenAudit34` 上 `NativeMediaCommandsAndroidTest`（4/4）全过；真实 Media3/PiP/锁屏/带屏播放（`CompletedDownloadPlaybackAndroidTest`、`NativeSourceAndroidTest`）待物理平板实测。 |
| P8 | 全仓剩余业务清零 | 🔶 进行中（扫描违规已清零待独立验收）。第 32 批完成剩余 18 条收口（`native_load_fallback` 1→0、`prefs_store` 1→0、`room_write` 11→0、`java_network` 5→0），**`check-rust-boundary.ps1 -Strict` 输出 `边界违规 0 条，已登记平台桥 25 条`**（较 `418` 消除 **100%**）。 |
| P9 | 普通构建切换与旧路径退出 | 🔶 进行中。`raven.rustPlugins` / `raven.rustSqlite` 默认开启，零参数 `:app` / `:core:database` / `:core:media` 构建均自动打包 `arm64-v8a/libraven_parsers.so`。`RavenAudit34` 实证 10 组 **59/59** + `x86_64` 错 ABI fail-closed；**物理平板 `25079RPDCC`（API 37）实证 12 组零参数 `androidTest` 63/63 全通过**、Section C 公网/受控/夹具/更新通过及 Section D 3 轮 14/14 微基准加速（`docs/superpowers/acceptance/P9/20261225/tablet-final-evidence.md`）。仍待彻底移除 Room 依赖与剩余手工故障注入项。 |
| P10 | 独立验收与交付 | ❌ 未开始。四项结论全部「未验收」，严禁宣称迁移已验收或全部完成。 |

以上状态记录当时的自测和独立复核进度。当前项目结论与推进顺序见本文开头。

---

## 2. 已经做好的（可以放心依赖）

### P3 传输侧：Rust 已实际联网的判定

以下能力由 Rust 执行，且有可复现的桌面原生回归证据：

- **共享连接池与网络代次隔离**：网络或代理变更后，旧代次客户端被丢弃，下一次读取重建 TLS 会话。
- **建连、TLS 与证书校验**：证书被拒时报 `SSLException`（归类为 TLS 错误），证书失败不重试。
- **代理协商与代理切换**：经系统 HTTP 代理取数时，目标域名由代理解析；切换代理后另建隧道，旧隧道不复用。
- **重定向**：逐跳由原生发出，每跳重新判定代理、DNS 与凭据范围；跨域跳转不带凭据头，HTTP 降级不跟随，21 跳后停止。
- **解压、读超时、长度上限**：gzip 解码后的正文同样受上限约束；超限立刻停止，正文不会整份进入内存。
- **重试语义**：只有连接级失败（尚未收到响应头）且请求允许重试、且走直连路由时才重试一次；已开始传输正文的读取与代理隧道失败都不重放。
- **缓存协商**：条件请求（`If-None-Match` / `If-Modified-Since`）由原生承接并原样返回验证头；可缓存的读仍归 OkHttp 缓存。
- **增量流式交付**（最近一批）：原生读放到后台线程分块下发，宿主按需拉取；取消、调用超时与长度上限都在读取过程中判定。

### 其它已完成批次

- **P0 基线**：迁移前工作区快照冻结、逐能力表（345 行）、未归因表（99 行）、边界扫描器 `tools/plugin-bench/check-rust-boundary.ps1`。
- **P1 契约**：`rust/raven-parsers/src/contract.rs` 的 V2 帧与结果分类、`cancel(requestId)`、写幂等与 `FileJournal`、遥测计数、禁止旧业务测试模式。
- **P2 插件更新**：清单 schema 1→3 递进、`minHostVersion` 主机门槛、`engine` 声明被**强制执行**（声明 `rust-rules` 却无加载器即拒包，绝不退回 Kotlin）、已接受包持久化与回滚、真机端独立更新实测。

---

## 3. 当时的待办与接手顺序

### 3.1 仍在 Kotlin 执行的传输类别（历史记录 · 已过时）

> [!NOTE]
> 以下说明是第 32 批以前的历史快照；当前生产代码已无任何 `OkHttpClient` 实例化（`0` 处），公开 HTTPS、外部交换/WebDAV、站点认证 HTTPS、签名源隔离与 LAN/Loopback HTTP 全部运行在 Rust [transport_v2.rs](rust/raven-parsers/crates/raven-core/src/network/transport_v2.rs)。

匿名公开读、符合上表条件的媒体与隔离请求以及签名更新通道已接入原生传输。凭据、写入、签名源、账号会话、可缓存读、WebView、Feedback POST、WebDAV 与 LAN 仍走 OkHttp。
逐项归属见 `docs/DATA_MEDIA_SECURITY.md` 的「原生传输归属现状（P3）」。

### 3.2 建议接手顺序

| # | 事项 | 阻塞 | 验收标准 |
|---|---|---|---|
| 1 | ~~P3 设备侧复跑四项用例~~ **已完成 2026-12-22** | — | 逐项 `OK (1 test)`；原始输出、APK/.so 摘要与覆盖缺口见 `docs/superpowers/acceptance/P3/20261222/device-evidence.md`（含 copynovel 小说正文 `novel|ok`；未覆盖：封面直连、目录逐页断言） |
| 2 | 媒体/封面/下载零整包消费 | 依赖 1 的设备证据（已就绪）与播放链路 | 流直接进播放器与落盘，中断后不产生半份文件 |
| 3 | ~~P3 逐类传输归属核对表~~ **已完成 2026-12-22** | — | 16 类逐项判定，见 `docs/superpowers/acceptance/P3/20261222/transport-ownership-checklist.md` |
| 4 | P5 站点逐能力收口（先拷贝双站）— **进行中** | — | 已落：拷贝双站 `raw_response_to_complete_result` 桌面契约 23 项（直调 comic 10 + novel 7；插件级 armed comic 3 + novel 3）；376/377/381/302/300/334 已改 Rust 直读原始 JSON（packet 预切清零，Rust 单测 367→368）。见 `docs/superpowers/acceptance/P5/20261222/copy-raw-response.md`；能力 CSV 已填拷贝双站 66/124 行（base 62/62 + update 4/62 链接解析；余 58 行 `update` 待真机签名更新包重放）；仍待其余站点与 relamanhua 其余链路 |
| 5 | P4 数据库与偏好独占 | 风险最高 | 停用 Room 回调后查询/写入/订阅/重启一致，旧数据无损；盘点见 `docs/superpowers/acceptance/P4/20261222/status.md`，驱动/schema 核对见 `sqlite-driver-check.md`，连接层与 JNI 操作 550–565 见 `connection-layer.md`，偏好迁移见 `prefs-migration.md`；已做 34/34 普通表同源 A/B、`no_room_writer_after_cutover` 正向验收（`RustConnectionTransactionRunner`）、op 565 业务库接管（保留 `room_master_table`）、app 级 cutover 接线（`nativeRoom` 泛化、commit→`RustCommitNotifier`、`CoreDatabaseModule` 探测绑定）、步骤 4 维护窗口程序（`DatabaseCutover` + `maintenanceWindow`）与步骤 6 回退演练（JVM：cutover 后收藏/进度经旧 JDBC/Room 栈读回并继续写、Rust 重启再读回；2026-12-23，`:core:database:nativeRegression` 218 项通过）；**2026-12-23 后续**：`DatabaseCutover` 启动接线（`CoreDatabaseModule`）与设备级 cutover drill（平板 `RoomRustWriteComparisonAndroidTest` `OK (5 tests)`，`tablet-cutover-drill.txt`）、模拟器+平板 API 37 复跑已落；仍待关 Room 写入口/回调与读路径迁移 |
| 6 | P6/P7 下载与播放状态机 | 依赖 4、5 | 续传不拼出损坏文件；后台重启不重复起两份任务 |
| 7 | P8 全仓清零 | 依赖 4–6 | 能力表中未归类项为零 |
| 8 | P9 构建切换与旧路径退出 | 依赖 7 | 不传实验参数即走 Rust；缺库/错 ABI/坏协议版本明确报错 |
| 9 | P10 独立验收 | 依赖 8，须由验收人执行 | 四项结论分别签署，执行者不得代签 |
| 10 | ~~补齐 `bridges.csv`~~ **已完成 2026-12-22** | — | 16 条平台桥（10 个规则条目），违规 427 → 411（同版扫描器）；同轮修正 `kotlin_fallback` 规则误报/漏报，见 `docs/superpowers/acceptance/P0/20261222/platform-bridges.md` |

第 1 项指的四条命令：

```powershell
$runner = 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
adb shell am instrument -w -r -e class com.raven.app.RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors $runner
adb shell am instrument -w -r -e class com.raven.app.CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions -e ravenCopyCompare controlled $runner
adb shell am instrument -w -r -e class com.raven.app.RustTransportAndroidTest#publicPageOpensANativeConnection -e ravenPublicTransport true $runner
```

外加拷贝双站真机实时对照（首页、二次打开、搜索、详情、目录、漫画图页、小说正文、封面）。

### 3.3 平板离线时先做什么

第 3 项（逐类归属核对表）与第 10 项（`bridges.csv`）已在 2026-12-22 完成，见上表。
第 4 项的拷贝双站首刀（`raw_response_to_complete_result` 桌面契约）已在 2026-12-22 落盘，见上表与 `docs/superpowers/acceptance/P5/20261222/copy-raw-response.md`。
平板已于 2026-12-22 恢复在线，第 1 项四项设备用例已复跑通过（见 `docs/superpowers/acceptance/P3/20261222/device-evidence.md`）。
2026-12-23 后续：读路径第一步已落——`RustConnectionTransactionRunner` 新增 `readDatabase`，cutover 下 `NativeQueries.read()` 改用 `readDatabase.nativeQueries()`（Room 连接执行 Rust 生成的 SELECT），不再回落 DAO；平板复跑通过（见 `docs/superpowers/acceptance/P4/20261223/tablet-evidence.md`）。
2026-12-23 再后续：关闭 Room 种子回调与 DAO 写回落——cutover 构建不再注册 `watchLaterSeedCallback`，改由 `seedCutoverDatabase` 在 Rust 连接上幂等安装 42 条 FTS 触发器并写入默认「稍后看」；`CoreDatabaseModule` 先让 Room 完成 schema bootstrap 再 `openForCutover`；`writeBatchThroughConnection` 原生 writer 缺失时 fail-closed，不再回落 Room DAO 写。验证：`core:database:nativeRegression` 新增用例 `source=ok`、平板 `CutoverBootstrapAndroidTest` `OK (1 test)`、`RoomRustWriteComparisonAndroidTest` `OK (5 tests)`（详见 `docs/superpowers/acceptance/P4/20261223/tablet-evidence.md`）。
下一步从第 5 项剩余（P4：读路径从 Room `readDatabase` 进一步迁到 Rust 连接本身，关闭 Room 连接；升级迁移写路径）或第 4 项剩余（`update` 来源 58 行需真机签名更新包重放、其余站点）或第 2 项（媒体零整包消费）入手。

2026-12-23 P5 再后续：jmcomic base 27/27 已补齐——新增 `JmcomicCapabilityFixturesTest` 6 个 JVM 夹具（错误映射/无旧缓存/章节缓存与失效/章节元数据校验/只读评论/链接解析），CSV 累计已填 121/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27）；剩余 update 113 行待真机签名更新包重放。

2026-12-23 P5 三后续：wnacg base 20/20 已补齐——新增 `WnacgCapabilityFixturesTest` 7 个 JVM 夹具（错误映射/搜索空结果/次页空结果/无响应缓存与 forceReload/链接解析/详情分类与损坏 reader ParseError/语言筛选路由），CSV 累计已填 141/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27、wnacg base 20/20）；已覆盖 5 站剩余 update 133 行待真机签名更新包重放。

2026-12-23 P5 四后续：hitomi base 17/17 已补齐——新增 `HitomiCapabilityFixturesTest` 5 个 JVM 夹具（错误映射/缓存 TTL 与 forceReload/失败不缓存重试/索引损坏与 B-Tree 环/页码与地址校验及链接拒绝），CSV 累计已填 158/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27、wnacg base 20/20、hitomi base 17/17）；已覆盖 6 站剩余 update 150 行待真机签名更新包重放。

2026-12-23 P5 五后续：nhentai base 22/22 已补齐——新增 `NhentaiCapabilityFixturesTest` 4 个 JVM 夹具（错误映射/响应缓存 TTL 与失败不缓存/CDN 轮转上限/页码与链接拒绝），CSV 累计已填 180/1730（拷贝双站 base 62/62 + update 4/62、relamanhua base 28/28、jmcomic base 27/27、wnacg base 20/20、hitomi base 17/17、nhentai base 22/22）；已覆盖 7 站剩余 update 172 行待真机签名更新包重放。

2026-12-23 P5 六后续：xxcosplay base 23/23 已补齐——新增 `XxCosplayCapabilityFixturesTest` 4 个 JVM 夹具（错误映射/缓存与 forceReload/搜索与目录缺页/视频详情校验），CSV 累计已填 203/1730（含拷贝双站 base 62/62 + update 4/62、relamanhua 28/28、jmcomic 27/27、wnacg 20/20、hitomi 17/17、nhentai 22/22、xxcosplay 23/23）；已覆盖 8 站剩余 update 195 行待真机签名更新包重放。

2026-12-23 P5 七后续：pixibb base 23/23 已补齐——新增 `PixiBBCapabilityFixturesTest` 2 个 JVM 夹具（错误映射/视频与目录校验），CSV 累计已填 226/1730；已覆盖 9 站剩余 update 218 行待真机签名更新包重放。

2026-12-23 P5 八后续：manwa2 base 24/24 已补齐——新增 `Manwa2CapabilityFixturesTest` 4 个 JVM 夹具（错误映射/缓存 TTL/链接解析与媒体 hook/主机路由），CSV 累计已填 250/1730；已覆盖 10 站剩余 update 242 行待真机签名更新包重放。

2026-12-23 P5 九后续：everia base 17/17 已补齐——新增 `EveriaCapabilityFixturesTest` 3 个 JVM 夹具（错误映射/contentPageCache/scope 与路由拒绝），CSV 累计已填 267/1730；已覆盖 11 站剩余 update 259 行待真机签名更新包重放。

2026-12-23 P5 十后续：4khd base 17/17 已补齐——新增 `FourKhdCapabilityFixturesTest` 3 个 JVM 夹具（错误映射/内容页缓存与 forceReload/链接解析拒绝），CSV 累计已填 284/1730；已覆盖 12 站剩余 update 276 行待真机签名更新包重放。

2026-12-23 P5 十一后续：foamgirl base 17/17 已补齐——新增 `FoamGirlCapabilityFixturesTest` 2 个 JVM 夹具（错误映射/内容页缓存与 forceReload），CSV 累计已填 301/1730；已覆盖 13 站剩余 update 293 行待真机签名更新包重放。

2026-12-23 P5 十二后续：4kup base 20/20 已补齐——新增 `FourKupCapabilityFixturesTest` 3 个 JVM 夹具（错误映射/内容页缓存与 forceReload/链接解析拒绝），CSV 累计已填 321/1730；已覆盖 14 站剩余 update 313 行待真机签名更新包重放。

2026-12-23 P5 十三后续：linovelib base 14/14、missav base 22/22、rouvideo base 22/22、pornhub base 20/20 已按既有 JVM 测试与源码引用补齐（未新增测试）；CSV 累计已填 399/1730；已覆盖 18 站剩余 update 391 行待真机签名更新包重放，其余 23 个 CSV 站点未开始。

2026-12-23 P5 十四后续：hohoj base 20/20、javmenu base 20/20、leakgallery base 17/17、javguru base 17/17、xasiat base 17/17 已按既有 JVM 测试与源码引用补齐（未新增测试）；CSV 累计已填 490/1730；已覆盖 23 站剩余 update 482 行待真机签名更新包重放，其余 18 个 CSV 站点（399 行 base）未开始。

2026-12-23 P5 十五后续：buondua 17/17、cosblay 17/17、coswives 17/17、coserslove 20/20、cosplaytele 22/22、galleryepic 20/20、cospie 20/20、huazidm 17/17、mxfuns 17/17、hanime1 23/23、r34v 32/32 已按既有 JVM 测试与源码引用补齐（未新增测试）；CSV 累计已填 708/1730；已覆盖 34 站剩余 update 660 行待真机签名更新包重放，其余 7 个 CSV 站点（181 行 base）未开始。

2026-12-23 P5 十六后续：最后 7 站 base 已补齐——asmr100 29/29、baozimh 22/22、ehentai 29/29、exhentai 29/29、guazimanhua 20/20、hipmh 20/20、iwara 32/32；全部 41 站 base 885/885 完成，CSV 合计已填 889/1730，剩余 841 行全部为 update 来源待真机签名更新包重放。

2026-12-24 P5 十七后续：新增 `NhentaiRawResponseToCompleteResultTest`（6 项 armed `raw_response_to_complete_result`：listing/详情/评论/路线/畸形拒绝回落）并跑通 `:sites:comic:nativeRegression`（`ran=310 skipped=0 ignored=0 failed=0`）；JVM `@Test` 3615→3621（669 文件）；CSV 889/1730 不变。

2026-12-24 批次收口（P3 媒体流式 / P4 关闭 Room / P5 armed+op 303+平板 update 回放）：
- P3：`IMAGE`/`MEDIA`（含 `Range` 与 `limit=0`）接入 Rust `openV1`/`nextV1`/`closeV1` 流式传输；平板 `AudioFileDownloadSourceStreamingAndroidTest` `OK (1 test)`、`RustTransportAndroidTest` `OK (3 tests)`、`publicPageOpensANativeConnection` `OK (1 test)`；详见 `docs/superpowers/acceptance/P3/20261224/media-streaming.md`。
- P4：全部运行时读与 Flow 迁至 `NativeSqliteConnection` 并在 bootstrap 后立即 `database.close()`；`:core:database:nativeRegression` `ran=220 failed=0`，平板 `RoomRustWriteComparisonAndroidTest` `OK (6 tests)`、`CutoverBootstrapAndroidTest` `OK (1 test)`、`RustDeviceContractTest` 独立运行 `OK (5 tests)`（注：串行连跑曾出现两次无报错卡顿，见 `docs/superpowers/acceptance/P4/20261224/rust-reads-room-closed.md`）。
- P5：新增 6 个 armed 测试文件（13 项），op 303（`Manwa2Parser.parseChapters`）改为 Rust 直读原始 JSON（`:sites:comic:nativeRegression` `ran=321 failed=0`、`:sites:novel:nativeRegression` `ran=88 failed=0`），平板 `SiteCatalogUpdateAndroidTest` 新增 `hanime1` 并回放通过（`OK (1 test)`）；CSV **891/1730**（`base` 885/885 + `update` 6/845），详见 `docs/superpowers/acceptance/P5/20261224/p5-armed-and-update.md`。
- Codex 协作轮（仅本地 `main`，未推送）：[P5 验收](docs/superpowers/acceptance/P5/20261224/eh-raw-html.md) `30fbb2f5` 将 EH 评论（op 393）和详情（op 384）改为 Rust 直读原始 HTML，新增 3 项 armed 契约测试。`:sites:comic:nativeRegression` 实测 `ran=324 skipped=0 ignored=0 failed=0`，op 384 的 1 次 missing 为预期的非 ASCII 数字拒帧，严格覆盖检查 `Fixtures covered=19/19`。[P8 验收](docs/superpowers/acceptance/P8/20261224/stale-search-contract.md) `d9bc03c9` 新增搜索过期分页、切站后过期分页均不得合并的 2 项契约测试，独立验证通过（1m 1s）。本轮平板离线，`adb devices -l` 为空，未执行真机 instrumentation 复测。
- 第二批 Codex 协作轮（仅本地 `main`，未推送）
  - [P5 验收](docs/superpowers/acceptance/P5/20261224/eh-listing-raw-html.md) `e74ae7fc` 将 EH 画廊列表（op 373）改为 Rust 直读原始 HTML，移除逐行 DOM 预切，保留 `personal` 账号链路、同源校验、空页判断和 Kotlin 回退，新增 2 项 armed 契约测试。`:sites:comic:nativeRegression` 实测 `ran=326 skipped=0 ignored=0 failed=0`，`op=373 cleanTests=19 returned=40 missing=1 rejected=0`，唯一一次 missing 为非 ASCII 页数拒帧的预期结果。严格覆盖检查得到 `Site operations=240 returned=5283 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
  - [P8 验收](docs/superpowers/acceptance/P8/20261224/maintenance-worker-contract.md) `cfbab81d` 新增 `RavenBackgroundMaintenanceWorkerTest`，覆盖隐身模式、异常隔离、`CancellationException` 向上传播、过期缓存清理，以及关闭订阅同步后仍执行 WebDAV 和本地清理。Robolectric 定向测试 5/5 通过，耗时 59 秒。
  - Rust 默认测试首次运行时 `network::https::tests::only_a_connection_failure_may_be_retried_once` 出现瞬时并发失败，重跑通过。Clippy、格式检查和静态红线检查均通过。
  - 真机补验（基于 `98172989`，[验收记录](docs/superpowers/acceptance/P5/20261224/tablet-regression-98172989.md)）：平板 `25079RPDCC`（API 37 `arm64-v8a`）无线 ADB 覆盖安装最新 `com.raven.app.debug`（含 `-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true` 与 `release` `libraven_parsers.so`）后实测 18/18 通过：`RoomRustWriteComparisonAndroidTest` `OK (7 tests)`、`RustTransportAndroidTest` `OK (3 tests)`、`SiteCatalogUpdateAndroidTest` `OK (1 test)`、`RustDeviceContractTest` `OK (5 tests)`、`AudioFileDownloadSourceStreamingAndroidTest` `OK (2 tests)`；`raven.log` 确认 `Cutover: Rust owns schema, reads and writes exclusively; Room never opened`。
- 第三批 Codex 协作轮（仅本地 `main`，未推送）
  - [P3 验收](docs/superpowers/acceptance/P3/20261224/https-generation-test-race.md) `abf5dab4` 修复 `rust/raven-parsers/src/network/https.rs` 中 `#[cfg(test)] mod tests` 的 `CURRENT_GENERATION` 并发竞态（新增 `GENERATION_TEST_LOCK` 保护 17 个测试入口，零生产改动），默认并发压测 10/10 轮（200 项）全通过。
  - [P5 验收](docs/superpowers/acceptance/P5/20261224/eh-previews-raw-html.md) `83c5b4d5` 将 EH 预览链接（op 375）改为 Rust 直读原始画廊 HTML（先按 `SiteDescriptor.matchesHost` 同源过滤再去重升序排序，缩略图镜像规范化留在 Kotlin），新增 1 条双站 armed 契约测试。`:sites:comic:nativeRegression` `ran=327 skipped=0 ignored=0 failed=0`，`op=375 cleanTests=8 returned=11 missing=0 rejected=0`，`Site operations=240 returned=5285 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
- 第四批 Codex 协作轮（仅本地 `main`，未推送）
  - [P5 验收](docs/superpowers/acceptance/P5/20261224/eh-page-image-raw-html.md) `e6107ea9` 将 EH 单页图片 HTML 解析（op 307，`eh::page_image`）迁入 Rust，新增 2 条 armed 契约测试（至此 EH 五大公共 HTML 解析 `op 307/373/375/384/393` 全部直读原始 HTML）；`:sites:comic:nativeRegression` `ran=329 failed=0`，`op=307 cleanTests=10 returned=32 missing=0 rejected=0`，严格覆盖 `Site operations=241 returned=5317 targetReturned=569`、`Fixtures covered=19/19`。
  - [P8 验收](docs/superpowers/acceptance/P8/20261224/dlsite-detail-rust.md) `d3709c2c` 将 `:feature:player` 的 `DlsiteDetailParser` 迁入 Rust（op 726，`rust/raven-parsers/src/media/dlsite.rs`），把 `:feature:player` 接入 `native-tests.init.gradle` 并新增 3 条 armed 测试；`:feature:player:nativeRegression` `ran=15 failed=0`，`op=726 cleanTests=6 returned=6 missing=0 rejected=0`。
  - [P9 盘点与平板复验](docs/superpowers/acceptance/P9/20261224/build-matrix-and-boundary-audit.md)：`check-rust-boundary.ps1 -SelfTest` 通过（当前 416 条违规、16 条已登记平台桥）；默认 Debug 构建与全量 Rust Debug/androidTest 构建矩阵均通过；平板 `25079RPDCC`（API 37 `arm64-v8a`）覆盖安装含最新 `op 375/307/726` 的 `com.raven.app.debug` 后 18/18 全通过，`raven.log` 确认 `Cutover: Rust owns schema, reads and writes exclusively; Room never opened`。
- 第五批 Codex 协作轮（仅本地 `main`，未推送）
  - [P5 验收](docs/superpowers/acceptance/P5/20261224/javguru-redirect-rust.md) `61e7044c` 将 `JavGuruPlayback.redirectUrl`（HTML + `window.cfg` 重定向令牌解析）迁入 Rust `op 426`（`rust/raven-parsers/src/video/javguru.rs`），新增 4 项 Rust 单测与 1 项 armed 契约测试；`:sites:video:nativeRegression` `ran=249 skipped=0 ignored=0 failed=0`，`op=426 cleanTests=13 returned=63 missing=0 rejected=0`，严格覆盖 `Site operations=242 returned=5380 targetReturned=569`。
  - [P9 验收](docs/superpowers/acceptance/P9/20261224/rust-startup-verifier.md) `863c2c8e` 新增启动期原生校验门禁 `RustCoreStartupVerifier` 并接入 `RavenApplication.onCreate()`（启用 `RUST_PLUGINS`/`RUST_SQLITE` 时缺库、ABI/符号链接失败或协议不匹配立即抛 `RustCoreStartupException`），新增 6 项单元测试；`:core:common:nativeRegression` `ran=82 failed=0`。平板 `25079RPDCC` 覆盖安装后 18/18 全通过，`raven.log` 实拍 `RustCoreStartup: Rust native contract version 2 verified` 与 `Cutover: Rust owns schema, reads and writes exclusively; Room never opened`。
- 第六批 P9 默认构建切换（仅本地 `main`，未推送）
  - [P9 默认切换验收](docs/superpowers/acceptance/P9/20261224/default-rust-build-switch.md)：`app/build.gradle.kts` 将 `raven.rustPlugins` 与 `raven.rustSqlite` 切换为默认 `true`（传 `-Praven.rustPlugins=false` 联动关闭回退）；Debug 与 Release 默认均仅打包 `arm64-v8a`（本地 `x86_64` 模拟器或 CI 模拟器 job 显式传 `-Praven.rustAbis=x86_64`），均挂 JNI 合并与 Lint 任务而不挂 `preBuild`（零参数 `:app:testDebugUnitTest` 不触发 NDK）；补齐 `app/proguard-rules.pro`（`RustParsers` 全量 `native <methods>`、`NativeWriter`、`NativeImageStructure`），更新 `native-tests.init.gradle` 并新增 `.github/actions/setup-rust-android/action.yml` 接入 `ci.yml` / `release-verify.yml`。
  - 实测：零参数 `:app:testDebugUnitTest` `1m 32s`、回退构建 `34s`（`.so` 计数 0）、R8 冒烟 `2m 26s`（仅 `arm64-v8a` 10.75 MB）、**零参数默认 `:app:assembleDebug`** 仅打包 `arm64-v8a`（10.75 MB，不含 `x86_64`）。零参数默认 APK 安装平板 `25079RPDCC` 后 `RoomRustWriteComparisonAndroidTest` 7/7、`SiteCatalogUpdateAndroidTest` 1/1、`RustDeviceContractTest` 5/5、`AudioFileDownloadSourceStreamingAndroidTest` 2/2 全通过，`raven.log` 确认 `Rust native contract version 2 verified` 与 `Room never opened`。
- 第七批 P9 过渡期旧路径清理与平板专项测试对齐（仅本地 `main`，未推送）
  - 平板专项测试修复（`57415a2b`）：定位 `CompletedDownloadPlaybackAndroidTest` 与 `NativeSourceAndroidTest` 失败均源于既有功能变更（`0957ac2b` 离线视频从下载页进入默认 `autoplay = false` 停在详情页；`55320df8` 有 `playbackSources` 时线路芯片显示 `"$id · 可播放"` 与 `"原站选源"` 行；`6cf041ff` UI v4.0 进度条快速甩手按 `160ms` 惯性投射），而非 Rust 回归。对齐测试断言并改用停顿释手的拖动后，平板 `25079RPDCC` 复测全绿。
  - P9 过渡期旧路径清理：移除 `RustParsers.kt` 中 12 处旧版 ABI 静默回退 `catch (UnsatisfiedLinkError)` 与 `NativeWriter.kt` / `NativeRoomTransaction.kt` 中同类回退（缺符号改为快速失败，交由 `RustCoreStartupVerifier` 报 `ABI_OR_LINK_ERROR`）；将仅用于对照测试的 `RustCommitNotifier`（Room 2.8.5 反射）从生产 `:core:database` 移入 `app/src/androidTest`；移除 `RustConnectionTransactionRunner` 废弃参数 `readDatabase`；收紧 `NativeQueries.read` 与 `seedCutoverDatabase` 在 cutover 模式下拒绝静默回退 Room/Kotlin SQL；复用 `nativeSqliteAvailable()` 并登记 `RustCoreStartupVerifier` 平台桥。边界扫描从 `418` 降至 `404`（`native_load_fallback` `15 -> 1`），生产源码文件 `2227 -> 2226`；`:core:common:nativeRegression` `82/82`、`:core:database:nativeRegression` `221/221`、平板 `25079RPDCC` 6 组共 `20/20` 通过（`CompletedDownloadPlaybackAndroidTest` 1/1、`NativeSourceAndroidTest` 3/3、`RoomRustWriteComparisonAndroidTest` 7/7、`RustDeviceContractTest` 5/5、`VideoDownloadQueueAndroidTest` 2/2、`BackgroundPlaybackAndroidTest` 2/2），默认 APK 仅含 `lib/arm64-v8a/libraven_parsers.so`。
- 第八批 P9 默认 JVM 宿主 Rust 测试接线与首批解析器回退清理（仅本地 `main`，未推送）
  - 宿主机默认原生测试接线（`ed3bba30` + Robolectric `RavenRustAndroidConfigurer`）：根 `build.gradle.kts` 注册配置缓存安全的 `buildRustHost`（`cargo build --locked --features sqlite`）并在默认 JVM `Test` 任务注入 `java.library.path` 与 `raven.rustAutoLoad=true`；通过 `tools/plugin-bench/robolectric/RavenRustAndroidConfigurer.java` 打包 JAR 挂入 Android 模块 `testRuntimeOnly`，让 Robolectric 沙箱与普通 JUnit 共享父 ClassLoader 上的 `RustParsers` / `NativePublicRead` / `NativeImageStructure`，彻底避免重复装载 `raven_parsers.dll`。
  - 移除 11 个已验证生产文件的 Kotlin 回退与 Jsoup 预解析（净删约 420 行）：`DlsiteDetailClient`（op 726）、`JavGuruPlayback`（op 426）、`EhGalleryComments`（op 393）、`EhHtmlParser`（op 375/307）、`Manwa2Parser`（op 392/303）、`CopyHotParsers`（op 302）、`CopyCatalogFeedRequests`（op 335/380）、`CopynovelParsers`（op 379/322/301）、`CrossSiteWorkQuery`（op 11）、`SearchQueryTerms`（op 10）、`TagDictionaryLayers`（op 71/72）。
  - 实测：边界扫描进一步从 `404` 降至 **`385`**（`kotlin_fallback` `160 -> 147`、`kotlin_preparse` `65 -> 59`）；`--configuration-cache`、21 模块全量 JVM 单测（3,679 项）、`:detekt`、15 模块 `:nativeRegression`、严格站点覆盖（`Site operations=242 returned=5382`、`Fixtures covered=19/19`）、红线与文档基线全通过；默认仅 `arm64-v8a` Debug APK 平板 `25079RPDCC` 6 组 `20/20` 全通过，`raven.log` 确认 `Rust native contract version 2 verified` 与 `Room never opened`。
- 第九批 P9 核心与业务模块回退收口（3 路并行 Codex 协作，仅本地 `main`，未推送）
  - `:core:database`（15 文件）：移除 `BackupHistoryMerge` / `BackupMergeCollections` / `BackupMergePlan` / `BackupMerger` / `BackupSettingsMerge` / `BackupShelfMerge` / `BackupSubscriptionMerge` / `CompletionPolicy` / `FeedExposureFilter` / `ReadingPlans` / `ReadingRowBatches` / `DownloadQueueSnapshot` / `ShelfSummaryFlow` / `LibraryFtsDao` / `NativeLibrarySearch` 在有效包体范围内的 Kotlin 回退；保留 `TagDictionaryRepository` 非法 UTF-16 测试契约与超大包体分批守卫。
  - `:core:media` + `:core:site-spi`（10 文件）：移除 `DownloadNotice`（725）、`DownloadPlanning`（241/242/253/704）、`GalleryDownloadRetry`（703）、`GalleryExecution`（724）、`PlaybackQueueMutations`（702）、`PlayerSubtitleDocuments`（141）、`CopyAppHostSelector`（397）、`NumberedFeedPagination`（15）、`SiteChannels`（14）、`SiteHostIndex`（13）的 Kotlin 回退；保留 `LanCastByteRange`、`NovelHtmlTextExtractor`、`TxtNovelParser`、`CopyAppProtocol` 的超限/非 ASCII/畸形回退边界。
  - `:core:network` + `:feature:browse` / `:feature:reader`（10 文件）：移除 `HostPacer`（41/42/611）、`HttpRecovery`（602–604）、`Ipv4FirstDns`（608/609）、`SiteCookiePersistence`（606/607）、`SiteHttpClient`（43）、`SiteHttpErrorMapper`（605）、`SiteHttpExchange`（612/801 前置）、`BrowseMediaSorting`（16）、`SearchRules`（12/17）、`GalleryCandidates`（94/95）的 Kotlin 回退；保留 `EhTagParsing` 2 MiB 超限回退与对照测试依赖的参考函数。
  - 实测：边界扫描从 `385` 降至 **`333`**（`-52`；`kotlin_fallback` **`147 -> 96`**、`service_retry` `8 -> 7`）；`--configuration-cache` 复用命中、全 21 模块 3,679 项 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、严格站点覆盖（`Site operations=242 returned=5382`、`Fixtures covered=19/19`）、红线与文档基线全通过；默认仅 `arm64-v8a` Debug APK 平板 `25079RPDCC` 6 组 `20/20` 通过，`raven.log` 确认 `Rust native contract version 2 verified` 与 `Room never opened`。
- 第十批 P9 五组站点模块回退收口（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `:sites:audio` + `:sites:novel`（9 文件）：移除 `Asmr100Api`（37/38）、`Asmr100Lookup`（39）、`Asmr100Transport`（34）、`LinovelibParsers`（317 及 Jsoup 排行榜回退）等过渡回退，收紧 `Asmr100NativeWorks`（33）、`CopynovelModels`（300/334）、`CopynovelParsers`（322）；保留 `Asmr100Sources`（36）/ `Asmr100TrackParser`（31）2 MiB 边界、`CopynovelModels` 纯模型输入与 `LinovelibParsers`（316/332）缺失正文容器兼容边界。
  - `:sites:comic`（12 文件）：移除 `EhFeedQuery`（310）、`HitomiParser`（368）、`HitomiProtocol`（312/313/318/319）、`JmcomicFeed`（314）、`Manwa2Catalogue`（350/353）、`Manwa2Chapters`（386）、`NhentaiComments`（394）、`NhentaiFeed`（389）、`WnacgFeed`（315）回退，并收窄 `BaozimhParser`（305）/ `GuaziParser`（304）/ `GuaziRouting`（388）至非 ASCII 边界；保留 `GuaziChapterImages`（365）、`HipmhParser`（371）、`NhentaiResponses`（366/367）兼容边界。
  - `:sites:gallery`（7 文件）：移除 `BuonDuaSitePlugin`（216）、`FoamGirlConfig`（212/239）、`GalleryEpicDirectory`（232）、`PhotoPageAddress`（211）、`PixiBBSitePlugin`（217）、`WordPressPhotoCardParser`（213/214）、`WordPressPhotoDetailParser`（215）回退；保留 `CoswivesParsers`、`GalleryUrlUtils`、`PhotoPageAddress`（210）、`RscUuidImageExtractor`、`WordPressPhotoDetailParser`（218）、`XxCosplayParser` 的明确 Rust 上限/语法兼容边界。
  - `:sites:video`（9 文件）：移除 `AnimeSite`（109）、`CospieParser`（131/179）、`HohojParser`（124）、`JavMenuParser`（132）、`LeakGalleryParser`（130/180）、`R34vParser`（112）、`VideoArchiveSites`（128）、`VideoSiteFilters`（106）、`VideoSiteParsing`（100–104）共 15 处回退；保留 `HuaziSitePlugin`、`MissavStreams`、`MxFunsSitePlugin`、`RouvideoCatalog` 的 16 MiB/2 MiB/非 ASCII/base-href 边界。
  - 实测：边界扫描首次跌破 300，从 `333` 降至 **`291`**（`-42`；`kotlin_fallback` **`96 -> 56`**、`kotlin_preparse` **`59 -> 57`**）；5 组 `:sites:*:test` + `:detekt`、15 模块 `:nativeRegression`、严格站点覆盖（`Site operations=242 returned=5382`、`Fixtures covered=19/19`）、21 模块全量 JVM 单测（3,679 项）、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 均全通过；零参数 Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest`（`CompletedDownloadPlaybackAndroidTest` 1/1、`NativeSourceAndroidTest` 3/3、`RoomRustWriteComparisonAndroidTest` 7/7、`RustDeviceContractTest` 5/5、`VideoDownloadQueueAndroidTest` 2/2，共 18/18）全通过（`BackgroundPlaybackAndroidTest` 熄屏阶段触发设备自动锁屏导致无线 ADB 断开与 `Restore the initially unlocked keyguard` 清理断言失败，非本次 `:sites:*` 改动引起）。
- 第十一批 P9 Rust + Kotlin 联动升级消除 16 处 `kotlin_preparse`（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `Linovelib`（`linovelib.rs` + `books/linovelib_nav.rs` + `LinovelibParsers.kt`）：op 316/332 支持缺失 `#TextContent` 仍返回标题与导航，op 320 支持缺标题空占位，op 4 支持过滤后空目录；移除 `parseNovelDetail` / `chapterStep` / `parseChapterPage` / `parseCatalog` 生产路径 `Jsoup.parse` 与回退（新增 3 项 Rust 单测）。
  - `Baozimh` + `Hipmh`（`books/baozi.rs` + `books/hipmh_work.rs` + `BaozimhParser.kt` + `HipmhParser.kt`）：支持 `.empty_chapters_tips` 空章节提示、嵌套/空卡片、异常 AMP JSON 恢复、`<base href>` / `<title>` 标题兜底及首页空作者归档识别；摘除两份解析器全部 5 处 `Jsoup.parse`（新增 6 项 Rust 单测）。
  - `Guazi` + `Wnacg`（`books/guazi.rs` + `books/wnacg.rs` + `GuaziFeedSource.kt` / `GuaziParser.kt` / `GuaziChapterImages.kt` / `WnacgGalleryParsers.kt` / `WnacgParsers.kt`）：原生承接结构化空列表/空搜索、多分支 JSON-LD、旧版 CDN 图片扫描与元数据解析，同时保持损坏/未识别页面的 `None` 拒绝与 `ParseError`；摘除 5 个生产文件的全部 `Jsoup.parse`（新增 7 项 Rust 单测）。
  - `Hohoj` + `R34v` + `Rouvideo`（`video/listings.rs` + `HohojSitePlugin.kt` / `R34vParser.kt` / `RouvideoFeedSource.kt`）：op 152/170/171 原生识别合法空列表并保持未识别页面返回 `None`，摘除 3 处列表 `Jsoup.parse`（新增 3 项 Rust 单测）。
  - 实测：Rust 单测增至 **`399`（`--locked`） / `429 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描从 `291` 降至 **`277`**（`kotlin_preparse` **`57 -> 41`**，`-16`）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`returned=5397`、`targetReturned=585`、`allMissing` `232 -> 207`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 重编验证仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.549s`）。
- 第十二批 P9 Rust + Kotlin 联动升级再消 15 处 `kotlin_preparse`（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `Hanime` + `Pornhub` 播放详情页（`video/listings/player.rs` + `HanimeSources.kt` + `PornhubVideoSource.kt`）：op 194 支持 JS `source` 流回退并保持空 `<video>` 拒绝契约，op 196 支持非标准 JS 媒体定义与 M3U8 回退；移除两处详情页 `Jsoup.parse`（新增 3 项 Rust 单测）。
  - `Missav` + `Pornhub` 列表与 `Missav` 详情（`video/listings.rs` + `video/metadata.rs` + `MissavSitePlugin.kt` + `PornhubFeedSource.kt`）：op 151/153 原生输出合法空列表帧（含 Missav Recombee 占位与 Pornhub 推荐架排除），op 169 容忍畸形 JSON-LD 并回退 HTML 元数据；移除 4 处 `Jsoup.parse`（新增 4 项 Rust 单测）。
  - `R34v` + `Missav` + `Pornhub` 目录（`video/listings/directory.rs` + `R34vDirectoryParser.kt` + `MissavDirectorySource.kt` + `PornhubDirectorySource.kt`）：op 145 支持 Unicode 数字统计，op 142/143 复用卡片扫描并保留 op 142 `<base href>` 拒绝契约；移除 5 处目录 `Jsoup.parse`（新增 3 项 Rust 单测）。
  - `E-Hentai` 详情与评论（`books/eh.rs` + `EhGalleryDetailParser.kt` + `EhGallerySource.kt` + `EhGalleryComments.kt`）：op 384 补全详情字段并保持非 ASCII 数字拒绝契约，op 393 直读原始 HTML 提取评论与 `hc=1` 展开链接，op 307 补齐单图反链；移除 4 处 `Jsoup.parse`（新增 4 项 Rust 单测）。
  - 实测：Rust 单测增至 **`413`（`--locked`） / `443 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描从 `277` 降至 **`263`**（`kotlin_preparse` **`41 -> 26`**，`-15`）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`returned=5405`、`targetReturned=585`、`allMissing` `207 -> 203`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 重编验证仅含 `lib/arm64-v8a/libraven_parsers.so`（本批结束时平板 `25079RPDCC` 息屏离线，未复跑本批 `androidTest`）。
- 第十三批 P5/P6/P9 多线并行推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - `:sites:video`（`video.rs` + 新增 `video/extra.rs` ops `427 / 428 / 429` + 8 个 Kotlin 文件）：下沉 `R34vDetailParser`、`RouvideoDirectorySource`、`JavGuruMedia`、`HuaziSitePlugin`、`HanimeAuthProvider`、`HanimeRoutes`、`R34vAuthProvider`、`VideoAccountWriters` 全部 **10 处** `Jsoup.parse`（新增 9 项 Rust 单测）。
  - `:sites:comic` E-Hentai（`books.rs` + `books/eh.rs` ops `308 / 309 / 373` + `EhFavoriteWriter` / `EhFeedSource` / `EhFeedParser`）：下沉收藏表单、收藏分组、访问/账号校验与公开/个人列表解析，保持非 ASCII 页数拒绝契约，移除全部 **3 处** `Jsoup.parse`（新增 5 项 Rust 单测）。
  - `:sites:gallery` P5 `rust-rules` 校验器与 `Cosplaytele`（`gallery.rs` + 新增 `gallery/rules.rs` ops `262 / 263` + `PhotoRulePlugin` / `CosplayteleParsers`）：将声明式规则 JSON + 主机 + `scraper::Selector` 校验与 Cosplaytele 引用块 HTML 解析下沉 Rust，移除 **2 处** `Jsoup.parse`（新增 5 项 Rust 单测）。
  - P6 下载重试与唤醒调度策略（`media.rs` + `media/service.rs` + `media/download_failure.rs` op `727` + `DownloadErrorClassifier` / `GalleryDownloadRetry` / `GalleryRetryWakeupWorker` / `RavenBackgroundMaintenanceWorker`）：将退避延迟、自动等待上限、周期/约束与维护计划决策下沉 Rust，仅保留薄 WorkManager 平台桥接（新增 7 项 Rust 单测）。
  - 实测：Rust 单测增至 **`439`（`--locked`） / `469 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描首次跌破 250，从 `263` 降至 **`249`**（`kotlin_preparse` **`26 -> 11`**，其中 4 处为退役 `Coserslove`、1 处为测试直调 `Linovelib.kotlinCatalog`，活跃站点仅余 **6 处**；`service_retry` **`7 -> 5`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=246 returned=5493 targetReturned=585`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.435s`）。
- 第十四批 P3/P5/P6/P9 四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P3 原生传输加固（`network/https.rs` + `PublicHttpTransport.kt` + `SiteHttpExchange.kt`）：核实 `NativeSiteExchangeTest:1027` 锁定 `ISOLATED` 与 POST 负例契约，在保持 `openV1` 帧兼容前提下补齐 `Accept-Encoding: identity`、配对 `If-Range`、重复/异常头拒绝、重定向提前关闭流与取消防重复关闭句柄（新增 3 项 Rust HTTPS 单测）。
  - P5 `rust-rules` 声明式执行引擎（`gallery.rs` + `gallery/rules.rs` op `264` + `PhotoRulePlugin.kt`）：原生实现 FEED / DETAIL CSS 选择器执行引擎（相对 URL、懒加载、原图链接、去重、分页与域名安全校验）及 `RustRuleEngine` Kotlin 桥接（新增 3 组 Rust 单测）。
  - 活跃站点剩余 `kotlin_preparse` 收口（`video/listings.rs` op 150 + `video/extra.rs` op 429 mode 8 + `HanimeSources.kt`；`books/jm_feed.rs` + `books/jm_chapter.rs` + `JmcomicRouting.kt` + `JmcomicFeed.kt`）：`HanimeSources.kt` 彻底移除 Jsoup（公开空页与账号身份/列表全走 Rust），`JmcomicRouting.kt` 移除 `fetchDocument()` 并补齐原生镜像探测、空搜索与付费提示链接提取（新增 6 项 Rust 单测）。
  - P6/P7/P9 核心回退升级（`natural.rs` + `media/range.rs` + `reading.rs` + `NaturalSortComparator` / `LanCastByteRange` / `PlaybackQueueMutations` / `ReadingPlans` / `NativeLibrarySearch`）：`natural.rs` op 5 扩展 Unicode 分词，`media/range.rs` ops 708–710 解除 ASCII 限制并移除 `LanCastByteRange.kt` 全部 3 处生产回退，`reading.rs` op 80 支持空 ID，`NativeLibrarySearch.kt` 修复截断代理对并去重隐藏站点（新增 4 项 Rust 单测）。
  - 实测：Rust 单测增至 **`455`（`--locked`） / `485 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`246`**（`kotlin_preparse` **`11 -> 10`**，活跃站点仅余 **5 处**；`kotlin_fallback` **`62 -> 60`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5538 targetReturned=605`、`allMissing=200`、`Fixtures covered=19/19`）；全 21 模块 JVM 单测、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.614s`）。
- 第十五批 P3/P4/P5/P9 四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P5 `rust-rules` 端到端闭环（`SiteBase.kt` + `SiteBootstrap.kt` + `AppModule.kt` + `PhotoRulePlugin.kt` + `WordPressPhotoEngine.kt`）：打通 `SiteBase.rustRule -> SiteBootstrap.loadRustRule -> AppModule -> SiteCatalogSyncer` 装载链路并在 `WordPressPhotoEngine` 接入 op `262 + 264` 原生规则执行，同时完整保留 P2 `loadRustRule == null` 拒包契约。
  - P3 匿名无 Cookie `ISOLATED` 正式切入 Rust HTTPS（`network/https.rs` + `PublicHttpTransport.kt` + `SiteHttpExchange.kt` + `NativeSiteExchangeTest.kt` + `docs/DATA_MEDIA_SECURITY.md`）：匿名 `ISOLATED` GET/HEAD 正式由 Rust 原生执行（首跳及重定向均不读写 `CookieJar`、不查站点会话），新增 2 项 Rust 零 Cookie 隔离单测，同步更新 `docs/DATA_MEDIA_SECURITY.md` 归属表。
  - P4 辅助 `prefs_store` 清理（`RavenDiagnostics.kt` + `PlayerSubtitleDocuments.kt` + `CopyDirectNetwork.kt` + `ExploreTastePreferences.kt`）：4 处辅助偏好全部迁出 DataStore / SharedPreferences 改走原子文件并兼容旧数据一次性导入，`prefs_store` 从 `8` 减半至 **`4`**。
  - P5/P9 `:sites:gallery` Rust 升级与回退清理（`gallery/{coswives,images,xxcosplay}.rs` + `CoswivesParsers.kt` + `RscUuidImageExtractor.kt` + `XxCosplayParser.kt` + `BuonDuaSitePlugin.kt`）：op 225/226/208/209/220/221 原生补齐空搜索、文档级图片数组、多层 JS 转义、懒加载与 srcset 排序，新增 6 项 Rust 单测，目标文件 `kotlin_fallback` 6 处全部清零。
  - 实测：Rust 单测增至 **`463`（`--locked`） / `493 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`236`**（`-10`；`kotlin_fallback` **`60 -> 54`**、`prefs_store` **`8 -> 4`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5539 targetReturned=605`、`allMissing` 首次跌破 200 至 **`199`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.381s`）。
- 第十六批 P4/P5/P9 四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P4 `:app` `prefs_store` 收口（`AlbumCountCache.kt` + `AppModule.kt` + `SiteBootstrap.kt`）：抽取共享 `atomicPreferencesDataStore(file)`（基于 `PreferencesFileSerializer` + `AtomicFiles` + `Mutex` + `MutableStateFlow`），替换 `site_catalog.preferences_pb` 与 `album-counts.preferences_pb` 的 `PreferenceDataStoreFactory.create`，`prefs_store` 从 `4` 降至 **`2`**（仅余 `SettingsDataStore` 旧数据一次性导入与 `CoreDatabaseModule` `LocalCommentLikes`）。
  - P5/P9 `:sites:comic` 升级与清理（`books/nhentai.rs` + 9 个 Kotlin 文件）：op 366 新增单条坏记录跳过（`truncate`）并保持损坏 JSON 返回 `None` 与 armed 拒退契约（新增 3 项 Rust 单测）；清理 10 处严格 fail-closed Elvis 误报，保留 `NhentaiResponses.kt:55,78` 两处真实回退。
  - P5/P9 `:sites:video` 升级与清理（`video/{api,catalog,listings}.rs` + 8 个 Kotlin 文件）：op 176 补齐 Huazi 空/null 列表，op 133 补齐 MxFuns Unicode 十进制数字，op 185 补齐 MxFuns `<base href>` 与大小写无关播放列表链接（新增 4 项 Rust 单测）；移除 `HuaziSitePlugin:111`、`MxFunsSitePlugin:213,246` Kotlin 回退并清理 4 处 fail-closed Elvis 误报，保留 3 处 2/16 MiB 容量上限回退。
  - P3 审计与 `CopyAppProtocol` / `Linovelib` / `RustContract` 收口（`books/copy_feed.rs` + `CopyAppProtocol.kt` + `LinovelibParsers.kt` + `RustContract.kt`）：op 333 对缺失/畸形配置输出空帧（新增 1 项 Rust 单测）并移除 `CopyAppProtocol.kt` Kotlin JSON 回退；清理 `LinovelibParsers.kt` 2 处与 `RustContract.kt` 5 处 fail-closed 误报；核实 `SiteConnectionWarmer.kt:153` 因 `https.rs` 按 `connect_ms` 分池（3s 探针 vs 5s 页面/API）及 `SiteHttpClientTest:270` 池预热契约暂保留在 OkHttp。
  - 实测：Rust 单测突破 500，增至 **`471`（`--locked`） / `501 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描大幅降至 **`210`**（`-26`，较基线 `418` 累计消除 50%；`kotlin_fallback` **`54 -> 30`**、`prefs_store` **`4 -> 2`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5544 targetReturned=605`、`allMissing` **`199 -> 194`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `:nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 5 组核心 `androidTest` **18/18 全通过**（`26.599s`）。
- 第十七批 P4/P5/P9 四路并发突破 200 项大关（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P4 `prefs_store` 收口至 1 项与 `:core:database` 清理（新增 `AtomicPreferencesDataStore.kt` + `CoreDatabaseModule.kt` / `AlbumCountCache.kt` / `AppModule.kt` / `SiteBootstrap.kt` / `NativeSqliteConnection.kt` / `SettingsPreferenceImport.kt` / `SwitchablePreferencesDataStoreTest.kt`）：抽出共享 `atomicPreferencesDataStore(file, publishFile)` 并将 `LocalCommentLikes` 迁出 DataStore（`prefs_store` **`2 -> 1`**，全仓仅余 `SettingsDataStore` 旧数据一次性导入）；清理 `NativeSqliteConnection.kt` 3 处 fail-closed `?: error(...)` 与 `SettingsPreferenceImport.kt` 参数 `openConnection -> connect`（消除 `:core:database` `java_network` 误报）。
  - P5/P9 `:sites:gallery` 彻底收口（`gallery/{xxcosplay,images}.rs` + `XxCosplayParser.kt` / `GalleryUrlUtils.kt` / `PhotoPageAddress.kt` / `WordPressPhotoDetailParser.kt`）：op `219/224` 原生支持空搜索/分类页识别与缺失标题/无媒体/纯视频详情校验，移除 `XxCosplayParser.kt` `Jsoup.parse`（`kotlin_preparse` `-1`）；升级 op `207`（Unicode 空白与大列表 srcset）、op `210`（分页表 Rust 分批续传）、op `218`（JNI 限额内分批提交并跨批去重），移除 `:sites:gallery` 全部 3 处 `kotlin_fallback`（新增 6 项 Rust 单测）。
  - P5/P9 `:sites:video` `Hohoj` 收口与误报清理（`video/listings/public_page.rs` + `HohojSitePlugin.kt` / `HohojParser.kt` / `JavGuruMedia.kt` / `R34vParser.kt` / `VideoAccountWriters.kt`）：升级 op `198`（缺失/重复播放器返回空帧）并补齐 4 项 HohoJ Rust 单测，彻底移除 `HohojSitePlugin.kt` `Jsoup.parse` 与 `detail.document`/`embed.document` 回退（`kotlin_preparse` `-1`）；抽取 `voeSettingsScript` / `parseNativeFeed` / `parseR34vFavouriteState` 清理 3 处严格 fail-closed 误报。
  - P9 `:core:media` 小说与 `:sites:audio` Asmr100 升级收口（`books/local.rs` + `asmr100{.rs,/catalog.rs,/works.rs}` + `NovelHtmlTextExtractor.kt` / `TxtNovelParser.kt` / `Asmr100NativeWorks.kt` / `Asmr100Sources.kt` / `Asmr100TrackParser.kt`）：升级 ops `340–343`（空 TXT、Unicode 分隔符、代理对安全截断、UTF-16 BOM）与 ops `31/33/36`（宽容字段解析、路径表压缩、空白匹配，新增 5 项 Rust 单测）；常规输入全走 Rust fail-closed，仅对真实超限（64 MiB TXT / 20 MiB EPUB / GB18030 / 超 2 MiB JSON 包）保留诚实边界。
  - 实测：Rust 单测增至 **`486`（`--locked`） / `516 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描**首次跌破 200 项至 `195`**（`-15`，较基线 `418` 累计消除 **53.3%**；`kotlin_fallback` **`30 -> 19`**、`kotlin_preparse` **`10 -> 8`** 活跃站点仅余 3 处包装器、`prefs_store` **`2 -> 1`**、`java_network` **`31 -> 30`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5543 targetReturned=605`、`allMissing` **`194 -> 192`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest`（含 `LocalCommentLikesAndroidTest`）**19/19 全通过**（`26.577s`）。
- 第十八批 P3/P5/P9 16 MiB 协议扩容与四路并发推进（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `110 / 127 / 366 / 367 / 372 / 395 / 396 / 701` 开放 `largeRequest` / `largeText`（16 MiB 上限），其余操作继续保持 2 MiB 安全边界。
  - P3 匿名外部公开 GET 切入 Rust HTTPS（新增 `ExternalPublicHttp.kt` + `PublicHttpTransport.kt` / `RavenOkHttpClientVariants.kt` + `DlsiteDetailClient` / `TagDictionarySyncer` / `UpdateReleaseDiscovery` / `UpdateApkFiles` / `UpscaleModelManager` / `UpscaleEngineInstaller` + `docs/DATA_MEDIA_SECURITY.md`）：新增 `NativeExternalRead` 与 `executeExternalPublicGet`，6 个外部客户端共 7 处公开 GET 经共享 `PublicHttpTransport` 走 Rust HTTPS 流式执行（`java_network` **`30 -> 24`**，`-6`）。
  - P5 `:sites:comic` `Jmcomic` 移除 `Jsoup.parse`（`books/{jm_feed,jm_chapter}.rs` + `JmcomicRouting.kt` / `JmcomicFeed.kt` / `JmcomicHtmlParser.kt` / `JmcomicChapterParser.kt`）：ops `372/395/396` 升级至 16 MiB `largeRequest`，原生返回完整图片候选与结构化错误状态，彻底移除 `JmcomicRouting.kt` `Jsoup.parse` 与全部 3 处生产 `page.document()` 调用（`kotlin_preparse` **`8 -> 7`**，活跃站点仅余 2 处包装器）。
  - P9 `:feature:settings` + `:sites:comic` 清零 `kotlin_fallback`（`dictionary.rs` + `books/nhentai.rs` + `EhTagParsing.kt` + `NhentaiResponses.kt`）：op `73` 改动态 UTF-8 字节分包并修复孤立代理字符，ops `366/367` 升级 16 MiB `largeText` 并保留原始行数/缺页占位与页码，移除全部 3 处 `kotlin_fallback`（两模块均清零）。
  - P9 `:core:media` + `:sites:video` 清零回退（`media.rs` + `video/{streams,catalog}.rs` + `PlaybackQueueMutations.kt` / `MissavStreams.kt` / `RouvideoCatalog.kt` / `HuaziSitePlugin.kt`）：ops `701/110/127` 升级 16 MiB 与单遍结构遍历，op `129` 改为有界分片并保持绝对集数偏移与跨源去重，移除全部 4 处 `kotlin_fallback`（`:sites:video` 清零）。
  - 实测：Rust 单测增至 **`495`（`--locked`） / `525 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`181`**（`-14`，较基线 `418` 累计消除 **56.7%**；`java_network` **`30 -> 24`**、`kotlin_fallback` **`19 -> 12`** 较 160 消除 **92.5%**、`kotlin_preparse` **`8 -> 7`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5553 targetReturned=605`、`allMissing` **`192 -> 182`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest` **19/19 全通过**（`26.209s`）。
- 第十九批 P3/P5/P9 四路并发（`kotlin_fallback` 进个位数、Rust `--locked` 破 500，仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `80 / 82 / 83` 开放 `largeRequest`（16 MiB 上限）。
  - P3 封面/图集原图/签名更新通道切入共享原生传输（`ExternalPublicHttp.kt` + `PublicHttpTransport.kt` + `RavenMediaBitmapLoader.kt` / `GalleryImageFetcher.kt` / `SignedChannel.kt` + `SiteHttpClientTest.kt` + `docs/DATA_MEDIA_SECURITY.md`）：扩展 `NativeExternalRead` 支持 `followRedirects` 与单次调用超时，移除 3 处业务模块直接 `.newCall`（`java_network` **`24 -> 21`**），并在既有受控测试中补齐重定向实证。
  - P9 `:core:database` `ReadingPlans.kt` 清零回退（`reading.rs` + `ReadingPlans.kt`）：ops `80 / 82 / 83` 全面切至 16 MiB `largeRequest` 并新增 2 项大包/同时间戳 Rust 单测，移除全部 3 处回退，全仓 `kotlin_fallback` **首次进入个位数（`12 -> 9`，较 160 消除 94.4%）**。
  - P5 `:sites:video` 消除 `Cospie` / `LeakGallery` / `Rouvideo` 全部 13 处 `.document` 调用（`video/listings/albums.rs` + `video/extra.rs` + 6 个 Kotlin 文件）：升级 ops `190/191/192/193` 与 op `429` mode 9，原生覆盖年龄确认、空列表、详情与异常元数据，`:sites:video` 仅余 3 个文件触及 `.document`。
  - P5 `:sites:gallery` 消除 `Coswives` / `FourKup` / `PixiBB` / `PagedAlbumSite` / `DirectGalleryHttp` 全部 7 处 `.document()` 调用（`gallery/{coswives,article,paged,wordpress}.rs` + 6 个 Kotlin 文件）：升级 ops `209/223/234/235/260` 并删除无调用方的 `fetchGalleryDocument`，`:sites:gallery` 仅余 WordPress 引擎侧 4 组文件触及 `.document()`。
  - 实测：Rust 单测再创新高，**`--locked` 首次破 500 达 `508/508`**、**`--all-features` `538 + 6`**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`175`**（`-6`，非 Room 项仅余 **44** 条；`java_network` **`24 -> 21`**、`kotlin_fallback` **`12 -> 9`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5568 targetReturned=606`、`allMissing` **`182 -> 181`**、`Fixtures covered=19/19`）；全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest` **19/19 全通过**（`18.276s`）。
- 第二十批 P5/P9 四路并发实现**活跃 39 站 0 `Jsoup.parse`** 与 **5 组站点模块 0 `kotlin_fallback`**（仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `31 / 33 / 36` 开放 `largeRequest`（16 MiB 上限）。
  - P5 `:sites:video` 清零 `Jsoup.parse`（`video/{listings,extra}.rs` + `video/listings/public_page.rs` + `JavMenu` / `MxFuns` / `VideoArchiveSites` / `VideoHtmlDocument.kt` + 新增测试辅助 `VideoHtmlPageTestSupport.kt`）：补齐 JavMenu/MX/JavGuru/Xasiat 空搜索、验证拦截、详情及播放源解析（新增 7 项 Rust 单测），删除生产 `VideoHtmlPage.document` 与 `fetchVideoDocument`，`:sites:video` 达成 **0 `kotlin_preparse`**。
  - P5 `:sites:gallery` 清零全部活跃站 `Jsoup.parse`（`gallery/{paged,article,listing,wordpress,directory}.rs` + `AlbumDocument` / `CosplayteleVideoApi` / `FoamGirlSitePlugin` / `WordPressPhotoEngine{Api,Detail,Feed,Page}.kt` + 新增测试辅助 `GalleryHttpPageTestSupport.kt`）：补齐 AlbumDocument、Cosplaytele、FoamGirl、GalleryEpic（含无 `<script>` 原始 HTML UUID 扫描）与分页空帧（新增 9 项 Rust 单测），删除生产 `GalleryHttpPage.document()` 与 `fetchDocument()`，**全仓 39 个活跃站点达成 0 `Jsoup.parse`**（`kotlin_preparse` 仅余退役 `Coserslove` 4 处与测试直调 `Linovelib.kotlinCatalog` 1 处）。
  - P9 `:sites:audio` `Asmr100` 清零 `kotlin_fallback`（`asmr100{.rs,/catalog.rs,/works.rs}` + `Asmr100{NativeWorks,Sources,TrackParser}.kt`）：ops `31 / 33 / 36` 升 16 MiB `largeRequest` 并新增 3 项超 2 MiB Rust 回归测试，移除全部回退，**5 组站点模块 `kotlin_fallback` 全部清零**（全仓仅余 6 处容量/编码守卫，较 160 累计消除 **96.3%**）。
  - 实测：Rust 单测增至 **`527`（`--locked`） / `557 + 6`（`--all-features`）**，`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`170`**（`-5`，非 Room 仅余 **39** 条；`kotlin_preparse` **`7 -> 5`**、`kotlin_fallback` **`9 -> 6`**）；`check-site-coverage.ps1 -Fixtures -Strict` 通过（`Site operations=247 returned=5612 targetReturned=606`、`allMissing` **`181 -> 174`**、`Fixtures covered=19/19`）；同步 `README.md` / `docs/ONBOARDING.md` JVM 测试文件数（`687 -> 689`），全 21 模块 JVM 单测（3,679 项）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用、红线与 `audit-stats.ps1 -Verify` 全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest` **19/19 全通过**（`26.5s`）。
- 第二十一批 P3/P5/P6/P9 边界收口、受控 TLS 与真机 `rust-rules` 实测（4 路并行 Codex 协作，仅本地 `main`，未推送）
  - P3 `:core:media` `java_network` 清零与 `ExternalPublicHttp` 受控 TLS 验证（`ExternalPublicHttp.kt` + `MediaTransportDataSourceFactory.kt` + `NativeSiteExchangeTest.kt`）：在 `:core:network` 集中提供 `openCall` / `taggedMediaCallFactory`，消除 `:core:media` 唯一直接 `.newCall`（`java_network` **`21 -> 20`**，`:core:media` 达成 **0 `java_network`**）；在受控 HTTPS 回归中实证 `executeExternalPublicGet` 返回 `NativePublicBody`、累加原生 op `811`、处理 `If-None-Match` 304 / `followRedirects=false` 302 及跨域跳转不泄漏 `Cookie`/`Authorization`。
  - P5/P6/P9 遗留非生产与误报边界清零（`LinovelibParsers.kt` / `LinovelibParsersTest.kt` / `tools/plugin-bench/kotlin/ParserBench.kt` + `DownloadErrorClassifier.kt` / `DownloadClassificationBenchmarkTest.kt`）：将仅用于测试对比的 `LinovelibParsers.kotlinCatalog` 与 Jsoup 导入移出生产源码（`kotlin_preparse` **`5 -> 4`**，全仓仅余退役 `CosersloveSitePlugin` 4 处）；同步基准脚本；将已完全下沉 Rust op `727` 的 `backoffMs` 更名为 `exponentialWaitMs`（`service_retry` **`5 -> 4`**，全仓仅余 4 处 Android WorkManager 平台桥）。
  - P5 `rust-rules` Schema v3 双签校验与平板 arm64 真机契约验证（`SiteCatalogSyncerTest.kt` + `RustDeviceContractTest.kt`）：补齐真实 schema v3 签名清单经 op `262` 校验及非法跨主机规则拒收回归；在真机 `RustDeviceContractTest` 增补 `verifyRustRuleEngineOnDevice()`，于 arm64 硬件现场验证契约版本 2、op `262` 规则校验、op `264` FEED/DETAIL 解析与非法 CSS 选择器拒收。
  - 文档交接表刷新与验收台账（`HANDOFF.md` + `docs/superpowers/HANDOFF.md` + 新增 `docs/superpowers/acceptance/P9/20261224/batches-10-to-20-summary.md`）：同步顶层 P3–P9 状态表并归档第 10–20 批指标曲线与 P10 剩余缺口。
  - 实测：Rust `cargo fmt --check` / `cargo test --locked`（**`527/527`**）通过；边界扫描降至 **`167`**（`-3`，较基线 `418` 累计消除 **60.0%**，非 Room 仅余 **36** 条：`java_network=20`、`kotlin_fallback=6`、`kotlin_preparse=4`、`service_retry=4`、`prefs_store=1`、`native_load_fallback=1`）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=247 returned=5612 targetReturned=606`、`allMissing=174`、`Fixtures covered=19/19`）、红线与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`，平板 `25079RPDCC` 6 组核心 `androidTest`（含新增真机 `verifyRustRuleEngineOnDevice()`）**`OK (19 tests)`**（`26.52s`）。
- 第二十二批 P3/P5/P9 四路并发实现**全仓 0 `kotlin_preparse`**、**外部 HTTPS 写入/认证接入 Rust** 与 **`:core:database`/`:core:media` `kotlin_fallback` 双清零**（仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 ops `342 / 343 / 512` 开放 16 MiB `largeText` / `largeRequest`。
  - P3 外部 HTTPS 写与认证 API 接入 Rust（`network/https.rs` + `PublicHttpTransport.kt` + `ExternalPublicHttp.kt` + `NativeSiteExchangeTest.kt` + `NovelApiTtsSynthesizer.kt` + `FeedbackClient.kt` + `WebDavSyncHttp.kt` + `docs/DATA_MEDIA_SECURITY.md`）：保留 `openV1` 兼容并新增 `openExchangeV1`（支持 HTTPS `GET`/`HEAD`/`POST`/`PUT`/`PROPFIND`/`DELETE`、32 MiB 请求体、`Authorization`/`Content-Type`/`Depth`/`If-Match`、写请求禁重试、无 CookieJar）；3 个特性模块全部移除直接 `.newCall`（`:feature:reader` 0 `java_network`、`:feature:settings` 0 非 WebView `java_network`，全仓 `java_network` **`20 -> 17`**），受控 TLS 回归实证 POST/PROPFIND/PUT 走 `NativePublicBody` 并累加 op `811`（新增 Rust 单测）。
  - P5 冻结站 `CosersloveSitePlugin` 4 处 `Jsoup.parse` 下沉 Rust（`gallery.rs` + 新增 `gallery/coserslove.rs` ops `265–267` + `CosersloveSitePlugin.kt` + `CosersloveParsers.kt`）：卡片列表、图集元数据与视频反链全量下沉 Rust fail-closed（新增 7 项 Rust 单测），**全仓 21 模块达成 0 `kotlin_preparse`**（`65 -> 0`，100% 消除）。
  - P9 `:core:database` 清零 `kotlin_fallback`（`dictionary.rs` + `database/search_pages.rs` + `TagDictionaryRepository.kt` + `NativeLibrarySearch.kt` + `TagDictionaryBatchTest.kt`）：op `70` 加固简繁无冒号/命名空间裁剪并改动态 UTF-8 字节分批与孤立代理安全转义；op `512` 切 16 MiB `largeRequest` 与 fail-closed，移除 2 处回退。
  - P9 `:core:media` 清零 `kotlin_fallback`（`books/local.rs` + `TxtNovelParser.kt` + `NovelHtmlTextExtractor.kt` + `NovelTextDecoding.kt` + `NovelImportParsersTest.kt`）：ops `342/343` 升级 16 MiB `largeText`，新增 `isNativeDecodableBytes` 精准路由 UTF-8/UTF-16（ops `340/341` fail-closed）与 GB18030（16 MiB 内全走 Rust ops `342/343`），移除 2 处回退，全仓 `kotlin_fallback` **`6 -> 2`**（较 160 消除 **98.8%**）。
  - 实测：Rust 单测增至 **`541`（`--locked`） / `571 + 6`（`--all-features`）**（`+14`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`156`**（`-11`，较基线 `418` 累计消除 **62.7%**，非 Room 仅余 **25** 条：`java_network=17`、`service_retry=4`、`kotlin_fallback=2`、`prefs_store=1`、`native_load_fallback=1`，`kotlin_preparse=0`）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=249 returned=5633 targetReturned=606`、`allMissing=174`、`Fixtures covered=19/19`）、红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（含交叉编译 `aarch64-linux-android`）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（本批验收时平板 `25079RPDCC` 无线 ADB 离线，`androidTest` 诚实标注未复跑）。
- 第二十三批 P3/P4/P6/P9 四路并发达成**全仓 `0 kotlin_fallback` + `0 kotlin_preparse` 双零**与**总边界违规断崖跌至 `37`（消除 91.1%）**（仅本地 `main`，未推送）
  - 16 MiB 大包白名单扩展（`rust/raven-parsers/src/lib.rs` + `RustParsers.kt`）：为 op `5`（自然排序）开放 16 MiB `largeRequest`。
  - P9 全仓最后 2 条 `kotlin_fallback` 清零（`natural.rs` + `NaturalSortComparator.kt` + `CommonUtilitiesTest.kt`）：新增无损 UTF-16 分词帧（`TOKENIZED_UTF16`，支持孤立代理项、Emoji、全角数字与超长键），前置包长判定后 fail-closed 调 Rust，**全仓 `kotlin_fallback` 从 `160` 清零至 `0`**。
  - P3 站点匿名无 Cookie `POST` 与无 Cookie `ISOLATED` `Authorization` 接入 Rust `openExchangeV1`（`SiteHttpExchange.kt` + `PublicHttpTransport.kt` + `NativeSiteExchangeTest.kt` + `docs/DATA_MEDIA_SECURITY.md`）：直接复用 `SiteHttpRequest.body` 避免触碰 `SingleUseRequestBody`，集中使用 `openCall` 消除 `SiteHttpExchange.kt` `java_network`（全仓 **`17 -> 16`**），受控 TLS 验证 POST 上传、重定向剥离 `Authorization` 与零 Cookie 隔离。
  - P4/P9 移除生产源集遗留 Kotlin Room DDL 回退（`LibrarySearchIndex.kt` + `RavenDatabaseSeed.kt` + `NativeSchemaMigration.kt` + `RavenDatabase.kt` + 删除 9 个历史迁移回退文件 + `NativeSchemaMigrationTest.kt`）：`MIGRATION_1_2`..`MIGRATION_19_20` 保留为 fail-closed Rust op `507` 别名，历史 Kotlin DDL 整体迁入 `NativeSchemaMigrationTest.kt` 保持字节级对照（JVM 测试文件数与 `@Test` 数零变化），**`room_write` 从 `131` 断崖降至 `15`（`-116`）**。
  - P6 下载完整性与恢复确定性矩阵加固（`media/{file_download,gallery_download,video_download}.rs` + `FileDownloadRecoveryContractTest.kt` + `docs/superpowers/acceptance/P6/20261224/p6-p7-contracts.md`）：修复 `gallery_download.rs` 32 位长度溢出、零字节审核与整本缺页误完成 3 处缺陷，扩展非法路径零写入与截断文件恢复契约，补齐确定性验收矩阵并诚实标注待真机项。
  - 实测：Rust 单测增至 **`551`（`--locked`） / `581 + 6`（`--all-features`）**（`+10`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描降至 **`37`**（`-119`，较基线 `418` 累计消除 **91.1%**：`java_network=16`、`room_write=15`、`service_retry=4`、`prefs_store=1`、`native_load_fallback=1`，**`kotlin_fallback=0`、`kotlin_preparse=0`**）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=249 returned=5633 targetReturned=606`、`allMissing=174`、`Fixtures covered=19/19`）、红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:core:database:compileDebugAndroidTestKotlin`、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（交叉编译 `aarch64-linux-android`）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十四批 P5/P7/P8/P9 四路并发深水区收口（Rust `--all-features` 突破 **600 项测试**、`allMissing` 直降 20 项至 `154`，仅本地 `main`，未推送）
  - P9 缺库 / 错 ABI / 坏协议 fail-closed 加固（`RustParsers.kt` + `RustCoreStartupVerifier.kt` + `RustCoreStartupVerifierTest.kt` + `RustContractNativeTest.kt` + 新增 `docs/superpowers/acceptance/P9/20261224/fail-closed-and-build-matrix.md`）：新增 `RustParsers.loadOrThrow()` 并接入启动校验保留原始 `UnsatisfiedLinkError` 根因；收紧 V2 帧长校验并验证坏协议版本、截断帧与零 legacy 计数；建立 P9 构建矩阵与 fail-closed 台账。
  - P8 备份与账号凭据恢复契约加固（`database/backup.rs` + `BackupCodecTest.kt` + `SessionVaultMigrationTest.kt` + `BackupRestoreViewModelTest.kt` + 新增 `docs/superpowers/acceptance/P8/20261224/backup-and-session-contracts.md`）：锁定旧 v1→v2 备份兼容、错误口令、篡改/截断密文、重复恢复幂等、中断恢复不破坏本地数据及 `SessionVault` 损坏记录与跨站 AAD 隔离。
  - P5 热点 `missing` 收口（`books/{baozi,guazi,wnacg}.rs` + `BaozimhParser.kt` + `GuaziParser.kt` + `WnacgReader.kt`）：ops `359 / 363 / 370` 改用显式空页与结构化错误码帧，移除 Kotlin 滑片解析回退，三项操作 `Missing` 全部清零（`12 -> 0`、`4 -> 0`、`4 -> 0`），`allMissing` **`174 -> 154`**（`-20`），`targetReturned` **`606 -> 626`**。
  - P7 播放与会话生命周期矩阵加固（`media/{audio_playback,lifecycle,stall,stream}.rs` + `PlaybackSessionContractTest.kt` + `docs/superpowers/acceptance/P6/20261224/p6-p7-contracts.md`）：补齐音频焦点、耳机拔出、轮询去重、单会话替换、监听释放、卡顿降级上限与源切换耗尽单测；追加含 32 处精确测试引用的 P7 确定性验收矩阵并诚实标注待平板项。
  - 实测：Rust 单测增至 **`564`（`--locked`） / `594 + 6 = 600`（`--all-features`）**（`+13`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；边界扫描稳守 **`37`**（`0 kotlin_fallback`、`0 kotlin_preparse`）；`check-site-coverage.ps1 -Fixtures -Strict`（`Site operations=249 returned=5653 targetReturned=626`、`allMissing=154`、`Fixtures covered=19/19`）、红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十五批 P5/P8 四路并发大幅压缩 `allMissing`（**`154 -> 61`，单批 `-93`**）与更新/后台/微件契约落盘（仅本地 `main`，未推送）
  - P5 `:sites:comic` 热点 `missing` 收口（`books/{chapters,copy_hot,wnacg}.rs` + `HipmhChapterApi.kt` + `CopyHotParsers.kt` + `WnacgParsers.kt`）：ops `306`（21）、`398 / 328`（14）、`321`（8）改用显式状态/拒绝帧，保持 `TruncatedCatalog` 与 `ParseError` 契约且零回退。
  - P5 `:sites:gallery` 热点 `missing` 收口（`gallery/{links,wordpress}.rs` + `WordPressPhotoRoutes.kt` + `FoamGirlConfig.kt` + `WordPressArticle.kt`）：ops `238`（10）、`239`（6）、`236`（9）、`261`（1）改用显式零帧/未匹配帧，ops `223/231` 契约不变。
  - P5 `:sites:novel` + `:sites:video` 热点 `missing` 收口（`books/copy_novel.rs` + `CopynovelParsers.kt` + `video/{listings,api,listings/albums}.rs` + `HanimeSources.kt` + `HuaziSitePlugin.kt` + `LeakGalleryParser.kt`）：ops `361`（16）、`150`（4）、`176`（3）、`192`（2）改用显式空页/错误帧（`192` `CleanTests 9 -> 11`）。
  - P8 更新器/启动检查/后台维护/微件契约加固（`RavenUpdaterTest.kt` + `StartupUpdateCheckTest.kt` + `RavenBackgroundMaintenanceWorkerTest.kt` + `FeatureWidgetContractTest.kt` + 新增 `docs/superpowers/acceptance/P8/20261224/updater-background-widget-contracts.md`）：锁定降级版本、包名/签名指纹不符、离线失败与进程重建幂等（保持纯 JVM 与 `@Test` 计数 `13/8/5/6` 不变，核对全部 13 处台账引用）。
  - 实测：Rust 单测增至 **`569`（`--locked`） / `599 + 6 = 605`（`--all-features`）**（`+5`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；`check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=249 returned=5746 targetReturned=628`，**`allMissing` 从 `154` 骤降至 `61`（`-93`）**，`Fixtures covered=19/19`；边界扫描稳守 **`37`**（`0 kotlin_fallback`、`0 kotlin_preparse`）；红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK 确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十六批 P5 四路并发将五组站点夹具 `allMissing` 从 **`61` 压降至 `6`（单批 `-55`）**，全部 **19/19 追踪 op 达成 `0 Missing / 0 Rejected`**（仅本地 `main`，未推送）
  - P5 `:sites:audio` 全清零（`asmr100.rs` + `asmr100/{catalog,track_tree,works,works/detail}.rs` + `Asmr100{DirectoryParsers,Lookup,NativeTracks,NativeWorks}.kt`）：ops `2/3, 30, 33, 39, 44, 46` 全部改用显式状态/无效帧，`:sites:audio` 10 处 `missing` 清零（`0 missing / 0 rejected`），追踪 `op=33` `CleanTests 15 -> 18`。
  - P5 `:sites:comic` 14 项 op 收口（`books/{nhentai,hitomi_info,copy_hot,eh,jm_feed,catalog,hipmh_work,wnacg}.rs` + 对应 10 个 Kotlin 解码器）：ops `394, 352, 329, 368, 377, 324, 330, 351, 354, 372, 373, 384, 385, 391` 全部改用显式拒绝/空状态帧（`-22` `missing`，追踪 `op=372` `CleanTests 15 -> 16`），仅余 Hitomi 二进制索引 `op=1`（3）与 `op=319`（1）。
  - P5 `:sites:gallery` + `:sites:novel` 收口（`gallery/{images,wordpress,coswives}.rs` + `linovelib.rs` + `books/copy_novel.rs` + 对应 6 个 Kotlin 解码器）：`:sites:gallery` ops `211, 222, 225, 226, 236` 与 `:sites:novel` ops `317, 322, 323` 全部改用显式空/错误帧（`:sites:novel` 达成 `0 missing / 0 rejected`，追踪 `op=222` `CleanTests 32 -> 33`）；`op=262` 因被 `RustDeviceContractTest` 与 `SiteCatalogSyncerTest` 直接调用而保持原线格式。
  - P5 `:sites:video` 收口（`video/{api,listings,listings/directory,listings/player,listings/public_page}.rs` + `NativeVideoResult.kt` + 8 个 Kotlin 解码器）：ops `134, 138, 142, 148, 171, 174, 175, 177, 194, 423` 全部改用显式状态/空帧（`-13` `missing`，追踪 `op=171` `CleanTests 5 -> 6`、`op=175` 保留 2 处预期 `rejected`）；仅历史单测直调的 `op=186` 保持原线格式（不以未消费字节制造假 `rejected`）。
  - 实测：Rust 单测增至 **`582`（`--locked`） / `612 + 6 = 618`（`--all-features`）**（`+13`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；`check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=249 returned=5801 targetReturned=635`，**`allMissing` 从 `61` 降至 `6`（`-55`）**，`allRejected=29` 零新增，`Fixtures covered=19/19` 且全部 `0 Missing / 0 Rejected`；边界扫描稳守 **`37`**（`0 kotlin_fallback`、`0 kotlin_preparse`）；红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（含 ARM64 交叉编译）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十七批 P3/P4/P5/P7/P9 四路并发将**全仓边界违规首次压破 30（`37 -> 29`，消除 `93.1%`）**、站点 `allMissing` 压至 **`2`**、`:core:database` 940 处 `missing` 清零（仅本地 `main`，未推送）
  - P4 `room_write` 压降与 DB 查询清 miss（`LibrarySearchIndex.kt` + `NativeQueries.kt` + `rust/raven-parsers/src/database/queries.rs`）：移除 4 个死迁移方法 `migrateFrom8..11`（`room_write` **`15 -> 11`**，`RoomTransactionRunner` 与 `dropTriggers`/`rebuildIndex` 因 `RustDeviceContractTest` 显式覆盖而保留）；ops `500/504` 对不支持 `(op, count)` 返回显式空帧并经 `NativeSql` 解包，`:core:database` `op=500`（`missing 912 -> 0`）与 `op=504`（`missing 28 -> 0`）共 **940 处 `missing` 全部清零**（`0 rejected`）。
  - P3 `:core:network` `java_network` 压降（`SiteConnectionWarmer.kt` + `SiteTagBridgingCallFactory.kt` + `NativeSiteExchangeTest.kt`）：匿名 `HEAD` 预连改经 `executeExternalPublicGet` 走 `PublicHttpTransport`（真正预热 Rust 连接池），`SiteTagBridgingCallFactory` 复用 `taggedMediaCallFactory`，**`java_network` 从 `16` 降至 `12`（`-4`）**，并在现有 `@Test` 中补齐 HEAD 原生预连/禁跳转/取消/无 Cookie 断言（`@Test` 计数不变）。
  - P5 Hitomi 二进制索引清 miss（`rust/raven-parsers/src/hitomi.rs` + `HitomiSearch.kt` + `HitomiProtocol.kt`）：`op=1`（3 次）与 `op=319`（1 次）改用显式错误状态帧，`:sites:comic` 达成 `0 missing`，全站 `allMissing` 从 **`6` 压降至 `2`**（`allRejected=29` 零新增）。
  - P7 `:core:media` `op=140` 清 miss 与 P9 残余边界台账（`rust/raven-parsers/src/video/subtitles.rs` + `AudioSubtitleTimeline.kt` + 新增 `docs/superpowers/acceptance/P9/20261224/residual-boundary-audit.md`）：`op=140` 改用显式状态帧移除生产 Kotlin 回退（`missing 3 -> 0`、`0 rejected`）；落盘全部残余边界逐项台账与平板上线补测清单。
  - 实测：Rust 单测增至 **`587`（`--locked`） / `617 + 6 = 623`（`--all-features`）**（`+5`），`cargo fmt --check` 与 `cargo clippy --locked --all-targets --all-features -- -D warnings` 全零警告；`check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=249 returned=5805 targetReturned=635`，**`allMissing=2`**、`allRejected=29`、`Fixtures covered=19/19`；边界扫描降至 **`29`**（`java_network=12`、`room_write=11`、`service_retry=4`、`prefs_store=1`、`native_load_fallback=1`，`kotlin_fallback=0`、`kotlin_preparse=0`）；红线（零警告）与 `audit-stats.ps1 -Verify` 全通过；全 21 模块 JVM 单测（3,679 项 / 689 文件）、`:detekt`、15 模块 `nativeRegression`、`--configuration-cache` 复用全通过；零参数 `arm64-v8a` Debug APK（含 ARM64 交叉编译）确认仅含 `lib/arm64-v8a/libraven_parsers.so`（平板 `25079RPDCC` 当前离线，`androidTest` 诚实标注未复跑）。
- 第二十八至三十批 OMP 并行收口与 `RavenAudit34` 本地模拟器全套回归（边界违规压至 **`18` 条 / 消除 `95.7%`**，三类清零；模拟器 10 组 **59/59 全通过** + P9 缺库实机 fail-closed 实证，仅本地 `main`，未推送）
  - **Batch 28**：`SignedOriginCalls` 收敛至 `ExternalPublicHttp.dispatchCallFactory`（`-3 java_network`）并同步 `docs/DATA_MEDIA_SECURITY.md`；严格核验并登记 2 条 WorkManager（op `727`）与 3 个交互式 WebView 平台桥（`rust-boundary-allowlist.json` + `platform-bridges.md`），**全仓边界违规从 `29` 降至 `18`**（`service_retry=0`、`kotlin_fallback=0`、`kotlin_preparse=0`，`java_network=5`、`room_write=11`、`prefs_store=1`、`native_load_fallback=1`，已登记平台桥 `25` 条）；新增 `docs/superpowers/acceptance/P8/20261224/plan-checklist-audit.md` 逐项核对 11 个计划点名测试与 55 个 P0–P9 复选框。
  - **Batch 29**：`SwitchablePreferencesDataStore` / `SettingsPreferenceImport` / `CoreDatabaseModule` 改为严格懒加载旧 DataStore（全新安装或已迁移后零实例化）；新增计划点名 P1 设备测试 `app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt`（5 项，`androidTest` 计数同步更新为 **204 处 / 74 文件**）；`NativeSiteExchangeTest` 补齐中途断流/重置连接确定性故障注入，`NativeDownloadFailureTest` 补齐 `GalleryRetryWakeupWorker` op `727` `WAKEUP/RESUMED` JVM 断言；`2026-12-21-raven-rust-capabilities.csv` 881 行 `base` 实测列按 `:nativeRegression` 诚实回填（保留 4 行真机与 845 行 `update`），`P1/20261221/contract.md` 补齐遥测口径说明。
  - **Batch 30（模拟器实测与 P9 库级构建修复）**：修复 `core/database/build.gradle.kts` 与 `core/media/build.gradle.kts` 使零参数库级 `androidTest` APK 默认打包 `arm64-v8a/libraven_parsers.so`，为 `RavenDatabaseMigrationTest` / `PersonalDataRetentionRoomTest` / `NativeMediaCommandsAndroidTest` 补齐 `@Before RustParsers.loadOrThrow()`，并修正 `NativeBoundaryAndroidTest` 重放写 `Outcome.Empty` 断言。在本地模拟器 `RavenAudit34`（API 34 `arm64-v8a`）上零参数实测 10 组核心 `androidTest` **59/59 全通过**，并以 `--abi x86_64` 实证缺库 fail-closed 立即抛出 `RustCoreStartupException`（详见 `docs/superpowers/acceptance/P9/20261224/emulator-full-regression.md`；物理平板 `25079RPDCC` 仍离线，诚实标为待真机补测）。
  - **Batch 31（物理平板 `25079RPDCC` 最终实测与 Section B/C/D 收口，仅本地 `main`，未推送）**：无线 TLS ADB 恢复连接 `25079RPDCC`（API 37 `arm64-v8a`，`PROXY=null`）。12 组零参数核心 `androidTest` **63/63 全通过**（含带屏 `CompletedDownloadPlaybackAndroidTest` `5.932s` 与 `NativeSourceAndroidTest` 3/3 `17.942s`）；修复 `tools/site-canary/build.gradle.kts` 挂载 `:buildRustHost`、`tools/plugin-bench/kotlin/ParserBench.kt` 适配 `source.location` 与 `select().firstOrNull()`，并修复 `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` 与 `SiteConnectionWarmer` 启动 op `811` 预连的竞态。Section C 公网 `publicPage`、受控 `controlledServer`、拷贝双站 `controlled` + `fixture`（零 miss）与 `SiteCatalogUpdateAndroidTest` 全通过（`SiteIsolationTest`/`WorkPluginIsolationTest` 因缺外部 `samplefeed.dex` 跳过）；Section D `tools/plugin-bench/run.ps1 -Runs 3`（每项每种实现 180 样本）14/14 项 P50 全部加速（`1.31x–25.96x`，零回归）。随后恢复零参数 `arm64-v8a` Debug APK 装回平板（详见 `docs/superpowers/acceptance/P9/20261225/tablet-final-evidence.md`）。

---

## 4. 第一个小时怎么过

```powershell
# 1. 看未推送的成果，别 reset
git log --oneline origin/main..HEAD

# 2. 确认基线是绿的
.\gradlew.bat testDebugUnitTest detekt --no-daemon
pwsh -NoProfile -File scripts/check-redlines.ps1
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features
cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings

# 3. 看设备是否在线
adb devices
```

当前基线数字（用来对照你跑出来的结果）：Rust `--locked` **587** 项单测、`--all-features` **617** 项单测 + 6 项集成通过；JVM `@Test` **3,679** 处（689 个文件）、`androidTest` `@Test` **204** 处（74 个文件）；21 个模块、35 张 Room 表、39 个活跃站点、22 个领域仓储、版本 1.1.15 / versionCode 56。

原生回归（需要先构建宿主原生库）：

```powershell
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :core:network:nativeRegression --no-daemon
```

---

## 5. 仓库现状与三条纪律

| 项目 | 值 |
|---|---|
| 分支 | `main` |
| 领先 `origin/main` | 190+ 个提交，**全部未推送**（以 `git log --oneline origin/main..HEAD | Measure-Object -Line` 现场核对） |
| 版本 | 1.1.15 / versionCode 56（`release.properties` 是唯一源） |
| 正式签名 | 未触碰；证书指纹仍为 `1F9407…52F3A` |
| 目标设备 | 平板 `adb-XCZPV8IVCYEUJJ8D-r5yLYE._adb-tls-connect._tcp`（型号 25079RPDCC，arm64-v8a / API 37）已在线，**2026-12-23 已完成全套设备用例复跑**，见 `docs/superpowers/acceptance/P4/20261223/tablet-evidence.md` |

**纪律（来自 `AGENTS.md`，必须遵守）：**

1. **默认只做本地 commit。** 不 push、不打 tag、不创建或修改 GitHub Release、不对外分发安装包。不要 `git reset --hard` 到 `origin/main`——那会丢掉这 50+ 个提交的全部成果。
2. **真机只在 `com.raven.app.debug` 上调试。** 不触碰正式包 `com.raven.app`、发布证书、签名材料与用户数据；不清数据、不卸载用户应用。
3. **不因某站超时、授权不足或旧路径难迁而删功能、放宽断言或缩小测试分母。** 设备相关的结论在设备可用前一律写「未测」，不要按推测填。

其它高频红线：视频自动播放绝不自动全屏；禁止跨模块 `when (siteId)`、全局可变 `SiteRegistry.current`、`Thread.sleep`、每请求新建 `OkHttpClient`、吞异常、硬编码 `Color(0x...)`、套娃 `AlertDialog`；正则里的字面量 `}` 与 `]` 必须转义为 `\}` / `\]`（桌面 JVM 不报错，ART 会崩）。

---

## 6. 最近这批改动（增量流式交付）的语义变化

这批改动把「原生一次性读完整份正文再返回」换成「后台线程读 + 消费方按需拉取」：

| 环节 | 归属 |
|---|---|
| `openV1(packet)` | 调用线程：校验请求包、加载平台信任根、登记句柄即返回；返回 0 表示发包前不可用，宿主回退 OkHttp |
| 后台读取 | Rust 运行时线程：响应流在 `raven-https` 线程读取，正文切成 ≤64KB 投递块，经深度 4 的有界队列下发 |
| `nextV1(handle, waitMs)` | 消费线程：拉取 pending / head / chunk / done / failed；宿主每 50ms 轮询取消标记 |
| `closeV1(handle)` | 任一线程：释放句柄并中止后台任务 |

**接手后必须知道的三点：**

1. `readV1` 已删除，改为 `openV1` / `nextV1` / `closeV1`；Rust 请求包**末尾新增一个整数字段**（本跳剩余调用超时）。改包格式必须 Kotlin 与 Rust 两端同步，否则解析会被判为不可用并静默回退 OkHttp。
2. 流式正文的 `ResponseBody.contentLength()` 返回 `-1`，长度上限由 Rust 在读取过程中执行，Kotlin 侧按同一上限兜底。
3. 响应头里的 `Set-Cookie` 现在随响应头到达即入库（与 OkHttp `BridgeInterceptor` 一致）；此前正文截断会连带丢弃该 Cookie。

另外两点避免误传：**页面读取的消费方仍把正文收成 `ByteArray`**（`SiteHttpResponse.body` 契约未变）；**本轮没有测量峰值内存，不要引用内存收益结论**。

证据：`docs/superpowers/acceptance/P3/20261221/incremental-delivery.md`（设计与判定）、`incremental-delivery-before.txt`（迁移前失败依据）、`controlled-server-scenarios.md`（场景矩阵）。

---

## 7. 关键文件地图

| 想了解 | 打开 |
|---|---|
| 工程红线、发布纪律 | `AGENTS.md` |
| 架构与模块边界 | `docs/ARCHITECTURE.md` |
| 新人上手、工具链、日常命令 | `docs/ONBOARDING.md` |
| 迁移方案与验收标准 | `docs/superpowers/plans/2026-12-21-raven-rust-core.md` |
| 迁移进度、逐批次交接、未完成清单 | `docs/superpowers/HANDOFF.md` |
| 各批次证据 | `docs/superpowers/acceptance/{P0,P1,P2,P3}/` |
| 传输归属现状（哪些归 Rust） | `docs/DATA_MEDIA_SECURITY.md` 的「原生传输归属现状（P3）」 |
| 原生传输实现 | `rust/raven-parsers/src/network/https.rs` |
| 传输宿主桥接 | `core/network/src/main/kotlin/com/raven/app/core/network/PublicHttpTransport.kt` |
| 受控服务端夹具与用例 | `core/network/src/test/kotlin/com/raven/app/core/network/{ControlledExchange,NativeSiteExchangeTest}.kt` |
| 站点插件与站点清单 | `docs/SITE_PLUGIN_GUIDE.md`、`core/model/.../SiteManifest.kt` |

---

## 8. 每批的工作方式（沿用现有惯例）

1. **先写能暴露旧行为的测试**，保留失败依据（原始输出要留档）。
2. 再实现，再复测。
3. 提交**本地** commit，附可复现证据。
4. 每批写明**仍在 Kotlin 执行的逻辑**是什么。
5. 提交前跑四道门禁：`testDebugUnitTest` + `detekt`、`check-redlines.ps1`、`audit-stats.ps1 -Verify`、Rust 的 fmt/test/clippy。
6. 增删 `@Test` 后必须同步 `README.md` 与 `docs/ONBOARDING.md` 的计数，并用 `audit-stats.ps1 -Verify` 复核。

---

## 9. 联系方式与提问

遇到不确定时按这个顺序查：

1. 本文件 → `docs/superpowers/HANDOFF.md` → `docs/superpowers/acceptance/` 对应批次目录。
2. 代码里搜 `RustParsers.`、`NativePublicRead`、`PublicHttpTransport` 看实际归属。
3. `docs/DATA_MEDIA_SECURITY.md` 的归属表。
4. 仍不确定再问原执行者——**但先确认答案能被证据文件支撑**，不要凭印象填表。
