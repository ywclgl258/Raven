# 39 个活跃站点的 Rust 接入范围

以 [SiteManifest](../../../../core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt) 的分组及站点 ID 为准。该轮 APK 逐个核对了 WASM 文件名、长度与 SHA-256。插件随包情况和真实联网可用性分开记录。

独立目录由 [Rust 目录模块](../../../../rust/crates/raven-ffi/src/directory.rs) 生成。10 个站点共 27 类，其中 14 类支持打开筛选结果，其余 13 类只列出条目。具体条目还须通过标识和链接检查。表中「—」表示该列没有对应的单独能力，不影响站点插件随包和普通浏览。

最后一列只列 [共享筛选器](../../../../rust/crates/raven-ffi/src/browse.rs) 支持的三种明确作用域，未统计普通关键词搜索或站点专用频道。

| 站点 | 类型 | Rust 插件 | 可打开结果的目录 | 仅列条目的目录 | 搜索作用域 |
|---|---|---|---|---|---|
| `hanime1` | 视频 | `hanime1.wasm` | — | — | 标签、作者 |
| `r34v` | 视频 | `r34v.wasm` | 分类、标签、模特、频道、创作者 | 作品 | 标签、作者、角色 |
| `iwara` | 视频 | `iwara.wasm` | — | — | 标签、作者 |
| `missav` | 视频 | `missav.wasm` | 类型、演员 | 厂商 | 标签、作者 |
| `rouvideo` | 视频 | `rouvideo.wasm` | — | — | 标签 |
| `pornhub` | 视频 | `pornhub.wasm` | 分类、演员、频道 | — | 作者 |
| `hohoj` | 视频 | `hohoj.wasm` | — | 分类 | — |
| `leakgallery` | 视频 | `leakgallery.wasm` | — | — | 标签 |
| `javmenu` | 视频 | `javmenu.wasm` | — | 有码演员、无码演员、有码系列、无码系列 | — |
| `javguru` | 视频 | `javguru.wasm` | — | — | — |
| `xasiat` | 视频 | `xasiat.wasm` | — | — | — |
| `huazidm` | 视频 | `huazidm.wasm` | — | — | — |
| `mxfuns` | 视频 | `mxfuns.wasm` | — | — | — |
| `ehentai` | 漫画 | `ehentai.wasm` | — | — | 标签、作者、角色 |
| `exhentai` | 漫画 | `exhentai.wasm` | — | — | — |
| `nhentai` | 漫画 | `nhentai.wasm` | — | — | — |
| `hitomi` | 漫画 | `hitomi.wasm` | — | — | 标签、作者、角色 |
| `wnacg` | 漫画 | `wnacg.wasm` | — | — | — |
| `jmcomic` | 漫画 | `jmcomic.wasm` | — | — | 标签、作者、角色 |
| `mangacopy` | 连载漫画 | `mangacopy.wasm` | — | — | — |
| `relamanhua` | 连载漫画 | `relamanhua.wasm` | — | — | — |
| `manwa2` | 连载漫画 | `manwa2.wasm` | — | — | — |
| `baozimh` | 连载漫画 | `baozimh.wasm` | — | — | — |
| `hipmh` | 连载漫画 | `hipmh.wasm` | — | — | — |
| `guazimanhua` | 连载漫画 | `guazimanhua.wasm` | — | — | — |
| `4khd` | 图集 | `4khd.wasm` | — | — | — |
| `everia` | 图集 | `everia.wasm` | — | — | — |
| `4kup` | 图集 | `4kup.wasm` | — | — | — |
| `galleryepic` | 图集 | `galleryepic.wasm` | — | 模特、原作、角色 | — |
| `cosplaytele` | 图集 | `cosplaytele.wasm` | — | — | — |
| `foamgirl` | 图集 | `foamgirl.wasm` | — | — | — |
| `xxcosplay` | 图集 | `xxcosplay.wasm` | — | 创作者、标签 | — |
| `coswives` | 图集 | `coswives.wasm` | — | — | — |
| `cosblay` | 图集 | `cosblay.wasm` | — | — | — |
| `buondua` | 图集 | `buondua.wasm` | — | — | — |
| `pixibb` | 图集 | `pixibb.wasm` | — | 模特 | — |
| `asmr100` | 音频 | `asmr100.wasm` | 标签、声优、社团 | — | 标签、作者 |
| `linovelib` | 小说 | `linovelib.wasm` | — | — | — |
| `copynovel` | 小说 | `copynovel.wasm` | 题材 | — | — |
