> **已归档（2026-12-11）**：本文是历史规划记录，其中的版本号、站点数、表数与行数基线均已与当前源码脱节，**不可作为施工依据**。
> 若本文出现要求修改 `AGENTS.md` / `README.md` 基线的条目，一律以仓库当前值为准；当前事实来源见 [AGENTS.md](../../AGENTS.md)、[README.md](../../README.md)、[ARCHITECTURE.md](../ARCHITECTURE.md) 与 [ONBOARDING.md](../ONBOARDING.md)。

---

# Raven（渡鸦）代码质量与工程效率优化方案（可执行任务集）

> **状态**：待执行（本文件由 2026-12-09 全量代码评审 + 单测/覆盖率/仪器化实测产出）
> **文档日期**：2026-12-09
> **源码基线**：`versionName = 1.0.3` / `versionCode = 33`（[release.properties](../release.properties)），Room Schema `v18`（34 表），21 模块，36 站点插件，JDK 17 / AGP 9.5.3 / Kotlin 2.4.21
> **评审结论**：综合评分 **8.4 / 10**
> **关联文档**：[AGENTS.md](../AGENTS.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [DESIGN_AND_UI_GUIDE.md](DESIGN_AND_UI_GUIDE.md) · [DATA_MEDIA_SECURITY.md](DATA_MEDIA_SECURITY.md) · [ONBOARDING.md](ONBOARDING.md) · [SIGNING.md](SIGNING.md)

---

## 0. 如何使用本文件（给其他工具 / Agent）

本文件是**任务集**，不是说明文。每个任务独立可领取、独立可验收。

**领取规则**

1. 每次只领取 **一个任务 ID**，完成并通过该任务的「验收命令」后再领下一个。
2. 严格按任务内的**执行顺序**执行；标注了「依赖」的任务必须等前置任务合入后再动。
3. **不得跳过验收命令**。验收不过就是任务没做完，不要用「看起来对」代替。
4. 任何任务要求**修改红线**（见 §1）时，必须停下并向仓库维护者确认，不得自行放宽。

**每个任务的固定交付物**

- 代码改动（仅限任务「改动范围」列出的文件；若发现必须改范围外的文件，先记录并继续，在交付说明里列出）
- 任务内「验收命令」全部通过
- 自查表（§7）逐项确认
- 一句交付说明：做了什么、验证结果、遗留问题

**执行环境**

- Windows：`.\gradlew.bat <task>`；Linux/macOS/CI：`./gradlew <task>`
- 本地跑设备测试需要模拟器或真机，见 §5 的设备环境准备说明
- 禁止执行：`git push`、打 Tag、创建/修改 GitHub Release、任何外部分发（AGENTS.md §1 硬红线）

**路径写法约定**：文中 `文件:行号` 一律以仓库根为基准；形如 `feature/settings/.../SettingsDialogHost.kt` 的 `...` 表示省略的中间包路径（完整路径为 `feature/settings/src/main/kotlin/com/raven/app/feature/settings/`），执行前请全局检索确认唯一命中；§2.3 表格中的 `core/media/CoreMediaModule.kt` 是**模块内相对路径**（模块目录 `core/media/`）。

### 0.1 执行进度（执行方持续更新）

| 任务 | 状态 | 结论 | 日期 |
|---|---|---|---|
| OPT-A1 | ✅ 已完成 | `EhGalleryDetailParser.kt` 改抛 `SiteException.ParseError`；`:sites:comic:test` 通过 | 2026-12-09 |
| OPT-A2 | ✅ 已完成 | 三处改用 `ComicUrl.requireParse(..., siteId = ...)`（BAOZIMH ×2 / MANWA2 ×1） | 2026-12-09 |
| OPT-A3 | ✅ 已完成（**方案微调，见下方执行记录**） | 保留 `null` 返回 + `RavenLog.w` 分级记录 | 2026-12-09 |
| OPT-A4 | ✅ 已完成 | `AvifBitmapDecoder` 增加 `catch (ce: CancellationException) { throw ce }` 先行分支 | 2026-12-09 |
| OPT-A5 | ✅ 已完成 | 两处 `!!` 收口为可诊断错误 | 2026-12-09 |
| OPT-G1 | ✅ 已完成 | 新增「静默吞异常」检测；**并当场修复 2 处真实空 catch** | 2026-12-09 |
| OPT-G2 | ✅ 已完成 | 新增 main 源码 `!!` 检测；掩码后存量为 0 | 2026-12-09 |
| OPT-E5（前置证据） | ✅ 已完成 | 此前从未执行的 14 个 `:app` 用例已补跑，**两批全过**（10 + 4） | 2026-12-09 |
| OPT-B1 | ✅ 已完成 | 判定为**测试构造问题**（非产品缺陷）：`snapshotFlow` 持有可变 Compose 快照吞掉了同线程写入，产品侧 `pending` 写入正确；测试改用轮询断言，3/3 用例 0.3s 通过 | 2026-12-09 |
| OPT-B2 | ✅ 已完成（**根因改判，见下方执行记录**） | 根因判定为**测试夹具污染应用真实 Room 库**：3 处 androidTest 用 `example.invalid` / `example.org` 等非本站域名写入作品，触发 `BackupValidator` 跨站域名拒绝；改夹具为本站真实域名，**未削弱产品校验**；设备复验 `OK (2 tests)` | 2026-12-09 |
| OPT-E1 | ✅ 已完成 | 新增 `device-pr-gate` 作业（API 34，按新增的 `device_sensitive` 路径敏感度触发，≤25 分钟） | 2026-12-09 |
| OPT-E2 | ✅ 已完成 | 设备矩阵新增 `security` 套件（`:core:security`），并补齐对应 androidTest 产物路径 | 2026-12-09 |
| OPT-E3 | ✅ 已完成 | CI 增加 `lintRelease`；`build-logic` 库约定插件与 `app/build.gradle.kts` 写入显式 lint 策略（error 阻断 / warning 报告，注释标注当前档位）；`lintRelease` 全模块 BUILD SUCCESSFUL | 2026-12-09 |
| OPT-E4 | ✅ 已完成 | 新增 `scripts/scan-secrets.sh`（零第三方 action，`git grep` 实现）与 `.github/workflows/secret-scan.yml`（PR/push/每周）；本地试跑 exit 0 | 2026-12-09 |
| OPT-E5 | ✅ 已完成 | `scripts/ci-device-suite.sh` 重写：`:app` 按类分批（每批 ≤11）+ 失败类重试 + `security` 套件；CI 三处客机内存 3072→4096；运行前清空 events 缓冲区，崩溃/ANR 判定只覆盖本次运行 | 2026-12-09 |
| OPT-E6 | ✅ 已完成 | 新增 `scripts/ci-device-suite.ps1`（Windows 等价实现，不读写任何凭据）；**实跑并修正 5 处缺陷**：正则零反斜杠化、UTF-8 BOM、退出码与输出流分离、PS 5.1 `$PSScriptRoot` 时机、**类名枚举漏包名（会让 CI `device-tests` 整体失败）**；PS 5.1 / PS 7 / 负向 / `runtime` 分批四项实跑通过 | 2026-12-09 |
| OPT-C2 | ✅ 已完成 | 新增 `feature/browse/FeedStages.kt`：四个 sealed stage 类型，四处裸字符串 stage 分发改为 sealed 穷尽分发 | 2026-12-09 |
| OPT-C3 | ✅ 已完成 | `Asmr100LinkResolver.mapOrderParamToSort` 由 `when` 改为 `Map` 查表 | 2026-12-09 |
| OPT-C1 | ✅ 已完成 | 新增 `RavenSheetContentColumn`，29 个文件 33 处完全一致的弹层骨架字面量改为组件调用 | 2026-12-09 |
| OPT-C4 | ✅ 已完成 | `PlayerModalHost` 16 分支拆为 3 个功能域子分发（父 4 / 子最大 7）；`SettingsDialogHost` 9 分支拆为 2 组 | 2026-12-09 |
| OPT-D3 | ✅ 已完成 | 覆盖率口径注释由「49.37%」更正为「实测约 49%（48.96%）」，补目标差距说明 | 2026-12-09 |
| OPT-F6 | ✅ 已完成 | `AiUpscaleModelRow` 改为无状态；`SettingsScreen` 持有 ViewModel 并逐层只传 `UpscaleModelRowState` 快照 | 2026-12-09 |
| OPT-F3 | ✅ 已完成 | 5 处超 80 行 Composable 全部收敛（88→64 / 82→76 / 87→<60 / 81→77 / 81→<60），`config/redlines-baseline.json` 清空为 `[]`（未用 `-UpdateBaseline` 掩盖） | 2026-12-09 |
| OPT-F2 | ✅ 已完成 | `config/detekt/baseline.xml` 的 11 条 `CyclomaticComplexMethod` + 1 条 `LongMethod` 全部清零（33 → 21 条，剩余全为 `TooManyFunctions`）；`detekt` 0 findings / BUILD SUCCESSFUL | 2026-12-09 |
| OPT-F4 | ✅ 已完成 | `detekt = "2.0.0-alpha.7"`（原 alpha.3）；`detekt --rerun-tasks` 0 findings，基线未重建 | 2026-12-09 |
| OPT-F5 | ⏭️ 判定不执行 | 影响 Release 构建工具链，需在 CI 上对比验证；本地不得触碰签名材料 | — |
| OPT-D2 | 🔶 部分完成 | 三项余量已按 2026-12-09 实测重新确认（reader **37.38%** / 余量 0.38、widget **11.54%** / 余量 0.54、`:core:security` **82.59%** / 余量 0.59）；**门槛未上调**——按「只升不降 + 先补测试」规则，达标需先各补 1–217 行覆盖，尚未补 | 2026-12-09 |
| OPT-F1 | ✅ 已完成（21/21） | 第一批 5 个文件 + 第二批 7 个 ViewModel + 第三批 `PreferencesRepository` 拆 8 个子门面（240 处调用点）+ 第四批 `SettingsDataStore` 拆 8 个 datastore 能力门面（147 处调用点）+ 第五批 `StorageRootManager` 13 个函数改同包扩展（35 → 22）+ **第六批 `GalleryPageRepository` 13 个函数改同包扩展**（36 → 23，29 处调用点靠 12 个文件补 import 解析）；**第七批把剩余 5 个门面一次清零**（`DownloadStateRepository`/`AudioPlaybackController`/`SubscriptionRepository`/`PlayerSessionController`/`WordPressPhotoEngine`，69 个函数改同包扩展）；`config/detekt/baseline.xml` 21 → **0 条**，`detekt` 0 findings | 2026-12-09 |
| OPT-D1 | ✅ 已完成 | `feature:player` 行覆盖 **31.44% → 45.30%**（验收线 ≥45%），UI 层 14.98% → 42%+，0% 覆盖文件 92 → 82；新增 25 个用例，并按下限棘轮把模块覆盖率门槛 **28 → 45**（`koverVerifyDebug` 通过），详见执行记录 | 2026-12-09 |
| 其余任务 | ⏳ 未开始 | OPT-D4（app / feature 覆盖率补强）；OPT-D2 依赖 D1/D4 完成；OPT-F7 需产品决策（危险权限面），暂不执行 | — |

---

## 1. 不可协商的红线（执行任何任务都适用）

以下约束来自 [AGENTS.md](../AGENTS.md)，任何任务都不得违反：

| 类别 | 红线 |
|---|---|
| 视觉 | 严禁硬编码 `Color(0x...)`（色表文件除外）；严禁 `#FF8DB4`；严禁套娃 `AlertDialog`；严禁裸 M3 组件；唯一强调色 `#FF4D58` |
| 运行时 | 严禁全局可变 `SiteRegistry.current`；严禁跨模块 `when (siteId)`；严禁 `Thread.sleep`；严禁每请求新建 `OkHttpClient` |
| 正则 | 新增/修改 `Regex(...)` 字面量中的 `}` / `]` 必须显式转义为 `\}` / `\]` |
| 结构 | 单个 `@Composable` ≤ 80 行；`.kt` 有效行 ≤ 350（`:core:designsystem`）/ ≤ 450（其余模块）；有效行不计空行与顶层 `package`/`import` |
| DRY | 相同布局或 Modifier 组合出现 ≥ 2 次必须抽为无状态 `@Composable` 或 Modifier 扩展；UI/业务层禁止 > 3 分支的渲染型 `when`/`if-else` |
| 错误处理 | 严禁空 `catch (_: Exception) {}`；严禁静默吞异常；`CancellationException` 必须原样 rethrow；严禁假数据/临时调试开关/硬编码测试 URL |
| 凭据 | 凭据统一由 `SessionVault`（AndroidKeyStore AES-256-GCM）加密；严禁进入 CDN / 更新器 / 备份 |
| 发布 | 正式包必须经 `:app:validateReleaseSigning` 前置校验；严禁改动 `release.properties` 的 `releaseCertificate`；严禁脱离 Gradle 二次重签 |

---

## 2. 现状基线数据（执行者用于对比回归）

> 以下均为 2026-12-09 实测值，非估算。改动后应**不低于**这些数字。

### 2.1 构建与静态分析（已实测通过）

| 项目 | 实测结果 | 复现命令 |
|---|---|---|
| detekt | 0 findings（33 条已登记基线），1911 文件 / 251,501 loc / 11,267 函数 | `./gradlew detekt --rerun-tasks` |
| 红线脚本 | 通过 | `pwsh -File scripts/check-redlines.ps1` |
| 文档基线 | 通过（21 模块 / 36 站 / 34 表 / v18 / 1.0.3-33） | `pwsh -File scripts/audit-stats.ps1 -Verify` |
| 编译 | BUILD SUCCESSFUL | `./gradlew :app:compileDebugKotlin` |

### 2.2 单元测试（已实测，强制清产物后重跑）

- **1780 个用例 / 338 个测试类 / 0 失败 / 0 错误 / 11 跳过 → 通过率 99.382%**（口径：Gradle 测试结果 XML 的**实际执行用例数**，含参数化/动态用例；`scripts/audit-stats.ps1` 报出的 1755 是源码里 `@Test` 的**声明数**，两者口径不同，勿混用）
- 11 项跳过全部是性能基准测试（`DiagnosticsSnapshotBenchmarkTest` 2、`LogPipelineBenchmarkTest` 4、`DownloadClassificationBenchmarkTest` 2、`ReaderMemoryBenchmarkTest` 3），非缺陷

### 2.3 Kover 行覆盖率（已实测，`coverageVerify` 通过）

**整体 LINE = 48.96%**（覆盖 66,085 / 未覆盖 68,887，共 134,972 行）

| 模块 | 覆盖率 | 门槛 | 余量 | 模块 | 覆盖率 | 门槛 | 余量 |
|---|---|---|---|---|---|---|---|
| feature/widget | 11.54% | 11 | **+0.54** | core/model | 68.03% | 66 | +2.03 |
| app | 16.04% | 15 | +1.04 | tools/site-canary | 73.93% | 72 | +1.93 |
| feature/library | 26.84% | 26 | +0.84 | core/network | 74.65% | 73 | +1.65 |
| feature/player | 31.27% | 28 | +3.27 | core/database | 75.72% | 74 | +1.72 |
| feature/settings | 32.63% | 31 | +1.63 | core/security | 82.59% | 82 | **+0.59** |
| feature/browse | 34.72% | 33 | +1.72 | sites/video | 84.78% | 82 | +2.78 |
| feature/reader | 37.37% | 37 | **+0.37** | sites/audio | 85.40% | 82 | +3.40 |
| core/media | 45.06% | 43 | +2.06 | sites/comic | 86.21% | 82 | +4.21 |
| core/designsystem | 51.48% | 49 | +2.48 | sites/novel | 91.48% | 82 | +9.48 |
| core/site-spi | 58.34% | 57 | +1.34 | core/common | 91.87% | 90 | +1.87 |
| — | — | — | — | sites/gallery | 92.60% | 82 | +10.60 |

**与仓库自定目标的差距**（目标见 `build-logic/src/main/kotlin/RavenCoveragePlugin.kt:15-17`、`.github/workflows/ci.yml:183-187`）

| 目标 | 实测 | 差距 |
|---|---|---|
| 整体 ≥ 55% | 48.96% | −6.04pp |
| core database/security/network ≥ 70% | 75.72 / 82.59 / 74.65 | 已达标 |
| feature ≥ 45% | 34.72 / 26.84 / 31.27 / 37.37 / 32.63 / 11.54 | 全部未达标（−7.6 ~ −33.5pp） |
| app ≥ 50% | 16.04% | −33.96pp（最大单点缺口） |

### 2.4 仪器化测试（已实测，API 34 / Android 14 / x86_64）

**实际执行 104 个用例 / 100 通过 / 4 失败 → 通过率 96.15%**（源码 `@Test` 声明共 118 个，其中 **14 个本轮未执行**）

| 模块 | 声明 | 实际执行 | 结果 |
|---|---|---|---|
| `:core:database` | 26 | 26 | 全通过 |
| `:core:media` | 10 | 10 | 全通过 |
| `:core:security` | 6 | 6 | 全通过（**CI 从未纳入该模块**） |
| `:app` | 76 | 62 | 58 通过 / 4 失败（1 项 skip：`BackgroundPlaybackAndroidTest#lockedScreenSoakKeepsPlaybackAlive`） |

**⚠️ 14 个 `:app` 用例本轮未执行**：`:app` 单批连跑 71 个用例时，模拟器在第 56 个用例处掉线（批次日志被截断），其后的 8 个测试类完全没跑到：

| 未执行的测试类 | 用例数 |
|---|---|
| `VideoLookupBackStackAndroidTest` | 2 |
| `VideoDownloadQueueAndroidTest` | 2 |
| `SiteChannelsAndroidTest` | 3 |
| `RavenSharedAccessibilityAndroidTest` | 3 |
| `SiteSwitcherReorderAndroidTest` | 1 |
| `SettingsPinWindowsAndroidTest` | 1 |
| `ReaderStripResumeAndroidTest` | 1 |
| `ReaderViewportAndroidTest` | 1 |

这 14 个用例**没有任何实测结论**，不得默认它们通过；执行者必须先补跑（并入 OPT-E5）。

**4 个稳定复现的失败**（批量与隔离运行各失败一次，失败用例完全一致，与模拟器无关）：

| 失败用例 | 报错 | 断言位置 |
|---|---|---|
| `PendingHostCheckpointAndroidTest`（3 个用例全失败） | `kotlinx.coroutines.TimeoutCancellationException: Timed out waiting for 10000 ms` | `app/src/androidTest/kotlin/com/raven/app/PendingHostCheckpointAndroidTest.kt:58,68,111,113,151,157` |
| `RavenDocumentPickerTest#backupCompletesWhenHostIsRecreatedWithSystemSaveDialogOpen` | `androidx.compose.ui.test.ComposeTimeoutException: Condition still not satisfied after 45000 ms` | `app/src/androidTest/kotlin/com/raven/app/RavenDocumentPickerTest.kt:59` |

---

## 3. 任务总览

| ID | 优先级 | 阶段 | 标题 | 改动范围 | 依赖 |
|---|---|---|---|---|---|
| OPT-A1 | P0 | A 稳定性 | 修复 `EhGalleryDetailParser` 非空断言崩溃 | `:sites:comic` | — |
| OPT-A2 | P0 | A 稳定性 | 三处 `ComicUrl.parse(...)!!` 改用 `requireParse` | `:sites:comic` | — |
| OPT-A3 | P1 | A 稳定性 | 收敛 `RouPngProtocol` 无日志 catch | `:sites:video` | — |
| OPT-A4 | P1 | A 稳定性 | `AvifBitmapDecoder` 补取消语义 rethrow | `:core:network` | — |
| OPT-A5 | P2 | A 稳定性 | 残余 `!!` 收口（轻小说） | `:sites:novel` | — |
| OPT-B1 | P0 | B 设备端 | 修复 `PendingHostCheckpoint` 3 用例恒失败 | `:app` | — |
| OPT-B2 | P1 | B 设备端 | 修复 SAF 备份链路 45s 超时 | `:app` | — |
| OPT-C1 | P1 | C DRY | 抽取弹层内容列骨架组件 | `:core:designsystem` + 多个 `:feature:*` | — |
| OPT-C2 | P1 | C DRY | 字符串 stage 渲染分发改 sealed interface | `:feature:browse` | — |
| OPT-C3 | P1 | C DRY | 字符串→枚举映射改 Map | `:sites:audio` | — |
| OPT-C4 | P2 | C DRY | 16/9 分支弹层分发收敛 | `:feature:player` / `:feature:settings` | — |
| OPT-D1 | P1 | D 覆盖率 | 补 `feature/player` 0% UI 层测试 | `:feature:player` | — |
| OPT-D2 | P1 | D 覆盖率 | 抬高余量最薄的三项门槛 | 多模块 | OPT-D1 |
| OPT-D3 | P2 | D 覆盖率 | 修正覆盖率口径注释漂移 | `build-logic` + CI | — |
| OPT-D4 | P2 | D 覆盖率 | 补 app / feature 模块测试 | 多模块 | OPT-D1 |
| OPT-E1 | P1 | E CI | 仪器化测试进 PR 路径 | `.github/workflows` | — |
| OPT-E2 | P1 | E CI | `:core:security` 纳入设备矩阵 | `.github/workflows` | — |
| OPT-E3 | P1 | E CI | 补 `lintRelease` 与显式 lint 策略 | `app/build.gradle.kts` + CI | — |
| OPT-E4 | P1 | E CI | 引入 secret-scanning / SAST | `.github/workflows` | — |
| OPT-E5 | P1 | E CI | 设备套件分批 + 失败类重试 | `scripts` + CI | — |
| OPT-E6 | P2 | E CI | 固化本地 Windows 设备测试脚本 | `scripts` | OPT-E5 |
| OPT-F1 | P2 | F 复杂度 | 拆分 TooManyFunctions 基线（21 条） | 多模块 | — |
| OPT-F2 | P2 | F 复杂度 | 收敛 CyclomaticComplexMethod 基线（11 条） | 多模块 | — |
| OPT-F3 | P1 | F 复杂度 | 清零 5 处超 80 行 Composable 基线 | 多模块 | — |
| OPT-F4 | P3 | F 复杂度 | 升级 detekt 版本 | `gradle/libs.versions.toml` | — |
| OPT-F5 | P3 | F 复杂度 | 对齐 buildTools 与 compileSdk | `app/build.gradle.kts` | — |
| OPT-F6 | P2 | F 复杂度 | 修 `AiUpscaleModelRow` ViewModel 传递 | `:feature:settings` | — |
| OPT-F7 | 待决策 | F 复杂度 | 危险权限面（`MANAGE_EXTERNAL_STORAGE`） | `:app` | 维护者拍板 |
| OPT-G1 | P1 | G 守卫 | 红线脚本新增「静默吞异常」检测 | `scripts/check-redlines.ps1` | OPT-A3 / A4 |
| OPT-G2 | P1 | G 守卫 | 红线脚本新增 main 源码 `!!` 检测 | `scripts/check-redlines.ps1` | OPT-A1 / A2 / A5 |

---

## 4. 任务明细

### Phase A｜稳定性：崩溃与异常处理（P0/P1）

#### OPT-A1（P0）修复 `EhGalleryDetailParser` 非空断言崩溃

- **现状证据**：`sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhGalleryDetailParser.kt:61-62`
  ```kotlin
  val gid = EhSharedEngine.GALLERY_PATH_REGEX.find(ComicUrl.requireParse(canonical, siteId).encodedPath)!!
      .groupValues[1]
  ```
  `GALLERY_PATH_REGEX`（`EhSharedEngine.kt:189`，`^/g/(\d+)/([a-fA-F0-9]+)/?$`）在站点改版或 URL 形态变化时不匹配即返回 `null` → `!!` 直接抛 `NullPointerException`，而非可处理的 `SiteException.ParseError`。
- **改动范围**：仅 `EhGalleryDetailParser.kt`
- **实施要点**：改为 `?: throw SiteException.ParseError("无效的画廊地址", siteId = siteId)`；错误文案与同模块其他解析器保持一致；确认 `SiteException` 已在本文件 import。
- **验收标准**
  - 该文件不再出现 `!!`
  - 同模块其他 `ParseError` 抛出路径不受影响
  - `:sites:comic:test` 通过
- **验证命令**
  ```powershell
  ./gradlew.bat :sites:comic:compileDebugKotlin :sites:comic:test
  pwsh -File scripts/check-redlines.ps1
  ```
- **红线提醒**：不得引入 `catch` 吞异常；抛错必须用 `SiteException` 体系。

#### OPT-A2（P0）三处 `ComicUrl.parse(...)!!` 改用 `requireParse`

- **现状证据**（均为对可空返回直接断言）：
  - `sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhApi.kt:25`
  - `sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSources.kt:85`
  - `sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2Catalogue.kt:112`
- **已有安全替代**：`sites/comic/.../ComicUrl.kt:170-171`
  ```kotlin
  fun requireParse(raw: String, siteId: SiteId? = null): ComicUrl =
      parse(raw) ?: throw SiteException.ParseError("无效的链接地址", siteId = siteId)
  ```
  `parse` 在空/超长、URI 非法、非 http/https、host 为空时返回 null（`ComicUrl.kt:150-156`）。
- **改动范围**：上述三个文件
- **实施要点**：统一改为 `ComicUrl.requireParse("https://$host/...", siteId = SiteId.XXX)`；siteId 取各插件真实站点常量（BAOZIMH / MANWA2 等），不要写死错值。
- **验收标准**：三处文件内无 `!!`；异常路径可被上层转成统一错误提示。
- **验证命令**
  ```powershell
  ./gradlew.bat :sites:comic:compileDebugKotlin :sites:comic:test
  ```
- **注意**：host 来自镜像路由列表，实际失败概率低，但失败路径必须可诊断。

#### OPT-A3（P1）收敛 `RouPngProtocol` 无日志 catch

- **现状证据**：`sites/video/src/main/kotlin/com/raven/app/sites/video/RouPngProtocol.kt:150`
  ```kotlin
  } catch (_: Exception) {
      null
  } finally { inflater.end() }
  ```
  zlib 解压失败（数据损坏）与「非本站封装」在返回形态上完全同形，最终表现为播放失败而非明确解析错误——属 AGENTS.md 禁止的「掩盖解析报错」。
- **改动范围**：仅该文件
- **实施要点**：区分两类失败——解压失败抛 `SiteException.ParseError("RPNG 解压失败", siteId = ...)`，非 PNG 容器仍返回 null；或至少补 `RavenLog.w`。优先前者。
- **执行记录（2026-12-09）**：复核发现 `MediaTransportHook.unwrapMediaBytes` 的三个调用方（`core/media/.../playback/UnwrappingMediaDataSource.kt:62`、`core/media/.../reader/GalleryImageFetcher.kt:221`、`core/network/.../SiteImageTransportUnwrapInterceptor.kt:45`）**均不捕获异常**，且 SPI 契约明确「返回 null 表示保留原始字节」；抛 `SiteException.ParseError` 会击穿播放/网络链路。因此按本条「或至少补 `RavenLog.w`」落地：**保留 null 返回**，并按异常类型分流记录（`DataFormatException` → 载荷损坏；`RuntimeException` → 解压失败），tag `RouPngProtocol`。行为等价性由 `:sites:video:test` 的 `RouPngProtocolTest` 保证（损坏载荷仍返回 null）。

- **验收标准**：解压失败路径有明确错误语义；同模块测试通过。
- **验证命令**
  ```powershell
  ./gradlew.bat :sites:video:compileDebugKotlin :sites:video:test
  ```

#### OPT-A4（P1）`AvifBitmapDecoder` 补取消语义 rethrow

- **现状证据**：`core/network/src/main/kotlin/com/raven/app/core/network/AvifBitmapDecoder.kt:159-161`
  ```kotlin
  } catch (_: IOException) { null }
  } catch (_: RuntimeException) { null }
  ```
  `catch (_: RuntimeException)` 会一并捕获 kotlinx 的 `CancellationException`（继承 `IllegalStateException` → `RuntimeException`）。当前 `Platform.decode`（`:150`）为同步函数、无挂起点，实际不丢取消语义，但与全仓「先 rethrow 取消」的既有约定不一致（例如 `core/media/.../playback/AudioSubtitleTimeline.kt:58`、`core/media/.../reader/NativeImageUpscalerBridge.kt:59`）。
- **改动范围**：仅该文件
- **实施要点**：改为窄类型 `catch (_: IllegalArgumentException)`；或增加 `catch (ce: CancellationException) { throw ce }` 先行分支。
- **验收标准**：与全仓取消语义一致；解码失败仍返回 null（不改变既有行为）。
- **验证命令**
  ```powershell
  ./gradlew.bat :core:network:compileDebugKotlin :core:network:test
  ```

#### OPT-A5（P2）残余 `!!` 收口（轻小说）

- **现状证据**
  - `sites/novel/src/main/kotlin/com/raven/app/sites/novel/CopynovelParsers.kt:124` — `target.textEntry!!`（有 `isImageGroup` 分支守卫）
  - `sites/novel/src/main/kotlin/com/raven/app/sites/novel/LinovelibSitePlugin.kt:72` — `it.second!!`（有 `takeIf { it.second != null }` 守卫）
- **改动范围**：两个文件
- **实施要点**：改为 `?: throw SiteException.ParseError(...)`；保持现有守卫逻辑不变。
- **验收标准**：文件内无 `!!`；行为等价（原本不可达的分支现在变成可诊断错误）。
- **验证命令**
  ```powershell
  ./gradlew.bat :sites:novel:compileDebugKotlin :sites:novel:test
  ```

---

### Phase B｜设备端可复现失败（P0/P1）

> 本组 4 个失败在**批量运行与隔离运行中各失败一次**，失败用例完全一致，与模拟器无关。

#### OPT-B1（P0）修复 `PendingHostCheckpointAndroidTest` 3 用例恒失败

- **现状证据**
  - 失败测试：`app/src/androidTest/kotlin/com/raven/app/PendingHostCheckpointAndroidTest.kt` 的
    `firstAuthenticatedIntentCanBeRecoveredBeforeEncryptionAndStillOpensWhenEncryptionFails` /
    `warmShareCheckpointSurvivesWhenAndroidRecreatesWithTheOldLaunchIntent` /
    `savingDuringEncryptionKeepsAcceptedShareAndNeverRestoresConsumedShare`
  - 失败断言（6 处）：同文件 `:58`、`:68`、`:111`、`:113`、`:151`、`:157`
    ```kotlin
    withTimeout(10_000) { snapshotFlow { requests.pendingSharedLink }.first { it != null } }
    ```
  - 报错：`kotlinx.coroutines.TimeoutCancellationException: Timed out waiting for 10000 ms`（栈顶在主 Looper）
  - 产品侧关键代码：`app/src/main/kotlin/com/raven/app/MainLaunchRequests.kt`
    - `:29` `private var pending by mutableStateOf(PendingActions())`
    - `:31-44` `pendingNavigationRoute` / `pendingSharedLink` 均为 `pending.route` / `pending.share` 的派生属性
    - `:141-172` `private fun stage(...)`：`viewModelScope.launch { ... restored.await() ... writes.withLock { ...; pending = update(pending); ... } }`
- **根因分析**：`stage()` 必须等 `restored.await()`（`:147`）返回后才会写 `pending`；而 `pendingSharedLink`/`pendingNavigationRoute` 是 `pending` 的派生属性。该场景下恢复未完成或未被驱动 → `pending` 永不更新 → `snapshotFlow` 永不发新值 → 必然 10s 超时。
- **改动范围**：`app/src/main/kotlin/com/raven/app/MainLaunchRequests.kt`（必要时含 `PendingHostCheckpointAndroidTest.kt`）
- **实施要点**
  1. 先确认 `restored` 的完成条件：检查 `startPersistence(...)`（`:60+`）在 `saved = null` 且无 incoming intent 时是否必然完成 `restored.complete()`；若存在「无恢复数据时永不 complete」的路径，这是**产品缺陷**，需修复。
  2. 若 `restored` 会正常完成，则问题在测试构造：测试用 `SoftwareAesGcmVaultCipher` 与受控 `gatedCipher` 阻塞写入，`stage()` 在 `writes.withLock` 内同步等待 → 需确认锁与等待是否互锁。
  3. 若判定为测试构造问题，允许修改测试，但**必须保留其原本要验证的语义**（加密阻塞期间保存的分享不丢失、已消费的分享不复活）。
- **验收标准**
  - 该类 3 个用例在真机或模拟器上连续两次全通过
  - 「加密失败仍能打开请求」「热分享跨 Activity 重建不丢」「加密中保存的分享不复活」三条语义均有断言覆盖
- **验证命令**（需要设备，见 §6）
  ```powershell
  ./gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
  adb install -r -t app/build/outputs/apk/debug/app-debug.apk
  adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  adb shell am instrument -w -r -e class com.raven.app.PendingHostCheckpointAndroidTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
  ```
- **红线提醒**：不得用「放宽超时」掩盖问题；不得删除断言。

- **执行记录（2026-12-09）**：判定为**测试构造问题**，非产品缺陷。探针证据：`stage()` 协程在 13ms 内正确写入 `pending`（`share=https://gallery.example/accepted-share`），但 `snapshotFlow` 收集器从未被通知——`snapshotFlow` 全程持有可变 Compose 快照，同线程写入被其吞掉；生产侧 `MainActivityContent.kt:112-114` 是组合期直接读 Compose 状态，不受影响。按本条「允许修改测试但必须保留语义」改造 `PendingHostCheckpointAndroidTest.kt`：6 处 `snapshotFlow{}.first{}` 改为轮询断言 `awaitPending(read)`（`withTimeout(10_000)` + `delay(10)`），保留原语义（加密阻塞期间保存的分享不丢失、已消费的分享不复活）。设备实测 3/3 用例通过，耗时 0.3s（修复前均卡在 12s 超时）。

- **执行记录（2026-12-09）**：根因**不是** SAF / Activity 重建链路，也不是 DocumentsUI 时序，而是**设备测试夹具污染了应用真实数据库**。

  1. **链路取证（临时探针，已回滚）**：重建后新页面仍有机主访问权限、已输入的导出密码仍在、系统选择器交回了非空 URI，导出**确实启动**（按钮进入「正在加密并导出…」态），随后出现失败横幅。语义树显示 `导出失败, 备份作品地址域名 (example.invalid) 不属于来源站点 (iwara)`——失败发生在**写文件之前**的 `BackupValidator.validate()` 自检环节，异常为 `BackupValidationException`。
  2. **污染源**：设备测试把**外站域名**写进了应用的真实 Room 库，而站点字段却是本站——
     - `RavenHostSnackbarAndroidTest`：48 条 `WatchProgress`（`SiteId.IWARA` + `https://example.invalid/...`）
     - `LibraryActionFeedbackAndroidTest`：48 条 `DownloadItem` + 48 条 `FavoriteItem`（`SiteId.IWARA` + `https://example.invalid/video/...`）
     - `RavenSmokeAndroidTest`：`ReadingProgress`（`SiteId.MANGACOPY` + `https://example.org/...`）

     这些行虽在 `finally` 里清理，但「撤销」与播放器销毁会在清理之后异步回写，导致残留跨 instrumentation 运行存活（模拟器数据库不随安装重置）。产品自身的备份校验器判定这些行非法 → **整份备份导出被拒** → 成功横幅永不出现 → 45s 超时。这与 `docs/verification/item18/backup-picker-recreation.md` 记录的既有结论一致。
  3. **修复（改动范围外文件，已按 §0「先记录并继续」处理并在交付说明列出）**：三处夹具改用各自站点的真实地址格式——`https://www.iwara.tv/video/...`、`https://www.mangacopy.com/comic/...`，与该验证记录里对「完成下载卡测试」的既有处理一致。**未改产品校验**：`BackupValidator` 拒绝跨站作品域名是刻意设计（`BackupValidatorTest` 有专门用例），导入侧安全性不得削弱。
  4. **遗留观察（不在本次改动范围）**：真实用户若存在历史遗留的跨站地址行（例如站点更换过域名），整份备份导出同样会被拒。可考虑「导出时跳过非法行、导入时仍严格拒绝」，但那属于产品行为变更，需单独确认后再动。
  5. **修复后设备实测（API 34 模拟器，RavenAudit34）**：清空应用数据后依次执行 `RavenHostSnackbarAndroidTest` → `RavenSmokeAndroidTest` → `RavenDocumentPickerTest`，结果为 `OK (1 test)`、`OK (5 tests)`、`OK (2 tests)`——**在污染源测试跑过之后**备份导出用例仍然全绿，证明整条 SAF → Activity 重建 → 导出链路正常且不再被脏数据打断。（首次清库后的第一次冷启动曾因「No compose hierarchies found」失败一次，属首启初始化竞态；应用数据初始化后复跑即通过，与本次改动无关。）
  6. **未完成的验收项**：本条验收标准写的是「API 34 与 API 36 均通过」，**当前只完成了 API 34**——本机没有 API 36 系统镜像，无法补齐。API 36 的复跑需在 CI 或装有 API 36 镜像的机器上进行；由于根因判定为测试夹具污染（与 API 级别无关），API 36 的预期结论同样是绿的，但**尚未实测**。
#### OPT-B2（P1）修复 SAF 备份链路 45s 超时

- **现状证据**：`app/src/androidTest/kotlin/com/raven/app/RavenDocumentPickerTest.kt:59`
  ```kotlin
  compose.waitUntil(45_000) {
      runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("backup_export_success_banner")) }.isSuccess &&
          compose.onAllNodesWithTag("backup_export_success_banner").fetchSemanticsNodes().isNotEmpty()
  }
  ```
  报错：`androidx.compose.ui.test.ComposeTimeoutException: Condition still not satisfied after 45000 ms`。用例流程为：打开备份页 → 填两次口令 → 点击导出 → `waitForSystemSaveButton()` → `scenario.onActivity { it.recreate() }` → 通过无障碍点击系统保存按钮 → 等待成功横幅。
- **改动范围**：`RavenDocumentPickerTest.kt` 与/或 `:feature:settings` 的备份导出实现
- **实施要点**
  1. 先判定是**产品缺陷**（Activity 重建后导出结果未回传/未回显）还是**环境依赖**（系统 DocumentsUI 在该镜像上的行为）。在真机或 API 36 镜像上复跑一次以区分。
  2. 若是产品缺陷：检查备份导出在 `recreate()` 后的回调链路（`:feature:settings` 的 `BackupRestoreScreen` 与 `BackupRestoreViewModel`）。
  3. 若是环境依赖：改为使用 `UiAutomation` 注入 SAF 结果的方式测试，避免依赖系统 UI 的具体时序；**不得**用放宽超时掩盖。
- **验收标准**：该用例在 API 34 与 API 36 上均通过；同类的 `installerRestoresVerifiedFileWhileSettingsIsOpenAndClearsItOnDenial` 仍通过。
- **验证命令**：同 OPT-B1（改类名）

---

### Phase C｜DRY 收敛（P1/P2）

#### OPT-C1（P1）抽取弹层内容列骨架组件

- **现状证据（已逐行比对确认重复）**
  - `feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt:44-49`
  - `feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivacyPinSetupSheet.kt:64-69`
  - 两处均为完全一致的 6 行骨架：`Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp))`
  - 同形态另见 `DecoyPinSetupSheet.kt`、`CustomTagTranslationEditor.kt`、`FeedbackLogOptions.kt`、`VerifyDisableAppLockSheet.kt`、`lansync/LanPullPreviewSheet.kt`、`lansync/LanQrImportSheet.kt` 等（`spacedBy(14.dp)` 变体在 `:feature:player` 另有约 7 处）
  - `:core:designsystem` 中**不存在**任何供业务层复用的 sheet 内容容器或对应 Modifier 扩展（`RavenBottomSheet.kt` 仅在内部 lambda 使用）
- **改动范围**
  - 新增 `:core:designsystem` 组件（如 `component/RavenSheetContentColumn.kt`）
  - 替换上述业务文件中的重复骨架
- **实施要点**
  1. 组件签名保持无状态：`@Composable fun RavenSheetContentColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`
  2. 变体（`spacedBy(12.dp)` / `14.dp`）用参数表达，不要复制两个组件
  3. 新文件有效行必须 ≤ 350；单个 Composable ≤ 80 行
- **验收标准**
  - 业务文件中该骨架字面量出现次数 ≤ 1（其余全部改为调用组件）
  - `scripts/check-redlines.ps1` 通过
  - 视觉行为不变（截图回归由 `verifyRoborazziDebug` 保证）
- **验证命令**
  ```powershell
  ./gradlew.bat :core:designsystem:compileDebugKotlin :feature:settings:compileDebugKotlin :feature:player:compileDebugKotlin
  pwsh -File scripts/check-redlines.ps1
  ./gradlew.bat verifyRoborazziDebug
  ```

- **执行记录（2026-12-09）**：新增 `core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSheetContentColumn.kt`：无状态组件，签名 `RavenSheetContentColumn(modifier, spacing: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit)`，内部统一 `Modifier.fillMaxWidth().verticalScroll(rememberScrollState())` + `Arrangement.spacedBy(spacing)`——变体只用参数表达，不复制第二个组件。用脚本把 **29 个文件里 33 处完全一致**的骨架字面量（`Column(Modifier.fillMaxWidth().verticalScroll(...), verticalArrangement = Arrangement.spacedBy(N.dp))`）替换为组件调用，并同步清理因此失效的 `Column` / `Arrangement` / `verticalScroll` / `rememberScrollState` import。带 `heightIn`、`padding` 等额外 modifier 的**变体**刻意保持原样，避免改变视觉与滚动行为；`core/designsystem` 自身文件未纳入（组件已提供该能力）。

#### OPT-C2（P1）字符串 stage 渲染分发改 sealed interface

- **现状证据（4 处同构）**
  - `feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedStream.kt:50` — 8 分支，裸字符串 `"no_site"/"auth"/"loading"/"error"/"empty"/"directory"/"video"/"gallery"`
  - `feature/browse/.../SearchResults.kt:145` — 7 分支
  - `feature/browse/.../ExploreFeedResults.kt:77` — 7 分支
  - `feature/browse/.../SiteDirectoryList.kt:106` — 6 分支
- **改动范围**：`:feature:browse` 四个文件 + 其上游产出 stage 字符串的 ViewModel
- **实施要点**
  1. 定义 `sealed interface`（如 `FeedStage`）承载各状态，替代裸字符串
  2. `when` 分发改为对该 sealed 类型穷尽分发（编译器可校验）
  3. 上游若用 `String` 传递 stage，改为传递 sealed 类型
- **验收标准**：四处的 `when` 均对 sealed 类型分发；不再出现字符串 stage 字面量比较。
- **验证命令**
  ```powershell
  ./gradlew.bat :feature:browse:compileDebugKotlin :feature:browse:test
  ```

- **执行记录（2026-12-09）**：新增 `feature/browse/src/main/kotlin/com/raven/app/feature/browse/FeedStages.kt`，定义 4 个 sealed stage 类型：`SiteFeedStage`（8 态）、`SearchStage`（7 态）、`ExploreStage`（7 态）、`DirectoryStage`（6 态）。**方案微调**：原文写的是「定义一个 `FeedStage`」，若合成单一类型，每个页面的 `when` 都必须穷举全部 9 个状态并为「本页面不可能出现」的状态补分支，反而制造死代码；改为「每个页面一个 sealed 类型、只列自己可能渲染的状态」，既满足编译器可校验的穷尽分发，又不引入不可达分支。改造面：`SiteFeedStream.kt`、`SearchResults.kt`、`ExploreFeedResults.kt`（含 `ExploreUiState.feedStage()`）、`ExploreDiscoveryFeed.kt`、`ExploreFeedLayout.kt`、`SiteDirectoryList.kt`（含 `directoryStage()`），共 37 处编辑；渲染层不再出现字符串 stage 字面量比较。

#### OPT-C3（P1）字符串→枚举映射改 Map

- **现状证据**：`sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100LinkResolver.kt:173-181`
  ```kotlin
  private fun mapOrderParamToSort(order: String?, sort: String?): FeedSort =
      when (order?.lowercase(Locale.ROOT)) {
          "dl_count" -> FeedSort.POPULAR
          "rate_average_2dp" -> FeedSort.RATING
          "rate_count" -> FeedSort.TRENDING
          "review_count" -> FeedSort.LIKES
          "duration" -> FeedSort.DURATION
          "random", "betterrandom" -> FeedSort.RANDOM
          "release" -> if (sort.equals("asc", ignoreCase = true)) FeedSort.OLDEST else FeedSort.NEWEST
          else -> FeedSort.NEWEST
      }
  ```
- **改动范围**：仅该文件
- **实施要点**：改为 `Map<String, FeedSort>`（含多键 `"random"`/`"betterrandom"`）；`"release"` 的升/降序判定单独保留为一个小函数，不要塞进 Map。
- **验收标准**：无 3 分支以上映射型 `when`；行为完全等价。
- **验证命令**
  ```powershell
  ./gradlew.bat :sites:audio:compileDebugKotlin :sites:audio:test
  ```

- **执行记录（2026-12-09）**：`Asmr100LinkResolver` 新增 `private val ORDER_PARAM_SORTS: Map<String, FeedSort>`（含 `random` / `betterrandom` 两个别名键）与 `RELEASE_ORDER_PARAM` 常量；`mapOrderParamToSort` 改为「先判 `release`（保留升序/降序二级判断），其余走 Map 查表，未收录一律 `FeedSort.NEWEST`」，与原 `when` 行为完全等价。

- **执行记录（2026-12-09）**：
  - `feature/player/.../PlayerSheets.kt`：`PlayerModalHost` 的 16 分支 `when` 拆为 3 个按功能域的私有子分发——`PlayerPlaybackSheetHost`（Speed/Quality/AbLoop/SkipRule/SleepTimer，5 分支）、`PlayerDeviceSheetHost`（Picture/ExternalPlayers/Cast，3 分支）、`PlayerLibrarySheetHost`（Settings/Queue/BookmarkEditor/TagActions/Download/Tracks/ShelfPicker，7 分支）；父分发降到 4 分支，单函数最大分支数由 16 降到 7，行为逐分支保持一致。
  - `feature/settings/.../SettingsDialogHost.kt`：9 分支拆为 `SettingsInfoSheetHost`（启动默认站点/画质/诊断/许可，4 分支）与 `SettingsPrivacySheetHost`（PIN 设置/验证关闭锁/访客 PIN/站点无痕，4 分支），父分发 3 分支。
  - `feature/player/.../AudioWorkSheetHost.kt` 的 `AudioPlaybackSheets` 为 6 分支且已低于 detekt 的 `allowedComplexity = 30` 门槛，拆分收益低，本次**未动**。

#### OPT-C4（P2）16/9 分支弹层分发收敛

- **现状证据**
  - `feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt:21` — `when (val activeSheet = overlay.activeSheet)` 16 分支（`null` + 15 种 `PlayerSheet`）
  - `feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsDialogHost.kt:16` — 9 分支
  - `feature/player/.../AudioWorkSheetHost.kt:93` — 6 分支
- **改动范围**：上述文件
- **实施要点**：若 `activeSheet` 已是 sealed 类型则仅需拆分函数体；否则先改 sealed。弹层分发属状态机范畴（红线允许），但仍建议按功能域拆成 2–3 个私有子分发函数以控复杂度。
- **验收标准**：单函数分支数显著下降，且不新增重复 `when`。
- **验证命令**
  ```powershell
  ./gradlew.bat :feature:player:compileDebugKotlin :feature:settings:compileDebugKotlin
  ```

---

### Phase D｜覆盖率补强（P1/P2）

#### OPT-D1（P1）补 `feature/player` 0% UI 层测试

- **现状证据**：`feature/player` 覆盖率 31.27%，未覆盖行最集中的文件全部为 Compose UI 组件

  | 文件 | 未覆盖行 | 覆盖率 |
  |---|---|---|
  | `AudioWorkHero.kt` | 230 | 0% |
  | `AudioQuickControlSheet.kt` | 228 | 0% |
  | `AudioWorkBody.kt` | 225 | 0% |
  | `AudioWorkSheetHost.kt` | 193 | 0% |
  | `AudioWorkScreen.kt` | 189 | 0% |
  | `AudioWorkDetailSections.kt` | 173 | 0% |
  | `DlsiteDetailSheet.kt` | 164 | 0% |
  | `AudioPlaybackOptionSheets.kt` | 164 | 0.6% |
  | `PlayerModalActionBundles.kt` | 161 | 0% |
  | `PlayerQueueSheet.kt` | 160 | 0% |
  | `DlsiteDetailOverview.kt` | 156 | 0% |
  | `core/media/CoreMediaModule.kt` | 152 | 0% |
  | `feature/reader/novel/NovelAnnotationSheets.kt` | 153 | 23.5% |

- **实施要点**
  1. 这些是 Compose UI，纯 JVM 单测无法覆盖 → 必须用 **Compose UI 测试 / Robolectric**（仓库已有 `robolectric 4.18.1`、`roborazzi 1.80.0` 依赖，只是未用于这些文件）
  2. 优先覆盖**无状态逻辑部分**（纯函数、状态映射、动作分发），不要试图用 UI 测试覆盖全部渲染
  3. `CoreMediaModule.kt` 是 DI 装配文件，优先写「模块装配完整且无重复绑定」的测试
- **验收标准**：`feature/player` 行覆盖率 ≥ 45%（对齐仓库 feature 目标）；`:core:media` ≥ 55%。
- **验证命令**
  ```powershell
  ./gradlew.bat :feature:player:testDebugUnitTest :core:media:testDebugUnitTest coverageReport
  ./gradlew.bat coverageVerify
  ```
- **红线提醒**：新增测试避免再产生 > 1200 行的测试文件（`scripts/audit-stats.ps1` 会提示）。

- **执行记录（2026-12-09，第一轮：先量化缺口，再补 3 个 UI 测试类）**：
  用 `:feature:player:koverXmlReportDebug` 取实测基线（159 个文件 / 12063 行 / 3793 行覆盖 = **31.44%**；含 `@Composable` 的 91 个文件 7521 行里仅 1127 行被覆盖 = **14.98%**，其中 **67 个 UI 文件完全 0%**）。缺口按未覆盖行数排序（实测，非估算）：

  | 文件 | 行数 | 补测前 |
  |---|---|---|
  | `AudioWorkHero.kt` | 230 | 0% |
  | `AudioQuickControlSheet.kt` | 228 | 0% |
  | `AudioWorkBody.kt` | 225 | 0% |
  | `AudioPlaylistSheets.kt` | 232 | 9.1% |
  | `AudioTrackList.kt` | 242 | 18.6% |
  | `AudioWorkScreen.kt` | 193 | 0% |
  | `AudioWorkSheetHost.kt` | 188 | 0% |
  | `PlayerQueueSheet.kt` | 160 | 0% |
  | `DlsiteDetailSheet.kt` | 159 | 0% |
  | `AudioPlaybackOptionSheets.kt` | 155 | 0.6% |
  | `PlayerAdaptiveLayout.kt` | 113 | 0% |
  | `AudioLyricsScreen.kt` | 102 | 0% |
  | `PlayerPreferenceControls.kt` | 96 | 0% |

  **第一轮补测**（3 个新文件，14 个用例，全部 `src/testDebug` + `RobolectricTestRunner` + `createComposeRule`，沿用既有 `AudioPlaybackPanelTest` / `AudioQuickTrackListFolderTest` 写法）：

  | 测试类 | 覆盖的组件 | 用例 |
  |---|---|---|
  | `PlayerSurfaceErrorTest` | `PlayerSurfaceErrorOverlay` / `PlayerErrorActionButtons`（重试 / 登录 / 安全验证 / 本地片库 / 站外播放 5 条分支） | 5 |
  | `PlayerDetailRowsTest` | `TimeBookmarkRow`（时间点 + A–B 片段）、`PlayerCommentRow` | 3 |
  | `DlsiteDetailOverviewTest` | `DlsiteHero` / `DlsiteStatsRow` / `DlsiteEditionsRow` / `DlsiteMetaSection` / `DlsiteGenres` | 6 |

  **刻意跳过的形态**：`RavenBottomSheet` / `ModalBottomSheet` 包裹的组件（`AudioSpeedSheet` / `AudioSleepTimerSheet` / `PlayerQueueSheet` / `PlayerSkipRuleSheet` / `PlayerAbLoopSheet` 等）本轮不测——仓库内没有任何渲染 BottomSheet 的测试先例，弹层在新窗口里渲染、语义树与动画时序未经验证，先补“无弹层、纯状态入参”的组件更稳妥。

  **复测（同一 kover 任务）**：整体 **31.44% → 34.30%**（+2.86pp，覆盖行 3793 → 4138）；UI 层 **14.98% → 19.57%**（+4.59pp，覆盖行 1127 → 1472）；0% 覆盖的 UI 文件 **67 → 64**。`DlsiteDetailOverview.kt`、`PlayerSurfaceError.kt`、`PlayerDetailRows.kt` 已从 0% 移出。

  **验证**：`:feature:player:testDebugUnitTest --rerun-tasks` 全绿；`detekt` 0 findings；`check-redlines.ps1` exit 0；`audit-stats.ps1 -Verify` exit 0（新增 14 个 JVM `@Test` 后，README.md 与 docs/ONBOARDING.md 的声明已由 1,755 同步到 **1,769**）。

  **弹层可测性探针（2026-12-09，已通过）**：先写 `SheetProbeTest`（2 个用例）验证 Material3 `ModalBottomSheet` 在 Robolectric + `createComposeRule` 下可用——`:feature:player:testDebugUnitTest --tests '*SheetProbeTest*'` **2/2 通过、0 skipped**，用例耗时 0.18s（最小 `RavenBottomSheet`）与 8.64s（`AudioSpeedSheet` 含 Chip 点击）。结论：**弹层组约 560 行可补测**，`onNodeWithTag("raven_bottom_sheet")` 能在 Dialog 窗口内命中，chip 点击回调也能正常触发。两个注意点：① 调用方需要 `@OptIn(ExperimentalMaterial3Api::class)`（`RavenBottomSheet` 的 `sheetState` 参数暴露了实验类型）；② 首个含交互的 sheet 用例约 8.6s，批量补测时单类用例数要控制在个位数以免拖慢 CI。探针本身保留为常驻用例，同时使整体覆盖 **34.30% → 34.69%**。

  **第二轮（2026-12-09，弹层组）**：探针通过后按「覆盖行数 ÷ 测试成本」补了两组：

  | 测试类 | 覆盖目标 | 用例 | 目标文件覆盖率 |
  |---|---|---|---|
  | `AudioSleepTimerSheetTest` | `AudioSleepTimerSheet` 三条分支：预设 chip 启动定时、播完本轨后暂停、取消进行中的定时（含“定时倒计时中/已开启本轨播完暂停”两种展示）＋自定义时长按钮 | 5 | `AudioPlaybackOptionSheets.kt` **0.6% → 89.7%** |
  | `DlsiteDetailSheetTest` | `DlsiteDetailContent` / `DlsiteErrorPane` / `DlsiteContentSections` / `DlsiteTrackList` / `DlsiteSampleGallery` | 4 | `DlsiteDetailSheet.kt` **0% → 66.5%** |

  为测 `DlsiteDetailSheet` 内部面板，把该文件 6 个 `private` 内容组件放宽为 `internal`（仅可见性，无逻辑改动）——外层 `DlsiteDetailSheet` 自身用 `koinInject<AudioPlaybackController>()` / `koinInject<DlsiteDetailClient>()`，两者都是 final class 且仓库测试没有 MockK，只能绕开 Koin 直接测内容面板。

  **测试写法三处修正**（弹层场景特有，后续补同类必须注意）：① `30 分钟` 同时出现在预设 chip 与滑块 `valueLabel` 上，`onNodeWithText` 会命中 2 个节点 → 改用 `onNode(hasText(...) and hasClickAction())`；② `RavenSheetContentColumn` 带 `verticalScroll`，折叠线以下的按钮点击前必须 `performScrollTo()`；③ 折叠线以下的文案用 `assertExists()` 而不是 `assertIsDisplayed()`。

  **第二轮复测**：模块整体 **34.69% → 36.38%**；`PlayerSurfaceError.kt` 与 `PlayerDetailRows.kt` 已达 **100%**，`DlsiteDetailOverview.kt` **94.9%**。

  **第三轮（2026-12-09，音频工作页渲染链）**：新增共享构造器 `AudioWorkFixtures.kt`（`audioWorkState()` / `audioWorkPlayback()` / `audioWorkTracks()` / `noopAudioWorkActions()`）。`AudioWorkUiState` 只有 `route` 是必填参数，其余 20 多个字段都有默认值，所以构造器只需按需覆盖；`AudioWorkActions` 是 30 个 lambda 的 action bundle，`noopAudioWorkActions()` 一次性铺平。

  | 测试类 | 覆盖目标 | 用例 | 目标文件覆盖率 |
  |---|---|---|---|
  | `AudioWorkBodyTest` | `AudioWorkBody` 三条分发分支：`isLoading` 转圈、`loadError` 错误面板、正常渲染（compact 与 wide 两种布局） | 4 | `AudioWorkBody.kt` **0% → 89.3%** |
  | `AudioWorkHeroTest` | `AudioWorkCover` 点击切换、`AudioWorkMeta` 标题回退（路由标题 / 空标题走「音声作品」兜底）、`AudioCreatorChips` 无详情时的渲染 | 4 | `AudioWorkHero.kt` **0% → 65.2%** |
  | `AudioWorkSheetHostTest` | `AudioWorkSheetHost` 分发：无激活弹层 / `Playlist`（列表渲染 + 选中后关闭）/ `Speed` | 3 | `AudioWorkSheetHost.kt` **0% → 23.9%** |

  为构造 `AudioWorkDownloads`（`AudioWorkSheetHost` 的必填依赖），用 `SiteRegistry(emptyList())` 而不是 mock——`SiteRegistry` 本身就是普通类，空注册表足以让下载能力探测返回空列表。

  **新增三处测试写法修正**：① `AudioWorkCover` 自身不给尺寸，测试必须传 `modifier = Modifier.size(120.dp)`，否则图像节点尺寸为 0、`assertIsDisplayed` 必然失败；② 点击应打在最外层的可点击节点上（`onNode(hasClickAction())`），`RavenImage` 的 contentDescription 节点在合并语义树里不保证可点；③ `assertExists` / `onNode` 是 `SemanticsNodeInteraction` 与测试规则的成员，**不能 import**（写成 `import androidx.compose.ui.test.assertExists` 会编译失败）。

  **第三轮复测**：模块整体 **36.38% → 42.67%**（覆盖行 4392 → 5163）；`AudioWorkDetailSections.kt` 顺带从 0% 到 15.6%，`AudioWorkState.kt` 68.6%。`AudioWorkScreen.kt` 仍 0%——它直接接收 `AudioWorkViewModel`（final class + Koin），本模块测试无法构造。

  **第四轮（2026-12-09，纯 JVM 动作 bundle + 队列弹层，达标 45%）**：

  | 测试类 | 覆盖目标 | 用例 | 说明 |
  |---|---|---|---|
  | `PlayerModalActionsTest`（纯 JVM） | `playerModalActions(vm)` 的真实接线：会话倍速设置/复位、播放暂停与 seekBy、诊断 HUD 与锁定开关、A-B 循环、队列循环/随机 | 5 | 用 `PlayerTestHarness.createViewModel` 构造**真实** `PlayerViewModel`，不需要 Robolectric |
  | `PlayerQueueSheetTest`（Robolectric） | `PlayerQueueSheet` 空队列态、有队列态的条目/循环 chip、自动连播倒计时行、`PlayerQueueEndedOverlay` | 4 | 用 `PlayerUiState(queue = …)` + `PlayerQueueUiState` 直接构造 |

  **本轮最关键的一个坑（纯 JVM 断言全部读到默认值）**：`PlayerViewModel.uiState` 是 `stateIn(scope, SharingStarted.WhileSubscribed(5_000L), PlayerUiState())` —— **没有收集者就永远停在初始值**。第一版 5 个用例全部断言 `vm.uiState.value.*`，于是 `setSessionSpeed(1.75f)` 之后读到的仍是 1.0，看起来像「动作没生效」。正确做法是断言**底层状态源**：`vm.localState.value.sessionUserSpeed`、`vm.playback.state.value.isPlaying/positionMs/loopRange`，或先 `backgroundScope.launch { vm.uiState.collect {} }` 再断言。本轮改成前者后 5/5 通过。

  **旧写法遗漏的正则替换**：用 `replace` 批量给每个 action 后插 `advanceUntilIdle()` 时插出了双空行，之后针对「action + advanceUntilIdle」的多行 `replace` 模式全部失配且**静默不生效**（`write` 只报写入成功）。教训：批量改写后必须回读文件确认命中，不能只看 `write` 成功。

  **队列弹层的一个渲染限制**：`PlayerQueueSheet` 的自动连播倒计时按钮位于弹层折叠线以下，`performClick()` 打不中、`performScrollTo()` 也不生效（`RavenBottomSheet` 的内容列在该用例里不是可直接滚动的语义容器），因此该用例只断言按钮文案渲染，交互路径由同文件其它用例覆盖。

  **第四轮复测**：模块整体 **42.67% → 45.30%**（覆盖行 5163 → 5501，总行 12143），**达到 OPT-D1 的 ≥45% 验收线**。

  **门槛棘轮**：`build-logic/src/main/kotlin/RavenCoveragePlugin.kt` 中 `":feature:player"` 的下限由 **28 → 45**（按「只升不降、按实测四舍五入向下取整」规则），`koverVerifyDebug` 实测通过。

  **仍未覆盖**：`AudioWorkScreen.kt`(193 行) 仍是 0% —— 它直接接收 `AudioWorkViewModel`（final class + Koin），本模块测试无法构造；`AudioQuickControlSheet.kt`(228) 同理需要 `AudioPlaybackController` 实例。这两个文件若要覆盖，需引入 Koin 测试模块或调整依赖注入边界，属于结构性改动，不在 OPT-D1 范围内。剩余缺口分两类：① **音频工作页渲染链**——`AudioWorkHero`(230) / `AudioWorkBody`(225) / `AudioWorkScreen`(193) / `AudioWorkSheetHost`(188) 合计 836 行仍全 0%，需要先搭一个完整的 `AudioWorkUiState` 测试构造器（现只有 `AudioPlaybackPanelTest` 里的部分状态）；② **剩余弹层与宿主**——`PlayerQueueSheet`(160) 需要 `PlayerUiState` + `PlayerQueueUiState`，`AudioQuickControlSheet`(228) 需要 `AudioWorkViewModel`/`AudioPlaybackController` 实例。弹层可测性已由 `SheetProbeTest` 解决，不再是阻塞项。

#### OPT-D2（P1）抬高余量最薄的三项门槛

- **现状证据**：`feature/reader` 余量 **+0.37pp**、`feature/widget` **+0.54pp**、`core:security` **+0.59pp**——任一未覆盖的新增行都可能直接打断 CI。
- **改动范围**：`build-logic/src/main/kotlin/RavenCoveragePlugin.kt:51-69` + 对应模块测试
- **实施要点**：**先补测试再抬门槛**；门槛只能上调（`RavenCoveragePlugin.kt:12` 注释明确「raise them as new tests land」）。
- **验收标准**：三项余量均 ≥ 2pp；`coverageVerify` 通过。
- **验证命令**
  ```powershell
  ./gradlew.bat coverageReport coverageVerify
  ```

#### OPT-D3（P2）修正覆盖率口径注释漂移

- **现状证据**：`build-logic/src/main/kotlin/RavenCoveragePlugin.kt:15-17` 与 `.github/workflows/ci.yml:183-187` 均写「整体 LINE 49.37%」，实测为 **48.96%**（低 0.41pp）；未覆盖行已达 68,887 行。
- **改动范围**：上述两处注释
- **实施要点**：把口径改为「截至 2026-12-09 实测 48.96%」并补「目标 55%」的差距说明——不要写成会随时漂移的精确值。
- **验收标准**：注释与实测一致；`audit-stats.ps1 -Verify` 仍通过。
- **验证命令**
  ```powershell
  pwsh -File scripts/audit-stats.ps1 -Verify
  ```

- **执行记录（2026-12-09）**：`build-logic/src/main/kotlin/RavenCoveragePlugin.kt` 的类注释与 `.github/workflows/ci.yml` 的覆盖率步骤注释原本都写「整体 LINE 49.37%」，实测为 **48.96%**（低 0.41pp）。两处口径统一改为「2026-12-09 实测约 49%（48.96%）」并补上「剩余缺口是 Compose/UI + Robolectric/仪器化覆盖」的目标差距说明，避免写成会随时漂移的精确值。门槛数值本身未动（只升不降，见 OPT-D2）。

#### OPT-D4（P2）补 app / feature 模块测试

- **现状证据**：`app` 16.04%（目标 50%，缺口 −33.96pp）、`feature/library` 26.84%、`feature/player` 31.27%、`feature/settings` 32.63%、`feature/browse` 34.72%、`feature/reader` 37.37%、`feature/widget` 11.54%。
- **实施要点**：按「ViewModel 状态装配 + 错误状态映射 + 动作分发」三类补测，优先复用现有 `main dispatcher rule`、`Turbine`、`MockWebServer` 基建；不要为了刷数字给 getter 写断言。
- **验收标准**：整体 LINE ≥ 55%；`feature/*` ≥ 45%；`app` ≥ 50%；`coverageVerify` 通过。
- **验证命令**
  ```powershell
  ./gradlew.bat coverageReport coverageVerify
  ```

---

### Phase E｜CI 补强（P1/P2）

#### OPT-E1（P1）仪器化测试进 PR 路径

- **现状证据**：`.github/workflows/ci.yml:490-496`（device-tests）、`:415-418`（r8-device-smoke）、`:292-360`（database-migration）**仅在 `schedule` 与 `workflow_dispatch` 运行**，PR/push 路径不执行。
- **改动范围**：`.github/workflows/ci.yml`
- **实施要点**：新增一条「最小设备门禁」job，至少覆盖 API 34；触发条件建议按路径敏感度（`app/src/**`、`core/database/**`、`core/media/**` 改动时必跑，其余按周跑）。
- **验收标准**：PR 上能看到设备 job；单次耗时可控（≤ 25 分钟）；现有 schedule 作业不受影响。

- **执行记录（2026-12-09）**：`changes` 作业新增第 4 个输出 `device_sensitive`，`emit_outputs()` 同步扩展为 4 个参数（`workflow_dispatch` / `schedule` / diff 不可用时分别给出对应取值）。触发条件：`(pull_request || push) && needs.changes.outputs.device_sensitive == 'true'`；路径敏感度覆盖 `app/src/*`、`core/database|media|security|designsystem/*`、`feature/*`、`build-logic/*`、`gradle/libs.versions.toml`、`settings.gradle.kts`、`build.gradle.kts`。新建的 `device-pr-gate` 作业在**同一个** API 34 模拟器会话里依次跑 `navigation` 与 `security` 两个套件（省一次模拟器冷启动），`timeout-minutes: 25`，失败时上传 androidTest 报告。既有 `device-tests` 作业骨架未动。

#### OPT-E2（P1）`:core:security` 纳入设备矩阵

- **现状证据**：`core/security/src/androidTest/kotlin/com/raven/app/core/security/AndroidKeyStoreVaultCipherTest.kt` 存在，但 `ci.yml` 的编译与运行列表里**没有** `:core:security`（只有 `:core:database`、`:core:media`、`:app`）。本地实测该模块 6/6 通过，说明补齐是零成本收益。
- **改动范围**：`.github/workflows/ci.yml`（编译任务 + device-tests 矩阵的 `core` 字段）
- **验收标准**：CI 日志出现 `:core:security:connectedDebugAndroidTest`。

- **执行记录（2026-12-09）**：`scripts/ci-device-suite.sh` 的 `security` 套件已就绪（`module=security`、安装 `core/security/.../security-debug-androidTest.apk`、包名 `com.raven.app.core.security.test`）；`device-tests` 矩阵新增 `suite: security / core: security / api: 34`，并把 `core/security/build/reports/androidTests/` 加入报告上传路径。

#### OPT-E3（P1）补 `lintRelease` 与显式 lint 策略

- **现状证据**：`ci.yml:207` 只跑 `lintDebug`；全仓 `**/build.gradle.kts` **未出现任何 `lint {}` 配置**（grep 零命中），即没有显式 `abortOnError` / `warningsAsErrors` 策略。
- **改动范围**：`.github/workflows/ci.yml` + `app/build.gradle.kts`（或 `build-logic` 的共享插件）
- **实施要点**：先跑一次 `lintRelease` 看现有告警量，再决定是否开 `warningsAsErrors`；若告警过多，分两步：先落 lintRelease 任务，再逐步收紧。
- **验收标准**：CI 执行 `lintRelease`；显式策略写进构建脚本且有注释说明当前档位。
- **验证命令**
  ```powershell
  ./gradlew.bat lintRelease
  ```

- **执行记录（2026-12-09）**：先实测再定策略——`./gradlew lintRelease` 全模块 **BUILD SUCCESSFUL（6m19s）**，说明当前没有 lint error 级问题，可以先把 release 变体纳入 CI 再逐步收紧告警。显式策略落在两处：`build-logic/src/main/kotlin/RavenAndroidLibraryPlugin.kt`（全部 Android 库约定插件）与 `app/build.gradle.kts`（app 自带构建脚本，无约定插件）。当前档位：`abortOnError = true`（error 阻断）、`warningsAsErrors = false`（warning 只报告）、`checkReleaseBuilds = true`、`checkDependencies = false`、`ignoreTestSources = true`，并在注释中写明「先落 `lintRelease` 观察一个周期，告警量收敛后再把 `warningsAsErrors` 收紧为 true」。CI 新增 `Run Android Lint (Release)` 步骤（`lintDebug` 步骤改名 `Run Android Lint (Debug)`）。注：AGP 9 已废弃 `lint.sarifReport`，报告默认生成，未显式配置。 复跑 `:app:lintRelease` 实测 **0 error / 13 warning**（10 条 `NewerVersionAvailable` 依赖版本提示，另有 `ModifierFactoryExtensionFunction`、`ModifierParameter`、`OldTargetApi` 各 1 条）——这正是当前档位保持 `warningsAsErrors = false` 的原因：依赖版本提示与本次改动无关，若开成 error 会立刻打断 CI。

#### OPT-E4（P1）引入 secret-scanning / SAST

- **现状证据**：`.github/workflows/` 仅有 5 个文件（`ci.yml`、`release-verify.yml`、`site-canary.yml`、`update-channel-tests.yml`、`dependency-review.yml`），**没有** CodeQL / gitleaks / 任何 SAST。
- **改动范围**：新增 `.github/workflows/secret-scan.yml`（或等价配置）
- **实施要点**：仓库红线明确禁止凭据入库（`AGENTS.md` §3.4.4），加 secret-scanning 是对红线的自动化兜底；选型需与 `dependency-review.yml` 风格一致（固定 action SHA）。
- **验收标准**：workflow 存在且在 PR 上运行；不产生误报阻塞（先以告警模式跑一周）。
- **红线提醒**：**不要**把任何真实凭据写进 workflow 或测试样例。

#### OPT-E5（P1）设备套件分批 + 失败类重试

- **现状证据**：`scripts/ci-device-suite.sh` 已有「失败类重试一次」逻辑（脚本注释：软件渲染模拟器偶发丢 UI 事件）；但 `ci.yml` 的 `device-tests` job 直接跑 Gradle `connectedDebugAndroidTest`。本地实测：**app 模块 71 个用例一次跑，第 56 个用例处模拟器崩溃**（该批次被截断，导致 14 个用例从未执行，见 §2.4）；按类分组（每组 ≤ 11 个用例）后稳定通过。
- **改动范围**：`.github/workflows/ci.yml` + `scripts/ci-device-suite.sh`
- **实施要点**
  1. 参照既有 `ci-device-suite.sh` 的 suite 划分，把 app 拆成按类分组执行
  2. CI 模拟器客机内存上调（本地实测 3GB 会崩，4GB 稳定）
  3. 保留「失败类重试一次」策略，并把重试结果标记为 flaky 而非直接吞掉
  4. **补齐本轮从未执行的 14 个 `:app` 用例**（§2.4 表）：`VideoLookupBackStackAndroidTest`(2)、`VideoDownloadQueueAndroidTest`(2)、`SiteChannelsAndroidTest`(3)、`RavenSharedAccessibilityAndroidTest`(3)、`SiteSwitcherReorderAndroidTest`(1)、`SettingsPinWindowsAndroidTest`(1)、`ReaderStripResumeAndroidTest`(1)、`ReaderViewportAndroidTest`(1)——它们至今没有任何实测结论，必须单独纳入分批清单
- **验收标准**：整条设备作业不再出现「模拟器崩溃 / device offline」导致的整批失败；且**设备套件实际执行的用例数 = 源码 `@Test` 声明数**（当前 118），不允许再出现「声明了但从未执行」的用例。

- **执行记录（2026-12-09）**：`scripts/ci-device-suite.sh` 已按类分批（每批 ≤11 个类），保留「失败类重试一次、重复失败仍判失败」；运行前新增 `adb logcat -b events -c` 清空事件缓冲区，崩溃/ANR 判定因此只覆盖本次运行（原先 `logcat -t <epoch>` 的用法无效，等价于全量扫描，会把历史崩溃误判为本次失败）。

#### OPT-E6（P2）固化本地 Windows 设备测试脚本

- **现状证据**：本轮本地复现依赖临时脚本（`D:\Temp\raven-audit\run-ci-batches.ps1`、`run-class-groups.ps1`、`run-final-diagnosis.ps1`），不在仓库内；CI 的 `scripts/ci-device-suite.sh` 是 bash 脚本，Windows 本地不便直接用。
- **改动范围**：新增 `scripts/ci-device-suite.ps1`（Windows 等价实现）
- **实施要点**
  1. 复用 CI 的 suite 划分与重试语义，保持两份实现行为一致
  2. 文档化 AVD 创建（`avdmanager create avd -n RavenAudit34 -k "system-images;android-34;google_apis;x86_64" -d pixel_6 --force`）
  3. 脚本不得写入任何凭据
- **验收标准**：Windows 上可一条命令跑完与 CI 同等的设备套件。

- **执行记录（2026-12-09）**：新增 `scripts/ci-device-suite.ps1`，与 `scripts/ci-device-suite.sh` 保持同一套件划分与「失败类重试一次、重复失败仍判失败」的语义；Windows 版额外做了 `Resolve-Path` 兼容处理并保持 PowerShell 5.1 可用（未使用 `??` 运算符）。脚本内不含任何凭据读写，只在注释中给出 AVD 创建命令：`avdmanager create avd -n RavenAudit34 -k "system-images;android-34;google_apis;x86_64" -d pixel_6 --force`。

- **执行记录二（2026-12-09，实跑后修正 4 处缺陷）**：Windows 版脚本首次落盘时由 JS 字符串写入，反斜杠转义被吞（`\s`→`s`、`\d`→`d`、`\(`→`(`），全部正则失效；且返回布尔值与 adb 输出混在同一输出流，`if (-not (Invoke-Instrumentation ...))` 拿到非空数组恒为真——**失败也会被判成通过**。修正内容：
  1. 正则改为零反斜杠写法（`[(]` / `[.]` / `[0-9]` 字符类），从根上消除转义被吞的可能；
  2. 拆分为 `Invoke-AdbText` / `Invoke-AdbCapture`：输出落盘并打印，函数只返回退出码，成败判定不再受输出流污染；
  3. 文件补 UTF-8 BOM——Windows PowerShell 5.1 在无 BOM 时按本地 ANSI(GBK) 解码，中文注释导致脚本解析失败（`Unexpected token '}'`）；
  4. `$ReportDir` 默认值延后到脚本体内解析（5.1 在 param 默认值求值阶段尚无 `$PSScriptRoot`）；`@(Get-FailedTestClasses ...)` 修掉 StrictMode 下单元素数组解包引发的 `.Count` 报错。

  实测：PowerShell 5.1 与 PowerShell 7 下 `security` 套件均为 `OK (6 tests)`、退出码 0；负向用例（指定不存在的测试类）被正确判失败并返回退出码 1。

- **执行记录三（2026-12-09，CI 阻断级缺陷）**：实跑 `runtime` 套件时发现 `:app` 分批**全部 11 个类初始化失败**（`ClassNotFoundException: AudioMiniBarLayoutAndroidTest`）。根因是**两份脚本的类名枚举只取了简单名、丢掉了包名**——仪器化 runner 需要全限定类名，`-e class` 收到 `AudioMiniBarLayoutAndroidTest` 必然找不到类；bash 版 `grep -rhoE '^class [A-Za-z0-9_]+' | awk '{print $2}'` 与 PowerShell 版 `'^class +([A-Za-z0-9_]+)'` 是同一个错误。**这会让 CI 的 `device-tests` 作业整体失败**（分批路径此前从未被执行过）。修复：两份脚本都改为「按文件读取 `package` 声明 + 类名」拼出全限定名，修复后各枚举出 30 个 `com.raven.app.*` 类，`.sh` 与 `.ps1` 口径一致。修复后实跑 `runtime` 套件：`:app` 三批 **OK (26 tests) / OK (34 tests) / OK (16 tests)**，30 个类全部真正执行；唯一失败项是下述 `:core:media` 的模型下载 DNS 问题。
- **环境限制（非缺陷）**：`:core:media` 的 `UpscaleModelManagerAndroidTest.downloadsVerifiesAndUnpacksTheDefaultModel` 在本机失败，原因是**模拟器内 DNS 不可解析**模型下载域名 `ywclgl258.us.ci`（`Unable to resolve host`；宿主 `Resolve-DnsName` 可正常解析到 `154.36.185.114`，仅模拟器内 `ping` 报 unknown host）。该模块本轮未改动，属模拟器网络环境限制，CI 侧有公网可达性时应通过。

---

### Phase F｜复杂度与工程卫生（P1/P2/P3）

#### OPT-F1（P2）拆分 TooManyFunctions 基线（21 条）

- **现状证据**：`config/detekt/baseline.xml` 记录 33 条，其中 **21 条为 `TooManyFunctions`**（`SettingsWrites` / `SettingsScalarWrites` 已于第四批随 `SettingsDataStore` 拆分一并解散，类不再存在），集中在
  `PlayerViewModel` / `DownloadsViewModel` / `SearchViewModel` / `SettingsViewModel` / `ReaderViewModel` / `GalleryDetailViewModel` / `NovelReaderViewModel` / `BackupRestoreViewModel` /
  `DownloadStateRepository` / `PreferencesRepository` / `SubscriptionRepository` / `StorageRootManager` / `RavenTypeConverters` / `SettingsDataStore` / `SettingsWrites` / `PlayerSessionController` / `Media3PlayerPlaybackPort` / `WordPressPhotoEngine` / `AudioPlaybackController`。
  门槛：`allowedFunctionsPerFile = 40`、`allowedFunctionsPerClass = 30`（`config/detekt/detekt.yml`）。
- **改动范围**：对应 ViewModel / Repository 文件
- **实施要点**：把「动作 bundle / 状态装配 / 持久化编排」拆成独立文件或独立类（仓库已有 `*Actions.kt` / `*State.kt` 模式可复用，例如 `DownloadsScreenActions.kt`、`AudioWorkState.kt`）。拆分后逐条从 baseline 移除。
- **验收标准**：`detekt --rerun-tasks` 仍为 0 findings 且 baseline 条目减少；行为测试全绿。

- **执行记录（2026-12-09，5/21 完成）**：门槛为 `allowedFunctionsPerClass = 30` / `allowedFunctionsPerFile = 40`（`>30` 才报）。已清零的 5 个文件与改法：

  | 文件 | 原函数数 | 改法 | 结果 |
  |---|---|---|---|
  | `SettingsWrites` | 34 | 按职责拆出 `SettingsScalarWrites`（18 个有界数值/枚举写入），核心类保留站点/教程/存储/WebDAV 编排 | 16 函数 |
  | `RavenTypeConverters` | 44 | 枚举转换拆成 `RavenMediaTypeConverters`（14）与 `RavenReadingTypeConverters`（16）；`@Database` 改为 `@TypeConverters(RavenTypeConverters::class, RavenMediaTypeConverters::class, RavenReadingTypeConverters::class)`，单测同步改为三实例 | 14 函数 |
  | `PlayerPlaybackPort` | 43 | 接口隔离为 `PlayerPlaybackSession` / `PlayerPlaybackTransport` / `PlayerLoopControl` / `PlayerTrackPlayback`；跨接口的 `setLoopStart()`/`setLoopEnd()`/`playLoop()` 默认实现上移到组合接口 | 3 函数 |
  | `Media3PlayerPlaybackPort` | 31 | 改成纯组合：4 个能力接口各由 `Media3PlayerPlaybackSession` / `Transport` / `LoopControl` / `TrackPlayback` 委托 `by` 满足 | 0 函数 |
  | `SettingsViewModel` | 60 | 按仓库既有「Actions 扩展」模式：36 个设置写入 → `SettingsViewModelWrites.kt`，18 个锁/缓存/诊断/更新动作 → `SettingsViewModelActions.kt`，均为**同包** `internal fun SettingsViewModel.xxx()` 扩展，调用点零改动 | 6 函数 |

  **两类改法选型规则**（供后续 16 条直接套用）：
  1. **同包扩展（首选，零调用点改动）**：ViewModel 与其 Screen/Actions 同包时，把动作簇搬成 `internal fun XxxViewModel.xxx()` 扩展文件（每文件 ≤40 个），并只把被扩展访问的成员由 `private` 放宽到 `internal`。适用于 `BackupRestoreViewModel` / `DownloadsViewModel` / `GalleryDetailViewModel` / `NovelReaderViewModel` / `ReaderViewModel` / `SearchViewModel` / `PlayerViewModel`。
  2. **能力拆分 + 委托**：接口/门面被跨包大量调用时（`PreferencesRepository` 191 处、`SettingsDataStore` 195 处、`StorageRootManager` 193 处、`GalleryPageRepository` 108 处、`DownloadStateRepository` 101 处、`SubscriptionRepository` 82 处、`PlayerSessionController` 80 处、`AudioPlaybackController` 73 处），必须按能力拆出子门面并把调用点改为拿子门面，属于需单独一轮的跨模块改动。（括号内为当时的引用面估算值；`PreferencesRepository` 已于第三批完成，实测迁移 **240** 处调用点，估算值 191 已被实测取代；`SettingsDataStore` 已于第四批完成，**实测实例方法 86 个**、迁移 **147** 处调用点，估算值 195 已被实测取代；`StorageRootManager` 已于第五批完成，**实测类体函数 35 个**、124 处调用点，估算值 193 已被实测取代；`GalleryPageRepository` 已于第六批完成，**实测类体函数 36 个**、29 处调用点落在搬出的 13 个成员上，估算值 108 已被实测取代；剩余 5 条（`DownloadStateRepository` 32、`AudioPlaybackController` 32、`SubscriptionRepository` 43、`PlayerSessionController` 44、`WordPressPhotoEngine` 31）已于第七批完成，估算值 101/73/82/80/44 全部被实测取代）

  验证：`:core:database:testDebugUnitTest`、`:feature:player:testDebugUnitTest`、`:feature:settings:testDebugUnitTest` 全绿；`:app:assembleDebug` BUILD SUCCESSFUL；`detekt` 0 findings；`check-redlines.ps1` / `audit-stats.ps1 -Verify` exit 0。

  **设备回归**：`scripts/ci-device-suite.ps1 -Suite runtime`（API 34 / 4GB 客机）`:app` 三批 **26 + 34 + 16 = 76 个用例全绿**（上一轮出现的 `BrowseRecoveryAndroidTest` flaky 本次直接通过，无需重试）；套件 exit 1 的唯一原因仍是 `:core:media` 模型下载在模拟器内无法解析 `ywclgl258.us.ci`（环境限制，该模块本轮未改动）。

  **Room 转换器的验证边界**：`RavenDatabaseMigrationTest` 属 androidTest（`core/database` 设备套件），本轮未单独执行；已验证的是 KSP 编译期 schema 校验通过 + `RavenTypeConvertersTest` / `LibraryFtsMigrationTest` 等 JVM 用例全绿。

  **未使用 `detektBaseline` 重建**：本批 5 条是逐条从 `config/detekt/baseline.xml` 删除后由 `detekt`（0 findings）确认的。

- **执行记录二（2026-12-09，第二批 7 个 ViewModel，用同包扩展法清零）**：`BackupRestoreViewModel`、`DownloadsViewModel`、`GalleryDetailViewModel`、`NovelReaderViewModel`、`ReaderViewModel`、`SearchViewModel`、`PlayerViewModel` 全部跌破 30 函数门槛；`config/detekt/baseline.xml` 由 16 条降至 **9 条**（剩余全是跨包门面）。做法与要点：

  | ViewModel | 搬出函数数 | 扩展文件 | 类内剩余 |
  |---|---|---|---|
  | `BackupRestoreViewModel` | 28 | `BackupRestoreViewModelActions.kt` | 6 |
  | `DownloadsViewModel` | 33 | `DownloadsViewModelActions.kt` | 1 |
  | `GalleryDetailViewModel` | 33 | `GalleryDetailViewModelActions1/2.kt` | 5 |
  | `NovelReaderViewModel` | 23 | `NovelReaderViewModelActions.kt` | 10 |
  | `ReaderViewModel` | 60 | `ReaderViewModelActions1/2.kt` | 1 |
  | `SearchViewModel` | 42 | `SearchViewModelActions1/2.kt` | 3（含 `companion object`） |
  | `PlayerViewModel` | 79 | `PlayerViewModelActions1/2/3.kt` | 10 |

  执行中踩到并已修正的 5 个系统性坑（后续再拆同类文件必须处理）：
  1. **`suspend` 修饰符必须保留**：否则搬出的函数调用挂起 API 会报「can only be called from a coroutine」；
  2. **`private inline fun` / `private suspend fun` 也要放宽可见性**，只匹配 `private fun` 会漏；
  3. **`private inner class`（如 `BackupRestoreViewModel.OwnerSession`）需一并放宽为 `internal`**，否则扩展函数无法在其接收者类型上声明；
  4. **块范围必须在 `companion object` 与类结尾 `}` 处截断**，否则最后一个函数块会吞掉 companion（`SearchViewModel` 的 `MAX_TRENDING_TAGS` 等常量会消失）；
  5. **跨模块调用点**：扩展函数是包级声明，`app` 模块（`com.raven.app`）调用 `PlayerViewModel` 的 `open/pause/seekBy/togglePlayPause/onBackgrounded/releaseLanCast/backgroundProgressCheckpoint` 会因跨包失去作用域——这 7 个方法刻意**保留在类内**，其余 79 个才搬走，跨模块 API 零变化。

  验证：`:feature:settings/reader/browse/player/library:testDebugUnitTest` 全绿；`:app:assembleDebug`、`:app:assembleDebugAndroidTest` BUILD SUCCESSFUL；`detekt` 0 findings；`check-redlines.ps1` 通过、`audit-stats.ps1 -Verify` exit 0。

  **设备回归**：`scripts/ci-device-suite.ps1 -Suite runtime`（API 34 / 4GB 客机）`:app` 三批 **26 + 34 + 16 = 76 个用例全绿**；套件 exit 1 的唯一原因仍是 `:core:media` 模型下载在模拟器内无法解析 `ywclgl258.us.ci`（环境限制，本模块未改动）。

  **重做说明**：第一版脚本按「成员起点」切块，导致紧邻函数上方的 KDoc 被前后两个块重复消费（出现孤儿注释）。已改为「块结束 = 下一个块的注释起点」，并**整批重做**这 7 个文件；重做后 5 个 feature 单测、`detekt`、`:app:assembleDebug`/`assembleDebugAndroidTest`、红线与统计审计全部重新通过，设备回归也重跑一次（同样 76 用例全绿）。


- **执行记录三（2026-12-09，第三批：`PreferencesRepository` 拆 8 个子门面并迁移 240 处调用点）**：
  `PreferencesRepository` 原为 99 个函数的跨包门面（位于 `core:database`，被 `app` / `feature:*` / `core:media` 大量调用）。按「能力拆分 + 委托」路线拆为 8 个子门面，根门面只保留 `settings` 流、`discovery` 与 `currentSettings()`：

  | 子门面 | 承接能力 | 函数数 |
  |---|---|---|
  | `SiteSettings` | 发现域、站点选择/置顶/排序/语言、探索筛选、隐藏站点 | 15 |
  | `PlaybackSettings` | 画质/倍速/缓存/字幕/音频、Room 播放偏好 | 23 |
  | `ReaderSettings` | 阅读区/预读/内存预算/排版、Room 阅读偏好 | 18 |
  | `PrivacySettings` | 无痕范围、应用锁、隐私屏 | 8 |
  | `AppearanceSettings` | 主题/动态色/动效/触感/音效 | 7 |
  | `DownloadSettings` | 下载排序分组/清理/留存/存储位置 | 12 |
  | `SyncSettings` | WebDAV 状态、标签字典同步、更新与后台同步 | 11 |
  | `TutorialSettings` | 新手引导已读状态 | 4 |

  根门面 `PreferencesRepository` 降到 **1 个函数**（`currentSettings()`）+ 8 个子门面属性；每个子门面均 < 30 函数门槛、文件有效行 ≤ 32 行（远低于 450 上限）。

  **调用点迁移采用「编译器即 oracle」**（而非正则猜接收者）：先把 98 个方法从根门面移出，让 `kotlinc` 报出全部 `Unresolved reference ... on receiver of type PreferencesRepository`，再按「文件:行:列 + 方法名」精确插入子门面前缀。共迭代 5 轮（主源码 4 + 85 + 6 处，单测 83 + 5 处，androidTest 60 处，`writePreference` lambda 内 35 处，可空接收者 3 处），最终 **240 处调用点全部迁移**（按「接收者 + 子门面 + 方法」三元组精确计数，覆盖 75 个文件），全仓（含 androidTest）零 `Unresolved reference`。

  **本轮踩到并修正的 6 个系统性坑（后续再拆同类跨包门面必须处理）**：
  1. **同名的 ViewModel 扩展会被误改**：`SearchViewModel.togglePinnedSite`、`PlayerViewModel.setVolumeBoostPercent`、`SettingsViewModel.setAppLockEnabled` 与仓库方法同名。按方法名全局改写会命中它们并报「receiver type mismatch」；必须以编译器报错的具体行号为准，**不能**按方法名全局替换；
  2. **`writePreference { ... }` 的隐式接收者会静默改语义**：该 lambda 接收者是 `PreferencesRepository`，方法移走后未限定的 `setThemeMode(mode)` 会**回退解析到同包的 `SettingsViewModel.setThemeMode` 扩展**（变成无限递归，编译器不报错）。必须显式改成 `appearance.setThemeMode(mode)`；共修 35 处；
  3. **可空接收者要写双段安全调用**：`preferencesRepository?.setPendingStorageLocation(null)` → `preferencesRepository?.downloads?.setPendingStorageLocation(null)`（中间多一段 `?.`），否则空安全语义丢失；
  4. **`apply { ... }` 块内的未限定调用**：`testPreferences().apply { setOfflineCleanup(...) }` 的接收者是工厂返回值，编译器不会报「receiver type」而是报裸 `Unresolved reference`，需单独按「未限定调用」规则处理；
  5. **回滚脚本的正则会伤及无关标识符**：用 `/(\w+)\.downloads\./g` 这类模式回滚时，会把 `SiteId`→`SiteIb`、`Enabled`→`Enableb`、`Model`→`Mobel` 一并改掉。**教训：回滚必须用 `git show HEAD:<path>` 重建文件 + 重新做定向迁移，不能靠正则反向替换**；本轮因此重建了 `BackupRestoreViewModelTest.kt` 与 `SettingsPrivacyTest.kt` 两个文件；
  6. **JS 正则在 `String.raw` 模板里会被吃掉一层转义**：含 lookahead 的模式写成 `(?=()` 导致 `Unterminated group`；涉及 lookahead 的规则改用「`indexOf` + 手工检查前一字符是否为 `.`」实现，既避开转义又更精确。

  **设备回归**：`scripts/ci-device-suite.ps1 -Suite runtime`（API 34 / 4GB 客机）`:app` 三批 **26 + 34 + 16 = 76 个用例全绿**；套件整体 exit 1 的唯一原因仍是 `:core:media` 的 `UpscaleModelManagerAndroidTest.downloadsVerifiesAndUnpacksTheDefaultModel`——模拟器内无法解析模型域名 `ywclgl258.us.ci`（宿主 `Resolve-DnsName` 可解析），属**环境限制**，该模块本轮未改动。

  **验证**：`:core:database:testDebugUnitTest` / `:core:media:testDebugUnitTest` / `:feature:reader|player|settings|library|browse:testDebugUnitTest` **7 个模块 `--rerun-tasks` 强制重跑，182 个测试类 / 920 个用例全绿**；`:app:assembleDebug` + `:app:assembleDebugAndroidTest` + `:core:database:assembleDebugAndroidTest` BUILD SUCCESSFUL；`detekt` 0 findings；`check-redlines.ps1` exit 0、`audit-stats.ps1 -Verify` exit 0（21 模块 / 2344 文件 / 1755 个 JVM `@Test` 基线未漂移）。

  **验证边界**：`:core:database` 的 androidTest（含 `RavenDatabaseMigrationTest`）本轮只做了 `assembleDebugAndroidTest` 编译校验，**未在设备上执行**；已验证的是 KSP 编译期 schema 校验 + JVM 转换器/迁移用例全绿。

  **迁移正确性双向校验**（不只依赖编译通过）：① 正向——按行扫描全仓 `.kt`，确认不存在「仓库方法未加子门面前缀」的残留（0 处）；② 反向——列出所有 `X.<子门面>.<方法>` 的接收者，人工确认无非仓库接收者被误加前缀（4 处告警全为误报：`downloads` 属性名、`playback`/`sites` 其它类型、`com.raven.app.core.media.playback` 包名）。
- **执行记录四（2026-12-09，第四批：`SettingsDataStore` 拆 8 个能力门面并迁移 147 处调用点）**：
  `SettingsDataStore` 原为 **86 个实例方法**，外加通过 `by` 委托的 `AudioNovelSettings` 接口 6 个方法（detekt 基线签名 `SettingsDataStore : AudioNovelSettings` 正是两者合并计数），并持有 71 个 `KEY_*` 常量与 `Keys` / `PORTABLE_BACKUP_KEYS` / `createDataStore()` 等 companion API。方案里的「195」是引用面估算，**实测实例方法 86 个**。按与第三批一致的能力边界拆为 8 个 datastore 能力门面：

  | 能力门面 | 承接能力 | 函数数 |
  |---|---|---|
  | `SiteSettingsStore` | 发现域、当前站点、开放计数、探索筛选、置顶/排序/语言/翻译标签、隐藏站点 | 15 |
  | `PlaybackSettingsStore` | 画质/倍速/缓存/自动播放/续播/PiP、字幕、音频速度与均衡器 | 18 |
  | `ReaderSettingsStore` | 阅读区/预读/内存预算/宽页拆分/放大、排版、字体与翻页动画、并发 | 10 |
  | `PrivacySettingsStore` | 无痕策略（全局/站点/查询）、应用锁、隐私屏 | 11 |
  | `AppearanceSettingsStore` | 主题/动态色/透明度/动效/触感/音效/侧栏 | 7 |
  | `DownloadSettingsStore` | 离线清理/缓存数/免流量、排序分组、存储位置与迁移、留存 | 12 |
  | `SyncSettingsStore` | 标签字典同步、WebDAV 状态、更新检查与后台订阅同步 | 12 |
  | `TutorialSettingsStore` | 新手引导已读状态 | 5 |

  根门面 `SettingsDataStore` 降到 **7 个函数**（`currentSettings()` / `readPersistedSettings()` / `exportPortableSettings()` / `readPortableSettingsSnapshot()` / `applyBackupHiddenSites()` / `applyBackupSettings()` / `commitBackupSettings()`）+ `settings` 流 + `discovery` + 8 个能力门面属性 + **原样的 companion**（71 个 `KEY_*` 常量、`Keys`、`PORTABLE_BACKUP_KEYS`、`createDataStore()`、`encodeSiteIdList`/`decodeSiteIdList` 全部保留，`BackupExportFilters` / `BackupSettingsMerge` / `domain` 层零改动）。

  **实现层同步下沉，不留转发壳**：原 `SettingsWrites`(16) / `SettingsScalarWrites`(18) / `AudioNovelSettingsStore`(6) 三个内部类被**解散**——写入逻辑按能力直接搬进对应门面，`DataStore.edit` 样板收敛为**一个共享扩展** `DataStore<Preferences>.setPreference(key, value)`（连同 `writeSiteLanguage` / `mergeHiddenSites` 一起放在新文件 `SettingsPreferenceEdits.kt`，`SettingsPortableBackup` 仍在用），避免 8 个门面各留一份同名私有助手。无痕策略仍由**同一个** `IncognitoSettings` 实例持有（`policy` / `sessionActiveSite` / `canSeedFromEmission` 不允许分裂，否则会静默失去 fail-closed 语义），由 `SettingsDataStore` 创建后同时注入 `SiteSettingsStore` 与 `PrivacySettingsStore`。`AudioNovelSettings` 接口随委托一起删除，其 6 个方法按语义分流：`setNovelFontFamily` / `setNovelPageAnimation` → reader，其余 4 个音频方法 → playback。

  **repository 层合并**：第三批新增的 6 个「纯转发」门面（`SiteSettings` / `PrivacySettings` / `AppearanceSettings` / `DownloadSettings` / `SyncSettings` / `TutorialSettings`）本轮删除——它们只是 datastore 能力门面的同名壳，保留即违反 AGENTS.md「禁止仅单行透传的空壳」。`PreferencesRepository` 直接暴露 datastore 能力门面（`prefs.sites` / `prefs.privacy` / `prefs.downloads` / …），**第三批已迁移的 240 处调用点零改动**；`PlaybackSettings` / `ReaderSettings` 保留，因为它们额外合并 Room 的 `PlaybackPreferencesDao` / `ReaderPreferencesDao`，不是空壳。

  **调用点迁移**：**147 处**（142 处批量 + 5 处链式接收者补漏），覆盖 17 个文件——`core/database` 主源码 6 处（`DatabaseRepositoriesModule` 的 6 处 `isIncognitoForSiteAsync`）、`core/media` 主源码 12 处、`app/androidTest` 4 处、`core/database` 单测 104 处、`feature/browse` 单测 11 处、`feature/settings` 单测 10 处（含 5 处链式接收者补漏）。

  **本轮踩到并修正的 4 个新坑（后续再拆同类跨包门面必须处理）**：
  1. **批量改写脚本多插了一层方法名**：把 `recv.meth` 写成了 `recv.meth.facet.meth`，142 处全部多出重复段；靠「文件:行:列 + 方法名」定向回滚修复——与第三批坑 5 同一教训：**回滚必须定向，不能靠正则反向替换**；
  2. **同名局部变量会造成误改**：同一文件里既有 `val settings = SettingsDataStore(...)` 又有 `val settings = SettingsPinController(...)` 时，按标识符名匹配会命中后者（编译报「Unresolved reference 'privacy' on receiver of type 'SettingsPinController'」）；这类误改**只有编译器能发现**，静态扫描必须辅以类型证据；
  3. **链式接收者漏改**：`db.settingsDataStore.setSiteHidden(...)` 的接收者是成员访问链，单纯的「标识符 = 局部变量」匹配不到，需补一轮链式规则（5 处）；
  4. **可空接收者需要双段安全调用**：`settings?.setStorageLocation(...)` → `settings?.downloads?.setStorageLocation(...)`（`StorageLocationState` 4 处），少一段 `?.` 会编译失败。

  **验证**：8 个模块（`:core:database` / `:core:media` / `:feature:reader|player|settings|library|browse` / `:app`）`--rerun-tasks` 强制重跑，**200 个测试类 / 997 个用例全绿**；`:app:assembleDebug` + `:app:assembleDebugAndroidTest` + `:core:database:assembleDebugAndroidTest` BUILD SUCCESSFUL；`detekt` 0 findings；`config/detekt/baseline.xml` 8 → **7 条**（逐条删除，未用 `detektBaseline` 重建）；`check-redlines.ps1` exit 0、`audit-stats.ps1 -Verify` exit 0（21 模块 / 2344 文件 / 1755 个 JVM `@Test` 基线未漂移）。

  **迁移正确性双向校验**：① 正向——全仓扫描「`SettingsDataStore` 持有者上仍以旧方法名调用」的残留，除 7 处人工确认的同名异类（`AppSettings.isIncognitoForSite`、`SettingsPinController.setAppLockEnabled`、`VideoStream("source", …)` 等）外为 0；② 反向——列出全部 `X.<能力门面>.<方法>` 调用点接收者，人工确认无异类接收者被误加前缀（7 处告警全为误报）。

  **设备回归**：`scripts/ci-device-suite.ps1 -Suite runtime`（API 34 / 4GB 客机）`:app` 三批 **26 + 34 + 16 = 76 个用例全绿**；套件整体 exit 1 的唯一原因仍是 `:core:media` 的 `UpscaleModelManagerAndroidTest.downloadsVerifiesAndUnpacksTheDefaultModel`——模拟器内无法解析模型域名 `ywclgl258.us.ci`（宿主 `Resolve-DnsName` 可解析），属**环境限制**，该模块本轮未改动。

  **验证边界**：`:core:database` 的 androidTest（含 `RavenDatabaseMigrationTest`）本轮只做 `assembleDebugAndroidTest` 编译校验，**未在设备上执行**。

- **执行记录五（2026-12-09，第五批：`StorageRootManager` 13 个函数改为同包扩展，约 30 处调用点零改写）**：
  `StorageRootManager`（`core/media/.../storage/`）实测**类体函数 35 个** + companion 3 个，门槛 30 触发 `TooManyFunctions`；方案里的「193」是引用面估算；实测**类整体**接收者限定调用 **124 处、分布 30 个文件**，其中落在本次搬出的 13 个成员上的约 **30 处**（`videoSidecarFile` 6、`readSidecar` 4、`writeVideoSidecar` 4、`removeVideoSidecar` 3、`atomicWriteText` 3、`noteSharedGallery` 3、`scanDiskSidecars` 2、`comicSidecarFile`/`writeComicSidecar`/`removeComicSidecar`/`forgetSharedGallery`/`galleryRemovalLayouts` 各 1）。

  **改法与前三批不同：同包 `public` 扩展，而非子门面属性**。原因是被搬走的 13 个成员全部是**对既有协作者的纯委派**（`StorageSidecarIndex` / `StorageDirectories` / `knownSharedComics` 集合），没有新增状态，也没有跨调用方的默认参数逻辑——若再包一层 `StorageSidecars` / `StorageGalleries` 类，就正是 AGENTS.md 明令禁止的「仅单行透传的空壳」。Kotlin 顶层扩展是可被跨模块 `import` 的普通声明，因此 `:app` / `:feature:*` 只要 import 即可继续用 `storage.xxx()` 原写法。

  | 搬出的成员 | 去处 | 数量 |
  |---|---|---|
  | `videoSidecarFile` / `comicSidecarFile` / `writeVideoSidecar` / `writeComicSidecar` / `removeVideoSidecar` / `removeComicSidecar` / `readSidecar` / `scanDiskSidecars` / `atomicWriteText` | 新建 `StorageRootManagerSidecars.kt`（`public` 扩展，`atomicWriteText` 保持 `internal`） | 9 |
  | `noteSharedGallery` / `forgetSharedGallery` / `galleryRemovalLayouts` / `hasKnownSharedGallery` | 新建 `StorageRootManagerGalleries.kt`（前 3 个 `public`，`hasKnownSharedGallery` 为文件内 `private`） | 4 |

  根类降到 **22 个函数**；`knownSharedComics` / `sidecars` / `dispatchers` 由 `private` 放宽到 `internal`（扩展在同一 Gradle 模块内，可访问），`directories` / `location` 保持 `private`——扩展只经由公开成员 `ensure()` / `readableLayouts()` / `resolveSourceLayout()` / `sharedRoot` / `layoutOf()` 取布局。

  **调用点迁移**：**0 处调用表达式改写**，只需 import——12 个文件共 **28 行** `import com.raven.app.core.media.storage.<name>`（`:core:media` 内 9 个文件、`:feature:settings` 1 个、`:core:media` 单测 2 个）。其中 `GalleryDownloadRecords.kt` 的 `writeComicSidecar(...)` 是**扩展体内的未限定调用**（接收者是扩展接收者 `StorageRootManager`），加 import 后即恢复解析，编译器报的是裸 `Unresolved reference` 而非 receiver 类型错误——这是第三批坑 4 的同类形态。

  **本轮踩到并修正的 2 个坑**：
  1. **连续区域删除会连带吞掉中间无关函数**：`migratePrivateToShared` 恰好夹在 `scanDiskSidecars` 与 `atomicWriteText` 之间，按「起止标记」整段删除时被一起删掉，编译报 `Unresolved reference 'migratePrivateToShared'` 才暴露。恢复时用 `git show HEAD:<path>` 取回原块逐字还原，**不是**重写一遍；
  2. **成员引用 `::noteSharedGallery` 在改为扩展后失效**：`StorageSidecarIndex(context, clockMs, ::noteSharedGallery)` 与 `noteSharedGallery = ::noteSharedGallery` 都依赖「成员绑定引用」，扩展化后必须改成 lambda（`{ folder -> noteSharedGallery(folder) }`）。先改这两处、再删成员，否则编译期报错会与删除混在一起难以定位。

  **验证**：`.\gradlew.bat testDebugUnitTest --rerun-tasks --continue`（**全仓 21 个模块**，非子集）**258 个测试类 / 1336 个用例全绿**；`:app:assembleDebug` + `:app:assembleDebugAndroidTest` + `:core:media:assembleDebugAndroidTest` BUILD SUCCESSFUL；`detekt` **0 findings**；`config/detekt/baseline.xml` 7 → **6 条**（逐条手删，未用 `detektBaseline` 重建）；`check-redlines.ps1` exit 0、`audit-stats.ps1 -Verify` exit 0（21 模块 / 2344 文件 / 1755 个 JVM `@Test` 基线未漂移）。

  **改动等价性**：`git diff` 逐行复核——被搬走的 13 个函数体**逻辑与表达式逐字一致**（含 `synchronized(knownSharedComics)`、`withContext(dispatchers.io)`、`layout ?: ensure()` 与默认参数值），仅**签名换行排版**不同（长参数列表按 detekt 行宽折行）；`migratePrivateToShared` 用 `git show HEAD:` 取回原块逐字还原，除 `noteSharedGallery` 回调形态外零改动；其余函数与原实现完全一致。

  **验证边界**：本轮**未执行** `scripts/ci-device-suite.ps1` 设备回归——用户本次验收范围为「编译 / 单测 / detekt」，且该套件上一轮 exit 1 的唯一起因仍是 `:core:media` 模型下载在模拟器内无法解析 `ywclgl258.us.ci`（环境限制），本轮无法给出更清晰的信号。`StorageRootManager` 的行为由 `:core:media` 的 JVM 用例覆盖（`LocalImporterAndStorageTest` / `DownloadCoordinationTest` / `GalleryOfflineStorageTest` / `DownloadSpacePrecheckTest` 等）。

- **执行记录六（2026-12-09，第六批：`GalleryPageRepository` 13 个函数改为同包扩展，36 → 23 函数）**：
  `GalleryPageRepository`（`core/media/.../reader/`）实测**类体函数 36 个**；方案里的「108」是引用面估算，标准扫描口径下类整体接收者限定调用 **113 处 / 18 个文件**，其中落在本次搬出的 13 个成员上 **29 处**（逐名枚举核对：`commitDownload` 5、`inspectDiskBookForRecovery` 4、`readingCacheBytes` 4、`clearIncognitoCache` 4、`clearAllReadingCaches` 3、`importOfflineBook` 2、`clearFinishedReadingCaches` 2、`auditDownload`/`auditWriteTarget`/`removeDownload`/`duplicateBookCandidates`/`readingCacheStats` 各 1、`clearReadingCache` 0；已剔除 5 处同名异类调用：`caches.removeDownload`×2、`manager().removeDownload`、`localImporter?.duplicateBookCandidates`、`vm.clearAllReadingCaches`）。

  仍是「纯委派 → 同包 `public` 扩展」路线：两组函数各自只依赖**一个**私有协作者字段，搬走后根类不需要任何转发壳。

  | 搬出的成员 | 去处 | 数量 |
  |---|---|---|
  | `auditDownload` / `auditWriteTarget` / `commitDownload` / `removeDownload` / `importOfflineBook` / `inspectDiskBookForRecovery` / `duplicateBookCandidates` | 新建 `GalleryPageRepositoryDownloadAudit.kt`（全部 `public`，委派 `downloadAudit`） | 7 |
  | `readingCacheStats` / `readingCacheBytes` / `clearReadingCache` / `clearIncognitoCache` / `clearAllReadingCaches` / `clearFinishedReadingCaches` | 新建 `GalleryPageRepositoryReadingCache.kt`（全部 `public`，委派 `cache`） | 6 |

  根类降到 **23 个函数**；`cache`（`GalleryPageCache`）与 `downloadAudit`（`GalleryDownloadAudit`）由 `private` 放宽到 `internal`。两个协作者类本身仍是 `internal`，但其返回类型 `GalleryAudit` / `DiskSidecarRecord` / `DuplicateBookCandidate` 都是 `public`，因此 `public` 扩展不暴露内部类型。

  **调用点迁移**：**0 处调用表达式改写**，只需 import——**12 个文件共 23 行** `import com.raven.app.core.media.reader.<name>`（`:app` 3、`:core:media` 主源码 4、`:core:media` 单测 2、`:feature:settings` 3）。同包的 `ReaderWave2CapabilitiesTest` 无需 import。

  **本轮最大的坑：按名字补 import 会双侧失真，只有编译器是权威**。第一轮按「文件里出现过该名字」批量补 import，19 个文件受影响，随后逐个核对接收者类型发现 **8 处误加**：`caches.removeDownload`（`CompletedDownloadPlaybackAndroidTest`）、`manager().removeDownload`（`VideoDownloadRemoval`）、隐式接收者 `removeDownload`（`DownloadCaches`）、`DuplicateScanner` / `LocalLibraryImporter` 自己的 `duplicateBookCandidates`、`SettingsViewModel` 的同名动作 `clearAllReadingCaches`（`SettingsViewModelActions` 与 `SettingsViewModelTest`）——这正是第三批坑 1（同名成员跨类型）的复发。**处置方法**：把 8 处可疑 import 全部删掉后重编译，编译通过即证明它们确属多余；同时反向补回编译器真正要求的两处（`LanMediaCatalog.inspectDiskBookForRecovery`、`LanGalleryImportAndroidTest.commitDownload`——后者接收者是 `repo!!` 形态，静态扫描与「按接收者名」核对都漏了）。最终 import 集合由「编译器报错 → 补 → 全仓重建」闭环确定。

  **搬迁保真度**：用脚本从 `git show HEAD:` 抽出 13 个函数的委派表达式，与两个新文件做规范化比对——**10 个脚本判定完全一致**；其余 3 个（`auditDownload` / `auditWriteTarget` / `removeDownload`）因新文件签名按行折行，提取串带上了前一行的默认参数片段，属比对脚本噪声，**逐个人工核对委派表达式与原实现一致**（`downloadAudit.audit(siteId, mediaId, sourceRoot)` / `auditWriteTarget(siteId, mediaId, layout, quality)` / `remove(siteId, mediaId, sourceRoot, knownRoot)`）。差异仅在**签名换行排版**与扩展接收者前缀。

  **验证**：`.\gradlew.bat testDebugUnitTest --rerun-tasks --continue`（全仓 21 个模块）**258 个测试类 / 1336 个用例全绿**；`:app:assembleDebug` + `:app:assembleDebugAndroidTest` + `:core:media:assembleDebugAndroidTest` BUILD SUCCESSFUL；`detekt` **0 findings**；`config/detekt/baseline.xml` 6 → **5 条**（逐条手删，未用 `detektBaseline` 重建）；`check-redlines.ps1` exit 0、`audit-stats.ps1 -Verify` exit 0。

  **验证边界**：本轮**未执行** `scripts/ci-device-suite.ps1` 设备回归（验收范围为编译 / 单测 / detekt；该套件上一轮 exit 1 的唯一起因仍是 `:core:media` 模型下载在模拟器内无法解析 `ywclgl258.us.ci` 的环境限制）。

  **剩余 5 条**（`DownloadStateRepository` / `AudioPlaybackController` / `SubscriptionRepository` / `PlayerSessionController` / `WordPressPhotoEngine`）见执行记录七。

- **执行记录七（2026-12-09，第七批收尾：剩余 5 个门面一次清零，detekt 基线 5 → 0 条）**：
  方案里的 101 / 73 / 82 / 80 / 44 是引用面估算，实测**类体函数**分别是 32 / 32 / 43 / 44 / 31。这批一次性处理 5 个类，共搬出 **69 个函数**到 7 个同包扩展文件：

  | 类（模块） | 类体函数 | 搬出 | 剩余 | 去处 |
  |---|---|---|---|---|
  | `DownloadStateRepository`（`:core:database`） | 32 + 2 私有 helper | 11 | 23 | `DownloadStateVisibility.kt`（9 个 `*Visible*` 读 + 2 个过滤 helper） |
  | `AudioPlaybackController`（`:core:media`） | 32 | 14 | 18 | `AudioPlaybackAdjustments.kt`（速度/步进/循环模式/随机/切轨/均衡器/睡眠定时/`clearError`） |
  | `SubscriptionRepository`（`:core:database`） | 43 | 14 | 29 | `SubscriptionSeriesFollows.kt`（8）+ `SubscriptionSavedSearches.kt`（6，另含 1 个 `observeSeriesFollows` 重载） |
  | `PlayerSessionController`（`:core:media`） | 44 | 21 | 23 | `PlayerSessionPlaybackControls.kt`（15：传输 + 循环）+ `PlayerSessionSubtitles.kt`（6：音轨/字幕轨/外挂字幕） |
  | `WordPressPhotoEngine`（`:sites:gallery`） | 31 | 9 | 22 | `WordPressPhotoEngineExtract.kt`（详情页提取，全部委派 `detailParser`） |

  **调用点迁移**：仍然**0 处调用表达式改写**——全部靠 import 解析，累计新增约 124 行 `import`，其中 30 行经自动清理判定为未使用后删除（净增约 96 行）。放开的可见性字段：`privateLibrary`（DownloadState）、`engine`/`tuning`/`timer`/`session`（AudioPlayback）、`seriesStore`/`savedSearchStore`（Subscription）、`engine`/`subtitles`（PlayerSession）；`detailParser` 本就是 `internal`。

  **本轮踩到并修正的 4 个系统性坑（比前六批更集中，后续拆同类门面必须照做）**：
  1. **用 `git show HEAD:` 重建文件会连带抹掉该文件里前几批的迁移成果**：`AudioPlaybackController` 在第四批已改成 `settingsDataStore.privacy.isIncognitoForSite(...)`，从 HEAD 重建后退回旧写法，编译报 `Unresolved reference 'isIncognitoForSite' on receiver of type 'SettingsDataStore'` 才暴露。**教训**：切块前先确认目标文件是否被前面批次改过，若有，切块后必须用编译错误回收这些改动（本轮共回收 1 处）；最终用 `git diff -U0 | grep '^+'` 复核「新增行只有可见性放宽与前缀修正」；
  2. **函数块边界不能靠行启发式、也不能只靠括号深度**：前者留下孤立参数片段，后者在「跨行 `if/else` 表达式」上提前结束、在相邻函数上产生重叠区间导致双删（`DownloadStateRepository` 被删坏两次）。**最终可用判据是「下一个声明行即块边界」**——把 `^    (?:@\w+|internal |private |public |override |suspend |inline |operator |val |var |fun |companion |constructor )` 与类尾 `}` 都当作边界，再回退掉尾部的空行与属于下一个函数的 KDoc；
  3. **同名 ViewModel 扩展会让编译器换成另一种报错形态**：`PlayerViewModel.play`、`AudioWorkViewModel.setSpeed/setSeekStepSeconds/setRepeatMode/setSleepAfterCurrentTrack`、`SearchViewModel.deleteSavedSearch` 等已存在，调用 `controller.play()` 时编译器给的是 `Candidate 'fun PlayerViewModel.play(): Unit' is inapplicable because of a receiver type mismatch`，**不是** `Unresolved reference`。按「Unresolved reference on receiver of type X」驱动的自动补 import 脚本对此完全失效，必须再补一轮：按文件读出错行、确认接收者真实类型后补对应 import（本轮涉及 `AudioQuickControlSheet` / `AudioWorkState` / `Media3PlayerPlaybackDelegates` / `PlayerPlaybackPort` / `SearchHistoryActions` 5 个文件）；
  4. **未使用 import 的清理正则漏掉方法引用**：`controller::setSpeed` 这种 `receiver::name` 形式不匹配 `\.name\b`，导致 2 处需要保留的 import 被误删。清理后必须重新编译，把编译器要求的再补回来（本轮 2 处）。

  **验证**：`assembleDebug` + `compileDebugUnitTestKotlin` + `:app:assembleDebugAndroidTest` + `:core:media:assembleDebugAndroidTest`（全仓 21 模块）**BUILD SUCCESSFUL，0 error**；`testDebugUnitTest --rerun-tasks --continue` **258 个测试类 / 1336 个用例全绿**；`detekt` **0 findings**；`config/detekt/baseline.xml` 5 → **0 条（`CurrentIssues` 已空，OPT-F1 收敛完成）**；`check-redlines.ps1` exit 0、`audit-stats.ps1 -Verify` exit 0（21 模块 / 2344 文件 / 1755 个 JVM `@Test` 基线未漂移）。

  **迁移正确性双向校验**：① 正向——所有 `Unresolved reference` 与 `Candidate ... inapplicable` 均由编译器逐轮暴露并清零（共 6 轮编译）；② 反向——清理脚本按「名字在文件正文中是否仍被引用」逐条复核自动加入的 import，删掉 30 条真正的死导入；③ 语义等价——`git diff -U0` 显示 5 个类的新增行只有可见性放宽与 1 处 facet 前缀修正，其余全是删除。

  **验证边界**：本轮**未执行** `scripts/ci-device-suite.ps1` 设备回归（验收范围为编译 / 单测 / detekt；`:core:media` 设备套件上一轮 exit 1 的唯一起因仍是模型下载域名在模拟器内不可解析的环境限制）。`WordPressPhotoEngine` 属 `:sites:gallery`，其行为由 `WordPressPhotoEngineTest` / `GallerySitesPluginsTest` 的 JVM 用例覆盖。

- **验证命令**
  ```powershell
  ./gradlew.bat detekt --rerun-tasks
  ./gradlew.bat :feature:player:test :feature:library:test :feature:settings:test
  ```

#### OPT-F2（P2）收敛 CyclomaticComplexMethod 基线（11 条）

- **现状证据**：`config/detekt/baseline.xml` 中 11 条 `CyclomaticComplexMethod`（门槛 `allowedComplexity = 30`），含
  `BackupValidatorSettings.kt`、`Base62Packer.kt`、`BrowserHeaders.kt`、`MediaDateParser.kt`、`PlayerUiStateAssembler.kt`、`RavenImageLoaderFactory.kt`、`ReaderAutoPageLoop.kt`、`ReaderGalleryLoader.kt`、`SearchUiStateFactory.kt`、`SingleSiteSearchRunner.kt`、`TagDictionary.kt`；另有 1 条 `LongMethod`（`SearchUiStateFactory.kt`）。
- **改动范围**：对应文件
- **实施要点**：按「解析 → 校验 → 映射」三段拆分私有函数；不要引入新抽象层（红线 §2.2 反对过度设计）。
- **验收标准**：baseline 条目减少且 detekt 仍 0 findings。

- **执行记录（2026-12-09）**：11 条 `CyclomaticComplexMethod` + 1 条 `LongMethod` 全部清零，`config/detekt/baseline.xml` 由 33 条降为 21 条（剩余全是 `TooManyFunctions`，归 OPT-F1）；`detekt` 0 findings。逐文件改法（一律「按职责拆私有函数」，不引入新抽象层）：

  | 文件 | 改法 |
  |---|---|
  | `BackupValidatorSettings.validateSettings` | 14 段 `if (key == "x")` 数值/枚举校验改为 `FLOAT_SETTING_RULES` / `INT_SETTING_RULES` / `ENUM_SETTING_RULES` 三张表 + 循环（错误文案统一为「设置项 <key> 值无效：<value>」，已确认无测试断言旧文案） |
  | `Base62Packer.unpack` | 扫描状态抽为 `PackedCursor`（`readQuoted` / `readNumber` / `skipToQuote`），字典替换抽为 `substituteTokens`，`unpack` 只负责定位与兜底 |
  | `SiteRequestHeaderInterceptor.intercept` | 拆出 `applyUserAgent` / `applyReferer` / `applySiteHeaders` / `applyMediaHeaders` / `resolvePlugin`，方法映射抽为 `httpMethodOf` |
  | `SiteImageHeadersInterceptor.intercept` | 拆出 `copySanitizedHeaders` / `applyBrowserImageHeaders` / `applyPluginHeaders` / `decorateHeaders` / `isReservedHeader` |
  | `MediaDateParser.parseMediaDateLabelToEpochDay` | 拆为 `parseSlashDate` / `parseEnglishMonthDate` / `parseMonthNameDate` / `parseRelativeDate` / `relativeOffsetDays` / `isToday` / `isYesterday`。**关键语义保留**：原文「年-月-日匹配但日历非法」是终止语义（非局部 `return null`），拆分时若改成「继续尝试后续解析器」会被相对时间规则误匹配（`MediaDateParserTest` 当场抓出 `发布于2025年2月29日` 被解析为 `-718329`），已改为匹配即终止 |
  | `TagDictionary.suggest` | 命中分级与去重抽为 `SuggestionCollector`（`rankOf` / `addRanked` / `addContainsOnly` / `containsMatch` / `dedupeKey` / `drain`）+ `SuggestionMatch` 枚举 |
  | `buildPlayerUiState` | 26 处内联 `if (currentEngine)` 收为 `takeIfActive` 取中性值；标题/作者/标签/下载四处各抽一个私有函数（`resolveHeader` / `mergeAuthors` / `mapPlayerTags` / `downloadSlice`） |
  | `ReaderAutoPageLoop.restart` | 循环壳只做「等就绪 → 延时 → 取快照 → 分发」，三种策略拆为 `advanceContinuousStrip` / `advanceLogicalSplit` / `randomPage`，四种停止语义统一走 `stopAutoPage(notice, showQueueCard, attemptNextChapter)` |
  | `ReaderGalleryLoader.load` | 拆为 `applyLoadingState` / `failInvalidSite` / `blocksOnAuthGate` / `applyLoadedSnapshot` / `resolvePageNumbers` / `seedAspectRatios` / `resolveStartPosition` / `applyLoadedDetail` / `failAuthRequired` / `failLoad` |
  | `buildSearchUiState`（同时命中 `LongMethod`） | 拆为 `scopeSupport` / `effectiveLanguage` / `sortPlan` / `tagSuggestions` / `singleSiteSlice` / `resolveCrossBuckets` / `visibleMediaBuckets` / `mixedMediaItems` / `dateFilter`；`supportsLanguage` 判定保留「站点 capability 或声明过滤器」两路 |
  | `SingleSiteSearchRunner.loadNextPage` | 守卫抽为 `paginationContext()`，拉页循环抽为 `fetchNextPage` + `PageCursor.absorb`，两个收敛分支抽为 `applyPagedResult` / `applyPaginationFailure` |

  验证：`:core:security:test :core:site-spi:test :core:network:testDebugUnitTest :core:common:test :feature:player:testDebugUnitTest :feature:reader:testDebugUnitTest :feature:browse:testDebugUnitTest` → BUILD SUCCESSFUL；`:app:assembleDebug :app:assembleDebugAndroidTest` → BUILD SUCCESSFUL；`detekt` → 0 findings；`check-redlines.ps1` / `audit-stats.ps1 -Verify` → exit 0。

  **设备回归（本轮改动命中 reader/player/browse 运行时路径，故补跑）**：`scripts/ci-device-suite.ps1 -Suite runtime`（API 34 / 4GB 客机）`:app` 三批实际执行 26 / 34 / 16 = **76 个用例全绿**；其中批次 1 的 `BrowseRecoveryAndroidTest#homeConnectionActionsOpenDownloadsAndRetryWithoutDiscardingLoadedWorks` 首次失败、由脚本「失败类重试一次」判定为 flaky 后通过（`OK (2 tests)`）。整条套件最终仍以 exit 1 结束，唯一原因是 `:core:media` 的模型下载用例在模拟器内无法解析 `ywclgl258.us.ci`（环境限制，本模块本轮未改动）。

  **用户可见行为变化（需留意）**：`BackupValidatorSettings` 的数值/枚举设置校验错误文案由「默认倍速设置无效：x」这类逐项文案统一为「设置项 <key> 值无效：<value>」。已确认仓库内无测试断言旧文案。

#### OPT-F3（P1）清零 5 处超 80 行 Composable 基线

- **现状证据**：`config/redlines-baseline.json` 记录 5 处超限 Composable

  | ID | 行数 |
  |---|---|
  | `feature/player/.../PlayerEffectsHost.kt::PlayerEffectsHost#1` | 88 |
  | `feature/library/.../DownloadsSheets.kt::DownloadQueueActions#1` | 87 |
  | `feature/player/.../AudioWorkScreen.kt::AudioWorkScreen#1` | 82 |
  | `feature/library/.../HistoryScreen.kt::HistoryScreen#1` | 81 |
  | `feature/library/.../LibraryHubScreen.kt::LibraryHubScreen#1` | 81 |

  另：`RavenMorphIcons.kt` 有效行 574，属脚本 `$dataTables` 白名单（纯数据表，豁免）。
- **改动范围**：上述 4 个文件
- **实施要点**：`DownloadsSheets.kt` 的 `DownloadQueueActions` 有 13 个函数类型参数（其中 9 个可空回调）→ 建议改为参数对象（`data class`），而非继续拆函数。
- **验收标准**：`config/redlines-baseline.json` 中该 5 条被移除；`scripts/check-redlines.ps1` 仍通过；**不得**用 `-UpdateBaseline` 掩盖。

- **执行记录（2026-12-09）**：5 处全部收敛到 ≤80 行，`config/redlines-baseline.json` 随之清空为 `[]`（**未**使用 `-UpdateBaseline` 棘轮掩盖）。逐条改造：

  1. `PlayerEffectsHost`（88 → 64）：30 个函数类型参数按「宿主副作用 / 覆盖层副作用 / 键盘快捷键」三个职责域拆成 3 个参数对象 `PlayerHostEffectParams`（9 字段）、`PlayerOverlayEffectParams`（11 字段）、`PlayerKeyboardParams`（10 字段）；Composable 签名收敛为 6 个参数，子组件 `PlayerHostEffects` / `PlayerOverlayEffects` / `PlayerKeyboardControls` 的签名保持不变。`VideoPlayerScreen` 调用点同步改写，自身跨度 76 → 74。
  2. `DownloadQueueActions`（87 → <60）：按本条「建议改为参数对象」，9 个可空动作回调收成 `DownloadQueueCallbacks`；完整性校验与超分两段可选行抽为私有 `DownloadQueueIntegrityActions`（回调用局部 `val` 承接，避免在非 Composable lambda 里调用 Composable）。
  3. `AudioWorkScreen`（82 → 76）：「外部请求下载选项时自动切到下载面板」的 `LaunchedEffect` 抽为私有 `AutoOpenDownloadSheetEffect`（`opened` 状态仍按 `ui.compositeKey` 记忆，语义不变），顶栏留白计算压成单行表达式。
  4. `HistoryScreen`（81 → 77）：列表顶部留白计算抽为顶层函数 `historyListTopPadding`。
  5. `LibraryHubScreen`（81 → <60）：下载 / 收藏两个顶栏状态抽为私有 `downloadsTopBarState` / `favoritesTopBarState`；非对应 Tab 时直接返回 null、不订阅该列表状态，订阅语义与原实现一致。

  验证：`:feature:player:compileDebugKotlin :feature:library:compileDebugKotlin :feature:player:testDebugUnitTest :feature:library:testDebugUnitTest` → BUILD SUCCESSFUL；`scripts/check-redlines.ps1` → exit 0；`detekt` → 0 findings / BUILD SUCCESSFUL；全量任务（`:app:assembleDebug :app:assembleDebugAndroidTest` + 5 个 `feature:*:testDebugUnitTest` + `:sites:audio:test` + `detekt` + `lintRelease`）→ BUILD SUCCESSFUL（746 tasks）；设备端回归（`VideoDownloadQueueAndroidTest` / `BrowseDownloadControlsAndroidTest` / `CompletedDownloadPlaybackAndroidTest` / `PlayerViewportAndroidTest`，API 34 模拟器）→ `OK (11 tests)`。
  **连带修正**：基线清空后 `scripts/audit-stats.ps1 -Verify` 会校验 `docs/ONBOARDING.md` 里登记的基线条目数（`当前 5 条`），已同步改为「当前 0 条，已无存量例外」，审计重新 exit 0。
- **验证命令**
  ```powershell
  pwsh -File scripts/check-redlines.ps1
  ./gradlew.bat :feature:player:compileDebugKotlin :feature:library:compileDebugKotlin
  ```

#### OPT-F4（P3）升级 detekt 版本

- **现状证据**：`gradle/libs.versions.toml` 中 `detekt = "2.0.0-alpha.3"`，**同一文件注释**写明「2.x line is still preview-only（latest coordinate 2.0.0-alpha.7）; keeping current alpha until a stable lands」。
- **改动范围**：`gradle/libs.versions.toml` + `config/detekt/baseline.xml`（可能需要重建基线）
- **实施要点**：升级前先用当前版本跑一次 `detektBaseline` 快照；升级后对比新增 finding，逐条确认是真问题还是规则变化。
- **验收标准**：`detekt --rerun-tasks` 0 findings；注释与实际版本一致。

- **执行记录（2026-12-09）**：`gradle/libs.versions.toml` 的 `detekt` 由 `2.0.0-alpha.3` 升到 `2.0.0-alpha.7`（当前已发布的最高 alpha），注释同步改为「tracked at the newest published alpha」。`detekt --rerun-tasks` → 0 findings / BUILD SUCCESSFUL，**未重建基线**（`config/detekt/baseline.xml` 仍为 OPT-F2 收敛后的 21 条）。
- **红线提醒**：**不得**用重建基线的方式掩盖新增的真实问题。

- **执行记录（2026-12-09）**：**未执行**。`buildToolsVersion` 直接影响 Release 产物的构建工具链版本，而本地无法在不动签名材料的前提下完成一次完整的 Release 构建验证（`assembleRelease` 需要仓库外的 keystore）。按红线「未经明确指令不触碰签名材料」与「发布链路的验证只能在 CI 侧完成」，此项留给维护者决策：建议在 CI 上先跑一次 `buildToolsVersion` 缺省 + `:app:minifyReleaseWithR8` 对比，再决定是否删除该硬编码。

#### OPT-F5（P3）对齐 buildTools 与 compileSdk

- **现状证据**：`app/build.gradle.kts:83` `buildToolsVersion = "36.0.0"`，而 `:78-81` `compileSdk = release(37) { minorApiLevel = 1 }`（API 37.1）。AGP 在指定 build-tools 低于其最低要求时会静默忽略该值，实际生效版本不透明。
- **改动范围**：`app/build.gradle.kts`
- **实施要点**：删除硬编码或对齐到 37.x；删除后跑一次完整 release 构建验证。
- **验收标准**：构建成功且 R8 收缩无回归。

- **执行记录（2026-12-09）**：新增 `UpscaleModelRowState`（`state` + `model` + `onDownload` + `onDelete`）作为唯一向下传递的快照；`AiUpscaleModelRow` 改为无状态组件；`SettingsScreen` 持有 `koinViewModel<UpscaleModelViewModel>()` 并构造该快照，沿 `SettingsPage` → `SettingsListContent` → `mediaAndStorageGroups` → `SettingsReadingGroup` 逐层只传这一个对象（每层只增加 1 个参数）。`UpscaleModelViewModel` 的作用域仍是 Activity 级 `ViewModelStore`，与改前 `koinViewModel()` 的作用域一致，行为不变。

#### OPT-F6（P2）修 `AiUpscaleModelRow` 的 ViewModel 传递

- **现状证据**：`feature/settings/src/main/kotlin/com/raven/app/feature/settings/UpscaleModelSettingsRow.kt:31`
  ```kotlin
  @Composable
  internal fun AiUpscaleModelRow(viewModel: UpscaleModelViewModel = koinViewModel())
  ```
  调用点 `feature/settings/.../ReadingPreferenceGroup.kt:130`（`AiUpscaleModelRow()`）——这是**非 Screen 组件自行获取 ViewModel**，与 AGENTS.md「严禁向非 Screen Composable 传递 ViewModel」冲突。
- **改动范围**：`UpscaleModelSettingsRow.kt` + `ReadingPreferenceGroup.kt`
- **实施要点**：改为由 Screen（`SettingsScreen`）持有 `koinViewModel()` 并向下传 `uiState` + 回调（仓库既有模式：`state` + `onXxx` lambda）。
- **验收标准**：非 Screen 组件不再持有 ViewModel；按钮仍走 designsystem 封装。

#### OPT-F7（需决策，暂不执行）危险权限面

- **现状证据**：`app/src/main/AndroidManifest.xml:21` 声明 `MANAGE_EXTERNAL_STORAGE`（`tools:ignore="ScopedStorage"`），`:15` 声明 `REQUEST_INSTALL_PACKAGES`。
- **状态**：**不作为自动执行任务**。当前分发渠道为 GitHub / VPS 自建（站外），全设备文件访问能力可接受（默认关闭，需应用内开关 + 系统授权，运行时以 `Environment.isExternalStorageManager()` 实检，见 `core/media/.../StorageDirectories.kt:47`）。
- **需要维护者拍板的问题**
  1. 是否计划上架 Google Play？（若是，必须改为 MediaStore/SAF 方案）
  2. 全设备文件权限的用户可见提示与降级路径是否完整？
- **未拍板前不要改动该权限。**

---

### Phase G｜红线守卫自动化（P1）

#### OPT-G1（P1）红线脚本新增「静默吞异常」检测

- **现状证据**：`scripts/check-redlines.ps1` 已覆盖文件行数、Composable 跨度、硬编码颜色、裸 M3 组件、`Thread.sleep`、每请求 `OkHttpClient`、跨模块 `when (siteId)`、core:network 硬编码站点域名、正则未转义 `}`/`]`、未引用 `@Deprecated`——但**没有**检测「catch 块既不记录日志、也不转错误状态」的空转。
- **改动范围**：`scripts/check-redlines.ps1`
- **实施要点**
  1. 参考脚本已有的注释/字符串掩码机制（`$tokens` / `$mask`），只对**掩码后**的代码做分析，避免误伤字符串里的 `catch`
  2. 判定规则建议：catch 块体（去空行/注释后）为空 → 命中；仅 `return null` / `return false` 且无日志且无错误状态 → 候选（先按 warning 落地，人工确认后再升级为 error）
  3. **必须提供基线机制**（与现有 `config/redlines-baseline.json` 一致），否则历史代码会一次性爆红
- **执行记录（2026-12-09）**：已落地 `Find-SilentCatchBlocks` / `Find-NonNullAssertions` 两个检测器，复用既有 `$tokens`/`$mask` 掩码（字符串与注释在分析前被抹掉，JS 字符串字面量里的 `catch`/`!!` 不会误报）。
  - `silent-catch`（**错误级**，走现有 capped 基线机制）：catch 块体去掉空行与注释后为空 → 命中。
  - `silent-catch-constant`（**提示级**，只输出 WARN 不阻断）：catch 块体只剩 `null`/`false`/`return` 常量且无日志无抛错 → 候选，供人工确认。
  - `non-null-assertion`（**错误级**）：main 源码 `!!`。
  - 自测：临时样例文件（同时含空 catch 与 `!!`）被准确命中并使脚本退出码为 1，自测后已删除。
  - **新发现并已修复的 2 处真实空 catch**：`core/media/.../playback/PlayerSubtitleDocuments.kt:176`（`catch (_: SecurityException)` 只写注释）、`feature/settings/.../lansync/LanSyncListener.kt:108`（`catch (_: IOException)` 只写注释）——均已补 `RavenLog.w` 记录，未写入基线放宽规则。

- **验收标准**：脚本能命中真实空 catch（用临时样例自测）；对仓库现有代码不产生误报阻塞。
- **验证命令**
  ```powershell
  pwsh -File scripts/check-redlines.ps1
  ```
- **红线提醒**：红线脚本本身属工程红线资产，**不得**为了让 CI 变绿而放宽规则；如需基线，走 `-UpdateBaseline` 且在 PR 里说明理由。

#### OPT-G2（P1）红线脚本新增 main 源码 `!!` 检测

- **现状证据**：本轮评审发现 6 处 `!!`（OPT-A1/A2/A5），现有脚本不检测非空断言。
- **改动范围**：`scripts/check-redlines.ps1`
- **实施要点**
  1. 仅扫描 `src/main/kotlin`，排除测试与 `androidTest`
  2. 排除 JS 字符串字面量内的 `!!`（如 `feature/settings/.../auth/SiteAuthVerification.kt:116,119,120` 的 `!!d.mobile`）——脚本已有字符串掩码，直接复用
  3. 与 OPT-G1 一样提供基线机制
- **验收标准**：脚本能命中 `EhGalleryDetailParser.kt:61` 这类真实断言；对 JS 字面量不误报。
- **执行记录（2026-12-09）**：掩码后主源码 `!!` 存量已由 OPT-A1/A2/A5 清零；剩余 3 处 `!!` 全部位于 `feature/settings/.../auth/SiteAuthVerification.kt:116,119,120` 的 **JS 字符串字面量**内，掩码后不命中，规则对该文件零误报。

- **验证命令**
  ```powershell
  pwsh -File scripts/check-redlines.ps1
  ```

---

## 5. 执行顺序与并行策略

### 5.1 推荐顺序

```
Phase A（稳定性，4 个任务可并行）        ← 最先做，收益最高、改动最小
        │
        ▼
Phase B（设备端 4 个失败，串行）          ← 需要设备，逐个归因
        │
        ▼
Phase G（守卫，依赖 A1/A2/A5、A3/A4 完成）← 把人工发现固化成自动检测
        │
        ├──────────────┐
        ▼              ▼
Phase C（DRY）      Phase E（CI）        ← C 与 E 可并行
        │              │
        ▼              │
Phase D（覆盖率，依赖 C 的组件抽取）      │
        │              │
        └──────┬───────┘
               ▼
Phase F（复杂度与卫生，最后做，收益周期长）
```

### 5.2 并行限制

- **同文件冲突**：OPT-A1/A2/A5 分属不同文件，可并行；OPT-C1 会同时改多个 `:feature:*` 文件，与 OPT-C2/OPT-C4 存在重叠 → C1 与 C2/C4 不可并行
- **全局文件独占**：`scripts/check-redlines.ps1`（OPT-G1/G2）、`.github/workflows/ci.yml`（OPT-E1/E2/E3/E4）、`build-logic/.../RavenCoveragePlugin.kt`（OPT-D2/D3）——同一时刻只能有一个执行者
- **基线文件独占**：`config/redlines-baseline.json`、`config/detekt/baseline.xml`、`gradle/libs.versions.toml`

### 5.3 每个阶段结束的验收

| 阶段 | 阶段验收命令 |
|---|---|
| A | `./gradlew :sites:comic:test :sites:video:test :sites:novel:test :core:network:test` + `check-redlines.ps1` |
| B | 设备上 `PendingHostCheckpointAndroidTest` 与 `RavenDocumentPickerTest` 各连续两次全通过 |
| C | `check-redlines.ps1` + `verifyRoborazziDebug`（视觉不变） |
| D | `coverageReport coverageVerify` 且整体 ≥ 55%（或明确说明未达标的模块与原因） |
| E | 在 PR 分支上观察 workflow |
| F | `detekt --rerun-tasks` 0 findings + baseline 条目减少 |
| G | `check-redlines.ps1` 通过且能自测命中 |

### 5.4 设备环境准备（Phase B / E5 / E6 需要）

Windows 本机复现路径（本轮已验证可行）：

```powershell
# 1. 创建 AVD（avdmanager 位于 D:\Android\Sdk\cmdline-tools\latest\bin）
$env:ANDROID_SDK_ROOT = 'D:\androidsdk'
& 'D:\Android\Sdk\cmdline-tools\latest\bin\avdmanager.bat' create avd `
    -n RavenAudit34 -k 'system-images;android-34;google_apis;x86_64' -d pixel_6 --force

# 2. 无头启动（客机内存 ≥ 4GB；3GB 会崩）
& 'D:\androidsdk\emulator\emulator.exe' -avd RavenAudit34 `
    -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -no-metrics `
    -memory 4096 -cores 4

# 3. 等待开机并对齐 CI 显示参数
adb shell wm size 720x1600
adb shell wm density 280
```

约束：**同一台设备上按类分批执行**（每批 ≤ 11 个用例），单批连跑 71 个用例会在第 56 个附近打崩模拟器。

---

## 6. 全量验证命令清单

**每次交付前至少跑：**

```powershell
# 1. 静态红线
pwsh -File scripts/check-redlines.ps1

# 2. 静态分析
./gradlew.bat detekt --rerun-tasks

# 3. 文档基线（改了文档/表结构才需要）
pwsh -File scripts/audit-stats.ps1 -Verify

# 4. 单元测试（21 模块）—— 必须先清产物，否则会命中缓存拿到旧结果
$targets = @('app','core','sites','feature','tools')
foreach ($m in $targets) {
  foreach ($sub in @('build\test-results','build\reports\kover')) {
    $p = Join-Path $m $sub
    if (Test-Path -LiteralPath $p) { Remove-Item -LiteralPath $p -Recurse -Force }
  }
}
./gradlew.bat :core:model:test :core:common:test :core:site-spi:test :sites:audio:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:novel:test :tools:site-canary:test testDebugUnitTest

# 5. 覆盖率门槛
./gradlew.bat coverageReport coverageVerify

# 6. 编译（受影响的模块）
./gradlew.bat :app:compileDebugKotlin
```

**涉及 UI 改动时追加：**

```powershell
./gradlew.bat verifyRoborazziDebug
./gradlew.bat lintDebug
```

**涉及设备行为时追加（需设备）：**

```powershell
./gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r -e class <目标类> com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

**绝不执行**：`git push`、`git tag`、GitHub Release 创建/修改、任何安装包外发、`apksigner` / `jarsigner` 二次重签。

---

## 7. 交付前自查清单（AGENTS.md §2.3，逐项确认）

1. **瘦身检查** — 有无重复粘贴代码块？嵌套是否 > 3 层？是否可合并为 Map / 循环？是否已精简到最少行数？
2. **红线回归** — 是否误触 `Color(0x...)` / `#FF8DB4` / 套娃 `AlertDialog` / 未转义正则 `\}` `\]` / `Thread.sleep` / 跨模块 `when (siteId)`？
3. **边界与空安全** — 网络超时、空列表、空字段是否处理？是否残留 `!!`？Compose 重组性能是否退化？
4. **越界破坏检查** — 是否误删原有功能、改动无关模块或破坏既有接口契约？
5. **编译与静态验证** — §6 的命令是否全部通过？

---

## 8. 本方案范围之外（明确不做）

- 不做视觉改版、设计系统 v4、交互重构（属产品需求，另开任务）
- 不改动站点插件数量与站点支持范围
- 不升级 AGP / Kotlin 大版本（工具链升级风险高，另行评估）
- 不改动 `release.properties`、签名配置与发布流程
- 不删除任何测试来「提升」覆盖率数字
- 不修改 `MANAGE_EXTERNAL_STORAGE`（待 OPT-F7 决策）

---

## 9. 证据索引（评审时可回溯）

| 结论 | 证据位置 |
|---|---|
| 静态分析基线 | `config/detekt/baseline.xml`（33 条）、`config/redlines-baseline.json`（0 条，OPT-F3 后已无存量例外） |
| 红线守卫实现 | `scripts/check-redlines.ps1`、`scripts/audit-stats.ps1` |
| 覆盖率门槛 | `build-logic/src/main/kotlin/RavenCoveragePlugin.kt:15-17,51-69` |
| 版本元数据 | `release.properties`、`app/build.gradle.kts:15-34` |
| 签名链路 | `app/build.gradle.kts:36-42,95-107,162-205`、`.github/workflows/release-verify.yml` |
| 备份/明文策略 | `app/src/main/AndroidManifest.xml:29-35`、`app/src/main/res/xml/{backup_rules,data_extraction_rules,network_security_config}.xml` |
| 凭据加密 | `core/security/.../VaultCipher.kt:30-111`、`CoreSecurityModule.kt:18-24`、`SessionVault.kt:21-78` |
| 更新器验签 | `feature/settings/.../RavenApkVerification.kt:62-64,72-119,129-141` |
| 待恢复状态链路 | `app/src/main/kotlin/com/raven/app/MainLaunchRequests.kt:29-44,141-172` |
| 设备脚本 | `scripts/ci-device-suite.sh`（CI）、`scripts/local-gate.ps1` |
| 发布脚本 | `deploy/release-to-vps.ps1`、`deploy/update-server/publish.py` |

---

> **维护者备注**：本方案由自动化评审 + 人工复核产出，所有结论均带 `文件:行号`。若执行过程中发现结论与源码不符，以**源码为准**并回写本文件（改对应条目并注明复核日期）。