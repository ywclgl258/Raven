# 片库集合与隐私恢复验证

2026-12-28，范围为可选的 `-Praven.v2=true` 和独立 v21 数据库。默认 Android 客户端仍使用 v20 主库。未读取平板的个人片库，也未更换默认应用壳。

## 读写边界

[共享片库](../../../../shared/feature-library/src/commonMain/kotlin/com/raven/app/shared/library/data/BridgeLibraryGateway.kt)不再保留普通书架、智能书架或订阅的内存副本。[Rust 查询](../../../../rust/crates/raven-db/src/collections.rs)在同一事务中读取可见收藏、下载、书架关系、规则匹配和订阅。[UniFFI](../../../../rust/crates/raven-ffi/src/collections.rs)从同一批记录计算统计。[界面状态](../../../../shared/feature-library/src/commonMain/kotlin/com/raven/app/shared/library/state/LibraryStateHolder.kt)收到数据库变更后重新读取，并在存在关键词时刷新搜索。查询失败会清除先前的片库内容，避免隐私变更后继续显示旧记录。

| 操作 | 验证的行为 |
|---|---|
| 书架 | 系统书架受保护。可以从[书架页](../../../../shared/feature-library/src/commonMain/kotlin/com/raven/app/shared/library/ui/LibraryShelvesTab.kt)选择收藏加入、移出或打开。重复加入不重复计数。旧表主键不含类型，同站同编号的另一类型加入同一书架时拒绝覆盖 |
| 删除 | 删除书架保留收藏。取消收藏在同一事务中删除同站、同类型、同编号的关联条目。全文索引同步刷新 |
| 隐藏 | 设置中的隐藏书架及旧字段 `is_hidden` 均生效。管理入口只返回书架资料，不提供其中的作品。按站点和作品编号屏蔽其他书架中的同一作品、收藏、下载、搜索、打开和统计。恢复显示后重新读取。清理任务会跳过隐藏作品 |
| [智能规则](../../../../rust/crates/raven-db/src/collections/smart.rs) | 站点、类型和标题关键词由 Rust 对可见收藏匹配。新规则在 `filter_json` 中记录 `v2Favorites` 和 `titleKeyword`。修改时保留未知 JSON 字段、置顶与创建时间。防止用新建收藏规则覆盖旧规则。多站筛选涉及隐藏站点时，规则列表和全文搜索都隐藏该规则 |
| [订阅](../../../../rust/crates/raven-db/src/collections/subscriptions.rs) | 汇总标签、系列、保存搜索和收件箱，按来源类型、来源 ID 与站点区分。检查来源站点和条目站点，跨站搜索涉及隐藏站点时整体隐藏。单项和全部已读仅更新可见记录，不改隐藏来源的未读数 |

[架构增量](../../../../rust/crates/raven-db/src/schema.rs)在独立 v21 库新增 `raven_v2_subscription_totals`，按站点和 ID 保存只提供总数的订阅摘要。新建、从 v20 测试副本升级及重开既有 v21 库均走同一建表入口。相同或较早时间戳不覆盖已读状态。摘要不伪造逐条收件记录。既有 v20 表结构、正式版本和站点摘要不变。

## 执行证据

重开测试最初期望读到 `ehentai / COMIC / 42` 的书架关系，实际得到空值。切换 Rust 后，[同一片库测试](../../../../shared/feature-library/src/desktopTest/kotlin/com/raven/app/shared/library/LibraryFeatureTest.kt)通过，并检查隐藏与恢复、搜索命中从两项变一项再恢复、移除收藏后关联和搜索结果清空。

| 范围 | 结果 |
|---|---|
| 多平台 Rust | 120 项通过。含数据库 21 项，[新增用例](../../../../rust/crates/raven-db/src/collections/tests.rs)直接写入旧版表字段，检查同号不同类型、隐私、规则扩展、标签、系列、保存搜索与收件箱隔离 |
| JVM | 63 项通过，未失败或跳过。桥接 8、片库 6、设置 4、浏览 9、阅读 6、播放 5、应用壳 2、Windows 12、Android 指定导入及启动测试 11 |
| Android 应用级 | 三台断网、只读 x86_64 模拟器各通过 7 项。API 24 用时 43.741 秒、25 用时 43.946 秒、34 用时 47.413 秒。先核对安装的应用与测试 APK 摘要，完成后关闭 |
| 平板 | API 37 ARM64 独立包 6 项通过，整组 23.76 秒。无联网权限，目标包为自身。安装前检查包名未占用，执行前核对安装摘要，结束后只移除本次测试包。既有正式版、Debug 版及原有应用测试包摘要前后一致，屏幕前后均唤醒，未操作屏幕 |
| 构建隔离 | 默认 Debug 应用和测试包、Detekt 通过。默认主包为 ARM64，双包未发现 v2 内核、插件、桥接、运行入口或 v2 测试类。可选构建仍报告 Skiko 版本及 Gradle 弃用警告 |
| 仓库自查 | 格式、文档基线、静态红线、Rust 边界自测、严格检查和空白检查通过。严格检查登记平台桥 25 项，违规 0 项 |

[27 项设备结果](device.csv)按用例列出，时间为整组耗时。[四次重开契约](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/LibraryCollectionsContract.kt)在 Windows 和四个 Android 环境均执行。各端的 39 个插件结果相同，核对输出与[原始清单结果](../20261228-feed/plugins.csv)逐字节一致。错误回复、错类、缺行、重复、报告失败和跳过共六种负例均被拒绝。

## 平板读取计时

[独立测试](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt)建立 4 个自定义书架，各有 32 条收藏，隐藏其中 1 个。另有系统书架、4 条智能规则和 4 条订阅摘要。重开后预热 5 次，再测 50 次，每次断言可见收藏 96 条、可见书架 4 个、未读 6 条、各规则完整匹配集和隐藏成员均符合预期。

[原始纳秒样本](snapshot.csv)按最近秩求得 P50 为 2.523 ms，P95 为 2.719 ms，范围 2.387 至 2.961 ms。计时包含 SQLite 读取、Rust 计算、UniFFI 和 Kotlin 模型转换。断言在计时后执行。没有计入数据库首次打开、界面渲染或网络，也没有同机旧实现基线。

## 未覆盖

本批没有执行平板完整界面、在线追更或后台续传。智能匹配基于可见收藏，未覆盖旧版所有未收藏的书架、历史和下载条目。导入摘要的备份往返、旧版未知规则兼容性与正式入口切换仍需独立验证。后续按[架构切换方案](../../plans/2026-12-28-raven-rust-cutover.md)接通阅读进度、原图及文件授权。

| 本地产物 | SHA-256 |
|---|---|
| Windows DLL | `525709fb4332bab7e46e062c8bff0dd48ae0a6000eae7818b46bcbbda430e210` |
| 可选应用 APK | `74e7a59fe899e4e6acf08b3e0bc1a4c9f4e438d521e9f547106fb8cf6949d622` |
| 可选应用测试 APK | `34cade8ba0909dd0f821e964455f86b7c5625c97c753d5f74485efffdef3edf6` |
| 独立测试 APK | `a83df6743490e1bccfb63ef35922651ea7e60f861d3b645b0091e8ef4dd9fe7b` |
| 可选应用与平板 ARM64 内核 | `b596f2e5a141d044e77eedbc20189d4e7fdf9f67b43621b76aaf380025bcbaf9` |
| 插件清单 | `55e0b55b323abe2fed360a18235d4b46718c0cf4ec57440f8b772c18297a0c6e` |
