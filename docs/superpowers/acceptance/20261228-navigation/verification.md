# 冷启动、预连接与浏览选站

2026-12-28。默认 Android 和多平台构建分别编译同一份 [raven-navigation](../../../../rust/raven-parsers/crates/raven-navigation/src/lib.rs)。默认应用继续使用 `raven.db` v20。可选跨端测试使用隔离 v21 文件，未打开正式库。

## 已切换的路径

| 入口 | 决策及副作用 |
|---|---|
| [默认 Android 预连接](../../../../app/src/main/kotlin/com/raven/app/RavenApplication.kt) | 注册表初始化前以 `SiteId.ALL_LIVE` 为候选。操作 `876` 选取可见首选站或上次站点，无痕和没有有效偏好时不预连接。原有连接预热器保留网络许可判断 |
| [默认 Android 冷启动](../../../../app/src/main/kotlin/com/raven/app/StartupDefaultSite.kt) | 注册就绪后以 `SiteRegistry.allPlugins()` 的活跃快照为候选。Rust 决定目标及是否切换，Kotlin 调用现有偏好存储。目标与上次相同只记录打开，目标不同提交选择与打开，没有可见站点不写入 |
| [多平台站点目录](../../../../rust/crates/raven-ffi/src/navigation.rs) | 按 `SiteManifest` 顺序与实际目录交集展示。尚未加载的站点使用共享界面名称。已加载的插件只能补全相同身份和类别，不能扩展显式目录。空目录不回退到已加载集合。首页和搜索再次核对加载状态、类别及隐藏策略 |
| [运行中切换](../../../../shared/feature-browse/src/commonMain/kotlin/com/raven/app/shared/browse/state/BrowseStateHolder.kt) | 活动站点仍可见时，更新标签和无痕标记，首选项不抢走用户当前页面。当前站点被隐藏时取消旧加载、清除卡片和查询，再使用 Rust 选出的站点。全隐藏时清空界面。用户主动切换且页面加载成功才尝试记忆，隐藏与无痕站点不会写入 |

默认 Android 的置顶、分组和频次排序未改变。跨端去掉五站优先和按 ID 排序的独立实现，采用活跃清单顺序。切站时保留目录顺序，单独返回选中身份。

[设置读取](../../../../rust/crates/raven-db/src/settings.rs)依次检查 `browse.default_site_id`、`default_site_id`、`startup_default_site_id`。已写入的空值表示清空，优先于旧值。上次站点读取 `browse.active_site_id` 和导入的 `active_site_id`。导入器不再把上次站点写成固定首选。已迁移的显式值继续有效，不重置迁移标志。

## 执行结果

| 验证 | 结果 |
|---|---|
| 默认 [Rust 工作区](../../../../rust/raven-parsers/Cargo.toml) | `--workspace --features sqlite,device-metrics` 880 项通过，含操作 876 的完整帧、截断和尾随字节检查 |
| [多平台 Rust 工作区](../../../../rust/Cargo.toml) | 103 项通过，含错类别、重复和未知身份、隐私、旧偏好与无效类型。共享规则的两项测试在两个工作区均执行 |
| 默认 Android 应用 JVM | 45 个套件，252 项通过，0 失败，2 项 `DiagnosticsSnapshotBenchmarkTest` 未启用 `RAVEN_BENCHMARK` 而跳过。包括 8 项冷启动验证 |
| 可选构建 | Windows 端内核 6、片库 4、设置 4、浏览 5、应用 12，共 31 项通过。Android 偏好导入 3、冷启动 8 项通过。冷启动用例和默认构建重复 |
| [Android 设备报告](device.csv) | API 24、25、34 各 6 项，合计 18 项通过，无失败或跳过。表中时间为整套测试耗时 |
| 工程检查 | 恢复默认 ARM64 Debug 双包、Detekt、统计基线、静态红线、Rust 边界自测和严格检查通过。边界违规 0 条，已登记平台桥 25 条 |

[Android 用例](../../../../app/src/v2AndroidTest/kotlin/com/raven/app/v2/V2UpgradeCompatibilityAndroidTest.kt)在同一进程分别调用默认 JNI 和跨端 UniFFI。每台模拟器以 39 个活跃身份和两个冻结身份为首选，逐一覆盖无隐藏、隐藏首选、同时隐藏首选和上次站点，共 123 次组合检查。独立核对期望目标、预连接、切换指令、完整可见顺序，并验证全隐藏和零组件加载。首选与上次相同的组合存在重复输入。

[共享契约](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/BundledPluginContract.kt)核对冷、热目录，六类站点的选择记忆，无痕切换，已隐藏及两个冻结身份访问首页、搜索、记忆时的拒绝结果。Windows 应用测试另行验证拦截发生在延迟加载前，重开可回读最后普通选择。浏览状态测试在切站后放行迟到搜索结果，旧内容未重新进入界面。

四端 39 个组件的离线执行对照与[上一批 CSV](../20261228-v2/plugins.csv)逐字节相同。缺行、重复、错误类别、错误回复、失败及跳过样本均被比较脚本拒绝。生成物指纹如下。

| 本地验证产物 | SHA-256 |
|---|---|
| Windows `raven_core.dll` | `79a9770c18849909ac64b00997465d8d8a605c1e5079a30902cd3e39d28767ce` |
| 可选 Android Debug 应用 | `f24eac303786fff09c76d32ac7607e6b80a501830eb563994eb798cc2f781e01` |
| 可选 Android 设备测试包 | `203ef1e16651fd1bfe426594c89604a8247f4ba14c882f9263ab295e6da46ca4` |
| 插件对照 CSV | `00e53c92dba81dafc2f09d71a6e1333909b03d152a34792c698d6a22742d225c` |

## 边界和后续

三台只读 x86_64 模拟器均断开外部网络并核对安装文件。API 24 首次读测试包摘要异常，重新完整回读双包逐字节通过后才执行。API 25 初次启动无法创建缓存文件，改成无缓存的只读实例后通过。全部模拟器已退出。未操作平板。默认包仅保留现有 Raven 解析库和超分库，双包均无 v2 插件、内核和桥接入口。Gradle 仍提示 Skiko 版本、弃用项及应用清单警告。

本批验证的是启动选择、访问门槛和界面状态。六类内容的真实首页、搜索、分页、冻结作品打开及 ARM 真机性能仍需单独验证。下一步见[切换方案](../../plans/2026-12-28-raven-rust-cutover.md)。
