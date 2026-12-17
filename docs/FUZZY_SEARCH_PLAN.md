# 全站模糊搜索实施方案（第 1 层 + 第 2 层）

> 本文档定义 Raven 41 站插件在 **单站搜索** 与 **跨站搜索** 中解决“精确词索引、语种差异、多词过严及 slug/名录直达导致 0 结果”的演进方案，严格遵循 [AGENTS.md](../AGENTS.md) 架构红线（严禁在 `:sites:*` 之外编写 `when (siteId)`）。

---

## 1. 问题诊断与 41 站检索机制分类

当前 `SingleSiteSearchRunner` 与 `CrossSiteSearchRequests` 向目标站点透传同一段用户原始 `input.query`。面对不同技术栈的 41 个站点，原始查询经常因站点服务端不支持跨语种、简繁体或模糊子串而直接返回 0 条结果：

| 类别 | 站点检索特征 | 典型代表站点 | 原始查询 0 命中常见原因 |
|---|---|---|---|
| **A. 精确词哈希 / B-Tree 索引站** | 按完整单词的静态索引或标签名查集 | `Hitomi`（`HitomiSearch.kt` 按 `SHA-256` 前 4 字节查 B-Tree） | 输入中文、词形偏差或片段（如 `巨乳`、`stocking` 少 `s`）完全不命中 B-Tree |
| **B. 英文 / 日文标签与通配敏感站** | 英文关键词或带通配符查询 | `E-Hentai`、`ExHentai`、`Nhentai`、`R34V`、`Iwara`、`Pornhub`、`LeakGallery`、英文图库站 | 输入中文词未转规范英文；`E-Hentai` / `ExHentai` 未带 `%` 前缀通配符导致前缀漏召回；`ASMR100` 日文/DSL 别名未命中 |
| **C. 简繁中文敏感站** | 繁体或简体站内全文检索（不自动简繁归一） | `WNACG`、`JMComic`、`嗨皮`、`拷贝/热辣`、`包子`、`瓜子`、`Hanime`、`MissAV`、`Hohoj`、`JavMenu`、`Rouvideo`、`Linovelib`、`Copynovel` | 简体输入搜繁体库（如“调教/調教”、“触手/觸手”、“丝袜/絲襪”）或繁体搜简体库导致 0 结果 |
| **D. 名录 / Slug 强依赖站** | `ALL`/作者/角色需站内目录或真实 ID/Slug | `GalleryEpic`（Coser/Character/Parody 目录）、`CosersLove`、WordPress `TAG` 归档、`拷贝/热辣`作者 | 关键词含空格/标点偏差或未命中目录分页/精确 Slug |
| **E. 多词严格 AND 站** | 空格分词按全部词严格交集 | WordPress Photo Engine 站点、`MissAV` | 含过多修饰词/括注（如汉化组名、`[中文字幕]`、年份后缀）导致整句 AND 为空 |

---

## 2. 总体架构与核心不变量

采用 **两层渐进回退**，确保不牺牲正常精准站点性能与体验：

1. **原查询优先**：任何站点首次请求都先发用户原始 `FeedRequest`，只有返回 `items.isEmpty()`（且未发生网络/认证/解析异常）时才触发模糊回退。
2. **SPI 声明驱动**：全部站点差异通过 `:core:site-spi` 的 `SearchSource` 能力字段与扩展方法声明，`:feature:browse` 仅根据声明调度，严禁出现 `when (siteId)`。
3. **请求预算封顶（防 41 站雪崩）**：
   - **跨站模式**：每站最多额外发起 **+1 次** 自动回退请求（从候选池按站点语言画像挑得分最高的 1 个改写词），受现有并发信号量（`Semaphore`）和站点 `HostPacer` 节流约束；
   - **单站模式**：第 1 页返回 0 条时，最多按优先级串联尝试 **+2 次** 回退变体，命中即停；
   - **目录/提示预解析请求**计入回退预算，并通过内存 `LruCache` 缓存映射结果。
4. **分页锁定不飘移**：回退一旦命中非空结果，将实际命中的 `effectiveQuery` / `effectiveScope` 写入 `SingleSiteResultState`（`activeSubmittedRequest`）与 `CrossSiteBucketState`（`effectiveInput`），后续 `loadNextPage` / `loadMore` 锁定该变体继续翻页。
5. **可解释透明反馈**：桶结果或单站结果带出轻量的“匹配来源标记”（如 `fallbackHint: String?`，展示“已按 `stockings` 匹配”或“已按繁体词匹配”），避免用户困惑结果为何和输入字面略不同。

---

## 3. 第 1 层设计：通用查询改写与自动降级回退（全 41 站收益）

### 3.1 `:core:site-spi` 契约扩展

在 [SiteCapabilities.kt](file:///D:/Raven/core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteCapabilities.kt) 中为 `SearchSource` 增加默认向后兼容的检索画像字段（新旧插件无需改动即可继承安全默认值）：

```kotlin
enum class SearchScriptHint { MIXED, ENGLISH_DOMINANT, ZH_HANS, ZH_HANT, JAPANESE }

data class SearchQueryProfile(
    val scriptHint: SearchScriptHint = SearchScriptHint.MIXED,
    val exactWordOnly: Boolean = false,
    val supportsWildcardSuffix: Boolean = false,
    val strictAllTermsAnd: Boolean = true,
)
```

- `SearchSource` 新增 `val searchQueryProfile: SearchQueryProfile get() = SearchQueryProfile()`。
- 各站点模块在自己的插件或共享基类（如 `WordPressPhotoEngine`、`ComicSitePlugin`、`VideoSitePlugin`）声明自身画像（例如：`Nhentai` / `Hitomi` / `R34V` 为 `ENGLISH_DOMINANT`；`WNACG` / `MissAV` / `Hanime` / `嗨皮` 为 `ZH_HANT`；`Copynovel` / `拷贝` 为 `ZH_HANS` 或 `MIXED`；`ASMR100` 为 `JAPANESE`）。

### 3.2 `:core:common` 查询改写器

新建纯 JVM 规则模块 `SearchQueryRewriter`（配合 [TagDictionaryLookup.kt](file:///D:/Raven/core/common/src/main/kotlin/com/raven/app/core/common/TagDictionaryLookup.kt)）：

1. **中 → 英 / 标签词典规范词转换**
   - 直接复用 `TagDictionary.canonicalEnglishSlugs(term)` 与 `expandSynonyms(term)`。
   - 若原词含中文且目标站为 `ENGLISH_DOMINANT` / `JAPANESE`：优先将多个词分段查词典拼成英文规范短语或标签词，作为首选回退候选。
2. **轻量内置简 ↔ 繁互转表 (`ChineseScriptConverter`)**
   - 在 `:core:common` 资源中维护轻量常用的单字简繁双射表（覆盖通用汉字约 2,500 常用字 + ACG 高频词表“萝莉/蘿莉、巨乳、人妻、调教/調教、触手/觸手、丝袜/絲襪”等，零第三方重依赖）。
   - 根据 `searchQueryProfile.scriptHint` 决定仅生成繁体变体（`ZH_HANT`）或简体变体（`ZH_HANS`），或者在 `MIXED` 下仅当转换结果与原文不同时生成 1 个变体。
3. **多词噪音剥离与放宽器**
   - 清理成对括注前缀/后缀（如 `[无修正]`、`(C104)`、`【汉化】`）、连续标点与多余空白；
   - 若多词严格 AND（`strictAllTermsAnd = true`）站点依然 0 命中，提取最长核心实词（长度优先、跳过高频虚词）组成精简查询作为最后 1 级第 1 层回退。

### 3.3 `:feature:browse` 统一调度

新增协作者 `AdaptiveSearchFallback`（由 `SingleSiteSearchRunner` 与 `CrossSiteSearchRunner` 共用，避免逻辑重复）：

- 接收 `(plugin, baseRequest, searchQueryProfile, tagDictionary, mode)`。
- 执行主查询 -> 若 `page.items.isNotEmpty() || page.hasMore` 直接返回；
- 否则按 `mode` 预算生成有序候选队列（去重且不等于原查询），依次执行直到底层返回非空结果，并记录实际采用的 `effectiveRequest` 与展示用 `fallbackQueryLabel`。

---

## 4. 第 2 层设计：精确匹配与目录型站点的专用模糊解析

在通用层之上，对本身检索方式苛刻的站点，通过 `:core:site-spi` 的可选接口 `FuzzySearchExpander`（或由 `SearchSource` 内部 `search()` 透明衔接）实现站点级精准解析：

```kotlin
interface FuzzySearchSource {
    /** Called only when primary exact search returns zero items. */
    suspend fun searchFuzzy(request: FeedRequest): FeedPage?
}
```

#### 4.1 Hitomi（`:sites:comic` — 彻底突破 B-Tree 精确词限制）
现状代码：[HitomiSearch.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiSearch.kt)、[HitomiFeed.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiFeed.kt)。
- **改造策略**：
  1. 当 `executeSearchIds` 返回空列表时触发 `fuzzyHitomiFallback`：
  2. 先把中文/别名分词通过 `TagDictionary.canonicalEnglishSlugs()` 尝试映射为 Hitomi `tag:<slug>` / `character:<slug>` / `artist:<slug>`，直接命中官方 `.nozomi` 文件（零额外解析成本）；
  3. 对纯 ASCII 词或词形有偏差词（例如 `stocking` / `futanar`）：从 Hitomi 已有标签目录分片或预置高频索引表按 **前缀 + 子串** 召回 Top-3 候选 `tag:<x>` 对应的 `.nozomi` ID 并取 **并集**，按最新/人气排序切片分页；
  4. **多词放宽**：若正交集 `included.intersect(...)` 在第 k 个词归零且词汇数 ≥ 2，保留核心前 2 个词重新求交作为降级页。

#### 4.2 E-Hentai / ExHentai（`:sites:comic` — 前缀通配与标签命名空间）
现状代码：[EhFeedQuery.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedQuery.kt)。
- **改造策略**：
  1. 原精确搜索在网页返回 0 结果且非限流/认证错误时：
  2. 对长度 ≥ 3 且尚未带 `$` / `%` 的普通单词按 EH 检索语法自动追加 `%` 通配符（如 `milf` → `milf%`）或使用词典映射的标准命名空间标签（如 `female:big breasts$`）重查一次；
  3. 仅重查 1 次，严格受现有 `EhSharedEngine` 的 `HostPacer` 速率保护。

#### 4.3 API / Slug 依赖型站点（`Iwara`、`ASMR100`、`拷贝/热辣`、`CosersLove`、`漫蛙2`）
- **Iwara**（[IwaraFeedSource.kt](file:///D:/Raven/sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraFeedSource.kt)）：当 `TAG` / `AUTHOR` 作用域或英文关键词 0 命中时，先调用 Iwara 原站 `/autocomplete/tags?query=` 或 `/search?type=user&query=` 接口把用户输入解析为真实 tag `id` / user `username`，再查询对应列表。
- **ASMR100**（[Asmr100Api.kt](file:///D:/Raven/sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Api.kt)）：中文关键词 0 命中时，先用中文/简繁词在 `GET /api/tags/` / `GET /api/va/` / `GET /api/circles/` 本地缓存索引中子串模糊匹配出真实 tag/VA/Circle ID，转成 `$tag:`/`$va:`/`$circle:` 构造 `POST /api/search/` 请求；或者去括注降级重试关键词。
- **拷贝 / 热辣**（[CopyHotApiSupport.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyHotApiSupport.kt)）：扩展作者/题材模糊解析——`AUTHOR` 找不到精确同名时，保留 `q_type=author` 第 1 个模糊近似作者并结合关键词结果去重展示；简繁输入均 0 命中时切繁简再请求 1 次。
- **CosersLove**（[CosersloveSitePlugin.kt](file:///D:/Raven/sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt)）：`/api/search.json` 为无挑战接口且支持返回 `coser` / `album`；当 `ALL` 无结果或仅匹配作品少时，补充遍历已缓存的 `coser` 名录子串筛选直达卡片。

#### 4.4 目录直达型站点（`GalleryEpic` 等图库站）
现状代码：[GalleryEpicConfig.kt](file:///D:/Raven/sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryEpicConfig.kt)、[WordPressPhotoEngineFeed.kt](file:///D:/Raven/sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngineFeed.kt)。
- **改造策略**：
  1. 当 `GalleryEpic` 在 `ALL` 作用域（或 WordPress 站点在 `TAG`/`AUTHOR`）返回空结果时：
  2. 对 `GalleryEpic`，并发拉取 `/en/cosers` + `/en/characters` + `/en/parodies` 目录页（利用 `LruCache` 缓存在线目录索引）并做大小写不敏感子串/连字符归一匹配，直接输出目录跳转卡片；
  3. 对 WordPress 图库站，支持在 `WordPressPhotoEngineFeed` 中把用户含空格关键词按 `tagPathSlug` 试探性回退 `/tag/<slug>/` 或 `/category/<slug>/`（已在部分作用域完成，统一并入第 2 层回退预算中）。

---

## 5. 分阶段落地计划（供后续 OMP 并行实施）

### Phase 1：跨站通用基建 + 第 1 层（改写与自动回退）
- **Worktree 1A**（`:core:common` + `:core:site-spi`）：
  - 新增 `SearchQueryProfile` / `FuzzySearchSource`；
  - 实现 `ChineseScriptConverter`（内置轻量简繁表）与 `SearchQueryRewriter`（词典中→英、简繁转换、多词剥离/降级）；
  - 编写完整纯 JVM 单测。
- **Worktree 1B**（`:feature:browse`）：
  - 抽出 `AdaptiveSearchFallback`，接入 `SingleSiteSearchRunner` 与 `CrossSiteSearchRunner`（并保持 `SingleSiteResultState` / `CrossSiteBucketState` 分页锁定命中查询）；
  - 在结果卡片头/状态行显示轻量自动匹配提示，添加完整 ViewModel + Runner 单测。

### Phase 2：第 2 层精确匹配站点改造（按模块并行 Worktree）
- **Worktree 2A（`:sites:comic`）**：声明全漫画站 `SearchQueryProfile`；实现 `Hitomi` 第 2 层 `.nozomi`/多词降级、`E-Hentai`/`ExHentai` `%` 通配回退、`CopyHot` / `WNACG` / `JMComic` / `Manwa2` / `Hipmh` 简繁与模糊增强。
- **Worktree 2B（`:sites:video`）**：声明全视频站 `SearchQueryProfile`；实现 `Iwara` 标签/用户联想解析、`MissAV` / `Hanime` / `Hohoj` / `JavMenu` 简繁与宽松关键词回退。
- **Worktree 2C（`:sites:gallery`）**：声明全图库站 `SearchQueryProfile`；增强 `GalleryEpic` 多目录并发模糊匹配、`CosersLove` Coser 名录兜底、WordPress 引擎多词放宽与 slug 试探。
- **Worktree 2D（`:sites:audio` + `:sites:novel`）**：实现 `ASMR100` 标签/声优/社团缓存模糊解析为 Kikoeru DSL 查询；实现 `Copynovel` / `Linovelib` 简繁互转与去噪回退。

### Phase 3：全量验证与实网对比验收
- 本地静态门禁与构建：`scripts/check-redlines.ps1`、`detekt`、全模块 unit tests、`:tools:site-canary:bundleSiteBase` 同步 `app/site-base.sha256`、`scripts/audit-stats.ps1 -Verify`。
- 实网回归基准：选取 15 个典型跨语言/精确词测试查询（中文搜英文站、简体搜繁体站、带括注长标题、片段词搜 Hitomi/EH/Iwara/ASMR100），通过 `:tools:site-canary` 对比改造前后“41 站平均有结果站点数”与“0 结果率下降幅度”。
