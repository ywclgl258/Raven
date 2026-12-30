# Rust SQLite 启动、恢复和读写边界验证

2026-12-28，默认 Android 客户端 1.2.6 / 63，数据库 v20。使用临时数据库和独立测试包，未在平板安装、启动或更换任何应用。三个模拟器完成后均已关闭。

## 先复现再验证

[启动回归](../../../../core/database/src/test/kotlin/com/raven/app/core/database/NativeSqliteConnectionTest.kt)新增的两个用例在 Kotlin 实现上均失败。相同用例经 [Android 入口](../../../../core/database/src/main/kotlin/com/raven/app/core/database/CoreDatabaseModule.kt)调用 [Rust 操作 569](../../../../rust/raven-parsers/crates/raven-core/src/database/cutover.rs)后通过。

| 输入 | 切换前观察 | 现在的结果 |
|---|---|---|
| 日志为 `SWITCHED`，主库非空但已损坏，旁边有一份可用快照 | 启动失败时快照已被删除 | 先验证主库。拒绝启动，保留主库、快照原始字节和阶段日志 |
| 缺失主库，已验证的快照旁有非空日志 | 写入模拟 WAL 后，启动没有抛出预期错误 | 对 `VERIFIED` 和 `SWITCHING` 分别检查 WAL 与回滚日志。拒绝恢复，主库仍不存在，快照和日志内容不变 |

### 恢复和回退边界

- 创建库之前先检查日志阶段，异常文件类型、未知阶段、超过 64 字节的日志及缺库时孤立的 SQLite 旁文件会阻止空库创建。已有文件使用禁止创建的打开方式。正常重开核对 v20 身份与触发器，清理旧快照前增加完整性检查。
- 主库存在时保留主库中后写的内容，行数相同或 WAL 已写回也遵循此规则。主库缺失时只允许经过验证、没有未封存日志的快照恢复。重命名消耗快照后若缺失完成标记，验证主库并补记阶段。
- Rust 测试使用不存在的源文件强制改名失败，分别检查主库和日志目标仍然完整。JVM 与 Android 测试阻塞临时日志写入，解除故障后从上次提交的阶段继续。覆盖模拟进程中断的文件状态，没有模拟物理掉电。
- [独立包用例](../../../../core/database/src/androidTest/kotlin/com/raven/app/core/database/CutoverBootstrapAndroidTest.kt)先保留旧快照，再导入主题偏好并通过备份仓储恢复一条收藏。模拟过期的 `VERIFIED` 后重开两次，检查主题、恢复的收藏与搜索命中，以及原有收藏、观看与阅读进度、片单、下载记录、外键和完整性。另有真实 Room 回读 Rust 创建的 v20 文件。
- 回退时须先停写并关闭连接。保留阶段文件及同目录的主库、快照和 SQLite 日志。只用已验证的当前库做兼容回读，损坏库不能交给旧清理逻辑，不能以较早的快照覆盖仍在更新的主库。

## 查询和写入

[Rust 查询桥](../../../../core/database/src/main/kotlin/com/raven/app/core/database/RustNativeQueries.kt)的 115 个方法直接接收 SQL 和参数。片库搜索复用相同的参数类型。JDBC 对照使用生产写入的 `bindValues` 展开参数，覆盖分批边界和不合法的参数区间。

移除查询接口前，独立测试包包含 `NativeQueries`、`NativeQueries_Impl` 和 `ArgCollectingProgram`。最终 x86_64 独立测试包、ARM64 独立测试包和 ARM64 Debug 应用逐个检查 DEX，均已移除这三类，保留 `RustNativeQueries` 与 `RavenDatabase_Impl`。剩余 Room 实体、兼容 DAO 和 KSP 仍在生产构建中。

## 测试和构建

- Rust 工作区启用全部特性，877 项通过，0 忽略。新增的 5 项覆盖改名失败、异常请求帧、超长日志和孤立旁文件、缺失触发器导致的搜索漏项、系统片单插入失败时的原子回滚。
- `:core:database:testDebugUnitTest` 共 265 项通过，0 失败，0 跳过。包含 30 项切换及连接测试、7 项 FTS 迁移、30 项数据库对照、9 项备份回归，不重复计数。
- [逐方法结果](device.csv)为最终 x86_64 独立包的 47 个方法。每个系统均有 47 对启动和通过状态，运行器正常结束。移除原生查询 DAO 前，同一批测试在三个系统各通过一次。
- Android 仅运行 `com.raven.app.core.database.test`，安装后从设备回读 APK 核对 SHA-256。独立包以自身为 instrumentation 目标，启动前确认无默认网络路由。应用级 Room 对照仅编译，未在平板运行。
- ARM64 Debug 应用及独立数据库包构建成功。应用和数据库 Lint、Detekt、静态红线、统计校验、Rust 边界自检和严格扫描通过。原生库对比 Cargo 与打包结果，ARM64 和 x86_64 各 20 个含文件内容的可加载区段一致。

| 最终文件 | SHA-256 |
|---|---|
| x86_64 独立测试包 | `2e91e3d40d2be494b64d614a8d57b215da9d1cb71bff3d82424e6b1311b54399` |
| ARM64 独立测试包 | `9cf0df51f79581d2eb808384222b9e0361a5b2e8edbcc786c2bf17aa36c32e0f` |
| ARM64 Debug 应用 | `931bfae945b500e7ca0f18c8a4ddb13b07beb8feb06625aac1dc69e48e205a35` |
| API 24 测试输出 | `36df7dd28eb29be066d567ea61322bbec67aaa8156d7a63dc049f8e1bc120ab7` |
| API 25 测试输出 | `291be7f6b387054b538a7cd22e254a5db34d034b7a8d042f41724ec23009d7c7` |
| API 34 测试输出 | `498a76acf6bc5e60ededae813b16ed97f18546b906e74760562ec728d2569d5e` |
