# P3 受控服务端场景（2026-12-21）

对应计划 [2026-12-21-raven-rust-core.md](../../plans/2026-12-21-raven-rust-core.md) 第 119 行：用受控服务端返回跳转、延迟首字节、半截正文、重置连接与不同 Range 响应；阻断旧客户端，确认当前未迁种类会被捕获。

## 改动清单

| 文件 | 变更 |
|---|---|
| `core/network/src/test/kotlin/com/raven/app/core/network/ControlledExchange.kt` | 新增：共享 CA/叶证书、回环 DNS、探针客户端（可阻断或记录旧客户端命中）、可发 TCP RST 的 TLS 服务端 |
| `core/network/src/test/kotlin/com/raven/app/core/network/NativeSiteExchangeTest.kt` | 新增 7 个受控服务端用例 |
| `app/src/androidTest/kotlin/com/raven/app/AbortiveServer.kt` | 新增：回环明文故障服务端（重置 / 挂起 / 截断），每连接一线程 |
| `app/src/androidTest/kotlin/com/raven/app/RustTransportAndroidTest.kt` | 新增 1 个受控服务端用例 |
| `app/src/androidTest/kotlin/com/raven/app/CopyVersionComparisonAndroidTest.kt` | 新增 1 个版本对照用例 |

Rust 的信任根在进程内只初始化一次，因此桌面回归里所有受控场景共用同一张 CA 与叶证书；设备侧只使用回环明文服务端，不触碰生产信任链。

## 场景与判定（桌面 nativeRegression，Rust 引擎在位）

| 场景 | 服务端行为 | 期望与实际 |
|---|---|---|
| 跳转（不跟随） | 302 + Location | 原生读拿到 302 与 Location，不自行跟随；服务端只收到 1 次请求；旧客户端网络层 0 次命中（阻断器未触发） |
| 跳转（跟随） | 302 → 200 | 第 1 跳由原生读发出，第 2 跳回到受守卫的 OkHttp 客户端（当前未迁）；服务端 2 次请求，旧客户端命中 `GET /next` |
| 延迟首字节 | 头部延迟 1.5s，读超时 200ms | 抛出 `SocketTimeoutException`（原生归因 op 813 Timeout）；服务端只收到 1 次请求，无重放 |
| 半截正文 | 声明 2048 字节、只发 1024 后断开 | 抛出 `IOException`（op 815 Network）；服务端 1 次请求，无重放 |
| 重置连接 | TLS 握手后 SO_LINGER=0 关闭 | 抛出 `IOException`（op 815）；只建立 1 次连接，无重放 |
| 不同 Range 响应 | `bytes=0-3` → 206 + Content-Range；无 Range → 200 全量；`bytes=100-` → 416 | 三次均由旧客户端发出；带 Range 的请求不会进入原生读（op 811 不增长），无 Range 的对照请求才由原生读处理 |
| 未迁种类捕获 | 200 正常响应 | IMAGE / MEDIA / Range / POST / 签名源 / 账号 epoch / 隔离会话 / 凭据头 / 可缓存读 / 已存会话 共 10 组全部命中旧客户端网络层；其中凭据头、可缓存读、已存会话虽带原生标记，仍在进入原生包之前被宿主守卫拦下 |

原生归因（`core/network/build/native-tests/result.txt`）：`ran=150 failed=0`，op 811 成功 3 次、op 813 超时 1 次、op 815 网络失败 2 次；`unmigratedKindsAreCaughtByTheOldClient` 的原生读计数为 0。

## 场景与判定（平板 192.168.0.104:43593，`com.raven.app.debug`）

| 用例 | 覆盖 | 结果 |
|---|---|---|
| `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` | 回环明文服务端：200、302→200、206、416、延迟 1.5s 超时、半截正文、TCP RST | 断言旧客户端行为正确，且整轮请求后原生读计数 811 不变（未迁种类始终由旧客户端承担） |
| `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions`（`-e ravenCopyCompare controlled`） | 1.1.15 固定基础包与当前实现同场对照：每版首请求注入跳转 / 挂起 / 截断 / 重置，其余请求走正常受控响应；Range 三种响应 | 两版结果一致（`ok:first,second`）、当前实现不跟随跳转、Range 的 206/200/416 正确、watchdog 未被触发 |

## 观察到的版本差异（记录，未改行为）

1.1.15 基础包在拷贝漫画首页会跟随一次跳转（`follow=1`），当前实现不跟随（`follow=0`）；两版最终都产出相同的两行条目。

## 未能覆盖与限制

- 设备上的原生 HTTPS 无法接入自签受控服务端：Rust 的信任根进程内只初始化一次，设备只有系统信任锚。因此「原生引擎 + 受控服务端」由桌面 `nativeRegression` 覆盖，设备侧原生路径仍以真实站点验证（`publicPageOpensANativeConnection`）。
- 1.1.15 基础包在全部主机失败时会逐个镜像重试，因此故障只注入首个请求，其余请求走正常受控响应，避免分钟级耗时；失败类型另由单次直连探针断言为 `SiteException.Network`。

## 复现命令

```powershell
.\gradlew.bat :core:network:testDebugUnitTest --no-daemon
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :core:network:nativeRegression --no-daemon
.\gradlew.bat "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
adb -s 192.168.0.104:43593 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s 192.168.0.104:43593 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s 192.168.0.104:43593 shell am instrument -w -r -e class com.raven.app.RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb -s 192.168.0.104:43593 shell am instrument -w -r -e class com.raven.app.CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions -e ravenCopyCompare controlled com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
pwsh -NoProfile -File scripts/check-redlines.ps1
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
```

## 证据文件

- `device-transport-controlled-run1.txt` / `device-transport-controlled-run2.txt`：平板传输受控场景，两次均 `OK (1 test)`
- `device-copy-controlled-run1.txt` / `device-copy-controlled-run2.txt`：平板拷贝版本对照受控场景，两次均 `OK (1 test)`
- `native-regression-network.txt`：桌面原生回归结果与逐用例归因
