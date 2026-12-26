# Raven 四梯队迁移验收记录 · 2026-12-26

[原方案](../../../plans/2026-12-26-raven-rust-four-tier-roadmap.md) · 基线 `38b5bb43` · JDK 17 · Android arm64-v8a · 版本元数据保持 1.2.2 / 59

本记录按 14 项任务列出生产入口、测试和保留路径。Batch F 使用现有数据库和站点包契约，Room 生产退场、基础站点包清理及 Schema v21 仍按独立专项处理。未推送、发版或部署。期间出现的独立官网提交 `77a211af` 不计入本次 Rust 迁移。

## 各批次的实现和限制

| 批次 | 任务 | 已接入与验证 | 保留路径和限制 |
|---|---|---|---|
| A | T1.1 公开抓取解析 | `SitePageParser`、`SiteHttpClient` 和 `PublicStreamParser` 复用已打开的 V2 响应。635 成功时只返回结果帧，拒绝解析时把同一响应交还原处理器，避免重发。至少一条路径接入的站点为 33/39。 | 只覆盖符合条件的公开 GET。鉴权、挑战、POST、签名源、多次消费正文等保留原路径。见下表。 |
| A | T1.3 归档导入 | 745–747 从 ZIP 中央目录按需读取 EPUB、CBZ 和 ZIP，限制总量、单条大小，检查 CRC、路径、XML 外部实体和必需文件。 | Stored/Deflate、ZIP32。SAF 将压缩源暂存到应用缓存，旧编码保留 Android 解码。 |
| A | T1.4 本地清单 | 748 批量读取清单并复用时间戳缓存，749 核对图库页、磁盘文件和元数据，兼容下载中状态。 | 扫描与图库审计按不同入口执行。超出帧上限或缓存批量上限的项目走兼容处理。 |
| A | T3.3 统计 | 570 从原生 SQLite 连接聚合观看、阅读、收藏、已完成下载和片单，按作品、站点、媒体和时间桶去重统计。覆盖空库、全量及 1/7/30 日、东西时区午夜、隐藏与恢复中状态。重新锁定时清除旧订阅的统计回放，回归样本由错误的 42 页恢复为 0 页。 | 标签和阅读会话仍由原流补充。Room 测试路径保留原聚合。 |
| B | T1.2 媒体 | 636 对现代图片流式解密、明文校验及临时文件清理，779 为有界缓冲区兼容入口，744 生成 JM 切片并支持像素重排。验证图片魔数、旧版无填充样本、JCE 互操作、坏填充、截断和 URL 白名单。 | 保留 Android Bitmap 绘制和旧版/超限兼容路径。772–775 已用于配对，未复用。 |
| B | T3.1 词库与文本 | 原生常驻词库联用简繁映射、反查及批量检索。840–846 覆盖日期、时长、时间戳、URL。长文本窗口处理 UTF-16 边界，验证未配对代理项、跨段链接与去重。 | Java URI 仍做平台兼容校验。内存测量只含 JVM。 |
| C | T2.1 局域网同步 | 800–806 提供有界 TCP 与 RVNL v2 帧，最多 8 个对端、握手最多 12 秒。807–809 为 UDP 发现，810–812 为带校验的断点传输，813 绑定配对轮次与握手记录，814–815 处理快照压缩和信封。816–817 绑定连接、角色、身份和消息顺序，验证双向确认。关闭操作显式唤醒挂起的读取。C 接口覆盖监听、连接、释放、发现。 | 宿主保留 PIN 消费、信任持久化、用户确认、NSD、片库和媒体目录接入。双端回环未覆盖两台物理设备间的无线传输。 |
| C | T2.2 投屏 | 820–824 中继校验来源、令牌、Range，处理 HLS 重写和上游直传。827–831 完成 SSDP 收发与发现。覆盖拒绝访问、分片、关闭释放和 V2 直传。 | 平台保留网卡、上游请求和受保护缓存。验证使用合成数据及回环，未连接实体渲染器或测量高码率吞吐。 |
| D | T2.3 备份与 WebDAV | 776 校验结构、数量、引用和重复 ID，并转换旧版 R34V。778 将已认证正文和行索引保留在 Rust，预览按页校验，确认后在同一 SQLite 事务内映射、合并 20 类数据，提交检索索引和恢复日志。568 在同一读快照内分页。638–640 处理 PROPFIND、ETag 和版本冲突。 | Kotlin 负责用户确认、按当前站点校验每页、增量计算 WebDAV 指纹、DataStore 重放和 Room 兼容。保留 777 接收已有对象快照。 |
| D | T2.4 更新 | 650–655 处理目录差分、最低版本、冻结、包去重、回滚来源和代次。加载后提交时复核清单和包摘要，恢复失败清除已安装目录的 ETag。安装包下载使用原子暂存。平板在隔离目录测试更新与回滚。 | DataStore 原子编辑、注册表切换、DEX 加载、证书与系统安装留在宿主。未发布更新。 |
| E | T3.2 公共路由 | 642–645 提供租约、冷却和响应判定，847–849 覆盖公共提取器。635 在一次调用内尝试 1–8 个匿名镜像。JMComic 公开目录探测已接入，回环覆盖超时、502/504 切换，挑战、429、调用取消或读取中断停止。 | 仅在无凭据、无缓存且符合请求策略的探测入口启用批量镜像。普通页面与不支持的适配器保留逐请求节流和会话检查。 |
| F | T4.1 下载 | 850–859 处理音频 200/206/416 和 ETag、并发、退避、恢复与暂停。870–873 保留每个任务的文件窗口和已验证字节，写入 SQLite 前按任务代次和状态核对。Tokio 复用 630、636、852 的响应流，637 在计费网络上按系统报告的下行速率共享带宽。普通图片、HTTP 原图和现代 CBC 支持离线直写和原子发布。 | 站点授权、小说插件、JM 重排、旧解包和插件直接交付的字节仍由宿主接入。Kotlin 协程执行网络请求和取消、通知、WorkManager 及系统存储操作。Room 兼容路径保留 850 和数据库变更 702。 |
| F | T4.2 浏览与订阅 | 860–869 管理并发准入、页次、跳过上限、过期响应和订阅时机，81 计算下次检查时间。868–869 在每轮加载中持有游标，用请求序号拒绝同页重放，按意图、会话和路由代次丢弃过期结果。空页 A → B → A 终止，有新增内容或页码推进后允许复用分区。 | Android 负责插件调用、持久快照、卡片和 UI 状态。单个游标按 1 MiB、总计 16 MiB 限制。过长、无效 UTF-16 或预算不足时保留宿主游标，替换和关闭时擦除托管副本。保留旧接口。 |
| F | T4.3 规则与绑定 | `json-photo-v1` 和 Everia 的 `wordpress-photo-v1` 支持签名规则。拒绝重复字段、越权主机和超限规则，发布器校验宿主下限。生成器从同一份定义生成 Kotlin 和 Rust 两端 800–812、814–817、853–855、857、859–873 的类型化接口。C 头文件与 Rust 导出函数共用调度定义，15 个入口直接访问 `facade::scheduling`，无需宿主拼装帧。 | 历史数字操作码与部分手写绑定保留兼容窗口。独立 [Phase 2 专项](../../../../REVIEW-2026-12-25-optimization-audit.md) 的 Room、Jsoup、worker.dex 与 v21 迁移未纳入本次交付。未发布规则包。 |

### 备份和隐私回归

- 本地导入和 WebDAV 拉取共用 778。预览每页最多 150 条，以 256 KiB 为目标，单条超限会被拒绝，含已读章节列表的追更记录可使用更大的单条页。原生预览最多 4 份，合计最多 96 MiB，释放时擦除原文。SQL 合并从同一份原文读取，偏好记录逐行更新，避免稀疏输入在合并时展开成几十万行内存对象。
- WebDAV 在最后一张表注入失败，验证整笔合并回滚、同一预览重试及重复恢复。提交后的设置写入失败保留日志供重放。`BackupShelfPrivacyTest` 验证片单容量不足时优先保留私密关系，不能完整保留则拒绝提交。
- `NativeBackupRoundTripTest` 共 9 项通过，覆盖字段对齐、重复导入、书签和收件箱 ID 冲突、锁定时隐藏系列章节，以及两份各 5,000 条长标签的备份合并和再次导出。常规读取以 4 MiB 为分页目标，超大单行有独立上限。
- `BackupCodecTest` 9 项、`BackupValidatorTest` 12 项、`BackupValidatorPagesTest` 7 项、`WebDavPreviewFingerprintTest` 4 项、`BackupRestoreIntegrityTest` 22 项、`SettingsDataStoreTest` 15 项通过。预览、导入与重放共用站点列表解析器，兼容 JSON 字符串数组与旧 CSV。格式损坏时暂停恢复，日志不包含站点名或备份原文。

## 站点覆盖口径

按可到达的代码路径计数，不能推断每个站的全部页面已切换，也不能推断所有站点公网可用。

| 类型 | 至少一条路径 | 保留常规路径的整站 |
|---|---:|---|
| 图集 | 11 | 无 |
| 漫画 | 8 | EH、EX 的会话代次，以及 Mangacopy、Relamanhua 的应用协议 |
| 视频 | 12 | Iwara 的专用请求头 |
| 小说 | 1 | Copynovel 的应用协议 |
| 音频 | 1 | 无 |

## 测量结果

### 平板 25079RPDCC，API 37，arm64-v8a

仅对 `com.raven.app.debug` 与配套测试 APK 执行覆盖安装及测试。测试插件临时目录已删除。未使用正式包、真实账号、远端同步目录或正式更新通道。设备回归共通过 25 项测试，性能采样和公网探测另计。

- `NativeBoundaryAndroidTest` 与 `RustDeviceContractTest` 共 15 项通过，`SiteCatalogUpdateAndroidTest` 2 项通过。除 DEX 切换外，第二项通过本机双签名通道和 `SiteBootstrap.loadRustRule` 实际加载 Everia 规则与新增 JSON 图集。后续包内容与签名清单不符时，原快照保持不变。重建注册表后从隔离的测试存储恢复两份规则。`LanSnapshotAndroidTest` 先用模拟确认标签验证双向握手顺序，再用 Android JCE/GZIP 和 Rust 双向互读约 2.4 MB 的合成 JSON，1 项通过。另有 6 项 M2–M4 设备兼容测试通过，含 HTTP 缓存、落盘、归档、备份、局域网和 635。`FourKhdReaderAndroidTest` 1 项通过，使用回环 HTTPS 验证第 781 页的阅读缓存、离线直写、磁盘复用和请求头隔离。
- `LiveSiteTimingAndroidTest#publicPipelineComparison` 使用固定 417,577 B 的 ASMR100 合成响应，逐项比较 512 条记录。每轮交替执行两条路径，9 对中去掉首对预热，5 轮共 40 对。[原始测量表](pipeline-ab.csv)保留全部 45 对，`pair_index=0` 为预热。耗时原值单位为微秒。分配量取进程级 ART 累计分配差，不含原生堆。一次调用包含回环 HTTP 和结果解码。
- 独立匿名公网探测各一次，Cosblay 1,333 ms 和 ASMR100 1,903 ms 成功，Linovelib 1,153 ms 返回 Forbidden。635 计数为调用 3、无帧 0。拒绝访问未重试，公网探测不用于推算加速比。

| 轮次 | 经 JVM 正文 / ms | 635 / ms | 经 JVM 正文 / B | 635 / B |
|---|---:|---:|---:|---:|
| 1 | 43.907 | 59.943 | 3,100,704 | 204,800 |
| 2 | 66.516 | 61.175 | 3,100,704 | 212,992 |
| 3 | 70.173 | 57.275 | 3,100,704 | 204,800 |
| 4 | 71.099 | 60.268 | 3,100,704 | 204,800 |
| 5 | 72.490 | 60.042 | 3,100,704 | 204,800 |
| 合并样本中位数 | 69.494 | 60.042 | 3,100,704 | 204,800 |

合并样本的分配量下降约 93.4%，耗时中位数下降约 13.6%。首轮直连较慢。平板契约用例还验证生成的调度接口、路由切换丢弃过期页、重复游标检测、文件许可释放、超长分享文本，以及内存 SQLite 上下载完成状态的原子切换。恢复用例对 601 条合成会话做加密往返，按 150、150、150、150、1 条分别校验。向内存库重复恢复两次，逐项核对导出值，期间 778 增加两次，777 没有增加。

#### 加密备份恢复

`RustDeviceContractTest#encryptedRestoreComparison` 用 6,001 条合成阅读会话生成 928,479 B 密文。每次使用新建的内存数据库和隔离设置，计时覆盖解密、校验、合并和提交。计时后导出全部会话，与原始记录逐项核对。每轮交替运行两条路径，去掉第 0 对预热。[原始数据](backup-ab.csv)保留三轮全部 21 对。

| 样本中位数 | 完整对象路径 / ms | 分页直写 / ms | 完整对象路径 ART / B | 分页直写 ART / B |
|---|---:|---:|---:|---:|
| 第 1 轮 | 453.227 | 280.730 | 22,961,648 | 8,560,608 |
| 第 2 轮 | 461.994 | 281.013 | 22,966,872 | 8,560,608 |
| 第 3 轮 | 454.014 | 282.069 | 22,961,728 | 8,552,416 |
| 合并 18 对 | 458.366 | 281.492 | 22,961,720 | 8,552,416 |

合并中位数的耗时下降 38.6%，ART 分配量下降 62.8%。ART 统计为进程累计分配的增量，不含原生内存。样本未测外部存储、网络及超大文件。

### Windows 主机

- `NativeLocalCatalogTest` 用 50 本 × 200 页的合成目录，每页 1 字节，测清单列表。JDK 17、Debug JNI、Kover，4 轮交替执行去掉首轮。清单冷读中位数由 4,576.59 降至 242.18 ms，当前 JVM 线程分配从 25,026,552 降至 732,056 B。命中缓存由 47.33 降至 1.79 ms，分配从 210,168 降至 59,336 B。[最终桌面 JNI 复跑](catalog-ab.csv)的冷读中位数为 4,446.76 → 250.60 ms，缓存命中为 52.61 → 1.85 ms。未清空系统文件缓存，不代表图片解码或整库审计耗时。
- `TagDictionaryNativeTest` 用 40,000 条合成社区词条，[强制 GC 后三轮 JVM 常驻内存差](dictionary-heap.csv)为 15,676,664 / 15,622,648 / 15,680,576 B，中位数约 14.95 MiB。未测进程 RSS。
- ARM64 原生库以同一 NDK 28.2.13676358、API 24、release + sqlite、不启用 device-metrics 构建。基线 8,203,496 B，当前 9,232,104 B，净增 1,028,608 B（12.54%）。这是所有批次的累计增量，不能归因于单一依赖。未保留每批独立二进制。
- 锁文件增加 12 个包记录，既有版本未升级。新增直接依赖含 RustCrypto `aes 0.9.4`、`cbc 0.2.1`（启用 zeroize）、用于 JM 布局兼容的 `md5 0.8.1` 和 `quick-xml 0.43.0`。Base64 和 socket2 使用已有锁定版本。保留 unwind。

## 质量门禁

[各模块回归结果](regression.csv)分别按 Gradle XML 与桌面 NativeSuite 报告汇总。空白表示该模块未编入桌面 JNI 套件。

| 检查 | 结果 |
|---|---|
| Rust workspace | fmt、Clippy 全目标全特性且警告即失败、锁定依赖测试均通过。829 项通过，0 忽略。raven-core 依赖树中 jni 为 0。 |
| 常规 JVM | 17 个模块按 Gradle XML 汇总。开启性能用例后共 3,576 项通过、零跳过、零失败。 |
| 桌面 JNI | 15 个模块，开启性能用例后共 2,157 项通过、零跳过、零失败。与常规 JVM 重叠，不相加。桌面测试库固定包含 SQLite 与遥测。另用不带 nativeCoverage 的 common 回归验证计数断言，105 项中 4 项跳过、零失败。 |
| 站点严格检查 | 19/19 夹具通过。249 个站点操作，共返回 5,890 次，另有 6 次无帧和 27 次拒绝。严格门禁未报回归，不能将异常输入覆盖记作全部解析成功。 |
| Android | Debug Kotlin 编译、Detekt、ARM64 构建、R8 压缩及 DEX 方法数检查通过。 |
| 仓库 | 红线、R8 规则、统计文档、Rust 边界全部通过。边界违规 0，平台桥 25。Python 生成物同步检查、C11 头文件语法检查、git diff --check 通过。 |

体积核对使用本次 R8 的 DEX 目录。两份 DEX 的方法引用分别为 373、61,900，合计 62,273，低于总预算 75,000，单份均小于 64,000。本次没有生成或验签正式 APK。未调整签名配置、版本、R8 保留规则及站点覆盖阈值。

桌面报告中 800–839 的局域网和投屏调用分别按原编号加 101 计数，避免与 HTTP 和 SQL 的历史计数冲突。设置模块本轮 917（开始握手）与 918（双端确认）分别返回 25 次和 20 次，均无缺帧或解码拒绝。备份合并 777 的三次无帧来自不完整或无效集合、私密片单容量不足的回滚测试。778 的一次无帧来自 WebDAV 最后一张表注入写入失败的回滚测试。

### 方案验收项与实际测试类

下列测试类已计入常规 JVM 汇总，括号为通过数。这些用例没有跳过。方案中的部分类名是能力名称，复跑时按仓库中的类名筛选。

| 任务 | 主要用例 |
|---|---|
| T1.2 | `ManwaImageAesProtocolTest`（3）、`CossoraAesProtocolTest`（3）、`JmcomicStripMathTest`（1） |
| T1.3 | `NovelImportParsersTest`（11）、`LocalImporterAndStorageTest`（11）、`LocalNovelImportTest`（4） |
| T1.4 | `NativeLocalCatalogTest`（4） |
| T2.1 | `LanSyncEngineTest`（6）、`LanSyncListenerTest`（4）、`LanSyncPakeInteropTest`（3）、`LanSyncUdpDiscoveryTest`（2） |
| T2.2 | `LanCastHttpProxyTest`（6）、`LanCastOfflineRelayTest`（1）、`LanCastManagerTest`（3） |
| T2.3、T2.4 | 上文的备份用例及 `WebDavSyncClientTest`（24）、`SiteCatalogSyncerTest`（18）、`FrozenSiteCatalogSyncTest`（2） |
| T3.1 | `TagDictionaryTest`（4）、`NativeTextBoundaryTest`（3）、`SearchQueryRewriterTest`（13）、`MediaDateParserTest`（4）、`CommonUtilitiesTest`（12）、`SitePageUrlsTest`（3） |
| T1.1、T3.2 | `NativeFetchAndParsePipelineTest`（11）、`SiteKitRoutingAndCacheTest`（12）、`SiteHttpResponseSupportTest`（3）、`SiteHostRetryTest`（2）、`SiteKitExtractionTest`（5）、`SiteExtractorBoundaryTest`（4） |
| T3.3 | `StatsViewModelTest`（7）、`StatsChartsAggregationTest`（4）、`StatsReadingTimeTest`（5） |
| T4.1 | `FileDownloadEngineTest`（19）、`NativeFileDrainTest`（7）、`GalleryOriginalImageFetcherTest`（12） |
| T4.2 | `NativePageWindowTest`（7）。Rust 另测两个线程同时提交同一页，只有一份响应可以推进页码。 |
| T4.3 | `GallerySitesPluginsTest`（13）、`CosblaySitePluginTest`（8） |

另有 9 项站点发布工具测试通过。使用 Clang 编译 `tests/scheduling.c`，分别按基础接口、启用 `RAVEN_SQLITE` 的接口链接 Windows `raven_ffi_c.dll`，实际调用全部 15 个调度入口。覆盖票据取消与优先级、路由过期、同页旧请求、循环游标、非法 UTF-8、越界文件名和无效事务。

### 发布边界

本次 `bundleSiteBase` 生成的 `classes.dex` 为 3,474,464 B。已核对它与构建目录的 `sha256.txt`、Debug APK 内置的 DEX 和摘要一致。正式渠道的 `app/site-base.sha256` 指向原基础包，`app/src/main/assets/site-base-index.json` 保持原样。`tools/site-canary/build/site-plugins/` 中已有的 `index.json` 早于本次 `draft.json`，不可用作本次产物的对照清单。

今后若发布这些站点变更，需依据[站点基础包流程](../../../../../deploy/update-server/README.md#11-站点基础包)审核新摘要和对应的协议 v2 清单，确保客户端固定的基础包可下载。本次只验证本地 Debug 渠道。

### 可复验命令

以下命令从仓库根目录运行。Windows 上应串行执行使用桌面 JNI DLL 的构建，避免同一 DLL 被占用。普通单测、JNI 测试和设备构建的 feature 组合不同。

常规 JVM 中的 WebDAV 套件名为 `WebDavSyncClientTest`。设备回归包含 `NativeBoundaryAndroidTest`、`RustDeviceContractTest`、`LanSnapshotAndroidTest`、`M2ToM4NativeCoreAndroidTest`、`FourKhdReaderAndroidTest` 和 `SiteCatalogUpdateAndroidTest`。目录更新使用 `worker.dex`、`mangacopy.dex`、`copynovel.dex` 和 `hanime1.dex` 四个本地构建产物，在 Debug 缓存的独立目录内逐项核对 SHA-256。声明式规则用例另在测试进程中生成两种 JSON 数据包。

```powershell
$crate = 'rust/raven-parsers/Cargo.toml'
cargo fmt --manifest-path $crate --all -- --check
cargo clippy --manifest-path $crate --workspace --locked --all-targets --all-features -- -D warnings
cargo test --manifest-path $crate --workspace --locked --all-features
cargo tree --manifest-path $crate -p raven-core --all-features --locked | Select-String '\bjni\b'
python -B rust/raven-parsers/bindings/generate.py --check
clang -x c -std=c11 -Werror -fsyntax-only rust/raven-parsers/crates/raven-ffi-c/include/raven_core.h
# Windows 上用 Clang 验证 C11 调度调用，SQLite 导出由 RAVEN_SQLITE 控制声明
cargo build --manifest-path $crate -p raven-ffi-c --locked --all-features
$ffi = 'rust/raven-parsers/crates/raven-ffi-c'
$target = (Resolve-Path rust/raven-parsers/target/debug).Path
$scratch = (New-Item -ItemType Directory -Force build/four-tier/c-abi).FullName
$env:PATH = "$target;$env:PATH"
foreach ($mode in 'base','sqlite') {
    $flags = @()
    if ($mode -eq 'sqlite') { $flags += '-DRAVEN_SQLITE' }
    clang -std=c11 -Wall -Wextra -Werror @flags -I "$ffi/include" "$ffi/tests/scheduling.c" "$target/raven_ffi_c.dll.lib" -o "$scratch/schedule-$mode.exe"
    if ($LASTEXITCODE) { throw 'C11 编译失败' }
    & "$scratch/schedule-$mode.exe" $scratch
    if ($LASTEXITCODE) { throw 'C11 调用失败' }
}
# 安装 OpenSSL 并使 openssl.exe 在 PATH 中可用，避免跳过双签名用例
python -m unittest discover -s deploy/update-server/tests -p test_publish_sites.py
.\gradlew.bat :app:compileDebugKotlin :detekt :app:buildRustPlugins --no-daemon
$env:RAVEN_BENCHMARK = 'true'
$env:RAVEN_CATALOG_BENCHMARK = '1'
$env:RAVEN_TAG_HEAP = '1'
.\gradlew.bat :core:common:test :core:site-spi:test :core:network:testDebugUnitTest :core:media:testDebugUnitTest :core:database:testDebugUnitTest :core:security:testDebugUnitTest :feature:settings:testDebugUnitTest :feature:library:testDebugUnitTest :feature:browse:testDebugUnitTest :feature:reader:testDebugUnitTest :feature:player:testDebugUnitTest :sites:comic:test :sites:novel:test :sites:video:test :sites:audio:test :sites:gallery:test :app:testDebugUnitTest
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle :nativeRegression '-Praven.nativeCoverage=true'
pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict
pwsh -NoProfile -File tools/plugin-bench/check-rust-boundary.ps1 -Strict
pwsh -NoProfile -File scripts/check-redlines.ps1
pwsh -NoProfile -File scripts/audit-r8.ps1
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
.\gradlew.bat :app:minifyReleaseWithR8
pwsh -NoProfile -File scripts/audit-apk-size.ps1 -DexDirectory app/build/intermediates/dex/release/minifyReleaseWithR8
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :tools:site-canary:bundleSites '-Praven.testInstalledBase=true'
```

性能用例分别由 `RAVEN_CATALOG_BENCHMARK=1`、`RAVEN_TAG_HEAP=1` 和 instrumentation 参数 `-e ravenPipelineAB true` 显式开启。平板测试仅在核对型号及两个 Debug 包名后进行。站点更新测试还需要独立的测试包目录和 `ravenUpdatePackages`，使用后移除测试文件。
