# 前端三阶段整改 · 首批集成交叉验收

本轮代码快照为 `a36b37d3`，本地分支为 `ywclgl258/ui-remediation-integration`。应用编译和四个模块的 372 项单测通过。集成红线仍有两处失败，设备视觉与交互验收待补。

## 基线与交付边界

| 对象 | 已核对的 Git 证据 |
| --- | --- |
| 评审基线 | Orca 条目 12 v9 的 e67 附件 `raven-frontend-audit-ddcf7907.html`。以下 28 行依照附件顺序编号。由 `ddcf7907` 至本轮拉取的 `origin/main` 仅变更 `BrowsePositionAndroidTest.kt`，生产代码一致。 |
| 远端主线 | `git fetch origin main` 后为 `cac894fef55b31b57d27bacafd953f6fcb3e0b3b`，也是两批交付的共同祖先。条目 13 v5 的视觉刷新 `7c8151d1` 已在此历史内，主线领先 43 个提交。此次合并相对主线的 `RavenSegmentedTabs.kt` 和启动图标均无差异。 |
| 共享设计 | 2 个独有提交，交付 `1ad1085252eb789ba1a5b357e4fe6f2cf607ab3f`，合并提交 `652fbe3c`。净改 30 个文件，涉及 designsystem、红线脚本及基线。 |
| app / library / settings 初版 | 4 个独有提交，交付 `22e0e52b0fb1470ff32a6455f42b6e83147cc524`，合并提交 `a36b37d3`。净改 70 个文件。两个交付范围无交集，逐范围比对集成树与交付树完全一致。 |
| 首批净差异 | 相对远端主线共 100 个文件，+3544 / −1373 行。两次合并均无冲突。`feature/browse`、`feature/player`、`feature/reader` 生产源码与主线一致。 |

## 条目 12 · 28 项

“已接入”表示在本快照能从实际页面追到改动。“部分”列出同一评审项尚缺的调用点或范围。“待交付”表示目标页面仍走原实现。设备效果须以对应交互复验为准。

| 编号 | 原评审问题 | 本批接入证据 | 下一次验收 |
| --- | --- | --- | --- |
| P0-1 | 发现结果页叠加 4–5 层顶栏 | 待交付。浏览模块的 `ExploreDestination / ExploreLanding / ExploreToolbar` 无净改。 | 浏览组交付后，从发现进入作品结果，数结果顶栏及重置、刷新入口，核对首屏留给作品的高度。 |
| P0-2 | 视频底栏窄屏折行、横屏全屏键偏左 | 待交付。`PlayerTimelineActions` 仍用 `FlowRow`。 | 消费端在 360dp、长时长、开启 A-B 以及横屏组合下核对单行和全屏键右锚点。 |
| P0-3 | 全局 Snackbar 样式分裂，2 处 Toast | 部分。共享 `RavenSnackbarHost` 已提供，历史和设置页面转用本地暗色包装。app 与 feature 中仍有 9 个 M3 Host 调用点，归档下载失败仍有 2 个 Toast。 | 主程、浏览和消费端接入共享 Host，复验重试、撤销、关闭、底部避让和读屏，重跑红线。 |
| P0-4 | 鸦巢跨顶级 Tab 重置子 Tab | 已接入。`LibraryHubScreen` 对空初始 Tab 保留 VM 选择，对显式请求保存消费标记。 | 除跨 Tab 往返外，重建进程后核对“下载”标题和内容一致；见下方恢复风险。 |
| P0-5 | 非顶层下载、收藏、参数搜索缺返回 | 部分。`LibraryDestinations / BrowseDestinations → LibraryHubTopBar` 已接子页标题和返回回调。参数化搜索仍走原 `SearchModeHeader`。 | 分别从子入口和底栏进入，核对返回箭头、目标页及纯顶层的外壳。 |
| P0-6 | 阅读器露出迷你音频栏和无痕条 | 已接入。`RavenShellScaffold` 以 Reader 路由同时控制 `AudioMiniBar.visible` 与 Scaffold 的 `isIncognito`。 | 播放音频且开启无痕时进入、退出阅读器，检查画布占用及常驻栏恢复。 |
| P0-7 | 32/36dp 覆盖缩小 48dp 按钮 | 部分。共享按钮在 caller modifier 外设热区。`BrowseFeedback`、`PlayerDetailSections`、`ReaderQueueSheets` 三处固定小尺寸仍在基线中。 | 三处清理后测可点击语义边界和相邻目标，削减相应旧命中。 |
| P0-8 | 智能片单排除标签红底红字 | 已接入。`SmartShelfTriStateTagPill` 排除态用 `errorFill / inkPrimary`，外层至少 48dp，保留排除符号及删除线。 | 深浅主题检查三态切换、字色与可点范围；主程接共享胶囊后复验。 |
| P0-9 | 阅读器本地缩略图和进度预览绕过 Boss Key | 部分。`RavenSafeCoverBox / ravenSafeCoverOverlay` 可用；`ReaderThumbnailCell:156`、`ReaderScrubPreview:178` 仍直接绘制 Bitmap。 | 消费端接入后比对本地缓存与远端图，按 API 24–30 遮罩、31+ 模糊各验一次，含开关切换。 |
| P1-1 | 下载封面两键占宽、撞徽章 | 部分。`DownloadPosterActions` 已完成态仅保留更多；30dp 视觉圆、48dp 热区、7dp 角距与底部渐变已接入。未完成态仍有两个目标。 | 360dp 双列分别检查保留徽章、进度条、暂停/重试和菜单的有效热区，尤其是 16:9 卡片。 |
| P1-2 | 14 处紧凑胶囊热区不足 | 部分。共享 `RavenCompactActionPill / RavenCompactTagPill` 已提供，浏览及消费端目标调用未迁入本批。 | 对照下方原审计点位逐项验证 48dp 语义边界、图标与大字布局。 |
| P1-3 | 音声与首页顶栏挤压标题 | 待交付。`AudioWorkChrome / PlayerHeaderBar / HomeCinema` 保留主线实现。 | 360dp 同时开启队列、下载等条件时检查标题、常用操作及“更多”可达性。 |
| P1-4 | 发现层级倒置、空兴趣抢首屏、视口锁、搜索切站污染首页 | 部分。`BrowseDestinations` 已给 Library 传 `rememberBrowseViewport`，Explore 尚未传。发现层级及搜索站点状态待浏览组。 | 无兴趣时先见媒体与站点；搜索切站返回首页应保持原站；Explore/Library 返回时核对滚动位置。 |
| P1-5 | 大屏侧栏重按无法回根，双栏以全窗宽判定 | 部分。`planTopDestinationSelection` 区分回根/换页/重选；`RavenListDetailLayout` 测量内容约束。推荐模式隐藏左栏待浏览组。 | 在 600/840/1200dp 和 Rail/Drawer 下，从参数化子页点当前 Tab，核对回栈和推荐页可用宽度。 |
| P1-6 | 鸦巢多选缺入口、回顶遮挡、返回未退出 | 已接入。嵌入下载有批量入口，下载、收藏、历史均接 `BackHandler`；列表/瀑布流按选择态隐回顶；历史使用 `RavenFloatingToolbar`。 | 逐页切换列表与瀑布流，验证首次返回清选择，第二次按正常路径返回，批量操作可点。 |
| P1-7 | 视频返回误解锁，RTL 阅读器滑杆方向 | 待交付。`PlayerNavigationControls` 仍在返回时清锁，`ReaderPageSlider` 与页码列未变。 | 锁屏侧滑只提示解锁；RTL 核对首尾、拖动和长页码列宽。 |
| P1-8 | 漫画缺分享/站外和简介折叠，视频同作搜索重复 | 待交付。`GalleryHeroSharing / GalleryWorkItems / PlayerDetailMetadataSection / PlayerDetailActions` 均在原路径。 | 核查两种外部动作、三行简介展开、视频同作入口唯一、窄屏后半段动作有提示。 |
| P1-9 | 磨砂丢语义边框，3 处亮红徽章对比不足 | 部分。`resolveOpticalBorderStops` 保留显式边色，`LibraryMetricBadge` 已换 `crimsonFill`；阅读器两处页码徽章待交付。 | 核对图库/队列/投屏/缩放的强调边，图库预览和缩略图徽章在深浅主题下达 AA。 |
| P1-10 | 路由偏离 Harmony，减动效按压形变 | 部分。`ravenSquashPress` 减动效归 1f。app 本地 `routeFadeSpec` 已用 Harmony，仍引用 Chip 时长，共享 `routeFadeEnter/Exit` 待主程替换。 | 保留 push 旧页至切换结束、顶层切换/减动效无转场的现有契约。 |
| P1-11 | 音声下载进度条绕过统一动效 | 待交付。`AudioWorkDownloadSheet` 两处 M3 进度条留在设计组清点的旧命中内。 | 确定和不确定进度均改用 Raven 控件；核对减动效、帧率门控及两处文字样式。 |
| P1-12 | 三个 PIN 弹窗缺防截屏 | 部分。主 PIN、访客 PIN、关闭锁屏校验已在宿主与 Sheet 内容内调用本地保护；共享 `RavenBottomSheet(secure = true)` 尚待业务迁移。 | 分别核对手机底部 Sheet 与宽屏面板窗口 FLAG_SECURE，关闭后恢复既有全局设置。 |
| P2-1 | 25+ 处业务动画时长和缓动分散 | 部分。共享 `overlayFade*`、`sectionExpand*`、`chipColorTween` 已发布；库与设置仍各有折叠适配器。 | 逐批对照播放器/阅读器覆盖层、发现筛选、库与设置折叠调用；核对减动效和进出场。 |
| P2-2 | 12 处数字字阶失配及约 10 处动态数字漏等宽 | 部分。`RavenTypographyPresets`、角标字阶、库与设置若干计数、迁移进度行截断已落地。`ReaderStatusBar / ReaderScrubPreview / PlayerMiniControlPill` 等待接入。 | 逐处核对 11sp/14sp 的成对行高、队列/章节数字及窄屏大字溢出。 |
| P2-3 | 猜你喜欢固定三列，收藏底部 48dp 空洞 | 部分。`FavoriteWaterfallCards` 改角标菜单，非视频传站点 badge；`ExploreRecommendations` 仍是主线。 | 混合媒体、窄宽屏及收藏多选下核对瀑布流、元数据和角标操作。 |
| P2-4 | 骨架/横滑边距、片单重复及卡高、底栏重按回顶 | 部分。鸦巢过滤内建稍后观看项，新增卡改 88dp；app 重选事件目前只传 Library，库列表/网格已订阅。 | 核对首页骨架、漫画货架单层边距、片单同排高度；其余顶级页面的回顶接线逐页确认。 |
| P2-5 | 设置搜索/隐私排序、2/3 线程选项、搜索呼出、条漫缩放 | 部分。`SettingsPageLayout / SettingsSearchCatalog` 支持分组筛选，隐私前移，线程改 Chip，`SiteAuthContent` 调整边距。搜索轻上滑呼出、条漫双击锚点待交付。 | 窄/宽设置搜索含空结果，登录页状态栏及键盘；长搜索列表和条漫放大后的滚动、锚点。 |
| P2-6 | 降透明态仍绘环境光与星尘 | 已接入。`RavenAmbientBackdrop` 关闭两种渲染；`ravenFrostedBackdropLayer` 已说明兼容参数 `blurRadius` 的实际含义。 | 现场切换降低透明度，检查背景与 Hero 一致，返回时按设置恢复。 |
| P2-7 | 3 处圆角硬编码及红线漏检 | 部分。库统计圆角已处理，`ReaderScrubPreview` 仍有 8dp。脚本新增交互控件、M3 表面、SnackbarHost、静态颜色、按钮尺寸五组计数门禁；本批出现 2 个新命中。 | 核对原报告提及的裸字号/圆角仍需人工复核。迁移后删已清偿旧额度并复跑脚本。 |

P1-2 原报告将问题汇总为 14 处，详细列表按控件族描述。浏览组核对 `SearchTrendingSections` 和 `SearchResultChrome`。消费端核对 `PlayerOverlayNotices` 断开、`AudioWorkTags` 标签与展开、`GalleryHeroMetadata` 作者、`AudioWorkControls` 四个底控、`PlayerTagChip`、`PlayerDetailMetadataSection` 作者、`GalleryHeroButtons`、`PlayerViewportControls` 重置、`PlayerTabletopDeck` 快捷键、`PlayerLockControls` 解锁及 `PlayerTabletopBookmarks` 书签行。

## 条目 13 · 5 项视觉修补

| 编号 | 原评审问题 | 本批接入证据 | 下一次验收 |
| --- | --- | --- | --- |
| V-1 | SearchActive 辨识度 | 已接入。`RavenTopNavigationGlyphs` 为激活态填充镜面，`RavenAdaptiveNavigation` 的 Search 映射实际使用该字形。 | 检查选中/未选中形态、过渡和降透明模式。 |
| V-2 | Hero 轮播切页闪红 | 已接入。`CinemaHero` 调用的 `rememberRavenCoverTint` 以站点与作用域保留上次采样，切换非空 URL 后等新采样。 | 在同站冷缓存连续切页、空封面、失败、切站及 Boss Key 下比对颜色。 |
| V-3 | 播放倍速胶囊 1.25x 对比度约 4.42:1 | 部分。共享胶囊配色有 AA 单测，实际 `PlayerMiniControlPill` 仍使用亮红字叠暗红底。 | 消费端在实际背景上测高亮状态文字对比度至少 4.5:1，同时检查画质胶囊。 |
| V-4 | 播放中心键双圈 | 待交付。`PlayerOverlayChrome` 仍叠加 `RavenFrostedBox` 与 `playerPlayButtonRim`。 | 消费端合入后核对播放/暂停、磨砂和降透明四种组合。 |
| V-5 | 降透明态底栏丢失品牌锚点 | 已接入。`RavenAdaptiveNavigation` 选中态传绯红边色，底栏/侧栏由图标槽、Drawer 由 item 绘制。 | 三种导航形态分别检查选中项、普通项及对比。 |

条目 13 的 Sprint 3 前置也已核对。`RavenMotion.kt` 拆分后 161 行，几何和转场分别位于 `RavenMotionGeometry.kt` 与 `RavenMotionTransitions.kt`。旧下划线计算已删除，基线中旧的两个分段栏长度额度已移除。

## 验证结果与交接

| 检查 | 对象和结果 |
| --- | --- |
| 生产编译与单测 | 仓库 Wrapper 经 gradle-run 运行 `:app:compileDebugKotlin` 及四模块 `testDebugUnitTest`，退出 0。JUnit XML 汇总为 app 73、designsystem 114、library 79、settings 106，零失败、错误、跳过。 |
| 仪器测试源兼容 | `:app:compileDebugAndroidTestKotlin` 退出 0。本轮未运行设备测试。 |
| 红线对照 | 从 Git 对象导出的主线 `cac894fe` 与共享设计 `1ad10852` 分别运行各自的 `scripts/check-redlines.ps1`，均通过。集成树退出 1，只有 `LibrarySnackbarHost.kt:40` 和 `SettingsSnackbarHost.kt:40` 各命中 1 次 `bare-snackbar-host`，允许值均为 0。下一批应由主程接共享 Host 消除命中，保留现有门槛。 |
| 新旧尺寸债 | 门禁扫描 `src/main`。另查测试源码，新增 `RavenUnifiedSprintContractTest.kt` 256 行，`RavenAgslAndBlurTest.kt` 从 309 增至 322 行，`LibraryHubViewModelTest.kt` 从 308 增至 336 行；按仓库 250 行规则需设计组与库组拆分。 |
| Git 校验 | 两个交付 SHA 均为集成 HEAD 的祖先，`git diff --check cac894fe a36b37d3` 通过。 |

**主程优先核查进程恢复。** `LibraryHubScreen.kt:127` 用 `rememberSaveable` 保存“显式初始请求已消费”；`LibraryHubViewModel.kt:52` 的选中 Tab 仅在内存中，初始值为 SHELVES。系统杀进程再恢复导航栈时，两者可能分别恢复为“已消费”和“收藏与片单”，使下载页保留原标题而展示错误分栏。现有测试覆盖空参数与普通切页，缺少此组合。复验时从子入口打开下载，退到后台并重建进程，恢复任务后同时断言标题与内容，并确认普通跨 Tab 往返继续保留用户选择。

**下一批交叉接口。** 用共享 Snackbar 时，app 仍需保留 `collectHostNotices` 的消息替换与回调，库需保留撤销，浏览需保留重试，并在 Scaffold 已消费边距时核对 `applySafeDrawingInsets / bottomClearance`。在 `BrowseDestinations` 汇合搜索返回、Explore 视口锁和顶级重选事件时，保留 Library 已有的返回、标题及事件作用域。PIN 迁移须验证既有全局防截屏标志在关闭弹窗后仍有效。播放与阅读组的 UI 交付以及项目助理独立设备验收计入后续批次。
