# Raven（渡鸦）仓库协作与发布红线（AGENTS.md）

> 本文档是 `d:\Raven` 仓库的最高优先级工程规则，适用于所有 AI Agent（Codex / AGY / Pi 等）、IDE 助手、CLI 自动化脚本、开发者与 CI/CD 流水线。任何改动、构建与交付都必须严格遵守。

---

## 1. 核心工程定位与不变量

| 维度 | 强制规范 |
|---|---|
| **应用形态** | Kotlin + Jetpack Compose + 21 模块 Clean Architecture 原生 Android 客户端。批准的 SDK 基线为 `minSdk = 24`、`targetSdk = 36`、`compileSdk` 使用 API 37.1，JDK 与 JVM 字节码基线为 17。 |
| **包名边界** | 正式版 `applicationId = com.raven.app`；开发版 Debug `applicationId = com.raven.app.debug`（可并存，禁止混发） |
| **版本元数据唯一源** | 根目录 [release.properties](release.properties) 统一提供 `versionName`、`versionCode`、`releaseCertificate`；当前源码为 `1.1.15` / `versionCode = 56`（以 `release.properties` 为准）。**每次正式发布必须严格递增 `versionCode` 并更新 `versionName`** |
| **工具链红线** | 插件与依赖版本以 [版本目录](gradle/libs.versions.toml) 为准，Gradle 发行版以 [Wrapper 配置](gradle/wrapper/gradle-wrapper.properties) 为准。优先采用与批准 SDK 基线兼容的最新稳定版本，在目录中固定版本并核对上游兼容矩阵、AAR 元数据、Kotlin 元数据及传递依赖。Android 模块使用 AGP 内置 Kotlin，严禁启用 `org.jetbrains.kotlin.android` 与 `kotlin-kapt`。仅 `:core:database` 使用 KSP。升级核对项见 [接手指南](docs/ONBOARDING.md#13-四大环境与工具链避坑红线)。 |
| **视觉与交互不变量** | 严格遵循 **HarmonyOS 设计语言**（One · Harmonious · Universe，沉浸光感 Immersive Light，HarmonyOS Sans 鸿蒙黑体）：深色背景阶梯 `#000000` / `#191A1C` / `#202224` / `#2E3033`，浅色雪域灰 `#F1F3F5`，唯一品牌色 **宇宙蓝 `#0A59F7`（浅）/ `#317AF7`（深）**，圆角 `4/8/16/20/32dp`；严禁硬编码 `Color(0x...)`、引入旧版粉红 `#FF8DB4` 或旧 Dark Obsidian / Crimson `#FF4D58` 色值；严禁套娃 `AlertDialog`。该标准同时强制约束 v1（`:core:designsystem` / `:feature:*` / `:app`）与 v2（`:shared:designsystem` / `:shared:*` / `:apps:*`），从基础框架起由 `scripts/check-redlines.ps1`、`RavenDesignSystemV5RulesTest` 与 `scripts/verify-v2.ps1` 自动拦截。完整规范见 [DESIGN_GUIDE.md](DESIGN_GUIDE.md) |
| **运行时代码红线** | 严禁全局可变 `SiteRegistry.current` 与 `:sites:*` 外跨模块 `when (siteId)`；严禁 `Thread.sleep` 与每请求新建 `OkHttpClient`；`Regex(...)` 中字面量 `}` / `]` 必须显式转义为 `\}` / `\]`（规避 Android ART ICU `PatternNative` 崩溃）；**视频自动播放绝不自动全屏**；凭据统一由 `SessionVault` 加密，严禁外泄至 CDN/更新器/备份 |
| **退役与冻结站点** | 退役站点须在 `SiteId.RETIRED_HOSTS` 保留身份并从 `SiteManifest` 移除；`SiteId.FROZEN` 名单中的站点最后一版实现仍随基础包分发，只能服务历史收藏与已下载作品，**严禁**进入切站面板、跨站搜索或 host 发现（浏览链路只允许用 `SiteRegistry.get()`，记录链路才用 `record()`） |
| **Git 与发布边界** | **未经用户明确指令，严禁执行 `git push`、打版本 Tag、创建或修改 GitHub Release，或向外部渠道分发安装包** |

---

## 2. 代码精简、反臃肿与交付前自查红线（AI Agent 强制执行）

所有 AI Agent（Codex / AGY / Pi 等）在编写或修改 Kotlin、Jetpack Compose、Gradle 脚本及前端落地页代码时，**严禁堆砌复制粘贴的“面条代码”或盲目过度设计**，必须严格遵守以下条款：

### 2.1 数据驱动与反重复红线（DRY & 表驱动）
- **禁止面条式 `when` / `if-else` 链**：除状态机核心流转外，严禁在 UI 层或业务层编写超过 3 个分支的重复渲染/映射 `when` 或 `if-else`；必须改用 `Map` 字典映射、密封类（`sealed interface`）多态分发或配置数据列表循环渲染。
- **Compose 组件拆解与体积红线**：
  - 单个 `@Composable` 函数严禁超过 **80 行**；单个 `.kt` 文件按方案 B 分层有效行上限：`:core:designsystem` ≤ **350 有效行**，其余模块 ≤ **450 有效行**（有效行不计空行与顶层 `package`/`import`，纯数据配置表除外）。严禁为凑行数机械拆分，强关联的 State + Screen + `private` 子组件应保持在同一文件。改动若导致文件超限，必须先按职责拆分私有子组件或独立文件，再行添加新功能。
  - 相同或高度相似的 UI 布局/修饰符（`Modifier`）组合出现 **≥ 2 次**时，必须抽离为可复用的无状态 `@Composable` 组件或 `Modifier` 扩展函数，禁止复制粘贴整段布局块。
- **站点插件零拷贝接入**：在 `:sites:*` 新增或修改站点解析逻辑时，公共 HTTP 请求头、分页构造、正则安全转义（`\}` / `\]`）与解析工具必须复用 `:core:*` 已有基建，严禁跨站点复制粘贴大段解析模板。

### 2.2 禁止过度设计与假修复（Anti-Overengineering & No Fake Fix）
- **最小够用原则（YAGNI）**：严禁为单次调用的简单逻辑擅自引入多余的抽象工厂、无意义单实现接口（`XxxService` + `XxxServiceImpl`）或未使用的配置项。
- **严禁“掩耳盗铃式”假修复**：
  - 严禁使用空的 `catch (_: Exception) {}` 吞掉异常来强行通过编译或掩盖网络/解析报错；所有异常必须走统一的错误状态封装或明确日志记录。
  - 严禁在正式业务代码中残留写死的假数据（Mock）、临时调试开关或硬编码测试 URL。

### 2.3 交付前强制自查清单（Pre-Completion Self-Audit）
在结束任何代码修改任务并向用户汇报前，Agent **必须**在内部完成以下 5 项核对（若任一项不通过，必须先重构修复再输出最终答复）：
1. **瘦身检查**：本次改动是否存在重复粘贴的代码块、超过 3 层的嵌套或可合并为 `Map`/循环的冗余分支？是否已精简到最少行数？
2. **红线回归**：是否误触 `Color(0x...)` 硬编码、`#FF8DB4`、套娃 `AlertDialog`、未转义正则 `\}`/`\]`、`Thread.sleep` 或跨模块 `when (siteId)`？
3. **边界与空安全**：是否处理了网络超时、空列表、空字段（避免非空断言 `!!` 导致崩溃）以及 Compose 重组（Recomposition）性能隐患？
4. **越界破坏检查**：是否意外删除了原有功能、修改了无关模块或破坏了既有接口契约？
5. **编译与静态验证**：修改完成后，优先运行最小范围的 Gradle 编译/检查命令（如 `:app:compileDebugKotlin` 或对应受影响模块的 `:sites:xxx:compileDebugKotlin`）确认零编译错误，**切勿直接执行未授权的 Git 推送或发版命令**。

### 2.4 Kotlin & 原生 Android 核心编码约束
- **拒绝 Java 式预测性抽象**：严禁单实现接口（`IXxx` / `XxxImpl`）与仅单行透传的空壳 UseCase；优先使用顶层函数、扩展函数、`data class`、`sealed interface`；仅当真实存在 **≥ 3 处复用**或明确多实现时才抽离抽象。
- **信任 Kotlin 类型系统与结构化并发**：内部调用信任非空类型，禁止冗余 `?.` 判空；异常捕获仅限网络 / IO / 外部边界；严禁 `catch (e: Exception)` 静默吞异常，严禁拦截 `CancellationException`（捕获后必须先原样 rethrow）。
- **Compose 严守单向数据流与派生状态**：能直接计算或经 `derivedStateOf` 得出的状态，禁止另建 `mutableStateOf` + `LaunchedEffect` 同步；子组件只接收不可变 State 与 Lambda 回调，**严禁向非 Screen Composable 传递 ViewModel**。
- **优先 Kotlin 标准库声明式表达**：集合转换一律使用 `map` / `filter` / `associateBy` / `groupBy` 等标准库算子；禁止 `tempList` + 标志位循环；删除复述代码字面意思的废话注释。
- **先全局检索后编写 & 根因修复**：新增扩展函数 / UI 组件前先全局搜索已有实现，严禁重复造轮子；修复 UI / 状态 Bug 必须溯源单向数据流（UDF），严禁新增 `isFixing` / `ignoreNext` 等布尔补丁掩盖问题。

---

## 3. 统一打包与签名一致性红线（覆盖安装保障）

Android 通过 **包名 + 签名证书指纹** 校验覆盖安装合法性。签名一旦漂移，已有用户将无法覆盖升级（触发 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`），只能卸载重装并丢失本地片库、收藏、下载记录与加密会话。所有构建主体必须无条件遵守以下条款：

### 3.1 唯一官方打包入口
- **所有正式 Release APK / AAB 必须且只能通过本仓库 Gradle Wrapper 构建**：
  ```powershell
  # Windows PowerShell
  .\gradlew.bat :app:validateReleaseSigning :app:assembleRelease --no-daemon
  ```
  ```bash
  # Linux / macOS / CI
  ./gradlew :app:validateReleaseSigning :app:assembleRelease --no-daemon
  ```
- `:app:assembleRelease`、`:app:bundleRelease`、`:app:packageRelease` 已在 `app/build.gradle.kts` 中强制挂载 `:app:validateReleaseSigning` 前置校验任务。

### 3.2 唯一外部签名配置源
- 外部签名配置目录由环境变量 `RAVEN_SIGNING_HOME` 指定，读取 `${RAVEN_SIGNING_HOME}/signing.properties`。
- 未设置环境变量时，默认回退至用户主目录：
  - Windows：`%USERPROFILE%\.raven\signing\signing.properties`（当前主开发机目录：`C:\Users\ywclg\.raven\signing`）
  - Linux / macOS：`~/.raven/signing/signing.properties`
- `signing.properties`、`*.jks`、`*.keystore` 必须始终位于**仓库目录之外**（`.gitignore` 已屏蔽），模板与多机/CI 注入方法见 [docs/SIGNING.md](docs/SIGNING.md)。

### 3.3 锁定官方发布证书公钥指纹
- [release.properties](release.properties) 中锁定的唯一官方发布证书元数据：
  - **Certificate SHA-256**：`1F9407377D2D3AB5C04527CF6E587F0B789BA8B971D60AD8F99360D05CA52F3A`
  - **Subject / 算法**：`CN=Raven`，RSA 4096-bit（PKCS12）
  - **签名方案**：APK Signature Scheme **v1 + v2 + v3** 全启用
- 构建时 `app/build.gradle.kts` 会把该指纹写入 `BuildConfig.RELEASE_CERT_SHA256`，供应用内更新器 `RavenUpdater` 与 `AndroidApkSignatureVerifier` 执行端侧校验。

### 3.4 五条绝对禁止项（硬红线）
1. **严禁**生成新的或替代用的 Release Keystore；若发现本机缺失密钥，必须从受信任备份恢复，绝不可重新 `keytool -genkeypair`。
2. **严禁**将 Release 构建回退到 Debug 签名，或产出未签名的 `app-release-unsigned.apk` 作为正式交付物。
3. **严禁**为了绕过 `:app:validateReleaseSigning` 而修改 `release.properties` 中的 `releaseCertificate` 字段或弱化校验任务。
4. **严禁**在 Git 仓库、提交信息、终端输出、日志、聊天记录或命令行参数中提交、读取、打印或回显私钥内容、Keystore 密码或 Key 密码。
5. **严禁**脱离 Gradle 对 APK 进行二次重签（如手工运行 `apksigner sign` / `jarsigner` 替换签名）。

### 3.5 Debug 与 Release 严格隔离
- Debug 构建（`.\gradlew.bat :app:assembleDebug`，包名 `com.raven.app.debug`）仅用于本地开发与真机调试，**严禁作为正式版本或正式更新交付给用户**。
- 若多台开发机之间需要互相覆盖安装 Debug 包，应显式共享同一份开发用 `debug.keystore`，而非在各机随意重新生成或借用 Release 密钥。

### 3.6 交付前强制验签清单
任何正式 APK 在归档、上传 GitHub Release 或交付前，**必须**执行 `apksigner` 验签并逐项核对通过：

```powershell
# 默认范围：验证当前 minSdk 24+ 实际使用的 v2 / v3
apksigner verify --verbose --print-certs .\app\build\outputs\apk\release\app-release.apk

# 强制 API 23 范围：单独验证 JAR v1（默认范围在存在 v2/v3 时会跳过 v1）
apksigner verify --verbose --print-certs --min-sdk-version 23 --max-sdk-version 23 .\app\build\outputs\apk\release\app-release.apk
```

核对项（缺一不可）：
1. 默认范围签名验证通过，且 `Verified using v2 scheme` / `v3 scheme` 均为 `true`；强制 API 23 范围验证通过，且 `Verified using v1 scheme` 为 `true`。默认输出中的 `v1=false` 只表示该范围跳过了 JAR 验证，不能替代第二条命令。
2. 两次验签的证书 SHA-256 摘要均精确等于 `1F9407377D2D3AB5C04527CF6E587F0B789BA8B971D60AD8F99360D05CA52F3A`（不区分大小写）。
3. APK 包名为 `com.raven.app`，且 `versionCode` 严格大于上一已发布版本、`versionName` 与本次发布说明一致。

### 3.7 发布后必须同步官网与 VPS 更新通道
- 任何正式版本在创建 GitHub Release 后，**必须同时更新官网**并发布 VPS 备用更新通道；只发 GitHub、不改官网视为发布未完成。
- 官网源码唯一入口：仓库内 [`deploy/website/index.html`](deploy/website/index.html)，线上根目录 `/var/www/raven-site/public`。
- VPS 更新通道：`/var/www/raven-update/public/raven/releases`，客户端读取的清单为 `latest`；官网 APK 镜像目录为 `/var/www/raven-site/public/download`。
- 一键上传命令（Windows PowerShell，默认 SSH 主机别名 `shizun-vps2`，可在开发者本机 SSH config 中配置）：
  ```powershell
  .\deploy\release-to-vps.ps1 -Build -Notes "本次更新说明"
  ```
  脚本在本地校验 APK 包名、版本、签名与证书指纹。VPS 使用同一份已校验的 APK 更新两个下载入口，替换官网页面后提交 `latest`，并回读官网与清单核对版本。
- 只上传已构建 APK、跳过 Gradle 构建时：
  ```powershell
  .\deploy\release-to-vps.ps1 -Apk .\app\build\outputs\apk\release\app-release.apk -Notes "本次更新说明"
  ```
- 发布前可先演练：
  ```powershell
  .\deploy\release-to-vps.ps1 -Apk .\app\build\outputs\apk\release\app-release.apk -DryRun
  ```
- 官网 `index.html` 中的版本号、下载链接、SHA-256、更新日志必须与本次 `release.properties` 和 APK 摘要一致；`-Build` 前先更新，或发布后立即更新再上传。
- 脚本不读取、不打印、不上传签名密码；VPS 上仅保存 APK 与公开清单，不得放置 `signing.properties`、`.jks` 或任何凭据。

---

## 4. 文档导航

- 设计手册（HarmonyOS 设计语言唯一权威入口）：[DESIGN_GUIDE.md](DESIGN_GUIDE.md)
- 设计资源指南（官方资源入口、字体许可与更新流程）：[docs/DESIGN_RESOURCES.md](docs/DESIGN_RESOURCES.md)
- 签名配置、备份、CI 注入与验签实操：[docs/SIGNING.md](docs/SIGNING.md)
- 新开发者接手、环境红线与日常开发命令：[docs/ONBOARDING.md](docs/ONBOARDING.md)
- 21 模块系统架构与工程契约：[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- 40 站插件架构与新站接入：[docs/SITE_PLUGIN_GUIDE.md](docs/SITE_PLUGIN_GUIDE.md)
- 数据、媒体内核、加密备份与更新器：[docs/DATA_MEDIA_SECURITY.md](docs/DATA_MEDIA_SECURITY.md)
- v2 多平台重构蓝图与多工具交接入口（Kotlin/CMP + Rust + WASM）：[docs/v2/README.md](docs/v2/README.md)
