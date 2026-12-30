# Rust 文件调度与跨进程恢复

本批只改变 `-Praven.v2=true` 可选壳的私有音轨、小说队列。正式版本仍为 1.2.6 / 63，默认 Android 使用 v20，验证用 v21 库与用户数据隔离。原生库、绑定和两个平台的桥要一起更新或回退。数据库结构、清单格式和已有 WorkManager 唯一名称保持不变。摘要及各进程记录见 [device.json](device.json)。

## 规则归属

- [SQLite 仓储](../../../../rust/crates/raven-db/src/repositories.rs)只读取可见、未终结的私有音轨及小说。按 ID 唤醒时使用单项查询。Rust 继续核对受管 ID、有效站点、作品类别和重试时间。
- [Rust 调度器](../../../../rust/crates/raven-ffi/src/audio/dispatch.rs)先订阅后读取。变更通知只要求重查，通知合并或积压时仍以 SQLite 记录为准。优先级回归在旧实现失败，按到期时间排序曾丢失优先级。到期项现在按优先级降序、创建时间和 ID 升序交给平台。Android 最终执行顺序由系统决定。
- [Android](../../../../app/src/v2/kotlin/com/raven/app/v2/AndroidAudioWorker.kt)使用现有 Rust 操作 727 生成联网约束与 KEEP 策略。一次只保留一个同名请求。Worker 领到 ID 后由 Rust 判断结束、延后或执行。[媒体系统桥](../../../../core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryRetryWakeupWorker.kt)按唯一名称等待所有同名系统请求结束，再通知 Rust 释放该名称并重新查库。取消监听后丢弃当前订阅，下次启动重新读取全部可领取项。
- [Windows](../../../../apps/windowsApp/src/main/kotlin/com/raven/app/desktop/DesktopRuntime.kt)启动即等待 Rust 交付任务，关闭前取消并等待协程退出。Rust 等待到期或变更通知，一个刚尝试过的任务仅对相同 ID 和创建时间冷却一秒，其他任务可以继续。平台仍在调度通道异常时记录错误并延迟重连。
- [文件执行器](../../../../rust/crates/raven-download/src/queue/files.rs)取目录锁后重读任务，复查可见性、代次、存储位置和执行条件。音轨、小说均在取得锁后才访问站点，换址、写盘和提交期间继续持锁。

## 失败样本

1. 原调度表只用任务 ID、创建时间与截止时间去重。Worker 看见暂停，用户立即恢复，两个通知合并后快照与上次一致。测试等待二次唤醒超时。修复后先验证同名请求存在时不重发，再模拟系统终态回执，确认没有额外写入也能补交，删除后不再重发。见 [调度测试](../../../../rust/crates/raven-ffi/src/audio/tests.rs)。
2. 另一引擎持锁时，旧执行顺序仍会请求目录。[共享数据库竞争回放](../../../../rust/crates/raven-ffi/src/browse/tests.rs)先复现，再验证第二个引擎连续尝试两次均无站点请求，锁释放后能完成，旧快照不能再领取。
3. API 24 初版独立用例把重试时间设置到未来又要求立即执行，Rust 拒绝了提前恢复。修正用例只移动测试库中的期限，分别断言到期前保持等待、到期后可领取。首次 API 34 独立包预检在 ADB 读取 ABI 时中断，未计入通过次数。保留设备身份与无默认路由检查，单独重跑。最终版首次运行时，API 34 的八项桥接测试与 Gradle 并行，主机 180 秒内未收到完整结果。该次不计通过。复跑时沿用相同 APK 和测试断言，单独启动新的只读 AVD，逐行落盘并把主机的等待上限调到 600 秒。

## Windows

[回放入口](../../../../tools/audio-qa/verify_windows.py)为每种场景创建独立临时目录，每个阶段启动新的 JVM，使用真实 [DesktopRuntime](../../../../apps/windowsApp/src/main/kotlin/com/raven/app/desktop/DesktopRuntime.kt)、本地代理和已核验的 `copynovel` 组件。正常流程与中断恢复由后台调度器自动领取，不需要打开下载页。测试直接调用作品与阅读器接口，尚未模拟窗口操作。

- 正常下载三章，离线保存第二章。新进程未加载插件即打开第二章，插图字节摘要与服务端一致。
- 插图仅收到 34 字节时，另起一个 Windows 进程共享当前库与下载目录。等后台调度已加载插件，再主动尝试两次，仍为原任务下载中，额外网络请求为零。随后只强制结束主测试 JVM，退出后数据库保留 2 / 3 章。
- 同样在插图中途主动关闭运行时，须在 10 秒内退出。正常关闭和强停后均由新进程恢复。两个文本章摘要未变，只重新获取目录和未完成的插图章，未请求正文。最后离线续读均无网络请求。

## Android 和构建

[Android 回放](../../../../tools/audio-qa/androidTest/AudioPlaybackFlowTest.kt)先检查有且只有一个等待联网的系统请求。取消这个请求，保持作品状态不变，不重新打开界面，等另一个不同 UUID 且仍要求联网的唯一请求出现。两台模拟器均无默认路由。为验证文件执行与进程重开，测试另外提交同一 Worker 的无联网约束请求，由本地回放提供数据。两类请求分别核对，无法由此推断真实联网后系统的唤醒时延。

API 24 和 34 都从智能书架进入阅读器，下载两章后在插图中途强停。重新启动后，测试 Worker 的同一 UUID 在第二次执行时完成。恢复阶段只收到 `book → volumes → volume → redirect → illustration`，两次正文请求没有重发。校验脚本逐个核对三个章节文件、插图字节和请求顺序，结果与 Windows 的中断回放一致。切章、取图和离线重开均无新增请求。平板未参与本轮测试。

音轨在 API 34 通过本地 HTTPS 回放。第一轨过期后由插件重取地址，第 2 版替换为第 3 版。第二轨强停时服务端已发出 384,022 字节，本地临时文件已写入 344,064 字节，持久化标记仅确认前 7,989 字节，校验该前缀后从偏移 7,989 继续。两轨最终摘要与服务端一致，离线播放分别进入 12 秒、24 秒音轨。全程没有访问真实站点。

Rust 工作区共 151 项通过，已排除重复计入的子进程测试。涉及的五个调度测试和双引擎竞争测试均已包含在内。

新版独立包在 API 24 和 34 各通过 11 次用例执行。两个阶段分别验证离线小说写入和新进程重开，另有八项桥接用例与一项音轨队列用例。音轨用例包含两次订阅与取消、暂停后快速恢复、系统终态回执、隐藏与失效 ID、到期前后及插件加载取消。测试 APK 自身是 instrumentation 目标，无联网权限。两次安装前后的 APK 摘要一致。

常规 v2 的八个共享模块 70 项、Windows 14 项、Android 指定测试 16 项共 100 项，全部通过，未跳过。基准配置检查与 Debug 双包构建通过。两次 APK 检查均未发现本轮回放的证书、库和入口。常规 v2 应用有三种 ABI 的 `libraven_core.so`、ARM64 的 `libraven_parsers.so` 以及 39 个 WASM 插件。默认应用只包含原有 ARM64 解析库，无 v2 核心和组件。默认构建与 detekt 通过。多平台构建仍有 Skiko 依赖版本不一致及 Gradle 弃用提示。

边界检查首次识别了应用层新增的 WorkManager 读取调用。已将状态观察移入提交请求的同一个媒体系统桥，只更新原有登记的输入、输出和测试依据，未增加允许的文件或变更扫描规则。严格扫描覆盖 30 个模块、2,350 个生产源码文件，平台桥命中 26 处，违规 0 条。静态红线、模块与版本统计、边界自测和差异检查通过。

## 复跑

按[本地回放说明](../20261228-audio-live/verification.md)准备 Windows、测试 AVD、正常 Rust 库、绑定与 WASM。启动 `python -X utf8 tools/audio-qa/loopback.py` 后，在仓库根目录的另一个终端按顺序运行。回放使用临时信任锚，只注入隔离构建目录内的 DLL 和测试 APK。所有回放串行共用一个本机服务。

```powershell
python -X utf8 tools/audio-qa/stage.py --windows
.\gradlew.bat '-Praven.v2=true' '-Praven.audioQa=true' '-Praven.rustAbis=x86_64' :app:assembleDebug :app:assembleDebugAndroidTest :apps:windowsApp:writeFileQueueQaClasspath :shared:core-bridge:assembleAndroidDeviceTest
python -X utf8 tools/audio-qa/verify_windows.py
python -X utf8 tools/audio-qa/verify_novel.py 24 --interrupt
python -X utf8 tools/audio-qa/verify_novel.py 34 --interrupt
python -X utf8 tools/audio-qa/verify.py 34
New-Item -ItemType File -Force build/audio-qa/stop
```

独立测试包按[测试说明](../../../v2/README.md)验证。回放结束移除 QA 参数重建常规 v2 和默认应用。核对正常 APK 没有测试证书、回放入口和测试库。
