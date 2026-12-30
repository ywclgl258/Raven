# 5.9 · Android 正式版界面恢复

2026-12-30。此记录取代 5.4 至 5.8 中涉及替代首页的当前入口说明。上一次打开的替代首页不计入本轮证据。

## 唯一入口

Debug 与 Release 通过 [MainActivityContent](../../../../app/src/main/kotlin/com/raven/app/MainActivityContent.kt) 使用 MainContent、RavenHostTheme 和既有 Android 导航。应用锁、站点初始化、媒体、下载和更新提示沿用正式版流程。删除替代界面宿主、导航、设计系统、五个功能模块及专用界面测试，移除桌面应用、构建入口和相关生成目录。没有界面切换开关。

[工程配置](../../../../settings.gradle.kts) 保留原 21 个工程模块和原生桥。Android 使用统一 Rust 库中的 JNI、SQLite 及业务处理器。SiteBootstrap 继续装配平台站点。主应用继续访问原数据库，独立引擎的数据库没有合并进来。

## 构建与安装

- ARM64 的 `:app:assembleDebug` 和 `:app:compileReleaseKotlin` 成功。只生成开发包，没有生成或发布正式安装包。
- [包内检查](build.json)核对 39 个 WASM 文件的大小、摘要和目录。仅有一个 Raven 原生库，包含 JNI 和 UniFFI 代表性符号。所有 DEX 合并检查可见原首页、应用内容与自适应导航类，未见已删除的宿主、替代首页或共享界面包。
- [平板记录](tablet.json)对应本轮唯一一次覆盖和启动。API 37 ARM64，Debug 签名一致，版本号 63。覆盖前后首次安装时间和 UID 保持一致，已安装 APK 摘要与构建结果完全相同。正式版、Debug 测试包摘要不变。未卸载、清数据、切换电源或操作其他页面。
- 系统返回启动成功。观察到前台进程和「首页、发现、搜索、鸦巢、我的」，进程已映射统一库。系统报告的启动时间为 0，不用于性能判断。

## 验收边界

本次核实入口、导航及加载状态，没有做逐像素对比或逐站联网测试。39 个组件校验通过不代表每个业务请求已改走新的 UniFFI 服务。上一轮[独立包](../20261229-single-core/verification.md)的 Hitomi 权限顺序修正未复测。登录、在线播放和长时间后台任务未在此次首页验收中操作。
