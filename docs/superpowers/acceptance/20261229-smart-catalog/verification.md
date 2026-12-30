# 跨来源智能书架

2026-12-29 · [切换计划](../../plans/2026-12-28-raven-rust-cutover.md) · [逐机记录](device.json) · [上一批已完成下载](../20261229-smart-offline/verification.md)

## 从历史记录到本地播放

可选壳打开旧智能书架时，只有播放进度、阅读进度、普通书架关系或未完成任务的作品也能出现。点击有可用公开页的作品可以继续阅读或播放。相同作品下载完成后从同一入口打开本地文件。无可用地址或冻结站点的纯历史记录只显示保存的信息。全程不产生收藏。

[默认 Android 客户端](../../../../core/database/src/main/kotlin/com/raven/app/core/database/domain/SmartShelfEvaluator.kt)和[多平台数据库](../../../../rust/crates/raven-db/src/collections/smart/catalog.rs)现在通过 [raven-library](../../../../rust/raven-parsers/crates/raven-library/src/lib.rs) 共用章节归并、进度完成判断、规则筛选、计数和稳定排序。默认端的 Kotlin 桥负责打包输入和还原字段。多平台端从同一事务读取可见的普通书架、收藏、观看进度、阅读进度和下载，按站点与作品合并。仅带音轨进度时识别为音频。系列的章节时间相同按 UTF-16 顺序选取，继承可见章节的作品元数据，单章读完不会标记整部完成。

旧规则显示前 500 项，同时保留完整命中数。最近添加按添加时间降序，其他规则按最后活动时间降序，同分保留来源顺序。可选壳新建的关键词规则仍按收藏筛选。进度或书架记录从 [UniFFI](../../../../rust/crates/raven-ffi/src/collections.rs) 只向列表提供作品键与标题，打开时重新读取当前规则和可见性。隐藏、删除或被其他来源替代的旧结果不再打开。新阅读进度仅保存经校验的公开作品页。签名查询、跨站地址和本机文件路径不写入作品链接。

## 多平台验证与复现

- [数据库回归测试](../../../../rust/crates/raven-db/src/collections/tests.rs)先复现预期七条结果而实际为空，再验证修复、恢复显示、同分排序和上限。运行 `cargo test --manifest-path rust/Cargo.toml --locked --workspace` 通过 139 项，嵌套子进程不重复计数。运行 `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --workspace --features sqlite,device-metrics` 通过 881 项。插件离线回放覆盖两章切换、重开与作品地址校验。
- 运行 `scripts/build-rust-core.ps1 -Debug -Android` 重建绑定、Windows DLL 与三种 Android ABI。常规 v2 构建的七个共享模块、Windows 和两个应用 JVM 测试类合计 75 项通过。默认 Android 的书架、完成策略、备份隐私与阅读迁移合计 17 项通过，Detekt 通过。默认 ARM64 Debug 应用与测试包中均无 v2 入口、插件或连续播放测试夹具。
- API 24、34 各在隔离的 x86_64 只读模拟器运行[独立桥接测试](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt) 8 项和[音轨写入与重开](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/AudioQueueTest.kt)两阶段。两机 39 个插件结果逐项相同。向临时库写入 502 个同时间图集和一个暂停任务，确认 503 项命中、500 项展示。另检查两部阅读记录、冻结站点、隐藏并重开以及删除规则后拒绝旧点击。
- 按[连续验证流程](../20261228-audio-live/verification.md#复现)运行[界面测试](../../../../tools/audio-qa/androidTest/AudioPlaybackFlowTest.kt)。仅用一条未收藏的音频进度进入「智能书架」，点开作品、播放、下载两首、暂停并继续。两机强停后均在新进程恢复原工作请求，从第 7989 字节续传，再次从同一规则进入，核对双文件摘要并离线播放 12 秒及 24 秒音轨。断网模拟器使用本机 HTTPS 合成响应并由测试投递无联网约束的请求。生产联网约束、系统自行唤醒、真实 CDN 和锁屏长任务仍待验证。

| 多平台阶段校验对象（接入操作 96 前） | SHA-256 |
|---|---|
| 独立包，两机安装后回读一致 | `9556d9a790966abbfa2f33c487e4e4b3dde549bc083755de601460f503a9ad3a` |
| v2 Debug 应用，开启与关闭测试开关时一致 | `16760017507198cdbe6895ae87430b03f2e08420400f413a7085411ea8006031` |
| v2 常规应用测试包 | `71c0d4989a22d4f0bc242e5408711ef2ab36ec08f87d00644655e57775b70ba1` |

## 默认 Android 端候选合并

[操作 96](../../../../rust/raven-parsers/crates/raven-core/src/library/catalog.rs)在默认端按站点和作品聚合普通书架、媒体收藏、观看进度、归并后的阅读进度及下载。操作 83 先选出系列最新章节，操作 96 选择每个字段来自哪条记录，计算进度比例、完成、离线、下载状态和活动顺序，操作 20 按具体规则筛选。[Kotlin 桥](../../../../core/database/src/main/kotlin/com/raven/app/core/database/domain/RustSmartCatalog.kt)传入标识、时间、进度数值与状态标志。标题、封面、链接和标签留在 JVM，按 Rust 返回的下标和作品键读取，校验来源属于同一站点及作品。播放进度没有其他类型来源时，默认端沿用原视频类型，音轨标志参与完成判断。可选壳可以直接按音轨标志选择音频入口。

[回归测试](../../../../core/database/src/test/kotlin/com/raven/app/core/database/SmartShelfEvaluatorTest.kt)用含同名跨站作品、空字段、重叠来源、连载章节、极值时间和混合下载状态的输入，对照 Kotlin 兼容路径逐字段比较。另核对 4096 项完整排序与前 500 项展示。操作 96 输入超出 16 MiB 或标识无法合法编码时，完整退回已有 Kotlin 合并，尾项保留。上游操作 83 仍有独立的输入上限。新增协议测试先复现无应答，再验证位置、音轨完成阈值、截断与非法字段。加上新用例后，默认 Rust 工作区通过 882 项，默认 Android 五个 JVM 测试类通过 33 项。随后运行 `:core:database:testDebugUnitTest`，37 个测试类合计 269 项通过，无跳过。常规 v2 构建重跑 75 项通过，三种 ABI、39 个插件及 Windows DLL 核对一致。恢复默认 ARM64 构建后，应用与数据库独立测试包内的 `libraven_parsers.so` 摘要一致，Detekt 和严格边界检查通过。

### 设备对照

[独立用例](../../../../core/database/src/androidTest/kotlin/com/raven/app/core/database/SmartCatalogAndroidTest.kt)在 API 24、34 分别比较 1024 条书架、1024 条音频进度和 512 条下载合并成的 1024 项结果。检查所有字段、标签、顺序、完整计数和展示上限，并用多字节作品键触发扩容。预热 5 轮后交替顺序测试 20 对，每次校验完整结果。下面为普通安装后的毫秒数，Rust 路径含序列化、JNI 和还原对象，未计入数据库读取、界面绘制或章节预处理。[逐次采样](default-catalog.json)另含开发中间版本和系统执行 speed 编译后的结果。

| x86_64 只读模拟器 | Rust 中位数 | Kotlin 中位数 | Rust P95 | Kotlin P95 |
|---|---:|---:|---:|---:|
| API 24 | 4.033 | 1.970 | 5.210 | 3.374 |
| API 34 | 32.735 | 25.530 | 39.352 | 30.267 |

API 34 初版逐键创建严格编码器时中位数为 118.858 毫秒。改用连续缓冲区、复用相邻站点编码且对代理字符保留严格校验后，两台模拟器仍比 Kotlin 慢。该计算由现有后台流去抖并共享。下一步应从 Rust 数据库直接生成候选以消除整批往返，并在 ARM64 平板允许安装独立包时复测。当前数据不能推断真机收益。

使用 `-Praven.rustAbis=x86_64 :core:database:assembleDebugAndroidTest` 构建。仅向隔离模拟器安装目标为自身的 `com.raven.app.core.database.test`，安装后回读 APK 的 SHA-256 为 `bbc01ccb2503b346ae02f305ae5969493e7033310fe6ac3ef6bc8e49ec98d776`。分别运行 `SmartCatalogAndroidTest` 和 `CutoverBootstrapAndroidTest`。两机各通过一项合并和八项数据库启动恢复测试。两机均已关闭。

本批未在平板上安装或运行应用，也未操作屏幕。此前系统曾[取消独立包安装](../20261228-documents/verification.md)，本批仅使用隔离模拟器。正式数据库仍是 v20，未切换默认壳。构建中的 Skiko 版本提示与 Gradle 弃用警告仍需处理。

## 后续进展

[默认片库直接读取](../20261229-native-catalog/verification.md)已将 v20 连接内的多表合并、首页预览和详情筛选交给 Rust。有效音轨标记在两个入口和 Kotlin 兼容路径中都能正确识别音频。本文中关于操作 96、仅有播放记录时的默认类型和设备性能的结论，保留为切换前的对照。
