# 5.3c 阅读进度与在线正文 · 2026-12-28

本批验证可选的 `-Praven.v2=true` 路径。Android 默认入口、v20 主库、插件包及发布版本保持原状。可选壳仍使用独立的 `raven-v2.db`。本批没有新增表。

## 读写和隐私

[共享入口](../../../../shared/ui-shell/src/commonMain/kotlin/com/raven/app/shared/ui/ShellLiveGateways.kt)从 Rust 取得本次打开的章节、可用页面和保存回调。[阅读器](../../../../shared/feature-reader/src/commonMain/kotlin/com/raven/app/shared/reader/state/ReaderStateHolder.kt)把翻页事件按顺序提交到应用壳的协程作用域。离开阅读页面后，已经接受的写入可以完成。立即重开会先等候这些写入。关闭整个应用或杀进程时仍可能丢失尚未提交的写入。

| 场景 | 本批检查 |
|---|---|
| 单页与双页 | 界面按列表顺序使用从 0 开始的索引，拒绝负数和超出页数的事件。[Rust](../../../../rust/crates/raven-ffi/src/reader.rs)保存从 1 开始的页码。普通双页记首张，翻到最后一组记末张。恢复时定位到包含该页的组合 |
| 进度更新 | [数据库](../../../../rust/crates/raven-db/src/reader.rs)沿用进度归一化、每站 500 部作品的裁剪和搜索失效通知。插件报告的总页数大于已返回页数时保留总数。作品实际缩短时，恢复位置限制在现有页内。打开本身不写进度 |
| 系列 | 默认打开最近有阅读进度的可见章节，指定章节则只取该章页码。当旧章节不在当前目录时，默认打开首章。显式指定已移除的章节会报错。同站章节编号与已有作品或类型冲突时拒绝覆盖 |
| 隐私 | 写入在持有数据库连接锁时检查全局与逐站无痕、隐藏站点及书架。系列被隐藏后，其章节从历史、进度恢复和全文检索中消失。新进度不记录本机路径或图片地址，已有记录保留链接与封面 |

## 正文

[在线页请求](../../../../rust/crates/raven-ffi/src/reader/image.rs)在图片进入加载流程时调用插件的 `load_gallery_page`。插件根据原图偏好选择图片，重试时传入强制刷新。仅接受插件许可范围内的 HTTPS 页面及图片，逐跳检查重定向目的地。只使用允许的来源站点根地址作为 Referer。正文经过共享图片客户端、限流和 24 MiB 输入上限检查。读取前后再次检查可见性。正文在 Coil 层禁用内存和磁盘缓存，以便重新请求时执行 Rust 检查。

[真实 WASM 回放](../../../../rust/crates/raven-ffi/src/browse/tests.rs)用本地响应验证 mangacopy 的两章切换、重开与缺失章节，以及 ehentai 显示图、原图和非法地址。回放止于图片地址解析。桌面测试另行核对按需取字节和重试参数，禁止回退至封面加载器。

## 结果

| 范围 | 实测 |
|---|---|
| Rust | `cargo test --locked --manifest-path rust/Cargo.toml` 通过 123 项 |
| JVM | 69 项全部通过，桥接 9、片库 6、设置 4、浏览 9、阅读 9、播放 5、应用壳 4、Windows 12、Android 导入与启动 11。越界测试修复前得到索引 5，修复后保持 2。重新同步 DLL 后重跑通过 |
| 应用级 | 三台只读断网 x86_64 模拟器各通过 8 项。API 24 用时 40.119 秒，25 用时 39.832 秒，34 单独重启后用时 42.148 秒。均核对安装的 APK 摘要并关闭 |
| 平板 | API 37 ARM64 独立测试包通过 7 项，用时 23.938 秒。未申请网络权限。测试后移除本次安装的独立包。前后核对正式版、Debug 和原有应用测试包摘要一致，电源状态均为 Awake |
| 插件 | 四轮 Android 各 39 行均与桌面一致，结果与[浏览批次](../20261228-feed/plugins.csv)相同。篡改响应、类型、缺行、重复、失败、跳过六项反例均被拒绝 |
| 构建 | 复核 Windows DLL、三种 Android ABI、插件清单与 39 份 WASM。默认 ARM64 Debug 双包和 Detekt 通过，未发现 v2 入口、桥接、内核、插件或 v2 测试类。可选构建仍提示 Skiko 版本和 Gradle 弃用警告 |
| 静态检查 | 文档统计、工程红线、Rust 边界自测和严格检查、修改范围内的 rustfmt 检查及 `git diff --check` 通过 |

[31 条设备结果](device.csv)中的秒数是整套测试耗时。[共用契约](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/LibraryOpening.kt)在独立目录保存四页作品的第 3 页，验证无痕与隐藏阻写、关闭重开、实际页字节和全文搜到的页码，再把文件减到两页验证恢复。测试不访问用户片库。

本批未验证真实 CDN 下载、站点登录后的原图、弱网取消、完整图集的后续分页、平板完整界面和跨进程调度。未测翻页性能，设备套件耗时不能用作单页延迟。Android 文档树授权与下载恢复仍按[架构切换方案](../../plans/2026-12-28-raven-rust-cutover.md)独立推进。

| 本地产物 | SHA-256 |
|---|---|
| Windows DLL | `a963869f2b54dd28a825b3d1feb80bc4c538a86c5a3a6bef221726c79f3a073f` |
| 可选应用 APK | `d596039193fd11f279cfa01a83c421849fd259a0ab4a164d476d5856df4544c6` |
| 可选应用测试 APK | `6669cf175aff93a7d2dc308bfb925543fd40399ba46e4af00a91d9a117453182` |
| 独立测试 APK | `d7c8c5831ebfb150b7ee4e6fc174d5aae67cedc572c9c443a2b494c343170753` |
| 可选应用与平板 ARM64 内核 | `15459aefae9958b3bfa2480177bd80d71dce553513bbd65aef9b59c1dcca11a6` |
| 插件清单 | `55e0b55b323abe2fed360a18235d4b46718c0cf4ec57440f8b772c18297a0c6e` |
