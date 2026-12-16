# 4KHD 图集与原站账号列表

2026-12-16 · 基于 Raven 1.1.14（55）· 本地实现与验证记录。两条 Issue 均已回复，保持开放。

## [#8 4KHD 无法解析、看不了图片](https://github.com/ywclgl258/Raven/issues/8#issuecomment-7763466691)

在热门列表找到一套 **40 页、781 张** 的公开图集。旧版在打开详情时就会报“4KHD 返回的内容分页超出加载范围（40 页），无法完整加载图集”。通用解析器最多一次加载 32 个内容分页，隔离进程单次详情请求的上限为 12 次 HTTP 请求。两个上限都保留。

[4KHD 配置](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/FourKhdConfig.kt)对超过 12 页的图集核对首屏 20 张、标题总张数、连续页码和同一作品的分页链接。只有这些信息相符，才会建立按需加载的[图集索引](../sites/gallery/src/main/kotlin/com/raven/app/sites/gallery/AlbumIndexes.kt)。小图集和无法确认分段的图集沿用原来的完整加载和上限检查。

[阅读器](../core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryImageFetcher.kt)从缓存恢复时保留详情里的分段信息。每次读取新分页都校验当前页码、预期张数和与已加载分页的重复情况。失败的分页不进入缓存，可重试当前图片。

### 已验证

- 公开响应回放中，打开 781 张图集只获取第 1 页，首批 20 张。抽查第 1、20、21、641、660、781 张，合计只请求第 1、2、33、40 页。普通图集样本共 6 页、108 张，抽查封面及第 1、2、6 页的图片均返回 WebP。
- [插件测试](../sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/FourKhdLargeAlbumTest.kt)覆盖页数超限、错误总数、分页链接异常、缺图、重复页、错页和重试。用新建的插件实例恢复末张。
- [Android 14 测试](../app/src/androidTest/kotlin/com/raven/app/FourKhdReaderAndroidTest.kt)从恢复的详情跳到第 781 张，使用本地生成的 WebP 验证系统解码与二次读取缓存。图片请求未携带 Cookie 或 Authorization。

**尚待确认**　反馈者未提供版本、报错或失败链接。若是首页空白，需检查列表响应及验证页。若是单图失败，需核对图片域名、状态码、响应完整性及设备解码结果。关闭前应在对应设备上复测原始入口、跨页和末张。公开反馈无需账号凭据或完整日志。

## [#9 登录后直接查看喜欢和收藏](https://github.com/ywclgl258/Raven/issues/9#issuecomment-7763418685)

在「设置 → 对应站点账号 → 原站账号」增加 7 个只读入口。「全部频道」保留原有入口，「本站收藏」标明保存在 Raven 本机。

| 站点 | 已接入的原站列表 |
| --- | --- |
| Hanime1 | 我喜欢的影片、稍后再看、我的订阅 |
| Iwara | 关注动态、关注图库 |
| E-Hentai、ExHentai | 各自的我的关注，ExHentai 需验证本站访问权限 |

[账号页](../feature/settings/src/main/kotlin/com/raven/app/feature/settings/SiteAccountUiState.kt)只展示插件明确标记为账号列表且需要登录的频道。登录过期、退出或会话切换后，不沿用此前的访问许可。点击时使用和「全部频道」相同的[跳转参数](../core/model/src/main/kotlin/com/raven/app/core/model/MediaNavigation.kt)，页面不会预取私人封面、数量或条目。

[Android 14 测试](../app/src/androidTest/kotlin/com/raven/app/SiteAccountListsAndroidTest.kt)使用模拟登录状态，逐个核对站点、频道、媒体类型和标题，并检查退出后隐藏。未使用真实账号核对私人条目。全站频道导航回归通过。

**后续原站收藏夹**　反馈者尚未指定站点和网页栏目。按[原站账号准入记录](RAVEN_ACCOUNT_ELIGIBILITY.md)验证本人身份、收藏夹归属、分组、分页、空列表、会话过期和换号后再接入。现有入口不会合并两边的收藏，也不向原站写入数据。

## 交付范围

已核对本地站点基础包、`app/site-base.sha256` 与 Debug 宿主内的摘要，并在离线模拟器中预置同一份只读 DEX。尚未推送、发布基础包或 APK。正式部署时按[基础包说明](../deploy/update-server/README.md#11-站点基础包)核对对应的协议 v2 对照清单、分发文件和新设备首次下载。
