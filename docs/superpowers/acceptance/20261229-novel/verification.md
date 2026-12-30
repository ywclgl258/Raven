# 小说阅读、下载与离线恢复

本批在 `-Praven.v2=true` 的独立 v21 库测试。默认 Android 仍使用原应用壳和 v20 主库。版本保持 1.2.6 / 63，未发布安装包或插件。设备和文件摘要见 [device.json](device.json)。

## 从现象到修复

- 最初用真实 `copynovel` WASM 打开合成作品，返回“此作品暂不支持图集阅读”。[阅读入口](../../../../rust/crates/raven-ffi/src/reader/novel.rs)现在通过小说接口取得目录和正文。站点、作品、章节必须匹配，进度键包含作品与章节，短章即使不用滚动也会记录位置。
- 2,049 章回放曾因下载容量限制而无法在线打开。现在阅读与整本下载分开检查。只有目录不超过 2,048 章、文件名可移植且忽略大小写不冲突、清单估算不超过 2 MiB 时才提供下载。正文每章最多 50,000 段、4 MiB 文本和 128 张图。单个离线章文件含编码后的图片，最多 24 MiB。插件接口分别提供段落和图片列表，共享界面先显示文本再显示图片，无法恢复两者的原始交错顺序。
- [文件队列](../../../../rust/crates/raven-download/src/queue/files.rs)共用音轨任务的数据库提交、暂停、删除保护和重试逻辑。小说按章恢复，只有文件名、来源摘要、章节标题、文件长度与内容摘要均匹配才跳过已完成章。未完成的图片会从头请求。入队和执行前重取目录，拒绝目录变化、伪造的受管任务和未获许可的地址。
- [离线打开](../../../../rust/crates/raven-ffi/src/reader/novel/offline.rs)从受管私有目录重新定位清单与章节，不信任外部文件名。插图以数据形式随章节保存，读取时使用内部标识，验证内容后交给界面。清单保留作品公开页，不存储章节地址、图片请求地址或凭据。
- 首轮 Android 请求日志在打开作品前多了三次访问。原因是共享壳启动时即加载首页。[浏览状态](../../../../shared/feature-browse/src/commonMain/kotlin/com/raven/app/shared/browse/state/BrowseStateHolder.kt)现在允许本地站点选择随隐私设置更新，进入浏览页才请求首页。新测试覆盖未打开浏览页时隐藏站点，以及切换标签时保留已加载结果。下载列表用“打开”进入作品，点击标题不会打开。

## 验证范围

1. `cargo test --locked --workspace --manifest-path rust/Cargo.toml` 通过 145 项。去除嵌套进程重复报告的一项。[真实插件回放](../../../../rust/crates/raven-ffi/src/browse/tests.rs)包含两款小说插件。`copynovel` 覆盖段落续读、过期章节、超长目录、隐藏、无痕、暂停、失败重试、标题变化、文件损坏和不加载插件的重开。`linovelib` 验证同章子页合并、图片列表和越界域名拒绝。
2. API 24、34 的 x86_64 独立包各跑了 8 项通用桥接、1 项音轨队列及小说写入和重开两个阶段。每台设备上的两次 `novelPid` 不同。两端与桌面逐项匹配 39 个插件。独立包不需要网络权限，包名和测试目标均为 `com.raven.app.shared.corebridge.test`。操作见[独立包说明](../../../v2/README.md#下载执行与恢复)。
3. API 37 ARM64 平板安装本批独立包时返回 `INSTALL_FAILED_USER_RESTRICTED`。未重试，未执行测试。前后核对正式版、Debug 版和原应用测试包的 APK 摘要相同，平板保持休眠，没有独立包残留。
4. [应用测试](../../../../tools/audio-qa/androidTest/AudioPlaybackFlowTest.kt)在禁用外网的只读模拟器中运行。用合成 HTTPS 响应驱动真实插件、Compose、WorkManager 和 Rust 下载执行器。测试先确认受联网约束的工作等待，再提交一次不带联网约束的同类 Worker。只在测试进程内使用代理和专用测试库。未验证系统联网后自行领取、真实 CDN、平板后台长任务或 Windows 完整交互。
5. 从只有阅读进度的智能书架打开作品，下载两章正文和一章插图。图片经过一次相对地址跳转，两次图片请求的 Referer 均为公开来源根地址，服务拒绝凭据。切到第二章并确认进度落库，停止进程。新进程不预装站点插件，从下载列表恢复到第二章，切回第一章，再通过桥接读取插图。API 24、34 均无新增服务请求。三章文件与清单、服务端和离线读取的图片摘要分别一致。
6. 开启 `--interrupt` 后，服务在插图传出 34 / 68 字节时停住。脚本确认进程、请求和检查点属于本次测试，再强停模拟器上的测试应用。第一阶段会报告进程退出，这一阶段不计为通过的 JUnit 方法。独立读取 SQLite 主文件和 WAL 后，队列中只有一个 `DOWNLOADING` 任务，已完成 2 / 3 章。前两章文件与摘要一致，插图未标为完成。API 24、34 在第二个进程用同一请求 ID 跑完第二次调度。新增五个请求依次为作品详情、卷列表、卷详情、图片跳转和图片正文。没有重复请求文本，前两章摘要保持一致，补齐第三章后可离线翻章和读取原图。
7. 常规 v2 构建统计来自 JUnit XML。八个共享模块 70 项、Windows 13 项、应用指定单测 13 项、旧媒体桥接 2 项，合计 98 项，失败、报错和跳过均为零。常规应用中的 39 个 WASM 和清单与暂存文件逐字节一致，三种 ABI 的 `libraven_core.so` 与对应构建输出一致。默认 Debug 只包含 ARM64 的 `libraven_parsers.so`，没有 v2 插件。Detekt、红线扫描、边界自测与严格扫描、文档基线和改动检查通过。v2 构建仍报告 Skiko 版本不一致和 Gradle 弃用警告。

## 音频队列回归

小说与音轨共用文件队列和后台唤醒。本批在 API 34 单独复跑音轨过期刷新、暂停、恢复、播放和切歌。两次复跑在首轨已播放时模拟器退出，均未计为成功，根因尚未确定。测试脚本现使用 `-gpu swiftshader -feature -Vulkan` 并保留模拟器日志，未更改应用渲染设置。该配置下原工作请求第二次调度成功，从已核验的 7,989 字节偏移继续，完成后两条音轨摘要分别与服务端匹配，12 秒和 24 秒的音轨均进入播放状态。四组小说测试使用原先的 `swiftshader_indirect` 配置。复跑过程重新构建了测试包，两种场景分别记录 APK 摘要。

## 复跑

按[本地 HTTPS 测试说明](../20261228-audio-live/verification.md)准备两个干净的 AVD，生成插件、正常内核和绑定。先在一个终端运行 `python -u tools/audio-qa/loopback.py`。同一服务进程须持续运行至本组测试结束。只在仓库根目录的另一个终端顺序运行以下命令。

```powershell
python tools/audio-qa/stage.py
.\gradlew.bat '-Praven.v2=true' '-Praven.rustAbis=x86_64' '-Praven.audioQa=true' :app:assembleDebug :app:assembleDebugAndroidTest
python tools/audio-qa/verify_novel.py 24
python tools/audio-qa/verify_novel.py 34
python tools/audio-qa/verify_novel.py 24 --interrupt
python tools/audio-qa/verify_novel.py 34 --interrupt
python tools/audio-qa/verify.py 34
New-Item -ItemType File -Force build/audio-qa/stop
```

[验证脚本](../../../../tools/audio-qa/verify_novel.py)只允许新建指定的只读模拟器，输出目录在 `build/audio-qa`。切回常规 v2 和默认 Android 后重新构建应用和测试 APK，检查测试专用库、入口和本次测试证书均未打包。
