# 原站账号与写回准入记录

## 2026-12-16 · P2 原站写回

长按作品卡片，或在支持的作品详情页选择「原站账号操作」。画廊和连载漫画可从「更多操作」进入。选择动作后还需确认一次，关闭面板、返回选择、登录成功、播放结束或收藏到本地都不会触发提交。只对当前启用的内置站点和可核实的作品开放，无痕模式、外部替换源、章节链接和无法核对的状态不提供写入。

| 站点 | 可选操作 | 提交前复查 |
| --- | --- | --- |
| Hanime1 | 加入和移出稍后再看，喜欢和取消喜欢 | 核对账号菜单、表单用户和视频 ID，使用最新防伪令牌。不能确认喜欢状态或已有负向评价时不显示喜欢操作。 |
| Rule34Video | 收藏和取消收藏 | 检查登录标记、作品 ID、成对的收藏控件和防伪字段。 |
| Iwara | 关注和取消关注作者，喜欢和取消喜欢视频或图库 | 核实当前用户、作者和作品，分别读取关注与喜欢状态，禁止关注自己。 |
| E-Hentai、ExHentai | 按分组收藏、移组、移出收藏 | 在所属域名核对图库编号和令牌，保留表单备注。ExHentai 拒绝访问时保留共享会话。 |
| 拷贝漫画、热辣漫画、拷贝轻小说 | 加入和移出书架 | 作品路径、原站 UUID 和登录态都需匹配。明确的空收藏记录表示尚未加入，缺失字段则停止。热辣漫画只使用本站接口。 |
| ASMR Online | 想听、在听、听完、重听、搁置 | 核对账号、作品编号和内部数字 ID，只更新收听状态，保留返回的个人评分及评论。 |

[确认流程](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/AccountWriter.kt)绑定站点、会话版本、作品和所选动作。同一站点同一时间只能提交一次。提交前重查，目标状态已达成时零提交。发送前再次核对账号、站点来源和无痕设置。禁止自动重试、重定向、缓存和浏览器回退。提交后重新读取，只有原站响应通过检查且新状态匹配才显示已确认（界面统一提示「已重新核对，原站当前状态与所选一致。」）。Hanime1 仅接受 `{}` 合成样本及明确携带 `success=true` / `ok=true` / `status` 为 `ok` 或 `success`（可选字符串 `message`）且无冲突或未知字段的 JSON 对象，其余明确拒绝、未知结构、登录页或损坏响应即使回读值与目标相同也判定为 `UNVERIFIED`。结果不明时「重新核对」只发读取请求。关闭面板不能撤回已经送达原站的请求。

### P2 验证范围

本轮定向回归共通过 287 项 JVM 测试（含 Robolectric）和 9 项 Android 14 断网模拟器测试。模拟器核对了实际加载的 41 站基础包，仅上述 9 站注册写回能力。界面测试使用 Iwara 合成数据验证确认、返回、重新核对、换号关闭、无痕及来源替换。其他站点的请求和响应由 JVM 夹具验证。

- [九站契约测试](../app/src/test/kotlin/com/raven/app/AccountWriteContractTest.kt)使用合成 JSON、表单和内存会话核对请求目标、参数、正反操作和回读。另见[提交保护测试](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/AccountWriterTest.kt)、[本机请求计数](../core/network/src/test/kotlin/com/raven/app/core/network/AccountSaveReadbackTest.kt)和[断网 Android 测试](../app/src/androidTest/kotlin/com/raven/app/AccountWriteAndroidTest.kt)。
- 接口参考包括[拷贝路由表](../reference/copymanga-3.1.1/routes.csv)、[漫画](https://github.com/caolib/kira/blob/main/lib/api/manga/manga_api.dart)和[小说](https://github.com/caolib/kira/blob/main/lib/api/novel/novel_api.dart)客户端、[LoveIwara](https://github.com/FoxSensei001/LoveIwara/blob/master/lib/app/services/user_service.dart)、[Kikoeru](https://github.com/kikoeru-project/kikoeru-express/blob/master/routes/review.js)、[Hanime 表单](https://github.com/Yuki-alice/LoveHan1me/blob/main/shared/src/commonMain/kotlin/lovehan1me/data/network/service/HanimeMyListService.kt)、[Rule34Video 公开脚本](https://rule34video.com/static/js/custom.min.js)和[图库收藏客户端](https://www.javatips.net/api/EhViewer-master/app/src/main/java/com/hippo/ehviewer/client/EhEngine.java)。
- 尚未用真实账号修改任何站点。热辣漫画接口兼容性、Hanime1、Rule34Video、E-Hentai 和 ExHentai 登录后的实际表单、令牌有效期、原站权限和更新延迟仍需实站确认。经账号本人明确授权后，选可恢复的作品，记录原始状态，在客户端执行单项变更，用原站独立刷新核对，再恢复原值。无需向他人提供密码、Cookie 或令牌。

## 2026-12-16 · P0 会话与 P1 原站列表

在「设置 → 站点账号」选择站点。进入账号页时只读本机加密会话。点击「验证登录状态」才会读取原站账号列表首页。ExHentai 需要单独验证访问权限，拒绝访问时保留共享登录。确认会话失效后清除对应凭据，提示重新登录。遇到限流、浏览器验证、网络异常或未知页面时保留凭据。

| 站点 | 固定入口 | 按需加载 |
| --- | --- | --- |
| Hanime1 | 喜欢、稍后再看、订阅 | 通过账号菜单确认用户 ID |
| Rule34Video | 收藏、稍后再看 | 登录返回首页后核对退出链接 |
| Iwara | 视频和图库各自的关注动态、喜欢列表 | 我的播放列表和列表内视频 |
| E-Hentai、ExHentai | 两站分别提供关注、收藏夹 | 各自的收藏分组 |
| 拷贝漫画、拷贝轻小说 | 两站分别提供书架、阅读历史 | 共享拷贝账号，分别读取漫画和小说 |
| 热辣漫画 | 书架、阅读历史 | 独立登录 |
| ASMR Online | 我的收藏、想听、在听、听完、重听、搁置 | 我的听单和听单内作品 |

共 9 站、7 组会话、25 个固定入口。站点首页提供账号入口，可直接进入个人列表或打开账号页选择分组和播放列表。导航只携带临时编号，切换账号或重启后需要重新选择。个人列表不走公共页面缓存，不自动合并本机收藏、历史或播放进度。P0 和 P1 仅涉及登录和读取。Cospie 的年龄确认单独管理。

### 证据和验收范围

2026-12-16 的本地回归通过了 245 项 JVM 测试（含 Robolectric）和 6 项 Android 14 断网模拟器测试。模拟器加载了本地基础包、41 个站点包和隔离运行组件，验证了七站的模拟表单登录、账号列表跳转和退出后的入口隐藏。EH 和 EX 采用 Cookie 导入，权限与过期分支由合成响应验证。测试专用资源只装入测试 APK，正式更新通道未改动。

- [账号列表契约测试](../app/src/test/kotlin/com/raven/app/AccountListsContractTest.kt) 覆盖读取、分页、异常响应、换号与旧请求。另见 [EH 分组](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhWatchedFeedTest.kt)、[Iwara 播放列表导航](../feature/browse/src/testDebug/kotlin/com/raven/app/feature/browse/IwaraAccountFolderTest.kt) 和 [Android 账号入口](../app/src/androidTest/kotlin/com/raven/app/SiteAccountListsAndroidTest.kt)。
- Iwara 的邮箱登录与凭据交换按 [gallery-dl 的 Iwara 客户端](https://github.com/mikf/gallery-dl/blob/master/gallery_dl/extractor/iwara.py) 核对，播放列表参考 [LoveIwara](https://github.com/FoxSensei001/LoveIwara/blob/master/lib/app/services/play_list_service.dart)。拷贝接口参考[客户端路由表](../reference/copymanga-3.1.1/routes.csv)。ASMR 状态参考 [Kikoeru](https://github.com/kikoeru-project/kikoeru-express/blob/master/routes/review.js) 及托管站公开前端。
- 本轮只用合成响应和公开匿名页面检查。真人账号仍需逐站确认登录、列表归属、空页、第二页、分组名称、过期后重新登录与退出。尤其需核对热辣漫画和拷贝轻小说的响应字段、Iwara 访问令牌寿命、ASMR 节点可达性和收藏分组的真实页面结构。

> **历史基线（仅作保留记录）**：以下「2026-12-15 · 实施前的准入记录」及其后各节均为账号功能实施前的评估基线，其中的候选站、待核项与结论可能已过时。现行结论以文档顶部已实施的 9 站 / 24 入口（P0–P2）章节为准。

## 2026-12-15 · 实施前的准入记录

以下保留实施前的证据与待核项。当前实现及验证范围以上方 P0 至 P2 记录为准。

**2026-12-15 · 本地复核**　现有 9 个账号站按凭证归属分成 7 组，其中 ExHentai 保留整站访问门槛。3 个候选站均保留公开浏览。本次未新增登录、私有频道或对原站的写回操作。

本记录核对 [站点频道](SITE_CHANNELS.md)、内置插件源码与合成夹具。下列主机来自插件声明，只标识已知读取或登录来源。本轮未联网查验原站说明，未使用真人账号，未对外提交。表中的空页、失败和退出行为来自本地契约，未观察到的原站行为均待核。测试名链接指向回归依据，不代表对应网站已通过在线验收。

## A2、A3、A5 · 三个候选站

这三项均缺少本人授权下的登录前后对照、免费使用证明、可验证的当前用户标识以及私有列表的条目和分页契约。未取得这些证据前，A3 不增加账号入口，A5 不展示私有频道。各站可独立复审。

| 唯一候选入口与公开来源 | 游客可用范围、条目标识和失败样式 | 否决依据与待核内容 |
| --- | --- | --- |
| nhentai 个人收藏 · `nhentai.net` | [NhentaiGalleryParsers](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiGalleryParsers.kt) 读取画廊 ID 与全站收藏数。公开列表按页读取。[NhentaiSitePluginTest](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt) 区分 401、403 挑战和资源标识错误。 | `num_favorites` 无法证明当前用户已收藏。缺个人列表所属账号、单条归属、空页标记、翻页方式和退出拒绝样式。 |
| JMComic 书架 · [JmcomicSitePlugin](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt) 中首选 `jmcomic-zzz.one` | 游客能按漫画及章节 ID 浏览，另有本机追更。[WnacgAndJmcomicPluginTest](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt) 覆盖公开镜像切换、挑战和跨资源跳转拒绝。 | 未证实有独立的免费原站书架。缺可固定的认证主机、账号主体、书架记录 ID、分页和过期提示。不能沿着公开镜像切换发送会话。 |
| PixiBB 个人列表 · `hub.pixibb.com` | [PixiBBSitePlugin](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/PixiBBSitePlugin.kt) 在聚合页翻页。图集以发布域和 slug 组合区分，视频另有类型后缀。[PagedAlbumSiteTest](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PagedAlbumSiteTest.kt) 验证跨域同名作品及分页，[GallerySitesPluginsTest](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt) 区分媒体域和请求域。 | 路由排除登录页，只能防止把它当作品。缺统一身份、跨发布域的列表归属、免费范围、私有分页和拒绝样式。不得向发布域或图片域转授凭据。 |

## A2、A4 · 既有账号逐站检查

下表中“保留”指当前应用已有能力。**所有待核增量的免费性、登录后增益及实站拒绝样式都未获真人验证**，本次不打开相应入口。即使两站共享会话，也分别判断访问资格、条目类型与权限。

| 站点和凭证范围 | 登录前后、身份来源 | 已知条目标识、分页和失败样式 | 仍缺的个人读取证据 |
| --- | --- | --- | --- |
| Hanime1 · `hanime1.me` | 游客可浏览公开内容。[HanimeAuthProvider](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeAuthProvider.kt) 从官方页面的账号入口识别 UID。[HanimeSources](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSources.kt) 在请求账号列表前和返回后核对会话。 | 保留喜欢、稍后再看、订阅。列表按页码和末页链接翻页，作品按视频 ID 打开。登录跳转、错误 UID、挑战、坏卡片均不能作为空列表。[HanimeFeedSessionTest](../sites/video/src/test/kotlin/com/raven/app/sites/video/HanimeFeedSessionTest.kt)、[R34vAndHanimeSitePluginTest](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt)、[HanimePrivateFeedTest](../feature/browse/src/testDebug/kotlin/com/raven/app/feature/browse/HanimePrivateFeedTest.kt) | 缺针对**当前作品**的权威保存状态查询。未在当前页看到作品不能推断为未保存。喜欢和订阅状态须另验。 |
| Rule34Video · `rule34video.com` | 游客可读视频、作者和角色目录。[R34vAuthProvider](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vAuthProvider.kt) 检查登录表单及新会话，显示名可来自用户输入。 | 公开视频用视频 ID 和页码。拒绝匿名会话，区分登录、限流及访问受阻。见上一行的双站插件测试。 | 缺稳定本人 ID、本人收藏和关注作者列表、私有页码及退出样式。推荐页和公开作者目录无法证明关注关系。 |
| Iwara · `www.iwara.tv`、`apiq.iwara.tv` | 游客可看视频和图库。[IwaraSession](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSession.kt) 保存令牌及登录名。[IwaraFeedSource](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraFeedSource.kt) 为关注请求检查会话。 | 保留关注视频和关注图库。[IwaraFeed](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraFeed.kt) 按媒体类型和作品 ID 区分，接口从第 0 页起，用总数和每页条数算末页。游客、空页、过期及换号见 [IwaraRequestContractTest](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraRequestContractTest.kt) 和 [IwaraSitePluginTest](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt)。 | 缺当前用户的稳定主体、针对指定作者的关注状态、个人播放列表的可见性和分页。作者 ID 与作品 ID 分开。 |
| E-Hentai · `e-hentai.org` | 游客可读公开画廊。[EhAuthSource](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhAuthSource.kt) 验证成员身份和会话。保留“我的关注”及原站标签设置入口。 | [EhFeedParser](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedParser.kt) 使用画廊 gid 和同类列表的下一页游标。[EhWatchedFeedTest](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhWatchedFeedTest.kt) 区分明确空页、登录提示、挑战和错误重定向。 | 缺原站收藏分组目录、组 ID、组内条目归属及分页。关注标签的更新列表无法证明收藏关系。 |
| ExHentai · `exhentai.org`，与 E-Hentai 共用凭证 | 游客受整站门槛限制。共享成员身份后仍需本站放行。[ExhentaiSitePlugin](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ExhentaiSitePlugin.kt) 使用独立站点描述。 | 通过访问检查后沿用画廊 gid 与本站游标。[EhSitesPluginTest](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt) 覆盖资格校验和共享会话。登录失效、挑战及未放行分别处理。 | 本站收藏列表、分组、空页与退出需独立核实。不能用另一站可访问的同号画廊证明权限。 |
| 拷贝漫画 · `www.mangacopy.com`、`api.copy202601.com` | 游客可浏览公开漫画和使用本机追更。[CopyAppApiStrategy](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyAppApiStrategy.kt) 读取令牌及显示名，显示名有输入值回退。 | 作品用 path_word，章节另有 UUID。公开列表按偏移量和总数翻页。[NewSerialComicSitesPluginTest](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt) 覆盖登录、章节缺失、换号和退出时取消旧请求。 | 缺原站主体 ID、个人收藏与历史的独立条目、分页和空页。原站历史仅考虑只读，不合并本机历史。 |
| 热辣漫画 · `m.relamanhua.org`、`mapi.hotmangasg.com` | 游客可浏览免费目录。[RelamanhuaAuthSource](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaAuthSource.kt) 独立保存令牌及显示名，不共享拷贝账号。 | 作品按 path_word、章节按 UUID 识别，目录支持偏移分页。上行的双站测试覆盖登录、退出和失效会话。 | 缺本人书架、单作品状态、条目 ID 和私有分页。相似接口结构无法证明相同权限。 |
| ASMR-100 · `www.asmr-100.com`，默认读取节点 `api.asmr-200.com` | 游客可听公开作品并在本机续听。[Asmr100AuthProvider](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100AuthProvider.kt) 读取用户名称和可选推荐标识。推荐标识用途限于推荐。 | 作品按规范化 workId 区分，另有数字 ID。公开列表按页读取。[Asmr100FeaturesTest](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt) 核对登录、令牌域、退出、节点挑战及 404，[Asmr100SitePluginTest](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100SitePluginTest.kt) 核对条目解析。 | 缺实际托管站上的本人 ID、在听／听完／重听的对应关系、状态枚举及列表分页。播放进度不能推出听单状态。 |
| 拷贝轻小说 · 与拷贝漫画共用令牌 | 游客可读公开卷。[CopynovelApiClient](../sites/novel/src/main/kotlin/com/raven/app/sites/novel/CopynovelApiClient.kt) 读取令牌及显示名。[CopynovelSitePlugin](../sites/novel/src/main/kotlin/com/raven/app/sites/novel/CopynovelSitePlugin.kt) 对登录前后仍锁定的卷分别提示需要验证和不可访问。 | 图书用 path_word，章节用卷 ID 加卷内索引。公开目录分页，分卷按需加载。[CopynovelSitePluginTest](../sites/novel/src/test/kotlin/com/raven/app/sites/novel/CopynovelSitePluginTest.kt) 覆盖锁卷、会话切换及正文请求隔离。 | 缺小说书架主体、作品归属和分页。不能从漫画收藏推断小说书架。锁卷标记本身不能证明登录即可解锁，确认仅限付费时暂停该项。 |

Cospie 只做年龄确认，参见 [CospieSitePluginTest](../sites/video/src/test/kotlin/com/raven/app/sites/video/CospieSitePluginTest.kt)。验证码、浏览器挑战、年龄同意和本地收藏都不能证明账号身份。其余站没有本轮核准的新增账号入口。

### 私有列表复审方法

1. 在许可的官方来源核对免费范围和身份响应。对照同一个入口的访客、本人空列表、非空列表和退出结果，支持分页时核第二页、重复条目和末页。保留去标识结构与证据日期。
2. 对照 [SitePluginContractTest](../app/src/test/kotlin/com/raven/app/SitePluginContractTest.kt)、[SiteAuthWebPolicyTest](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/auth/SiteAuthWebPolicyTest.kt)、[SiteAccountViewModelTest](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt) 和 [SiteSessionStoreTest](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteSessionStoreTest.kt)，分别验证登录取消、越域跳转、身份错误、重开、失效、撤销及共享凭证退出。失败不能覆盖之前的有效会话。
3. 用对应站点夹具验证无账号不发私有请求，账号切换后旧响应不显示。账号频道只在主动进入时读取，列表行只用稳定作品标识打开详情，不能隐式导入收藏与历史。

## W1 · 逐动作核对

目前没有一项具备经许可的状态设定协议和独立实站回读证据。上表列出的业务主机用于现有功能，尚未核准任何写目标。各项均缺原站防伪要求、明确成功／拒绝结果及真实回读对照。凡是只有盲切换、必须借用镜像、不能确认当前账号或不能读回目标状态的动作，均维持关闭。

| 独立动作 | 目标、前态与判定缺口 | 结论 |
| --- | --- | --- |
| Hanime1 加入原站稍后再看 | 绑定已核验 UID 与视频 ID。须先查到未保存，指定加入后重新查到已保存。列表读取无法覆盖未加载页。 | 未通过。已保存时应零提交。 |
| Hanime1 移出原站稍后再看 | 同一 UID 和视频 ID，须先查到已保存，指定移出后查到未保存。移出权限须单独验证。 | 未通过。未保存时应零提交。 |
| Hanime1 喜欢／取消喜欢 | 需独立的喜欢状态及正反操作。[HanimePlayerOriginTest](../feature/player/src/testDebug/kotlin/com/raven/app/feature/player/HanimePlayerOriginTest.kt) 仅核本地操作和来源隔离。 | 两项关闭。 |
| Rule34Video 收藏／取消收藏 | 需账号主体、视频 ID、收藏状态及正反操作。 | 两项关闭。 |
| Iwara 关注／取消关注 | 需当前用户与目标作者的稳定 ID、关注状态及正反操作。 | 两项关闭，不编辑播放列表。 |
| E-Hentai、ExHentai 指定分组收藏／移除 | 各自绑定所属站、账号、gid 和分组，验证只改变目标分组，另一站和其他组不变。 | 两站四项独立关闭，不代改标签规则。 |
| 拷贝漫画收藏／取消收藏 | 需漫画作品与远端记录标识、当前收藏状态。 | 两项关闭，不触发本地追更。 |
| 热辣漫画加入／移出书架 | 需本站本人书架标识、作品和所属条目。 | 两项关闭，不借用其他站身份。 |
| ASMR-100 设为在听／听完／重听 | 每个目标状态均需核实托管节点、账号、听单作品 ID、前态和回读。 | 三项关闭，播放结束零提交。 |
| 拷贝轻小说加入／移出书架 | 需单独确认小说书架、图书 ID 和归属，不能使用章节或漫画 ID。 | 两项关闭，不改变阅读权限。 |

## W2–W4 · 传输验证与开放边界

- **W2**　[AppDiGraphTest](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt)、[SiteCallPolicyTest](../app/src/test/kotlin/com/raven/app/SiteCallPolicyTest.kt)、[SiteHttpClientTest](../core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt)、[ChallengeFallbackHttpClientTest](../core/network/src/test/kotlin/com/raven/app/core/network/ChallengeFallbackHttpClientTest.kt) 分别提供宿主装配、来源权限、会话与传输、浏览器回退的本地依据。已有只读测试不能证明完整写入路径。原生传输实验与具体站点授权分开验收。
- **W3**　首站需要 A4 的单条状态查询、W1 的逐动作证据以及 W2 的端到端计数。未满足时不展示原站确认按钮。若将来开放，同一目标互斥，每次确认只绑定该站、当前身份与会话版本、目标及分组。取消、过期、无痕、已达目标或仅完成登录时零提交。超时、断流和回读矛盾时仅允许核实，切号后丢弃旧结果，旋转和进程重建不重放。
- **W4**　其他站逐动作复审。一个动作通过不自动开放反向操作、同站其他操作或共享账号的另一站。新登录候选本轮只评估读取。远端状态不能替代本地收藏、片单、续读和追更。

### 本地与真人证据的分界

| 离线夹具与计数位置 | 覆盖范围 | 仍未证明 |
| --- | --- | --- |
| [AccountSaveReadbackTest](../core/network/src/test/kotlin/com/raven/app/core/network/AccountSaveReadbackTest.kt) · 本机 MockWebServer 收到的 GET 和 POST | 使用测试专用单条保存状态，经过 SiteHttpClient 和 HostPacer。加入和移出各自先读、确认前复查、提交一次、独立回读。重复目标、取消、另一客户端已达目标、换号或排队时退出均无写请求。服务端收下后切号，不采纳旧响应。403 保持原值。超时后旧确认不能再次发送，只读核查已保存状态。 | 合成标识、回环地址与测试专用确认对象不能证明原站协议、业务主机、防伪要求或官方用户身份。 |
| [SingleExchangePostTest](../core/network/src/test/kotlin/com/raven/app/core/network/SingleExchangePostTest.kt) · 本机服务器请求数 | 同一请求克隆、307／308、401、403、429、503、断流、超时均检查投递次数。另设反例，AccountSaveReadbackTest 故意新建两个请求，单次计数断言必须失败。 | 重用同一请求的保护不能阻止上层新建第二个请求。 |
| ChallengeFallbackHttpClientTest.accountPostDoesNotUseBrowserEvenWhenTheApiSupportsFallback · 原生和浏览器两端的记录器 | 具备浏览器回退能力的模拟 API 收到挑战时，绑定账号会话的 POST 原生调用一次、浏览器调用零次。 | 此用例单独核对回退策略，未串接真实站点、身份确认或播放器。 |

生产环境仍缺可信本站身份与权限、按站点和动作绑定的唯一确认、两个入口并发、外部来源替换、无痕、旋转及进程重建的联合验证。离线计数不足以开放写回。实站验证须由本人分别明确授权可恢复的正反操作，并在原站独立刷新核对。本文不保存账号内容或私人响应。
