# 39 个原生站点的频道与能力

在 Raven 切换到目标站点后，从首页「本站频道」直接打开常用频道。点「全部频道」可浏览完整的「内容频道」与「目录索引」。也可以用首页顶部的网格按钮进入同一页。频道列表中的「搜索本站」按站点能力显示，目录条目可继续打开对应的作品列表或下级目录。带锁的频道需要站点账号。阅读或播放入口位于作品详情，有章节目录的作品可在详情中选集。 [首页入口](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteChannelShortcuts.kt) · [频道页](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFunctionsScreen.kt)

首页展示最多五个快捷入口。插件可用 `featuredSectionIds` 指定优先顺序，其余位置由已声明的内容频道和目录补足。频道页可按 `groupTitle` 显示相关内容频道，例如 Iwara 的视频、图库和关注。首页主列表与内容架由 `loadHome` 返回，可选内容架随响应而变。表中能力按已注册插件的描述、路由、解析器与现有夹具核对。上游待核验栏记录接入前需要的具体证据。 [站点注册顺序](../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt) · [频道选择规则](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteChannels.kt) · [插件维护指南](SITE_PLUGIN_GUIDE.md)

「设置 → 站点账号」集中列出九站的账号频道。验证登录会读取原站列表首页。播放列表、收藏分组和听单在点击后加载。逐站范围与待核项见[原站账号记录](RAVEN_ACCOUNT_ELIGIBILITY.md)。

## 视频（13 站，含番剧）

| 站点 | 内容频道 | 首页主列表与内容架 | 目录、搜索与访问 | 上游待核验 |
|---|---|---|---|---|
| Hanime1 `hanime1` | 最新上市、最新上传、日／周／月排行、观看次数、赞好比例、他们在看、裏番等十类。账号频道为喜欢、稍后再看、我的订阅 | 最新上市，本日排行架。快捷入口包含三个账号频道 | 搜索支持关键词、标签与作者范围。账号频道用 WebView Cookie 会话中的用户 ID | 为 `/user/<uid>/likes`、`saves`、`SL` 补已登录空列表及会话过期响应夹具 |
| Rule34Video `r34v` | 热门榜、最新更新、高分榜、为你推荐、原站收藏、稍后再看 | 最新更新，热门榜。首页可直接打开角色与作品、作者字母索引、标签索引 | 分类、角色与作品、作者字母索引、作者、标签。原站频道索引为空，保留旧链接。搜索支持关键词、标签、作者、角色，账号登录可选 | 核对 `/for-you/` 的下一页入口 |
| Iwara `iwara` | 最新上传、趋势／热门／点赞／播放榜、最新图库、图库点赞榜、关注动态、关注图库、喜欢的视频和图库 | 最新上传，趋势榜。快捷入口依次为视频、图库、趋势和两类关注 | 关键词、标签、作者可查视频或图库。两类关注均需 Iwara 账号，分别走视频和图片订阅接口 | 各取视频及图库关注在空列表、分页和会话过期时的响应，核对两条路由的返回差异 |
| MissAV `missav` | 最近更新、新作上市、日／周／月热门、无码流出、中文字幕、人气排行 | 最近更新，人气排行架。快捷入口包含类型、女优、片商目录 | 类型、女优、片商目录。搜索支持关键词、标签、作者。镜像自动切换 | 详情中已能识别系列和厂牌链接，接入目录前核对 `/series`、`/labels` 首页及翻页样本 |
| rou.video `rouvideo` | 为你推荐、全部影片 | 为你推荐，全部影片架 | `/cat` 提供分类，`/series` 提供可翻页的系列目录。关键词和标签搜索，系列条目可打开 `/s/<id>` | 分类首屏 128 项，系列目录首屏与次页各 26 项 |
| Pornhub `pornhub` | 最新、热门精选、最多播放、评分最高、最长时长 | 最新，最多播放架。快捷入口包含分类、演员、频道 | 分类、演员、频道、公开播放列表目录。单个播放列表只展示公开首批作品。搜索支持关键词、标签、作者 | 核对桌面和移动版的 `/channels` 与 `/pornstars` 翻页链接和空页标记 |
| HohoJ `hohoj` | 为你推荐、最近更新、日本无码、中文字幕、日本有码、欧美 | 为你推荐 | 分类目录从首页提取，演员目录可翻页。关键词搜索与分类列表使用 `p` 翻页 | 核对首页分类入口的两个筛选参数及其翻页链接是否同时保留 |
| LeakGallery `leakgallery` | 首页视频 | 首页视频 | 标签目录、关键词与标签结果，首页和搜索均取公开列表首批 | 如网页能继续加载，留存下一批同站请求与结果中的独立视频 ID，确认可用的续页参数 |
| JavMenu `javmenu` | 有码、无码、欧美、FC2 分区及各自在线、日榜、周榜、月榜，另有华语、动画、AI 短剧 | 有码 · 在线看 | 演员和系列六个目录，关键词搜索。原分区部分详情只有资料。遇挑战时在应用内手动完成本站安全验证 | 平板已核对有码列表、翻页、详情及相关推荐封面。图床拒绝第三方请求时可能无法显示 |
| JAV.GURU `javguru` | 最新发布 | 最新发布 | AV 分组，关键词搜索和站内验证 | 在「线路与清晰度」切换当前作品可用的 SB、VO、LU、VI、DD、JK，保留「站外播放 → 原站选源」。地区限制单独提示 |
| Xasiat `xasiat` | 最新更新、热门、高分 | 最新更新 | 关键词搜索和站内验证 | 已在平板核对最新列表、封面、翻页和 MP4 分段响应。搜索仍需核验 |
| 花子动漫 `huazidm` | 最新更新、连载动画、TV 动画、剧场、美漫、特摄 | 最新更新 | 关键词搜索可能要求验证码，分集可切换线路，支持按 Bangumi ID 打开 Animeko | 需验证的搜索、未收录的媒体域名 |
| MX动漫 `mxfuns` | 日漫、国漫、动画、剧场、特摄、美漫 | 日漫 | 按分类分页、分集选线、关键词搜索，安全验证页会提示验证 | 各线路的地区可用性与 CDN 变更 |

[Iwara 插件夹具](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt) · [Hanime1 与 Rule34Video 插件夹具](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt) · [视频站能力夹具](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt) · [HohoJ 分类夹具](../sites/video/src/test/kotlin/com/raven/app/sites/video/HohojSitePluginTest.kt)

## 漫画（6 站）

| 站点 | 内容频道 | 首页主列表与内容架 | 目录、搜索与访问 | 上游待核验 |
|---|---|---|---|---|
| E-Hentai `ehentai` | 最新／热门画廊、排行榜、我的关注、原站收藏夹及十类画廊 | 最新画廊 | 关键词、标签、作者、角色搜索，支持语言与排除标签。公开浏览，可选 WebView 登录或 Cookie 导入。关注需账号，原站标签设置从站点账号打开 | 核对 `/toplist.php` 的榜单结构与 `/watched` 的列表 |
| ExHentai `exhentai` | 最新／热门画廊、排行榜、我的关注、原站收藏夹及十类画廊 | 最新画廊 | 使用 E-Hentai 的搜索维度和账号存储。全站需登录，Cookie 导入先验证画廊可访问。原站标签设置从站点账号打开 | 采样同账号在 ExHentai 的榜单与关注页，核对放行后的列表结构 |
| nhentai `nhentai` | 最新画廊、今日／本周热门、同人志、漫画、杂项、画师 CG、游戏 CG、西方、图集、Cosplay | 最新画廊，今日热门架 | 关键词、标签、作者、角色搜索，支持排除标签、语种和页数 | 由原站列表控件确认可用的其他榜期，核对页次和 API 排序值 |
| Hitomi `hitomi` | 最新画廊、日／周／月／年热门、同人志、漫画、画师 CG、游戏 CG、图集 | 最新画廊，今日榜不可用时显示年度热门架。「查看全部」打开实际展示的榜期 | 关键词、标签、作者、角色搜索，支持语言与排除标签，使用站点索引 | 核对各榜期的索引分页和空页响应 |
| WNACG `wnacg` | 最新画廊、同人志、单行本、杂志短篇、CG 画集、韩漫、Cosplay | 最新画廊，同人志与单行本架 | 关键词、标签、作者搜索。分类随语言使用对应列表，三类支持中日分页合并 | 核对原站语言与分类链接的对应关系，尤其是双语合并表之外的分类 |
| JMComic `jmcomic` | 最新漫画、热门排行、同人、单本、短篇、韩漫、其他 | 最新漫画，热门排行架 | 关键词、标签、作者搜索。支持镜像切换、多章节选集和作品订阅 | 用两种镜像的 `/albums?o=mp` 次页校验排序与去重，榜单使用现有漫画卡片解析 |

[E-Hentai 与 ExHentai 夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt) · [nhentai 夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt) · [Hitomi 索引夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt) · [WNACG 与 JMComic 夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt)

## 连载漫画（6 站）

六站均实现 `SeriesSource`，可从作品详情进入章节目录。作品订阅读取同一章节列表。 [连载接口](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteCapabilities.kt)

| 站点 | 内容频道 | 首页主列表与内容架 | 搜索与访问 | 上游待核验 |
|---|---|---|---|---|
| 拷贝漫画 `mangacopy` | 最近更新、人气、推荐、已完结，排行榜（日／周／月／总榜）和二十个题材，另有原站书架、阅读历史 | 最近更新，推荐、日榜、最近更新、已完结架。首页优先显示最近更新、日榜、已完结、推荐 | 专题目录可翻页。关键词、标签、作者搜索，支持题材筛选与可选账号登录 | 榜单当前固定 `audience_type=male`。从原站榜单控件取其他受众的值和对应响应，再确认能否独立浏览 |
| 热辣漫画 `relamanhua` | 最近更新、人气、推荐、已完结，排行榜（日／周／月／总榜）和二十个题材，另有原站书架、阅读历史 | 最近更新，免费推荐、日榜、已完结架 | 关键词、标签、作者搜索，可选账号登录。目录列表使用免费筛选 | 核对 `free_type` 在目录与推荐中的取值，以及免费榜榜期与受众参数 |
| 漫蛙2 `manwa2` | 最近更新、人气榜单、连载中、已完结、韩漫、日漫、国漫 | 最近更新，人气榜单架 | 关键词及标签搜索，章节图源支持换线。单章图页接口遍历最多十页 | 取图页接口声明超过十页的章节样本，确认完整目录的分页字段 |
| 包子漫畫 `baozimh` | 热门漫画、最新上架、连载中、已完结、四个地区、25 个题材 | 热门漫画，最新上架架 | 关键词搜索和 AMP 分类。当前搜索与最新上架各取一页，阅读器可串接最多 20 个子页 | 核对 `/list/new`、`/search` 的下一页标记及分类 API 的分页契约 |
| 嬉皮漫畫 `hipmh` | 最近更新、人气、随机漫画、最新上架、连载中、已完结、国漫、韩漫及七个题材 | 最近更新，人气榜架 | 探索题材和标签目录。关键词搜索按相关性。旧 `weekly` 请求仍打开人气列表。章节目录最多取 40 页，每页请求 100 条 | 如原站提供独立周榜，核对路由、分页和排名结果 |
| 瓜子漫画 `guazimanhua` | 最近更新、人气榜，题材／地区／受众／连载状态等共 41 个入口 | 最近更新，人气榜架 | 关键词搜索，详情用 JSON-LD 和 DOM 读取章节目录 | 核对 `/category.php` 组合多个筛选维度时的链接与翻页行为 |

[连载漫画契约夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt) · [扩展能力夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt) · [排序与分页夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/SortAndPaginationSemanticsTest.kt)

## 写真（11 站）

| 站点 | 内容频道 | 首页主列表与内容架 | 目录、搜索与详情 | 上游待核验 |
|---|---|---|---|---|
| 4KHD `4khd` | 最新更新、热门写真、Cosplay、写真集 | 最新写真 | 关键词与标签搜索，多内容页图集。热门写真从独立频道进入 | 用 `/pages/popular` 次页与 `/search/<关键词>/page/2` 样本分别验证列表次页 |
| Everia `everia` | 最新更新、日本、韩国、中国、泰国、Cosplay 写真 | 最新写真 | 关键词与标签搜索，多内容页图集，文章图源域随帖子变化 | 用地区归档和多内容页文章样本核对归档页数与分页图源 |
| 4KUP `4kup` | 最新更新、Cosplay、国风、日系、韩系、AI 增强、亚洲、欧美、越南 | 最新写真 | 模特目录按每页 100 项展示。部分档案没有公开作品。支持关键词与标签搜索，从正文灯箱链接取图 | 核对分类归档的下一页与 `thumb-photo` 原图链接在新文章中的结构 |
| GalleryEpic `galleryepic` | 最新更新 | 最新写真。快捷入口依次为 Coser、角色、作品系列、最新写真 | Coser、角色、作品系列目录。关键词搜 Coser 目录，作者或角色范围打开写真列表。系列可展开角色 | 系列总目录和单系列角色目录当前取一页，核对 `/en/parodies` 与 `/en/parody/<id>` 的分页线索 |
| Cosplaytele `cosplaytele` | 最新更新、Cosplay、Cosplay Ero、Cosplay Nude、含视频写真 | 最新写真 | 人物榜、分类和热搜目录。关键词与标签搜索。图集详情可显示内嵌 Cossora 视频并打开视频播放；列表卡片带播放图标或 `N videos` 文案时显示「含视频」角标 | 取纯视频和图文混合的文章，核对「含视频写真」分类次页、角标与播放器链接 |
| FoamGirl `foamgirl` | 最新写真、中国、日本、韩国、泰国、Cosplay | 最新写真 | 关键词搜索和分类归档可翻页，图集文章可跨内容页；部分帖为单页预览图。遇验证提示时通过「打开安全验证」继续 | 抽查地区分类和搜索的次页排序 |
| XXCosplay `xxcosplay` | 最新作品 | 最新作品 | Coser、标签目录，条目可打开相应图集列表。关键词搜索分页，图片顺序沿用原站灯箱。灯箱内嵌视频：仅含视频的作品以视频作品打开视频详情页，图文混合作品在图集详情提供内嵌视频，列表分别标注「视频」「含视频」 | 核对 `/artists`、`/tags` 的次页和子列表排序字段；抽查纯视频与图文混合作品的视频详情与角标 |
| CosWives `coswives` | 最新写真、热门写真 | 最新写真 | Coser 与角色目录可翻页。关键词与标签搜索，详情读取完整 RSC `imagesArray`，展示 Coser 与标签 | 用 `?page=2` 与 `?q=`、`?tag=` 次页核对卡片和分页按钮；抽查含多 Coser 标签的详情 |
| BuonDua `buondua` | 热门写真、最新写真 | 热门写真 | 站内验证，写真按正文页顺序合并 | 平板已核对热门和最新的偏移分页、跨页原图及末图。大图集按需加载 |
| PixiBB `pixibb` | 首页、写真、视频 | 首页 | 模特目录、关键词搜索、跨域写真详情、站外分集播放 | 已核对公开列表、搜索、图集分页和分集地址，站外播放由上游提供 |
| CosBlay `cosblay` | 最新写真、Cosplay、欧美写真、纯美写真 | 最新写真 | 分类归档与多内容页图集。关键词搜索可翻页 | 用分类 `/page/2` 与 `/<id>.html/<page>` 核对分页图源 |

[写真搜索与目录夹具](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt) · [FoamGirl 夹具](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FoamGirlSitePluginTest.kt) · [XXCosplay 夹具](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/XxCosplaySitePluginTest.kt)

## 轻小说（2 站）

| 站点 | 内容频道 | 目录与访问 |
|---|---|---|
| 哔哩轻小说 `linovelib` | 最近更新、最新入库、点击与推荐等榜单、完结精选及文库分类，共 30 个入口 | 书页进入目录。原站搜索需要验证码，当前不提供站内搜索 |
| 拷贝轻小说 `copynovel` | 人气、最近更新、17 个题材快捷入口、书架和阅读历史 | 支持搜索与题材目录，按卷读取章节。题材目录过滤原站明确标记为零的分类 |

拷贝轻小说可用拷贝账号读取原站书架和阅读历史。漫画和轻小说分开显示，退出登录影响两个站点。

## 音声（1 站）

| 站点 | 内容频道 | 首页主列表与内容架 | 目录、搜索、音声与访问 | 上游待核验 |
|---|---|---|---|---|
| ASMR Online `asmr100` | 最新发售、最近收录、推荐（需登录）、随机，另有排行榜（热门／销量／高分）、语言与字幕、年龄分级和主题（环绕音／掏耳／耳语） | 最新音声，热门、字幕、高分架，登录后可显示推荐。快捷入口优先展示带字幕、声优、社团、销量排行 | 标签、声优、社团目录。关键词、标签、作者搜索及字幕、语言等筛选。作品详情提供音轨树、直连音频与受支持的字幕，登录后可读取推荐偏好、五种收听状态和自建听单 | 分别取声优和社团同名搜索样本，核对作者范围与目录选择。补含多种字幕文件的轨道响应，核对关联规则 |

[音声首页、目录和轨道夹具](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt)

## 下载

打开「全部频道」中的「下载」分组，可以进入本站支持的作品列表或查看「本站下载」。作品详情提供该作品实际可用的下载选项。视频和图集支持在 Raven 内离线打开。

| 站点 | 原站下载方式 |
|---|---|
| Rule34Video、Iwara | 播放页的下载面板显示原站文件和可用的播放流离线选项。作品长按菜单加入队列时优先选择原站文件。 |
| E-Hentai、ExHentai | 图集下载可选标准图或原图，支持整本及指定页码。整本原站归档在浏览器打开确认页，费用和额度以站点显示为准。 |
| ASMR Online | 从作品长按菜单或作品详情打开「保存原站音轨」，选择站点提供的音轨格式并保存到 Android 文件夹。 |

## 原站功能的后续核验

| 站点 | 上游证据 | 接入前需确认 |
|---|---|---|
| Iwara | 官方更新记录提到播放列表缩略图、分页和删除功能。 [官方更新记录](https://www.iwara.tv/changelog) | 公开播放列表的分享链接、条目顺序及下一页。已接入本人播放列表读取，编辑功能仍待评估。 |
| ASMR Online | Kikoeru 上游支持按「在听」「听完」「重听」等状态读取个人作品。 [Kikoeru 服务端](https://github.com/kikoeru-project/kikoeru-express/blob/master/routes/review.js) | 读取需登录。待核对真实账号下的状态与本机续播位置。 |
| 拷贝漫画 | 仓库留存的官方客户端路由表列出账号收藏、浏览历史与专题。 [客户端路由表](../reference/copymanga-3.1.1/routes.csv) | 专题目录已接入。书架与历史需用登录响应核对权限与分页。原站收藏应独立显示，写入本地收藏由用户选择。 |

## 声明与运行边界

- 这 39 个描述的 `sections` 均有条目，同一描述内的频道 ID 各自唯一。目录可同时在描述和 `DirectorySource` 声明，频道页按 ID 保留目录源提供的定义。 [频道归并规则](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteChannels.kt)
- JMComic 的「热门排行」复用原有 `/albums?o=mp`。rou.video 与 GalleryEpic 所称的「系列」是目录入口，漫画的选集流程由 `SeriesSource` 提供。 [JMComic 请求夹具](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt) · [插件接口](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SitePlugin.kt)
- 拷贝、热辣、包子、WNACG、rou.video、ASMR Online 的首页翻页沿用主列表的起始请求。内容架的「查看全部」使用自己的请求。 [首页分页加载](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeFeedLoader.kt)
- 抓取受限、会话过期与数据结构变更可影响实际可用性。站点详情中的分类、作者、评论与相关条目以解析出的字段为准。 [上游排障](SITE_PLUGIN_GUIDE.md#5-上游站点改版排障手册)
