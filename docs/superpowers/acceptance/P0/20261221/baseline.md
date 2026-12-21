# P0 迁移基线记录 · 2026-12-21

> 对应方案：[全量 Rust 迁移与独立验收方案](../../../plans/2026-12-21-raven-rust-core.md) 的 P0「锁定比较对象和覆盖分母」。
> 本文件只记录基线与实测结果，不预填「通过」。执行者不得自行把「独立验收」改成「通过」。

## 1. 比较对象与可复现副本

| 项目 | 值 |
|---|---|
| 迁移前提交 | `2e121004`（wip: 保存 Rust 迁移与多模块重构工作区现状（706 文件）） |
| 父提交 | `f7672c78` |
| 迁移前工作区 | 478 修改 / 3 删除 / 225 未跟踪，共 706 条记录，已全部并入上述提交 |
| 本批新增文件 | 边界扫描器、平台桥登记表、逐能力表、逐站台账链接、本基线记录 |
| 可复现方式 | `git checkout 2e121004` 即为迁移前副本；本批新增文件随本批提交后即成为新基线 |
| 归档限制 | 只归档源码、资源与依赖清单的摘要；不含密钥、用户数据、签名材料或整个工作目录 |

## 2. 工具链与构建参数

| 组件 | 版本 / 取值 |
|---|---|
| Gradle | 9.6.0（wrapper 固定） |
| AGP | 9.5.3 |
| Kotlin | 2.4.21（AGP 内置，未启用 `org.jetbrains.kotlin.android`） |
| JDK | OpenJDK 17.0.19（Microsoft-13877129） |
| rustc / cargo | 1.100.1 / 1.100.1（crate 声明最低 1.88） |
| cargo-ndk | 4.1.2 |
| NDK | 28.2.13676358（`libs.versions.toml` 的 `rustNdk`） |
| ANDROID_HOME | `D:\androidsdk` |
| PowerShell | 7.6.11 |
| 设备 | `192.168.0.104:43593`，arm64-v8a，SDK 37，机型 25079RPDCC |

构建参数分三档，分别保存结果：

| 档位 | 命令要点 | 用途 |
|---|---|---|
| 普通构建（默认） | `.\gradlew.bat :app:assembleDebug` | `raven.rustPlugins=false`，Kotlin 业务路径，交付口径 |
| 候选构建 | `.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle -I tools/plugin-bench/bench.init.gradle "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :app:assembleDebug :tools:site-canary:pluginBenchDex :tools:site-canary:bundleSiteBase` | Rust 路径与同版本基础包对照 |
| 桌面基准 | `:tools:site-canary:pluginBenchDesktop`、`plugin-bench/run.ps1` | 同机 Kotlin / Rust-JNI 性能对照 |

## 3. 产物与摘要

| 对象 | 摘要 / 说明 |
|---|---|
| 正式版本 | 1.1.15 / versionCode 56（`release.properties` 唯一源） |
| 发布证书 | SHA-256 `1F9407377D2D3AB5C04527CF6E587F0B789BA8B971D60AD8F99360D05CA52F3A`（CN=Raven，RSA 4096） |
| 已发布基础包 pin | `41101333c20a501ffd21f727cebfdbb626fbe87f0bf09c6039e9397cc0427f20`（`git show v1.1.15:app/site-base.sha256`） |
| 仓库当前 pin | `65c90d10…`（自 `6d84d1c9` 起，对应 2,949,764 字节 DEX） |
| 当前源码重编基础包 | `dc87c64b8121f24932bba7f6ed53df7b7c9ed70e4a484434843828cc3c66c997`（3,468,064 字节，尚未发布） |
| 站点基础包索引 | schemaVersion 2 / revision 9 / entries 39 / workerSha256 `f5b8b81e…` |
| 迁移前遗留 Debug APK | SHA-256 `42A60EAEEA83383810683AF90C935BAAF11B8208F76F5E9CE70FCE12B98D8B46`（历史产物，不计作本批基线） |
| 本批普通 Debug APK | SHA-256 `6810B064B8DED1D8935AC1C5FF3C81493A676E16DDC65A1FE97DF4E847D8A563`，66,339,810 字节，**不含** `libraven_parsers.so` 与 `rust-sites/` |
| 本批 Rust 候选 Debug APK | SHA-256 `6D2AAC5CF664628DA636C0F9597BD2D75A472B09121C16C073808E330AA9E064`，66,340,038 字节，含 `lib/arm64-v8a/libraven_parsers.so`（8,456,840 字节）、`assets/rust-sites/classes.dex`（3,468,064 字节）与 `sha256.txt` |
| Debug 签名 | Android Debug 证书 SHA-256 `89b1cb482d3cb14be38af672f7db9f794bf4e1c582731111ff2a741bfcb5174c`，仅 v2；与正式证书无关，不可用于覆盖安装正式包 |

两个基础包摘要并存是预期状态：仓库 pin 指向已发布通道，当前源码重编包是下一版候选。P0 不改动任何固定摘要。

## 4. 正式包与网络边界

- 只在 `com.raven.app.debug` 做真机调试；正式包 `com.raven.app`、签名、版本与用户数据未被触碰。
- 设备网络条件（2026-12-21 采集）：Wi-Fi 已连接，默认网络为 WIFI 且标记 NOT_VPN，无 VPN 网络代理，飞行模式关闭；不记录 SSID 与局域网地址以外的标识。
- 两套 Debug 构建分别产出并保存摘要：普通构建不含 `libraven_parsers.so`，候选构建含之；输出目录 `build/rust-acceptance/P0/apk/`。
- **真机 `LiveSiteTimingAndroidTest` 重测通过**（2026-12-21 18:34 平板屏幕唤醒后重跑，`-e ravenSites mangacopy+copynovel -e ravenMetrics true`）：两站共 8 个阶段（首页 H1/H2、详情 D1/D2 × 各站）状态全部为 `ok`；25 个 `ravenNative` 操作计数的失败数全部为 0，0 条 `ravenRejected`，0 条 `ravenWindow`；报告以 `OK (1 test)` 与 `INSTRUMENTATION_CODE: -1` 结束。报告存于 `build/rust-acceptance/P0/device-live-copy2.txt`，完整摘要见 [device.md](device.md)。
- 本批此前两次尝试均未通过，如实记录且保留：首次在首页阶段 4 分钟无输出、前台 300 秒超时（`device-live.txt`）；第二次报告 `Process crashed`（`device-live-copy.txt`）。这两次中断的具体原因未定位（第一次由前台强制结束打断，第二次报 Process crashed 但日志中没有明确的 native fault）；平板唤醒后重跑通过，但不能据此断言原因。仅作排查过程保留，不写入"通过"结论。
- 正式发布证书校验链路未修改。

## 5. 门禁结果（本批实际执行）

见 [sectionA.log](../../../../../build/rust-acceptance/P0/sectionA.log) 原始输出，摘要如下：

| 闸门 | 命令 | 结果 |
|---|---|---|
| 工作区清洁度 | `git status --short --untracked-files=all` | 迁移前 706 条已并入 `2e121004` |
| 空白与冲突标记 | `git diff --check` | 通过 |
| 文档基线 | `scripts/audit-stats.ps1 -Verify` | 通过（模块 21 · 表 35 · 站点 39 · 仓储 22 · 版本 1.1.15/56） |
| 静态红线 | `scripts/check-redlines.ps1` | 通过 |
| Rust 格式 | `cargo fmt --check` | 通过 |
| Rust 测试 | `cargo test --locked` | 341 passed / 0 failed |
| Rust 全特性测试 | `cargo test --locked --all-features` | 341 passed / 0 failed |
| Rust 静态检查 | `cargo clippy --all-targets --all-features -- -D warnings` | 通过 |
| JVM 编译 | `:app:compileDebugKotlin :app:compileDebugAndroidTestKotlin` | 通过 |
| JVM 单测与静态检查 | `testDebugUnitTest` + 各模块 `:test` + `:detekt --continue` | BUILD SUCCESSFUL（2m 4s，395 tasks，退出码 0） |
| 原生回归 | `:nativeRegression`（`-Praven.nativeCoverage=true -Praven.rustPlugins=true -Praven.testInstalledBase=true`） | BUILD SUCCESSFUL（52s，退出码 0），见 [nativeRegression.log](nativeRegression.log) |
| 夹具覆盖 | `check-site-coverage.ps1 -Fixtures -Strict` | 退出码 0：`Fixtures covered=19/19 previous=35`，但 `allMissing=184`、`allRejected=13`，涉及 60 个操作号 |
| 边界扫描自测 | `check-rust-boundary.ps1 -SelfTest` | boundary_detects_hidden_execution PASSED |

## 6. 边界扫描结果

扫描范围：21 个 Gradle 模块的生产源集（`src/main` 及非测试变体），2,216 个 Kotlin/Java 文件。排除 `src/test`、`src/androidTest`、生成目录与构建脚本。

| 类别 | 条数 | 归属批次 | 含义 |
|---|---:|---|---|
| `room_write` | 131 | P4 | Room / SQLite 连接、绑定与语句执行仍在 JVM |
| `kotlin_fallback` | 85 | P9 | Rust 结果为空时回退 Kotlin 实现 |
| `kotlin_preparse` | 64 | P5 | Kotlin / Java 自行解析站点 HTML |
| `java_network` | 30 | P3 | JVM HTTP 客户端被构造或调用 |
| `prefs_store` | 18 | P4 | DataStore / SharedPreferences 存储仍在 JVM |
| `service_retry` | 13 | P6 | 服务 / Worker 自行调度或重试 |
| `native_load_fallback` | 4 | P9 | 缺库时静默回退 Kotlin |
| **合计** | **345** | | 全部为待迁移项，不是缺陷结论 |

夹具模式的 19/19 只说明 19 个历史未返回操作各自有干净样本，不代表全量迁移完成：同一次运行仍有 184 次 missing 与 13 次 rejected，落在 60 个操作号上（1、33、39、44、46、138、142、148、150–153、170、171、173–176、186、192、194、198、211、219、222、223、225、230、236–239、261、306、316、320–323、333、352、354、359–361、363、365–368、370、372、377、385、391、394–396、398、423）。这些是 P5/P9 的待迁证据，不能当作通过。13 次 rejected 是被 Rust 拒绝的帧，本批未区分「畸形输入的预期拒绝」与「意外失败」，归类留待 P5/P9；在此之前不计入通过，也不计入失败。

来源进程分布：main 224、main+isolated 111（站点插件同时服务宿主与隔离工作进程）、app 3、worker 4、provider 3。

模块分布：`:core:database` 144、`:sites:video` 43、`:sites:comic` 41、`:core:media` 21、`:core:network` 18、`:feature:settings` 16、`:sites:novel` 13、`:sites:gallery` 12、`:core:security` 10，其余 9 个模块各 1–5 条。

代表性样本（逐条见 [boundary.csv](boundary.csv)）：

| 文件 | 行 | 事实 |
|---|---:|---|
| `core/common/.../NaturalSortComparator.kt` | 52–53 | Rust 自然序为空时回退 `kotlinOrder` |
| `core/common/.../CrossSiteWorkQuery.kt` | 7 | Rust 跨站查询为空时回退 Kotlin 正则 |
| `core/common/.../RustParsers.kt` | 39 | 加载不到原生库时回退 Kotlin 并只记日志 |
| `sites/comic/.../BaozimhParser.kt` | 50、194 | Kotlin 自行解析 HTML |
| `core/database/.../LibrarySearchIndex.kt` | 21–26 | Room 仍负责 FTS 执行与迁移 |
| `app/.../RavenBackgroundMaintenanceWorker.kt` | 96 | 后台任务自行调度与重试 |

平台桥登记表 [rust-boundary-allowlist.json](../../../../../tools/plugin-bench/rust-boundary-allowlist.json) 当前为空：还没有任何一处 Android 接入被逐条审过并写明原因，因此本批不声称任何文件已达成「Kotlin 仅 UI」。

## 6.1 原生未返回的逐条归因

方案要求「历史 19 种操作共 35 次未返回必须有针对性回归，不能只检查总次数」。为此在 `tools/plugin-bench/NativeSuite.java` 中加入逐测试方法归因：每次原生调用返回空帧（miss）或帧被拒绝（decline）都记到具体的测试方法上，再用 `tools/plugin-bench/classify-native-misses.ps1` 分类。

站点模块 41 站共 60 个操作号、99 个来源、197 次未返回，分类结果：

| 分类 | 来源数 | 次数 | 含义 |
|---|---:|---:|---|
| 负例夹具：原生按契约拒绝 | 50 | 119 | 测试断言的正是畸形、空页、挑战、越界等输入，原生拒绝即预期结果 |
| 同一测试内正负混合 | 27 | 45 | 同一操作在同一测试里既有成功调用也有负例调用 |
| 原生拒绝且 Kotlin 仍接管（待迁） | 15 | 20 | 有效输入下原生拒绝，Kotlin 自己的解析路径接管——这是 P5/P9 必须迁走的清单 |
| 帧到达但被拒绝（负例夹具） | 7 | 13 | 帧到达宿主但解码被拒，同样来自负例夹具 |

完整逐条清单见 [miss-attribution.csv](miss-attribution.csv)，分类脚本可重跑复核。待迁的 15 项集中在操作号 46、150、151、170、194、225、236、238、320、323、365、391。

结论：站点模块原生回归 0 失败，197 次未返回全部有明确归属，没有无法解释的未返回；其中 20 次对应「Kotlin 仍在决策」，属于既定待迁范围，不计为通过。
## 7. 覆盖分母

- 逐站台账 [2026-12-21-raven-rust-sites.csv](../../../plans/2026-12-21-raven-rust-sites.csv)：41 行 = 13 视频 / 6 漫画 / 6 连载 / 11 图库 / 1 音频 / 2 小说 + 2 冻结（`coserslove`、`cospie`）。
- 台账与 `SiteManifest.kt` / `SiteModels.kt` 逐项一致：分组、活跃或冻结状态、基线入口类均可解析；无重复站点、无注册表外站点、无缺失站点。
- 逐能力表 [2026-12-21-raven-rust-capabilities.csv](../../../plans/2026-12-21-raven-rust-capabilities.csv)：1,730 行，按「站点 × 能力 × 插件来源 × 场景」展开。能力由各站插件实际 `override val` 声明（按类体与构造参数解析，含 `SitePlugin by` 委托与父类）加通用能力（限流、旧缓存、错误）推导，不套用统一矩阵；插件来源冻结站只有 `base`，活跃站为 `base` 与 `update`；场景含正常、错误，账号与评论类另有未授权，浏览类另有旧缓存。
- 台账「能力差异清单」列已改为指向逐能力表锚点，例如 `2026-12-21-raven-rust-capabilities.csv#hanime1`。
- 每个能力行的「基线行为 / 预期 / 实际 / 执行引擎 / 是否回退 / 证据」当前为「待采集 / 待采集 / 未测 / 未测 / 未测 / 待提供」，本批不预填。

## 8. 未完成与受阻

| 项 | 状态 | 说明 |
|---|---|---|
| 真机业务链、脱敏回放、基础包来源核对 | 未测 | 本批只做静态与离线夹具，未跑真机业务链 |
| ExHentai | 仅授权豁免 | 未做线上授权验证，需后续按豁免范围补做 |
| 性能结论 | 未测 | 本批不产出任何性能结论；`cargo test` 耗时不可当作噪声区间 |
| 平台桥登记 | 未开始 | allowlist 为空，P9 前需逐条登记 |
| P1 契约 | 未开始 | 下一批入口 |

## 9. 下一批入口

P1「确定 JNI 契约、取消与可观测性」：在现有 V1 帧旁引入版本握手与明确结果，写 `stale_result_is_discarded`、`write_is_not_replayed`、`bad_frame_never_falls_back` 三个先失败测试，再改 `R/{lib,wire,device_metrics}.rs` 与 `K(core/common)/RustParsers.kt`。

## 10. 复现命令

```powershell
git checkout 2e121004                      # 迁移前副本
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
pwsh -NoProfile -File scripts/check-redlines.ps1
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features
cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings
pwsh -NoProfile -File tools/plugin-bench/check-rust-boundary.ps1 -SelfTest
pwsh -NoProfile -File tools/plugin-bench/check-rust-boundary.ps1 -GenerateCapabilities
```
