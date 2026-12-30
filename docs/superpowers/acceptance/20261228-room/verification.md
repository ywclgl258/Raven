# Rust 主库与 Room 回读测试隔离

2026-12-28，Android 客户端 1.2.6 / 63，历史库 v20。沿用[数据库启动与中断恢复](../20261228-database/verification.md)的格式和操作。设备验证限于离线、无窗口、只读的 x86_64 模拟器。没有操作平板、正式安装或用户片库。

## 存储边界

- [生产模块](../../../../core/database/build.gradle.kts)保留普通 Kotlin 记录、查询接口、订阅和 Android 文件桥。由 [Rust 事务执行器](../../../../core/database/src/main/kotlin/com/raven/app/core/database/DatabaseTransactionRunner.kt)管理主库。批量写入仅交给实际持有 Rust 连接的执行器。阅读统计使用操作 `86`、`87`、`88`，Rust 路径缺少 SQL 时直接报错。
- [历史库定义](../../../../core/database/src/testFixtures/kotlin/com/raven/app/core/database/RavenDatabase.kt)、35 个 Room 实体、DAO、投影和转换器均在 `testFixtures`。数据库测试和应用对照包共享同一套实现。34 种普通记录双向映射逐字段核对，FTS 表只在夹具中保留 Room 定义。测试经操作 `507` 获取 Rust 升级语句，用历史 schema 校验结果。Room 回读和写入对照可以发现数据差异，升级语句本身没有第二套独立实现。
- `:core:database:verifyRoomIsolation` 随 `testDebugUnitTest` 和 `check` 执行。Debug、Release 的生产编译和运行依赖均无 Room 或 AndroidX SQLite。KSP 导出到 `build/roomFixtures` 的 v20 与[历史文件](../../../../core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json)逐行相同，身份为 `74047ca8c105f67faf8f8bac9b4f65da`。
- 逐个检查数据库编译产物的 1,319 个 class 文件，没有 Room 或 AndroidX SQLite 引用。读取两个 ABI 的普通 Debug APK 的 DEX 类定义表，应用均有 Rust 连接执行器，无 Raven 生成的 Room 实现、实体或数据库夹具。独立数据库包和应用对照包各有 `RavenDatabase_Impl` 及 37 个 DAO 实现。应用仍包含 WorkManager 自用的 `WorkDatabase_Impl` 和 Room 运行时。

## 验证结果

| 范围 | 证据 |
|---|---|
| Rust 工作区 | 877 项通过，无忽略 |
| JVM | 数据库 265 项、片库 244 项、设置 236 项、媒体 349 项、站点 SPI 101 项通过，共 1,195 项。另有媒体性能基准 6 项未开启 |
| 独立数据库测试包 | API 24、25、34 各 47 项通过。核对类名、方法名、开始与结束状态，三个版本及[迁移前名单](../20261228-database/device.csv)一致。覆盖旧库升级、FTS、回滚、进程中断、偏好导入、备份恢复和两次重开 |
| 应用对照包 | API 34 共 21 项通过，含 Room 和 Rust 写入对照 7 项、设备契约 10 项、图库导入 1 项、视频队列 3 项。加密恢复另发出 7 条性能采样，均为状态 2，未计入通过数 |
| R8 混淆 Debug | API 34 通过全部 5 项。验证独立站点 DEX、路由、便携备份、回环图片加载和 Rust 收藏查询。冻结身份必须保留记录入口，浏览和主机发现均不能返回该冻结身份 |
| 构建与静态检查 | 默认 ARM64 Debug 应用和两套测试包构建成功。x86_64 独立数据库包与 ARM64 应用的 Rust 库各 20 个可装载文件区段在裁剪符号前后一致。应用和数据库 Lint 及全库 Detekt 无报告项。文档基线、工程红线、Rust 边界自测与严格扫描通过 |

[设备逐项结果](device.csv)记录 141 次独立测试、21 次应用对照和 5 个压缩包检查。未在 ARM64 上执行，也未运行真实网络或锁屏长测。

## 本轮复验入口

使用仓库 Gradle Wrapper 分别构建。x86_64 使用 `-Praven.rustAbis=x86_64`。普通 Debug 和混淆 Debug 的输出路径相同，需在下一次构建前保留当前验证产物。

- 先运行 `:core:database:testDebugUnitTest`，检查 `verifyRoomIsolation` 和导出的 v20。另运行 `:feature:library:testDebugUnitTest`、`:feature:settings:testDebugUnitTest`、`:core:media:testDebugUnitTest`、`:core:site-spi:test`。
- `:core:database:assembleDebugAndroidTest` 生成自测包，只允许以 `com.raven.app.core.database.test` 为目标。应用对照使用 `:app:assembleDebug` 和 `:app:assembleDebugAndroidTest`，在隔离模拟器上按清单中 4 个测试类执行。
- `:app:assembleDebug -Praven.r8Smoke=true` 在同一模拟器执行 `com.raven.app.debug/com.raven.app.RavenR8SmokeInstrumentation`。离线前置条件见下文。最后去掉两个构建属性，恢复默认 ARM64 Debug 产物。

## 失败与复验

1. 应用对照初跑 21 项中有 1 项失败。WorkManager 引入的 Room 2.7.0 与测试使用的 2.8.5 对通知函数使用不同的 Kotlin 模块后缀。[测试通知器](../../../../app/src/androidTest/kotlin/com/raven/app/RustCommitNotifier.kt)按原函数名和唯一的 Set 参数匹配，缺失或重名均会失败。[写入对照](../../../../app/src/androidTest/kotlin/com/raven/app/RoomRustWriteComparisonAndroidTest.kt)同时收集 Rust 和 Room 两条独立订阅，比较写入前后的完整收藏列表，保留表失效通知与重开检查。
2. R8 冒烟包关闭调试标志，在离线模拟器首次执行时缺少固定站点包，站点与备份失败。按[设备测试脚本](../../../../scripts/ci-device-suite.ps1)在临时 Debug 沙箱预置经过 [APK 固定摘要](../../../../app/site-base.sha256)校验的只读 DEX，回读验证后安装同一混淆包。备份通过，站点仍有一项断言失败。
3. R8 映射指向原冒烟用例第 92 行。账号菜单由宿主包装，错误检查了包装类的加载器。[加载器检查](../../../../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/AccountReadMenu.kt)只观察底层实现的类加载器。[重新构建的冒烟包](../../../../app/src/r8Smoke/kotlin/com/raven/app/RavenR8SmokeInstrumentation.kt)要求整套基础插件共用独立的 `DexClassLoader`，不改变正式摘要和插件分发方式。

## 可追溯产物

下表列出本地测试证据的 SHA-256。APK 和原始日志不纳入仓库。应用对照与 R8 使用同一只读模拟器内的临时 Debug 包名。回退本批代码时一起还原构建依赖、测试夹具和记录映射。保留 v20 文件以及启动、损坏保护和事务回归检查，禁止以旧快照覆盖后续写入。

| 本地文件 | SHA-256 |
|---|---|
| `build/raven-route-verify/20261228-room/database.apk` | `96ae21e9e4a7c575db55d0ef30e4b01fec0271c4b0a2b31b4dc1c7b5ea9885be` |
| `build/raven-route-verify/20261228-room/app.apk` | `99462366aca72abe377e009c4fd4eb712ae5e7e16f156bd530c56810b028f898` |
| `build/raven-route-verify/20261228-room/comparison.apk` | `f3a09475f2c5a7bc06ad9c2f06eea03aed01eaf06c22ca1b147a28df95c9eb3c` |
| `build/raven-route-verify/20261228-room/final-smoke.apk` | `a37b92a9cbe45a37339904a5e45799fea512588ab3a9554dec425693904042c3` |
| `build/raven-route-verify/20261228-room/api24/full.txt` | `4bfd6fd98b7f581751da9479ff8b913979445154df5f4498e4a87f7a3e54ebfd` |
| `build/raven-route-verify/20261228-room/api25/full.txt` | `18f2bdb27f859e61a4d023f937addaa7bda650a029736f282b9f5767009bfc03` |
| `build/raven-route-verify/20261228-room/api34/full.txt` | `b4ea2a36d5b5bb9b21cf36dc5b0f3ab99502e73ce647d1681e2321244998ca19` |
| `build/raven-route-verify/20261228-room/retry34/compare.txt` | `51454ec0da7fa6723c34573be26fcc1e79bda0fa8c61f287bdb55b6fddaf6f99` |
| `build/raven-route-verify/20261228-room/retry34/final-smoke.txt` | `70f5a3981a670726d597af1d81edc29e5b66ebbdb76bfabe696500d9f5a7f6ee` |
| `core/database/build/outputs/apk/androidTest/debug/database-debug-androidTest.apk` | `6725b13bae2c41939c538337ce4ed2ac917b9381dff52208a9f7822200ee96f9` |
| `app/build/outputs/apk/debug/app-debug.apk` | `8e70b6e560a22903ba556602e8b848512a5dc6729a23291f3af396f8da01194d` |
| `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` | `2f437455302729d6de5eea5129ac3a180961d9a0c9d73d5d1571d9999280b50f` |
