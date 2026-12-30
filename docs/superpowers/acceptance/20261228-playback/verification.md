# 播放失败和首帧恢复验证

2026-12-28，Android 1.2.6-debug / 63。保留 Media3、离线缓存、历史记录与用户确认降画质的交互。

## 迁移前后的同一批测试

[播放器回归](../../../../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackRecoveryTest.kt)中首批 5 项有 4 项在原代码上通过。两层互相引用的异常触发测试保护，原代码在第 32 次访问同一异常时仍未结束。当前[平台桥](../../../../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlaybackRecovery.kt)按对象身份去重并最多读取 64 层，保留原始报错。相同 5 项均通过。

| 输入 | 可观测结果 |
|---|---|
| 字幕合并与解码同时失败 | 先重载无外挂字幕的视频。成功后不再尝试备用源 |
| 移除字幕未能恢复 | 同清晰度换源成功则保留播放状态。两种尝试均失败时停止缓冲，保留位置、原始错误码和相应提示 |
| 网络超时或 HTTP 失败 | 超时不换源。HTTP 状态决定最终提示，不把 403 或 429 误报为未登录 |
| 离线或本地视频 | 不请求在线备用源。视频轨不支持且没有可用备用时暂停 |
| 播放仍未出帧 | 第一次满 3.5 秒重绑表面。第二次满 3.5 秒后在线来源才允许尝试同清晰度换源，随后可以提示用户降画质。每轮各一次，不因时钟回拨重复触发 |

[操作 728](../../../../rust/raven-parsers/crates/raven-core/src/media/playback_recovery.rs)只接收状态、错误码、时间和标志。调用方按指令执行，任一恢复动作成功就停止。视频地址、凭据、异常消息和媒体内容不会传入该操作。

[操作 705](../../../../rust/raven-parsers/crates/raven-core/src/media/stream.rs)的四条备用源和降档路径已移除 Kotlin 候选选择副本。6 个当前流各遍历 64 种已尝试集合，逐项比对同档、低档和兼容候选，再对照每个当前流的下一低档，共 1,158 次完整对象或空结果比较。拒绝编码的元数据不触发自动换源。初次选择和地址刷新在未得到 Rust 报文时仍使用 Kotlin 兼容分支。

## 验证结果

- Rust 全特性工作区 865 项通过，含 4 项新的恢复决策测试。
- 媒体模块 340 项通过，含上述文件的全部 9 项。另有 6 项独立基准测试按默认配置跳过，涉及下载错误分类、阅读内存和万文件扫描。播放器功能模块 238 项通过，含 46 项 PlayerViewModel 测试。
- 设置模块 SettingsViewModel 11 项通过。默认 ARM64 Debug 构建通过，Cargo、Gradle 和 APK 的 JNI 库按去符号阶段一致，去符号前后 20 个加载节无差异。应用与媒体模块 Lint、Detekt 均未报告问题。

## 断网验证与安装包摘要

在专用 API 34 x86_64 模拟器上关闭 Wi-Fi 和移动数据，确认没有默认路由。第一次使用 SwiftShader 时，模拟器进程在首条测试开始后异常退出，未得到结果。重启时改用宿主 GPU、关闭 Vulkan，未修改应用或测试。每次安装后回读宿主和测试 APK 摘要，再分别执行以下四项。

| 用例 | 上批网络宿主 | 本批播放宿主 |
|---|---|---|
| [本地文件丢失后还原并重试](../../../../app/src/androidTest/kotlin/com/raven/app/PlayerViewportAndroidTest.kt)确认首帧 | 通过 | 通过 |
| [已完成下载](../../../../app/src/androidTest/kotlin/com/raven/app/CompletedDownloadPlaybackAndroidTest.kt)进入详情后手动播放 | 通过 | 通过 |
| [后台视频](../../../../app/src/androidTest/kotlin/com/raven/app/BackgroundVideoResumeAndroidTest.kt)只保留音轨，通知暂停后重开续播 | 通过 | 通过 |
| [自动播放和画中画](../../../../app/src/androidTest/kotlin/com/raven/app/PlayerViewportAndroidTest.kt)保留详情，横竖屏切换，手动进入 PiP 并继续播放 | 通过 | 通过 |

这组测试验证用户可见结果。恢复分支的顺序与次数由 Rust 和 JVM 测试分别验证。没有在平板上安装应用、切换屏幕或测量真机性能。未构建正式版。

| 文件 | SHA-256 |
|---|---|
| 上批 x86_64 Debug | `055d332e44cc1ce4971f42f106c6e2cdd85494b87c8840a6bebf020617fe2337` |
| 本批 x86_64 Debug | `b14afd18e7a1eb472ad78048ac247f5c5eadb4d4336befc58fa498737f7bd831` |
| 共享 AndroidTest APK | `f468cd04f4a4e5195e72af35c2444d2f4ad8d46d4454deb2dbec8879010571e6` |
