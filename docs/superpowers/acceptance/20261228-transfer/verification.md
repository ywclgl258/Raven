# 文件下载中断恢复

2026-12-28 · [架构切换第五批](../../plans/2026-12-28-raven-rust-cutover.md) · [Android 逐项记录](device.csv)

## 结论

默认 Android 的直传音频与多平台 Rust 的音频、小说文件共用[断点与响应判断](../../../../rust/raven-parsers/crates/raven-transfer/src/lib.rs)。默认入口由现有 [851、852](../../../../rust/raven-parsers/crates/raven-core/src/media/audio_transfer.rs)调用，保留客户端选路、签名源限制、取消和最终文件发布。需要解包或使用签名源的音频维持原来的完整传输。

多平台的 [run_file_download](../../../../rust/crates/raven-download/src/queue/files.rs)可从独立 v21 队列和磁盘恢复。调用方必须重新提供当前获准的文件请求。现有共享壳的继续和重试按钮仍只修改队列记录，尚未接到插件刷链、执行器和系统唤醒。默认 Android 的后台调度、视频、图集、v20 数据和发布版本没有切换。

## 强制终止时实际发生了什么

测试使用环回 HTTP 服务。传输 600,000 字节样本期间，服务端先发一半并保持连接。检测到首个可恢复断点后停止测试进程。下次请求使用已确认的偏移量，服务端响应 206。验证新旧进程 PID 不同、请求范围和完整文件字节。断点随写入时机变化，下表为本次观测值。

| 执行环境 | 原 PID → 新 PID | 重开请求 | 结果 |
|---|---|---|---|
| Windows x64 多平台下载执行器 | 30656 → 20360 | `bytes=8192-` | 同目录并发领取被拒绝，未确认的尾部被舍弃，SHA-256、清单、保留锁和 SQLite 完成记录一致 |
| API 24 x86_64 独立媒体包 | 3806 → 3855 | `bytes=8114-` | 旧文件保留至恢复，发布后无临时文件 |
| API 34 x86_64 独立媒体包 | 4414 → 4470 | `bytes=8114-` | 旧文件保留至恢复，发布后无临时文件 |

[Windows 子进程测试](../../../../rust/crates/raven-download/tests/download_integration/recovery.rs)直接启动测试可执行文件，使用同一 SQLite 库、持久化目录与单独的下载协调器。第一进程由父进程杀掉，第二进程独立打开数据库。完成后再次调度被拒绝。文件锁随持有它的进程退出而释放。

[Android 音频用例](../../../../core/media/src/androidTest/kotlin/com/raven/app/core/media/download/file/AudioFileDownloadSourceStreamingAndroidTest.kt)使用实际 Android 传输路由、JNI 和 Rust 写入。常规流式测试在每台设备运行 5 项，其中本地中断通过取消协程触发。另用[恢复脚本](../../../../scripts/verify-file-recovery.ps1)对每台设备逐次强停独立包，在 HALF、VERIFIED、PUBLISHED 三个已有引擎检查点之外增加 HTTP 传输中断。前三个检查点验证队列恢复，HTTP 检查点验证实际字节流。共 18 次方法执行。CSV 中耗时为整套或恢复阶段耗时，不含跨进程等待时间，不能用于评估吞吐量。

本批仅在只读测试模拟器上安装独立包 `com.raven.app.core.media.test`。回读已安装 APK 与主机文件逐字节一致。未操作平板或执行锁屏测试。未使用真实站点、外部 CDN 或用户文件。

## 故障及恢复规则

- [HTTP 部分响应](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.3.7.3)只在原始来源匹配、最终地址与强 ETag 的组合匹配、范围连续、长度一致并通过前缀摘要校验后追加。请求仅携带 Range，不向重定向目的地转发旧 ETag。多平台媒体客户端对显式 identity 请求禁止自动解压。
- 每个断点保存来源摘要、版本摘要、总长度、已确认长度与数据摘要，共 112 字节。首次写入、后续约每 1 MiB 和显式刷新时，先同步文件再替换标记。旧 72 字节标记缺少前缀校验，未完成单元首次从头获取。旧正式文件在新文件通过校验前保留。
- 覆盖了服务端忽略范围并返回 200、版本变化、弱 ETag、起点不符、重复响应头、内容编码不符、连接中断、同长度本地损坏及多余尾部。416 只有在完整长度、版本和前缀摘要均吻合时才能结束。失配后重新发起完整请求。
- 多平台执行器在 401、403、404、410 时清理本次半成品、记录失败并保留已发布文件。429、503 的 90 秒退避写入数据库，重开后到期前拒绝执行，到期后从已验证的字节继续。测试使用注入时钟核对期限。
- [队列写回](../../../../rust/crates/raven-db/src/repositories.rs)核对任务标识、创建时间、作品、类型、存储位置与可执行状态。任务运行时分别模拟暂停、删除、同 ID 替换及隐藏，阻塞连接会终止，旧进程不能发布、恢复被删行或重置新任务。单音轨完成后记录实际文件位置。
- 多章节重开时重算已完成文件的大小和摘要。三章样本中一章完好、一章被同长度覆盖、一章缺失，只补下后两章。清单只保留单元来源摘要，不从清单恢复网络请求。恢复前仍需站点重新解析来源。

## 复现

在仓库根目录执行。Android 部分只针对隔离的 x86_64 模拟器，`$serial` 指向已核对的测试设备。恢复脚本会强停目标为自身的独立媒体测试包。

```powershell
cargo test --locked --manifest-path rust/raven-parsers/Cargo.toml --workspace --features sqlite,device-metrics
cargo test --locked --manifest-path rust/Cargo.toml --workspace
cargo test --locked --manifest-path rust/Cargo.toml -p raven-download --test download_integration recovery:: -- --nocapture
.\gradlew.bat '-Praven.rustAbis=x86_64' :core:media:assembleDebugAndroidTest
adb -s $serial install -t core/media/build/outputs/apk/androidTest/debug/media-debug-androidTest.apk
adb -s $serial shell am instrument -w -r -e class com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest com.raven.app.core.media.test/androidx.test.runner.AndroidJUnitRunner
.\scripts\verify-file-recovery.ps1 -Serial $serial
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :detekt
```

默认 Rust 工作区 880 项通过，多平台工作区 131 项通过。两个工作区都执行了共用的范围规则测试，子进程不额外计数。JVM 定向验证通过 36 项 Android 媒体和网络用例、17 项 Windows 共享桥接和片库用例。已重建 Windows 与 Android arm64-v8a、armeabi-v7a、x86_64 版本的多平台内核。恢复默认 ARM64 Debug 双包后检查 DEX 和包内文件，无 v2 入口或插件。Detekt 通过。多平台构建提示 Gradle 10 兼容性问题，Clippy 在既有 cleanup.rs 和 guard.rs 各提示一处简化建议。

| 产物 | SHA-256 |
|---|---|
| 独立媒体测试 APK | `9f39d4292a37c5078154fae3b65643af10a6bd507ab210de7c1bbd97a1980f34` |
| 独立媒体包 x86_64 JNI | `be613eaa290fd728cf911754e48a87a066d46f204539281bef2c87af5d5eed67` |
| Windows 多平台 DLL | `4f0f350de3ccb21833d7e64a12837ce3ba8b4cecd158fa6845cadee813bd36bd` |

## 下一步

先把站点解析出的获准音轨交给多平台执行器，再接通片库按钮、应用重启和平台唤醒。验证凭据隔离、重定向、取消与过期地址刷新，覆核单音轨实际播放、多音轨列表、小说正文写入、主进程退出和锁屏后的调度。上述环回服务证据只覆盖文件执行与恢复，不代表系统后台调度已经完成。
