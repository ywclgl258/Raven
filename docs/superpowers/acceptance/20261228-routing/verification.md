# 公开站点只读路由切换对照

2026-12-28 在 API 34 x86_64 模拟器上，先跑新宿主，再用保存的旧宿主重放同一组夹具。应用均为 `com.raven.app.debug` 1.2.6-debug / 63。设备对照只涉及本地测试响应和临时签名更新。未在平板安装应用，未改正式签名、站点包或发布通道。

## 结果

[逐项记录](routes.csv)将两版的入口、执行方、回退次数、插件摘要、受阻原因和请求计数逐项比较。两版观测一致。切换的是 [Rust 操作 874](../../../../rust/raven-parsers/crates/raven-core/src/sites/public_route.rs) 在宿主侧的分派决策，表中执行方表示谁处理了站点请求。

| 场景 | 每版样本 | 基础包请求 | 更新后工作进程请求 | 更新后宿主请求 |
|---|---:|---:|---:|---:|
| 四站正常读取 | 10 | 18 | 26 | 0 |
| 四站搜索 503 | 4 | 15 | 15 | 15 |
| 全站列表 429、503 已核验 | 74 | 128 | 130 | 124 |
| 宿主链接解析 | 78 | 无 | 无 | 无 |
| 受阻，未计入核验 | 4 | 见明细 | 见明细 | 见明细 |

- 166 项核验中，工作进程独立完成 10 项，宿主直接完成 80 项，工作进程转交宿主一次 76 项。另有 687 个更新键不在本轮样本中。
- 4 个受阻场景保持原判。ExHentai 的两次读取在请求前要求认证。JMComic 在两个状态码下均由宿主读到测试响应，工作进程请求数为 0，无法确认它对受控错误的处理。
- 请求数记录本地 HTTP 适配器调用。每版的基础包列来自独立对照读取，另外两列属于更新后的实际路径。链接解析不发起请求，明细留空。受阻行的“一致”只表示两版遇到相同阻碍。
- 两版的拷贝漫画列表、搜索、图集及拷贝小说详情均比基础包各多 2 次调用。下一步对照请求用途、镜像尝试顺序和缓存命中。列表错误中 `manwa2` 的工作进程和宿主请求数也不同，需保留独立计数。当前证据不能推断线上耗时或请求冗余。

## 复查依据

两版的内置站点索引和基础解析器摘要文件相同。旧包来自本机 `build/raven-plan-verify/finish3/candidate.apk`，早于本轮切换。该对照覆盖实际构建产物，未将两版间的其他源码变化隔离成单变量实验。

| 输入 | SHA-256 |
|---|---|
| 旧 Debug APK | `987759079db625e710d63f96d8346382160248428ceeff41c234308c0298d7f3` |
| 新 Debug APK | `0a826985ea65b381792725f6cb24574fa6ae0483a1aaa4e909c0f2227b094b5a` |
| 共用 AndroidTest APK | `761596f9cbf9f16f52e1607cd15599aed277b086befd23df0b99534e1bcb2c39` |
| v3 r13 索引 | `32c0d06889e02f676a3ca43c59a30d7098de201d2738ead0fd9263512c014420` |
| 工作进程 DEX | `b1514e7a3d84608ece823cf9cd5888584eaae4f13d364b84b7af50d584bcc31d` |

1. 用仓库 Wrapper 执行 `:app:assembleDebug :app:assembleDebugAndroidTest`，指定 `-Praven.rustAbis=x86_64` 与 `-Praven.siteTestAssets=../build/site-isolation/v3`。在隔离模拟器上更换宿主，保留同一测试 APK。
2. 每版各运行两次独立的 instrumentation，参数为 `-w -r -e ravenIsolationSchema 3 -e ravenReplay true`。分别选择 `SiteCatalogUpdateAndroidTest#deviceSwitchesToTheUpdatedPackageAndRollsBack` 和 `SiteIsolationTest#allPackagesLoadAndPublicPageParsesOutsideHost`。两版都得到 14 项四站回放与 156 项全站回放。
3. 用[记录脚本](../../../../scripts/record-site-replay.py)分别校验原始结果和 v3 索引，输出到不同目录。按站点、能力、场景和入口匹配记录。[四站](../../../../app/src/androidTest/kotlin/com/raven/app/SignedUpdateReplay.kt)和[全站](../../../../app/src/androidTest/kotlin/com/raven/app/SignedBundleReplay.kt)用同一条状态消息的 `ravenRouteCounts` 记录基础包、工作进程和宿主的请求数。受阻计数来自 `ravenReplayBlocked` 末三列。

Rust 全特性测试 844 项通过。公开站点、评论及互动、账号列表和调用策略的 JVM 测试在切换前后各 50 项通过。默认 ARM64 Debug 构建、Lint、Detekt、红线与统计校验通过，Rust 边界扫描 0 违规、25 处登记桥接。
