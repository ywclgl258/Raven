# P3 受控服务端场景（2026-12-21）

对应计划 [2026-12-21-raven-rust-core.md](../../plans/2026-12-21-raven-rust-core.md) 第 119 行：用受控服务端返回跳转、延迟首字节、半截正文、重置连接与不同 Range 响应；阻断旧客户端，确认当前未迁种类会被捕获。

## 改动清单

| 文件 | 变更 |
|---|---|
| `core/network/src/test/kotlin/com/raven/app/core/network/ControlledExchange.kt` | 新增：共享 CA/叶证书、回环 DNS、探针客户端、计数型 keep-alive TLS 服务端与可发 TCP RST 的 TLS 服务端 |
| `core/network/src/test/kotlin/com/raven/app/core/network/NativeSiteExchangeTest.kt` | 新增 13 个受控服务端用例（跳转、跨主机跳转、跳转安全、延迟、半截、重置、Range、未迁种类、连接复用、并发读取） |
| `app/src/androidTest/kotlin/com/raven/app/AbortiveServer.kt` | 新增：回环明文故障服务端（重置 / 挂起 / 截断），每连接一线程 |
| `app/src/androidTest/kotlin/com/raven/app/RustTransportAndroidTest.kt` | 新增 1 个受控服务端用例 |
| `app/src/androidTest/kotlin/com/raven/app/CopyVersionComparisonAndroidTest.kt` | 新增 1 个版本对照用例 |

Rust 的信任根在进程内只初始化一次，因此桌面回归里所有受控场景共用同一张 CA 与叶证书；设备侧只使用回环明文服务端，不触碰生产信任链。

## 场景与判定（桌面 nativeRegression，Rust 引擎在位）

| 场景 | 服务端行为 | 期望与实际 |
|---|---|---|
| 跳转（不跟随） | 302 + Location | 原生读拿到 302 与 Location，不自行跟随；服务端只收到 1 次请求；旧客户端网络层 0 次命中（阻断器未触发） |
| 跳转（跟随） | 302 → 200 | 两跳都由原生读发出；服务端 2 次请求，旧客户端 0 次命中 |
| 延迟首字节 | 头部延迟 1.5s，读超时 200ms | 抛出 `SocketTimeoutException`（原生归因 op 813 Timeout）；服务端只收到 1 次请求，无重放 |
| 半截正文 | 声明 2048 字节、只发 1024 后断开 | 抛出 `IOException`（op 815 Network）；服务端 1 次请求，无重放 |
| 重置连接 | TLS 握手后 SO_LINGER=0 关闭 | 抛出 `IOException`（op 815）；只建立 1 次连接，无重放 |
| 不同 Range 响应 | `bytes=0-3` → 206 + Content-Range；无 Range → 200 全量；`bytes=100-` → 416 | 带 Range 的两次（206 与 416）由旧客户端发出，不进入原生读；无 Range 的对照请求在原生引擎下由原生读处理（该用例的 op 811 计数为 1） |
| 跨主机跳转 | 302 → `https://next.exchange.example:<port>/next` → 200 | 第二跳重新解析代理与 DNS，换主机后仍走原生读；旧客户端 0 次命中 |
| 连接池代次 | 网络变更触发 `evictIdle` | 原生连接池按代次隔离，旧代次客户端被丢弃，下一次读取重建 TLS 会话 |
| 拷贝直连跳转隔离 | 终止拦截器返回 302 | 跳到许可表之外时请求以「拷贝直连不允许跳转至其他站点」失败，且外部主机从未被请求（`CopyDirectRouteGuardTest`） |
| 重试语义 | 连接级失败 | 仅在未收到响应头、请求允许重试且走直连路由时重试一次；已开始正文的读取与代理隧道失败都不重放（Rust `the_retry_loop_attempts_once_more_for_a_connection_failure_only`） |
| 代理路由 | 本地 CONNECT 代理转发到受控 TLS 服务端 | 原生读经代理取数，代理收到 `CONNECT 目标:端口`，目标域名不在本地解析（本地 DNS 查询为空），旧客户端在原生模式下 0 次命中 |
| 代理变更 | 两个本地 CONNECT 代理先后接管 | 原生路径下切换代理会丢弃旧隧道，下一次读取在新的代理上建隧道，旧代理不再被复用（`aProxyChangeOpensANewTunnelOnTheNativePath`，仅在原生引擎下验证） |
| 证书校验 | 服务端使用不受信任的 CA | 握手被拒绝，原生读把失败报成 `SSLException`，宿主据此归类为 TLS 错误而不是普通网络故障；两种引擎表现一致（`anUntrustedCertificateIsRejectedAsATlsFailure`） |
| 直连网络选择 | 候选网络能力 | 只有已验证、非 VPN、有互联网能力的网络可以承载直连，顺序为以太网 → Wi-Fi → 移动网络（`onlyAValidatedNonVpnNetworkMayCarryTheDirectRoute`） |
| 直连代次失效 | 直连网络切换或开关关闭 | 旧直连客户端立即以「拷贝直连网络已切换」失败，不再触达网络（`aSwitchedDirectNetworkStopsItsOwnRequestsWithoutTouchingTheNetwork`） |
| 缓存协商 | 条件请求 `If-None-Match`、带缓存头的 200、可缓存读 | 条件请求由原生读承接并原样返回 `ETag` 与 `Cache-Control`（304 无正文，旧客户端 0 次命中）；可缓存的读仍由 OkHttp 缓存处理，完全不进入原生读（该用例 op 811 无增长） |
| 解压后上限 | gzip 高压缩比正文（64KB 零字节压缩成 96 字节），读取上限 1KB | 原生读先解压再按上限判定，超出即以长度不匹配失败（op 814），高压缩比正文不会撑爆内存 |
| 流式上限 | 分块传输 32MB 正文，读取上限 128KB | 原生读在超过上限时立刻停止并以长度不匹配失败（op 814），整份正文从未送达（服务端观测到的送达字节远小于总量） |
| 跳转安全 | 跨域跳转、HTTP 降级、跳转死循环、跳转中途出现会话 | 跨域跳转不带任何凭据头；HTTP 降级不跟随；21 跳后以 `ProtocolException` 停止；中途出现会话时该跳交回受守卫客户端（`aCrossHostHopCarriesNoCredentialHeaders`、`aRedirectToPlainHttpIsNotFollowed`、`aRedirectLoopStopsAtTheHopLimit`、`aSessionThatAppearsMidCallReturnsThatHopToTheGuardedClient`） |
| 路由代次 | 解析 DNS 期间发生网络变更 | 旧代次的路由快照被 Rust 拒绝，回到 OkHttp 重新解析（Rust `a_route_from_an_older_generation_is_rejected`） |
| 重试次数 | 注入确定性的发送结果 | 连接级失败最多尝试 2 次；已开始正文的读取与证书校验失败只尝试 1 次（Rust `the_retry_loop_attempts_once_more_for_a_connection_failure_only`、`a_certificate_failure_is_never_a_retryable_connection`） |
| 连接复用与代次 | keep-alive TLS 服务端计数连接 | 连续两次读取只建立 1 条连接；`evictIdle` 后下一次读取新建连接（原生 2 条，OkHttp 回退仍复用旧连接） |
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

## 本轮实现（P3 第二段：原生持有连接池与重定向）

| 改动 | 文件 | 说明 |
|---|---|---|
| 原生连接池按网络代次隔离 | `rust/raven-parsers/src/network/https.rs` | `Route` 增加 `generation`；`evictV1`（网络/代理变更时由 `NetworkMonitor.invalidateRoute`、`RavenOkHttpPool.evictIdleConnections` 调用）推进代次并丢弃旧代次客户端，下一次读取重建 TLS 会话与 DNS 解析结果 |
| 重定向逐跳由原生承担 | `core/network/.../PublicHttpTransport.kt` | 跟随跳转时每一跳重新读取系统代理与 DNS，再发一次原生读；仅当该跳出现 Cookie 或守卫不再满足匿名读条件时，才把这一跳交回 OkHttp。跳数上限 20，与 OkHttp 一致 |
| 解压归属 | `rust/raven-parsers/src/network/https.rs` | `gzip_encoded_bodies_are_decoded_by_the_native_read`：gzip 正文由原生读解码后再交给 Kotlin，宿主不再二次解压 |
| 代次单测 | `rust/raven-parsers/src/network/https.rs` | `eviction_drops_clients_from_older_network_generations_and_rebuilds_them` |
| 跳转用例 | `core/network/src/test/.../NativeSiteExchangeTest.kt` | `followedRedirectKeepsEveryHopOnTheNativePath`、`redirectedHopReevaluatesTheRouteForTheNewHost` |

原生归因变化：`followedRedirectKeepsEveryHopOnTheNativePath` 与 `redirectedHopReevaluatesTheRouteForTheNewHost` 的 op 811 计数均为 2（两跳都由原生读发出），桌面回归 `ran=151 failed=0`。

## 本轮实现（P3 增量段：后台原生读与增量流式交付）

| 改动 | 文件 | 说明 |
|---|---|---|
| 流句柄与事件编码 | `rust/raven-parsers/src/network/https.rs` | `openV1`/`nextV1`/`closeV1` 取代一次性 `readV1`；响应头、≤64KB 正文块、完成与失败按事件下发，队列深度 4 形成背压 |
| 后台读取与取消 | 同上 | 读取在 Rust 运行时线程进行；`closeV1` 中止后台任务；请求包带上跨跳共享的剩余调用超时，原生在响应头与每个正文块前判定预算 |
| 流式响应体 | `core/network/.../PublicHttpTransport.kt` | `NativePublicBody` 按需拉取正文块，`contentLength` 返回 -1，长度上限仍由原生执行、Kotlin 侧兜底 |
| 夹具 | `core/network/src/test/.../ControlledExchange.kt` | `PacedTlsServer`（半截正文 + 放行信号）、`RecordingCookieJar`（记录响应头 Cookie） |

| 场景 | 服务端行为 | 期望与实际 |
|---|---|---|
| 增量交付 | 先发 `first-part`，等消费方取走再发 `second-part` | 消费方在放行前拿到第一块，整轮 <1.5s；旧实现下同一用例失败（见 `incremental-delivery-before.txt`） |
| 停滞正文取消 | 发完首块后挂起 | `call.cancel()` 后读取线程 2s 内退出并抛 `InterruptedIOException`（op 812） |
| 连续正文取消 | 分块持续下发 4MB 正文 | 取消后读取立即失败（<2s），不会被持续到达的正文块饿死 |
| DNS 期间取消 | DNS 解析挂起，解析完成前取消调用 | 取消在解析完成后立即生效，请求不会到达服务端 |
| Cookie 存储失败 | Cookie 罐保存响应头时抛异常 | 异常原样上抛，原生流关闭，服务端观测到对端断开 |
| 跳转 cookie 查询失败 | Cookie 罐跳转目标查询时抛异常 | 异常原样上抛，跳转不再发出，服务端请求数为 1 |
| 调用超时 | 同上，请求 `timeoutMs=800ms` | 到期即失败，不等服务端挂起（op 812） |
| 截断正文与 Cookie | 声明 2048 只发 1024 后断开，带 `Set-Cookie` | 正文失败（op 815），响应头 Cookie 仍入库 |

原生归因变化：`ran=181 skipped=0 ignored=0 failed=0`；op 811 成功 41 次、失败 11 次，op 812/813/814/815 分别失败 4/1/2/4 次，与迁移前的分类一致。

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
