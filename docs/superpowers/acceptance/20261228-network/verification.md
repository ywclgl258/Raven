# 逐跳凭据、限流与网络决策验证

2026-12-28，Android 默认宿主 1.2.6-debug / 63。保留现有站点下发协议、缓存格式、凭据存储和发布配置。

## 修复前后

切换前运行网络模块 232 项测试，新增用例中 3 项失败。修复后同组全部通过。随后加入显式凭据的并发测试，网络模块共 233 项通过。

| 复现条件 | 原有行为 | 当前验证结果 |
|---|---|---|
| 请求带旧验证 Cookie，现有会话由另一个源签发 | 默认客户端保留旧值 | 两条路径均只保留普通账号和偏好 Cookie |
| 请求携带与当前账号不符的代次 | 清除账号头后仍可能补入当前验证 Cookie | 本地 HTTPS 服务未收到授权头或 Cookie |
| 当前时钟距整数上限 50 毫秒，新增 500 毫秒冷却 | 加法溢出导致冷却失效 | 截止时间饱和到上限，等待 50 毫秒 |

[双客户端测试](../../../../core/network/src/test/kotlin/com/raven/app/core/network/ChallengePassthroughTest.kt)对 OkHttp 兼容拦截器和默认 Rust 传输分别发起请求。有效同源验证会话替换旧值。独立登录保留调用方提供的候选 Cookie。[限流测试](../../../../core/network/src/test/kotlin/com/raven/app/core/network/HostPacerTest.kt)还覆盖并发预约、取消、冷却延长、较短冷却不覆盖已有预约、恢复期与 500/501/999/1000 毫秒边界。即使未指定账号代次，手动携带 Cookie 或 API 密钥的请求也逐个放行。

## 决策与运行包

- [操作 657](../../../../rust/raven-parsers/crates/raven-core/src/network/credentials.rs)统一账号 Cookie 作用域、插件装饰资格和逐跳凭据决策。宿主解析地址、核对签发源、读取会话、合并 Cookie 并清理请求头。凭据值不进入这些决策报文。
- [操作 658](../../../../rust/raven-parsers/crates/raven-core/src/network/pacing.rs)统一并发资格、间隔抖动和冷却截止时间，与原操作 41 共用间隔计算。主机持有可取消的协程和每主机的互斥锁。
- [Kotlin 对照实现](../../../../core/network/src/test/kotlin/com/raven/app/core/network/HttpPolicyReference.kt)移入测试源集。请求规划、响应分类、失败映射和浏览器头规划缺少 Rust 结果时会中止。网络模块 Debug 运行时 JAR 的 219 个类中，未发现这些参考函数、图片间隔对照函数或旧并发阈值函数。
- Rust 工作区全特性 861 项通过。网络模块 JVM 233 项与应用站点、账号及工作进程池 71 项通过，均无跳过。
- API 34 x86_64 模拟器关闭外网，单独运行 [RustTransportAndroidTest](../../../../app/src/androidTest/kotlin/com/raven/app/RustTransportAndroidTest.kt) 的三个方法。新增 `credentialScopeAndCooldownUseThePackagedCore` 经回环 HTTPS 服务核对三次 Cookie 结果，用可控时钟检查冷却。另两项复验 303、304、缓存专用读取及超时、截断和断连。没有访问真实站点或使用真实账号。

## 复核依据

沿用[上一批签名回放](../20261228-entry/verification.md)的 v3 r13 索引、工作进程 DEX 和本地响应。按站点、能力、场景、入口核对执行方、回退次数、插件摘要、受阻原因和请求数。测试包新增网络测试方法，站点回放方法保持不变。

| 文件 | SHA-256 |
|---|---|
| 上一批 x86_64 Debug | `fca0fc5858819f8e97c325ff00a2181c6f536075e5653604d63c6cb83073e85c` |
| 本批 x86_64 Debug | `055d332e44cc1ce4971f42f106c6e2cdd85494b87c8840a6bebf020617fe2337` |
| 本批 AndroidTest APK | `f468cd04f4a4e5195e72af35c2444d2f4ad8d46d4454deb2dbec8879010571e6` |
| v3 r13 索引 | `32c0d06889e02f676a3ca43c59a30d7098de201d2738ead0fd9263512c014420` |
| `replay.csv` | `90244268b3678bc1bdb5e69fb5c8367b2442c509c752caea7fe0ed68e61e4df9` |
| `pending.csv` | `149b8179ed0ae68ca219ea67f6e57134494883362c28ae20e03a4bad81091fb3` |

四站试点 14 条、全站批次 156 条与上一批逐条一致。166 条已核验，其中 78 条链接解析未发起 HTTP 请求，88 条使用本地 HTTP 响应。4 条仍受阻，ExHentai 在发送前要求登录，JMComic 仅宿主发出请求。另有 687 条未覆盖。两份 CSV 与上批逐字节一致。这些数字只反映签名插件回放范围。

## 默认构建与边界检查

- 重新构建默认 ARM64 Debug，确认 APK 仅含 arm64-v8a 原生库。Cargo 产物与 Gradle 去符号前的 JNI 库一致，APK 中的库与去符号产物一致。去符号前后 20 个分配到内存的 ELF 节内容均相同。
- 应用和网络模块 Debug Lint、Detekt 均为零问题。Rust 边界扫描自测和严格模式、工程统计、红线检查与 `git diff --check` 通过。
- 本轮设备测试仅在独立模拟器执行，完成后已关闭。未操作平板，未验证真机性能、锁屏或长时间后台行为，未构建或分发正式版。
