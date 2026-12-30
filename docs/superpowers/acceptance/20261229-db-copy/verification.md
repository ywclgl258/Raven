# 从默认 Android 双库准备可回退的 v21 副本

2026-12-29。正式入口仍使用 v20。新增的同步接口 `RavenCoreBridge.prepareV20Copy(sourcePath, destinationPath)` 仅供受控的独立数据目录使用，需要在后台线程运行。本批没有接入正式启动，也没有操作已安装应用的数据库。

## 旧版数据从哪里来

[默认应用](../../../../app/src/main/kotlin/com/raven/app/RavenApplication.kt)的主库是 `databases/raven.db`。偏好保存在同目录的 `raven_preferences.db`，与主库各有自己的 WAL。早期的 `files/datastore/raven_settings.preferences_pb` 可能在首次导入后保留。默认端修改设置时，旧文件仍可能记录之前的主题和隐私选择。只复制主库或从旧文件重放配置都可能使隐藏站点重新出现。

[准备流程](../../../../rust/crates/raven-db/src/upgrade_copy.rs)在创建新引擎前执行。源文件与目标均使用固定名称，要求同目录、绝对路径。目标固定为 `raven-v2.db`。拒绝覆盖已有数据库以及任何残留的目标 WAL、SHM 或回滚日志。普通打开会在建目录之前拒绝 Android 主库、偏好库、临时锁、恢复文件及其日志，连缺失的默认主库也不能创建。现有 v20 Room 库即使改过文件名，也不能通过普通多平台打开接口原地升级。

1. 对准备过程加独占文件锁。检查默认库切换日志，拒绝未完成的阶段、临时日志及恢复快照。对两个 SQLite 源使用只读连接，记录数据版本，开始读事务。检查版本、Room 身份、34 个业务表及列名，拒绝恢复日志未清空、误用旧偏好库或混入 v21 表的输入。校验清单从[默认 Room schema](../../../../core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json)生成，按列名核对，允许历史迁移后字段顺序不同。
2. 用 SQLite 在线备份读取主库已提交的内容，包括 WAL 中尚未回写的帧。新库暂存在同目录，直到校验结束前不对调用方开放。仅在副本上运行 v21 [结构迁移](../../../../rust/crates/raven-db/src/schema.rs)。全文搜索表可以重建，业务表缺失时停止。逐个核对 42 个保留触发器，缺失、定义失效或挂错表时修复并补齐索引。
3. 检查旧偏好文件摘要与 SQLite 的完成标记。只有在标准目录确认旧文件不存在时，才接受没有标记的新安装。由 [Rust 偏好转换](../../../../rust/crates/raven-db/src/legacy_preferences.rs)校验偏好表列定义和复合主键，拒绝视图替代。按作用域和类型读取允许迁移的设置，保留更新时间和站点专属设置。排除账号同步状态、便携设置包、恢复标志和未知字段。隐藏及无痕站点 ID 按旧版去空白、转小写并去重，用户书架 ID 保留大小写。隐私及无痕设置在新库首次打开前写入，完成标记最后提交。
4. 重开暂存副本。检查数据库完整性、外键、全文索引、业务表行数、设置完成标记和隐私值。发布前复查默认切换状态、两库数据版本与旧偏好文件摘要。Windows 持有禁止替换的源文件句柄，Unix 核对设备号和文件号。确认没有暂存日志后，在同一目录生成目标。Android 优先使用 `renameat2(RENAME_NOREPLACE)`，Windows 建立不可覆盖的硬链接后清理暂存名。没有覆盖式重命名的分支。原来两份数据库留给默认入口继续使用。

## 中断及回退

[进程中断测试](../../../../rust/crates/raven-db/src/upgrade_copy/tests/interruption.rs)在 SQLite 备份复制一页、写事务未提交、校验完成和目标名可见四个位置直接终止独立子进程。前三种重试会重新取样，包含第一次准备后才写入的偏好。目标名已可见时拒绝重写，验证已发布文件可读且内容不变。测试另外覆盖并发准备、陌生暂存文件重试、Windows 文件名大小写、未提交写入和旧 PB 发生变更。

回退验证使用保留的两份 v20 文件。v21 独有的后续写入不会自动合回 v20。真实切换前还须安排停止写入、处理两端增量、核对设备保护和账户状态，以及大库耗时、可用空间、内存和文件系统支持。此流程不导入平台密钥，不接管离线媒体目录。

## 旧 Android 内核

API 24 返回 `ENOSYS`，不支持不可覆盖重命名。此时走[独占创建路径](../../../../rust/crates/raven-db/src/upgrade_copy/legacy_publish.rs)。独占锁和持久标记阻止引擎打开未完成的目标。先向锁文件写入本次尝试的随机标识，再用 `create_new` 排他创建目标。用同一标识暂时代替 SQLite 文件头，写完剩余内容并同步，复查两份源、切换日志和旧偏好，最后才写回正确文件头并同步。额外需要容纳一份完整副本的空间。

重试只清理与准备标识匹配的半成品，拒绝接管已有或已被替换的文件。极短的创建后尚未写入标识窗口若发生断电，无法证明空文件归属，复制和普通打开都会停止，保留原库待检查。这个路径依靠 Raven 引擎的打开协议，不能保证目录中从未出现临时不可用的目标名。实际切换前仍需证明旧内核断电和存储耗尽时的恢复行为。

## 发现和修正

- 普通打开曾能在 Android 默认主库缺失或只剩日志时创建空库。现在先检查文件名，拒绝旧库和恢复阶段所占的路径。准备副本前后都检查默认启动的切换日志。旧版处在 `SWITCHING` 时不创建目标。
- 旧偏好中混合大小写的站点 ID 在最初测试中没有拦截历史写入。统一站点集合处理后，隐藏站点不再出现在查询结果中，无痕站点的进度写入被拒绝。额外用例拒绝同名视图、缺主键的设置表，以及大小写变化的 v21 保留表。
- Android 首次只读打开失败。现在先解析父目录，仍然禁止跟随数据库文件的符号链接。随后 API 24 和 34 各有 8 项成功、1 项失败。API 34 的分阶段错误明确指向建立硬链接时 `Permission denied`。改用同目录不可覆盖重命名，API 34 单项和整套复测通过。API 24 单独补上旧内核独占创建路径，保留原有应用权限。
- 旧 AVD 已有调试安装，自动验证在安装前停止。现在[验证脚本](../../../../scripts/verify-v2-upgrade.py)为每次运行创建临时空白 AVD。只读启动，关闭网络，核对设备、包名、测试目标、两套 SQLite 原生库及安装摘要。用例使用应用缓存下独立生成的测试目录。

## 验证范围

[Android 用例](../../../../app/src/v2AndroidTest/kotlin/com/raven/app/v2/V20CopyContract.kt)调用默认 JNI 操作 569，创建 Room v20 对应的真实结构，导入合成的 DataStore 偏好，截断旧 WAL 后再写入收藏、阅读与播放记录、普通与隐藏书架，并更新主题、隐藏和无痕站点及站点语言。两份源库都有未回写的已提交 WAL。旧 PB 的主题和隐私策略刻意落后于 SQLite。

测试先拒绝未完成的切换，再准备副本。验证新的主题、站点设置、可见收藏和全文查询。修改 v21 副本后重试，检查已有目标未被覆盖，重开后数据仍在。原主库、偏好库、两份 WAL 和旧 PB 保持逐字节不变。默认 JNI 再次打开主库和偏好库，核对原始记录、全文索引和旧偏好导入状态。

```powershell
python -B -X utf8 scripts/verify-v2-upgrade.py 24
python -B -X utf8 scripts/verify-v2-upgrade.py 34
python scripts/compare-v2-plugins.py --android-log build/v2-upgrade/api24/result.txt --android-log build/v2-upgrade/api34/result.txt --output build/v2-upgrade/plugins.csv
```

## 验收记录

- [测试结果与包摘要](device.json)记录相同的 x86_64 双包。API 24 与 API 34 各通过 9 项 AndroidJUnitRunner 用例。插件对照脚本逐项核对两台设备和桌面的 39 个站点，包含视频 13、漫画 6、连载漫画 6、写真 11、音频 1、小说 2。测试结束后临时模拟器已关闭。本次数据测试未在用户平板运行。
- Windows 主机 `cargo test --manifest-path rust/Cargo.toml --locked --workspace -j 2` 通过 204 项。数据库模块 64 项，含副本与中断测试 25 项。子进程内部再次执行的单个测试未重复统计。仅在 Unix 编译的目录链接测试没有在 Windows 计入。
- 首次全量桌面回归在两台模拟器与 Rust 测试并行时发生 `:shared:feature-settings:desktopTest` 的 PIN 校验超时。保留原时限与断言，单独复跑该模块通过。
- 同一套多平台聚合任务再次运行通过。按 JUnit XML 统计 105 项桌面和 JVM 测试，失败、错误、跳过均为零。基线配置校验、Debug 双包和独立桥接包通过。常规多平台 APK 包含三套 ABI 的 `libraven_core.so`、ARM64 默认解析器和 39 个 WASM。设备验证另用 `-Praven.rustAbis=x86_64` 构建两套 SQLite 都能运行的安装包。Gradle 提示 Skiko 依赖版本不兼容和已弃用功能。
- 恢复默认构建，`NativeSchemaMigrationTest` 3 项和 `LibraryFtsMigrationTest` 7 项通过，Debug 双包与 detekt 通过。默认应用仅包含 ARM64 的 `libraven_parsers.so`，不含可选内核和 v2 插件。两个构建均未发现回放夹具、专用库及测试证书。
- 仓库红线、统计基线、Rust 边界自测与严格检查、涉及文件的 Rust 格式检查、脚本语法与 Git 空白检查通过。默认 21 个模块与可选 9 个模块，26 个已登记平台桥接，边界违规 0 条。
