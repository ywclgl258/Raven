# Android 双库停写与空间不足验证

2026-12-29。承接[双库副本](../20261229-db-copy/verification.md)。本次将默认 Android 两个 SQLite 句柄的生命周期和可选 v21 副本准备纳入同一个写入保护协议。正式启动仍选择 v20，应用没有自动切换到 v21。

## 停写边界

两套原生库分别链接 SQLite。一个库里的 SQLite 事务无法独自协调另一个库的恢复、重命名和重新打开。两端共用 [Rust 目录锁](../../../../rust/raven-parsers/crates/raven-library/src/upgrade_gate.rs)。锁文件位于两份数据库旁的 `.raven-v20.writers.lock`，不记录账户或数据库内容。Android 通过独立文件描述符的非阻塞共享或独占锁协调，Windows 通过共享打开方式协调。退出后保留空锁文件，所有权随句柄关闭释放。

- 默认引擎在[读取 Room 标记](../../../../rust/raven-parsers/crates/raven-core/src/database/live.rs)和[恢复与切换](../../../../rust/raven-parsers/crates/raven-core/src/database/cutover.rs)之前取得共享访问权。[数据库连接](../../../../rust/raven-parsers/crates/raven-core/src/database/connection.rs)持有它，直到 SQLite 句柄关闭。主库和偏好库共用目录锁，两者可以正常同时工作。
- [新引擎](../../../../rust/crates/raven-db/src/upgrade_copy.rs)要求调用方先关闭两个默认数据库，再从后台线程调用 `RavenCoreBridge.beginV20Cutover(sourcePath, destinationPath)`。加独占锁后，以只读方式准备新副本。任何一个默认连接还在使用时，操作立即失败。推荐用 `use` 将验证过程放在返回的句柄生命周期内。关闭句柄后旧版可重新打开，放弃验证时也不会删除文件。
- 旧的 `prepareV20Copy` 仍然支持读取已提交 WAL 的独立快照。它只检查数据变化，不能作为正式交接时的停写保证。两条路径都拒绝覆盖任何现有目标。
- 该锁只约束使用本协议的默认入口，不会强行关闭活跃句柄，也不控制此前发行的 APK 或第三方 SQLite 连接。正式切换仍需在应用启动前协调任务和偏好后端，避免临时内存偏好接管。两边新增数据的恢复、账户和应用锁还要单独验证。

## 存储故障

[可用空间检查](../../../../rust/crates/raven-db/src/upgrade_copy/space.rs)按读事务内的 SQLite 逻辑页数乘以页大小计算主库最低容量。这样包含尚未写回主文件的已提交 WAL。Android 读取当前文件系统的可用块数，Windows 按当前用户的可用空间判断。旧内核需要独占创建第二份副本时，还会按封存文件长度再次检查。此数值是最低需求，后续结构升级、全文索引和其他并发写入仍可能耗尽可用空间。

[故障测试](../../../../rust/crates/raven-db/src/upgrade_copy/tests/writer_gate.rs)给空白暂存数据库设置一页的上限，调用实际 SQLite 在线备份循环，要求返回 `SQLITE_FULL`。检查两份源库和 WAL 逐字节未变、目标不可见、下次尝试可重建。另用未回写的大字段证明仅看主文件会漏计容量。测试只限制暂存库，不填满设备磁盘。

## Android 双向验证

[应用级用例](../../../../app/src/v2AndroidTest/kotlin/com/raven/app/v2/V20CopyContract.kt)在空白模拟器内创建包含收藏、隐藏书架、播放和阅读进度、站点语言、无痕和隐藏设置的双库。分别只让偏好库或主库保持打开，均要求停写请求失败且目标不存在。关闭两个源句柄后，取得切换句柄，用默认 JNI 操作 569 启动、565 接管、550 偏好打开，均须被拒绝。此时 v21 可以正常读写。核对两个源文件逐字节未变。释放后默认库恢复可用，v21 重开仍保留写入值，重复准备不会覆盖目标。

```powershell
python -B -X utf8 scripts/verify-v2-upgrade.py 24
python -B -X utf8 scripts/verify-v2-upgrade.py 34
python -B scripts/compare-v2-plugins.py --android-log build/v2-upgrade/api24/result.txt --android-log build/v2-upgrade/api34/result.txt --output build/v2-upgrade/plugins.csv
```

两台临时只读、断网 x86_64 模拟器分别运行相同的 Debug 双包。API 24 和 34 各 10 项通过，其中含原有活跃 WAL 快照和新增停写用例。39 个插件的逐项对照与桌面一致。两台临时模拟器已退出，未访问平板上的应用数据。没有用发布签名或正式版本做测试。

## 本地验证

- 默认 `raven-core` 的 `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked -p raven-core --features sqlite -j 3 database::` 通过 80 项，含默认 JNI 句柄与文件锁生命周期。
- 多平台 `cargo test --manifest-path rust/Cargo.toml --locked --workspace -j 2` 通过 209 项，未重复统计子进程测试。数据库模块 69 项，含单独执行的 5 项停写及空间故障测试。子进程在持有独占锁时直接退出，父进程能恢复默认访问，已完成的副本仍可读且不能被覆盖。
- 验证结果、两套数据库原生库摘要和双包摘要见[设备记录](device.json)。模拟器构建指定默认 JNI 的 x86_64 ABI，常规构建恢复原 ABI 配置。
- 多平台聚合回归按 JUnit XML 统计 105 项桌面与 JVM 测试，失败、错误、跳过均为零。基线配置检查、常规 Debug 双包及独立桥接包通过。常规 v2 应用含三种 ABI 的核心库、ARM64 默认解析器与 39 个 WASM。Gradle 提示 Skiko 版本不兼容及弃用功能。
- 恢复默认构建，数据库迁移 3 项与全文索引迁移 7 项通过，Debug 双包及 detekt 通过。默认包只带原 ARM64 解析器，不含 v2 核心库或 v2 插件。两种应用均未检出回放证书、专用库和测试入口。仓库红线、文档基线、Rust 边界自测及严格检查通过。
