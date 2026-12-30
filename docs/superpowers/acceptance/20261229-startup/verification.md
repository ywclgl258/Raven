# 默认壳启动保护与 ARM64 独立包验证

2026-12-29，源码 1.2.6 / 63。默认 Android 仍打开 v20。没有替换默认界面、切换真实用户库或发布应用。

## 升级占用目录时的启动顺序

此前默认进程启动时会先创建依赖图。若 v21 正在独占复制，默认连接可能打开失败，偏好路由也可能在首次读取超过 10 秒时永久选择进程内的应急设置。现在 [Rust 574、575](../../../../rust/raven-parsers/crates/raven-core/src/database/startup.rs) 与 [v21 受控复制](../20261229-write-gate/verification.md) 共用目录锁。

1. [默认 Application](../../../../app/src/main/kotlin/com/raven/app/RavenApplication.kt) 在创建 Koin、偏好路由和业务任务前尝试共享访问。获取后保留至进程作用域结束，覆盖数据库连接之间的空窗期。冷切换必须在默认进程启动前决定。
2. 竞争期间主页面和播放页显示受保护的等待页，按 Rust 返回的 500 毫秒间隔在后台重试。异常锁文件保留原样，由用户重试。WorkManager 使用明确的重试任务，避免反射提前构造真实 Worker。视频、音轨、视频下载和图集下载服务按实例决定是否接收命令。站点认证和图集解锁入口取消本次请求。
3. [应用锁规则](../../../../rust/raven-parsers/crates/raven-core/src/security/app_lock.rs)由 Rust 780 判定。未加载、锁定、私密空间或偏好应急状态下不得移除防截屏。已取消或会话版本过期的生物识别回调不能解锁，也不能覆盖当前提示。系统凭据和验证界面由 Android 保管。

## 平板

[平板记录](tablet.json)对应 API 37 ARM64 的独立安装。清单中的测试目标是包本身，无 INTERNET 权限。安装前检查三套原生库、39 个 WASM 及回放证书隔离。安装后核对设备上的 APK 摘要。共 12 项通过，含卡片可见性及 URL 检查、音轨队列、小说写入和不同进程重开。39 个插件与桌面逐条一致。完成后仅移除本次安装的独立包，正式版、Debug 和原应用测试包的 APK 摘要前后一致。平板始终未接收唤醒、锁屏或改设置命令，两次取样均为唤醒状态。

| 独立包操作 | 中位数 | P95 |
|---|---:|---:|
| 离线音频空页校验 | 6.406 ms | 7.985 ms |
| 128 条记录的可见片库快照 | 2.662 ms | 3.371 ms |

各预热 5 次，采样 50 次。P95 取按升序排列的第 48 个值。快照计时只包括桥接调用。样本不代表真实站点、大库、默认应用启动耗时或前后台功耗。

## 应用级验证

[专项运行器](../../../../app/src/v2AndroidTest/kotlin/com/raven/app/v2/StartupLeaseRunner.kt)只接受临时断网 x86_64 模拟器及无既有 Raven 库的 Debug 环境。在实际 Application 启动前创建合成的主库与偏好，写入防截屏设置，持有 v21 独占句柄。正常 AndroidJUnitRunner 仍单独可用。

在已生成 v2 原生库与插件后，使用 `-Praven.v2=true -Praven.rustAbis=x86_64` 构建 `:app:assembleDebug :app:assembleDebugAndroidTest`，执行以下命令。

```powershell
python -B scripts/verify-v2-upgrade.py 24 --startup
python -B scripts/verify-v2-upgrade.py 34 --startup
```

### 从失败到修复

- 第一轮编译时应用无法解析启动就绪接口。将依赖 Android Context 的准入判断放进默认数据库 Android 模块，保持 common 为纯 JVM。重新编译通过。
- 只在测试清单声明专用运行器时，构建工具覆盖了第一个 instrumentation 的类名。现在显式保留常规运行器，以第二个入口执行冷启动测试。音频回放变体沿用自己的入口。
- API 34 首次验证在启动前检测到活动网络并终止。Android 的策略路由允许主路由表为空时仍有默认网络。脚本只对自建的隔离模拟器断网，在 API 34 启用飞行模式，安装前、每个测试前后均检查系统默认网络。
- API 34 第二轮复现 `ForegroundServiceDidNotStartInTimeException`。只调用 `stopSelfResult` 无法满足系统的前台服务要求。现在 [四个服务共用的启动处理](../../../../core/media/src/main/kotlin/com/raven/app/core/media/StartupService.kt)在 API 26 及以上使用已有频道和服务编号，申请前台后立即撤销通知并结束命令。通知设为秘密可见性，不含作品、站点或操作入口。系统可能短暂显示通用提示，验证的是等待结束时没有新增通知。
- 最终复测中，等待页创建后主动重建一次，两次窗口均有防截屏标志。独占期间未建立 Koin，真实 Worker 执行次数为零。释放后页面重建并恢复预置的防截屏偏好，未进入内存应急库。不同进程再次验证 PIN 解锁前内容不挂载、解锁后允许截图、重新锁定恢复保护。

| 临时设备 | 持锁观测时间 | 普通服务启动 | 前台服务启动 | 等待时 Worker 尝试次数 | 恢复后实际执行次数 |
|---|---:|---:|---:|---:|---:|
| API 24 x86_64 | 10,512 ms | 4 | 系统无此接口 | 2 | 1 |
| API 34 x86_64 | 10,510 ms | 4 | 4 | 2 | 1 |

测试在同一应用进程内加载两套 SQLite 原生库。使用不同文件描述符争用相同目录锁，未用物理平板安装 Debug 双包。跨进程异常退出后的释放由[上批原生测试](../20261229-write-gate/verification.md)覆盖。没有验证硬件生物识别、真实低空间、30 分钟锁屏、生产媒体或双向增量恢复。回读 v20 无法自动合入 v21 期间的新增、更新和删除。

## 验证清单

- `cargo test --locked --manifest-path rust/raven-parsers/Cargo.toml -p raven-core --features sqlite -j 3 --lib` 通过 846 项，含启动锁竞争、重复释放、异常锁文件、全部 32 种窗口组合及过期生物识别回调。
- API 24、34 在同一对 Debug 包上各通过 12 项，包含专项冷启动、PIN 窗口和原有 10 项升级测试。两台模拟器在每次测试前后核对 Android 默认网络。把两台模拟器和独立包平板的记录交给 `scripts/compare-v2-plugins.py` 后，三次 Android 结果都与桌面 39 个插件一致。模拟器已退出。
- 常规 v2 构建的桌面与 JVM 报告共 105 项，失败、错误与跳过均为零。基线配置、Debug 双包及独立包构建通过。主包带三种 ABI 的 v2 内核、ARM64 默认解析器和 39 个 WASM。重建的独立包与平板安装时的摘要一致。
- 恢复默认构建后，数据库结构迁移 3 项、全文索引迁移 7 项、应用锁 7 项、启动 2 项和设置隐私 3 项通过，共 22 项。默认 Debug 双包及 detekt 通过。默认应用只带 ARM64 的 `libraven_parsers.so`，不含多平台内核、v2 插件或冷启动运行器。两组普通应用与测试包未检出音频回放专用库和运行器。独立启动入口只存在于 v2 应用测试包中。
- [模拟器、原生库及构建摘要](device.json)记录测试方法与 JUnit 报告计数，包括构建系统确认无需重新执行的任务。命令由 Gradle Wrapper 运行。Gradle 仍报告 Skiko 版本兼容、弃用功能和 AndroidManifest.xml 第 48 至 51 行的提示。
- `scripts/check-redlines.ps1`、`scripts/audit-stats.ps1 -Verify`、Rust 边界自测和严格检查、变更涉及的 Rust 文件格式检查与 `git diff --check` 均通过。严格检查发现 0 条违规、26 个登记平台桥。
