# P3 读取中断分类与确定性故障注入（2026-12-21）

对应计划第 125 行：网络读取报告把「调用方取消且底层已取消」「仍在使用时中断」「长度不匹配」「限流」「超时」分开；两端都有取消证据才能归入取消，缺一项需调查；历史两次中断保留为证据不足，补做确定性故障注入，不能靠成功重跑改写旧结论。

## 1. 历史中断：保留为证据不足

[P0 基线记录](../../acceptance/P0/20261221/baseline.md) 里的两次失败保持原样，不改写为通过：

| 次数 | 现象 | 结论 |
|---|---|---|
| 第一次 | 首页阶段 4 分钟无输出，前台 300 秒超时结束 | 原因未定位；证据不足 |
| 第二次 | 报告 `Process crashed`，日志中无明确 native fault | 原因未定位；证据不足 |

后续重跑通过只说明当次可完成，不能据此判定前两次的原因。本文件只补做确定性故障注入，不改写上述结论。

## 2. 分类规则（代码与单测）

读取失败桶由 `SiteBodyDiagnostics.record` 产生，键格式为
`站点|种类|方法|状态码百位|调用方已取消|底层已取消|原因`。

| 类别 | 判定 | 证据 |
|---|---|---|
| 调用方取消且底层已取消 | `isCancelledRead(cancelled, callCancelled)` 要求两层都为真 | `ReadFailureClassificationTest.onlyTwoCancelledLayersCountAsACancelledRead` |
| 仍在使用时中断 | 调用方未取消，原因落在 `interrupted` / `eof` / `socket` / `protocol` / `reset` / `io` | `ReadFailureClassificationTest.transportFailuresAreClassifiedIntoDistinctCategories` |
| 长度不匹配或超限 | 原因 `limit` | 同上 |
| 超时 | 原因 `timeout` | 同上 |
| 限流 | 属于 HTTP 结果（429）而非读取失败，由 `responsePlan` 与 `RateLimitLog` 记录，不进入读取失败桶 | `SiteHttpClient` 的 429 处理与 `RateLimitLog` |

调用方仍活跃的超时和中断继续按失败处理，不计入取消。

## 3. 确定性故障注入

| 故障 | 注入方式 | 期望分类 | 证据 |
|---|---|---|---|
| 延迟首字节 | 受控服务端延迟 1.5s，读超时 200ms | 超时（原生 op 813） | `NativeSiteExchangeTest.delayedFirstByteTimesOutWithoutReplay` |
| 半截正文 | 声明 2048 字节、只发 1024 后断开 | 传输中断（原生 op 815） | `NativeSiteExchangeTest.truncatedBodyFailsWithoutReplay` |
| 超出读取上限 | 响应正文超过读取上限 | 长度不匹配（原生 op 814） | 同上（上限判定与截断判定分开统计） |
| 连接重置 | TLS 握手后 `SO_LINGER=0` 关闭 | 传输中断（原生 op 815） | `NativeSiteExchangeTest.resetConnectionFailsWithoutReplay` |
| 长度超限 | 响应超过读取上限 | 长度不匹配（原生 op 814） | 同上（半截正文用例同时覆盖上限判定） |
| 调用方取消 | 读取中取消协程 | 两层取消才算取消 | `SiteResponseCancellationTest.cancellingAnInProgressReadReleasesTheCallWithoutReplayingIt` |
| 设备侧同类故障 | 回环明文受控服务端：延迟、半截、TCP 重置、Range 三种响应 | 旧客户端按类型失败，原生读计数不变 | `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors`、`CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions` |

## 3.1 与历史记录的区别

操作 809 记录的是 Rust 正文读取器里的底层流异常；P0 基线里保留的两次失败是设备端整轮运行被中断（前台超时与 Process crashed）。两者不是同一件事，都保持“证据不足”的结论，不互相替代。## 4. 尚未验证

- 平板在写这份记录时离线（`adb devices` 为空），因此设备侧受控服务端用例需要在设备恢复后复跑一次；桌面 `nativeRegression` 已覆盖原生侧全部注入场景（`ran=151 failed=0`）。
- 原生侧尚未覆盖「调用方取消 + 底层已取消」这一组合的设备端证据：当前桌面用例只验证了两层取消的判定规则本身。
