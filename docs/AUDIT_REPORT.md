# Raven 存量代码体检报告

2026-12-01 · 阶段一 · 分支 `refactor/anti-bloat-audit` · 基准提交 `1b17b2d`

`main` 的本地快照包含此前工作区的 103 个文件。下列行号对应同一快照，可以在四个批次之间用它比较行为和变更范围。

## 结论与覆盖范围

| 检查项 | 全部命中 | 对批次决策的影响 |
|---|---:|---|
| 超过 250 行的 Kotlin 文件 | 380 | 289 个主源码，91 个测试；纯配置候选也保留在附录 A，按行数降序 |
| 超过 80 行的 Composable | 232 / 550 | 均在主源码中。最长的视频播放页面为 926 行 |
| 至少四个分支的表达式 | 423 | 419 个 `when`、4 条 `if-else` 链；413 处主源码、10 处测试。附录 C 标记同形映射和同函数调用线索 |
| 异常处理 | 12 处主源码、15 处测试的空块 | 12 处主源码块均只有注释；其中有的在块外保留失败状态，逐项判断见 P0 |
| 非空断言 | 23 处主源码、299 处测试 | 主源码涉及 13 个文件，3 个文件各有 3 处；静态复核未确认可达空指针 |
| 站点重复 | 6 组整函数体一致，10 组人工对照 | 两种统计有重叠。先复用已有请求、路由和分页实现，再动调用方 |
| 其余运行时红线 | 319 个正则构造、33 处生产颜色字面量、2 处主源码客户端构造已复核 | 正则字面闭合符、业务页面硬编码色值、每请求新建客户端、自动播放触发全屏均无已确认命中 |

扫描清点了 19 个 Gradle 项目、独立的 `build-logic` 和共享截图测试源码。1108 个 Git 跟踪文件中，全部 793 个 `.kt` 与 23 个 `.kts` 均用临时 PowerShell 入口和本机 Kotlin 2.3.21 语法树解析，解析错误为零。793 个 `.kt` 含 585 个主源码（含工具模块）、204 个测试源码、4 个构建逻辑源码。附录按物理行计数，包含空行与注释，忽略末尾换行产生的虚行；函数从直接标注的 `@Composable` 或声明关键字中较早的一行起，含声明结束行。源码集、构建脚本、XML 与文档中的同名样例分别处理。

仓库现有 `scripts/check-redlines.ps1` 已通过；其千行文件提示有 15 条，无法覆盖新版的 250/80 行限制。本阶段的验证为静态检查，未运行 Gradle 回归、模拟器、真机 ICU 或在线站点探测。

## P0 · 硬红线与失败处理

P0 采用仓库的硬红线口径，下面分别记录触发条件和可见影响。本轮未确认新的正则崩溃或可达的断言崩溃。

### 核心与功能模块 · 空 catch

| 所在位置 | 失败时的实际行为 | 修复或保留条件 |
|---|---|---|
| [SiteCookieJar.kt L98](../core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt#L98) | 加密存储读写异常后跳过会话持久化，调用方收不到失败信号，后续进程可能没有本次会话更新 | 在现有网络或会话诊断中记录操作和错误类型；保持 epoch 校验，日志中排除 Cookie、请求头、密钥与响应正文 |
| [OfflineAutoCleanup.kt L74](../core/media/src/main/kotlin/com/raven/app/core/media/download/OfflineAutoCleanup.kt#L74) | 一个离线项目删除失败，继续处理其他项目，未记下哪次清理失败 | 保留逐项隔离，报告失败计数，验证取消依然传播 |
| [PlayerViewModel.kt L261](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt#L261) | 切换媒体时旧进度写回失败，随后重置进度策略，最近进度可能丢失 | 走既有进度错误记录路径；覆盖旧条目失败、新条目仍可打开 |
| [PlayerCastController.kt L88](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerCastController.kt#L88) | 本地中继已关闭；远端停止命令异常后仍显示“已断开投屏” | 单独表达远端未确认，保留本地立即撤销访问和协程取消 |
| [SubscriptionSyncRunner.kt L465](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L465) | 搜索中一个站点失败只继续循环；所有站点均失败才返回失败。首次部分成功造成后续旧条目标为未读，见 P2 | 第一批记录部分失败；基线语义的改变单独确认 |
| [SearchDiscoveryController.kt L139](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscoveryController.kt#L139) | 首选查询抛错后改查热门列表，前一次失败原因丢失 | 保留回退，将可恢复错误接入已有诊断，避免笼统吞掉严重错误 |
| [LanCastHttpProxy.kt L79](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt#L79)、[LanCastHttpProxy.kt L98](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt#L98) | 关闭监听或客户端主动断开会抛 I/O 异常，`finally` 负责回收 | 将主动关闭与意外监听失败区分，正常断开无需产生用户告警 |
| [VideoDownloadEngine.kt L266](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt#L266) | 刷新失败后已有下载失败状态，`finally` 仍可发送失败通知 | 复用既有失败信号，覆盖刷新被取消、移除中、重试排队三条路径 |
| [ImageFavoritesScreen.kt L266](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt#L266) | 块外统计失败数量，向用户反馈，并保留失败项供重试 | 维持成功和失败计数，若接入诊断避免逐张重复提示 |
| [LocalMetadataReader.kt L101](../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalMetadataReader.kt#L101) | XML 实现不支持可选工厂特性时继续，另有 DOCTYPE 拒绝及实体解析防护 | 保留合法元数据兼容路径，并用拒绝外部实体的既有用例验证 |
| [ReaderChapterPrefetcher.kt L193](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderChapterPrefetcher.kt#L193) | 预取失败后继续，正常前台缓冲可以再加载 | 保留前台重试和限流退出，使用已有预取诊断 |

### 核心模块 · 具体站点分派与占位地址

- **`:core:security`**。凭据库直接对 `accountId: SiteId` 做 EH/EX 特判，旧记录的所有者规则与公共模型重复。若改变顺序或关联数据，可能无法读回旧记录。建议从账户模型派生兼容键，保留“账户自身优先”和按原所有者解密的行为。验证老格式 EX 记录、双记录、退出后清除、重新登录后的代际隔离。此处涉及凭据契约，应在批准第二批具体范围时明确纳入。[SessionVault.kt L425](../core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt#L425)、[SessionVault.kt L443](../core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt#L443)、[SiteModels.kt L31](../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt#L31)
- **`:core:network`**。诊断快照在目标地址为空且注册表没有可用站点时填入硬编码的测试域名，快照会据此推导主机信息。实际探测入口在请求前返回“未找到可供诊断的目标站点地址”。建议让快照表达“无目标”，验证空注册表时主机和代理展示、请求次数为零。该项触及新版正式代码禁止硬编码测试地址的规则，实际影响限于诊断展示；待批次范围确认。[NetworkDiagnostics.kt L93](../core/network/src/main/kotlin/com/raven/app/core/network/NetworkDiagnostics.kt#L93)、[NetworkDiagnostics.kt L108](../core/network/src/main/kotlin/com/raven/app/core/network/NetworkDiagnostics.kt#L108)、[NetworkDiagnostics.kt L151](../core/network/src/main/kotlin/com/raven/app/core/network/NetworkDiagnostics.kt#L151)

### 其余红线核查

| 检查 | 核实结果与定位 |
|---|---|
| 正则 `}` / `]` | 全部 308 个可直接取值表达式与 11 个动态构造均已检查。扫描先解码 Kotlin 字符串，再区分字符类闭合、量词、引用片段与字面字符。动态组引用常量、显式美元符或 `Regex.escape` 的结果。未发现未转义字面闭合符。11 处动态位置见附录 D |
| 颜色 | 主源码全部 33 个 `Color(0x…)` 位于设计系统色表，含 31 个原始颜色定义及两处 Material 语义配置。旧粉色在 Kotlin 中仅有反例注释和断言；测试色值另有 23 处。二维码黑白用于扫描对比。[RavenColors.kt L16](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L16)、[RavenColors.kt L146](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L146)、[RavenDesignTokensTest.kt L63](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L63)、[LanSyncScreen.kt L904](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L904) |
| 站点分派旁证 | [SiteModels.kt L31](../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt#L31) 是账户归属的集中定义；[LegacyR34vBackupAdapter.kt L543](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L543) 按媒体站点类别推断旧备份类型；[LibrarySearch.kt L151](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L151) 识别本地片库条目；[SubscriptionsViewModelTest.kt L1234](../feature/library/src/test/kotlin/com/raven/app/feature/library/SubscriptionsViewModelTest.kt#L1234) 是测试夹具。未发现生产全局可变 `SiteRegistry.current` |
| 线程和连接池 | 仅在设备测试找到两处 `Thread.sleep`。两个主源码客户端构造分别属于 Android 连接池与独立探测工具实例；测试中另有 62 处构造。查阅请求入口及 `newBuilder` 使用后未确认每次请求重新创建连接池。[BackgroundPlaybackAndroidTest.kt L83](../app/src/androidTest/kotlin/com/raven/app/BackgroundPlaybackAndroidTest.kt#L83)、[LocalTestMedia.kt L43](../app/src/androidTest/kotlin/com/raven/app/LocalTestMedia.kt#L43)、[RavenOkHttpPool.kt L39](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L39)、[CanaryHttpClient.kt L36](../tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClient.kt#L36) |
| 播放和弹层 | 在线、离线初次加载经过归一化；自动全屏请求有 `!target.autoplay` 条件，界面消费还检查前台和 PiP。已定位对应单测。弹窗入口未发现直接嵌套 `AlertDialog`；局域网同步双面板的状态竞争见 P2。[PlayerMediaLoader.kt L327](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerMediaLoader.kt#L327)、[PlayerMediaLoader.kt L387](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerMediaLoader.kt#L387)、[PlayerMediaLoader.kt L407](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerMediaLoader.kt#L407)、[VideoPlayerScreen.kt L237](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L237)、[PlayerViewModelTest.kt L844](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L844)、[RavenDialog.kt L120](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt#L120) |
| Mock 与测试地址 | 排查生产与测试源码中的 Mock、伪实现、回环和示例地址，并复核其调用位置。除诊断占位外，未确认进入正式请求路径的测试地址或固定假响应。WebDAV 示例只在输入框占位参数中出现。[BackupRestoreScreen.kt L621](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt#L621) |
| 非空断言 | 主源码密度最高的是 [BackupMerger.kt L362](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L362)、[BackupValidator.kt L115](../core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt#L115)、[LanSyncEngine.kt L754](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L754)，各 3 处；复核了模式、配对状态和非空前置条件。建议优先将跨语句条件收紧到局部值并测旧备份、断连与重试。所有断言位置见附录 D |

## P1 · 大文件、重复分派与站点共用代码

### 按模块安排拆分

| 模块 | 首批值得审阅的边界 | 验收重点 |
|---|---|---|
| `:app` | [RavenNavHost.kt L100](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L100) 的导航容器超过 700 行；四组转场在 [RavenNavHost.kt L474](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L474) 附近分别定义 | 提取导航分组、转场参数与可复用内容，保留返回方向、深链、隐私路由和减少动态效果偏好 |
| `:core:designsystem` | 将图标和色表作为声明数据单列。[RavenMorphIcons.kt L1](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenMorphIcons.kt#L1) 为图形数据，[RavenIcons.kt L1](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIcons.kt#L1) 主要是图标别名访问器。含缓存和代码的图标文件须再按职责判断 | 对照纯配置例外；字体、动效、主题和有行为的组件分别验收。依赖注入文件即便没有具名函数，也可能执行构造逻辑 |
| `:core:database`、`:core:security`、`:core:network`、`:core:media` | 按备份校验、兼容迁移、HTTP 池、后台媒体任务拆分；[BackupMerger.kt L362](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L362)、[SessionVault.kt L425](../core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt#L425)、[SiteCookieJar.kt L98](../core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt#L98)、[VideoDownloadEngine.kt L266](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt#L266) | 保留事务与合并顺序、旧记录兼容、凭据隔离和任务取消。公共提取先检查 `:core:common`、`:core:model`、`:core:site-spi` 的既有实现 |
| `:feature:browse`、`:feature:library` | [ExploreScreen.kt L177](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt#L177)、[SearchScreen.kt L177](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchScreen.kt#L177) 拆屏幕内容；收藏的列表与瀑布流在 [FavoritesScreen.kt L676](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L676)、[FavoritesScreen.kt L809](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L809) 重复绑定操作。浏览与片库的媒体分派及 feed 导航也重复 | 先固定同一链接从两个入口的目标，再提取共享参数转换；收藏选择、取消选择、长按及恢复位置保持一致 |
| `:feature:player`、`:feature:reader` | [VideoPlayerScreen.kt L113](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L113) 跨 926 行，[ReaderScreen.kt L156](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L156) 跨 828 行。阅读器在 [ReaderScreen.kt L709](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L709)、[ReaderScreen.kt L745](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L745) 重复绑定队列确认 | 分开生命周期副作用、PiP 与无状态控制区；验证横竖屏、自动播放、进度恢复、阅读器两种工具栏和队列确认 |
| `:feature:settings` | [LanSyncScreen.kt L137](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L137) 跨 902 行，[BackupRestoreScreen.kt L133](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt#L133) 跨 864 行，[SettingsScreen.kt L288](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt#L288) 跨 808 行 | 先分离设备列表、传输状态、确认面板与备份字段。保持保存状态、取消协程、焦点及无障碍行为 |
| `:sites:audio/comic/gallery/video` | 70 个主源码文件、29,013 行。见下表的请求头、分页与解析对照；先从已有工具和同模块重复入手 | 复用离线 HTML/JSON 样例，比较路由、字段、页码、游标和凭据作用域 |
| 测试与工具 | 91 个测试文件超过 250 行，最大为 [PlayerViewModelTest.kt L1](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1)（1365 行）。共享截图测试和 `:tools:site-canary` 单列统计 | 测试按行为场景整理；业务重构前保留能比较旧行为的样例。四批范围以外的工具单独排期 |

**分支判读。** [DownloadsFiltering.kt L201](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFiltering.kt#L201) 含 13 个标签映射分支；[LibrarySearch.kt L332](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L332) 和 [LibrarySearch.kt L346](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L346) 分别映射图标与标签；[SearchViewModel.kt L964](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchViewModel.kt#L964) 对多种排序构造回退列表。适合复用同一组数据或次序。[BrowseNavigator.kt L94](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseNavigator.kt#L94) 与 [LibraryNavigator.kt L136](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L136) 对同类媒体做重复分派，两个 feed 入口已出现参数漂移。[PrivateRouteVisibility.kt L8](../app/src/main/kotlin/com/raven/app/PrivateRouteVisibility.kt#L8) 是访问权限判断，[PlayerSheets.kt L128](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt#L128) 是穷尽的弹层分派，[JsExtractor.kt L81](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/JsExtractor.kt#L81) 是字符解析状态；逐项保留这些分支的行为约束。

### 站点重复对照

以下每行列出已有的复用入口和必须保留的差异。表后的六组整函数对照可用于验证去重的优先顺序。

| 对照 | 代码位置 | 修复边界 |
|---|---|---|
| 漫画页面 GET 与请求头 | [GuazimanhuaSitePlugin.kt L617](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/GuazimanhuaSitePlugin.kt#L617)、[HipmhSitePlugin.kt L616](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhSitePlugin.kt#L616)、[WnacgSitePlugin.kt L344](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L344)；已有 [BrowserHeaders.kt L153](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt#L153)、[ComicCommon.kt L275](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L275) | 复用请求构造；保留桌面 UA、繁中/简中、Accept 和缓存差异 |
| 视频 Cookie 拼装 | [VideoSiteSupport.kt L344](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L344)、[R34vSitePlugin.kt L224](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L224)、[HanimeSitePlugin.kt L293](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L293)；已有 [SiteHttp.kt L291](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttp.kt#L291)、[SiteHttp.kt L313](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttp.kt#L313) | 保留空值、缺省 Cookie 与站点会话隔离；验证旧会话和刷新后的值 |
| URL 参数与路径段 | [ComicCommon.kt L211](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L211)、[Asmr100Parsers.kt L605](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L605)、[GalleryUrlUtils.kt L110](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt#L110)、[VideoSiteSupport.kt L352](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L352)；已有 [HtmlUrlCleaner.kt L62](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/HtmlUrlCleaner.kt#L62) | 共享有序解析；调用方保留重复键取首值、末值、全部值的差异，路径段中的加号按原规则解释 |
| 漫画排行榜、推荐和搜索分页 | [CopyCatalogSource.kt L242](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L242)、[RelamanhuaSitePlugin.kt L560](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L560)；章节已有 [CopyHotChapterList.kt L11](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyHotChapterList.kt#L11) | 提取数字分页计算，保留平台、推荐参数、偏移量与显示顺序 |
| 五个图库相关作品链接 | [CosplayteleSitePlugin.kt L465](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosplayteleSitePlugin.kt#L465)、[EveriaSitePlugin.kt L170](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/EveriaSitePlugin.kt#L170)、[FourKhdSitePlugin.kt L159](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/FourKhdSitePlugin.kt#L159)、[FourKupSitePlugin.kt L179](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/FourKupSitePlugin.kt#L179)、[GalleryEpicSitePlugin.kt L353](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryEpicSitePlugin.kt#L353)；已有 [WordPressPhotoRoutes.kt L218](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt#L218)、[PhotoSiteConfig.kt L165](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/PhotoSiteConfig.kt#L165) | 复用现有路由校验；对照 HTTPS、主机、保留路径、封面缺失。已有 [GallerySitesUpgradesTest.kt L23](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesUpgradesTest.kt#L23) |
| 视频列表与下一页 | [JableSitePlugin.kt L103](../sites/video/src/main/kotlin/com/raven/app/sites/video/JableSitePlugin.kt#L103)、[MissavSitePlugin.kt L112](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L112)、[PornhubSitePlugin.kt L103](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L103)、[RouvideoSitePlugin.kt L136](../sites/video/src/main/kotlin/com/raven/app/sites/video/RouvideoSitePlugin.kt#L136) | 共享页结果包装；保留站点自身的下一页识别、本页过滤空仍可翻页、备用路径 |
| 同站缩略图 | [R34vParser.kt L36](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vParser.kt#L36)、[R34vDirectoryParser.kt L122](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vDirectoryParser.kt#L122) | 两个函数体一致，可直接选原实现共享；保持图片属性的优先级 |
| JSON 数字及空值 | [HitomiParser.kt L291](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiParser.kt#L291)、[NhentaiSitePlugin.kt L871](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L871)；另有 [ComicCommon.kt L317](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L317)、[Asmr100Parsers.kt L701](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L701)、[IwaraPayloadParser.kt L383](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraPayloadParser.kt#L383) | 先合并完全相同的读取函数；逐一核对空值、字符串、修剪空白、数值转换 |
| HTTP 拦截页识别 | [SiteHttpClient.kt L90](../core/network/src/main/kotlin/com/raven/app/core/network/SiteHttpClient.kt#L90)、[VideoSiteSupport.kt L67](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L67)、[GalleryUrlUtils.kt L316](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt#L316)、[EhSharedEngine.kt L424](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhSharedEngine.kt#L424)、[NhentaiSitePlugin.kt L526](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L526) | 共用已有标记和错误分类；保留 429、身份验证失败以及正常正文的区别 |
| 漫画账户请求头 | [CopyAppApiStrategy.kt L154](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyAppApiStrategy.kt#L154)、[RelamanhuaSitePlugin.kt L202](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L202)；对照 [Asmr100AuthProvider.kt L191](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100AuthProvider.kt#L191)、[IwaraSitePlugin.kt L142](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L142)、[BrowserHeaders.kt L201](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt#L201) | 首先比较同协议的两站，保持已校验主机、会话代际和凭据范围。不同协议各自保留鉴权语义 |

对四个站点模块中 866 个至少含 25 个词法单元的具名函数体忽略空白与注释、保留标识符和字面量后比较 SHA-256。跨文件相同的结果如下。

| 函数 | 词法单元数 | 函数体相同的位置 |
| --- | --- | --- |
| `extractThumb` | 85 | [R34vDirectoryParser.kt L122](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vDirectoryParser.kt#L122)、[R34vParser.kt L36](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vParser.kt#L36) |
| `intOrZero` | 36 | [HitomiParser.kt L291](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiParser.kt#L291)、[NhentaiSitePlugin.kt L871](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L871) |
| `paged` | 35 | [MissavSitePlugin.kt L446](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L446)、[RouvideoSitePlugin.kt L370](../sites/video/src/main/kotlin/com/raven/app/sites/video/RouvideoSitePlugin.kt#L370) |
| `supportedSearchSorts` | 32 | [CopyCatalogSource.kt L183](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L183)、[RelamanhuaSitePlugin.kt L377](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L377) |
| `pathSegments` | 31 | [GalleryUrlUtils.kt L136](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt#L136)、[VideoSiteSupport.kt L371](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L371) |
| `supportedSearchSorts` | 28 | [IwaraSitePlugin.kt L287](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L287)、[R34vSitePlugin.kt L137](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L137) |

## P2 · 可以独立验证的行为差异与小项

| 模块 | 触发条件与影响 | 拟议验证 |
|---|---|---|
| `:feature:library`、`:app` | 跨站收藏搜索首次刷新时 A 成功、B 失败，仍为整条搜索建立基线。B 恢复后，其旧条目会作为新增未读，可能触发后台通知。[SubscriptionSyncRunner.kt L465](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L465)、[SubscriptionSyncRunner.kt L494](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L494)、[SubscriptionSyncRunner.kt L507](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L507)、[RavenBackgroundMaintenanceWorker.kt L76](../app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt#L76) | 两站内容不变、连续刷新两轮；已知条目新增数应为零。验证部分成功时已有站点仍及时更新 |
| `:app`、`:core:database`、`:feature:library` | 音声历史经桌面“继续上次”或片库全文搜索进入视频播放器；视频 Activity 会停止正在播放的音声。[RavenShortcuts.kt L51](../app/src/main/kotlin/com/raven/app/RavenShortcuts.kt#L51)、[LibrarySearchIndex.kt L61](../core/database/src/main/kotlin/com/raven/app/core/database/LibrarySearchIndex.kt#L61)、[LibrarySearch.kt L381](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L381)、[PlayerActivity.kt L261](../app/src/main/kotlin/com/raven/app/PlayerActivity.kt#L261) | 同一音声记录从历史页、搜索和桌面打开，比较目标页面、轨道与续播时间 |
| `:feature:browse`、`:feature:library` | 浏览入口保留 feed 排序、页码、媒体类型和包含标签；收藏入口丢失这些参数。有站点实际会解析出非默认页码和排序。[BrowseNavigator.kt L135](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseNavigator.kt#L135)、[LibraryNavigator.kt L211](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L211)、[Asmr100Parsers.kt L531](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L531) | 两入口打开相同第 3 页、非默认排序的链接，对比首个 FeedRequest |
| `:feature:settings` | 重命名面板打开期间，异步拉取完成后，两个独立条件可同时挂载重命名和快照确认面板。该时序尚未在设备执行。[LanSyncScreen.kt L312](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L312)、[LanSyncScreen.kt L693](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L693)、[LanSyncScreen.kt L833](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L833)、[LanSyncViewModel.kt L522](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncViewModel.kt#L522) | 延迟拉取完成，打开重命名再交付结果；验证同时只有一个可交互面板，待确认快照仍可处理 |
| `:core:designsystem` | Material 的两个错误容器颜色在主题组装处直接定义。[RavenColors.kt L146](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L146)、[RavenColors.kt L147](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L147) | 给两个值定义语义 Token，并比对亮暗主题、错误提示与现有品牌配色 |

这些行为纠偏会改变用户可观察的结果。批准纯 UI 拆分或只补异常记录时，应保留现状并把对应功能修复列为待确认范围。

## 分批计划与回归入口

| 待确认批次 | 内容 | 最小验收 |
|---|---|---|
| 1 · 硬红线 | 从已核实的空 catch、两个主题颜色值入手；非空断言仅处理能证明可空或能收窄前置条件的位置。本次正则扫描没有应改的匹配式 | 每个受影响 Android 模块执行 `compileDebugKotlin`、`testDebugUnitTest`；覆盖取消传播、部分失败、旧备份、投屏断开。凭据诊断仅保留错误类别 |
| 2 · 公共基建 | 对照 `:core:site-spi`、`:core:network` 既有 URL、请求头和分页处理。优先复用已有实现；账户兼容映射、诊断无目标各自待确认 | JVM 模块用 `:core:site-spi:compileKotlin`、`:core:site-spi:test`；Android 模块如 `:core:network:compileDebugKotlin`、`:core:network:testDebugUnitTest`；对照重复参数和凭据隔离 |
| 3 · 站点插件 | 每次限 2–3 个站点模块。可先选 gallery + video 处理图库相关链接及 R34v 缩略图，再选 comic + audio 处理已有通用读取和请求代码 | 这些站点模块为 Kotlin/JVM。例：`.\gradlew.bat :sites:gallery:compileKotlin :sites:gallery:test :sites:video:compileKotlin :sites:video:test --no-daemon`。保留现有 HTML/JSON 正则及字段提取路径，逐站比较固定样例输出 |
| 4 · 分解 UI | 优先设置、播放器和阅读器，再处理浏览、片库、导航。分开无状态内容与副作用的生命周期 | 逐模块编译、单测，复核返回、焦点、滚动、PiP、自动播放、旋转、弹层和截图；设备场景需有实际执行记录 |

阶段一到此。后续按所确认的批次执行，单批验证后提交本地快照。跨批功能修复、签名与发布不在此次操作范围。

## 各模块基数

| 模块或源码目录 | .kt | 其中测试 | >250 行文件 | >80 行 Composable | 至少四分支 |
| --- | --- | --- | --- | --- | --- |
| `:app` | 50 | 22 | 13 | 6 | 22 |
| `:core:model` | 12 | 4 | 2 | 0 | 1 |
| `:core:common` | 19 | 5 | 2 | 0 | 2 |
| `:core:site-spi` | 22 | 6 | 3 | 0 | 2 |
| `:core:security` | 19 | 7 | 9 | 0 | 9 |
| `:core:network` | 26 | 8 | 8 | 0 | 8 |
| `:core:database` | 68 | 17 | 26 | 0 | 11 |
| `:core:designsystem` | 86 | 17 | 55 | 53 | 41 |
| `:core:media` | 91 | 23 | 32 | 0 | 29 |
| `:sites:video` | 21 | 6 | 16 | 0 | 44 |
| `:sites:comic` | 43 | 10 | 27 | 0 | 47 |
| `:sites:gallery` | 22 | 6 | 13 | 0 | 15 |
| `:sites:audio` | 9 | 3 | 6 | 0 | 19 |
| `:feature:browse` | 59 | 14 | 35 | 34 | 38 |
| `:feature:library` | 60 | 13 | 42 | 62 | 49 |
| `:feature:player` | 40 | 7 | 24 | 29 | 12 |
| `:feature:reader` | 64 | 14 | 26 | 22 | 27 |
| `:feature:settings` | 72 | 19 | 41 | 26 | 46 |
| `:tools:site-canary` | 5 | 2 | 0 | 0 | 1 |
| `:feature:screenshot-test` | 1 | 1 | 0 | 0 | 0 |
| `:build-logic` | 4 | 0 | 0 | 0 | 0 |
| 合计 | 793 | 204 | 380 | 232 | 423 |

`:feature:screenshot-test` 为共享测试目录，`:build-logic` 为独立构建；两者未计入 19 个普通 Gradle 项目。阈值统计使用源码目录归属。

## 附录 A · 超过 250 行的全部 Kotlin 文件

共 380 个文件。按物理行数降序，同长按路径排序；位置从文件第一行起。图标数据、别名、测试样例均保留原始计数。

| 行数 | 源码分类 | 文件 |
| --- | --- | --- |
| 1365 | 测试 | [feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1) |
| 1299 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/SubscriptionsViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/SubscriptionsViewModelTest.kt#L1) |
| 1264 | 测试 | [feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerTestFixtures.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerTestFixtures.kt#L1) |
| 1243 | 测试 | [sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt#L1) |
| 1190 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt#L1) |
| 1153 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L1) |
| 1150 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsViewModel.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsViewModel.kt#L1) |
| 1149 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryTestFixtures.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryTestFixtures.kt#L1) |
| 1144 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt#L1) |
| 1136 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L1) |
| 1124 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt#L1) |
| 1096 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt#L1) |
| 1095 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt#L1) |
| 1079 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L1) |
| 1057 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsViewModel.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsViewModel.kt#L1) |
| 1040 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreViewModel.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreViewModel.kt#L1) |
| 1031 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/HomeViewModelTest.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/HomeViewModelTest.kt#L1) |
| 1031 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewModel.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewModel.kt#L1) |
| 1026 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L1) |
| 1024 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L1) |
| 1019 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt#L1) |
| 989 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L1) |
| 988 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchViewModel.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchViewModel.kt#L1) |
| 986 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSessionController.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSessionController.kt#L1) |
| 979 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreViewModel.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreViewModel.kt#L1) |
| 975 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryScreen.kt#L1) |
| 975 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L1) |
| 972 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeViewModel.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeViewModel.kt#L1) |
| 969 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt#L1) |
| 969 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt#L1) |
| 967 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L1) |
| 965 | 测试 | [feature/reader/src/test/kotlin/com/raven/app/feature/reader/SerialChapterNavigationTest.kt](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/SerialChapterNavigationTest.kt#L1) |
| 963 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryPageRepository.kt](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryPageRepository.kt#L1) |
| 961 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L1) |
| 960 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt#L1) |
| 958 | 测试 | [sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt#L1) |
| 957 | 测试 | [feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderTestFixtures.kt](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderTestFixtures.kt#L1) |
| 950 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L1) |
| 950 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L1) |
| 948 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt#L1) |
| 947 | 测试 | [core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt](../core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt#L1) |
| 943 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L1) |
| 941 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsDataStore.kt](../core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsDataStore.kt#L1) |
| 932 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsTestFixtures.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsTestFixtures.kt#L1) |
| 928 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L1) |
| 924 | 主源码 | [app/src/main/kotlin/com/raven/app/RavenNavHost.kt](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L1) |
| 924 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L1) |
| 907 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/MorphIconEngine.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/MorphIconEngine.kt#L1) |
| 904 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L1) |
| 903 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L1) |
| 897 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt#L1) |
| 897 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiSitePlugin.kt#L1) |
| 894 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchScreen.kt#L1) |
| 893 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt#L1) |
| 886 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt#L1) |
| 884 | 主源码 | [core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L1) |
| 881 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2SitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2SitePlugin.kt#L1) |
| 877 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/RavenUpdater.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/RavenUpdater.kt#L1) |
| 875 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L1) |
| 869 | 主源码 | [sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100SitePlugin.kt](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100SitePlugin.kt#L1) |
| 853 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt#L1) |
| 852 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/SearchViewModelTest.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/SearchViewModelTest.kt#L1) |
| 851 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseTestFixtures.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseTestFixtures.kt#L1) |
| 848 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L1) |
| 847 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotionInteractions.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotionInteractions.kt#L1) |
| 839 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt#L1) |
| 835 | 测试 | [sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L1) |
| 832 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt#L1) |
| 831 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/storage/StorageRootManager.kt](../core/media/src/main/kotlin/com/raven/app/core/media/storage/StorageRootManager.kt#L1) |
| 826 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageCanvas.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageCanvas.kt#L1) |
| 820 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L1) |
| 820 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt#L1) |
| 800 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/HistoryScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/HistoryScreen.kt#L1) |
| 800 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailViewModel.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailViewModel.kt#L1) |
| 796 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalLibraryImporter.kt](../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalLibraryImporter.kt#L1) |
| 796 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/GuazimanhuaSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/GuazimanhuaSitePlugin.kt#L1) |
| 795 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkViewModel.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkViewModel.kt#L1) |
| 790 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt#L1) |
| 783 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt#L1) |
| 779 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsViewModel.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsViewModel.kt#L1) |
| 776 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt#L1) |
| 768 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt#L1) |
| 768 | 测试 | [feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L1) |
| 766 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenMorphIcons.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenMorphIcons.kt#L1) |
| 764 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L1) |
| 764 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryDownloadEngine.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryDownloadEngine.kt#L1) |
| 761 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L1) |
| 759 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt#L1) |
| 759 | 主源码 | [sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L1) |
| 751 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhSitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhSitePlugin.kt#L1) |
| 750 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt#L1) |
| 749 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedViewModel.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedViewModel.kt#L1) |
| 746 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailHero.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailHero.kt#L1) |
| 746 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/SerialComicSitesPluginTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/SerialComicSitesPluginTest.kt#L1) |
| 744 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/AudioPlaybackController.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/AudioPlaybackController.kt#L1) |
| 744 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L1) |
| 741 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt#L1) |
| 741 | 测试 | [feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt#L1) |
| 735 | 主源码 | [core/common/src/main/kotlin/com/raven/app/core/common/TagDictionary.kt](../core/common/src/main/kotlin/com/raven/app/core/common/TagDictionary.kt#L1) |
| 733 | 测试 | [feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt#L1) |
| 726 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/RepositoriesBehaviorTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/RepositoriesBehaviorTest.kt#L1) |
| 726 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt#L1) |
| 725 | 测试 | [feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L1) |
| 724 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/WebDavSyncClient.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/WebDavSyncClient.kt#L1) |
| 722 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/DownloadsViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/DownloadsViewModelTest.kt#L1) |
| 719 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt#L1) |
| 718 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseWave3FixesTest.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseWave3FixesTest.kt#L1) |
| 718 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt#L1) |
| 717 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt#L1) |
| 711 | 主源码 | [app/src/main/kotlin/com/raven/app/MainActivity.kt](../app/src/main/kotlin/com/raven/app/MainActivity.kt#L1) |
| 708 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailViewModel.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailViewModel.kt#L1) |
| 702 | 主源码 | [app/src/main/kotlin/com/raven/app/PlayerActivity.kt](../app/src/main/kotlin/com/raven/app/PlayerActivity.kt#L1) |
| 702 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerMediaLoader.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerMediaLoader.kt#L1) |
| 699 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt#L1) |
| 698 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt#L1) |
| 697 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L1) |
| 694 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/mapper/EntityMappers.kt](../core/database/src/main/kotlin/com/raven/app/core/database/mapper/EntityMappers.kt#L1) |
| 687 | 测试 | [sites/video/src/test/kotlin/com/raven/app/sites/video/JavAndStreamVideoPluginsTest.kt](../sites/video/src/test/kotlin/com/raven/app/sites/video/JavAndStreamVideoPluginsTest.kt#L1) |
| 678 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/RouvideoSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/RouvideoSitePlugin.kt#L1) |
| 676 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L1) |
| 661 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhSharedEngine.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhSharedEngine.kt#L1) |
| 655 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L1) |
| 650 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt#L1) |
| 650 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/download/CleanupAndStorageFixesTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/download/CleanupAndStorageFixesTest.kt#L1) |
| 650 | 主源码 | [core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt](../core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt#L1) |
| 649 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt#L1) |
| 642 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt#L1) |
| 640 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenFeedback.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenFeedback.kt#L1) |
| 634 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/DownloadCaches.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/DownloadCaches.kt#L1) |
| 627 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenBloubEngine.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenBloubEngine.kt#L1) |
| 623 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt#L1) |
| 623 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/StatsViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/StatsViewModelTest.kt#L1) |
| 621 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt#L1) |
| 619 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncViewModel.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncViewModel.kt#L1) |
| 618 | 测试 | [sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L1) |
| 613 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeCinema.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeCinema.kt#L1) |
| 613 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L1) |
| 612 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L1) |
| 611 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailPane.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailPane.kt#L1) |
| 608 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/CoreDataWave1FixesTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/CoreDataWave1FixesTest.kt#L1) |
| 604 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/RavenMediaBitmapLoader.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/RavenMediaBitmapLoader.kt#L1) |
| 602 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/repository/BackupDataRepository.kt](../core/database/src/main/kotlin/com/raven/app/core/database/repository/BackupDataRepository.kt#L1) |
| 600 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSlider.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSlider.kt#L1) |
| 600 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadCoordinator.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadCoordinator.kt#L1) |
| 600 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngine.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngine.kt#L1) |
| 595 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeMasonry.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeMasonry.kt#L1) |
| 594 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt#L1) |
| 594 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountScreen.kt#L1) |
| 587 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/repository/ShelfRepository.kt](../core/database/src/main/kotlin/com/raven/app/core/database/repository/ShelfRepository.kt#L1) |
| 585 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenHeroBanner.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenHeroBanner.kt#L1) |
| 582 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/repository/SubscriptionRepository.kt](../core/database/src/main/kotlin/com/raven/app/core/database/repository/SubscriptionRepository.kt#L1) |
| 582 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadNotifications.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadNotifications.kt#L1) |
| 580 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L1) |
| 580 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt#L1) |
| 573 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosplayteleSitePlugin.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosplayteleSitePlugin.kt#L1) |
| 571 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastManager.kt](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastManager.kt#L1) |
| 569 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt#L1) |
| 566 | 主源码 | [core/model/src/main/kotlin/com/raven/app/core/model/PersonalModels.kt](../core/model/src/main/kotlin/com/raven/app/core/model/PersonalModels.kt#L1) |
| 563 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/JableSitePlugin.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/JableSitePlugin.kt#L1) |
| 555 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsAction.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsAction.kt#L1) |
| 554 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt#L1) |
| 553 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsLibrary.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsLibrary.kt#L1) |
| 549 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L1) |
| 548 | 主源码 | [core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt#L1) |
| 548 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderControls.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderControls.kt#L1) |
| 548 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncDiscovery.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncDiscovery.kt#L1) |
| 548 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsViewModelTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsViewModelTest.kt#L1) |
| 547 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt#L1) |
| 545 | 主源码 | [sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L1) |
| 540 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTutorialOverlay.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTutorialOverlay.kt#L1) |
| 536 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsReader.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsReader.kt#L1) |
| 526 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerContracts.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerContracts.kt#L1) |
| 524 | 主源码 | [core/network/src/main/kotlin/com/raven/app/core/network/SiteHttpClient.kt](../core/network/src/main/kotlin/com/raven/app/core/network/SiteHttpClient.kt#L1) |
| 524 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt#L1) |
| 523 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt#L1) |
| 522 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubParser.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubParser.kt#L1) |
| 521 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/BlockedTermsScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BlockedTermsScreen.kt#L1) |
| 517 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt#L1) |
| 517 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsMedia.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsMedia.kt#L1) |
| 516 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderWave2CapabilitiesTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderWave2CapabilitiesTest.kt#L1) |
| 516 | 主源码 | [core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt](../core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt#L1) |
| 514 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationScreen.kt#L1) |
| 511 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenTypography.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenTypography.kt#L1) |
| 511 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt#L1) |
| 510 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/SearchViewModelDiscoveryTest.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/SearchViewModelDiscoveryTest.kt#L1) |
| 510 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryScreen.kt#L1) |
| 508 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L1) |
| 507 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/FakeDaos.kt](../core/database/src/test/kotlin/com/raven/app/core/database/FakeDaos.kt#L1) |
| 499 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsStorage.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsStorage.kt#L1) |
| 499 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/DuplicateScannerScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/DuplicateScannerScreen.kt#L1) |
| 498 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMotionEffects.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMotionEffects.kt#L1) |
| 495 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubViewModel.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubViewModel.kt#L1) |
| 493 | 测试 | [sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/CosersloveSitePluginTest.kt](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/CosersloveSitePluginTest.kt#L1) |
| 492 | 测试 | [core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt](../core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt#L1) |
| 482 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsNavigation.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsNavigation.kt#L1) |
| 479 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenProgressControls.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenProgressControls.kt#L1) |
| 477 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L1) |
| 476 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/BackupMergerTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/BackupMergerTest.kt#L1) |
| 474 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageHealthRepositoryTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageHealthRepositoryTest.kt#L1) |
| 468 | 测试 | [sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt#L1) |
| 466 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSegmentedTabs.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSegmentedTabs.kt#L1) |
| 466 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscovery.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscovery.kt#L1) |
| 465 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicHtmlParser.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicHtmlParser.kt#L1) |
| 463 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt#L1) |
| 463 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/ProfileViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/ProfileViewModelTest.kt#L1) |
| 462 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhHtmlParser.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhHtmlParser.kt#L1) |
| 461 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryEpicSitePlugin.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryEpicSitePlugin.kt#L1) |
| 457 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/SortAndPaginationSemanticsTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/SortAndPaginationSemanticsTest.kt#L1) |
| 457 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt#L1) |
| 454 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedScreen.kt#L1) |
| 452 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailSheets.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailSheets.kt#L1) |
| 448 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsSheets.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsSheets.kt#L1) |
| 446 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L1) |
| 443 | 主源码 | [app/src/main/kotlin/com/raven/app/WindowExperienceController.kt](../app/src/main/kotlin/com/raven/app/WindowExperienceController.kt#L1) |
| 443 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L1) |
| 440 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotion.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotion.kt#L1) |
| 440 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPreferenceController.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPreferenceController.kt#L1) |
| 438 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/ExploreViewModelTest.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/ExploreViewModelTest.kt#L1) |
| 438 | 测试 | [sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100SitePluginTest.kt](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100SitePluginTest.kt#L1) |
| 437 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt#L1) |
| 434 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/R34vParser.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vParser.kt#L1) |
| 430 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/MorphGeometry.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/MorphGeometry.kt#L1) |
| 430 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSerialChapterController.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSerialChapterController.kt#L1) |
| 426 | 测试 | [core/security/src/test/kotlin/com/raven/app/core/security/BackupValidatorTest.kt](../core/security/src/test/kotlin/com/raven/app/core/security/BackupValidatorTest.kt#L1) |
| 426 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/MangacopySitePlugin.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/MangacopySitePlugin.kt#L1) |
| 423 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/FakeMediaDaos.kt](../core/database/src/test/kotlin/com/raven/app/core/database/FakeMediaDaos.kt#L1) |
| 423 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerLibraryCoordinator.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerLibraryCoordinator.kt#L1) |
| 422 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt#L1) |
| 422 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionarySyncer.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionarySyncer.kt#L1) |
| 416 | 主源码 | [core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt](../core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt#L1) |
| 414 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncProtocol.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncProtocol.kt#L1) |
| 413 | 测试 | [feature/browse/src/test/kotlin/com/raven/app/feature/browse/SiteSubScreensViewModelTest.kt](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/SiteSubScreensViewModelTest.kt#L1) |
| 413 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/StatsViewModel.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsViewModel.kt#L1) |
| 412 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt#L1) |
| 412 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/MediaTransportDataSourceFactory.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/MediaTransportDataSourceFactory.kt#L1) |
| 408 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/domain/LikeRecommendationEngine.kt](../core/database/src/main/kotlin/com/raven/app/core/database/domain/LikeRecommendationEngine.kt#L1) |
| 407 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyHotApiSupport.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyHotApiSupport.kt#L1) |
| 405 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSearchField.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSearchField.kt#L1) |
| 404 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsPortableBackup.kt](../core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsPortableBackup.kt#L1) |
| 404 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt#L1) |
| 404 | 测试 | [sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesUpgradesTest.kt](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesUpgradesTest.kt#L1) |
| 403 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabase.kt](../core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabase.kt#L1) |
| 402 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L1) |
| 401 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SingleSiteSearchRunner.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SingleSiteSearchRunner.kt#L1) |
| 400 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L1) |
| 398 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt#L1) |
| 397 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraPayloadParser.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraPayloadParser.kt#L1) |
| 392 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendationsViewModel.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendationsViewModel.kt#L1) |
| 392 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L1) |
| 389 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderProgressStore.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderProgressStore.kt#L1) |
| 387 | 主源码 | [app/src/main/kotlin/com/raven/app/AudioMiniBar.kt](../app/src/main/kotlin/com/raven/app/AudioMiniBar.kt#L1) |
| 387 | 测试 | [core/security/src/test/kotlin/com/raven/app/core/security/BackupCodecTest.kt](../core/security/src/test/kotlin/com/raven/app/core/security/BackupCodecTest.kt#L1) |
| 386 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsSettings.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsSettings.kt#L1) |
| 385 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/BackupRestoreIntegrityTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/BackupRestoreIntegrityTest.kt#L1) |
| 385 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/ShelfDetailViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/ShelfDetailViewModelTest.kt#L1) |
| 382 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L1) |
| 381 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaCatalog.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaCatalog.kt#L1) |
| 380 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/StreamSelection.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/StreamSelection.kt#L1) |
| 380 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsControls.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsControls.kt#L1) |
| 380 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkMetadataSections.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkMetadataSections.kt#L1) |
| 377 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenAgslShaders.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenAgslShaders.kt#L1) |
| 375 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/LinkSpeedEstimator.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/LinkSpeedEstimator.kt#L1) |
| 375 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt#L1) |
| 374 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMorphIcon.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMorphIcon.kt#L1) |
| 374 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L1) |
| 371 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/LibraryFtsMigrationTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/LibraryFtsMigrationTest.kt#L1) |
| 371 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/SettingsDataStoreTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/SettingsDataStoreTest.kt#L1) |
| 371 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/LanSyncEngineTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/LanSyncEngineTest.kt#L1) |
| 371 | 测试 | [sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L1) |
| 367 | 测试 | [core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L1) |
| 366 | 主源码 | [core/network/src/main/kotlin/com/raven/app/core/network/RavenImageLoaderFactory.kt](../core/network/src/main/kotlin/com/raven/app/core/network/RavenImageLoaderFactory.kt#L1) |
| 365 | 测试 | [app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L1) |
| 365 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileViewModel.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileViewModel.kt#L1) |
| 363 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/SmartShelfFilters.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/SmartShelfFilters.kt#L1) |
| 362 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsSecurity.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsSecurity.kt#L1) |
| 362 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveAlbumParser.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveAlbumParser.kt#L1) |
| 360 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/CrossSiteSearchRunner.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/CrossSiteSearchRunner.kt#L1) |
| 357 | 主源码 | [app/src/main/kotlin/com/raven/app/RavenNavigators.kt](../app/src/main/kotlin/com/raven/app/RavenNavigators.kt#L1) |
| 357 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/EntityMappersTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/EntityMappersTest.kt#L1) |
| 355 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt#L1) |
| 355 | 测试 | [sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngineTest.kt](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngineTest.kt#L1) |
| 352 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeScreen.kt#L1) |
| 352 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderNavigator.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderNavigator.kt#L1) |
| 352 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsCommonComponents.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsCommonComponents.kt#L1) |
| 348 | 测试 | [feature/player/src/test/kotlin/com/raven/app/feature/player/AudioWorkViewModelTest.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/AudioWorkViewModelTest.kt#L1) |
| 347 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFilterChipRow.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFilterChipRow.kt#L1) |
| 344 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkSheets.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkSheets.kt#L1) |
| 343 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteQuickPrefsSheet.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteQuickPrefsSheet.kt#L1) |
| 343 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFavoritesScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFavoritesScreen.kt#L1) |
| 342 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsCinema.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIconsCinema.kt#L1) |
| 342 | 主源码 | [sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeParser.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeParser.kt#L1) |
| 340 | 测试 | [core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/MorphIconEngineTest.kt](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/MorphIconEngineTest.kt#L1) |
| 340 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceSettings.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceSettings.kt#L1) |
| 337 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L1) |
| 336 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/reader/ReaderBuffer.kt](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ReaderBuffer.kt#L1) |
| 335 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt#L1) |
| 334 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSharedHighlight.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSharedHighlight.kt#L1) |
| 333 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/dao/SystemDaos.kt](../core/database/src/main/kotlin/com/raven/app/core/database/dao/SystemDaos.kt#L1) |
| 333 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderGateways.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderGateways.kt#L1) |
| 332 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderCoreTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderCoreTest.kt#L1) |
| 331 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/domain/SmartShelfEvaluator.kt](../core/database/src/main/kotlin/com/raven/app/core/database/domain/SmartShelfEvaluator.kt#L1) |
| 331 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsFeatureModule.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsFeatureModule.kt#L1) |
| 330 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubCards.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubCards.kt#L1) |
| 330 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoDetailParser.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoDetailParser.kt#L1) |
| 329 | 主源码 | [sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt#L1) |
| 328 | 主源码 | [app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt](../app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt#L1) |
| 327 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSheets.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSheets.kt#L1) |
| 327 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L1) |
| 326 | 测试 | [core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L1) |
| 326 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerTabletopDeck.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerTabletopDeck.kt#L1) |
| 323 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenAmbientColor.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenAmbientColor.kt#L1) |
| 323 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhParser.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhParser.kt#L1) |
| 321 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/repository/PreferencesRepository.kt](../core/database/src/main/kotlin/com/raven/app/core/database/repository/PreferencesRepository.kt#L1) |
| 320 | 主源码 | [core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttp.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttp.kt#L1) |
| 320 | 主源码 | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySelectionBars.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySelectionBars.kt#L1) |
| 318 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenScrollToTopButton.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenScrollToTopButton.kt#L1) |
| 318 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIcons.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIcons.kt#L1) |
| 316 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/FakeDiscoveryDaos.kt](../core/database/src/test/kotlin/com/raven/app/core/database/FakeDiscoveryDaos.kt#L1) |
| 316 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyAppApiStrategy.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyAppApiStrategy.kt#L1) |
| 313 | 测试 | [feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailSerialResumeTest.kt](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailSerialResumeTest.kt#L1) |
| 312 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/model/DatabaseModels.kt](../core/database/src/main/kotlin/com/raven/app/core/database/model/DatabaseModels.kt#L1) |
| 310 | 测试 | [core/database/src/androidTest/kotlin/com/raven/app/core/database/RavenDatabaseMigrationTest.kt](../core/database/src/androidTest/kotlin/com/raven/app/core/database/RavenDatabaseMigrationTest.kt#L1) |
| 309 | 测试 | [core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenAgslAndBlurTest.kt](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenAgslAndBlurTest.kt#L1) |
| 309 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/CollectionViewModelsTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/CollectionViewModelsTest.kt#L1) |
| 308 | 主源码 | [core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt](../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt#L1) |
| 308 | 测试 | [feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryHubViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryHubViewModelTest.kt#L1) |
| 306 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadNotificationsStyleTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadNotificationsStyleTest.kt#L1) |
| 305 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenWindowBlur.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenWindowBlur.kt#L1) |
| 304 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderErgonomics.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderErgonomics.kt#L1) |
| 304 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderState.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderState.kt#L1) |
| 304 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/FeedbackScreen.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/FeedbackScreen.kt#L1) |
| 302 | 主源码 | [sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiParser.kt](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiParser.kt#L1) |
| 300 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/download/PlaybackQueueStore.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/PlaybackQueueStore.kt#L1) |
| 299 | 主源码 | [core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L1) |
| 299 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerUiState.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerUiState.kt#L1) |
| 297 | 主源码 | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerAbScrubber.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerAbScrubber.kt#L1) |
| 296 | 测试 | [core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenNavigationMotionTest.kt](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenNavigationMotionTest.kt#L1) |
| 296 | 主源码 | [core/security/src/main/kotlin/com/raven/app/core/security/PrivacyLockStore.kt](../core/security/src/main/kotlin/com/raven/app/core/security/PrivacyLockStore.kt#L1) |
| 296 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthRepository.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthRepository.kt#L1) |
| 295 | 主源码 | [core/security/src/main/kotlin/com/raven/app/core/security/LanSyncCrypto.kt](../core/security/src/main/kotlin/com/raven/app/core/security/LanSyncCrypto.kt#L1) |
| 294 | 测试 | [app/src/test/kotlin/com/raven/app/WindowExperienceControllerTest.kt](../app/src/test/kotlin/com/raven/app/WindowExperienceControllerTest.kt#L1) |
| 292 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/CoreMediaModule.kt](../core/media/src/main/kotlin/com/raven/app/core/media/CoreMediaModule.kt#L1) |
| 292 | 主源码 | [core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteSessionStore.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteSessionStore.kt#L1) |
| 291 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFunctionsScreen.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFunctionsScreen.kt#L1) |
| 291 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryChapterPicker.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryChapterPicker.kt#L1) |
| 291 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationViewModel.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationViewModel.kt#L1) |
| 285 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSettingsRows.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSettingsRows.kt#L1) |
| 283 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L1) |
| 282 | 测试 | [core/security/src/test/kotlin/com/raven/app/core/security/SessionVaultTest.kt](../core/security/src/test/kotlin/com/raven/app/core/security/SessionVaultTest.kt#L1) |
| 278 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchUiStateFactory.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchUiStateFactory.kt#L1) |
| 278 | 主源码 | [sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100TrackParser.kt](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100TrackParser.kt#L1) |
| 277 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTextEffects.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTextEffects.kt#L1) |
| 277 | 主源码 | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendations.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendations.kt#L1) |
| 276 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/playback/VideoCachePackager.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/VideoCachePackager.kt#L1) |
| 276 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/storage/LocalImporterAndStorageTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/storage/LocalImporterAndStorageTest.kt#L1) |
| 274 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenVisualHud.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenVisualHud.kt#L1) |
| 274 | 主源码 | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderChapterPrefetcher.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderChapterPrefetcher.kt#L1) |
| 274 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryViewModel.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryViewModel.kt#L1) |
| 273 | 主源码 | [core/database/src/main/kotlin/com/raven/app/core/database/dao/DiscoveryDaos.kt](../core/database/src/main/kotlin/com/raven/app/core/database/dao/DiscoveryDaos.kt#L1) |
| 273 | 主源码 | [core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteCapabilities.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteCapabilities.kt#L1) |
| 271 | 测试 | [core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenTypographyAndLayoutTest.kt](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenTypographyAndLayoutTest.kt#L1) |
| 271 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountViewModel.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountViewModel.kt#L1) |
| 269 | 测试 | [app/src/androidTest/kotlin/com/raven/app/VideoDownloadQueueAndroidTest.kt](../app/src/androidTest/kotlin/com/raven/app/VideoDownloadQueueAndroidTest.kt#L1) |
| 267 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/EhTagTranslationSyncerTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/EhTagTranslationSyncerTest.kt#L1) |
| 265 | 测试 | [core/common/src/test/kotlin/com/raven/app/core/common/TagDictionaryAndContentFilterTest.kt](../core/common/src/test/kotlin/com/raven/app/core/common/TagDictionaryAndContentFilterTest.kt#L1) |
| 264 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFloatingToolbar.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFloatingToolbar.kt#L1) |
| 264 | 测试 | [core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackControlsAndBoostTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackControlsAndBoostTest.kt#L1) |
| 263 | 测试 | [app/src/androidTest/kotlin/com/raven/app/RavenMotionAndroidTest.kt](../app/src/androidTest/kotlin/com/raven/app/RavenMotionAndroidTest.kt#L1) |
| 262 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthFsm.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthFsm.kt#L1) |
| 261 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryExporter.kt](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryExporter.kt#L1) |
| 261 | 主源码 | [core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryImageFetcher.kt](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryImageFetcher.kt#L1) |
| 260 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenShelfPickerSheet.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenShelfPickerSheet.kt#L1) |
| 260 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/AppLockSessionCoordinator.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/AppLockSessionCoordinator.kt#L1) |
| 260 | 测试 | [feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt#L1) |
| 258 | 主源码 | [core/security/src/main/kotlin/com/raven/app/core/security/VaultCipher.kt](../core/security/src/main/kotlin/com/raven/app/core/security/VaultCipher.kt#L1) |
| 257 | 主源码 | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenFrameRate.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenFrameRate.kt#L1) |
| 253 | 测试 | [app/src/androidTest/kotlin/com/raven/app/RavenDocumentPickerTest.kt](../app/src/androidTest/kotlin/com/raven/app/RavenDocumentPickerTest.kt#L1) |
| 252 | 测试 | [app/src/test/kotlin/com/raven/app/BiometricAndAudioIntentPolicyTest.kt](../app/src/test/kotlin/com/raven/app/BiometricAndAudioIntentPolicyTest.kt#L1) |
| 252 | 主源码 | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaTransfer.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaTransfer.kt#L1) |
| 251 | 测试 | [core/database/src/test/kotlin/com/raven/app/core/database/SmartShelfEvaluatorTest.kt](../core/database/src/test/kotlin/com/raven/app/core/database/SmartShelfEvaluatorTest.kt#L1) |

## 附录 B · 超过 80 行的全部 Composable

共 232 个声明，按跨度降序。链接落在声明起始行，最后一列给出可逐行核查的闭区间。

| 行数 | 声明 | 文件及行号 |
| --- | --- | --- |
| 926 | `VideoPlayerScreen` | [feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt L113–1038](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L113) |
| 902 | `LanSyncScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt L137–1038](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L137) |
| 864 | `BackupRestoreScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt L133–996](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt#L133) |
| 828 | `ReaderScreen` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt L156–983](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L156) |
| 808 | `SettingsScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt L288–1095](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt#L288) |
| 772 | `ExploreScreenContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt L177–948](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt#L177) |
| 736 | `RavenAppShell` | [app/src/main/kotlin/com/raven/app/RavenNavHost.kt L100–835](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L100) |
| 717 | `SearchScreenContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchScreen.kt L177–893](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchScreen.kt#L177) |
| 652 | `ReaderSettingsSheet` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt L188–839](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt#L188) |
| 530 | `CinemaVideoHome` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeCinema.kt L84–613](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeCinema.kt#L84) |
| 522 | `GalleryMasonryHome` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeMasonry.kt L74–595](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeMasonry.kt#L74) |
| 502 | `PlayerControlsOverlay` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt L86–587](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt#L86) |
| 489 | `GalleryHeroHeader` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailHero.kt L96–584](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailHero.kt#L96) |
| 477 | `DownloadsScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt L112–588](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt#L112) |
| 449 | `PlayerDetailPane` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailPane.kt L163–611](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailPane.kt#L163) |
| 434 | `ShelfDetailScreenBody` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt L129–562](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt#L129) |
| 426 | `StorageMigrationScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationScreen.kt L89–514](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationScreen.kt#L89) |
| 423 | `StripReaderViewport` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt L113–535](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt#L113) |
| 422 | `SiteAccountScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountScreen.kt L94–515](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountScreen.kt#L94) |
| 405 | `GalleryDetailScreen` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt L178–582](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt#L178) |
| 394 | `AdvancedSearchFilterSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt L72–465](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt#L72) |
| 394 | `SearchDiscoveryPanel` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscovery.kt L72–465](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscovery.kt#L72) |
| 376 | `PlayerGestureLayer` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt L257–632](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt#L257) |
| 376 | `GalleryDetailContent` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt L585–960](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt#L585) |
| 365 | `PagedReaderCanvas` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageCanvas.kt L82–446](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageCanvas.kt#L82) |
| 352 | `SiteFeedScreenContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedScreen.kt L103–454](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedScreen.kt#L103) |
| 337 | `TagDictionaryScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryScreen.kt L83–419](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryScreen.kt#L83) |
| 319 | `StatsScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt L64–382](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt#L64) |
| 315 | `BlockedTermsScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/BlockedTermsScreen.kt L108–422](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BlockedTermsScreen.kt#L108) |
| 314 | `RavenBloubPresence` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt L81–394](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt#L81) |
| 306 | `SpreadSheetCanvas` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageCanvas.kt L452–757](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageCanvas.kt#L452) |
| 300 | `CrossSiteResultsBody` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt L321–620](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt#L321) |
| 299 | `PlayerSheetHost` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt L58–356](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt#L58) |
| 285 | `SiteSwitcherDrawerContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt L200–484](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L200) |
| 284 | `PlayerSettingsSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt L359–642](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt#L359) |
| 280 | `HistoryScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/HistoryScreen.kt L456–735](../feature/library/src/main/kotlin/com/raven/app/feature/library/HistoryScreen.kt#L456) |
| 276 | `RavenHeroBanner` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenHeroBanner.kt L100–375](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenHeroBanner.kt#L100) |
| 252 | `SubscriptionEditorSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt L588–839](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt#L588) |
| 251 | `RavenAppLockOverlay` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt L164–414](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt#L164) |
| 238 | `ReaderBottomControlBar` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderControls.kt L81–318](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderControls.kt#L81) |
| 234 | `PrivacyPinSetupSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt L309–542](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L309) |
| 232 | `DuplicateScannerScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/DuplicateScannerScreen.kt L93–324](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/DuplicateScannerScreen.kt#L93) |
| 232 | `DecoyPinSetupSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt L667–898](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L667) |
| 229 | `PlayerTabletopControlDeck` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerTabletopDeck.kt L59–287](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerTabletopDeck.kt#L59) |
| 226 | `PlayerAbScrubber` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerAbScrubber.kt L69–294](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerAbScrubber.kt#L69) |
| 225 | `FeedbackScreenContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/FeedbackScreen.kt L80–304](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/FeedbackScreen.kt#L80) |
| 224 | `FavoritesScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt L328–551](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L328) |
| 219 | `ImageFavoritesScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt L373–591](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt#L373) |
| 214 | `RavenBottomSheet` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt L191–404](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt#L191) |
| 213 | `DownloadPosterCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt L76–288](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L76) |
| 208 | `AudioWorkScreen` | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt L125–332](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt#L125) |
| 199 | `SettingsStorageCacheGroup` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt L296–494](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt#L296) |
| 197 | `HomeScreenContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeScreen.kt L156–352](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeScreen.kt#L156) |
| 194 | `SiteSwitcherReorderablePinnedGrid` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt L493–686](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L493) |
| 193 | `rememberRavenLibraryNavigator` | [app/src/main/kotlin/com/raven/app/RavenNavigators.kt L165–357](../app/src/main/kotlin/com/raven/app/RavenNavigators.kt#L165) |
| 193 | `PlayerBottomBar` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt L717–909](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt#L717) |
| 190 | `DownloadItemCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt L319–508](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L319) |
| 189 | `RavenSearchField` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSearchField.kt L87–275](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSearchField.kt#L87) |
| 188 | `RavenShelfPickerSheet` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenShelfPickerSheet.kt L73–260](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenShelfPickerSheet.kt#L73) |
| 185 | `NetworkDiagnosticsSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt L66–250](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L66) |
| 182 | `SmartShelfEditorBottomSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt L273–454](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt#L273) |
| 182 | `PlayerActionStrip` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt L58–239](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt#L58) |
| 181 | `LibraryHubScreenContent` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt L141–321](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt#L141) |
| 176 | `DownloadsWaterfallContent` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt L784–959](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt#L784) |
| 174 | `DownloadItemActionSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsSheets.kt L44–217](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsSheets.kt#L44) |
| 174 | `GalleryChapterPickerSection` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryChapterPicker.kt L50–223](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryChapterPicker.kt#L50) |
| 173 | `DuplicateGroupCard` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/DuplicateScannerScreen.kt L327–499](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/DuplicateScannerScreen.kt#L327) |
| 164 | `RavenVisualHudLayout` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenVisualHud.kt L111–274](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenVisualHud.kt#L111) |
| 162 | `DownloadsListContent` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt L621–782](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsScreen.kt#L621) |
| 162 | `LocalLibraryContents` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryScreen.kt L771–932](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryScreen.kt#L771) |
| 161 | `SiteSwitcherTile` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt L807–967](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L807) |
| 159 | `LocalLibraryScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryScreen.kt L474–632](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryScreen.kt#L474) |
| 158 | `RavenTopBarContainer` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt L285–442](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L285) |
| 157 | `ShelfSummaryCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubCards.kt L49–205](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubCards.kt#L49) |
| 156 | `RavenMorphIcon` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMorphIcon.kt L109–264](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMorphIcon.kt#L109) |
| 156 | `LibraryHubLayout` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt L384–539](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt#L384) |
| 154 | `TagActionBottomSheet` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt L521–674](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt#L521) |
| 154 | `SiteAuthContent` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthContent.kt L40–193](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthContent.kt#L40) |
| 153 | `RavenDangerButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt L551–703](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L551) |
| 153 | `RavenCompactMediaRow` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt L419–571](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt#L419) |
| 152 | `rememberRavenBrowseNavigator` | [app/src/main/kotlin/com/raven/app/RavenNavigators.kt L12–163](../app/src/main/kotlin/com/raven/app/RavenNavigators.kt#L12) |
| 152 | `SiteQuickPrefsSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteQuickPrefsSheet.kt L102–253](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteQuickPrefsSheet.kt#L102) |
| 152 | `PlayerGestureHudOverlay` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt L638–789](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt#L638) |
| 151 | `GlobalInboxScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt L71–221](../feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt#L71) |
| 150 | `SubscriptionsScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt L80–229](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt#L80) |
| 149 | `FavoritesWaterfallContent` | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt L698–846](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L698) |
| 148 | `RavenGroupedRow` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt L153–300](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt#L153) |
| 148 | `RavenSlider` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSlider.kt L158–305](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSlider.kt#L158) |
| 148 | `RavenSiteSwitcherPill` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt L509–656](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L509) |
| 147 | `DownloadsFavoritesScreen` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFavoritesScreen.kt L78–224](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFavoritesScreen.kt#L78) |
| 144 | `FavoritesListContent` | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt L553–696](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L553) |
| 144 | `LibraryMorphGroupedRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt L212–355](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt#L212) |
| 142 | `ProfileScreenContent` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt L83–224](../feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt#L83) |
| 141 | `RavenAdaptiveScaffold` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt L180–320](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L180) |
| 141 | `RavenImage` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenImage.kt L80–220](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenImage.kt#L80) |
| 141 | `RavenGalleryCard` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt L273–413](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt#L273) |
| 141 | `RavenStatusPill` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt L102–242](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt#L102) |
| 140 | `RavenFeatureTutorialDialog` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTutorialOverlay.kt L137–276](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTutorialOverlay.kt#L137) |
| 140 | `PlayerQueueSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt L578–717](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt#L578) |
| 139 | `SubscriptionGroupRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt L447–585](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsScreen.kt#L447) |
| 138 | `PlayerTracksSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt L258–395](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt#L258) |
| 138 | `SettingsScreen` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt L148–285](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt#L148) |
| 137 | `StorageHealthScreen` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthScreen.kt L42–178](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthScreen.kt#L42) |
| 136 | `RavenVideoCard` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt L69–204](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMediaCard.kt#L69) |
| 135 | `MediaCardActionSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt L567–701](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L567) |
| 135 | `AudioWorkCompactBody` | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt L608–742](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt#L608) |
| 134 | `RavenExpandableSearchTopBar` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt L323–456](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt#L323) |
| 131 | `CrossSiteStatusChip` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt L175–305](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L175) |
| 131 | `SingleSiteResultsBody` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt L69–199](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt#L69) |
| 130 | `RavenSegmentedTabs` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSegmentedTabs.kt L157–286](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSegmentedTabs.kt#L157) |
| 130 | `PlayerTagActionsSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt L480–609](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt#L480) |
| 130 | `UpdateAvailableSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt L950–1079](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L950) |
| 129 | `RavenPrimaryButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt L130–258](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L130) |
| 128 | `RavenScrollToTopButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenScrollToTopButton.kt L63–190](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenScrollToTopButton.kt#L63) |
| 128 | `AudioSleepTimerSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkSheets.kt L144–271](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkSheets.kt#L144) |
| 128 | `SelectiveDownloadBottomSheet` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt L314–441](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt#L314) |
| 128 | `ReaderStatusBar` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderStatusBar.kt L51–178](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderStatusBar.kt#L51) |
| 127 | `ExploreVideoGrid` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt L49–175](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt#L49) |
| 127 | `ExploreGalleryGrid` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt L177–303](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreGrids.kt#L177) |
| 127 | `PlayerTopBar` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt L589–715](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt#L589) |
| 126 | `RavenTriStateCheckbox` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt L392–517](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L392) |
| 126 | `CombinedSmartShelfFilters` | [feature/library/src/main/kotlin/com/raven/app/feature/library/SmartShelfFilters.kt L180–305](../feature/library/src/main/kotlin/com/raven/app/feature/library/SmartShelfFilters.kt#L180) |
| 123 | `RavenFilterChipImpl` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFilterChipRow.kt L83–205](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFilterChipRow.kt#L83) |
| 123 | `SmartShelfSummaryCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubCards.kt L208–330](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubCards.kt#L208) |
| 123 | `ReaderThumbnailCell` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSheets.kt L205–327](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSheets.kt#L205) |
| 122 | `LocalBookGridCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt L161–282](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt#L161) |
| 122 | `QueueNextConfirmationCard` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderQueueSheets.kt L42–163](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderQueueSheets.kt#L42) |
| 120 | `SharedLinkConfirmationSheet` | [app/src/main/kotlin/com/raven/app/SharedLinkSheet.kt L40–159](../app/src/main/kotlin/com/raven/app/SharedLinkSheet.kt#L40) |
| 120 | `VerifyDisableAppLockSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt L545–664](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L545) |
| 119 | `DownloadsTagPanel` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt L71–189](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt#L71) |
| 118 | `RavenInputDialog` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt L347–464](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt#L347) |
| 118 | `RavenRadioButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt L644–761](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L644) |
| 118 | `ShelfHeaderActionsCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt L565–682](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt#L565) |
| 118 | `PagedHorizontalViewport` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt L537–654](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt#L537) |
| 117 | `LibraryExpandableInlineSearchRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt L373–489](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt#L373) |
| 117 | `ProfileHeroFeatureCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt L478–594](../feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt#L478) |
| 117 | `ShelfMetadataEditBottomSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailSheets.kt L276–392](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailSheets.kt#L276) |
| 117 | `ChallengeSessionSettingsRow` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/ChallengeSessionSettings.kt L48–164](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/ChallengeSessionSettings.kt#L48) |
| 116 | `CrossSitePaginationFooter` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt L49–164](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L49) |
| 116 | `SiteDirectoryStageContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt L527–642](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt#L527) |
| 116 | `WebDavConflictDiffCard` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt L999–1114](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreScreen.kt#L999) |
| 115 | `AudioMiniBarCapsule` | [app/src/main/kotlin/com/raven/app/AudioMiniBar.kt L169–283](../app/src/main/kotlin/com/raven/app/AudioMiniBar.kt#L169) |
| 115 | `ShelfOfflinePreparationSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailSheets.kt L93–207](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailSheets.kt#L93) |
| 115 | `PlayerSkipRuleSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt L612–726](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt#L612) |
| 114 | `LibraryMorphPinSwitchRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt L93–206](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt#L93) |
| 114 | `SpreadReaderViewport` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt L656–769](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt#L656) |
| 113 | `RavenDialog` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt L73–185](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt#L73) |
| 113 | `DownloadsExtraFiltersPanel` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsControls.kt L242–354](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsControls.kt#L242) |
| 113 | `ImageFavoritesGrid` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt L593–705](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt#L593) |
| 112 | `TagChipsEditorBlock` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt L468–579](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt#L468) |
| 112 | `PlayerAbLoopSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt L200–311](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt#L200) |
| 111 | `RavenBloubLoadingIndicator` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt L400–510](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt#L400) |
| 111 | `RavenAlertDialog` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt L191–301](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenDialog.kt#L191) |
| 110 | `RavenSecondaryButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt L263–372](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L263) |
| 109 | `ExpandableSearchActiveRow` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt L590–698](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt#L590) |
| 109 | `CrossSiteSourceSelectorBar` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt L246–354](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt#L246) |
| 108 | `RavenFloatingToolbar` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFloatingToolbar.kt L77–184](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFloatingToolbar.kt#L77) |
| 108 | `RavenGroupedSliderRow` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt L416–523](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt#L416) |
| 107 | `HeroActionRow` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenHeroBanner.kt L378–484](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenHeroBanner.kt#L378) |
| 107 | `SiteDirectoryScreenContent` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt L419–525](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt#L419) |
| 107 | `ShelfEditorBottomSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt L159–265](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt#L159) |
| 107 | `PreviewPageTile` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt L136–242](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailSheets.kt#L136) |
| 106 | `SequentialQueueNextCard` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailSections.kt L49–154](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailSections.kt#L49) |
| 105 | `RavenExpandableSection` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenExpandableSection.kt L46–150](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenExpandableSection.kt#L46) |
| 105 | `PlayerSubtitleSurface` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSubtitleSurface.kt L37–141](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSubtitleSurface.kt#L37) |
| 104 | `LibrarySearchSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt L227–330](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L227) |
| 103 | `RavenTextButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt L443–545](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L443) |
| 102 | `RavenIncognitoStrip` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt L322–423](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L322) |
| 102 | `PinPadButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt L468–569](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt#L468) |
| 102 | `InlineSearchExpandedRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt L548–649](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt#L548) |
| 100 | `CrossSiteSourceSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt L361–460](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt#L361) |
| 99 | `RavenLanguageBar` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenLanguageBar.kt L48–146](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenLanguageBar.kt#L48) |
| 99 | `DownloadsSearchAndPresentationRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsControls.kt L55–153](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsControls.kt#L55) |
| 99 | `LibraryShelfList` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt L541–639](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt#L541) |
| 99 | `ProfileAccountSyncOverviewCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt L253–351](../feature/library/src/main/kotlin/com/raven/app/feature/library/ProfileScreen.kt#L253) |
| 99 | `AudioTrackRowItem` | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt L163–261](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt#L163) |
| 98 | `SubscriptionUpdatesHeader` | [feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt L374–471](../feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt#L374) |
| 96 | `RavenTopBar` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt L178–273](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L178) |
| 96 | `CompactResumeReadingCard` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt L283–378](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L283) |
| 96 | `ExploreRecommendationSection` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendations.kt L56–151](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendations.kt#L56) |
| 96 | `ShelfPickerBottomSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt L58–153](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySheets.kt#L58) |
| 96 | `ReaderQuickBrightnessAutoPagePanel` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt L1029–1124](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt#L1029) |
| 93 | `RavenPullToRefreshBox` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt L198–290](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt#L198) |
| 93 | `SiteSwitchTutorialCard` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt L186–278](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L186) |
| 93 | `AudioWorkWideBody` | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt L514–606](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt#L514) |
| 92 | `DownloadGroupCreateSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt L463–554](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt#L463) |
| 92 | `PlayerSubtitleAppearanceControls` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt L397–488](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt#L397) |
| 92 | `SettingsReadingGroup` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt L202–293](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt#L202) |
| 91 | `RavenEmptyState` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt L248–338](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt#L248) |
| 91 | `PrivateSpaceSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceSettings.kt L94–184](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceSettings.kt#L94) |
| 90 | `RavenCircularProgress` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenProgressControls.kt L129–218](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenProgressControls.kt#L129) |
| 90 | `LibraryTextInputField` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt L192–281](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt#L192) |
| 90 | `LibraryDownloadsFavoritesCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt L372–461](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt#L372) |
| 90 | `StatsMediaKindDistributionCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt L434–523](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt#L434) |
| 89 | `RavenSectionHeader` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSectionHeader.kt L52–140](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSectionHeader.kt#L52) |
| 89 | `BrowseMorphGroupedRow` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt L703–791](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L703) |
| 89 | `StartupDefaultSiteActionBar` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSettingsRows.kt L125–213](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSettingsRows.kt#L125) |
| 89 | `LocalImportPanel` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt L70–158](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt#L70) |
| 89 | `AudioTransportRow` | [feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt L494–582](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt#L494) |
| 89 | `ReaderMorphGroupedRow` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt L841–929](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt#L841) |
| 89 | `ReaderQuickModePanel` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt L935–1023](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt#L935) |
| 89 | `SettingsVideoPlaybackGroup` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt L111–199](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt#L111) |
| 89 | `CustomTagTranslationEditorSheet` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryScreen.kt L422–510](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryScreen.kt#L422) |
| 88 | `OpenFromLinkBottomSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/OpenFromLinkSheet.kt L63–150](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/OpenFromLinkSheet.kt#L63) |
| 88 | `GalleryIntegrityAuditSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsSheets.kt L278–365](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsSheets.kt#L278) |
| 88 | `StatsDailyActivityCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt L525–612](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt#L525) |
| 87 | `SearchSortPickerSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt L71–157](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchChrome.kt#L71) |
| 87 | `PlayerSleepTimerSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt L314–400](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerPlaybackSheets.kt#L314) |
| 86 | `DownloadGroupManagerSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt L326–411](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsOrganizationUi.kt#L326) |
| 85 | `RavenNavDestinationIcon` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt L528–612](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L528) |
| 85 | `RavenIconButton` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt L709–793](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L709) |
| 85 | `RavenSwitch` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt L118–202](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L118) |
| 85 | `SiteSwitcherSheet` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt L98–182](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L98) |
| 85 | `ImageFavoritesSlideshow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt L935–1019](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt#L935) |
| 85 | `PlayerCastSheet` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt L491–575](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDeviceSheets.kt#L491) |
| 84 | `FavoriteShortWaterfallCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt L943–1026](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L943) |
| 84 | `ShelfEntryRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt L684–767](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailScreen.kt#L684) |
| 83 | `RavenLinearProgress` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenProgressControls.kt L314–396](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenProgressControls.kt#L314) |
| 83 | `RavenTextField` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt L76–158](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt#L76) |
| 83 | `FavoriteTagRow` | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesListRows.kt L73–155](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesListRows.kt#L73) |
| 83 | `SubscriptionUpdateCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt L560–642](../feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt#L560) |
| 83 | `OpenFromLinkBottomSheet` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt L288–370](../feature/library/src/main/kotlin/com/raven/app/feature/library/LocalLibraryPanels.kt#L288) |
| 83 | `ReaderBookmarksSheet` | [feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt L100–182](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderSettingsSheets.kt#L100) |
| 83 | `DiscoveredPeerRow` | [feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt L1066–1148](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L1066) |
| 82 | `ExpandableSearchRestingRow` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt L459–540](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenCollapsingTopBar.kt#L459) |
| 82 | `BrowseAuthGateCard` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt L100–181](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L100) |
| 82 | `LibraryMetricTile` | [feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySelectionBars.kt L54–135](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySelectionBars.kt#L54) |
| 81 | `AudioMiniBarContentRow` | [app/src/main/kotlin/com/raven/app/AudioMiniBar.kt L285–365](../app/src/main/kotlin/com/raven/app/AudioMiniBar.kt#L285) |
| 81 | `RavenSheetSurface` | [core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt L103–183](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt#L103) |
| 81 | `DateRangeFilterEditorBlock` | [feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt L737–817](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt#L737) |
| 81 | `FavoriteMediaWaterfallCard` | [feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt L861–941](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L861) |
| 81 | `PlayerTagChip` | [feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt L342–422](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt#L342) |

## 附录 C · 全部四分支及以上的表达式

共 423 处。直接分支含 `else`；同一 `when` 条件内多个枚举值算一个分支，整条 `else if` 链算一处。表中“简单映射”表示结果均为字符串、常量、引用或成员；“重复调用”表示至少两个直接分支调用同名函数。标签只提供复核入口，涉及权限、状态机、解析器和测试夹具的分派需结合上下文判断。

<details>
<summary>:app · 22 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [VideoDownloadQueueAndroidTest.kt L158–163](../app/src/androidTest/kotlin/com/raven/app/VideoDownloadQueueAndroidTest.kt#L158) | `movingAndPromotingWaitingVideosChangesWhichDownloadActuallyStarts` | when | 4 | 简单映射 |
| [AudioMiniBar.kt L323–328](../app/src/main/kotlin/com/raven/app/AudioMiniBar.kt#L323) | `AudioMiniBarContentRow` | when | 4 | 简单映射 |
| [BiometricAuthPolicy.kt L61–82](../app/src/main/kotlin/com/raven/app/BiometricAuthPolicy.kt#L61) | `resolvePromptPolicy` | when | 4 | 重复调用 `BiometricPromptPolicy` |
| [DisplayRefreshRateController.kt L69–74](../app/src/main/kotlin/com/raven/app/DisplayRefreshRateController.kt#L69) | `resolveStrategy` | when | 4 | 简单映射 |
| [MainActivity.kt L351–363](../app/src/main/kotlin/com/raven/app/MainActivity.kt#L351) | `canOfferBiometricUnlock` | when | 4 | 按语义复核 |
| [MainActivity.kt L621–664](../app/src/main/kotlin/com/raven/app/MainActivity.kt#L621) | `openLauncherShortcut` | when | 4 | 按语义复核 |
| [PrivateRouteVisibility.kt L8–25](../app/src/main/kotlin/com/raven/app/PrivateRouteVisibility.kt#L8) | `allows` | when | 16 | 重复调用 `allowsRouteMedia`, `allowsRouteSite` |
| [PrivateRouteVisibility.kt L27–34](../app/src/main/kotlin/com/raven/app/PrivateRouteVisibility.kt#L27) | `allows` | when | 6 | 重复调用 `allowsMedia`, `allowsSite` |
| [RavenDiagnostics.kt L171–177](../app/src/main/kotlin/com/raven/app/RavenDiagnostics.kt#L171) | `write` | when | 5 | 简单映射 |
| [RavenNavHost.kt L474–484](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L474) | `RavenAppShell` | when | 6 | 重复调用 `ravenTabEnterTransition` |
| [RavenNavHost.kt L489–499](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L489) | `RavenAppShell` | when | 6 | 重复调用 `ravenTabExitTransition`, `ravenModalParentExitTransition` |
| [RavenNavHost.kt L504–513](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L504) | `RavenAppShell` | when | 5 | 重复调用 `ravenModalParentEnterTransition` |
| [RavenNavHost.kt L518–528](../app/src/main/kotlin/com/raven/app/RavenNavHost.kt#L518) | `RavenAppShell` | when | 6 | 按语义复核 |
| [RavenNavTransitions.kt L56–63](../app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt#L56) | `resolveTopLevelDestination` | when | 6 | 按语义复核 |
| [RavenNavTransitions.kt L65–72](../app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt#L65) | `topLevelTabIndexForRoute` | when | 6 | 简单映射 |
| [RavenNavTransitions.kt L74–87](../app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt#L74) | `resolveTopLevelDestination` | when | 6 | 按语义复核 |
| [RavenNavTransitions.kt L89–96](../app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt#L89) | `topLevelTabIndex` | when | 6 | 简单映射 |
| [RavenNavTransitions.kt L100–107](../app/src/main/kotlin/com/raven/app/RavenNavTransitions.kt#L100) | `topLevelTabIndex` | when | 6 | 简单映射 |
| [SharedLinkNavigation.kt L24–69](../app/src/main/kotlin/com/raven/app/SharedLinkNavigation.kt#L24) | `SharedLinkNavigation` | when | 5 | 重复调用 `navigate` |
| [SharedLinkSheet.kt L50–57](../app/src/main/kotlin/com/raven/app/SharedLinkSheet.kt#L50) | `SharedLinkConfirmationSheet` | when | 6 | 按语义复核 |
| [SharedLinkSheet.kt L58–65](../app/src/main/kotlin/com/raven/app/SharedLinkSheet.kt#L58) | `SharedLinkConfirmationSheet` | when | 6 | 简单映射 |
| [SharedLinkSheet.kt L66–73](../app/src/main/kotlin/com/raven/app/SharedLinkSheet.kt#L66) | `SharedLinkConfirmationSheet` | when | 6 | 简单映射 |

</details>

<details>
<summary>:core:common · 2 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [MediaDateParser.kt L135–142](../core/common/src/main/kotlin/com/raven/app/core/common/MediaDateParser.kt#L135) | `parseMediaDateLabelToEpochDay` | when | 6 | 按语义复核 |
| [TagDictionary.kt L407–412](../core/common/src/main/kotlin/com/raven/app/core/common/TagDictionary.kt#L407) | `consider` | when | 4 | 重复调用 `add` |

</details>

<details>
<summary>:core:database · 11 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [BackupMerger.kt L353–394](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L353) | `mergeShelvesAndItems` | when | 4 | 重复调用 `let` |
| [BackupMerger.kt L462–468](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L462) | `mergeCollidingShelfItem` | when | 5 | 按语义复核 |
| [BackupMerger.kt L512–517](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L512) | `accept` | when | 4 | 简单映射 |
| [BackupMerger.kt L569–574](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L569) | `accept` | when | 4 | 简单映射 |
| [BackupMerger.kt L623–628](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L623) | `accept` | when | 4 | 简单映射 |
| [BackupMerger.kt L773–778](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L773) | `accept` | when | 4 | 简单映射 |
| [BackupMerger.kt L937–942](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L937) | `minPositive` | when | 4 | 按语义复核 |
| [LikeRecommendationEngine.kt L243–248](../core/database/src/main/kotlin/com/raven/app/core/database/domain/LikeRecommendationEngine.kt#L243) | `rankSimilarWorks` | when | 4 | 简单映射 |
| [LikeRecommendationEngine.kt L357–362](../core/database/src/main/kotlin/com/raven/app/core/database/domain/LikeRecommendationEngine.kt#L357) | `tagSignalMultiplier` | when | 4 | 简单映射 |
| [SmartShelfEvaluator.kt L318–324](../core/database/src/main/kotlin/com/raven/app/core/database/domain/SmartShelfEvaluator.kt#L318) | `toMediaKindOrNull` | when | 5 | 简单映射 |
| [BackupDataRepository.kt L138–153](../core/database/src/main/kotlin/com/raven/app/core/database/repository/BackupDataRepository.kt#L138) | `redactForLockedPrivateSpace` | when | 4 | 按语义复核 |

</details>

<details>
<summary>:core:designsystem · 41 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [RavenAdaptiveScaffold.kt L125–131](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L125) | `matchesRoute` | when | 5 | 按语义复核 |
| [RavenAdaptiveScaffold.kt L150–155](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L150) | `resolveRavenNavigationSuiteType` | when | 4 | 简单映射 |
| [RavenAdaptiveScaffold.kt L547–553](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAdaptiveScaffold.kt#L547) | `RavenNavDestinationIcon` | when | 5 | 按语义复核 |
| [RavenAppLockOverlay.kt L481–487](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt#L481) | `PinPadButton` | when | 5 | 重复调用 `copy` |
| [RavenAppLockOverlay.kt L501–507](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenAppLockOverlay.kt#L501) | `PinPadButton` | when | 5 | 重复调用 `copy` |
| [RavenBloubPresence.kt L211–216](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt#L211) | `RavenBloubPresence` | when | 4 | 简单映射 |
| [RavenBloubPresence.kt L689–694](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt#L689) | `drawBeanEyes` | when | 4 | 按语义复核 |
| [RavenBloubPresence.kt L707–712](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBloubPresence.kt#L707) | `drawBeanEyes` | when | 4 | 按语义复核 |
| [RavenBottomSheet.kt L252–265](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenBottomSheet.kt#L252) | `RavenBottomSheet` | when | 4 | 重复调用 `heightIn` |
| [RavenButton.kt L188–201](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L188) | `RavenPrimaryButton` | when | 4 | 重复调用 `BorderStroke` |
| [RavenButton.kt L303–308](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L303) | `RavenSecondaryButton` | when | 4 | 按语义复核 |
| [RavenButton.kt L385–421](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L385) | `resolveSecondaryButtonPalette` | when | 5 | 重复调用 `SecondaryButtonPalette` |
| [RavenButton.kt L471–477](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L471) | `RavenTextButton` | when | 5 | 简单映射 |
| [RavenButton.kt L601–606](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L601) | `RavenDangerButton` | when | 4 | 重复调用 `copy` |
| [RavenButton.kt L665–673](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L665) | `RavenDangerButton` | when | 4 | 重复调用 `BorderStroke` |
| [RavenButton.kt L838–899](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L838) | `RavenButtonRow` | when | 4 | 按语义复核 |
| [RavenButton.kt L932–937](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L932) | `RavenButtonContent` | when | 4 | 简单映射 |
| [RavenButton.kt L954–971](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenButton.kt#L954) | `RavenButtonContent` | when | 4 | 重复调用 `RavenMorphIcon` |
| [RavenFilterChipRow.kt L212–218](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenFilterChipRow.kt#L212) | `resolveFilterChipContainerColor` | when | 5 | 重复调用 `copy` |
| [RavenGroupedList.kt L179–184](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenGroupedList.kt#L179) | `RavenGroupedRow` | when | 4 | 重复调用 `copy` |
| [RavenLanguageBar.kt L37–42](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenLanguageBar.kt#L37) | `displayLabel` | when | 4 | 简单映射 |
| [RavenMorphIcon.kt L235–240](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenMorphIcon.kt#L235) | `RavenMorphIcon` | when | 4 | 按语义复核 |
| [RavenSelectionControls.kt L430–435](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L430) | `RavenTriStateCheckbox` | when | 4 | 按语义复核 |
| [RavenSelectionControls.kt L440–445](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L440) | `RavenTriStateCheckbox` | when | 4 | 按语义复核 |
| [RavenSelectionControls.kt L665–671](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSelectionControls.kt#L665) | `RavenRadioButton` | when | 5 | 重复调用 `copy` |
| [RavenStates.kt L114–120](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenStates.kt#L114) | `RavenStatusPill` | when | 5 | 简单映射 |
| [RavenSurfaceControls.kt L358–363](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenSurfaceControls.kt#L358) | `RavenDropdownMenuItem` | when | 4 | 简单映射 |
| [RavenTopChrome.kt L522–527](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L522) | `RavenSiteSwitcherPill` | when | 4 | 简单映射 |
| [RavenTopChrome.kt L529–534](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L529) | `RavenSiteSwitcherPill` | when | 4 | 简单映射 |
| [RavenTopChrome.kt L545–551](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component/RavenTopChrome.kt#L545) | `RavenSiteSwitcherPill` | when | 5 | 简单映射 |
| [MorphIconEngine.kt L491–561](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/MorphIconEngine.kt#L491) | `flattenPieces` | when | 4 | 按语义复核 |
| [RavenBloubEngine.kt L107–114](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenBloubEngine.kt#L107) | `forMood` | when | 6 | 简单映射 |
| [RavenAmbientColor.kt L309–316](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenAmbientColor.kt#L309) | `hslToColor` | when | 6 | 重复调用 `Triple` |
| [RavenFeedback.kt L171–229](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenFeedback.kt#L171) | `specFor` | when | 7 | 重复调用 `RavenHapticCompositionSpec` |
| [RavenLayout.kt L84–89](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenLayout.kt#L84) | `windowClassForWidth` | when | 4 | 简单映射 |
| [RavenLayout.kt L106–139](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenLayout.kt#L106) | `gridSpecForWidth` | when | 4 | 重复调用 `RavenGridSpec` |
| [RavenMotion.kt L103–139](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotion.kt#L103) | `materialSpec` | when | 5 | 重复调用 `RavenMaterialSpec` |
| [RavenMotionInteractions.kt L345–375](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotionInteractions.kt#L345) | `startCollecting` | when | 7 | 按语义复核 |
| [RavenMotionInteractions.kt L383–388](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenMotionInteractions.kt#L383) | `animateIntensity` | when | 4 | 简单映射 |
| [RavenTypography.kt L283–289](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenTypography.kt#L283) | `lerpVariableFontSpec` | when | 4 | 按语义复核 |
| [RavenIconsTest.kt L201–219](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/icon/RavenIconsTest.kt#L201) | `assertPathNodeFiniteAndBounded` | when | 8 | 重复调用 `check` |

</details>

<details>
<summary>:core:media · 29 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [LanCastHlsPlaylist.kt L19–44](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHlsPlaylist.kt#L19) | `rewrite` | when | 5 | 按语义复核 |
| [LanCastHlsPlaylist.kt L67–77](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHlsPlaylist.kt#L67) | `mimeTypeFor` | when | 9 | 简单映射 |
| [LanCastManager.kt L451–456](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastManager.kt#L451) | `isRfc1918Ipv4` | when | 4 | 简单映射 |
| [LanCastMediaOpener.kt L110–115](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastMediaOpener.kt#L110) | `prepare` | when | 4 | 按语义复核 |
| [DownloadErrorClassifier.kt L97–164](../core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadErrorClassifier.kt#L97) | `classifySiteException` | when | 9 | 重复调用 `ClassifiedDownloadFailure` |
| [DownloadNotifications.kt L214–219](../core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadNotifications.kt#L214) | `formatEventNotificationContent` | when | 4 | 简单映射 |
| [DownloadNotifications.kt L232–237](../core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadNotifications.kt#L232) | `formatBytes` | when | 4 | 重复调用 `format` |
| [DownloadNotifications.kt L276–285](../core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadNotifications.kt#L276) | `formatVideoProgressText` | when | 4 | 简单映射 |
| [VideoDownloadEngine.kt L250–321](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt#L250) | `onDownloadChanged` | if | 4 | 按语义复核 |
| [VideoDownloadEngine.kt L874–884](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt#L874) | `mapMedia3State` | when | 7 | 按语义复核 |
| [PlayerEngineListener.kt L122–128](../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerEngineListener.kt#L122) | `formatPlaybackHttpStatusMessage` | when | 5 | 简单映射 |
| [PlayerEngineListener.kt L137–153](../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerEngineListener.kt#L137) | `formatPlaybackErrorMessage` | when | 6 | 按语义复核 |
| [PlayerSubtitleDocuments.kt L113–123](../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSubtitleDocuments.kt#L113) | `read` | when | 4 | 按语义复核 |
| [PlayerSubtitleDocuments.kt L117–122](../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSubtitleDocuments.kt#L117) | `read` | when | 4 | 按语义复核 |
| [RavenMediaBitmapLoader.kt L424–430](../core/media/src/main/kotlin/com/raven/app/core/media/playback/RavenMediaBitmapLoader.kt#L424) | `resolveSeekButtonIcon` | when | 5 | 简单映射 |
| [RavenMediaBitmapLoader.kt L432–438](../core/media/src/main/kotlin/com/raven/app/core/media/playback/RavenMediaBitmapLoader.kt#L432) | `resolveSeekButtonIcon` | when | 5 | 简单映射 |
| [StreamSelection.kt L290–295](../core/media/src/main/kotlin/com/raven/app/core/media/playback/StreamSelection.kt#L290) | `evaluateReason` | when | 4 | 简单映射 |
| [GalleryImageFetcher.kt L201–235](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryImageFetcher.kt#L201) | `fetchImageBytes` | when | 7 | 按语义复核 |
| [ImageStructureValidator.kt L67–74](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt#L67) | `detectContainerMime` | when | 6 | 按语义复核 |
| [ImageStructureValidator.kt L82–91](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt#L82) | `extensionForMime` | when | 8 | 按语义复核 |
| [ImageStructureValidator.kt L233–238](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt#L233) | `heifMime` | when | 4 | 简单映射 |
| [ImageStructureValidator.kt L241–250](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt#L241) | `isComplete` | when | 8 | 按语义复核 |
| [ImageStructureValidator.kt L313–331](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ImageStructureValidator.kt#L313) | `isCompleteGif` | when | 4 | 按语义复核 |
| [ReaderBuffer.kt L286–291](../core/media/src/main/kotlin/com/raven/app/core/media/reader/ReaderBuffer.kt#L286) | `recommendedOffscreenBudgetBytes` | when | 4 | 简单映射 |
| [LocalMetadataReader.kt L56–64](../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalMetadataReader.kt#L56) | `decodeText` | when | 4 | 重复调用 `String`, `decodeToString` |
| [StorageRootManager.kt L216–228](../core/media/src/main/kotlin/com/raven/app/core/media/storage/StorageRootManager.kt#L216) | `isSharedPermissionGranted` | when | 6 | 按语义复核 |
| [StorageRootManager.kt L350–357](../core/media/src/main/kotlin/com/raven/app/core/media/storage/StorageRootManager.kt#L350) | `status` | when | 6 | 按语义复核 |
| [PlaybackControlsAndBoostTest.kt L34–67](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackControlsAndBoostTest.kt#L34) | `asPlayer` | when | 11 | 按语义复核 |
| [PlaybackControlsAndBoostTest.kt L60–66](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackControlsAndBoostTest.kt#L60) | `asPlayer` | when | 5 | 简单映射 |

</details>

<details>
<summary>:core:model · 1 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [SiteException.kt L76–87](../core/model/src/main/kotlin/com/raven/app/core/model/SiteException.kt#L76) | `toDownloadErrorCategory` | when | 10 | 按语义复核 |

</details>

<details>
<summary>:core:network · 8 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [BrowserHeaders.kt L134–159](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt#L134) | `applyBrowserShape` | when | 4 | 按语义复核 |
| [RavenOkHttpPool.kt L247–277](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L247) | `clientFor` | when | 5 | 按语义复核 |
| [RavenOkHttpPool.kt L249–254](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L249) | `clientFor` | when | 4 | 简单映射 |
| [RavenOkHttpPool.kt L255–260](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L255) | `clientFor` | when | 4 | 简单映射 |
| [RavenOkHttpPool.kt L261–268](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L261) | `clientFor` | when | 6 | 简单映射 |
| [RavenOkHttpPool.kt L269–276](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L269) | `clientFor` | when | 6 | 简单映射 |
| [SiteErrorReporter.kt L31–42](../core/network/src/main/kotlin/com/raven/app/core/network/SiteErrorReporter.kt#L31) | `recordSiteFailure` | when | 10 | 按语义复核 |
| [SiteHttpClient.kt L119–163](../core/network/src/main/kotlin/com/raven/app/core/network/SiteHttpClient.kt#L119) | `fromResponse` | when | 7 | 按语义复核 |

</details>

<details>
<summary>:core:security · 9 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [LegacyR34vBackupAdapter.kt L290–295](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L290) | `decodeToRavenPayload` | when | 4 | 按语义复核 |
| [LegacyR34vBackupAdapter.kt L543–548](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L543) | `inferMediaKind` | when | 4 | 简单映射 |
| [LegacyR34vBackupAdapter.kt L551–561](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L551) | `mapFavoriteKind` | when | 6 | 按语义复核 |
| [LegacyR34vBackupAdapter.kt L563–569](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L563) | `mapComicLanguage` | when | 5 | 简单映射 |
| [LegacyR34vBackupAdapter.kt L571–577](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L571) | `mapCategoryOrNull` | when | 5 | 按语义复核 |
| [LegacyR34vBackupAdapter.kt L579–584](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L579) | `mapLegacyScope` | when | 4 | 简单映射 |
| [LegacyR34vBackupAdapter.kt L604–610](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L604) | `mapReaderMode` | when | 5 | 按语义复核 |
| [LegacyR34vBackupAdapter.kt L612–617](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L612) | `mapReaderFit` | when | 4 | 按语义复核 |
| [LegacyR34vBackupAdapter.kt L619–624](../core/security/src/main/kotlin/com/raven/app/core/security/LegacyR34vBackupAdapter.kt#L619) | `mapReaderStart` | when | 4 | 按语义复核 |

</details>

<details>
<summary>:core:site-spi · 2 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [DualLanguageMerger.kt L133–142](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/DualLanguageMerger.kt#L133) | `merge` | when | 4 | 按语义复核 |
| [JsExtractor.kt L81–119](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/JsExtractor.kt#L81) | `unescapeJsString` | when | 12 | 按语义复核 |

</details>

<details>
<summary>:feature:browse · 38 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [AdvancedSearchFilterSheet.kt L804–810](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/AdvancedSearchFilterSheet.kt#L804) | `DateRangeFilterEditorBlock` | when | 4 | 简单映射 |
| [BrowseCommonComponents.kt L558–563](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseCommonComponents.kt#L558) | `subtitleFor` | when | 4 | 简单映射 |
| [BrowseFormatters.kt L21–33](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L21) | `displayLabel` | when | 11 | 按语义复核 |
| [BrowseFormatters.kt L35–40](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L35) | `displayLabel` | when | 4 | 简单映射 |
| [BrowseFormatters.kt L42–48](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L42) | `displayLabel` | when | 5 | 简单映射 |
| [BrowseFormatters.kt L50–55](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L50) | `displayLabel` | when | 4 | 简单映射 |
| [BrowseFormatters.kt L71–99](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L71) | `toBrowseErrorMessage` | when | 11 | 重复调用 `sanitizeBrowseMessage` |
| [BrowseFormatters.kt L171–177](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L171) | `computeGalleryGridColumns` | when | 5 | 简单映射 |
| [BrowseFormatters.kt L182–187](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L182) | `computeVideoGridColumns` | when | 4 | 简单映射 |
| [BrowseFormatters.kt L310–381](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseFormatters.kt#L310) | `sortMediaItemsClientSide` | when | 8 | 重复调用 `map` |
| [BrowseMediaActions.kt L31–36](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseMediaActions.kt#L31) | `favoriteKindFor` | when | 4 | 简单映射 |
| [BrowseNavigator.kt L94–125](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseNavigator.kt#L94) | `openMedia` | if | 4 | 按语义复核 |
| [BrowseNavigator.kt L155–190](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/BrowseNavigator.kt#L155) | `openResolvedLink` | when | 5 | 按语义复核 |
| [ExploreRecommendations.kt L94–149](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreRecommendations.kt#L94) | `ExploreRecommendationSection` | when | 4 | 重复调用 `item` |
| [ExploreScreen.kt L249–257](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt#L249) | `ExploreScreenContent` | when | 7 | 简单映射 |
| [ExploreScreen.kt L382–506](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt#L382) | `ExploreScreenContent` | when | 7 | 重复调用 `Box` |
| [ExploreScreen.kt L864–929](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreScreen.kt#L864) | `ExploreScreenContent` | when | 7 | 按语义复核 |
| [ExploreViewModel.kt L118–123](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/ExploreViewModel.kt#L118) | 声明或初始化 | when | 4 | 简单映射 |
| [HomeCinema.kt L211–217](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeCinema.kt#L211) | `CinemaVideoHome` | when | 5 | 简单映射 |
| [HomeCinema.kt L223–535](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeCinema.kt#L223) | `CinemaVideoHome` | when | 5 | 重复调用 `Column` |
| [HomeMasonry.kt L195–201](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeMasonry.kt#L195) | `GalleryMasonryHome` | when | 5 | 简单映射 |
| [HomeMasonry.kt L222–501](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/HomeMasonry.kt#L222) | `GalleryMasonryHome` | when | 5 | 重复调用 `Box` |
| [OpenFromLinkSheet.kt L41–47](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/OpenFromLinkSheet.kt#L41) | `resolveOpenLinkPreview` | when | 5 | 按语义复核 |
| [SearchResultChrome.kt L186–191](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L186) | `CrossSiteStatusChip` | when | 4 | 重复调用 `copy` |
| [SearchResultChrome.kt L192–197](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L192) | `CrossSiteStatusChip` | when | 4 | 重复调用 `copy` |
| [SearchResultChrome.kt L198–203](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L198) | `CrossSiteStatusChip` | when | 4 | 简单映射 |
| [SearchResultChrome.kt L212–217](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L212) | `CrossSiteStatusChip` | when | 4 | 按语义复核 |
| [SearchResultChrome.kt L231–303](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResultChrome.kt#L231) | `CrossSiteStatusChip` | when | 6 | 按语义复核 |
| [SearchResults.kt L82–90](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt#L82) | `SingleSiteResultsBody` | when | 7 | 简单映射 |
| [SearchResults.kt L101–196](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt#L101) | `SingleSiteResultsBody` | when | 7 | 按语义复核 |
| [SearchResults.kt L466–618](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchResults.kt#L466) | `CrossSiteResultsBody` | when | 4 | 按语义复核 |
| [SearchViewModel.kt L964–976](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchViewModel.kt#L964) | `resolveCompatibleServerSort` | when | 11 | 重复调用 `listOf` |
| [SiteDirectoryScreen.kt L538–545](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt#L538) | `SiteDirectoryStageContent` | when | 6 | 简单映射 |
| [SiteDirectoryScreen.kt L547–640](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteDirectoryScreen.kt#L547) | `SiteDirectoryStageContent` | when | 6 | 重复调用 `RavenEmptyState` |
| [SiteFeedScreen.kt L240–249](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedScreen.kt#L240) | `SiteFeedScreenContent` | when | 8 | 简单映射 |
| [SiteFeedScreen.kt L251–388](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteFeedScreen.kt#L251) | `SiteFeedScreenContent` | when | 8 | 按语义复核 |
| [SiteSwitcherSheet.kt L835–840](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L835) | `SiteSwitcherTile` | when | 4 | 简单映射 |
| [SiteSwitcherSheet.kt L845–852](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SiteSwitcherSheet.kt#L845) | `SiteSwitcherTile` | when | 6 | 重复调用 `copy` |

</details>

<details>
<summary>:feature:library · 49 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [DownloadsCards.kt L88–93](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L88) | `DownloadPosterCard` | when | 4 | 简单映射 |
| [DownloadsCards.kt L259–267](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L259) | `DownloadPosterCard` | when | 4 | 简单映射 |
| [DownloadsCards.kt L331–336](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L331) | `DownloadItemCard` | when | 4 | 简单映射 |
| [DownloadsCards.kt L458–466](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsCards.kt#L458) | `DownloadItemCard` | when | 4 | 简单映射 |
| [DownloadsFiltering.kt L65–162](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFiltering.kt#L65) | `buildDownloadSections` | when | 5 | 按语义复核 |
| [DownloadsFiltering.kt L168–190](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFiltering.kt#L168) | `sortDownloads` | when | 7 | 重复调用 `sortedWith` |
| [DownloadsFiltering.kt L201–215](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFiltering.kt#L201) | `downloadTagNamespaceLabel` | when | 13 | 简单映射 |
| [DownloadsItemActions.kt L19–27](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsItemActions.kt#L19) | `handleDownloadPrimaryAction` | when | 4 | 按语义复核 |
| [DownloadsItemActions.kt L30–35](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsItemActions.kt#L30) | `primaryActionLabel` | when | 4 | 按语义复核 |
| [DownloadsViewModel.kt L39–44](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsViewModel.kt#L39) | `matches` | when | 4 | 按语义复核 |
| [DownloadsViewModel.kt L170–175](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsViewModel.kt#L170) | `countForTab` | when | 4 | 简单映射 |
| [GlobalInboxScreen.kt L446–454](../feature/library/src/main/kotlin/com/raven/app/feature/library/GlobalInboxScreen.kt#L446) | `SubscriptionUpdatesHeader` | when | 4 | 按语义复核 |
| [LibraryCommonComponents.kt L135–142](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt#L135) | `fromKind` | when | 6 | 简单映射 |
| [LibraryCommonComponents.kt L296–302](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryCommonComponents.kt#L296) | `LibraryFeedbackBanner` | when | 5 | 简单映射 |
| [LibraryFormatters.kt L104–110](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L104) | `displayLabel` | when | 5 | 简单映射 |
| [LibraryFormatters.kt L112–120](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L112) | `displayLabel` | when | 7 | 简单映射 |
| [LibraryFormatters.kt L122–128](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L122) | `toMediaKindOrNull` | when | 5 | 简单映射 |
| [LibraryFormatters.kt L138–146](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L138) | `displayLabel` | when | 7 | 简单映射 |
| [LibraryFormatters.kt L164–174](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L164) | `displayLabel` | when | 9 | 简单映射 |
| [LibraryFormatters.kt L194–199](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L194) | `displayLabel` | when | 4 | 简单映射 |
| [LibraryFormatters.kt L270–277](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L270) | `formatRelativeTime` | when | 6 | 简单映射 |
| [LibraryFormatters.kt L406–411](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L406) | `resumeCaption` | when | 4 | 简单映射 |
| [LibraryFormatters.kt L415–420](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L415) | `resumeCaption` | when | 4 | 简单映射 |
| [LibraryFormatters.kt L423–433](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L423) | `toLibraryErrorMessage` | when | 6 | 重复调用 `ifBlank` |
| [LibraryFormatters.kt L438–443](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFormatters.kt#L438) | `computeLibraryGridColumns` | when | 4 | 简单映射 |
| [LibraryHubScreen.kt L107–112](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt#L107) | `LibraryHubScreen` | when | 4 | 简单映射 |
| [LibraryHubScreen.kt L504–533](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubScreen.kt#L504) | `LibraryHubLayout` | when | 4 | 按语义复核 |
| [LibraryHubViewModel.kt L385–391](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryHubViewModel.kt#L385) | `resolveLinkText` | when | 5 | 按语义复核 |
| [LibraryMorphRows.kt L236–241](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryMorphRows.kt#L236) | `LibraryMorphGroupedRow` | when | 4 | 重复调用 `copy` |
| [LibraryNavigator.kt L136–180](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L136) | `openMedia` | if | 5 | 重复调用 `openReader` |
| [LibraryNavigator.kt L227–254](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L227) | `openResolvedLink` | when | 5 | 按语义复核 |
| [LibraryNavigator.kt L264–314](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L264) | `openFavorite` | when | 4 | 按语义复核 |
| [LibraryNavigator.kt L299–304](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt#L299) | `openFavorite` | when | 4 | 简单映射 |
| [LibrarySearch.kt L252–258](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L252) | `LibrarySearchSheet` | when | 5 | 简单映射 |
| [LibrarySearch.kt L332–344](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L332) | `sourceIcon` | when | 11 | 简单映射 |
| [LibrarySearch.kt L346–358](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L346) | `sourceLabel` | when | 11 | 简单映射 |
| [LibrarySearch.kt L362–368](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L362) | `openSearchHit` | when | 5 | 按语义复核 |
| [LibrarySearch.kt L380–391](../feature/library/src/main/kotlin/com/raven/app/feature/library/LibrarySearch.kt#L380) | `openSearchMedia` | when | 4 | 按语义复核 |
| [ShelfDetailViewModel.kt L637–644](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailViewModel.kt#L637) | `buildUiState` | when | 4 | 重复调用 `sortedBy` |
| [ShelfDetailViewModel.kt L680–688](../feature/library/src/main/kotlin/com/raven/app/feature/library/ShelfDetailViewModel.kt#L680) | `resolveAggregateDownloadStatus` | when | 7 | 简单映射 |
| [StatsScreen.kt L475–481](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt#L475) | `StatsMediaKindDistributionCard` | when | 5 | 简单映射 |
| [StatsScreen.kt L496–502](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsScreen.kt#L496) | `StatsMediaKindDistributionCard` | when | 5 | 简单映射 |
| [StatsViewModel.kt L286–292](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsViewModel.kt#L286) | 声明或初始化 | when | 5 | 简单映射 |
| [StatsViewModel.kt L363–369](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsViewModel.kt#L363) | `toStatsMediaKind` | when | 5 | 简单映射 |
| [StatsViewModel.kt L377–383](../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsViewModel.kt#L377) | `statsLabel` | when | 5 | 简单映射 |
| [SubscriptionSyncRunner.kt L57–66](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L57) | `toStatusMessage` | when | 6 | 重复调用 `append` |
| [SubscriptionSyncRunner.kt L545–553](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L545) | `executePluginQuery` | when | 4 | 重复调用 `search` |
| [SubscriptionsViewModel.kt L492–501](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsViewModel.kt#L492) | `persistSubscriptionGroup` | when | 5 | 简单映射 |
| [SubscriptionsViewModel.kt L564–572](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionsViewModel.kt#L564) | `groupCheckMessage` | when | 4 | 重复调用 `append` |

</details>

<details>
<summary>:feature:player · 12 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [AudioWorkControls.kt L293–298](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkControls.kt#L293) | `resolveAudioPanelState` | when | 4 | 简单映射 |
| [AudioWorkScreen.kt L464–511](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt#L464) | `AudioWorkSheetHost` | when | 5 | 按语义复核 |
| [AudioWorkScreen.kt L756–765](../feature/player/src/main/kotlin/com/raven/app/feature/player/AudioWorkScreen.kt#L756) | `AudioPrimaryActionBar` | when | 5 | 按语义复核 |
| [PlayerControlsOverlay.kt L191–201](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerControlsOverlay.kt#L191) | `PlayerControlsOverlay` | when | 6 | 简单映射 |
| [PlayerDetailActions.kt L74–81](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerDetailActions.kt#L74) | `PlayerActionStrip` | when | 5 | 简单映射 |
| [PlayerGestures.kt L535–570](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt#L535) | `PlayerGestureLayer` | when | 4 | 按语义复核 |
| [PlayerGestures.kt L717–786](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerGestures.kt#L717) | `PlayerGestureHudOverlay` | when | 5 | 按语义复核 |
| [PlayerSheets.kt L128–355](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerSheets.kt#L128) | `PlayerSheetHost` | when | 16 | 按语义复核 |
| [PlayerViewModel.kt L665–671](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt#L665) | `loadExternalSubtitle` | when | 5 | 按语义复核 |
| [VideoPlayerScreen.kt L226–259](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L226) | `VideoPlayerScreen` | when | 6 | 按语义复核 |
| [VideoPlayerScreen.kt L326–351](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L326) | `VideoPlayerScreen` | when | 9 | 按语义复核 |
| [VideoPlayerScreen.kt L494–541](../feature/player/src/main/kotlin/com/raven/app/feature/player/VideoPlayerScreen.kt#L494) | `VideoPlayerScreen` | if | 4 | 按语义复核 |

</details>

<details>
<summary>:feature:reader · 27 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [GalleryChapterPicker.kt L106–111](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryChapterPicker.kt#L106) | `GalleryChapterPickerSection` | when | 4 | 简单映射 |
| [GalleryChapterPicker.kt L146–221](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryChapterPicker.kt#L146) | `GalleryChapterPickerSection` | when | 4 | 重复调用 `Box` |
| [GalleryDetailScreen.kt L255–260](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt#L255) | `GalleryDetailScreen` | when | 4 | 简单映射 |
| [GalleryDetailScreen.kt L269–424](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt#L269) | `GalleryDetailScreen` | when | 4 | 重复调用 `Box` |
| [GalleryDetailScreen.kt L644–649](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailScreen.kt#L644) | `GalleryDetailContent` | when | 4 | 简单映射 |
| [GalleryDetailState.kt L170–176](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailState.kt#L170) | 声明或初始化 | when | 5 | 简单映射 |
| [GalleryDetailViewModel.kt L144–149](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryDetailViewModel.kt#L144) | 声明或初始化 | when | 4 | 简单映射 |
| [GalleryTagRules.kt L61–66](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/GalleryTagRules.kt#L61) | `favoriteKindOf` | when | 4 | 简单映射 |
| [ReaderColorFilters.kt L60–65](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderColorFilters.kt#L60) | `matrixFor` | when | 4 | 按语义复核 |
| [ReaderColorFilters.kt L83–88](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderColorFilters.kt#L83) | `readerColorFilterLabel` | when | 4 | 简单映射 |
| [ReaderErgonomics.kt L92–110](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderErgonomics.kt#L92) | `resolveTapZoneAction` | when | 4 | 按语义复核 |
| [ReaderErgonomics.kt L104–109](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderErgonomics.kt#L104) | `resolveTapZoneAction` | when | 4 | 简单映射 |
| [ReaderErgonomics.kt L121–126](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderErgonomics.kt#L121) | `stripPageGapLabel` | when | 4 | 简单映射 |
| [ReaderPageRules.kt L129–136](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderPageRules.kt#L129) | `resolveInitialPage` | when | 5 | 重复调用 `first` |
| [ReaderQueueSheets.kt L165–170](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderQueueSheets.kt#L165) | `readerModeLabel` | when | 4 | 简单映射 |
| [ReaderScreen.kt L289–337](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L289) | `ReaderScreen` | when | 6 | 重复调用 `exportPicker`, `onFailure` |
| [ReaderScreen.kt L377–383](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L377) | `ReaderScreen` | when | 4 | 简单映射 |
| [ReaderScreen.kt L385–505](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L385) | `ReaderScreen` | when | 4 | 重复调用 `Box` |
| [ReaderScreen.kt L437–503](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L437) | `ReaderScreen` | when | 4 | 重复调用 `PagedHorizontalViewport` |
| [ReaderScreen.kt L855–860](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L855) | `ReaderScreen` | when | 4 | 简单映射 |
| [ReaderScreen.kt L871–954](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L871) | `ReaderScreen` | when | 5 | 按语义复核 |
| [ReaderScreen.kt L1004–1010](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L1004) | `handleReaderKeyboardEvent` | when | 5 | 按语义复核 |
| [ReaderScreen.kt L1016–1021](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderScreen.kt#L1016) | `handleReaderKeyboardEvent` | when | 4 | 按语义复核 |
| [ReaderViewModel.kt L155–160](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewModel.kt#L155) | 声明或初始化 | when | 4 | 简单映射 |
| [ReaderViewports.kt L468–509](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderViewports.kt#L468) | `StripReaderViewport` | when | 4 | 重复调用 `Text` |
| [SerialChapterMatcher.kt L34–39](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/SerialChapterMatcher.kt#L34) | `chapterProgressLabel` | when | 4 | 简单映射 |
| [SerialChapterNavigationTest.kt L372–377](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/SerialChapterNavigationTest.kt#L372) | `exporting current page inside appended chapter exports a single page` | when | 4 | 按语义复核 |

</details>

<details>
<summary>:feature:settings · 46 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [BackupRestoreViewModel.kt L167–174](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/BackupRestoreViewModel.kt#L167) | 声明或初始化 | when | 4 | 简单映射 |
| [FeedbackClient.kt L112–118](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/FeedbackClient.kt#L112) | `errorMessage` | when | 5 | 简单映射 |
| [FeedbackScreen.kt L245–250](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/FeedbackScreen.kt#L245) | `FeedbackScreenContent` | when | 4 | 简单映射 |
| [OfflineCleanupPreview.kt L45–50](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/OfflineCleanupPreview.kt#L45) | `OfflineCleanupPreview` | when | 4 | 简单映射 |
| [PrivateSpaceCoordinator.kt L71–86](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceCoordinator.kt#L71) | `unlockWithPin` | when | 4 | 按语义复核 |
| [PrivateSpaceSettings.kt L125–180](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceSettings.kt#L125) | `PrivateSpaceSheet` | when | 4 | 按语义复核 |
| [PrivateSpaceSettings.kt L252–257](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/PrivateSpaceSettings.kt#L252) | `PrivateSpaceAuthentication` | when | 4 | 简单映射 |
| [SettingsCommonComponents.kt L59–65](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsCommonComponents.kt#L59) | `qualityLabel` | when | 5 | 简单映射 |
| [SettingsCommonComponents.kt L132–138](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsCommonComponents.kt#L132) | `SettingsNoticeBanner` | when | 5 | 简单映射 |
| [SettingsCommonComponents.kt L147–152](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsCommonComponents.kt#L147) | `SettingsNoticeBanner` | when | 4 | 简单映射 |
| [SettingsPreferenceGroups.kt L314–319](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt#L314) | `SettingsStorageCacheGroup` | when | 4 | 简单映射 |
| [SettingsPreferenceGroups.kt L538–545](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsPreferenceGroups.kt#L538) | `SettingsAboutGroup` | when | 6 | 简单映射 |
| [SettingsScreen.kt L900–1083](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsScreen.kt#L900) | `SettingsScreenContent` | when | 9 | 重复调用 `RavenBottomSheet` |
| [SettingsSheets.kt L117–123](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L117) | `NetworkDiagnosticsSheet` | when | 5 | 按语义复核 |
| [SettingsSheets.kt L124–130](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L124) | `NetworkDiagnosticsSheet` | when | 5 | 按语义复核 |
| [SettingsSheets.kt L475–481](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L475) | `PrivacyPinSetupSheet` | when | 4 | 简单映射 |
| [SettingsSheets.kt L837–846](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsSheets.kt#L837) | `DecoyPinSetupSheet` | when | 5 | 简单映射 |
| [SettingsViewModel.kt L604–613](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsViewModel.kt#L604) | `configureDecoyPin` | when | 4 | 按语义复核 |
| [SettingsViewModel.kt L1030–1068](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SettingsViewModel.kt#L1030) | `checkForUpdates` | when | 5 | 重复调用 `update` |
| [SiteAccountScreen.kt L121–127](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountScreen.kt#L121) | `SiteAccountScreenContent` | when | 5 | 简单映射 |
| [StorageHealthRepository.kt L160–189](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthRepository.kt#L160) | `clear` | when | 7 | 重复调用 `clearDownloads` |
| [StorageHealthScreen.kt L183–191](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthScreen.kt#L183) | 声明或初始化 | when | 7 | 简单映射 |
| [StorageHealthScreen.kt L194–201](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthScreen.kt#L194) | 声明或初始化 | when | 4 | 按语义复核 |
| [StorageHealthScreen.kt L204–212](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthScreen.kt#L204) | 声明或初始化 | when | 7 | 简单映射 |
| [StorageHealthViewModel.kt L69–75](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageHealthViewModel.kt#L69) | `updateStorage` | when | 4 | 简单映射 |
| [StorageMigrationScreen.kt L190–195](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationScreen.kt#L190) | `StorageMigrationScreenContent` | when | 4 | 简单映射 |
| [StorageMigrationScreen.kt L196–201](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationScreen.kt#L196) | `StorageMigrationScreenContent` | when | 4 | 简单映射 |
| [StorageMigrationViewModel.kt L157–163](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/StorageMigrationViewModel.kt#L157) | `startMigrationToShared` | when | 5 | 简单映射 |
| [TagDictionaryViewModel.kt L121–168](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/TagDictionaryViewModel.kt#L121) | `syncCommunityNow` | when | 4 | 重复调用 `update` |
| [WebDavSyncClient.kt L194–205](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/WebDavSyncClient.kt#L194) | `testConnection` | when | 4 | 重复调用 `Error` |
| [WebDavSyncClient.kt L490–495](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/WebDavSyncClient.kt#L490) | `probeRemoteFileWithHead` | when | 4 | 重复调用 `Connected`, `Error` |
| [WebDavSyncClient.kt L563–568](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/WebDavSyncClient.kt#L563) | `effectivePort` | when | 4 | 按语义复核 |
| [SiteAuthActivity.kt L506–537](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt#L506) | `restoreOrStart` | when | 7 | 按语义复核 |
| [SiteAuthActivity.kt L638–643](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt#L638) | `completeLogin` | when | 4 | 按语义复核 |
| [SiteAuthActivity.kt L817–825](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt#L817) | `phaseLabel` | when | 7 | 简单映射 |
| [SiteAuthFsm.kt L128–141](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthFsm.kt#L128) | `onMainFrameNavigation` | when | 4 | 按语义复核 |
| [LanSyncEngine.kt L380–497](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L380) | `executeServerTransfer` | when | 4 | 按语义复核 |
| [LanSyncEngine.kt L813–948](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L813) | `executeSync` | when | 4 | 按语义复核 |
| [LanSyncProtocol.kt L340–345](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncProtocol.kt#L340) | `isAllowedLanIpv4` | when | 4 | 简单映射 |
| [LanSyncScreen.kt L280–285](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L280) | `LanSyncScreenContent` | when | 4 | 按语义复核 |
| [LanSyncScreen.kt L409–414](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncScreen.kt#L409) | `LanSyncScreenContent` | when | 4 | 简单映射 |
| [LanSyncViewModel.kt L482–502](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncViewModel.kt#L482) | `executeSyncTarget` | when | 4 | 按语义复核 |
| [LanSyncViewModel.kt L568–580](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncViewModel.kt#L568) | `handleIncomingServerEvent` | when | 4 | 按语义复核 |
| [LanSyncViewModel.kt L610–615](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncViewModel.kt#L610) | `buildSuccessMessage` | when | 4 | 简单映射 |
| [WebDavSyncClientTest.kt L115–128](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L115) | `full encrypted RVNBK01 round trip previews before merging and never sends site cookies` | when | 4 | 按语义复核 |
| [WebDavSyncClientTest.kt L802–827](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L802) | 声明或初始化 | when | 4 | 按语义复核 |

</details>

<details>
<summary>:sites:audio · 19 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [Asmr100Parsers.kt L471–493](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L471) | `resolveShareLink` | when | 6 | 重复调用 `Directory` |
| [Asmr100Parsers.kt L638–644](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L638) | `resolveLanguageCode` | when | 5 | 简单映射 |
| [Asmr100Parsers.kt L650–658](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L650) | `languageLabelForCode` | when | 7 | 简单映射 |
| [Asmr100Parsers.kt L674–683](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Parsers.kt#L674) | `mapOrderParamToSort` | when | 8 | 按语义复核 |
| [Asmr100QueryBuilder.kt L191–211](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L191) | `orderSortFor` | when | 9 | 按语义复核 |
| [Asmr100QueryBuilder.kt L199–205](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L199) | `orderSortFor` | when | 5 | 按语义复核 |
| [Asmr100QueryBuilder.kt L215–222](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L215) | `resolveEffectiveSort` | when | 6 | 简单映射 |
| [Asmr100QueryBuilder.kt L410–418](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L410) | `buildFilterTokens` | when | 7 | 重复调用 `add` |
| [Asmr100QueryBuilder.kt L422–427](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L422) | `buildFilterTokens` | when | 4 | 重复调用 `add` |
| [Asmr100QueryBuilder.kt L461–485](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L461) | `buildScopeTokens` | when | 4 | 按语义复核 |
| [Asmr100QueryBuilder.kt L470–483](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L470) | `buildScopeTokens` | when | 5 | 按语义复核 |
| [Asmr100QueryBuilder.kt L498–510](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L498) | `feedTitle` | when | 6 | 按语义复核 |
| [Asmr100QueryBuilder.kt L520–529](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100QueryBuilder.kt#L520) | `feedTitle` | when | 8 | 简单映射 |
| [Asmr100SitePlugin.kt L254–267](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100SitePlugin.kt#L254) | `loadFeed` | when | 4 | 重复调用 `postApiJson` |
| [Asmr100SitePlugin.kt L531–536](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100SitePlugin.kt#L531) | `loadAllDirectoryEntries` | when | 4 | 按语义复核 |
| [Asmr100SitePlugin.kt L539–544](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100SitePlugin.kt#L539) | `loadAllDirectoryEntries` | when | 4 | 按语义复核 |
| [Asmr100SitePlugin.kt L763–780](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100SitePlugin.kt#L763) | `toSiteException` | when | 5 | 按语义复核 |
| [Asmr100TrackParser.kt L121–130](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100TrackParser.kt#L121) | `walkTrackNode` | when | 4 | 按语义复核 |
| [Asmr100TrackParser.kt L250–257](../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100TrackParser.kt#L250) | `audioMimeHint` | when | 6 | 简单映射 |

</details>

<details>
<summary>:sites:comic · 47 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [BaozimhSitePlugin.kt L139–148](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt#L139) | `loadFeed` | when | 5 | 按语义复核 |
| [BaozimhSitePlugin.kt L182–187](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt#L182) | `supportedSorts` | when | 4 | 重复调用 `listOf` |
| [BaozimhSitePlugin.kt L638–651](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt#L638) | `applyImageCdn` | when | 4 | 按语义复核 |
| [ComicCommon.kt L136–141](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L136) | `toString` | when | 4 | 简单映射 |
| [ComicCommon.kt L268–273](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L268) | `languageKeys` | when | 4 | 重复调用 `listOf` |
| [ComicCommon.kt L277–308](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ComicCommon.kt#L277) | `throwIfNotSuccessful` | when | 6 | 按语义复核 |
| [Copy210CooldownState.kt L49–57](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/Copy210CooldownState.kt#L49) | `rank` | when | 7 | 按语义复核 |
| [CopyCatalogSource.kt L126–157](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L126) | `loadFeed` | when | 4 | 按语义复核 |
| [CopyCatalogSource.kt L160–165](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L160) | `supportedSorts` | when | 4 | 重复调用 `listOf` |
| [CopyCatalogSource.kt L243–248](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L243) | `loadRankFeed` | when | 4 | 简单映射 |
| [CopyCatalogSource.kt L249–254](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/CopyCatalogSource.kt#L249) | `loadRankFeed` | when | 4 | 简单映射 |
| [EhFeedQuery.kt L31–39](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedQuery.kt#L31) | `resolveFeedUrl` | when | 4 | 按语义复核 |
| [EhFeedQuery.kt L66–75](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedQuery.kt#L66) | `feedHeading` | when | 8 | 按语义复核 |
| [EhFeedQuery.kt L183–194](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedQuery.kt#L183) | `buildPrimaryQuery` | when | 4 | 按语义复核 |
| [EhSharedEngine.kt L312–317](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhSharedEngine.kt#L312) | `reloadUrlOnError` | when | 4 | 按语义复核 |
| [GuazimanhuaSitePlugin.kt L272–278](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/GuazimanhuaSitePlugin.kt#L272) | `resolve` | when | 5 | 简单映射 |
| [GuazimanhuaSitePlugin.kt L318–329](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/GuazimanhuaSitePlugin.kt#L318) | `resolveFeedUrl` | when | 5 | 按语义复核 |
| [GuazimanhuaSitePlugin.kt L335–341](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/GuazimanhuaSitePlugin.kt#L335) | `sortParam` | when | 5 | 简单映射 |
| [HipmhParser.kt L172–178](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhParser.kt#L172) | `swapReadingLineHost` | when | 5 | 按语义复核 |
| [HipmhSitePlugin.kt L348–371](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HipmhSitePlugin.kt#L348) | `buildListUrl` | when | 8 | 按语义复核 |
| [HitomiParser.kt L238–277](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiParser.kt#L238) | `resolveFacetLink` | when | 6 | 重复调用 `FeedRequest` |
| [HitomiSitePlugin.kt L695–700](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiSitePlugin.kt#L695) | `buildQuery` | when | 4 | 按语义复核 |
| [HitomiSitePlugin.kt L765–774](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/HitomiSitePlugin.kt#L765) | `feedHeading` | when | 8 | 按语义复核 |
| [JmcomicHtmlParser.kt L446–451](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicHtmlParser.kt#L446) | `parseCompactCount` | when | 4 | 简单映射 |
| [JmcomicSitePlugin.kt L394–409](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt#L394) | `fetchDocument` | when | 4 | 按语义复核 |
| [JmcomicSitePlugin.kt L581–612](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt#L581) | `parseFeedLink` | when | 4 | 按语义复核 |
| [JmcomicSitePlugin.kt L663–669](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt#L663) | `feedHeading` | when | 5 | 按语义复核 |
| [JmcomicSitePlugin.kt L730–736](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt#L730) | `sortToQueryParam` | when | 5 | 简单映射 |
| [JmcomicSitePlugin.kt L738–744](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicSitePlugin.kt#L738) | `parseSortQueryParam` | when | 5 | 简单映射 |
| [Manwa2SitePlugin.kt L388–393](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2SitePlugin.kt#L388) | `loadCategoryFeed` | when | 4 | 简单映射 |
| [NhentaiSitePlugin.kt L397–402](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L397) | `resolveApiUrl` | when | 4 | 简单映射 |
| [NhentaiSitePlugin.kt L441–446](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L441) | `buildQueryTerm` | when | 4 | 重复调用 `formatScopedQuery` |
| [NhentaiSitePlugin.kt L514–541](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L514) | `fetchJson` | when | 4 | 按语义复核 |
| [NhentaiSitePlugin.kt L672–681](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L672) | `parseGalleryDetail` | when | 4 | 重复调用 `add` |
| [NhentaiSitePlugin.kt L838–845](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/NhentaiSitePlugin.kt#L838) | `feedHeading` | when | 6 | 按语义复核 |
| [RelamanhuaSitePlugin.kt L341–346](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L341) | `loadFeed` | when | 4 | 按语义复核 |
| [RelamanhuaSitePlugin.kt L356–361](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L356) | `supportedSorts` | when | 4 | 重复调用 `listOf` |
| [RelamanhuaSitePlugin.kt L561–566](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L561) | `loadRankFeed` | when | 4 | 简单映射 |
| [RelamanhuaSitePlugin.kt L567–572](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L567) | `loadRankFeed` | when | 4 | 简单映射 |
| [RelamanhuaSitePlugin.kt L799–806](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/RelamanhuaSitePlugin.kt#L799) | `extractPathWord` | when | 4 | 按语义复核 |
| [WnacgSitePlugin.kt L321–337](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L321) | `resolveEffectiveCategory` | when | 4 | 按语义复核 |
| [WnacgSitePlugin.kt L323–329](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L323) | `resolveEffectiveCategory` | when | 5 | 简单映射 |
| [WnacgSitePlugin.kt L330–335](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L330) | `resolveEffectiveCategory` | when | 4 | 简单映射 |
| [WnacgSitePlugin.kt L670–675](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L670) | `detectLanguage` | when | 4 | 简单映射 |
| [WnacgSitePlugin.kt L734–739](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L734) | `validateMediaUrl` | when | 4 | 重复调用 `matches` |
| [WnacgSitePlugin.kt L750–755](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L750) | `feedHeading` | when | 4 | 按语义复核 |
| [SerialComicSitesPluginTest.kt L710–725](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/SerialComicSitesPluginTest.kt#L710) | `findIcuRegexViolation` | when | 4 | 按语义复核 |

</details>

<details>
<summary>:sites:gallery · 15 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [CosersloveParser.kt L159–164](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L159) | `parseDirectory` | when | 4 | 重复调用 `parseSlugDirectory` |
| [CosersloveParser.kt L438–445](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L438) | `variantRank` | when | 6 | 简单映射 |
| [CosersloveSitePlugin.kt L267–282](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt#L267) | `canonicalize` | when | 4 | 按语义复核 |
| [CosersloveSitePlugin.kt L425–434](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt#L425) | `feedRoute` | when | 6 | 按语义复核 |
| [CosersloveSitePlugin.kt L443–451](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveSitePlugin.kt#L443) | `feedTitle` | when | 7 | 按语义复核 |
| [CosplayteleSitePlugin.kt L226–263](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosplayteleSitePlugin.kt#L226) | `fetchEmbedHtml` | when | 5 | 按语义复核 |
| [CosplayteleSitePlugin.kt L529–542](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosplayteleSitePlugin.kt#L529) | `extractCosplayteleMetadata` | when | 4 | 按语义复核 |
| [FourKhdSitePlugin.kt L188–193](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/FourKhdSitePlugin.kt#L188) | `supportedSortsFor` | when | 4 | 重复调用 `listOf` |
| [GalleryEpicSitePlugin.kt L400–450](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryEpicSitePlugin.kt#L400) | `extractDlMetadata` | when | 4 | 按语义复核 |
| [WordPressPhotoEngine.kt L452–494](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngine.kt#L452) | `fetchDocument` | when | 6 | 按语义复核 |
| [WordPressPhotoRoutes.kt L77–111](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt#L77) | `resolveFeedUrl` | when | 6 | 重复调用 `paged` |
| [WordPressPhotoRoutes.kt L118–138](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt#L118) | `resolveFeedUrl` | when | 6 | 重复调用 `queryPaged` |
| [WordPressPhotoRoutes.kt L142–191](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt#L142) | `resolveFeedUrl` | when | 12 | 按语义复核 |
| [WordPressPhotoRoutes.kt L200–215](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/WordPressPhotoRoutes.kt#L200) | `feedTitle` | when | 11 | 按语义复核 |
| [GallerySitesPluginsTest.kt L637–652](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt#L637) | `findIcuRegexViolation` | when | 4 | 按语义复核 |

</details>

<details>
<summary>:sites:video · 44 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [HanimeParser.kt L250–256](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeParser.kt#L250) | `resolveStreamMimeHint` | when | 5 | 按语义复核 |
| [HanimeSitePlugin.kt L127–134](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L127) | `supportedSorts` | when | 6 | 重复调用 `listOf` |
| [HanimeSitePlugin.kt L445–491](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L445) | `resolve` | when | 6 | 重复调用 `Feed` |
| [HanimeSitePlugin.kt L691–696](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L691) | `resolveFeedUrl` | when | 4 | 简单映射 |
| [HanimeSitePlugin.kt L725–732](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L725) | `sortToHanime` | when | 6 | 简单映射 |
| [HanimeSitePlugin.kt L734–741](../sites/video/src/main/kotlin/com/raven/app/sites/video/HanimeSitePlugin.kt#L734) | `parseHanimeSort` | when | 6 | 简单映射 |
| [IwaraSitePlugin.kt L265–275](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L265) | `supportedSorts` | when | 6 | 重复调用 `listOf` |
| [IwaraSitePlugin.kt L444–552](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L444) | `resolve` | when | 6 | 按语义复核 |
| [IwaraSitePlugin.kt L908–915](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L908) | `parseApiSort` | when | 6 | 简单映射 |
| [IwaraSitePlugin.kt L937–950](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L937) | `resolveIwaraFeedSort` | when | 6 | 按语义复核 |
| [IwaraSitePlugin.kt L943–949](../sites/video/src/main/kotlin/com/raven/app/sites/video/IwaraSitePlugin.kt#L943) | `resolveIwaraFeedSort` | when | 5 | 简单映射 |
| [JableSitePlugin.kt L185–240](../sites/video/src/main/kotlin/com/raven/app/sites/video/JableSitePlugin.kt#L185) | `resolve` | when | 5 | 按语义复核 |
| [MissavSitePlugin.kt L133–142](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L133) | `supportedSorts` | when | 4 | 重复调用 `listOf` |
| [MissavSitePlugin.kt L188–193](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L188) | `loadDirectory` | when | 4 | 重复调用 `Triple` |
| [MissavSitePlugin.kt L275–281](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L275) | `resolve` | when | 5 | 简单映射 |
| [MissavSitePlugin.kt L282–377](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L282) | `resolve` | when | 9 | 重复调用 `Feed` |
| [MissavSitePlugin.kt L456–462](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L456) | `withSort` | when | 5 | 按语义复核 |
| [MissavSitePlugin.kt L517–527](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L517) | `canonicalVideoUrl` | when | 4 | 按语义复核 |
| [MissavSitePlugin.kt L617–622](../sites/video/src/main/kotlin/com/raven/app/sites/video/MissavSitePlugin.kt#L617) | `extractStreamsAndVtt` | when | 4 | 简单映射 |
| [PornhubParser.kt L279–284](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubParser.kt#L279) | `addMediaDefinitionStream` | when | 4 | 简单映射 |
| [PornhubParser.kt L285–290](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubParser.kt#L285) | `addMediaDefinitionStream` | when | 4 | 简单映射 |
| [PornhubSitePlugin.kt L179–191](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L179) | `supportedSorts` | when | 7 | 重复调用 `listOf` |
| [PornhubSitePlugin.kt L262–267](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L262) | `loadDirectory` | when | 4 | 重复调用 `Triple` |
| [PornhubSitePlugin.kt L346–352](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L346) | `resolve` | when | 5 | 简单映射 |
| [PornhubSitePlugin.kt L358–426](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L358) | `resolve` | when | 6 | 按语义复核 |
| [PornhubSitePlugin.kt L415–421](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L415) | `resolve` | when | 5 | 按语义复核 |
| [PornhubSitePlugin.kt L499–505](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L499) | `resolveFeedUrl` | when | 5 | 简单映射 |
| [PornhubSitePlugin.kt L530–540](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L530) | `resolveFeedUrl` | when | 9 | 简单映射 |
| [PornhubSitePlugin.kt L545–550](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L545) | `buildSearchDurationParams` | when | 4 | 简单映射 |
| [PornhubSitePlugin.kt L551–556](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L551) | `buildSearchDurationParams` | when | 4 | 简单映射 |
| [PornhubSitePlugin.kt L563–569](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L563) | `sortToOrderCode` | when | 5 | 简单映射 |
| [PornhubSitePlugin.kt L571–578](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L571) | `parseOrderSort` | when | 6 | 简单映射 |
| [PornhubSitePlugin.kt L598–604](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L598) | `resolveAuthorCandidateUrls` | when | 5 | 重复调用 `listOf` |
| [PornhubSitePlugin.kt L631–637](../sites/video/src/main/kotlin/com/raven/app/sites/video/PornhubSitePlugin.kt#L631) | `feedTitle` | when | 5 | 简单映射 |
| [R34vDirectoryParser.kt L20–29](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vDirectoryParser.kt#L20) | `directoryUrl` | when | 5 | 按语义复核 |
| [R34vParser.kt L332–348](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vParser.kt#L332) | `addTaxonomyLink` | when | 5 | 按语义复核 |
| [R34vSitePlugin.kt L382–504](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L382) | `resolve` | when | 14 | 按语义复核 |
| [R34vSitePlugin.kt L711–770](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L711) | `resolveFeedUrl` | when | 8 | 按语义复核 |
| [R34vSitePlugin.kt L830–838](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L830) | `sortToParam` | when | 7 | 简单映射 |
| [R34vSitePlugin.kt L840–848](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vSitePlugin.kt#L840) | `parseSortParam` | when | 7 | 简单映射 |
| [RouvideoSitePlugin.kt L296–316](../sites/video/src/main/kotlin/com/raven/app/sites/video/RouvideoSitePlugin.kt#L296) | `resolve` | when | 6 | 按语义复核 |
| [VideoSiteSupport.kt L124–163](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L124) | `toSiteException` | when | 6 | 按语义复核 |
| [VideoSiteSupport.kt L418–424](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoSiteSupport.kt#L418) | `parseCount` | when | 5 | 简单映射 |
| [JavAndStreamVideoPluginsTest.kt L667–682](../sites/video/src/test/kotlin/com/raven/app/sites/video/JavAndStreamVideoPluginsTest.kt#L667) | `findIcuRegexViolation` | when | 4 | 按语义复核 |

</details>

<details>
<summary>:tools:site-canary · 1 处</summary>

| 文件及行号 | 所在声明 | 类型 | 分支 | 结构线索 |
| --- | --- | --- | --- | --- |
| [CanaryRunner.kt L165–174](../tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/CanaryRunner.kt#L165) | `measure` | when | 4 | 重复调用 `Measurement` |

</details>

## 附录 D · 运行时边界命中的完整定位

表中相同行号的多个命中按出现次数保留。正则列出需要追踪表达式来源的 11 处；静态正则未发现目标错误。断言与空处理按源码集分开，测试夹具可据此回查。

<details>
<summary>主源码异常空块 · 12 处</summary>

| 文件 | 行号 |
| --- | --- |
| `core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt` | [79](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt#L79)、[98](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt#L98) |
| `core/media/src/main/kotlin/com/raven/app/core/media/download/OfflineAutoCleanup.kt` | [74](../core/media/src/main/kotlin/com/raven/app/core/media/download/OfflineAutoCleanup.kt#L74) |
| `core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt` | [266](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt#L266) |
| `core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalMetadataReader.kt` | [101](../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalMetadataReader.kt#L101) |
| `core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt` | [98](../core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt#L98) |
| `feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscoveryController.kt` | [139](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscoveryController.kt#L139) |
| `feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt` | [266](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt#L266) |
| `feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt` | [465](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt#L465) |
| `feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerCastController.kt` | [88](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerCastController.kt#L88) |
| `feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt` | [261](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt#L261) |
| `feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderChapterPrefetcher.kt` | [193](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderChapterPrefetcher.kt#L193) |

</details>

<details>
<summary>测试异常空块 · 15 处</summary>

| 文件 | 行号 |
| --- | --- |
| `app/src/androidTest/kotlin/com/raven/app/RavenActivityPrivacyTest.kt` | [128](../app/src/androidTest/kotlin/com/raven/app/RavenActivityPrivacyTest.kt#L128) |
| `core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitRoutingAndCacheTest.kt` | [154](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitRoutingAndCacheTest.kt#L154) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt` | [285](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L285)、[349](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L349) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt` | [199](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L199)、[377](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L377) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt` | [382](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L382) |
| `sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt` | [268](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt#L268)、[286](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt#L286)、[423](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt#L423)、[456](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt#L456)、[464](../sites/video/src/test/kotlin/com/raven/app/sites/video/IwaraSitePluginTest.kt#L464) |
| `sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt` | [529](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt#L529)、[1003](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt#L1003)、[1024](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt#L1024) |

</details>

<details>
<summary>主源码非空断言 · 23 处</summary>

| 文件 | 行号 |
| --- | --- |
| `core/common/src/main/kotlin/com/raven/app/core/common/ChineseScriptNormalizer.kt` | [93](../core/common/src/main/kotlin/com/raven/app/core/common/ChineseScriptNormalizer.kt#L93)、[95](../core/common/src/main/kotlin/com/raven/app/core/common/ChineseScriptNormalizer.kt#L95) |
| `core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt` | [362](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L362)、[431](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L431)、[471](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt#L471) |
| `core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryImageFetcher.kt` | [132](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryImageFetcher.kt#L132) |
| `core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt` | [115](../core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt#L115)、[168](../core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt#L168)、[171](../core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt#L171) |
| `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/DualLanguageMerger.kt` | [143](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/DualLanguageMerger.kt#L143)、[143](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/DualLanguageMerger.kt#L143) |
| `feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFavoritesScreen.kt` | [214](../feature/library/src/main/kotlin/com/raven/app/feature/library/DownloadsFavoritesScreen.kt#L214) |
| `feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt` | [537](../feature/library/src/main/kotlin/com/raven/app/feature/library/FavoritesScreen.kt#L537) |
| `feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaTransfer.kt` | [204](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaTransfer.kt#L204) |
| `feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt` | [754](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L754)、[822](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L822)、[873](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt#L873) |
| `sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt` | [150](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt#L150)、[388](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSitePlugin.kt#L388) |
| `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhHtmlParser.kt` | [216](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhHtmlParser.kt#L216) |
| `sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2SitePlugin.kt` | [469](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2SitePlugin.kt#L469) |
| `sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt` | [183](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt#L183)、[185](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/GalleryUrlUtils.kt#L185) |

</details>

<details>
<summary>测试非空断言 · 299 处</summary>

| 文件 | 行号 |
| --- | --- |
| `app/src/androidTest/kotlin/com/raven/app/PendingHostStateAndroidTest.kt` | [118](../app/src/androidTest/kotlin/com/raven/app/PendingHostStateAndroidTest.kt#L118) |
| `app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt` | [146](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L146)、[151](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L151)、[156](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L156)、[161](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L161)、[167](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L167)、[172](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L172)、[177](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L177)、[183](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L183)、[188](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L188)、[193](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L193)、[198](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L198)、[203](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L203)、[208](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L208)、[216](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L216)、[223](../app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt#L223) |
| `app/src/test/kotlin/com/raven/app/BiometricAndAudioIntentPolicyTest.kt` | [88](../app/src/test/kotlin/com/raven/app/BiometricAndAudioIntentPolicyTest.kt#L88) |
| `core/common/src/test/kotlin/com/raven/app/core/common/MediaDateParserTest.kt` | [11](../core/common/src/test/kotlin/com/raven/app/core/common/MediaDateParserTest.kt#L11)、[40](../core/common/src/test/kotlin/com/raven/app/core/common/MediaDateParserTest.kt#L40) |
| `core/database/src/test/kotlin/com/raven/app/core/database/CoreDataWave1FixesTest.kt` | [466](../core/database/src/test/kotlin/com/raven/app/core/database/CoreDataWave1FixesTest.kt#L466)、[492](../core/database/src/test/kotlin/com/raven/app/core/database/CoreDataWave1FixesTest.kt#L492) |
| `core/database/src/test/kotlin/com/raven/app/core/database/RepositoriesBehaviorTest.kt` | [296](../core/database/src/test/kotlin/com/raven/app/core/database/RepositoriesBehaviorTest.kt#L296) |
| `core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenHapticsCompositionTest.kt` | [97](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenHapticsCompositionTest.kt#L97)、[120](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenHapticsCompositionTest.kt#L120) |
| `core/media/src/test/kotlin/com/raven/app/core/media/cast/LanCastManagerTest.kt` | [63](../core/media/src/test/kotlin/com/raven/app/core/media/cast/LanCastManagerTest.kt#L63) |
| `core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt` | [213](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L213)、[215](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L215)、[348](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L348)、[461](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L461)、[463](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L463)、[483](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L483)、[487](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L487)、[813](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L813)、[815](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L815)、[822](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L822) |
| `core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt` | [200](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L200)、[241](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L241)、[282](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L282)、[305](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L305)、[491](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L491)、[492](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L492)、[497](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L497)、[504](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L504)、[508](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L508)、[517](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L517)、[518](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L518)、[561](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L561)、[563](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L563)、[578](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L578)、[581](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L581)、[583](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L583)、[608](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L608)、[647](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L647) |
| `core/media/src/test/kotlin/com/raven/app/core/media/download/PlaybackQueueStoreTest.kt` | [68](../core/media/src/test/kotlin/com/raven/app/core/media/download/PlaybackQueueStoreTest.kt#L68)、[73](../core/media/src/test/kotlin/com/raven/app/core/media/download/PlaybackQueueStoreTest.kt#L73)、[76](../core/media/src/test/kotlin/com/raven/app/core/media/download/PlaybackQueueStoreTest.kt#L76)、[77](../core/media/src/test/kotlin/com/raven/app/core/media/download/PlaybackQueueStoreTest.kt#L77) |
| `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt` | [291](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt#L291)、[294](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt#L294)、[297](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt#L297)、[329](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt#L329) |
| `core/media/src/test/kotlin/com/raven/app/core/media/storage/AtomicFilesTest.kt` | [41](../core/media/src/test/kotlin/com/raven/app/core/media/storage/AtomicFilesTest.kt#L41) |
| `core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt` | [34](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L34)、[194](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L194)、[201](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L201) |
| `core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt` | [104](../core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt#L104)、[123](../core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt#L123)、[126](../core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt#L126)、[136](../core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt#L136) |
| `core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt` | [114](../core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt#L114)、[115](../core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt#L115) |
| `core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt` | [266](../core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt#L266)、[525](../core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt#L525)、[842](../core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt#L842)、[847](../core/network/src/test/kotlin/com/raven/app/core/network/SiteHttpClientTest.kt#L847) |
| `core/network/src/test/kotlin/com/raven/app/core/network/SiteImageTransportUnwrapTest.kt` | [103](../core/network/src/test/kotlin/com/raven/app/core/network/SiteImageTransportUnwrapTest.kt#L103)、[112](../core/network/src/test/kotlin/com/raven/app/core/network/SiteImageTransportUnwrapTest.kt#L112) |
| `core/security/src/test/kotlin/com/raven/app/core/security/ChallengeSessionVaultTest.kt` | [33](../core/security/src/test/kotlin/com/raven/app/core/security/ChallengeSessionVaultTest.kt#L33) |
| `core/security/src/test/kotlin/com/raven/app/core/security/LanSyncTrustStoreTest.kt` | [51](../core/security/src/test/kotlin/com/raven/app/core/security/LanSyncTrustStoreTest.kt#L51)、[55](../core/security/src/test/kotlin/com/raven/app/core/security/LanSyncTrustStoreTest.kt#L55) |
| `core/security/src/test/kotlin/com/raven/app/core/security/SessionVaultTest.kt` | [106](../core/security/src/test/kotlin/com/raven/app/core/security/SessionVaultTest.kt#L106) |
| `core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitExtractionTest.kt` | [39](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitExtractionTest.kt#L39) |
| `core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitProtocolsTest.kt` | [24](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitProtocolsTest.kt#L24)、[31](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitProtocolsTest.kt#L31)、[53](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitProtocolsTest.kt#L53)、[188](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitProtocolsTest.kt#L188)、[198](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteKitProtocolsTest.kt#L198) |
| `core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteRegistryAndHttpTest.kt` | [75](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteRegistryAndHttpTest.kt#L75)、[117](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteRegistryAndHttpTest.kt#L117) |
| `feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseBlockedTermInjectionTest.kt` | [98](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseBlockedTermInjectionTest.kt#L98) |
| `feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseErrorFormattingTest.kt` | [86](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseErrorFormattingTest.kt#L86)、[87](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseErrorFormattingTest.kt#L87)、[87](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseErrorFormattingTest.kt#L87)、[100](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseErrorFormattingTest.kt#L100)、[100](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseErrorFormattingTest.kt#L100) |
| `feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseMediaActionsTest.kt` | [88](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseMediaActionsTest.kt#L88)、[105](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseMediaActionsTest.kt#L105)、[138](../feature/browse/src/test/kotlin/com/raven/app/feature/browse/BrowseMediaActionsTest.kt#L138) |
| `feature/library/src/test/kotlin/com/raven/app/feature/library/DownloadsViewModelTest.kt` | [199](../feature/library/src/test/kotlin/com/raven/app/feature/library/DownloadsViewModelTest.kt#L199) |
| `feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryHubViewModelTest.kt` | [73](../feature/library/src/test/kotlin/com/raven/app/feature/library/LibraryHubViewModelTest.kt#L73) |
| `feature/library/src/test/kotlin/com/raven/app/feature/library/ShelfDetailViewModelTest.kt` | [239](../feature/library/src/test/kotlin/com/raven/app/feature/library/ShelfDetailViewModelTest.kt#L239) |
| `feature/player/src/test/kotlin/com/raven/app/feature/player/AudioWorkViewModelTest.kt` | [197](../feature/player/src/test/kotlin/com/raven/app/feature/player/AudioWorkViewModelTest.kt#L197) |
| `feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt` | [164](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt#L164)、[171](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt#L171)、[466](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt#L466)、[471](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerUpgradesAndAudioWorkTest.kt#L471) |
| `feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt` | [382](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L382)、[456](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L456)、[1085](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1085)、[1112](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1112)、[1133](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1133)、[1154](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1154)、[1236](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1236)、[1360](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt#L1360) |
| `feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt` | [125](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L125)、[224](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L224)、[230](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L230)、[239](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L239)、[245](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L245)、[436](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L436)、[717](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L717) |
| `feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt` | [87](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt#L87)、[96](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt#L96)、[135](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt#L135)、[242](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderViewModelTest.kt#L242) |
| `feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt` | [109](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L109)、[122](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L122)、[161](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L161)、[168](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L168)、[294](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L294)、[519](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L519)、[595](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/ReaderWave3UpgradesTest.kt#L595) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt` | [101](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L101)、[106](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L106)、[135](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L135)、[145](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L145)、[228](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L228)、[243](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt#L243) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/FeedbackClientTest.kt` | [68](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/FeedbackClientTest.kt#L68) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/LanSyncQrCodecTest.kt` | [84](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/LanSyncQrCodecTest.kt#L84)、[91](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/LanSyncQrCodecTest.kt#L91) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt` | [198](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L198) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsViewModelTest.kt` | [283](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsViewModelTest.kt#L283) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt` | [239](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt#L239)、[240](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt#L240)、[257](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SiteAccountViewModelTest.kt#L257) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageMigrationViewModelTest.kt` | [90](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageMigrationViewModelTest.kt#L90) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt` | [119](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L119)、[146](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L146)、[198](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L198)、[202](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L202)、[234](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L234)、[252](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L252)、[383](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L383)、[387](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L387)、[498](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L498)、[761](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L761) |
| `sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt` | [247](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L247)、[286](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L286)、[288](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L288)、[289](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L289)、[290](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L290)、[306](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L306)、[308](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L308)、[309](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L309)、[310](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L310)、[311](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L311)、[348](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L348)、[434](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L434)、[436](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L436)、[445](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L445)、[447](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L447)、[454](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L454)、[456](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100FeaturesTest.kt#L456) |
| `sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100SitePluginTest.kt` | [406](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100SitePluginTest.kt#L406)、[411](../sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100SitePluginTest.kt#L411) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt` | [229](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt#L229)、[379](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt#L379)、[501](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/ComicSitesUpgradeTest.kt#L501) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt` | [119](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L119)、[120](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L120)、[147](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L147)、[197](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L197)、[223](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L223)、[256](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L256)、[269](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L269)、[283](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L283)、[308](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L308)、[320](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L320)、[328](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L328)、[337](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L337)、[341](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L341)、[343](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L343)、[347](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L347)、[367](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L367)、[378](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L378)、[428](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L428)、[435](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L435)、[471](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L471)、[497](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L497)、[515](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L515)、[534](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L534)、[552](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L552)、[558](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L558)、[563](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L563)、[568](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L568)、[640](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L640)、[646](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L646)、[647](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L647)、[653](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhSitesPluginTest.kt#L653) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt` | [165](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L165)、[173](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L173)、[180](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L180)、[183](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L183)、[186](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L186)、[197](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L197)、[263](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L263)、[269](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L269)、[303](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L303)、[309](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L309)、[315](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L315)、[322](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L322)、[357](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L357)、[366](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L366)、[375](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L375)、[381](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L381)、[413](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L413)、[427](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L427)、[444](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L444)、[447](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/HitomiSitePluginTest.kt#L447) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt` | [541](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L541)、[553](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L553)、[564](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L564)、[646](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L646)、[775](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L775)、[883](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NewSerialComicSitesPluginTest.kt#L883) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt` | [83](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L83)、[91](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L91)、[97](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L97)、[121](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L121)、[127](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L127)、[183](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L183)、[221](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L221)、[234](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L234)、[237](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L237)、[256](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L256)、[262](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L262)、[318](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L318)、[330](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L330)、[340](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L340)、[346](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L346)、[351](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L351)、[366](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/NhentaiSitePluginTest.kt#L366) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/SerialComicSitesPluginTest.kt` | [446](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/SerialComicSitesPluginTest.kt#L446) |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt` | [107](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L107)、[119](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L119)、[123](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L123)、[127](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L127)、[130](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L130)、[141](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L141)、[150](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L150)、[154](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L154)、[244](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L244)、[254](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L254)、[262](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L262)、[268](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L268)、[289](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L289)、[305](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L305)、[311](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L311)、[380](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L380)、[419](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L419)、[442](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L442)、[453](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L453)、[466](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L466)、[496](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L496)、[539](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L539)、[544](../sites/comic/src/test/kotlin/com/raven/app/sites/comic/WnacgAndJmcomicPluginTest.kt#L544) |
| `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt` | [62](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt#L62)、[76](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt#L76)、[473](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt#L473)、[695](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GallerySitesPluginsTest.kt#L695) |
| `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PhotoPageAddressTest.kt` | [27](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PhotoPageAddressTest.kt#L27)、[38](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PhotoPageAddressTest.kt#L38)、[55](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PhotoPageAddressTest.kt#L55)、[60](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/PhotoPageAddressTest.kt#L60) |
| `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngineTest.kt` | [102](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/WordPressPhotoEngineTest.kt#L102) |
| `sites/video/src/test/kotlin/com/raven/app/sites/video/JavAndStreamVideoPluginsTest.kt` | [213](../sites/video/src/test/kotlin/com/raven/app/sites/video/JavAndStreamVideoPluginsTest.kt#L213) |
| `sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt` | [152](../sites/video/src/test/kotlin/com/raven/app/sites/video/R34vAndHanimeSitePluginTest.kt#L152) |
| `sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesModuleTest.kt` | [70](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesModuleTest.kt#L70)、[75](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesModuleTest.kt#L75) |
| `sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt` | [59](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L59)、[214](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L214)、[215](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L215)、[216](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L216)、[221](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L221)、[278](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L278)、[464](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L464)、[556](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L556)、[612](../sites/video/src/test/kotlin/com/raven/app/sites/video/VideoSitesUpgradesTest.kt#L612) |

</details>

<details>
<summary>主源码色值字面量 · 33 处</summary>

| 文件 | 行号 |
| --- | --- |
| `core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt` | [16](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L16)、[18](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L18)、[19](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L19)、[20](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L20)、[23](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L23)、[24](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L24)、[25](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L25)、[28](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L28)、[29](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L29)、[30](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L30)、[34](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L34)、[36](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L36)、[39](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L39)、[40](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L40)、[41](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L41)、[45](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L45)、[46](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L46)、[47](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L47)、[48](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L48)、[49](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L49)、[52](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L52)、[53](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L53)、[54](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L54)、[56](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L56)、[59](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L59)、[60](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L60)、[63](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L63)、[64](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L64)、[65](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L65)、[66](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L66)、[67](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L67)、[146](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L146)、[147](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt#L147) |

</details>

<details>
<summary>测试色值字面量 · 23 处</summary>

| 文件 | 行号 |
| --- | --- |
| `core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt` | [43](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L43)、[44](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L44)、[45](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L45)、[46](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L46)、[47](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L47)、[48](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L48)、[49](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L49)、[50](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L50)、[51](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L51)、[52](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L52)、[53](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L53)、[54](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L54)、[55](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L55)、[58](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L58)、[59](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L59)、[60](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L60)、[61](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L61)、[64](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L64)、[151](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L151)、[152](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L152)、[153](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L153)、[154](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L154)、[155](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt#L155) |

</details>

<details>
<summary>动态正则 · 11 处</summary>

| 文件 | 行号 |
| --- | --- |
| `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/JsExtractor.kt` | [66](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/JsExtractor.kt#L66) |
| `core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/RouPngProtocol.kt` | [25](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/RouPngProtocol.kt#L25) |
| `sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt` | [810](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L810)、[812](../sites/comic/src/main/kotlin/com/raven/app/sites/comic/WnacgSitePlugin.kt#L812) |
| `sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt` | [36](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L36)、[37](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L37)、[38](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L38)、[39](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L39)、[40](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L40)、[44](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CosersloveParser.kt#L44) |
| `sites/video/src/main/kotlin/com/raven/app/sites/video/R34vDirectoryParser.kt` | [37](../sites/video/src/main/kotlin/com/raven/app/sites/video/R34vDirectoryParser.kt#L37) |

</details>

<details>
<summary>主源码 OkHttpClient 构造 · 2 处</summary>

| 文件 | 行号 |
| --- | --- |
| `core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt` | [39](../core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt#L39) |
| `tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClient.kt` | [36](../tools/site-canary/src/main/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClient.kt#L36) |

</details>

<details>
<summary>测试 OkHttpClient 构造 · 62 处</summary>

| 文件 | 行号 |
| --- | --- |
| `app/src/androidTest/kotlin/com/raven/app/LanGalleryImportAndroidTest.kt` | [53](../app/src/androidTest/kotlin/com/raven/app/LanGalleryImportAndroidTest.kt#L53) |
| `app/src/androidTest/kotlin/com/raven/app/VideoDownloadQueueAndroidTest.kt` | [90](../app/src/androidTest/kotlin/com/raven/app/VideoDownloadQueueAndroidTest.kt#L90)、[156](../app/src/androidTest/kotlin/com/raven/app/VideoDownloadQueueAndroidTest.kt#L156) |
| `app/src/test/kotlin/com/raven/app/StartupUpdateCheckTest.kt` | [101](../app/src/test/kotlin/com/raven/app/StartupUpdateCheckTest.kt#L101)、[102](../app/src/test/kotlin/com/raven/app/StartupUpdateCheckTest.kt#L102) |
| `core/media/src/androidTest/kotlin/com/raven/app/core/media/cast/LanCastMediaOpenerAndroidTest.kt` | [118](../core/media/src/androidTest/kotlin/com/raven/app/core/media/cast/LanCastMediaOpenerAndroidTest.kt#L118)、[149](../core/media/src/androidTest/kotlin/com/raven/app/core/media/cast/LanCastMediaOpenerAndroidTest.kt#L149) |
| `core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt` | [191](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L191)、[437](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L437)、[567](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L567)、[663](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L663)、[704](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L704)、[792](../core/media/src/test/kotlin/com/raven/app/core/media/download/DownloadCoordinationTest.kt#L792) |
| `core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt` | [129](../core/media/src/test/kotlin/com/raven/app/core/media/download/GalleryOfflineStorageTest.kt#L129) |
| `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackControlsAndBoostTest.kt` | [197](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackControlsAndBoostTest.kt#L197) |
| `core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt` | [315](../core/media/src/test/kotlin/com/raven/app/core/media/playback/PlaybackCoreTest.kt#L315) |
| `core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderWave2CapabilitiesTest.kt` | [310](../core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderWave2CapabilitiesTest.kt#L310)、[389](../core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderWave2CapabilitiesTest.kt#L389)、[487](../core/media/src/test/kotlin/com/raven/app/core/media/reader/ReaderWave2CapabilitiesTest.kt#L487) |
| `core/network/src/test/kotlin/com/raven/app/core/network/ChallengePassthroughTest.kt` | [79](../core/network/src/test/kotlin/com/raven/app/core/network/ChallengePassthroughTest.kt#L79) |
| `core/network/src/test/kotlin/com/raven/app/core/network/FetchSiteHeadersTest.kt` | [105](../core/network/src/test/kotlin/com/raven/app/core/network/FetchSiteHeadersTest.kt#L105)、[109](../core/network/src/test/kotlin/com/raven/app/core/network/FetchSiteHeadersTest.kt#L109) |
| `core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt` | [18](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L18)、[226](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L226)、[273](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L273)、[343](../core/network/src/test/kotlin/com/raven/app/core/network/MediaRedirectCacheTest.kt#L343) |
| `core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt` | [93](../core/network/src/test/kotlin/com/raven/app/core/network/SessionCacheInvalidationBindingTest.kt#L93) |
| `feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt` | [283](../feature/reader/src/test/kotlin/com/raven/app/feature/reader/GalleryDetailViewModelTest.kt#L283) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/EhTagTranslationSyncerTest.kt` | [113](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/EhTagTranslationSyncerTest.kt#L113)、[171](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/EhTagTranslationSyncerTest.kt#L171)、[227](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/EhTagTranslationSyncerTest.kt#L227) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/FeedbackClientTest.kt` | [44](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/FeedbackClientTest.kt#L44)、[80](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/FeedbackClientTest.kt#L80) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt` | [100](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L100)、[175](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L175)、[253](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L253)、[254](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L254)、[305](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L305)、[306](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L306)、[347](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RavenUpdaterTest.kt#L347) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/RemoteMirrorConfigSyncerTest.kt` | [61](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/RemoteMirrorConfigSyncerTest.kt#L61) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsViewModelTest.kt` | [89](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/SettingsViewModelTest.kt#L89) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageHealthRepositoryTest.kt` | [253](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageHealthRepositoryTest.kt#L253)、[395](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/StorageHealthRepositoryTest.kt#L395) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/TagDictionaryViewModelTest.kt` | [78](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/TagDictionaryViewModelTest.kt#L78) |
| `feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt` | [61](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L61)、[107](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L107)、[190](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L190)、[265](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L265)、[299](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L299)、[331](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L331)、[365](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L365)、[411](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L411)、[440](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L440)、[478](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L478)、[509](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L509)、[529](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L529)、[559](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L559)、[799](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/WebDavSyncClientTest.kt#L799) |
| `tools/site-canary/src/test/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClientTest.kt` | [24](../tools/site-canary/src/test/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClientTest.kt#L24)、[63](../tools/site-canary/src/test/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClientTest.kt#L63)、[84](../tools/site-canary/src/test/kotlin/com/raven/app/tools/sitecanary/CanaryHttpClientTest.kt#L84) |

</details>

<details>
<summary>设备测试 Thread.sleep · 2 处</summary>

| 文件 | 行号 |
| --- | --- |
| `app/src/androidTest/kotlin/com/raven/app/BackgroundPlaybackAndroidTest.kt` | [83](../app/src/androidTest/kotlin/com/raven/app/BackgroundPlaybackAndroidTest.kt#L83) |
| `app/src/androidTest/kotlin/com/raven/app/LocalTestMedia.kt` | [43](../app/src/androidTest/kotlin/com/raven/app/LocalTestMedia.kt#L43) |

</details>

## 第 1 批执行记录

本批以 `1b17b2d` 为基准。上文行号与统计保留为阶段一快照，下表列出修复及回归涉及的全部 Kotlin 文件。

| 模块 | 变更文件 | 新增 / 删除行（含测试） | 回归通过数 |
|---|---|---:|---:|
| `:core:database` | [BackupMerger.kt](../core/database/src/main/kotlin/com/raven/app/core/database/domain/BackupMerger.kt) | +7 / −11 | 69 |
| `:core:designsystem` | [RavenColors.kt](../core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenColors.kt)、[RavenDesignTokensTest.kt](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignTokensTest.kt) | +6 / −2 | 100 |
| `:core:media` | [LanCastHttpProxy.kt](../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt)、[OfflineAutoCleanup.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/OfflineAutoCleanup.kt)、[VideoDownloadEngine.kt](../core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt)、[LocalMetadataReader.kt](../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalMetadataReader.kt)、[CleanupAndStorageFixesTest.kt](../core/media/src/test/kotlin/com/raven/app/core/media/download/CleanupAndStorageFixesTest.kt) | +43 / −9 | 121 |
| `:core:network` | [SiteCookieJar.kt](../core/network/src/main/kotlin/com/raven/app/core/network/SiteCookieJar.kt)、[SiteCookieJarTest.kt](../core/network/src/test/kotlin/com/raven/app/core/network/SiteCookieJarTest.kt) | +17 / −4 | 54 |
| `:core:security` | [BackupValidator.kt](../core/security/src/main/kotlin/com/raven/app/core/security/BackupValidator.kt) | +7 / −6 | 34 |
| `:feature:browse` | [SearchDiscoveryController.kt](../feature/browse/src/main/kotlin/com/raven/app/feature/browse/SearchDiscoveryController.kt) | +5 / −3 | 88 |
| `:feature:library` | [ImageFavoritesScreen.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/ImageFavoritesScreen.kt)、[SubscriptionSyncRunner.kt](../feature/library/src/main/kotlin/com/raven/app/feature/library/SubscriptionSyncRunner.kt)、[SubscriptionsViewModelTest.kt](../feature/library/src/test/kotlin/com/raven/app/feature/library/SubscriptionsViewModelTest.kt) | +34 / −5 | 66 |
| `:feature:player` | [PlayerCastController.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerCastController.kt)、[PlayerViewModel.kt](../feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerViewModel.kt)、[PlayerCollaboratorsTest.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerCollaboratorsTest.kt)、[PlayerTestFixtures.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerTestFixtures.kt)、[PlayerViewModelTest.kt](../feature/player/src/test/kotlin/com/raven/app/feature/player/PlayerViewModelTest.kt) | +56 / −6 | 64 |
| `:feature:reader` | [ReaderChapterPrefetcher.kt](../feature/reader/src/main/kotlin/com/raven/app/feature/reader/ReaderChapterPrefetcher.kt) | +3 / −2 | 77 |
| `:feature:settings` | [LanMediaTransfer.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanMediaTransfer.kt)、[LanSyncEngine.kt](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync/LanSyncEngine.kt)、[LanMediaResumeTest.kt](../feature/settings/src/test/kotlin/com/raven/app/feature/settings/LanMediaResumeTest.kt) | +23 / −9 | 71 |

- 585 个主源码文件中的空 `catch` 从 12 处降至 0 处。会话写入仅记录操作和异常类型；投屏停止失败会提示远端未确认；部分导出保留失败项；下载清理汇总失败数并继续处理其余项目。
- 主源码非空断言从 23 处降至 15 处。收紧了备份校验、合并、受信设备和媒体暂存路径的前置条件。其余断言在基准审查中未确认可达崩溃。两个主题颜色已改用同值命名 Token。
- 16 个主源码文件新增 69 行、删除 55 行；8 个测试文件新增 132 行、删除 2 行。本次没有新文件跨越 250 行阈值。
- 10 个模块的 `compileDebugKotlin`、`testDebugUnitTest` 均通过，共 744 项、零失败、零跳过。用例覆盖取消传播、部分失败与继续处理、投屏失败反馈、旧备份兼容和切换时进度写入失败。仓库静态红线检查通过；编译警告均位于本批未修改的源文件。
- 本批验证为本地 Debug 编译与单元回归。凭据旧记录迁移和网络诊断无目标时的占位地址留待第二批范围确认。

## 第 2 批执行记录

本批以 `ce87c2b` 为基准。公共能力和兼容修复涉及以下四个核心模块。

| 模块 | 变更文件 | 新增 / 删除行（含测试） | 回归通过数 |
|---|---|---:|---:|
| `:core:model` | [SiteModels.kt](../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt)、[SiteModelsTest.kt](../core/model/src/test/kotlin/com/raven/app/core/model/SiteModelsTest.kt) | +24 / −3 | 13 |
| `:core:site-spi` | [HtmlPageRequest.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/HtmlPageRequest.kt)、[HtmlUrlCleaner.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/HtmlUrlCleaner.kt)、[NumberedFeedPagination.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/NumberedFeedPagination.kt)、[SiteHttp.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttp.kt)、[SiteAdapterUtilitiesTest.kt](../core/site-spi/src/test/kotlin/com/raven/app/core/sitespi/SiteAdapterUtilitiesTest.kt) | +200 / −7 | 39 |
| `:core:security` | [SessionVault.kt](../core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt)、[SessionVaultMigrationTest.kt](../core/security/src/test/kotlin/com/raven/app/core/security/SessionVaultMigrationTest.kt) | +53 / −10 | 36 |
| `:core:network` | [BrowserHeaders.kt](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaders.kt)、[NetworkDiagnostics.kt](../core/network/src/main/kotlin/com/raven/app/core/network/NetworkDiagnostics.kt)、[NetworkDiagnosticsTargetTest.kt](../core/network/src/test/kotlin/com/raven/app/core/network/NetworkDiagnosticsTargetTest.kt) | +117 / −27 | 56 |

- 站点公共接口复用现有 HTTP 适配器、表单编码与 Cookie 格式化。查询参数保留顺序、重复键与空值，路径分段保留字面加号。数字分页支持保留已有查询和片段、使用长整型计算偏移，并在当前页被本地过滤为空时继续按服务端页数翻页。
- 页面请求支持站点自己的语言、User-Agent 和缓存设置。显式 Cookie 探针会清除调用方提供的各种大小写 Cookie 头，再使用指定凭据。各站点调用处的替换属于第 3 批。
- 凭据库从账户模型取得主键及历史别名。读取优先使用主记录，历史记录使用原所有者的关联数据解密，下次写入时归并到主键。回归覆盖双记录、所有者校验失败、登出清除、重登后拒绝旧代际写入，以及其他账户的隔离。
- 网络诊断快照和实时探测共用目标选择逻辑。无目标时主机和 HTTP 状态为空，保留真实网络状态，HTTP 请求和代理查询次数均为零。已指定的站点缺失时也遵守这一行为。快照只展示已有信息，HTTP 状态由实测产生。

通过 Gradle Wrapper 编译并运行 10 个模块的本地 JVM / Android Debug 单元回归。核心模块共 144 项，设置模块 71 项，站点模块 195 项（漫画 81、画廊 40、视频 51、音声 23），应用模块 65 项，合计 **475 项通过，零失败、零跳过**。仓库静态红线检查通过，另提示 15 个既有超长文件。

## 第 3 批执行记录

本批以 `d792214` 为基准，先运行图库与视频模块回归，再运行漫画与音声模块回归。最终一轮通过 Gradle Wrapper 联合编译并验证下列模块。

| 模块 | 变更或验证内容 | Kotlin 文件数 | 单元测试通过数 |
|---|---|---:|---:|
| `:core:site-spi` | 按站点选择路径加号的解码方式、候选 Cookie 请求头、以服务端偏移量分页 | 4 | 41 |
| `:sites:gallery` | 五站相关作品复用详情页 URL 规则，标准列表和目录复用数字分页 | 11 | 41 |
| `:sites:video` | 保留全部查询值，复用数字分页、页码参数和登录请求头，R34v 列表及目录共用缩略图 URL 选择 | 10 | 53 |
| `:sites:comic` | 有序 URL 参数、三站 HTML 请求、两站偏移分页及分站授权头 | 9 | 84 |
| `:sites:audio` | 音声分享链接按原顺序解码，重复参数取末值 | 2 | 24 |
| `:core:network` | 验证 HTTP 与凭据路由 | 0 | 56 |
| `:app` | 验证应用装配与既有调用 | 0 | 65 |

- 图库取重复查询键的首值，视频保留全部值，漫画保留有序键值对和空键，音声取末值。图库和视频路径中的字面 `+` 仍表示空格，漫画路径保留字面 `+` 和中间空段。编码斜杠 `%2F` 保留在同一段中。
- 五个图库继续使用各站的路径表达式、保留段和作品 ID 规则。相关作品与详情页共用 HTTPS 和主机校验，各自的标题、封面要求与自引用过滤继续生效。R34v 列表、头像和目录沿用相同的缩略图属性优先级。
- 三个漫画站的页面请求保留原语言、桌面 User-Agent、Referer 和缓存设置。拷贝漫画和热辣漫画各自校验固定 API 主机名单与会话代际。两个视频登录流程都保留空 Cookie 值，空集合省略 Cookie 头，R34v 延续原样发送已存键值的行为。
- 数字分页仍按服务端页数判断下一页，视频保留作者列表的备用路径。偏移分页保留服务端返回的偏移、总数，以及推荐和排行榜遇到空页停止的差异。达到 `Int.MAX_VALUE` 时终止翻页，避免下一页回绕为负数。

四个站点模块共 202 项测试，站点公共接口、网络和应用模块共 162 项，合计 **364 项通过，零失败、零跳过**，其中新增 9 项。验证使用本地固定样例与 JVM / Android Debug 单元测试。31 个生产 Kotlin 文件合计新增 269 行、删除 424 行，净减少 155 行。仓库静态红线检查通过，提示 15 个既有超长文件。本批没有文件新跨过 250 行。


## 第 4 批执行记录

### 重点入口与行为回归

以 `d6dc71a` 为本批起点。行为修复快照 `d75a9d1` 统一了 feed 的排序、页码、媒体类型和包含标签，修正桌面与片库搜索打开音声历史的目的地。Room v12 更新观看历史索引，并逐站保存收藏搜索首次成功的基线。旧多站记录根据已有收件和忽略记录恢复可证实的基线；其余站点首次成功时静默记录，避免把历史条目发成新通知。

| 模块 | 重点文件的物理行数，拆分前 → 拆分后 | 核对的行为 |
|---|---|---|
| app | RavenNavHost 924 → 73 | 31 个目的地、前进与返回、减少动效和私有内容路由 |
| 设置 | LanSyncScreen 1153 → 143，BackupRestoreScreen 1144 → 147，SettingsScreen 1095 → 76 | 重命名草稿与异步拉取、确认和取消、备份文档选择器重建 |
| 播放、阅读 | VideoPlayerScreen 1079 → 112，ReaderScreen 1024 → 81 | 本地视频自动播放、横竖屏、画中画继续推进；离线漫画翻页、工具栏与旋转保页码 |
| 浏览 | ExploreScreen 948 → 175，SearchScreen 894 → 220，HomeScreen 352 → 140 | 保留搜索排序、列表键与恢复位置；影院和瀑布流首页共用操作 |
| 片库 | FavoritesScreen 1026 → 196 | 列表和瀑布流共用操作、长按与选择；片库全文搜索按实际媒体类型打开内容 |

六个受影响模块已完成 Debug 编译。19 个模块的 JVM / Android Debug 单测共 1117 项，零失败、零跳过。Detekt、Android Lint 和 Debug APK 构建通过。四个模块共 20 个 Roborazzi 画面与原基线比对通过。API 34 模拟器上 25 项仪器测试通过，包括两条延迟快照路径、离线视频实际画中画、阅读器旋转、导航、锁屏与文档选择器。测试使用本地夹具。另有 7 项站点监测脚本单测通过。

### 其余页面与宿主

重点入口快照为 `9e9abb3`。后续拆分覆盖站点切换与目录、下载与本地媒体库、订阅编辑、站点登录、播放器控件与手势，以及阅读器和作品详情。Activity 继续持有窗口、权限与系统选择器的生命周期。站点排序仍按保存的完整列表写回，订阅弹窗在用户取消后清除上次保存错误。

以第 4 批开始前的 `d6dc71a` 和最终工作树做同口径对比。使用 Kotlin 2.3.21 语法树扫描六个模块的生产 Kotlin 源码，UI 文件统计包含直接声明 `@Composable` 函数或调用 `setContent` 的文件。物理行包含注释和空行，函数从 `@Composable` 的起始行计到声明结束行。

| 模块 | 超过 250 行的 UI 文件，前 → 后 | 超过 80 行的 Composable，前 → 后 | 最终检查的 UI 文件 / 函数 |
|---|---:|---:|---:|
| app | 5 → 0 | 6 → 0 | 18 / 32 |
| 浏览 | 19 → 0 | 34 → 0 | 93 / 212 |
| 片库 | 25 → 0 | 62 → 0 | 125 / 261 |
| 播放 | 14 → 0 | 29 → 0 | 91 / 161 |
| 阅读 | 11 → 0 | 22 → 0 | 93 / 150 |
| 设置 | 14 → 0 | 26 → 0 | 83 / 153 |
| **合计** | **88 → 0** | **179 → 0** | **503 / 969** |

`LocalLibraryScreen.kt` 从 975 行降至 104 行，`SiteSwitcherSheet.kt` 从 967 行降至 114 行，`DownloadsScreen.kt` 从 969 行降至 94 行。`MainActivity.kt` 从 711 行降至 227 行，`PlayerActivity.kt` 从 702 行降至 235 行，`SiteAuthActivity.kt` 从 853 行降至 96 行。

六个模块的生产 Kotlin 总行数从 99,434 增至 112,280，净增 12,846 行。其中新增 5,464 行导入、473 行包声明、1,131 行空行，其余净增 5,778 行。按批次查看完整文件清单可运行 `git diff --name-status d6dc71a HEAD`。仓库千行红线基线从 15 个文件降至 5 个，余下的是下载、播放器、阅读器、备份恢复和设置的业务 ViewModel。共享设计系统及其他模块的体积清单仍见阶段一附录。

### 最终回归

| 检查 | 结果 |
|---|---|
| 编译与静态检查 | Gradle Wrapper 构建 Debug 应用和测试包通过。Detekt、Android Lint、仓库红线与文档基线检查通过。 |
| 单元回归 | 19 个模块的 JUnit XML 合计 1,117 项，失败、错误、跳过均为 0。站点监测工具的 7 项 Python 单测全部通过。 |
| 截图对比 | 浏览、片库、播放器、阅读器的 20 张 Roborazzi 截图全部通过，沿用原基线。 |
| API 34 设备回归 | 应用 32 项、数据库 15 项、媒体 3 项，合计 50 项全部通过。覆盖隐藏置顶站点排序、实际画中画与旋转续播、锁屏播放 1 分钟、阅读进度与系统文档选择器。 |

数据库仪器测试最初因测试配置漏列 `11→12` 迁移而失败。补齐迁移清单后，旧库 v1–v9 的升级测试全部通过。新增的 v10、v11 用例通过生产构建入口打开旧库，核实已有单站收藏搜索保留基线，多站收藏搜索保留逐站确认语义。
