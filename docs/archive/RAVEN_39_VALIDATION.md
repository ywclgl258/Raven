# Raven 39 站本地验收记录

2026-12-15 · 本地源码 1.1.5（46）· 39 个站点，13 项共用和账号任务。表中的本地行为涵盖既有能力及本次改动，未发布。原站在线可用性、授权后能力和有条件的操作按站点分别列出。

## 共用路径与复核

| 任务 | 本地结论 | 证据 |
| --- | --- | --- |
| M1 | 列表按站、媒体类型和分段区分。XXCosplay 老数据存在跨作品的相同分段 ID，保留旧路由，不更换持久化键。 | `SearchResultIsolationTest`、`XxCosplaySitePluginTest` |
| M2 | 单站媒体类型从检索贯穿翻页、已保存条件与恢复，跨站仍按原范围查询。 | `SearchViewModelTest`、`SearchSavedShortcutsTest`、`IwaraRequestContractTest` |
| A1 | 账号切换时拒绝旧请求写入。共享凭据仍分站判定访问资格。 | `SiteSessionStoreTest`、`ComicDiscoveryTest`、`SiteAccessStateTest` |
| N1 | 小说从书籍和最近阅读进入不同目的地，缺失章节标识时回到目录。 | `NovelReaderViewModelTest`、`NovelDetailNoticeTest`、平板首页与历史路由 |
| S1 | 复核发现目录缺编号、迟到目录和续读页码仍可能出错。修复后，残缺目录不推进追更，离线及跨章页码按章隔离。 | `HipmhChapterCatalogTest`、`MangacopyChapterCatalogTest`、`GalleryRootChapterBindingTest`、`ReaderProgressStoreTest` |

C01 与 S1 的复核修复见本地提交 `bfee9c94`。C01 加严了关注页重定向来源核验，作品标题中出现验证提示词时仍能正常识别有效列表。

## 视频、漫画与连载漫画

按本地方案与当前源码核对。下表列出直接覆盖相关行为的测试类。具体通过数以本轮测试报告为准，模拟响应无法证明原站当前可用。

| 任务 | 直接相关测试类 | 本地实现 | 仍缺的证据或功能 |
| --- | --- | --- | --- |
| V01 Hanime1 | `HanimeChannelAccessTest`、`HanimeOriginInteractionTest`、`HanimePlayerOriginTest` | 三个账号快捷项随登录状态锁定或解锁，播放来源与本地稍后看分开。 | 尚无真实账号登录、退出及本地操作前后原站计数对照。 |
| V02 Rule34Video | `VideoDirectoryJourneysTest`、`R34vAndHanimeSitePluginTest` | 角色和作者各走独立范围，作者按字母索引，推荐首批后停止。 | 从角色经作品进入同名作者再返回的完整真机路径待核。 |
| V03 Iwara | `IwaraHomeInteractionTest`、`IwaraRequestContractTest`、`IwaraSitePluginTest` | 复用视频、图库独立频道及分页状态，搜索与关注沿用对应媒体。 | 两种媒体的真实关注空态、会话过期与切换后恢复待核。 |
| V04 MissAV | `VideoDirectoryJourneysTest`、`PlayerStreamDiscoveryTest` | 详情按系列、厂牌和片商分别保留有效关联链接，过滤无链接与外站目标。 | 独立总目录及续页未证实，换镜像后真实关联仍待核。 |
| V05 rou.video | `VideoDirectoryJourneysTest` | 分类与系列目录只取首批，列表按各自路径翻页，公开列表标记上次打开项。 | 未验证原站第二项往返与跨页重复，未推断集号或自动续播。 |
| V06 Pornhub | `VideoDirectoryJourneysTest`、`SiteDirectoryRequestTest` | 目录区分演员、频道和分类，只查已加载的最多 400 项，不向原站发送本地筛选词。 | 移动与桌面站点的远端续页及第 401 项均未证实。 |
| V07 HohoJ | `HohojSitePluginTest`、`BrowseRefinementTest` | 类型与排序独立保留，翻页沿用两项，移除单项从第一页重查。 | 动态分类变化、返回滚动点及真实次页仍待核。 |
| V08 LeakGallery | `LeakGallerySitePluginTest` | 关键词与标签按不同路径请求，标题标记当前公开结果，首批后停止。 | 后续页新视频 ID、独立图库与跨详情标签返回未获真站证据。 |
| V09 JavMenu | `JavMenuSitePluginTest`、`BrowseRefinementTest` | 四个分区分别保留分页与标题，封面缺失仍保留作品，整页挑战单独报错。 | 真机浏览器验证后返回原分区和原滚动点待复核。 |
| V10 Cospie | `CospieSitePluginTest`、`SiteAccessStateTest`、`BrowseErrorFormattingTest` | 统一本站年龄确认提示，未确认不能开启自动恢复，撤销后重读实际授权，不提供账号收藏。 | 真实会话过期、授权到期及关闭后的跨进程恢复待核。 |
| V11 JAV.GURU | `JavGuruMirrorsTest`、`PlayerStreamDiscoveryTest`、`JavGuruPickerAndroidTest` | 区分探测、可播、站外、地区限制和失败，仅重试指定线路，迟到结果不夺取选择。 | 原站多线路、实际地区限制及切换后的播放状态待真机验证。 |
| V12 Xasiat | `VideoArchiveSitesTest`、`BrowseRefinementTest` | 最新、热门、高分按分区保留标题与分页，区分明确空页、挑战和异常结构。 | 线上关键词命中、空结果、挑战后返回原榜及原词未实测。 |
| C01 E-Hentai | `EhSearchInteractionTest`、`EhWatchedFeedTest`、`EhOriginalImageTest` | 支持游客恢复语种和排除标签，公开搜索与我的关注隔离，区分关注空态、标题与验证页。 | 尚无真实关注账号和原站标签设置回流证据。 |
| C02 ExHentai | `ComicDiscoveryTest`、`SiteAccessStateTest`、`BrowseErrorFormattingTest` | 共享登录与本站资格分开，手动验权，区分未放行、失效和断网，切号时拦截旧响应、凭据与预览。 | 同一真实账号在 EH 放行而 EX 拒绝、退出联动清空私有视图待实测。 |
| C03 nhentai | `NhentaiSitePluginTest`、`BrowseRefinementTest` | 语种与页数摘要可组合，页数边界含上下限，有限定时排除未知页数。 | 保存后重开语种、页数和排除标签的原站对照待核，账号能力未开放。 |
| C04 Hitomi | `ComicDiscoveryTest`、`HitomiSitePluginTest` | 日榜失败或为空时说明原因，回退年榜后标题和查看全部一致，支持刷新原榜并保留语种。 | 真实日榜恢复、作者条件及新旧响应竞态待核。 |
| C05 WNACG | `ComicDiscoveryTest`、`WnacgAndJmcomicPluginTest` | 仅双语分类开放语种切换，标明来源，按 ID 去重，单路失败后仅补缺失路。 | 两路实际分页耗尽、超时及不同译本的真站样本待核。 |
| C06 JMComic | `ComicDiscoveryTest`、`GalleryDetailSerialResumeTest`、`SerialChapterAccessTest` | 有父目录的章节按作品及章节 ID 定位，换镜像复核目录，缺章返回目录并阻止写入占位进度。 | 旧裸章节链接缺父目录时只保留单章阅读，跨镜像真实历史迁移待核。 |
| S01 拷贝漫画 | `SerialDiscoveryTest`、`BrowseRefinementTest`、`SeriesCatalogSyncIntegrityTest` | 首页分列本地追更未读与已完结，题材页可切换四个男频榜期，返回保留题材页，严格校验分组目录与分页。 | 未证实题材和榜期能合并为一个请求。原站收藏待核。 |
| S02 热辣漫画 | `SerialDiscoveryTest`、`SerialChapterAccessTest`、`NewSerialComicSitesPluginTest` | 推荐、列表和榜单不承诺免费，区分权限未知、本章可读与受限，锁章预览不计完整阅读。 | 原站 free_type 字段语义和跨入口权限对照待核，未证实登录解锁或付费独占。 |
| S03 漫蛙2 | `Manwa2ChapterPaginationTest` | 第三张换线强制重载保留章、页与线路。声明第 11 页时提示未取全，不缓存前十页。 | 第 11 个接口页的真实分页契约及网络切线体验待核，上限仍为十页。 |
| S04 包子漫畫 | `SerialDiscoveryTest`、`SortAndPaginationSemanticsTest` | 合并子页并去重接缝，图页地址可直取所在子页，循环、空段或超二十段时不返回残章。 | 历史仅存章节与全章序号，冷启动先重建图序。最新和搜索续页未证实。 |
| S05 嬉皮漫畫 | `HipmhChapterCatalogTest`、`GalleryChapterResumeInteractionTest`、`SortAndPaginationSemanticsTest` | 目录保留原序号，按上次阅读或章号定位，覆盖第 100、101 章和同名附录。旧 weekly 仍显示人气榜。 | 实际超四十批长目录与真正周榜响应未证实。 |
| S06 瓜子漫画 | `GuazimanhuaChapterTest`、`BrowseRefinementTest`、`BrowseResumeInteractionTest` | 四维单选可替换撤销，分类链接还原页码排序，冲突章节不更新追更基线，锁章保留限制。 | 多条件组合缺原站依据，继续仅发单维请求，真实锁章结构待核。 |

## 写真、音声与轻小说

下表列出本地代码与对应回归类。用例采用模拟响应或本地状态，缺证据一栏保留仍需核实的真实操作。G05、G10、G12 含此前已有的实现。

| 编号与站点 | 相关回归类 | 本地实现 | 尚缺证据或受限范围 |
|---|---|---|---|
| G01 4KHD | `GalleryContinuityTest`、`GallerySitesPluginsTest` | 首页增加独立热门架，热门和关键词各用自己的分页路径，详情按正文顺序显示实际加载张数。 | 尚未在设备上核对从多页正文退回热门第 2 页时的滚动位置。 |
| G02 Everia | `GalleryContinuityTest`、`GallerySitesPluginsTest` | 地区文章的标签注明全站范围，各篇保留自身图源，正文请求禁用会话 Cookie。 | 尚未用设备抓包核对图片请求及从全站标签退回原地区的位置。 |
| G03 4KUP | `GalleryContinuityTest`、`GallerySitesUpgradesTest` | 频道按风格和地区分组，保留 AI 增强来源，区分已确认的灯箱原图与仅预览图片。 | 尚未跨两个分类打开同一作品并核对设备历史记录唯一性。 |
| G04 GalleryEpic | `GalleryContinuityTest`、`SiteDirectoryRequestTest` | Coser 名录、作者作品、角色作品分路，保留父级标题，按目录 ID 区分同名角色，系列单页禁用远程翻页。 | 尚未实测系列、角色及作品三级返回时的滚动位置。 |
| G05 Cosplaytele | `GallerySitesPluginsTest`、`GallerySitesUpgradesTest` | 沿用已知视频角标和正文实取视频列表，按顺序显示段数并按分段身份打开第 2 段。 | 尚未在设备上验证播放后原图位置与父作品收藏去重。 |
| G06 FoamGirl | `FoamGirlSitePluginTest`、`GalleryContinuityTest`、`ChallengeAutoRetryTest` | 区分仅预览、正文缺页和安全验证。当前作品仅在同站有效验证更新并恢复前台后重试一次，退出取消等待。 | 尚无本人在官方验证页面取消、通过及返回的实测证据。 |
| G07 XXCosplay | `XxCosplaySitePluginTest`、`XxCosplayArchiveTest`、`BrowseResumeInteractionTest` | 同一父卡去重，按链接重开第 2 段，越界报错。频道可按图片、视频或含视频筛选本页已加载的卡片，清除后恢复原分页。 | 不同父作品的旧内嵌段 ID 可同为 `video-1`。遵守 M1 保留原分流，未开放跨来源混排或新增保存，未迁移历史。 |
| G08 CosWives | `CoswivesSitePluginTest` | 分开列出合摄人物，同名标签保留各自站内目标，无可靠地址仅显示文字，图序沿用原数组。 | 尚未在设备上逐个点击同名标签并核对返回后的页面。 |
| G09 CosBlay | `CosblaySitePluginTest` | 突出四个归档入口，分类第 2 页与正文第 2 页独立，缺页可重试，禁用搜索路由与查询请求。 | 尚未在设备上实测跨页面返回及上次所在页恢复。 |
| G10 CosersLove | `CosersloveVideoSitemapTest`、`CosersloveSitePluginTest` | 站点地图视频与 HTML 回退图集分流，区分空结果和失败，合并分页与继续阅读图片，校验总量及末张。 | 尚未由真实站点验证地图失效时的 HTML 回退、播放与返回。 |
| G11 BuonDua | `PagedAlbumSiteTest`、`ReaderProgressStoreTest` | 大图集分段加载并展示下一批状态，短页、重复、跳转或挑战拒绝污染缓存，成功解码后才推进阅读进度。 | 尚未在设备上验证弱网跨段、退场取消请求和重新进场。 |
| G12 PixiBB | `PagedAlbumSiteTest`、`SearchMixedKindIsolationTest`、`PixiBBExternalEpisodesSheetTest` | 首页、图集、视频分区各有路由，混合结果保留真实媒体类型，站外分集明确列出集号和目标。 | 尚未用真实外部播放器核对第 2 集失效时的跳转、凭证隔离与搜索位置恢复。 |
| A01 ASMR-100 | `Asmr100FeaturesTest`、`Asmr100TrackSubtitlesTest`、`AudioWorkViewModelTest` | 新增继续收听架、路径和位置，筛选使用声优与社团。按唯一完整音轨标签恢复，兼容合法旧索引，重排后跟随原轨，点播放才起播。 | 对只有旧索引的记录无法证明跨重排身份。尚未实测在线与离线文件名变化后的续听。 |
| N01 哔哩轻小说 | `LinovelibSitePluginTest`、`NovelDescriptorsTest`、`NovelReaderViewModelTest` | 分为找新书、看榜、读完结，区分月榜与总榜、注明公开收藏榜。保留文字阅读的章节与段落恢复，未启用站内搜索。 | 尚未在设备上完整走通从完结榜进入第二章中段并经历史恢复。 |
| N02 拷贝轻小说 | `CopynovelSitePluginTest`、`CopynovelParsersTest`、`NovelDetailNoticeTest` | 详情展开并定位上次卷章，处理迟到历史和同序号章节，未登录需验证、已登录仍受限分别提示，保留本地收藏。 | 尚无本人授权的真实锁卷和小说私有书架核验。未开放原站书架读写。 |

## 账号和原站操作

详细的逐站依据、复审步骤和测试边界见[原站账号与写回准入记录](../RAVEN_ACCOUNT_ELIGIBILITY.md)。

| 任务 | 本轮结果 |
| --- | --- |
| A2 | 核对 9 个既有账号站和 3 个候选站的代码及夹具。未取得本人真实授权下的身份和免费增量证据。 |
| A3 | nhentai、JMComic、PixiBB 均缺可验证的本人私有列表，不增加登录入口。 |
| A4 | 保留已有入口。新增私有列表未获准入，不主动读取、缓存或导入。 |
| A5 | 无通过 A3 的站点，候选站保留公开体验。 |
| W1 | 在本机模拟加入、移除、取消、重复确认和读回。没有实站测试目标或正反操作授权。 |
| W2 | 现有禁止重试和跳转的 API 请求增加一次发送限制。回环服务器检验请求数，挑战回退另测。未验证生产环境的主体和动作绑定，不能转为写入许可。 |
| W3 | 依赖 A4、W2 的实站证据。没有开启原站写入按钮，不自动重放。 |
| W4 | 无合格首站动作，不扩展到其它站点。本地收藏、追更和收听进度仍归本机。 |

## 工程验证

- Gradle Wrapper 离线运行全部 21 个模块的测试、Detekt、Debug Lint 和 Debug 构建。XML 共 2,628 项，2,617 项通过，11 项按测试条件跳过。跳过的均为日志、阅读内存、诊断快照及下载分类基准测试。Lint 无错误，11 条警告涉及目标 SDK、依赖版本或 ChromeOS ABI。
- 仓库红线脚本和文档统计均通过。热辣漫画受限章节会显式转换为不可阅读状态，静态规则提示该捕获分支返回常量。回归覆盖列表、直接进入、相邻章节与进度记录。
- 设备使用无线 ADB、Android 17 平板和新安装的隔离 Debug 包，未修改系统显示参数。离线测试包移除联网权限，使用本地构建的站点基包及 39 个站点 DEX，独立测试索引仅用于仪器测试。常规构建保留已固定的基包、签名索引和校验配置，不包含这组本地测试资源。
- 平板正常窗口约 668 × 1070 dp 和紧凑窗口约 360 × 800 dp 各通过 24 项，另有一次站点隔离加载验证。后台启动曾被系统拦截。将测试界面置于前台后，按原断言复测通过。测试完毕已卸载两个临时包。
- 每组覆盖频道 3 项，首页和历史 2 项，媒体路由 3 项，搜索和列表返回 8 项，视频标签与作者返回 2 项，书签和旋转 2 项，离线播放 1 项，关闭自动播放时的选源及回退 2 项，开启自动播放时的旋转、详情可见和画中画 1 项。窄窗口沿用同一台平板的系统环境。
- 媒体路由的 3 项补充测试使用临时合成卡片和已加载的站点注册表，核对 Iwara、Cosplaytele、XXCosplay、CosersLove、PixiBB 和两站小说的分派。未逐站走完真实网络下的搜索、详情及播放。平板宿主在最后一次等价提取保存搜索条件匹配函数之前构建，提取后重新通过整仓检查。
