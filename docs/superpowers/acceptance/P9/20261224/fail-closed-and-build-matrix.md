# P9 启动失败处理与构建矩阵（2026-12-24）

## 默认构建

`app/build.gradle.kts` 默认启用 `raven.rustPlugins = true` 和 `raven.rustSqlite = true`。下表只统计 APK 中名为 `libraven_parsers.so` 的条目。

| 构建 | 唯一预期条目 | 证据 |
| --- | --- | --- |
| Debug，无额外参数 | `lib/arm64-v8a/libraven_parsers.so` | [此前零参数构建记录](default-rust-build-switch.md)与本次本地 APK 目录检查一致 |
| Release，无额外参数 | `lib/arm64-v8a/libraven_parsers.so` | `buildRustRelease` 固定 arm64。现存 12 月 20 日旧包缺少该库，待重新构建核验 |
| 本地 x86_64 模拟器 Debug，显式传 `-Praven.rustAbis=x86_64` | `lib/x86_64/libraven_parsers.so` | 按需选择，不改变 Release ABI |

## 启动门禁

`RavenApplication` 在启动 Koin 前调用 `RustCoreStartupVerifier.requireReady`。任一 Rust 开关开启即执行校验，两者都关闭才跳过。以下失败均抛出 `RustCoreStartupException`，终止启动。

| 触发条件 | FailureReason |
| --- | --- |
| 默认 `RustParsers.loadOrThrow()` 缺库、ABI 不兼容，或读取版本时 JNI 链接失败 | `ABI_OR_LINK_ERROR`，原始 `UnsatisfiedLinkError` 及消息保留在 cause 中 |
| 注入的加载器返回 false | `MISSING_OR_UNLOADABLE_LIBRARY`，不读取版本 |
| 实际版本为空或与期望值不同 | `PROTOCOL_VERSION_MISMATCH` |

V2 测试使用真实版本和高一版的期望值验证门禁。错误版本、截断、负长度、超长声明或尾随字节均使 `decodeResult` 返回 null，`RustContract.dispatch` 将其映射为 `ProtocolError`。原生 `legacyViolation()` 返回禁用旧路径的开关状态，测试通过比较开关开启期间调用前后的计数确认没有新增旧路径执行。

## 边界与待验项

截至 Batch 23，沿用批次汇总的 37 项违规，其中 `kotlin_fallback` 为 0，`kotlin_preparse` 为 0。扫描器白名单 `tools/plugin-bench/rust-boundary-allowlist.json` 将启动校验器现有的链接异常捕获列为平台桥接。本次未重新构建或运行测试，统一回归结果待补。

- 完全移除 Room 运行时依赖。
- 旧测试入口迁移后移除 `RustParsers.load()` 中的 `UnsatisfiedLinkError` 捕获。
- 在独立真机测试包中保持 Rust 开关开启，仅移除目标 .so，验证启动在 Koin 前失败并保留链接器诊断。
