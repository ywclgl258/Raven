# Raven Rust 核心高性能与跨平台演进方案（2026-12-25）

> **协作模式**：主控 Agent 负责方案制定、任务拆解分派、独立代码审核与全量验证；实际编码修改由 `omp` 执行。
> **发布红线**：严格遵守 [AGENTS.md](../../../AGENTS.md) —— 仅本地验证与本地提交，未经用户明确指令严禁 `git push`、打 Tag、创建/修改 Release 或触碰签名材料。

---

## 1. 演进目标

在现有“Rust 负责底层执行引擎、Kotlin 负责 UI 与上层编排”的基础上，围绕**性能/内存**与**跨平台复用**两大目标推进：

1. **跨平台核心解耦（零 `jni` 依赖）**：将现有约 4.9 万行 Rust 核心从 Android `jni` 绑定中彻底剥离为独立的纯 Rust crate `raven-core`，可直接复用于 Android / iOS / Desktop / CLI，同时保持现有 Android JNI 符号、opcode 与构建路径 100% 兼容。
2. **性能与内存闭环（零/少拷贝）**：消除大块数据（HTTP 响应体、下载分片、图集原图）在 JVM ↔ Rust 之间的反复拷贝与 GC 抖动，将高吞吐链路收拢为 Rust 内部闭环。
3. **高纯度协议统一**：将备份加解密、局域网同步与投屏中继、WebDAV/站源目录同步等纯协议资产迁入 `raven-core`，仅把 Keystore/Keychain、Media3、Compose、WebView 等保留为无策略平台薄桥。
4. **粗粒度 FFI 现代化**：逐步以粗粒度用例入口 + Schema 驱动 FFI（UniFFI 或等值代码生成方案）取代碎裂的手写 opcode，降低跨端维护成本。

---

## 2. 阶段路线图（M1 → M4）

| 里程碑 | 核心目标 | 关键交付与硬指标 | 状态 |
|---|---|---|---|
| **M1** | Rust Workspace 拆分与 `raven-core` JNI 解耦 | `crates/raven-core`（纯 `rlib`，`cargo tree` 零 `jni` 依赖）；`raven-parsers`（薄 JNI `cdylib`，导出符号 100% 不变）；同步 Gradle/CI/缓存配置；全量 Rust/JVM/红线/边界扫描与 `cargo-ndk` 验证通过 | ✅ 已完成（`ba0e93f3`） |
| **M2** | 高吞吐内存与网络闭环 | M2.1 HTTP 磁盘缓存/重定向缓存（ops `620..=628`）；M2.2 零拷贝流式直写落盘 + SHA-256（op `630`）；M2.3 全书重复扫描与流式 CBZ 打包（ops `740..=741`） | ✅ 已完成（`1c3ff622`, `13cf7896`, `75a9b455`） |
| **M3** | 高纯度业务协议迁入 `raven-core` | M3.1 `PinKdf` + `BackupCodec` Argon2id/PBKDF2/AES-GCM（ops `760..=762`）；M3.2 `LanSyncCrypto` + `SignedMirrorManifest` RSA 验签（ops `765..=771`）；M3.3 DLNA Cast SOAP/MIME（op `742`）、更新策略（op `631`）、WebDAV 重定向判定（op `632`） | ✅ 已完成（本地已提交） |
| **M4** | 站点整链路闭环 + 跨平台 FFI 现代化 | M4.1 Rust 内部 `fetch_and_parse` 闭环（`op 635`）；M4.2 `raven-core::facade` 统一高层 API + 零 `jni` C-ABI crate `crates/raven-ffi-c`（`cdylib` + `staticlib` + `include/raven_core.h` + 11 项冒烟测试） | ✅ 已完成（本地已提交） |

---

## 3. M1 架构设计：Cargo Workspace 布局

保持 `Cargo.lock` 与 `target/` 路径 100% 不变，以零破坏兼容 Android Gradle / `cargo-ndk` / CI：

```text
rust/raven-parsers/
├── Cargo.toml                  # [workspace] members = [".", "crates/raven-core"], resolver = "2"
│                               # [package] name = "raven-parsers" (cdylib，仅薄 JNI 胶水，依赖 raven-core + jni)
│                               # [profile.release] 留在 workspace 根 Cargo.toml
├── Cargo.lock                  # 保持原位，仅同步 workspace 成员，严禁升级第三方依赖版本
├── src/                        # 仅保留薄 JNI 导出胶水（Java_com_raven_*、JNIEnv 编解码、异常映射）
└── crates/
    └── raven-core/
        ├── Cargo.toml          # [package] name = "raven-core" (rlib), edition = "2021", rust-version = "1.88"
        │                       # 零 jni 依赖；features: device-metrics = [], sqlite = ["dep:rusqlite"]
        └── src/                # 112 个纯 Rust 模块 + 从 12 个含 JNI 文件中剥离的全部纯 Rust 逻辑与单测
```

### 同步更新的构建与缓存文件
- `build.gradle.kts`（`buildRustHost`）：`inputs` 增加 `crates/`；`cargo build` 明确指定 `-p raven-parsers`。
- `app/build.gradle.kts`（`configureRustBuild`）：`inputs` 增加 `crates/`；`cargo ndk` 明确指定 `-p raven-parsers`。
- `tools/plugin-bench/bench.init.gradle` 与 `tools/plugin-bench/native-tests.init.gradle`：`cargo build` 明确指定 `-p raven-parsers`。
- `.github/actions/cache-rust/action.yml`：`hashFiles(...)` 增加 `'rust/raven-parsers/crates/**'`。

### M1 验收清单
- [x] `cargo tree --manifest-path rust/raven-parsers/Cargo.toml -p raven-core --all-features` 不含 `jni`（364 行，0 命中）
- [x] 全部 32 个 `Java_com_raven_*` 导出符号与拆分前逐行一致（`diff = 0`）
- [x] `cargo fmt --all -- --check` 通过
- [x] `cargo clippy --workspace --locked --all-targets --all-features -- -D warnings` 零警告
- [x] `cargo test --workspace --locked --all-features` 全通过（623 单元 + 6 集成 = 629 通过，0 失败 / 0 忽略）
- [x] feature 组合（默认 / `sqlite` / `device-metrics` / `--all-features`）均可编译
- [x] `.\gradlew.bat :buildRustHost :core:common:test :core:network:testDebugUnitTest :core:database:testDebugUnitTest :core:media:testDebugUnitTest :app:compileDebugKotlin --no-daemon` 通过
- [x] `pwsh -NoProfile -File scripts/check-redlines.ps1` 通过
- [x] `pwsh -NoProfile -File tools/plugin-bench/check-rust-boundary.ps1 -Strict` 保持 `边界违规 0 条，已登记平台桥 25 条`
- [x] `.\gradlew.bat :app:buildRustPlugins --no-daemon` 产出 `arm64-v8a/libraven_parsers.so`（2m 02s）

---

## 4. 关键风险与避坑约束

1. **`Cargo.lock` 版本锁定**：严禁借拆分 workspace 升级任何第三方 crate 版本，仅更新 workspace 成员记录。
2. **`[profile.release]` 位置**：必须保留在 workspace 根 `Cargo.toml`（`rust/raven-parsers/Cargo.toml`）。
3. **测试并发隔离**：`network::https` 中保护全局代次状态的 `GENERATION_TEST_LOCK` 必须完整保留。
4. **JNI 边界薄化不改契约**：严禁改变任何 `Java_com_raven_*` 函数名、参数类型、返回值语义、opcode 编号或二进制帧格式。
5. **非目标约束**：M1 不触碰任何 Kotlin 业务代码，不改 UI，不改 `release.properties`，不触碰签名材料，不执行 `git push`。

---

## 5. 进度与审查记录

| 子任务 | 执行者 | 审核状态 | 备注 |
|---|---|---|---|
| M1.1 Workspace 骨架 + 112 个纯模块迁移 + 构建/CI 配置同步 | `omp` | ✅ 已通过 | `Cargo.lock` 零第三方版本变更，32 JNI 符号不变 |
| M1.2 12 个含 JNI 文件纯逻辑剥离至 `raven-core` | `omp` | ✅ 已通过 | `raven-core/src` 123 文件 47,722 行（零 `jni`）；`raven-parsers/src` 15 文件 1,475 行（-80.4%，仅 `jni` + `raven-core` 依赖）；629 测试 + Gradle + NDK 全绿 |
| M2.1 HTTP 磁盘缓存 + 媒体重定向缓存下沉（ops `620..=628`） | `omp` | ✅ 已通过（`1c3ff622`） | 复用 `ring = "=0.17.14"`，648 Rust 测试 + `RavenHttpCacheTest` 7/7 + `MediaRedirectCacheTest` 10/10 全绿 |
| M2.2 零拷贝流式直写落盘 + SHA-256（op `630`） | `omp` | ✅ 已通过（`13cf7896`） | 零新增 crate，响应体 0 字节进 JVM 堆；接入 `RavenHttpClient` / `UpscaleEngineInstaller` / `UpscaleModelManager`；654 Rust 测试 + `NativeFileDrainTest` 4/4 全绿 |
| M2.3 全书重复扫描 + 流式 CBZ 打包（ops `740..=741`） | `omp` | ✅ 已通过（`75a9b455`） | 复用 `crc32fast = "=1.5.6"`；668 Rust 测试 + `NativeCbzPackerTest` 3/3 + `DuplicateScannerTest` 2/2 + `DuplicateScannerViewModelTest` + Gradle 全绿 + ARM64 `.so` 10.84 MB |
| M3.1 `PinKdf` + `BackupCodec`（ops `760..=762`） | `omp` | ✅ 已通过（`9e630208`） | 零依赖变更；RFC 9106 §5.3 Argon2id + BouncyCastle/JCE 双向互操作 + 679 Rust 测试全绿 |
| M3.2 `LanSyncCrypto` + `SignedMirrorManifest`（ops `765..=771`） | `omp` | ✅ 已通过（`df3e0147`） | 复用 `flate2 = "=1.1.11"`；严格 DER SPKI RSA 验签 + 689 Rust 测试 + Gradle 全绿 |
| M3.3 Cast SOAP/MIME + 更新策略 + WebDAV 重定向（ops `742`, `631`, `632`） | `omp` | ✅ 已通过（`c81c71a5`） | 零依赖变更；700 Rust 测试 + 全量 8 个 Gradle 任务 + ARM64 `.so` 10.96 MB 全绿 |
| M4.1 Rust 内部 Fetch+Parse 零拷贝闭环（`op 635`） | `omp` | ✅ 已通过（`6cdfb71d`） | 零依赖变更；原始 HTML/JSON 0 字节进 JVM 堆；704 Rust 测试 + `NativeFetchAndParsePipelineTest` 3/3 全绿 |
| M4.2 `raven-core::facade` + 零 `jni` C-ABI `crates/raven-ffi-c` | `omp` | ✅ 已通过 | 仅新增本地 workspace 包 `raven-ffi-c`（zero `jni`）；导出 9 个 panic-safe C ABI 符号 + `include/raven_core.h`；715 Rust 测试 + 全量 9 个 Gradle 任务 + `cdylib`/`staticlib` 全绿 |
