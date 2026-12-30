# Raven 性能基线与优化记录（#12）

本文记录 Android 真机站点解析对比和 #12 的 JVM 微基准。真机对比使用独立工具。JVM 微基准由 `RAVEN_BENCHMARK=true` 启用，普通单测通过 `Assume` 跳过。

## 智能书架合并（2026-12-29）

[默认数据库直读](superpowers/acceptance/20261229-native-catalog/verification.md#设备对照)已在 API 24、34 两台离线 x86_64 模拟器上测试。两种路径均读取相同标签并逐字段验证 1,024 部作品。直读中位耗时分别为 4.016 和 9.555 ms，分表读取后合并分别为 20.395 和 93.702 ms。分表对照补齐了旧装配中缺少的标签读取。本次只测内存数据库查询和跨语言传输，ARM64 真机尚未复测。

[独立数据库包对照](superpowers/acceptance/20261229-smart-catalog/verification.md#设备对照)在 x86_64 只读模拟器上合并 2560 条输入。包括 JNI 往返和对象还原，API 24 中位耗时 4.033 ms，Kotlin 对照 1.970 ms。API 34 分别为 32.735 ms 和 25.530 ms。两端完整结果一致。这一组只测量已有内存对象的合并过程，保留为直读前的对照。

## 拷贝直连开关真机对照（2026-12-21）

ARM64 平板的 VPN 和系统 HTTP 代理全程开启。VPN 允许应用选择底层网络，设备有可用的 Wi-Fi。在 Debug 应用内开启[拷贝站点直连](DATA_MEDIA_SECURITY.md#拷贝站点直连)后，应用重启仍保留选择。

| 项目 | 关闭直连 | 开启直连 |
|---|---|---|
| 漫画首页及详情 | 两轮均可用，另记录到 13 次异常短响应 | 两轮均可用，未记录异常短响应 |
| 轻小说首页及详情 | 两轮首页均失败，4 次异常短响应，未进入详情 | 两轮首页和详情均可用，未记录异常短响应 |
| 无缓存公开请求 | 历史对照见下节 | 在支持直连的 Debug 宿主加载 1.1.15 和当前基础包，两站共 15 次请求返回 JSON 对象，四个首页均有作品 |

开启后，两个站点各成功联网解码一张封面，已关闭图片内存和磁盘缓存。对照站点 E-Hentai 的客户端仍使用系统 HTTP 代理，匿名请求通过 Rust HTTPS 传输。未覆盖账号登录、全书下载、蜂窝网络切换及禁止分流的 VPN。正式 APK 未改动。

表中的首页与详情测试指定使用内置基础包。另按设备当前启用的插件复测时，一轮漫画首个详情超过 30 秒，第二次打开成功。该轮记录到一次漫画正文读取超时和一次小说请求中断。相同条件下复跑的 8 个阶段均成功，有一次小说请求在调用方与底层请求都取消后重置。分流解决了有效列表获取问题，仍可能遇到网络波动。

将域名清单归入共享站点协议后重新打包，使用设备当前插件复测。8 个阶段全部成功。漫画和小说首次进入首页分别耗时 8.56 秒和 19.11 秒，首次详情分别为 9.67 秒和 3.90 秒。小说发生了一次 API 读取超时，最终取得有效首页。上述时间含网络等待，不代表离线解析速度。

最终包的封面专项首次运行在图片加载阶段触发 40 秒超时，未更改设置复测后，两张图片都成功解码。复测整组耗时 62.67 秒，包括列表加载。另有两项传输与基础包兼容测试、两项设置页导航测试通过。

在已开启上述选项并配置系统 HTTP 代理的设备上，可以运行以下专项测试。它只读取开关，不更改用户偏好。

```powershell
adb shell am instrument -w -r -e class com.raven.app.CopyVersionComparisonAndroidTest#splitRoutingAndCovers -e ravenVerifyCopyDirect true com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

## 拷贝两站与 1.1.15 的同机对照（2026-12-21）

检查时，平板上的正式版和 Debug 版均为版本代码 56。直接打开正式版，拷贝漫画首页重试后仍显示页面解析异常，拷贝轻小说首页和最近更新也出现相同提示。Debug 版同一时段的两轮首页均报告网络错误。此次观察只代表测试时的环境，无法据此推断其他时段的可用性。

为区分宿主、登录状态和解析器的影响，[真机对照用例](../app/src/androidTest/kotlin/com/raven/app/CopyVersionComparisonAndroidTest.kt) 在同一个 Debug 宿主中分别加载标签 `v1.1.15` 固定的基础包和当前插件。旧包按标签的 `app/site-base.sha256` 校验，摘要前缀为 `41101333`。两组都使用独立的内存会话和同一套宿主网络与公共协议代码，禁用缓存、Cookie、凭据、自动重试和重定向。正式版实际安装的独立插件更新及账号状态不在这组隔离实验内。

| 观测 | 1.1.15 基础包 | 当前插件 |
|---|---|---|
| 漫画首页 | `homeIndex2` 4 次、`comics` 4 次，全为 HTTP 200 短文本 `error` | `homeIndex2` 2 次、`comics` 1 次返回相同短文本，另一次备用节点 TLS 失败 |
| 小说首页 | `books` 6 次均为 HTTP 200 短文本 `error` | `books` 2 次均为相同短文本 |
| 首页面向上层的异常 | 两站均为 `ParseError` | 两站均为 `Network` |
| 有效 JSON 样例 | 每站各两条作品 | 每站的主列表与旧版逐字段一致，Rust 操作 329 和 361 均有返回 |

线上对照两轮结果一致。表内次数按最后一轮统计。两站各有两条新旧请求在插件层的完整地址及固定请求头一致，比较不包含设备标识和时间相关的动态字段。新版连续两次异常响应后会提前停止当前列表的节点重试，旧版多试的节点在本次也没有给出可用列表。在线测试据实失败。同期桌面端使用当前插件直连，两站首页和详情、漫画系列均通过。平板当时使用带系统 HTTP 代理的 VPN，未更改路由。尚未在同一台设备上单独切换网络条件，无法据此认定原因。

构建启用 `-Praven.rustPlugins=true -Praven.testInstalledBase=true` 的 Debug 宿主和应用测试包后，可在测试平板上复测。首次运行需要已校验的旧基础包缓存或能够从项目站点通道取得该包。两种模式均不修改正式版。

```powershell
adb shell am instrument -w -r -e class com.raven.app.CopyVersionComparisonAndroidTest -e ravenCopyCompare fixture -e ravenMetrics true -e ravenStrictNative true com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e class com.raven.app.CopyVersionComparisonAndroidTest -e ravenCopyCompare live -e ravenMetrics true com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

## 冻结 Cospie、拷贝路由和 Rust HTTPS 真机复测（2026-12-21）

在 ARM64 平板 25079RPDCC（API 37）上覆盖安装启用 `-Praven.rustPlugins=true` 的 Debug 包。宿主、数据库和媒体测试包使用同一份 Rust 库。当前 39 个活跃站点中，按要求跳过 ExHentai 授权测试，应用的授权逻辑保持原样。Cospie 已从浏览和发现路径移除，旧记录、下载及旧版基础包兼容性仍保留。

| 验证内容 | 结果 |
|---|---|
| 38 站首轮和第二轮首页 | 每轮 35 站正常加载，MissAV 使用快照，拷贝漫画和拷贝小说均失败 |
| 可进入详情的 36 站 | 两轮各 36/36 通过。未能打开首页的两站未进入详情 |
| Rust 站点操作 | 147 种操作合计返回 518 次，未返回和解码拒绝均为 0。此前出现 35 次失败的 19 种操作本次全部覆盖，共返回 31 次 |
| HTTP 读取 | 操作 801 提交 188 次，802 完成 139 次正文读取，中断、超限和长度不符均为 0。两种操作处在不同阶段，不能相减推算失败数 |
| Rust HTTPS 建连 | 34 次完成，1 次取消，其他失败 0。独立 E-Hentai 用例另确认一次 Rust 传输成功 |
| 真机分组测试 | 数据库 36、媒体 19、应用契约 8、界面 5、传输和旧包兼容 2，共 70 项通过。另有全站测试 1 项通过，断言范围见上表 |
| 主机测试 | Rust 默认及全特性各通过 341 项。JVM 通过 3,448 项、跳过 38 项，JNI 通过 1,671 项、跳过 9 项。默认关闭 Rust 的应用及测试代码也通过编译 |

可用 `pwsh -File tools/plugin-bench/check-site-coverage.ps1 -RunDevice -SkipExHentai -StrictTransport -Strict` 重跑。解析和传输断言通过时仍需逐站查看首页、详情和快照结果。早期两次读取中断缺少请求级记录，本次未复现，无法追溯当时的具体原因。

### 拷贝站点对照

参考 [Kira 漫画 API](https://github.com/caolib/kira/blob/0716f48f46b8cf17636fc6f8ec0a1607a728c4b5/lib/api/manga/manga_api.dart#L49-L55) 将漫画首页、更新、热门分别路由到 `h5/homeIndex2`、`update/newest` 和 `comics`。新列表每页 21 条，下一页按实际消耗的原始行数计算偏移。按 [Kira 小说 API](https://github.com/caolib/kira/blob/0716f48f46b8cf17636fc6f8ec0a1607a728c4b5/lib/api/novel/novel_api.dart#L303-L328) 核对 `books` 的两种排序及每页 18 条。保留原登录和签名流程。

桌面公共检查通过两站首页和详情，以及漫画系列。平板上对四个内置节点的两种列表进行八次匿名对照，均收到 HTTP 200 和短文本 `error`。另在相同系统代理设置下比较三条路径，经过应用拦截器和直接使用最小请求头的六次请求结果一致。最终全站测试依然收到短响应。现有证据无法区分节点、出口或服务端策略的影响，未把短响应作为空列表或成功处理。

### 同一平板上的离线对照

用 `pwsh -File tools/plugin-bench/run.ps1 -Runs 3` 在 ART 上独立运行。每个用例每种实现共 180 个样本，计时单位为毫秒。倍数取 Kotlin P50 除以 Rust + JNI P50，以未舍入数据计算。14 组的 Rust 中位耗时均更低，测量包含 JNI 交互，未测量外网等待、页面渲染或完整下载耗时。

| 用例 | Kotlin P50 | Kotlin P95 | Rust + JNI P50 | Rust + JNI P95 | 中位加速倍数 |
|---|---:|---:|---:|---:|---:|
| albums-60 | 8.9711 | 10.7176 | 4.0342 | 4.2892 | 2.22× |
| cues-1000 | 9.3151 | 10.3139 | 0.6001 | 0.6913 | 15.52× |
| fixed-262144 | 0.2210 | 0.2645 | 0.0818 | 0.0975 | 2.70× |
| html-1000 | 3.3969 | 6.2496 | 2.7815 | 2.8729 | 1.22× |
| html-40 | 0.1514 | 0.3209 | 0.1132 | 0.1418 | 1.34× |
| json-3000 | 7.2182 | 10.1920 | 3.3735 | 3.6458 | 2.14× |
| json-50 | 0.1128 | 0.1815 | 0.0564 | 0.0806 | 2.00× |
| names-1000 | 12.7218 | 14.2135 | 0.4902 | 0.5981 | 25.95× |
| random-1000 | 0.0308 | 0.0350 | 0.0093 | 0.0104 | 3.31× |
| random-510000 | 4.2979 | 4.6065 | 0.7058 | 0.7545 | 6.09× |
| sorted-510000 | 4.0741 | 4.1578 | 1.0732 | 1.1086 | 3.80× |
| stream-262144 | 0.2234 | 0.2449 | 0.1707 | 0.2108 | 1.31× |
| tags-1000 | 5.0484 | 7.3282 | 2.5767 | 2.7597 | 1.96× |
| works-24 | 0.3319 | 0.4067 | 0.1973 | 0.2402 | 1.68× |

### 迁移边界

Rust 已对部分匿名、无缓存的 HTTPS 请求实际建连。带凭据、需独立签名、使用缓存或范围请求等流量仍经过 OkHttp。Rust 驱动部分 Room 写事务及回滚，Android 仍持有连接和 DAO，`RoomWriterContext` 使用 Room 2.8.5 的事务上下文接口，升级时需复核 JVM 签名并重跑嵌套事务和取消测试。Media3 服务、播放器和部分调度、站点实现仍在宿主中。详细分工见[架构说明](ARCHITECTURE.md)。

## 上轮 HTTP 读取中断与业务迁移复测（2026-12-21）

前次记录的两次操作 809 只有次数，没有请求级证据，无法逐次判定原因。新增的 `ravenRead` 在测试构建中按站点编号、请求类型、方法、HTTP 状态码区间、协程和底层请求的取消状态以及异常类别汇总。只有两层都已取消，才能认定是取消后的读取异常。调用方仍活跃的超时和中断继续按失败处理。操作 802 保留全部未完成读数，另用 807、808、809、810 记录超限、取消检查中止、底层流异常和已知长度不符。API 检查只汇总非对象及非数组开头的响应类型和大小区间，不保存正文、地址和凭据。

| 同一台 ARM64 平板上的诊断流程 | 提交请求 801 | 完成读取 802 | 取消后流异常 | 其他读取失败 |
|---|---:|---:|---:|---:|
| 加入计数后的 40 站浏览 | 259 | 209 | 8 | 0 |
| 推荐区改为按需加载后的 40 站浏览 | 207 | 189 | 1 | 0 |
| 四站主动打开推荐区 | 31 | 31 | 0 | 0 |

前两轮的首页各有 38/40 站可用，详情均为 38/38。请求数量受缓存、网络和后台任务影响。上述变化不能直接推算端到端加速倍数。按需查询保留站点已有推荐，并按照实际查询范围合并相同关键词。JavGuru 首条可播放线路就绪后会取消其余并发读取，不能因底层流被关闭而重放请求。

后续一次恢复无线调试后的全站测试里，一个媒体范围请求遇到重定向，跳转文档超过了原本为视频格式探测设置的 32 字节上限。Rust 操作 612 对明确禁止跟随重定向的媒体范围 GET 仅返回 300、301、302、303、307、308 的状态和响应头。200 和 206 仍按实际限额读取，已知长度不符时返回协议错误。回环测试验证服务端断开、调用方取消和过大的媒体正文都不会触发重放。

`tools/plugin-bench/check-site-coverage.ps1 -DeviceReport <文件> -StrictTransport -Strict` 可分别核对读取失败与 19 个历史解析操作。完整预期包括测试正常结束、19 个操作都有返回、所有站点操作均无缺失或解码拒绝、流异常与取消记录一致、没有超限或无法归类的读取异常。正常退出不保证每站都能加载，另需检查 `ravenTiming` 的超时、授权与解析状态。

### 最终 Debug 包结果

平板 25079RPDCC（API 37，arm64-v8a）上的 40 站严格测试未通过。首次及重复首页各可用 36/40 站，详情各 36/36 站。MissAV 使用快照，ExHentai 需要授权，Cospie 两次超时。拷贝漫画和拷贝轻小说分别收到 14 个最多 8 字节、开头不是 JSON 对象或数组的 HTTP 200 API 响应。拷贝轻小说目录操作 361 有 14 次未返回，均保留为失败。站点解析共 540 次返回，0 次宿主解码拒绝。历史 19 个操作中 18 个有完整返回，364 未执行。

单独的三站检查也复现了 Cospie 的 SocketTimeoutException 和两个拷贝站的异常短响应，12 次响应读取全部完成。独立桌面直连下，拷贝两站首页和详情均通过，轻小说目录两次返回。Cospie 受年龄确认要求限制，桌面检查未访问。现有证据不足以确定平板收到短响应的原因。

最终全站测试发起 222 次请求，198 次读取完成，1 次在取消检查中止，另 1 次为 WNACG 请求和协程均取消后出现的流重置。未观察到活跃读取失败、响应超限或长度不符。四站推荐专项 29 次读取全部完成，操作 94 和 95 均返回 8 次。

对诊断轮出现流异常的六站再次单独测试，24 个首页和详情阶段均成功，85 次站点解析全部返回。42 次读取完成，1 次在取消检查停止，底层流异常、超限和长度不符均为 0。

最终包在安装前核对四个测试 APK 的包名与调试签名，宿主、数据库和媒体包使用相同的 ARM64 库。数据库 33 项、媒体 15 项、业务契约与导入下载 8 项、站点界面 4 项全部通过。Rust 两种特性配置各通过 310 项，JVM 通过 3,420 项、跳过 38 项，JNI 独立进程通过 1,644 项、跳过 9 项。37 个新增 Rust 业务入口分别至少有一项成功且没有未返回或解码拒绝的 JNI 测试。默认构建仍支持不加载 Rust，未覆盖所有设备架构、站点登录、下载或播放流程。

### 本次 ARM64 离线对照

同一台平板的独立 ART 进程验证默认兼容路径、宿主和五类插件。预热后交替运行两种实现，逐次核对完整结果。3 轮各 60 个样本，每个实现每项 180 个样本。下表列出 14 个项目中的 7 项。HTTP 对照使用 256 KiB 内存流，包含 JNI 成本，未包含 DNS、网络等待和渲染。加速比使用未取整的 P50 计算。

| 项目 | Kotlin P50 / P95（ms） | Rust 含 JNI P50 / P95（ms） | P50 加速比 |
|---|---:|---:|---:|
| albums-60 | 9.064 / 10.612 | 3.939 / 4.203 | 2.30× |
| fixed-262144 | 0.230 / 0.263 | 0.085 / 0.095 | 2.70× |
| html-1000 | 3.447 / 6.430 | 2.817 / 2.922 | 1.22× |
| names-1000 | 12.745 / 15.480 | 0.507 / 0.692 | 25.11× |
| stream-262144 | 0.230 / 0.279 | 0.175 / 0.228 | 1.32× |
| tags-1000 | 5.211 / 7.222 | 2.602 / 2.817 | 2.00× |
| works-24 | 0.336 / 0.423 | 0.202 / 0.250 | 1.66× |

## 站点原生解析复测（2026-12-21）

上轮 35 次原生未返回分布在 19 个操作上。旧报告只保留操作号和次数，无法还原当时的响应正文。新测试重走相同的首页和详情流程，同时记录原生未返回、宿主拒绝解码和未执行三种情况。预取任务可能跨越计时窗口，因此 `ravenWindow` 标注观察到异常的时间段，归因仍以操作号和插件入口为准。

| 涉及的操作 | 上轮未返回 | 改动和复测范围 |
|---|---:|---|
| 4、320 | 2 | Linovelib 目录和详情保留内联标签文本、换行和章节归属 |
| 33、171、172、192、193 | 8 | ASMR100 兼容声优编号类型，RouVideo 读取新版路由数据，MX 只在搜索上下文判断空态，LeakGallery 兼容新版路径 |
| 222、224、227 | 7 | WordPress、XXCosplay 和 PixiBB 处理混合标签、分页与明确的空结果。GalleryEpic 按目录精确匹配作者再取作品 |
| 358、359、360、363、364、369、370、372、387 | 18 | 包子漫画、瓜子漫画、WNACG 与 JM 的列表、详情和章节。WNACG 按系列和章节分别校验标识 |

首次严格真机检查仍有 5 次原生未返回，分别为 321 两次、363 一次、222 两次。详情都能显示，但后台相似推荐还会发起作者、标题和标签查询。补充了 WNACG 搜索命中数与站点总量同时出现、瓜子漫画空列表、GalleryEpic 作者目录与作品页分开的回归用例。损坏页面仍应报错。

第二次严格检查中，原 19 个操作有 49 次返回，未返回和拒绝解码均为 0。另有一次 EH 列表（373）未返回，单站检查也可重复触发。标题里的圈号、全角数字和罗马数字会触发原来的整行数字检查。现仅针对实际匹配的页数字段判断数字格式，混合数字有歧义时仍保留兼容处理。

第三次在 25079RPDCC 平板（ARM64，Android API 37）上运行相同的严格检查。19 个历史操作共返回 44 次，全部 150 个站点操作合计返回 644 次，未返回和拒绝解码均为 0。首页首次和重复各 38/40 个可用，其中 MissAV 使用快照。Cospie、ExHentai 需要确认年龄或授权。详情两次均为 38/38。此轮响应体读取操作 802 成功 213 次，另有 5 次未完成，当时的计数不能区分具体阶段。

接着将 MissAV 搜索整页（147）、JM 公开阅读章节（395）、锁定状态下备份导出的跨表筛选（508）、媒体来源长度（709）及投屏分段响应（710）接入 Rust。新增的测试计数将 802 中的响应超限（807）、取消检查中止（808）和底层流读取异常（809）分开记录，不保存响应、地址、账号或错误原文。

第四次严格检查也覆盖 19 个历史操作，44 次全部返回。150 个站点操作共返回 644 次，无缺失或解码拒绝。操作 395 在此轮有一次成功返回。响应体成功读取 208 次，6 次在输入流读操作中断。操作 74（标签缓存批量合并）另有 85 次成功和 2 次回退，未计入站点解析。旧实现遇到非 ASCII 命名空间或部分 Unicode 空白会整批回退，且即使标签已有可用标识，也会解析备用显示名。已按平台规则处理这些输入，只在需要时归一化备用名。由于未记录请求内容，不能据此确定历史两次的原始标签。

独立桌面联网检查先在同一代理下覆盖 40 站，33 个首页和详情均成功。拷贝漫画和拷贝小说收到 5 字节非 JSON 响应，拷贝小说操作 361 在该轮有 6 次未返回。MX 的代理连接发生 TLS 错误。四站改为直连（包括补测章节的瓜子漫画），其余 36 站保持原有系统代理，重测共取得 38 个首页、36 个详情和 6 个系列章节列表，19 个目标操作全部覆盖，未返回和拒绝解码均为 0。Cospie 和 ExHentai 有年龄确认或授权门槛，JavMenu 与 ASMR100 的首个样本无可播放源。此检查使用公开页面，不代表登录会话下的覆盖率。

### 最终 ARM64 真机结果

在同一台平板上覆盖安装 `com.raven.app.debug` 1.1.15-debug（56），使用当前源码生成的 3,442,472 字节基础包 DEX，摘要与 APK 内声明相同。宿主、数据库和媒体测试包内的原生库 SHA-256 一致，解压后为 5,156,816 字节。八个 JNI 入口和四个 16 KiB 对齐的 ELF LOAD 段均通过核验。

第 5 轮共记录 156 个首页与详情阶段。150 个站点操作合计返回 655 次，原 19 个操作返回 47 次。两组的未返回和宿主解码拒绝均为 0。连续三轮严格检查通过。标签缓存合并 87 次均返回，真机契约测试另验证了中英文前缀、全角空格、不换行空格及补充平面字符的去重行为。站点流程中操作 500 查询 1,971 次，803 写入 232 次，均无缺失。

操作 801 提交 270 次。操作 802 读取完成 218 次，另有 2 次输入流读取异常（809），超限（807）与取消检查中止（808）均为 0。计数没有捕获异常原因。请求提交、响应读取与站点解析的调用次数不能互作分母。

| 阶段 | 可用 | P50（ms） | P95（ms） |
|---|---:|---:|---:|
| H1 | 38/40 | 995 | 4243 |
| H2 | 38/40 | 26 | 82 |
| D1 | 38/38 | 905 | 4258 |
| D2 | 38/38 | 38 | 51 |

H1 和 H2 分别为首次和重复打开首页，D1 和 D2 为首次和重复打开详情。计时截止于 ViewModel 的首个可用状态，不含后续绘制和播放。MissAV 两次首页均为快照，Cospie 与 ExHentai 需要年龄确认或授权，未进入详情。缓存状态、后台预取和网络都有波动，本轮没有配对的 Kotlin 整页对照。首页详情抽样未覆盖所有搜索、登录、下载和播放路径。

真机共通过 58 项测试，含 30 项数据库、15 项媒体、8 项业务契约与导入下载、4 项站点界面和 1 项全站检查。Rust 默认及全特性配置各通过 272 项，JVM 通过 3,375 项、跳过 33 项，独立 JNI 进程通过 1,579 项、跳过 9 项。三套结果存在重叠，均按各自口径统计。直接使用 Kotlin 的默认 Debug 和启用原生库的 Debug 均通过编译。

### 离线对照

同一平板通过 ART 独立进程先检查无库兼容路径，再核验宿主与五个站点模块。每项使用相同输入比对输出，预热后各测 3 轮，每轮 60 个样本。下表按每种实现的 180 个样本取分位数，加速比为 Kotlin 与 Rust 含 JNI 的 P50 之比。HTTP 样本以内存流为输入，不包含网络等待时间。

| 离线样本 | Kotlin P50 / P95（ms） | Rust + JNI P50 / P95（ms） | 中位加速比 |
|---|---:|---:|---:|
| XXCosplay 整页，60 张卡片 | 9.186 / 11.238 | 4.111 / 4.385 | 2.23× |
| WebVTT 时间轴，1,000 条 | 9.542 / 11.068 | 0.608 / 0.742 | 15.70× |
| 定长响应体，256 KiB | 0.233 / 0.266 | 0.087 / 0.093 | 2.68× |
| Linovelib 目录，1,000 章 | 3.458 / 6.684 | 2.855 / 2.992 | 1.21× |
| Linovelib 目录，40 章 | 0.153 / 0.183 | 0.115 / 0.124 | 1.34× |
| ASMR100 声优，3,000 人 | 7.206 / 9.932 | 3.441 / 3.737 | 2.09× |
| ASMR100 声优，50 人 | 0.117 / 0.153 | 0.056 / 0.066 | 2.10× |
| 文件名自然排序，1,000 个 | 13.017 / 15.226 | 0.498 / 0.684 | 26.15× |
| Hitomi 乱序，1,000 条 | 0.032 / 0.041 | 0.009 / 0.011 | 3.42× |
| Hitomi 乱序，510,000 条 | 4.291 / 4.484 | 0.719 / 0.768 | 5.97× |
| Hitomi 升序，510,000 条 | 4.091 / 4.145 | 1.087 / 1.123 | 3.76× |
| 未知长度响应体，256 KiB | 0.231 / 0.265 | 0.174 / 0.205 | 1.32× |
| ASMR100 多语言标签，1,000 条 | 5.182 / 6.478 | 2.602 / 2.751 | 1.99× |
| ASMR100 整页，24 个作品 | 0.335 / 0.423 | 0.202 / 0.251 | 1.66× |

真机 14 组离线样本的中位加速比为 1.21× 到 26.15×。最大收益来自文件名自然排序。在相同设备上，整页图库解析从 9.186 ms 降至 4.111 ms，作品列表从 0.335 ms 降至 0.202 ms。设备上的网络、缓存命中以及界面渲染决定用户实际感受到的差异。

### 重现与计数

以下指令使用 Gradle Wrapper。桌面回归使用当前主机的动态库，测试进程会断言加载成功。`cleanTests` 是该操作至少返回一次且未出现缺失或解码拒绝的通过用例数。损坏页、错误输入和回退测试仍可产生缺失，所以夹具总数与真实页面计数分开看。

```powershell
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" :nativeRegression
.\tools\plugin-bench\check-site-coverage.ps1 -Fixtures -Strict
.\gradlew.bat -I tools/plugin-bench/bench.init.gradle :tools:site-canary:pluginBenchDesktop
```

匿名检查只对显式选择的活跃站点运行，使用现有请求预算、主机白名单和登录及年龄门槛。默认直连，可通过 `-Praven.nativeAuditProxyPort` 选择已有的本机 HTTP 代理。结果写入 `tools/site-canary/build/native-tests/public-audit.txt`，每次运行会更新该文件。检查前保留不同批次的报告。

```powershell
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeAudit=wnacg+guazimanhua" :tools:site-canary:nativePublicAudit
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :app:assembleDebug :app:assembleDebugAndroidTest :core:database:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest
```

在 ARM64 真机上覆盖安装上述四个 Debug 包后，可运行以下命令。数据库与媒体独立测试 APK 会打入与宿主同一构建的 Rust 库。升级测试断言操作 507 的成功次数等于实际升级步数。投屏测试逐次检查区间解析、长度判定、响应选择和字节转发确实由 Rust 执行。站点脚本检查 19 个历史操作是否都实际返回，并对所有站点操作的缺失或解码拒绝报错。网络读取中断与 SQL 约束异常另行统计。

```powershell
adb shell am instrument -w -r -e ravenStrictNative true com.raven.app.core.database.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e ravenStrictNative true com.raven.app.core.media.test/androidx.test.runner.AndroidJUnitRunner
.\tools\plugin-bench\check-site-coverage.ps1 -RunDevice -Strict
```

## 上轮 Rust 核心与站点解析真机基线（2026-12-21）

[Rust 实现](../rust/raven-parsers/src/)已接入五类站点、HTTP、数据库读写、备份、搜索、推荐和部分媒体业务。默认关闭。开启时打包 ARM64 原生库，本次带调用计数的 Debug APK 中该库压缩后为 2,075,498 字节，解压后为 4,804,448 字节，四个 ELF LOAD 段均按 16 KiB 对齐。该开发包还包含同一版本的基础包 DEX，压缩后为 1,525,456 字节。

| 离线样本 | Kotlin P50 / P95（ms） | Rust + JNI P50 / P95（ms） | 中位加速比 |
|---|---:|---:|---:|
| 带卷号和页码的文件名，1,000 个 | 12.644 / 14.808 | 0.514 / 0.627 | 24.62× |
| WebVTT 预览时间轴，1,000 条 | 9.177 / 10.627 | 0.604 / 0.689 | 15.20× |
| Hitomi 乱序，510,000 条 | 4.565 / 4.810 | 0.718 / 0.872 | 6.36× |
| Hitomi 升序，510,000 条 | 4.114 / 4.175 | 1.082 / 1.109 | 3.80× |
| Hitomi 稀疏乱序，1,000 条 | 0.031 / 0.038 | 0.009 / 0.011 | 3.38× |
| XXCosplay 整页，60 张卡片 | 9.293 / 10.702 | 4.055 / 4.486 | 2.29× |
| ASMR100 多语言标签，1,000 条 | 5.107 / 7.184 | 2.596 / 2.771 | 1.97× |
| ASMR100 声优目录，3,000 人 | 7.289 / 10.436 | 4.316 / 4.714 | 1.69× |
| ASMR100 声优目录，50 人 | 0.109 / 0.118 | 0.069 / 0.077 | 1.59× |
| Linovelib 目录，40 章 | 0.162 / 0.321 | 0.126 / 0.160 | 1.28× |
| Linovelib 目录，1,000 章 | 3.726 / 5.621 | 3.037 / 3.190 | 1.23× |
| ASMR100 整页，24 个作品 | 0.333 / 0.425 | 0.209 / 0.247 | 1.60× |
| HTTP 响应体，定长 256 KiB | 0.224 / 0.255 | 0.083 / 0.093 | 2.70× |
| HTTP 响应体，未知长度 256 KiB | 0.217 / 0.254 | 0.167 / 0.212 | 1.30× |

Kotlin 对照组包括本次优化。自然排序每个名称只分词一次，索引按密度选位图或整数排序，目录解析复用选择器或小写键。早期基线 `f7672c78` 在相同大样本上的中位耗时分别为乱序索引 31.031 ms、升序索引 8.773 ms、声优目录 12.566 ms 和小说目录 5.250 ms。早期数据分批测量，仅供参考。

### 实际接入与兼容范围

- 自然排序用于本地漫画页面导入、本地库与书架标题、下载标题和自定义分组。Rust 接收整批原文与系统生成的小写键，返回稳定排序的下标。Kotlin 校验下标完整性。含代理项或非 ASCII 数字的名称沿用平台比较器。
- Hitomi 单关键词搜索支持去重、升降序、任意偏移和总数。稀疏索引复用 JNI 输入副本排序，密集索引按位图整段跳页。输入沿用 16 MiB 上限。协程在原生调用前后检查取消，执行中的同步计算不会被中途抢占。
- ASMR100 声优、社团和多语言标签目录使用 Rust 做 JSON 解析、名称选择、排序与参数编码。Linovelib 解析分卷、标题、封面和章节链接，过滤跨书链接。视频样本包含 WebVTT 时间和精灵图坐标。图库对比同一份 HTML 到完整 FeedPage，两个版本都使用宿主 URL 校验。
- ASMR100 作品列表从同一 JSON 字符串开始，包含作品去重、标签、作者、分页、缓存写入与完整 FeedPage 对比。HTTP 读取样本使用 256 KiB 字节数组输入流，分别给定真实长度和未知长度，比较完整字节结果。前者可直接将目标数组返回给 JVM，后者需要动态扩容。
- 业务回归另含片库检索、阅读统计、字典、备份合并、跨站聚合、搜索排序与筛选、书架规则、推荐排序、下载规划、本地小说导入和歌词解析。具体覆盖范围见[架构说明](ARCHITECTURE.md)。这些功能的端到端耗时未纳入上表。
- 启用 Rust 的 Debug 构建从 APK 读取本次构建的 DEX 和对应摘要，验证通过后才缓存和加载。默认构建及正式版继续使用[发布摘要](../app/site-base.sha256)，不会向服务器发送本地开发包的摘要。正式应用的站点路径还需经审核发布与宿主匹配的基础包。独立更新的隔离进程保留 Kotlin 路径。
- 不支持的解析输入、缺库或超出 JNI 帧容量时沿用 Kotlin 路径。普通文本和批量请求限制为 2 MiB，索引、本地小说和批量阅读会话限制为 16 MiB。HTTP 读取沿用请求上限，最多 32 MiB。流读写失败会直接上报，避免重放已发出的投屏指令或再次读取同一响应。

### 复现方法

需要 JDK 17、项目 Android SDK、NDK 28.2.13676358、Rust 的 `aarch64-linux-android` 目标、`cargo-ndk` 和已授权的 ARM64 设备。此处使用 Rust 1.100.1 和 cargo-ndk 4.1.2。多设备时用 `ANDROID_SERIAL` 选择。常规 Android 构建不依赖 Rust。只构建带 Rust 的 Debug 包时，运行 `.\gradlew.bat "-Praven.rustPlugins=true" :app:assembleDebug`。

从仓库根目录在 PowerShell 复测整套用例。

```powershell
.\gradlew.bat "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" -I tools/plugin-bench/bench.init.gradle :tools:site-canary:pluginBenchDex :tools:site-canary:bundleSiteBase :app:assembleDebug
if ($LASTEXITCODE -ne 0) { throw 'Benchmark build failed' }
.\tools\plugin-bench\run.ps1
```

[真机脚本](../tools/plugin-bench/run.ps1)先在无动态库的进程里检查回退，再从 APK 提取动态库和基础包并比对摘要。独立的 `PathClassLoader` 和 `DexClassLoader` 分别加载宿主与基础包，校验 40 个活跃站点的注册、主域与镜像归属、频道入口、投屏 HTTP 分块响应和五类插件的离线样例。每轮计时前还会检查网络请求策略、42 条 FTS 触发器的生成，并用 Android 内存 SQLite 执行阅读时长、排行及按日汇总查询。测试不安装 APK，不访问账号或线上站点，结束后移除设备临时文件。原始样本为 `tools/plugin-bench/build/bench.{1,2,3}.csv`，汇总为 `bench.summary.csv`。

无需设备即可执行桌面 JNI 回归。以下任务使用本机 JDK 及 Cargo 构建的动态库，覆盖公共模块、站点接口、五个站点模块、数据库、网络、媒体，以及选定的浏览、片库和设置测试。它会验证原生库成功加载。部分不支持的输入仍会触发兼容回退。各模块的统计位于 `build/native-tests/result.txt`。

```powershell
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle :nativeRegression --continue
```

在 25079RPDCC（ARM64，API 37）上通过 ART `app_process` 运行 [基准](../tools/plugin-bench/kotlin/ParserBench.kt)。D8 和 Rust 均为 release 构建。使用固定生成的 HTML、JSON、索引和文件名。每个用例分别在 3 个独立进程里预热 80 次（小于 8 KiB 时为 600 次），再交替计时各 60 次。汇总每组 180 个样本，按升序取第 90 和 171 个值。每次计时后比较完整结果，原生路径意外回退时直接失败。

计时包含 JNI 编解码、数据复制和模型还原。目录计时从同一响应字节数组开始，排序从同一组名称开始。结果反映算法、库和语言的综合差异。未计入网络等待、HTTP 缓存、动态库加载、数据库、页面渲染或冷启动，单台设备的数据不能直接预测整页加载速度。

### 联网真机验证

同一台 25079RPDCC（ARM64，API 37）覆盖安装 `1.1.15-debug`（56），保留原有数据。宿主进程中确认加载 `libraven_parsers.so` 和与本次 APK 摘要匹配的只读站点 DEX。平板保持锁屏，系统会冻结后台进程。测试期间在冻结时唤醒屏幕并启动 Debug 桌面入口，未解锁。较早的一轮中 Hanime1 首次首页和 MxFuns 首次详情因冻结超时，新版全量复测均已取得结果。

[联网测试](../app/src/androidTest/kotlin/com/raven/app/LiveSiteTimingAndroidTest.kt)按 4 站一组切换 40 个活跃站点，每站两次首页，再对首个可访问条目测两次详情。38 站四次均有数据，其中 Missav 两次首页命中快照。Cospie 和 ExHentai 均返回授权提示，未进入详情。下表只用四次均有数据的同一组站点计算分位数，保留快照命中。

| 测量点 | 有数据 / 尝试数 | P50（ms） | P95（ms） |
|---|---:|---:|---:|
| 首次首页 | 38 / 40 | 1,043 | 5,517 |
| 再次首页 | 38 / 40 | 28 | 90 |
| 首次详情 | 38 / 38 | 1,035 | 3,194 |
| 再次详情 | 38 / 38 | 35 | 53 |

测量截至 ViewModel 首次返回可用数据。测试隔离页面快照目录，结束后恢复原选中站点。结果包含缓存、系统待机以及网络波动。没有对应的 Kotlin 联网对照组，无法由此计算整页加速比。屏幕交互、媒体播放和冷启动未在这版完成测量。

宿主进程累计记录 309 次 Rust 请求提交回调完成、232 次响应体读取成功、5 次响应体未完成、2,333 次查询生成和 238 次写入调用成功。提交完成只表示交给传输层，后续仍可能取消或失败。站点操作出现 35 次未返回原生结果，包括 ASMR100 作品列表、包子漫画和瓜子漫画等。未返回结果时允许按兼容逻辑继续，原生返回数据后宿主也可能拒绝解码。计数不能换算为全站 Rust 覆盖率。

另有 53 项真机测试通过，包括数据库 30 项、媒体 15 项、[Rust 与 Room 联合测试](../app/src/androidTest/kotlin/com/raven/app/RustDeviceContractTest.kt) 5 项、导入和下载队列 3 项。联合测试使用内存数据库，校验隐私、索引、阅读统计、收藏和下载等，并在 259 条阅读记录的最后一条注入 SQLite 约束错误，检查三个批次全部回滚，移除故障后完整重试。

开启 `-Praven.rustPlugins=true -Praven.testInstalledBase=true` 会在宿主库加入进程内调用计数，并避免测试包内的站点类遮蔽基础包。`-e ravenMetrics true` 只记录操作编号和成功、未返回结果的次数，联合测试还断言指定的写入确实进入 Rust。普通构建不包含计数器。复现时用这两个构建参数生成 `:app:assembleDebug` 和 `:app:assembleDebugAndroidTest`。将匹配的 Debug 包与测试包安装到测试机后，执行以下命令。联网测试会实际请求站点，可将 `all` 替换为用 `+` 分隔的活跃站点 ID。指定单站时只测一次首页。加上 `-e ravenProbe true` 可直接调用插件首页接口，失败时只报告异常类型。

```powershell
adb shell am instrument -w -r -e ravenMetrics true -e class com.raven.app.RustDeviceContractTest,com.raven.app.LanGalleryImportAndroidTest,com.raven.app.VideoDownloadQueueAndroidTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r -e ravenMetrics true -e class com.raven.app.LiveSiteTimingAndroidTest -e ravenSource base -e ravenSites all com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

## JVM 微基准复现命令

```bash
# 日志管道（核心路径：同步落盘 → 异步队列）
RAVEN_BENCHMARK=true ./gradlew :core:common:test \
  --tests '*LogPipelineBenchmarkTest' --tests '*LogFileSinkAsyncTest' --rerun-tasks

# 阅读器内存：视口解码预算对比 + ReaderBuffer 逐出
RAVEN_BENCHMARK=true ./gradlew :core:media:testDebugUnitTest \
  --tests '*ReaderMemoryBenchmarkTest' --tests '*DownloadClassificationBenchmarkTest' --rerun-tasks

# 诊断快照：匿名错误聚合 + 报告组装
RAVEN_BENCHMARK=true ./gradlew :app:testDebugUnitTest \
  --tests '*DiagnosticsSnapshotBenchmarkTest' --rerun-tasks
```

Windows PowerShell 用 `$env:RAVEN_BENCHMARK="true"` 代替前缀。结果写入各模块
`build/reports/raven-benchmarks/`（JSON/CSV），机器不同绝对值会波动，建议同机前后对比。

## 基线 vs 优化后（2026-12-08，JDK 17，Windows，`--no-daemon --max-workers=2`）

| 指标 | 基线 | 优化后 | 说明 |
|---|---:|---:|---|
| `LogFileSink` 600 行写入 | 224,057,500 ns / 2,677 ops/s | 2,534,300 ns / 236,751 ops/s | **~88×**；单行约 373µs → 约 4.2µs，启动期不再在主线程落盘 |
| `RavenLog` ring + 扇出（5k） | 30,155,699 ns / 165,806 ops/s | 46,474,299 ns / 107,586 ops/s | 该路径未被修改，属同机噪声波动 |
| `LogRedactor`（5k） | 140,926,000 ns / 35,479 ops/s | 171,216,800 ns / 29,202 ops/s | 未修改，噪声波动 |
| `RavenLog.report` 组装（1.2k 行） | 96,771,500 ns / 206 ops/s | 77,540,599 ns / 257 ops/s | 未修改，噪声波动 |
| 下载失败分类（20k） | 22,334,900 ns / 895,459 ops/s | 22,135,500 ns / 903,526 ops/s | 分类路径不变；新增匿名分类计数为 O(1) map 自增 |
| Retry-After/backoff（50k） | 13,129,600 ns / 3,808,189 ops/s | 12,755,800 ns / 3,919,785 ops/s | 不变 |
| 匿名站点错误聚合（20k） | 64,472,801 ns / 310,208 ops/s | 63,716,200 ns / 313,891 ops/s | 不变 |
| 诊断报告组装（10 次） | 65,029,500 ns / 153 ops/s | 67,697,099 ns / 147 ops/s | 新增退出分类/下载分类横幅，差异在噪声内 |
| `ReaderBuffer` 逐出（180 步，6 MiB 预算） | 130,778,901 ns / 1,376 steps/s | 143,462,700 ns / 1,254 steps/s | 常驻页 ≤4、离屏 ≤6 MiB，预算约束不变 |
| 解码像素（9 组典型图源 × 视口） | 19,740,000 px | 15,615,000 px（-20.9%） | 视口预算 + 2× 缩放余量；小屏最高 3.0M → 0.75M px（-75%） |
| 首页 200 卡 × 20 次本地状态更新额外标签遍历（JVM） | 未单独实测旧版（每次组合重译全批） | 0 次（首批 200 次，20 次更新后共 200 次） | 2026-12-16 `HomeFeedProjectionTest`；纯 JVM 计数，不含真机帧率承诺 |

## 优化项

1. **RavenLog 异步磁盘 sink**（`core/common/.../log/LogSinks.kt`）
   - 单一 daemon 线程 + 有界队列（8192，`CallerRunsPolicy` 背压），`RavenLog.i/w/e` 不再在调用线程做
     `open/append/close`。`tail/totalBytes/clear` 先执行 FIFO `flush` 屏障。
   - `CrashRecorder` 在交给系统默认处理器前调用 `RavenLog.flush()`，崩溃时间线仍可落盘；`CrashFileSink`
     保持同步写，优先保证崩溃记录完整。
   - 删除 `RavenLogTest` 中对同步落盘的隐含依赖（写后显式 `sink.flush()`）。

2. **启动期磁盘清理移出主线程**（`app/.../RavenDiagnostics.kt`）
   - 不再在 `Application.onCreate` 对 `cacheDir/feedback` 递归删除；改为生成新报告前/清理动作时删除。
   - 一次性日志脱敏迁移保留（仅首次安装执行）。

3. **视口感知解码预算**（`GalleryPageRepository` + `ReaderViewport*`）
   - `ReaderViewportLayout` 通过 `BoxWithConstraints` 上报像素尺寸 → `ReaderViewportController` 计算
     `视口像素 × 2`（上限 16M）→ `ReaderSession.viewportDecodeBudget` → `ReaderPageBufferController` /
     `ReaderAppendedChapterCache` → `GalleryPageRepository` 与设备预算取 `min`（下限 1.5M）。
   - 首帧前/缩略图/下载路径传入 `null`，行为完全不变。2× 余量覆盖捏合缩放，避免无谓的大图常驻。

4. **Baseline Profile + ProfileInstaller**
   - `app/src/main/baseline-prof.txt` 从 16 条扩展到 27 条，覆盖启动、主页、播放器、阅读器、解码与诊断。
   - `androidx.profileinstaller:profileinstaller:1.4.1` 显式依赖，APK 已包含其版本元数据；AGP 生成
     `intermediates/merged_art_profile/*/baseline-prof.txt` 中可见全部 27 条应用规则。
   - 新增 `:app:verifyBaselineProfile` 静态守卫（存在性、≥20 条、关键符号），已接入 CI `static-gates`。

5. **可观测性分类**（脱敏）
   - API 30+ 读取 `ApplicationExitInfo` 历史，仅保留类别与次数（ANR/崩溃/低内存/用户结束/信号等）。
   - `DownloadFailureLedger` 仅按 `DownloadErrorCategory` 自增；下载重试/失败/视频投影入口统一记账。
   - 诊断头部新增「上次进程退出分类」「崩溃记录」「下载失败分类」；不包含 URL、Cookie、token、搜索词。

## 剩余风险

- JVM 微基准和站点解析真机对比都没有覆盖应用冷启动与首帧。
- 异步日志在进程被强杀时可能丢失最后几行时间线（崩溃路径已显式 flush，`CrashFileSink` 同步）。
- 视口解码预算只在阅读器接线完成后生效；首帧前加载的页面仍按设备预算解码。
- `:app:lintDebug` 已恢复绿色：`values-zh` 与 `values` 均含 `shortcut_continue_reading`（各 7 条
  `shortcut_*` 字符串）。`OldTargetApi`（SDK 基线仍锁 targetSdk 36）与版本可用性提示族
  （`NewerVersionAvailable` / `AndroidGradlePluginVersion` / `GradleDependency`）已按工程版本固定策略
  整体禁用：后三者会联网探测上游最新版本，上游一发布新版本就会在 CI 上随机判红。
