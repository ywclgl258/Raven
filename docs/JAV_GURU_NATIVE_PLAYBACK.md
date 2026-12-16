# JAV.GURU 原生播放链路

> 以下保留首次 SB 调研时的现场记录。后续已在开发版实现六路解析和 App 内切源，当前支持范围、限制和验证结果见 [按作品选源](JAV_GURU_MIRRORS.md) 与 [播放器复验](NATIVE_SOURCE_VALIDATION.md)。下文“现状”和“未完成”均指调研当时。

2026-12-14 在本机直连实测，样本为 FNS-283（作品 ID `1090325`）与 PIYO-244（`1090283`）。本文取代本文件先前的核查结论：那份记录停在作品页与第一层框架，未跟进选源按钮背后的两级跳转，因此判为「暂未找到原生媒体声明或受支持接口」。

## 结论

作品页不含媒体声明，但六路选源按钮中的 SB 一路背后是可直接播放的 HLS 主清单：480p / 720p / 1080p 三档，TS 分片支持 Range 请求。取得它需要三次 GET 与一次 Dean Edwards Packer 解包，其中嵌入页要求 `Referer: https://jav.guru/`。另外两路流源实测不可用，其余五路镜像未做原生可行性验证。

## 链路

| 步骤 | 入口 | 实测结果 |
|---|---|---|
| 1 | 作品页 | 6 个 `a#wp-btn-iframe[data-localize]`，文本为 `STREAM SB/VO/LU/VI/DD/JK`。同页内联 `var <localizeId> = {"iframe_url":"<base64>",…}`，解 base64 得 `https://jav.guru/searcho/?<key>=<token>&bg=<海报>`；六路 key 依次为 `xd/td/ed/cd/hd/od` |
| 2 | 该 loader 页 | 7.7 KB 静态页：`<div id="c…" data-A data-B data-C>` 承载三段 token（字符集 `0-9a-zA-Z`，属性名与元素 id 每页随机），另有 `window.cfg = {cid, base, rtype, keys}`；`rtype` 六路依次为 `x/t/e/c/h/o` |
| 3 | 拼装入口 | `token = p1+p2+p3`，请求 `base + '?' + rtype + 'r=' + token 整串反转`，实测 302 → `https://javclan.com/e/0axvcy4tp2q8`，即 SB 一路的嵌入页 |
| 4 | 嵌入页 | 带 `Referer: https://jav.guru/` 返回 16.1 KB 的 JW8 播放器页；不带 Referer、用 javclan 自身或 google 作 Referer 均只返回 3.5 KB 的 `Video embed restricted for this domain` |
| 5 | 解包 | Packer 参数 `a=36, c=529`，解出 `var links={hls4,hls3,hls2}` 与 `sources:[{file:links.hls4||links.hls3||links.hls2,type:"hls"}]` |

## 三路流源

| 流源 | 地址形态 | 实测 |
|---|---|---|
| `hls2` | `https://<随机子域>.premilkyway.com/hls2/<…>/master.m3u8?t=…&s=…&e=129600&f=…&srv=…` | 可用。两篇作品均返回三档码流；TS 分片 `206` + `video/MP2T`；篡改 `t=` 返回 `403` |
| `hls4` | `https://javclan.com/stream/<…>/master.m3u8`（同源相对路径） | 主清单正常返回三档，但变体清单 780 条条目全部是 `p16-ad-site-sign-sg.tiktokcdn.com` 的图片地址、0 条 `.ts`；带会话 Cookie 与完整 Sec-Fetch 头复测结果不变，判为广告诱饵 |
| `hls3` | `https://<随机子域>.<随机域名>/hls3/<…>/master.txt` | 两次实测均 404（域名分别为 `p8kbv3o9bu66p9rm.shop` 与 `cloudengineering.space`） |

两篇作品的实测数值：FNS-283 时长 7795.82 s、码率 569514 / 1197683 / 2499553、1080p 分片 780 条；PIYO-244 时长 9732.14 s、码率 758322 / 1560105 / 2944967、1080p 分片 973 条。签名参数 `e=129600` 按 36 小时解释，`s` 为签发时刻且每次取嵌入页都会刷新，过期行为未实测。

## 六路镜像

| 按钮 | 302 目标 | 说明 |
|---|---|---|
| STREAM SB | `javclan.com/e/<code>` | 播放器自述 `StreamHG`（`aboutlink` 指向 `streamhg.com`），唯一实测可解出原生 HLS 的一路 |
| STREAM VO | `allisonargueworker.com/e/<code>` | 仅按宿主推断，未核实服务商身份 |
| STREAM LU | `streamhihi.com/e/<code>` | 仅按宿主推断 |
| STREAM VI | `vidara.to/e/<code>` | 仅按宿主推断 |
| STREAM DD | `playmogo.com/e/<code>` | 仅按宿主推断 |
| STREAM JK | `maxstream.org/embed-<code>.html` | 仅按宿主推断 |

## 与仓库的对应

现状停在选源按钮：[VideoArchiveSites.kt](../sites/video/src/main/kotlin/com/raven/app/sites/video/VideoArchiveSites.kt) 的 `GuruRoutes.webpagePlayer` 只把六个按钮标注为「网页播放（原站选源）」，`VideoArchive.loadVideoDetail` 在 `streams` 为空时不进入原生播放。

现有组件已够用，不需要新基建：

- [Base62Packer.kt](../core/site-spi/src/main/kotlin/com/raven/app/core/sitespi/Base62Packer.kt) 支持 2..62 进制与单遍替换，嵌入页的 `a=36` 在其覆盖范围内，`unpackAll` 可直接复用。
- [BrowserHeaderShape.kt](../core/network/src/main/kotlin/com/raven/app/core/network/BrowserHeaderShape.kt) 的 `resolveReferer` 对非 MEDIA / IMAGE 请求一律取 `networkProfile.referer`，jav.guru 的页面请求天然带 `https://jav.guru/`，满足嵌入页白名单。
- [SiteDescriptor.kt](../core/model/src/main/kotlin/com/raven/app/core/model/SiteDescriptor.kt) 的 `matchesMediaHost` 对 `networkProfile.mediaDomains` 做后缀匹配，登记 `premilkyway.com` 即可覆盖随机子域。

缺口只有三处：作品页 → loader → 302 → 嵌入页 → Packer → 取 `links.hls2` 的专用解析器；`mediaDomains` 增补 `premilkyway.com`；以及 OkHttp 跨主机 302 时 `Referer` 是否保留（未验证，不保留则拆成手动两跳）。代价是每次播放多三次 GET（7.7 KB + 302 + 16.1 KB），任何一步失败都必须回落到现有 `webpagePlayer`。

## 风险与边界

- **令牌**：`t` 为强校验（篡改即 403），地址每次打开嵌入页重新签发，因此不能缓存媒体地址，只能缓存解析结果以外的元数据。
- **主机轮换**：`hls2` 的随机子域每篇不同（实测 `dRRh37sQOSRl`、`qCsH3mKRD1SG2`、`znOMC6AzQ2DC`），`hls3` 的二级域整体轮换，只能用 `premilkyway.com` 固定后缀匹配。
- **站点门禁不稳定**：先前核查记录匿名读取首页 403 与验证挑战，本次同一网络直读作品页为 200。`useBrowserChallengeHtml` 与回落路径不能移除。
- **上游身份未核验**：五路镜像的服务商只能按宿主域名推断，不能据此套用同名平台的接口。
- **授权边界**：`hls2` 是 StreamHG 系第三方文件托管的签名直链，靠 Referer 白名单授给 jav.guru 嵌入，不是站方公开接口。是否纳入原生播放由仓库负责人决定；MissAV 的解包取流属于同类先例。

## 复现

```powershell
# $Ua 为任意桌面 Chrome UA；$Post / $Loader / $Rev / $Hls2 由前一步解析得到
# 1. 作品页取六路 base64 入口（powershell + curl.exe，需 UTF-8 输出）
curl.exe -sS -A $Ua -o post.html $Post
# 2. 解 base64 得 loader，取 cid / rtype / keys 与三段 token
curl.exe -sS -A $Ua -e $Post -o loader.html $Loader
# 3. 反转拼接后跟随 302，落到嵌入页；Referer 必须是 jav.guru
curl.exe -sS -A $Ua -e $Post -L -o embed.html "https://jav.guru/searcho/?xr=$Rev"
# 4. Packer 解包后取 links.hls2，再用任意 UA 请求主清单与分片
curl.exe -sS -A $Ua -o master.m3u8 $Hls2
```

## 未完成

- 真机首帧、拖动、切档与令牌过期后的行为。
- 浏览器内点播 `hls4`，确认其是否在任何会话下提供 `.ts`。
- 其余五路镜像能否稳定解出原生流。
- OkHttp 跨主机重定向时 `Referer` 的实际去留。
