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

## SB 权限核验所需输入

核验负责人应在受控环境中取得下列材料。不在聊天、日志、仓库、命令历史或 APK 中放置 API 密钥、临时播放链接、真实 IP 或授权票据。

| 输入 | 通过条件 |
| --- | --- |
| 宿主和权利范围 | 由提供方确认对应的 SB 资源归属、文件范围及第三方 Android 应用 `com.raven.app` 使用自有播放器的许可。必须覆盖既有作品。账号上传权限或网页嵌入许可不足。 |
| 测试作品 | 非露骨、已授权的同一作品。提供站点作品 ID 和宿主文件标识的可信对应关系、许可有效期及必要地域限制。第二路需要独立的对应关系与许可。 |
| 接口能力 | 对照 [官方 File Direct Link](https://streamhg.com/api.html#file_direct_link)、[FAQ](https://streamhg.com/faq#faq7) 和 [条款](https://streamhg.com/tos)，由获准账户的维护方核实 HLS 功能、文件访问范围、是否允许观看者使用外部原生客户端。确认终端 IPv4 绑定、画质、有效期与续期规则。 |
| 安全交付 | 由服务商或获准的持钥服务签发短期、只读、按作品授权的播放会话。只在安全配置中登记凭据引用。确认允许的清单、分片、跳转域名与是否要求额外授权。不得用伪造网页来源满足限制。 |

### 获准后的验收顺序

1. 用授权样本的作品 ID 检查服务商签发结果对应该文件，确认权限允许独立 Android 播放。只记录匿名线路 ID、状态码、类型、有效期与结论。仅返回网页、无权、需要额外校验时停止这一路。
2. 在正式域名策略中核对所有必要主机。当前 JAV.GURU 开启验证能力，不能直接套用只支持匿名站点的 v3 域名声明。新域名需要按站点审查，不能放宽全局信任或删掉原有验证。
3. 用测试插件版本打开目标作品，通过实际播放器验证首帧、进度前进、拖动、过期续期及拒绝时的安全回退。只获得一路时只记录单路结果。
4. 两路均获准后，保持同一作品和同一画质，从 A 切至 B，令两路地址更新并重排，再从 B 切回 A。核对实际渲染、所选 ID、进度、无跨路缓存串用以及未泄露凭据。只有这一步完成才能认定该站支持原生切源。
