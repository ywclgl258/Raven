# 浏览页整改复验

本地分支 `ywclgl258/ui-remediate-browse`。旧版对照为 `cac894fe`，候选基于同一基线上的共享设计系统正式提交 `1ad10852`。截图由 API 34 模拟器运行 Debug 应用后采集。竖屏为 720 × 1600 px，宽屏为 2400 × 1600 px，两者密度均为 320 dpi，系统字体为 100%。首页截图仅截取顶部 175 px 比较操作区。

## 按事项 12 和 13 复验

| 条目 | 页面行为和复验方法 |
| --- | --- |
| 第二组 P0-1，发现结果 | 进入发现 → 视频 → Hanime1 → 最新上市。基线的总分段、作品结果标题行和重复重置按钮已移除。结果页顶栏保留返回、站点、加入兴趣和封面模糊，下一行是可横滑的筛选入口，有条件时再显示摘要与唯一重置。下拉可刷新。相同断网失败状态下，「重置」标签顶边从 557 px 移至 309 px，首屏多出 124 dp。[之前](before-results-360.png) · [之后](after-results-360.png) |
| 第二组 P1-3，发现层级与兴趣 | 首先选择媒体，再选该类站点。无兴趣时优先看目录和栏目，已有兴趣仍可在首屏访问。只浏览不会新增兴趣。在结果中打开「加入兴趣」并选择栏目，或点击「重置」回到落地页；直接返回仍保留原栏目列表位置。同一站点弹层内可从「视频」切到「漫画」，提示与列表同步切换。[落地页之前](before-landing-360.png) · [落地页之后](after-landing-360.png) · [手动选择兴趣](after-interest-360.png) · [发现切站](after-discovery-switcher-360.png) |
| 第二组 P1-2，宽屏 | 发现页按扣除应用导航后的实际宽度决定是否双栏。在最终包上将窗口设为 840 dp 时保留站点胶囊与单栏，1200 dp 时变为双栏。双栏左侧有媒体与站点，右侧显示站名。点「猜你喜欢」后推荐获得全部内容区宽度。[原推荐页](before-for-you-1200.png) · [新发现页](after-discovery-1200.png) · [新推荐页](after-for-you-1200.png) |
| 第二组 P1-4，首页顶栏 | 360 dp 显示完整 Hanime1 站名。常驻右侧操作为封面模糊、快捷偏好与搜索。可从频道快捷行和快捷偏好进入全部频道，加载和错误时也可使用。[之前](before-home-360.png) · [之后](after-home-360.png) |
| 第二组 P1-4，搜索切站 | 在「单站搜索」切到 R34V，打开首页，站点仍为 Hanime1。按历史或收藏搜索恢复站点也只更新当前搜索，原有站点打开计数继续按原策略记录。跨站模式显示「跨站搜索」。[切站范围提示](after-search-switcher-360.png) |
| 第二组 P0-3、P2-5，搜索页导航与编辑 | 页面新增可选返回回调，覆盖有站点和无站点状态。顶层默认隐藏返回。搜索结果下滑后，固定顶栏的「编辑搜索条件」可在当前位置重新打开输入区。可运行 `SearchHeaderInteractionTest` 核对回调，`SearchSavedShortcutsTest` 和 `SearchViewModelHistoryTest` 核对站点隔离。 |
| 第二组 P2-1，猜你喜欢 | 栅格按内容宽度计算。360、600、840、1200 dp 分别显示 2、3、4、5 列。优先使用媒体封面比例并限定到共享安全范围；缺失时视频为 16:9、音声为方形、图集为 0.72。标题、口味画像和空态横跨全部列。`RecommendationScreenshotTest` 逐尺寸断言每行列数、竖图比横图高、第二行位置及点击作品回调，另测 360 dp、200% 字号。[五种尺寸的截图基准](../../../feature/browse/src/test/snapshots/debug) |
| 第二组 P2-3，骨架与边距 | 影院首页骨架从视口顶部开始并跟随 Hero 高度与容器列数；跨站搜索加载使用图集骨架。漫画首页横滑货架与频道只有一层 16 dp 水平边距；普通卡片保留 12 dp。站点频道页只保留排序芯片。仅有热门标签排名时也可展示发现内容。 |
| 第一组，提示与热区 | 首页消息和列表刷新反馈接入共享 `RavenSnackbarHost`；刷新支持重试、关闭与原有持续时间。操作反馈关闭钮使用 36 dp 视觉尺寸与独立的 48 dp 热区。搜索热门标签和跨站分页分别使用共享 `RavenCompactTagPill` 与 `RavenCompactActionPill` 的 48 dp 热区，加载中或没有下一页时禁用。 |
| 第一组，排版与动效 | 来源计数与返回页码使用等宽数字。筛选栏、摘要、搜索条件与置顶列表共用 `RavenMotion.sectionExpandEnter/Exit`，减少动效时直接切换。站点切换与媒体操作颜色使用共享过渡。 |
| 事项 13，Hero 换图 | 同站切页保留上一有效色并以 Harmony 缓动过渡。新站、无封面、安全封面、减少动效或降低透明度时以画布色起步。`CinemaAmbientTintTest` 独立模拟等待新图片及跨站切换。在 360 dp 的 Debug 包上暂停轮播，依次点选第 1、2、3 张推荐并读取各自的选中状态，再恢复轮播。事项 13 其余四项属于共享导航、底栏或播放器。 |

## 跨组接线

发现使用与首页、搜索相同的 `rememberBrowseViewport(navController)`；该调用是本分支唯一的 app 生产代码改动。搜索回调仍由主程在 `BrowseDestinations.kt` 的参数化搜索入口传入 `onNavigateBack = if (isPureTopLevelSearch(route)) null else browseNavigator::navigateBack`。统一验收需从详情或站内入口打开带参搜索并返回原位置，再从顶层搜索确认没有返回按钮。宽屏侧栏回根、鸦巢和设置归对应模块。

共享设计系统基于 `1ad1085252eb789ba1a5b357e4fe6f2cf607ab3f`。浏览页的远程封面沿用 `RavenImage` 的安全封面处理。审计中的本地阅读缩略图和凭据弹窗位于其他模块。Hero 颜色采样使用已有的站点身份，浏览页仅控制消费侧的切换动画。

## 分页失败后的详情返回

在 360 dp 设备上打开「发现 → 连载漫画 → 包子 → 国漫」。等待首屏加载，断开网络，滚动到可见「重试」的最底端。记录末行卡和「重试」文字的屏幕顶边，打开末行作品，依次用系统返回和详情左上角返回。每次比较同一作品。另在页脚出现后恢复网络并重测系统返回，以覆盖详情能加载的情形。

顶部测量采用可点击作品卡的边界，底部测量采用「重试」文本节点。在 `cac894fe` 的 360 dp 基线上，首卡顶边是 659 px，末行从 595 px 移到 803 px，原位 1244 px 的「重试」退出视口，两种返回结果相同。[首屏](baseline-baozi-first.xml) · [系统返回前](baseline-baozi-system-before.xml) · [系统返回后](baseline-baozi-system-after.xml) · [顶栏返回前](baseline-baozi-toolbar-before.xml) · [顶栏返回后](baseline-baozi-toolbar-after.xml)

在相同的改版布局上，启用视口保护前，真实末行由 643 移至 803 px，页脚滚出屏幕。仅锁定视口，仍由 643 移至 691 px。结果页返回时还需恢复已折叠筛选区的测量值。以前重建采用 44 + 40 dp 的回退值，两行在这台设备上实测为 52 + 56 dp，差值正好是剩余的 48 px。

候选首卡顶边为 **411 px**，比同尺寸基线前移 **248 px / 124 dp**。此次在线列表的末行作品为《我家老婆來自一千年前》。[候选首屏](candidate-baozi-first.xml)

| 详情返回路径 | 卡片顶边，px | 重试文字顶边，px | 原始控件树 |
| --- | --- | --- | --- |
| 断网，系统返回 | 643 → 643 | 1292 → 1292 | [开卡前](candidate-baozi-system-before.xml) · [返回后](candidate-baozi-system-after.xml) |
| 断网，顶栏返回 | 643 → 643 | 1292 → 1292 | [开卡前](candidate-baozi-toolbar-before.xml) · [返回后](candidate-baozi-toolbar-after.xml) |
| 页脚失败后恢复网络，系统返回 | 643 → 643 | 1292 → 1292 | [开卡前](candidate-baozi-online-system-before.xml) · [详情已显示「开始阅读」](candidate-baozi-online-detail.xml) · [返回后](candidate-baozi-online-system-after.xml) |

设备回归通过固定站点数据触发第三页失败，打开末行并核对同一卡片和重试按钮，两种返回路径各允许 1 px 误差。最终发现卡顶边都是 158 → 158 px，重试节点都是 1264 → 1264 px。相同测试类覆盖首页失败页脚、首页/搜索追加分页后往返，以及输入新查询后重置。最初的一次搜索用例在提交第二个词时超时；该用例单跑成功，最终完整四项通过。[设备测试记录](position-instrumentation.txt)

## 复验命令

在分支根目录用仓库 Wrapper 构建，并对本次测试专用的 Android 14 设备安装两个 Debug APK。设备参数是 ADB 的目标序列号。

此次构建的 app Debug APK SHA-256 为 `C25F047E1AFCB7311A45E23C92B85DC55489AE1E8F6C81062E36FB0E628E3315`，设备测试 APK 为 `F6F0B60245801C6DA7CA8A756CCFADD03034581548D9FBB814BF02873433C66E`。Browse JVM 共 118 项通过，包括 10 个截图用例。仓库静态红线通过。

```powershell
.\gradlew.bat :feature:browse:verifyRoborazziDebug :feature:browse:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --offline --max-workers=3
.\scripts\check-redlines.ps1
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <serial> shell am instrument -w -e class com.raven.app.BrowsePositionAndroidTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```
