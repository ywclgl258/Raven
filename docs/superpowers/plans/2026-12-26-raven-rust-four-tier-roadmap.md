# Raven 四梯队 Rust 化演进方案（2026-12-26）

> [分批实施与验收记录](../acceptance/four-tier/20261226/verification.md)列出每项的生产入口、真机样本和剩余工作。下表为规划时的预留号段。原有配对协议已使用 `772..775`，实际保留这些编号，备份校验、合并和加密预览使用 `776..778`，独立 CBC 使用 `779`。数据库快照分页使用 `568`。目录同步使用 `650..655`，局域网传输与握手使用 `800..817`，投屏使用 `820..824`、`827..831`。下载调度使用 `637`、`850..859` 和 `870..873`，浏览编排使用 `860..869`。

> **文档定位**：承接 [全量 Rust 迁移方案](2026-12-21-raven-rust-core.md)（P0–P10 基线与独立验收）与 [Rust 核心高性能与跨平台演进方案](2026-12-25-raven-rust-core-crossplatform-perf.md)（M1–M4 已全部落地），定义下一阶段按投入产出比划分的 **Tier 1 – Tier 4** 四个梯队实施方案。
> **工程红线**：严格遵守 [AGENTS.md](../../../AGENTS.md) —— `minSdk = 24`、`targetSdk = 36`、`compileSdk = 37.1`、JDK 17；Rust 保留 unwind（**严禁**启用 `panic = "abort"`，JNI 依赖 `catch_unwind`）；凭据仅由 `SessionVault` 加密保管，严禁外泄至 CDN/更新器/备份/日志；插件下发包不得携带原生动态库；严控 `Cargo.lock` 新增依赖；未经用户明确指令严禁 `git push`、打版本 Tag、创建或修改 Release。

---

## 1. 现状基线与 Opcode 号段规划

### 1.1 现状基线（截至 2026-12-26）

- **已完成资产**：
  - `rust/raven-parsers/crates/raven-core`：123 个纯 Rust 模块（`cargo tree -p raven-core --all-features` 零 `jni` 依赖），覆盖 39 个活跃站点主体解析、SQLite 读写与 FTS4、V2 HTTP 传输、HTTP 磁盘缓存与媒体重定向缓存（ops `620..=628`）、零拷贝流式直写落盘 + SHA-256（op `630`）、更新/WebDAV 判定（ops `631`–`632`）、Rust 内部 `fetchAndParse` 闭环（op `635`）、全书重复扫描与流式 CBZ 打包（ops `740..=741`）、DLNA Cast SOAP/MIME（op `742`）、零拷贝图库探测（`gallery probe`, op `743`）、`PinKdf` / `BackupCodec` / `LanSyncCrypto` / `SignedMirrorManifest`（ops `760..=771`）。
  - `rust/raven-parsers/crates/raven-ffi-c`：导出 9 个 panic-safe C-ABI 符号与 `include/raven_core.h`，可直接对接 iOS / Desktop / CLI。
  - `tools/plugin-bench/check-rust-boundary.ps1 -Strict`：边界违规 `0` 条，已登记平台桥 `25` 条。
  - `rust/raven-parsers/Cargo.toml`：Release 配置为 `opt-level = "s"`、`lto = "fat"`、`codegen-units = 1`、`strip = "symbols"`（保留 unwind）。
- **本方案目标**：不再做“零碎逻辑套壳进 JNI”，而是按 **性能/内存收益 × 跨平台复用 × 工程风险** 推进四梯队演进：**大块 IO 零拷贝闭环 → 跨平台完整协议栈 → 常驻词库与站点风控收敛 → 重型编排引擎与 UniFFI 现代化**。

### 1.2 Opcode 号段预留表

基于 `rust/raven-parsers/crates/raven-core/src/lib.rs` 现有分发范围（`500..=599` database、`600..=699` network、`700..=759` media、`760..=799` security、`800..=899` 空闲）。**落地前须逐项核对各模块 `mod.rs` 实际占用号，严禁复用历史编号**：

| 号段 | 归属模块 | 预留用途 | 对应任务 |
|---|---|---|---|
| `570..=579` | `database` | 统计聚合 SQL 查询（`StatsAggregation`） | T3.3 |
| `636..=659` | `network` | 下载+AES解密直落盘闭环（`636`）、WebDAV XML/同步（`638..=640`）、镜像租约与风控/挑战判定（`642..=645`）、目录同步差分 | T1.2, T2.3, T2.4, T3.2 |
| `744..=759` | `media` | JM 切片坐标/像素反混淆（`744`）、EPUB/CBZ 流式解包与导入（`745..=747`）、本地库清单扫描与图库下载审计（`748..=749`）、下载状态机命令 | T1.2, T1.3, T1.4, T4.1 |
| `772..=799` | `security` | AES-128/256-CBC（Manwa2 图片 / Cossora 内嵌视频，`772..=774`）、`BackupValidator` / `LegacyR34vBackupAdapter`（`775..=778`） | T1.2, T2.3 |
| `800..=839` | `lansync` / `lancast`（新模块或 `facade` 句柄 API） | 局域网同步与 DLNA 投屏中继句柄式服务与发现 | T2.1, T2.2 |
| `840..=859` | `text` / `sitespi`（新模块） | 标签词库检索、简繁归一、日期/时间/URL 清洗、JS 提取与 Base62 | T3.1, T3.2 |

---

## 2. 四梯队总览

| 梯队 | 核心主题 | 子任务 | 主要收益 | 风险等级 |
|---|---|---|---|---|
| **Tier 1** | 高收益零拷贝 IO 与热路径闭环 | T1.1 – T1.4 | 消除响应体/密文/归档字节跨 JNI 双程拷贝与 JVM 堆峰值 | 低–中 |
| **Tier 2** | 高纯度跨平台协议与本地服务引擎 | T2.1 – T2.4 | 局域网同步、投屏中继、备份全链与目录同步单源复用至 Android / iOS / Desktop | 中 |
| **Tier 3** | 常驻词库、文本基建与站点风控收敛 | T3.1 – T3.3 | 降低常驻堆占用；节点选择/风控/解析单次 JNI 闭环；SQL 下沉聚合 | 低–中 |
| **Tier 4** | 重型业务状态机、声明式站点与 FFI 现代化 | T4.1 – T4.3 | 逼近“Kotlin 仅 UI”终态；淘汰手工数字 opcode，转向强类型跨端 FFI | 中–高 |

---

## 3. Tier 1 — 高收益零拷贝 IO 与热路径闭环

### T1.1 全站铺开 `fetchAndParse`（op 635）零拷贝闭环
- **现状**：M4.1 已打通 Rust 内部「抓响应 → 调解析 → 返回结果帧」闭环（原始 HTML/JSON 0 字节进 JVM 堆），但当前全仓仅 **2 处**调用：[Asmr100Lookup.kt](../../../sites/audio/src/main/kotlin/com/raven/app/sites/audio/Asmr100Lookup.kt) 与 [BaozimhSources.kt](../../../sites/comic/src/main/kotlin/com/raven/app/sites/comic/BaozimhSources.kt)。其余 37 个活跃站的公开列表/详情/搜索页仍走「Rust 抓响应 → 拷入 JVM `ByteArray`/`String` → 再跨 JNI 回传 Rust 解析」的双程拷贝。
- **实施步骤**：
  1. 扩展 `core/network/.../SiteHttpClient.kt` 的 `fetchAndParse` 对常用公开 GET 请求头、超时、重定向边界与状态码返回的覆盖，确保非 2xx 与挑战页保留原有回退语义。
  2. 按批量收益从高到低分批接入：`:sites:gallery`（WordPress 模板可一次覆盖 7 站）→ `:sites:comic`（优先 `CopyHotChapterList.kt`、`Manwa2Catalogue.kt` 等现成双步调用）→ `:sites:video` → `:sites:novel`（`LinovelibSitePlugin.kt`）→ `:sites:audio`。
  3. 仅迁移**公开无凭据 GET** 链路；需要会话凭据、Cookie 写入、POST 或挑战解锁的请求继续走常规路径。
- **验收标准**：每批接入后运行对应 `:sites:*:nativeRegression` 与 `check-site-coverage.ps1 -Fixtures -Strict` 保持零回归；抽样站点在 `LiveSiteTimingAndroidTest` 中对比接入前后耗时与分配量。

### T1.2 加密媒体 AES-CBC 解密 + JM 反混淆下沉（ops `636` / `744` / `772..=774`）
- **涉及文件**：
  - [ManwaImageAesProtocol.kt](../../../sites/comic/src/main/kotlin/com/raven/app/sites/comic/ManwaImageAesProtocol.kt)：现代 `/en_images/` 为 `iv(16B) || AES-256-CBC/PKCS5Padding`（密钥 `UTF-8 aesKey.copyOf(32)`）；旧版 `?v=20220724` 为 `AES-128-CBC/NoPadding`（固定键作 key 与 IV）；明文 JPEG/PNG/GIF/WebP 魔数幂等直通。
  - [CossoraAesProtocol.kt](../../../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/CossoraAesProtocol.kt)：Cosplaytele 内嵌 `cossora.stream` 页面中提取并解密 Base64 `iv(16B) || AES-256-CBC/PKCS5Padding` 的 m3u8 / 封面地址。
  - [JmcomicStripMath.kt](../../../sites/comic/src/main/kotlin/com/raven/app/sites/comic/JmcomicStripMath.kt) 与 [JmcomicBitmapUnscrambler.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/reader/JmcomicBitmapUnscrambler.kt)。
- **关键技术决策（避坑）**：
  - `raven-core/Cargo.toml` 当前 `ring = "=0.17.14"` 仅提供 AEAD（AES-GCM / ChaCha20-Poly1305），**不包含原始 AES-CBC**。
  - 优先在 `crates/raven-core/src/security/aes_cbc.rs` 实现零新增第三方依赖的纯 Rust AES-128/256-CBC（支持 PKCS#7 与 NoPadding 两种模式），或经评审后锁定极简 `aes` + `cbc` crate（需同步审查 `Cargo.lock` 与 `.so` 增量）。
  - 与 `op 630` 流式落盘合并为 `fetch_and_decrypt_drain`（`op 636`）：网络读取 → AES 解密 → 明文直接落盘，密文 0 字节进入 JVM 堆。
  - JM 切片算法下沉 `crates/raven-core/src/media/unscramble.rs`（`op 744`）：Android 端可保留硬解 `Bitmap` 按 Rust 计算的切片矩形绘制，跨平台宿主机直接调用纯 Rust 像素缓冲重排函数。
- **验收标准**：与 Kotlin JCE 实现进行双向互操作与边界测试（明文魔数幂等、非法 PKCS#7 填充/截断密文拒绝、旧版 `?v=20220724` 样本、Cossora 嵌页正则与 URL 白名单校验、JM 各章节 ID 切片数边界）。

### T1.3 EPUB 与本地漫画归档（CBZ/ZIP）流式解析与导入（ops `745..=747`）
- **涉及文件**：[EpubNovelParser.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/novel/EpubNovelParser.kt)（现用 `ZipInputStream` 将整本解压进 JVM `LinkedHashMap<String, ByteArray>` 再跑 JDK DOM）、[LocalComicSources.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalComicSources.kt)、[LocalImportWriter.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalImportWriter.kt)。
- **实施方案**：复用现有 `flate2 = "=1.1.11"`、`crc32fast = "=1.5.6"` 与 `books/local.rs`，在 `crates/raven-core/src/books/epub.rs` 与 `media/archive_import.rs` 实现 ZIP 中央目录索引解析：
  - 接收文件路径或 FD，按需解压章节与封面，严禁整本常驻内存。
  - 强制路径归一化防 zip-slip（拒绝 `..` 与绝对路径）、单条目及总解压字节硬上限、XML 拒绝 `DOCTYPE` / 外部实体（防 XXE）。
- **验收标准**：复跑并扩展 `EpubNovelParserTest` / `LocalLibraryImporterTest`，覆盖畸形 ZIP、路径穿越 `../`、解压炸弹、缺失 `META-INF/container.xml` 或 OPF 负例。

### T1.4 本地库清单扫描与图库下载审计（ops `748..=749`）
- **涉及文件**：[LocalLibraryCatalog.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalLibraryCatalog.kt)、[GalleryDownloadAudit.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryDownloadAudit.kt)、[GalleryDiskFiles.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryDiskFiles.kt)。
- **实施方案**：参照已落地的 `media/duplicate_scanner.rs`（op `740`），新建 `crates/raven-core/src/media/local_catalog.rs`，单次 `std::fs` 遍历完成 `book.json` 读取与校验、缺页/损坏图审计、自然排序（复用 `natural.rs`）和磁盘体积统计，单帧返回清单结果。
- **验收标准**：与现有 `LocalLibraryCatalog` 返回字段及缓存语义逐项一致；对比大目录（50 本 × 200 页）扫描耗时与 JVM 分配量。

---

## 4. Tier 2 — 高纯度跨平台协议与本地服务引擎

### T2.1 局域网同步整套协议与 Socket 引擎（`lansync/*`）
- **涉及文件**：`feature/settings/.../lansync/` 下的 `LanSyncListener.kt`（Java `ServerSocket`）、`LanSyncUdpDiscovery.kt`（`DatagramSocket`）、`LanSyncHandshake.kt`、`LanSyncProtocol.kt`、`LanSyncFrameCodec.kt`、`LanMediaCatalog.kt`、`LanMediaTransfer.kt`、`LanSyncEngine.kt`、`LanSyncClientActions.kt`（合计逾 1,400 行）。
- **实施方案**：
  - 在 `crates/raven-core/src/lansync/` 复用 `tokio::net::{TcpListener, TcpStream, UdpSocket}`、`security/jpake.rs`、`security/lan_sync.rs` 与 `flate2`，完整迁入有界连接池（上限 8）、握手超时、PAKE 会话状态机、帧编解码与大文件流式直传。
  - 经 `facade.rs` 暴露句柄式接口（`lansync_start` / `stop` / `discover` / `send` / `poll_event`），并同步导出至 `raven-ffi-c`。
  - Android 侧仅保留 `LanSyncNsdDiscovery`（系统 mDNS API）与 `LanSyncTrustStore`（Keystore 密钥容器）两处薄桥。
- **验收标准**：双端回环互传测试（同步载荷、大文件校验、错码拒绝、并发连接上限、取消即时释放端口）；新增 `raven-ffi-c` 冒烟用例。

### T2.2 DLNA 投屏 HTTP 中继代理与 SSDP 发现（`LanCastHttpProxy` / `LanCastDiscovery`）
- **涉及文件**：[LanCastHttpProxy.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastHttpProxy.kt)、[LanCastDiscovery.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/cast/LanCastDiscovery.kt)、`LanCastRelayResponse.kt`。
- **实施方案**：
  - 在 `crates/raven-core/src/media/cast_relay.rs` 以 `tokio::net::TcpListener` 绑定指定私网 IPv4、签发一次性 16B 随机 Token、校验来源 Renderer IPv4、直接桥接本地文件或 `transport_v2` 上游流（复用 `media/range.rs` 与 `cast_protocol.rs`），高码率视频流不再经过 JVM 缓冲搬运。
  - SSDP `M-SEARCH` 组播收发与 XML `LOCATION` 解析下沉 `crates/raven-core/src/media/cast_discovery.rs`。
- **验收标准**：覆盖 MP4 Range 拖动、HLS 清单重写与分片转发、非法来源 IP / Token 返回 `403`、会话关闭立即释放监听套接字。

### T2.3 备份全链路闭环与 WebDAV 协议引擎（ops `775..=778` / `638..=640`）
- **涉及文件**：`core/security/.../BackupValidator.kt`（含 `Collections` / `Library` / `Settings`，约 600 行）、`LegacyR34vBackupAdapter.kt`（含 `Models` / `Mapping` / `PersonalMapper`，约 796 行）、[WebDavSyncClient.kt](../../../feature/settings/src/main/kotlin/com/raven/app/feature/settings/WebDavSyncClient.kt) 与 `WebDavRevision.kt`。
- **实施方案**：
  - 将 `RVNBK02` 与旧版 R34V 备份的「解密（已有）→ 结构与边界校验 → 格式映射 → SQLite 合并写入（已有）」串联为 Rust 内部事务闭环，避免大备份导入时多份 Kotlin 对象图同时常驻堆内存。
  - WebDAV `PROPFIND` XML 解析、ETag/revision 比较与冲突判定下沉 `crates/raven-core/src/network/webdav.rs`（复用 `op 632` 重定向校验与 `transport_v2`）。
- **验收标准**：复跑 `BackupCodecTest`、`BackupValidatorTest`、旧版 R34V 兼容样本与 `WebDavSyncTest`，验证坏口令、截断文件、重复恢复幂等与私密空间过滤。

### T2.4 插件目录同步与签名更新引擎（`SiteCatalogSyncer` / `UpdateApkFiles`）
- **涉及文件**：[SiteCatalogSyncer.kt](../../../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteCatalogSyncer.kt)（549 行，`:feature:settings` 最大非 UI 文件）、`SignedChannel.kt`、`UpdateApkFiles.kt`（180 行）。
- **实施方案**：将目录清单差分、`minHostVersion` 与冻结站点拦截、SHA-256 校验、原子目录切换与回滚状态机下沉 `crates/raven-core/src/sites/catalog_sync.rs`（复用 `security/manifest.rs` 与 `network/sync_policy.rs`）；Android 侧仅保留 `DexClassLoader`、`PackageInstaller` 与最终证书检查薄桥。
- **验收标准**：复跑 `SiteCatalogSyncerTest`、`FrozenSiteCatalogSyncTest`、`SiteCatalogUpdateAndroidTest`，验证篡改拒收、失败回滚与冻结站永不回流浏览列表。

---

## 5. Tier 3 — 常驻词库、文本基建与站点风控收敛

### T3.1 标签词库检索 + 简繁归一 + 时间/URL 清洗（ops `840..=846`）
- **涉及文件**：`core/common/.../{TagDictionary,TagDictionaryLookup,ChineseScriptNormalizer,MediaDateParser,TimestampParser,UrlSanitizer}.kt`。
- **实施方案**：扩展 `crates/raven-core/src/dictionary/native_store.rs` 提供前缀/模糊/反查接口，内嵌紧凑简繁映射表，替代 JVM 堆常驻大 Map；日期/相对时间与 URL 清洗收拢为单源实现。
- **验收标准**：与 `TagDictionaryTest`、`ChineseScriptNormalizerTest`、`MediaDateParserTest`、`UrlSanitizerTest` 行为 100% 等价；验证词库在 JVM 堆的常驻占用下降。

### T3.2 站点公共路由、挑战/限流判定与提取器（ops `642..=645` / `847..=849`）
- **涉及文件**：[MirrorLeaseRouter.kt](../../../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/MirrorLeaseRouter.kt)、[SiteHttpResponseSupport.kt](../../../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/SiteHttpResponseSupport.kt)、`JsExtractor.kt`、`Base62Packer.kt`、`HtmlUrlCleaner.kt`。
- **实施方案**：将主机租约冷却状态机与统一挑战/429 关键词判定迁入 `crates/raven-core/src/network/host_router.rs` 与 `response.rs`，直接串联至 `fetchAndParse`（op `635`），实现单次 JNI 调用内完成「选节点 → 发请求 → 判定 429/挑战 → 故障切换 → 解析返回」。
- **验收标准**：复跑 `MirrorLeaseRouterTest`、`SiteHttpResponseSupportTest`、`SiteHostRetryTest`、`Base62PackerTest`、`JsExtractorTest`。

### T3.3 统计聚合 SQL 下沉（ops `570..=572`）
- **涉及文件**：[StatsAggregation.kt](../../../feature/library/src/main/kotlin/com/raven/app/feature/library/StatsAggregation.kt) 及 `crates/raven-core/src/database/`。
- **实施方案**：以 SQLite `GROUP BY` 与时间桶聚合查询替代把历史/收藏/下载全表拉回 Kotlin 再循环统计。
- **验收标准**：覆盖按日/周/月/全量区间、隐私空间隐藏过滤、空库与跨时区边界单测。

---

## 6. Tier 4 — 重型业务状态机、声明式站点与 FFI 现代化

> 本梯队属于终态架构演进，建议在 Tier 1–3 及 Phase 2 独立专项（Room 生产退场、死 Jsoup 与 `worker.dex` 清理、Schema v21 索引迁移）收口后按模块推进。

### T4.1 下载执行引擎全下沉（P6 终态）
- **涉及文件**：[FileDownloadEngine.kt](../../../core/media/src/main/kotlin/com/raven/app/core/media/download/file/FileDownloadEngine.kt)、`DownloadCoordinator.kt`、`GalleryDownloadWorker.kt`、`GalleryImageFetcher.kt`、`ReaderBuffer.kt`。
- **架构设计**：Rust Tokio 下载调度器直接驱动 `op 630`/`636` 流式落盘（含可选 AES 解密）、SQLite 状态持久化、并发限速、失败退避与断点对账（206 续传 / 200 重建 / 416 对账 / ETag 变更），通过轻量事件流回调通知 Kotlin UI 与前台通知栏；Android `GalleryDownloadService` 与 WorkManager 仅负责系统保活、通知展示与周期唤醒。

### T4.2 浏览 / 搜索 / 订阅编排与会话隔离
- **涉及文件**：`HomeFeedLoader.kt`、`CrossSiteSearchRunner.kt`、`SingleSiteSearchRunner.kt`、`ExploreFeedLoader.kt`、`SubscriptionSyncRunner.kt`、`SubscriptionSyncChecks.kt`。
- **架构设计**：由 `raven-core` 持有搜索分页游标、跨站并发扇出、过期页丢弃（`sessionEpoch` / `routeEpoch`）与订阅频率预测调度；Kotlin ViewModel 退化为纯 Intent → UI State 映射层。

### T4.3 站点声明式规则扩张 + UniFFI 替代手工数字 Opcode
- **声明式规则**：配合 Phase 2 清理 69 文件死 Jsoup 与 `worker.dex`，逐步将常规静态/WordPress/JSON 站点迁移至签名校验的 `rust-rules` 规则包（扩展 `op 262..=264` 能力集；插件包仍严禁携带 `.so`）。
- **Schema 驱动 FFI**：在 `crates/raven-core/src/facade.rs` 与 `crates/raven-ffi-c` 之上引入 UniFFI（或等值代码生成方案），优先让 Tier 2 / Tier 4 新增跨端模块直接使用强类型接口，逐步淘汰手工二进制帧与数百个数字 opcode；历史 V1/V2 opcode 保留兼容窗口后平滑退场。

---

## 7. 明确不 Rust 化的长期边界（Kotlin / Android 薄桥白名单）

参照 [rust-boundary-allowlist.json](../../../tools/plugin-bench/rust-boundary-allowlist.json)，以下能力长期保留在 Kotlin / Android 侧，避免无效跨 JNI 开销或触犯系统安全边界：

1. **Android Keystore 与安全容器**：`VaultCipher` 及各 `*Store` 的密钥托管与 AES-GCM 加解密。
2. **媒体渲染与硬件加速**：`Media3`、`MediaSession`、硬解 Surface、音频焦点、`NCNN` Vulkan 推理加速桥。
3. **用户可见浏览器与认证**：`WebView` 登录页、Cloudflare 挑战解锁、图库解锁页。
4. **系统调度与存储接入**：WorkManager 唤醒、前台服务、系统通知、SAF 文件描述符、PiP、刷新率/色域控制、生物识别。
5. **Jetpack Compose UI**：`:core:designsystem`（37,850 行）及各 `:feature:*` 界面、动效、导航、ViewModel 状态绑定。
6. **低频微秒级纯小工具**：简单枚举文案映射、轻量 UI 格式化等跨 JNI 反而增加开销的代码。

---

## 8. 依赖图、并行拆包与统一验证门禁

### 8.1 任务依赖 DAG

```mermaid
flowchart LR
    T11["T1.1 fetchAndParse 全站铺开"] --> T32["T3.2 镜像租约与风控收敛"]
    T12["T1.2 AES-CBC 与 JM 反混淆"] --> T41["T4.1 下载执行引擎全下沉"]
    T13["T1.3 EPUB/CBZ 流式解包导入"]
    T14["T1.4 本地库扫描与下载审计"]
    T21["T2.1 lansync 协议与 Socket"] --> T43["T4.3 声明式站点与 UniFFI"]
    T22["T2.2 Cast 中继代理与 SSDP"]
    T23["T2.3 备份闭环与 WebDAV"]
    T24["T2.4 目录同步与签名更新"] --> T43
    T31["T3.1 词库检索与简繁归一"]
    T32 --> T42["T4.2 浏览/搜索/订阅编排"]
    T33["T3.3 StatsAggregation SQL 聚合"]
    T41 --> T43
    T42 --> T43
```

### 8.2 建议执行批次（支持并行分派 `omp` / 多 Agent）

| 批次 | 并行任务包 | 前置依赖 | 合并重点 |
|---|---|---|---|
| **Batch A** | T1.1（按站点组切分）‖ T1.3 ‖ T1.4 ‖ T3.3 | 无 | 互不重叠模块，最快见效 |
| **Batch B** | T1.2（AES-CBC + `op 636` + JM）‖ T3.1 | 确认是否零依赖实现 AES-CBC | 审查 `Cargo.lock` 与 `.so` 增量 |
| **Batch C** | T2.1（`lansync`）‖ T2.2（`lancast`） | 预留 `800..=839` 句柄 API | 双端回环测试与端口释放 |
| **Batch D** | T2.3（备份 + WebDAV）‖ T2.4（`SiteCatalogSyncer`） | 无 | 兼容旧版 R34V 与篡改拒收测试 |
| **Batch E** | T3.2（租约 + 风控 + `fetchAndParse`） | T1.1 | 减少多跳回切 Kotlin 协程 |
| **Batch F** | T4.1 ‖ T4.2 → T4.3 | Batch A–E + Phase 2 Room/死 Jsoup 收口 | 架构终态迁移与 FFI 现代化 |

### 8.3 统一验证门禁（每批合入前必跑）

```powershell
# 1. Rust 质量与零 jni 边界校验
$crate = 'rust/raven-parsers/Cargo.toml'
cargo fmt --manifest-path $crate --all -- --check
cargo clippy --manifest-path $crate --workspace --locked --all-targets --all-features -- -D warnings
cargo test --manifest-path $crate --workspace --locked --all-features
cargo tree --manifest-path $crate -p raven-core --all-features | Select-String '\bjni\b'  # 必须 0 命中

# 2. Android / JVM 编译、单测、Detekt 与 ARM64 .so 构建
.\gradlew.bat :app:compileDebugKotlin :detekt :app:buildRustPlugins --no-daemon
# 另按受影响模块运行 :core:* / :sites:* / :feature:* 单测与 :nativeRegression

# 3. 仓库红线、R8、体积与边界门禁
pwsh -NoProfile -File scripts/check-redlines.ps1
pwsh -NoProfile -File scripts/audit-r8.ps1
pwsh -NoProfile -File scripts/audit-stats.ps1 -Verify
pwsh -NoProfile -File tools/plugin-bench/check-rust-boundary.ps1 -Strict
# Release/体积核对：pwsh -NoProfile -File scripts/audit-apk-size.ps1
```

- **真机回归**：仅在 `com.raven.app.debug`（平板 `25079RPDCC`）上运行对应 `androidTest` 与性能 A/B 对比，严禁触碰正式包 `com.raven.app` 与用户数据。
- **独立记录**：每批完成后更新 `docs/superpowers/plans/2026-12-25-raven-rust-core-crossplatform-perf.md` 或对应验收目录中的实测结果、`.so` 体积变化、性能前后对比及未迁项说明。
