# Raven 后续升级独立复核

> **项目状态补注（复核后）**　项目方已确认 Rust 全量迁移验收完成。以下保留独立复核人依据本批材料作出的原始意见，供[全面架构切换](../../plans/2026-12-28-raven-rust-cutover.md)逐项追踪。项目状态与本批复核意见分别记录。

2026-12-28 · 复核人 Codex 独立审查代理 `/root/independent` · 未参与实现，未修改验收台账

**全量迁移未获签收。** 按[原方案 P10](../../plans/2026-12-21-raven-rust-core.md#L286)分别判定如下。即使后续所有构建通过，以下两个架构结论仍需解决代码层面的缺口。

| 验收项 | 独立意见 | 退回范围 |
|---|---|---|
| 业务全部 Rust | 未达标 | P3、P4、P5、P6、P7、P8、P9。宿主可以重试解析，Kotlin 仍选择搜索回退、重定向、恢复策略、解码失败处理和通知策略。 |
| Kotlin 仅 UI | 未达标 | 生产 Kotlin 有业务决策，也有 Keystore、WebView、WorkManager 等必要的非 UI 接入。两者分开列在下文。 |
| 功能与用户数据 | 未验收 | T1、T3–T6、T9、T11。API 24/25/34 模拟器和 ARM64 API 37 的库切换测试均有成功记录。应用级真机体验、完整能力和隐私边界仍需补证。保留 v20、历史 schema 和 Room 对照。 |
| 性能收益 | 保留首组复查，分段复测未再触发，未证明加速 | T7、P10-D。两组各 180 条。首组首帧 P95 两轮均超复查阈值。分段复测两轮分别增加 10.52% 和 3.89%，均小于校准差。每组只有 3 条进程内首次播放，尚不能排除首次播放回归，也不能判定代码导致稳定退化。 |

## 比较对象与权限边界

- [P0 存档](../P0/20261221/baseline.md#L10)记录的迁移前提交为 `2e121004`。本轮交付基线为 `9be4c6330b602b880fa4ec38a5cfb57c6ca8b8a4`，1.2.6 / 63。复核副本为 `.scratch/verify-next`，由集成人导出基线并叠加候选改动，无独立 Git 元数据。按本地计划 `2be55908-1c83-4e87-afd1-c82917755d57` 复核。
- 独立复核只运行轻量脚本和内存 SQL。集成人负责串行构建、Cargo 与设备，以下不把集成人或历史批次的执行记为独立重跑。仅提取核对所需的 XML 用例状态、Cargo 测试结果、设备方法状态、脱敏回放及汇总字段。未访问用户会话、Gradle 完整日志或外部签名材料，未访问公网、改设备、上传或发布。
- 初审副本的 `DatabaseCutover.kt` 和 `scripts/site-isolation.py` 文件 SHA-256 前 12 位分别为 `FF3796F59BB4`、`E9BA7BCE6B22`。复核期间主目录出现修复，逐文件只读比对，第二次增量复查分别为 `A5452BFB8AE6`、`FD5FB8D321E9`。以下注明首轮与增量，行号以对应版本为准。基线、独立副本、主目录的 `release.properties`、`app/site-base.sha256`、基础索引、版本目录、Wrapper 配置及 `settings.gradle.kts` 忽略换行差异后相同。

## 追加复核 · 实测证据

本节更新先前的待测快照，保留下面的首次失败、修复和复验入口。集成人执行副本和主目录的测试，本人独立核对 XML 用例状态、首批 19 份功能设备报告和后续汇编的 26 份报告。两批有重叠，下文分列。设备类型、API 和 ABI 由集成人提供。报告中的方法状态本身不能证明设备型号或当次安装的 APK 摘要。

### A 和 B · 编译产物及测试用例

| 来源 | 复核方法 | 实际结果 |
|---|---|---|
| [主线 JVM](jvm.csv) | 依每一行的模块、任务读取副本 `build/test-results/<task>/TEST-*.xml`，按 testcase 统计并对照 testsuite 头及 CSV | 21 模块、712 套、4,027 项，其中 4,015 通过、12 跳过，错误和失败均为 0。每个模块的数值相符。 |
| [桌面](desktop.csv) | 同法核对主目录的 XML | 8 个模块、13 套、55 项通过，零跳过、错误和失败。主目录单独的 `:tools:site-canary:workerTest` 另有 5 项通过。 |
| Cargo | `build/raven-plan-verify/rust-default.txt` 和 `rust-optional.txt` 的逐项状态及结果行相互核对 | 主线 9 组 837 项、可选端 35 组 92 项，均无失败、忽略或过滤。可选端包含 `canary_live_sites_match_staged_manifest_and_verify_ed25519_bundle`。没有据此判定 fmt 或 clippy。 |
| Debug | 复核副本 `app/build/outputs/apk/debug/output-metadata.json` 与文件存在性 | `com.raven.app.debug`、`1.2.6-debug`、63。未据此判定普通与指标构建行为相同，也未核定每份设备报告对应的测试 APK 摘要。 |

12 个跳过项均属基准测量。日志 4、诊断报告 2、阅读内存 3、下载分类 2、万文件冷热扫描 1。最后一项明确为 `NativeLocalCatalogTest.compareColdAndWarmScansOnTenThousandFiles`。未把跳过计为通过。

重点 XML 有 `NativeSqliteConnectionTest` 12、`CutoverDatabaseTest` 16、`FileDownloadRecoveryContractTest` 2、`RustCoreStartupVerifierTest` 6、`SiteOrderingTest` 11、`HomeFeedProjectionTest` 3、`HomeViewModelTest` 15。账号与站点组依次为 Iwara 12、R34v 5、Hanime 9、账号 ViewModel 9、4KHD 4、HohoJ 14。这些套件均无跳过或失败。冻结注册表 3 项，ExHentai 相关的 `EhSitesPluginTest`、`EhRawResponseToCompleteResultTest`、`EhOriginalImageTest` 分别 14、8、6 项，后面三组同时含其他共享场景。

**源码追溯限制** 刷新后的副本与主目录并非完全相同。复核时 `DatabaseCutover.kt` 摘要前缀分别为 `A5452BFB8AE6` 和 `E17F096E883B`，主目录增加 API 注解并将 SDK 0 走 NIO 限于 Windows。两者的 Android 24/25 改名分支和 v20 检查一致。`SignedUpdateReplay.kt` 分别为 `BBB9E91BD06F` 和 `A1D8898DA11C`，主目录新增章节列表响应、精准 ID 和图片 URL 断言。报告可核对其实际记录，不把副本编译归为覆盖此后所有变更。

### C · 首批逐方法回读

下列文件位于本地 `build/raven-plan-verify/devices/`，省略 `.txt`。逐次读取方法名、状态码和结尾计数，要求开始 1 后成功 0，分开读取中间证据码 2。首批 16 份报告共 69 次成功方法调用，追加数据库复测 3 份 18 次，合计 87 次，含同一方法在不同阶段、设备或清单上的执行。每次有对应的 OK 总数及 `INSTRUMENTATION_CODE: -1`，未见失败或跳过状态。该数只覆盖指定功能报告，计时批次单列，不能推断首次运行全部通过。

| 设备 | 报告 | 成功调用 | 覆盖 |
|---|---|---:|---|
| ARM64 真机 API 37 | `arm-database` | 6 | `CutoverBootstrapAndroidTest` 包含版本或身份不匹配、过时快照、损坏快照、缺库恢复、改名失败、初始化与 Room 回读。 |
| 模拟器 API 24、25、34 | `emulator-5564-db2`、`emulator-5566-db2`、`emulator-5568-db3` | 6 + 6 + 6 | 三份方法名和 ARM64 的 6 个用例一致。集成人确认各次启动后读取 `ro.build.version.sdk`，端口与 API 按表中顺序对应。24/25 的旧系统替换路径与 34 的对照路径均有成功记录。 |
| ARM64 真机 API 37 | `arm-media`、`arm-recovery` | 8 + 3 | 文件源撤权、读断取消、忽略 Range、ETag 变化，局域网缓存媒体及本地检查。另有 HALF、VERIFIED、PUBLISHED 三次独立恢复成功标记。范围为库测试包。 |
| 模拟器 API 27 | `api27-legacy` | 1 | 旧系统读取状态，不下载 DEX。 |
| 模拟器 API 34 | `iso-2b`、`iso-3` | 8 + 8 | 两份方法集合相同，每份均有 SiteIsolation 2、WorkPluginIsolation 4、SiteCatalogUpdate 2，包含旧包、篡改和回滚。 |
| 模拟器 API 34 | `api34-pilot2`、`api34-allreplay` | 1 + 1 | 14 和 156 条独立观测。方法成功仍包含下述 4 个受阻能力键。 |
| 模拟器 API 34 | `api34-ui7`、`api34-pin8`、`api34-tablet` | 8 + 6 + 2 | 频道与大字体重试、推荐页旋转返回、常用分类与隐藏项顺序、Room/Rust 及 Media3 队列、已完成作品断网播放，平板重跑两条排序方法。 |
| 模拟器 API 34 | `api34-regression` | 10 | 账号列表 2、4KHD 末页解码与阅读缓存 1、Room/Rust 读写对照 7。该报告不含 API 34 的 `CutoverBootstrapAndroidTest`。 |
| 模拟器 API 36 | `api36-optional`、`api36-soak2` | 4 + 1 | 可选端目录与兼容性、锁屏播放。锁屏结果单列在下文。 |
| 模拟器 | `widget-before`、`widget-after` | 1 + 1 | 两次微件方法均通过。单凭状态不能核定参数及 PID，不能据此声称系统重启通过。 |

### T3 和 T9 · 首批双清单、回放与台账交叉验证

1. 首批直接检查 `build/site-isolation/v2` 和 `v3`。revision 分别为 12 和 13。39 个活跃站加独立样站各有匹配的 DEX，两个通道的实际文件摘要、worker 和独立旧包一致。旧 mangacopy 匹配历史清单标注的 `f181e1ae` 摘要且不同于当前包。coserslove 和 cospie 在两套目录均无 DEX。40 个可下载身份有 38 个唯一站点摘要，hanime1、missav、pornhub 共用一个，连同 worker 共 39 个下载摘要。历史对照夹具不算入下载。
2. [批次清单](batch.json)记录的 pilot、all、v3 索引三份输入和[回放表](replay.csv)、[待测表](pending.csv)两份输出 SHA-256 全部重新计算一致。逐行核对 170 条设备观测的键、批次、入口、结果、执行器、回退和可用摘要。v3 专项附带的 14 条观测与 pilot 相同，只计一次。pilot 使用版本 99，不能直接套用站点 v3 版本。
3. 逐站核对[站点表](sites.csv)的基础索引版本、摘要、v3 版本、活跃包摘要及受阻与回退计数，41 行相符。相比初审 1,754 键副本，主目录恰有 170 个更新键变化，对应的 `replay.csv` 行号、引擎与回退字段一致，6 条旧的链接委托证据仍有保留。回放 170 键和待测 687 键互斥，并集恰好为 857 个更新键。首批四站共核验 30/116，缺 mangacopy 24、copynovel 24、hanime1 16、asmr100 22。
4. 166 个已核验键中，10 个正常场景由 DEX 完成，80 个宿主调用含 78 个链接解析和 everia 两个错误场景。另有 76 个错误场景记录一次工作进程转宿主，其中 4 个为四站搜索错误、72 个为全站列表错误。该数字代表回放中观测的路径，不能直接解读为 76 个站点故障，也没有证明正常全链路由 Rust 独立执行。
5. 4 个受阻键分别为 ExHentai 与 jmcomic 的 429 和 503。前者基础和更新均返回 AuthRequired，请求均为 0。后者基础、工作进程、宿主的请求数均为 8/0/8，缺少工作进程收到受控响应的证据。保留受阻。另有 687 个未覆盖键，其中 217 个缺旧缓存、148 个缺成功对照、154 个缺异常对照、78 个仅向默认列表注入错误、44 个缺更新后账号流程、30 个缺拒绝访问、16 个缺评论回放。
6. 复核归档 `build/raven-plan-verify/initial-indices/v2.json`、`v3.json` 的 SHA-256 前缀为 `cc9362188bbd`、`3f306d829539`，后者完整摘要匹配 `batch.json` 的 index。双方站点摘要映射及 worker 摘要相同。本节对应首批档案，HohoJ 多图与 worker 的后续改动须按新包摘要独立验证。

### A–C · 主目录 XML 和最终设备表复核

按 [JVM 表](jvm.csv)逐模块遍历主目录对应任务的 712 份 XML。逐项读取类、用例名及失败、错误和跳过标记，与套件头、分模块合计和前次副本用例集合逐项比对，均相符。4,027 项中 4,015 通过、12 跳过。主目录文件时间为本机 00:56–01:41。相同用例名可包含修订过的断言，不能据此推定每项都重新执行过。

[设备方法表](device.csv)列 26 份报告、114 次成功调用、64 个不同的完整类名与方法名组合。逐份重算 SHA-256，按顺序匹配每次开始和成功、末尾 OK 计数及运行结束码。三次 ARM64 恢复的阶段标记逐项一致。中间事件码 2 和计时循环均未计入。按表中设备信息分组，API 24、25、27、34、36、37 各有 6、6、5、71、9、17 次。

| 与首批的关系 | 本次采用的报告 | 成功调用 |
|---|---|---:|
| 保留 15 份 | 首批数据库、媒体、阶段恢复、旧宿主、界面、平板、回归、微件、可选端与锁屏报告 | 69 |
| 替换 4 份 | `api34-pilot3`、`api34-allfinal`、`iso-2final`、`iso-3final` 分别替换 `api34-pilot2`、`api34-allreplay`、`iso-2b`、`iso-3` | 1 + 1 + 8 + 8 |
| 新增 7 份 | `api27-ui-x86`、`api34-optional`、`api34-cover`、`api34-extra2`、`api34-native2`、`api34-boundary`、`api36-queue` | 4 + 4 + 4 + 5 + 1 + 5 + 4 |

新增 27 次中有 11 个方法未在其余 19 份中出现。API 27 的 5 次含两次旧宿主方法。按集成人记录，复跑配对为 `x86/candidate.apk` 和 `finish2/tests.apk`。前者含 `lib/x86/libraven_parsers.so`，内置站点 DEX 摘要仍为首批 `d0be6069f8d0`。后者无原生库。小屏分类排序、大字体重试及旧宿主结果适用于该组合，不能扩展为新 HohoJ 宿主包在 API 27 的验证。API 34 的新增方法覆盖升级、备份、传输、原生边界、过期结果、播放旋转及画中画。API 36 新增队列的优先级、修复、重开及离线播放。

### T3、T4 和 T9 · HohoJ 与 worker 复测

1. 重算[复测清单](recheck.json)中 `finish2`、`finish3` 的四个 APK 摘要，全部一致。两个候选主包摘要相同，内置站点 DEX 为 `9ee060f5f3de`。两套测试 APK 均无原生库，内含索引及各 42 份 DEX 与对应暂存目录逐字节相符。每套含 39 个活跃站、1 个样站、worker 和旧包夹具，两个冻结站均无 DEX。
2. 相较首批归档，v2 和 v3 索引仅变更 worker 摘要及 hohoj 条目的包摘要。新索引分别为 `08708f619f3e`、`32c0d06889e0`，worker 为 `b1514e7a3d84`。HohoJ 从 `dcac02e0a2e2` 变为 `3494e56c3d06`。所有前缀均取 SHA-256 前 12 位，实际按全值核对。
3. 重算 pilot、all、索引三项输入和本地 `build/raven-plan-verify/replay-latest/` 两项 CSV 输出，均与复测清单摘要相符。逐条比对设备回传 14 + 156 键、入口、执行引擎、回退次数、摘要及受阻响应。两套隔离测试各附 14 条与 pilot 相同的记录，未重复计数。仅[四行 HohoJ](hohoj-recheck.csv)的包摘要变化，覆盖首批表对应行后与本次完整输出逐字段相同。待测表逐字节相同。仍为 166 核验、4 受阻、687 待测，更新覆盖率未增加。
4. HohoJ 的四条回放由两条宿主链接解析、429 与 503 各一次工作进程转宿主组成。多图选择的直接证据另见主目录 `HohojSitePluginTest.kt:21–52` 的两种缓存状态及解析结果断言、`HohojCoverAndroidTest.kt:55–62,101–128` 的多图输入、503 重试、内存和磁盘复读。对应 JVM 用例及 `api34-cover` 方法均成功。这些证据仍缺更新 DEX 独立完成多图正常列表的对照，保留该范围的验收缺口。

### D · 首屏与首帧的首批对照

**保留首帧 P95 的复查标记。两轮都测得候选版尾部较慢，但现有证据不足以归因于代码改动。** 首轮的差异集中于环境异常的末批，第二轮的高值来自两个不同情境。不能据此宣称已排除回归。

独立按 `build/home-timing-ab/` 的 18 份方法报告重算，未调用项目统计函数。每批含一次开始、10 次样本状态、一次成功，原始序号 1–10 连续。各组 3 批，每批一个仪器化进程，合计 180 次，失败、缺失、跳过均为 0。逐行核对[测量表](performance.csv)的组别、序号、滑动窗口、时长、帧计数、来源和占比，文件摘要与[汇总](timing.json)相符。全部使用 Window 指标，未记录丢失回调。对全组、每进程首次及后续三种口径分别重算中位数及最近秩 P95，均与汇总相符。

两版均为 API 34 x86_64 模拟器上的 1.2.6-debug / 63，基线与候选 APK 摘要前缀分别是 `cdfa70ba7973` 和 `455cea9a2c16`。首页在引导完成后计时，到首张可点卡片为止。首帧从点击前到相同作品的 Media3 首帧状态更新。进程内首次指每批第一条，不能作为进程冷启动计时。

| 组别 | 首页 P50 / P95，ms | 首帧 P50 / P95，ms | 首帧首次 P50 / P95，ms | 首帧后续 P50 / P95，ms |
|---|---:|---:|---:|---:|
| 基线校准 1 | 993.46 / 2359.52 | 978.61 / 2480.70 | 1833.91 / 2480.70 | 876.38 / 1245.41 |
| 基线校准 2 | 1492.27 / 2862.09 | 1541.20 / 2676.84 | 2328.94 / 2676.84 | 1478.01 / 2317.55 |
| 第一轮基线 | 1908.31 / 5612.18 | 1748.92 / 4993.24 | 2598.55 / 2861.73 | 1734.40 / 4993.24 |
| 第一轮候选 | 2145.33 / 6031.86 | 1886.27 / 6277.69 | 2755.31 / 7565.54 | 1797.99 / 5844.17 |
| 第二轮基线 | 909.44 / 2394.63 | 886.01 / 1935.81 | 1935.81 / 1978.34 | 862.26 / 1037.04 |
| 第二轮候选 | 725.54 / 2636.89 | 812.57 / 2972.57 | 2054.64 / 2972.57 | 772.66 / 1050.71 |

- **全组判据** 每组 30 次的 P95 是从小到大第 29 条。首帧校准 P95 差 196.14 ms。候选较基线分别增加 1284.45 ms（25.72%）和 1036.76 ms（53.56%），都大于当轮基线 10% 和校准差。中位数第一轮增加 137.35 ms，第二轮减少 73.45 ms。首页未连续达到复查阈值。第一轮基线 978/978 帧、候选 964/964 帧都超过截止时间，饱和的超时帧比例不能支持两版同样流畅。
- **第一轮末批** 两版各自最慢两条均集中在 21–30 号。候选末批首帧中位数 5420.97 ms，前两批分别为 1725.70、1797.07 ms。候选末批滑动窗口中位数也升至 8384.31 ms。该批文件的本地时间为 01:20:39–01:26:42，HohoJ 类文件与 `video.jar` 写入于 01:22:05，worker 测试 XML 于 01:22:48 写入，与运行备注中并行编译的时间相符。首轮基线末批也有异常高值，时间重叠无法单独证明原因。保留完整主结果，只作敏感性检查时，两版同时取前 20 条，P95 为 2598.55 和 2600.32 ms，差 1.77 ms，样本数低于原判据。
- **第二轮重启后** 运行备注记录轮间重启 AVD，文件时间显示 01:26:42 至 01:29:44 间隔约 3 分钟。第二轮改为候选先跑。候选最高值为第 20 条 3172.32 ms，次高为第 1 条 2972.57 ms，分别是同进程后续与首次。只看每组 27 条后续播放，P95 差 13.67 ms（1.32%）。每组仅 3 条首次播放，首次 P95 实际取最大值。两轮首次中位数均约慢 6%，需要增加独立进程样本。校准均早于重启，未测出重启后的环境波动范围。
- **复验要求** 固定 APK、测试数据、显示条件与编译优化，避免与编译或其他设备负载重叠。分段降温后重新做基线校准和交替测量，独立报告首次及后续。可用 `--batch 1` 每组采足 30 次首次播放。若重新校准后仍连续超限，再拆分导航、播放器准备、解码及首帧回调耗时。旧批次不能被复测覆盖。

### D · 分段复测

**首组的复查标记继续保留。分段复测未再次达到持续超限条件，仍无稳定加速证据。** 两组各 180 条，候选主包与测试包均发生变化，分别报告，不能合并计算 P95 或据此归因于降温。

逐批从 `build/home-timing-cooled/` 提取 18 份方法报告的原始时间、帧数、滑动窗口与状态。每份一次开始、10 条连续样本和一次成功。180 条全部成功，均为 Window 帧指标，未记录丢失回调。逐字段核对[分段测量表](cooled.csv)和文件摘要。对全组、每批首次及后续分别重算首页、首帧、超时帧比例、垂直同步间隔异常比例的中位数及最近秩 P95，与[分段汇总](cooled.json)和本地汇总相符。按同一判据重算，四项两轮均未触发。

两次基线校准与两轮对照均沿用首组基线 `cdfa70ba7973`。本组候选主包 `987759079db6` 和测试包 `782153f83acb` 与上述 `finish3` 相符。按运行备注和集成人说明，校准前及各轮开始前均冷启动专用 AVD，复测期间无并行编译。文件时间显示第一轮按基线先行、第二轮按候选先行，每 10 条交替一次。AVD 冷启动与每批进程首次播放分别记录。

| 组别 | 首页 P50 / P95，ms | 首帧 P50 / P95，ms | 首帧首次 P50 / P95，ms | 首帧后续 P50 / P95，ms |
|---|---:|---:|---:|---:|
| 基线校准 1 | 683.04 / 2282.92 | 722.85 / 2081.87 | 1791.26 / 2081.87 | 720.44 / 859.85 |
| 基线校准 2 | 984.78 / 2497.78 | 946.40 / 1859.14 | 1859.14 / 1954.92 | 937.46 / 1100.93 |
| 第一轮基线 | 694.05 / 2194.08 | 709.34 / 1702.53 | 1702.53 / 1838.06 | 666.51 / 1032.82 |
| 第一轮候选 | 925.73 / 2404.08 | 939.50 / 1881.67 | 1881.67 / 1905.28 | 901.85 / 1108.99 |
| 第二轮基线 | 924.28 / 2370.61 | 884.36 / 1788.61 | 1788.61 / 1864.63 | 877.66 / 1024.58 |
| 第二轮候选 | 717.24 / 2283.22 | 762.45 / 1858.23 | 1858.23 / 1997.35 | 735.30 / 947.49 |

- 首帧 P95 的基线校准差为 222.72 ms。第一轮候选增加 179.14 ms（10.52%），只超过 10% 比例线，第二轮增加 69.62 ms（3.89%）。首页 P95 第一轮增加 210.01 ms（9.57%），第二轮减少 87.39 ms（3.69%），均未超过首页校准差 214.86 ms。
- 两轮两版各自最慢的三次首帧都来自第 1、11、21 条。每组 30 条的 P95 恰为三次进程内首次播放的中位数。每组其余 27 次的 P95 第一轮增加 76.18 ms，第二轮减少 77.09 ms。全组首帧中位数先增加 230.16 ms，后减少 121.91 ms，方向随运行顺序改变。首次播放仍需增加独立进程样本，真机收益仍待验证。

### D · 锁屏记录与性能边界

[锁屏测量表](playback.csv) 120 行，elapsedMs 和 advancedMs 均严格递增，逐行 `lagMs = elapsedMs - advancedMs`，均为播放中、1 倍速、零 underrun。最后一行经过 1,800,011 ms，播放前进 1,799,900 ms，落后 111 ms，全程差值为 −149 至 111 ms。对应 API 36 模拟器方法用时 1,803.494 秒。`BackgroundPlaybackAndroidTest.kt:95–109` 同时检查锁屏状态和隐私通知。该结果只支持模拟器合成媒体的持续播放。仍需 ARM64 实机锁屏，不能用本表证明首页、首播或整机加速。

## A–D 初审记录与复验范围

| 环节 | 亲自检查 | 仍需核验 |
|---|---|---|
| A 静态、Rust、JVM、JNI | 基线仓库 `git diff --check 9be4c633` 退出 0，只覆盖已跟踪差异。副本只读执行边界扫描和覆盖核心函数，逐条复核 25 次命中。独立执行下表 Python 测试和 T1 SQL 负例。 | 缺少独立的 Wrapper、Cargo、JNI、完整构建静态门禁、截图和基准配置运行。按[原方案 A](../../plans/2026-12-21-raven-rust-core.md#L199)和本轮集成命令重跑，核对必跑方法、跳过、原生拒绝与首次失败。 |
| B 普通与指标 Debug | 核对默认模块、版本、Debug 目标和测试脚本的安装边界。 | 本人未独立编译或安装两套 APK。依[原方案 B](../../plans/2026-12-21-raven-rust-core.md#L219)分别留存产物摘要、ABI、测试 runner、设备与执行结果。 |
| C 全站双路径与专项 | 核对 39+2 身份、全部能力键、双清单合成方法、回环注入、版本选择及强制用例检查，详见下文。 | 本人未跑设备。本轮只允许合成样本与回环，[原方案 C](../../plans/2026-12-21-raven-rust-core.md#L241)中的公网调用、VPN 与真实授权链路分列受阻。离线重建注册表不能证明应用进程或设备重启后仍可用。 |
| D 同机性能 | 核对采样时间点、顺序、失败记录、P95 阈值及离线统计负例。 | 未独立重测[原方案 D](../../plans/2026-12-21-raven-rust-core.md#L274)的 ARM64 微基准与端到端路径。缺全量 JNI、数据库、下载吞吐、拖动恢复、CPU、内存的对照与噪声范围。 |

| 复跑命令 | 结果 |
|---|---|
| `python -B -m unittest discover -s scripts/tests` | 副本首轮 8 项通过，主目录首次增量 10 项通过，增加中间状态识别后 11 项通过，均无跳过。含缺草稿、历史包替代、缺方法、跳过、计时缺项和增量回放检查。 |
| `python -B -m unittest discover -s tools/site-canary/tests` | 8 项通过，零跳过。告警与反馈由离线替身测试。 |
| `python -B -m unittest discover -s deploy/update-server/tests -p test_publish_sites.py` | 首轮 9 项通过，2 项缺 OpenSSL 而跳过。仅在当前进程将 Git 自带 OpenSSL 目录加到 PATH 后重跑，11 项通过，零跳过。范围限站点发布器合成测试。 |
| `pwsh -File tools/plugin-bench/check-rust-boundary.ps1 -Strict` | 复现入口。本人仅在内存执行脚本至第 1062 行的 `Invoke-BoundaryScan` 和 `Get-CoverageErrors`，未落盘报告、未执行 `-SelfTest` 或 CLI 尾部退出判断。21 默认模块 2,241 文件、9 可选模块及 v2 源集 105 文件，未登记规则命中 0，覆盖错误 0。 |

## T1 数据恢复的首轮缺陷和增量复查

首轮副本 `core/database/.../DatabaseCutover.kt:75–84,109–124` 只检查 Room 身份行存在。通过该检查的快照可能先替换主库，随后在 `CoreDatabaseModule.kt:79–81` 调用 Rust `connection.rs:375–387` 时因版本过高拒绝打开。

独立实验使用 Python sqlite3 3.49.1 的内存库，读取 `core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json`，运行 35 张表、索引和 `setupQueries`，写入一条合成收藏。在三个输入上分别运行首轮 `verify` 的完整性、外键、FTS、身份行和关键计数 SQL。

| 输入 | 预期 | 首轮 SQL 条件 | 增量代码检查 |
|---|---|---|---|
| 原版 v20 | 接受 | 接受，计数 1 | 接受 |
| 仅改 `PRAGMA user_version=21` | 拒绝 | 接受，计数 1 | 版本检查拒绝 |
| v20，仅改 `room_master_table` 中 id 42 的 `identity_hash` 为 `bad` | 拒绝 | 接受，计数 1 | 身份检查拒绝 |

独立实验确认的是 SQL 漏检，未产生真实文件覆盖。增量 `DatabaseCutover.kt:39–47,70–112,120–140` 现在先校验版本及身份，主库尚存时从主库重做快照，缺库且有未封存写入时停止。独立比对 `RavenDatabase.kt:177–179` 的身份常量与 v20 schema 一致。增量 `CutoverBootstrapAndroidTest.kt:69–101` 增加原件字节保留及同计数新进度两次重开验证。修复后的 6 个方法在 API 24、25、34 模拟器及 API 37 ARM64 真机均通过，另有 API 34 的 7 个 Room/Rust 读写对照方法。未据此认定旧版在真实用户设备发生过数据丢失。以下为复验入口。

```powershell
.\gradlew.bat :core:database:testDebugUnitTest --tests "*NativeSqliteConnectionTest" --tests "*CutoverDatabaseTest"
.\gradlew.bat :core:database:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.raven.app.core.database.CutoverBootstrapAndroidTest" "-Praven.rustAbis=$abi"
adb shell am instrument -w -r -e class com.raven.app.RoomRustWriteComparisonAndroidTest $runner
```

## T2–T10 对照

行号对应本批复核版本。下列命令为复验入口，执行结果只按上表及后续有来源的记录认定。设备只使用专用隔离环境、合成库和 Debug，`$runner` 指向 `com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`。

| 任务 | 核实的行为与差距 | 复验入口和通过条件 |
|---|---|---|
| T2 巡检 | `tools/site-canary/build.gradle.kts:56–62` 将 `run` 绑定到 `:buildRustHost`。首轮 `Main.kt:16–20` 只校验加载和契约，增量增加 `NativeHttpBridge.defaultTrustAnchorsForNative()`，在站点循环前初始化信任根。工作流 `site-canary.yml:40–45` 先自检。 | `./gradlew.bat :tools:site-canary:run --dry-run` 和 `--args="--self-check"`。核对空输出目录可启动、隔离移走动态库时失败且零请求。自检没有执行 `CanaryHttpClient.kt:104` 的真实 HTTP 连接。 |
| T3 双清单与防跳过 | `scripts/site-isolation.py:22–53` 要求六个隔离和两个更新方法各有一次开始、一次成功并校验总数。两端设备脚本 `.sh:134–140,232–238`、`.ps1:207–214,288–301` 均调用该检查。首轮路径筛选漏两个回放文件，增量 `ci.yml:151–162` 补齐，抽取的 Bash 分支语法检查通过。 | 按[离线夹具说明](../../../../scripts/README-site-validation.md)用真实旧源码 `f181e1ae` 构建。同一构建分别执行 `pwsh -File scripts/ci-device-suite.ps1 -Suite isolation-v2` 和 `isolation-v3`，API 34 每套 8/8，移除草稿后必跑方法失败。另验 API 27 `compatibility` 的零 DEX 请求。普通四站批次的跳过不可合并进专项。 |
| T4 反馈 | `IwaraFeedSource.kt:176–190` 在异常时复核会话代次。检查了 `IwaraSitePluginTest.kt:28,55`、`R34vAccountTest.kt:19`、`HanimeAccountTest.kt:23`、`SiteAccountViewModelTest.kt:40` 的离线失效/晚到场景。4KHD 冷启动失败重试见 `FourKhdCapabilityFixturesTest.kt:22`。HohoJ 懒加载图和允许域见 `listings.rs:1427`、`HohojParser.kt:57–77,260–277` 和 `HohojSitePluginTest.kt:21`。 | `./gradlew.bat :sites:video:test :sites:gallery:test :feature:settings:testDebugUnitTest :feature:browse:testDebugUnitTest`。再以测试机复现登录与切号、首页到大图、解码与缓存重开，核实 CDN 无凭据。真实账号不在本轮权限内，三个反馈不能只凭夹具关闭。 |
| T5 分类排序 | `SiteSwitcherDrawer.kt:119–153`、`SiteSwitcherListing.kt:62–65` 对可见常用项按类型过滤，搜索和启动默认站独立控制，动态排序不可拖动。`SiteOrdering.kt:50–65` 对集合及原顺序做保护，`PinnedSiteGrid.kt:99–105` 提供类别与无障碍入口。 | `./gradlew.bat :feature:browse:testDebugUnitTest --tests "*SiteOrderingTest" :feature:browse:verifyRoborazziDebug` 和 `SiteSwitcherReorderAndroidTest.kt:32,75`。核对视频交换后漫画及隐藏槽位不动，重开、取消置顶、横屏、大字体、明暗主题需实测。 |
| T6 下载 | `VideoDownloadQueueAndroidTest.kt:164–182,287–306` 含 Room 与持久 Rust 对照及重开。`FileDownloadRestartAndroidTest.kt:82–94,118–164` 对半程、校验后、发布后三阶段检查代次、手动暂停、删除、完成次数与摘要。前两阶段的测试数据源会重写完整合成内容，不能证明 HTTP 只传了剩余字节。 | `pwsh -File scripts/verify-file-recovery.ps1 -Serial $env:ANDROID_SERIAL` 需三次跨进程恢复。另查 `AudioFileDownloadSourceStreamingAndroidTest.kt:123,126,175` 的 Range、ETag、撤权，`FileDownloadRecoveryContractTest.kt:153` 的配额模拟及 `CompletedDownloadPlaybackAndroidTest` 的实际断网播放。 |
| T7 体验 | `SiteChannelsAndroidTest.kt:276` 覆盖大字体、空页和失败重试。`HomePlaybackTimingAndroidTest.kt:83–87,115–152` 在引导完成后计时，终点为可点击卡片、首帧和返回锚点。增量 `scripts/home-playback-timing.py:93–144` 区分刷新率、缺回调和样本来源。 | 按[计时说明](../../../../scripts/README-site-validation.md)交替运行 `compare --samples 30 --batch 5 --rounds 2` 后 `summarize`。复核校准波动、失败数和 P95，避免把 Activity 启动等同于进程冷启动，或把帧间隔当作超时帧。 |
| T8 台账 | 下文核对所有旧键、24 个新键和 25 次平台命中。扫描器仅能检出已定义的模式。 | `pwsh -File tools/plugin-bench/check-rust-boundary.ps1 -SelfTest` 和 `-Strict`。分别留存负例、误报排除和完整源码集结果。 |
| T9 回放 | 增量 `SignedUpdateReplay.kt:20–65` 使用校验过的基础包，比较输入与结果并记录宿主、DEX 或回退。`SignedBundleReplay.kt:97–153` 每站只覆盖两个链接场景与 429/503，链接明确由 APK 委托。 | [专项入口](../../../../scripts/README-site-validation.md)必须设置 `ravenReplay=true`。用 `python -B scripts/site-isolation.py check-replay $report --index build/site-isolation/v3/index.json` 复核摘要、重复、缺项和受阻。即使该次 156 项均有记录，也须继续核对其他逐能力键。 |
| T10 可选端 | `stage-wasm-plugins.ps1:27–46,70–87` 比对活跃 ID 和暂存文件，`canary_40_sites_contract.rs:67–168` 查内容、摘要、类别。Android `AndroidRavenV2Runtime.kt:123` 仍用 `raven-v2.db`，Windows `DesktopRuntime.kt:37–55` 用独立目录。下文列出注册次序风险。 | 先 `pwsh -File scripts/stage-wasm-plugins.ps1 -BuildMissing`，再 `cargo test --locked --manifest-path rust/Cargo.toml -p raven-plugin-host --test canary_40_sites_contract`、`pwsh -File scripts/verify-v2.ps1 -Full`。可选 Android 另跑 `V2UpgradeCompatibilityAndroidTest`，最后去掉开关复编默认 Android。 |

## 39 个活跃站与两个冻结站 · 实测回填前快照

独立用 Python 标准库从 `SiteModels.kt` 解析 ID，从 `SiteManifest.kt` 解析每一组，再与[基础索引](../../../../app/src/main/assets/site-base-index.json)、[逐站表](../../plans/2026-12-21-raven-rust-sites.csv)和[逐能力表](../../plans/2026-12-21-raven-rust-capabilities.csv)交叉比对。初审逐能力表文件 SHA-256 前 12 位为 `82A9DCD11787`。结果限此快照，后续回填另算。

- 主清单 VIDEO 13、COMIC 6、SERIAL_COMIC 6、PHOTO 11、AUDIO 1、NOVEL 2。基础索引 schema 2 / revision 10 有 39 个 active、2 个 retired。身份、状态含义、入口和活跃分组均匹配。逐站表 41 行均为「未提交 / 未验收」。39 个活跃站的历史「基础包索引版本」均比当前索引低 1。两个冻结身份在当前索引均为 retired v4。按 P10 保留旧版本，当前结果须另附实际版本和摘要。
- 以 `(siteId, 能力, 插件来源, 场景)` 为键，与 `git show 9be4c633:docs/superpowers/plans/2026-12-21-raven-rust-capabilities.csv` 对照。1,754 行、1,754 个唯一键。旧 1,730 行没有删改。`4kup`、`cosplaytele`、`coswives`、`hipmh`、`leakgallery`、`mangacopy` 各增加目录 base/update × 正常/错误 4 键，全部标为未测。
- base 897 行，其中 881 行为桌面 JNI/JVM 夹具，4 行为历史 DEX 观察，12 行未测。update 857 行，其中 851 行执行引擎未测、6 行宿主链接委托，857 行回退计数均未测。首批 update 为 mangacopy 33、copynovel 31、hanime1 23、asmr100 29，合计 116 行。全站回放定义的 156 个 update 键全部存在，尚须核对实测结果与摘要。
- `coserslove` 和 `cospie` 各 20 条 base 记录，无 update 键。核对 `SiteModels.kt:136,168–169`、`SiteRegistry.kt:44–50,95–108,132` 和 `FrozenSiteRegistryTest.kt:36,52,64` 的历史读取、浏览和主机发现边界。`RustTransportAndroidTest.kt:134–146` 直接断言 cospie 记录可用。仍需分别验证两站历史收藏、断网下载可读，切站、搜索、发现、预热和更新下载均排除。
- ExHentai 的 29 条 base、29 条 update 独立保留。仅豁免实际授权。无授权门槛、脱敏回放、共享账号和不同域名的隔离见 `EhSitesPluginTest.kt:149`、`EhRawResponseToCompleteResultTest.kt:114,180`、`EhOriginalImageTest.kt:52`。不得以 E-Hentai 结果替代。

## 25 次平台调用的归属

核对[登记表](../../../../tools/plugin-bench/rust-boundary-allowlist.json)的 16 条规则，对应 14 份文件、24 个行号、25 个调用位置。P4 共 10、P5 共 9、P6 共 4、P9 共 2。登记粒度是文件与规则类别，不能据此豁免整个类的业务审查。

| 模块与文件行号 | 命中数 | 平台职责与限制 |
|---|---:|---|
| `:core:security` · `CoreSecurityModule.kt:21,29,46,55,64` | 5 | 为会话、隐私锁、WebDAV、TTS、局域网信任配置各自的应用私有容器。 |
| `:core:security` · `SessionVault.kt:115`、`PrivacyLockStore.kt:45`、`WebDavCredentialStore.kt:37`、`NovelTtsSourceStore.kt:49`、`LanSyncTrustStore.kt:50` | 5 | 各构造路径获取私有偏好容器，Android Keystore 负责密钥。锁定尝试与会话代次决策另审。 |
| `:feature:settings` · `GalleryUnlockActivity.kt:97,189`、`SiteAuthSession.kt:71`、`WebViewChallengeHtmlTransport.kt:277` | 4 | 系统 WebView 打开图集、翻页、认证与挑战。准入及提取逻辑仍有 Kotlin 参与。 |
| `:feature:settings` · `GalleryUnlockActivity.kt:178`、`SiteAuthVerification.kt:64`、`WebViewChallengeHtmlTransport.kt:322,326,378` | 5 | 图集轮询、挑战保存、DOM 稳定检查及空闲释放用 UI 定时回调。 |
| `:app` · `RavenBackgroundMaintenanceWorker.kt:97` | 2 | 同一行分别调用 WorkManager.getInstance、enqueueUniquePeriodicWork。调度参数由 Rust 727 返回。 |
| `:core:media` · `GalleryRetryWakeupWorker.kt:78–79` | 2 | WorkManager 获取实例并提交一次唤醒。重试决定见同文件 48–52 行。 |
| `:core:common` · `RustCoreStartupVerifier.kt:35`，`:core:media` · `NcnnImageUpscalerBridge.kt:127` | 2 | 前者抛出原生启动错误，后者记录超分库不可用并返回 false。均未在该捕获点调用 Kotlin 业务替代。 |

## T11 执行链与阻断条件

以下为生产源代码的成功和失败分支追踪。按 P10 的职责标准，只要能从 Kotlin 独立选择请求、恢复、回退或任务，就不能宣称业务全部迁出。

| 路径 | 成功分支 | 失败分支、影响及复验要求 |
|---|---|---|
| 站点 P5/P9 | `PublicSitePlugin.kt:145–175` 调用 worker 并处理结果。 | 同文件 `387–414` 可直接委托或失败后执行宿主适配器，`IwaraFeedSource.kt:81–108` 自行决定追加标签请求。按 T9 记录入口、完整结果和实际回退次数，正常用例需排除宿主额外执行。 |
| 传输 P3 | `RavenHttpClient.kt:655–676` 通过原生 open、next 取得响应头。 | `308–390,420–451,677–685` 处理取消、超时、域名、跳转和异常关闭，仍有 JVM 路由与准入判断。需用 `RustTransportAndroidTest` 补取消、读断、重定向和跨域凭据检查。 |
| SQLite P4 | `CoreDatabaseModule.kt:74–100` 调用原生 schema 初始化和事务连接。 | Kotlin 决定何时恢复、建库和替换文件。见 T1。生产依赖 `core/database/build.gradle.kts:36–38` 仍有 Room runtime、ktx 及编译器，不能先删除旧对照。 |
| 下载 P6 | `FileDownloadEngine.kt:311–347` 按原生调度结果推进并持久化。 | `288–307` 按 `supportsFileExecutor` 选择执行器并处理异常。DAO 分支存在，尚无其在正常生产链被命中的结论。按 T6 验证执行器、取消、同代次及实际文件。 |
| 播放 P7 | `PlayerEngineListener.kt:74–78` 在首帧回调更新状态。 | `87–118` 仍由 Kotlin 判断合轨、视频解码失败与降级。重验首帧、解码失败、进度和音轨唯一性。 |
| 后台 P6/P8 | `RavenBackgroundMaintenanceWorker.kt:30–56,85–101` 执行维护计划与周期请求。 | `59–79` 自行判断通知、隐私遮蔽和失败步骤处理，取消会重抛。重验 `RavenBackgroundMaintenanceWorkerTest`，并验证重启后无重复调度。 |

### 可选端注册次序复查

首轮 `shared/core-bridge/.../BundledWasm.kt:28–32` 校验摘要后先调用 `loadWasmPlugin`，返回后才检查 ID 和类型。若清单自身身份错配且摘要匹配，可能检查失败后仍留下已注册插件。增量核对 `BundledWasm.kt:32`、两端 `RavenCoreBridge.*.kt:60–64`、`UniffiBridgeDelegate.kt:260–261` 及 `rust/crates/raven-ffi/src/lib.rs:493–507`，确认预期 ID 和类型已传入 Rust。`raven-plugin-host/src/lib.rs:411–429,473–487` 让内置与签名注册共用检查，错配在写入之前返回。桌面端 `RavenCoreBridgeTest.kt:36–56` 对应的方法在 XML 中通过。API 36 目录、类别和摘要检查已有结果，但还缺 Android 独立错配后 `listPlugins()` 不变的证据。只影响 T10，默认 Android 未使用这套注册表。

### 需要分列的设备与故障证据

| 专项 | 本轮独立复核范围与缺口 |
|---|---|
| 网络切换与 VPN | `CopyVersionComparisonAndroidTest.kt:68–96` 有代理、网络句柄和 DNS 前提。未独立执行移动网络切换或 VPN 分流，需检查实际连接和旧池淘汰。 |
| 备份与恢复 | 本轮副本 XML 的 `NativeBackupRoundTripTest` 9 项、`BackupRestoreIntegrityTest` 22 项全部通过。仍缺真机应用级备份还原和重启数据核对。 |
| 偏好导入失败 | `SettingsPreferenceImportTest.kt:111,132,163,198` 有异常类型、标记写入、重开与旧库保护，副本该类 5 项均通过。仍需设备上断点恢复和迁移标记核对。 |
| 微件重启 | `WidgetRestartAndroidTest.kt:29–60` 未传 `widgetPhase` 时只验渲染。分别传 before、after 才检查 PID 变化。两份报告均有成功方法，实际桌面点击和系统重启恢复另验。 |
| 媒体故障 | ARM64 版本的 `BackgroundPlaybackAndroidTest#lockedScreenSoakKeepsPlaybackAlive` 需带 `-e ravenSoak true` 跑足 30 分钟。现有 30 分钟结果来自模拟器。PiP、投屏断开、恢复前台、无双声或自动全屏均未独立实测。 |

**交付自查** 已核对职责与重复路径、代码红线和发布边界、错误与取消、变更范围、轻量检查。独立构建、完整 P1–P8 重跑、全站和真机复验仍不充分。未替集成人签收，未改台账的独立验收状态。
