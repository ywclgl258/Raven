# HTTP 重定向与缓存切换验证

2026-12-28 在默认 Android 客户端将 3xx 处理、媒体直链查询资格交给 [Rust 操作 656](../../../../rust/raven-parsers/crates/raven-core/src/network/http_redirect.rs)，将缓存读取交给[操作 623](../../../../rust/raven-parsers/crates/raven-core/src/network/http_cache.rs)。保留现有缓存格式、站点包和凭据边界。

## 客户端验证

| 范围 | 结果 |
|---|---|
| [网络契约](../../../../core/network/src/test/kotlin/com/raven/app/core/network/RavenHttpRedirectTest.kt) | 切换前后同组各 76 项通过，含 6 项新增用例。覆盖跳转方法和请求体、凭据清理、图片限制、缓存过期与仅读缓存未命中等情形 |
| Rust 与 JVM | `rust/raven-parsers` 工作区全特性 849 项通过，`:core:network:testDebugUnitTest` 全模块 227 项通过 |
| [打包后的 JNI](../../../../app/src/androidTest/kotlin/com/raven/app/RustTransportAndroidTest.kt) | API 34 x86_64 上单跑 `redirectAndCacheRevalidationUseThePackagedCore` 通过。回环 HTTP 服务共收到 3 次请求。POST 收到 303 后改发无请求体的 GET，仅读缓存没有请求，带 ETag 的条件请求收到 304 后复用原正文 |
| 默认 ARM64 Debug | APK 内仅有 arm64-v8a 版 `libraven_parsers.so`，20 个有文件内容的可加载区段与 Cargo 产物逐段一致。App、网络模块 Lint 及 Detekt 均无发现。未在 ARM64 平板上安装或运行应用 |

## 额外请求来自哪里

[四站回放](../../../../app/src/androidTest/kotlin/com/raven/app/SignedUpdateReplay.kt)在本地 HTTP 适配器中按路径计数。探测请求必须使用隔离会话、禁用 Cookie 和自动跳转，且不能携带 Authorization 或 Cookie 头。`ravenDiscoveryCounts` 按基础包、工作进程、宿主的顺序记录每方的镜像和版本请求数。[14 项明细](discovery.csv)中的其他请求数由各方总数减去两类探测得到。

| 10 项正常读取 | 其他请求 | 镜像发现 | 版本查询 | 合计 |
|---|---:|---:|---:|---:|
| 基础包对照 | 14 | 2 | 2 | 18 |
| 更新后工作进程 | 14 | 6 | 6 | 26 |
| 更新后宿主 | 0 | 0 | 0 | 0 |

拷贝漫画首页两页合为一个样本，另有拷贝漫画搜索、图集和拷贝小说详情。这四项各多一次镜像发现和一次版本查询。[配置刷新](../../../../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/CopyAppProtocol.kt)在同一实例上间隔 10 分钟，基础包可复用实例，[工作进程](../../../../tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/SiteWorker.kt)每次调用都会重新创建插件。另 4 项搜索 503 中，基础包、工作进程、回退宿主各发出 15 次请求，均无配置探测。切换前后逐项计数相同。本轮保留这 8 次探测，未放宽隔离请求的缓存权限。离线计数无法推断线上时延。

## 签名回放与复核

在关闭外网的 API 34 x86_64 模拟器上沿用[上一批的回放方法和 v3 r13 索引](../20261228-routing/verification.md)。两个宿主均为 1.2.6-debug / 63。先用上一批宿主加计数测试包重跑四站，再用当前宿主重跑四站和全站。后一次测试包另含新增 JNI 用例。全站对照沿用上一批保存的原始结果。回放使用本地夹具，实际 HTTP 链路由上面的回环服务另测。

| 输入或输出 | SHA-256 |
|---|---|
| 上一批 x86_64 Debug APK | `0a826985ea65b381792725f6cb24574fa6ae0483a1aaa4e909c0f2227b094b5a` |
| 本批 x86_64 Debug APK | `b286a888e49445f7951190a24c127931357ec23c9f9a866afda5e92f2c43ecb7` |
| v3 r13 索引 | `32c0d06889e02f676a3ca43c59a30d7098de201d2738ead0fd9263512c014420` |
| 两批 replay.csv | `90244268b3678bc1bdb5e69fb5c8367b2442c509c752caea7fe0ed68e61e4df9` |
| 两批 pending.csv | `149b8179ed0ae68ca219ea67f6e57134494883362c28ae20e03a4bad81091fb3` |

[记录脚本](../../../../scripts/record-site-replay.py)验证两种运行方法均正常结束。按站点、能力、场景和入口比对[上一批明细](../20261228-routing/routes.csv)，四站 14 条、全站 156 条均相符，包含 88 项已核验读取的三方请求数与 78 项链接解析。共 166 项已核验，另有 687 项未覆盖。

4 项受阻保持原判。ExHentai 两项在发请求前要求认证。JMComic 两项由宿主收到 429 或 503，工作进程请求为零，无法验证其出错行为。
