# 默认片库由 Rust 直接读取智能书架

2026-12-29。继续使用默认 Android 入口、v20 数据库与已有的 Rust SQLite 连接。没有修改数据库版本、站点包、签名或发布版本。多平台入口复用音轨识别规则，数据仍分开保存。

## 数据流

[默认仓储](../../../../core/database/src/main/kotlin/com/raven/app/core/database/repository/ShelfCatalogFlow.kt)合并观察书架、书架成员、收藏、观看与阅读进度、下载、标签和恢复日志的变更。高频提交保留第一条通知和窗口末尾的更新，事务回滚不会发出更新。隐私策略改变时取消前一次读取，发给界面之前再核对当前策略，丢弃解锁期间的旧结果。无智能书架时首页跳过作品查询。

[数据库查询](../../../../rust/raven-parsers/crates/raven-core/src/database/catalog.rs)在同一事务内按站点过滤，复用隐藏书架与作品、章节的关联规则。即使已解锁，有待恢复的日志也会阻止读取。调用方已持有写事务时，可以读取自己的未提交更新。复用已有查询投影、[跨来源归并](../../../../rust/raven-parsers/crates/raven-core/src/library/catalog.rs)和[规则排序](../../../../rust/raven-parsers/crates/raven-library/src/lib.rs)。

| 操作 | 返回值 | 使用场景 |
| --- | --- | --- |
| 571 | 按活动时间稳定排序的完整候选，包含作品标签 | 需要完整列表的调用方、旧数据与超限回退 |
| 572 | 每项规则的总命中数和前 500 项中的最多三张非空封面 | [片库首页](../../../../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubState.kt)和单项计数。多项规则共用一次读取，无标签条件时跳过标签表 |
| 573 | 单项规则最多 500 部作品及其完整字段 | 智能书架详情 |

操作 571 以完整作品为单位分页，每帧最多 16 MiB。跨页时持有仓储读锁，每页按偏移重新生成有序结果。取消时不发布半份数据。单条记录超过帧上限会明确报错。详情超限、预览超限或筛选依赖不兼容的旧标签 JSON 时，改用分页结果和已有规则求值器。SQL 失败会抛出异常。测试 DAO 保留操作 83、96 和 20 以及 Kotlin 兼容路径。

## 回归

- [数据库集成测试](../../../../core/database/src/test/kotlin/com/raven/app/core/database/NativeSmartCatalogTest.kt)先复现仅返回专辑、遗漏小说收藏的问题。原媒体收藏子集没有小说，默认装配也未提供可选标签仓储。现从收藏中选取五类作品，排除标签、作者与角色，按站点和作品读取缓存。测试覆盖繁简字、命名空间、标签别名、包含与排除、损坏 JSON、未知媒体类型、隐藏章节、隐私重新上锁、备份恢复及回滚。
- [首页回归测试](../../../../feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryHubShelfOperationsTest.kt)先复现 503 项仅计为 500。现显示全部 503 项的数量、三张封面，详情仍限制 500 项。另用 257 条各含 65,536 字符封面的记录验证跨帧读取和详情回退。
- 仅有播放进度时，默认端曾把音频归为视频。[多平台数据库](../../../../rust/crates/raven-db/src/collections/smart/catalog.rs)曾把 `track:x` 识别为音轨，导致已结束的视频再次进入未完成书架。现在两个 Rust 入口、进度恢复和 Kotlin 兼容逻辑只接受 `track:` 后接非空 ASCII 数字。已有书架或收藏指定的类型优先。

## 设备对照

用 `-Praven.rustAbis=x86_64 :core:database:assembleDebugAndroidTest` 构建，核对包名和 instrumentation 目标均为 `com.raven.app.core.database.test`。两台离线、只读的 x86_64 模拟器分别回读已安装文件，摘要与[原始采样](device.json)中的 APK 一致。各通过 [SmartCatalogAndroidTest](../../../../core/database/src/androidTest/kotlin/com/raven/app/core/database/SmartCatalogAndroidTest.kt) 两项和 CutoverBootstrapAndroidTest 八项。两台模拟器均已关闭。

对照使用内存 SQLite，含 1,024 条书架成员、1,024 条播放进度、512 条下载、1,024 行标签缓存。分表对照按六个查询读取，含空的阅读与收藏表，随后执行操作 96。双方都加载标签，逐字段核对 1,024 部作品。每种方法预热五次，交替顺序测量二十对，计时含 JNI 与对象还原，结果比较在计时区间外。下表单位为毫秒，P50 取中间两项均值，P95 取第 19 个顺序统计量。

| API | 操作 571 直读 P50 / P95 | 分表读取再合并 P50 / P95 | 仅操作 96 合并 P50 / P95 | 仅 Kotlin 合并 P50 / P95 |
| --- | --- | --- | --- | --- |
| 24 | 4.016 / 7.644 | 20.395 / 22.368 | 4.909 / 6.042 | 2.060 / 2.658 |
| 34 | 9.555 / 30.771 | 93.702 / 163.884 | 13.864 / 16.531 | 20.875 / 24.779 |

最后两列从已构造的对象开始，独立测量[上批合并路径](../20261229-smart-catalog/verification.md)，不能直接与前两列相减。API 24 的单独合并仍以 Kotlin 较快。分表对照补齐了默认装配原先缺少的标签读取，数据只反映等价输入下的查询成本。操作 572 和 573 验证了摘要、标签筛选、音轨和详情的一致性，未测量界面帧率或这两项操作的耗时。

本批没有操作平板或屏幕。[上次独立包安装被系统取消](../20261228-documents/verification.md)后未重试。ARM64 真机性能、生产数据规模下的内存峰值和超限分页开销仍需验证。

## 构建和静态核对

- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --workspace --features sqlite,device-metrics` 通过 884 项。多平台工作区 `cargo test --manifest-path rust/Cargo.toml --locked -p raven-db -p raven-ffi` 通过 47 项。
- `:core:database:testDebugUnitTest` 通过 38 个类 276 项，`:feature:library:testDebugUnitTest` 通过 50 个类 245 项，无跳过。包含七项数据库集成测试和三项首页书架操作测试。
- 恢复默认 ARM64 构建，`:core:database:assembleDebugAndroidTest :app:assembleDebug :app:assembleDebugAndroidTest :detekt` 通过。应用和独立数据库包内的 `lib/arm64-v8a/libraven_parsers.so` SHA-256 均为 `7a3aacefed1a0d0aaf99b4dc439267422ebff0fdfc878ec6a33fafc915e2778d`。常规应用及其测试包中没有混入可选壳、桥接库或音频测试资源。未安装常规应用，未运行应用级测试。本批多平台验证限于主机 Rust 数据库和 FFI，没有重新构建可选壳安装包。
- Rust 格式抽查、仓库静态红线、文档基线和 Rust 边界自检、严格检查及 `git diff --check` 通过。严格检查登记 25 条平台桥，违规为零。版本保持 1.2.6 / 63。
