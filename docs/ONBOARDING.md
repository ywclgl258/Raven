# Raven（渡鸦）新开发者接手与日常开发指南 (`ONBOARDING.md`)

> **适用读者**：首次接手、日常维护、评审 PR 或为 Raven 扩展新功能模块/页面的 Android 工程师  
> **代码基准**：`d:\Raven` · Application ID `com.raven.app`（Debug：`com.raven.app.debug`）· 当前版本见 [release.properties](../release.properties)· Android 工程原有 21 模块，开发构建另含 8 个共享模块及 Windows 应用
> **关联手册**：仓库与发布红线见 [AGENTS.md](../AGENTS.md) · 签名与发布指南见 [SIGNING.md](SIGNING.md) · 架构总览见 [ARCHITECTURE.md](ARCHITECTURE.md) · 站点插件见 [SITE_PLUGIN_GUIDE.md](SITE_PLUGIN_GUIDE.md) · 设计手册见 [DESIGN_GUIDE.md](../DESIGN_GUIDE.md) · 设计资源见 [DESIGN_RESOURCES.md](DESIGN_RESOURCES.md) · 数据/媒体/安全见 [DATA_MEDIA_SECURITY.md](DATA_MEDIA_SECURITY.md) · Rust 全量迁移的进度与未完成清单见 [交接记录](superpowers/HANDOFF.md)

---

## 1. 开发环境配置

### 1.1 工具链与 SDK 基线

| 组件 | 要求与配置来源 |
|---|---|
| **JDK / JVM** | 将 `JAVA_HOME` 指向已安装的 JDK 17。[守护进程配置](../gradle/gradle-daemon-jvm.properties) 固定使用 JDK 17，Java 和 Kotlin 字节码目标均为 17。 |
| **Gradle Wrapper** | 发行版以 [Wrapper 配置](../gradle/wrapper/gradle-wrapper.properties) 的 `distributionUrl` 为准。 |
| **插件与依赖** | Kotlin 使用 `2.4.21`。AGP、Kotlin、KSP 和依赖版本以 [版本目录](../gradle/libs.versions.toml) 为准。Room 处理器仅注册到 `:core:database` 的 `kspTestFixtures`。 |
| **Rust 与原生工具链** | 安装 Rust、Cargo、PowerShell 7 和 [`rustNdk`](../gradle/libs.versions.toml) 指定的 Android NDK。Windows 开发机需要 MSVC x64 链接工具，Linux 需要本机 C/C++ 编译工具。Gradle 调用 `pwsh` 暂存 WASM 插件。 |
| **Android SDK** | 应用使用 `minSdk = 24`、`targetSdk = 36`、`compileSdk` 使用 API 37.1。库约定使用相同的 `minSdk` 和 `compileSdk`。配置见 [app/build.gradle.kts](../app/build.gradle.kts) 和 [Android 库约定插件](../build-logic/src/main/kotlin/RavenAndroidLibraryPlugin.kt)。 |

开发机和构建 Android 模块的 CI 作业需要安装 `platforms;android-37.1` 和 `build-tools;36.0.0`。调用 Android 17 API 时须按运行版本提供兼容路径。`targetSdk = 36` 采用 Android 16 的目标 SDK 行为，仍须在 Android 17 上验证适用于所有应用的变更。[Android 17 SDK 安装指南](https://developer.android.com/about/versions/17/setup-sdk) · [Android 17 全应用行为变更](https://developer.android.com/about/versions/17/behavior-changes-all)

### 1.2 本地初始化步骤

1. **确认 JDK 17 与仓库状态**：
   ```powershell
   .\gradlew.bat --version
   git status
   ```
   确认 `Launcher JVM` 为 17。配置好 SDK 后，用 `.\gradlew.bat :verifyGradleJvm --no-daemon` 验证实际执行构建的 JVM。
2. **创建 `local.properties`（严禁提交至 Git）**：
   在项目根目录 `d:\Raven\local.properties` 写入本机 Android SDK 路径（已加入 `.gitignore`）：
   ```properties
   sdk.dir=D\:/Android/Sdk
   ```
3. **在 PowerShell 会话中注入 SDK 工具路径**（若系统未全局配置 `ANDROID_HOME` / `PATH`）：
   ```powershell
   $env:ANDROID_HOME = "D:\Android\Sdk"
   $env:PATH = "D:\Android\Sdk\platform-tools;D:\Android\Sdk\emulator;D:\Android\Sdk\cmdline-tools\latest\bin;$env:PATH"
   ```
4. **确认 `gradle.properties` 配置原则**：
   仓库内置 `d:\Raven\gradle.properties` 已配置：
   ```properties
   org.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8
   org.gradle.parallel=true
   org.gradle.caching=true
   android.useAndroidX=true
   raven.rustAbis=arm64-v8a,armeabi-v7a,x86_64
   kotlin.code.style=official
   ```
   - **严禁**在项目 `gradle.properties` 中硬编码任何本机代理端口（如 `127.0.0.1:7897`）。如需在命令行临时指定代理，追加：
     ```powershell
     .\gradlew.bat :app:assembleDebug --no-daemon -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7897 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897
     ```
5. **准备原生目标并构建默认 Debug**
   ```powershell
   sdkmanager "platforms;android-37.1" "build-tools;36.0.0" "ndk;28.2.13676358"
   rustup target add wasm32-wasip2 aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
   cargo install cargo-ndk --version 4.1.2 --locked
   .\gradlew.bat :app:assembleDebug --no-daemon
   ```
   NDK 版本以 [`rustNdk`](../gradle/libs.versions.toml) 为准。Gradle 先准备当前主机的 Rust 库和 UniFFI 绑定，再按需要为 Android 合包准备同时导出 JNI 和 UniFFI 的 `libraven_core.so` 和 39 个站点 WASM。默认命令无需 `-Praven.v2=true`。仅构建 ARM64 时可在命令后追加 `"-Praven.rustAbis=arm64-v8a"`，Android Rust 目标只需 `aarch64-linux-android`，仍需 `wasm32-wasip2`。独立站点解析器工具另用 `wasm32-unknown-unknown`。

### 1.3 四大环境与工具链避坑红线

#### 避坑 1：Windows 全局 `kotlin.incremental=false` 背景与加速策略
- **背景**：Windows 上 Kotlin 增量编译器的 `caches-jvm` 文件句柄偶发无法释放，会导致构建报 `"Could not close incremental caches"`。部分开发机在 `%USERPROFILE%\.gradle\gradle.properties` 中全局设置了 `kotlin.incremental=false`。
- **影响**：在该环境下，改动任一模块的 Kotlin 源码会触发**该模块内全量 Kotlin 重编**。
- **应对策略**：
  1. Android 主工程分为 21 个模块，且选用 **Koin `4.2.2`**（零全局 KSP/字节码插桩，仅 `:core:database` 使用 KSP）。
  2. 日常迭代**务必只跑受影响的单模块测试**（例如 `.\gradlew.bat :feature:browse:testDebugUnitTest --no-daemon`），仅在提交前执行全量测试。
  3. 命令行优先附加 `--no-daemon`，避免 Windows 下残留后台 Daemon 锁定 `build/` 目录。

#### 避坑 2：AGP 内置 Kotlin 与工具链兼容性
- Android 模块使用 AGP 内置 Kotlin，严禁应用 `org.jetbrains.kotlin.android` 或 `kotlin-kapt`。纯 JVM 模块应用 `id("org.jetbrains.kotlin.jvm")`（版本由根 `build.gradle.kts` 的 `buildscript` 绑定版本目录 `kotlin-gradle-plugin`）。Kotlin 编译配置使用 `compilerOptions`，JVM 目标保持 17。
- API 37 的最低要求为 Android Studio Panda 3（2025.3.3 Patch 1）及 AGP `9.1.1`。当前版本目录中的 AGP 为 `9.5.3`，要求 Gradle `9.6.0` 或更高并可在 JDK 17 上运行。当前 Wrapper 满足该要求。建议使用支持 AGP 9.5 的 Android Studio，例如 Rabbit 2（2026.2.2 Patch 3）。[Android API 级别兼容矩阵](https://developer.android.com/build/releases/about-agp#api-level-support) · [AGP 9.5 发布说明](https://developer.android.com/build/releases/agp-9-5-0-release-notes)
- Kotlin `2.4.21` 的完整支持范围涵盖 Wrapper 使用的 Gradle `9.6.0`，AGP 上限为 `9.3.1`。当前 AGP `9.5.3` 超出该范围。调整工具链版本时，验证 Kotlin Gradle Plugin、Compose 编译器、序列化插件、KSP 和 Release R8。[Kotlin Gradle 插件兼容矩阵](https://kotlinlang.org/docs/gradle-configure-project.html) · [Kotlin 字节码的 AGP / D8 / R8 要求](https://developer.android.com/build/kotlin-support)

#### 避坑 3：按实际元数据选用最新稳定依赖
1. 核对候选版本和传递依赖的 AAR 最低编译 SDK（含次版本）和最低 AGP 版本、清单 `minSdk`、Kotlin 元数据与 JVM 字节码。候选版本须与 API 37.1 编译平台及当前工具链兼容。需要更高 `minSdk` 或 `targetSdk` 的候选版本应单独评估。
2. Compose 按 BOM 管理，依赖和插件版本集中固定在版本目录。升级 Coil、Media3 或 OkHttp 时，核对传递版本并保留共享 OkHttp 客户端。
3. 变更依赖后，用 Wrapper 验证 AAR 元数据、受影响模块的编译和测试，以及 Release R8。对应的执行入口见 §3。

#### 避坑 4：Pure JVM 模块的 `minSdk = 24` API 边界
`:core:model`、`:core:common`、`:core:site-spi` 虽然以 JVM 17 编译，但会在 Android API 24 设备上运行。因此**禁止在纯 JVM 模块中使用 Android API 26+ 才引入的 JDK API**（如 `java.time.*`、`java.util.Base64`、`java.nio.file.*`）。请复用项目内置跨版本工具：`TimestampParser`（`:core:common`）与 `Base64Codec`（`:core:security`）。

---

## 2. 工程模块地图

[settings.gradle.kts](../settings.gradle.kts) 启用原有 21 个工程模块和原生桥 `:shared:core-bridge`。界面、主题和导航只使用 Android 模块。

### 2.1 模块层级与依赖方向

```mermaid
flowchart TB
    APP[":app<br/>RavenApplication · MainActivity · PlayerActivity · RavenNavHost"]

    subgraph FEATURES["Feature UI 层（互相零依赖，经 Navigator 由 :app 装配；6 个 Feature 模块）"]
        FB[":feature:browse"]
        FL[":feature:library"]
        FP[":feature:player"]
        FR[":feature:reader"]
        FS[":feature:settings"]
        FW[":feature:widget"]
    end

    subgraph SITES["Site Plugin 层（39 个在线站点，以独立解析包分发，由 SiteBootstrap 运行时加载）"]
        SV[":sites:video (13)"]
        SC[":sites:comic (12 = 6 + 6)"]
        SG[":sites:gallery (11)"]
        SA[":sites:audio (1)"]
        SN[":sites:novel (2)"]
    end

    subgraph CORE_ANDROID["Core Android 引擎层"]
        CM[":core:media"]
        CD[":core:designsystem"]
        CDB[":core:database (唯一 KSP)"]
        CN[":core:network"]
        CSEC[":core:security"]
    end

    subgraph CORE_JVM["Pure JVM 契约层（极速单测，零 Android 依赖）"]
        SPI[":core:site-spi"]
        COM[":core:common"]
        MOD[":core:model"]
    end

    APP --> FEATURES & CORE_ANDROID & CORE_JVM
    APP -. "SiteBootstrap 运行时加载解析包（与站点模块源码通过 :core:site-spi 解耦）" .-> SITES
    FB & FL & FP & FR & FW --> CD & CDB & CN & SPI & COM & MOD
    FL & FP & FR --> CM
    FS --> CM & CD & CDB & CN & CSEC & SPI & COM & MOD
    CM --> CDB & CN & SPI & COM & MOD
    CN --> CSEC & SPI & COM & MOD
    CDB & CD --> COM & MOD
    CSEC --> SPI & COM & MOD
    SPI --> COM & MOD
    COM --> MOD
```

Android 平台入口通过 `:core:site-spi` 与站点模块解耦。平台站点基础包由 `SiteBootstrap` 加载，原生桥另有 WASM 插件目录。五个 `:sites:*` 均为 **Pure JVM**；其项目依赖仅含 `:core:model`、`:core:site-spi`、`:core:common`，不直接依赖 `:core:network`，生产 HTTP/Session 实现由 App 边界通过 SPI 注入。

### 2.2 Android 主工程 21 模块清册

> 以下统计只覆盖原 21 模块。源码静态计数为 **4,060 处 JVM `@Test`**（744 个文件）和 **250 处 `androidTest` `@Test`**（88 个文件）（`:app` 167 处、`:core:database` 49 处、`:core:media` 27 处、`:core:security` 6 处、`:feature:widget` 1 处）。运行 `pwsh -File .\scripts\audit-stats.ps1` 可复算当前工作树的注解数量，执行结果以 Gradle 测试报告为准。共有 17 个 Koin 模块（宿主 `allRavenKoinModules` 装配 `10` 个）。

| # | 模块 | 类型 | 包名 / Namespace | Koin 模块 | 核心源码入口文件 | 单模块测试命令 |
|---|---|---|---|---|---|---|
| 1 | `:core:model` | Pure JVM | `com.raven.app.core.model` | — | `SiteModels.kt`, `MediaModels.kt`, `FeedModels.kt`, `PersonalModels.kt`, `RavenRoute.kt`, `SiteException.kt` | `.\gradlew.bat :core:model:test --no-daemon` |
| 2 | `:core:common` | Pure JVM | `com.raven.app.core.common` | — | `AppDispatchers.kt`, `TagDictionary.kt`, `NaturalSortComparator.kt`, `UrlSanitizer.kt`, `TimestampParser.kt` | `.\gradlew.bat :core:common:test --no-daemon` |
| 3 | `:core:site-spi` | Pure JVM | `com.raven.app.core.sitespi` | — | `SitePlugin.kt`、`SiteCapabilities.kt`、`SiteRegistry.kt`、`SiteHttp.kt`、`SiteSessionStore.kt`、`MediaTransportHook.kt`、`ImageUnscrambler.kt` 与跨站通用工具 | `.\gradlew.bat :core:site-spi:test --no-daemon` |
| 4 | `:core:security` | Android Lib | `com.raven.app.core.security` | `coreSecurityModule` | `CoreSecurityModule.kt`, `SessionVault.kt`, `VaultCipher.kt`, `BackupCodec.kt`, `BackupValidator.kt`, `LegacyR34vBackupAdapter.kt` | `.\gradlew.bat :core:security:testDebugUnitTest --no-daemon` |
| 5 | `:core:network` | Android Lib | `com.raven.app.core.network` | `coreNetworkModule` | `CoreNetworkModule.kt`, `RavenOkHttpPool.kt`, `SiteHttpClient.kt`, `HostPacer.kt`, `SiteCookieJar.kt`, `Ipv4FirstDns.kt`, `SystemProxySelector.kt`, `NetworkMonitor.kt`, `RavenImageLoaderFactory.kt` | `.\gradlew.bat :core:network:testDebugUnitTest --no-daemon` |
| 6 | `:core:database` | Android Lib (KSP) | `com.raven.app.core.database` | `coreDatabaseModule` | `CoreDatabaseModule.kt`, `DatabaseCutover.kt`, 测试夹具 `RavenDatabase.kt` (35 表 / Schema v20), `LibraryFtsDao.kt`, `SettingsDataStore.kt`, `entity/*`, `dao/*`, `repository/*` (22 仓储) | `.\gradlew.bat :core:database:testDebugUnitTest --no-daemon` |
| 7 | `:core:designsystem` | Android Lib (Compose) | `com.raven.app.core.designsystem` | — | `theme/RavenTheme.kt`, `RavenColors.kt`, `RavenTypography.kt`, `RavenShapes.kt`, `RavenMotion.kt`, `component/*` | `.\gradlew.bat :core:designsystem:testDebugUnitTest --no-daemon` |
| 8 | `:core:media` | Android Lib | `com.raven.app.core.media` | `coreMediaModule` | `CoreMediaModule.kt`, `playback/PlayerSessionController.kt`, `reader/GalleryPageRepository.kt`, `reader/ReaderBuffer.kt`, `download/DownloadCoordinator.kt`, `storage/StorageRootManager.kt`, `LocalLibraryImporter.kt`, `DuplicateScanner.kt` | `.\gradlew.bat :core:media:testDebugUnitTest --no-daemon` |
| 9 | `:sites:video` | Pure JVM | `com.raven.app.sites.video` | `videoSitesModule` | `VideoSitesModule.kt`, 13 个视频站点插件 | `.\gradlew.bat :sites:video:test --no-daemon` |
| 10 | `:sites:comic` | Pure JVM | `com.raven.app.sites.comic` | `comicSitesModule` | `ComicSitesModule.kt`, `EhSharedEngine.kt`, 12 个漫画插件（普通漫画 6 + 连载漫画 6） | `.\gradlew.bat :sites:comic:test --no-daemon` |
| 11 | `:sites:gallery` | Pure JVM | `com.raven.app.sites.gallery` | `gallerySitesModule` | `GallerySitesModule.kt`, 11 个写真和图集站点插件 | `.\gradlew.bat :sites:gallery:test --no-daemon` |
| 11a | `:sites:novel` | Pure JVM | `com.raven.app.sites.novel` | `novelSitesModule` | `NovelSitesModule.kt`, 2 个轻小说站点插件 | `.\gradlew.bat :sites:novel:test --no-daemon` |
| 12 | `:feature:browse` | Android Lib (Compose) | `com.raven.app.feature.browse` | `browseFeatureModule` | `BrowseFeatureModule.kt`, `BrowseNavigator.kt`, `HomeScreen.kt`, `ExploreScreen.kt`, `SearchScreen.kt`, `SiteFeedScreen.kt`, `SiteDirectoryScreen.kt`, `SiteFunctionsScreen.kt`, `SiteSwitcherSheet.kt` | `.\gradlew.bat :feature:browse:testDebugUnitTest --no-daemon` |
| 13 | `:feature:library` | Android Lib (Compose) | `com.raven.app.feature.library` | `libraryFeatureModule` | `LibraryFeatureModule.kt`, `LibraryNavigator.kt`, `ProfileScreen.kt`, `LibraryHubScreen.kt`, `ShelfDetailScreen.kt`, `FavoritesScreen.kt`, `HistoryScreen.kt`, `ImageFavoritesScreen.kt`, `DownloadsScreen.kt`, `SubscriptionsScreen.kt`, `GlobalInboxScreen.kt`, `LocalLibraryScreen.kt` | `.\gradlew.bat :feature:library:testDebugUnitTest --no-daemon` |
| 14 | `:feature:player` | Android Lib (Compose) | `com.raven.app.feature.player` | `playerFeatureModule` | `PlayerFeatureModule.kt`, `PlayerContracts.kt`, `PlayerViewModel.kt`, `VideoPlayerScreen.kt`, `PlayerControlsOverlay.kt`, `PlayerGestures.kt`, `PlayerSheets.kt`, `PlayerDetailPane.kt` | `.\gradlew.bat :feature:player:testDebugUnitTest --no-daemon` |
| 15 | `:feature:reader` | Android Lib (Compose) | `com.raven.app.feature.reader` | `readerFeatureModule` | `ReaderFeatureModule.kt`, `ReaderNavigator.kt`, `GalleryDetailScreen.kt`, `GalleryDetailViewModel.kt`, `ReaderScreen.kt`, `ReaderViewModel.kt`, `ReaderSheets.kt`, `ReaderTestTags.kt` | `.\gradlew.bat :feature:reader:testDebugUnitTest --no-daemon` |
| 16 | `:feature:settings` | Android Lib (Compose) | `com.raven.app.feature.settings` | `settingsFeatureModule` | `SettingsScreen.kt`, `SiteAccountScreen.kt`, `auth/SiteAuthActivity.kt`, `BackupRestoreScreen.kt`, `StorageMigrationScreen.kt`, `DuplicateScannerScreen.kt`, `RavenUpdater.kt` | `.\gradlew.bat :feature:settings:testDebugUnitTest --no-daemon` |
| 16a | `:feature:widget` | Android Lib (Compose / Glance) | `com.raven.app.feature.widget` | — | `RavenWidgetProvider.kt`, `RavenWidget.kt` | `.\gradlew.bat :feature:widget:testDebugUnitTest --no-daemon` |
| 17 | `:app` | Android App (Compose) | `com.raven.app` | `appModule` (`allRavenKoinModules`) | `RavenApplication.kt`, `AppModule.kt`, `MainActivity.kt`, `PlayerActivity.kt`, `RavenNavHost.kt`, `MainActivityIntentContract.kt` | `.\gradlew.bat :app:testDebugUnitTest --no-daemon` |
| 18 | `:sites:audio` | Pure JVM | `com.raven.app.sites.audio` | `audioSitesModule` | `AudioSitesModule.kt`, `Asmr100SitePlugin.kt` | `.\gradlew.bat :sites:audio:test --no-daemon` |
| 19 | `:tools:site-canary` | Pure JVM CLI | `com.raven.app.tools.sitecanary` | — | `Main.kt`, `CanaryRunner.kt` | `.\gradlew.bat :tools:site-canary:test --no-daemon` |

### 2.3 应用启动装配顺序（`RavenApplication.kt`）

1. [RavenApplication](../app/src/main/kotlin/com/raven/app/RavenApplication.kt) 先校验宿主 JNI 与 SQLite 契约。取得平台库启动租约后，初始化 Koin、WorkManager、应用锁、网络监听和偏好存储。
2. [MainActivityContent](../app/src/main/kotlin/com/raven/app/MainActivityContent.kt) 处理应用锁和原有 Compose 导航。两个变体共用该入口。
3. 应用启动时通过 SiteBootstrap 校验并装配平台站点，页面按原有契约访问站点。
4. DownloadCoordinator 和 WorkManager 负责后台任务。两个变体分别构建统一的 Rust 库，Release 禁止复用 Debug 产物。

---

## 3. 常用命令速查表

> 所有命令默认在 `d:\Raven` 根目录下的 PowerShell 中运行。

### 3.1 测试命令

```powershell
# 1. 运行 Android 主工程 21 模块 JVM 单元测试（9 个 Pure JVM 模块 + 12 个 Android 模块）
.\gradlew.bat :core:model:test :core:common:test :core:site-spi:test :sites:audio:test :sites:video:test :sites:comic:test :sites:gallery:test :sites:novel:test :tools:site-canary:test testDebugUnitTest --no-daemon

# 2. 运行单个 Pure JVM 模块单测（极速，数秒完成）
.\gradlew.bat :core:site-spi:test --no-daemon

# 3. 运行单个 Android 模块单测
.\gradlew.bat :feature:player:testDebugUnitTest --no-daemon

# 4. 运行指定测试类或单个测试方法
.\gradlew.bat :app:testDebugUnitTest --tests "com.raven.app.AppDiGraphTest" --no-daemon
.\gradlew.bat :feature:player:testDebugUnitTest --tests "com.raven.app.feature.player.PlayerViewModelTest.*" --no-daemon

# 5. 源码静态计数（不会执行测试）
(rg -o --no-filename '@Test\b' -g '**/src/test/**/*.kt' . | Measure-Object).Count
(rg -o --no-filename '@Test\b' -g '**/src/androidTest/**/*.kt' . | Measure-Object).Count
```

### 3.2 静态检查与打包

```powershell
# Android Lint 静态检查（主应用）
.\gradlew.bat :app:lintDebug --no-daemon

# 全模块 Lint 检查
.\gradlew.bat lintDebug --no-daemon
# 注意：Lint 门禁禁用了版本可用性提示族（NewerVersionAvailable / AndroidGradlePluginVersion /
# GradleDependency）。这些检查会联网探测上游最新版本，在本仓库「版本目录 + Wrapper 固定版本」
# 的策略下，只要上游一发布新版本 CI 就会变红，因此与 NewerVersionAvailable 同族禁用。

# PowerShell 7：架构红线和文档基线
pwsh -File scripts/check-redlines.ps1
pwsh -File scripts/audit-stats.ps1 -Verify

# R8 keep 规则审计（不构建 APK）
pwsh -File scripts/audit-r8.ps1

# APK / dex 体积闸门：需要已有产物，缺失即失败（不静默跳过）
pwsh -File scripts/audit-apk-size.ps1
pwsh -File scripts/audit-apk-size.ps1 -DexDirectory app/build/intermediates/dex/release/minifyReleaseWithR8

# JVM 单测覆盖率（Kover）：生成各模块 XML/HTML 报告并校验分层行覆盖门槛
# 报告位置：<module>/build/reports/kover/
.\gradlew.bat coverageReport coverageVerify --no-daemon

# 配置缓存仅对安全 JVM 子集启用；Android/R8/设备任务仍可能不兼容，勿全局开启
.\gradlew.bat :core:model:test :core:site-spi:test :sites:audio:test --configuration-cache --no-daemon

# 使用 §1.1 的 JDK 与 SDK 环境及临时空签名目录运行 Detekt 和 R8
$previousSigningHome = $env:RAVEN_SIGNING_HOME
$unsignedSigningDir = New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString()))
try {
    $env:RAVEN_SIGNING_HOME = $unsignedSigningDir.FullName
    .\gradlew.bat :detekt :app:minifyReleaseWithR8 --no-daemon
} finally {
    $env:RAVEN_SIGNING_HOME = $previousSigningHome
    Remove-Item -LiteralPath $unsignedSigningDir.FullName
}

# 构建 Debug APK（输出：app/build/outputs/apk/debug/app-debug.apk）
.\gradlew.bat :app:assembleDebug --no-daemon

# 构建 Release APK（启用 R8 混淆与资源裁剪，强校验外部签名，详见 §6.2 与 docs/SIGNING.md）
.\gradlew.bat :app:validateReleaseSigning :app:assembleRelease --no-daemon
```

**基线维护**

- `:detekt` 使用 CLI 默认的 `light` 模式，报告保存在 `build/reports/detekt/`。`config/detekt/detekt.yml` 关闭了 `complexity` 规则组，保留禁用注释、全局协程和显式垃圾回收检查。项目不按文件或函数行数、圈复杂度、嵌套深度、分支数、参数数量或函数数量拦截提交，构造器和 Compose 组件也遵循这一约定。
- `check-redlines.ps1` 在 `src/main` 检查设计规范、异常处理、空安全、Android 正则兼容性、线程阻塞、HTTP 客户端复用和站点边界。新增违规会使 CI 失败。`config/redlines-baseline.json` 只记录按文件统计的存量规则命中（当前 0 条）。
- Kover 覆盖率按模块设 ratchet 门槛（行覆盖，排除 Android/KSP 生成类，Room `_Impl` 已排除）：当前 ratchet 为 `:core:security` ≥ 82%、`:core:database` ≥ 74%、`:core:common` ≥ 90%、`:core:network` ≥ 73%、`:core:model` ≥ 66%、`:core:site-spi` ≥ 57%、`:core:designsystem` ≥ 49%、`:core:media` ≥ 43%；`:sites:*` ≥ 82%；`:feature:browse` ≥ 33%、`:feature:library` ≥ 31%、`:feature:player` ≥ 45%、`:feature:reader` ≥ 37%、`:feature:settings` ≥ 31%、`:feature:widget` ≥ 11%；`:app` ≥ 40%、`:tools:site-canary` ≥ 72%。最终目标：整体行覆盖 ≥ 55%、`:core:database`/`:core:security`/`:core:network` ≥ 70%、`:feature:*` ≥ 45%、`:app` ≥ 50%。2026-12-09 实测整体行覆盖 **51.28%**（此前 48.96%），缺口主要在 Compose/UI、Robolectric 与 instrumentation 未覆盖行；不得为达标伪造覆盖。当前数值取实测基线向下取整并只升不降；补测后请同步上调 `build-logic/src/main/kotlin/RavenCoveragePlugin.kt` 与本段。仅有 `src/test`/`src/testDebug` 的模块参与校验；Android 模块校验 `debug` 变体，Kotlin/JVM 模块校验 total 报告。
- `audit-apk-size.ps1` 有两种模式：默认模式解析 `app/build/outputs/apk/release/app-release.apk`，按双体积口径与 DEX 预算校验；`-DexDirectory <dir>` 模式只审该目录下的 `classes*.dex` 方法引用余量。硬门禁包括：总 Release APK ≤ 32,000,000 B（含完整未子集化 `harmonyos_sans_sc.ttf` 字体）、非字体载荷（APK 减去 `*.ttf` 压缩体积）≤ 15,500,000 B、总 DEX 压缩体积 ≤ 8,000,000 B、总 DEX `method_ids` ≤ 75,000、主启动 DEX（`classes.dex` 的 `method_ids` ≤ 64,000）以及单 DEX 格式上限（任一 dex 的 `method_ids` ≤ 65,536，文件头损坏同样硬失败）；`classes2.dex` 等次级 DEX 超出 64,000 仅打印黄色 `[WARN]` 提示而不阻断构建（`minSdk 24` 原生支持多 DEX，R8 将按需切分下一个 DEX）。**输入缺失即失败，不静默跳过**——闸门不能因为找不到产物而假装通过。CI 挂载位置：dex 模式在 `ci.yml` 的 `r8-preflight`（每次 PR 触发，用 R8 中间产物），APK 模式在 `release-verify.yml` 的 `:app:assembleRelease` 之后（PR 通道无法产出正式签名包，`:app:validateReleaseSigning` 不允许绕过）。
- `audit-r8.ps1` 校验 Release 仍启用 `isMinifyEnabled`/`isShrinkResources`，并拒绝 `-dontshrink`、`-dontoptimize`、`-dontobfuscate`、通配 `-keep class *` 等会架空 R8 的规则。`libncnn.so`（约 10.5 MB）不再随 APK 分发：仓库副本位于 `deploy/models/engine/libncnn-arm64-v8a.so`，由 `deploy/upload-upscale-models.ps1` 上传到模型通道，客户端首次启用 AI 超分时按 `model_catalog.json` 的 `engines` 条目下载、校验 SHA-256 后 `System.load`；替换该库必须同步更新 `core/media/src/main/assets/raven_sr/model_catalog.json` 与 `deploy/models/manifest.json` 的 `sizeBytes`/`sha256`。Release 变体通过 `abiFilters` 只打包 `arm64-v8a`（32 位 `armeabi-v7a` 与 `x86`/`x86_64` 仅供调试与模拟器；`jniLibs` 里的其余 ABI 文件保留不删）。

### 3.3 真机 / 模拟器安装、冒烟测试与 Logcat 排错

```powershell
# 列出在线设备与模拟器
adb devices -l

# 安装并覆盖 Debug 包（包名 com.raven.app.debug，可与 Release 共存）
adb install -r .\app\build\outputs\apk\debug\app-debug.apk

# 冷启动主页面
adb shell am start -n com.raven.app.debug/com.raven.app.MainActivity

# 运行 app Compose 冒烟与 database 迁移测试（注解静态计数见 §2.2）
.\gradlew.bat :app:connectedDebugAndroidTest :core:database:connectedDebugAndroidTest :core:media:connectedDebugAndroidTest --no-daemon

# 只看 Raven Debug 进程实时日志（最推荐）
$pidRaven = (adb shell pidof com.raven.app.debug).Trim()
adb logcat --pid=$pidRaven -v time

# 按关键 Tag 过滤崩溃与核心子系统日志
adb logcat -v time AndroidRuntime:E RavenApplication:D PlayerSession:D DownloadCoord:D SiteAuth:D *:S

# 清空日志缓冲并导出最近崩溃栈
adb logcat -c
adb logcat -d -b crash
```

### 3.4 Compose 编译器稳定性报告

设置 `-Praven.composeMetrics=true` 后，`:app` 和应用 `raven.compose.library` 的模块会把报告写入各自的 `build/reports/compose-compiler/stability/`，把指标写入 `build/reports/compose-compiler/metrics/`。日常编译默认关闭导出。

```powershell
.\gradlew.bat :app:compileDebugKotlin :feature:browse:compileDebugKotlin :feature:library:compileDebugKotlin :feature:player:compileDebugKotlin '-Praven.composeMetrics=true' --no-daemon
```

在 `*-classes.txt` 中检查状态字段的稳定性，在 `*-composables.txt` 中检查可组合函数参数和 `skippable` 标记。审核 `HomeMasonry` 和下载页时，核对 `HomeUiState`、`DownloadsUiState` 与 `DownloadSection` 的集合是否始终通过替换快照更新。`PlayerControlsOverlay` 的 `PlayerUiState` 已声明 `@Immutable`，仍需检查集合的生产方以及 `Bitmap` 等其他参数的报告。只有在整个对象满足稳定性约定时才添加具体类型到 `compose_stability.conf`。

### 3.5 Compose 截图回归

Roborazzi 在 JVM 上使用 Robolectric API 34 原生绘制，覆盖首页瀑布流、鸦巢、播放器控件和阅读器的 360、600、840、1200dp 宽度，以及 360dp 下的 200% 字体场景。测试使用固定的作品、播放进度和生成的阅读页位图，无需站点连接或模拟器。首次运行时 Gradle 和 Robolectric 会解析测试依赖。

在与 CI 一致的 Ubuntu 24.04 / JDK 17 环境运行以下命令。仅在有意更新界面基线时运行录制任务，检查各模块 `src/test/snapshots/debug/` 中的 PNG 后提交。

```bash
./gradlew recordRoborazziDebug --no-daemon --max-workers=2
./gradlew verifyRoborazziDebug --no-daemon --max-workers=2
```

Windows PowerShell 下可用 `.\gradlew.bat` 运行相同任务。原生绘制可能受宿主系统和字体影响，CI 基线统一以 Ubuntu 渲染为准。验证失败时在各模块的 `build/reports/roborazzi/` 和 `build/outputs/roborazzi/` 查看报告与对比图。

### 3.6 本地一键门禁与 GitHub CI 分层触发

日常提交前优先运行本地门禁脚本 `scripts/local-gate.ps1`（同时兼容 Windows PowerShell 5.1 与 PowerShell 7 `pwsh`；若未配置 `ANDROID_HOME`，会自动读取根目录 `local.properties` 的 `sdk.dir` 注入当前进程）：

```powershell
# 1. push 前快检（默认）：audit-stats -Verify -> check-redlines -> detekt
powershell -ExecutionPolicy Bypass -File .\scripts\local-gate.ps1 -Mode Quick

# 2. push 前快检 + 纯 JVM 核心与站点单测
.\scripts\local-gate.ps1 -Mode Quick -IncludeUnitTests

# 3. 完整本地门禁：Quick + 全部 21 模块 JVM 单测（含 :sites:audio:test）+ lintDebug + :app:assembleDebug
.\scripts\local-gate.ps1 -Mode Full

# 4. 发版前本地预检：Full + verifyRoborazziDebug + 临时隔离 RAVEN_SIGNING_HOME 的无签名 R8 预检
.\scripts\local-gate.ps1 -Mode Release

# 5. 单独校验 / 录制 Roborazzi 截图基线
.\scripts\local-gate.ps1 -Mode Screenshots
.\scripts\local-gate.ps1 -Mode Screenshots -RecordScreenshots
```

[开发 CI](../.github/workflows/ci.yml) 根据事件和变更路径选择任务。Ubuntu 上的 JVM、Lint 和截图任务使用 ARM64 Debug 参数，设备任务使用各自的目标 ABI。构建 Debug 的任务安装 NDK、`cargo-ndk`、对应 Android Rust 目标及 `wasm32-wasip2`。这些 Debug 任务将 Cargo 并行度设为 2，并关闭 Rust 开发配置的调试信息。Windows 手动任务见[多平台构建说明](v2/README.md)。正式包的签名与发布流程保持独立。

| CI Job | 触发时机 | 覆盖范围 |
|---|---|---|
| `static-gates` | 每次 `push` / `pull_request` / `schedule` / `workflow_dispatch` | `audit-stats.ps1 -Verify`、Detekt 基线、`check-redlines.ps1`、`audit-r8.ps1` |
| `verify` | 每次 `push` / `pull_request` / `schedule` / `workflow_dispatch` | 验证 Wrapper 启动器与构建 JVM 均为 JDK 17，运行 21 模块 JVM 单测、Kover 覆盖率门槛、安全任务配置缓存校验与 `site-canary` 告警脚本单测 |
| `lint-and-build` | 每次 `push` / `pull_request` / `schedule` / `workflow_dispatch` | 并行运行全模块 `lintDebug`、`:app:assembleDebug` 与各模块 `androidTest` Kotlin 编译 |
| `screenshot-verify` | Push / PR 命中应用源码、设计系统、功能模块或相关构建配置（diff 失败时兜底），或每日夜间 `schedule`、手动 `workflow_dispatch`（`run_screenshots`，默认 `true`） | Ubuntu 24.04 下 `verifyRoborazziDebug` 截图回归 |
| `r8-preflight` | 混淆规则、构建配置、生产 Kotlin、Rust、CI action 或 Manifest 等路径变更（diff 失败时兜底），或每日夜间 `schedule`、手动 `workflow_dispatch`（`run_r8`，默认 `true`） | 无模拟器单次调用运行空签名 `:app:minifyReleaseWithR8` 与 `:app:lintRelease`（复用 Release 编译产物），验证正式版 R8 混淆与裁剪规则；并对 R8 产物执行 dex `method_ids` 闸门（`audit-apk-size.ps1 -DexDirectory`，主 DEX ≤ 64,000 与单 DEX ≤ 65,536 硬失败，次级 DEX 超 64,000 仅 `[WARN]`） |
| `r8-device-smoke` | 仅每日夜间 `schedule` 或手动 `workflow_dispatch`（`run_r8_smoke`，默认 `true`），不阻塞日常 `push` | 构建 `-Praven.r8Smoke=true` Debug 混淆包并在 Android 14 模拟器执行 `RavenR8SmokeInstrumentation`。此变体关闭调试标志，离线复验须先在隔离模拟器的普通 Debug 沙箱预置[固定摘要](../app/site-base.sha256)匹配的只读站点 DEX，再覆盖安装混淆包。预置方法见[兼容测试脚本](../scripts/ci-device-suite.ps1)的 `compatibility` 分支 |
| `device-pr-gate` | PR / push 且 `device_sensitive` 路径变更 | API 34（`-gpu software`）运行 `navigation`（`RavenSmokeAndroidTest` 与 `:core:database` 全套测试，含 `RavenDatabaseMigrationTest`）、`security` 与 `media` 仪器测试门禁 |
| `device-tests` | 仅每日夜间 `schedule` 或手动 `workflow_dispatch`（`run_device_tests`，默认 `true`），不阻塞日常 `push` | API 34（`-gpu software`）分别运行导航与 Room、运行时与媒体、安全用例；API 27（`x86` Rust ABI）与 API 36（`x86_64` Rust ABI）使用 Debug APK 验证系统验签路径与离线图库导入 |

Release APK 双体积闸门（总包 ≤ 32,000,000 B 含完整字体、非字体载荷 ≤ 15,500,000 B）、总 DEX 压缩体积闸门（≤ 8,000,000 B）与 DEX `method_ids` 闸门（总量 ≤ 75,000、主启动 `classes.dex` ≤ 64,000，单 DEX 格式上限 65,536）挂在 `.github/workflows/release-verify.yml` 的 `:app:assembleRelease` 之后：该工作流是唯一产出正式签名 APK 的通道，PR 通道只跑 dex 闸门（次级 DEX 超 64,000 仅打印 `[WARN]`，不阻断构建）。

---

## 4. 代码红线与评审清单（PR Checklist）

合入任何提交前，作者与评审者必须逐项核对以下 **8 条架构与运行时红线**：

| # | 红线规则 | 正确做法 / 验证方式 |
|---|---|---|
| 1 | **严禁全局可变站点状态（无 `SiteRegistry.current`）** | `SiteRegistry` 严格不可变；所有 Model、数据库记录、DAO、ViewModel、Route 均显式传递 `SiteId`。 |
| 2 | **严禁 `:sites:*` 之外出现跨模块 `when (siteId)`** | 站点差异通过 `SiteDescriptor` 与 SPI 能力接口暴露。各站点协议实现放在所属插件模块，跨站通用工具放在 `:core:site-spi`。 |
| 3 | **严禁 `Thread.sleep` 与每请求重建 `OkHttpClient`** | 限速必须在 `suspend` 层通过 `HostPacer`（`Mutex + delay`）执行；禁止在 OkHttp `Interceptor` 阻塞线程或调用 `OkHttpClient.newBuilder().build()`，统一注入 `:core:network` 的命名客户端（`signedSite` / `externalApi` / `externalDownload` / `page` / `api` / `image` / `media` / `lan` / `probe`）。 |
| 4 | **严禁硬编码 `Color(0x...)` 或私造主题分支** | `:feature:*` 与 `:app` 必须消费 `LocalRavenColors.current` / `RavenTheme.colors` / `MaterialTheme.colorScheme`；绝不允许引入旧版 R34V 粉红 `#FF8DB4`（由 `RavenDesignTokensTest` 守护）。 |
| 5 | **严禁套娃 `AlertDialog` 与 `revision++` 强刷** | 复杂筛选/设置/表单一律使用单屏 `RavenBottomSheet` 或独立子路由 + `RavenGroupedSection`；所有界面通过 Rust SQLite / DataStore `Flow` -> `StateFlow<UiState>` 响应式驱动。 |
| 6 | **Android ART ICU `PatternNative` 正则 `}` / `]` 必须显式转义** | 详见下方 **§4.1** 专题警示（真实线上坑位，提交 `8d4a7b3`）。 |
| 7 | **视频自动播放绝不自动全屏** | 详见下方 **§4.2** 专题规则（提交 `2210c8d`）。 |
| 8 | **凭据零明文降级、零外泄** | 所有站点登录态统一由 `SessionVault`（AndroidKeyStore AES-256-GCM）加密；严禁向媒体 CDN 或更新服务器附加 Cookie / Bearer Token；严禁将 Cookie / Token / 密钥写入备份。 |

### 4.1 必读警示：Android ART ICU `PatternNative` 正则转义规则

> **血泪教训（Commit `8d4a7b3`）**：桌面 HotSpot JVM 的 `java.util.regex.Pattern` 容忍正则中未转义的字面量右花括号 `}` 和右方括号 `]`，因此 **纯 JVM 单元测试会全部绿灯通过**；但一旦部署到 Android 真机/模拟器，ART 底层调用 **ICU `PatternNative`** 引擎，编译时会立即抛出 `java.util.regex.PatternSyntaxException` 导致页面崩溃！

下面的例子来自 `:core:site-spi` 的 `JsExtractor.kt`、`:sites:video` 的 `RouPngProtocol.kt` 和 `:sites:gallery` 的 `WordPressPhotoEngine.kt`。

```kotlin
// ❌ 错误：JVM 单测能过，Android ART ICU 直接抛 PatternSyntaxException
private val badArrayRegex = Regex(""""images"\s*:\s*\[(.*?)]""")
private val badObjRegex   = Regex("""\{d:"([^"]+)",k:(\d+)}""")

// ✅ 正确：所有表示字面量的 { } [ ] 一律显式加反斜杠转义 \{ \} \[ \]
private val goodArrayRegex = Regex(""""images"\s*:\s*\[(.*?)\]""")
private val goodObjRegex   = Regex("""\{d:"([^"]+)",k:(\d+)\}""")
```

**提交前自检命令**：
```powershell
# 扫描新增或修改的 Regex(...) 中是否遗漏转义右括号 } 或 ]（量词 {m,n} 与字符类 [...] 除外）
rg -n 'Regex\(' core/ sites/ feature/ app/
```

### 4.2 必读规则：视频自动播放不自动全屏（Commit `2210c8d`）

- 全局设置 `auto_fullscreen`（`SettingsDataStore`）与分站 `PlaybackPreferences.autoFullscreen` 默认值均为 **`false`**。
- 在 `PlayerViewModel.kt`（L909–L930）中，自动全屏条件**强约束 `!target.autoplay`**：
  ```kotlin
  // 即使全局与单站均开启 autoFullscreen = true，只要是 autoplay = true 进入播放，也绝不自动跳全屏
  if (!target.autoplay &&
      engine.isInitialized &&
      engine.isPlaying &&
      engine.videoWidth > 0 &&
      engine.videoHeight > 0 &&
      !local.isFullscreen &&
      local.autoFullscreenTriggeredForKey != target.compositeKey &&
      effectivePlaybackPrefs.value.autoFullscreen
  ) {
      // 仅在手动点击播放时单次触发，按视频实际宽高比决定横/竖屏全屏
      _sideEffects.tryEmit(
          PlayerSideEffect.RequestAutoFullscreen(
              landscape = engine.videoWidth >= engine.videoHeight,
          ),
      )
  }
  ```
- 修改播放器或设置项时，务必保持 `PlayerViewModelTest` 与 `SettingsViewModelTest` 中关于默认关闭及“自动播放不自动全屏”的断言全部通过。

---

## 5. 标准操作手册（SOP）：新增页面或新增 Feature 模块

### 5.1 为现有 Feature 新增一个页面（7 步标准流）

假设在 `:feature:library` 中新增一个「片单统计页 `LibraryStats`」：

#### Step 1：在 `:core:model` 定义 Type-Safe 路由
编辑 `core/model/src/main/kotlin/com/raven/app/core/model/RavenRoute.kt`：
```kotlin
@Serializable
data class LibraryStats(
    val siteId: String? = null, // 显式传 SiteId.value，严禁读全局状态
) : RavenRoute
```
> 同步在 `app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt` 的 `allCurrentRavenRoutesRoundTripThroughSerializationAndIntentContract` 中补充新路由的 JSON 往返测试（当前 `RavenRoute.kt` 共声明 36 个路由类型、App 注册 34 个目的地）。

#### Step 2：编写响应式 ViewModel 与不可变 UiState
在目标 Feature 模块内新建 `LibraryStatsViewModel.kt`（不依赖 Android `Context`/`Activity`）：
```kotlin
data class LibraryStatsUiState(
    val isLoading: Boolean = true,
    val totalCount: Int = 0,
    val errorMessage: String? = null,
)

class LibraryStatsViewModel(
    private val route: RavenRoute.LibraryStats,
    private val historyRepository: HistoryRepository,
    private val dispatchers: AppDispatchers,
) : ViewModel() {
    val uiState: StateFlow<LibraryStatsUiState> = historyRepository
        .observeRecentWatches(limit = 200)
        .map { list -> LibraryStatsUiState(isLoading = false, totalCount = list.size) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryStatsUiState())
}
```

#### Step 3：编写无状态 Screen + Koin 入口 Screen
遵循“**外层注入 ViewModel，内层纯状态 Content**”模式，使用 `:core:designsystem` 组件并标注稳定 `testTag`：
```kotlin
@Composable
fun LibraryStatsScreen(
    route: RavenRoute.LibraryStats,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: LibraryStatsViewModel = koinViewModel(parameters = { parametersOf(route) }),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LibraryStatsScreenContent(
        uiState = uiState,
        onBack = navigator::navigateBack,
        modifier = modifier,
    )
}

@Composable
fun LibraryStatsScreenContent(
    uiState: LibraryStatsUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LocalRavenColors.current.canvas)
            .testTag("library_stats_screen"),
    ) {
        RavenTopBar(
            title = "资料库统计",
            navigationIcon = { /* IconButton(onClick = onBack) */ },
        )
        // 使用 RavenGroupedSection / RavenEmptyState / RavenLoadingSkeleton 等标准组件
    }
}
```

#### Step 4：扩展对应 Feature 的 Navigator 接口
编辑 `feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryNavigator.kt`：
```kotlin
interface LibraryNavigator {
    // ... 现有方法
    fun openLibraryStats(siteId: SiteId? = null)
}
```

#### Step 5：在对应 `*FeatureModule.kt` 注册 Koin `viewModel`
编辑 `feature/library/src/main/kotlin/com/raven/app/feature/library/LibraryFeatureModule.kt`：
```kotlin
viewModel { params ->
    LibraryStatsViewModel(
        route = params.get<RavenRoute.LibraryStats>(),
        historyRepository = get(),
        dispatchers = get(),
    )
}
```

#### Step 6：在 `:app` 的 `RavenNavHost.kt` 接线路由与 Navigator
编辑 `app/src/main/kotlin/com/raven/app/RavenNavHost.kt`：
1. 在 `libraryNavigator` 匿名对象中实现 `openLibraryStats`：
   ```kotlin
   override fun openLibraryStats(siteId: SiteId?) {
       navController.navigate(RavenRoute.LibraryStats(siteId = siteId?.value)) {
           launchSingleTop = true
       }
   }
   ```
2. 在 `NavHost { ... }` 中注册目标页：
   ```kotlin
   composable<RavenRoute.LibraryStats> { backStackEntry ->
       val route = backStackEntry.toRoute<RavenRoute.LibraryStats>()
       LibraryStatsScreen(route = route, navigator = libraryNavigator)
   }
   ```
   > 若该路由不是 5 个顶级入口之一，`RavenAppShell` 会自动设置 `showNavigation = false` 隐藏底部/侧边导航栏。

#### Step 7：补齐纯 JVM 单元测试与 DI 校验
- 在 `feature/library/src/test/...` 使用 `JUnit4` + `kotlinx-coroutines-test` + `Turbine` 验证 `LibraryStatsViewModel` 状态流转。
- 运行单测并验证全应用 DI 装配：
  ```powershell
  .\gradlew.bat :feature:library:testDebugUnitTest :app:testDebugUnitTest --no-daemon
  ```

### 5.2 新增独立 `:feature:<name>` 模块的额外 4 步

若需求足够独立、需要新增第 7 个 Feature 模块（现有 6 个）：
1. 在 `settings.gradle.kts` 的 `include(...)` 追加 `":feature:<name>"`。
2. 参照 [feature/browse/build.gradle.kts](../feature/browse/build.gradle.kts) 配置模块。
   - 应用 `raven.compose.library` 约定插件，从 Android 库约定继承 SDK 与 JVM 目标。按需应用 `raven.screenshots`。
   - 设置 `namespace = "com.raven.app.feature.<name>"`。
   - 项目依赖仅限 `:core:*` 模块。
3. 在 `app/build.gradle.kts` 添加 `implementation(project(":feature:<name>"))`，并在 `app/src/main/kotlin/com/raven/app/AppModule.kt` 的 `allRavenKoinModules` 中注册 `<name>FeatureModule`。
4. 更新 `app/src/test/kotlin/com/raven/app/AppDiGraphTest.kt` 中的模块数断言（当前为 `10`）并跑通全量测试。

---

## 6. Git 提交规范与 Release 签名安全须知

### 6.1 Git 提交规范

本仓库采用 **Conventional Commits**，保持单次提交职责单一、测试通过后再提交：

```text
<type>(<scope>): <concise imperative summary>
```

| Type | 适用场景 | 仓库真实示例 |
|---|---|---|
| `feat` | 新功能、新模块或新站点接入 | `feat(app): integrate Raven application shell, icons, navigation, and tests` |
| `fix` | Bug 修复、兼容性修复 | `fix(regex): escape literal braces and brackets for Android ICU PatternNative` |
| `docs` | 文档新增与维护 | `docs: add comprehensive developer handoff and maintenance guides` |
| `refactor` | 不改变行为的结构重构 | `refactor(media): extract shared cache eviction helper` |
| `test` | 补充或修复自动化测试 | `test(player): add auto-fullscreen regression tests` |
| `chore` | 构建脚本、脚手架、依赖维护 | `chore(foundation): initialize 17-module Raven scaffold, core contracts, and architecture spec` |

### 6.2 Release 混淆与签名安全须知

- **R8 混淆与资源裁剪**：`app/build.gradle.kts` 的 `release` buildType 已开启 `isMinifyEnabled = true` 与 `isShrinkResources = true`，并使用 `app/proguard-rules.pro` 保护 `kotlinx.serialization`（`com.raven.app.core.model.**`、`Companion`、`KSerializer`）及 Koin `ViewModel` 构造函数。新增反射或序列化边界类时，务必检查是否需要补充 keep 规则并在 Release 包上实测。
- **签名密钥严禁入库**：
  - `.gitignore` 已明确忽略 `local.properties`、`*.keystore`、`*.jks`、`signing.properties`。
  - 正式发布密钥库（`raven-release.jks`）与 `signing.properties` 必须存放在仓库目录外部的单一配置目录（`RAVEN_SIGNING_HOME`，默认 `%USERPROFILE%\.raven\signing\` / `~/.raven/signing/`），**绝不可**写入 `gradle.properties`、`app/build.gradle.kts` 或任何已跟踪文件。
- **保持签名证书一致性（双重防线）**：
  - 构建期：`app/build.gradle.kts` 已将 `:app:validateReleaseSigning` 强绑定到 `assembleRelease` / `bundleRelease` / `packageRelease`，强制核对外部密钥与根目录 `release.properties` 中锁定的 `releaseCertificate` SHA-256 一致。
  - 运行期：应用内更新器 `RavenUpdater`（位于 `:feature:settings`）通过 `AndroidApkSignatureVerifier` 与 `BuildConfig.RELEASE_CERT_SHA256` 强校验待安装 APK 的包名、非降级版本号及签名摘要。
  - 完整配置模板、密钥备份清单、CI Secrets 注入与 `apksigner` 验签命令请参阅 **[SIGNING.md](SIGNING.md)** 及 **[AGENTS.md](../AGENTS.md)**。
