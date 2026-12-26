# Raven 更新渠道：发布操作手册

> 面向在发布机上执行 `publish.py` 的维护者与自动化 Agent。渠道安全边界见
> [AGENTS.md §3](../../AGENTS.md)、客户端校验见 [DATA_MEDIA_SECURITY.md §6.5](../../docs/DATA_MEDIA_SECURITY.md)。

---

## 1. 发布机依赖（缺一即拒绝发布）

`publish.py` 不做任何自实现密码学校验，全部委托 Android SDK 官方工具：

| 工具 | 用途 | 失败时行为 |
|---|---|---|
| `apksigner`（build-tools） | 校验 v1/v2/v3 签名并输出证书指纹；默认范围 **加** API 23 范围各跑一次 | 缺工具或验签失败 → `SignatureError`，渠道零改动 |
| `aapt2`（build-tools） | `dump badging` 读取真实包名、`versionCode`、`versionName`、`split`、`minSdkVersion` | 同上 |
| `java`（JDK 17+） | `apksigner` 的运行时 | 同上 |

工具发现顺序：`--apksigner/--aapt2` 显式路径 → `RAVEN_APKSIGNER` / `RAVEN_AAPT2` 环境变量 →
`ANDROID_BUILD_TOOLS` / `ANDROID_HOME` / `ANDROID_SDK_ROOT` → 仓库 `local.properties` 的 `sdk.dir`
→ `PATH`。多个 build-tools 版本时取版本号最大的。

安装（Ubuntu 发布机示例，用仓库同款 build-tools 36.0.0）：

```bash
sudo apt-get install -y openjdk-17-jre-headless unzip
curl -fsSLo /tmp/build-tools.zip https://dl.google.com/android/repository/build-tools_r36_linux.zip
sudo mkdir -p /opt/android-sdk
sudo unzip -q /tmp/build-tools.zip -d /opt/android-sdk
sudo mv /opt/android-sdk/android-* /opt/android-sdk/build-tools/36.0.0 2>/dev/null || true
export ANDROID_HOME=/opt/android-sdk    # 写入发布机的 profile，供 systemd/cron 继承
/opt/android-sdk/build-tools/36.0.0/apksigner version
```

只读发布机（无 SDK）时，把发布动作放到装有 SDK 的可信主机执行，再把产物 rsync 到 web 根；
不要在无 `apksigner` 的机器上跳过校验。

## 2. 正确定义

一次发布写入以下三项，缺任一即为渠道故障：

1. `public/raven/releases/assets/<releaseId>` —— APK 本体，`releaseId = 9000000 + versionCode`；
2. `public/raven/releases/latest` —— GitHub Release 兼容清单，客户端只读这一个指针；
3. `<web_root>/../.raven-update-state/publish-history.json` —— 保留窗口账本，用于决定哪些旧资产还能删。

`latest` 的 `history` 数组只保留此前正式版的 `tag_name` 和 `body`，按发布时间倒序排列。发布器从上一份线上清单接续记录，同版本重试不会重复追加。清单接近 512 KiB 时优先保留最近的说明，旧 APK 的清理不影响说明。建议每项新增功能、优化和修复各写一行，首句概括变化，后续句子补充细节。客户端可以从 GitHub 补齐早于首份历史清单的版本。

`publish.py` 先生成私有 APK 副本，用同一副本验签、计算 SHA-256 和落盘。在发布锁内，更新清单 `latest`
等资产就绪后原子替换。旧清单仍在线时，其 APK 继续可下载。只有已切换清单的版本占用保留窗口。

## 3. 发布命令

```bash
python3 deploy/update-server/publish.py \
  --apk app/build/outputs/apk/release/app-release.apk \
  --release-properties release.properties \
  --web-root /var/www/raven-update/public \
  --base-url https://ywclgl258.us.ci:8443/raven/releases \
  --release-notes "本次更新说明"
```

成功时输出 JSON 摘要：`versionName`/`versionCode`/`packageName`/`minSdkVersion`/`signatureSchemes`/
`certSha256`/`size`/`sha256`/`idempotent`/`retainedAssets`/`prunedAssets`/`beforeManifestTag`。
校验被拒时退出码为 `2`，stderr 输出 `{"status":"rejected","reason":...}`。

常用可选参数：

| 参数 | 默认 | 说明 |
|---|---|---|
| `--expected-package` | `com.raven.app` | 只接受正式包名；Debug 包（`com.raven.app.debug`）必然被拒 |
| `--state-dir` | `<web_root>/../.raven-update-state` | 锁与历史账本位置，须在 web 根之外 |
| `--keep-previous` | `2` | 保留多少个历史版本资产（不含本次），供已取旧清单的客户端下载 |
| `--apksigner` / `--aapt2` | 自动发现 | 显式工具路径 |

## 4. 拒绝规则（全部在写 web 根之前判定）

| 输入 | 结果 |
|---|---|
| 普通 ZIP / 非 APK | 拒：`aapt2` 解析不出 package 或 `apksigner` `DOES NOT VERIFY` |
| Debug 包 | 拒：包名 `com.raven.app.debug` 或证书非官方 |
| 包名 / `versionCode` / `versionName` 与 `release.properties` 不符 | 拒 |
| `versionName` 不是三段十进制稳定版本号，或 `versionCode` 不是规范正整数 | 拒 |
| APK 超过客户端的 512 MiB 下载上限 | 拒 |
| `minSdkVersion > 24` | 拒：不满足 API 24-27 universal 要求 |
| 拆分 APK（`split=` 非空） | 拒：渠道只发 universal 整包 |
| 证书指纹 ≠ `releaseCertificate` | 拒 |
| v1 / v2 / v3 任一未通过 | 拒（API 24-27 依赖 v1，因此单独以 API 23 范围强制验证） |
| 多签名者 / 多证书 | 拒 |
| 同版本号不同字节重发 | 拒：资产按 `immutable` 缓存，原地换包永远到不了已缓存客户端 |
| 同版本号同字节重发 | 幂等通过：不重写资产，清单仅在实际内容变化时替换 |
| `versionCode` 回退 / 同码改名 / `versionName` 回退 | 拒 |
| 并发第二个发布进程 | 拒：`flock` 未获取到 |

## 5. 回滚

保留窗口内的上一版资产仍在磁盘上，回滚即把清单指回旧版本：

```bash
python3 deploy/update-server/publish.py --apk <旧版 APK> --release-properties <旧版 properties> ...
```

脚本会以更低的 `versionCode` 拒绝（防止已被新清单缓存的客户端拿到旧包）。真正的回滚应先在
`release.properties` 里把 `versionCode`/`versionName` 提到一个**新号**（例如线上是 14，回滚包发 15 带旧代码），
再走正常发布。禁止手工编辑 `latest` 绕过校验。

## 5.1 一键上传官网与 VPS（推荐）

客户端优先使用 GitHub Release 检查和下载 App 更新。若 GitHub 不可用，才使用 VPS：下载失败时，只回退到同版本、同 APK 名称和大小的镜像资产，且仍需通过摘要和 APK 验签。正式版必须同时更新 GitHub Release、VPS 更新通道和官网。仓库提供 Windows 一键脚本：

```powershell
# 构建并上传（会先执行 validateReleaseSigning + assembleRelease）
.\deploy\release-to-vps.ps1 -Build -Notes "本次更新说明"

# 只上传已构建 APK
.\deploy\release-to-vps.ps1 -Apk .\app\build\outputs\apk\release\app-release.apk -Notes "本次更新说明"

# 演练：本地校验并说明发布顺序
.\deploy\release-to-vps.ps1 -Apk .\app\build\outputs\apk\release\app-release.apk -DryRun
```

脚本默认 SSH 主机别名 `shizun-vps2`（可用 `-VpsHost` 覆盖），会完成：

1. 将 APK 复制到私有暂存目录，锁定副本供 `aapt2`、`apksigner`、SHA-256 计算和上传共用。
2. 校验官网首屏、下载区和最新更新日志的版本，以及 GitHub、VPS 和校验文件链接。页面摘要必须与 APK 一致。
3. 将 APK、页面、静态资源摘要清单、`release.properties`、更新说明和发布脚本上传到本次发布专用的 VPS 私有目录。
4. 复验暂存 APK。在发布锁内验证线上首页 CSP 可运行新页面，逐个请求页面引用的 `/assets/` 图片并核对类型、大小和 SHA-256。校验失败时保留当前首页、下载和 `latest`。
5. 校验通过后落盘两个版本化 APK，原子替换官网首页，最后原子替换 `latest`。回读清单和官网核对发布结果。

发布前必须先让 `deploy/website/index.html` 的版本号、下载链接、SHA-256 与更新日志和本次
`release.properties`/APK 一致。脚本会检查仓库内 Nginx 配置是否允许待发布首页的内联脚本。
如果脚本变更，先让线上 Nginx 的 CSP 同时允许当前和待发布的脚本哈希，再运行一键发布。
如果图片内容变更，使用新文件名并预先部署图片，保留当前页面引用的文件。发布预检以线上响应为准。

官网首页和更新清单是两个独立文件。如果在替换首页后中断，官网可能先展示新版本，旧 `latest` 及其 APK
仍可下载。使用**同一个签名 APK**、对应的页面和 `release.properties` 重新执行一键脚本。发布器会复用已验证且
内容一致的版本化文件、完成清单切换，再清理超出保留期的更新通道资产。待完成的官网发布须先重试，官网旧版
APK 会继续保留。

## 6. 本地自测

```bash
python -m unittest discover -s deploy/update-server/tests -v
```

`RealApkValidationTests` 直接用 Gradle 已产出的 `app-release.apk` / `app-debug.apk` 跑官方工具，
覆盖正例、普通 ZIP、Debug 包、版本不符、版本名不符、异证书、篡改包与缺工具兜底。
`StructureTests` 和 `WebsitePublishTests` 在临时目录验证顺序、保留窗口和中断恢复。官网用例使用本机回环 HTTP 服务，
可以单独运行 `python -m unittest discover -s deploy/update-server/tests -k WebsitePublishTests -v`，
演练 CSP 或资源失配时原首页与 `latest` 保持原样。`PowerShellValidationTests` 校验官网字段、CSP 和更新清单。

## 7. 签名镜像配置

维护者在可信离线主机上单独保存镜像配置签名密钥。首次启用时创建专用 RSA 密钥、备份加密私钥，并将导出的 **DER 公钥** 放到 `app/src/main/assets/mirror-signing-public.der` 随 APK 打包。该公钥也供 VPS 上的发布器验签。未配置公钥的构建始终使用内置镜像。轮换公钥需要发新版客户端。

```bash
# 在仓库外的受保护目录操作，按 OpenSSL 提示输入保护口令。
umask 077
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -aes-256-cbc -out mirror-private.pem
openssl pkey -in mirror-private.pem -pubout -outform DER -out mirror-signing-public.der
```

清单采用 UTF-8 JSON。`schemaVersion` 为整数 `1`，`publishedAt` 为严格递增的 Unix 毫秒数。下例只演示字段结构。每个列表最多接受 16 个不同的小写 HTTPS 域名源，路径仅允许为空或 `/`。`missav`、`jmcomic`、`manwa2`、`baozimh` 使用 `hosts`，`mangacopy`、`relamanhua` 使用 `apiHosts`。省略站点或填写 `disabledReason` 会让该站恢复内置路由。更新只改变公开内容路由，登录域和凭据白名单由客户端内置描述符提供。

```json
{"schemaVersion":1,"publishedAt":1795910400000,"entries":{"missav":{"hosts":["https://missav.ws"]}}}
```

在离线主机对 **原始文件字节** 签名。将两个产物复制到发布机的暂存目录。签名后的 JSON 必须保留原换行及编码。

```bash
openssl dgst -sha256 -sign mirror-private.pem -out mirrors.json.sig mirrors.json
```

在 Linux 发布机上调用下列本地命令。发布器检查格式、使用预先安装的专用公钥验签，随后原子切换 nginx 使用的版本目录。

```bash
python3 deploy/update-server/publish_mirrors.py --manifest mirrors.json --signature mirrors.json.sig \
  --public-key /etc/raven/mirror-signing-public.der --web-root /var/www/raven-update/public
```

部署本目录中的 nginx 配置后，`/raven/releases/mirrors.json` 和 `/raven/releases/mirrors.json.sig` 提供当前版本。客户端按内容 SHA-256 请求对应的不可变签名，避免两次 GET 之间切换版本而误报篡改。客户端在首帧后先重新验证本地缓存，再按 12 小时间隔使用 ETag 检查更新。网络暂时不可用或清单返回 HTTP 404 时保留已验签缓存。签名缺失、签名无效、格式或版本校验失败时删除覆盖配置。回滚时用新的 `publishedAt` 签发旧镜像列表或空 `entries`。

## 8. 站点目录与写真规则更新（协议 v1）

站点通道使用 `/raven/sites/`，与 APK 的 `/raven/releases/latest` 和镜像的 `mirrors.json` 各自独立。

Android 客户端优先读取 [Raven-Plugins 的 `android/v1/`](https://github.com/ywclgl258/Raven-Plugins/tree/main/android/v1)，VPS 的 `/raven/sites/` 作为备用。发布时把同一份已签名的 `index.json`、其摘要命名的签名，以及所有引用的内容寻址包原样放入 GitHub 目录，在同一次提交中更新；不要改写签名原文，不要提交任何私钥，不要覆盖已发布的摘要路径。GitHub 主源和 VPS 备用源使用同一份签名发布快照。GitHub 的 `v1/` 是 Raven Next 的独立通道，不属于 Android 发布。
需要先安装带目录同步功能的客户端。原版 1.0.10 不会请求该通道。沿用第 7 节的离线配置签名身份和 APK 内置公钥，禁止使用 APK 发布密钥。第一版只接受数据，不加载 DEX、脚本或原生库。

### 维护者准备文件

在私有工作目录中保存一份完整的 `source.json`。首次发布可以只列出需要改变的内置站点，其余沿用 APK。此后保留所有已发布过的 ID。

```json
{
  "schemaVersion": 1,
  "revision": 1,
  "entries": [
    {"id": "cosblay", "status": "active", "version": 1}
  ]
}
```

- `revision` 每次发布严格递增。清单最多 128 行，签名原文最多 64 KiB。
- 仅切换内置站点状态时只填 `id` 和 `status`。可用值为 `active`、`maintenance`、`disabled`、`retired`。后三种状态从在线目录移除，保留离线身份。只有 `retired` 禁止恢复。短期故障优先使用 `maintenance`。
- 有 `version` 的条目须提供同目录下的 `<id>.json`（包括停用和退役条目）。修改规则字节必须递增该站版本，回滚也需用更高版本重发旧内容。站点 ID、原站域名和作品 ID 语义保持稳定。新站 ID 使用 1 到 40 个小写字母、数字、下划线或短横线，以字母或数字开头，避开所有现役、退役、特殊来源及现有站点域名。
- 每份规则最多 4096 字节，使用 UTF-8 无 BOM。字段名解码后不允许重复。现有站点允许覆盖 `cosblay`、`4khd`、`4kup`，以及下方有宿主版本要求的 `everia`，沿用各自的域名、名称、栏目和搜索能力。下例是同目录下的 `cosblay.json`。

```json
{
  "engine": "wordpress-photo-v1",
  "host": "cosblay.com",
  "name": "CosBlay",
  "item": "div.inside-article",
  "link": "h2.entry-title a",
  "container": "div.entry-content"
}
```

新站仅支持与 CosBlay 路由相同的匿名 WordPress 写真站，文章形如 `/<数字>.html`，列表翻页为 `/page/2/`，图片限原站或其子域。新站可加 `"search": "s"` 开启 `/?s=关键词` 搜索。规则站页面请求固定 HTTPS，不携带站点会话，不跟随重定向。
必填 `engine`、`name` 和不带协议、端口或路径的 `host`。可选 `item`、`link`、`thumb`、`pager`、`container`、`image` 依次选择列表卡片、详情链接、封面、翻页链接、正文容器和图片。只支持简单标签、类、ID 和空格分隔的后代选择器，最多 5 段、96 字符。未填字段沿用模板。发布前用目标站页面样本验证解析结果，验签无法验证网页结构是否匹配。

### Everia 日期路径模板

`everia` 的清单条目必须指定 `"engine": "rust-rules"` 和 `minHostVersion`，版本码取首次提供此模板的正式宿主版本。包名为 `everia.json`，沿用目录签名及摘要验证，无需站点 DEX。仅当页面布局变化时才覆盖对应选择器。省略选择器会保留内置站点在首页、地区分类和搜索页的多种布局。

```json
{
  "engine": "wordpress-photo-v1",
  "host": "everia.club",
  "name": "Everia",
  "archive": "main",
  "container": "div.entry-content",
  "image": "figure img",
  "contentPager": "div.page-links a.post-page-numbers"
}
```

`archive` 选择列表主栏，`contentPager` 选择正文翻页链接，`pager` 仍指列表翻页链接。沿用内置日期路径、作品 ID、搜索和多页阅读地址。页面请求仅限 `https://everia.club`，图片限原站及宿主内置的 `fujibox.top`、`karubox.top`、`airibox.top` 域及其子域。规则无法增加域名或更换搜索协议。

### 生成和发布

在可信离线环境执行以下步骤。发布工具与同目录下的 `publish.py`、`publish_mirrors.py` 一起使用，要求 Python 3.10+ 和 OpenSSL。准备命令把规则包摘要写入待签名清单。

```bash
python3 deploy/update-server/publish_sites.py prepare /private/sites/source.json /private/sites/index.json
openssl dgst -sha256 -sign /private/keys/mirror-private.pem -out /private/sites/index.json.sig /private/sites/index.json
```

将 `index.json`、`index.json.sig` 及每站的规则 JSON 原样复制到 VPS 的私有暂存目录。不要上传任何私钥。确认线上 Nginx 已加载本目录配置中的两个 `/raven/sites/` 路由。以下命令只在明确授权发布后执行。

```bash
python3 deploy/update-server/publish_sites.py publish \
  --index /private/stage/index.json --signature /private/stage/index.json.sig \
  --public-key /etc/raven/mirror-signing-public.der --web-root /var/www/raven-update/public
```

发布器先验签，再校验规则摘要和版本，先写入 `packages/<规则摘要>.json`、`signatures/<清单摘要>.sig`，最后原子替换 `index.json`。历史摘要资源需保留以支持在途客户端。可在临时目录将 `--web-root` 指向本地空目录演练。

客户端启动时重新验证本地缓存，首帧后及每次从后台返回时使用 ETag 检查清单。无变化复用缓存，变化时只下载本地没有通过摘要校验的规则。整份目录验证通过后，在同一笔独立 DataStore 事务中替换清单、签名和规则，再切换内存快照。网络失败、404、缺包、签名不符、版本回退或字段不兼容均不覆盖已安装快照。没有可用缓存时使用 APK 内置目录。

## 9. 独立站点解析包（协议 v2）

现有 39 个活跃站点可分别构建解析包。支持更新首页、分页、搜索、分类目录、图集与视频详情、漫画章节列表、小说详情、分卷及正文。宿主保留站点身份、域名授权、浏览器验证、Cookie 导入、年龄确认、播放和下载。新增匿名站点可按第 10 节独立编译，符合第 8 节模板的新写真站点也可以使用 JSON。

- 仅面向自分发客户端。Android 10 及以上每次调用使用独立的隔离进程。每次调用默认最多 12 次请求、12 MiB 响应和 20 秒。内置站点的首页、分页和搜索可请求至多 24 次以容纳分片索引，分页和搜索最多 45 秒，慢搜索单次页面请求最多 40 秒。解析失败或结果越界时回退到内置实现。独立新增站点只开放匿名 HTTPS GET。
- 内置站点可使用受限请求头、单段 Range 和隔离的 JSON 或表单 POST。宿主强制关闭自动重试、缓存和跳转，按账号版本检查同站读取。插件只能拿到临时令牌标识，已保存的令牌由宿主按授权域名附加。存在有效挑战会话或必须先过鉴权门槛时，由宿主处理。
- 现有 7 个密码登录流程在临时会话内执行。宿主只在内置 `AuthProvider.credentialEndpoints` 声明的精确 HTTPS 地址、账号相符且密码占位符正确的 POST 中填入密码。插件可解析登录响应中的新令牌或 Cookie。成功后按原账号版本一次写入 `SessionVault`，失败不重放密码请求。新增登录地址或协议需更新宿主。
- 代码通道需要在首次构建客户端前将独立的 RSA 公钥（X.509 DER，2048 至 4096 位）放在 `app/src/main/assets/site-code-signing-public.der`。严禁复用 APK 签名身份及镜像配置密钥。只有公钥可以进入仓库。没有独立公钥或低于 Android 10 时仅应用状态和 JSON 规则，不下载代码。
- 清单沿用第 8 节的配置签名，另需用代码密钥签署同一份原始清单。发现代码签名不正确时，已启用代码通道的客户端保留上次完整快照。共享运行库上限 8 MiB，单站 DEX 上限 1 MiB，全部包上限 16 MiB。缓存不参与系统备份。

### 构建与验证

使用本仓库的 Gradle Wrapper、版本目录中的 AGP 编译器及 `ANDROID_HOME` 指向的 Android SDK。首次构建需用 `rustup target add wasm32-unknown-unknown` 安装目标。构建先运行 `workerTest`，在关闭宿主解析回退的独立 JVM 内验证可下发解析器。编译后的模块与公开频道表分别压缩，分块写入 `worker.dex`，不附加原生动态库。共享运行库使用 R8，关闭代码裁剪、优化和混淆，保留独立站点运行时调用的接口。插件应使用公开接口与生成的序列化器，不能依赖 Kotlin 编译器元数据或调试信息。

共享运行库摘要改变时，两个通道都会更新所有关联站点的包版本，客户端仍按摘要复用已有缓存。发布前应使用全量包验证各站点的加载、频道和解析结果。从根目录运行以下任务。

```powershell
.\gradlew.bat :tools:site-canary:bundleSites
$folder = (Resolve-Path tools/site-canary/build/site-plugins).Path
python3 -B deploy/update-server/publish_sites.py prepare "$folder/draft.json" "$folder/index.json"
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest "-Praven.siteTestAssets=$folder"
```

输出包含 `worker.dex`、每个站点的 `<id>.dex` 及初始 `draft.json`。单站构建可加 `-Psite=cosblay`，只将新文件合并到已有的完整发布快照，不能用单站草稿覆盖已发布的清单。共享运行库变化时须重新验证所有站点。相同输入再次执行时，Gradle 可跳过 DEX 打包。需要强制重新编译时可用 `bundleSites --rerun`。测试资源参数只用于本地 Android 测试 APK。

#### 同时准备常规和 v3 清单

从两个通道分别取得最新且已验证双签名的完整清单，保存为 `previous-v2.json`、`previous-v3.json`。使用包含当前签名域声明的全量构建。构建自动标记首次支持可移植解析器的宿主版本码 61。生成双清单时逐站沿用草稿与历史清单中最高的兼容下限，常规站点修复不随 APP 版本递增。仅在引入新的宿主接口时才显式指定更高的 `--min-host-version`。

```powershell
.\gradlew.bat :tools:site-canary:bundleSites -PsignedSiteOrigins=hohoj
$folder = (Resolve-Path tools/site-canary/build/site-plugins).Path
python3 -B deploy/update-server/publish_sites.py prepare-pair "$folder/draft.json" previous-v2.json previous-v3.json --retire cospie --retire coserslove
```

该命令仅在草稿旁生成 `index-v2.json` 和 `index-v3.json`。它计算本地 DEX 摘要，分别校验两条升级历史及 v2 到 v3 的过渡。两份清单使用递增且不同的修订号。共享 worker 和站点包内容、入口、描述、引擎、最低宿主版本均未变化时，沿用对应通道的包版本，便于客户端复用内置包。变更的包从两条历史的最高版本向上递增。草稿可显式要求更高的包版本。v3 与本次 v2 描述不同时，v3 包版本必须更高。缺失站点必须逐个确认退役，冻结站只在远端清单保留退役身份，历史记录继续使用基础包。维护中和停用的站点需先复核状态。生成命令本身不验证历史签名，不签名、不发布。发布时每份清单仍须分别完成双签名与验签。

在一次性模拟器安装两个 Debug 包后，运行 `adb shell am instrument -w -e class com.raven.app.SiteIsolationTest com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`。若测试资源目录中存在 `index.code.sig`，测试使用 APK 内的两把公钥和实际清单签名。否则使用临时密钥与测试签名。通过模拟响应同步全部包、重新打开磁盘缓存、逐站校验隔离进程返回的描述，并检查列表、视频详情、小说正文、7 个密码登录流程以及登录失败后原账号的状态。未注入测试资源时跳过。

独立联网探测使用 `.\gradlew.bat :tools:site-canary:run --args="build/reports/live.json"`。可在输出路径后加空格和本机 HTTP 代理端口。探测使用 JVM 适配器、匿名公开请求，报告区分通过、失败和跳过。漫画站明确拒绝单字符探测词时，工具会换用完整关键词，成功时记录 `alternate-query`。仅提供资料、图片附件或付费提示的样本不会计为播放或阅读通过。该命令不验证设备上的 DEX 执行或真实账号登录。

### JSON 图集规则

独立图集站可在 schema 1 清单的站点行使用 `"engine": "rust-rules"`。行内必须指定正整数 `minHostVersion`，取首次包含该解析器的正式宿主版本码。只打包 UTF-8 的 `<id>.json`（最多 4096 字节），沿用清单签名和文件摘要校验。不要附加 DEX、脚本或原生库。已有 WordPress 模板站不能改用此引擎。

以下为离线测试示例。

```json
{
  "engine": "json-photo-v1",
  "host": "photos.example",
  "name": "示例图集",
  "item": "data.posts",
  "link": "url",
  "title": "label",
  "thumb": "cover",
  "pager": "data.pages",
  "container": "album.images",
  "image": "src"
}
```

`item` 和 `container` 分别从列表和详情根对象选取数组。每个列表项读取 `link`、`title` 和可选的 `thumb`，详情从根对象读取同一路径的标题。可选的 `pager` 指向列表根对象中的分页 URL 数组。图片数组直接存放 URL 字符串时省略 `image`。列表链接沿用站点的数字 ID 详情路径，使用同源 HTTPS。路径只允许以点分隔的字母、数字、下划线和短横线，最多 5 段、总长最多 96 个字符。数组上限为 4096 项。修改引擎或版本门槛也要递增该站点版本。

### 离线签名与发布

在可信目录中把草稿另存为 `source.json`。保留旧清单中全部 ID，合并状态和规则，递增 `revision`，为变更了内容或入口类的站点递增 `version`。沿用第 8 节 `prepare` 命令生成 `index.json` 和配置签名。再由独立代码签名者对同一文件做 SHA256withRSA 签名，产出 `index.code.sig`。仅将公开包、清单和两份签名传入 VPS 暂存区。明确授权发布后，在第 8 节的 `publish` 命令后追加以下参数。

```bash
--code-signature /private/stage/index.code.sig --code-public-key /etc/raven/site-code-signing-public.der
```

Nginx 需启用本目录的更新路由。客户端按摘要获取 `signatures/<摘要>.code.sig` 与 `packages/<摘要>.dex`。一个站点变更只需下载新内容，清单未变时沿用本地缓存。

## 10. 不改 APK 新增原生站点

适用于已安装本版宿主、已内置独立代码公钥的 Android 10 及以上设备。新站需使用 Raven 现有内容类型和匿名公开读取接口。需要登录、挑战验证、表单提交、自定义请求头、额外凭据或新媒体协议时，仍需先在宿主中实现相应支持。

### 插件源码

独立源码目录放在 App 模块以外，仅在发布机上编译经过审核的源码。入口使用 `com.raven.app.sites.<分类>.<名称>SitePlugin`，提供 `HttpClientAdapter` 构造器，或额外接收只驻留隔离进程的 `SiteSessionStore`。最小示例见 [独立测试站](../../tools/site-canary/src/siteTest/kotlin/com/raven/app/sites/portable/SampleSitePlugin.kt)。示例使用测试域名，仅用于离线验证。

- 在 `SiteDescriptor` 中声明全新 ID、显示名称、主域名、内容类型和能力。ID 使用 1 到 40 个小写字母、数字、下划线或短横线，首字符为字母或数字。不能复用内置、已退役或保留身份。主域名随 ID 固定。
- 至少提供 `FEED` 与 `FeedSource`。视频和音频实现 `VideoSource`，图集和漫画实现 `GallerySource`，连载漫画另需 `SeriesSource`，小说实现 `NovelSource`。声明搜索或目录能力时必须提供相应数据源。
- 仅允许 HTTPS。默认使用主域名，`networkProfile` 仅允许配置同一主域下的 `apiHosts` 和 `mediaDomains`。禁止占用其他站点或更新服务的域名。页面和媒体地址返回绝对 URL。新站没有 APK 内置解析回退，运行失败时只报告本站错误。

### 在本地演练

以下示例从独立源目录编译测试站点，同时生成其余内置站点的包，输出到独立的 `external-sites` 目录。不会修改 App 注册表。只构建新站可额外传入 `-Psite=samplefeed`。多入口用逗号分隔。源码目录相对于 `tools/site-canary`，也可传入绝对路径。

```powershell
.\gradlew.bat :tools:site-canary:bundleSites "-PsiteSources=src/siteTest/kotlin" "-PsiteEntry=com.raven.app.sites.portable.SampleSitePlugin"
$folder = (Resolve-Path tools/site-canary/build/external-sites).Path
python3 -B deploy/update-server/publish_sites.py prepare "$folder/draft.json" "$folder/index.json"
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest "-Praven.siteTestAssets=$folder"
```

在临时模拟器按第 9 节运行全量测试。测试确认宿主类加载器找不到独立站入口，签名清单和本地缓存恢复后可以访问该站首页、搜索、详情和播放地址。禁止把测试目录发布到生产。

### 上线及退役

用实际源码重新构建，将新站草稿条目及 DEX 合并到完整的私有发布目录。保留构建器输出的 `descriptor`，每次改动站点描述、入口或包内容时递增站点 `version`。按第 8、9 节准备完整清单并双签名。更新共享运行库时要重新核验其余站点的兼容性。

客户端检查双签名和摘要后，在无网络访问的隔离进程核对新站的实际入口、身份和能力。检查失败会保留先前的目录。暂时下线用 `disabled` 或 `maintenance`，恢复用 `active`。永久下线用 `retired`，保留完整条目和历史包以支持离线身份识别与在途客户端。随基础包分发的冻结站点同样保持 `retired`：实现只在基础包内更新，清单条目与历史包不再变化。

## 11. 站点基础包

自 v1.1.1 起，宿主 APK 仅保留站点身份与通用接口。五个站点模块和解析依赖单独构建为 API 24+ 的基础包。上文的「内置」指与客户端版本绑定的基础实现。首次启动需联网下载，以后先验证本地缓存。校验失败可重试或先使用离线片库。

1. 在可信构建机运行 `.\gradlew.bat :tools:site-canary:bundleSiteBase`。产物在 `tools/site-canary/build/site-base/`。检查 `classes.dex`、`sha256.txt` 和自动生成的宿主 R8 规则 `host.pro`。
2. 更新基础实现时，把审核过的 `sha256.txt` 内容写入 `app/site-base.sha256`。同时将本次对应的协议 v2 清单复制到 `app/src/main/assets/site-base-index.json`。客户端验证线上清单双签名后会跳过与基础包相同的解析器，避免重复下载。摘要和对照清单随 APK 签名固化。宿主进程只会加载与此摘要相同的字节。独立热更新仍按第 9 节走双签名和进程隔离，不能通过修改清单来更换宿主基础包。
3. 仅上传 `classes.dex` 和本目录的发布工具到私有暂存区。启用 Nginx 的两个站点路由后，运行下列命令，替换尖括号内容。保留旧摘要对应的文件，以供已发布版本重新安装。

```sh
python3 -B publish_sites.py base . <APK固定的SHA256> --web-root /var/www/raven-update/public
```

4. 发布 APK 前，重新下载 `/raven/sites/packages/<摘要>.dex` 核对 SHA-256。用空缓存及断网后的有效缓存分别验证混淆版。只有基础包发生改变才需要更新客户端固定摘要。协议 v2 单站更新按第 9 节单独发布。
