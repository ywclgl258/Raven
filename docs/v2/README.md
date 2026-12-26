# Raven v2 多平台重构交接总览（README）

## 合并后的构建入口

默认构建保留现有 21 个 Android 模块、启动流程和 Rust 数据库。要编译多平台模块，先运行 `./scripts/build-rust-core.ps1` 生成 UniFFI 绑定，再运行 `./gradlew.bat "-Praven.v2=true" :apps:windowsApp:compileKotlin :app:compileDebugKotlin`。验证脚本和 Windows 打包脚本已自动启用该选项。

Android 的 v2 桥接代码仅参与上述可选 Debug 构建，位于 `app/src/v2` 和 `core/media/src/v2`。旧分支依赖 Room 的启动切换逻辑与当前数据库实现不兼容，因此主应用保留现有入口，v2 运行时使用独立的 `raven-v2.db`。下文及同目录文档记录原分支各阶段的实现与测试，不能作为当前主应用已切换到 v2 的依据。

> 历史基线为 `refactor/kmp-rust-v2` 的 `74654441`，现已合入 `main`。
> **适用对象**：后续接手 Phase 1–5 的开发者及所有 AI Agent（Codex / Claude Code / Pi / AGY 等）\
> **原则**：先读文档确认边界与当前状态，只动认领工作包（WP）的独占目录，交付前必须跑通校验门禁并更新进度板。

---

## 1. 已锁定的 5 项架构决策（不可随意推翻）

| # | 决策维度 | 锁定方案 | 约束与影响 |
|---|---|---|---|
| 1 | PC 目标平台 | **仅 Windows x64**（`x86_64-pc-windows-msvc`） | 不提前铺设 macOS / Linux 抽象或打包矩阵 |
| 2 | 40 站插件路线 | **路线 B：Rust + WASM Component 沙箱**（`wasm32-wasip2` + Wasmtime） | 采取「瘦插件 + 胖 Host Kit」，单站目标 `< 150 KB` |
| 3 | 数据库归属 | **SQLite 完全下沉 Rust `raven-db`**（`rusqlite` bundled + FTS4/FTS5） | 原位打开旧 `raven.db`（Schema v20，35 表），增量演进 |
| 4 | 仓库演进方式 | 当前 `d:\Raven` 仓库内 **独立分支 `refactor/kmp-rust-v2`** | 迁移期间保留 v1 模块作黄金对照源与测试夹具 |
| 5 | Android 升级策略 | `com.raven.app` 同证书 **直接覆盖升级版** | 100% 承接 `raven.db` v20、DataStore 偏好、登录态、PIN 与双存储根离线库 |

---

## 2. 30 秒阅读顺序（新工具接手必读）

1. **[README.md](README.md)**（本文件）：了解锁定决策、本地环境与校验命令。
2. **[STATUS.md](STATUS.md)**：查看已完成阶段、实测产物体积、当前可认领的 WP 与工作区注意事项。
3. **[ARCHITECTURE_BOUNDARIES.md](ARCHITECTURE_BOUNDARIES.md)**：明确 Rust / KMP / Android / Windows 四层职责、10 个 Rust Crate DAG、6 个平台 Port 与 10 条硬禁令。
4. **[ROADMAP_AND_HANDOFF.md](ROADMAP_AND_HANDOFF.md)**：按 Phase 1–5 依赖 DAG 认领单个 `WP-*`，严格遵守独占写入路径与并行组协议。
5. **[WIT_AND_FFI_SPEC.md](WIT_AND_FFI_SPEC.md)**：查阅 WIT v1.0 蓝图、40 站全量迁移清单与 UniFFI `0.33` 契约规范。
6. **[V1_ARCHIVAL_PLAN.md](V1_ARCHIVAL_PLAN.md)**：查看 21 个 v1 模块去留矩阵、默认壳切换与分批归档清单。

> 仓库级最高红线见根目录 [AGENTS.md](../../AGENTS.md)，HarmonyOS v5.0 视觉规范见 [DESIGN_GUIDE.md](../../DESIGN_GUIDE.md)。

---

## 3. 已验证本地工具链与版本基线

| 组件 | 实测版本 / 路径 | 说明 |
|---|---|---|
| JDK | Microsoft JDK `17.0.19` | JVM 字节码目标固定 17（`C:\Program Files\Microsoft\jdk-17.0.19.10-hotspot`） |
| Android SDK / NDK | `D:\androidsdk` / NDK `27.3.13750724`（另装 `28.2.13676358`） | `compileSdk = 37`（主工程 API 37.1）、`targetSdk = 36`、`minSdk = 24` |
| Gradle / AGP / Kotlin | Gradle `9.6.0` / AGP `9.5.3` / Kotlin `2.4.21` | KMP 模块使用 `com.android.kotlin.multiplatform.library` |
| Compose Multiplatform | `1.13.0` | 与 Kotlin `2.4.21` + AGP `9.5.3` 已实测通过 |
| Rust 工具链 | `rustc 1.100.1` / `cargo 1.100.1` / `cargo-ndk 4.1.2` | 已装 targets：`aarch64-linux-android`、`armv7-linux-androideabi`、`x86_64-linux-android`、`x86_64-pc-windows-msvc`、`wasm32-wasip2` |
| 核心 Rust Crate | `uniffi 0.33` / `wasmtime 51` / `wasmtime-wasi 51` / `rusqlite 0.44` / `tokio 1` | `uniffi-bindgen` 位于 `rust/tools/uniffi-bindgen` |
| JNA | `net.java.dev.jna:jna:5.19.1` | Android 必须使用 `@aar`，Desktop 使用标准 JAR |

> **国内网络提示**：若 `rustup` 下载新组件缓慢，可仅对单条命令设置 `$env:RUSTUP_DIST_SERVER = "https://rsproxy.cn"`，不要修改用户全局配置。

---

## 4. 一键校验与常用命令

```powershell
# 日常快速门禁（构建 Windows DLL + WASM + UniFFI -> cargo test -> KMP/CMP 编译与 Bridge 端到端测试）
.\scripts\verify-v2.ps1

# 跳过 Rust 重编译（仅改 Kotlin/Compose 时加速）
.\scripts\verify-v2.ps1 -SkipRustBuild

# 全量门禁（含 Android 3 ABI .so 交叉编译 + 旧版 :app:compileDebugKotlin 回归检查）
.\scripts\verify-v2.ps1 -Full

# 启动 Windows Phase 0 诊断窗口
.\gradlew.bat :apps:windowsApp:run
```

---

## 5. 八条最高红线（摘录）

1. **禁止触碰发版与签名边界**：严禁修改 `release.properties`、严禁生成新 keystore、严禁 `git push` / 打 Tag / 发 Release（除非用户明确下令）。
2. **禁止破坏 `raven.db` v1–v20 兼容性**：`raven-db` 只能原位打开并执行 `user_version >= 21` 增量迁移，严禁破坏性重建或删改旧表/主键/触发器。
3. **禁止给 WASM 插件开直连权限**：`WasiCtx` 保持零文件/网络/环境变量/stdio 权限；一切 HTTP 与会话操作必须经 Host 白名单、`HostPacer`、`SiteCookieJar` 与 `authEpoch`。
4. **禁止把 `uniffi.*` 泄漏到业务层**：`uniffi.raven_core.*` 只允许出现在 `:shared:core-bridge`。
5. **禁止高频碎 FFI**：禁止在滚动或渲染帧循环里逐项跨 FFI 查 DB/解图；统一采用粗粒度用例 + 批量快照 + 事件流。
6. **禁止绕过 HarmonyOS v5.0 基础框架**：所有 v2 UI 页面必须包在 `RavenTheme` + `RavenResponsiveContainer` 内，严禁硬编码 `Color(0x...)` / 旧色值（`#FF4D58`、`#09090B`、`#FF8DB4`）/ 裸 Material 3 交互控件（`Button`/`OutlinedButton`/`TextButton`/`OutlinedTextField`/`TextField`/`AlertDialog`）或直接访问 `RavenColors.*`；缺失控件必须先在 `:shared:designsystem/component/` 封装规范化无状态 Wrapper（含 `controlStroke`、`ravenTouchTarget(48.dp)`、`ravenFocusRing`、`RavenShapes`）再由业务层调用。完整规范见 [DESIGN_GUIDE.md](../../DESIGN_GUIDE.md)，由 `scripts/check-redlines.ps1`、`RavenDesignSystemV5RulesTest` 与 `scripts/verify-v2.ps1` 自动强制拦截；同时须保留 `HarmonyOS-Sans-LICENSE.txt` 与应用内署名，禁止修改或重复提交 `.ttf` 字体二进制。
7. **禁止 `git add -A`**：并行或共享工作区时只暂存本 WP 独占改动文件；绝不回退或污染无关修改。
8. **禁止假修复与静默吞异常**：严禁空 `catch` 或在生产代码中残留 Mock / 临时调试开关。
