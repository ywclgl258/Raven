# Raven v2 实施路线图与多工具协作协议（ROADMAP_AND_HANDOFF）

> 配合阅读：[README.md](README.md) · [ARCHITECTURE_BOUNDARIES.md](ARCHITECTURE_BOUNDARIES.md) · [WIT_AND_FFI_SPEC.md](WIT_AND_FFI_SPEC.md) · [STATUS.md](STATUS.md)  
> 每个工作包（`WP-*`）都包含**前置依赖、可并行组、独占写入路径、v1 参考源与验收标准**，可直接指派给任意 AI Agent 或开发者执行。

---

## 1. 工作包依赖 DAG（Phase 1 → Phase 5）

```mermaid
flowchart LR
    subgraph P0["已完成底座"]
        WP0["WP-0 / WP-0.5\nP0 垂直切片 & v2 文档"]
    end

    subgraph P1["Phase 1: Rust 核心底座"]
        WP11["WP-1.1\nraven-crypto"]
        WP12["WP-1.2\nraven-db (v20)"]
        WP13["WP-1.3\nraven-net"]
        WP14["WP-1.4\nraven-media-utils"]
        WP15["WP-1.5\ndownload + media-proxy"]
        WP16["WP-1.6\nffi + core-bridge 黄金测试"]
    end

    subgraph P2["Phase 2: WASM 平台 & 5 站试点"]
        WP21["WP-2.1\nWIT v1 + Host Kit + 签名"]
        WP22["WP-2.2\n共享引擎 + 打包 CLI"]
        WP23["WP-2.3\n试点 5 站 (.wasm)"]
    end

    subgraph P3["Phase 3: CMP UI & Windows MVP"]
        WP31["WP-3.1\nshared:designsystem (v5.0)"]
        WP32["WP-3.2\nbrowse + reader"]
        WP33["WP-3.3\nlibrary + settings"]
        WP34["WP-3.4\nWindows MVP 壳 + WebView2"]
    end

    subgraph P4["Phase 4: libmpv + 剩余 35 站"]
        WP41["WP-4.1\nVideoPlayerPort + libmpv"]
        WP42["WP-4.2\n剩余 11 写真 + 1 小说"]
        WP43["WP-4.3\n剩余 10 漫画/连载"]
        WP44["WP-4.4\n剩余 13 视频/番剧"]
        WP45["WP-4.5\nWin MSI + 更新通道 + Canary"]
    end

    subgraph P5["Phase 5: Android 切换与覆盖升级"]
        WP51["WP-5.1\nAndroid 壳 + DataStore 迁移"]
        WP52["WP-5.2\nMedia3 切代理 + 旧离线桥"]
        WP53["WP-5.3\n真机覆盖升级 + 验签"]
        WP54["WP-5.4\n归档 v1 + 总门禁"]
    end

    WP0 --> WP11 & WP12 & WP13 & WP14
    WP11 --> WP13
    WP12 & WP13 & WP14 --> WP15
    WP11 & WP12 & WP13 & WP14 & WP15 --> WP16

    WP13 & WP11 --> WP21 --> WP22 --> WP23
    WP16 --> WP31
    WP31 & WP23 --> WP32 & WP33
    WP32 & WP33 --> WP34

    WP15 & WP34 --> WP41
    WP23 --> WP42 & WP43 & WP44
    WP41 & WP42 & WP43 & WP44 --> WP45

    WP16 & WP32 & WP33 & WP41 --> WP51 --> WP52 --> WP53 --> WP54
```

---

## 2. 多工具交接协议（每个 WP 必走 4 步）

### 开始前（Claim）
1. 确认当前分支为 `refactor/kmp-rust-v2`，运行 `git status -sb` 确认了解既有改动（**严禁改动或回退非本 WP 的文件**）。
2. 在 [STATUS.md](STATUS.md) 将认领的 WP 状态改为 `IN_PROGRESS` 并填写工具/责任人标识。
3. 核对目标 WP 的「前置依赖」均已 `DONE`；若需修改跨 WP 公共文件（如 `rust/Cargo.toml`、`gradle/libs.versions.toml`、`settings.gradle.kts`），尽量串行合并，避免并行冲突。

### 完成后（Close）
1. 仅按本 WP 的「独占写入路径」检查 `git diff`，执行针对性测试 + `.\scripts\verify-v2.ps1`（现已默认前置强制运行 `scripts/check-redlines.ps1`；涉及 Android/跨端公共层时加 `-Full`）。
2. **UI 设计系统硬门槛**：任何新增/修改的 v2 页面严禁使用裸 Material 3 控件、硬编码颜色/间距/圆角或绕过 `RavenTheme` / `RavenResponsiveContainer`；若缺乏所需基础控件，必须先在 `:shared:designsystem/component/` 补齐无状态规范化 Wrapper（含 `controlStroke`、`ravenTouchTarget(48.dp)`、`ravenFocusRing`、G2 圆角与 AA 对比度单测），再供业务模块消费。
3. 严禁 `git add -A`；如要提交，仅显式暂存本 WP 文件；未经用户明确指令禁止 `git push`。
4. 在 [STATUS.md](STATUS.md) 更新为 `DONE`，填入**实测命令结果与产物体积/测试数**，并把发现的新坑或待决策项记入备注栏。

---

## 3. 分阶段工作包明细（20 个可执行 Ticket）

### Phase 1：Rust 核心底座（数据 / 安全 / 网络 / 下载 / 流代理）

| WP | 前置 | 并行组 | 独占写入路径 | v1 参考源 | 验收标准（DoD） |
|---|---|---|---|---|---|
| **WP-1.1** `raven-crypto` | WP-0.5 | A | `rust/crates/raven-crypto/` | `core/security/`（`BackupCodec`, `PinKdf`, `LanSyncCrypto`, `LanSyncPake`, `VaultCipher`） | 实现 `OsVaultCipher` trait、`RVNBK02`（Argon2id + AES-256-GCM 36B AAD）、`RVNBK01`/`R34VBK01` 兼容解码、`PinKdf` 防爆破、LAN Sync v2（J-PAKE/ECDH）与 `zeroize`；用 v1 真实样本通过双向黄金测试 |
| **WP-1.2** `raven-db` | WP-0.5 | A | `rust/crates/raven-db/` | `core/database/`、`schemas/1.json..20.json`、`BackupMerger.kt` | 完整兼容 `raven.db` v20 全部 35 表 + 索引 + FTS4 触发器；增加 v21 `app_settings` 表；收口无痕写守卫、`PrivateLibraryAccess`、`BackupMerger` 单事务合并与 `DbInvalidationEvent`；通过 v1 导出 `20.json` 建库读写与迁移测试 |
| **WP-1.3** `raven-net` | WP-1.1 (接口) | A | `rust/crates/raven-net/` | `core/network/`（`RavenOkHttpPool`, `HostPacer`, `SiteCookieJar`, `MediaRedirectCache`, `Ipv4FirstDns`） | `reqwest`/`hyper` + `rustls`（内嵌 ISRG Root X1）、单连接池、IPv4 优先 DNS、系统代理、`HostPacer`（异步零阻塞）、域隔离 `SiteCookieJar`、`authEpoch` 三点校验、`MediaRedirectCache`（256 LRU + 403/404/410 回源）、WebDAV 客户端；通过本地 mock server 回归测试 |
| **WP-1.4** `raven-media-utils` | WP-0.5 | A | `rust/crates/raven-media-utils/` | `core/media/reader/`（`ImageStructureValidator`, `JmcomicBitmapUnscrambler`）与 `storage/`（`LocalLibraryImporter`, `DuplicateScanner`） | JPEG/PNG/GIF/WebP/AVIF 容器校验、JM 条带反混淆、CBZ/ZIP 防 Zip-Slip 与 Zip-Bomb（10k 条目/2k 页/50MiB 单图/1GiB 单本）、两阶段 SHA-256 重复本扫描；全量单测覆盖边界与恶意压缩包 |
| **WP-1.5** `raven-download` + `raven-media-proxy` | WP-1.2, 1.3, 1.4 | — | `rust/crates/raven-download/`, `rust/crates/raven-media-proxy/` | `core/media/download/`, `playback/DownloadCaches.kt`, `UnwrappingMediaDataSource.kt` | 四类下载队列、`Retry-After`、`DeletionGenerationGuard`、`OfflineAutoCleanup`（保护 `pinnedKeep` + 透传 `sourceRoot`）、双存储根 SHA-256 迁移；`127.0.0.1:<随机端口>` + 256-bit Token 本地流代理（4 级缓存 + Header 注入 + 协议解包 + 403/410 自动刷链） |
| **WP-1.6** `raven-ffi` + `core-bridge` P1 门面 | WP-1.1–1.5 | — | `rust/crates/raven-ffi/`, `shared/core-bridge/` | `core/security/VaultCipher.kt` | 暴露粗粒度 async API + `DbInvalidationEvent` 回调流；接通 `OsVaultPort` 双向回调（含 Windows DPAPI 实装）；跑通 `verify-v2.ps1 -Full` 与黄金样本集成测试 |

> **并行提示**：`WP-1.1`、`WP-1.2`、`WP-1.3`、`WP-1.4` 之间低耦合，可由最多 4 个 Agent 并行推进，但涉及 `rust/Cargo.toml` 新增依赖时统一先声明或由收口人合并。

### Phase 2：WASM 插件平台 & 试点 5 站

| WP | 前置 | 并行组 | 独占写入路径 | v1 参考源 | 验收标准（DoD） |
|---|---|---|---|---|---|
| **WP-2.1** WIT v1.0 & Host Kit & 签名 | WP-1.1, 1.3 | — | `rust/wit/`, `rust/crates/raven-plugin-host/` | `core/site-spi/`, `docs/SITE_PLUGIN_GUIDE.md` | 冻结 WIT v1.0（见 [WIT_AND_FFI_SPEC.md](WIT_AND_FFI_SPEC.md)）；实现 HTML/CSS/Regex/URL/Base62/Crypto Host Kit、磁盘编译缓存（二次实例化 `< 5ms`）、Ed25519 `wasm/v2/index.json` 验签 |
| **WP-2.2** 共享引擎 & 插件 CLI | WP-2.1 | — | `rust/plugins/shared-*/`, `rust/tools/plugin-pack/` | `sites/gallery/WordPressPhotoEngine*`, `sites/comic/` 公共解析器 | 抽象 WordPress 写真引擎、通用连载漫画引擎、通用视频流解析辅助库；实现一键编译 `wasm32-wasip2` + `wasm-opt -Oz` + SHA-256 + Ed25519 签发 CLI |
| **WP-2.3** 试点 5 站 `.wasm` | WP-2.2 | — | `rust/plugins/{hanime1,ehentai,jmcomic,asmr100,linovelib}/` | 对应 v1 `:sites:*` 插件与测试夹具 | 覆盖 5 种 `MediaKind` 与全部 13 个能力接口；每站体积 `< 150 KB`；复用 v1 fixture 验证输出等价性 |

### Phase 3：CMP Design System v5.0 + Shared UI + Windows MVP

| WP | 前置 | 并行组 | 独占写入路径 | v1 参考源 | 验收标准（DoD） |
|---|---|---|---|---|---|
| **WP-3.1** `:shared:designsystem` 光学与组件完善 | WP-1.6 | — | `shared/designsystem/` | `core/designsystem/`, `DESIGN_GUIDE.md` v5.0 | 在 WP-0.6 已落地的 Token/字体/G2 圆角/断点/动效/对比度单测基座上，迁入剩余通用组件、`RavenIcons` 与 Android 33+ AGSL ↔ Windows Skiko **SKSL** 光学模糊/折射表面（零重复 `.ttf`） |
| **WP-3.2** Browse & Reader | WP-3.1, 2.3 | B | `shared/feature-browse/`, `shared/feature-reader/` | `feature/browse/`, `feature/reader/` | 迁入 `commonMain`；Coil 3 KMP 自定义 `Fetcher` 接入 Rust 网络/缓存（保持 `<siteId>|<url>` 分区）；支持阅读器键鼠缩放/翻页与 4 模式跨页 |
| **WP-3.3** Library & Settings | WP-3.1, 2.3 | B | `shared/feature-library/`, `shared/feature-settings/` | `feature/library/`, `feature/settings/` | 迁入 `commonMain`；打通收藏/片单/智能片单/下载/订阅/统计/加密备份/WebDAV/LAN Sync v2 UI |
| **WP-3.4** Windows MVP 桌面壳 | WP-3.2, 3.3 | — | `apps/windowsApp/` | `feature/settings/auth/SiteAuthFsm.kt` | 无边框沉浸标题栏、Hover 与右键菜单、拖放 CBZ/视频入库、WebView2 隔离 7 状态认证窗（退出清场）、DPAPI 金库、老板键快捷键；在 Windows 跑通 5 站浏览/阅读/下载/备份/登录闭环 |

### Phase 4：Windows `libmpv` 播放 + 剩余 35 站 + Windows 打包

| WP | 前置 | 并行组 | 独占写入路径 | v1 参考源 | 验收标准（DoD） |
|---|---|---|---|---|---|
| **WP-4.1** `VideoPlayerPort` + `libmpv` | WP-1.5, 3.4 | — | `shared/feature-player/`, `apps/windowsApp/src/main/kotlin/.../player/` | `feature/player/` | 抽象 `VideoPlayerPort` + `:shared:feature-player` UI；Windows 集成 `libmpv`（`mpv-2.dll`）连 Rust 本地流代理，支持 D3D11VA 硬解、ASS/SRT 字幕样式与偏移、倍速、音量放大、A-B 循环、片头片尾跳过、独立播放窗与置顶小窗 |
| **WP-4.2** 剩余 11 写真 + 1 小说 | WP-2.3 | C | `rust/plugins/<site-id>/`（见 40 站清单） | `sites/gallery/`, `sites/novel/` | 12 站 `.wasm` 均 `< 150 KB` 并通过 v1 等价夹具测试 |
| **WP-4.3** 剩余 10 漫画/连载 | WP-2.3 | C | `rust/plugins/<site-id>/`（见 40 站清单） | `sites/comic/` | 10 站 `.wasm` 均 `< 150 KB` 并通过 v1 等价夹具测试 |
| **WP-4.4** 剩余 13 视频/番剧 | WP-2.3 | C | `rust/plugins/<site-id>/`（见 40 站清单） | `sites/video/` | 13 站 `.wasm` 均 `< 150 KB` 并通过 v1 等价夹具测试（含 `RouPngProtocol` 钩子与镜像路由） |
| **WP-4.5** Windows 打包 & 更新 & Canary | WP-4.1–4.4 | — | `apps/windowsApp/`, `deploy/update-server/`, `tools/site-canary/` | `deploy/update-server/README.md`, `deploy/website/index.html` | `jpackage` 产出 MSI/ZIP（含精简 JRE + `raven_core.dll` + `mpv-2.dll`）；扩展更新通道发布 Windows 清单；40 站 Canary 契约全绿 |

### Phase 5：Android 切换新内核 & 覆盖升级验收

| WP | 前置 | 并行组 | 独占写入路径 | v1 参考源 | 验收标准（DoD） |
|---|---|---|---|---|---|
| **WP-5.1** Android 壳切换 & DataStore 迁移 | WP-1.6, 3.2, 3.3, 4.1 | — | `app/`（或 `apps/androidApp/`） | `app/src/main/kotlin/`, `core/database/datastore/` | 接入 `:shared:*` + `raven-core`；实现 `LegacyDataStoreImporter`（幂等导入 71+2 键）与 `OsVaultPort`（原样委托 `AndroidKeyStoreVaultCipher`） |
| **WP-5.2** Media3 切代理 & 旧离线桥 | WP-5.1 | — | `app/`, `core/media/`（桥接层） | `core/media/playback/`, `core/media/download/` | Media3 数据源切 `raven-media-proxy`；保留 `TextureView`、PiP、`RavenPlaybackService`、Glance；实现只读 `LegacyMedia3OfflineBridge` 承接旧 `SimpleCache` 视频 |
| **WP-5.3** 覆盖升级与官方验签 | WP-5.2 | — | `app/src/androidTest/`, `docs/v2/STATUS.md` | [AGENTS.md](../../AGENTS.md) §3 | `release.properties` 递增 `versionCode`；`.\gradlew.bat :app:validateReleaseSigning :app:assembleRelease --no-daemon` + `apksigner` v1/v2/v3 双范围验签通过；真机从 v1 正式版覆盖升级验证 35 表数据、9 站登录态、主/访客 PIN 与双存储根离线库 100% 完好 |
| **WP-5.4** 归档 v1 与总门禁 | WP-5.3 | — | 清理退役旧模块、`scripts/check-redlines.ps1` | `settings.gradle.kts`, `docs/` | 下线已被取代的 v1 模块代码；更新静态红线脚本覆盖 Rust/KMP；全量 `.\scripts\verify-v2.ps1 -Full` 通过 |
