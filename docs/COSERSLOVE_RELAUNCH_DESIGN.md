# Raven（渡鸦）CosersLove 站点重启、一次验证全站读图与状态持久化设计方案

> **文档版本**：v2.1（2026-12-10 增补 §1.5 三处根因落地状态；v2 基于已基于 2026-12-05 实测响应头、Cloudflare `cf_clearance` 官方绑定机制、`RavenOkHttpPool` 代理/缓存架构与 `MainActivity` 回调链路全面重构）  
> **文档用途**：面向开发者与 AI 编码工具（Codex / AGY / Pi 等）的 `CosersLove`（`https://coserslove.com`）重启接入施工蓝图。  
> **配套文档**：[AGENTS.md](../AGENTS.md) · [SITE_PLUGIN_GUIDE.md](SITE_PLUGIN_GUIDE.md) · [全站审核与优化方案](archive/SITE_AUDIT_AND_OPTIMIZATION_PLAN.md)  
> **安全红线**：**绝不编写任何自动求解、点击或绕过 Cloudflare Turnstile / Managed Challenge / CAPTCHA / PoW 的脚本。** 本方案仅在用户于可见官方页面通过验证后，解决同指纹会话复用、自动捕获保存、自动重试闭环与加密持久化问题。

---

## 一、实测真相与问题重新定性

### 1.1 2026-12-05 上游路由与图床实测结果（无 Cookie / 无验证裸请求）

| 目标 URL | 实测状态码 | 关键响应头 | 架构含义 |
|---|---|---|---|
| `https://coserslove.com/` | `200 OK` | `cf-cache-status: HIT` | 首页命中边缘缓存，冷启动可直接渲染列表 |
| `https://coserslove.com/games` | `200 OK` | `cf-cache-status: DYNAMIC` | 发现精选页当前不触发验证 |
| `https://coserslove.com/page/2` | **`403 Forbidden`** | **`Cf-Mitigated: challenge`** | 分页列表受 Cloudflare Challenge 保护 |
| `https://coserslove.com/album/{uuid}` | **`403 Forbidden`** | **`Cf-Mitigated: challenge`** | **全部图集详情页受 Cloudflare Challenge 保护** |
| `https://coserslove.com/albums/with-video` | **`403 Forbidden`** | **`Cf-Mitigated: challenge`** | 含视频频道受保护 |
| `https://coserslove.com/categories` / `/cosers` / `/tags` | **`403 Forbidden`** | **`Cf-Mitigated: challenge`** | 全部目录页受保护 |
| `https://coserslove.com/search?q=test` | **`403 Forbidden`** | **`Cf-Mitigated: challenge`** | 站内搜索受保护 |
| `https://img.coserslove.com/pic/{album}/{img}/md.avif` | **`200 OK`** | `image/avif`, `max-age=31536000, immutable` | **图床当前无需 `cf_clearance` 直接放行** |
| `https://img.coserslove.com/pic/{album}/{img}/lg.avif` | **`200 OK`** | `image/avif`, `cf-cache-status: HIT` | 标准高清档，无需验证直接放行 |
| `https://img.coserslove.com/pic/{album}/{img}/xl.avif`（**无 Referer**） | **`200 OK`** | `image/avif`, `cf-cache-status: HIT` | 原图最高档，连 Referer 都不校验即直出 200 |
| `sm.avif` / `full.avif` / `orig.avif` / `md.webp` / `md.jpg` | `404 Not Found` | `cf-cache-status: MISS` | **全站图床实际仅 3 档：`md.avif` / `lg.avif` / `xl.avif`** |

> **关键发现（纠正旧文档误判）**：  
> `img.coserslove.com` 实测**本身不要求 `cf_clearance`**！真正 100% 拦路的是主站 `coserslove.com` 的 HTML 路由（`/album/{uuid}`、`/page/{n}`、`/search`、目录页）。  
> 之所以在浏览器中“验证一次后就能无需验证读取所有图片”，是因为：**浏览器验证一次 `coserslove.com` 后，后续访问所有 `/album/{uuid}` 拿到图片列表时，用的都是同一个 Chromium BoringSSL 网络栈 + `cf_clearance`（持续放行），而拿到列表后 `img.coserslove.com` 的 `md/lg/xl.avif` 直接 200 拉取！**

### 1.2 仓库中已完好保留的基建
- **策略 D1（全版本 AVIF 解码链）**：`AvifCoilDecoderFactory` + `AvifBitmapDecoder`（`libavif/dav1d`）已支持 API 24–36 封面与阅读器解码。
- **策略 C1 验证骨架**：`SiteCapability.CHALLENGE_VERIFICATION`、`ChallengeSession`、`SessionVault` 独立加密桶（不进备份）、`SiteAuthActivity(VerificationMode.CHALLENGE)`、设置页「站点安全验证会话」及 Browse / Reader 错误态直达入口。
- **历史代码**：完整保存在 `bf80fef2~1`（`CosersloveSitePlugin.kt` 524 行、`CosersloveParser.kt` 446 行、`CosersloveAlbumParser.kt` 356 行、`CosersloveSitePluginTest.kt` 493 行）。

### 1.3 为什么 Raven 退役前的 C1 方案体验断裂（4 处已定位根因）

1. **【核心协议根因】OkHttp（Conscrypt）与 WebView（Chromium BoringSSL）TLS/HTTP2 指纹（JA3/JA4）不一致**：
   - Cloudflare `cf_clearance` 绑定 **IP + User-Agent + TLS/H2 指纹（JA3/JA4）**，并受动态行为监控（Precursor）约束。
   - WebView 过检后提取的 `cf_clearance` 交给 OkHttp 请求 `https://coserslove.com/album/{uuid}` 时，即便 `User-Agent` 一致，OkHttp 与 Chromium 的 TLS 握手特征差异仍可导致 Cloudflare 直接拒收并继续返回 `403 + Cf-Mitigated: challenge`。
2. **【生命周期与有效期失配】Cloudflare 默认有效期 30 分钟 vs Raven 本地 24 小时且不自动失效**：
   - Cloudflare 默认 Challenge Passage 时间为 **30 分钟**（站长通常配置 15–45 分钟），而 `ChallengeSession.MAX_AGE_MS`（`SiteSessionStore.kt:29`）写死为 **24 小时**，且 `SiteHttpClient` 收到 `403 + cf-mitigated: challenge` 时**未自动清除过期的本地 `ChallengeSession`**，造成状态假“有效”。
3. **【交互闭环断裂】验证完成后原页不会自动重试**：
   - `app/src/main/kotlin/com/raven/app/MainActivity.kt:183-188` 用 fire-and-forget 的 `startMediaActivity(...)` 启动 `SiteAuthActivity`，且 `SiteSessionStore` **没有 `challengeEpochFlow(siteId)`**，导致用户验证完返回 Browse / Reader 后页面仍卡在旧的 403 错误页，必须再手动点“重试”。
4. **【验证页额外摩擦】**：
   - `SiteAuthNavigationClient.kt:83-90` 检测到 `cf_clearance` 后仍要求手动点击「保存验证状态」；
   - `SiteAuthBrowserData.kt:53-69` 每次打开/关闭验证页均 `purge()` 清空全部 Cookie 与 WebStorage，续期永远从冷态开始；
   - `SiteChallengeSupport.kt:29` + `SiteAuthWebPolicy.kt:52` 在验证页屏蔽 `img.coserslove.com`，导致用户在验证页看到图集时图片全裂；
   - **防御性预留**：若未来 `img.coserslove.com` 对冷图开启挑战，`BrowserHeaders.kt:369-377` 的 `sameOrigin(issuer, target)` 会拦截子域 `cf_clearance`，可通过可选 `allowMediaSubdomains` 作防御性放行预留。

### 1.4 关于“自动验证并保存状态”的明确边界

| 能力项 | 结论 | 说明 |
|---|---|---|
| **自动破解/点击/绕过 Cloudflare 人机挑战** | **严禁 / 不可做** | 违反工程与合规红线；与 `CospieSitePlugin`（站内确定性 `GET /age?next=/` 年龄声明端点，可 365 天后台静默重提交）存在本质区别。 |
| **非交互式挑战零点击自动保存并关闭** | **完全可行** | 当 Cloudflare 自动转圈 2–3 秒通过时，可见 WebView 自动检测到 `cf_clearance` 写入且脱离挑战 DOM，自动保存并关闭返回原页。 |
| **返回原页自动重试（`challengeEpochFlow`）** | **完全可行** | 新增响应式 `challengeEpochFlow(siteId)`，Browse / Reader 监听到验证完成立即自动重试失败请求，用户零二次点击。 |
| **跨重启状态持久化复用** | **完全可行** | 加密保存在 `SessionVault`（或同栈隔离 Profile），在 Cloudflare Challenge Passage 窗口内（典型 15–45 分钟，以服务端实际放行为准）重启 App 免重验，过期收到 403 challenge 时再懒失效。 |

### 1.5 2026-12-10 复核：根因与图集枚举的落地状态

| 缺口 | 复核证据 | 处理结果 |
|---|---|---|
| `ChallengeSession` 有效期 24 小时，与 Cloudflare 默认 30 分钟放行窗口不符，设置页会出现“假有效” | `SiteSessionStore.kt` 的 `MAX_AGE_MS` 为 `24h`；服务端 403 challenge 已由 `clearChallengeSessionIfUnchanged` 立即 CAS 清除 | 已收敛为 **30 分钟**（对齐 Cloudflare 默认 Challenge Passage），并补 `ChallengeSessionValidityTest` 覆盖 29 / 30 / 31 分钟边界 |
| 不支持 `MULTI_PROFILE` 的旧 WebView 上，`WebViewChallengeHtmlTransport` 直接返回 `null`，回退链路等于没有 | 可见验证页在无该特性时已降级为默认 `CookieManager`（`SiteAuthBrowserData.attach`），挑战态保持 warm | 回退传输同样降级为**共享默认 Cookie 存储**，不再整体失效；`purge` 仅清理隔离 Profile，避免误删其它站点登录态 |
| 图号能否由前几张推导 | **不能**：148/148 均为 UUID v5；对图集 / Coser / 站点域名派生 / 标准命名空间，配合序号、补零、扩展名、二进制、页号+序号、alt 文案、内容哈希、链式与两级命名空间共测试五万余组规则，零命中；前端 17 个 JS 包中无命名空间常量，页面也不暴露源站地址 | 不采用推算；必须按页 GET + 续读接口获取。若未来要推翻该结论，需要拿到服务端命名空间常量或源资源标识 |
| 图集 148 张的完整枚举 | 逐页实测：`/album/{uuid}/2` … `/10` 均可访问，`aria-label="Last page"` 给出共 10 页；每页 HTML 含 7–8 张，`POST /api/reading/continue`（body `{"albumId","page","locale"}`）返回该页剩余 8 张；10 页并集恰好 **148**（证据：`docs/verification/coserslove/album-7efee96a-images.json`） | **可完整枚举**：按页 GET + 逐页 POST 续读接口即可，不再依赖人工点“继续阅读 / 下一页”。App 侧需要浏览器上下文的 JSON 请求能力（该接口同样受 Cloudflare 保护）与图集分页拼接 |

---

## 二、方案选型对比（为什么兜底首选「HTML-Only 隔离 WebView 桥接」而非 Cronet）

经过对 `RavenOkHttpPool.kt:39-45` 的核实，OkHttp 池挂有应用内置 `SystemProxySelector` 与 `Ipv4FirstDns`。结合“**`img.coserslove.com` 读图本身 200 直出，仅主站几十 KB HTML 路由受 CF 挑战**”的实测事实，三种传输路线对比如下：

| 维度 | 方案 A：轻量 OkHttp 扩展（首选，需 Phase 0 验证） | 方案 B：HTML-Only 隔离 WebView 桥接（**推荐兜底**） | 方案 C：Cronet + `cronet-okhttp`（不推荐） |
|---|---|---|---|
| **触发条件** | Phase 0 证实 OkHttp 带 `cf_clearance` + `UA` + `Sec-CH-UA*` 访问 `/album/*` 返回 200 | Phase 0 证实 OkHttp 因 JA3/JA4 被拒 | 仅作为理论备选 |
| **APK 体积增量** | **0 B** | **0 B** | **+8 ~ 12 MiB**（无 GMS 机型需 Embedded Cronet） |
| **TLS/H2 指纹一致性** | 依赖 CF 不强绑 Conscrypt vs BoringSSL | **100% 同一 Chromium 进程、同一 BoringSSL、同一 CookieManager** | 与系统 WebView Chromium 版本仍可能存在偏差 |
| **图片拉取与下载性能** | OkHttp + Coil + `GalleryPageRepository` 原速 | **图片仍 100% 走 OkHttp + Coil + `GalleryPageRepository` 原速**（WebView 仅拉几十 KB HTML） | 绕过 `SystemProxySelector` 与 `Ipv4FirstDns` |
| **代理兼容性** | 100% 兼容系统 VPN 与 Raven 内置 `SystemProxySelector` | 兼容系统 VPN / 系统代理，HTTP(S) 应用代理可通过 `WebViewFeature.PROXY_OVERRIDE` 同步；SOCKS5 需提示走系统 VPN | **不走 `SystemProxySelector`**，应用内代理会失效且造成 IP 分裂 |
| **维护复杂度** | 极低 | 低（复用现有 `WebViewFeature.MULTI_PROFILE`，仅负责读 HTML 字符串） | 高（独立 native `.so`、R8 规则、代理割裂） |

---

## 三、分阶段施工方案

### Phase 0：10 分钟真机前置探针（决定走方案 A 还是方案 B）

在改任何正式架构前，先在本地测试分支验证 `coserslove.com` 当前 Cloudflare 是否对 OkHttp 放行：
1. 在 `SiteAuthVerification.kt` 额外读取 `navigator.userAgentData` 的 `Sec-CH-UA*` 头并随 `ChallengeSession` 落盘；在 `BrowserHeaders.kt` 将其附到同源的 `coserslove.com` 请求上；
2. 真机打开 `SiteAuthActivity(CHALLENGE)` 访问 `https://coserslove.com/album/<uuid>` 完成一次人工验证；
3. 立刻用 Raven 的 OkHttp `pageClient`（相同 IP/代理下）连续请求：
   - `GET https://coserslove.com/album/<uuid>`
   - `GET https://coserslove.com/page/2`
   - `GET https://coserslove.com/album/<另一uuid>`
   - `GET https://coserslove.com/categories`
4. **决策分支**：
   - **全部 `200 OK`** → 锁定 **方案 A（轻量 OkHttp 扩展）**，跳过方案 B；
   - **任一页仍返 `403 + Cf-Mitigated: challenge`** → 证实 Cloudflare 强校验 JA3/JA4，锁定 **方案 B（HTML-Only 隔离 WebView 桥接）**。

---

### Phase 1：传输层与会话契约升级（`:core:site-spi` / `:core:security` / `:core:network`）

> **红线提醒（`check-redlines.ps1:207-214`）**：`:core:network` 内**严禁出现 `SiteId.COSERSLOVE` 或 `"coserslove"` 字面量**！所有行为必须完全由 `SiteCapability` / `SiteDescriptor` 驱动。

#### 1.1 `SiteSessionStore` 响应式挑战纪元与 `ChallengeSession` 扩展
- **文件**：`core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteSessionStore.kt`、`core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt`
- **改动**：
  1. 在 `SiteSessionStore` 增加响应式通知（参照 `authEpoch` / `authEpochFlow`）：
     - `fun challengeEpoch(siteId: SiteId): Long = 0L`
     - `fun challengeEpochFlow(siteId: SiteId): Flow<Long>`（`saveChallengeSession` / `clearChallengeSession` 时单调递增并广播）；
     - `fun clearChallengeSessionIfUnchanged(siteId: SiteId, expectedUpdatedAt: Long): Boolean`（CAS 清除，防止并发 403 误删用户刚保存的新会话）。
  2. 扩展 `ChallengeSession` 可选字段（全部带默认值保持既有加密记录兼容，且**永不进入导出备份**）：
     - `secChUa: String? = null`、`secChUaMobile: String? = null`、`secChUaPlatform: String? = null`；
     - `allowMediaSubdomains: Boolean = false`（防御性预留，默认 `false` 保持 `JavMenu` 严格同源不变）。
  3. **自动懒失效**：当 `SiteHttpClient` 收到 `403/503 + cf-mitigated: challenge` 且本次请求确实携带了某份 `ChallengeSession(updatedAt = t)` 时，调用 `clearChallengeSessionIfUnchanged(siteId, t)`，避免设置页长期显示虚假的“有效验证状态”。

#### 1.2 `CrossHostCredentialGuardInterceptor` 增强（方案 A 必做，方案 B 可选防御）
- **文件**：`core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt`
- **改动**：
  - 当 `clearance != null` 时，除注入 `Cookie: cf_clearance=...` 与 `User-Agent` 外，同步注入 `secChUa` / `secChUaMobile` / `secChUaPlatform`（若有）；
  - 当 `session.allowMediaSubdomains == true` 时，放宽 `challengeFor` 判定为：`sameOrigin(issuer, target) || (isSameRegistrableDomain(issuer.host, target.host) && descriptor.matchesMediaHost(target.host))`（仍严格禁止 `Authorization`/账号 `Cookie`/`PROBE`/`ISOLATED`/跨重定向透传）；
  - 在 `ChallengePassthroughTest.kt` 补充 `allowMediaSubdomains = true/false`、同 eTLD+1 白名单子域与异域拒绝、账号 Cookie 零泄露单测。

#### 1.3 【仅当 Phase 0 证实 JA3/JA4 强绑定时启用】方案 B — HTML-Only 隔离 WebView 桥接
- **核心设计原则**：
  - **严格限定职责**：仅用于声明 `SiteCapability.CHALLENGE_VERIFICATION` 且启用 `SiteNetworkProfile.useBrowserChallengeHtml = true` 的站点执行 `SiteRequestKind.PAGE` 的同源 `GET` HTML 拉取；**所有 `IMAGE`/`MEDIA`（包括 `img.coserslove.com` 全部 `.avif`）100% 继续走原生 `RavenOkHttpPool.imageClient` + Coil + `GalleryPageRepository`**！
  - **共享同一隔离 Profile**：与 `SiteAuthActivity(VerificationMode.CHALLENGE)` 共享独立 WebView Multi-Profile（`raven_site_challenge`，AndroidX `WebViewFeature.MULTI_PROFILE`，旧系统降级单实例隔离），在 `SiteHttpClient` 中由只读 `ChallengeHtmlTransport` 接口实现：
    1. 在受控同源页上下文通过 `fetch(url, { credentials: 'include' })`（或同源受限 `WebView` 加载）获取 HTTP 状态码、响应头 `cf-mitigated` 与 HTML 文本，**全程走与过检页 100% 一致的 Chromium BoringSSL TLS/H2 栈与 `CookieManager`**；
    2. **绝不自动求解/点击任何验证**：若返回 `403/503` 或 `cf-mitigated: challenge` 或 challenge HTML，立刻向业务层抛出 `SiteException.Forbidden(isChallenge = true)`，由用户点击（或进入）可见 `SiteAuthActivity` 完成人工过检；
    3. **代理一致性守护**：若用户在 Raven 设置了应用内 HTTP/HTTPS 代理且设备支持 `WebViewFeature.PROXY_OVERRIDE`，通过 `ProxyController` 同步到挑战 WebView；若检测到应用内配置了 SOCKS5 代理，明确提示用户开启系统 VPN 以保证 IP 一致；
    4. **资源与生命周期约束**：主线程懒创建单个无 UI 的轻量 `WebView`（禁媒体自动播放、禁文件访问、禁第三方 Cookie、遵循 `SiteChallengePolicy` 同源白名单 + `onReceivedSslError` 无条件 `cancel()`），空闲 3 分钟自动销毁释放内存（底层 Profile Cookie 持久化保留在磁盘，下次冷拉直接热复用），用户在设置页点「清除安全验证状态」时彻底 `deleteBrowsingData`。

---

### Phase 2：验证页自动化交互、防风暴与自动重试闭环（`:feature:settings/auth` / `:feature:browse` / `:feature:reader`）

1. **验证页放行同 eTLD+1 图床只读显示**（`SiteChallengeSupport.kt` & `SiteAuthWebPolicy.kt`）：
   - 仅将与 `allowedHosts` 同 eTLD+1 的 `mediaDomains`（`img.coserslove.com`）以只读 `GET`/`HEAD` 加入 `allowsResource` 和 CSP `img-src`，保持 `script-src`/`frame-src`/`form-action` 原严格边界不变，消除验证页图集全裂图问题。
2. **非交互式挑战零点击自动保存并退出**（`SiteAuthNavigationClient.kt` & `SiteAuthVerification.kt`）：
   - 在 `VerificationMode.CHALLENGE` 的 `onPageFinished` 中，若 `!challengeLoadFailed`、命中主帧白名单、检测到非空 `cf_clearance`、且轻量只读 JS 检测页面已脱离挑战态（标题不含 `Just a moment`/`Checking your browser` 且无 `#challenge-form`/`#turnstile-wrapper`），则同步读取 `navigator.userAgentData` 构造 `Sec-CH-UA*`，防抖 `300ms` 复核 `cf_clearance` 稳定后**自动调用 `completeChallenge()` 加密写入 `SessionVault`（触发 `challengeEpochFlow` 递增）并自动 `finish()`**；
   - 保留顶部「保存验证状态」按钮作手工兜底。
3. **验证页隔离 Profile 保温**（`SiteAuthBrowserData.kt`）：
   - 账号登录（`VerificationMode.LOGIN`）保持退出即全清 `raven_site_auth` 不变；
   - 挑战模式（`VerificationMode.CHALLENGE`）改用独立 Profile `raven_site_challenge`，不在打开/退出时无条件清空，仅在点击「重新验证」或设置页「清除安全验证状态」时显式 `purge()`，显著提升 30 分钟过期后的无感续期成功率。
4. **验证完成自动重试 + Single-Flight 防风暴**（`:feature:browse` / `:feature:reader`）：
   - Browse（首页/发现/分区/目录/单站搜索）与 Reader（图集详情/阅读页）在处于 `challengeRequired == true` 错误态时订阅 `sessionStore.challengeEpochFlow(siteId)`：一旦收到新 epoch，**立刻自动重新加载当前失败页面**，彻底消除 `MainActivity.launchChallengeVerification` 返回后停留在旧报错页的问题；
   - 同站点并发请求同时收到 `Forbidden(isChallenge = true)` 时，以单一错误态与单一「打开安全验证」按钮聚合展示，防止重复唤起。

---

### Phase 3：符合 250 行红线的 `CosersloveSitePlugin` 重构与全仓库注册

退役前旧版（`bf80fef2~1`）包含 3 个超 250 行文件（524 / 446 / 356 行）与 5 处超 3 分支 `when`。重启时**禁止原样恢复旧大文件，也禁止新增任何 `config/redlines-baseline.json` 条目**，直接拆分为 5 个 ≤250 行的内聚文件：

| 目标文件（`sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/`） | 行数上限 | 职责与优化要点 |
|---|---:|---|
| `CosersloveDescriptor.kt` | ≤100 行 | `DESCRIPTOR`（`SiteId.COSERSLOVE`、`defaultHost = "coserslove.com"`、`mediaDomains = setOf("img.coserslove.com")`、声明 `ORIGINAL_IMAGES` + `CHALLENGE_VERIFICATION`）及只读 `Map` 路由/标题表（消除旧 6–7 分支 `when`） |
| `CosersloveSitePlugin.kt` | ≤220 行 | 实现 `SitePlugin`、`FeedSource`、`GallerySource`、`SearchSource`、`DirectorySource`，委托 `CosersloveLinkResolver`；全站请求保持 `allowCookies = false`（防止 `SiteCookieJar` 干扰 `cf_clearance`）；显式映射 403/503/200 挑战为 `Forbidden(isChallenge = true)` |
| `CosersloveListingParser.kt` | ≤200 行 | `div.masonry-grid article.masonry-item` 卡片、`nav[aria-label="Pagination"]` 分页、`/cosers`/`/categories`/`/tags` 目录（表驱动替代原 4 分支 `when`） |
| `CosersloveAlbumParser.kt` | ≤220 行 | `/album/{uuid}` 严格 `/pic/{albumUuid}/{imgUuid}/{variant}.avif` 隔离本图集与相关推荐；**精准适配实测 3 档变体**（`md` 封面 / `lg` 标准阅读图 / `xl` 原图，用静态 `VARIANT_RANK_MAP` 替代原 6 分支 `when`） |
| `CosersloveLinkResolver.kt` | ≤140 行 | 兼容 `http://` 自动升级 `https://`，覆盖 `/album/{uuid}`、`/page/{n}`、`/albums/with-video`、`/games`、`/category/{slug}`、`/tag/{slug}`、`/coser/{uuid}`、`/search?q=` 及目录深链 |

#### 全仓库必改联动清单（对照 `bf80fef2` 逆向核对，缺一不可）
1. **`:core:model`**：`SiteModels.kt` 将 `RETIRED_COSERSLOVE` 迁回 `val COSERSLOVE = SiteId("coserslove")`，加入 `PHOTO_SITES` 与 `ALL_LIVE`（在线站 `33 → 34`），从 `RETIRED_HOSTS` 移除（既有片库与离线下载因 `SiteId("coserslove")` 一致无缝恢复在线关联）；更新 `SiteModelsTest.kt`。
2. **`scripts/check-redlines.ps1`**：在 `L110` `$liveSiteIdPattern` 补回 `COSERSLOVE`，在 `L111` `$liveSiteDomainLiteralPattern` 补回 `coserslove\.`，确保 `:core:network` 零硬编码红线继续覆盖 `CosersLove`；**不修改 `config/redlines-baseline.json`**（所有新增文件 ≤250 行）。
3. **`:sites:gallery`**：在 `GallerySitesModule.kt` 绑定 `CosersloveSitePlugin`；恢复并精简 `CosersloveSitePluginTest.kt`（补 `md/lg/xl.avif` 3 档变体、`http://` 链接、200/403/503 挑战识别、跨图集 UUID 隔离测试）；在 `GallerySitesPluginsTest.kt` 纳入全部 `Coserslove*` 到 ICU 正则守卫并恢复 `img.coserslove.com` 归属断言。
4. **`:app` & `:core:security`**：更新 `AppDiGraphTest.kt`（34 站注册与深链解析）、`StartupDefaultSiteTest.kt`、`BackupValidatorTest.kt`（退役样本改用 `RETIRED_KBJ`/`RETIRED_VOMIC`）、`ChallengeSessionVaultTest.kt`、`SiteChallengePolicyTest.kt`。
5. **`tools/site-canary` & 文档**：更新 `tools/site-canary/alerts.py`、`CanaryRunnerTest.kt`、`docs/SITE_PLUGIN_GUIDE.md`、`docs/SITE_CHANNELS.md`、`docs/ARCHITECTURE.md`、`README.md`。

---

## 四、验收清单（Definition of Done）

### 4.1 自动化测试门禁
```powershell
# 1. 模型、SPI、安全、网络与验证策略单测
.\gradlew.bat :core:model:test :core:site-spi:test :core:security:testDebugUnitTest :core:network:testDebugUnitTest :feature:settings:testDebugUnitTest --no-daemon

# 2. 写真插件、Browse/Reader 自动重试与 App DI 回归
.\gradlew.bat :sites:gallery:test :feature:browse:testDebugUnitTest :feature:reader:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugKotlin --no-daemon

# 3. 仓库静态红线检查（零违规、零新增基线债务）
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\check-redlines.ps1
```

### 4.2 真机端到端手工验收（缺一不可）
1. **一次验证全站读图与自动重试**：冷启动进入 `CosersLove` 首页（直接 200 显示）→ 点开任意图集触发 403 challenge → 点「打开安全验证」→ 通过 Cloudflare 校验后验证页**自动保存并关闭** → 原图集详情页**自动重试加载成功**，且连续打开另外 3 个图集、翻页 `/page/2`、搜索与全部 `md/lg/xl.avif` 图页均无需再次验证。
2. **跨重启持久化**：在 Cloudflare 有效窗口内（测试间隔 2 分钟）强杀 App 重启，直接打开 `CosersLove` 任意新图集，不弹出验证页直接加载成功。
3. **过期懒失效与续期**：在设置页点击「清除安全验证状态」（或等待服务端会话过期）后再次打开图集，确认准确提示验证、无假有效状态、重新过检后立即自动恢复。
4. **离线下载与 AVIF 兼容**：整本下载图集确认 `GalleryPageRepository` 顺利落盘全部 `.avif`（且 API 24–30 软解正常），断网离线可读。
5. **安全与代理核对**：核对 `img.coserslove.com` 与 `coserslove.com` 请求零账号凭据泄露；分别在系统 VPN 与 Raven 应用代理场景核对行为符合文档说明。
