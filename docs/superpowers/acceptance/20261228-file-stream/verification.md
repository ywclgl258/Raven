# 文件任务恢复、视频选流与刷新验证

2026-12-28，Android 1.2.6-debug / 63。保持数据库 v20、站点包、下载清单及 Media3 接口兼容。

## 文件任务

[下载引擎测试](../../../../core/media/src/test/kotlin/com/raven/app/core/media/download/file/FileDownloadEngineTest.kt)在原实现上运行 22 项，新增 3 项失败。切换后同组通过。随后补充原生事务和传输中途替换用例，24 项通过。

| 切换前复现 | 修改与可见结果 |
|---|---|
| 两次同 ID 入队使用同一个毫秒时钟，旧任务能写入失败 | [729](../../../../rust/raven-parsers/crates/raven-core/src/media/file_download.rs)读取现有代次和时钟，现有记录重建时创建时间严格递增。旧写入影响 0 行 |
| 退避期间换成同 ID 的下载中记录，旧任务又发出一次请求 | [858](../../../../rust/raven-parsers/crates/raven-core/src/media/download_schedule.rs)在领取、定时器和继续执行时检查种类、创建时间及原重试期限。请求数由 2 降为 1 |
| 读取损坏清单期间原记录被替换，新记录被标记失败 | [数据库写入 704](../../../../rust/raven-parsers/crates/raven-core/src/database/mutations.rs)核对 ID、种类、创建时间、存储位置、状态与可空重试期限。旧清单不能更新新任务 |

[Android 文件桥](../../../../core/media/src/main/kotlin/com/raven/app/core/media/download/file/FileRestore.kt)按批提交文件名，不传请求头或下载地址。Rust 排除路径、空白、保留的临时文件和清单本身。文件系统读取在 SQLite 事务外执行。只迁移目录时保留重试时间、错误、字节进度和组织信息。重排队时清除旧错误和重试时间。完成通知只发给本代已完成的行。

代次沿用现有字段，在同一下载引擎的串行入队范围内生成。删除后没有持久化的代次墓碑，删除路径会先取消并等待原任务结束。默认执行器使用 Rust SQLite，DAO 兼容测试使用事务核对快照。生产代码的 Room 依赖清理另行跟进。

## 初次选流与地址刷新

[选流](../../../../core/media/src/test/kotlin/com/raven/app/core/media/playback/StreamSourceTest.kt)及[过期地址](../../../../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlayerStreamRecoveryTest.kt)首批 13 项在切换前有 3 项失败，涉及带重音符号的标签、无法编码的候选列表、损坏刷新结果替换当前视频。切换后 13 项通过。复核缓冲估算时又发现一次异常并保留第 14 项回归。

- [705](../../../../rust/raven-parsers/crates/raven-core/src/media/stream.rs)复用已有的 Unicode 大小写比较，处理初次选择、原线路保留和备用源。只传清晰度、标签、来源标识及本地比较标志，原始 URL、凭据、字幕内容留在宿主。
- 选流无法编码时不会另选候选。刷新保留原流和字幕，不重复占用额度。带宽、分辨率和缓冲测算可忽略无法编码的标签，保留显式码率。无有效码率或分辨率时使用未知码率档位。
- [730](../../../../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerStreamRecovery.kt)核对请求归属、播放代次、媒体和当前选择。取消或用户改选会释放本次额度，旧请求不能释放新请求的额度。失败消耗当前额度。协程取消仍向上抛出。

## 设备验证

API 34 x86_64 独立模拟器关闭 Wi-Fi 和移动数据并确认无默认路由。先回读安装包摘要，确认独立媒体包只指向自身。对照两个 APK 内的 `libraven_parsers.so`，字节完全相同。当前没有在线 ARM64 真机，没有操作平板。模拟器执行时间不作为真机性能结论。

| [进程中断脚本](../../../../scripts/verify-file-recovery.ps1)的检查点 | 恢复时调用下载源 | 完成通知 | 其他记录 |
|---|---:|---:|---|
| HALF，临时文件写入一半 | 1 | 1 | 暂停保留，已删除记录未重建 |
| VERIFIED，校验完成尚未发布 | 1 | 1 | 同上 |
| PUBLISHED，文件已经发布 | 0 | 1 | 同上 |

[进程恢复测试](../../../../core/media/src/androidTest/kotlin/com/raven/app/core/media/download/file/FileDownloadRestartAndroidTest.kt)检查新旧 PID 不同，四个并发触发最终只完成一次。逐项核对代次、字节数、临时文件清理、内容摘要和数据库完整性。另一次测试重开数据库验证同毫秒替换、过时代次拒写、暂停和删除。

[选流设备测试](../../../../core/media/src/androidTest/kotlin/com/raven/app/core/media/playback/StreamRefreshAndroidTest.kt)验证带重音符号的偏好、显式码率、损坏标签、手动选择优先级、同源刷新、字幕保留和单次额度。应用级回归分别覆盖本地文件恢复后的首帧、下载后离线播放、后台音轨与通知续播、旋转与手动画中画。四项均通过，自动播放保留详情页。

## 构建和静态检查

- Rust 工作区全特性 872 项通过。数据库模块 263 项、媒体 349 项、播放器 238 项、设置视图模型 11 项通过。另有 6 项非默认基准测试未运行，分别涉及下载错误分类、阅读内存和万文件扫描。
- 媒体 Debug 运行时 JAR 中的文件和播放桥包含 `729`、`858`、`705`、`730` 调用。选流类不再保留 Kotlin 画质正则与低档候选选择函数。
- 默认 ARM64 Debug 宿主与独立媒体包内的 Rust JNI 库相同，去符号前后 20 个加载节内容一致。应用、媒体和数据库模块 Lint 以及 Detekt 均为 0 项。未执行正式构建和发布。
- Rust 格式校验、红线、工程统计、边界自测、严格边界检查与 `git diff --check` 通过。严格模式覆盖 30 个模块、2,348 份生产源文件，25 处登记的平台桥，0 条违规。

| 模拟器 APK | SHA-256 |
|---|---|
| 独立媒体测试 | `309becdb4f98da89cb7f79e340c1a75044657c81d94f9d4c75a967686a79dcca` |
| 应用 Debug | `66e4e90ac780fd0154d460b51f648553028f255e0aefdb0953af8a9aa1a2e4c0` |
| 应用 AndroidTest | `f468cd04f4a4e5195e72af35c2444d2f4ad8d46d4454deb2dbec8879010571e6` |
