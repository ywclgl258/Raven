# 前端三阶段整改 · 集成交叉验收

本地分支为 `ywclgl258/ui-remediation-integration`。第三批在导航候选 `35f5efbd` 合入消费端初版 `4a3af57b`。33 项中有 16 项已接入、16 项部分接入、1 项待交付。项目助理已在浏览组 SHA 上完成事项 15 e106 的独立验收，集成候选另有跨模块导航实测。

## 基线与交付边界

| 对象 | 已核对的 Git 证据 |
| --- | --- |
| 评审基线 | Orca 条目 12 v9 的 e67 附件 `raven-frontend-audit-ddcf7907.html`。以下 28 行依照附件顺序编号。由 `ddcf7907` 至本轮拉取的 `origin/main` 仅变更 `BrowsePositionAndroidTest.kt`，生产代码一致。 |
| 远端主线 | `git fetch origin main` 后为 `cac894fef55b31b57d27bacafd953f6fcb3e0b3b`，也是两批交付的共同祖先。条目 13 v5 的视觉刷新 `7c8151d1` 已在此历史内，主线领先 43 个提交。此次合并相对主线的 `RavenSegmentedTabs.kt` 和启动图标均无差异。 |
| 共享设计 | 2 个独有提交，交付 `1ad1085252eb789ba1a5b357e4fe6f2cf607ab3f`，合并提交 `652fbe3c`。净改 30 个文件，涉及 designsystem、红线脚本及基线。 |
| app / library / settings 初版 | 4 个独有提交，交付 `22e0e52b0fb1470ff32a6455f42b6e83147cc524`，合并提交 `a36b37d3`。净改 70 个文件。两个交付范围无交集，逐范围比对集成树与交付树完全一致。 |
| 首批净差异 | 相对远端主线共 100 个文件，+3544 / −1373 行。两次合并均无冲突。`feature/browse`、`feature/player`、`feature/reader` 生产源码与主线一致。 |
| 浏览交付 | 以共享设计为父提交的单一 SHA `68121d04ab91dec1ddde445167da18a0d9f43041`，合并提交 `a87f793f`。浏览组已在 Explore 的真实路由接好视口；集成层复用该调用。 |
| app 导航与重选 | 代码候选 `595a1e6252264ac3f14288b9a203d98cdd141a05`。相对浏览交付，浏览模块的净差异仅涉及 8 个界面文件的重选订阅和列表状态传递。首页/搜索分页、兴趣、站点切换的数据层保持浏览交付版本。 |
| 消费端初版 | `4a3af57bb92dd2cb549aab0866d46741fcab9bb7` 基于 `cac894fe`，本地合并为 `0bcefd63d0ee2e4a84d6b877748093284b3586ec`。本批只引入 player/reader 的 20 个文件，两模块源码与交付树一致。 |

## 条目 12 · 28 项

“已接入”表示在本快照能从实际页面追到改动。“部分”列出同一评审项尚缺的调用点或范围。“待交付”表示目标页面仍走原实现。设备效果须以对应交互复验为准。

| 编号 | 原评审问题 | 本批接入证据 | 下一次验收 |
| --- | --- | --- | --- |
| P0-1 | 发现结果页叠加 4–5 层顶栏 | 已接入。发现结果隐藏外层分段并合并顶栏。事项 15 e106 在 360dp 包子国漫实测首卡 659→411px，腾出 124dp。 | 独立验收已覆盖唯一重置、筛选清除和失败页脚三次详情往返；集成候选另跑系统及顶栏返回，见下表。 |
| P0-2 | 视频底栏窄屏折行、横屏全屏键偏左 | 部分。时间轴由 FlowRow 改为单行 Row。360dp 长时长 + A-B 下，全屏键缩到 14dp 宽；800dp 横屏退出键离屏幕右边 416dp。 | 消费组修正右侧保留空间与锚点后按第三批同条件复测。 |
| P0-3 | 全局 Snackbar 样式分裂，2 处 Toast | 部分。浏览首页和刷新已用共享 Host；app、库/设置临时包装以及播放/阅读 Host 和归档下载 Toast 仍在。 | 其余组迁移后测重试、撤销、关闭和底部避让，并清理旧门槛。 |
| P0-4 | 鸦巢跨顶级 Tab 重置子 Tab | 已接入。`LibraryHubScreen` 对空初始 Tab 保留 VM 选择，对显式请求保存消费标记。 | 除跨 Tab 往返外，重建进程后核对“下载”标题和内容一致；见下方恢复风险。 |
| P0-5 | 非顶层下载、收藏、参数搜索缺返回 | 已接入。库各子入口已传返回及标题。Search 依据路由参数判定层级，子页传 `browseNavigator::navigateBack`，纯顶层隐藏箭头；空站点分支沿用同一回调。 | 360dp、840dp 从首页发起站内搜索，系统与顶栏返回均保留位置；两种宽度也覆盖详情跨站搜同作和顶级搜索。840dp 另点侧栏回到首页末行。 |
| P0-6 | 阅读器露出迷你音频栏和无痕条 | 已接入。`RavenShellScaffold` 以 Reader 路由同时控制 `AudioMiniBar.visible` 与 Scaffold 的 `isIncognito`。 | 播放音频且开启无痕时进入、退出阅读器，检查画布占用及常驻栏恢复。 |
| P0-7 | 32/36dp 覆盖缩小 48dp 按钮 | 部分。共享热区与浏览 `BrowseFeedback` 已接入。播放器详情与阅读器队列仍有两处固定 32dp 调用。 | 消费端迁入后核对三处实际可点击语义边界并收紧门槛。 |
| P0-8 | 智能片单排除标签红底红字 | 已接入。`SmartShelfTriStateTagPill` 排除态用 `errorFill / inkPrimary`，外层至少 48dp，保留排除符号及删除线。 | 深浅主题检查三态切换、字色与可点范围；主程接共享胶囊后复验。 |
| P0-9 | 阅读器本地缩略图和进度预览绕过 Boss Key | 部分。缩略图和拖动预览都已读取安全封面状态并限制本地位图绘制。有地址的缩略图走 RavenImage；纯位图走占位或留空。 | API 34 本地漫画缩略图与进度预览均已实测开/关，原图可见性随之切换。仅位图的统一遮罩外观及 API 24–30 设备效果待验。 |
| P1-1 | 下载封面两键占宽、撞徽章 | 部分。`DownloadPosterActions` 已完成态仅保留更多；30dp 视觉圆、48dp 热区、7dp 角距与底部渐变已接入。未完成态仍有两个目标。 | 360dp 双列分别检查保留徽章、进度条、暂停/重试和菜单的有效热区，尤其是 16:9 卡片。 |
| P1-2 | 14 处紧凑胶囊热区不足 | 部分。浏览热门标签和跨站分页使用共享胶囊，音声列表等操作已有调整；播放器与阅读器仍有历史紧凑控件。 | 消费组按下方原评审点位迁移并复测 48dp 热区及大字布局。 |
| P1-3 | 音声与首页顶栏挤压标题 | 部分。音声顶栏仅保留返回与收藏，片单、停止播放、下载和队列移至内容区，首页已缩至三个常驻操作。播放器 PlayerHeaderActions 仍按状态叠加队列、定时与 PiP 等操作。 | 检查播放顶栏在 360dp 下长标题与多操作同时出现的可达性。 |
| P1-4 | 发现层级倒置、空兴趣抢首屏、视口锁、搜索切站污染首页 | 已接入。Explore 与 Library 同用 `rememberBrowseViewport`；发现页先选媒体，空兴趣后置；搜索站点改为当前搜索会话。 | 事项 15 e106 已验发现切站与首页隔离、兴趣开关和重启清除。浏览组有搜索切站证据；集成候选已复验发现失败页脚两种返回。 |
| P1-5 | 大屏侧栏重按无法回根，双栏以全窗宽判定 | 已接入。app 按当前根/子页选择回根或重选，双栏以内容宽度判定；推荐独占内容区。浏览组记录 840/1200dp 单/双栏。 | 独立 QA 核对侧栏从实际参数子页回根，及根页重选回顶。 |
| P1-6 | 鸦巢多选缺入口、回顶遮挡、返回未退出 | 已接入。嵌入下载有批量入口，下载、收藏、历史均接 `BackHandler`；列表/瀑布流按选择态隐回顶；历史使用 `RavenFloatingToolbar`。 | 逐页切换列表与瀑布流，验证首次返回清选择，第二次按正常路径返回，批量操作可点。 |
| P1-7 | 视频返回误解锁，RTL 阅读器滑杆方向 | 部分。视频锁定时返回保持锁定，但该分支为空操作，不主动唤起解锁提示；阅读进度新增 isRtl 参数和自适应页码宽度，滑杆没有消费 isRtl。 | API 34 RTL 漫画的右端实测选到末页、左端选到首页。消费组修正方向并复验锁定提示。 |
| P1-8 | 漫画缺分享/站外和简介折叠，视频同作搜索重复 | 部分。视频详情移除重复的跨站同作操作，漫画详情新增浏览器入口和三行简介。GalleryShareActions 仅有下载、CBZ、同作、浏览器；缺系统分享。 | GalleryWorkItems 按字符数 >90 提供展开入口，四行短简介会被截断且无法展开。检查本地作品浏览器按钮。 |
| P1-9 | 磨砂丢语义边框，3 处亮红徽章对比不足 | 部分。共享边框与库角标已接入，GalleryPreviewPageTile 和 ReaderThumbBadges 的当前页仍用 crimson 底，未换共享高对比色。 | 消费端复验两处真实徽章的深浅主题对比度。 |
| P1-10 | 路由偏离 Harmony，减动效按压形变 | 部分。`ravenSquashPress` 减动效归 1f。app 本地 `routeFadeSpec` 已用 Harmony，仍引用 Chip 时长，共享 `routeFadeEnter/Exit` 待主程替换。 | 保留 push 旧页至切换结束、顶层切换/减动效无转场的现有契约。 |
| P1-11 | 音声下载进度条绕过统一动效 | 待交付。`AudioWorkDownloadSheet` 两处 M3 进度条留在设计组清点的旧命中内。 | 确定和不确定进度均改用 Raven 控件；核对减动效、帧率门控及两处文字样式。 |
| P1-12 | 三个 PIN 弹窗缺防截屏 | 部分。主 PIN、访客 PIN、关闭锁屏校验已在宿主与 Sheet 内容内调用本地保护；共享 `RavenBottomSheet(secure = true)` 尚待业务迁移。 | 分别核对手机底部 Sheet 与宽屏面板窗口 FLAG_SECURE，关闭后恢复既有全局设置。 |
| P2-1 | 25+ 处业务动画时长和缓动分散 | 部分。浏览筛选、摘要、搜索条件与置顶列表接共享折叠转场；库、设置的临时适配与消费端覆盖层仍待收口。 | 对照剩余调用复核减动效与进出场时长。 |
| P2-2 | 12 处数字字阶失配及约 10 处动态数字漏等宽 | 部分。浏览、库、设置及共享角标已有等宽处理，音声计数和阅读缩略图已调整部分数字样式。PlayerTimelineActions 仍以 12sp 覆盖数字样式。 | 按原清单核对剩余字号行高、动态计数和大字号截断。 |
| P2-3 | 猜你喜欢固定三列，收藏底部 48dp 空洞 | 已接入。推荐按内容宽度自适应 2–5 列，保留封面比例；库收藏已换角标菜单和站点 badge。 | 复用推荐列数、点击和 200% 字号基准；独立 QA 核对收藏多选。 |
| P2-4 | 骨架/横滑边距、片单重复及卡高、底栏重按回顶 | 已接入。首页骨架、漫画货架边距和片单卡已改；根重选分发到 Home、Explore、Search、Library、Profile 各自的当前列表。 | 集成设备已验首页、搜索、发现、下载列表及瀑布流重选，跨 Tab 保留首页末行。Profile 和影院模板的重选有源码接线，设备尚未逐模板操作。 |
| P2-5 | 设置搜索/隐私排序、2/3 线程选项、搜索呼出、条漫缩放 | 已接入。设置分组搜索、隐私排序、线程 Chip、登录页边距和搜索编辑已落地；StripReaderFrame 打开双击锚定，手势路径将触点传给缩放坐标计算。 | 条漫缩放的边缘触点、窄宽屏设置及登录键盘纳入最终设备复验。 |
| P2-6 | 降透明态仍绘环境光与星尘 | 已接入。`RavenAmbientBackdrop` 关闭两种渲染；`ravenFrostedBackdropLayer` 已说明兼容参数 `blurRadius` 的实际含义。 | 现场切换降低透明度，检查背景与 Hero 一致，返回时按设置恢复。 |
| P2-7 | 3 处圆角硬编码及红线漏检 | 部分。库统计圆角已处理，ReaderScrubPreview 仍用 8dp 圆角。脚本新增五组计数门禁，第三批另触发三处体积限制。 | 按第三批红线输出拆分文件及 Composable，核对剩余裸字号和圆角。 |

P1-2 原报告将问题汇总为 14 处，详细列表按控件族描述。浏览组核对 `SearchTrendingSections` 和 `SearchResultChrome`。消费端核对 `PlayerOverlayNotices` 断开、`AudioWorkTags` 标签与展开、`GalleryHeroMetadata` 作者、`AudioWorkControls` 四个底控、`PlayerTagChip`、`PlayerDetailMetadataSection` 作者、`GalleryHeroButtons`、`PlayerViewportControls` 重置、`PlayerTabletopDeck` 快捷键、`PlayerLockControls` 解锁及 `PlayerTabletopBookmarks` 书签行。

## 条目 13 · 5 项视觉修补

| 编号 | 原评审问题 | 本批接入证据 | 下一次验收 |
| --- | --- | --- | --- |
| V-1 | SearchActive 辨识度 | 已接入。`RavenTopNavigationGlyphs` 为激活态填充镜面，`RavenAdaptiveNavigation` 的 Search 映射实际使用该字形。 | 检查选中/未选中形态、过渡和降透明模式。 |
| V-2 | Hero 轮播切页闪红 | 已接入。`CinemaHero` 消费端与 `rememberRavenCoverTint` 共同保留同站采样；换站或无有效封面按新页面画布取色。 | 复用 CinemaAmbientTintTest 和浏览组轮播记录，最终设备检查 Boss Key 与降透明。 |
| V-3 | 播放倍速胶囊 1.25x 对比度约 4.42:1 | 部分。共享胶囊配色有 AA 单测，实际 `PlayerMiniControlPill` 仍使用亮红字叠暗红底。 | 消费端在实际背景上测高亮状态文字对比度至少 4.5:1，同时检查画质胶囊。 |
| V-4 | 播放中心键双圈 | 已接入。PlayerPlayButtonOverlay 移除额外 playerPlayButtonRim 调用，仅由 RavenFrostedBox 绘制边框。文件尾仍保留未使用的私有绘制函数。 | 最终视觉验收复验播放/暂停与降透明组合。 |
| V-5 | 降透明态底栏丢失品牌锚点 | 已接入。`RavenAdaptiveNavigation` 选中态传绯红边色，底栏/侧栏由图标槽、Drawer 由 item 绘制。 | 三种导航形态分别检查选中项、普通项及对比。 |

条目 13 的 Sprint 3 前置也已核对。`RavenMotion.kt` 拆分后 161 行，几何和转场分别位于 `RavenMotionGeometry.kt` 与 `RavenMotionTransitions.kt`。旧下划线计算已删除，基线中旧的两个分段栏长度额度已移除。

## 首批验证 · a36b37d3

| 检查 | 对象和结果 |
| --- | --- |
| 生产编译与单测 | 仓库 Wrapper 经 gradle-run 运行 `:app:compileDebugKotlin` 及四模块 `testDebugUnitTest`，退出 0。JUnit XML 汇总为 app 73、designsystem 114、library 79、settings 106，零失败、错误、跳过。 |
| 仪器测试源兼容 | `:app:compileDebugAndroidTestKotlin` 退出 0。本轮未运行设备测试。 |
| 红线对照 | 从 Git 对象导出的主线 `cac894fe` 与共享设计 `1ad10852` 分别运行各自的 `scripts/check-redlines.ps1`，均通过。集成树退出 1，只有 `LibrarySnackbarHost.kt:40` 和 `SettingsSnackbarHost.kt:40` 各命中 1 次 `bare-snackbar-host`，允许值均为 0。下一批应由主程接共享 Host 消除命中，保留现有门槛。 |
| 新旧尺寸债 | 门禁扫描 `src/main`。另查测试源码，新增 `RavenUnifiedSprintContractTest.kt` 256 行，`RavenAgslAndBlurTest.kt` 从 309 增至 322 行，`LibraryHubViewModelTest.kt` 从 308 增至 336 行；按仓库 250 行规则需设计组与库组拆分。 |
| Git 校验 | 两个交付 SHA 均为集成 HEAD 的祖先，`git diff --check cac894fe a36b37d3` 通过。 |

**主程优先核查进程恢复。** `LibraryHubScreen.kt:127` 用 `rememberSaveable` 保存“显式初始请求已消费”；`LibraryHubViewModel.kt:52` 的选中 Tab 仅在内存中，初始值为 SHELVES。系统杀进程再恢复导航栈时，两者可能分别恢复为“已消费”和“收藏与片单”，使下载页保留原标题而展示错误分栏。现有测试覆盖空参数与普通切页，缺少此组合。复验时从子入口打开下载，退到后台并重建进程，恢复任务后同时断言标题与内容，并确认普通跨 Tab 往返继续保留用户选择。

**首批记录的交叉接口。** 用共享 Snackbar 时，app 仍需保留 `collectHostNotices` 的消息替换与回调，库需保留撤销，浏览需保留重试，并在 Scaffold 已消费边距时核对 `applySafeDrawingInsets / bottomClearance`。在 `BrowseDestinations` 汇合搜索返回、Explore 视口锁和顶级重选事件时，保留 Library 已有的返回、标题及事件作用域。PIN 迁移须验证既有全局防截屏标志在关闭弹窗后仍有效。播放与阅读组的 UI 交付以及项目助理独立设备验收计入后续批次。

## 第二批验证 · 595a1e62

| 在集成候选执行的检查 | 结果 |
| --- | --- |
| Gradle 与截图 | Debug 应用及设备测试 APK 均构建成功。JUnit XML 共 490 项，app 73、designsystem 114、browse 118、library 79、settings 106，零失败、错误、跳过。browse 包含首页与推荐各 5 个截图用例，Roborazzi 基准校验通过。 |
| 搜索的调用方 | 首页站内搜索使用系统和顶栏分别返回；漫画详情的“跨站搜同作”经搜索顶栏回到该详情，再经系统返回首页。两条路径均回到原末行位置。默认搜索入口无返回箭头；有初始查询、跨站、来源站、媒体类型或保存搜索参数时沿压栈路径。360dp 的子页隐藏底栏，840dp 保留侧栏，点“首页”回原末行。 |
| 第二页与失败页脚 | 在 360dp 的集成夹具内，用系统及详情顶栏分别返回。首页追加后的末行卡为 227→227px，搜索为 259→259px，换查询重置成功。分页失败时，首页卡为 126→126px、重试为 1232→1232px，发现卡为 158→158px、重试为 1264→1264px。两种返回测得相同结果。 |
| 顶级重选与鸦巢隔离 | 从首页第二页切走并重选鸦巢，再回首页仍是原位置。分别重选首页、搜索与发现后显示首行。鸦巢内置下载列表和瀑布流分别滚至第 16 项，重选“鸦巢”后两个布局各自回到索引 0。子页回根、跨 Tab 切换与纯根重选的分派另有 `RavenShellIntegrationTest` 覆盖。 |
| 静态检查与待交付 | `scripts/check-redlines.ps1` 退出 1，仍为首批 library/settings 两个临时 Snackbar Host，各多 1 处。主程负责统一组件迁移、库测试拆分、进程恢复和离线播放，前端负责两份设计测试拆分。消费端交付与最终合入核对另计。 |

设备复验使用本次工作的独立 Android 14 / API 34 模拟器、320 dpi、Debug 包。360dp 的 6 个用例全部通过（42.783 秒），840dp 单独复跑搜索往返也通过（13.248 秒）。设备日志确认分别走底栏和侧栏。测试使用中性站点夹具、实际 MainActivity 和真实导航栈。用于复跑的应用 APK SHA-256 为 `4E721082B8488842889101F6D1339A79CEB192B6E5095EB61C7C194F5D93FE8A`，测试 APK 为 `7CD43DC6D790E8365E3159B643AC318490C535AD4E2428FD61FF34B2EB91B1AA`。本次验证结果对应上述代码提交，后续仅追加本报告。

**独立验收。** Orca 事项 15 e106 及附件《发现页候选复验.md》对应 `68121d04`。项目助理在 Android 14、360dp 实测包子国漫的在线列表及详情。首卡顶边从 659px 移至 411px。断网系统返回、断网详情顶栏返回、复网成功加载详情后系统返回三次，卡片均为 595→595px，重试入口均为 1244→1244px 且始终可见。筛选应用与清除、发现切站与首页隔离、兴趣开关及清除后冷启动、推荐理由和“猜你喜欢”入口均通过。该次定向 JVM 17 项、设备 4 项及红线通过。写真覆盖离线界面和中性夹具。可在 Orca 用 `orca bot item show 15` 取回原始截图、控件树和坐标。浏览组另有宽度矩阵和截图。[浏览组复验及截图](verification/browse-remediation/README.md)

在专用测试设备上复跑。以下为 Gradle 工作流中实际使用的 Wrapper 任务，以及安装后的设备命令。首轮设备窗口为 720×1600px，宽屏轮设为 1680×1600px，统一 320 dpi。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :core:designsystem:testDebugUnitTest :feature:browse:verifyRoborazziDebug :feature:browse:testDebugUnitTest :feature:library:testDebugUnitTest :feature:settings:testDebugUnitTest --offline --max-workers=3
adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $serial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
$runner = 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
$positions = 'com.raven.app.BrowsePositionAndroidTest'
$library = 'com.raven.app.BrowseDownloadControlsAndroidTest#libraryReselectScrollsOnlyTheVisibleDownloadsLayoutToTop'
adb -s $serial shell am instrument -w -e class "$library,$positions" $runner
adb -s $serial shell wm size 1680x1600
adb -s $serial shell am instrument -w -e class "${positions}#siteSearchReturnsToItsCallerWhileTopLevelSearchHasNoBackButton" $runner
adb -s $serial shell wm size reset
adb -s $serial logcat -d -s BrowsePositionTest:I
```

## 第三批消费端交叉验收 · 0bcefd63

本轮使用 Android 14 / API 34 独立模拟器，720×1600px、320dpi、100% 字体，横屏为 800×360dp。应用 APK SHA-256 为 `190C8ACC019008CC3C6B5608BDDBB2B7D26DCA7E5C881FB647E2E259ECAD6ACA`。像素和控件边界来自候选应用的实际 PlayerActivity 与 MainActivity，观测探针只加入临时测试 APK。

| 实测路径 | 结果 |
| --- | --- |
| 360dp 视频详情 | 导入 2:03:30 的中性本地视频，暂停在 1:01:40，设置 A-B 两端。播放、时间、A-B、倍速、画质、全屏显示为同一行。播放按钮边界宽 48dp，全屏键边界为 x=336–350dp、宽 14dp、高 48dp。单行修复已生效，48dp 按钮仍被压缩。[设备截图](verification/consumer-remediation/player-portrait.png) |
| 800dp 横屏全屏 | 点击全屏后，“退出全屏”边界为 x=336–384dp，屏宽 800dp，控件右侧留出 416dp。时间轴本身延伸到 x=784dp。`PlayerTimelineActions` 使用间距固定的 Row，左、右两组间没有可伸缩空间。[设备截图](verification/consumer-remediation/player-landscape_full.png) |
| 阅读器本地缩略图 | 通过 LocalLibraryImporter 导入 3 页中性色 CBZ，真实缩略图 Sheet 按横纵各 4px 取样。封面保护关→开→关，命中图像特征色的样点为 11,397→0→11,397，`raven_image_safe_cover` 结点为 0→3→0。这条带地址路径复用了 RavenImage。 |
| 拖动进度预览 | 手指停在第 3 页滑杆位置，切换同一 AppLockSessionCoordinator。胶囊内缩略图中心像素由 `#6E3C64` 变为 `#24242D`，关闭后恢复。页码和百分比始终可见。仅位图的卡片保护态显示纯底色。截图只含中性测试图。[关闭时](verification/consumer-remediation/reader-scrub-visible.png) · [开启时](verification/consumer-remediation/reader-scrub-protected.png) |
| RTL 阅读滑杆 | 显式设置该书 `ReaderMode.RTL`。点滑杆 97% 处进入 3/3 页，点 3% 处进入 1/3 页。阅读方向未反映在滑杆的物理两端。`ReaderBottomChromeSurface` 传下 `isRtl`，`ReaderPageSlider` 未使用该参数。 |
| 既有入口 | `ReaderViewportAndroidTest` 与 `PlayerViewportAndroidTest` 2/2 通过，包括本地翻页旋转、播放旋转保留详情及 PiP 继续播放。漫画详情跨站搜索的 `BrowsePositionAndroidTest#siteSearchReturnsToItsCallerWhileTopLevelSearchHasNoBackButton` 在该组合再次通过。 |

**安全封面的剩余范围。** `ReaderThumbnailCell` 保护开启时跳过内存或磁盘位图。有地址时进入 RavenImage，无地址时进入占位。即使原位图已经就绪，有地址的分支也会新建图像请求；应在正式迁移时保留离线数据来源。`ReaderScrubPreviewCard` 保护开启时跳过绘图。两个入口都已阻止上述样本的清晰位图显示，纯位图尚未复用 `RavenSafeCoverBox` 的 31+ 模糊或 24–30 遮罩。本机只装有 API 34 系统映像，24–30 为源码核对。

**构建与门禁。** 组合编译 player、reader，成功组装 app Debug 及仓库设备测试 APK。普通 JVM 测试 player 79 项、reader 84 项，零失败、错误或跳过。单独开启 Roborazzi 图像比较后，两个模块各有 5 项不匹配，覆盖 360/600/840/1200dp 和 360dp 双倍字号。在上一候选 `35f5efbd` 以相同命令对照，player 的 5 项已失败，reader 的 5 项原先通过。因此新增的是 reader 的 5 个截图门禁失败；两候选的 player 实际图在标准字号的 4 种宽度上仅中心 58×58px 区域不同，双倍字号还涉及底栏。保留原基准，待视觉确认后更新。复跑使用以下 Wrapper 任务。

```powershell
.\gradlew.bat :feature:player:compileDebugKotlin :feature:reader:compileDebugKotlin :feature:player:testDebugUnitTest :feature:reader:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --offline --continue --max-workers=3
.\gradlew.bat :feature:player:verifyRoborazziDebug :feature:reader:verifyRoborazziDebug --offline --continue --max-workers=3
.\scripts\check-redlines.ps1
```

**合并后新增的源码红线。** 在既有两个 Snackbar Host 命中之外，脚本另报 `AudioWorkControls.kt` 301 行（上限 250）、`GalleryDetailContent.kt:24` 的 Composable 为 91 行、`GalleryDetailHero.kt:23` 的 Composable 为 81 行（上限均为 80）。这些文件随消费端原分支整改。主程的统一组件、进程恢复与离线播放，设计组的测试文件拆分，以及最终候选独立复验继续按原分工交付。
