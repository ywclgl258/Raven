# 构建问题与复现入口

本轮使用 PowerShell 7、JDK 17 及仓库 Wrapper。在本机由 `gradle_run.py run --workflow … --scope targeted|broad --question … -- .\gradlew.bat <任务> --max-workers=3` 管理临时输出。以下按验证问题合并相同输入的多次尝试，表中列主要任务。每次产生的完整构建日志不随仓库交付。

## Android、站点与存储

| 核对问题 | Wrapper 任务或参数 | 结论 |
|---|---|---|
| 巡检能否在发请求前校验 JNI 和契约？ | `:tools:site-canary:run --args="--self-check"`、`:tools:site-canary:installDist` | 通过。独立进程指向空库目录时启动失败，保留加载错误 |
| 可移植解析器与隔离夹具能否构建？ | `:tools:site-canary:workerTest`、`:tools:site-canary:bundleSites` | 通过。使用 samplefeed 和 hohoj 签名来源参数 |
| 库恢复、排序和设备测试能否编译运行？ | `:core:database:testDebugUnitTest`、`:feature:browse:testDebugUnitTest`、`:core:database:assembleDebugAndroidTest` | 缓存不全的离线尝试失败，恢复正常依赖解析后通过 |
| 旧版拷贝漫画能否独立复建？ | 历史源码目录的 `:tools:site-canary:bundleSites` | 通过。单独核对旧包与现包摘要不同 |
| 两套清单隔离 APK 是否分别可构建？ | `:app:assembleDebug :app:assembleDebugAndroidTest` 加 `-Praven.siteTestAssets=../build/site-isolation/v2` 或 `v3` | 通过。每套只使用自己的 index.json |
| 首屏、点播首帧和切站 UI 测试能否编译？ | `:app:compileDebugAndroidTestKotlin`、`:app:assembleDebugAndroidTest` | 通过。运行时的导航和滑动计时问题另行复测 |
| 账号切换、图片、4KHD、可移植工作进程是否通过？ | `:sites:video:test :sites:gallery:test :feature:settings:testDebugUnitTest :tools:site-canary:workerTest` | 定向及后续完整 JVM 测试通过 |
| 菜单、首帧和文件中断夹具修订后能否生成测试包？ | `:app:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest` | 通过 |
| 能否复建同版对照 APK？ | 基线独立目录 `:app:assembleDebug -Praven.rustAbis=x86_64` | 通过，1.2.6-debug / 63 |
| 四站签名更新、微件重开、文件恢复能否构建与回归？ | `:app:assembleDebugAndroidTest :feature:widget:assembleDebugAndroidTest :core:media:testDebugUnitTest --tests "*FileDownloadRecoveryContractTest"` | 首轮会话依赖未解析，补齐后编译通过，文件恢复 2 项通过 |
| 有新 WAL、主库已写入相同行数的新进度时会否被回退？ | `:core:database:testDebugUnitTest` 过滤 NativeSqliteConnectionTest、CutoverDatabaseTest，另打包 API 27 兼容组 | 两组 JVM 共 28 项通过。对照设备结果见逐方法表 |
| 快照的版本及身份、自检、默认入口和 v3 回放能否一起构建？ | `:core:database:testDebugUnitTest :tools:site-canary:run --args="--self-check" :app:assembleDebug :app:assembleDebugAndroidTest` | 通过 |
| 两次重开、目录跳转、视频队列能否重新打包？ | 默认壳的 `:app:assembleDebug :app:assembleDebugAndroidTest` | 通过。拷贝章节夹具补齐后另打 v3 |
| 独立副本能否运行全部 JVM 套件并生成 Debug？ | `-p .scratch/verify-next` 加下方 JVM 任务和 `:app:assembleDebug` | 通过，见 [JVM 报告](jvm.csv)，首轮副本与后续修订的差异见独立复核 |
| ARM64 独立测试包和原生计数版能否生成？ | `:core:database:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest`，另以 `-Praven.testInstalledBase=true` 构建 Debug | 通过。计数版只在专用模拟器安装 |
| 滑动时钟、常用取消置顶、默认 Android 能否恢复编译？ | 去除可选端开关后 `:app:assembleDebug :app:assembleDebugAndroidTest` | 通过 |
| 静态检查、截图和基线配置能否通过？ | `detekt lintDebug verifyRoborazziDebug :app:verifyBaselineProfile --continue` | 首轮数据库 Lint 报 API 26 限制。区分 Android 和 Windows JVM 后，数据库 Lint 与 28 项回归通过 |

## 可选端

| 核对问题 | Wrapper 任务或参数 | 结论 |
|---|---|---|
| 共享层、Windows 和站点契约能否编译并通过？ | `-Praven.v2=true`，各共享模块 `compileAndroidMain`、`compileKotlinDesktop`、`desktopTest`，`:core:model:test` 过滤 SiteManifestTest，`:apps:windowsApp:compileKotlin :apps:windowsApp:test` | 首轮暴露清单循环初始化，改为按需索引后通过。桌面端 55 项见 [desktop.csv](desktop.csv) |
| Android 桥接、DI 与基线配置能否在可选端通过？ | `-Praven.v2=true`，LegacyMedia3OfflineBridgeTest、AppDiGraphTest、`com.raven.app.v2.*`、`:feature:widget:compileDebugKotlin :app:verifyBaselineProfile` 和两份 Debug APK | 通过。API 34、36 另查方法状态 |
| 错误 WASM 身份能否在注册前拒绝？ | 重建 Rust 库、生成绑定、`:shared:core-bridge:desktopTest`，两端重新编译 | 通过。错误 ID 或类型后注册列表不变 |

## 集成检查复现

对应 [local-gate.ps1](../../../../scripts/local-gate.ps1) 的 Full 任务和 [verify-v2.ps1](../../../../scripts/verify-v2.ps1) 的编译及测试任务拆开运行，以便审阅各自的验证结果。未调用正式发布或缩减版打包任务。下列为仓库复现命令，复现设备组须预先选定专用 Debug 设备。完整站点资产参数见[离线验证说明](../../../../scripts/README-site-validation.md)。

```powershell
pwsh -File scripts/audit-stats.ps1 -Verify
pwsh -File scripts/check-redlines.ps1
pwsh -File scripts/audit-r8.ps1
pwsh -File tools/plugin-bench/check-rust-boundary.ps1 -SelfTest
pwsh -File tools/plugin-bench/check-rust-boundary.ps1 -Strict
.\gradlew.bat :core:model:test :core:common:test :core:site-spi:test :sites:audio:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:novel:test :tools:site-canary:test testDebugUnitTest detekt lintDebug verifyRoborazziDebug :app:verifyBaselineProfile :app:assembleDebug --continue
cargo test --locked --manifest-path rust/raven-parsers/Cargo.toml --workspace --all-features
cargo test --locked --manifest-path rust/Cargo.toml --workspace
python -B -m unittest discover -s tools/site-canary/tests
python -B -m unittest discover -s deploy/update-server/tests
python -B -m unittest discover -s scripts/tests
```

两个 Cargo 工作区在本机使用缓存，加了 `--offline --jobs 2`。Windows 更新器测试使用 Git 自带的 OpenSSL。仅核对测试产物和受控进程退出结果。工作流、Linux 专用文件锁和真实发布流程需要各自的运行环境。

## 补充验证与问题记录

| 阶段 | 发现、变更与验证 |
|---|---|
| 数据保护 | 旧分支在改名失败时丢失目标文件。独立 SQL 复核还发现只检查表和行数会接受错误的版本或身份。修订后覆盖损坏副本、遗留 WAL、行数不变但进度更新、主库丢失、初始化和双重打开 |
| 隔离 | 首轮 ASMR100 公开描述与宿主账号菜单顺序不同。分别比较工作进程协议描述和安装后菜单。拷贝漫画目录补全惰性跳转目标，图集补齐章节分组响应。在受控响应中拒绝正常路径意外回退 |
| 反馈 | `:sites:video:test --tests "*HohojSitePluginTest" :tools:site-canary:workerTest :tools:site-canary:bundleSites` 验证合法首图被无效懒加载图遮蔽的样本，通过。两套 `:app:assembleDebug :app:assembleDebugAndroidTest` 分别重建。脱机缓存、503 重试、WebP、Referer、无 Cookie 和无 Authorization 由 HohojCoverAndroidTest 检查 |
| 浏览 | 首轮 API 27 小屏测试导航器未实现 openVideo，点击后抛异常。补上详情路由并验证目标 ID。分类排序通过写入独立 DataStore 后关闭并重新打开验证 |
| 传输 | 普通包没有调用计数，计数包实测回环读取已走原生路径。更正旧的零调用假设，普通包和严格计数包均检查回环 10 次请求及 1 次复位。严格包另核对操作 811 的成功和失败计数增长，以及 5 个边界用例 |
| 计时 | 早期虚拟时钟和模拟器中断的调试批次独立留存，未计入完整对照。修复触摸期间的 Compose 时钟后，只有完整方法和逐样本状态才能进入汇总。饱和比例标为 ceiling_limited |
| 锁屏 | 首轮模拟器因未显示系统锁屏而失败，确认锁屏生效后重跑，完整记录见 [playback.csv](playback.csv) |

首次设备失败、修复后复测与早期独立副本分别保留。设备表只统计完整验过的组，不能从该表推断所有尝试一次通过。应用层使用指定模拟器的 `adb -s <serial> shell am instrument -w -r -e class <类名或方法> com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`，独立包按自身 instrumentation 入口运行。避免在多个设备上无差别使用 connectedDebugAndroidTest。

## 验证问题索引

以下问题由同一 `gradle_run.py` 工作流交给 `.\gradlew.bat`，对应的主要任务和复查过程见上表。问题按主题排列，对同组失败与修复后的复跑合并记录。

| 具体问题 | 结果 |
|---|---|
| 巡检自检和契约是否通过？ | 通过，缺库独立负例按预期失败 |
| 隔离插件夹具能否构建？ | 通过 |
| 数据库恢复、分类排序及设备测试能否编译通过？ | 离线缓存不全，恢复正常依赖解析后通过 |
| 旧版拷贝插件能否独立复建？ | 通过，使用历史 SPI |
| 双清单隔离测试包能否构建？ | 两套均通过 |
| 首页首帧冒烟、切站界面及 v3 能否编译？ | 通过 |
| 多平台编译和 Windows 测试能否通过？ | 首次清单循环初始化失败，修复后通过 |
| 账号切换和图片夹具、可下发解析器及插件全集是否通过？ | 通过 |
| 修复菜单与计时后，v2 及文件重启测试包能否构建？ | 通过 |
| 基线 9be4c633 能否从空目录独立构建用于计时的 1.2.6 Debug？ | 通过 |
| 四站签名回放和 v3 设备包能否编译，文件恢复 JVM 是否通过？ | 首次存在会话引用未解析，下一轮通过 |
| 补全离线会话依赖后，更新回放、微件及文件恢复能否通过编译和定向测试？ | 通过 |
| 修复循环初始化后，共享层、Windows 和站点契约能否通过？ | 通过 |
| 可选 Android 桥接、注入图和基线配置能否验证并生成 x86_64 Debug？ | 通过 |
| 中断迁移有新 WAL 时能否恢复，API 27 兼容包能否编译？ | 通过。孤立的未封存 WAL 会阻止覆盖 |
| 库版本与身份校验、巡检 JNI、v3 回放和默认入口能否通过？ | 通过 |
| WASM 错包能否在注册前被拒绝，两端编译及测试能否通过？ | 通过 |
| 默认 Android Debug 和两次重开后的目录跳转、队列测试能否构建？ | 通过 |
| 独立源码副本能否通过 21 模块 JVM 回归并重建 1.2.6 Debug？ | 通过，12 项可选基准跳过 |
| 补齐拷贝漫画分组章节回包后，v3 设备测试能否重新打包？ | 通过 |
| ARM64 独立数据库与媒体测试包、模拟器计数版能否构建？ | 通过 |
| 真实滑动时钟和长按取消常用能否构建，恢复默认 Android 配置？ | 通过 |
| 21 模块 Detekt、Android Lint、Roborazzi 和基线配置是否全部通过？ | 首轮未通过数据库 Lint，修复后通过 |
| API 24 和 25 的替换分支能否通过数据库 Lint、JVM 与设备测试编译？ | 通过，另实际运行 6 项各一遍 |
| HohoJ 多图回退在宿主、可下发解析器和站点全集能否一致通过？ | 通过 |
| 多图封面和常用排序落盘修订能否编入 v3 完整设备测试包？ | 通过 |
| 复建后的 v2 兼容清单能否随相同候选宿主生成测试 APK？ | 通过，宿主 SHA-256 一致 |
| 最终默认 21 模块 JVM、Detekt、Android Lint、截图、基线配置和 Debug 构建能否一起通过？ | 通过，661 个任务，退出码 0 |
| 巡检入口的任务图是否可解析并包含主机 Rust 前置依赖？ | `:tools:site-canary:run --dry-run` 通过，摘要只展示任务图末段 |
| 任务图断言能否确认 :buildRustHost 排在 :tools:site-canary:run 之前？ | `--dry-run` 加临时任务图断言通过，明确核对了两个任务均在且顺序正确 |

API 27 首次复跑误用了仅带 x86_64 的宿主，32 位镜像未能加载原生库。改用预先构建的 x86 兼容宿主及不含原生库的最新测试包后 4 项通过。该轮验证仅针对旧系统、切站排序和小屏导航。

Roborazzi 运行后中间缓存恢复了 1.2.6 已删除的轮播骨架截图。其 Git 对象与父提交相同，已将未跟踪的旧图移至本地构建目录，未录制或替换受版本控制的基线。托管工作流结束时仅清理其自身临时日志。
