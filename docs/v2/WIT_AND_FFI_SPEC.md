# WIT v1.0 契约蓝图、40 站迁移清单与 UniFFI 规范

> 配合阅读：[README.md](README.md) · [ARCHITECTURE_BOUNDARIES.md](ARCHITECTURE_BOUNDARIES.md) · [ROADMAP_AND_HANDOFF.md](ROADMAP_AND_HANDOFF.md)  
> 参考源：[SITE_PLUGIN_GUIDE.md](../SITE_PLUGIN_GUIDE.md) · [SiteModels.kt](../../core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt)

---

## 1. WIT v1.0 契约蓝图（路线 B：瘦插件 + 胖 Host Kit）

当前已冻结 **`raven:plugin@1.0.0`**（见 [raven-plugin.wit](../../rust/wit/raven-plugin.wit)，由 **WP-2.1** 交付，`sample_echo.wasm` 实测 **91.18 KB**，`.cwasm` 暖加载 **3.688 ms**）。按以下接口拆解，**严禁把 `regex`/`scraper`/`html5ever`/`serde_json`/`aes`/`md5` 编入每个 `.wasm` 插件**：

| WIT 接口 | 方向 | 对应 v1 SPI / 基建 | 职责说明 |
|---|---|---|---|
| `raven:host/kit` | Host → Guest | `SiteKit` + `JsExtractor` + `Base62Packer` + `HtmlUrlCleaner` | HTML/CSS 选择器提取、安全正则（禁止灾难回溯）、URL 规范化、Base62 解包、JSON 路径读取、MD5/SHA-256/HMAC/AES |
| `raven:host/http` | Host → Guest | `HttpClientAdapter` | 仅放行插件声明域名；自动经 `HostPacer`、`SiteCookieJar`、`authEpoch` 与 `rustls` 执行 |
| `raven:host/session` | Host → Guest | `SiteSessionStore` | 按 `accountId` 桶读写凭证（注意 `exhentai -> ehentai`、`copynovel -> mangacopy` 共享桶），永不暴露明文给其他站点 |
| `raven:plugin/core` | Guest → Host | `SitePlugin.descriptor` / `workFeatures` / `hostRouter` / `linkResolver` | 返回不可变元数据、频道/排序/筛选声明、评论/阅读器菜单布局标识（禁止下发任意 UI 或颜色） |
| `raven:plugin/sources` | Guest → Host | `FeedSource` / `VideoSource` / `GallerySource` / `NovelSource` / `SearchSource` / `DirectorySource` / `SeriesSource` / `WorkCommentSource` | 按站点能力按需导出；未声明能力返回 `unsupported` |
| `raven:plugin/auth` | Guest → Host | `AuthProvider` | 登录表单/JWT/Cookie 导入验权/默认常驻 Cookie（如 EH `nw=1`） |
| `raven:plugin/media` | Guest → Host | `MediaTransportHook` / `ImageUnscrambler` | 媒体流前缀探测/解包（如 `RouPngProtocol`）与图页条带反混淆几何计划（如 JMComic） |

**体积与安全预算**：
- 单站 `.wasm` 目标：稳定版 `wasm32-wasip2` + `opt-level="z"` + `lto=true` + `strip=true`（含 ~91 KB WASI p2 / `std` 基线，未跑 `wasm-opt`）未压缩 **`< 256 KB`**（硬上限 `512 KB`，试点 5 站实测 `131–247 KB` raw / `49–100 KB` gzip）。
- 沙箱约束：`WasiCtx::builder().build()`（零 preopens / env / stdio / sockets）；每次调用独立 `Store`，未来 WP-2.1 增加 fuel / epoch 执行超时上限防止恶化死循环。
- 热更新清单：`wasm/v2/index.json` + Ed25519 签名 + 单包 SHA-256；保留 GitHub (`Raven-Plugins`) 与 VPS 双源及 ETag 机制，**一份 `.wasm` 同时发给 Android 与 Windows**。

---

## 2. 40 站全量迁移清单（严格对齐 `SiteModels.kt`）

> 共享账号桶：`exhentai → ehentai`、`copynovel → mangacopy`。  
> 冻结/退役站点保留在 `SiteId.FROZEN`（`coserslove`）与 `SiteId.RETIRED_HOSTS`（13 个历史 ID）用于历史收藏、备份与离线库识别，不进入 WASM 活跃站点列表。

### 2.1 视频站（14 站：12 视频 + 2 番剧）

| SiteId | 迁移批次 | 所属 WP | 关键特殊能力 / 注意事项 | v1 测试目录 |
|---|---|---|---|---|
| `hanime1` | **试点** | WP-2.3 | 默认首站；WebView Cookie 账号频道（喜欢/稍后再看/订阅） | `sites/video/src/test/` |
| `r34v` | 第二批 | WP-4.4 | 可选账号 + 原站视频下载 (`NATIVE_VIDEO_DOWNLOADS`) | `sites/video/src/test/` |
| `iwara` | 第二批 | WP-4.4 | `VIDEO` + `PHOTO` 双类型；JWT Bearer；原站文件下载 | `sites/video/src/test/` |
| `missav` | 第二批 | WP-4.4 | 多镜像 `MirrorLeaseRouter` | `sites/video/src/test/` |
| `rouvideo` | 第二批 | WP-4.4 | `MediaTransportHook`（`RouPngProtocol` 解包） | `sites/video/src/test/` |
| `pornhub` | 第二批 | WP-4.4 | 分类/演员/频道目录 | `sites/video/src/test/` |
| `hohoj` | 第二批 | WP-4.4 | 首页提取分类 + `p` 分页 | `sites/video/src/test/` |
| `leakgallery` | 第二批 | WP-4.4 | 公开列表首批 | `sites/video/src/test/` |
| `javmenu` | 第二批 | WP-4.4 | 站内安全验证挑战 | `sites/video/src/test/` |
| `cospie` | 第二批 | WP-4.4 | `AgeConfirmation` 年龄确认门禁 | `sites/video/src/test/` |
| `javguru` | 第二批 | WP-4.4 | 多线路切换（SB/VO/LU/VI/DD/JK）+ 站外播放 | `sites/video/src/test/` |
| `xasiat` | 第二批 | WP-4.4 | 站内验证 + MP4 分段响应 | `sites/video/src/test/` |
| `huazidm` | 第二批 | WP-4.4 | 番剧分集选线 + 搜索验证码提示 | `sites/video/src/test/` |
| `mxfuns` | 第二批 | WP-4.4 | 番剧分类分页 + 分集选线 | `sites/video/src/test/` |

### 2.2 漫画站（6 站）与连载漫画站（6 站）

| SiteId | 分类 | 迁移批次 | 所属 WP | 关键特殊能力 / 注意事项 | v1 测试目录 |
|---|---|---|---|---|---|
| `ehentai` | 漫画 | **试点** | WP-2.3 | `WebViewCookie` 7 状态机 + `?nl=` 自愈 + 原图/归档下载 + `nw=1` | `sites/comic/src/test/` |
| `jmcomic` | 漫画/连载 | **试点** | WP-2.3 | `ImageUnscrambler`（条带反混淆）+ `MirrorLeaseRouter` + `SeriesSource` | `sites/comic/src/test/` |
| `exhentai` | 漫画 | 第二批 | WP-4.3 | 与 `ehentai` 共享账号桶；全站需登录；禁用 Feed 快照 | `sites/comic/src/test/` |
| `nhentai` | 漫画 | 第二批 | WP-4.3 | 排除标签/语种/页数筛选 + `/api/v2/galleries/{id}/comments` | `sites/comic/src/test/` |
| `hitomi` | 漫画 | 第二批 | WP-4.3 | 站点索引解析 + 多榜期 | `sites/comic/src/test/` |
| `wnacg` | 漫画 | 第二批 | WP-4.3 | 中日双语分页合并 (`DualLanguageMerger`) | `sites/comic/src/test/` |
| `mangacopy` | 连载 | 第二批 | WP-4.3 | 可选账号（与 `copynovel` 共享桶）+ 作品/单话评论发帖回复 | `sites/comic/src/test/` |
| `relamanhua` | 连载 | 第二批 | WP-4.3 | 可选账号 + `SeriesSource` | `sites/comic/src/test/` |
| `manwa2` | 连载 | 第二批 | WP-4.3 | 章节换线 + 图页分页 | `sites/comic/src/test/` |
| `baozimh` | 连载 | 第二批 | WP-4.3 | AMP 分类 + 阅读器子页串接 | `sites/comic/src/test/` |
| `guazimanhua` | 连载 | 第二批 | WP-4.3 | JSON-LD + DOM 章节目录 | `sites/comic/src/test/` |
| `hipmh` | 连载 | 第二批 | WP-4.3 | 章节分页最多 40 页 | `sites/comic/src/test/` |

### 2.3 写真站（11 站）、音声站（1 站）与轻小说站（2 站）

| SiteId | 分类 | 迁移批次 | 所属 WP | 关键特殊能力 / 注意事项 | v1 测试目录 |
|---|---|---|---|---|---|
| `asmr100` | 音声 | **试点** | WP-2.3 | `MediaKind.AUDIO` + 音轨树/字幕 + 可选账号 + `NATIVE_AUDIO_DOWNLOADS` | `sites/audio/src/test/` |
| `linovelib` | 轻小说 | **试点** | WP-2.3 | `NovelSource`（分卷/章节正文/插图） | `sites/novel/src/test/` |
| `copynovel` | 轻小说 | 第二批 | WP-4.2 | `NovelSource` + 与 `mangacopy` 共享账号桶 + 评论交互 | `sites/novel/src/test/` |
| `4khd` | 写真 | 第二批 | WP-4.2 | 复用 WordPress 写真引擎 | `sites/gallery/src/test/` |
| `everia` | 写真 | 第二批 | WP-4.2 | 复用 WordPress 写真引擎（多内容页 + 动态图床域） | `sites/gallery/src/test/` |
| `4kup` | 写真 | 第二批 | WP-4.2 | WordPress 写真 + 嵌套评论 | `sites/gallery/src/test/` |
| `galleryepic` | 写真 | 第二批 | WP-4.2 | 目录式搜索 + Coser/角色/系列目录 | `sites/gallery/src/test/` |
| `cosplaytele` | 写真/视频 | 第二批 | WP-4.2 | 图集内嵌视频 (`VIDEO` + `PHOTO`) | `sites/gallery/src/test/` |
| `xxcosplay` | 写真/视频 | 第二批 | WP-4.2 | 图集内嵌视频 (`VIDEO` + `PHOTO`) + Coser/标签目录 | `sites/gallery/src/test/` |
| `foamgirl` | 写真 | 第二批 | WP-4.2 | Cloudflare 拦截提示 + 安全验证 | `sites/gallery/src/test/` |
| `coswives` | 写真 | 第二批 | WP-4.2 | RSC `imagesArray` 解析 | `sites/gallery/src/test/` |
| `cosblay` | 写真 | 第二批 | WP-4.2 | 分类归档（原站无搜索） | `sites/gallery/src/test/` |
| `buondua` | 写真 | 第二批 | WP-4.2 | 站内验证 + 偏移分页合并原图 | `sites/gallery/src/test/` |
| `pixibb` | 写真/视频 | 第二批 | WP-4.2 | `VIDEO` + `PHOTO` + 跨域写真详情 | `sites/gallery/src/test/` |

---

## 3. UniFFI `0.33` & KMP Bridge 编码规范

1. **错误枚举字段命名避坑**：Kotlin `Exception` 已自带 `val message: String?`；UniFFI `#[derive(uniffi::Error)]` 枚举变体**严禁**使用 `message` 作为字段名（已踩坑），统一使用 `detail: String`。
2. **命名构造函数调用方式**：`#[uniffi::constructor] pub fn open(...)` 生成的是 Kotlin companion 工厂方法 `RavenCoreEngine.open(dbPath)`，**不是**主构造函数 `RavenCoreEngine(dbPath)`。
3. **异步运行时**：所有跨 FFI 的异步方法统一置于 `#[uniffi::export(async_runtime = "tokio")]` 块内；阻塞工作（SQLite、Wasmtime 实例化/调用、文件哈希）必须包在 `tokio::task::spawn_blocking(...)` 内执行，严禁阻塞 Tokio worker 或 UI 线程。
4. **粗粒度 API 与事件失效推送**：数据查询返回分页/快照 DTO；写操作完成通过回调接口（`DbInvalidationEvent(tables)`、`DownloadProgressBatch`）通知 `shared/core-bridge` 转成 Kotlin `SharedFlow` / `StateFlow`。
5. **JNA 平台打包规则**：
   - `desktopMain`：`implementation(libs.jna)`，原生库路径为 `resources/win32-x86-64/raven_core.dll`。
   - `androidMain`：**必须**使用 `implementation("net.java.dev.jna:jna:<version>@aar")`，确保打包 Android `libjnidispatch.so` 而不混入桌面二进制。
6. **UniFFI 生成命令工作目录**：`uniffi-bindgen` 与 `cargo ndk` 内部会从当前工作目录执行 `cargo metadata`，脚本中必须 `Push-Location rust/`（已封装在 [build-rust-core.ps1](../../scripts/build-rust-core.ps1)）。
