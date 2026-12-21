# P2 真机端插件独立更新实测证据 · 2026-12-21

## 设备与包

- 设备：`192.168.0.104:43593`，arm64-v8a，API 37，平板（1880×3008）。
- 应用：`com.raven.app.debug`，带 Rust 基础包的 Debug 构建（`-Praven.rustPlugins=true -Praven.testInstalledBase=true`），未触碰正式包 `com.raven.app`。
- 站点包：`worker.dex`（5,702,532 字节）、`mangacopy.dex`（157,636）、`copynovel.dex`（89,668）、`hanime1.dex`（114,172），来自 `tools/site-canary/build/site-plugins`；三个站点 DEX 摘要与基础包索引 `site-base-index.json` 完全一致。
- 包由 `run-as com.raven.app.debug` 放进应用私有目录 `files/raven-update`，未改任何线上目录。

## 测试做了什么

`app/src/androidTest/kotlin/com/raven/app/SiteCatalogUpdateAndroidTest.kt`，类 `SiteCatalogUpdateAndroidTest`（`@Test deviceSwitchesToTheUpdatedPackageAndRollsBack`）：

1. 在设备内起本地 `MockWebServer` 签名通道，清单 RSA 密钥与独立代码签名密钥都由测试现场生成，服务清单 / 签名 / 真实 DEX 包。
2. 用真实 `SiteBootstrap` 提供的基础包插件与真实 `IsolatedSiteRunner` / `PublicSitePlugin` 构造 `SiteCatalogSyncer`，指向该本地通道。
3. 逐项断言：
   - 仅基础包：`sources[mangacopy].origin == base`。
   - 签名通道刷新后：三个站点切到 `update`，版本 99、引擎 `kotlin-dex`、摘要等于真实 DEX 摘要；`registry.get(mangacopy)` 的实现是 `PublicSitePlugin`（在隔离工作进程里跑，不是宿主进程）。
   - 篡改包：通道宣称新摘要但返回被改动的字节，刷新失败；三个站点版本仍为 99、来源仍为 `update`（切换原子，无半套状态）。
   - 不兼容主机（`minHostVersion` 999999）的更新被拒，站点保持上一次可信解析（版本 99、来源 `update`）。
   - 进程重启：新建 `SiteRegistry` 与新的 `SiteCatalogSyncer` 只调用 `restore()`，版本 99 与来源 `update` 保持不变。

## 结果

- 仪器测试 `OK (1 test)`，`INSTRUMENTATION_CODE: -1`，0 失败。原始输出：[device-update-test.txt](device-update-test.txt)。
- 进度标记（logcat `RavenUpdate`）：base package loaded → base state verified → refresh finished → switch verified → tamper verified → host gate verified → restart verified，见 [device-update-progress.txt](device-update-progress.txt)。

## 必须说清的边界

- **密钥是测试密钥**：签名通道用测试现场生成的 RSA 密钥对，生产公钥与线上目录未参与。该测试证明的是通道校验、原子切换与回滚逻辑在真机上成立，不等于发布了新站点包。
- **版本号 99/100/101 是测试值**：不是真实发布版本。
- **「重新安装前」**：本次是在已安装应用的调试构建上运行，未重装 APK 即完成切换；但测试安装的测试 APK 与目标 APK 是当前构建产物。
- **未覆盖**：真实线上通道（GitHub/VPS）与真实生产签名密钥的端到端；规则包路径（本次用代码包 DEX）；弱网/断网中途后的续传；投屏、离线等其它链路。
