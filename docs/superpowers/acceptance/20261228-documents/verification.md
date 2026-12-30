# 本地图集与 Android 文档授权

2026-12-28 · [架构切换第五批](../../plans/2026-12-28-raven-rust-cutover.md) · [复现步骤](../../../v2/README.md#本地图集与文档授权)

## 切换范围

可选壳在片库中关联单张图片、图片文件夹和 CBZ。Windows 使用文件系统路径。Android 经[系统文档选择器](https://developer.android.com/training/data-storage/shared/documents-files)选取文档或目录树，仅持久化读取授权。[平台桥接](../../../../shared/core-bridge/src/androidMain/kotlin/com/raven/app/shared/bridge/AndroidBookDocuments.kt)列出直接子项、检查授权，通过 [detachFd](https://developer.android.com/reference/android/os/ParcelFileDescriptor#detachFd()) 交出只读句柄。[Rust](../../../../rust/crates/raven-ffi/src/documents.rs)接管句柄并在读取结束时关闭。打开已有记录不会自动申请新授权。

[本地索引](../../../../rust/crates/raven-media-utils/src/local_book.rs)对路径和文档统一执行自然排序、页数、条目和大小检查。最多检查 10,000 个条目，最多 2,000 页，单页读取上限 24 MiB，索引按元数据累计不超过 1 GiB。未知大小的目录图片按每页 24 MiB 计入，可能提前达到上限。CBZ 需要能随机定位的文件句柄。不会预先解压整本书。关联时先验证首页，按需读页，读取前后都核对授权。

[片库事务](../../../../rust/crates/raven-db/src/library.rs)在独立 v21 数据库的 `raven_v2_local_books` 表保存位置和读取权限归属。标识来自位置字符串的 SHA-256，移动文件或更换 URI 可能生成新记录。收藏链接使用 `ravenlocal://` 和标识，进度与全文检索不写入原始位置。关联失败释放本次新取得的授权。删除时保留原文件、关联前已经持有的授权及其他下载或收藏仍引用的授权。系统授权操作与 SQLite 事务分开执行，未验证两者之间强杀进程的情形。

## 设备证据

[常规回归明细](device.csv)记录 53 次方法执行。[文档明细](documents.csv)另列 5 组跨进程验证，每组包含两次独立的 instrumentation 启动。逐项核对状态、方法、成功计数、结束码以及两阶段 PID。耗时列是整次运行的秒数，包含人工选择文件的等待时间，不用于推断翻页性能。

| 环境 | 应用对照 | 独立回归 | 跨进程验证 |
|---|---|---|---|
| API 24 x86_64 | 8/8 | 7/7 | 系统选择器 4679 → 4811 |
| API 25 x86_64 | 8/8 | 7/7 | 系统选择器 5307 → 5707 |
| API 34 x86_64 | 8/8 | 7/7 | 系统选择器 4613 → 5108，私有提供方 5369 → 5412 |
| API 37 ARM64 平板 | 未运行 | 8/8，含拆分前的授权方法 | 私有提供方 27942 → 27993 |

[系统选择器测试](../../../../app/src/v2AndroidTest/kotlin/com/raven/app/v2/SystemBookPickerTest.kt)通过测试 Activity 挂载共享壳、实际 Android 选择器和独立临时库。在隔离模拟器上选中两页的测试 CBZ，确认只有读权限。点「下一页」后检索到第 2 页，重启进程后界面显示 `2 / 2`，原生读页成功。撤权后已打开的阅读对象再次读取失败，错误不包含 URI。API 24、25 首次从下载列表查找超时，改从内部存储的 Download 目录选择后通过。

[私有提供方测试](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/DocumentReaderContract.kt)覆盖目录与 CBZ、乱序页名、重复关联、损坏图片回滚、保留已有权限、跨进程恢复、撤权、重新选择以及删除后保留文件。API 24、25 上测试提供方向同 UID 授权时，首个持久授权调用在进入业务代码前抛出 SecurityException。将此用例移到 API 26 起的独立测试类，保留原七项回归。旧系统上的有效证据来自跨 UID 的系统选择器。未在 API 26 至 33 逐版验证。

平板只安装过无联网权限、目标为自身的临时测试包。拆分前已完成全套检查和分阶段验证，并已卸载。拆分测试类后再次安装返回 `INSTALL_FAILED_USER_RESTRICTED`，系统报告取消安装，未重试。复核原正式版、Debug 版、原应用测试包的 APK 摘要和屏幕唤醒状态均未变化，临时包未残留。拆分后在三台模拟器上复测七项，API 34 另跑两阶段授权。两个独立包内的原生库和插件逐文件一致。

## 构建及对照

- Rust 工作区 `cargo test --locked --manifest-path rust/Cargo.toml` 通过 125 项。Windows DLL、三种 Android ABI 的动态库和 UniFFI 绑定已更新。
- JVM 测试通过 71 项，桥接 10、片库 7、设置 4、浏览 9、阅读 9、播放 5、共享壳 4、Windows 12、Android 定向 11。结果 XML 中无失败、错误和跳过。
- Windows 与七份 Android 常规报告逐项比对 39 个 WASM 插件，结果与[浏览批次清单](../20261228-feed/plugins.csv)一致。回复或类别不符、缺行、重复、失败及跳过六种负例均被拒绝。
- 移除 v2 开关后默认 ARM64 Debug 双包和 Detekt 通过。检查两个 APK 的文件与 DEX，未带入 v2 运行时、文档提供方、共享桥接、可选测试、原生内核或插件目录。默认入口、v20 主库、版本和发布渠道保持不变。

| 本地验证产物 | SHA-256 |
|---|---|
| Windows DLL | `600f49fffc1ff4f23721e743d17c05efa8675aade062689eba93314cae3ea590` |
| 可选应用 APK | `dee368a88e6ee72c1342724880c4bc21053e99ef5b6314ab64a0a18db0b5ddea` |
| 可选应用测试 APK | `feeb98cddaa379c6560cdc41416ba2e2762a9fc241907b0c36dd5b50dc39e88b` |
| 平板实测独立 APK（拆分前） | `c325ea840916d5d6c43c2f5aaaf4bc8ef185c9a888cc58580be11759b5acba8f` |
| 模拟器独立 APK（拆分后） | `64a0225a1f5510783575a608570f6457f1134829330680e2acc0d67e110edf6b` |
| 可选应用与两个独立包的 ARM64 内核 | `048e15bc1a840817e15ff41d89d3c79d2d18daef8c7c9666315dc67165678d6e` |
| 三个包共用的插件清单 | `55e0b55b323abe2fed360a18235d4b46718c0cf4ec57440f8b772c18297a0c6e` |

## 后续范围

尚未切换默认应用壳，未迁移旧版文件位置，也未接入文档 URI 的音视频播放。系统选择器只在模拟器验证了 CBZ，目录授权使用私有提供方测试。平板完整阅读界面、长时间锁屏、实际 CDN、断点续传及后台调度仍需另验。Windows 本地路径与重开已测，未手动操作桌面文件对话框。
