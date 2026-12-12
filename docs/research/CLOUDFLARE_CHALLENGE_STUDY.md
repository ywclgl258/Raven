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

- **做法**：新增 `CosersloveSitemap`（纯 JVM，可单测）。启动/刷新时拉 `/sitemap-index.xml` → `sitemaps/albums/zh-0..3.xml`（**实测 `zh-0` 全量 1.34 MB**，其余 14 个子图体积待测），建立 `albumId → {pageCount, firstPageImageIds, lastmod}` 索引。
- **收益（已按全量复核）**：`zh-0` 全量 7,433 块 / 2,018 图集，sitemap **免验证给出全集清单 + 每图集精确页数 + lastmod**；仅 **10.41%**（210/2,018）的图集能白拿 page1 的 6–7 张图，分页块 0 覆盖。因此它的价值是「免验证枚举」，**不是**「免验证出图」。详见 §6.1。
- **注意**：`robots.txt` 允许抓 sitemap、禁止 `/api/`。不要据 sitemap 宣称"完全免验证"。
- **工作量**：约 1 个文件 + 1 个测试；不改现有挑战通道。**建议先只做「全集清单 + 页数」，图片叠加另议。**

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

### 6.1 zh-0 全量实测（已复核，推翻此前的部分样本结论）

**数据来源**：`https://coserslove.com/sitemaps/albums/zh-0.xml` 全量下载 **1,341,375 字节**，尾部 `</urlset>` 完整，下载耗时 137 s（exit 0）。统计用 `System.Xml.XmlDocument` + `sm:`/`image:` 命名空间解析，并与独立正则交叉校验，**两种方法结果完全一致**。

| 指标 | 数值 |
|---|---|
| `<url>` 块总数 | **7,433** |
| 图集首页块（page1） | **2,018** |
| 分页块（`/album/{uuid}/{n}`） | **5,415** |
| 不同图集数 | **2,018**（与 page1 块数一致） |
| 带 `<image:image>` 的块 | **210** |
| 其中 page1 块 | **210**（100%） |
| 其中分页块 | **0** |
| `<image:loc>` 总数 | **1,468** |
| 每块图片数 | 7 张 × 208 块 + 6 张 × 2 块 |
| **page1 带图率** | **210 / 2,018 = 10.41%** |
| **全体带图率** | **210 / 7,433 = 2.83%** |

#### 需要更正的历史结论

此前报告写的「1,611 块中 38 块带图」是**在 283 KB 截断样本上统计的**，样本量仅占全量 21%，**该数字作废**。全量后同一比率的分子分母都变了：38/1,611 → **210/2,018（page1）**。

#### 带图块的真实规律（已排除三个假设）

| 假设 | 结论 |
|---|---|
| 是否为「连续前缀段」 | **否**。带图块分散在 page1 第 12～1985 位，前缀长度 0 |
| 是否「只有单页图集带图」 | **否**。单页图集 242 个中仅 30 个带图；多页图集 1,776 个中有 180 个带图，错配 392 处 |
| 是否「早期图集才带图」 | **否**。按 `lastmod < 2026-01-01` 切分，早期 73/879（8.3%）、近期 137/1139（12.0%），近期反而更高 |

**实际特征**：带图块**只出现在 page1、从不出现在分页块**（0/5,415），且每块固定 6–7 张。抽查 6 个带图块的图片 URL，**全部 HTTP 200 且尺寸各异（12 KB～111 KB），不是占位图**，说明这批图片真实有效。

#### zh-1 交叉验证（独立子图复现同一规律）

| 指标 | zh-0 | zh-1 |
|---|---|---|
| `<url>` 块 | 7,433 | 7,255 |
| page1 块（=图集数） | 2,018 | 1,964 |
| 分页块 | 5,415 | 5,291 |
| 带图块 | 210 | 222 |
| 带图块中分页块 | **0** | **0** |
| `<image:loc>` | 1,468 | 1,545 |
| **page1 带图率** | **10.41%** | **11.30%** |

两个独立子图给出同一结论：**带图块只存在于 page1，分页块覆盖恒为 0**；每图集 `image:loc` 均为 6–7 张（`<image:image>` 内只允许一个 `<image:loc>`，故二者计数相等）。zh-1 中另有 1 块仅 1 张、1 块 5 张、1 块 6 张，属正常尾部差异。

#### zh-0..3 全量汇总（四个子图全部下载完成）

| 子图 | 字节 | `<url>` | page1（图集） | 分页块 | 带图块 | 带图分页块 | `<image:loc>` | page1 带图率 |
|---|---|---|---|---|---|---|---|---|
| zh-0 | 1,341,375 | 7,433 | 2,018 | 5,415 | 210 | **0** | 1,468 | 10.41% |
| zh-1 | 1,327,998 | 7,255 | 1,964 | 5,291 | 222 | **0** | 1,545 | 11.30% |
| zh-2 | 1,332,340 | 7,136 | 2,009 | 5,127 | 240 | **0** | 1,677 | 11.95% |
| zh-3 | 1,395,037 | 7,437 | 2,036 | 5,401 | 256 | **0** | 1,786 | 12.57% |
| **合计** | **5.40 MB** | **29,261** | **8,027** | **21,234** | **928** | **0** | **6,476** | **11.56%** |

四个子图独立复现同一规律，结论稳固：

1. **分页块覆盖恒为 0**（0 / 21,234）。sitemap 从不给出第 2 页起的图片 id。
2. **page1 带图率稳定在 10.41%～12.57%，无时间漂移**，合计 **11.56%**。
3. 每带图块约 7 张（6,476 / 928 ≈ 6.98）。
4. 中文语言共 **8,027 个图集**；`en/ja` 尚未统计。

#### 语言镜像关系与去重后总量（本轮核心）

**关键发现：`en/*` 与 `ja/*` 是 `zh/*` 的纯语言镜像，不是独立图集。**

- 子图 URL 带语言前缀：`https://coserslove.com/en/album/{uuid}`、`/ja/album/{uuid}`；`zh` 无前缀。
- **字节级同一性验证**：把 `en-*` 中的 `coserslove.com/en/` 替换为 `coserslove.com/` 后，与同序号的 `zh-*` 做 SHA-256 比对，**逐字节完全相同**（长度亦相同）。

| 对比 | zh 字节 | en/ja 字节 | 归一化后长度 | SHA-256 相同 |
|---|---|---|---|---|
| zh-0 vs en-0 | 1,341,375 | 1,363,674 | 1,341,375 | **是** |
| zh-1 vs en-1 | 1,327,998 | 1,349,763 | 1,327,998 | **是** |
| zh-2 vs en-2 | 1,332,340 | 1,353,748 | 1,332,340 | **是** |
| zh-3 vs en-3 | 1,395,037 | 1,417,348 | 1,395,037 | **是** |
| zh-0 vs ja-0 | 1,341,375 | 1,363,674 | 1,341,375 | **是** |
| zh-3 vs ja-3 | 1,395,037 | 1,417,348 | 1,395,037 | **是** |

首尾图集 UUID 亦相同（zh-0 首个 = en-0 首个 = ja-0 首个 = `000582c2-bda7-4648-a476-c9c8d6393850`）。

**内容一致性**（zh-0 vs en-0）：page1 块均为 2,018；`lastmod` 去重后均为 1,710 个；`<image:loc>` 均为 1,468 条且**逐条相同（diff = 0）**。

#### 去重后总量

| 层级 | 数量 | 依据 |
|---|---|---|
| 单语言（zh）图集 | **8,027** | zh-0..3 全量，内部两两重叠为 0 |
| 三语言原始相加 | 24,081 | 8,027 × 3 |
| **去重后唯一图集** | **8,027** | en/ja 与 zh 逐字节相同，去重率 **66.7%** |
| 唯一图片 id（page1 可见） | **6,476** | 928 带图块 × 约 7 张 |
| 唯一分页块 | **21,234** | 均无图片条目 |

**对 P0 的决定性影响**：只需索引一种语言。**索引体积从「15 个子图约 20 MB」降到「4 个子图 5.40 MB」**，且不会丢失任何图集或图片。

#### 8/8 镜像终审（en-0..3 与 ja-0..3 全部完成）

| 对比 | en/ja 字节 | 归一化长度 | zh 字节 | 字节级相同 |
|---|---|---|---|---|
| en-0 vs zh-0 | 1,363,674 | 1,341,375 | 1,341,375 | **是** |
| en-1 vs zh-1 | 1,349,763 | 1,327,998 | 1,327,998 | **是** |
| en-2 vs zh-2 | 1,353,748 | 1,332,340 | 1,332,340 | **是** |
| en-3 vs zh-3 | 1,417,348 | 1,395,037 | 1,395,037 | **是** |
| ja-0 vs zh-0 | 1,363,674 | 1,341,375 | 1,341,375 | **是** |
| ja-1 vs zh-1 | 1,349,763 | 1,327,998 | 1,327,998 | **是** |
| ja-2 vs zh-2 | 1,353,748 | 1,332,340 | 1,332,340 | **是** |
| ja-3 vs zh-3 | 1,417,348 | 1,395,037 | 1,395,037 | **是** |

**终审结论（12 个子图全部下载并合并）**

| 指标 | 数值 |
|---|---|
| 12 个子图合并后的唯一图集 | **8,027** |
| 三语言重复率 | **66.7%**（24,081 → 8,027） |
| 12 个子图总字节 | **15.61 MB** |
| 仅中文 4 个子图字节 | **5.40 MB** |
| 下载全部 15 个子图 vs 只下 4 个 | 冗余 **10.2 MB，且零信息增量** |

**因此 P0 只需索引 `zh-0..3`（5.40 MB）**，语言副本可完全跳过。注意：站点对单个 sitemap 文件存在明显限速（实测 60 s 仅约 150 KB），且**不支持 Range 续传**（`-r 0-0` 返回 200 而非 206），下载只能整包重试，重试 2–4 次可成功。

### 6.2 videos.xml 全量实测：可作为「含视频」频道的枚举源

**数据来源**：`https://coserslove.com/sitemaps/videos.xml` 全量 **5,583,409 字节**，`</urlset>` 完整收尾，单次下载耗时 32 s。XML 解析（`sm:` + `video:` 命名空间）。

| 指标 | 数值 |
|---|---|
| `<url>` 块总数 | **6,954** |
| 其中 `zh`（`/video/{uuid}`） | **2,318** |
| 其中 `en`（`/en/video/{uuid}`） | **2,318** |
| 其中 `ja`（`/ja/video/{uuid}`） | **2,318** |
| 带 `<video:video>` 的块 | **6,954**（100%） |
| **去重后唯一视频** | **2,318** |
| 三语言重复率 | **66.7%**（与 albums 镜像规律完全一致） |
| `lastmod` 范围 | 2026-01-29 ～ 2026-12-12 |

**条目形态**：每条仍是**三元组复制**——同一 `uuid` 分别以 `/video/`、`/en/video/`、`/ja/video/` 出现三次，各带完整 `<video:video>`（`thumbnail_loc` / `title` / `description`）。故**去重后 2,318 个唯一视频**。

#### 与「含视频」频道页的对应关系（决定性验证）

「含视频」频道 `/albums/with-video` 实测**免验证返回 200**（274 KB，25 个 `masonry-item`，24 个唯一 `/video/{uuid}` 链接）。

| 验证项 | 结果 |
|---|---|
| 频道页唯一视频 id | 24 |
| 其中存在于 `videos.xml` | **24 / 24（100%）** |
| 缺失 | **0** |

**结论：`videos.xml` 是「含视频」频道的完整超集（2,318 ⊇ 频道页可见的 24），可作为该频道的枚举来源。**

#### 但要注意两点现实约束

1. **不是免验证的必要替代**。频道页 `/albums/with-video` 本身就免验证（200），所以日常翻页不需要 sitemap。sitemap 的价值在于**一次性拿到全量 2,318 个视频 id**，用于补历史/全量索引，而非替代翻页。
2. **视频详情页仍受挑战保护**。抽查 `GET /video/{uuid}` 返回 **403 + `Cf-Mitigated: challenge`**，与 `/album/{uuid}` 一致。即：**能免验证枚举 id，但打开视频仍需验证**。

#### 与现有代码的差异（重要）

- 现有 `CosersloveParsers.parseCards()` 只认 `article.masonry-item` 内的 `img` 并以 `IMAGE_PATH` 反推 **albumId**；「含视频」频道的卡片链接是 `/video/{uuid}`，且页面内 `/album/` 出现次数为 **0**。若直接复用当前解析，视频卡片要么解析失败、要么被错误建成 album。
- 现有 `feedPath()` 对 `videos` 段使用路径 `albums/with-video`，与站点真实路径一致，这部分没有问题。
- 若要接入 `videos.xml`，需要**独立的视频枚举器**（读 `sm:`/`video:` 命名空间，去重三种语言），不能复用 album 的 sitemap 解析。

### 6.3 static.xml 与 taxonomy.xml 全量实测：确认未发现新的「图集/视频 id」免验证入口

**数据来源**（两者均完整收尾，单次整包下载）：

| 子图 | 字节 | 下载耗时 | `<url>` 块 | 唯一 loc | 带 `image:image` |
|---|---|---|---|---|---|
| `static.xml` | 8,713 | 3 s | **76** | 76 | 0 |
| `taxonomy.xml` | 2,398,879 | 7 s | **18,561** | 18,561 | 0 |

#### static.xml（76 条，纯固定页面）

路径形态：`/albums` ×9、`/page` ×8 及其 `/en/`、`/ja/` 副本（共 50 条），其余为 `/categories`、`/games`、`/reels`、`/tags`、`/2257` 等站点级页面。**不含任何 album/video id，无枚举价值。**

#### taxonomy.xml（18,561 条 = 6,187 × 3 语言）

去语言前缀后的中文唯一页：**6,187**

| 类型 | 数量 |
|---|---|
| `/tag/{slug}` | **4,488** |
| `/coser/{uuid}` | **1,074** |
| `/category/{slug}`（普通） | **527** |
| `/category/{slug}/with-video` | **1,056** |
| 合计 | **6,187** |

**同样遵循三语言镜像**（每类 ×3，重复率 66.7%），且**全部不带 `<image:image>`**。

#### 分类页的可达性与枚举能力（实测）

| 页面 | HTTP | 挑战 | 卡片 | album id | video id |
|---|---|---|---|---|---|
| `/category/ouxiangdashi` | 200 | 无 | — | **14** | 0 |
| `/category/ouxiangdashi/with-video` | 200 | 无 | 1 | **1** | **0** |
| `/coser/{uuid}` | 200 | 无 | 25 | **24** | 0 |
| `/tag/rem` | 301 | 无 | 0 | 0 | 0 |
| `/albums/with-video`（频道页） | 200 | 无 | 25 | 0 | **24** |

**结论：分类页确实免验证且能直接给出 album id，但有两个硬限制：**

1. **分类/标签页不分页**——`/category/{slug}/page/2` 实测 **404**；`/coser/{uuid}` 页**无 `rel="next"`、无 `/page/N` 标记**，固定只列 24 个图集。因此单个分类页只是**部分枚举**，不能靠翻页取全。
2. **分类页不列 video id**（`videoIds=0`），只有 `/albums/with-video` 频道页和 `videos.xml` 才有视频 id。

#### 全局免验证枚举入口清单（本次研究汇总）

| 入口 | 免验证 | 产出 | 是否完整 |
|---|---|---|---|
| `/sitemaps/albums/zh-0..3.xml` | **是** | 8,027 图集 id + 页数 + lastmod | **完整**（图集全集） |
| `/sitemaps/videos.xml` | **是** | 2,318 视频 id | **完整**（视频全集） |
| `/sitemaps/taxonomy.xml` | **是** | 6,187 分类/作者/标签页 | **完整**（分类全集） |
| `/sitemaps/static.xml` | **是** | 76 固定页 | 完整（无 id） |
| `/albums/with-video` | **是** | 24 视频 id/页 | 分页（未验证上限） |
| `/category/{slug}` | **是** | ~14 图集 id | **部分**（不分页，404） |
| `/coser/{uuid}` | **是** | 24 图集 id | **部分**（不分页、无 next） |
| `/album/{uuid}`、`/video/{uuid}` | **否（403 challenge）** | 详情与图片 id | — |

**因此：`static.xml` 与 `taxonomy.xml` 都没有暴露新的 album/video id 免验证入口。** 真正能拿到**完整 id 全集**的仍然只有 4 个 albums 子图（8,027）与 `videos.xml`（2,318）；taxonomy 的价值是**分类导航结构**，可用于构建筛选器/分类浏览，而非补全 id。

### 6.4 /albums/with-video 分页上限与覆盖率实测（逐页 43 页全抓）

**方法**：逐页抓取 `/albums/with-video` 与 `/albums/with-video/page/2..43`，共 **43 页全部成功**（无空页），提取每页 `/video/{uuid}` 去重，再与 `videos.xml` 的 2,318 个基准 id 逐一比对。

#### 分页上限

| 探测 | 结果 |
|---|---|
| 第 1 页导航中出现的最大页码 | **43**（`... 43` 末页链接） |
| 第 43 页实际内容 | 10 个视频 id（不足 24，典型末页） |
| 第 43 页 `rel="next"` | **无** |
| `/page/44`、`/page/50`、`/page/100` | **全部 404** |

**上限确认为 43 页**，不存在第 44 页及以后。

#### 覆盖率（逐页实际枚举）

| 指标 | 数值 |
|---|---|
| 页面数 | 43（全部成功） |
| 每页 id 数 | 第 1–42 页各 **24**，第 43 页 **10** |
| 各页累加 | 1,018 |
| **跨页去重后唯一 id** | **1,018**（累加 = 去重，说明 43 页之间无重复） |
| `videos.xml` 基准 | **2,318** |
| **频道在 sitemap 中缺失** | **1,300** |
| **频道有但 sitemap 没有** | **0** |
| **覆盖率** | **43.92%** |

#### 结论

1. **`/albums/with-video` 无法覆盖 `videos.xml` 的全集**，只能枚举 **1,018 / 2,318（43.92%）**，缺少 1,300 个视频。
2. **频道是 sitemap 的严格子集**（`extraOnChannel = 0`），即频道页不会出现 sitemap 之外的新内容。**因此 `videos.xml` 才是视频枚举的权威全集，频道页只能当作"部分浏览"入口。**
3. **43 页之间无任何 id 重复**，说明分页是按时间倒序切片，43 页正好覆盖最近约 1,018 条。
4. 缺失的 1,300 个视频**无法通过频道页翻到**；直接访问 `/video/{uuid}` 仍是 `403 + Cf-Mitigated: challenge`。

#### 对现有代码的影响

- 现有 `feedPath()` 的 `videos` 段只构造 `albums/with-video` 与 `albums/with-video/page/N`，**没有页数上限概念**——翻到 44 页会得到 404。若列表按 `rel="next"` 判断 `hasMore`，第 43 页无 `next` 可自然终止；但若用"返回非空"判断，需注意 404 而非空列表。
- **不要用频道页替代 `videos.xml` 做全量枚举**：覆盖率只有 43.92%。

### 6.5 分段视频验证：每段都是独立 `<url>`，播放链路天然覆盖全部分段

**问题**：CosersLove 的视频作品常带"第 1/2 段"式分段。分段是各自独立条目，还是同一 id 下的多流？

#### 事实核对（`videos.xml` 全量 2,318 条）

| 指标 | 数值 | 含义 |
|---|---|---|
| `<url>` 条目总数 | **2,318** | — |
| 唯一 video id | **2,318** | 一一对应 |
| 同一 id 的 `<url>` 条数（最大） | **1** | **不存在一个 id 挂多个 url 的情况** |
| 唯一 `content_loc`（m3u8） | **2,299** | 有 19 个 m3u8 被 2 个条目复用 |
| 唯一 `thumbnail_loc` | **1,018** | 与频道页 43 页 ≈ 1,018 条吻合 |
| 带 `N/M` 分段标记的标题 | **1,847** | 占 79.7% |
| 分段标题 `N>M` 异常 | **0** | 标记自洽 |

**结论 1：每个分段都是独立的 `<url>` + 独立 id + 独立 m3u8。** 不存在"一个 sitemap 条目里塞多段"的结构，所以**不存在"只播了第一段"的截断问题**。

#### 播放链路覆盖情况

- `loadVideoDetail(videoId)` 按 id 命中 sitemap 条目，返回该段的 HLS。**任意一段（第 1 段、第 3 段、最后一段）都能直接播放**，因为每段都是独立可寻址的 id。
- 分段之间**没有 sitemap 级别的父子字段**可以可靠聚合：
  - 按缩略图 album uuid 分组 → 837 组，但缩略图 album 与 video id 无固定关系；
  - 按标题剥离 `N/M` 分组 → 1,704 组，与 837 矛盾；
  - 两种启发式**结论互相冲突**，说明站点未暴露稳定的"作品"聚合键。
- 因此**无法在详情页里列出"同作品的其他分段"**，只能由用户在列表里逐条打开——但每条都能播，功能上不缺段。

#### 一个由此暴露的真实限制（已确认，未修）

播放器把 `detail.related` 交给 `rankPlayerRelatedVideos` → `LikeRecommendationEngine.rankSimilarWorks`，它会**重新排序并 `limit = 20`**。所以即便把同作品分段塞进 `related`，顺序也不保证、超过 20 段会被截断（实测单作品最多 **22 段**）。**不能用 `related` 承载有序分段。**

#### 结论汇总

1. **分段独立性：已确认**。2,318 条 = 2,318 id，无一对多。
2. **播放链路覆盖：已覆盖全部分段**。每段都是独立 id，播放器按 id 解析即得该段 m3u8，没有"sitemap 只给第一段"的问题。
3. **唯一遗留**：无法呈现"同作品分段合集"导航；这需要站点提供聚合字段，或由客户端按标题启发式分组（但两种启发式已证明互相矛盾，不建议做）。

#### 对 P0 方案的影响

- **确定可用**：sitemap 提供**全部 2,018 个图集的完整清单 + 每图集精确页数（最多 9 页）+ lastmod**，且完全免验证。这是「枚举」问题的真实解药——**不需要打开详情页就能知道有哪些图集、各有几页**。
- **图片覆盖率有限**：仅 10.41% 的图集能白拿到 page1 的 6–7 张图；**89.59% 的图集 page1 无图**，分页块 100% 无图。
- **修正后的定位**：P0 的价值是「免验证拿到全集清单与页数」，**不是**「免验证出图」。对无图图集，仍须走一次详情页（现状不变）。

---

## 7. 待人工确认

- `zh-0..3`、`en-0..3`、`ja-0..3` **共 12 个子图已全部下载并核实**：en/ja 是 zh 的字节级镜像，去重后唯一图集 **8,027**。
- 尚未统计：`static.xml`、`taxonomy.xml`、`videos.xml` 三个非图集子图（videos 可能含独立视频条目，与图片站定位相关，但本次未纳入）。
- 第 2 页起的图片 id 是否可由第 1 页推导（UUIDv5 不可推导，此前已确认），本次未再验证。
