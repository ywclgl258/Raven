# 离线插件验证与首页计时

在仓库根目录使用 PowerShell 7、JDK 17、Android SDK、Python 3.10+ 和专用 Debug 测试机。先设置 `ANDROID_HOME`、`ANDROID_SDK_ROOT` 和 `ANDROID_SERIAL`。下列构建使用 x86_64 模拟器，ARM64 设备改为 `arm64-v8a`。主机脚本单测可直接运行 `python -B -m unittest discover -s scripts/tests -v`。

## 生成完整的两条离线更新通道

`history` 从本地 Git 的 `f181e1aedec6cf50479a0a357092934bc40361d8` 提取旧版 SPI 和站点源码，在临时目录用当前 Wrapper 构建旧版 mangacopy，记录提交号和包摘要。需要完整历史及已缓存的依赖，首次填充依赖时可去掉 `--offline`。脚本不读取正式签名配置。设备测试在内存中生成临时配置和代码签名密钥，清单与 DEX 仅用于本地测试。

```powershell
$ErrorActionPreference = 'Stop'
python -B scripts/site-isolation.py history --offline
if ($LASTEXITCODE) { throw 'Historical fixture failed' }
.\gradlew.bat :tools:site-canary:bundleSites '-PsiteSources=src/siteTest/kotlin' '-PsiteEntry=com.raven.app.sites.portable.SampleSitePlugin' '-PsignedSiteOrigins=hohoj'
if ($LASTEXITCODE) { throw 'Site build failed' }
python -B scripts/site-isolation.py prepare
if ($LASTEXITCODE) { throw 'Fixture verification failed' }
foreach ($schema in 'v2','v3') {
    .\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest '-Praven.rustAbis=x86_64' "-Praven.siteTestAssets=../build/site-isolation/$schema"
    if ($LASTEXITCODE) { throw "$schema build failed" }
    pwsh -File scripts/ci-device-suite.ps1 -Suite "isolation-$schema"
    if ($LASTEXITCODE) { throw "$schema suite failed" }
}
```

每条通道都从 `app/src/main/assets/site-base-index.json` 和完整草稿生成，使用 39 个在用站、独立样站 samplefeed 和 2 个冻结身份。v3 对 hohoj 使用签名来源，v2 保留兼容路径。专用套件在 API 29+ 校验 8 个方法逐一开始并成功，任何跳过、遗漏、重复或进程中断均失败。查看 `build/device-instrumentation/isolation-v2.txt` 及 `isolation-v3.txt`。兼容性套件在 API 24–28 另验状态可读且零代码下载。

## 复核签名更新的入口与回退

在完成上一节的 v3 安装后，另跑一次下方方法。它会重载 APK 校验过的基础 DEX，隔离仪器化 APK 中的同名实现，使用内存会话并为宿主和工作进程分别提供离线 HTTP 响应。

```powershell
$runner = 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
$report = 'build/device-instrumentation/replay-v3.txt'
adb shell am instrument -w -r -e timeout_msec 600000 -e ravenReplay true -e ravenIsolationSchema 3 -e class 'com.raven.app.SiteIsolationTest#allPackagesLoadAndPublicPageParsesOutsideHost' $runner | Set-Content -Encoding utf8 $report
if ($LASTEXITCODE) { throw 'Device replay failed' }
python -B scripts/site-isolation.py check-replay $report --index build/site-isolation/v3/index.json
```

每站各测一条正常链接、同路径非法域名和默认列表的 HTTP 429、503。记录只适用于本次实际命中的入口。每条 `ravenReplay` 包含站点、能力、场景、入口、执行引擎、回退次数和更新包摘要。链接解析沿用宿主委托。列表遇到错误时，`kotlin-dex+APK` 表示工作进程被调用后又进入宿主适配器。没有到达受控响应或未能证实错误映射的项写为 `ravenReplayBlocked`，依次附基础和更新异常类型、基础请求数、更新工作进程请求数、更新宿主请求数。校验脚本有受阻项时退出 2，证据缺失或不一致时退出 1。结果不涉及线上可用性或真实账号。

## 生成脱敏批次记录

使用同一组站点 DEX，再单独运行四站更新、损坏包、重启和回滚用例。两个输入文件都必须是一条方法完整结束的原始报告，不能拼接多次执行结果。先导入报告检查证据，再决定是否更新原台账。

```powershell
$pilot = 'build/device-instrumentation/replay-pilot.txt'
adb shell am instrument -w -r -e class 'com.raven.app.SiteCatalogUpdateAndroidTest#deviceSwitchesToTheUpdatedPackageAndRollsBack' $runner | Set-Content -Encoding utf8 $pilot
if ($LASTEXITCODE) { throw 'Pilot replay failed' }
python -B scripts/record-site-replay.py --pilot $pilot --all $report --index build/site-isolation/v3/index.json --output build/site-replay
```

`replay.csv` 按实测键列出执行器、回退数和结论。四站版本 99 由设备用例校验，全部站点的版本取自 v3 清单。包摘要与清单核对，受阻行只列清单所选包的摘要，执行引擎和回退次数保持未测。`pending.csv` 列出本批未覆盖的更新键及所需证据。`batch.json` 记录两个方法、清单修订号、输入与输出摘要和分类计数。脚本返回成功表示报告校验和导出完成，受阻项须另外跟进。

回填时将 `--output` 指向仓库内单独的验收批次目录并加 `--update-ledger`。只修改逐能力表已有的实测更新键，保留既有证据引用、原始键顺序、BOM 和行尾。相同输入可以重复执行，不同批次请使用不同目录。原始设备日志仅保留在本地。

## 首页交互与点播计时

长时间运行模拟器时可用 `--max-batches 6` 限定每次新增的批次，在进程退出后让测试机冷却。保持安装包和设备参数不变，再以原命令加 `--resume` 继续，直至 `summary.json` 的 `complete` 为 true。中途退出成功仅表示本次批次通过。记录冷却和重启时间点，两组采用相同的采样策略。

先用同一工具链、ABI 和 Debug 变体分别构建 1.2.6 与候选版，将两个宿主 APK 和候选测试 APK 保存到独立位置，避免后续构建覆盖。测试要求 API 31+。选定设备后保持窗口尺寸、方向、刷新率和字体设置一致。脚本使用 `adb install -r -t`，保留 Debug 应用数据，结束时留候选版。不要在个人设备上运行。

```powershell
python -B scripts/home-playback-timing.py compare --serial $env:ANDROID_SERIAL --baseline build/bench/baseline.apk --candidate build/bench/candidate.apk --tests build/bench/tests.apk --samples 30 --batch 5 --rounds 2 --output build/home-timing
python -B scripts/home-playback-timing.py summarize build/home-timing
```

首次运行使用新目录。先重复两组基线，再逐批交替两版，下一轮交换顺序。默认每组 30 次，共 180 次。每批重启仪器化进程，每次使用新站点标识和相同的本机回环响应，清理首页和详情相关状态，播放同一份本地视频。每批首个样本含进程内首次界面初始化的成本，单独比较这一条件可用 `--batch 1`。

若在批次间中断，给原命令追加 `--resume`。脚本核对 APK 摘要、设备序列号摘要、设备环境和采样参数，逐批复核原始日志，只能从连续成功的批次之后继续。缺批、跳过、失败、样本不全或旧计划缺少设备摘要都会阻止续跑。末批中途断开时，先在输出目录外完整归档原始记录，人工核对中断原因，确认仅为环境中断后移出中断的末批文件，整批重测。若出现测试失败，保留原批次并改用新目录。脚本不会删除或覆盖旧批次。

- 首页从启动 MainActivity 前开始，到首张卡片显示且具备点击动作。计时不含进程创建、应用启动初始化和站点引导。
- 点播从点击前开始，到同站同作品的 Media3 首帧回调更新状态。返回后再核对首页锚点。
- 滑动发送 30 次移动事件，目标持续 600 毫秒，再观察 250 毫秒。按实际经过的时间推进 Compose 测试时钟，使列表在触摸期间重组。仅统计起点和完成时间都在测量窗口内且拥有有效截止时间的帧。优先使用 Window 的 FrameMetrics，缺失时取当前包 MainActivity 的 gfxinfo 帧记录。无有效数据时返回空值。Choreographer 的长间隔比例单列。`ravenScrollWindow` 记录实际窗口长度、回调数，回退时还记录候选帧数和最后一帧相对窗口起点的时间，单位均为纳秒。
- `plan.json` 保存 APK 摘要、设备环境和采样计划，逐批原始记录可复算 `summary.json`。按样本报告中位数和最近秩 P95。失败批次立即停止，未执行数量分开统计。连续两轮的 P95 增量同时大于当轮基线的 10% 和两组校准基线的 P95 差值时标记复查。样本不足、来源混合或回调丢失时保留限制说明。
- 若比例指标没有连续两轮能在 100% 以内超过复查阈值，结果标为 `ceiling_limited`。保留实测数据，使用负载稳定的设备复测，不能据此排除退化。
