# P3 增量流式交付（2026-12-21）

对应计划 [2026-12-21-raven-rust-core.md](../../plans/2026-12-21-raven-rust-core.md) 第 120 行「流式读取」。
本文件记录「把原生读从一次性缓冲改为后台读 + 消费方按需拉取」这一段的实现、证据与边界。

## 目标与做法

旧实现里 `readV1` 在调用线程上一次性把整份正文收进 `Vec<u8>`，再用 JNI 返回一个字节数组：
消费方必须等整份正文读完才能拿到响应，内存里同时存在原生缓冲与宿主缓冲两份正文。

本段改成流句柄模型：

| 步骤 | 归属 | 说明 |
|---|---|---|
| `openV1(packet)` | 调用线程 | 校验请求包、加载平台信任根、登记句柄后立即返回；返回 0 表示「发包前不可用」，宿主回退 OkHttp |
| 后台读取 | Rust 运行时线程 | `reqwest` 的响应流在 `raven-https` 线程上读取，正文按 ≤64KB 的投递块切分，经深度 4 的有界队列下发（队列满即背压） |
| `nextV1(handle, waitMs)` | 消费线程 | 拉取一个事件：pending / head / chunk / done / failed；宿主每 50ms 轮询一次取消标记 |
| `closeV1(handle)` | 任一线程 | 释放句柄并中止后台任务（Tokio 任务句柄），已缓冲但未消费的正文直接丢弃 |

事件线格式（`rust/raven-parsers/src/network/https.rs` 的 `encode_event`）：

| 事件 | 编码 |
|---|---|
| pending | `[0]` |
| head | `[1]` + 4 字节大端状态码 + 1 字节 HTTP 版本标记 + 响应头帧 |
| chunk | `[2]` + 正文块 |
| done | `[3]` |
| failed | `[4]` + 失败类别（0 超时 / 1 取消 / 2 超限 / 3 传输 / 4 TLS / 5 初始化） |

失败类别与旧的 `readV1` 异常一一对应：`SocketTimeoutException`、`InterruptedIOException`、`ResponseLimitExceeded`、`IOException`、`SSLException`。

## 改动清单

| 文件 | 变更 |
|---|---|
| `rust/raven-parsers/src/network/https.rs` | 新增流句柄、事件编码、有界队列、后台生产任务、`openV1`/`nextV1`/`closeV1`；请求包新增「本跳剩余调用超时」字段；`readV1` 与一次性 `exchange` 移除 |
| `core/network/.../PublicHttpTransport.kt` | `NativePublicHttp.open` 拉取响应头并返回流式 `ResponseBody`；`NativePublicBody` 按需拉取正文块；请求包带上跨跳共享的剩余超时 |
| `core/network/.../SiteHttpBodyReader.kt` | 原生流正文走 Kotlin 侧有界读取，不再经 JNI `readV2` 把正文再读一遍 |
| `core/network/src/test/.../ControlledExchange.kt` | 新增 `PacedTlsServer`（先发半截正文、等待消费方取走再发后半截）与 `RecordingCookieJar` |
| `core/network/src/test/.../NativeSiteExchangeTest.kt` | 新增 8 个受控用例：增量交付、停滞正文取消、调用超时、截断正文与 Cookie、连续正文取消、DNS 解析期间取消、Cookie 存储失败、跳转 cookie 查询失败 |
| `core/network/src/test/.../SiteHttpBodyReaderTest.kt` | 未知长度响应体的有界读取 |

## 迁移前的失败依据

旧实现下先立用例再改实现，三条用例全部失败（`ran=176 failed=3`），证明旧的整包缓冲确实挡住了增量交付：
原始输出见 [incremental-delivery-before.txt](incremental-delivery-before.txt)。

## 迁移后的判定（桌面 nativeRegression，Rust 引擎在位）

| 场景 | 服务端行为 | 期望与实际 |
|---|---|---|
| 增量交付 | 先发 `first-part`，等消费方取走后再发 `second-part` | 消费方在服务端放行之前就读到第一块；服务端观测到「等待被放行」为真，整轮耗时 <1.5s |
| 停滞正文取消 | 发完 `first-part` 后挂起 | 调用取消后读取线程在 2s 内退出，抛 `InterruptedIOException`；原生归因 op 812 |
| 连续正文取消 | 分块持续下发 4MB 正文 | 取消后读取立即失败（<2s），不会被持续到达的正文块饿死 |
| 调用超时 | 同上，请求 `timeoutMs=800ms` | 800ms 到期后读取失败（抛 `IOException`），不等服务端的 2s 挂起；op 812 |
| 截断正文与 Cookie | 声明 2048 字节只发 1024 后断开，并带 `Set-Cookie` | 正文读失败（op 815），但响应头里的 Cookie 仍然入库（与 OkHttp 的 `BridgeInterceptor` 一致） |
| DNS 解析期间取消 | DNS 解析挂起，解析完成前取消调用 | 取消在解析完成后立即生效，请求不会到达服务端（服务端请求数为 0） |
| Cookie 存储失败 | Cookie 罐在保存响应头时抛异常 | 异常原样上抛，原生流被关闭，服务端观测到对端断开 |
| 跳转 cookie 查询失败 | Cookie 罐在跳转目标查询时抛异常 | 异常原样上抛，跳转不再发出（服务端请求数为 1） |
| 既有 173 条原生用例 | — | 全部保持原判定：延迟首字节仍归 op 813 超时，超限仍归 op 814，证书与网络失败仍归 op 815 |

原生归因（`core/network/build/native-tests/result.txt`）：`ran=181 skipped=0 ignored=0 failed=0`；op 811 成功 41 次、失败 11 次；op 812 失败 4 次、op 813 失败 1 次、op 814 失败 2 次、op 815 失败 4 次。

Rust 侧单测：`cargo test --locked` 与 `cargo test --locked --all-features` 各 367 项通过；其中 5 项只针对流式内部行为：

| 用例 | 判定 |
|---|---|
| `closing_a_stream_terminates_its_background_task` | 关闭句柄后，后台任务在 3s 内真正结束（不只是注销句柄） |
| `a_paused_consumer_does_not_block_the_native_read_past_its_budget` | 消费方停读、队列塞满时，原生读仍按预算终止并给出取消 |
| `a_stream_stops_at_its_total_time_budget` | 总预算到期即终止读取 |
| `large_reads_are_delivered_in_bounded_blocks` | 投递块不超过 64KB |
| `stream_events_encode_their_kind_and_failure_category` | 事件编码与失败类别一一对应 |

## 边界与未做

- 设备侧未复跑：平板本轮离线，`RustTransportAndroidTest` 与拷贝双站对照用例仍待补。
- 页面读取的消费方仍把正文收成 `ByteArray`（`SiteHttpResponse.body` 契约未变），整包缓冲已从原生侧移除；本轮没有测量峰值内存，因此不对内存占用下结论。
- 媒体、封面与下载链路的零整包消费（直接把流喂给播放器或落盘）不在本段范围。
- 读超限、正文截断等失败仍按旧分类上报，未新增对外错误类型。

## 复现命令

```powershell
.\gradlew.bat :core:network:testDebugUnitTest --no-daemon
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :core:network:nativeRegression --no-daemon
cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked
cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings
```
