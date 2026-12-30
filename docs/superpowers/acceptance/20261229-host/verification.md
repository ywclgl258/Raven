# 5.7 · Rust 共享宿主与 Android 默认入口

2026-12-29 完成 Android 两个变体和 Windows 的源码接入。平板只安装独立包，执行一次离线检查。未构建、签名或发布正式 APK。

## 站点和界面

[逐站清单](sites.md)与 [SiteManifest](../../../../core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt) 一一对应。39 个活跃站点均有 WASM，分为视频 13、漫画 6、连载漫画 6、图集 11、音频 1、小说 2。独立目录只统计实现该接口的站点。

- [目录](../../../../rust/crates/raven-ffi/src/directory.rs)覆盖 10 站 27 类。14 类可生成准确的站点筛选参数，其他 13 类只列出条目。未识别的分类不自动打开默认页。
- [浏览](../../../../rust/crates/raven-ffi/src/browse.rs)处理频道、分类和具名作用域。标签、作者及角色检索分别覆盖 10、9、4 站。这三组有重叠。当前能力表由 Rust 维护，WIT 未提供细分能力列表。插件调整时需同步核对。
- [系统入口](../../../../app/src/v2/kotlin/com/raven/app/RustHome.kt)处理带站点筛选的片库、书架、带暂停位置的视频查找、在线父作品章节和纯本地阅读。仅在有父作品链接且章节可唯一匹配的情况下接入在线连载回跳。缺失父链接、离线父作品与部分携带队列令牌的请求仍依赖平台入口。

## 账号和后台

- [登录判定](../../../../rust/crates/raven-ffi/src/navigation.rs)根据可见性和已验证插件的声明选择登录模式。Android 通过受保护的账户页或网页登录，Windows 通过 WebView2 登录并由 DPAPI 保管浏览器会话。Windows 此处未实现专用 JWT 表单。
- [宿主网络层](../../../../rust/crates/raven-plugin-host/src/transport.rs)使用宿主指定的站点身份。[会话策略](../../../../rust/crates/raven-ffi/src/sessions.rs)只对指定 HTTPS GET 页面和 API 路径读取会话。Android 的 asmr100、iwara、mangacopy 在指定 API 路径可使用平台令牌。copynovel 的公共镜像不在账号服务信任范围内，继续匿名读取。携带身份的请求禁用自动跳转，并在发送与接收时复核会话。未使用真实账户验证在线登录。
- [设备隐私](../../../../rust/crates/raven-db/src/privacy_settings.rs)将平台限制与 Rust 存储的选择合并。平台只会收紧隐私，不覆盖共享库里的持久偏好。首个快照在首页与 Worker 取得引擎前生效。
- [订阅任务](../../../../app/src/v2/kotlin/com/raven/app/v2/AndroidSubscriptionWorker.kt)默认关闭。Rust 复查来源、隐藏、无痕、开关和写入资格，Android 负责系统调度和静默通知。共享入口不再启动平台原有的周期维护与下载唤醒。保留文件、其他任务和现有记录。
- [主源集](../../../../app/build.gradle.kts)使用独立的 `raven-v2.db` 与 `offline-v2`。共享首页不自动显示平台库中的片库、历史及下载。本轮不迁移或清空平台数据。

## 证据

[构建摘要](build.json)记录 Debug、独立包与 ARM64 优化库的摘要。Gradle 使用仓库 Wrapper，经 `gradle-run` 管理。账户回调的 Koin 调用已改为使用已确认的应用实例，修复后五项构建任务均通过。仍有 Skiko 依赖版本及 Gradle 弃用警告。

| 任务 | 本轮结果 |
|---|---|
| `:app:assembleDebug` | 主包有三种 ABI 的两个 Rust 库和 39 个 WASM，未发现音频测试专用库或测试入口 |
| `:shared:core-bridge:assembleAndroidDeviceTest` | 独立包三种 ABI 的共享库及 39 个 WASM 与应用包逐字节相同，清单长度和 SHA-256 一致 |
| `:apps:windowsApp:compileKotlin` | 编译通过，未启动真实窗口 |
| `:app:compileReleaseKotlin` | 正式变体 Kotlin 编译通过 |
| `:shared:core-bridge:buildRavenAndroidReleaseCore` | 生成独立 AArch64 ELF，23,786,864 字节，导出所需接口，内容不同于 Debug 库 |

[平板记录](tablet.json)来自 API 37 ARM64 设备。独立包以自身为目标，没有联网权限。仅执行一次 [rustHostChecksVerifiedLoginModes](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt)，结果为 1 项通过，用时 2.56 秒。校验了三种实际插件的加载、错误组件拒绝、登录模式、目录可见性、设备与库隐私叠加、视频类型过滤、订阅资格及本地 CBZ 打开。没有执行 39 站在线测试。测试后移除独立包，原三个包的 APK 摘要保持一致，屏幕前后均为唤醒。未启动模拟器。

## 正式交付边界

[体积预算](../../../../scripts/audit-apk-size.ps1)规定去字体后 APK 最多 15,500,000 字节。将 ARM64 优化库单独以 zlib 9 级压缩得到 8,970,165 字节，加上开发包中 ARM64 解析器的 4,970,710 字节与 39 个插件的 2,398,019 字节，粗估为 16,338,894 字节。估计值混用了开发包文件与优化库，不能作为正式包实测。即使还未计入 DEX 和其余资源，也已提示明显的超限风险。保留现有限额，未执行正式组包、R8、验签或分发。

本次独立包不覆盖主应用点击、真实账号、系统定时唤醒、在线媒体和 Windows 窗口操作。后续应按这些边界收集证据，不把源码接通或插件随包等同于在线验收。
