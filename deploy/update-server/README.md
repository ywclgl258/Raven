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

正式版必须同时更新 GitHub Release、VPS 更新通道和官网。仓库提供 Windows 一键脚本：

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
