# 5.5 Android 系统请求接入共享首页

2026-12-29。开发构建使用 `-Praven.v2=true`。只验证新架构。应用包未装入平板。

## 从启动请求到作品

- [MainLaunchRequests](../../../../app/src/main/kotlin/com/raven/app/MainLaunchRequests.kt) 沿用已有的加密请求存储。普通下载通知、片库请求、五个桌面快捷方式和文本分享交给主用户解锁后的 [RustHome](../../../../app/src/v2/kotlin/com/raven/app/RustHome.kt)。新架构不等待旧站点列表加载完成，分享文本不再先交给 Android 站点插件识别。锁定或伪装会话不得执行用户快捷指令。
- [共享界面](../../../../shared/ui-shell/src/commonMain/kotlin/com/raven/app/shared/ui/ShellLaunch.kt) 把下载和片库请求切换到目标标签。搜索快捷方式在浏览页聚焦站内搜索框。无痕开关由 [Rust 偏好仓储](../../../../rust/crates/raven-db/src/privacy_settings.rs) 在一次写事务内读取、翻转和发布变更。登录按钮没有当前站点时不显示，打开前再次检查 Rust 可见站点和主用户状态。
- [分享入口](../../../../rust/crates/raven-ffi/src/library/launch.rs) 只识别一条 HTTP 或 HTTPS 作品地址，HTTP 升级为 HTTPS。预览只返回允许使用的站点与域名，不加载插件。确认后重新检查隐藏状态，再由匹配域名的 WASM 插件解析作品。共享域名必须有且仅有一个插件认领该路径，否则拒绝。原始分享文本不会发送给插件。打开时复用作品类型、地址与隐私检查。
- [继续阅读与继续上次](../../../../rust/crates/raven-db/src/library.rs) 按时间读取最新可见进度，同时核对章节与作品的可见性。优先使用同一作品已完成的本地下载，按需转向本地收藏或在线作品。播放与阅读继续使用已有会话，切换时取消上一项操作。

## 验收记录

[构建摘要](build.json)记录 Android Debug、独立包和原生接口。Windows 动态库、三种 Android ABI 与 Kotlin 绑定已生成。一次打包及编译调用完成 `:app:assembleDebug`、`:shared:core-bridge:assembleAndroidDeviceTest` 和 `:shared:ui-shell:compileKotlinDesktop`。应用内有 39 份 WASM，三个 ABI 的 Rust 库与独立包逐字节相同。Skiko 版本与 Gradle 弃用警告仍存在。

[平板记录](tablet.json)来自 API 37 ARM64。只安装一次独立包，执行一次 [rustLaunchResolvesOnlyConfirmedVisibleLinks](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt)。确认预览不加载插件、同域多站候选、拒绝凭据和仿冒域名及多链接、空历史、隐藏后拒绝打开、真实 WASM 解析、无痕持久化、最新播放与最新阅读的分别选择、隐藏最新记录后回到可见作品。1 项通过。仅使用临时合成数据，未联网或启动模拟器。测试后独立包已移除，已有正式、Debug 与测试 APK 摘要不变，屏幕前后均为唤醒状态。

## 仍需推进

这次平板只覆盖 Rust 与 Kotlin 桥。未在主应用中点击系统分享、通知、快捷方式或登录按钮。搜索快捷方式目前聚焦当前站点，跨站搜索和特定站点下载筛选仍需补齐。活动音频、收件箱与其他专用路由仍有 Android 平台路径。应用锁与登录会话继续由宿主管理。完整架构切换尚未验收。
