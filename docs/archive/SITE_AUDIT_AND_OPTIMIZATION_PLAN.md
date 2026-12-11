> **已归档（2026-12-11）**：本文是历史规划记录，其中的版本号、站点数、表数与行数基线均已与当前源码脱节，**不可作为施工依据**。
> 若本文出现要求修改 `AGENTS.md` / `README.md` 基线的条目，一律以仓库当前值为准；当前事实来源见 [AGENTS.md](../../AGENTS.md)、[README.md](../../README.md)、[ARCHITECTURE.md](../ARCHITECTURE.md) 与 [ONBOARDING.md](../ONBOARDING.md)。

---

# Raven（渡鸦）33 个在线站点功能与代码审核评分报告及优化施工方案

> **文档版本**：v2（已结合源码二次复核、`RavenOkHttpPool` 缓存核验与 `config/redlines-baseline.json` 余量审计全面校准）  
> **文档用途**：面向开发者与 AI 编码工具（Codex / AGY / Pi 等）的可直接施工计划与验收手册。  
> **配套文档**：[AGENTS.md](../AGENTS.md) · [SITE_PLUGIN_GUIDE.md](SITE_PLUGIN_GUIDE.md) · [SITE_CHANNELS.md](SITE_CHANNELS.md) · [CosersLove 重启设计方案](COSERSLOVE_RELAUNCH_DESIGN.md)  
> **审计基线**：2026-12-05；`scripts/check-redlines.ps1` 通过；未对 33 站全量联网抓取，依赖上游实时行为的判断均显式标 `[INFERENCE]`，施工前请先以单样本实网复核。

---

## 0. 给执行工具的强制约束与红线避坑（执行前必读）

### 0.1 仓库硬红线（[AGENTS.md](../AGENTS.md) + [check-redlines.ps1](../scripts/check-redlines.ps1)）
1. **单文件 250 行与基线天花板铁律**：
   - `scripts/check-redlines.ps1` 会检查全部模块的 `src/main/**/*.kt` 行数，超过 `250` 行的旧文件被锁定在 `config/redlines-baseline.json` 天花板中。**任何超过天花板 1 行的修改都会导致 `check-redlines.ps1` 以退出码 1 失败。**
   - **严禁通过提高 `config/redlines-baseline.json` 数值来绕过红线！** 凡修改「余量 `0–2` 行」的站点文件，**必须先按职责抽出 ≤250 行的新文件，再落地功能修复**；每次成功缩减文件行数后，必须运行 `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\check-redlines.ps1 -UpdateBaseline` 棘轮收紧基线。
2. **代码与架构禁用项**：
   - 严禁 `!!` 非空断言、空 `catch (_: Exception) {}` 吞异常、`Thread.sleep`、每请求新建 `OkHttpClient`、跨模块 `when (siteId)`；
   - `:core:network` 中**严禁硬编码任何在线 `SiteId` 或站点域名**（`check-redlines.ps1:207-214` 强制拦截 `core-network-hardcoded-site` / `core-network-hardcoded-site-domain`）；
   - `Regex(...)` 中字面量 `}` / `]` 必须显式转义为 `\}` / `\]`（规避 Android ART ICU `PatternNative` 崩溃）；
   - 禁止超过 3 分支的重复映射 `when` / `if-else`，统一改为只读 `Map` 或表驱动；
   - **严禁未经用户明确指令执行 `git push`、打 Tag、发 Release 或修改签名配置**。
3. **小步提交边界**：
   - 严禁把功能修复与大规模重命名/格式化混在同一补丁中；每个 Task 完成后必须运行对应模块单元测试 + `check-redlines.ps1`。

### 0.2 高危「零余量 / 极低余量」站点文件清单（修改前必须先拆出辅助文件）

> **时点说明（2026-12-09 更新）**：本节记录的是该次审计当时的基线快照。此后文件行数上限已调整为「`:core:designsystem` ≤ 350、其余模块 ≤ 450」，`config/redlines-baseline.json` 也已在 OPT-F3 中清空为 `[]`（5 处超 80 行 Composable 全部收敛）。下表的余量数字**不再代表当前状态**，执行时以 `scripts/check-redlines.ps1` 的实时结果为准。

实测当时 `config/redlines-baseline.json` 中 `:sites:*` 有 **16 个文件余量为 `0`、6 个文件余量仅 `1–2` 行**：

| 基线余量 | 当前/上限 | 文件路径（相对 `sites/`） | Stage 1/2 涉及改动时的强制策略 |
|---:|---:|---|---|
| **0** | 934 / 934 | `comic/.../NhentaiSitePlugin.kt` | 先抽 `NhentaiDetailParser.kt`（≤220 行）再修 `cover`/`thumbUrl` |
| **0** | 866 / 866 | `audio/.../Asmr100SitePlugin.kt` | 先抽 `Asmr100ApiTransport.kt`（≤220 行）再接租约与 `fromCache` |
| **0** | 842 / 842 | `comic/.../WnacgSitePlugin.kt` | 先抽 `WnacgParser.kt`（≤220 行）再改页数容错与 `shoucang.jpg` |
| **0** | 747 / 747 | `audio/.../Asmr100Parsers.kt` | 先抽 `Asmr100ShareLinkResolver.kt`（≤180 行）再修 `/` 路由与消重 |
| **0** | 747 / 747 | `video/.../HanimeSitePlugin.kt` | 先抽 `HanimeVideoSource.kt` 或 `HanimeAuthProvider.kt` 再补 `refreshStreams` |
| **0** | 732 / 732 | `video/.../MissavSitePlugin.kt` | 先抽 `MissavParser.kt` 再补 `refreshStreams` 与空页改版校验 |
| **0** | 660 / 660 | `video/.../PornhubSitePlugin.kt` | 先抽 `PornhubLinkResolver.kt` 再补 `refreshStreams`、`/tags/` 与 `get_media` 修复 |
| **0** | 590 / 590 | `video/.../VideoSiteSupport.kt` | 先拆 `VideoMetadataParser.kt` / `VideoFilterSupport.kt` 再扩新助手 |
| **0** | 553 / 553 | `video/.../JableSitePlugin.kt` | 先抽 `JableParser.kt` 再补 `refreshStreams`、`hostRouter` 与 `/models/` |
| **0** | 522 / 522 | `video/.../PornhubParser.kt` | 先合桌面/移动公共卡片提取函数减行，再做细节修复 |
| **0** | 457 / 457 | `gallery/.../GalleryEpicSitePlugin.kt` | 先抽 `GalleryEpicDirectory.kt` 再修目录搜索与去重 |
| **0** | 330 / 330 | `gallery/.../WordPressPhotoDetailParser.kt` | 将 URL 白名单校验下沉辅助函数或先抽 RSC 提取器，确保净行数 ≤330 |
| **0** | 323 / 323 | `comic/.../HipmhParser.kt` | 先合并重复 summary 解析减行，再改 `decodeImages` 报错语义 |
| **0** | 302 / 302 | `comic/.../HitomiParser.kt` | 先复用 `ComicCommon.kt` JSON 扩展减行，再修字段解析 |
| **0** | 297 / 297 | `comic/.../CopyAppApiStrategy.kt` | 保持净行数不增或先抽登录握手辅助函数再修非 2xx 循环 |
| **0** | 296 / 296 | `gallery/.../GalleryUrlUtils.kt` | 同上，修复 `allowedUrlSubstrings` 时控制净行数 ≤296 |
| **1–2** | 665/666, 821/823, 745/747, 464/465, 426/428, 380/381 | `RouvideoSitePlugin`、`BaozimhSitePlugin`、`HipmhSitePlugin`、`JmcomicHtmlParser`、`CopyHotApiSupport`、`CopyCatalogSource` | 几乎无扩容空间，新增超过 1 行逻辑前先拆辅助文件 |

---

## 一、全库审计总览与量化评分表

### 1.1 全局指标摘要

| 维度 | 统计结果 | 核实依据 |
|---|---|---|
| **在线站点总数** | **33 站** | 视频 12 / 传统漫画 6 / 连载漫画 6 / 写真 8 / 音声 1 |
| **综合均分** | **75.3 / 100** | 写真 `79.5` > 音声 `77.0` > 视频 `76.8` > 传统漫画 `74.8` > 连载漫画 `67.2` |
| **最高 / 最低分** | `iwara` (**92**) / `relamanhua` (**61**) | `iwara` 10 文件全 ≤202 行；`relamanhua` 854 行含 ~450 行跨站复制 |
| **ICU 正则崩溃隐患** | **0 处** | 全站 `Regex` 转义合规；存在 1 处 raw string 误转义 bug（`AsmrPleasureParser.kt:29`），8 个解析器/插件漏出单测 ICU 守卫 |
| **禁用 `!!` 非空断言** | **4 处（P0，已二次源码核实）** | `EhHtmlParser.kt:215`、`Manwa2SitePlugin.kt:468`、`BaozimhSitePlugin.kt:148, 389` |
| **HTTP 缓存真实命中核实** | **已实证（P1）** | `RavenOkHttpPool.kt:37, 71-91` 的 `pageClient`/`apiClient` 均挂 32 MiB `httpCache`，结合 `SiteHttpClient.kt:409-415` 未登态请求默认 `allowCache=true` 真实命中盘缓存，波及 6 视频站 `refreshStreams`（`PlayerMediaLoader.kt:625`）与 5 连载站 `SeriesSource.loadChapters`（`SeriesFollowSyncRunner.kt:83`） |
| **超 250 行主源码文件** | **36 个** | 视频 9 / 传统漫画 8 / 连载漫画 10 / 写真 6 / 音声 3；其中 16 个余量为 `0` |

> **评分标准（满分 100）**：功能完整度（30）+ 协议健壮性与容错（25）+ 代码规范与红线合规（25）+ 测试与可维护性（20）。

### 1.2 全 33 站评分总表

#### A. 视频站点（`:sites:video`，12 站，均分 76.8）

| 站点 | 总分 | 功能(30) | 协议(25) | 规范(25) | 测试(20) | 门禁决策 | 主要短板 |
|---|---:|---:|---:|---:|---:|---|---|
| `iwara` | **92** | 29 | 22 | 22 | 19 | `Local Fix` | 2 处 `catch (_: Exception)` 缺日志；登录未包 `IOException` |
| `javmenu` | **81** | 18 | 22 | 23 | 18 | `No Refactor` | 功能偏基础；`httpsUri` 跨站重复 |
| `hohoj` | **79** | 21 | 18 | 22 | 18 | `Local Fix` | 硬编码单台 CDN `video-7`/`cdn-1.ggjav.com`；播放页缺 429 重试 |
| `r34v` | **78** | 28 | 20 | 13 | 17 | `Staged Refactor` | 缺 `refreshStreams`；登录清全局 Cookie 有竞态；797/397 行超限 |
| `cospie` | **78** | 18 | 20 | 22 | 18 | `Local Fix` | `submitAgeConfirmation` 缺 `IOException`/429；`currentAuthState` 实时打网 |
| `hanime1` | **77** | 26 | 19 | 15 | 17 | `Staged Refactor` | 缺 `refreshStreams`；`cf_clearance` 混入 `requiredCookies` 与会话判定；747 行（0 余量） |
| `missav` | **76** | 25 | 20 | 14 | 17 | `Staged Refactor` | 缺 `refreshStreams`；732 行（0 余量）；目录空结果未检改版 |
| `leakgallery` | **76** | 16 | 20 | 22 | 18 | `Local Fix` | 分页硬限制仅第 1 页；`records` 非空全过滤未抛 `ParseError` |
| `rouvideo` | **74** | 23 | 19 | 15 | 17 | `Staged Refactor` | 缺 `refreshStreams`；665 行（1 余量）；`loadDirectory` 代码复制 |
| `pornhub` | **73** | 25 | 18 | 13 | 17 | `Staged Refactor` | 缺 `refreshStreams`；`get_media` 回落 JSON URL；`/tags/` 断链；660/522 行（0 余量） |
| `jable` | **69** | 19 | 18 | 15 | 17 | `Staged Refactor` | 缺 `refreshStreams`；`mirrorHosts` 暴露 `jable.tv`；`/models/` 断链；553 行（0 余量） |
| `asmrpleasure` | **68** | 12 | 17 | 21 | 18 | `Local Fix` | 无搜索/排序/目录；单域硬编码；raw string 正则误转义 bug |

#### B. 传统漫画站点（`:sites:comic`，6 站，均分 74.8）

| 站点 | 总分 | 功能(30) | 协议(25) | 规范(25) | 测试(20) | 门禁决策 | 主要短板 |
|---|---:|---:|---:|---:|---:|---|---|
| `ehentai` | **80** | 27 | 20 | 17 | 16 | `Staged Refactor` | `EhHtmlParser:215` `!!`；`toplist.php?tl=1` `[INFERENCE]`；原图强锁 443 端口 `[INFERENCE]`；640/420 行 |
| `exhentai` | **79** | 27 | 19 | 17 | 16 | `Staged Refactor` | 继承上项；`importCookies` 将 429/509 误报为 `AuthRequired` |
| `jmcomic` | **76** | 27 | 19 | 15 | 15 | `Staged Refactor` | `mediaDomains` 漏 `18comic.ink`/`jmcomic-zzz.one`（已实证 `cdn-msp4` 外层被拒）；缺响应体 CF 检测；777/464 行 |
| `nhentai` | **74** | 25 | 20 | 14 | 15 | `Staged Refactor` | 详情忽略 `cover` 仅读 `thumbnail`；漏填 `thumbUrl`；934 行（0 余量） |
| `hitomi` | **74** | 25 | 18 | 15 | 16 | `Staged Refactor` | 缺 `reloadUrlOnError`；`version` 走缓存；硬编码 `.webp` `[INFERENCE]`；`50 万` 上限截断 `[INFERENCE]`；879/302 行 |
| `wnacg` | **66** | 22 | 16 | 15 | 13 | `Staged Refactor` | 无镜像且图床死锁 `wnimg1.ru`/`qy0.ru` `[INFERENCE]`；页数强等误杀；842 行（0 余量） |

#### C. 连载漫画站点（`:sites:comic`，6 站，均分 67.2）

| 站点 | 总分 | 功能(30) | 协议(25) | 规范(25) | 测试(20) | 门禁决策 | 主要短板 |
|---|---:|---:|---:|---:|---:|---|---|
| `mangacopy` | **77** | 26 | 19 | 16 | 16 | `Staged Refactor` | Tier 3 覆盖 210 挑战错误；登录非 2xx 不换节点；401/404 罚健康节点；4 文件超限 |
| `manwa2` | **68** | 25 | 16 | 11 | 16 | `Staged Refactor` | `L468` `!!`；302 租约与业务 API 断联；`AES_KEY` 刷新盲区；874 行 |
| `baozimh` | **68** | 23 | 18 | 11 | 16 | `Staged Refactor` | `L148, 389` 两处 `!!`；搜索仅 1 页且不判改版；章节回退不接租约；821 行（2 余量） |
| `hipmh` | **65** | 23 | 15 | 13 | 14 | `Staged Refactor` | 章节多页静默截断/吞错；解码失败静默空列表 + 幽灵页 1；745/323 行（2/0 余量） |
| `guazimanhua` | **64** | 20 | 15 | 14 | 15 | `Staged Refactor` | `LinkResolver` 无法解析自身 `chapter.php?id=`；单域无镜像；764 行 |
| `relamanhua` | **61** | 24 | 15 | 9 | 13 | `Staged Refactor` | 854 行 + ~450 行跨站复制粘贴；`api()` 无错误优先级且误罚健康节点 |

#### D. 写真站点（`:sites:gallery`，8 站，均分 79.5）与音声站点（`:sites:audio`，1 站，77.0）

| 站点 | 总分 | 功能(30) | 协议(25) | 规范(25) | 测试(20) | 门禁决策 | 主要短板 |
|---|---:|---:|---:|---:|---:|---|---|
| `everia` | **85** | 26 | 19 | 23 | 17 | `Local Fix` | 继承引擎 `>32` 页硬失败；强依赖 `figure img`；漏声明 `LISTING_TAGS` |
| `4kup` | **85** | 27 | 19 | 23 | 16 | `Local Fix` | 继承引擎 `allowedUrlSubstrings` query 绕过；漏配 `contentPageLinkSelector` |
| `xxcosplay` | **85** | 24 | 20 | 24 | 17 | `Local Fix` | `XxCosplayRoutes` 缺 `section` 路由返 `null`；目录仅过滤当前单页 |
| `4khd` | **83** | 26 | 19 | 22 | 16 | `Local Fix` | 继承引擎 P1；`mediaDomains` 漏 `i1..i3.wp.com`；`extractEyeViews` 误抓数字 |
| `nudebird` | **78** | 21 | 19 | 23 | 15 | `Local Fix` | 继承引擎空容器回退致侧栏卡片泄漏；`TAGS` 能力与提取策略不一致 |
| `asmr100` | **77** | 29 | 20 | 12 | 16 | `Staged Refactor` | 866/747/528 行（前两项 0 余量）；4 处 API 切换循环重复 ~200 行；无租约；`fromCache` 恒 false |
| `cosplaytele` | **76** | 28 | 18 | 15 | 15 | `Staged Refactor` | 504 行超限；`canonicalize` 对 `http://...#video-` 返 `null`；继承引擎侧栏泄漏 |
| `galleryepic` | **73** | 25 | 18 | 15 | 15 | `Staged Refactor` | 457 行（0 余量）且路由泄漏进共享引擎；非数字 `CHARACTER` 崩溃；目录忽略 `query` |
| `foamgirl` | **71** | 14 | 20 | 23 | 14 | `Local Fix` | 无搜索与元数据；图片正则仅放行 `jpe?g\|webp` 且禁 query；缺 `/page/N/` 尾斜杠 |

---

## 二、逐模块行号级缺陷明细（供执行工具精准定位）

### 2.1 `:sites:video`（12 站 + 共享基建）
- **共享基建 `VideoSiteSupport.kt`（590 行，余量 0）**：
  - `L212-279` `fetchHtmlWithMirror` 缺 `recognizesPage`/`allowCookies`；`L177-322` 未对 `503 + isRateLimitHtml` 退避；`L439-474` 重复 12 行高度解析；5 站各自重复写 `httpsUri`/`webUri`。
- **共性 P1（6 站缺 `refreshStreams` 禁缓存覆写）**：
  - `R34vVideoSource.kt:16-25`（仅覆写了 `refreshDownloadStreams` 漏 `refreshStreams`）、`HanimeSitePlugin.kt:139-155`、`MissavSitePlugin.kt:152-171`、`JableSitePlugin.kt:129-147`、`RouvideoSitePlugin.kt:158-175`、`PornhubSitePlugin.kt:194-217` 均走 `VideoSource` 默认实现调用 `loadVideoDetail(allowCache = true)`；实测 `RavenOkHttpPool.kt:37, 71-91` 的 `pageClient` 挂有 32 MiB `httpCache`，结合 `SiteHttpClient.kt:409-415` 与 `PlayerMediaLoader.kt:625`，未登态刷新播放流会命中缓存返回过期 URL。
- **单站 P1/P2**：
  - `r34v`：`R34vSitePlugin.kt:220-237, 290-293` 登录前清全局 Cookie 且未用 `RequestSessionScope.ISOLATED`（并发丢会话）且缺 `IOException` 包装；`L337-459, L752-770` 超 3 分支 `when`；`R34vDirectoryParser.kt:22-27` `works`/`artists` 忽略 `page > 1`。
  - `hanime1`：`HanimeSitePlugin.kt:172, 358-386` 存在双重问题——`WebViewCookie.requiredCookies = setOf("cf_clearance")` 导致 WebView 登录页刚过 CF 盾尚未登录即误触发验证，且 `hasHanimeSessionCookie` 含 `cf_clearance` 导致账号 Cookie 过期被清而残留 `cf_clearance` 与旧 marker 时 `currentAuthState()` 仍误判已登录；`L94-114` 空列表未判改版；`L191, 211, 229, 302` 缺 `IOException` 包装；`L431-477` 根路径 `/` 返 `null`。
  - `pornhub`：`PornhubSitePlugin.kt:207-208` `resolveGetMediaEndpoints` 失败回落不可播 JSON URL；`L346-414` 未处理 `/tags/<slug>` 致断链；`L167, 334, 403, 485, 515, 548, 556, 615` 排序 `when` 重复 6+ 次；`L225-235` 吞异常无日志。
  - `jable`：`JableSitePlugin.kt:251` `mirrorHosts = listOf("jable.tv")` 但未自定义 `hostRouter`，将不兼容结构域暴露为有效候选 host；`L476-487` `/models/` 女优链接无路由致断链；`L123, 288-300` `SearchScope.TAG` 未与 `ALL` 区分；`L418-421` 吞 Base64 异常。
  - `missav`：`MissavSitePlugin.kt:195-219` `loadDirectory` 空结果未判改版；`L273-368` 9 分支 `when`、`L664-702` 4 段重复 slug 循环；`L704` 未传 `hostRouter.candidateHosts()`。
  - `rouvideo`：`RouvideoSitePlugin.kt:213-252` `loadDirectory` 复制粘贴 ~20 行；`L483-485` 与 `RouPngProtocol.kt:150` 吞异常无日志；`L353` `mediaDomains` 写死 `rn221.xyz`/`rn252.xyz`。
  - `hohoj`：`HohojParser.kt:19-20, 105, 160` 硬编码单台 CDN `video-7.ggjav.com`/`cdn-1.ggjav.com`；`HohojSitePlugin.kt:98-118` 播放页缺 429 重试；`L72-78` 目录空结果未判改版。
  - `cospie`：`CospieSitePlugin.kt:136-143` `submitAgeConfirmation` 缺 `IOException`/429；`L145-146` `currentAuthState()` 同步打网；`L76` 仅查 `.grid` 判改版偏弱。
  - `leakgallery`：`LeakGallerySitePlugin.kt:46-48` 分页写死仅第 1 页；`LeakGalleryParser.kt:36-48` `records` 非空但解析全空未抛 `ParseError`。
  - `asmrpleasure`：`AsmrPleasureParser.kt:29` raw string 正则误转义 `\"`；`L26-27, 65, 83` 硬编码 `shounen.xyz`/`fontgoogleapi.shounen.xyz`；`AsmrPleasureSitePlugin.kt:77-113` 缺 429 重试且 `loadFeed` 强制禁缓存；无 `SearchSource`。
  - `iwara`：`IwaraVideoSource.kt:91, 115` 吞 salt 刷新异常无日志；`IwaraSession.kt:46-52` 缺 `IOException` 包装；`IwaraApi.kt:43-59` `checkChallenge = false` 致 200 CF 挑战误报 `ParseError`；`IwaraFeed.kt:107` 全项解析失败静默返空。

### 2.2 `:sites:comic` 传统漫画 6 站 + 公共工具
- **公共工具 `ComicCommon.kt`（75 行，余量 230）**：`L36-37` 403 挑战检测缺 `Checking your browser`/`DDoS-Guard`；`Nhentai`/`Hitomi`/`Jmcomic` 未复用 `throwIfNotSuccessful` 与 JSON 扩展。
- **`ehentai` & `exhentai`**：
  - **[P0]** `EhHtmlParser.kt:215` 含 `!!`。
  - **[P1]** `EhFeedQuery.kt:36` `toplist.php` 硬编码 `tl=1` 疑指上传者榜而非画廊榜 `tl=11/12/13/15` `[INFERENCE]`；`EhOriginalImage.kt:101-104` 强锁 `port == -1 || port == 443` 与 H@H 非 443 高端口 302 冲突 `[INFERENCE]`。
  - **[P2]** `EhFeedQuery.kt:229` 正则破坏连字符标签；`EhSharedEngine.kt:317` `?nl=` 覆盖而非链式追加；`L159-164` `importCookies` 将 429/509 误报 `AuthRequired`；`EhHtmlParser.kt:318-330` 预览图未兼容 CSS `background-image`；`EhArchiveDownload.kt:18` 丢弃 `or=` `[INFERENCE]`；`EhSharedEngine.kt:580` 每次现场编译正则。
- **`jmcomic`**：
  - **[P1 — 已二次实证]** `JmcomicSitePlugin.kt:695-698, 773` + `SiteDescriptor.kt:80-88`：`matchesRequestHost` 仅精确匹配 `allHosts` 不含子域，而 `mediaDomains = CDN_HOSTS + setOf("jmcomic-zzz.org", "18comic.vip")` **确实漏掉 `"18comic.ink"` 与 `"jmcomic-zzz.one"` 基域**，导致 `descriptor.matchesMediaHost("cdn-msp4.18comic.ink")` 实证返回 `false`；远端新镜像也未被 `CDN_HOST_REGEX` 放行。
  - **[P1]** `L363-369, 389-392` 403/200 挑战仅查响应头未查响应体关键字。
  - **[P2]** `JmcomicHtmlParser.kt:67, 120` 改版异常伪装成 `Network`；`L461` 强依赖 `;`；`JmcomicSitePlugin.kt:132-136, 752` 声明 `CHARACTERS` 但缺 `SearchScope.CHARACTER`；`L322` 吞异常无日志；`L64` `chapterCache` 无 TTL。
- **`nhentai`**：**[P1]** `NhentaiSitePlugin.kt:590, 746-753` 详情忽略 `cover` 仅读 `thumbnail`；**[P2]** `L610-616` `galleryPages` 漏填 `thumbUrl`；`L195-207` 换线无视 `cdn.images.size` 且双穿透缓存易触发 429；`L401, 862` 破坏连字符标签；`L70` 无 TTL；`L821-826` 每次新建 `SimpleDateFormat`；`L868, 930` CDN 白名单刚性 `[INFERENCE]`。
- **`hitomi`**：**[P1]** `HitomiSitePlugin.kt:137-195` 未覆写 `reloadUrlOnError`；`L650-662` 硬编码 `.webp` 忽略 `haswebp`/`hasavif` `[INFERENCE]`；`HitomiProtocol.kt:19, 69` + `HitomiSitePlugin.kt:307-314, 410, 453` `MAX_INDEX_IDS = 500_000` 存在实网超限截断 `[INFERENCE]`；`L487, 553` `galleriesindex/version` 允许 HTTP 缓存；**[P2]** `L321-327` Feed 并发未隔离单条 `ParseError`；`HitomiProtocol.kt:26` 仅匹配 `var o = [01]`；`L696-698, 794` 检索词清洗瑕疵。
- **`wnacg`**：**[P1]** `WnacgSitePlugin.kt:756-761, 814-815, 838` 无镜像路由且图床死锁 `wnimg1.ru`/`qy0.ru` `[INFERENCE]`；`L479-481` 页数强等易误杀 `[INFERENCE]`；`L590-603` `shoucang.jpg` 过滤过窄；**[P2]** `L609-615, 803` `document.writeln` 正则敏感；`L234-240, 287-300` 搜索忽略语言分类；`L546` `related` 选择器过宽；`L55` 无 TTL。

### 2.3 `:sites:comic` 连载漫画 6 站
- **共性**：
  - **[P0]** 3 处 `!!`：`Manwa2SitePlugin.kt:468`、`BaozimhSitePlugin.kt:148, 389`。
  - **[P1]** 冷却节点排序失灵：`Copy210CooldownState.kt:36-39`、`CopyHotFallbackStrategy.kt:29-32`、`RelamanhuaSitePlugin.kt:711-714`、`Manwa2SitePlugin.kt:662-665`、`BaozimhSitePlugin.kt:575-578` 未把冷却节点排到健康节点后。
  - **[P1]** 5 站（除 `guazimanhua`）`SeriesSource.loadChapters` 底层 `getText` 默认 `allowCache = true`（`RavenOkHttpPool` `apiClient`/`pageClient` 均带 32 MiB `httpCache`，订阅同步 `SeriesFollowSyncRunner.kt:83` 可能读到旧章节）。
  - **[P2]** 5 站（除 `guazimanhua`）`pageCount = pages.size.coerceAtLeast(1)` 制造幽灵页 1；`SerialComicSitesPluginTest.kt:640-660` 漏扫 `BaozimhParser`、`ManwaImageAesProtocol`、`GuaziChapterImagesKt`。
- **单站 P1/P2**：
  - `mangacopy`：`MangacopySitePlugin.kt:300-306` Tier 3 覆盖 210 挑战；`CopyDesktopHtmlStrategy.kt:61-65` 未用 `throwIfNotSuccessful`；`CopyAppApiStrategy.kt:70-103` 登录非 2xx 不换节点；`L186-189` 401/404 误罚健康节点；`MangacopySitePlugin.kt:259-278` `chapter2` 全挂后重打 4 个冷却节点；`CopyCatalogSource.kt:192-194` 合法空列表误抛 `ParseError`；`L339-341` `forceRefresh` 仍读 `detailCache`。
  - `relamanhua`：`RelamanhuaSitePlugin.kt:100-200, 267-529, 535-677, 702-757` 跨站复制粘贴 ~450 行；`L750-754` `api()` 无错误优先级且误罚健康节点；`L117-153` 登录非 2xx 不换节点；`L110` `routeKey` 与 `L708` 不一致。
  - `guazimanhua`：`GuazimanhuaSitePlugin.kt:254-297, 587-592` `LinkResolver` 漏处理 `chapter.php?id=`（`canHandle==true` 但 `resolve`/`canonicalize` 返 `null`）；`L643, 696-721` 无 `mirrorHosts`；`GuaziChapterImages.kt:12-19` 新选择器空时不回退旧选择器；`L412` 按 `id` 数值排序易受补档乱序；`L153-154` 空白搜索未拦截。
  - `hipmh`：`HipmhSitePlugin.kt:167, 405-451` 章节多页失败/缺 `data`/超 40 页均静默截断；`HipmhParser.kt:191-225` + `HipmhSitePlugin.kt:189, 495, 556-564` 解码失败静默空列表；`L69-70, 400` 缺 `configMid`；`L571-575` 单点无 `HostRouter`；`L218` `loadGalleryPage` 强设 `altLine=false`；`L294-318` 搜索吞 403/429 后二次打网。
  - `manwa2`：`Manwa2SitePlugin.kt:615-695` 302 租约与业务 API 断联；`L303-305, 697-721` `AES_KEY` 仅图页重试触发且请求前写时间戳致一次超时锁 10 分钟；`L414-463` `POST /api/cate` 降级丢筛选；`L287-288` 重置 `cdnIdx=0`。
  - `baozimh`：`BaozimhSitePlugin.kt:116-118, 191-202, 388-396` 搜索仅 1 页、忽略 `CATEGORY` 且不判改版；`L486-510` 章节回退无上限、不报 `mirrorRouter` 且 `lastError` 淹没 403 挑战；`L575-592` `withMirror` 404/ParseError 误罚健康镜像；`L620-630` 未识别 503/200 挑战；`L635-653` 换线可能重复命中原 CDN。

### 2.4 `:sites:gallery`（8 站 + 共享引擎）与 `:sites:audio`（1 站）
- **写真共享引擎**：
  - **[P1]** `WordPressPhotoCardParser.kt:48-53` 容器为空回退全页扫描致侧栏卡片泄漏；`WordPressPhotoDetailParser.kt:105` & `GalleryUrlUtils.kt:247` `allowedUrlSubstrings` 匹配全 URL（含 query）可绕过；`WordPressPhotoDetailParser.kt:128, 324-327` RSC 正则硬编码忽略 `spec.cdnPrefix`；`WordPressPhotoEngine.kt:206-241, 418-428, 574` `>32` 内容分页整本报错；`Engine:139`/`Routes:141-192, 330-402` 内嵌 GalleryEpic 专属路由。
  - **[P2]** `PhotoSiteConfig.kt:97` 与 `LinkResolver` 对 `http://` 不一致；`GalleryUrlUtils.kt:168-186` 放行明文 `http://` 封面；`Engine:340-361` 忽略 `preferOriginal` 且丢 `thumbUrl`；三处重复 HTTP 状态码映射。
- **写真单站 P1/P2**：
  - `4khd`：`L101` 漏 `i1..i3.wp.com`；`L191-198` `extractEyeViews` 误抓元素数字；`L135-140` 缺纯 Next 兜底。
  - `everia`：`L158` 强依赖 `figure img`；`L66-72` 漏声明 `LISTING_TAGS`。
  - `4kup`：`L146-152, 166-171` 漏配 `contentPageLinkSelector`；`L161` `itemSelectors` 过窄。
  - `galleryepic`：`WordPressPhotoRoutes.kt:163-166` 非数字 `CHARACTER` 抛 `ParseError`；`GalleryEpicSitePlugin.kt:244-261` 目录忽略 `query` 且单页硬编码；`Routes:398, 435` 根路径 `/` 返 `null`；`Plugin:348` 按 `url` 而非 `id` 去重。
  - `cosplaytele`：`CosplayteleLinkResolver.kt:17-20` `canonicalize` 对 `http://...#video-` 返 `null`；`CosplayteleSitePlugin.kt:340-347` 漏 `contentPageLinkSelector` 且回退选择器成死代码；`CossoraAesProtocol.kt:60-63` 封面失败中断正片；两文件漏出 ICU 测试。
  - `foamgirl`：无 `SearchSource`/元数据；`L128` 仅放行 `jpe?g|webp` 且禁 query；`L57, 80-81` 拒 `http://` 且 `/page/2/` 尾斜杠不匹配；漏出 ICU 测试。
  - `xxcosplay`：`XxCosplayRoutes.kt:24-35` 缺 `section` 时落回 `LATEST` 返 `null`；`Plugin:65-72` 目录仅滤单页；`Routes:43-47` 拒 `http://`。
  - `nudebird`：受 `WordPressPhotoCardParser` 影响侧栏泄漏；`L108-120, 155-158` 未声明 `TAGS` 却提标签；`L131` 未 `.lowercase()`；漏出 ICU 测试。
- **音声 `asmr100`**：
  - **[P1]** 4 处 API 切换循环重复 ~200 行（`Asmr100SitePlugin.kt:595-754` + `Asmr100AuthProvider.kt:82-172`）；声明 `MIRRORS` 无健康节点租约；`Plugin:524` 恒返 `fromCache=false`；`L299-302` 作品缺失抛 `ParseError` 而非 `NotFound`。
  - **[P2]** `Asmr100Parsers.kt:487-488, 564` 裸根 `/` 返 `null`；`L689-693` `arrayField`/`jsonArrayField` 重复；`L616-617` 硬编码回退封面 `api.asmr-200.com`；`Plugin:469-473, 565-568` 吞错无日志、`L672-675, 725-728` 未用 `LogRedactor.redactUrl`；多处 6–9 分支 `when`；漏出 ICU 守卫且单测用 `runBlocking`。

---

## 三、分阶段可执行施工单（含文件锁与验收卡）

### Stage 1：止血修复（`Local Fix Only`，4 个独立小 PR，每 PR 仅触碰单模块）

#### PR 1.1：清零 4 处 `!!` + 全模块 ICU 正则守卫自动扫描
- **允许改动**：`EhHtmlParser.kt`、`Manwa2SitePlugin.kt`、`BaozimhSitePlugin.kt`，及 4 个站点模块的 ICU 正则测试文件。
- **禁止触碰**：`:core:*`、`:feature:*`、`config/redlines-baseline.json`（除 `-UpdateBaseline` 收紧外）。
- **核心动作**：4 处 `!!` 替换为 `?: throw SiteException.ParseError(...)` / `ComicUrl.requireParse(..., siteId)`；将漏扫的 8 个类纳入各自 ICU 测试（优先改为自动扫描同包全部生产类静态 `Regex` 字段）。
- **验收命令**：`.\gradlew.bat :sites:video:test :sites:comic:test :sites:gallery:test :sites:audio:test --no-daemon` + `check-redlines.ps1`。

#### PR 1.2：`:sites:video` 高危功能与认证修复（注意 0 余量文件先拆辅助类！）
- **先拆再改（避免撞 0 余量天花板）**：
  - 为 `HanimeSitePlugin`、`MissavSitePlugin`、`JableSitePlugin`、`PornhubSitePlugin`、`RouvideoSitePlugin` 分别抽离轻量 `*VideoSource.kt`（或 `*LinkResolver.kt` ≤180 行）承载 `loadDetail(url, allowCache)`、`refreshStreams`、`refreshDownloadStreams`（强制 `allowCache = false`）；`R34vVideoSource.kt`（89 行）直接补 `refreshStreams`。
- **同步修复**：
  - `Pornhub`：`resolveGetMediaEndpoints` 失败记 `RavenLog.w` 并抛 `ParseError`；补 `/tags/<slug>` 与 `/` 链接路由。
  - `Jable`：显式 `hostRouter = HostRouter.Standard(listOf("jable.vip"))`；补 `/models/` 降级搜索。
  - `R34V`：登录改用 `RequestSessionScope.ISOLATED` 候选会话快照写入并包 `IOException`。
  - `Hanime1`：`WebViewCookie.requiredCookies` 改为真实账号会话 Cookie 集合（移除 `cf_clearance`），`hasHanimeSessionCookie` 移除 `cf_clearance`。
  - `Cospie`：`submitAgeConfirmation` 改走统一 `IOException`/429；`currentAuthState()` 改为本地状态判定不再同步打网。
  - `AsmrPleasure`：修 `L29` raw string 正则误转义；`Hohoj` & `AsmrPleasure` 放宽单台 CDN 为同父域子域白名单（`*.ggjav.com` / `*.shounen.xyz`）。
- **必补单测**：6 站 `refreshStreams` 验证发出请求 `allowCache == false`；`Hanime1` 仅剩 `cf_clearance` 时 `isAuthenticated == false`；`Jable` `hostRouter.candidateHosts()` 不含 `jable.tv`；`Pornhub` `get_media` 失败抛 `ParseError` 且 `/tags/` 可解析；`AsmrPleasure` 含转义斜杠 URL 解析。

#### PR 1.3：`:sites:comic` 传统与连载高危功能修复
- **先拆再改**：改 `NhentaiSitePlugin.kt`（0 余量）前先抽 `NhentaiDetailParser.kt`；改 `WnacgSitePlugin.kt`（0 余量）前先抽 `WnacgParser.kt`。
- **核心动作**：
  - `JmcomicSitePlugin.kt:773`：`mediaDomains` 补齐 `ALL_HOSTS` 基域（含 `18comic.ink`/`jmcomic-zzz.one`），并补 403/200 响应体 CF 挑战检测；补单测 `descriptor.matchesMediaHost("cdn-msp4.18comic.ink") == true`。
  - `GuazimanhuaSitePlugin.kt`：`LinkResolver.canonicalize`/`resolve` 优先处理 `chapter.php?id=`，`mirrorHosts` 补 `guazimanhua.com`/`m.guazimanhua.com`，`search` 拦截空白 query。
  - `Nhentai`：详情封面优先 `cover` 回退 `thumbnail`，`galleryPages` 补填 `thumbUrl`。
  - `Hitomi`：覆写 `reloadUrlOnError`（附 `?reload=1` 限次重试），`galleriesindex/version` 禁缓存；实网复核后按 `haswebp`/`hasavif` 选图 `[INFERENCE]`。
  - `E-Hentai`/`ExHentai`：实网复核后修正 `toplist.php` 的 `tl` 参数与 `EhOriginalImage.kt:103` H@H 非 443 端口校验 `[INFERENCE]`；`importCookies` 区分 429/509 与 `AuthRequired`；`?nl=` 改为链式追加；统一修复 EH/nhentai/Hitomi 连字符标签正则（保留 `-`）。

#### PR 1.4：`:sites:gallery` 共享引擎与单站 P1 修复
- **共享引擎（注意 `WordPressPhotoDetailParser`、`GalleryUrlUtils` 余量为 0，先抽短助手确保净行数 ≤ 上限）**：
  - `WordPressPhotoCardParser.kt:48-53`：`scopedRoot != null` 时即使 `scopedCards.isEmpty()` 也不回退全页扫描；同步为 `NudeBird` 搜索/分类配主内容容器选择器。
  - `WordPressPhotoDetailParser.kt:105` & `GalleryUrlUtils.kt:247`：`allowedUrlSubstrings` 仅校验 `host + encodedPath`（去 query/fragment）；`NextJsRscUuidPayload` 正则基于 `spec.cdnPrefix` 动态构造。
  - `WordPressPhotoEngine.kt:418-428`：对 `>32` 内容分页改为按需稀疏加载或分段回退（对齐 `MAX_SPARSE_WALK_PAGES = 64`），不再一刀切拒开整本。
- **单站补丁**：
  - `XxCosplayRoutes.feedUrl` 按 `SearchScope` 自动推导 `section`；`GalleryEpic`（0 余量，先抽 `GalleryEpicDirectory.kt`）修复非数字 `CHARACTER` 崩溃与 `/` 根路径；`CosplayteleLinkResolver.canonicalize` 先归一化 HTTPS、`CossoraAesProtocol` 封面失败降级为空封面；`FoamGirl` 放宽扩展名至 `jpe?g|png|webp|gif|avif|bmp` 并支持 `/page/N/` 尾斜杠；`4KHD` 补 `i1..i3.wp.com` 并修 `extractEyeViews`；`4KUp` 补 `contentPageLinkSelector`；`Everia` 补 `LISTING_TAGS`。

---

### Stage 2：协议健壮性与容错加固（`Staged Refactor`）

1. **`MirrorLeaseRouter` 冷却降权（`:core:site-spi`）**：新增 `orderedCandidates(routeKey, maxAttempts)` 按「活跃健康 → 其余未冷却 → 冷却中按剩余时间升序」排序，接入 `Copy210CooldownState`、`CopyHotFallbackStrategy`、`Relamanhua`、`Manwa2`、`Baozimh`。
2. **连载漫画统一错误优先级、订阅禁缓存与除幽灵页 1（`:sites:comic`）**：
   - 全部 6 站 `SeriesSource.loadChapters` 传 `allowCache = false`（拷贝/热辣同时绕过 `detailCache`）；移除 5 站 `pages.size.coerceAtLeast(1)`；
   - 统一错误优先级（保留 `Forbidden(isChallenge=true)`/`AuthRequired(401)`，对 401/404 短路不惩罚健康节点）；拷贝/热辣登录非 2xx 继续换节点；`CopyDesktopHtmlStrategy` 改用 `throwIfNotSuccessful` 且不覆盖 Tier 1 的 210 挑战；
   - `Manwa2` 业务 API 接租约失效自愈、`base.js` 仅成功后写时间戳并允许封面首屏触发一次轻量刷新、`POST /api/cate` 有筛选条件禁降级 `/cate`；
   - `Hipmh` 章节第 1 页失败/缺 `data`/超 40 页/解码失败全显式抛 `ParseError`，`loadGalleryPage` 保留 `altLine`；
   - `Baozimh` `loadChapterImages` 接 `mirrorRouter` + 上限 + 错误优先级、补 503/200 挑战识别、去重 CDN 切换与搜索空态标记；
   - `Wnacg` 放宽 `declaredCount != imageUrls.size`、按后缀滤 `shoucang.jpg` 并接入 `MirrorLeaseRouter`。
3. **音声站传输层租约收敛（`:sites:audio`）**：抽离 `Asmr100ApiTransport.kt`（含租约健康节点记忆、透传 `fromCache`、统一 429 退避与 `LogRedactor.redactUrl`），消除 4 处 ~200 行重复循环；修作品缺失抛 `NotFound` 与裸根 `/` 路由；单测迁至 `runTest`。

---

### Stage 3：红线瘦身与基线棘轮收紧（`Staged Refactor`）

1. **高重复消重**：抽取参数化 `CopyHotCatalogSource`/`CopyHotAuthTransport` 消除 `RelamanhuaSitePlugin` ~450 行重复；增强 `ComicCommon.kt` 给 `Nhentai`/`Hitomi`/`Jmcomic` 统一复用；拆分 `VideoSiteSupport.kt`（590 行）并收口 5 站 `strictSiteUri()`；把 `GalleryEpic` 专属路由迁出 `WordPressPhotoRoutes`/`WordPressPhotoEngine`。
2. **分批拆解剩余超 250 行文件**（参照 `Iwara` 10 文件全 ≤202 行范式，先 >700 行、后 251–700 行），同时把 >3 分支静态 `when` 收敛为只读 `Map`。
3. **测试拆分与基线棘轮**：拆分 `R34vAndHanimeSitePluginTest.kt`（1253 行）与 `JavAndStreamVideoPluginsTest.kt`（686 行）；每批完成后运行 `.\scripts\check-redlines.ps1 -UpdateBaseline` 永久压低 `config/redlines-baseline.json`，并同步收紧 `ComicSitesUpgradeTest.kt:962` 守卫阈值。

---

## 四、通用验收命令与停机条件

```powershell
# 1. 全站点模块 + SPI 纯 JVM 单元测试
.\gradlew.bat :core:site-spi:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:audio:test --no-daemon

# 2. App DI 图与调试编译回归
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugKotlin --no-daemon

# 3. 仓库静态红线检查（拆解缩行后加 -UpdateBaseline 收紧基线，绝不允许为增行调高基线）
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\check-redlines.ps1
```

**停机/回退条件**：
- 任意 `[INFERENCE]` 条目在实网单样本复核中与推论不符时，立即停止该条目改动并以实测样本为准；
- 若单次修复造成 0 余量文件超限，先拆出小文件再改，严禁调高 `config/redlines-baseline.json`。
