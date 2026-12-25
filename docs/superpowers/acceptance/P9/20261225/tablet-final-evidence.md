# P9 物理平板 `25079RPDCC` 最终实测与 Section C/D 证据台账（2026-12-25）

> **设备口径**：本台账全部数据均采自物理平板 **`25079RPDCC`**（`product:turner`、`device:turner`、Android API **`37`**、`ro.product.cpu.abilist=arm64-v8a`、系统 HTTP 代理 `null`），通过无线 TLS ADB（`adb-XCZPV8IVCYEUJJ8D-r5yLYE._adb-tls-connect._tcp`）连接；仅覆盖安装 `com.raven.app.debug` 与对应 `*.test` 测试包，未触碰正式包 `com.raven.app`、签名材料或用户数据。
>
> **基线提交**：`ff818c85`（叠加本批 3 个修复文件：`tools/site-canary/build.gradle.kts`、`tools/plugin-bench/kotlin/ParserBench.kt`、`app/src/androidTest/kotlin/com/raven/app/RustTransportAndroidTest.kt`）。
>
> **P10 独立验收声明**：P10 独立验收仍为 **❌ 未开始 / 未验收**。本台账仅记录执行者侧物理平板实测结果，不构成独立验收签署；性能基准仅代表所列解析/流式微基准路径，不等同于整机端到端提速结论。

---

## 1. 零参数 `arm64-v8a` 核心 `androidTest`（12 组，63 / 63 全通过）

构建产物：零参数 `:app:assembleDebug :app:assembleDebugAndroidTest :core:database:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest`（默认 `raven.rustPlugins=true`、`raven.rustSqlite=true`，仅打包 `lib/arm64-v8a/libraven_parsers.so`）。

| 序号 | 测试类 | 模块 / Runner | 结果 | 耗时 | 关键覆盖 |
|---:|---|---|---|---:|---|
| 1 | `NativeBoundaryAndroidTest` | `:app` | **OK (5 tests)** | `0.033s` | V2 握手、旧代次丢弃、写日志重开不重放（`Outcome.Empty`）、`ProtocolError`/`Unsupported`、`setLegacyForbidden` |
| 2 | `RustDeviceContractTest` | `:app` | **OK (5 tests)** | `0.340s` | 进度/阅读统计/标签缓存/FTS 重建/批量失败回滚 |
| 3 | `RoomRustWriteComparisonAndroidTest` | `:app` | **OK (7 tests)** | `0.735s` | `cutover_app_never_opens_room_database`、关 Room 后读写与 Flow、懒加载 DataStore 非便携键往返 |
| 4 | `VideoDownloadQueueAndroidTest` | `:app` | **OK (2 tests)** | `0.700s` | 队列调整优先级与已完成记录修复重排 |
| 5 | `LocalCommentLikesAndroidTest` | `:app` | **OK (1 test)** | `0.055s` | 原子偏好本地点赞重复更新与清除持久化 |
| 6 | `CompletedDownloadPlaybackAndroidTest` | `:app` | **OK (1 test)** | `5.932s` | 带屏离线播放独立性（此前无头模拟器阻塞项，真机一次通过） |
| 7 | `NativeSourceAndroidTest` | `:app` | **OK (3 tests)** | `17.942s` | JavGuru 多源 HLS 无损切源、拖动切源轮转返回、缺失地址自动恢复（此前无头模拟器阻塞项，真机一次通过） |
| 8 | `CutoverBootstrapAndroidTest` | `:core:database` | **OK (2 tests)** | `0.137s` | op `566` 原生建库、幂等触发器/默认书架、Room 回退兼容 |
| 9 | `RavenDatabaseMigrationTest` | `:core:database` | **OK (19 tests)** | `19.289s` | v1→v20 全 19 段迁移、`power_loss_keeps_one_complete_state`、万条中英文 FTS |
| 10 | `PersonalDataRetentionRoomTest` | `:core:database` | **OK (12 tests)** | `1.030s` | `rollback_emits_no_rows`、`legacy_room_writer_is_detected_when_jvm_writes_are_forbidden`、收藏/书签/并发槽位 |
| 11 | `NativeMediaCommandsAndroidTest` | `:core:media` | **OK (4 tests)** | `0.084s` | `interruptedHandoffReleasesRealMediaSessionAndPlayerListener`、图集取消落盘、截断图片拒审、重入有序 |
| 12 | `AudioFileDownloadSourceStreamingAndroidTest` | `:core:media` | **OK (2 tests)** | `0.050s` | `range_ignored_restarts_without_append`、中断取消零残留 `.part`/目标文件 |
| — | **合计（12 组）** | — | **63 / 63 通过（0 失败 / 0 跳过）** | **~46s** | 全量运行于物理平板 API 37 `arm64-v8a` |

---

## 2. Section B/C 候选构建修复与真机专项结果

### 构建阻塞修复（2 处）
1. `tools/site-canary/build.gradle.kts`：`bundleSites` / `fuzzyCompare` / `bundleSiteBase` 新增 `dependsOn(":buildRustHost")`、`java.library.path` 与 `raven.rustAutoLoad=true`，修复全仓 `0 kotlin_fallback` 后 `Rust site host index (op 13) unavailable`。
2. `tools/plugin-bench/kotlin/ParserBench.kt`：`selectFirst(...)` 改为 `select(...).firstOrNull()` 规避 JSpecify `@Nullable` 缺失；`source.document()` 改为 `Jsoup.parse(source.html, source.location)` 适配 `kotlin_preparse=0` 后的 `GalleryHttpPage` 结构。

### 候选包专项结果（`tools/site-canary/build/site-plugins` 42 个 `.dex` 已生成并推送 4 份更新 DEX）

| 用例 / 参数 | 结果 | 耗时 | 实测细节与说明 |
|---|---|---|---|
| `RustTransportAndroidTest#pinnedBasePreservesFrozenVideoRecords` | **通过** | — | 固定基础包校验与冻结站 `cospie` 历史记录读取通过 |
| `RustTransportAndroidTest#publicPageOpensANativeConnection -e ravenPublicTransport true` | **OK (1 test)** | `0.542s` | 公网直连 `e-hentai` 经 Rust `openV1`（op `811`）成功 |
| `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` | **OK (1 test)**（修复后复跑） | `1.641s` | 首跑捕获 `expected:<0> but was:<1>`，根因系 Batch 27 后 `RavenApplication.onCreate` 异步 `SiteConnectionWarmer.warmSite` 走原生 op `811`（90s 冷却）在首轮并发完成 +1；抽出 `runCleartextLoopbackChecks()` 在预连落定后复跑验证 11 次明文回环请求零 op `811` 命中，一次通过 |
| `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions -e ravenCopyCompare controlled` | **OK (1 test)** | `4.839s` | 拷贝双站受控服务端新旧路径一致 |
| `CopyVersionComparisonAndroidTest#comparePublicHome -e ravenCopyCompare fixture -e ravenMetrics true -e ravenStrictNative true` | **OK (1 test)** | `0.286s` | `326=2/0`、`329=1/0`、`333=4/0`、`361=2/0`、`397=7/0`、`900=1/0`（全部零 miss） |
| `SiteCatalogUpdateAndroidTest -e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update` | **OK (1 test)** | `1.402s` | 签名更新切换与回滚真机通过 |
| `SiteIsolationTest` | `AssumptionViolatedException`（1 跳过） | `0.024s` | 即使传 `-Praven.siteTestAssets=tools/site-canary/build/site-plugins`，仍依赖未随该目录生成的独立夹具 `samplefeed.dex`；按预期诚实跳过 |
| `WorkPluginIsolationTest` | `AssumptionViolatedException`（4 跳过） | `0.046s` | 同上，依赖外部测试夹具 `samplefeed.dex`；按预期诚实跳过 |

---

## 3. Section D 同机 3 轮性能基准（`tools/plugin-bench/run.ps1 -Runs 3`）

- 原始汇总：`tools/plugin-bench/build/bench.summary.csv`（每项每种实现 `3 × 60 = 180` 样本；`Host APK, active registry and five plugin modules passed` 集成校验通过）。
- 加速比口径：基线 `kotlin` P50 ÷ 候选 `rust-jni` P50。

| Case | Samples/Impl | Kotlin P50 (ms) | Rust-JNI P50 (ms) | Kotlin P95 (ms) | Rust-JNI P95 (ms) | P50 加速比 |
|---|---:|---:|---:|---:|---:|---:|
| `albums-60` | 180 | 9.154 | 4.621 | 10.628 | 4.935 | **1.98x** |
| `cues-1000` | 180 | 9.427 | 0.605 | 10.908 | 0.683 | **15.57x** |
| `fixed-262144` | 180 | 0.227 | 0.084 | 0.258 | 0.104 | **2.70x** |
| `html-1000` | 180 | 5.031 | 2.953 | 8.658 | 3.087 | **1.70x** |
| `html-40` | 180 | 0.209 | 0.120 | 0.277 | 0.149 | **1.74x** |
| `json-3000` | 180 | 7.367 | 3.531 | 10.052 | 3.827 | **2.09x** |
| `json-50` | 180 | 0.123 | 0.058 | 0.159 | 0.069 | **2.15x** |
| `names-1000` | 180 | 12.892 | 0.497 | 14.069 | 0.582 | **25.96x** |
| `random-1000` | 180 | 0.032 | 0.010 | 0.038 | 0.011 | **3.30x** |
| `random-510000` | 180 | 4.286 | 0.825 | 4.542 | 0.873 | **5.19x** |
| `sorted-510000` | 180 | 4.058 | 1.187 | 4.120 | 1.228 | **3.42x** |
| `stream-262144` | 180 | 0.228 | 0.173 | 0.262 | 0.217 | **1.31x** |
| `tags-1000` | 180 | 5.237 | 2.655 | 7.770 | 2.840 | **1.97x** |
| `works-24` | 180 | 0.342 | 0.231 | 0.430 | 0.272 | **1.48x** |

> 结论边界：上述 14 项微基准全部更快（P50 1.31x–25.96x，零回归），但仅代表对应解析、排序与流读取路径；未采集整机 UI 首屏、掉帧、下载吞吐与峰值内存对照，**不宣称整机端到端提速**。

---

## 4. 仍保留的外部/手工项

- `SiteIsolationTest` / `WorkPluginIsolationTest` 的独立 `samplefeed.dex` 测试夹具未纳入本批产物。
- 手工真机项：SAF 撤权、磁盘满注入、三处杀进程恢复、真实 VPN 切换对照、PiP/锁屏/投屏断开续播、微件 launcher 重启渲染与 `update` 侧 839 行 CSV 签包扩站回放。
- **P10 独立验收**：❌ 未开始 / 未验收（须由独立验收人另取源码独立构建与复跑 A–D 后签署）。
