# P9 残余边界审计与平板补测台账

## Batch 26 快照

按[交接记录](../../../HANDOFF.md)的批次口径，违规从 418 条降至 **37 条**，减少 91.1%。`kotlin_fallback` 和 `kotlin_preparse` 均为 0。[平台桥登记表](../../../../../tools/plugin-bench/rust-boundary-allowlist.json)的 11 条规则对应本次 `bridges.csv` 的 17 条已登记记录，另计于违规表之外。

下表逐行保留本地 `scratch/boundary-post-p9-batch26/boundary.csv` 的路径、行号和 Symbol。行号对应快照，Symbol 可能是邻近变量名。周期维护第 97 行重复命中，按两条计。A 为 P3、P4、P9 仍需迁移或清理的实现，B 为平台接入、旧数据导入或依赖 Room 退役的兼容入口。B 仍计入 37 条，登记前须核查实际执行链。

Batch 27 并行处理后，经协调者统一复扫确认：
- **边界违规已从 `37` 条降至 `29` 条（`-8`，较 `418` 累计消除 `93.1%`）**：
  - `java_network` `16 -> 12`（`-4`：`SiteConnectionWarmer.kt:153` 与 `SiteTagBridgingCallFactory.kt:18/21/47` 已消除，仅余 `ExternalPublicHttp` 1、`RavenOkHttpPool` 2、`SignedOriginNetwork` 3、`:feature:settings` WebView 4、`:tools:site-canary` 2）；
  - `room_write` `15 -> 11`（`-4`：`LibrarySearchIndex.kt` 的 `migrateFrom8..11` 已移除；`RoomTransactionRunner` 与 `dropTriggers`/`rebuildIndex` 因 `RustDeviceContractTest` 显式覆盖无 Rust 事务而保留）；
  - `service_retry=4`、`prefs_store=1`、`native_load_fallback=1`、`kotlin_fallback=0`、`kotlin_preparse=0`。
- **站点夹具 `allMissing` 已从 `6` 降至 `2`**（Hitomi `op=1` 3 次与 `op=319` 1 次已清零，`:sites:comic` 达成 `0 missing`，仅余下表 `262` 与 `186`）；另 `:core:database` ops `500/504` 940 处 `missing` 与 `:core:media` op `140` 3 处 `missing` 均已清零（`0 rejected`）。

### java_network（16）

| 仓库路径与行号 | Symbol | 分类 | 保留原因 | 退出条件 |
| --- | --- | --- | --- | --- |
| `core/network/src/main/kotlin/com/raven/app/core/network/ExternalPublicHttp.kt:74` | `openCall` | A | 公共请求仍经 Call.Factory 创建调用 | Rust 接管外部读取、重定向与取消后移除工厂入口 |
| `core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt:43` | `sharedBase` | A | 共享 OkHttp 基座仍配置连接池、DNS 和代理 | 全部消费者迁出并验证连接复用与代理隔离后删除 |
| `core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt:67` | `site` | A | 拷贝站点按网络路由创建调用 | Rust 接管网络绑定并通过直连、代理、VPN 对照 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SignedOriginNetwork.kt:77` | `registry` | A | 签名来源工厂按标签或主机选择通道 | Rust 接管来源识别和隔离路由后删除工厂 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SignedOriginNetwork.kt:85` | `id` | A | 未匹配签名来源时转交 legacy | 普通来源全部走 Rust 且未知来源不泄露凭据后删除分支 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SignedOriginNetwork.kt:86` | `id` | A | 签名来源交给隔离客户端 | Rust 等价验证来源、地址和请求头隔离后移除 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SiteConnectionWarmer.kt:153` | `call` | A | 站点预热创建 HTTP 调用 | Batch 27 核对预热不再直接建调用，并验证取消和超时 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SiteTagBridgingCallFactory.kt:18` | `delegate` | A | 媒体工厂接收站点标记 | 媒体请求原生携带站点身份后移除适配器 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SiteTagBridgingCallFactory.kt:21` | `rawSiteId` | A | 无内部标头时直接委托 | 无标记请求也走已验证的原生通道后删除 |
| `core/network/src/main/kotlin/com/raven/app/core/network/SiteTagBridgingCallFactory.kt:47` | `tagged` | A | 补齐标签后转交客户端 | 验证内部标头不出站且原生路由一致后删除 |
| `feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/GalleryUnlockActivity.kt:97` | `UnlockContent` | B | WebView 打开图库解锁首页 | 保留交互式解锁期间只允许加载授权页面，替换流程后删除 |
| `feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/GalleryUnlockActivity.kt:189` | `view` | B | WebView 切换图库页 | 验证翻页目标受限且不自主重试后登记，取消交互翻页后删除 |
| `feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthSession.kt:71` | `loadPage` | B | 认证 WebView 在阶段和主框架校验后加载页面 | 验证导航与会话隔离后登记，替换登录流程后删除 |
| `feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/WebViewChallengeHtmlTransport.kt:277` | `onPageFinished` | B | 挑战 WebView 加载目标页 | 核实只执行已批准的挑战导航后登记，取消挑战依赖后删除 |
| `tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClient.kt:41` | `proxy` | A | 独立探测工具构建带代理的客户端 | 探测工具改用 Rust 传输并对齐代理行为 |
| `tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClient.kt:138` | `call` | A | 探测工具仍以 OkHttp 发起请求 | 迁移实际探测并比对响应、超时与取消后移除 |

### room_write（15）

| 仓库路径与行号 | Symbol | 分类 | 保留原因 | 退出条件 |
| --- | --- | --- | --- | --- |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:21` | `execute` | A | Room 执行 op 50 生成的 FTS 批次 | 迁走调用方并核对事务原子性后删除执行器 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:28` | `migrateFrom8` | A | 旧版 8 的 FTS 升级入口 | 验证原生从版本 8 升级及索引一致后删除包装 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:29` | `migrateFrom9` | A | 旧版 9 的 FTS 升级入口 | 验证原生从版本 9 升级及索引一致后删除包装 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:30` | `migrateFrom10` | A | 旧版 10 的 FTS 升级入口 | 验证原生从版本 10 升级及索引一致后删除包装 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:31` | `migrateFrom11` | A | 旧版 11 的 FTS 升级入口 | 验证原生从版本 11 升级及索引一致后删除包装 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:32` | `installTriggers` | A | Room 安装搜索触发器 | 新库与升级库均由原生幂等安装后删除入口 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:33` | `dropTriggers` | A | Room 移除搜索触发器 | 原生维护事务覆盖移除及回滚后删除入口 |
| `core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt:34` | `rebuildIndex` | A | Room 执行索引重建 | 原生重建并通过搜索结果对照后删除入口 |
| `core/database/src/main/kotlin/com/raven/app/core/database/NativeRoomTransaction.kt:34` | `execute` | A | JNI 借 Room 写连接执行 SQL | 退出 RoomTransactionRunner 并验证取消、回滚及 Flow 通知 |
| `core/database/src/main/kotlin/com/raven/app/core/database/NativeSchemaMigration.kt:26` | `migrate` | B | Room 升级回调执行 op 507 的 DDL | 历史升级链与回滚验证完成，移除 Room Migration 注册 |
| `core/database/src/main/kotlin/com/raven/app/core/database/NativeWriter.kt:323` | `statements` | A | Room 批写缓存编译语句 | 批写改走原生事务并移除 Room 语句缓存 |
| `core/database/src/main/kotlin/com/raven/app/core/database/NativeWriter.kt:327` | `statement` | A | Room 批写按 SQL 编译语句 | 验证原生绑定、插入结果及失败回滚后删除编译分支 |
| `core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabase.kt:195` | `build` | B | 兼容构建仍可创建 Room 数据库 | 迁出 DAO、兼容和对照入口后移除生产 Room 依赖 |
| `core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabaseSeed.kt:8` | `onCreate` | B | Room 建库回调安装触发器和默认书架 | 仅保留原生建库且通过重复启动验证后注销回调 |
| `core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabaseSeed.kt:15` | `seed` | B | Room 绑定默认书架参数并执行种子 SQL | 验证原生初始化中断恢复及书架唯一性后删除 |

### service_retry（4）

| 仓库路径与行号 | Symbol | 分类 | 保留原因 | 退出条件 |
| --- | --- | --- | --- | --- |
| `app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt:97` | `constraints` | B | 周期维护获取 WorkManager 实例 | 确认只按 op 727 返回值执行后登记，替换调度器后删除 |
| `app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt:97` | `constraints` | B | 同一行提交唯一周期任务，CSV 第二条记录 | 验证周期、约束和唯一工作策略无二次决策后登记或随调度器删除 |
| `core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryRetryWakeupWorker.kt:70` | `constraints` | B | 下载唤醒获取应用级 WorkManager | 核实只执行 op 727 计划后登记，替换调度器后删除 |
| `core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryRetryWakeupWorker.kt:71` | `constraints` | B | 按任务 ID 提交唯一唤醒工作 | 核对延迟、网络约束与去重策略后登记，替换调度器后删除 |

### prefs_store（1）

| 仓库路径与行号 | Symbol | 分类 | 保留原因 | 退出条件 |
| --- | --- | --- | --- | --- |
| `core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsDataStore.kt:163` | `createDataStore` | B | 旧设置导入读取 DataStore，未启用原生 SQLite 时仍可用旧存储 | 退出旧模式并验证导入标记、重启幂等和失败恢复后移除工厂 |

### native_load_fallback（1）

| 仓库路径与行号 | Symbol | 分类 | 保留原因 | 退出条件 |
| --- | --- | --- | --- | --- |
| `core/common/src/main/kotlin/com/raven/app/core/common/RustParsers.kt:52` | `load` | A | load 捕获链接错误并返回 false | 迁移旧调用及测试到强制加载，缺库、错误 ABI 和协议负例通过后删除捕获 |

## 站点夹具剩余 allMissing=6

按 Batch 26 夹具汇总拆分。这里统计原生未返回帧的次数，与静态违规和媒体 op 140 分开计数。

| 操作 | 次数 | 验证与退出条件 |
| --- | ---: | --- |
| Hitomi `1` | 3 | Batch 27 处理 `HitomiSearch.kt` 的二进制索引分页，复跑异常输入及分页顺序 |
| Hitomi `319` | 1 | Batch 27 处理 `HitomiProtocol.kt` 的索引节点，复核无效节点语义 |
| 图库规则 `262` | 1 | `PhotoRulePlugin.kt` 与 `RustDeviceContractTest.kt` 共用协议，设备测试对损坏的 JSON 断言 null，改帧时须同步迁移负例 |
| 视频 `186` | 1 | 该次来自历史测试 `PublicVideoDetailTest.kt` 对错误码 4001 的 null 断言，迁移测试契约后复核 |

## 平板补测清单（待平板在线补测）

按批次记录，平板自 Batch 22 起离线。以下均未在本批执行。PowerShell 从仓库根目录运行，仅连接目标平板或先用 `ANDROID_SERIAL` 指定当前序列号。核对型号 `25079RPDCC`、API 37、ABI `arm64-v8a` 后使用同批 Debug 产物。仅覆盖安装，不清数据，不操作正式包。

```powershell
adb devices -l
adb shell getprop ro.product.model
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.cpu.abi
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
adb install -r .\app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb install -r .\core\database\build\outputs\apk\androidTest\debug\database-debug-androidTest.apk
adb shell pm list instrumentation
```

检查数据库测试 APK 含匹配的 Rust SQLite 库，站点隔离用例具备 `draft.json`。按[更新测试记录](../../P5/20261224/p5-armed-and-update.md)核对 Debug 私有目录中的 `worker.dex`、`mangacopy.dex`、`copynovel.dex` 和 `hanime1.dex`。缺少可信夹具时标记受阻。

```powershell
adb shell am instrument -w -r -e class com.raven.app.RustDeviceContractTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e class com.raven.app.core.database.CutoverBootstrapAndroidTest com.raven.app.core.database.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e class com.raven.app.RoomRustWriteComparisonAndroidTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e class com.raven.app.SiteIsolationTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e class com.raven.app.LocalCommentLikesAndroidTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e class com.raven.app.SiteCatalogUpdateAndroidTest -e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

**第七项 NativeSettingsBootstrapAndroidTest 受阻。** 当前仓库未找到该类，无法核实固定包名和 runner。待补齐后用下列命令从已安装的两个测试包发现并运行唯一匹配类。若属于其他模块，先核实其测试 APK 和 runner。JVM 的 `SettingsPreferenceImportTest` 与 `SwitchablePreferencesDataStoreTest` 不能抵扣设备项。

```powershell
$matchesFound = @(foreach ($runner in @(
    'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner',
    'com.raven.app.core.database.test/androidx.test.runner.AndroidJUnitRunner'
)) {
    adb shell am instrument -w -r -e log true $runner | ForEach-Object {
        if ($_ -match '^INSTRUMENTATION_STATUS: class=([\w.]+\.NativeSettingsBootstrapAndroidTest)\s*$') {
            [pscustomobject]@{ ClassName = $Matches[1]; Runner = $runner }
        }
    }
}) | Sort-Object ClassName, Runner -Unique
if (@($matchesFound).Count -ne 1) { throw '设置启动测试缺失或归属不唯一' }
adb shell am instrument -w -r -e class $matchesFound.ClassName $matchesFound.Runner
```

逐类保存首次输出、执行数、跳过原因与复测结果。核对原生装载、升级和重启后的数据、隔离行为、更新切换与回滚。零用例、假设跳过和仅列举用例均不能计为通过。

### P6 / P7 手动检查（待平板在线补测）

- [ ] P6 在临时 SAF 目录下载，撤销授权后重启，核对明确报错、任务状态和部分文件。重新授权后验证续传与成品完整性。
- [ ] P6 在隔离测试存储中模拟空间不足，检查写入失败、临时文件和重试次数。释放空间后恢复下载，核对长度和摘要，避免占满用户存储。
- [ ] P7 使用 Media3 播放本地和网络样本，验证首帧、拖动、暂停恢复、断网重连、字幕空标记与倒退定位。自动播放不得自动全屏。
- [ ] P7 进入和退出画中画（PiP），切后台、锁屏、操作媒体控件后解锁，检查进度、音频焦点、通知和会话释放，记录崩溃、ANR 或重复播放。

## P10 独立验收

**未开始 / 未验收。** 依据[迁移计划 P9、P10](../../../plans/2026-12-21-raven-rust-core.md)和[启动及构建矩阵](fail-closed-and-build-matrix.md)，独立验收人仍需重建候选、复跑正反例并追踪实际执行者。

| 全局结论 | 状态 | 尚需核实 |
| --- | --- | --- |
| 业务全部 Rust | 未验收 | 全链路决策、执行及禁用旧路径的证据 |
| Kotlin 仅 UI | 未验收 | 全部生产源集和平台桥的职责 |
| 功能与用户数据 | 未验收 | 全站能力、升级恢复、更新回滚及真机完整性 |
| 性能收益 | 未验收 | 同机同条件端到端对照、失败样本及退化复验 |
