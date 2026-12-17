# APK 瘦身调研（1.0.8 / 11.17 MB → 实测 8.86 MB）

> 调研时间：2026-12-12；**实测基线 commit `e66aeff9`**；所有"实测"数字均由本机 Release 构建 + 产物解包统计得出，
> "预估"项标注了依据但未构建验证。撰写期间仓库已有并发提交 `b23f3d7a`（与本调研无关），数字仍以 `e66aeff9` 产物为准。
>
> 产物归档：`app/build/experiments/`（`v0-baseline-HEAD.apk` / `v1-A-so-locale.apk` / `v2-B-arm64.apk`）。
> 该目录属构建中间产物，不入版本库。

## 1. 结论速览

| 方案 | 类型 | 实测/预估 | 体积 |
|---|---|---|---|
| 基线（HEAD 重出 Release） | — | 实测 | 11,717,342 B（11.17 MB） |
| ① 压缩 .so（`useLegacyPackaging`） | 配置级 | **实测 −1,331,250 B** | |
| ② 资源语种裁剪为 `zh`/`en` | 配置级 | **实测 −439,248 B** | |
| ③ 仅打包 `arm64-v8a` | 配置级 | **实测 −523,011 B** | |
| ④ 剔除 META-INF 许可证文本 | 配置级 | **实测 −36,211 B** | |
| 连带效应：dex 重编 −11,524、zipalign 填充消失 −88,137、assets +3,671 | 配置级 | **实测 −96,000 B** | |
| ①~④ 合计（实验组 B） | — | **实测** | **9,291,632 B（8.86 MB，−20.7%）** |
| ⑤ 启动图标/前景 PNG → WebP | 资源级 | 实测转换 **−166,145 B**（推荐混合档，已入包） | 单独叠加在阶段 A 之上 → **9,125,487 B（8.70 MB，−22.1%）** |

剩余可挖的空间集中在两处，都属产品决策而非配置：
Glance 桌面小组件带来的布局资源，以及 `libavif_android.so` 的原生解码器。

## 2. 基线拆解（实测）

下表按 **HEAD 重出 Release**（`v0-baseline-HEAD.apk`，11,717,342 B）解包统计：

| 条目 | 未压缩 | APK 内实占 | 占比 |
|---|---|---|---|
| `classes2.dex` | 14,054,248 | 7,339,388 | 62.6% |
| `classes.dex` | 30,612 | 16,504 | 0.1% |
| `lib/`（2 ABI，9 个文件） | 2,551,904 | 2,551,904（未压缩存放） | 21.8% |
| `resources.arsc` | 675,564 | 675,564（未压缩存放） | 5.8% |
| `res/`（1126 个文件） | 1,191,866 | 650,962 | 5.6% |
| `META-INF/`（v1 签名 + 许可证） | 318,921 | 136,633 | 1.2% |
| `assets/`（6 个文件） | 155,957 | 64,239 | 0.5% |
| `org/bouncycastle/x509/*.properties` | 108,081 | 15,434 | 0.1% |
| `kotlin/*.kotlin_builtins` | 54,007 | 12,425 | 0.1% |
| zip 头 / 对齐填充 | — | 246,728 | 2.1% |

> ⚠️ `app/build/outputs/apk/release/app-release.apk` 当前是**实验组 B 的产物**（9,291,632 B，versionCode 38，签名有效），
> 能安装验证但**不是基线包**，`deploy/release-to-vps.ps1 -Apk` 会把它当正式包上传。基线副本在 `app/build/experiments/v0-baseline-HEAD.apk`。

> 说明：上表的 `classes2.dex` / `classes.dex` 字节是 **HEAD** 的值。
> 已发布的 **v1.0.8** APK（`Raven-v1.0.8-release.apk`，11,717,314 B，SHA-256 `45d72673…d551c1`，与 GitHub Release 资产摘要一致）
> 对应 `classes2.dex` 14,061,044 B（APK 内实占 7,350,706 B）、`classes.dex` 30,552 B（实占 16,710 B），
> 方法引用 62,904（口径见下方说明）。两者差 398 条方法引用、约 11 KB dex，来自 v1.0.8 之后的 8 个提交。

DEX 里 `classes2.dex` 的方法引用为 **63,302 / 65,536**（HEAD 实测；`apkanalyzer dex references` 与 dex 文件头 `method_ids` 两种口径一致），只剩约 **2,234** 条余量；
再加功能就会切出第三个 dex（多一个 dex 头 + 冷启动解析成本）。这是比体积更早到期的约束。
**注意**：用户看到的 **62,904 / 65,536** 是**已发布 v1.0.8** 的数，不是 HEAD 的数——两者相差 398 条，是真实代码增量，
不是测量噪声。详见 [APK_SLIMMING_PLAN.md](APK_SLIMMING_PLAN.md) 第 4 节。

## 3. DEX 归属（mapping.txt 反查，未压缩 defined-code 字节）

R8 已把类名混淆成 `zc`/`zz9` 这类顶层名，按包名统计无意义，因此用 `mapping.txt` 反查回原始包：

| 来源 | 字节 | 说明 |
|---|---|---|
| `com.raven.app.feature` | 3,083,644 | 自有：player / reader / library / settings / browse / widget |
| `com.raven.app.core` | 1,818,791 | 自有：media / network / database / security 等 |
| `com.raven.app.sites` | 548,049 | 38 站插件 |
| `com.raven.app`（app 壳） | 133,595 | Activity / 导航 |
| **自有代码合计** | **5,584,079（44.3%）** | |
| `androidx.compose.*` | 约 1.6 MB | foundation / ui / material3 / runtime |
| `androidx.media3.*` | 约 1.0 MB | exoplayer / session / ui / extractor |
| `org.bouncycastle.*` | 约 0.3 MB | Argon2 + JPAKE |
| `org.jsoup.*` | 约 0.3 MB | 6 个站点模块共用 |
| `androidx.recyclerview.widget` | 109,806 | 仅由 `media3-ui` 传递引入 |
| protobuf（两份） | 95,135 + 91,190 | datastore-preferences 与 glance 各带一份 |

结论：DEX 的 44% 是自有代码，第三方里没有明显"白拿的大块"，压缩 DEX 只能靠减依赖或减代码。

## 4. 资源真相

- `res/` 共 1126 个文件：1111 个 XML（924,072 B）+ 13 个 PNG（262,539 B）+ 1 ttf + 1 pem。
  口径说明：262,539 B 是**基线 APK 内实占**字节，13 个 PNG = 本仓库 12 张图标源文件 + 1 张依赖库 PNG（`res/20.png`，2,683 B）；
  本仓库 12 张源 PNG 未压缩合计 **264,539 B**，两个数字口径不同，不要混用（见 [APK_SLIMMING_PLAN.md](APK_SLIMMING_PLAN.md) §6.2）。
- 资源缩减已生效（debug 1510 → release 1126），但 **Glance 生成的布局无法被缩减**。
  **Release 实测**（用 `aapt2 dump resources` 取 layout 资源 → 文件映射，不依赖 debug 口径）：
  release 共 **919 个不同 layout 文件**（735,372 B 未压缩 / 301,115 B APK 内实占），
  其中 **Glance 族 776 个文件 / 625,940 B 未压缩 / 258,793 B APK 内实占**，占 layout 字节的 **85.1%**。
  判定族名：`glance_*` / `box_child_*` / `column_*` / `row_*` / `radio_*`；对应 **626 个 layout 资源条目**。
  口径交叉核对：`aapt2` 报告 1,169 个 `layout/` 资源条目，实测构成为 **769 个自带文件 + 400 个别名条目**（`() @layout/xxx`，
  指向另一 layout 的引用，自身无文件，如 `root_alias_000` → `@layout/root_wrap_wrap`）**+ 0 个其他**，无未归类条目；
  解析出的 **919 个不同 layout 文件 + 192 个其他 XML = 1,111 个 res XML 文件**、735,372 + 188,700 = 924,072 B，
  与解包统计的 res XML 总数与总字节完全吻合，说明该归集没有漏文件。
  原因是 Glance 用 RemoteViews，布局名在运行时按参数拼出来，R8 静态分析看不到。
  > 口径提示：`APK_SLIMMING_PLAN.md` 与本文件早期版本引用过"debug 口径 983 个 layout"，那是 debug 包的目录计数；
  > 上表的 776 / 625,940 B 在 release 包上同样成立（debug 与 release 的 Glance 布局集合一致），
  > 但**只有 258,793 B 是真正进 APK 的字节数**——评估 APK 体积收益时必须用它，而不是未压缩值。
- 语种：基线 `resources.arsc` 含 62 个 locale，全部来自依赖库（material3 / media3 / glance / androidx）；
  自有翻译只有 `values/`（英文默认）与 `values-zh/`，所以裁到 `zh`+`en` **不影响自有文案**，实测裁完 arsc 只保留 `default` + `zh`。

## 5. 各方案细节

### ① 压缩 .so（实测 −1.33 MB）
Release 当前 `extractNativeLibs="false"`，`.so` 以 stored 方式入包。改为 `packaging.jniLibs.useLegacyPackaging = true` 后：

| .so | 未压缩 | 压缩后 |
|---|---|---|
| `libavif_android.so`（arm64） | 868,592 | 407,194 |
| `libraven_sr.so`（arm64） | 370,552 | 94,845 |
| `libraven_upscaler.so`（arm64） | 366,584 | 187,106 |
| v7a 四个文件 | 925,848 | 523,011（③ 移除后归零） |

代价：安装后磁盘占用 +1.33 MB（系统解压），首次启动多一次解压；16 KB 页对齐由包管理器保证。

### ② 语种裁剪（实测 −0.44 MB，`resources.arsc` 675 KB → 236 KB）
`defaultConfig.resourceConfigurations += listOf("zh", "en")`，AGP 9.5 仍支持该 DSL。

### ③ 仅 arm64（实测 −0.52 MB）
`release.ndk.abiFilters = ["arm64-v8a"]`。`lib/` 从 2,551,904 B（两 ABI，未压缩且 stored 不压缩）
降为 1,626,056 B 未压缩 / **697,643 B APK 内实占**（5 个文件）。代价：32 位设备无法安装（Android 7–9 时代低端机）。
`jniLibs` 目录里的 v7a / x86_64 文件保留不动，模拟器调试与 `verify-native-upscaler.ps1` 不受影响。

### ④ META-INF 许可证（实测 −36 KB）
`packaging.resources.excludes` 只匹配单层路径，必须写成 `META-INF/**/LICENSE*` 才能命中 AAR 里的嵌套许可证。

### ⑤ 图标转 WebP（转换实测：全有损 −195.8 KB / 推荐混合档 −162.4 KB）
12 张 PNG 共 258.3 KB，`ffmpeg -c:v libwebp -q:v 90` 后 62.5 KB（全部有损）；推荐混合档（前景/单色用无损、mipmap 用有损）为 95.9 KB，净减 162.4 KB。PNG 在 APK 里本就压不动（deflate 无收益），因此这些收益基本 1:1 落到 APK。档位明细见 [APK_SLIMMING_PLAN.md](APK_SLIMMING_PLAN.md) §6.1；
落地实测为 264,539 B → 98,394 B（净减 166,145 B），见同文 §6.2。

### ⑥ 未实测候选（预估）

| 候选 | 预估收益 | 依据 / 风险 |
|---|---|---|
| Glance 小组件改手写 RemoteViews | **约 −0.38 MB**（APK 内实占口径：布局 258,793 B + dex 约 121 KB） | 776 个 layout 文件（未压缩 625,940 B / **APK 内实占 258,793 B**）+ glance dex 223 个类 **232,040 B 未压缩**（`apkanalyzer dex packages --defined-only` 按 mapping 反查；dex 在 APK 内经 deflate，按实测 dex 压缩比 0.52 折算约 121 KB）；需重写 `:feature:widget`，产品功能不变但工作量中等。**评估 APK 收益必须用 APK 内实占字节**，早期版本按未压缩布局 626 KB 误估为 −0.5~0.6 MB |
| 去掉 `kotlin/*.kotlin_builtins` | 不可行 | 实测 `kotlin-reflect` 不在 release 运行期依赖里（`dependencyInsight` 无匹配）；这 54 KB（压缩 12 KB）builtins 由 `kotlin-stdlib` 自带，随语言版本走 |
| 去掉 BouncyCastle JPAKE | −0.15 MB（压缩） | `math.ec` 142,869 + `asn1` 53,318 等；仅局域网同步用，需换握手方案 |
| AVIF 换 dav1d 精简解码器 | −0.4 ~ 0.6 MB | 现包为 libaom 版（arm64 868 KB，压缩后 407 KB）。`RavenImageLoaderFactory` 无条件注册 `AvifCoilDecoderFactory`，minSdk 24 覆盖 Android 12 以下无系统 AVIF 解码的区间，写真站图床只给 `.avif`，需自建 native 才能缩 |
| 合并两份 protobuf | −0.09 MB | datastore-preferences 与 glance 各带一份，需替换序列化实现 |

### 明确不推荐

- **删 `media3-ui`**：`feature/player/src/main/res/layout/raven_player_surface.xml` 用的是 `androidx.media3.ui.PlayerView`，删了播放页直接崩；`recyclerview`（110 KB）也随之保留。
- **删 DASH**：`PlayerMediaSourceAssembler.kt:63` 有 `DashMediaSource` 分支，收益仅约 52 KB dex，不值得动。
- **关 R8 / 资源压缩**：已开启，且 `scripts/audit-r8.ps1` 有闸门。

## 6. 落地建议

- **批次 1（零功能损失，已实测）**：①②③④ → 9,291,632 B（8.86 MB，−20.7%）；补 ⑤（推荐混合档，实测 −166,145 B）→ 9,125,487 B（8.70 MB，−22.1%）。
  再叠加 D1（删除自研超分，实测 −187,106 B）→ **8,939,770 B（8.53 MB，−23.7%）**。
  **该终值已由重新构建 Release APK 实测确认**（`app/build/outputs/apk/release/app-release.apk`，8,939,770 B，签名 v1+v2+v3 校验通过）。
- **批次 2（小改代码）**：去 kotlin-reflect；顺手把 `docs/ONBOARDING.md:250` 里"只打包 arm64 与 v7a"的描述改成 arm64-only。
- **批次 3（产品决策）**：Glance 小组件改 RemoteViews、AVIF 解码器精简、JPAKE 替换。

## 7. 验收与风险

- 签名：实验组 APK 已用 `apksigner` 验签，v2 / v3 通过，证书 SHA-256 = `1F94...2F3A`，与 `release.properties` 一致；包名、`versionCode` 未变。
- 官方输出目录 `app/build/outputs/apk/release/app-release.apk` 当前是实验组 B 的产物（versionCode 仍是 38），可直接安装验证，但不要直接用于发版。
- 四条闸门照常：`testDebugUnitTest`、`detekt`、`check-redlines.ps1`、`audit-stats.ps1 -Verify`。
- 语言裁剪需人工确认：设置页、阅读器、播放器的中文文案在 `values-zh`，裁后仍存在（`apkanalyzer resources configs` 只剩 `default` + `zh`）。
- 体积回归建议：在 `audit-stats.ps1` 增加 APK 上限断言（例如 9.5 MB），否则下次加功能会悄悄涨回去。
