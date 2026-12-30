# 跨端 Rust 核心与离线插件对照

2026-12-28，Windows x64，Debug 内核。Android 使用只读、无窗口的 x86_64 模拟器，关闭 Wi-Fi 和移动网络，核对默认路由为空。测试只在临时目录中创建合成记录，结束后退出全部模拟器。未操作平板、正式安装或用户主库。

## 结果

| 验证对象 | 结果 |
|---|---|
| [多平台 Rust 工作区](../../../../rust/Cargo.toml) | 99 项通过，含隐私、回滚、慢订阅、取消加载和站点清单对照。独立于默认应用的 `rust/raven-parsers` |
| Windows JVM | 内核桥接 6、片库 4、设置 4、浏览 4、桌面应用 12，共 30 项通过 |
| Android JVM | `LegacyDataStoreImporterTest` 3 项通过 |
| [Android 设备用例](device.csv) | API 24、25、34 各 5 项通过，各 0 失败、0 跳过。每个方法均有开始和成功状态。耗时按整套记录 |
| [WASM 逐项对照](plugins.csv) | Windows 与三个 Android 版本各返回 39 项，全部字段相同。视频 13、漫画 6、连载 6、图集 11、音频 1、小说 2 |
| 默认 Android | 关闭 v2 后 ARM64 Debug 双包与 Detekt 通过。应用的 Raven 库为 `libraven_parsers.so`、`libraven_sr.so`。两个包均无 `libraven_core.so`、v2 插件目录、应用桥接入口、UniFFI 内核类和 v2 设备测试类 |
| 工程检查 | 统计和静态红线通过。Rust 边界自测通过，严格扫描 0 违规，25 条已登记平台桥。Gradle 仍提示 Skiko 版本不一致及弃用项 |

## 失败样本和修复

1. **重开后隐私失效。** 首次复现中，隐藏收藏重新可见，站点无痕标志丢失。[Rust 隐私策略](../../../../rust/crates/raven-db/src/privacy_settings.rs)在开放查询前读取设置，兼容 JSON 数组、旧逗号列表和字符串集合。增量编辑在写事务中合并，提交后更新内存策略，保留已有恢复范围。测试覆盖两个并发编辑、SQL 中止、损坏数组、删除和重开。Android 偏好导入保留原始文件与迁移标志。
2. **收藏和搜索。** [共享用例](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/LibraryRoundTrip.kt)写入四条同 ID、同时间的记录，逐字段检查收藏、FTS 行、排序、中文前缀与中缀、限额、空输入和删除。两个冻结身份 `coserslove`、`cospie` 能从本地历史记录和搜索结果回读。先订阅，单次写入，检查表名和顺序，取消后换新订阅者。Windows 曾测得 JVM 与 Rust 读钟相差 1 ms，事件时间限于写入前和接收后各放宽 16 ms，业务数据的时间戳仍精确比较。
3. **通知溢出。** 用慢回调阻塞 Rust 分发，随后写入一次隐藏设置并发送 80 次无关通知。此前落后的接收者只看见剩余通知。另一个测试在 JVM 暂停单个订阅者，快订阅者在队列填满后也超时。Rust 现在对广播落后发送空表列表，JVM 保留最近 64 条通知，各订阅者按序号识别缺口。片库和设置遇到空表列表重新读取状态。该机制恢复最新状态，不提供逐条历史重放。
4. **取消后仍注册。** [Rust 测试](../../../../rust/crates/raven-ffi/src/lib.rs)阻塞唯一工作线程，轮询后丢弃加载请求，释放线程后核对注册表。原路径仍注册组件。现由后台准备组件，请求等待成功后才发布。取消前已开始的编译可以完成并写缓存。两端另验证摘要不符与校验结束时取消均保持空注册表。
5. **低版本启动失败。** 首轮 API 34 成功，API 24 和 25 均在 `uniffiCloneHandle` 抛出 `NoSuchMethodError`，各 5 项失败。[UniFFI 配置](../../../../rust/crates/raven-ffi/uniffi.toml)避免调用 API 28 引入的 `Reference.reachabilityFence`。重新生成后全部通过，保留 minSdk 24 和 JVM 17。API 25 曾遇到 ADB 流式传输停滞，最终三台均使用非流式安装。

## 复验和边界

按[多平台验证说明](../../../v2/README.md)生成绑定、暂存组件、运行工作区测试和桌面用例。Android 另设 `-Praven.v2=true -Praven.rustAbis=x86_64` 构建 Debug 双包，在隔离模拟器运行整类测试。[插件用例](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/BundledPluginContract.kt)对清单中的每个组件执行相同的离线探针。将三个原始状态文件分别传给[比较脚本](../../../../scripts/compare-v2-plugins.py)的 `--android-log`。修改回复、改类别、漏行、重复行、标记失败或跳过的六份反例均被拒绝。

| 文件 | 最终 SHA-256 |
|---|---|
| Windows `raven_core.dll` | `92ae950e6f84e309cca36e9d5f22bee0f4ecc808071ef9c45d201ba80ae7de7b` |
| Android v2 Debug 应用 | `35215ef7eb99d3c0d0c67d6d79957897c6289cf9162c6625d98d511f327fdc79` |
| Android v2 测试包 | `d5bdd4019e821d6a0f25895145dbdac1eba3d04bd6105ba976428122ebcef424` |
| `v2-plugins/manifest.sha256` | `87cc948910839e8759ad76cae15d24105bb8143d2626a9fcca80ac82ea316aa8` |

逐台回读安装路径并核对两个 APK 摘要。39 个 WASM 和清单与暂存目录逐字节一致，三种 ABI 的核心库与相应构建输出一致。仅在 x86_64 执行 Android 用例。此次未测 ARM 真机性能、真实站点翻页、完整导航、冻结作品播放、Windows 系统凭据互操作或主库回退。v21 使用独立文件，默认入口和 v20 库保持不变。下一步见[第五批计划](../../plans/2026-12-28-raven-rust-cutover.md)。
