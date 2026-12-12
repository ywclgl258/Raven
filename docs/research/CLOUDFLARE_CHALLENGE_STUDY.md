# 网络验证挑战（Cloudflare）研究与 CosersLove 可行性报告

> 研究分支：`research/net-challenge-bypass`（worktree: `D:/Raven-cfresearch`）
> 结论日期：2026-12-12　基线提交：`8ce63138`
> 本文只做结论沉淀，**未修改任何生产代码**。

---

## 1. 三个开源项目的判定

| 项目 | 真实机制 | 可否直接复用 | 判定 |
|---|---|---|---|
| [onlyGuo/Cloudflare-Faker](https://github.com/onlyGuo/Cloudflare-Faker) | JVM 服务端 + Chrome 扩展，由扩展在**真实浏览器标签页**内完成质询后以同源 `fetch(credentials:include)` 回传结果；另附 `FuckCloudflare.java` 用 AWT `Robot` **按屏幕坐标找图点击**质询框 | 否 | 与 Raven 现有 `WebViewChallengeHtmlTransport` **架构同源**（浏览器内同源 fetch + JS bridge 回传），但实现依赖桌面 Chrome + 屏幕坐标点击 + GPL-3.0。**引入即 license 污染且能力倒退** |
| [sarperavci/CloudflareBypassForScraping](https://github.com/sarperavci/CloudflareBypassForScraping) | CDP 驱动 DrissionPage/Brave：`challenge.py` 轮询并在 iframe/closed shadow root 里**自动点击 Turnstile 复选框**；`turnstile.py` 用 `Fetch.fulfillRequest` 注入**只含 widget 的伪造页面**骗取 Turnstile token；`cookie_cache.py` 按 host 缓存 `cf_clearance`（TTL 29 分钟） | 概念可借鉴，代码不可移植（Python + 桌面 Chromium） | **自动点击 / 伪造验证页 = 主动绕过**，越过 Raven 明示边界（见 §4）。仅 cookie 缓存 TTL、DOM 稳定轮询两点值得对照 |
| [bright-cn/bypass-cloudflare](https://github.com/bright-cn/bypass-cloudflare) | 仓库**只有 README**，内容为代理/UA/CAPTCHA 服务的营销文章 | 否 | 无代码，不作为技术来源 |

**结论：三个项目都不应进入代码库。** 第二个项目的两个核心手法（自动点击 Turnstile、伪造 widget 页取 token）恰恰是 Raven 明确不做的部分；第一个项目是我们已有实现的桌面版。

---

## 2. CosersLove 防护面的实测真相

均以 `curl` 直连实测（**单一出口 IP，LAX 边缘节点，2026-12-12**）。本次多次出现 20–90 s 连接超时（`HTTP 000`），属本机到该边缘的网络抖动，**已从证据中剔除**；结论仅代表该网络条件下的观察：

| 端点 | 结果 | 关键响应 |
|---|---|---|
| `GET /`、`GET /page/2` | 200 | 页面内含 `__astro` 数据，图集链接与首图 `md.avif` 明文可解析 |
| `GET /album/{uuid}`、`/album/{uuid}/2` | **403** | `Cf-Mitigated: challenge`；body 为 `cType: 'precursor_interstitial'` 质询页；`Critical-CH: Sec-CH-UA-*` |
| 补齐全套 `Sec-CH-UA-*` 后再请求 | 仍 403 | 说明缺的不是客户端提示头，而是质询本身 |
| `GET /api/search.json?q=` | 200 | 无需验证 |
| `POST /api/reading/continue` | 400 / 401 / 403 三种 JSON 错误 | `invalid_origin`（缺 Origin）、`invalid_request`（缺 `locale`）、`challenge_required`（有来源但无质询态）。**应用层自校验三重**；`locale:zh` 在本机多次触发连接超时（HTTP 000），与站点行为无法区分，**不计为证据** |
| `GET /sitemap-index.xml` | 200 | 列出 `static/taxonomy/videos/albums/{zh,en,ja}-{0..3}.xml` 共 15 个子图 |
| `GET /sitemaps/albums/zh-0.xml` | 200，**未设防** | 每个图集除首页外还有 `/album/{uuid}/{n}` 分页 URL；**但 `<image:image>` 只出现在第 1 页块**（实测 1611 块中 38 块带图，全部 page1，pageN 带图数 0） |
| `GET img.coserslove.com/pic/{album}/{image}/{md,lg,xl}.avif` | **200，完全无验证** | 三档尺寸严格递增；**只要 `User-Agent` 非空**即返回真图，`python-requests`、`okhttp` 亦可；UA 为空时返回 1122×1402 的提示图（所有 id 同一 hash `C5558551…`） |

### 2.1 由此得到的两条硬事实

1. **图片 CDN 不是防线。** 详情页的 Cloudflare 挑战只保护"枚举"，不保护"取图"。图片 URL 一旦拿到，任何非空 UA 都能直取原图。
2. **sitemap 能给出「图集 → 页数 → 第 1 页图片 id」，且完全免验证。** 它把"翻页枚举"压缩成"对已知页数做有限探测"，但**仍不提供第 2 页起的图片 id**，因此不能单独取代详情页。

### 2.2 现有实现的真实表现

`CosersloveSitePlugin.loadGalleryDetail()` 需要 `/album/{uuid}` 的 HTML 才能拿到 `lastPage`、标题、作者、标签，再并发拉取各页 HTML + `/api/reading/continue`。在挑战态下：

- 首次：403 → `SiteException.Forbidden(isChallenge=true)` → 打开官方验证页；
- 验证后：`ChallengeSession`（仅 `cf_clearance` + WebView UA + `Sec-CH-UA`）注入 OkHttp 与 Coil，同源 `fetch` 兜底；
- 会话 30 分钟过期或被判失效即再次要求人工验证。

**痛点定位准确**：痛点不是"取不到图"，而是"每个新图集都要过一次真人验证"。

> 同类站点：声明 `CHALLENGE_VERIFICATION` 的还有 **FoamGirl、Hanime、JavMenu**（`sites/gallery/FoamGirlConfig.kt`、`sites/video/HanimeSitePlugin.kt`、`sites/video/JavMenuSitePlugin.kt`）。本次实测**只覆盖 CosersLove**，上述三站未验证，结论不得直接外推。

---

## 3. 与现有架构的对照

Raven 已有（无需从这三个项目学）：

- `core/network/ChallengeFallbackHttpClient.kt` — 原生失败后走浏览器同源通道，并按 `(siteId, origin)` 记忆偏好；
- `feature/settings/.../WebViewChallengeHtmlTransport.kt` — 共享验证 profile 的 WebView，同源 `fetch()` + `__ravenFetch` bridge，`expandDom` 展开"继续阅读"；
- `core/network/ChallengeBrowserHeaders.kt` — `User-Agent`/`Sec-CH-UA*` 移植；真正把 `cf_clearance` 注进 Cookie 头的是 `CrossHostCredentialGuardInterceptor.kt:74-94`（会剔除非 `cf_clearance` 的 cookie）；
- `ChallengeSession` — 只存 `cf_clearance`，30 分钟本地封顶，不进备份。

即：**"浏览器内完成质询 + 同源 fetch 回传"这一整套，我们已有的实现比 Cloudflare-Faker 更适合 Android。** 差异只在：仓库里没有自动点击、没有伪造 widget 页、没有按 host 缓存多站点 clearance——这些正是越界项。

---

## 4. 红线与边界

`WebViewChallengeHtmlTransport` 的注释写明：*"never saves, refreshes, solves or clicks a challenge"*。任何引入自动点击 Turnstile（bypasser 的 `click_turnstile`）或伪造验证页骗取 token（`turnstile.py` 的 `Fetch.fulfillRequest` 注入）的方案，都会把项目从"帮助用户完成验证"变成"代替用户绕过验证"，同时把 MIT/Apache 之外的 GPL 代码带入仓库。

**建议明确一条工程红线并写进 AGENTS.md 候选：** 挑战通道只允许"共享用户已验证的会话"，禁止自动点击、禁止伪造验证页、禁止服务端代解。

---

## 5. 可落地的改进（按性价比排序）

### P0 — 用 sitemap 把「每图集一次验证」降为「按需验证」

- **做法**：新增 `CosersloveSitemap`（纯 JVM，可单测）。启动/刷新时拉 `/sitemap-index.xml` → `sitemaps/albums/zh-0..3.xml`（实测 `zh-0` 部分样本已 ≥720 KB，完整体积未测到，须先测量再定缓存策略），建立 `albumId → {pageCount, firstPageImageIds, lastmod}` 索引。
- **收益上限要如实标注**：实测 `zh-0` 部分样本 1,611 个 `<url>` 块中只有 **38 块**带 `<image:image>`，且**全部是第 1 页块，pageN 块带图数为 0**。因此 sitemap 只能对**少数图集**提供第 1 页图片 id，绝大多数图集仍须打开详情页。它的确定价值是「页数 + lastmod + 图集全集清单」，**不是**免验证出图。
- **注意**：`robots.txt` 允许抓 sitemap、禁止 `/api/`。不要据 sitemap 宣称"完全免验证"。
- **工作量**：约 1 个文件 + 1 个测试；不改现有挑战通道。**但按实测覆盖率，收益低于最初预期，建议先只做「读取页数」这一项。**

### P1 — 守住"UA 不能为空"这一条

- 事实：`User-Agent` 为空时 CDN 返回 1122×1402 的提示图（HTTP 200，合法 avif，所有 id 同一 hash），任何非空 UA 都返回真图。这是**静默错误**：不 403，只显示一张提示图。
- 现有防线：`BrowserHeaders.applyUserAgent()` 与 `RavenImageLoaderFactory` 的 `setIfMissing("User-Agent", ...)` 都只在**缺失**时补 UA；若调用方显式传空字符串则不会被覆盖。**当前未发现真实触发路径**，属防御性加固。
- **做法**：补 1 条单测固定"空 UA 必须被替换为非空默认 UA"，不加运行时分支。

### P2 — 挑战会话的可观测性

- 现状：会话过期只表现为"又弹验证"。建议在设置页"站点安全验证会话"里显示 `updatedAt` 剩余时间与最近一次被判失效的站点，减少用户困惑。
- 参考 bypasser 的 `COOKIE_TTL_MINUTES=29`：与我们的 30 分钟封顶一致，无需调整。

### P3（不建议）— 详情页枚举并行化

- 现状 `PAGE_CONCURRENCY=3` 已合理；提高并发会增加被判风险，收益低。

---

## 6. 明确不做

1. 不引入自动点击 Turnstile / 伪造 widget 页 / 服务端代解（越界，且 GPL 污染）。
2. 不把 `cf_clearance` 做成跨站点共享池（违背 `ChallengeSession` 的 `issuingOrigin` 设计）。
3. 不对 `/api/reading/continue` 做逆向绕过（`invalid_origin` 是应用层校验，绕过等于伪造来源）。
4. 不基于 sitemap 的第 1 页图片数量推断全集页数（实测 pageN 块无 `<image:image>`）。

---

### 6.1 已实测的 sitemap 规模（部分）

| 子图 | 实测 |
|---|---|
| `zh-0.xml`（部分下载 283 KB） | 1,611 个 `<url>` 块、427 个不同图集、单图集最多 9 页、38 块含 `<image:image>`（**全部是第 1 页块**） |
| `static.xml` | 8.7 KB |
| `taxonomy.xml` | ≥ 785 KB |
| `videos.xml` | ≥ 251 KB |
| `en-0.xml` | ≥ 43 KB |

`zh-0` 全量在本次网络环境下 15 分钟未下完（边缘限速）。P0 的缓存体积必须按真实全量再定，**不要**按部分采样外推。

---

## 7. 待人工确认

- sitemap 共 15 个子图，完整下载 `zh-0` 在本次网络环境下未在 15 分钟内完成（边缘节点限速），**全集规模、各语言重复度、`en/ja` 是否与 `zh` 重合**未实测，P0 的缓存体积需按实测再定。
- 第 2 页起的图片 id 是否可由第 1 页推导（UUIDv5 不可推导，此前已确认），本次未再验证。
