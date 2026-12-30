# 多平台音轨下载与唤醒

2026-12-28 · [架构切换第五批](../../plans/2026-12-28-raven-rust-cutover.md) · [设备逐项记录](device.csv) · [前一批文件续传](../20261228-transfer/verification.md)

## 本批边界

[共享播放器](../../../../shared/ui-shell/src/commonMain/kotlin/com/raven/app/shared/ui/AudioControls.kt)展示插件授权的整部下载入口和下载队列入口。已完成的多音轨作品可以切歌。桌面端启动服务后即处理队列。Android 的可选运行时和后台 Worker 共用进程内唯一的桥接实例、插件加载锁与 HTTP 池。默认 Android 主界面没有切到多平台壳，正式数据库仍为 v20。

[音轨策略](../../../../rust/crates/raven-ffi/src/audio.rs)接受已加载且可见的在线音频站点。每部作品对应一条私有下载任务，由 Rust 创建，普通片库保存接口无法写入该类 ID。旧下载记录维持既有行为。插件需明确提供下载音轨，当前支持 1 至 1024 条直链，排除 HLS、非 HTTPS、带用户信息的地址以及要求传送非 Referer 请求头的音轨。只允许携带公开来源。每次重定向发出前重新验证目的地。

队列保存作品公开页、元数据和音轨清单版本摘要。摘要覆盖站点、作品、顺序、文件格式、标签和资源路径，不含临时查询参数。工作线程执行前重新调用插件，版本不符时拒绝混合写入。403 或 410 最多再解析一次，429、503 继续遵守 Rust 文件执行器的等待期限。已完成单元复用前校验长度和 SHA-256，分段断点仍绑定完整来源与强校验器。离线打开时核对私有目录、清单、顺序、格式、文件类型与字节数，不重新计算整部作品的摘要。

[默认内核操作 727](../../../../rust/raven-parsers/crates/raven-core/src/media/service.rs)输出 Android 的网络约束、延迟、退避和唯一任务策略。[共用平台桥](../../../../core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryRetryWakeupWorker.kt)按 Rust 计划提交。默认图集和文件仍使用 WAKEUP、指数退避、REPLACE。可选音轨使用 QUEUE_WAKEUP、线性退避、KEEP，避免进度通知再次投递时取消当前任务。RESUMED 命令决定重试或结束。沿用原有登记路径与类别，只更新登记说明和测试引用。平台工作请求只携带任务 ID。

## 已核对

| 环节 | 证据与限制 |
|---|---|
| [真实 WASM 回放](../../../../rust/crates/raven-ffi/src/audio/tests.rs) | 加载本地编译的音频插件，回放搜索、作品、播放与下载流。验证重复入队、过期任务、暂停、重开、签名参数轮换、清单复用、双轨打开和路径越界。使用合成文件，无站点联网 |
| [文件 HTTP 集成](../../../../rust/crates/raven-download/tests/download_integration/recovery.rs) | 环回服务覆盖 403 后刷新、再次失效、暂停、退避、重复领取与强停。跨域跳转测试核对第二台监听服务没有收到连接 |
| [Windows 桌面](../../../../apps/windowsApp/src/test/kotlin/com/raven/app/desktop/WindowsAudioQueueTest.kt) | 以独立库模拟中断，未打开下载页时冷启动与重试均唤醒执行器。空公开页在请求前失败，原进度保留。共享壳另验本地首轨和切歌 |
| [Android 独立包](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/AudioQueueTest.kt) | 两个进程分别写入、重开。核对旧记录隔离、暂停、隐藏、协程取消、插件不可用、手动重试、两段静音 WAV 的时长和丢失文件。媒体元数据读取不能证明扬声器播放效果 |
| [Android 系统唤醒](../../../../app/src/v2AndroidTest/kotlin/com/raven/app/v2/AndroidAudioWorkerTest.kt) | 同 ID 两次投递只保留一个联网任务，初始延迟与 Rust 输出一致。另让真实 Worker 处理一个已失效 ID 并正常退出 |
| 应用兼容和插件 | API 24、34 各验证 7 项独立桥接与 8 项应用对照。两次各 39 项插件结果和 Windows 一致。两台只读、离线、x86_64 模拟器的 3 种 APK 均与主机逐字节一致。只读实例已关闭，未在平板上安装或操作屏幕 |

## 复现与计数

先按[多平台指南](../../../v2/README.md)暂存真实插件并生成 Windows、Android 原生库与 UniFFI 绑定。在仓库根目录运行以下命令。

```powershell
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --workspace --features sqlite,device-metrics
cargo test --manifest-path rust/Cargo.toml --locked --workspace
.\gradlew.bat '-Praven.v2=true' '-Praven.rustAbis=x86_64' :shared:core-bridge:desktopTest :shared:feature-library:desktopTest :shared:feature-settings:desktopTest :shared:feature-browse:desktopTest :shared:ui-shell:desktopTest :shared:feature-reader:desktopTest :shared:feature-player:desktopTest :apps:windowsApp:test :app:testDebugUnitTest --tests com.raven.app.v2.LegacyDataStoreImporterTest --tests com.raven.app.StartupDefaultSiteTest :shared:core-bridge:assembleAndroidDeviceTest
.\gradlew.bat '-Praven.v2=true' '-Praven.rustAbis=x86_64' :core:media:testDebugUnitTest --tests com.raven.app.core.media.download.NativeDownloadFailureTest :app:assembleDebug :app:assembleDebugAndroidTest
```

独立包用例见[下载执行与恢复](../../../v2/README.md#下载执行与恢复)。应用级检查仅在隔离实例安装 v2 Debug 和对应测试包，分别运行 `com.raven.app.v2.AndroidAudioWorkerTest` 和 `com.raven.app.v2.V2UpgradeCompatibilityAndroidTest`。还原默认构建使用 `.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :detekt`。核对默认 APK 的 ARM64 解析器、DEX 与资产，排除多平台内核、音轨 Worker、桥接和可选测试代码。

默认 Rust 工作区通过 881 项，多平台工作区通过 134 项，分别计数，子进程没有重复计入。JVM 共 74 项，其中共享模块 49 项、Windows 13 项、应用 11 项和媒体 1 项。

多平台 Gradle 构建仍提示 Skiko 版本不一致及 Gradle 10 弃用项。严格边界检查违规 0 条，已登记平台桥 25 条。

## 后续验证

当前证据分段覆盖 WASM、HTTP、平台调度与本地读取。尚未连续验证从界面点击、真实 CDN 传输到播放的完整过程。验证长任务、设备离线转在线、系统停止进程后的自动领取和锁屏恢复，需要独立的获准资源与设备安排。小说、视频和图集仍按各自链路推进。
