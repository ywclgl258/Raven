# 多平台浏览和分页验证

2026-12-28。范围为可选的 `-Praven.v2=true`。默认 Android 应用入口、v20 主库、基础插件固定摘要和正式版本保持原样。

## 业务执行位置

[共享浏览入口](../../../../shared/feature-browse/src/commonMain/kotlin/com/raven/app/shared/browse/data/BrowseGateway.kt)将已提交条件、已显示卡片的 ID 和标题、已知标签及续页信息送给 [Rust](../../../../rust/crates/raven-ffi/src/browse.rs)。Rust 校验站点可见性、页面和卡片身份。返回新卡片、分区索引、排序索引、可选标签和下一页。旧的首页和搜索接口保留，继续共用插件调用与访问检查。

- 首次无条件请求先取首页。首页成功且各分区全空时补一次普通列表。HTTP 401、503、解析失败和取消都不补请求。此处计数是宿主调用次数，单个插件仍可自行请求多个分区。
- 非空搜索词进入搜索，空词续页和仅使用筛选的请求进入列表。标签在本地按全部命中筛选，英文忽略 ASCII 大小写。含逗号的标签不进入旧版逗号分隔参数。热门顺序取决于站点支持。标题按已载入卡片的去空白、小写标题稳定排序，不承诺未加载页面的全局次序。
- WIT v1 首页没有游标字段。[两个图集插件共用的适配](../../../../rust/plugins/shared-kit/src/lib.rs)把游标放在首张卡片的扩展字段 `raven.home.next_cursor`，续页仍由原插件验证 URL。遇到相同游标停止续页。去重或筛选使当前页为空时仍保留有效的下一页。
- [状态持有者](../../../../shared/feature-browse/src/commonMain/kotlin/com/raven/app/shared/browse/state/BrowseStateHolder.kt)保留输入框草稿，追加和刷新使用已提交条件，失败重试沿用原页和游标。迟到响应不能覆盖新站点。已经开始的阻塞调用可能继续到结束，取消会阻止后续补请求和结果提交。

## 对照结果

| 验证范围 | 结果 |
|---|---|
| 多平台 Rust 工作区 | 112 项通过，其中[浏览验证](../../../../rust/crates/raven-ffi/src/browse/tests.rs) 9 项 |
| 桌面和 Android JVM | 桥接 6、浏览 9、片库 4、设置 4、Windows 12、Android 偏好导入和启动选择 11，共 46 项通过 |
| [设备方法](device.csv) | API 24、25、34 x86_64 各 6 项应用级兼容测试，API 37 ARM64 平板 3 项独立测试，共 21 项通过。耗时为套件总耗时 |
| [插件对照](plugins.csv) | Windows 和四个 Android 环境各 39 行。身份、顺序、类别、名称、版本和离线回复一致。对比上一批，只有 ehentai 与 exhentai 的 WASM 摘要变化。缺行、重复、错类别、错回复、失败和跳过均被拒绝 |
| 工程检查 | 默认 ARM64 Debug 双包和 Detekt 通过。默认双包不含多平台组件、内核或桥接入口。统计基线、静态红线、Rust 边界自测和严格扫描通过，边界违规 0 条 |

先重现两个问题，未提交的关键词改变了下一页请求，追加失败后重试回到第一页。[回归测试](../../../../shared/feature-browse/src/desktopTest/kotlin/com/raven/app/shared/browse/BrowseFeatureTest.kt)现已通过，还覆盖重复点击、切站后迟到结果、筛空续页和追加期间收藏状态。

Rust 在测试传输层回放受控 HTML 或 JSON，真实执行 hanime1、ehentai、mangacopy、4khd、asmr100、copynovel 六个代表组件。比对新旧入口的首页分区、完整卡片、搜索和续页标志，另用相同响应构造第二页验证重复项和标签。搜索参数同时核对 URL 和音频站的 POST 正文。ehentai 和 exhentai 另核对实际续页 URL 与请求次数。没有访问线上站点。

## 平板与隔离

[独立测试包](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt)的测试目标为其自身，无联网权限。设备报告为 `aarch64`。复用了[共享插件契约](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/BundledPluginContract.kt)和[私有测试库回读](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/LibraryRoundTrip.kt)。安装前确认包名空闲，执行前核对安装摘要，完成后移除本次新增的独立包。既有正式版、Debug 版及原有应用测试包的 APK 摘要前后一致，屏幕保持唤醒状态，未发送屏幕操作指令。

[50 次计时](audio-page.csv)为调试内核在已加载音频插件后的空标签表达式查询，预热 5 次，计时包含 Kotlin 构建请求、UniFFI、Rust、WASM 和返回模型断言。按最近秩计算 P50 为 6.94 ms、P95 为 9.44 ms，范围 3.36 至 10.12 ms。无网络、封面和渲染耗时，没有同机旧实现基线，不能据此判断提速。

三台只读模拟器执行时断开外网。首次 API 25 流式回读摘要不一致，完整拉取核对通过。独立包接入后重建应用双包并复测。API 34 首次重启异常退出，改用无缓存实例。API 24 拉取失败后改为读取完整字节。三台均在最终双包逐字节一致后执行，已关闭。可选构建仍有 Skiko 版本、Gradle 弃用和清单警告。

| 本地验证产物 | SHA-256 |
|---|---|
| Windows `raven_core.dll` | `124af9553212a611df35d5bcdbd6324255fc7999aad8cd6cd6c657416551cd54` |
| 可选 Android Debug 应用 | `d1d5c1a9e9685df0487043250fd5f1705d8d1c95b41837f5e6633a45e8dc23cb` |
| 可选 Android 应用测试包 | `2bda67cbc958149d176e8fca47b9c1885904f4966b7e34767a1995b9514641d5` |
| 平板独立测试包 | `70a5cc6b1d479ce10f363428feae21845bf6f2a15f373165c1e867f534c9bb53` |
| 两包内的 ARM64 `libraven_core.so` | `2038184b99341807945d96a63c3ef7d5a7c94303cbb703ef45007085bc6695fc` |

参见[复验方法](../../../v2/README.md#平板独立测试)及[下一阶段](../../plans/2026-12-28-raven-rust-cutover.md)。本批验证了冻结身份拒绝浏览与历史记录回读。片库收藏点击和已下载作品实际打开仍需接通。
