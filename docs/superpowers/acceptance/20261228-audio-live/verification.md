# 音轨连续下载、进程恢复与离线切歌

2026-12-28 · [架构切换第五批](../../plans/2026-12-28-raven-rust-cutover.md) · [逐机结果](device.json) · [前一批分段验证](../20261228-audio/verification.md)

## 修复

[播放代理](../../../../rust/crates/raven-media-proxy/src/server.rs)原先另建 HTTP 池，导致 Rust 引擎已配置系统代理时，插件和下载遵照该设置，播放仍直连。[回归测试](../../../../rust/crates/raven-ffi/src/proxy_tests.rs)先在首条流出现 `unexpected route for stream 0`。[引擎](../../../../rust/crates/raven-ffi/src/lib.rs)改为向播放代理传入同一组客户端与动态代理设置，每次启动仍生成独立访问令牌、流表与缓存。复测同一服务先经代理，再按排除列表直连，最后移除代理，三次均返回预期内容，上游未收到播放令牌。该测试逐次建立新连接，不覆盖已复用连接的切换时机。

## 连续验证

[界面测试](../../../../tools/audio-qa/androidTest/AudioPlaybackFlowTest.kt)在测试 Activity 中挂载真实共享壳、Android 播放端口及 AndroidV2Core，使用模拟器内的独立 v21 路径。真实 ASMR100 WASM 插件调用[本地 HTTPS 服务](../../../../tools/audio-qa/loopback.py)，只返回合成元数据和两段静音 WAV。测试程序检查活动网络为空，通过 adb reverse 访问本机回环端口。服务不转发请求，不记录原始链接或请求头，拒绝会话头。

1. 打开预置收藏，Media3 进入 PLAYING，时长 12 秒。点击「下载全部 2 首」「下载队列」「暂停」「继续」。核对同 ID 的联网工作在队列中等待。
2. 为保持断网，由测试单独投递一次无联网约束的真实 AndroidAudioWorker。首轨下载地址第 2 版返回 403，插件重新解析到第 3 版，服务拒绝过期版本。第二首写到一半后服务保持连接。
3. [主机脚本](../../../../tools/audio-qa/verify.py)核对模拟器、进程和测试状态，强停测试应用。首轮会报告 `Process crashed`，单看该提示无法判断成功。读取停机后的数据库与 WAL，须恰有一条 DOWNLOADING，完成 1/2、进度 0.5。核对第二首临时文件、112 字节断点及其记录的本地前缀 SHA-256。
4. 显式重开测试进程，不补投请求。WorkManager 以原 UUID 第 2 次执行成功。首轨没有再下载，第二首 Range 与已验证的前缀严格一致，服务返回 206。完成后共 1,152,088 字节，无残留分片。打开已完成记录并切歌，逐首核对 SHA-256 与 Media3 的 PLAYING 时长。服务全程只收到一次在线播放请求。

| x86_64 模拟器 | 写入 → 重开 PID | 第二首落盘字节 | 校验通过并复用的字节 | 离线播放时长 |
|---|---|---:|---:|---|
| API 24 | 3416 → 3634 | 384,022 | 8,192 | 12 秒、24 秒 |
| API 34 | 3464 → 4222 | 384,022 | 8,192 | 12 秒、24 秒 |

偏移随网络分块变化，不能固定为 8,192。首次尝试将数据库放在测试专用目录，冷启动的 Worker 可能先打开应用路径，重开后读不到记录。最终改用只读模拟器中应用自身的路径，并在测试进程初始化阶段配置本地服务。两次结果均来自新实例，无人工唤醒。

## 复现

[未收藏下载](../20261229-smart-offline/verification.md)先把重开后的验证入口移到智能书架。[现行脚本](../20261229-smart-catalog/verification.md)从仅有一条未收藏的音频进度开始，下载前和重开后均点击同一条智能规则中的作品，保留原始传输与恢复断言。

Windows 需 Python 3.12、cryptography、Android SDK、NDK、cargo-ndk 和离线 Cargo 依赖。按[多平台指南](../../../v2/README.md)生成常规库、绑定与插件。准备无 v21 数据的 x86_64 AVD `RavenVerify24` 与 `RavenVerify34`。从仓库根目录在一个终端运行 `python -u tools/audio-qa/loopback.py`，保持进程存活。另一个终端执行以下步骤。服务重启会更换临时证书，需重新暂存并构建测试包。

```powershell
python tools/audio-qa/stage.py
.\gradlew.bat '-Praven.v2=true' '-Praven.rustAbis=x86_64' '-Praven.audioQa=true' :app:assembleDebug :app:assembleDebugAndroidTest
python tools/audio-qa/verify.py 24
python tools/audio-qa/verify.py 34
New-Item -ItemType File -Force build/audio-qa/stop
```

[暂存脚本](../../../../tools/audio-qa/stage.py)在 build 目录校验 Rust 源码副本，只在副本中使用本次本地服务的公开证书。另名的 x86_64 测试库仅打入显式启用的 instrumentation APK。每次运行自动启动、关闭独立只读实例，输出 `build/audio-qa/api<版本>/verified.json`。不接受外部设备序列号，不安装系统证书，不修改系统代理。

## 回归与边界

- `cargo test --manifest-path rust/Cargo.toml --locked --workspace` 通过 135 项。常规 v2 的 7 个共享模块、Windows 及两个应用测试类共 73 项通过。两种 v2 测试配置的应用 APK 逐字节相同。39 个插件、清单、3 个 Android ABI 和 Windows DLL 与暂存文件及构建输出核对一致。
- 关闭测试开关后，常规 v2 与默认 ARM64 的应用、测试 APK 中都没有测试证书、专用原生库或测试入口。默认 Debug 构建和 Detekt 通过。常规 v2 构建报告 Skiko 依赖版本不一致和 Gradle 弃用警告。
- 本次没有操作平板、改变正式入口或迁移 v20 主库。断网下保留生产联网任务，恢复的是测试投递的同一无约束请求。未验证生产联网约束解除后自行启动、系统自行拉起应用、锁屏长任务、外部 CDN 或扬声器输出。
