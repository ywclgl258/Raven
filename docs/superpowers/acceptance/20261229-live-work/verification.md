# 浏览卡片、选流和媒体代理

## ARM64 平板补验

用户重新允许安装后，在 API 37、ARM64 平板上安装了[文件调度批次](../20261229-file-dispatch/verification.md)的独立包。安装前核对清单只以 `com.raven.app.shared.corebridge.test` 自身为测试目标，无 INTERNET 权限，核对三套原生库、39 个插件和设备上的 APK 摘要。此次安装发生在新播放库构建之前。[平板证据](tablet.json)分别记录两次安装结果。下列测量只对应第一次成功安装的独立包。

- 独立测试共 11 项通过。小说写入和重开使用两个进程，校验正文、插图、离线进度和隐私。另有 8 项基础桥接和 1 项音轨队列测试。
- 各预热 5 次，正式采样 50 次。中位数用中间两项平均，P95 取排序后第 48 项。音频插件离线空页包含结果校验。v21 片库在重开后读取 128 个收藏、4 个书架和 4 条智能规则，隐藏 1 个书架后可见 96 项，快照计时不含断言。
- 仅清理本次安装且回读摘要相同的独立包。正式版、Debug 版及既有应用测试包三套 APK 的 SHA-256 在测试前后逐一相同。设备开始和结束时均为 Awake，没有发送亮屏、锁屏或解锁命令。

| 调试包采样 | 中位数 | P95 | 最大耗时 |
|---|---:|---:|---:|
| 音频插件离线空页 | 6.808 ms | 9.828 ms | 10.139 ms |
| v21 片库快照 | 2.384 ms | 2.672 ms | 2.723 ms |

同批的 39 行插件信息与桌面端逐条一致。后续为补验卡片拦截而安装新版独立包时，系统返回 `INSTALL_FAILED_USER_RESTRICTED`。停止重试并再次核对既有 APK 和屏幕，前后状态相同。新版未在平板执行。

上述小样本不覆盖默认 v20 主库、峰值内存、真实站点吞吐或锁屏长任务。

## 在线作品如何打开

[共享入口](../../../../shared/ui-shell/src/commonMain/kotlin/com/raven/app/shared/ui/ShellWorkSession.kt)把卡片交给 [Rust 作品路由](../../../../rust/crates/raven-ffi/src/library.rs)。冷启动按 SiteManifest 编译出的活跃站点、主类型和域名核验，插件加载后按描述符复核。卡片会重新检查隐藏状态、作品、恢复日志和 URL。旧 HTTP 作品页先升级到 HTTPS 后再校验。历史收藏、智能书架和本地下载仍走各自的记录检查。

[在线播放请求](../../../../rust/crates/raven-ffi/src/playback.rs)只读取一次详情。音频下载凭证复用该响应的下载轨道。整部番剧可以打开首个分集，要求站点和类型一致，分集 ID 精确带有所请求的系列前缀、非空线路和正集号，目录里有相同 ID 与 URL 的剧集，并再次检查分集可见性。真实插件回放先复现 HuaziDM 和 MXFuns 被误拒，修正后两站均通过，缩短系列编号仍被拒绝。

[共用选择逻辑](../../../../rust/raven-parsers/crates/raven-navigation/src/stream.rs)保留同档首项。默认操作 705 继续优先匹配偏好，缺省按 720p 选流，多平台壳选择最高可用档，未知高度的音轨保留原顺序。播放头仅保留经描述符核对的公开 Referer 和 Origin，剥离路径与查询。视频支持插件给出的动态 HTTPS 域名，音频还要求命中站点或媒体域名。显式系统代理接管上游解析时，客户端无法审查代理内部的 DNS 结果。

## 代理和播放器的边界

[播放器状态](../../../../shared/feature-player/src/commonMain/kotlin/com/raven/app/shared/player/state/PlayerStateHolder.kt)在启动播放前分别注册主流和外部字幕。字幕保留 MIME，独立注册时不带上游头。主流按需传递 HLS 提示和站点标识。无痕流关闭两类缓存，注册时重查站点隐私。平台拿到的本机 URL 不附带上游请求头。切换、取消和部分注册失败时逆序释放已取得的流。Windows 每次装载都重设头和起播位置。

[HLS 映射](../../../../rust/crates/raven-media-proxy/src/hls.rs)根据响应最终地址解析相对路径，按需注册子清单、分片和 URI 属性。认证链接随父流注销或替换而失效。重定向到私网、未经允许的回环和跨端口跳转会被拒绝。[媒体解析器](../../../../rust/crates/raven-net/src/dns.rs)检查直连域名返回的地址。带密钥的响应不落盘，缓存的清单原文须重新映射。只有声明媒体解包能力的插件才启用 PNG 解包，测试用同一响应验证普通视频站会拒绝该包装。

输入清单上限 2 MiB，重写后 8 MiB，每条地址至多 8192 字节，单次最多 16384 个唯一引用。不支持变量 URI，跳过外部内容引导指令。真实 CDN 重签、限流与全部站点的特殊播放格式尚待覆盖。

## 本地复现

先用 `scripts/build-rust-core.ps1 -Debug -Android` 生成三套 Android 原生库、Windows DLL 和绑定。在一个进程启动 `python -B -X utf8 tools/audio-qa/loopback.py --video`。仅监听本机的 18657 端口。运行 `python -B -X utf8 tools/audio-qa/stage.py --windows`，只在构建目录的独立源副本中替换测试信任锚。使用仓库 Wrapper 和以下选项构建，仅供临时模拟器和独立 JVM 使用。

```powershell
.\gradlew.bat '-Praven.v2=true' '-Praven.rustAbis=x86_64' '-Praven.audioQa=true' :app:assembleDebug :app:assembleDebugAndroidTest :apps:windowsApp:writeFileQueueQaClasspath :shared:core-bridge:assembleAndroidDeviceTest
python -B -X utf8 tools/audio-qa/verify_windows_video.py
foreach ($api in 24,34) {
    python -B -X utf8 tools/audio-qa/verify_video.py $api
    python -B -X utf8 tools/audio-qa/verify_video.py $api --hls
}
python -B -X utf8 tools/audio-qa/verify.py 34
```

脚本使用只读的 RavenVerify24 和 RavenVerify34，先验证设备身份、ABI 和无默认路由，再在该模拟器中设置反向端口。视频样片是 ffmpeg 本地生成的 12 秒无声彩条。仅在确认监听进程是本次启动的脚本后创建 `build/audio-qa/stop`，等待退出。最后重建普通 v2 和默认 Debug，核对产物隔离。

## 播放结果

[设备回放明细](device.json)包含 APK、临时 DLL、插件和媒体摘要，以及收到的请求和逐步动作。真实 hanime1 WASM 解析合成页面，联网流量限定在本机服务。两个 Android 版本分别在新的只读模拟器中启动，先点浏览卡片，再经共享播放器和 Media3 读取画面。使用两个色块验证视频帧，核查方向、状态栏可见性和分离窗口状态。

| 场景 | API 24 和 34 | Windows |
|---|---|---|
| 双档 MP4 | 两端各一次详情请求，只取 1080p，读回彩条，页内播放 | 收到 10564 字节，注销后原链接返回 404 |
| 无后缀 HLS | 主清单、子清单和三段视频各取一次，12 秒页内播放至结束 | 三段合计 47188 字节，五个链接注销后均返回 404 |

API 34 首轮已请求到 MP4，测试输出在点击后中断，未计入。视频测试关闭模拟器的主机硬件解码桥，使用 Android 客体解码后完整通过。Windows 测试使用实际桌面运行时、播放器端口和媒体代理，替代了 mpv 命令接收端。对比两端视频内容的 SHA-256 完全一致。未验证原生 libmpv 解码、真实站点、平板实播或硬件解码。

API 34 另跑音轨下载回归。签名地址过期返回 403 后刷新，第二条音轨部分写入时主动强停。跨进程重开使用原任务续传，两个离线文件摘要一致，播放器分别识别出 12 秒与 24 秒的时长。测试进程在检查点被脚本强停属于预定动作。镜像使用受控唤醒，不覆盖生产联网约束和锁屏下由系统独立调度。

## 最终检查

- API 24、34 的新版独立包各通过 12 项，包含 9 个基础桥接方法、小说写入和跨进程重开、音轨队列。新增的卡片测试在未加载站点插件时验证 URL、隐藏和恢复可见性。用 `scripts/compare-v2-plugins.py` 比对两次模拟器和第一次平板运行的插件记录，39 个站点均与桌面一致。
- Rust 主工作区通过 167 项，剔除嵌套进程重复输出的一项。两个真实番剧插件加验首集单独隐藏和恢复可见性后均通过。默认解析器工作区通过 3 项导航与 8 项选流测试。
- 浏览卡片测试初次在 `:shared:ui-shell:desktopTest` 复现隐藏后仍打开阅读页，接入 Rust 后相同测试通过。边界脚本自测和严格模式通过，覆盖 21 个默认模块与 9 个可选模块，已登记 26 条平台桥，违规 0 条。
- 常规 v2 构建通过 105 项桌面与 Android 单元测试、基准配置检查和 Debug 双包构建。再次构建的独立包与实际模拟器测试包摘要相同。普通 v2 应用包含三套 Raven 内核和 39 个站点 WASM，普通双包均未混入测试信任锚、专用回放库或测试入口。
- 已恢复默认构建。默认应用的 Raven 原生组件仅含 ARM64 解析器，不含 v2 插件或临时测试组件。选流来源 6 项和播放规划 12 项测试通过，Debug 双包和 detekt 通过。版本与签名配置未变。
- 多平台构建仍报告 Skiko 依赖版本不一致和 Gradle 10 弃用预警。未调整版本目录。

## 继续推进

保留默认 v20 数据和可选 v21 库的隔离。下一步验证默认片库在 ARM64 的大库性能、隐私切换与内存峰值，在可回滚的副本上检查数据升降级。继续验证平台播放器的真实解码、字幕切换、内容更新、设备锁屏和实际联网约束。回退本批时成组还原共享层接口、Rust 导出与代理端点，重新生成绑定和三套原生库。无需迁移用户数据库。
