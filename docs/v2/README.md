# Android 原生桥接与构建

## 当前入口

[Android 应用](../../app/src/main/kotlin/com/raven/app/MainActivityContent.kt) 的 Debug 和 Release 共用正式版 Kotlin / Compose 界面。应用锁、主题、首页、路由和媒体控制继续使用 Android 原有实现。替代界面及其独立导航、桌面应用、配套界面测试均已移除。

[工程配置](../../settings.gradle.kts) 保留 21 个工程模块和 [原生桥](../../shared/core-bridge/build.gradle.kts)。桥接模块负责生成 UniFFI 绑定、构建原生库并暂存 WASM 插件。宿主以同一个 `libraven_core.so` 提供 JNI 与 UniFFI。两个变体的原生输出互相隔离。

## 数据与站点

- 主应用使用 `raven.db` 及原有偏好存储。Rust 提供 SQLite 与既有业务处理，Android 负责系统接口和页面状态。
- Android 启动时通过 `SiteBootstrap` 装配平台站点。39 个 WASM 组件同时提供给 Rust 桥。组件在包内不等于每个页面已改用该组件。
- 独立引擎使用自己的 `raven-v2.db`。本轮未迁移或合并任何用户数据。后续直接从正式版页面的现有数据通道接入 Rust 服务。
- 站点身份、凭据隔离和冻结站点规则见[站点手册](../SITE_PLUGIN_GUIDE.md)。

## 构建

环境见[接手指南](../ONBOARDING.md)。在项目根目录运行以下命令可生成 Android Debug 安装包。

```powershell
.\gradlew.bat :app:assembleDebug --no-daemon
```

仅需 ARM64 时追加 `"-Praven.rustAbis=arm64-v8a"`。独立桥接测试包可由 `:shared:core-bridge:assembleAndroidDeviceTest` 构建。正式发布遵循[签名规范](../SIGNING.md)。

## 证据

[统一动态库](../superpowers/acceptance/20261229-single-core/verification.md)记录 JNI 和 UniFFI 合并结果。[正式版界面恢复](../superpowers/acceptance/20261230-android-home/verification.md)记录当前入口和本轮真机验收范围。先前针对共享界面的记录仅供查阅。
