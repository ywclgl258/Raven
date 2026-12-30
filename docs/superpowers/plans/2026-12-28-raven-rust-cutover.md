# Raven 全面切换 Rust 架构

**Rust 全量迁移已验收。** 项目方于 2026-12-28 确认这一基线。接下来以全面切换 Rust 架构为主线，持续把正常执行、失败恢复和兼容分支的业务决策统一到 Rust。

## 当前执行范围（2026-12-30 更新 · 路线 A 收口）

项目方于 2026-12-30 确认采用 **路线 A**：正式版 Android 以唯一 Kotlin/Compose UI（[MainActivityContent](../../../app/src/main/kotlin/com/raven/app/MainActivityContent.kt)）配合统一 `libraven_core.so`（既有 JNI 操作号 + Rust SQLite `raven.db` v20 + Rust `transport_v2.rs` + 39 个 `.wasm` 站点组件）作为最终生产架构，不再将主应用强切至独立 `raven-v2.db`。旧版本迁移、双写、回退合并、旧包兼容、第二套 UI 与桌面应用均不再推进。

接手批与第 1–5 批正式版业务切换已完成，全仓严格边界扫描（22 模块 / 2,270 生产源码文件）为 **`0` 违规 / `27` 条已登记平台桥**，生产代码 `OkHttpClient` 实例化为 **`0` 处**，且已完成第四 + 五批合并平板真机冒烟验收（见 [20261230-rust-cutover-final](../acceptance/20261230-rust-cutover-final/verification.md)）。下文 5.4–5.8 为历史记录。

## 目标与当前起点

- **Rust** 持有业务状态，执行站点协议、网络、存储与任务调度，决定选路、重试、取消、恢复和降级。向界面返回状态，向平台发出明确的操作指令。
- **Kotlin / Compose** 提交用户意图、呈现状态、处理交互。Android 桥负责权限、Keystore、WebView、SAF、WorkManager、Media3 等系统调用，将执行结果交回 Rust。凭据继续由 `SessionVault` 管理。
- **当前 Android** 仅开发 Android，Debug 与 Release 共用正式版 [MainActivityContent](../../../app/src/main/kotlin/com/raven/app/MainActivityContent.kt)（`MainContent`、`RavenHostTheme` 和既有导航），无第二套 UI 或切换开关。工程保留原 21 个模块和 `:shared:core-bridge`。主应用继续通过 `SiteBootstrap`、既有 JNI 与 `raven.db` 逐步切换，独立引擎数据库未合并。
- **共享核心** 由统一 Rust 动态库 `libraven_core.so` 共同导出 JNI 与 UniFFI 接口，并随包提供 39 个活跃站点的 Rust WASM 组件。此前[逐站覆盖](../acceptance/20261229-host/sites.md)记录站点接入、目录和筛选能力，不能替代正式页面的逐站联网验收。

## 第一批 · 后台更新通知已切换

[后台维护任务](../../../app/src/main/kotlin/com/raven/app/RavenBackgroundMaintenanceWorker.kt)和[通知桥](../../../app/src/main/kotlin/com/raven/app/RavenUpdateNotifications.kt)使用 [Rust 操作 727](../../../rust/raven-parsers/crates/raven-core/src/media/service.rs) 的三个新增子命令。原 `MAINTENANCE` 报文、维护周期和通知渠道保持不变。每一步只传计数和开关，内容、账号和凭据均不进入报文。

| Rust 子命令 | 判断依据 | Android 执行结果 |
|---|---|---|
| `UPDATE_DISCOVERED` | 订阅和追更的新增数独立判断，避免求和溢出。负数为无效输入 | 未运行同步或没有新增时结束。有新增时重读一次最新设置 |
| `UPDATE_VISIBILITY` | 关闭通知则跳过。应用锁、隐身或防截屏任一开启则要求遮蔽 | 跳过时不查未读。否则以 `includeUnlocked = false` 读取一次未读数 |
| `UPDATE_NOTIFICATION` | 未读数非正则跳过。保留上一步遮蔽要求，桌面图标伪装也会触发遮蔽 | 系统权限或通知开关不允许时直接退出。允许时读取图标状态并请求最终决策，按指令跳过、显示通用文案或显示未读数 |

Rust 未返回可解码的决策时，Worker 记录失败并结束通知步骤，不影响其他维护步骤。取消继续向上传播。回退时成组还原 Worker、通知桥和对应 Rust 子命令，不需要转换数据或重新发布站点包。

2026-12-28 验证结果如下。

- Rust 工作区 `rust/raven-parsers` 全特性测试 840 项通过，覆盖 16 组设置、零未读、异常标志、截断与多余报文。
- [Worker](../../../app/src/test/kotlin/com/raven/app/RavenBackgroundMaintenanceWorkerTest.kt)、[通知](../../../app/src/test/kotlin/com/raven/app/RavenUpdateNotificationsTest.kt)和应用壳的 JVM 测试切换前 22 项通过，切换后同组 24 项通过。新增两项覆盖无效计数和桌面伪装。
- API 34 x86_64 模拟器用未开启遥测的 Debug 包单跑[通知 JNI 测试](../../../app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt)通过。整组中 3 项旧测试需要原生计数，以 `-Praven.testInstalledBase=true` 开启测试遥测后 6 项均通过。模拟器只验证打包后的 JNI 行为，系统通知内容和权限由 Robolectric 检查。
- 默认 ARM64 Debug 构建、`:app:lintDebug`、`:detekt`、红线和统计校验通过。APK 内原生库与 Cargo 产物的 20 个有文件内容的可加载区段逐一匹配。严格边界扫描为 0 条违规、25 处登记桥接。本轮未在 ARM64 平板上安装或运行应用。

## 第二批 · 公开站点的通用只读选路已切换

[PublicSitePlugin.attempt](../../../app/src/main/kotlin/com/raven/app/PublicSitePlugin.kt) 在默认宿主中调用 [Rust 操作 874](../../../rust/raven-parsers/crates/raven-core/src/sites/public_route.rs)。该操作只在宿主注册，隔离进程仍用已有协议。仅传事件名和状态标志，网址、账号、凭据及响应正文不进入选路报文。

| 时机 | Rust 决策 | 宿主动作 |
|---|---|---|
| 调用前 | 有对应宿主实现时，检查当前会话是否要求宿主、站点是否限定宿主、网络与认证门槛及年龄确认。仅有工作进程实现的能力单独处理 | 调用选定的一方。没有宿主实现时不读取宿主会话 |
| 成功返回 | 再检查是否需要宿主接管 | 接受结果，或丢弃公开结果并调用宿主一次 |
| 异常返回 | 取消、受信索引失败与追更目录截断保留原异常。其他站点错误按宿主能力处理。非站点异常仅在有宿主实现时触发停用及回退 | 协程取消立即抛出。宿主回退在工作进程的异常捕获范围之外执行。决策缺失或格式错误时中止，不重放请求 |

写入沿用资格检查，失败不走读取回退。专用入口的后续切换见下文。本次未修改下载包、固定摘要或最低宿主版本。需要回退时先撤回宿主对 874 的调用，再移除操作注册，站点数据格式保持不变。

[Rust 契约](../../../rust/raven-parsers/crates/raven-core/tests/public_site_route.rs)覆盖 32 种入口组合、返回前会话切换、纯工作进程能力、错误类别及非法报文。Rust 工作区全特性测试 844 项通过。切换前后同组 JVM 测试各 50 项通过，包含[公开站点](../../../app/src/test/kotlin/com/raven/app/PublicSitePluginTest.kt) 21 项、评论及互动 11 项、账号列表 11 项、调用策略 7 项。

### 2026-12-28 同机对照

同一台 API 34 x86_64 模拟器分别运行保存的旧 Debug 包和当前包。两版使用相同的离线响应、v3 索引和测试 APK。[逐项对照](../acceptance/20261228-routing/routes.csv)共 170 项。两版的观测一致，166 项已核验，4 项受阻。78 个链接解析场景不涉及 HTTP，88 个已核验读取场景逐项比较请求数。详见[统计口径与复查方法](../acceptance/20261228-routing/verification.md)。

### 四站观测

以下四站取自[历史回放](../acceptance/20261228-next/replay.csv)的 `pilot` 分组，合并全站回放中的同站记录。待测数量沿用[待测表](../acceptance/20261228-next/pending.csv)。

| 站点 | 宿主直接完成 | 工作进程完成 | 工作进程后回退宿主一次 | 待测 |
|---|---:|---:|---:|---:|
| hanime1 | 2 | 2 | 3 | 16 |
| mangacopy | 2 | 4 | 3 | 24 |
| asmr100 | 2 | 2 | 3 | 22 |
| copynovel | 2 | 2 | 3 | 24 |
| 合计 | 8 | 10 | 12 | 86 |

8 项直达宿主均为链接解析。12 项回退来自各站搜索异常与列表 429、503。转交次数与 HTTP 请求数分别记录。四站 10 项正常样本中，基础包向本地夹具发出 18 次请求，更新包工作进程发出 26 次，宿主没有重试。切换前后都多出的 8 次请求集中于拷贝漫画列表、搜索、图集和拷贝小说详情，各多 2 次。

[按用途拆分](../acceptance/20261228-http/discovery.csv)后，基础包和工作进程除配置探测外各 14 次。四个场景各多一次镜像发现和一次版本查询。刷新间隔按插件实例计算，工作进程每次调用重新创建插件。本轮保留匿名探测及现有隔离边界，不跨调用共享插件实例或会话。

### 第二批进展 · HTTP 响应与缓存

[Rust 操作 656](../../../rust/raven-parsers/crates/raven-core/src/network/http_redirect.rs)接管 3xx 响应的处理顺序、方法与请求体的保留规则、跳转上限和媒体直链查询资格。[操作 623](../../../rust/raven-parsers/crates/raven-core/src/network/http_cache.rs)新增缓存读取决策。Android 解析地址、核对直连范围、清理跨域凭据、执行请求并关闭响应。回退时成组还原客户端和 Rust 操作，保留原缓存格式和旧指令。

[本轮验证](../acceptance/20261228-http/verification.md)中，切换前后网络契约各 76 项通过，切换后网络模块 227 项、Rust 工作区 849 项通过。模拟器在本地 HTTP 服务上验证了 303、仅读缓存和 304。与 874 批次对照，170 条签名回放的路由、回退、请求数和受阻状态保持一致。

### 第二批进展 · 站点专用入口与隔离请求

[操作 874](../../../rust/raven-parsers/crates/raven-core/src/sites/public_route.rs)增加五个入口事件。直接使用宿主时保留首页多次更新、解锁结果的一次性消费和章节解码，错误不发给工作进程重试。返回 `START` 时仍要执行通用读取策略，不能据此直接调用插件。

[操作 875](../../../rust/raven-parsers/crates/raven-core/src/sites/public_call.rs)统一 [SiteCallPolicy](../../../app/src/main/kotlin/com/raven/app/SiteCallPolicy.kt) 的调用预算、可信索引资格、单次请求时限、读取会话和匿名视频页首次断连恢复。宿主仍校验来源、请求头、登录和提交内容，扣减请求额度，执行网络调用并传递取消。回退时同步还原对应宿主调用和 Rust 注册，不改站点包与数据格式。

[本轮验证](../acceptance/20261228-entry/verification.md)覆盖 Rust 工作区 855 项、站点及进程池 JVM 71 项。四站同一测试包分别运行旧宿主、仅切换专用入口的宿主和最终宿主。三版均通过额外的拷贝小说正文、缓存与受限分卷检查，原 14 项请求计数逐条一致。

### 第二批进展 · 凭据、限流与失败处理

[操作 657](../../../rust/raven-parsers/crates/raven-core/src/network/credentials.rs)统一账号 Cookie 作用域、插件请求头资格和每次跳转的凭据处理。[操作 658](../../../rust/raven-parsers/crates/raven-core/src/network/pacing.rs)根据请求方法、代次和显式凭据选择并发额度，同时处理冷却和间隔抖动。主机锁、协程等待、会话读取及 HTTP 头的实际修改保留在 Android。

[本轮验证](../acceptance/20261228-network/verification.md)复现并修复了旧验证 Cookie 残留、过期请求借用新验证会话和冷却时间溢出。请求、响应、失败和浏览器头的 Kotlin 对照逻辑已移至测试目录。若需回退，成组还原网络模块和 Rust 操作，并保留这三项回归测试。匿名配置探测继续隔离，未跨插件实例复用会话。

### 第三批进展 · 播放失败与首帧恢复

[操作 728](../../../rust/raven-parsers/crates/raven-core/src/media/playback_recovery.rs)按错误类型、HTTP 状态、字幕合并结果和来源决定重试顺序、暂停与提示。连续无首帧时先重绑表面，仍失败再尝试同清晰度备用源或建议降画质。Android 负责有界读取异常链、监听轨道、操作 Media3 和呈现文案。备选流和降画质候选由 [705](../../../rust/raven-parsers/crates/raven-core/src/media/stream.rs) 选择。

[本轮验证](../acceptance/20261228-playback/verification.md)覆盖循环异常、恢复顺序、离线限制、组合选流与模拟器实播。回退时成组还原播放器桥和 Rust 操作，保留异常链终止保护。当时保留的初始选流与地址刷新兼容分支已在下文的后续切换中移除。

### 第三批进展 · 文件领取、选流与过期地址刷新

[文件任务](../../../core/media/src/main/kotlin/com/raven/app/core/media/download/file/FileDownloadEngine.kt)把代次交给 [858](../../../rust/raven-parsers/crates/raven-core/src/media/download_schedule.rs) 核对，领取、重试、继续和完成通知均要匹配。操作 `729` 分配重建任务的创建时间、检查文件名和清单。Rust SQLite 变更 `704` 拒绝在清单读取期间已经变化的任务。沿用原数据库、文件和清单格式。

[操作 705 和 730](../../../rust/raven-parsers/crates/raven-core/src/media/stream.rs)统一初始选流、刷新匹配、缓冲档位和刷新资格。没有有效响应时不再通过 Kotlin 再选一次。刷新失败保留当前视频，取消和手动切换遵守当前播放代次。

[验证记录](../acceptance/20261228-file-stream/verification.md)包含切换前复现的 6 个失败样本、复核时补充的缓冲异常样本、三个进程中断点、独立媒体包与应用实播。回退需同时还原 Android 桥、对应 Rust 操作及 SQLite 变更登记，保留旧任务不能覆盖新任务的回归测试。历史数据无需降级转换。

## 第四批 · 数据库启动和中断恢复

[操作 569](../../../rust/raven-parsers/crates/raven-core/src/database/cutover.rs)在 Rust 内先判定恢复阶段，再决定能否建库、升级和发布连接。[Android 桥](../../../core/database/src/main/kotlin/com/raven/app/core/database/DatabaseCutover.kt)只传递私有路径、时间和操作类型。保留历史 v20 文件及五种日志阶段。异常快照日志、主库损坏和同目录更名失败均有[回归记录](../acceptance/20261228-database/verification.md)。

[原生查询](../../../core/database/src/main/kotlin/com/raven/app/core/database/RustNativeQueries.kt)已移除 Room 的 `NativeQueries` 接口和生成器入口。115 个查询方法使用类型明确的 SQL 与参数。片库搜索直接传参，JDBC 对照测试复用生产写入的参数展开逻辑。生产代码只使用普通 Kotlin 记录和查询接口。

### 第四批进展 · Room 退至对照测试

[数据库构建检查](../../../core/database/build.gradle.kts)以 v20 为固定参照，检查两种变体的生产编译与运行依赖。[测试夹具](../../../core/database/src/testFixtures/kotlin/com/raven/app/core/database/RavenDatabase.kt)保留旧库回读及写入对照。WorkManager 自用的 Room 只管理后台任务。[验证记录](../acceptance/20261228-room/verification.md)包含 API 24、25、34 各 47 项，覆盖两次重开、偏好导入、失败回滚与备份恢复。API 34 另外执行 21 项应用对照和 5 项压缩包检查。

回退构建方式时同时还原依赖、记录映射和测试代码。

回退应用前先关闭数据库句柄。已写入新记录的主库继续作为回读来源。主库损坏、快照带有未封存日志或处于未完成阶段时保留所有文件，禁止启动旧路径自动删除快照。

## 第五批 · 跨端核心与插件

[首轮对照](../acceptance/20261228-v2/verification.md)已完成。独立 v21 库由 Rust 统一接管收藏读取、隐私策略恢复和增量修改。两端共用一次写入、两次重开、完整中文搜索结果、失败和取消检查。队列溢出后补发刷新信号。Windows 和 API 24、25、34 的 39 个 WASM 组件按清单顺序逐项对照身份、名称、类别、版本和离线回复。两个冻结站只在本地历史记录中出现。

| 顺序 | 切换范围 | 对照与退出条件 |
|---|---|---|
| 5.2a | [启动、预连接与选站](../acceptance/20261228-navigation/verification.md) | 已验证默认站与上次站点的优先级、无痕、隐藏、冻结、六类导航顺序和未加载状态。默认 Android 的个性化置顶与频次排序保持原实现 |
| 5.2b | [跨端浏览与分页](../acceptance/20261228-feed/verification.md) | Rust 已接管首页、列表和搜索。六类代表插件离线回放，真实 ARM64 与桌面验证空页、排序和标签，冻结与隐藏站点被拒绝。各站在线变更仍需单独复核 |
| 5.2c | [历史记录打开](../acceptance/20261228-records/verification.md) | 已接通收藏、已完成下载与对应搜索结果。两个冻结站只读本地记录与文件。平板实测文件缺失、无权限及恢复 |
| 5.3a | [下载队列记录](../../../rust/crates/raven-db/src/library.rs) | Rust 已持久化任务摘要、进度和保留状态。隐藏站点不参与清理，重开恢复列表及检索。后台任务续传仍需单独验证 |
| 5.3b | [片库集合](../acceptance/20261228-collections/verification.md) | 普通书架、智能书架、订阅和统计已由 Rust 持久化或计算。重开、隐藏恢复、关联删除、系统书架保护和搜索刷新已验证。[未收藏的已完成下载](../acceptance/20261229-smart-offline/verification.md)已接入，验证重开和离线切歌 |
| 5.3b | [跨来源智能书架](../acceptance/20261229-smart-catalog/verification.md) | 可选壳补齐普通书架、进度及未完成下载。两个 Rust 工作区共用章节归并、完成判断和筛选计数，验证 500 项上限、过期点击与零收藏音频从历史到离线 |
| 5.3b | [默认片库直接读取](../acceptance/20261229-native-catalog/verification.md) | Rust 读取 v20 的作品和标签，首页按批返回数量与预览，详情按单项规则返回作品。保留旧标签与超大结果的兼容路径 |
| 5.3c | [阅读进度与正文](../acceptance/20261228-reader/verification.md) | 进度、章节恢复、隐私检查与正文解析已接入 Rust。离线插件回放通过。待补实网、平板完整阅读界面与后台任务恢复 |
| 5.3c | [本地图集与文档授权](../acceptance/20261228-documents/verification.md) | 已打通只读关联、自然排序、重开、撤权与重新选择。API 24、25、34 系统选择器和 API 34、37 独立包验证跨进程读取。默认入口和 v20 主库保持不变 |
| 5.3d | [文件续传与中断恢复](../acceptance/20261228-transfer/verification.md) | 默认音频和多平台文件下载共用 Rust 范围与断点校验。Windows、API 24、34 强停后续传通过。音轨与小说的调度验证见下文 |
| 5.3d | [音轨下载与队列调度](../acceptance/20261228-audio/verification.md) | 共享播放器已接入整部下载。Rust 重取插件音轨、检查请求与跳转、执行和恢复任务。Windows 启动及重试、Android 唤醒去重和离线切歌路径已分段验证 |
| 5.3d | [连续播放、下载与重开](../acceptance/20261228-audio-live/verification.md) | 播放与下载共用引擎网络池。API 24、34 通过本地 HTTPS 验证 403 换址、原工作请求重开续传、双轨摘要和离线播放。生产联网约束保持等待 |
| 5.3d | [小说阅读与整本下载](../acceptance/20261229-novel/verification.md) | 两个小说插件通过 Rust 本地回放。API 24、34 从智能书架打开作品，经 WorkManager 下载三章，重开后离线续读、切章和读取插图。中断后原任务只补下未完成的插图章。平板系统拒绝安装本批独立包 |
| 5.3d | [Rust 文件调度](../acceptance/20261229-file-dispatch/verification.md) | 私有音轨和小说由 Rust 选择到期任务。Windows 实际运行时验证正常下载、强停、主动关闭和重开，连续两章已完成时只补插图章。Windows 另一实例在已有目录锁时不请求站点。Android 同名系统请求结束后复查并补交，字节进度变化不重复提交 |
| 5.3d | [浏览卡片、在线播放和 HLS 代理](../acceptance/20261229-live-work/verification.md) | 卡片复用 Rust 作品路由。共享播放器从一次插件详情取得流、头、字幕和音轨下载凭证，操作 705 与可选壳共用选流算法。独立包已补验 API 37 平板的文件调度与片库快照 |
| 5.4 | 新架构数据与入口 | [Android Rust 首页](../acceptance/20261229-rust-home/verification.md)已接入 v2 Debug 的正常启动。通过主用户解锁后进入共享 Compose 界面，使用独立 Rust 数据库与任务调度，不自动导入旧偏好。一次平板独立包验证通过，覆盖数据层。主界面尚未在平板上实际运行。 |
| 5.5 | [系统请求与共享首页](../acceptance/20261229-launch/verification.md) | 下载、片库、分享、搜索、继续上次、继续阅读和无痕切换接入新首页。Rust 判定站点、作品和可见性。本轮平板独立包 1 项通过。活动音频和收件箱见 5.6 |
| 5.6 | [跨站搜索、订阅和音频](../acceptance/20261229-discovery/verification.md) | Rust 决定可搜索站点、分批请求、翻页、失败重试、订阅与已读写入。共享界面可手动刷新收件箱，Android 通知复用已有音频会话。平板独立包一次通过。真实联网、通知点击和系统播放未覆盖 |
| 5.7 | [默认入口、目录、会话和后台](../acceptance/20261229-host/verification.md) | Android 两个变体共用新入口。Rust 接管目录、带条件的请求、账号请求范围、设备隐私叠加和后台订阅资格，接入连载目录和视频回跳。 |
| 5.8 | [Android 单库](../acceptance/20261229-single-core/verification.md) | JNI 与 UniFFI 共同导出，合并前的 371 个接口全部保留，ARM64 原生库同口径压缩后减少约 3.57 MB。 |
| 5.9 | [Android 唯一界面](../acceptance/20261230-android-home/verification.md) | 删除替代界面、专用测试和桌面应用。保留正式版 Kotlin 导航和统一 Rust 核心 |

所有后续接入以正式版 Android 页面为准。逐项核实站点、播放、订阅和下载任务实际调用的 Rust 服务。独立桥接接口及组件打包结果不能代替页面业务验收。

### 正式变体体积与宿主依赖

[5.7 初始估算](../acceptance/20261229-host/verification.md)发现双库加插件已经超过去字体预算。[5.8](../acceptance/20261229-single-core/verification.md)已在一个 Android 动态库中保留平台 JNI 与共享接口。Wasmi 负责平台基础包，Wasmtime 加载站点组件。两种 ABI 的校验和隔离要求仍保留。

项目方确认无需继续优化体积。后续优先推进功能接入与平台调用，保留签名和安装校验。

### 5.4 已停止推进的历史分支

[双库副本](../acceptance/20261229-db-copy/verification.md)、[停写保护](../acceptance/20261229-write-gate/verification.md)、[默认启动](../acceptance/20261229-startup/verification.md)与[回退差异检查](../acceptance/20261229-rollback/verification.md)保留原记录。双边比较已实现，不再开发第三份合并库，也不把旧版验证作为新产品准入条件。

跨批次也要检查浏览、搜索、推荐、阅读、账号、备份和同步。沿用户操作从界面追到实际执行者，确认分页、排序、会话隔离、冲突合并和失败恢复都有唯一的业务规则来源。新增能力优先写在 Rust，不再给 Android 和 Windows 各写一套策略。

## 如何判断每批完成

核对新架构成功与失败分支的实际执行者，记录入口、输入、结果、系统调用和仍未覆盖的路径。以一次阶段性平板验证为准，明确独立包能够验证的范围。编译成功不代表界面已在真机实际运行。

历史依据见[四梯队迁移记录](../acceptance/four-tier/20261226/verification.md)。[近期复核](../acceptance/20261228-next/verification.md)的 166 个已核验、4 个受阻、687 个未覆盖场景均属于签名更新回放。它们用于安排插件回归，不能换算为 Rust 迁移完成率。宿主接手也不能单独证明业务由 Kotlin 执行。性能采用同机、同变体对照，单列进程首次播放。
