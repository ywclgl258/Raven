# 渡鸦原生多线路验证

这里记录的是播放器能力。JAV.GURU 的线上解析结果另见[按作品选源](JAV_GURU_MIRRORS.md)。以下测试片均为本机生成的纯色画面。

## 插件约定和升级边界

- `VideoSource.playbackDetails(url)` 默认返回一次完整详情。多线路插件可先发出首条可用线路，再发出同一作品的累计列表，保留先前的流及其地址。只有全部失败才发出空列表及网页入口。播放器仅在第一次收到详情时装载媒体，其余结果只补充可选项。
- 只有已经获得原生播放许可、能关联当前作品且符合站点网络策略的媒体才进入 `VideoDetail.streams`。网页入口保留在 `externalPlayers`。不得把 iframe、下载页或验证码页面作为媒体。
- 同一作品的每个上游分配一个稳定的公开短 ID。用 `stream.withSourceId("B")` 标记已有的原生流。ID 区分大小写，限 1 到 32 个 ASCII 字母、数字、下划线或短横线。不能用临时地址、令牌、画质、排序位置作 ID。
- 既有 `VideoStream` 构造器和严格 JSON 不新增字段。保留可读的 `线路[B] · 360p` 标签前缀作为协议。换地址、重排或本地化标题时，必须保留相同的前缀和 ID。显示名可以改变。画质键仍为 `360p`，自动码率可用 `auto`。旧插件不带前缀时维持原选择逻辑。已有外置插件的运行时若没有新辅助函数，须随匹配的 worker 构建，或直接按上述格式生成两个字符串。
- 新版宿主先按 ID 筛选，再按画质选择。原线路缺档时优先该线路其他画质。整条线路消失才回退至其余可用流。在线缓存按站点、作品、线路、画质区分。手动切换让尚未完成的旧选择刷新结果失效。站点默认仍只记录画质，不跨作品记忆线路。
- 已发布 v1.1.4 能显示普通标签，但缺少上述刷新和缓存逻辑。新版本需要对应 APK 和基础包。主站域名、站点验证及签名校验保持不变。

## Android 14 本机复验

用专门的临时测试模拟器，以下端口对应 RavenAudit34。只在此模拟器上安装 Debug 版本。无需连接作品站点。测试使用真实 PlayerActivity、Compose 手势、Media3 视频解码和进度回读。JAV.GURU 使用插件解析两路合成页面和主清单，再将媒体地址指向本地 HLS。通用 A/B 用例使用本机 MP4，失效场景使用不存在的首个文件地址。

在 D:\Raven 的 PowerShell 运行以下命令。如需启动临时模拟器，在另一个终端执行 `D:\androidsdk\emulator\emulator.exe -avd RavenAudit34 -port 5586 -read-only -no-window -no-snapshot -no-audio -no-boot-anim -no-metrics -memory 4096 -gpu swiftshader -dns-server 127.0.0.1`。等待开机完成，测试后用 `D:\androidsdk\platform-tools\adb.exe -s emulator-5586 emu kill` 关闭这台临时模拟器。已有测试资源放在 `app/src/androidTest/assets`，不会进入正式 APK。

```powershell
$ErrorActionPreference = 'Stop'
$adb = 'D:\androidsdk\platform-tools\adb.exe'
$device = 'emulator-5586'
if ((& $adb -s $device emu avd name | Select-Object -First 1) -ne 'RavenAudit34') { throw '请先启动 RavenAudit34 测试模拟器' }
& $adb -s $device shell svc wifi disable
& $adb -s $device shell svc data disable
& $adb -s $device shell wm size 720x1600
& $adb -s $device shell wm density 280
& $adb -s $device shell wm dismiss-keyguard
.\gradlew.bat :core:media:testDebugUnitTest :feature:player:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --offline --no-daemon
if ($LASTEXITCODE) { throw '构建失败' }
$pin = (Get-Content app/site-base.sha256 -Raw).Trim()
$base = 'tools/site-canary/build/site-base/classes.dex'
if ($pin -cnotmatch '^[a-f0-9]{64}$' -or (Get-FileHash $base).Hash -ne $pin) { throw 'Site Base 摘要不符' }
& $adb -s $device install -r -t app/build/outputs/apk/debug/app-debug.apk
if ($LASTEXITCODE) { throw 'Debug 安装失败' }
& $adb -s $device install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
if ($LASTEXITCODE) { throw '测试包安装失败' }
& $adb -s $device push $base "/data/local/tmp/$pin.dex"
if ($LASTEXITCODE) { throw '传输失败' }
& $adb -s $device shell "run-as com.raven.app.debug sh -c 'mkdir -p no_backup/site-base && cd no_backup/site-base && cat > source-seed.tmp && chmod 400 source-seed.tmp && mv -f source-seed.tmp $pin.dex' < /data/local/tmp/$pin.dex"
if ($LASTEXITCODE) { throw '测试基础包缓存失败' }
$tests = 'com.raven.app.NativeSourceAndroidTest,com.raven.app.JavGuruPickerAndroidTest'
$result = & $adb -s $device shell am instrument -w -r -e class $tests com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
$result
if ($result -notcontains 'OK (5 tests)' -or $result -notcontains 'INSTRUMENTATION_CODE: -1') { throw '仪器测试未通过' }
& $adb -s $device logcat -d -s RavenSourceTest:I | Select-Object -Last 12
```

HLS 用例先阻塞 LU 请求，确认只有 SB（红色 640×360）可用，并从 12 秒开始实际播放。放行 LU 后先确认 SB 仍在播放，再切换至 LU（蓝色 608×360），刷新后保持 LU，最后切回 SB。MP4 用例从 A 起播，在 90 秒时间轴拖到中点，切至 B，刷新后仍为 B，最后切回 A。各步检查实际解码尺寸、渲染帧和持续前进的进度。另一次让 B 首地址失效，验证自动刷新仍选 B。其余两项覆盖原站链接及无镜像时的页面回退。
