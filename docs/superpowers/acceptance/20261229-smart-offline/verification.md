# 智能书架中的未收藏下载

2026-12-29 · [架构切换第五批](../../plans/2026-12-28-raven-rust-cutover.md) · [设备逐项记录](device.json) · [音轨传输验证](../20261228-audio-live/verification.md)

## 用户可见的变化

可选壳读取已有智能规则时，未收藏但下载完成的作品也能出现在「已下载未看」「最近添加」或组合筛选的结果里。点开这类匹配项使用 Rust 选定的已完成下载 ID。书架计数显示「项作品」。可选壳创建的关键词规则仍只筛选收藏，下载不会生成收藏或增加收藏计数。

[原客户端](../../../../core/database/src/main/kotlin/com/raven/app/core/database/domain/SmartShelfEvaluator.kt)会从多个来源建立候选。可选壳原先只遍历收藏并附加下载状态，界面也只用收藏还原结果。[失败用例](../../../../rust/crates/raven-db/src/collections/tests.rs)写入同一作品的两条已完成下载及另一条暂停记录，旧代码在「已下载未看」中返回空集。

[新版 Rust 查询](../../../../rust/crates/raven-db/src/collections/smart.rs)仅在出现可见旧规则时构建候选，复用片库事务中的可见收藏和下载。按站点、作品和类型合并记录。重复下载优先最近更新的已完成项，时间相同时用 ID 确定选择。添加时间使用创建时间，缺失时采用更新时间。「最近添加」按添加时间降序，其他旧规则按最后活动时间降序。已关联系列的阅读进度在可见时按系列计入，读完一章不会标记整部完成。隐藏站点与隐藏书架同时约束结果、下载映射和点开后的读取。

[UniFFI 快照](../../../../rust/crates/raven-ffi/src/collections.rs)增加下载 ID 与结果键的映射。[共享界面](../../../../shared/feature-library/src/commonMain/kotlin/com/raven/app/shared/library/ui/LibraryShelvesTab.kt)按返回顺序展示。若当前快照的下载已缺失、身份不同或已暂停，不用另一条收藏替代。普通书架仍走收藏管理入口。变更后必须同步重建原生库与绑定。

## 验证

- Rust 工作区 136 项通过。覆盖旧规则与关键词规则隔离、去重、标签筛选、近期添加、章节阅读、站点及书架隐藏、恢复和打开时再次检查。
- 常规 v2 的共享模块、Windows 客户端和两个 Android 应用 JVM 测试类合计 74 项通过。[界面动作测试](../../../../shared/feature-library/src/desktopTest/kotlin/com/raven/app/shared/library/LibraryFeatureTest.kt)核对结果顺序、收藏与下载的点击目标，以及状态过期、站点、类型和作品 ID 错配。
- [独立桥接包](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/AudioQueueTest.kt)在 API 24 和 34 各通过写入与重开两个阶段。安装包 SHA-256 均为 `d02c03c2545b2bf724c62b94e59eed35e469c11e932bd2360e528720886cb633`。无收藏时旧「已下载未看」命中一部，隐藏后匹配和下载映射清零，打开被拒绝。恢复显示后通过该 ID 读取两首文件。两台设备另各通过 7 项独立测试，39 个插件结果逐项一致。
- [连续界面测试](../../../../tools/audio-qa/androidTest/AudioPlaybackFlowTest.kt)使用两个只读断网模拟器。暂停时删除预置收藏，重开前在测试库加入旧「最近添加」音频规则。中断恢复后确认收藏数为零，点击「智能书架」「1 项作品」和作品标题，验证 Media3 离线播放与切歌。详细偏移和摘要见逐机记录。

复现时先运行 `scripts/build-rust-core.ps1 -Debug -Android`。按[独立包流程](../../../v2/README.md#下载执行与恢复)运行两阶段音轨测试，并按[连续验证流程](../20261228-audio-live/verification.md#复现)运行当前界面脚本。设备均为 x86_64 模拟器，未在平板上安装应用或切换屏幕状态。验证只使用合成数据和临时库。

## 保留的边界

后续[跨来源智能书架](../20261229-smart-catalog/verification.md)已接入普通书架项、历史进度、未完成下载，验证历史章节归并、结果上限与排序同分处理。现行界面脚本从未收藏的音频进度开始。默认 Android 入口、正式 v20 数据库和版本元数据未变。
