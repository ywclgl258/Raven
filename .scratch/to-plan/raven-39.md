# Raven 39 站深度定制方案：图集、视频与原站账号

**建议首批把 Iwara、Hanime1 和 XXCosplay 做透。** 打开 Iwara 能切换视频与图库，在图库里搜索后返回仍停在图库；打开 Hanime1 能分清原站稍后看和本地稍后看；打开 XXCosplay，纯视频进视频详情，图文混合帖看完视频能回到原图。这三条路径分别检验媒体分流、账号边界和混合详情。它们都不需要先为新站做登录。

**Planned against:** `main` at `b249d4e2879de92bc7879b215cd99aec84445882`\
**Local state:** 交付路径无冲突；工作树有未提交的浏览页修复及文档改动，未纳入提交基线。\
**适用范围：** Raven 1.1.5（46）· 21 模块 · 39 个在线站点，不含本地库。**这是方案，不是已上线清单。**

**快速定位**　[四批路线](#approach) · [图视频与账号](#planning-decisions) · [视频](#视频站) · [漫画](#漫画站) · [连载](#连载漫画站) · [写真](#写真站) · [音声](#音声站) · [轻小说](#轻小说站) · [写回](#手动写回) · [验收](#acceptance-coverage)

## Approved source contract

- 给清单内每个站点一条独立、可验收的改进路径。保留已有频道、首页内容架、播放、阅读和本地资料库；不以换皮或新增按钮数量衡量定制。
- 同站可以同时有视频、图片，也可能只是图集带视频。按作品及频道的实际能力决定入口，不把已接入的功能当新增，不按分组强制跳页。
- 允许为**额外的免费功能**接入可选登录。已有账号先复用；未接入的站点先核实价值和权限。账号认证、年龄确认、原站安全验证分别处理。
- 用户已选择**规划手动写回原站，每次由用户明确操作**。收藏、取消收藏、关注、取消关注等动作逐项开放；不自动同步，不把登录、阅读、点赞本地作品或选择本地片单当成远端授权。
- 本轮交付仅为本地 Markdown。下文的开发、联网取证、真人授权、写入试验和上线均属后续工作，不由这份文件直接授权。

## Approach

| 批次 | 用户可感知的变化 | 进入下一步的条件 |
|---|---|---|
| 一 · 先打通代表路径 | Iwara 双流、Hanime1 两套稍后看清楚分开、XXCosplay 三类详情。先用已有数据和离线夹具。 | 同号异类不会被误合并；登录前后权限准确，退出不残留私有列表。 |
| 二 · 覆盖其余站点 | 先补 PixiBB、Cosplaytele、CosersLove；再以 E-Hentai、拷贝漫画、GalleryEpic、ASMR-100、拷贝轻小说验证目录、追更、续听、续读，逐组铺开。 | 每站按自己的验收例交付；某一站的分页、账号或网络问题不阻塞无关站。 |
| 三 · 免费账号增量 | 先验证原有账号的原站个人列表，再验证新登录候选。只有证据充分的站才出现入口。 | 本人能读、换号隔离、空态与过期可区分；缺证据保留公开浏览。 |
| 四 · 按动作开放写回 | 第一候选是 Hanime1 原站稍后看，其次为 Iwara 关注、拷贝漫画原站收藏。顺序是验证优先级，不是支持承诺。 | 有状态查询、明确目标与权限；取消不写，确认至多一次写入，失败能查证。未通过的动作只读。 |

同批不等于一起发版。先交付不依赖新接口的能力。每站的**现有**指代码或现有夹具可定位；**建议**是交互设计；**待核**只表示可验证假设，不表示原站今天可用。此次没有用真实账号访问原站或更改数据。

## Guardrails

- 沿用完全免费收录标准。若确认存在付费墙或 VIP 专享内容，暂停该站扩展，单列收录复审，不拿登录或“只筛免费项”替代复审。不因一次 403、超时或探针失败直接下架，先对照真实浏览器。新增站不允许强制登录才能正常浏览或阅读；ExHentai 是存量门禁，不外推。
- 凭证仅由 `SessionVault` 加密保管，不保留明文密码；不进入 CDN、外部播放页、更新器、日志、备份或示例。真实登录、年龄确认和验证码由本人操作，不绕过，不索取账号。无痕下不发起新增原站写操作，不持久化新增的私有列表和浏览痕迹。
- 保留 Dark Obsidian / Raven Crimson 设计令牌。先顶栏、后分栏，播放不自动全屏。一个操作面板只做一层确认，不叠弹窗；按钮要有可读的站名、动作和状态，不只靠颜色或锁图标。
- 不新增 39 套 Screen，不用跨模块 `when (siteId)` 或可变 `SiteRegistry.current`。插件表达差异，现有模块承载业务；复用站点请求、分页、标签和无状态 UI。无实际消费者不建通用框架。遵守 AGENTS.md 的 80 行 Composable、350/450 有效行、纯数据表例外及参数限制，不抬基线。
- 不改版本、签名、站点数或数据表结构，不自动提交、推送、打标签、发布或分发。事实偏差限一次集中诊断、最多两轮对应修正；普通实现修复另计。未知重叠先停查，权限扩大、凭证边界变化、不可逆迁移或预算耗尽须停下重审，保留原工作。

## Planning decisions

### 五种实际路径，不能只看站点主分类

| 站点 | 现有证据 | 应该露出的入口 | 不应该做的事 |
|---|---|---|---|
| Iwara | 主视频，另有图库、图库榜和两类关注。首页目前主要取视频。 | 顶栏下「视频 / 图库」，分开记列表位置和搜索类型；登录后进入对应关注。 | 不把视频趋势榜换个标题当图库榜。 |
| PixiBB | 首页、写真、视频分区，关键词走共同搜索；有站外分集。 | 首页按分区浏览；搜索写「全部结果」，按真实作品类型开图集或视频。 | 不把当前页本地筛选说成全站视频搜索，不向站外带账号。 |
| XXCosplay | 同一归档可出现纯图、纯视频、混合帖；视频有分段链接。 | 三类卡片分别进图集、视频详情、带视频列表的图集。 | 不把混合帖拆成重复作品；不在列表逐条预取详情。 |
| Cosplaytele | 「含视频写真」本身仍是图片类，详情提供内嵌视频。 | 图集角标、详情视频入口、播放返回原图。 | 没有独立视频流证据，不造「最新视频」分页。 |
| CosersLove | 主声明是图片；视频站点地图能产出 VIDEO，失败时可能退到图集 HTML。 | 先按真实目标分派，明确「视频」与「含视频图集」的差异。 | 不只改声明；不把回退图集扔给播放器。 |

前四站显式声明 `DUAL_MEDIA`，第五站属声明与实际产出需对齐。双媒体不代表双搜索。ASMR-100 复用视频传输处理**音声**，不计入五站；视频封面、预览图也不等于独立图集。

### 登录后多了什么

已有 **9 站账号认证：8 站可选、1 站存量全站门禁，按凭证归属计 7 组**。以下“待核”列必须分别取证；读通不等于能写。其余 30 站中，Cospie 是年龄确认，另外 29 站没有本次确认的账号适配。无证据的站不显示空的「我的」页。

| 站点 / 认证 | Raven 已接入 | 待核的个人读取 | 可验证的手动动作，不默认开放 |
|---|---|---|---|
| Hanime1 · 网页会话 | 喜欢、稍后再看、订阅三条频道 | 单条保存状态、空列表与过期 | 加入 / 移出原站稍后看；喜欢另验 |
| Rule34Video · 表单 | 可选登录、作者和角色目录 | 本人收藏、关注作者，与公开推荐区分 | 收藏 / 取消收藏 |
| Iwara · 令牌 | 关注视频、关注图库 | 作者关注状态；公开播放列表与私人列表分别核验 | 关注 / 取消关注作者，不自动编辑播放列表 |
| E-Hentai · 网页会话 | 我的关注、原站标签设置入口 | 原站收藏分组、条目归属 | 指定分组收藏 / 移除；不代改原站标签规则 |
| ExHentai · 同组凭证 | 登录后还要确认该站访问资格 | 在本站独立验证同类列表 | 不继承 E-Hentai 的写权限 |
| 拷贝漫画 · 令牌 | 可选登录、本地追更 | 原站收藏、历史；历史只读 | 收藏 / 取消收藏，不自动开启追更 |
| 热辣漫画 · 令牌 | 独立登录、免费目录筛选 | 个人书架、作品状态 | 加入 / 移出原站书架 |
| ASMR-100 · 令牌 | 账号及音轨、字幕、续听能力 | 在听 / 听完 / 重听，以实际托管站为准 | 明确选择听单状态；播完不自动改 |
| 拷贝轻小说 · 共享令牌 | 分卷、登录和锁卷错误区分 | 小说书架，独立于漫画 | 加入 / 移出小说书架，不代开通权限 |

**新增登录只先验证三个候选。** nhentai 的收藏数并非个人收藏接口；JMComic 有本地追更，先证明原站书架的独立价值并排除镜像泄露；PixiBB 路由排除登录页不代表支持账号，应先证明跨域作品有统一的免费个人列表。没有身份和增量功能的双重证据就不建登录。其他站按公开体验改进，后续新增候选复用同一准入规则。

### 两个容易误解的动作

1. **本地收藏不会上传。** 详情主按钮沿用本地行为；「更多 → 原站账号 → 收藏到原站」另开确认，写明目标站、当前账号的脱敏标识、作品和分组。移除、取消关注也逐次确认。仅支持读取时只显示列表或已核实的状态，不呈现可点击假按钮。
2. **原站记录不会自动导入。** 从原站书架点开作品，只有用户再点「收藏到本地」才生成本地收藏。原站移除不删本地副本，退出清除原站私有视图但保留用户主动保存的本地项目。跨站搜同作只给候选，不按标题合并作者、版本、收藏或进度。

## Implementation context

### 代码归属和阅读方式

所有路径相对 `D:/Raven`。下文短文件名在所属模块 `src/main/kotlin/com/raven/app/` 下，依次进入 `core/model`、`core/sitespi`、`core/network`、`core/security`、`feature/模块名` 或 `sites/组名`；站点组名为 video、comic（含连载）、gallery、audio、novel。测试在同模块 test 或 testDebug 下。标“拟增”的名字是设计，不是现有接口。

- **清单和契约**：`core/model` 的 `SiteManifest.kt:34-84` 定义顺序，`SiteModels.kt:23-38` 定义账号归属。`SiteDescriptor.kt` 的 sections、featuredSectionIds、searchScopes、supportedKinds 与 `core/site-spi` 的 `SitePlugin.kt:24-41`、`SiteCapabilities.kt` 一起描述可用能力。`SiteChannels.kt:17-27` 的 featuredSections() 只补足到五项，不加第二套快捷入口。
- **浏览和分派**：`feature/browse` 的 `HomeDestination.kt` 选布局，插件 loadHome 决定内容架；`SiteDirectoryScreen.kt` 承载目录。发现页已有类型选择。`SearchSites.kt` 的跨站目标过滤不等同于单站媒体请求。`MediaNavigation.kt:22-30` 按作品 kind 跳转；`MediaModels.kt:87` 的 compositeKey 仍为 siteId:id。
- **账号和传输**：`feature/settings/SiteAccountViewModel.kt`、`auth/SiteAuthWebPolicy.kt`、`auth/SiteAuthVerification.kt` 负责现有登录和验证入口；`SiteSessionStore.kt`、`SessionVault.kt` 负责会话；`core/network` 的 `SiteHttpClient.kt`、`SiteHttpExchange.kt`、`ChallengeFallbackHttpClient.kt` 负责请求与挑战回退。AuthProvider 不是收藏写入接口。
- **已有业务**：`feature/library/SeriesFollowSyncRunner.kt` 已用 loadChapters 更新追更；本地片单、标签订阅、保存搜索不重建。`feature/reader/GalleryDetailNavigation.kt`、`feature/player/PlayerShareActions.kt` 有跨站搜同作入口，不等于实体已关联。
- **依据优先级**：源码与插件测试高于旧表格。`docs/SITE_CHANNELS.md:94-100` 是播放列表、听单和拷贝收藏的线索，不是在线证明；轻小说空表、旧计数和 `docs/SITE_PLUGIN_GUIDE.md:75` 不完整双媒体示例不作清单。准入遵守后者第 74 行。

### 工作树与实施起点

方案只新增本文件。按路径排除现有 docs 下 APK_SLIMMING_PLAN、JAV_GURU_MIRRORS、NATIVE_SOURCE_VALIDATION、JAV_GURU_NATIVE_PLAYBACK、PLUGIN_MEDIA_DOMAIN_PLAN、SOURCE_REPOSITORY_PLAN 六份旁支文档，均不是本方案的接口依据。按内容隔离 README、ONBOARDING 的测试计数和上一轮浏览页改动：browse 构建文件、BrowseCredentials、CinemaFeedList、CinemaStates、GalleryFeedGrid、HomeFeedLoader、HomeFeedStateFlow、HomeViewModel、SiteChannelShortcuts、SiteFunctionsScreen、SiteFunctionsViewModel、HomeScreenshotTest、HanimeChannelAccessTest。它们未提交，不能作为 HEAD 的行为证明。

后续从已核实的独立干净基线开始；不清理、暂存、覆盖或直接依赖上述改动。与快捷项权限相关的任务仅做兼容回归，不另写第二套锁判断。若实施时仍有同路径工作，先由原负责人独立集成或隔离，再核对行为和测试，未解决不改动重叠文件。

## Implementation slices

**任务图与并行方式。** 每个 Task ID 是可单独验收的行为；Depends on 仅列行为依赖，none 表示独立起点。先由集成人核实基线并指定负责人。媒体负责人可做 M1，账号负责人可做 A1，阅读负责人可做 N1，插件负责人可按组并行准备各无前置任务的站内解析与夹具。只在各自文件和测试内工作；交叉前停在通过本组检查的位置，不先接入尚未合并的能力。

**共享文件单写者。** 同一组的通用测试、VideoArchiveSites、CopyHotGallerySource、WordPressPhotoEngine 由对应组负责人串行修改；core/site-spi 的 SitePlugin、SiteCapabilities、SiteHttpRequest 由契约负责人负责；浏览端 HomeDestination、SiteDirectoryScreen、SearchRules 和首页锁态接线由浏览负责人负责；阅读、播放的详情操作区和文档、统计各指定一名集成人。设备、同一登录会话、Gradle 工作流独占。文件冲突不制造行为依赖，跨任务合入后重跑受影响检查。

**校验记法。** 下列代号代表从 D:/Raven、JDK 17 和项目 Android SDK 下执行的确切任务。各站先在指定测试类用模拟 HTTP 复现“验收”输入，再用实际入口做同样的界面断言；新增界面状态在所属 feature 测试补例。每项完成标准是步骤和断言成立、所列命令成功、实际覆盖新增用例而非零测试。站点用例默认使用合成数据，所有“待核”适用下述取证规则。

| 代号 | PowerShell 命令（列出 Gradle 内层任务，代理执行时须由 gradle-run 托管） |
|---|---|
| K | `.\gradlew.bat :core:model:test :core:site-spi:test :app:testDebugUnitTest` |
| B | `.\gradlew.bat :feature:browse:testDebugUnitTest` |
| V | `.\gradlew.bat :sites:video:test` |
| C | `.\gradlew.bat :sites:comic:test` |
| G | `.\gradlew.bat :sites:gallery:test` |
| A | `.\gradlew.bat :sites:audio:test` |
| N | `.\gradlew.bat :sites:novel:test` |
| R | `.\gradlew.bat :feature:reader:testDebugUnitTest` |
| P | `.\gradlew.bat :feature:player:testDebugUnitTest` |
| L | `.\gradlew.bat :feature:library:testDebugUnitTest` |
| S | `.\gradlew.bat :core:security:testDebugUnitTest :feature:settings:testDebugUnitTest` |
| H | `.\gradlew.bat :core:network:testDebugUnitTest` |

**公开能力取证规则。** 凡依赖新上游行为的部分先取同一入口首页、有效次页和终止/空页，或详情成功与缺字段各一例；保留取证日期、站点、公开路径形状、脱敏字段和结果，不存私人响应。翻页须有新 ID、正确排序且终止，不凭满页猜 hasMore；失败只保留已证实的入口，标示缺页或不可用。已有夹具能证明本地改进时不等外网。遇挑战单独记录，不能判定为空列表或已登录。

### 共用路径

**Task ID:** `M1` · **Depends on:** `none`\
**图视频身份与路由。** 由模型与浏览负责人在 MediaModels.kt、MediaNavigation.kt、SearchRules.kt 和 SitePluginContractTest.kt 核对插件输出。先投喂同站同号的 PHOTO 与 VIDEO、两段不同视频、同一作品重复卡及旧收藏链接；比较从频道、搜索、历史重开的目标。临时列表用站点、作品类型、原生 ID 和必要的分段标识去重；不全局替换 compositeKey。若真实持久化 ID 冲突，先停该站混排和新增保存能力，保留原分流，另审迁移，不丢旧数据。**验证 K+B**：SearchResultIsolationTest 与路由用例必须在错误合并时失败，旧链接仍回原对象，音声不变成视频。

**Task ID:** `M2` · **Depends on:** `M1`\
**单站媒体选择。** 沿用 ExploreLanding 的视觉；仅在插件能分别执行两种查询时，由 SearchSession、SearchRunState、SearchInputEditor、SearchHistoryActions、SearchRules 把所选 mediaKind 连续传到 FeedRequest。用 SearchSites 保留跨站原语义。不由 DUAL_MEDIA 猜双搜索；需额外声明时只在 SearchSource 追加默认空的可选种类集合，Iwara 首个消费。**验证 B+K+V**：SearchViewModelTest、SearchSavedShortcutsTest、IwaraRequestContractTest 对同一关键词切类型、翻页、恢复保存搜索、切到单类型站，断言旧响应不回填、单站重置、跨站范围不变。

**Task ID:** `A1` · **Depends on:** `none`\
**账号隔离先验。** 在 SiteAccountViewModel、SiteSessionStore、SessionVault、BrowseCredentials 和真实 FeedSource 边界验证游客→A→退出→B。区分 accountId（凭证归属）、siteId（业务站）、已验证账号主体、authEpoch（本轮会话）及 challengeEpoch（仅验证变化）。EH/EX 共 EH 桶，拷贝两站共 MANGACOPY 桶；退出刷新同桶两端，授权仍逐站判定。权限取 currentAuthState 与整站/频道门禁，首页成功不代表登录。**验证 S+H+B+K**：SiteAccountViewModelTest、SessionVaultTest、SessionCacheInvalidationBindingTest 与浏览回归中延迟 A 的响应直至 B 就绪；列表、图片缓存、推荐、备份、日志无 A 的私人标记，退出立即收起私有内容，旧请求取消或丢弃。跨域重定向和外部媒体不携凭证；验证通过不能解锁账号。任一反例阻止新增个人读取及写入。

**Task ID:** `N1` · **Depends on:** `none`\
**续读按媒体分派。** 以 NovelReaderProgressDelegate.kt 的章节序号与章内位置为输入，先用相同作品在 GalleryReadingShelves.kt、HistoryRows.kt、ProfileScreen.kt 和 ProfileActivityShelf.kt 捕获导航目标；这些入口存在直接 openReader 的风险，先证实再改。由原有导航共用类型判断：小说进 RavenRoute.NovelReader，漫画保留原读图路径；目录变化无法稳定映射时回目录提示，不按图片页码猜章。**验证 R+B+L+K**：NovelReaderViewModelTest 及各入口导航测试对第二章中段、缺章、旧记录、普通漫画逐一断言；四个入口分别测，先完成共同分派，未复现的调用点只留回归。

**Task ID:** `S1` · **Depends on:** `none`\
**连载更新不误报。** 沿用 SeriesSource.loadChapters、SeriesFollowSyncRunner.kt 与 SeriesFollowWorkbench.kt；在现有追更入口显示“接着读 / 有新章 / 本次目录不完整”，不混用原站书架。采用站内稳定章节标识；临时空表、截断和重排不清进度、不推进同步基准。**验证 C+L+R**：NewSerialComicSitesPluginTest、GalleryDetailSerialResumeTest 与同步用例输入旧目录、倒序、重复项、截断、恢复后新增一章；收件箱只出现一条新章，未完章节仍可续读。

### 视频站

12 站。选项写在插件的内容频道或目录里；主界面不写站点分支。每张卡片的测试类在原模块就地扩展，验证代码另覆盖表述中涉及的界面。

#### 01 · Hanime1 `hanime1` ｜ 把原站片单与本机片单讲清楚

最新、排行和三个账号快捷项已经存在。将三项归到「原站账号」，从原站稍后看进入播放页仍标注来源，本地同名操作标「本地」。

- **集成前置**：先由原负责人独立合入快捷锁定修复或核实等价行为，通过 HanimeChannelAccessTest；当前工作树结果不能代替此检查。
- **验收**：游客、登录、退出依次检查首页和全部频道：分别锁 3、0、3 项；空列表显示“还没有保存”，过期提示重新登录；本地添加后原站计数不变。
- **Task ID:** `V01` · **Depends on:** `A1` · **验证 V+B+P**：R34vAndHanimeSitePluginTest。
- **落点**：HanimeSitePlugin.kt · HanimeAuthProvider.kt · PlayerPersonalActions.kt。

#### 02 · Rule34Video `r34v` ｜ 从角色追到作者

已有角色与作品、作者、标签和频道目录。角色页打开作品后可循作者返回其作品，保留来路。将作者字母索引与真正排行分开，不能根据网址名臆定热度。

- **验收**：同名角色与作者按范围返回不同列表；按字母的样本不标“排行”。推荐页无续页证据则不加载第二页，账号不作为浏览前置。
- **Task ID:** `V02` · **Depends on:** `none` · **验证 V+B**：R34vAndHanimeSitePluginTest。
- **落点**：R34vSitePlugin.kt · SiteDirectoryScreen.kt。

#### 03 · Iwara `iwara` ｜ 视频和图库两条完整路径

已有两类频道、搜索和关注。顶栏下切媒体，视频保留趋势，图库改用最新图库和图库点赞榜。只加载当前页；登录后关注入口沿用当前媒体。

- **验收**：图库翻到第二页后切视频并搜索，再切回，位置与查询互不覆盖。关注空、过期和游客分别处理；公开视频列表可用性不依赖播放列表接口。
- **Task ID:** `V03` · **Depends on:** `M2, A1` · **验证 V+B+K**：IwaraRequestContractTest、IwaraSitePluginTest。
- **落点**：IwaraSitePlugin.kt · IwaraFeed.kt · IwaraFeedSource.kt。

#### 04 · MissAV `missav` ｜ 从作品详情反查同系列

已有演员、类型与片商目录。先将详情中可识别的系列或厂牌做成可返回的关联作品入口；待核独立系列与厂牌总目录，勿与片商混名。

- **验收**：同名系列和厂牌按独立链接打开；换镜像后仍指同一项。总目录次页未证实时只保留已验证的详情关联，缺链接时不造入口。
- **Task ID:** `V04` · **Depends on:** `none` · **验证 V+B+P**：JavAndStreamVideoPluginsTest。
- **落点**：MissavSitePlugin.kt · PlayerShareActions.kt。

#### 05 · rou.video `rouvideo` ｜ 把系列当作可连续浏览的目录

已有分类与系列单页目录。让系列卡进入同系列列表，标出当前作品并保留前后浏览顺序；没有明确集号不猜下一集。

- **验收**：从分类进入系列第二项再返回，保留选中项；分类、系列分别验证下一页，重复首批即停。若遇会员独占内容触发收录复审。
- **Task ID:** `V05` · **Depends on:** `none` · **验证 V+B**：VideoSitesUpgradesTest。
- **落点**：RouvideoSitePlugin.kt · SiteDirectoryScreen.kt。

#### 06 · Pornhub `pornhub` ｜ 分清演员、频道和分类

三类目录单响应目前最多取 400 项。提供按目录类型分列的“在已加载条目中查找”，对同名演员和频道显示类型。远端续页需分别核对移动与桌面结果。

- **验收**：构造 401 项及同名作者和频道；未取到的项目不标为全站无结果，进入条目后返回保留筛选。出现付费独占证据时停止扩展。
- **Task ID:** `V06` · **Depends on:** `none` · **验证 V+B**：JavAndStreamVideoPluginsTest。
- **落点**：PornhubSitePlugin.kt · SiteDirectoryScreen.kt。

#### 07 · HohoJ `hohoj` ｜ 让筛选条件跟着翻页

已有推荐、最近更新、字幕等频道。将首页动态分类做成当前筛选摘要，切换单项只移除对应条件，返回保留列表位置。

- **验收**：选择两个已证实的参数，向后翻页并清除其中一项；次页保留两项、清除后从第一页重查，缺失参数不沿用旧值。
- **Task ID:** `V07` · **Depends on:** `none` · **验证 V+B**：HohojSitePluginTest。
- **落点**：HohojSitePlugin.kt · SiteDirectoryScreen.kt。

#### 08 · LeakGallery `leakgallery` ｜ 公开首批内容也能沿标签探索

现有首页与关键词、标签搜索只取首批。让标签成为同站跳转入口，明确“当前公开结果”，在详情返回时恢复标签。站名里的 Gallery 不证明有独立图库。

- **验收**：同一词分别走标签和关键词；首批结束不反复请求。只有续页参数可复现且出现新视频 ID 才开放加载更多。
- **Task ID:** `V08` · **Depends on:** `none` · **验证 V+B**：LeakGallerySitePluginTest。
- **落点**：LeakGallerySitePlugin.kt · SearchRules.kt。

#### 09 · JavMenu `javmenu` ｜ 分区浏览不中断

已有四个分区与相关推荐。切换后保留各分区浏览位置；封面拒绝访问时用标题与分区占位，安全验证成功后回原分区。

- **验收**：在第二页模拟单一图床失败和整页挑战：前者仍可点作品、不弹登录；后者只恢复当前分区，不回默认分区。
- **Task ID:** `V09` · **Depends on:** `none` · **验证 V+B**：JavMenuSitePluginTest。
- **落点**：JavMenuSitePlugin.kt · HomeDestination.kt。

#### 10 · Cospie `cospie` ｜ 区分年龄确认与账号

现有 AgeConfirmation 和用户授权的自动恢复。将列表、详情的提示统一为“本站年龄确认”，展示授权状态与关闭方式，不显示个人书架。

- **验收**：首次拒绝不提交；已授权会话过期只按原授权恢复，撤回后不再自动发起。确认成功不让任何账号收藏动作出现。
- **Task ID:** `V10` · **Depends on:** `none` · **验证 V+S+B**：CospieSitePluginTest、CospieParserTest。
- **落点**：CospieSitePlugin.kt · SiteAccountViewModel.kt。

#### 11 · JAV.GURU `javguru` ｜ 选源时看懂每条线路

1.1.5 已有渐进解析、线路切换和原站选源。在线路面板把探测中、可播放、站外、地区限制、暂时失败分开，仅重查用户指定的失败线路。

- **验收**：一条先可播，另一条迟到；迟到结果不抢当前选择。切作品清旧状态，地区限制不建议重新登录，原站选源仍可到达，播放不进全屏。
- **Task ID:** `V11` · **Depends on:** `none` · **验证 V+P**：JavGuruNativePlaybackTest、JavGuruMirrorsTest。
- **落点**：VideoArchiveSites.kt · JavGuruSitePlugin · PlayerPlaybackSheets.kt。

#### 12 · Xasiat `xasiat` ｜ 用榜单找片，保留搜索来路

最新、热门、高分已有。将三者并列并保留滚动点；关键词搜索返回时显示原词和原入口，把无结果、被拦截和解析不符分开。

- **验收**：同一作品上两个榜不丢榜名；对命中词、无结果词和挑战各试一次，只有真实空页提示无结果。线上搜索未核实不扩展筛选。
- **Task ID:** `V12` · **Depends on:** `none` · **验证 V+B**：VideoArchiveSitesTest。
- **落点**：VideoArchiveSites.kt · XasiatRoutes · SearchSession.kt。

### 漫画站

6 站。按画廊索引、检索习惯和本地阅读进度组织。

#### 13 · E-Hentai `ehentai` ｜ 保存一套常用检索条件

已有语种、排除标签、作者与角色范围、我的关注和原站标签设置。让公开检索一键复用已有保存搜索，原站关注单列；设置入口注明将在原站处理。

- **验收**：恢复“指定语言＋排除两标签”时查询一致，空关注不显示为失效；游客仍可用公开条件。原图和归档不因收藏动作而自动触发。
- **Task ID:** `C01` · **Depends on:** `A1` · **验证 C+B+S**：EhSitesPluginTest、EhOriginalImageTest。
- **落点**：EhentaiSitePlugin.kt · EhDescriptors.kt · SearchHistoryActions.kt。

#### 14 · ExHentai `exhentai` ｜ 解释共享登录与本站资格

已有整站门禁及共享账号。入口区分“未登录”“已有账号但本站未放行”“会话已失效”和“网络暂不可用”，不能用 EH 成功替代 EX 放行。

- **验收**：同一测试会话能访问 EH、不能访问 EX 时，EX 不显示任何受限卡片，EH 仍可用；明确退出后两者私有视图一起清空。
- **Task ID:** `C02` · **Depends on:** `A1` · **验证 C+S+B**：EhSitesPluginTest、SiteAccountViewModelTest。
- **落点**：ExhentaiSitePlugin.kt · EhSharedEngine.kt · SiteAccountViewModel.kt。

#### 15 · nhentai `nhentai` ｜ 按阅读篇幅筛选

已有语种、页数、标签排除与热门榜。将页数范围和语种合成可保存的短篇或长篇检索，明确显示范围，由用户选界限。登录仅作候选。

- **验收**：上下限、边界页数及缺页数字段分别断言；保存再打开不丢排除条件。公开收藏人数不能显示为本人已收藏。
- **Task ID:** `C03` · **Depends on:** `none` · **验证 C+B**：NhentaiSitePluginTest。
- **落点**：NhentaiSitePlugin.kt · AdvancedFilterRanges.kt。

#### 16 · Hitomi `hitomi` ｜ 看清榜期为什么变化

已有日、周、月、年榜及日榜失败回退年榜。回退时显示实际榜期和“日榜暂不可用”，允许重试原榜；作者与语言条件仍保留。

- **验收**：日榜失败时标题与查看全部均指年榜；日榜恢复后用户主动切回。空榜、索引失败各有提示，旧年榜响应不能盖过新日榜。
- **Task ID:** `C04` · **Depends on:** `none` · **验证 C+B**：HitomiSitePluginTest。
- **落点**：HitomiSitePlugin.kt · HomeDestination.kt。

#### 17 · WNACG `wnacg` ｜ 双语分类不丢页

部分分类已有中日两路合并。支持的分类显示语言来源和单语切换；某一路暂时失败时显示已取结果并允许只补缺失一路。

- **验收**：两路第一页有重复、第二页一侧耗尽、另一侧超时再恢复；只按稳定作品 ID 去重，不合并不同译本。单路分类不展示双路按钮。
- **Task ID:** `C05` · **Depends on:** `none` · **验证 C+B**：WnacgAndJmcomicPluginTest。
- **落点**：WnacgSitePlugin.kt · FeedSource.loadFeed。

#### 18 · JMComic `jmcomic` ｜ 换镜像仍能接着读

已有多章节选集、订阅和镜像切换。详情显示上次章节及新章，切换镜像用作品和章节标识定位，不靠完整镜像网址。

- **验收**：同章换域仍定位原页，重排和重复章节不多发通知；缺章回目录而非跳第一章。登录候选不向镜像广播 Cookie。
- **Task ID:** `C06` · **Depends on:** `S1` · **验证 C+R+L**：WnacgAndJmcomicPluginTest、GalleryDetailSerialResumeTest。
- **落点**：JmcomicSitePlugin.kt · JmcomicRouting.kt · GalleryDetailNavigation.kt。

### 连载漫画站

6 站。共用章节与追更路径，差异集中在目录完整性、换线和筛选。

#### 19 · 拷贝漫画 `mangacopy` ｜ 追更与完结两种读法

已有题材、榜期、已完结和本地追更。首页把追更未读章与已完结选书分开，题材下保留榜期。原站收藏待核，不自动并入追更。

- **验收**：已追作品出新章只提示一次，完结作品不误判未读；受众固定的榜不声称全受众榜。切换榜期不得修改用户追更。
- **Task ID:** `S01` · **Depends on:** `S1` · **验证 C+B+L**：NewSerialComicSitesPluginTest、CopyAppApiStrategyTest。
- **落点**：MangacopySitePlugin.kt · CopyAppApiStrategy.kt · SeriesFollowWorkbench.kt。

#### 20 · 热辣漫画 `relamanhua` ｜ 核对不同入口的免费口径

已有免费推荐、日榜、已完结与独立账号。分类和推荐使用同一套已证实的免费判断；列表跳详情时标明可读、未知或受限，不推定登录能解锁。

- **验收**：对同一作品比对推荐、目录、榜单的免费字段及章节；不明不承诺免费，确认付费独占整站停审。与拷贝漫画不会交叉登录。
- **Task ID:** `S02` · **Depends on:** `S1` · **验证 C+B+R**：ComicSiteRequestCompatibilityTest、ComicSitesUpgradeTest。
- **落点**：RelamanhuaSitePlugin.kt · RelamanhuaAuthSource.kt · CopyHotGallerySource.kt。

#### 21 · 漫蛙2 `manwa2` ｜ 换线不丢阅读位置

已有地区分区、连载状态和章节换线。失败时优先重试当前章当前页；图页接口遍历达到现有十页上限且仍有后续时提示不完整。

- **验收**：模拟第 3 张失败后换线，回到第 3 张；声明第 11 个接口页时不得报读完，只有分页契约证实后再扩展上限。
- **Task ID:** `S03` · **Depends on:** `S1` · **验证 C+R**：Manwa2ChapterPaginationTest。
- **落点**：Manwa2SitePlugin.kt · GallerySource.loadGalleryPage。

#### 22 · 包子漫畫 `baozimh` ｜ 分清章节和章节内子页

已有地区与题材分类、AMP 归档及最多二十个正文子页串接。显示整章连续图序；从中段重开直接回该子页，最新和搜索续页另核。

- **验收**：两段正文接缝重复一张只计一次；循环下一页或达到上限后仍有内容时显示未取全，不提前跳下一章，不冒充完整搜索。
- **Task ID:** `S04` · **Depends on:** `S1` · **验证 C+R**：SortAndPaginationSemanticsTest、NewSerialComicSitesPluginTest。
- **落点**：BaozimhSitePlugin.kt · GallerySource · SeriesSource。

#### 23 · 嬉皮漫畫 `hipmh` ｜ 长目录按章节定位

已有人气、最近更新和分批章节目录。目录中增加“上次读到 / 跳到章号”，保留原顺序与章节名称；旧 weekly 请求仍显示实际人气榜。

- **验收**：第 100、101 章边界定位准确，附录和重复标题不混；第 40 批后仍有内容时提示不完整。无真实周榜响应不显示新榜。
- **Task ID:** `S05` · **Depends on:** `S1` · **验证 C+R**：ComicSitesUpgradeTest、SortAndPaginationSemanticsTest。
- **落点**：HipmhSitePlugin.kt · GalleryDetailSheets.kt。

#### 24 · 瓜子漫画 `guazimanhua` ｜ 让分类条件可理解、可撤销

已有题材、地区、受众、连载状态和双来源章节解析。将当前条件排成可移除标签；只有原站证明组合成立才同时发送，否则一次选一个维度。

- **验收**：连续选地区和状态，翻页、撤销、返回核对请求；不支持组合时明确替换。结构化数据和页面章节冲突时不重复追更，锁章不推断成免费。
- **Task ID:** `S06` · **Depends on:** `S1` · **验证 C+B+L**：GuazimanhuaChapterTest、NewSerialComicSitesPluginTest。
- **落点**：GuazimanhuaSitePlugin.kt · GuaziRouting.kt · SiteDirectoryScreen.kt。

### 写真站

12 站。以人物、作品、地区和正文结构决定入口。只有真实视频作品才占视频卡位，图片内的播放标识不能取代详情解析。

#### 25 · 4KHD `4khd` ｜ 热门与最新各自续看

已有独立热门归档、关键词和标签搜索。首页将热门作为可直达内容架；图集多页按正文顺序合并，并标出当前已加载张数。

- **验收**：在热门第二页打开多页作品，返回仍在原位；热门和搜索不能共用翻页地址。总数不明时不显示虚构总张数。
- **Task ID:** `G01` · **Depends on:** `none` · **验证 G+B+R**：GallerySitesPluginsTest、WordPressPhotoEngineTest。
- **落点**：FourKhdConfig.kt · FourKhdSitePlugin.kt。

#### 26 · Everia `everia` ｜ 地区、标签与多页写真联动

已有四个地区与 Cosplay 归档。在地区中打开作品后可继续沿同标签找图；若标签跳到全站范围必须明示。保留每篇正文实际图源。

- **验收**：地区页进入标签再返回，恢复原地区；连续打开不同图源域的两篇多页文章，不混图、不跨域转发会话。
- **Task ID:** `G02` · **Depends on:** `none` · **验证 G+B+R**：GallerySitesPluginsTest。
- **落点**：EveriaConfig.kt · EveriaSitePlugin.kt。

#### 27 · 4KUP `4kup` ｜ 从风格找图而不混淆原图

已有国风、日系、韩系、AI 增强及地区分类。风格与地区分组，AI 增强保留来源标签；预览和灯箱原图分开显示。

- **验收**：同一缩略图提供不同尺寸时阅读使用已确认灯箱链接，缺原图只标预览；同一作品跨分类回看不多建历史。
- **Task ID:** `G03` · **Depends on:** `none` · **验证 G+B+R**：GallerySitesUpgradesTest、GallerySitesPluginsTest。
- **落点**：FourKupConfig.kt · FourKupSitePlugin.kt。

#### 28 · GalleryEpic `galleryepic` ｜ 人物、角色和系列三条查找链

已有三类目录。搜索框随范围写“查 Coser 名录 / 查作者作品 / 查角色作品”，系列→角色→写真保留面包屑，点击上一级回原位置。

- **验收**：同词三次请求验证目录与作品类型不同；系列下角色重名以目录 ID 区分。单页目录不出现虚假加载更多。
- **Task ID:** `G04` · **Depends on:** `none` · **验证 G+B**：GallerySitesPluginsTest、SearchViewModelTest。
- **落点**：GalleryEpicSitePlugin.kt · SiteDirectoryScreen.kt · BrowseLabels.kt。

#### 29 · Cosplaytele `cosplaytele` ｜ 先看图集，再挑附带视频

已有含视频写真频道与 embeddedVideos。卡片只显示已知角标，详情取得真实视频后列出数量与顺序；看完回到原图。

- **验收**：纯图、标记但缺视频、两段视频各一例。缺视频不显示失效播放键；点第二段后返回原图位置，原图集仍只收藏一次。
- **Task ID:** `G05` · **Depends on:** `M1` · **验证 G+R+P**：WordPressPhotoEngineTest、GallerySitesPluginsTest。
- **落点**：CosplayteleConfig.kt · WordPressPhotoEngineDetail.kt · GalleryDetailNavigation.kt。

#### 30 · FoamGirl `foamgirl` ｜ 从验证失败回到原作品

已有官方安全验证通道、多页图集和部分单页预览。区分“需安全验证”“仅预览”“图集未加载完整”，恢复时仅刷新当前目标。

- **验收**：归档正常、详情遭拦截时不误判空图集；取消后保留原页，不循环弹窗，过检后重试一次只读加载。不把挑战 Cookie 当账号，不增加未经证实的搜索。
- **Task ID:** `G06` · **Depends on:** `none` · **验证 G+H+R**：FoamGirlSitePluginTest、ChallengeFallbackHttpClientTest。
- **落点**：FoamGirlConfig.kt · FoamGirlSitePlugin.kt · ChallengeFallbackHttpClient.kt。

#### 31 · XXCosplay `xxcosplay` ｜ 混合列表只出现一份作品

已有 Coser、标签和三种作品表现。把“图片 / 视频 / 含视频”标识、筛选及详情返回统一到同一条作品路径；没有全站筛选能力时仅筛已加载内容。

- **验收**：纯图进读图、纯视频进视频详情、混合帖先看图再点第 2 段。解析 #video-2、返回、再次打开分别断言目标，不产生重复父卡。
- **Task ID:** `G07` · **Depends on:** `M1` · **验证 G+B+P+R**：XxCosplaySitePluginTest、XxCosplayArchiveTest。
- **落点**：XxCosplaySitePlugin.kt · XxCosplayVideo.kt · XxCosplayRoutes.kt。

#### 32 · CosWives `coswives` ｜ 从合摄作品分别找人

已有热门、最新、详情人物标签和 imagesArray。合摄作品拆成人物标签分别展示；只对有可靠标签目标的人开放关联浏览。

- **验收**：双人同框和同名标签用例中，点不同标签进入对应列表；缺人物链接只展示文字；首尾图与原数组一致，不反推不存在的档案页。
- **Task ID:** `G08` · **Depends on:** `none` · **验证 G+R**：CoswivesSitePluginTest。
- **落点**：CoswivesSitePlugin.kt · GalleryDetailTags.kt。

#### 33 · CosBlay `cosblay` ｜ 没有搜索也能按类别逛

原站搜索不可用。首页突出四类归档，通过当前分类目录、最近浏览和上次所在页返回作品，不提供伪站内搜索。

- **验收**：分类第 2 页打开一篇有正文第 2 页的帖子，两种页号独立。返回仍是该分类，搜索不发请求，缺页允许重试。
- **Task ID:** `G09` · **Depends on:** `none` · **验证 G+B+R**：CosblaySitePluginTest。
- **落点**：CosblayConfig.kt · CosblaySitePlugin.kt。

#### 34 · CosersLove `coserslove` ｜ 对齐实际视频与图集回退

视频频道先取站点地图，网络异常可回退 HTML。按真实链接及解析结果展示视频或含视频图集；图集分页面与继续阅读所得图片去重。先证实旧链接与详情再对齐媒体声明。

- **验收**：视频站点地图成功→播放器；模拟异常返回带视频提示的图集→图集详情；主流程空与失败分开。核声明张数和末张，缺页明示，不推算图片 ID。若路由未闭合先保留原声明。
- **Task ID:** `G10` · **Depends on:** `M1` · **验证 G+K+R+P**：CosersloveVideoSitemapTest、CosersloveSitePluginTest、SitePluginContractTest。
- **落点**：CosersloveConfig.kt · CosersloveSitePlugin.kt · CosersloveVideoSitemap.kt · CosersloveVideoSource.kt。

#### 35 · BuonDua `buondua` ｜ 大图集按需续载

已有热门、最新偏移分页和多页正文。长图集在阅读页显示当前图序与下一批状态，失败只重取缺失段，退出取消后续请求。

- **验收**：从正文边界返回再进入，无漏图或重图；最后一张可达，热门和最新的偏移量互不污染，验证失败不把半本记为完成。
- **Task ID:** `G11` · **Depends on:** `none` · **验证 G+R**：PagedAlbumSiteTest。
- **落点**：BuonDuaSitePlugin.kt · GallerySource.loadGalleryPage。

#### 36 · PixiBB `pixibb` ｜ 首页分流，搜索保留混合结果

已有首页、写真、视频分区，搜索走共同入口。保留三分区栈，搜索按真实类型显示；站外分集列出来源与集号，交给用户选择。

- **验收**：同一查询同时返回图集和视频，分别命中 ResolvedLink.Gallery 与 Video。站外第 2 集不可用不改播第 1 集，不携站内凭证；返回恢复搜索位置。
- **Task ID:** `G12` · **Depends on:** `M1` · **验证 G+B+P+K**：PagedAlbumSiteTest、SearchResultIsolationTest。
- **落点**：PixiBBSitePlugin.kt · MediaNavigation.kt · PlayerShareActions.kt。

### 音声站

1 站。音轨、字幕与本机播放位置是入口的核心，不套用视频首页。

#### 37 · ASMR Online（ASMR-100） `asmr100` ｜ 从声优找到作品，从上次音轨继续

已有声优、社团、字幕、目录树和详情续听。首页增加“继续收听”，显示音轨路径与位置；按音声能力把通用作者、厂商筛选改为声优、社团。原站听单另列。

- **验收**：同名声优与社团返回不同范围；两目录同名音轨不串字幕。恢复上次音轨与时间，不自动播放；无本地记录就隐藏续听架，播完不写原站。
- **Task ID:** `A01` · **Depends on:** `none` · **验证 A+B+P**：Asmr100FeaturesTest、Asmr100TrackSubtitlesTest、AudioWorkViewModelTest。
- **落点**：Asmr100SitePlugin.kt · Asmr100FilterTokens.kt · AdvancedFilterRanges.kt · BrowseLabels.kt · AudioWorkViewModel.kt。

### 轻小说站

2 站。续读走文字阅读器，以卷、章和章内位置表达，不借用漫画图页进度。

#### 38 · 哔哩轻小说 `linovelib` ｜ 围绕榜单选书，按章续读

已有最近更新、总点击、月点击、收藏榜、入库、完结。将“找新书 / 看榜 / 读完结”分区；首页优先回到上次章节。收藏榜是公开排行，不是用户书架。

- **验收**：月榜与总榜切换不串页；选完结书读至第二章中段，从历史恢复同章。未声明搜索源，保持无站内搜索、不新增应用内验证码。
- **Task ID:** `N01` · **Depends on:** `N1` · **验证 N+B+R+L**：LinovelibSitePluginTest、NovelReaderViewModelTest。
- **落点**：LinovelibDescriptor.kt · LinovelibSitePlugin.kt · GalleryReadingShelves.kt。

#### 39 · 拷贝轻小说 `copynovel` ｜ 按卷续读，分清账号和访问权限

已有人气、最近更新、题材、作者与标签范围、分卷目录。详情定位到上次卷章；共享账号只简化登录，小说书架独立验证。

- **验收**：跨两卷同序号章节恢复正确。ensureVolumeAccessible 对未登录锁卷与已登录仍受限分别显示需验证、不可访问；不许诺登录解锁。确认 VIP 独占即暂停复审，不触碰漫画追更。
- **Task ID:** `N02` · **Depends on:** `N1, A1` · **验证 N+R+S+L**：CopynovelSitePluginTest、CopynovelParsersTest、NovelReaderViewModelTest。
- **落点**：CopynovelDescriptor.kt · CopynovelSitePlugin.kt · CopynovelApiClient.kt · novel/NovelDetailScreen.kt。

### 账号接入和只读列表

**Task ID:** `A2` · **Depends on:** `A1`\
**逐站核实准入。** 账号负责人先按“登录后多了什么”表逐项判定，先看当前插件、原站公开说明和本人可见的正常界面。候选站只查 nhentai 的个人收藏、JMComic 的书架、PixiBB 的个人列表；每站只验证一个入口，不猜测协议。已接入站优先核 Hanime1 单条保存状态、Iwara 两种关注、拷贝漫画收藏和 ASMR-100 听单。每站记录证据日期、公开来源、免费性、登录前后差异、可信身份来源、作用域、条目 ID、分页与失败样式，只保留去标识结构或合成夹具。

**验证 S+K 及对应 V/C/G/A/N**：每个候选独立比较一组游客与已授权会话，核对登录后私有空页、非空页、翻页（若支持）、退出拒绝。缺真人授权、只有登录按钮、只有公开计数、无法识别本人、需要付费、要求将凭证发给镜像或第三方，均记为未通过而非标“已支持”。证据分别决定下游任务能否启动；缺一站只阻止该站。不得复制账号数据到测试或文档。

**Task ID:** `A3` · **Depends on:** `A2`\
**新站登录，仅对 A2 通过的候选实施。** 在 NhentaiSitePlugin、JmcomicSitePlugin 或 PixiBBSitePlugin 中逐站提供 authProvider，复用 AuthMode、SiteAuthWebPolicy、SiteAuthVerification 和 SiteAccountViewModel。优先原站授权网页与授权域内的会话验证；未得到允许的认证方式不接。关闭或失败不覆盖前一有效账号；用官方身份结果验证登录，不用首页状态码或挑战 Cookie 推断。**验证 S+H+K 与对应 C/G**：SiteAuthWebPolicyTest、SiteAccountViewModelTest、SitePluginContractTest 覆盖取消、非许可域跳转、身份不符、过期、撤销、重开和游客阅读。若没有合格候选，交付逐站否决依据，不加登录壳。

**Task ID:** `A4` · **Depends on:** `A2`\
**已有账号的只读增量。** 在通过 A2 的账号站，先复用 SiteSectionSpec.requiresAuth、FeedSource.loadFeed 和原有频道页。收藏夹是目录时走 DirectorySource；私人历史与本地历史分开展示；不默默导入、不预取用户私有内容。使用插件已有稳定作品 ID 打开对应详情。**验证 B+S+K 和对应 V/C/A/N**：按账号表逐站逐项验证访客、空、两页重复、过期、退出、换号后迟到响应；不支持的能力不显示。原有功能即使新项未通过也要保持可达。

**Task ID:** `A5` · **Depends on:** `A3`\
**候选站第一条私有频道。** 仅在同站 A2、A3 均有成功记录时，按 A4 的原有频道契约接入已核实的那一项，复用频道页，不需要等待其他站新增。**验证 B+S+K 并按站运行 C 或 G**：用同组站点测试与 SiteAccountViewModelTest 测登录前后差异、本人数据及退出归零；账号失效仍可匿名读原本公开的作品。没有通过者保持公开体验。

### 手动写回

> **交互示例（不是上线声明）**：播放页「更多」→「Hanime1 · 原站稍后看」→「将《当前作品》加入当前账号的原站稍后看？本地片单不变。」→「取消 / 确认加入」。成功后显示“已加入原站”；事后移出必须重新确认。登录成功只回到待操作页，不替用户确认。

**Task ID:** `W1` · **Depends on:** `A2`\
**验证动作本身能安全执行。** 先用 Hanime1 的“加入 / 移出稍后看”做两项独立资格判定，再按表验证其他站。记录可信的业务主机、受支持的明确目标操作、当前状态读法、目标 ID 与分组、必要的原站防伪校验、成功与拒绝的可判定结果。只允许已有 HTTP 能力可表达、经许可的接口；只提供盲切换、无法读回、无法识别账号主体或必须放宽域名与认证策略时，维持只读。不要为验证随意修改用户资料。

**验证**：先用合成前态做“未加入→加入→查到已加入”“已加入→移出→查到未加入”和重复同一目标的无操作测试，运行对应 V/C/A/N 与 K。后续若需实站验证，须由本人在明确授权的可恢复测试条目上分别确认正向和反向操作，并在原站独立刷新核验；没有授权只做离线验证，保持该动作不开放。不可把一次成功推到同站其他动作。

**Task ID:** `W2` · **Depends on:** `W1, A1`\
**先证实一次确认最多发出一次写请求。** 首个合格动作落地时，在内置插件和宿主之间增加最小的可选动作集合（拟增 SitePlugin.accountActions，默认空；状态读取与设定目标分开）。不向脚本、签名来源、站点更新或通用链接暴露写授权。账号和站点必须绑定到发起时的会话，复用 SiteHttpClient 的排队前后及回包 authEpoch 检查。使用专用的原生内部调用路径，不给可序列化 SiteHttpRequest 增加“自称已授权”的字段，不放宽 app/SiteCallPolicy.kt 对外部请求的限制。

- **必须先证明原生通道可行**：CoreNetworkModule.kt:122-144 分别注册 SiteHttpClient 和封装挑战回退的 HttpClientAdapter。仅允许宿主受信的内置动作在本次确认范围内调用前者的 execute；通过原有认证、域名、网络策略与会话校验，不向插件提供任意传输权限。IsolatedSiteRunner.kt:59 的 SiteCallPolicy.authorize 对 POST 使用隔离会话且不带站点 Cookie；该路径维持禁写，签名来源同样禁写。用 AppDiGraphTest、SiteCallPolicyTest 和端到端计数夹具验证来源替换、凭证主机变化及排队中换号均在发送前拒绝；不能同时证明身份绑定、策略等效和一次发送时，W2 不通过，W3、W4 均不得实施。
- 在内置动作适配器固定可信 HTTPS 目标，不接收界面传入的任意 URL；仅支持明确的状态设置，不以 GET 改状态。原站请求必须禁缓存、禁重试、禁重定向，使用 `allowCache=false`、`allowRetry=false`、`followRedirects=false` 和绑定的 authEpoch；不跨镜像、不记录请求体或私人响应。不得用下载队列、后台任务或持久化待发送队列。
- 单靠开关不够。SiteHttpExchange.kt 对禁重试 POST 有 SingleUseRequestBody，但 SiteExchangePermit 的现有代码只覆盖特定 GET。ChallengeFallbackHttpClient.kt:102-112 允许部分 API POST 进入浏览器回退；Asmr100Transport.kt 的 postApiJson 会遍历节点，VideoSiteHttp.kt 也有读取重试。写路径固定走受策略约束的单次原生请求，不进入浏览器二次投递、自动恢复重试或换节点循环；遇挑战交还用户处理，之后重新读状态、重新确认。原有只读回退不受影响。
- **验证 H+K+S 及首站模块**：用 SiteHttpClientTest、ChallengeFallbackHttpClientTest、SiteCallPolicyTest 和可计数测试端，分别统计原生写、浏览器写和只读核验。先让模拟通道故意重复投递，证明断言会失败。再覆盖 307/308、401、挑战、429、服务端收下后断流、超时、换号、取消和进程重建。每次确认合计写请求 ≤1，浏览器写为 0；取消确认、无权限、无痕或过时身份在发送前均为 0。测试不得只数按钮回调。无法证明就停在只读。

**Task ID:** `W3` · **Depends on:** `W2, A4`\
**接通首个已验证动作。** 由详情所属 feature 调用同一个动作模型，优先接 PlayerPersonalActions.kt / PlayerShareActions.kt，不改动本地仓储写入。以站点、已验证账号主体、authEpoch、目标类型、目标 ID 与操作分组绑定一次性确认；对同一目标互斥，确认前后重查身份与前态，前态变化先展示最新状态。已是目标状态直接返回，不送写请求。确认不可随重组、旋转、深链、进程恢复重放。

| 情形 | 展示与下一步 | 绝不能做 |
|---|---|---|
| 用户关闭确认、点本地收藏或仅完成登录 | 留在原路径，本地动作只改本地 | 偷发远端请求 |
| 原站确认成功，回读为期望值 | 更新当前账号的原站标记和相应列表 | 顺带改本机片单、追更或推荐偏好 |
| 请求后超时、断流或结果矛盾 | 显示“结果待核实”，先只读查询；无法判定时只允许刷新状态 | 显示假成功、盲目重发或自动反向补偿 |
| 已明确拒绝或权限失效 | 说明原因，保留本地状态；重新登录后重新检查再确认 | 自动续写、换镜像提交 |
| 发送后切号或退出 | 旧响应不落入新会话；原账号下次访问重新读取 | 将取消本地任务当成远端已撤销 |
| 用户改变主意 | 仅在反向动作也验证通过时显示“从原站移除”等明确操作，重新确认 | 把关闭提示当作撤销，或连带删除本地数据 |

**验证 P+B+S+H 及首站模块**：同一目标从两个入口连点、旋转、取消、重复进入、原站另一个客户端抢先修改；模拟“已生效但断流”回查应显示已生效且只发一次写。杀进程后再次打开必须先查状态，不能恢复为待提交任务。未通过一次性测试不扩第二站。

**Task ID:** `W4` · **Depends on:** `W3`\
**分站复用，不复制执行逻辑。** 其余已认证站仅在同站 A2、A4、W1、W2 的对应证据齐备后逐项接入。收藏、关注作用对象不同，作者使用作者 ID 而非作品 ID；共享账号不推导权限。图集走 GalleryMoreActionsSheet.kt，小说走 novel/NovelDetailScreen.kt，音声走 AudioWorkScreen.kt。支持的操作由插件提供，UI 只呈现数据和回调。新增登录候选本轮先做到只读，若要增加写入必须另过相同的逐动作验证。

**验证 R+P+S+H+K 及对应插件任务**：每站执行 W3 表全部状态，另覆盖共享桶两站同号、同名作者不同 ID、移除一个收藏分组不影响另一组、听完不自动提交。对该站撤掉某项能力声明后只消失对应操作，读取和本地功能保留。

## Acceptance coverage

| 交付目标 | 对应任务 | 可复查证据 |
|---|---|---|
| 39 站各有实际增量 | V01–V12、C01–C06、S01–S06、G01–G12、A01、N01–N02 | 清单逐 ID 对齐，站点小节的验收输入、明确落点和对应命令 |
| 图、视频共存而不误路由 | M1、M2、V03、G05、G07、G10、G12 | 两类同号、混合详情第二段、退回原图、HTML 回退、混合搜索 |
| 原有追更和续读保真 | S1、N1、C06、六个连载站、N01、N02、A01 | 目录截断不误报、进度不串章、同名音轨不串字幕 |
| 登录是免费增量，验证不是登录 | A1–A5、V01、V10、C01、C02、G06 | 两对共享会话的退出和隔离、候选准入结果、挑战与年龄确认反例 |
| 写回由用户逐次决定 | W1–W4 | 原站前后态、取消零写、确认最多一次、未知先回查、退出不串号、本地数据不变 |
| 工程复用和可回退 | 共用路径与各分站负责模块 | 检查功能是否只配置差异，失败可独立隐藏，不引入站点专屏、重复 HTTP 或全局站点状态 |

## Final validation

1. **实施前**：在独立干净基线核对 `git rev-parse HEAD`、`git status --short --untracked-files=all`、release.properties、SiteManifest 和上述保留工作。对照实际基线复验 K、B，特别是 SiteManifestTest、SitePluginContractTest、AppDiGraphTest、SiteCallPolicyTest 与快捷项三态。若现有快捷锁定修复尚未独立集成，依赖三态一致的任务待合入再验，不把未提交代码当作已发布。
2. **集成顺序**：按任务依赖先合并身份、隔离、目录与续读检查，再接同站行为；账号资格按站独立记录，先读后写。以实际候选版本独立审查数据去向、异常路径和跨模块重复。每个合入批次从根目录运行下列命令，要求零失败、不放宽既有红线；新增 JVM 测试按实际统计同步 README 与 docs/ONBOARDING。插件清单不增减。文档只标实测开放项，不把待核项写成已上线。

```powershell
.\gradlew.bat :core:model:test :core:common:test :core:site-spi:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:audio:test :sites:novel:test :tools:site-canary:test
.\gradlew.bat testDebugUnitTest :detekt :app:lintDebug :app:assembleDebug
pwsh -NoProfile -File .\scripts\check-redlines.ps1
pwsh -NoProfile -File .\scripts\audit-stats.ps1 -Verify
```

3. **候选版设备检查**：手机窄屏与平板宽屏，逐一从首页、完整频道、搜索、详情、历史返回，核对五个图视频站和两站小说；在关闭自动播放和开启自动播放两种设置下均不自动全屏。用测试会话运行 SiteChannelsAndroidTest 与 SiteIsolationTest 覆盖的入口；真实授权仅由用户完成。没有设备、服务或授权时记录“未验证”，不得凭离线夹具开放原站写入。
4. **回退**：先撤单动作，再撤不可靠的私人列表或新登录声明；若媒体声明有误，恢复原有分流与既有深链，保留本地记录。不回放失败请求，不自动替用户在原站撤销已经完成的动作。每站交付记录必须能区分“已交付 / 仅本地验证 / 缺上游证据 / 不符合准入”。

### 本次方案的证据边界

当前工作树上通过 gradle-run 做了两组既有检查：模型、SPI 与五个站点模块的 test；网络、安全、设置、阅读、播放、资料库的 testDebugUnitTest。上轮另有浏览及宿主回归及 Hanime1 的本地模拟三态。它们既不是纯净 HEAD 的 CI 证明，也没有验证未来新增功能。本次未在真实设备或真实账号上执行上述实施验收，没有产生原站写请求。
