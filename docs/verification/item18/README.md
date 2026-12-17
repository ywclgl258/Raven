# 事项 18 · 导航、鸦巢和设置接续验收

基线为 `c88ab15d`，接续分支为 `ywclgl258/item18-navigation-continuation`。原浏览交付 `68121d04`、导航实现 `22e0e52b`、共享设计 `1ad10852` 都已在基线历史内。导航工作区 `dcda3884` 的两个父提交也均已纳入。只读导出其 11 个未提交路径（含删除的两个临时 Host），在本工作区检查并应用，再迁移剩余调用。源工作区补丁 SHA-256 为 `5b04221dd55d3751faecc0061dd58e771acb87ed56d9b6b9d3d4d3529a4a9aac`。

## 可复验的设备行为

Android 14 / API 34，独立 Debug 安装，320 dpi。手机窗口 720×1600 px，宽屏 2400×1600 px。

| 场景 | 操作与判据 | 记录 |
| --- | --- | --- |
| 系统回收下载子页 | 从下载通知入口打开，按 Home，`am kill` 后确认 PID 消失，从最近任务恢复。任务号相同，进程号改变。「离线下载」标题、子 Tab 和正文「还没有下载任务」同时出现，正文前后位置一致。 同一下载入口手动切到「本地导入」后再次杀进程，恢复时仍显示导入正文，顶栏返回可离开子页。 | [下载](download-process-restore.txt) · [显式切换后恢复](explicit-choice-restore.txt) |
| 跨顶级 Tab、断网播放 | 真正关闭设备网络。用测试 APK 的中性 MP4 写入正式 Media3 下载缓存及 Room 完成记录。鸦巢选下载 → 搜索 → 鸦巢，仍显示下载区。点完成卡的更多菜单时播放保持停止，返回并点卡片中心，视频进入详情、解出画面、播放进度超过 500 ms。系统返回落回下载。 | [仪器结果](offline-playback.txt) |
| 三个 PIN 窗口 | 实际设置页依次打开主 PIN、访客 PIN、关闭应用锁验证。每次从 WindowInspector 读取新窗口和宿主的 FLAG_SECURE，再按系统返回。手机底部 Sheet 与宽屏居中面板各测全局保护开、关两组，共 12 次。测试使用临时随机 PIN，并清理测试数据。 | [360dp](pin-360dp.txt) · [1200dp](pin-1200dp.txt) |
| 历史撤销 | 在正式历史库写入中性进度。点该条记录的删除，确认数据库记录消失，再点共享提示的「撤销」，检查同一 mediaId 的 8500ms 进度和删除入口均恢复。 | [仪器结果](history-undo.txt) |
| 下载列表和瀑布流 | 360dp 暂停视频行曾实测 123.5dp，超过现有回归的 120dp 上限。纵向内边距从 12dp 调为 8dp 后实测 115.5dp。长按拖选、两种布局回顶、菜单边缘点击和分组保存均复跑。 | [前后高度](compact-list-height.txt) · [4 项回归](navigation-downloads.txt) |
| 导航与设置 | 实测站内子搜索的顶栏和系统返回、纯顶级搜索无返回键、离线筛选页切换和设置账号分组的展开与折叠。 | [360dp 搜索](search-360dp.txt) · [1200dp 搜索](search-1200dp.txt) · [设置与筛选](settings-filters.txt) |

## 33 项逐条核对

以下条目编号与[集成验收总表](../../archive/UI_REMEDIATION_ACCEPTANCE.md)相同。表中“基线”表示复核本分支继承的实现。“消费端”指 player / reader 及其详情页，由各自交付分支独立复验。

| 项 | 本分支调用、证据与交接 |
| --- | --- |
| P0-1 | 发现结果的顶栏与返回位置由浏览基线交付。集成报告记录 360dp 顶栏合并和断网返回位置。 |
| P0-2 | 窄屏视频控制与全屏定位归消费端，原报告的 14dp 全屏键需在其候选复测。 |
| P0-3 | 主外壳、独立播放 Activity、历史、重复扫描、设置、站点账号六处调用正式 RavenSnackbarHost。取消临时样式，同时保留 collectHostNotices 替换消息和操作回调。共享组件按尚未消费的安全边距布置，Shell 的自适应 Scaffold 已消费导航区。播放、阅读业务内部的提示由消费端交付。 |
| P0-4 | LibraryHubViewModel 从当前导航条目的 SavedStateHandle 初始化并保存选中项。LibraryHubScreen 保留显式请求消费标记。设备覆盖同任务杀进程及跨顶级 Tab。 |
| P0-5 | LibraryDestinations 为子入口传初始标题与返回，点击其他子 Tab 后按当前内容更新标题，BrowseDestinations 对参数搜索传返回，纯顶层隐藏。设备覆盖两种搜索返回。 |
| P0-6 | 基线 RavenShellScaffold 同时用阅读器沉浸状态控制 AudioMiniBar 和无痕条。Shell 单测覆盖。播放音频期间的阅读器像素验收交消费端。 |
| P0-7 | 下载、收藏、本地导入的封面操作采用 RavenIconButton 的 visualSize，交互外层至少 48dp。播放器详情与阅读队列的历史点位归消费端。 |
| P0-8 | 智能片单高频标签使用 RavenCompactTagPill，忽略、包含、排除仍按原顺序循环。包含显示 ✓。排除用 ✕ 与高对比文字辨识，移除了旧手绘删除线。共享排除配色为 crimsonFill / inkPrimary。对比与最小热区由共享契约测试覆盖。 |
| P0-9 | 本地阅读缩略图及拖动预览的安全封面归消费端，API 34 的前后对照见总表。 |
| P1-1 | 完成卡仅保留更多按钮，点卡正文启动离线视频。暂停等状态仍有独立主操作与更多按钮。共享按钮把 30dp 视觉圆居中在 48dp 热区内，单侧留白为 9dp。真实播放器与缓存的验证见上表。 |
| P1-2 | 智能片单和封面按钮使用正式胶囊或 48dp 图标按钮。浏览标签由浏览基线提供。阅读 HUD、音声和播放器控件归消费端。 |
| P1-3 | 首页顶栏由浏览基线交付。音声、视频控制栏长标题验证归消费端。 |
| P1-4 | Explore 与 Library 各自保有视口作用域。浏览基线已验证发现媒体与站点层级、兴趣以及搜索会话切站。 |
| P1-5 | RavenNavigationActions 区分侧栏子页回根与根页重选，各 Tab 事件按目的地隔离。双栏宽度在实际内容区计算。840 与 1200dp 对照见浏览报告。 |
| P1-6 | 内嵌下载提供批量入口。下载、收藏、历史优先用 BackHandler 退出选择，选择时隐藏回顶，历史用浮动工具栏。下载列表、瀑布流有设备手势用例，收藏和历史的批量行为另有模块测试。 |
| P1-7 | 锁定视频的返回反馈和 RTL 阅读进度条归消费端。 |
| P1-8 | 漫画分享、站外打开、简介展开和视频同作搜索归消费端。 |
| P1-9 | LibraryMetricBadge 采用 crimsonFill / inkPrimary，复用共享等宽小字阶。磨砂语义边框在设计系统，阅读器两处当前页徽章归消费端。 |
| P1-10 | 压栈、出栈使用 RavenMotion.routeFadeEnter/Exit。push 旧页继续使用 KeepUntilTransitionsFinished，顶层切换及减动效保持无转场。 |
| P1-11 | 音声下载进度反馈归消费端。本范围的下载卡继续使用 RavenCrimsonProgressBar / RavenLinearProgress。 |
| P1-12 | 三个入口都直接传 RavenBottomSheet(secure = true)。共享组件保护独立弹窗，PinEditorState 保护宿主。关闭时恢复已有政策。12 次平台窗口检查见上表。 |
| P2-1 | 下载高级筛选、片单筛选、重复项展开和 PIN 超时用 RavenMotion.sectionExpandEnter/Exit。收藏 Tab、库行和账号状态色使用 chipColorTween。历史选择工具栏已有共享实现。进度和旋转仍使用各自数值动画与 Harmony 令牌。 |
| P2-2 | 下载计数、收件箱、订阅、收藏及统计角标等 label 字阶使用正式等宽预设。智能片单匹配数、重复扫描字节、局域网已选数、WebDAV 时间与大小继续使用对应正文级别的 tabular()。播放时间轴与缩略图的字号归消费端。 |
| P2-3 | 收藏瀑布流的角标菜单占用封面角落，省去底部独立 48dp 行。猜你喜欢列数和媒体比例见浏览基线。 |
| P2-4 | 鸦巢根重选分发给当前下载列表或瀑布流，其余 Tab 各自处理。片单卡与浏览骨架在基线。Profile 和影院模板的逐模板手势由集成组终验。 |
| P2-5 | 设置分组可搜索，隐私分组前置、线程有 2/3 选项，账号页保留输入边距。下载筛选与账号区有设备回归。条漫缩放归消费端。 |
| P2-6 | 共享环境光与星尘的降透明门控保留在设计系统。拆分后的 AGSL / 窗口测试覆盖降级判据。 |
| P2-7 | 库统计的圆角沿用 RavenShapes。扫描脚本和阈值按基线执行。消费端三处体积超限见下文。 |
| V-1 | 自适应外壳通过共享导航使用已选搜索字形，拆分后的设计测试继续覆盖。 |
| V-2 | 首页 Hero 与采样色由浏览及设计基线交付。 |
| V-3 | 倍速、画质胶囊的实际绘制与对比归消费端，设计系统保有共享色契约。 |
| V-4 | 播放中心键双圈归消费端。 |
| V-5 | 外壳沿用共享自适应导航，底栏、侧栏和抽屉的降透明绯红边色由设计系统实现。 |

## 测试拆分

原有 20 个测试方法按名称逐个对照，全部保留。RavenUnifiedSprintContractTest 的 10 项拆为排版 / 色彩 4 项与导航 / 窗口 6 项。RavenAgslAndBlurTest 的 5 项拆为 AGSL 4 项与窗口模糊 1 项。LibraryHubViewModelTest 原有 5 项拆到选择状态、片单操作、指标三个类，并新增一次从保存状态构造新 VM 的回归。各文件均在 250 行内。

## 构建与静态检查

| 检查 | 结果 |
| --- | --- |
| JVM 定向测试 | app 73、library 80、settings 106、designsystem 114，共 373 项，失败、错误、跳过均为 0。 |
| Debug、Lint、Detekt | 应用与测试 APK 均可组装。四模块 lintDebug 和仓库 detekt 退出 0。app 的三个 Lint 警告位于固定 targetSdk、BrowseViewport 的 Modifier 工厂、RavenShellScaffold 既有参数顺序。其余三个模块 Lint 各为零警告。 |
| 源码红线 | 全仓脚本退出 1，只有消费端三处已知体积超限。AudioWorkControls.kt 为 301 行，GalleryDetailContent 的函数为 91 行，GalleryHeroHeader 为 81 行。三份源文件与基线逐一比较相同，本分支 app、库、设置及共享测试没有新增命中。 |

## 独立复跑

在分支工作区执行 Wrapper。使用一台无既有主 PIN 和访客 PIN 的专用 Debug 测试设备。测试会为自己的临时条目写入并清理数据库和缓存。设备记录含两份已测 APK 的 SHA-256。[设备与网络](device.txt)

```powershell
.\gradlew.bat :app:testDebugUnitTest :feature:library:testDebugUnitTest :feature:settings:testDebugUnitTest :core:designsystem:testDebugUnitTest
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
.\gradlew.bat :app:lintDebug :feature:library:lintDebug :feature:settings:lintDebug :core:designsystem:lintDebug detekt
.\scripts\check-redlines.ps1
$device = 'emulator-5592'
$runner = 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
adb -s $device install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s $device install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s $device shell wm density 320
adb -s $device shell wm size 720x1600
adb -s $device shell cmd connectivity airplane-mode enable
adb -s $device shell svc wifi disable
adb -s $device shell am instrument -w -e class com.raven.app.CompletedDownloadPlaybackAndroidTest $runner
adb -s $device shell am instrument -w -e class com.raven.app.RavenHostSnackbarAndroidTest $runner
adb -s $device shell am instrument -w -e class com.raven.app.BrowseDownloadControlsAndroidTest $runner
adb -s $device shell am instrument -w -e class com.raven.app.SettingsPinWindowsAndroidTest $runner
adb -s $device shell wm size 2400x1600
adb -s $device shell am instrument -w -e class com.raven.app.SettingsPinWindowsAndroidTest $runner
adb -s $device shell wm size 720x1600
```

复跑真实进程恢复时，用以下命令进入下载子页。记录标题、正文和 PID。回到桌面并等待 Activity 停止后执行 `am kill`，确认 `pidof` 输出为空。从最近任务手动点回原卡片，不再传下载入口参数，核对新 PID、相同任务号及下载正文。

```powershell
adb -s $device shell am start -W -n com.raven.app.debug/com.raven.app.MainActivity --ez raven_open_downloads true
adb -s $device shell pidof com.raven.app.debug
adb -s $device shell input keyevent KEYCODE_HOME
adb -s $device shell am kill com.raven.app.debug
adb -s $device shell pidof com.raven.app.debug
adb -s $device shell input keyevent KEYCODE_APP_SWITCH
```
