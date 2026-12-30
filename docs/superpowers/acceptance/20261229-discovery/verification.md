# 5.6 跨站搜索、订阅收件箱和活动音频

2026-12-29，使用 `-Praven.v2=true`，只推进新架构。

## 当前实现

- [跨站搜索](../../../../rust/crates/raven-ffi/src/discovery.rs)在用户提交后按可见站点建会话，每批最多两个站点。各站独立分页、保留游标和已展示作品 ID。加载或请求失败的站点进入单独的重试队列。Android 与桌面的[共享界面](../../../../shared/ui-shell/src/commonMain/kotlin/com/raven/app/shared/ui/DiscoveryPane.kt)按站点追加展示，支持停止、继续、重试和加载更多。切换标签、关闭或隐私变化会丢弃会话。
- 在有结果的站点上可订阅关键词。Rust 只接受可校验的 HTTPS 作品页，保存首批为已读基线。收件箱按单个订阅手动检查第一页，新作品按站点和作品 ID 去重。打开前重新校验作品与可见性，成功解析后按无痕状态决定是否标记已读。取消订阅会移除该订阅的收件记录。[持久化逻辑](../../../../rust/crates/raven-db/src/collections/subscriptions/inbox.rs)复用新版库的现有表。
- Android 的收件箱通知与无附加筛选的跨站请求可进入共享界面。搜索快捷方式仍聚焦单站输入框。活动音频通知通过[宿主控制栏](../../../../app/src/v2/kotlin/com/raven/app/ActiveAudioControls.kt)连接已有 Media3 队列，支持播放、暂停、停止和收起。显示与操作均受用户身份、私密库及 Rust 作品可见性约束。

## 编译与单次平板验证

[构建摘要](build.json)记录新版 Debug 包及独立包。39 份站点 WASM 和三个 ABI 的 Rust 核心在两个包中逐字节一致。Windows 动态库、原生接口及 Kotlin 绑定已生成。Android 应用与独立包完成打包，共享桌面代码完成编译。清理音频空值判断后仅重新打包应用。仍有 Skiko 版本和 Gradle 弃用警告。

[平板记录](tablet.json)来自 API 37 ARM64 真机。独立包无联网权限，安装一次，执行一次 [rustDiscoveryHonorsVisibilityAndScopedRetries](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt)，1 项通过。验证可见音频、隐藏与非音频拒绝、空查询、隐藏和冻结站点过滤、两站一批及缺失插件后的失败重排。用临时数据库预置一条订阅和未读记录，验证重开、无痕不写、隐藏后拒绝、正常打开标记已读以及退订清理。独立包已移除，原有三个包的 APK 摘要保持一致，屏幕前后均为唤醒。没有使用模拟器。

## 未覆盖

没有启动用户平板上的主应用，没有实际发送联网搜索、订阅刷新和系统通知，也没有经过真实音频播放、Compose 点击或桌面窗口。跨站结果成功合并与在线翻页尚无真机证据。订阅目前由用户手动刷新，未接后台定时更新。带站点和高级条件的入口、宿主初始化及认证会话仍需向 Rust 收拢。
