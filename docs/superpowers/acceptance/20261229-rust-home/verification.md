# 5.4 Android 新架构入口

2026-12-29。按项目方最新要求，只推进 Rust 新架构。旧版本接管、双库合并、兼容回归与模拟器验收退出当前工作。版本号、发布签名配置和已安装应用均未改动。

## 实际入口

Android 构建使用 `-Praven.v2=true` 和 `:app:assembleDebug`。此前这个开关会打包多平台依赖，普通启动仍然只挂载原生导航。现在 [MainActivityContent.kt](../../../../app/src/main/kotlin/com/raven/app/MainActivityContent.kt) 在系统防截屏和应用锁内，根据主用户权限与启动请求挂载 [RustHome](../../../../app/src/v2/kotlin/com/raven/app/RustHome.kt)。无需 Intent 开关。主用户未解锁或进入伪装会话时不挂载 Rust 首页。安全封面模式使用共享保护层。

- [Android 运行时](../../../../app/src/v2/kotlin/com/raven/app/v2/AndroidRavenV2Runtime.kt) 按进程复用。核对插件清单与文件，排除冻结、退役及无效插件。没有可用插件时展示错误并允许手动重试。新首页不自动读取或导入旧版 DataStore。系统密钥和本地文档权限由 Android 提供。
- [共享界面](../../../../app/src/v2/kotlin/com/raven/app/v2/RavenV2AndroidHost.kt) 接入浏览、片库、下载和设置，保存当前标签。运行时就绪后才创建播放器。页面离开时释放播放器，文件任务与界面共用 [AndroidV2Core](../../../../app/src/v2/kotlin/com/raven/app/v2/AndroidAudioWorker.kt) 的独立 `raven-v2.db`。
- [应用启动](../../../../app/src/main/kotlin/com/raven/app/RavenApplication.kt) 在共享首页构建中跳过原站点预连接、默认选站、原下载协调器和原有后台刷新。仍由 Android 维护应用锁、系统授权、处理专用启动请求的站点注册表等系统能力。

## 本轮验收

[构建摘要](build.json)记录应用 Debug 与独立包 SHA-256。一次 Gradle 打包调用完成 `:app:assembleDebug` 和 `:shared:core-bridge:assembleAndroidDeviceTest`，耗时 27 秒。检查应用 DEX 包含新首页、运行时、共享 Compose 界面及宿主类。APK 含三套 Rust 动态库和 39 份 WASM 文件，无回放测试库。未执行旧版或模拟器回归。

[平板记录](tablet.json)来自 API 37 ARM64 平板。仅安装独立、无联网权限、以自身为目标的测试包。一次 instrumentation 调用执行 [libraryReopensWithPrivacyAndFavorites](../../../../shared/core-bridge/src/androidDeviceTest/kotlin/com/raven/app/shared/bridge/StandaloneBridgeTest.kt)，1 项通过。[用例](../../../../shared/core-bridge/src/contractTest/kotlin/com/raven/app/shared/bridge/LibraryRoundTrip.kt)覆盖新库创建、收藏写入、隐私筛选、搜索、变更通知和重开。测试使用独立临时目录。结束后已删除临时包，原正式包、Debug 包与已有测试包的摘要不变，平板前后均为唤醒状态。

## 边界与下一步

本轮没有安装或启动应用 Debug，真机验证仅覆盖共享数据层。新首页挂载、应用锁、播放、标签切换与系统请求的实际交互仍待后续集中验收。普通构建及 Release 未切换，Android 宿主仍初始化自身偏好、应用锁与部分站点服务。下一轮应让共享入口直接消费下载通知、分享和快捷方式，继续减少对平台导航和启动服务的依赖。不要启动旧版验证或模拟器。
