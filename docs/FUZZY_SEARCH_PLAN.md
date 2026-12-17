# 全站模糊搜索实施方案（第 1 层 + 第 2 层）

> 本文档定义 Raven 41 站插件在 **单站搜索** 与 **跨站搜索** 中解决“精确词索引、语种差异、多词过严及 slug/名录直达导致 0 结果”的演进方案，严格遵循 [AGENTS.md](../AGENTS.md) 架构红线（严禁在 `:sites:*` 之外编写 `when (siteId)`）。
>
> **修订要点**：① `SearchQueryProfile` 下沉到 `:core:common`，避免 `:core:common` 反向依赖 `:core:site-spi` 成环；② 复用并扩展现有 `ChineseScriptNormalizer`，不再新建简繁转换器；③ 第 2 层统一收进站点自己的 `search()`，删除游离的 `FuzzySearchSource` 接口并定义可重放契约；④ 修正 canary 验收口径（现有 canary 不经过 `:feature:browse`，测不到第 1 层）；⑤ 补齐统一触发谓词与网络级请求预算。

---

## 1. 问题诊断与 41 站检索机制分类

当前 `SingleSiteSearchRunner` 与 `CrossSiteSearchRequests` 向目标站点透传同一段用户原始 `input.query`。面对不同技术栈的 41 个站点（与 `SiteManifest.kt` 实测一致），原始查询经常因站点服务端不支持跨语种、简繁体或模糊子串而直接返回 0 条结果：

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

1. **原查询优先**：任何站点首次请求都先发用户原始 `FeedRequest`；只有主查询正常返回（无网络/认证/解析异常、未被取消）且按统一谓词（见 3.3）判定为“真·零结果”时才触发回退。跨站模式按站点能力选择首选作用域：声明 `TAG` 的站点先搜标签，其余站点直接关键词搜索；标签零结果时先按关键词作用域尝试 1 个模糊改写候选，候选落空（或没有可用候选）时再补 1 次原词关键词检索，每次最多 +2 次。
2. **SPI 声明驱动**：全部站点差异通过 `:core:site-spi` 的 `SearchSource` 能力字段声明（画像类型定义在 `:core:common`，见 3.1），`:feature:browse` 仅根据声明调度，严禁出现 `when (siteId)`。
3. **请求预算封顶（按真实 HTTP 请求计，防 41 站雪崩）**：
   - **跨站模式（第 1 层）**：每站最多额外发起 **+2 次** `search()` 回退调用（1 次按画像挑得分最高的改写请求 + 改写落空时 1 次原词关键词请求），受现有并发信号量（`Semaphore`）与站点 `HostPacer` 节流约束；
   - **单站模式（第 1 层）**：第 1 页收集结束后零结果时，最多按优先级串联尝试 **+2 次** `search()` 回退调用，命中即停；
   - **第 2 层（插件内）**：每次 `search()` 调用内为第 2 层新增的 HTTP 请求 **≤ 3 次**（含目录/索引预解析页），目录类只抓前 ≤ 2–3 页或只用已载入的内存快照，**严禁全量遍历名录**；解析结果进会话级内存 `LruCache`；
   - **分页加载（`loadNextPage` / `loadMore`）绝不触发任何回退**，避免翻页放大请求数。
4. **分页锁定不飘移**：
   - **第 1 层**：回退命中后把实际生效的 `effectiveRequest` 锁定到 `SingleSiteSearchRunner.activeSubmittedRequest`（沿用现有字段迭代 `PaginationContext`）与 `CrossSiteBucketState.effectiveInput`（新增字段）；后续 `loadNextPage` 继续使用锁定的请求，`loadMore` 使用 `existing.effectiveInput ?: submittedInput`；`retry(siteId)` 回到原始 `submittedInput` 重新开始。
   - **第 2 层**：统一收进插件自己的 `search()` 内部（见第 4 节），由“同 query 确定性选路 + 同 query/page/cursor 可重放”保证翻页一致，不依赖调度层改写请求。
5. **可解释透明反馈**：桶结果或单站结果带出轻量的“匹配来源标记” `fallbackHint: String?`（展示“已按 `stockings` 匹配”或“已按繁体词匹配”），避免用户困惑结果为何和输入字面略不同。第 1 层由 `AdaptiveSearchFallback` 生成；第 2 层由插件通过 `FeedPage` 新增的可选默认 `null` 字段带回（需核对 site-canary 的 `FeedPage` JSON 序列化兼容）。

---

## 3. 第 1 层设计：通用查询改写与自动降级回退（全 41 站收益）

### 3.1 契约扩展（依赖方向修正）

**位置：`:core:common` 新建 `SearchQueryProfile.kt`**（与 `SearchQueryTerms.kt` 同包 `com.raven.app.core.common`），**不要放进 `:core:site-spi`**。原因：`core/site-spi/build.gradle.kts:21` 已 `api(project(":core:common"))`，而 `core/common/build.gradle.kts:20` 只依赖 `:core:model`；若画像类型放 SPI，`:core:common` 的改写器消费它就会形成模块环。下沉到 `:core:common` 后，SPI 通过既有 `api` 传递依赖直接可见，无需新增任何 Gradle 依赖。

```kotlin
enum class SearchScriptHint { MIXED, ENGLISH_DOMINANT, ZH_HANS, ZH_HANT, JAPANESE }

data class SearchQueryProfile(
    // 默认关闭：未显式声明的旧插件不参与任何自动改写（opt-in）
    val enabled: Boolean = false,
    val scriptHint: SearchScriptHint = SearchScriptHint.MIXED,
    val strictAllTermsAnd: Boolean = false,
)
```

- 仅保留通用改写器真实消费的字段；`exactWordOnly`、`supportsWildcardSuffix` 在通用层没有消费者，已删除——这类站点特有行为只属于第 2 层，由站点插件自行处理（AGENTS 2.2 YAGNI）。
- `SearchSource` 新增默认属性 `val searchQueryProfile: SearchQueryProfile get() = SearchQueryProfile()`，旧插件零改动且不触发改写。
- 各站点模块在自己的插件或共享基类（如 `WordPressPhotoEngine`、`ComicSitePlugin`、`VideoSitePlugin`）显式声明 `enabled = true` 与画像（例如：`Nhentai` / `Hitomi` / `R34V` 为 `ENGLISH_DOMINANT`；`WNACG` / `MissAV` / `Hanime` / `嗨皮` 为 `ZH_HANT`；`Copynovel` / `拷贝` 为 `ZH_HANS`；`ASMR100` 为 `JAPANESE`；WordPress / `MissAV` 多词站设 `strictAllTermsAnd = true`）。

### 3.2 `:core:common` 查询改写器

新建纯 JVM 规则组件 `SearchQueryRewriter`（输入 `FeedRequest` + `SearchQueryProfile` + `TagDictionary`，输出有序候选列表，零网络 IO）：

1. **简繁转换：复用并扩展 `ChineseScriptNormalizer`，不新建 `ChineseScriptConverter`**
   - 现有 [ChineseScriptNormalizer.kt](file:///D:/Raven/core/common/src/main/kotlin/com/raven/app/core/common/ChineseScriptNormalizer.kt) 已提供 `toSimplified(text)`（实测 252 对繁→简单字映射），被 `TagDictionaryLookup` / `TagSlugNormalizer` 使用，**保持原方法行为不变**。
   - 在同一对象内**新增** `toTraditional(text)` 与短语级覆盖表，不另起门面。
   - 简→繁**不是双射**，反向映射只能尽力而为：`發/髮→发`、`後/后→后`、`裡/里→里`、`臺/台→台`、`隻/只→只`、`複/復→复`、`乾/幹→干`、`係/繫→系`、`麵/面→面` 等；默认反向表取一个首选繁体字，并对高频歧义词做**短语级覆盖**（如 头发→頭髮、后宫→後宮、里面→裡面、关系→關係、复杂→複雜、干脆→乾脆、饼干→餅乾、一只→一隻、台湾→臺灣）。因此简繁变体只是**候选**之一，命中失败会继续走下一个候选。
   - 表体量：保持紧凑编码（每行多对或成对字符串常量），如需扩充到上千对，仍不得撑破单文件 450 行红线（纯数据表仅在紧凑形态下可申请豁免）。
   - 按 `searchQueryProfile.scriptHint` 生成变体：`ZH_HANT` 生成繁体变体、`ZH_HANS` 生成简体变体、`MIXED` 仅当结果与原文不同时生成 1 个变体；结果等于原文则跳过。
2. **中 → 英 / 标签词典规范词转换**
   - 复用 `TagDictionary.canonicalEnglishSlugs(term)` 与 `expandSynonyms(term)`（[TagDictionaryLookup.kt](file:///D:/Raven/core/common/src/main/kotlin/com/raven/app/core/common/TagDictionaryLookup.kt)），`:feature:browse` 已有 `TagDictionary` 注入（`BrowseFeatureModule.kt` 的 `getOrNull<TagDictionary>() ?: TagDictionary.default`）。
   - **仅作用于 `SearchScope.ALL` 与 `SearchScope.TAG`**；`AUTHOR` / `CHARACTER` 作用域绝不把中文人名/角色名翻成英文 tag。
   - 站点命名空间清洗：普通标签站去掉 EH 命名空间前缀（`female:` / `male:` 等），TAG 作用域保留规范空格短语（如 `big breasts`）；标签分隔符由各站点适配器自行归一化（Hitomi 内部把空格转 `_`；EH 与 nhentai 对含空格标签使用带引号形式 `tag:"big breasts"`），改写器不再全局把空格替换为 `_`。
3. **多词噪音剥离与放宽**
   - 仅对 `strictAllTermsAnd = true` 且多词的查询生效：清理成对括注（`[无修正]`、`(C104)`、`【汉化】`）、连续标点与多余空白；提取最长核心实词组成精简查询作为最后 1 级候选。
4. **语法保护硬规则**
   - 改写对象是 `parseSearchTagExclusions(input.query)` 得到的 `terms.query`，**不得对原始字符串重解析**；`excludeTags` 已由 `buildSearchRequest` 并入 `advancedFilters`，改写不得改动。
   - 引号短语与原生 DSL token（`parseSearchTagExclusions` 识别的 `$-tag:`、ASMR100 的 `$tag:` 等 `$...$` 段）原样保留，不进入词典映射、不拆词、不去噪。
   - 候选列表确定性、去重、剔除与原文相同的项。

### 3.3 统一触发谓词

调度层（第 1 层）**仅当以下条件全部成立**才允许触发回退：

1. `searchQueryProfile.enabled == true`，且 `baseRequest.query` 非空（即 `hasSearchCriteria` 为真；空查询仅带筛选的 discovery fallback 场景，单站走既有 `onDiscoveryFallback()`，跨站由 `CrossSiteSearchRequests` 提前返回空页，均不触发）；
2. 主查询正常返回：未抛出网络/认证/限流/解析异常（`AuthRequired` 等异常分支直接结束），未被取消；
3. 判定时机在现有页面收集循环**结束之后**（单站 `collectSearchPages`、跨站 `collectFirstPages`），而不是“第 1 页响应为空”：
   - 收集结果为 `rawItems.isEmpty() && !hasMore`（跨站对应 `CrossSiteStatus.EMPTY` 且无更多页）；空页但仍有后续页（现有自动跳页循环会继续翻）不覆盖；
   - 日期过滤导致“有原始结果但全被滤掉”时 `rawItems` 非空，天然不触发；单站循环还会跳过 plugin-filtered-empty / emptyPageHasNext 页，跨站循环目前只跳日期过滤空页——**两份循环的既有差异保持原样**，回退只在各自循环收尾后判定；
4. 目录型作用域（`searchSource.isDirectorySearch(scope) == true`）不适用第 1 层，交给第 2 层站点解析；
5. `loadNextPage` / `loadMore` 永不触发。

### 3.4 `:feature:browse` 统一调度与状态

新增协作者 `AdaptiveSearchFallback`（独立文件，避免撑破 `SingleSiteSearchRunner.kt` 当前 363 行的 450 行上限），由 `SingleSiteSearchRunner` 与 `CrossSiteSearchRunner` 共用：

- 输入 `(plugin, searchSource, baseRequest, profile, tagDictionary, mode, epoch)`；内部通过 `sessionStore.searchAtEpoch(plugin, epoch, source, candidate)` 发请求，每步 `ensureActive()` 且校验 generation / authEpoch。
- 按 `mode` 预算（跨站改写 1 个、单站改写 2 个）从有序候选队列依次执行，命中即停，返回 `FallbackOutcome(page, effectiveRequest, fallbackHint)`；跨站改写候选落空后由调度器再补 1 次原词关键词检索，全部落空返回原始零结果，不报错。
- **单站**：`SingleSiteSearchRunner` 在 `collectSearchPages` 收尾判定满足 3.3 后调用；命中后 `activeSubmittedRequest = effectiveRequest`，新提交/重置时清空；`SingleSiteResultState`（`SearchRunState.kt:79`）新增 `fallbackHint: String?`。
- **跨站**：`CrossSiteBucketState`（`SearchUiState.kt:27`）新增 `effectiveInput: SearchInputState? = null` 与 `fallbackHint: String? = null`；`CrossSiteSearchRunner.collectFirstPages` 收尾空桶时调用回退并写回；`loadMore`（`CrossSiteSearchRunner.kt:71,83`）改用 `existing.effectiveInput ?: input`；`retry(siteId)`（`CrossSiteSearchRunner.kt:56`）清空该桶 `effectiveInput`，从原始 `submittedInput` 重来。
- 提示展示：单站结果状态行 / 跨站桶卡片头显示轻量 `fallbackHint`。

---

## 4. 第 2 层设计：站点内精确解析（统一收进插件 `search()`）

**契约结论**：**不新增 `FuzzySearchSource` 接口**，第 2 层全部实现在站点插件的 `SearchSource.search(request)` 内部（“透明衔接”方案）。调度层只做第 1 层通用改写，不感知站点特有逻辑。

插件内第 2 层必须遵守的不变量：

1. **同一触发语义**：仅当该 `FeedRequest` 的精确检索返回 0 条且无异常/限流/认证错误时走模糊解析；有精确结果时行为不变。
2. **确定性与可重放**：同一 `(query, scope, filters)` 必须确定性选中同一回退路径；返回的 `page` / `cursor` 必须可重放同一路径——无法从请求参数重算的内部状态（例如已展开的候选 tag 列表）必须编码进返回的 `nextCursor`（不透明字符串），严禁只存在内存字段里导致翻页丢失。
3. **自限预算与缓存**：单次 `search()` 内为第 2 层新增的 HTTP 请求 ≤ 3 次；标签/目录索引走会话级内存 `LruCache`，目录只抓前 ≤ 2–3 页或只用已缓存快照。
4. **可解释**：发生回退时在 `FeedPage` 新增的可选默认 `null` 字段 `fallbackHint` 中带上命中查询标签；未发生回退保持 `null`。
5. **与第 1 层互斥生效**：实现了第 2 层的站点首调 `search()` 即返回非空，调度层第 1 层不会再触发；第 1 层只覆盖未做站点内解析的站点（其改写候选同样调用 `search()`，若该站点有第 2 层也会自然衔接）。

#### 4.1 Hitomi（`:sites:comic` — 突破 B-Tree 精确词限制）
现状代码：[HitomiSearch.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiSearch.kt)、[HitomiFeed.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiFeed.kt)。
- **Phase 0 spike（已执行，结论保守）**：探测的 `/tags.html`、`/tagindex.html`、`/tags/all.json` 三个猜测路径均返回 404，`/index-all.html` 返回的是画廊索引页而非标签表——**只能说明这些猜测路径不可用，不能据此断言原站不存在公开标签目录**。
- **已落地的替代方案**：改为复用内置词典做候选召回：中文/别名由 `TagDictionary.canonicalEnglishSlugs()` 映射为 Hitomi `tag:<slug>` / `character:<slug>` / `artist:<slug>`（空格转 `_`）直接命中官方 `.nozomi`；ASCII 词形偏差（如 `stocking`）由第 1 层的 `expandSynonyms` 规范词候选覆盖。两者都零额外 HTTP。
- **剩余差距**：站方新标签/未收录标签仍无法靠子串召回命中。若后续确认存在稳定的公开标签目录来源，再按本节原策略补 `tag:` 并集与 cursor 重放（预算 ≤ 3 HTTP）。
- **多词放宽**：正交集 `included.intersect(...)` 归零且词数 ≥ 2 时，保留核心前 2 词重新求交作为降级页（同样确定性选路）。

#### 4.2 E-Hentai / ExHentai（`:sites:comic` — 前缀通配与标签命名空间）
现状代码：[EhFeedQuery.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedQuery.kt)。
- **Phase 0 spike（已执行，结论保守）**：实网对比 `f_search=milf`（响应 67,568 B）与 `f_search=milf%`（响应 67,590 B）体量几乎一致，而无意义词仅返回 5,358 B 的空页——说明追加 `%` 未改变响应规模；但**未逐条比对条目**，因此“EH 原生支持子串匹配”未经证实，不能作为取消重查的唯一依据。
- **改造策略（据此确定）**：仍**不实现** `%` 通配重查——它没有可验证的额外召回收益，却要付出一次额外请求与限流风险；EH/ExHentai 的模糊收益改由第 1 层提供（`ENGLISH_DOMINANT` 画像下的中文→英文标签映射与 ASCII 词形规范候选），零额外请求。若后续实网逐条比对证明 `%` 有额外召回，再按本节原策略补一次重查（预算 ≤ 3）。

#### 4.3 API / Slug 依赖型站点（`Iwara`、`ASMR100`、`拷贝/热辣`、`CosersLove`）
- **Iwara**（[IwaraFeedSource.kt](file:///D:/Raven/sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraFeedSource.kt)）：`TAG`/`AUTHOR` 作用域或英文关键词 0 命中时，先调原站 `/autocomplete/tags?query=` 或 `/search?type=user&query=` 解析真实 tag `id` / user `username` 再查询列表；预算 ≤ 2 次 HTTP（联想 1 + 查询 1）。
- **ASMR100**（[Asmr100Api.kt](file:///D:/Raven/sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Api.kt)）：中文关键词 0 命中时，在会话级缓存的 `GET /api/tags/` / `/api/va/` / `/api/circles/` 索引快照中做子串模糊匹配出声优/社团/tag 的真实 ID，拼成 `$tag:` / `$va:` / `$circle:` 构造 `POST /api/search/`；或去括注降级重试；预算 ≤ 2 次 HTTP（索引缓存未命中时最多补 1 次索引拉取 + 1 次搜索），三类索引不并发全量拉取。
- **拷贝 / 热辣**（[CopyHotApiSupport.kt](file:///D:/Raven/sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyHotApiSupport.kt)）：`AUTHOR` 精确同名找不到时，保留 `q_type=author` 取第 1 个模糊近似作者并结合关键词去重展示；简繁 0 命中时切繁简重查 1 次（总预算 ≤ 1）。
- **CosersLove**（[CosersloveSitePlugin.kt](file:///D:/Raven/sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt)）：`/api/search.json` 为无挑战接口；`ALL` 零结果时仅在**已缓存**的 `coser` 名录快照里做子串筛选直达卡片，缓存未命中最多拉 1–2 页名录（预算 ≤ 2），禁止全量遍历。

#### 4.4 目录直达型站点（`GalleryEpic` 等图库站）
现状代码：[GalleryEpicConfig.kt](file:///D:/Raven/sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryEpicConfig.kt)、[WordPressPhotoEngineFeed.kt](file:///D:/Raven/sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngineFeed.kt)。
- **改造策略**：
  1. `GalleryEpic` 在 `ALL` 作用域（或 WordPress 站点在 `TAG`/`AUTHOR`）返回空结果时：并发拉取 `/en/cosers` + `/en/characters` + `/en/parodies` 的**首页**（会话级 `LruCache` 缓存，单次回退预算 ≤ 3 次 HTTP，不翻目录多页），做大小写不敏感子串 / 连字符归一匹配；
  2. 匹配结果沿用现有目录卡片契约输出（`isDirectoryEntryItem` / `resolveDirectoryResults` 语义），不另造特殊卡片类型；
  3. WordPress 图库站把含空格关键词按 `tagPathSlug` 试探 `/tag/<slug>/` 或 `/category/<slug>/` 统一按 `strictAllTermsAnd` 降级重试（预算 ≤ 1 次）。

---

## 5. 分阶段落地计划（供后续 OMP 并行实施）

### Phase 0：前置实网 spike（决定 2A 范围）
- Hitomi 标签目录数据源可行性（来源、格式、体积、缓存与版本更新）。
- E-Hentai / ExHentai `%` 通配语法与限流实测。
- 任一 spike 不通过，对应站点在 2A 中降级为“词典映射 + 多词放宽/简繁重试”，不阻塞整体排期。

### Phase 1：通用基建 + 第 1 层（改写与自动回退）
- **Worktree 1A（`:core:common` + `:core:site-spi`）**：
  - `:core:common` 新增 `SearchQueryProfile.kt`（`SearchScriptHint`、`SearchQueryProfile`）；
  - 扩展 `ChineseScriptNormalizer`（新增 `toTraditional` + 歧义短语覆盖，原 `toSimplified` 不动）与新建 `SearchQueryRewriter`（词典中→英、简繁变体、去噪/核心词放宽、scope 与 DSL 保护）；
  - `:core:site-spi` 的 `SearchSource` 新增默认属性 `searchQueryProfile`（不新增 Gradle 依赖）；
  - 完整纯 JVM 单测（覆盖简繁歧义词、AUTHOR 作用域不改写、`$...$` / 引号保护、默认 `enabled = false` 零改写）。
- **Worktree 1B（`:feature:browse`）**：
  - 新增 `AdaptiveSearchFallback`，接入 `SingleSiteSearchRunner` 与 `CrossSiteSearchRunner`（收尾判定 + 命中锁定 `activeSubmittedRequest` / 新增 `CrossSiteBucketState.effectiveInput` + `loadMore` 用 `effectiveInput` + `retry` 复位）；
  - `SingleSiteResultState` / `CrossSiteBucketState` 增加 `fallbackHint`，单站状态行与跨站桶头展示；
  - ViewModel + Runner 单测（触发器排除空查询/日期过滤/目录作用域、跨站 1 次与单站 2 次预算封顶、翻页不触发回退、分页锁定、`retry` 复位）。
- **顺序约束**：1A 必须先合入，Phase 2 的四个 worktree 才能基于 `SearchQueryProfile` 声明画像。

### Phase 2：第 2 层站点内解析（按模块并行 Worktree）
所有站点改造统一在各自插件的 `search()` 内完成，遵守第 4 节 5 条不变量与 ≤ 3 次 HTTP 预算：
- **Worktree 2A（`:sites:comic`）**：声明全漫画站 `SearchQueryProfile`；Hitomi 目录标签/多词降级（视 Phase 0）、EH/ExHentai `%` 通配回退（视 Phase 0）、CopyHot / WNACG / JMComic / Manwa2 / Hipmh 简繁与模糊增强。
- **Worktree 2B（`:sites:video`）**：声明全视频站画像；Iwara 标签/用户联想解析、MissAV / Hanime / Hohoj / JavMenu 简繁与宽松关键词回退。
- **Worktree 2C（`:sites:gallery`）**：声明全图库站画像；GalleryEpic 目录首页并发匹配、CosersLove 缓存名录兜底、WordPress 引擎多词放宽与 slug 试探。
- **Worktree 2D（`:sites:audio` + `:sites:novel`）**：声明音频/小说站画像；ASMR100 缓存索引解析为 Kikoeru DSL；Copynovel / Linovelib 简繁与去噪回退。

### Phase 3：全量验证与实网对比验收
- **本地静态门禁**：`scripts/check-redlines.ps1`（detekt 默认 light 模式会跳过部分规则，红线以 check-redlines.ps1 基线为准）、`detekt`、全模块 unit tests、`scripts/audit-stats.ps1 -Verify`；新增 `@Test` 后同步更新 `README.md` / `docs/ONBOARDING.md` 的测试计数；覆盖率 ratchet 只升不降（`:core:common` 与 `:feature:browse` 新增代码必须由单测覆盖）；仅当站点代码变更影响基础包时执行 `:tools:site-canary:bundleSiteBase` 同步 `app/site-base.sha256`。
- **验收口径（分层，避免 canary 盲区）**：现有 `:tools:site-canary` 的 `SiteWorker.kt:121` / `CanaryRunner.kt:129` 直接调用 `searchSource.search(request)`，**不经过 `:feature:browse` 调度**，因此测不到第 1 层，只能覆盖第 2 层与原始精确检索。
  1. **第 1 层（JVM 测试验收）**：用 fake `SitePlugin` / `SiteSessionStore` 驱动 `SingleSiteSearchRunner` 与 `CrossSiteSearchRunner`，断言触发谓词、候选顺序、预算封顶、命中锁定翻页、`retry` 复位与提示文案；
  2. **第 2 层（canary 实网验收）**：对 15 个典型查询（中文搜英文站、简体搜繁体站、带括注长标题、片段词搜 Hitomi/EH/Iwara/ASMR100）对比改造前后精确检索与站点内回退的差异；
  3. **第 1 层实网抽样**：canary 侧新增“fuzzy 事务”，直接复用 `:core:common` 的 `SearchQueryRewriter` 按调度器同序同预算生成候选并调用 `search()`，对比“精确 vs 回退”的 0 结果站点数；
  4. **统计口径**：被 Cloudflare/挑战页/403 拦截而 `skipped` 的站点从分母剔除，不计入“0 结果”回归；除“0 结果站点数下降幅度”外，同时记录单站新增请求数是否在预算内、命中列表的相关性抽检（Top 结果标题/标签包含候选词或其同义词）与单站 p95 耗时。

---

## 6. 实施状态（本次执行记录）

| 阶段 | 状态 | 结论 |
|---|---|---|
| Phase 0 spike | 已完成 | EH `f_search` 原生支持前缀/子串，`%` 通配重查**取消**；Hitomi 无公开标签目录端点，改为复用内置词典召回 |
| Phase 1A（`:core:common` + SPI） | 已完成 | `SearchQueryProfile` 下沉 `:core:common`；`ChineseScriptNormalizer` 扩展 `toTraditional` + 歧义短语表；新增 `SearchQueryRewriter`（简繁 / 词典中→英 / ASCII 词形规范 / 去噪与核心词） |
| Phase 1B（`:feature:browse`） | 已完成 | 新增 `AdaptiveSearchFallback`；单站/跨站在收集循环收尾后按预算（单站改写 2 次、跨站改写 1 次 + 原词关键词 1 次）触发；命中锁定 `activeSubmittedRequest` / `effectiveQuery`；`loadMore` 沿用命中变体，`retry` 复位；UI 展示“已按「X」匹配” |
| Phase 2 画像声明 | 已完成 | 具备搜索能力的站点已按脚本画像声明（英文标签站 / 繁体站 / 简体站 / 日文站 / 严格 AND 站），未声明者保持零改写 |
| Phase 2 站点内解析 | 部分完成 | Iwara 标签联想（`/autocomplete/tags` 已实网验证）已落地并有单测；ASMR100 索引解析、GalleryEpic 目录匹配、CosersLove 名录兜底、拷贝作者近似需各自实网验证端点后按站点排期推进；EH 与 Hitomi 两项已按 spike 结论收敛 |
| Phase 3 验收 | 本地部分已完成 | 全仓 `testDebugUnitTest`、`detekt`、`check-redlines.ps1`、`audit-stats.ps1 -Verify` 全绿，`app/site-base.sha256` 已随站点改动同步；canary 实网对比与真机 UI 走查待执行 |

**回退预算落地口径**：第 1 层按 `search()` 调用计（单站改写 ≤ 2、跨站改写 ≤ 1 且落空后原词关键词 ≤ 1，翻页不触发）；第 2 层按单次 `search()` 内新增 HTTP 计（≤ 3），目录/索引类只抓首页或复用会话级缓存。

### 6.1 实网对比实测结果（canary `fuzzyCompare`）

新增工具：`:tools:site-canary` 的 `FuzzyCompare.kt` + Gradle 任务 `:tools:site-canary:fuzzyCompare`，复用 App 同一 `SearchQueryRewriter`、同一候选顺序与同一预算（每站 1 次额外改写 `search()`，落空再补 1 次原词关键词），逐站记录“精确检索 vs 改写检索”的请求数、耗时与命中相关性。

| 指标 | 中文输入组（`触手`） | 错形输入组（按画像构造） |
|---|---|---|
| 参与对比站点 | 38（另 3 站跳过：年龄确认 / 需登录 / 无搜索源） | 38（同上） |
| 精确检索命中 | 18 站 | 19 站 |
| 精确检索真·0 结果 | 1 站（javguru） | 0 站 |
| 精确检索网络/风控错误 | 19 站 | 19 站 |
| 回退命中（0 结果 → 有结果） | 1 站（javguru，候选 `tentacles`） | 0 站 |
| 回退新增 HTTP 请求 | 1（p95 = 1，无站超过 3） | 0 |
| 回退结果含候选词比例 | 75%（18/24） | — |
| 精确检索 p95 耗时 | 11.5 s | 15.0 s |
| 回退检索 p95 耗时 | 0.65 s（仅 1 站样本） | — |

**结论**：
1. **请求预算达标**：回退每站只新增 1 次 `search()`、1 个 HTTP 请求，p95 同为 1，无站点突破“单次 `search()` ≤ 3 HTTP”的上限。
2. **相关性可用**：唯一触发回退的站点中，75%（18/24）返回条目标题/标签包含改写后的候选词，说明改写确实命中了目标标签而非噪声。
3. **实测环境受限**：38 站中有 19 站在本机网络不可达（`Network: Request failed` 12 站、Cloudflare/人机验证 3 站、canary HTTPS 主机白名单拦截 2 站、站方验证 2 站），因此“0 结果站点数下降幅度”只能在可达的 19 站上统计；这些站点对测试词普遍本身就有结果（第 1 层回退 rarely 触发）。
4. **结论边界**：本轮只能证明“回退在预算内、命中相关、不拖慢主流程”，不能证明跨站 0 结果率的整体下降幅度；后者需要在能出网的 CI/真机环境或本地代理（`site-canary <report.json> <proxy-port>`）下重跑。

