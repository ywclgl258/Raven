# P3 验收索引（2026-12-21）

对应计划 [2026-12-21-raven-rust-core.md](../../plans/2026-12-21-raven-rust-core.md) 的 P3「Rust 实际联网，先打通拷贝双站」。本目录只放 P3 的证据，结论以各文件为准。

## 证据文件

| 文件 | 内容 |
| :--- | :--- |
| [controlled-server-scenarios.md](controlled-server-scenarios.md) | 受控服务端场景矩阵：跳转、跨主机跳转、跳转安全、延迟首字节、半截正文、重置连接、Range、缓存协商、流式上限、解压上限、代理路由与代理变更、证书校验、连接复用与代次、并发读取、未迁种类捕获 |
| [incremental-delivery.md](incremental-delivery.md) | 增量流式交付：后台原生读 + 宿主按需拉取的线格式、取消与调用超时预算、迁移前后判定 |
| [incremental-delivery-before.txt](incremental-delivery-before.txt) | 迁移前旧实现的失败依据（`ran=176 failed=3`） |
| [read-interruption-classification.md](read-interruption-classification.md) | 读取中断的分类规则与确定性故障注入；保留 P0 两次历史中断为「证据不足」 |
| [native-regression-network.txt](native-regression-network.txt) | 桌面原生回归的历史输出与逐用例归因（`ran=164`，P3 早期片段；本段的最新结果见 [incremental-delivery.md](incremental-delivery.md)） |
| [device-transport-controlled-run1.txt](device-transport-controlled-run1.txt) / [run2](device-transport-controlled-run2.txt) | 平板：传输受控场景（设备在线时采集） |
| [device-copy-controlled-run1.txt](device-copy-controlled-run1.txt) / [run2](device-copy-controlled-run2.txt) / [run3](device-copy-controlled-run3.txt) | 平板：拷贝双站版本对照受控场景 |
| [../20261222/transport-ownership-checklist.md](../20261222/transport-ownership-checklist.md) | 逐类传输归属核对表：16 类逐项给出「原生 / OkHttp / 不适用 / 未测」，含 WebView、第三方 SDK、后台预取的隐藏连接清点 |

## 已由原生读承担（桌面回归已证实）

- 连接池与网络代次隔离：网络或代理变更后旧代次客户端被丢弃，下一次读取重建 TLS 会话。
- 建连、TLS 与证书校验：证书被拒时报 `SSLException`，宿主归类为 TLS 错误；证书失败不重试。
- 代理协商：经系统 HTTP 代理取数，代理拥有目标域名解析；代理切换后另建隧道。
- 重定向：逐跳由原生发出，每跳重新判定代理、DNS 与凭据范围；跨域跳转不带凭据头，HTTP 降级不跟随，21 跳后停止。
- 解压、读超时、长度上限：解压后的正文同样受上限约束；超限时立刻停止，正文不会整份进入内存。
- 重试：仅连接级失败且允许重试时重试一次；已开始正文的读取与代理隧道失败都不重放。
- 缓存协商：条件请求由原生承接并原样返回验证头；可缓存的读仍归 OkHttp 缓存，原生不介入。
- 增量流式交付：原生读在后台线程分块下发，宿主按需拉取；响应头到达即可交出第一块正文，取消、调用超时与长度上限都在读取过程中判定。

## 仍未迁到原生（保持旧客户端，按计划归 P5/P6/P7）

IMAGE、MEDIA、Range、POST/写入、签名源、账号 epoch、隔离会话、凭据头请求、可缓存读、已存会话，以及更新通道、备份同步、投屏、局域网通信与登录验证页面。归属清单见 [docs/DATA_MEDIA_SECURITY.md](../../../../DATA_MEDIA_SECURITY.md) 的「原生传输归属现状」。

## 待补（依赖设备）

平板在写这份记录时离线（`adb devices` 为空），以下四项**已于 2026-12-22 设备在线后复跑通过**，
结果与原始输出见 [../20261222/device-evidence.md](../20261222/device-evidence.md)：

1. ~~`RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors`~~ ✅ `OK (1 test)`。
2. ~~`CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions`（`-e ravenCopyCompare controlled`）~~ ✅ `OK (1 test)`。
3. ~~`RustTransportAndroidTest#publicPageOpensANativeConnection`~~ ✅ `OK (1 test)`。
4. ~~拷贝双站真机实时对照~~ ✅ `LiveSiteTimingAndroidTest`（两站 H1/H2/D1/D2 全部 ok）、`comparePublicHome`（fixture 两站 equal、live 两站 populated/matched）、`LiveJourneyAndroidTest`（mangacopy 搜索→详情→章节→阅读 ok；copynovel 停在 detail catalog，未进入小说正文）。

复跑前先重建带原生库的调试包：

```powershell
.\gradlew.bat "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
adb -s <设备> install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s <设备> install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

## 未做与原因

- 增量交付已完成（见 [incremental-delivery.md](incremental-delivery.md)）：原生读放到后台线程并通过流句柄按需拉取，不做跨线程 JNI attach。仍待推进的是媒体、封面与下载链路的零整包消费——它们要把流直接喂给播放器或落盘，属于下一段。
- 2026-12-22 设备复跑：P3 四项已跑，见 [../20261222/device-evidence.md](../20261222/device-evidence.md)；未覆盖项（copynovel 小说正文、封面直连、目录逐页断言）在该文件第 2 节列出。
- 账号写入与请求体迁移归 P6/P7；图片与封面迁移需要先解决图片解包钩子与跨域凭据守卫在原生跳上的等价性，缺少设备验证前不扩大原生覆盖范围。