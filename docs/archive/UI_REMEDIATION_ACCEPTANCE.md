# 前端三阶段整改 · 集成交叉验收

本次在 `ywclgl258/ui-remediation-integration` 集成消费候选与事项 18。快进主线后已释放本地集成分支。28 项整改和 5 项视觉修补均有实际接入。各行的验证列标明源码、组件、截图或设备证据。项目助理已在浏览组 SHA 上完成事项 15 e106 的独立验收，并在消费 SHA `0a3cb7de` 上独立通过六项设备复验。集成树另有跨模块导航、真实音频和窗口检查。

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
| 消费端增量 | `8860c2379e1daa6e21056812bec08749111ebed0` 相对初版涉及 16 个文件，含 5 个重复共享文件；合并提交 `97491324` 与第一父提交的 designsystem 树完全一致。`1ad10852` 和导航 `595a1e62` 均保留在历史中。 |
| 最终组合 | 消费修复 `0a3cb7de` 与事项 18 `6cc355c2` 的共同祖先为 `c88ab15d`，合并提交 `af321264`。在该合并点，player/reader 与消费候选完全一致，app/library/settings 与事项 18 完全一致。随后的 `8d01404a` 修正封面 7dp 角距，`056399a7` 校正 PIN 测试夹具并更新四张库截图。 |

## 条目 12 · 28 项

“已接入”表示在组合版本中已从实际页面追到调用点。验证列分别注明直接实测、复用前序证据和仅核对源码的范围。

| 编号 | 原评审问题 | 本批接入证据 | 验证与余项 |
| --- | --- | --- | --- |
| P0-1 | 发现结果页叠加 4–5 层顶栏 | 已接入。发现结果隐藏外层分段并合并顶栏。事项 15 e106 在 360dp 包子国漫实测首卡 659→411px，腾出 124dp。 | 独立验收已覆盖唯一重置、筛选清除和失败页脚三次详情往返；集成候选另跑系统及顶栏返回，见下表。 |
| P0-2 | 视频底栏窄屏折行、横屏全屏键偏左 | 已接入。时间标签按可用宽度显示完整时长或已播时间，右侧倍速、画质与全屏锚定在单行尾端。 | 360dp 长视频加 A-B，全屏 x=302–350dp；800dp 全屏 x=742–790dp。两者热区均为 48×48dp。 |
| P0-3 | 全局 Snackbar 样式分裂，2 处 Toast | 已接入。外壳、独立播放器、库、设置、浏览、阅读与原图归档都使用共享 RavenSnackbarHost。归档异常就地展示，宿主继续替换旧通知并转发动作。 | 历史删除与撤销已在设备上恢复同一条 8500ms 进度。组合树裸 Host 红线通过。 |
| P0-4 | 鸦巢跨顶级 Tab 重置子 Tab | 已接入。选中子 Tab 持久化到导航条目的 SavedStateHandle，显式初始请求只消费一次。 | 事项 18 从最近任务恢复已杀进程的下载页，还测了显式切到本地导入再恢复，标题和内容均匹配。 |
| P0-5 | 非顶层下载、收藏、参数搜索缺返回 | 已接入。库各子入口已传返回及标题。Search 依据路由参数判定层级，子页传 `browseNavigator::navigateBack`，纯顶层隐藏箭头；空站点分支沿用同一回调。 | 360dp、840dp 从首页发起站内搜索，系统与顶栏返回均保留位置；两种宽度也覆盖详情跨站搜同作和顶级搜索。840dp 另点侧栏回到首页末行。 |
| P0-6 | 阅读器露出迷你音频栏和无痕条 | 已接入。`RavenShellScaffold` 以 Reader 路由同时控制 `AudioMiniBar.visible` 与 Scaffold 的 `isIncognito`。 | Android 14 中播放中性音轨并开启无痕，首页两栏都在，进入实际三页本地书后两栏消失，系统返回后同时恢复。三个阶段音轨均在播放。 |
| P0-7 | 32/36dp 覆盖缩小 48dp 按钮 | 已接入。浏览反馈、播放器详情和阅读器队列均移除压缩 RavenIconButton 热区的固定尺寸。 | 共享 48dp 契约单测及消费端时间轴真实点击边界见第四批。 |
| P0-8 | 智能片单排除标签红底红字 | 已接入。SmartShelfTriStateTagPill 使用共享胶囊。保留三态循环，用 ✓ 与 ✕ 区分包含和排除；排除态使用可读的强调填色与文字。 | 共享配色与热区契约、智能片单状态测试通过。 |
| P0-9 | 阅读器本地缩略图和进度预览绕过 Boss Key | 已接入。阅读器缩略图与拖动卡复用同一位图预览，离线入口只读已解码位图或本地缓存。 | 已在 API 34 原生模糊与 API 30 遮罩上验证保护关→开→关、三页位图与页码。 |
| P1-1 | 下载封面两键占宽、撞徽章 | 已接入。完成卡只留更多，点击正文播放。暂停、失败等状态保留主操作和更多。30dp 视觉圆位于 48dp 热区内，下沿有渐变。 | 事项 18 实测断网完成卡、紧凑视频行高 115.5dp 和菜单边缘点击。集成复验用同一设备断言对照按钮角距，见第五批。 |
| P1-2 | 14 处紧凑胶囊热区不足 | 已接入。浏览标签与跨站翻页、投屏断开、音声标签和底控、图集作者与标签、播放作者与标签、锁定提示、缩放重置、桌面模式快捷键和书签行均有 48dp 触控范围。 | 共享胶囊契约及播放控制栏分别有组件和设备覆盖。作者、订阅标签保留长按操作。 |
| P1-3 | 音声与首页顶栏挤压标题 | 已接入。音声顶栏保留收藏及有后继作品时的队列推进，停止与下载按可用性在内容区呈现。视频右侧最多锁定、PiP、设置三键；队列、定时留在设置面板。 | 360dp 实际控制栏与 360dp 双倍字号截图均已检查。 |
| P1-4 | 发现层级倒置、空兴趣抢首屏、视口锁、搜索切站污染首页 | 已接入。Explore 与 Library 同用 `rememberBrowseViewport`；发现页先选媒体，空兴趣后置；搜索站点改为当前搜索会话。 | 事项 15 e106 已验发现切站与首页隔离、兴趣开关和重启清除。浏览组有搜索切站证据；集成候选已复验发现失败页脚两种返回。 |
| P1-5 | 大屏侧栏重按无法回根，双栏以全窗宽判定 | 已接入。app 按当前根/子页选择回根或重选，双栏以内容宽度判定；推荐独占内容区。浏览组记录 840/1200dp 单/双栏。 | 独立 QA 核对侧栏从实际参数子页回根，及根页重选回顶。 |
| P1-6 | 鸦巢多选缺入口、回顶遮挡、返回未退出 | 已接入。嵌入下载有批量入口，下载、收藏、历史均接 `BackHandler`；列表/瀑布流按选择态隐回顶；历史使用 `RavenFloatingToolbar`。 | 事项 18 设备测试覆盖下载列表与瀑布流的选择、重选和菜单；收藏与历史的批量行为有模块测试。 |
| P1-7 | 视频返回误解锁，RTL 阅读器滑杆方向 | 已接入。锁定时返回重新显示解锁提示。滑杆仅按当前书籍模式改变物理方向，提交仍使用实际页码。 | 两种方向各测左右端点；JVM 另验系统布局方向与书籍方向相反且页码不连续。 |
| P1-8 | 漫画缺分享/站外和简介折叠，视频同作搜索重复 | 已接入。漫画通过 ACTION_SEND 分享标题及有效网页链接，本地作品仅分享标题。三行简介按排版溢出展开，视频“跨站搜同作”保留单一入口。 | 本地作品隐藏外部浏览器；可打开的 HTTP(S) 作品页使用 ACTION_VIEW。 |
| P1-9 | 磨砂丢语义边框，3 处亮红徽章对比不足 | 已接入。图库预览和阅读缩略图的当前页均用 crimsonFill；页码和书签绘在保护层之上。库数字徽章和显式磨砂边框沿用已交付实现。 | 保护切换保持文字可见；深浅主题用共享色彩契约复验。 |
| P1-10 | 路由偏离 Harmony，减动效按压形变 | 已接入。app 导航改用 RavenMotion.routeFadeEnter/Exit，并为压栈旧页保留 KeepUntilTransitionsFinished；减动效按压归 1f。 | 共享导航与窗口契约、外壳导航测试覆盖顶层切换及减动效。 |
| P1-11 | 音声下载进度条绕过统一动效 | 已接入。音声下载弹层确定与不确定进度均调用 RavenLinearProgress，保存与无音轨提示采用 bodyMedium。 | 共享动画及减动效由设计系统测试覆盖；实际调用及消费 Lint 已复核。 |
| P1-12 | 三个 PIN 弹窗缺防截屏 | 已接入。三个 PIN 入口均传 RavenBottomSheet(secure = true)，同时保护宿主与弹窗。 | 事项 18 在 360/1200dp、全局保护开关两态上完成 12 次 FLAG_SECURE 读取，并检查关闭后恢复。 |
| P2-1 | 25+ 处业务动画时长和缓动分散 | 已接入。浏览、库、设置、播放及阅读分别使用 RavenMotion 的折叠、色彩、媒体控件与覆盖层动画。底部滑动保留位移。 | 共享减动效契约、库筛选与设置账号区的设备展开折叠已验证。 |
| P2-2 | 12 处数字字阶失配及约 10 处动态数字漏等宽 | 已接入。视频时间、阅读预览及状态条、库下载计数、订阅与存储传输进度改用对应等宽字阶。窄屏保留完整可访问时间。 | 播放器双倍字号图与设置、库模块测试已检查。 |
| P2-3 | 猜你喜欢固定三列，收藏底部 48dp 空洞 | 已接入。推荐按内容宽度自适应 2–5 列，保留封面比例；库收藏已换角标菜单和站点 badge。 | 复用推荐列数、点击和 200% 字号基准；独立 QA 核对收藏多选。 |
| P2-4 | 骨架/横滑边距、片单重复及卡高、底栏重按回顶 | 已接入。首页骨架、漫画货架边距和片单卡已改；根重选分发到 Home、Explore、Search、Library、Profile 各自的当前列表。 | 集成设备已验首页、搜索、发现、下载列表及瀑布流重选，跨 Tab 保留首页末行。Profile 和影院模板的重选有源码接线，设备尚未逐模板操作。 |
| P2-5 | 设置搜索/隐私排序、2/3 线程选项、搜索呼出、条漫缩放 | 已接入。设置分组搜索、隐私排序、线程 Chip、登录页边距和搜索编辑已落地；StripReaderFrame 打开双击锚定，手势路径将触点传给缩放坐标计算。 | 条漫双击锚点经手势源码追踪。事项 18 的设备证据覆盖设置账号区展开、筛选页切换，登录键盘与逐边缘触点仅核对布局和坐标处理。 |
| P2-6 | 降透明态仍绘环境光与星尘 | 已接入。`RavenAmbientBackdrop` 关闭两种渲染；`ravenFrostedBackdropLayer` 已说明兼容参数 `blurRadius` 的实际含义。 | 设计系统契约覆盖降透明与环境图层；浏览 Hero 测试覆盖同站取色和站点切换。 |
| P2-7 | 3 处圆角硬编码及红线漏检 | 已接入。阅读预览与库统计使用 RavenShapes，脚本涵盖五类新增检测；消费端超限文件及函数已拆分。 | 组合树运行 check-redlines.ps1 和 audit-stats.ps1 -Verify，均通过。 |

P1-2 原报告将问题汇总为 14 处，详细列表按控件族描述。浏览组核对 `SearchTrendingSections` 和 `SearchResultChrome`。消费端核对 `PlayerOverlayNotices` 断开、`AudioWorkTags` 标签与展开、`GalleryHeroMetadata` 作者、`AudioWorkControls` 四个底控、`PlayerTagChip`、`PlayerDetailMetadataSection` 作者、`GalleryHeroButtons`、`PlayerViewportControls` 重置、`PlayerTabletopDeck` 快捷键、`PlayerLockControls` 解锁及 `PlayerTabletopBookmarks` 书签行。

## 条目 13 · 5 项视觉修补

| 编号 | 原评审问题 | 本批接入证据 | 验证与余项 |
| --- | --- | --- | --- |
| V-1 | SearchActive 辨识度 | 已接入。`RavenTopNavigationGlyphs` 为激活态填充镜面，`RavenAdaptiveNavigation` 的 Search 映射实际使用该字形。 | 共享导航契约检查激活与普通图标映射，三种导航形式复用同一字形。 |
| V-2 | Hero 轮播切页闪红 | 已接入。`CinemaHero` 消费端与 `rememberRavenCoverTint` 共同保留同站采样；换站或无有效封面按新页面画布取色。 | CinemaAmbientTintTest 和浏览组轮播记录覆盖取色；Boss Key 与降透明分支另经源码核查。 |
| V-3 | 播放倍速胶囊 1.25x 对比度约 4.42:1 | 已接入。PlayerMiniControlPill 使用共享高对比胶囊；速度与可选画质的无障碍标签保留完整值。 | 逐张检查包含 1.25× 的五张快照，含 360dp 双倍字号；亮暗色配对另由共享测试覆盖。 |
| V-4 | 播放中心键双圈 | 已接入。PlayerPlayButtonOverlay 仅由 RavenFrostedBox 绘制边框，旧的外圈绘制函数已移除。 | 五张播放器快照中心均保留单圈；第四批另附真实设备控制栏截图。 |
| V-5 | 降透明态底栏丢失品牌锚点 | 已接入。`RavenAdaptiveNavigation` 选中态传绯红边色，底栏/侧栏由图标槽、Drawer 由 item 绘制。 | 组件测试核对选中边框与普通项，底栏、侧栏与抽屉的实际调用另经源码复核。 |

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


## 第四批 · 消费端交叉验收（`0a3cb7de`）

| 条件 | 实测结果 |
| --- | --- |
| 360dp 竖屏与 800dp 横屏 | 实际 PlayerActivity 开启本地 2:03:30 视频，暂停在 1:01:40 并设定 A-B 循环。竖屏全屏键从 14dp 变为 48dp，横屏退出键右侧留白从 416dp 降至 10dp。两种宽度均可在行尾点击并切换。双倍字号夹具能读出已播时间、1.25× 和 1080p。[竖屏实测](verification/consumer-remediation/player-portrait-after.png) · [横屏实测](verification/consumer-remediation/player-landscape-after.png) |
| 锁屏返回 | 在横屏锁定，等待解锁提示消失后发出系统返回。提示重新出现，普通控制栏仍隐藏；点选解锁恢复控制栏。 |
| RTL 与 LTR | MainActivity 通过真实 Reader 路由打开本地三页 CBZ。点击滑杆物理 3% 和 97% 两端，RTL 左端到 3/3、右端到 1/3，LTR 左端到 1/3、右端到 3/3。ReaderPageSliderDirectionTest 还验证与应用界面方向相反时，非连续页码按索引正确提交。 |
| 离线缩略图与拖动卡 | 两台独立模拟器均关闭 Wi-Fi 和移动数据。三页本地缩略图关闭→开启→关闭保护，API 30 和 34 原色取样均为 11,149→0→11,149，遮罩结点 0→3→0。拖动卡分别在 API 30/34 绘制共享遮罩/原生模糊，按位图内区取样均为 588→0→588。API 30 的遮罩下不绘原图。保护前后的百分比、页数及当前页徽章仍在。[API 34 关闭](verification/consumer-remediation/reader-scrub-visible-after.png) · [API 34 开启](verification/consumer-remediation/reader-scrub-protected-after.png) · [API 30 开启](verification/consumer-remediation/reader-scrub-api30-after.png) |
| 分享、简介和页面状态 | GalleryDetailActionsTest 从真实操作组件取回 ACTION_CHOOSER 内的 ACTION_SEND。在线作品载荷为标题与链接，本地仅标题且隐藏浏览器操作。在线浏览器接收原始有效 HTTP(S) 链接。四行短简介可以展开与收起。 |
| 截图复核 | player 和 reader 各五张，360/600/840/1200dp 正常字号及 360dp 双倍字号。逐张对比旧图、实际图和差异图。播放器变化集中在顶栏图标、中心外圈、控制项及时间行；阅读器五图仅页码与轨道两端发生差异，标准字号差异纵向 20px，双倍字号 21px。复核后更新基准，保留像素比较和触控边界断言。 |
| 组合验证 | player 79 项、reader 89 项，零失败、错误、跳过。两个模块的 Android Lint 均为零问题，全仓 Detekt 及两组 Roborazzi 比对通过，十张图均为零差异。API 34 独立运行 6/6，包括旋转和 PiP；API 30 离线 3/3。 |

事项 18 的进程恢复、离线播放、三种 PIN、共享提示、设置筛选与测试拆分均可按其已提交记录重跑。[事项 18 设备与测试证据](verification/item18/README.md)

## 第五批 · 组合门禁与独立复验

| 检查 | 组合结果 |
| --- | --- |
| 项目助理独立复验 | 消费候选 `0a3cb7de` 六项设备用例全部通过。复核了 360dp/800dp 全屏键两轴 48dp 与行尾位置、RTL/LTR 物理端点及页图、断网安全预览。浏览候选事项 15 e106 的独立原始结果见第二批。 |
| 真实阅读器与播放中的音频 | Android 14、360dp，首页开启无痕并持续播放中性音轨，进入本地三页 CBZ 后两栏不可见，系统返回后迷你音频栏、无痕条均恢复。三步都读取实际音频控制器的播放态。 |
| PIN 窗口 | 专用设备首次在全局保护切为开启时触发了真实锁屏。测试夹具直接写入临时 PIN，现先让锁协调器读取实际配置并正常验证 PIN。360dp 和 1200dp 各检查三种弹窗、两种全局保护，共 12 组；两种尺寸均通过弹窗与宿主 FLAG_SECURE 及关闭恢复断言。 |
| 库截图 | 逐张复核新智能片单与新建片单占位的卡高、宽屏内容范围。在 360/600/840dp 各有 12,250 个像素改变，1200dp 有 46,014 个。更新四张正常字号参考，保留通过原阈值的 360dp 双倍字号参考。最终应用代码运行全仓截图比较，用时 41.266 秒，25 张均通过仓库阈值（浏览 10 张、库 5 张、消费 10 张）。 |
| 下载完成卡角距 | Android 14、360dp，在旧 APK 上相同断言实际读出 9dp。将 48dp 热区放进卡片已有的 6dp 留白后，组件的 30dp 圆距封面尾边和底边均为 7dp（测量容差 0.5dp）。点菜单热区距尾边 2dp 处只打开菜单；点卡面才启动本地缓存视频，直到解码出画面并播放超过 500ms。完整设备用例通过（35.963 秒）。 |
| 全仓静态与 JVM 门禁 | 使用仓库 Wrapper 运行 JDK 检查、19 模块普通与 Android JVM 单测、Lint、Detekt、Debug 应用及设备测试 APK 构建。修正角距后的组合用时 175.672 秒，JUnit XML 共 1,352 项，失败、错误、跳过均为 0。红线检查、工程统计基线和 8 项 site-canary Python 用例均通过。 |
| 数据库与媒体设备套件 | 实际 Android 14 上数据库 20/20，媒体 4/4；应用五项冒烟测试均通过。上述模块在角距修正前后源码一致。 |
| R8 | 对同一生产代码执行 `:app:minifyReleaseWithR8`，退出 0，用时 194.328 秒。 |
| 备份选择器与离线播放的组合 | 首轮设备套件只有备份重建在保存后等待成功横幅超时，目标文件为 0 字节。集成测试机的 `watch_progress` 中存在一条 1,527ms 的旧离线夹具，URL 的域名与站点不符。截图确认导出器拒绝了该记录。接续修复 `78f7d387` 在播放器销毁前保留测试站点的无痕策略，作品采用该站认可的地址，影片仍从本地缓存播放。独立 API 34 按 CI 的普通套件顺序运行 48 项、零失败，长时间锁屏浸泡由原测试开关控制；两次真实备份均通过 RVNBK02 认证解密。[独立复现与校验记录](verification/item18/backup-picker-recreation.md) |
| 最终增量复验 | 合并点 `86e312c7` 保留 7dp 角距断言和接续组的离线历史隔离。在 360dp Android 14 上关闭 Wi-Fi 与移动数据，用仓库测试 APK 在同一进程按顺序运行下载完成卡、系统保存选择器重建两例，2/2 通过（21.726 秒）。Room 中测试影片观看记录为 0，DocumentsUI 创建的备份为 1,858 字节。应用测试 APK、app Lint 与全仓 Detekt 在这一合并点重新通过。 |

在首轮远端 Android CI 中，设备运行时组遇到库重选测试读取过早。下载布局已出现，Room 的 24 条测试数据尚未展示，列表只有 4 个页头，滚至索引 15 因此越界。设备测试现等待当次夹具的卡片出现在当前布局，再执行原有的滚动与回顶断言。组合候选在 Android 14、CI 的 720×1600px / 280dpi 窗口、清洁安装下复跑库测试类 4/4 通过（30.613 秒），涵盖列表与瀑布流的回顶、紧凑卡拖选及菜单、分组保存和搜索宽度。另一个导航任务在模拟器掉线后结束，ADB 报告端口拒绝连接。其余 JVM、Lint、静态、截图、R8 及更新通道任务均已通过。[首轮 Android CI](https://github.com/ywclgl258/Raven/actions/runs/47272868379)

第二轮设备检查定位到读取布局的时刻。下载屏已挂载时，列表或瀑布流仍可能在切换。三个下载用例现等待单个已显示的集合，读取该集合的实际布局，只在需要时经切换按钮的无障碍点击操作切换。退出独立播放器回到主 Activity 时，测试会等待新的 Compose 根和可见目标。卡面、触控边缘、离线播放、滚动至索引 15 及重选回顶的断言均保留。在 CI 窗口的清洁安装上，四项下载控制与完成卡离线播放连续 5/5 通过（32.452 秒）。随后 API 34 按 CI 顺序完成普通仪器套件，48 项、零失败（151.989 秒），长时锁屏浸泡仍按原开关单独启用。

导航分组在两个提交上共启动三次，模拟器分别在第 1、3、4 个冒烟用例期间退出，ADB 报告设备消失、端口拒绝连接。三个用例并不相同。托管任务此前自动选择 Lavapipe / ANGLE，本地 API 34 实测使用 SwiftShader GLES / Vulkan。导航分组现显式选择 SwiftShader；两组的 API、窗口、ABI、测试列表与断言一致沿用。[导航分组复跑报告](https://github.com/ywclgl258/Raven/actions/runs/47274785857/job/144850411242)

固定渲染器后，远端导航分组仍出现模拟器退出。导航门禁现在直接安装同一批 Gradle Debug APK，断开模拟器 Wi-Fi 与移动数据，以 AndroidJUnitRunner 执行完整导航冒烟类和整个数据库测试包。这样运行设备用例时可避免同时启动 Gradle 和 UTP。脚本保留详细仪器输出，要求出现非零用例的 JUnit 成功摘要以及正常的结束码。在实际 API 34 执行同一脚本，导航 5/5（30.454 秒）、数据库 20/20（18.306 秒），另外验证了零用例、失败和异常结束码均返回非零。该次候选的运行时分组沿用了 Gradle connectedDebugAndroidTest。

远端运行时分组的库重选已通过。在下载菜单和 PIN 窗口两处，向全局分发返回后等待弹窗关闭曾超时。两处测试改用 Espresso 定位并等待获得焦点的实际 Dialog，再投递一次系统返回键。保持原有菜单消失、宿主与弹窗防截屏标志、解码播放等断言。在三个系统动画倍率均为 0 的 Android 14 下，手机完成卡与 PIN 连测 2/2（18.142 秒），1200dp PIN 1/1（9.170 秒）。

`6bc3c365` 的托管导航与数据库门禁通过。运行时组连续两次记录到 Pixel Launcher 的 `am_anr` 事件，最近一次两个失败弹窗的窗口标志均为 `has-window-focus=false`。测试模拟器现隐藏系统进程的错误对话框，并在执行器启动时检查是否有已抢焦的 Launcher ANR。用例仍检查 Raven 弹窗的焦点、关闭和防截屏。两组都直接运行同样的 Debug APK，分别传入原来的 `class` 和 `notClass` 筛选，运行时继续执行整个媒体模块。门禁另外读取本轮事件，如果 Raven 或其测试进程崩溃或 ANR 会返回失败。系统错误窗的处理仅作用于专用 CI 模拟器。[失败设备记录](https://github.com/ywclgl258/Raven/actions/runs/47279136443/job/144860208022) · [Android 系统错误对话框设置](https://android.googlesource.com/platform/frameworks/base/+/cc6a215afedaad6bdca2866afaccce62a93aa740/services/core/java/com/android/server/wm/ActivityTaskManagerService.java)

下载拖选用例现在在进入选择态、工具栏与卡片重排之后读取第二张卡的中心，继续断言真实手势选中两项。搜索的第二次提交在收起输入法后断言新查询首卡可见，并保留两种返回及分页检查。

组合脚本在 CI 的 720×1600px / 280dpi、三个动画倍率均为 0 的本地 API 34 执行。运行时组使用可联网设备，普通套件 48 项零失败（141.770 秒），媒体 4/4。断网导航组 5/5（25.004 秒），数据库 20/20（18.814 秒），两组均返回 AndroidJUnitRunner 正常结束码。额外给事件检测输入 Raven 测试进程的 ANR 记录时，脚本返回 1。
