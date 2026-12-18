# Raven Architecture & Engineering Blueprint (`ARCHITECTURE.md`)

> **Project**: Raven (`渡鸦`) · **Application ID**: `com.raven.app` (Debug: `com.raven.app.debug`)  
> **Architecture Baseline**: Clean Multi-Module Kotlin / Jetpack Compose Android Native Application  
> **Status**: Foundation Locked (Phase 2) — Single Source of Truth for all parallel builders

---

## 1. Branding, Identity & Toolchain

### 1.1 Application Identity & Launcher Assets
| Item | Release | Debug | Source / Notes |
|---|---|---|---|
| **English Name** | `Raven` | `Raven Debug` | `app/src/main/res/values/strings.xml` / `app/src/debug/res/values/strings.xml` |
| **Chinese Name** | `渡鸦` | `渡鸦 开发版` | `app/src/main/res/values-zh/strings.xml` / `app/src/debug/res/values-zh/strings.xml` |
| **Application ID** | `com.raven.app` | `com.raven.app.debug` | `app/build.gradle.kts` (`applicationIdSuffix = ".debug"`) |
| **Current Version** | `release.properties` (`versionName` / `versionCode`) | Same base version + `-debug` suffix | `release.properties` is the sole version metadata source |
| **Launcher Icon** | Adaptive Icon (API 26+) + legacy mipmaps | Same | **02 绯红疾翼** (`docs/icon-concepts/02-crimson-wing-android/`): `adaptive-background.svg`, `adaptive-foreground.svg`, `adaptive-monochrome.svg` |

**Adaptive Icon Specification** (from `docs/icon-concepts/02-crimson-wing-android/source/`):
- **Background layer**: Solid Dark Obsidian `#09090B` (`108dp × 108dp`, `viewport 1254×1254`).
- **Foreground layer**: Stylized winged raven silhouette in Raven Crimson `#FF4D58` (`108dp × 108dp`, `viewport 1254×1254`, aligned inside Android Adaptive Icon safe zone).
- **Monochrome layer**: Matching pure white `#FFFFFF` silhouette (`108dp × 108dp`, `viewport 1254×1254`) for Android 13+ themed icons.

### 1.2 Toolchain Sources & SDK Baseline

The app compiles against Android API 37.1 and uses `targetSdk = 36` and `minSdk = 24`. The shared Android library convention compiles against the same SDK and supports the same minimum API. Guard Android 17 API calls at runtime to preserve API 24 support. The app follows Android 16 target SDK behavior and is subject to Android 17 changes that apply to all apps. [Android 17 SDK setup](https://developer.android.com/about/versions/17/setup-sdk) · [Android 17 behavior changes for all apps](https://developer.android.com/about/versions/17/behavior-changes-all)

The version catalog pins Kotlin `2.4.21` and supplies the plugin and dependency versions. The Wrapper properties define the Gradle distribution. The app build script and Android library convention define the SDK values. [Version catalog](../gradle/libs.versions.toml) · [Wrapper properties](../gradle/wrapper/gradle-wrapper.properties) · [App build script](../app/build.gradle.kts) · [Android library convention](../build-logic/src/main/kotlin/RavenAndroidLibraryPlugin.kt)

| Layer | Engineering contract |
|---|---|
| **Android build** | Use AGP built-in Kotlin with the catalog-backed Kotlin classpath. Keep `org.jetbrains.kotlin.android` and `kotlin-kapt` out of Android modules. Use JDK 17 and Java/Kotlin JVM target 17. |
| **SDK tooling** | Install `platforms;android-37.1` for the approved compile baseline. Choose an Android Studio release that supports the catalog’s AGP. Build Tools `36.0.0` is the AGP 9.5 minimum and default. See [AGP 9.5 compatibility](https://developer.android.com/build/releases/agp-9-5-0-release-notes). |
| **Persistence & DI** | Apply KSP only in `:core:database` for Room. Koin handles dependency injection without global code generation. |
| **Dependencies** | Select the latest stable versions compatible with the approved SDK baseline and the resolved toolchain. Check AAR and Kotlin metadata, BOM alignment, and transitive dependencies before changing catalog pins. Preserve the shared OkHttp pool across network, Coil, and Media3. |
| **Runtime compatibility** | Keep code packaged from pure JVM modules compatible with API 24, including Java API availability. |

See the [onboarding compatibility checks](ONBOARDING.md#13-四大环境与工具链避坑红线) for the supported tooling ranges and project verification commands.

> **Local Environment Note**: `local.properties` sets `sdk.dir=D\:/Android/Sdk` and is git-ignored. `gradle.properties` enables parallel + build caching with `-Xmx4g` and **never** hardcodes localhost proxy ports.

---

## 2. 21-Module Architecture, Dependency Graph & Ownership

> Raven consists of **21 included Gradle subprojects** in `settings.gradle.kts` (`:app`, 8 `:core:*`, 5 `:sites:*`, 6 `:feature:*`, `:tools:site-canary`) plus the **`build-logic`** convention-plugin build (`includeBuild("build-logic")`), hosting **41 separately delivered site plugins** (`SiteId.ALL_LIVE`).

### 2.1 Module Dependency DAG

```mermaid
flowchart TD
    app[":app<br/>Shell, Koin Root, NavHost, PiP & Auth Activities"]
    canary[":tools:site-canary<br/>CLI Site Health Probe · Pure JVM (not in APK)"]

    fb[":feature:browse"]
    fl[":feature:library"]
    fp[":feature:player"]
    fr[":feature:reader"]
    fs[":feature:settings"]
    fw[":feature:widget<br/>Glance Home-Screen Widget"]

    sv[":sites:video<br/>14 Video Plugins (12 Video + 2 Anime) · Pure JVM"]
    sc[":sites:comic<br/>12 Comic Plugins (6 + 6 Serial) · Pure JVM"]
    sg[":sites:gallery<br/>12 Photo Plugins · Pure JVM"]
    sn[":sites:novel<br/>2 Novel Plugins · Pure JVM"]
    sa[":sites:audio<br/>1 Audio/ASMR Plugin (asmr100) · Pure JVM"]

    cm[":core:media<br/>Media3, Audio, Reader Cache, Downloads, Storage"]
    cd[":core:designsystem<br/>Obsidian HIG Cinema Theme & Components"]
    cdb[":core:database<br/>Room DB v20 (35 Tables) + DataStore"]
    cn[":core:network<br/>OkHttp Pool, HostPacer, Cookies, Coil3"]
    csec[":core:security<br/>SessionVault, PrivacyLock, BackupCodec"]

    spi[":core:site-spi<br/>Pure JVM SPI, SiteRegistry, SitePacingPolicy, SiteKit"]
    com[":core:common<br/>Pure JVM Utils, TagDictionary"]
    mod[":core:model<br/>Pure JVM Domain Models & Exceptions"]

    app --> fb & fl & fp & fr & fs & fw
    app -.->|verified DEX · SiteBootstrap runtime load| base["Pinned site base on VPS"]
    canary -->|builds| base
    app --> cm & cd & cdb & cn & csec & spi & com & mod

    canary --> sv & sc & sg & sa & sn & spi & com & mod

    fb & fw --> cd & cdb & cn & spi & com & mod
    fl --> cm & cd & cdb & cn & spi & com & mod
    fp --> cm & cd & cdb & cn & spi & com & mod
    fr --> cm & cd & cdb & cn & spi & com & mod
    fs --> cm & cd & cdb & cn & csec & spi & com & mod

    sv & sc & sg & sa & sn --> spi & com & mod
    cm --> cdb & cn & spi & com & mod
    cn --> csec & spi & com & mod
    cdb --> com & mod
    cd --> com & mod
    csec --> spi & com & mod
    spi --> com & mod
    com --> mod
```

All five `:sites:*` modules (`:sites:video`, `:sites:comic`, `:sites:gallery`, `:sites:audio`, `:sites:novel`) are **Pure JVM** modules. Their Gradle project dependencies are limited to `:core:model`, `:core:site-spi`, and `:core:common`; they do **not** depend on `:core:network`. Production HTTP/session implementations are injected through SPI interfaces at the app boundary.

### 2.2 Module Catalog & Parallel Builder Ownership Rules

| # | Module | Type | Package / Namespace | Responsibility | Ownership & Mutation Boundary |
|---|---|---|---|---|---|
| 1 | `:core:model` | Pure JVM | `com.raven.app.core.model` | All `@Serializable` domain, feed, personal, backup models, `SiteCapability` (incl. `LISTING_TAGS`, `SERVER_EXCLUDE_TAGS`), `RavenRoute` (36 serializable types), `SiteException` | **LOCKED by Foundation Lead** — additive changes only with coordinator approval |
| 2 | `:core:common` | Pure JVM | `com.raven.app.core.common` | `AppDispatchers`, `NaturalSortComparator`, `UrlSanitizer`, `TagDictionary`, `TimestampParser`, `PageSelectionParser` | **LOCKED by Foundation Lead** |
| 3 | `:core:site-spi` | Pure JVM | `com.raven.app.core.sitespi` | Composable `SitePlugin` SPI, `SitePacingPolicy`, `HttpClientAdapter`, `SiteRegistry` with immutable catalog snapshots, pure-Kotlin `SiteKit` utilities | **LOCKED by Foundation Lead** |
| 4 | `:core:security` | Android Lib | `com.raven.app.core.security` | `SessionVault`, `PrivacyLockStore`, `WebDavCredentialStore`, `LanSyncCrypto`, `BackupCodec` (`RVNBK02` export and legacy restore) | Core Infra Builder |
| 5 | `:core:network` | Android Lib | `com.raven.app.core.network` | Shared `RavenOkHttpPool` (8 primary clients: `page`/`api`/`image`/`media`/`probe`/`lan` + isolated `externalApi`/`externalDownload`), coroutine `HostPacer` (driven by `SitePacingPolicy`), `Ipv4FirstDns`, `SystemProxySelector`, `MediaRedirectCache`, encrypted `SiteCookieJar`, `SiteHttpClient`, single Coil3 `ImageLoader` | Core Infra Builder |
| 6 | `:core:database` | Android Lib + KSP + Room | `com.raven.app.core.database` | `RavenDatabase`, 35 Room entities (schema v20), FTS4 library index, 22 repositories, `PrivateLibraryAccess`, and `SettingsDataStore` with incognito write guards | Core Infra Builder |
| 7 | `:core:designsystem` | Android Lib + Compose | `com.raven.app.core.designsystem` | Raven Obsidian × Apple HIG × Netflix Cinema tokens (incl. AA `CrimsonFill`/`ErrorFill`/`InkTertiary`), V2 adaptive shell (`>= 1200dp` permanent Drawer + incognito `consumeWindowInsets`), `LocalSafeCoverMode` (Boss Key), `RavenFloatingToolbar`, `Modifier.ravenDragMultiSelect`, `extractAmbientCoverColor`, sheets & HUD | Design System Builder |
| 8 | `:core:media` | Android Lib | `com.raven.app.core.media` | Media3 `PlayerSessionController`, `AudioPlaybackController`, `LanCastManager`, `StreamSelection`, 4-tier caches, `UnwrappingMediaDataSource`, `GalleryPageRepository` (with in-memory incognito cache), `ImageUnscrambler` rendering, `DownloadCoordinator`, `OfflineAutoCleanup` (`pinnedKeep` + `sourceRoot` + series retention), `StorageRootManager`, `LocalLibraryImporter`, `DuplicateScanner` | Media & Download Builder |
| 9 | `:sites:video` | Pure JVM | `com.raven.app.sites.video` | 14 video plugins (12 video + 2 anime/serial) with JVM fixture tests | Video Sites Builder |
| 10 | `:sites:comic` | Pure JVM | `com.raven.app.sites.comic` | 12 comic plugins: 6 standard (`ehentai`, `exhentai`, `nhentai`, `hitomi`, `wnacg`, `jmcomic`) + 6 serial (`mangacopy`, `relamanhua`, `manwa2`, `baozimh`, `hipmh`, `guazimanhua`) + JVM fixture tests | Comic Sites Builder |
| 11 | `:sites:gallery` | Pure JVM | `com.raven.app.sites.gallery` | 12 photo and gallery plugins, shared `WordPressPhotoEngine`, and JVM fixture tests | Photo/Gallery Sites Builder |
| 12 | `:sites:audio` | Pure JVM | `com.raven.app.sites.audio` | 1 audio/ASMR plugin: `asmr100` (`MediaKind.AUDIO`) + JVM fixture tests | Audio Sites Builder |
| 13 | `:feature:browse` | Android Lib + Compose | `com.raven.app.feature.browse` | Video/Audio Cinema Home (Hero/Top 10/Shelves), Comic/Photo Masonry Home, Explore with advanced/date filters, Single/Cross-Site Search, Site Switcher Drawer, Site Functions, Directory | Browse Feature Builder |
| 14 | `:feature:library` | Android Lib + Compose | `com.raven.app.feature.library` | Grouped Profile hub, ranged `StatsScreen`, Library Hub, Shelves, Smart Shelves, Favorites/Downloads (`pinnedKeep` + drag multi-select + floating toolbar), Subscriptions (smart cadence prediction), Global Inbox, History, Image Favorites, Local Library | Library Feature Builder |
| 15 | `:feature:player` | Android Lib + Compose | `com.raven.app.feature.player` | Video Detail & Media3 Player UI, Audio Work Screen (`AudioWork`), Queue sheet, Tabletop foldable control deck (`PlayerTabletopControlDeck`), Visual Gestures HUD, `LoudnessEnhancer` volume boost, subtitle styling, intro/outro skip rules, PiP Host | Player Feature Builder |
| 16 | `:feature:reader` | Android Lib + Compose | `com.raven.app.feature.reader` | Gallery Detail (widescreen `>=840dp` dual-pane, embedded videos, shelf picker, recommendations) & 4-mode Reader (`STRIP`/`LTR`/`RTL`/`SPREAD`), Book Posture hinge avoidance, 4 tap-zone presets, strip gap, smart edge background, auto-webtoon detection, wide-page split, CBZ/Image Export | Reader Feature Builder |
| 17 | `:feature:settings` | Android Lib + Compose | `com.raven.app.feature.settings` | Settings, site accounts, storage migration, encrypted backup and WebDAV, LAN sync v2, privacy lock and updater | Settings Feature Builder |
| 18 | `:feature:widget` | Android Lib + Compose / Glance | `com.raven.app.feature.widget` | Glance home-screen widget (`RavenWidget`, `RavenWidgetProvider`) with quick-entry tiles | Widget Feature Builder |
| 19 | `:app` | Android App + Compose | `com.raven.app` | `RavenApplication` (Koin root + `RavenBackgroundMaintenanceWorker`), `MainActivity`, `PlayerActivity` (PiP), Type-Safe `NavHost` (34 destinations), `AudioMiniBar`, `network_security_config.xml` + `isrg_root_x1.pem` | App Integration Builder |
| 20 | `:tools:site-canary` | Pure JVM CLI | `com.raven.app.tools.sitecanary` | Standalone CLI site availability & protocol health canary (`CanaryRunner`, `CanaryHttpClient`); excluded from release APK | Tooling / Ops |
| 21 | `build-logic` | Included Build | — | Shared Gradle convention plugins for AGP built-in Kotlin, Android API 37.1 for compilation, `minSdk = 24`, and JVM target 17 | Build System |

### 2.3 Hard Architectural Invariants for Parallel Builders
1. **Zero global mutable site state**: The app-scoped `SiteRegistry` publishes immutable `SiteCatalog` snapshots after verification. The active site belongs to user preferences. Every model, Room entity, DAO query, ViewModel state, and Navigation route takes an explicit `SiteId`.
2. **Zero cross-site `when (siteId)` branching outside `:sites:*`**: All site-specific logic lives inside the plugin's `SiteDescriptor`, `SitePacingPolicy`, `AuthProvider`, `HostRouter`, `LinkResolver`, `MediaTransportHook`, `GallerySource`, or `ImageUnscrambler`. Static checks in `scripts/check-redlines.ps1` also block hardcoded live `SiteId.*` references and site domain literals inside `:core:network`.
3. **Site protocol ownership**. Keep protocol implementations with the owning plugin. `:core:site-spi` supplies `MediaTransportHook`, `ImageUnscrambler`, and shared tools such as `HtmlUrlCleaner`, `Base62Packer`, `JsExtractor`, `DualLanguageMerger`, `MirrorLeaseRouter`, and `LruCache`. Core consumers obtain site capabilities through `SiteRegistry`.
4. **Zero `Thread.sleep` in OkHttp interceptors**: Rate pacing (`HostPacer`) MUST run in the `suspend` layer via `Mutex + delay` before dispatching OkHttp calls.
5. **Zero per-request `OkHttpClient.newBuilder().build()`**: Reuse pre-built clients sharing one `ConnectionPool`, `Dispatcher`, `Ipv4FirstDns`, and `SystemProxySelector`.
6. **Zero `AlertDialog` chaining or `revision++` force-recomposition**: All UI state flows reactively from Room/DataStore through `StateFlow<UiState>` ViewModels (`repeatOnLifecycle(STARTED)` for active pollers/timers); complex forms use single-page `ModalBottomSheet` or dedicated sub-routes.
7. **Zero credential leakage**: Cookies and Bearer tokens are encrypted in `SessionVault` for the 9 account-capable sites (`r34v`, `hanime1`, `iwara`, `ehentai`, `exhentai`, `mangacopy`, `relamanhua`, `asmr100`, `copynovel`), plus `cospie` age-confirmation gating, and are NEVER attached to media CDN or update-server requests.

---

## 3. Koin DI Module Conventions & Registration

Raven uses **Koin `4.2.2`** with explicit module exports (no reflection scanning, no global KSP).

### 3.1 Naming Convention
Each module exposes a single top-level `val <moduleName>Module: Module` inside its root package:

| Module | Exported Koin Module | Registered Bindings |
|---|---|---|
| `:core:security` | `coreSecurityModule` | `SessionVault`, `PrivacyLockStore` (Main + Decoy PIN, monotonic lockout), `WebDavCredentialStore`, `BackupCodec`, `BackupValidator` |
| `:core:network` | `coreNetworkModule` | `AppDispatchers`, `ApplicationScope`, `Ipv4FirstDns`, `SystemProxySelector`, `HostPacer`, `SiteCookieJar`, `RavenOkHttpPool` (`page`, `api`, `image`, `media`, `probe`, `lan` qualifiers + isolated `externalApiClient`/`externalDownloadClient`), `HttpClientAdapter` (`SiteHttpClient`), `ImageLoader` (Coil3), `NetworkDiagnostics` |
| `:core:database` | `coreDatabaseModule` | `RavenDatabase` (v20, 35 entities), Room DAOs incl. `LibraryFtsDao`/`LibraryQueryDao`/`PrivateLibraryDao`/`SeriesSkipRuleDao`/`FeedEventDao`, `SettingsDataStore`, `PrivateLibraryAccess`, 22 domain repositories (`HistoryRepository`, `FavoriteRepository`, `ShelfRepository`, `BookmarkRepository`, `SubscriptionRepository`, `BlockedTermsRepository`, `SearchHistoryRepository`, `DownloadStateRepository`, `BrowsePositionRepository`, `PreferencesRepository`, `TagDictionaryRepository`, `MediaTagCacheRepository`, `LikeRepository`, `SeriesSkipRuleRepository`, `LibrarySearchRepository`, `BackupDataRepository`) |
| `:core:media` | `coreMediaModule` | `DownloadCaches`, `PlayerSessionController`, `AudioPlaybackController`, `LanCastManager`, `GalleryPageRepository`, `DownloadCoordinator`, `OfflineAutoCleanup`, `StorageRootManager`, `LocalLibraryImporter`, `DuplicateScanner`, WorkManager workers (`workerOf(...)`) |
| `:sites:video` | `videoSitesModule` | 14 video `SitePlugin` singletons (12 video + 2 anime) bound with `bind<SitePlugin>()` |
| `:sites:comic` | `comicSitesModule` | 12 comic `SitePlugin` singletons (6 standard + 6 serial) bound with `bind<SitePlugin>()` |
| `:sites:gallery` | `gallerySitesModule` | 12 gallery `SitePlugin` singletons bound with `bind<SitePlugin>()` |
| `:sites:audio` | `audioSitesModule` | 1 audio/ASMR `SitePlugin` singleton (`asmr100`) bound with `bind<SitePlugin>()` |
| `:sites:novel` | `novelSitesModule` | 2 novel `SitePlugin` singletons (`linovelib`, `copynovel`) bound with `bind<SitePlugin>()` |
| `:feature:*` | `browseFeatureModule`, `libraryFeatureModule`, `playerFeatureModule`, `readerFeatureModule`, `settingsFeatureModule` | Feature ViewModels (`viewModelOf(...)`) and feature-scoped UseCases (`:feature:widget` uses Glance entry points, no Koin module) |
| `:app` | `appModule` | `SiteRegistry(emptyList())`, `SiteBootstrap`, `AppNavigationCoordinator`, `AppUpdater` |

### 3.2 Plugin Multi-Binding Pattern (Zero Hardcoded Switch)

Starting with 1.1.1, the five site modules above are linked into a separate API 24+ DEX. The host registers an empty registry. `SiteBootstrap` verifies the cached or downloaded bytes against the SHA-256 pinned in the APK, loads `SiteBase.create`, and installs the ordered baseline once. Only the pinned DEX runs with host access. Signed per-site updates continue to run in isolated processes on API 29+. Tests may still inject the site modules directly.
```kotlin
// In :sites:video
val videoSitesModule = module {
    single { R34vSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    single { HanimeSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    single { IwaraSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    // ... remaining video plugins
}

// In :app, after verifying and opening the baseline
registry.installBase(plugins)
```
The base entry point orders plugins by `SiteId.ALL_LIVE`. The host checks the complete list before exposing it.

---

## 4. Raven Design System v3.2 — Dark Obsidian × Apple HIG Precision × Netflix Cinema

All visual tokens live exclusively in `:core:designsystem` (`package com.raven.app.core.designsystem`); the authoritative specification is [DESIGN_SYSTEM.md](../DESIGN_SYSTEM.md). Feature modules **must never** hardcode `Color(0x...)` or duplicate theme branches.

### 4.1 Color Tokens (`RavenColors` — Dark Obsidian Route B)

| Semantic Token | Hex / Value | Role & Usage Constraints |
|---|---|---|
| `Canvas` / `Background` | `#09090B` | Pure dark OLED canvas; maximizes poster contrast and battery savings |
| `Surface1` (`Card`) | `#16151A` | Route B primary cards, grouped inset list containers, inactive chips, navigation base |
| `Surface2` (`Sheet`) | `#23232B` | Route B `ModalBottomSheet`, floating menus, search/input fields, secondary buttons, Snackbar |
| `Surface3` (`Elevated`) | `#33333E` | Route B selected chips, pressed containers, slider tracks, top-tier popovers (`InkTertiary` prohibited here) |
| `Hairline` | `#FFFFFF` @ `8%` (`0x14FFFFFF`) | Crisp Apple HIG `0.5dp`–`1dp` decorative separators & card rims (not sole control border) |
| `OutlineSubtle` | `#2A2A33` | Opaque decorative fallback border |
| `ControlStroke` | `#72727E` | Mandatory interactive control borders (switches, text fields, checkboxes, radios, secondary buttons) |
| `FocusRing` | `#FF4D58` @ `85%` | Global keyboard focus ring (`1.25dp` + `2dp` outset) paired with surface tint |
| `InkPrimary` | `#F5F5F7` | Primary headlines, titles, active icons (Apple off-white avoids OLED halation) |
| `InkSecondary` | `#9E9EA8` | Subtitles, metadata, inactive nav items, captions |
| `InkTertiary` | `#8C8C98` | Timestamps, readable tertiary metadata (restricted to `Canvas` / `Surface1` / `Surface2`) |
| `InkQuaternary` | `#6E6E7A` | Placeholders, disabled text/icons, drag handles, row chevrons, secondary HUD icons |
| `Crimson` (`Accent`) | `#FF4D58` | **Raven Crimson** — strokes, icons, progress bars, `>=18sp` SemiBold+ headlines, brand eye accent. **Never** flood full-screen backgrounds |
| `CrimsonFill` | `#D02835` | Deeper WCAG AA (`4.78:1`) filled-surface Crimson for primary Crimson buttons & unread `RavenPopBadge` |
| `CrimsonText` | `#FF8A92` | High-contrast (`8.28:1` on `Surface1`) `12–16sp` Crimson labels, links, and text buttons |
| `PrimaryCtaContainer` | `#F5F5F7` | High-contrast Netflix-style primary Play / Read CTA background |
| `PrimaryCtaInk` | `#09090B` | High-contrast ink on primary white CTA |
| `SecondaryCtaContainer` | `#23232B` @ `78%` | Frosted translucent secondary CTA (Watch Later / Info) with `RimHighlight`; opaque `#23232B` fallback |
| `ScrimTop` / `ScrimBottom` | `#09090B` @ `0%` -> `100%` | Edge-to-edge Hero & player HUD vignette gradients |
| `Success` / `Warning` / `Error` / `ErrorFill` | `#4AE89C` / `#E8B828` / `#FF6B4A` / `#D2281C` | Download complete, metered/rate-limit warning, error text/strokes, and WCAG AA (`4.75:1`) destructive button fill (`ErrorFill`) |
| `ShimmerBase` / `ShimmerHighlight` | `#1A191F` / `#2A2933` | Dark skeleton shimmer gradient stops |
| `LightRimTop` / `LightRimBottom` | `#FFFFFF` @ `18%` / `4%` | Optical top/bottom refraction edges |
| `InteractiveGlow` / `AccentGlow` | `#FFFFFF` @ `18%` / `#FF4D58` @ `22%` | Pointer-origin interaction light and crimson focus halo |
| `FrostedSurfaceOverlay` / `FrostedFallbackScrim` | `#16151A` @ `78%` / `#16151A` @ `92%` | Frosted optical surface tint and reduced-transparency fallback (replaces deprecated `FloatingBarScrim`) |

> **Ambient Artwork Glow Rule**: Optional low-saturation ambient tint derived from Hero artwork is restricted to the top Hero/Detail backdrop at `alpha <= 0.18f`. It **never** mutates `MaterialTheme.colorScheme.primary` or replaces Raven Crimson `#FF4D58`.

### 4.2 Typography, Geometry & Motion (Apple HIG Precision + HarmonyOS Readability)
- **Typography Scale (`RavenTypography`)**:
  - System `FontFamily.SansSerif` with HarmonyOS-readable tracking: body/title/display styles use `0.sp`, only `displayLarge` uses `-0.1.sp`, and small labels use `0.05.sp` / `0.1.sp`.
  - **Tabular Numerals (`fontFeatureSettings = "tnum"`)** mandatory for all durations (`12:34`), page counters (`14 / 120`), view/like counts, download sizes, and timestamps so numbers never jitter while ticking.
  - Full `200%` accessibility font scale support: cards and bars reflow cleanly without clipping; touch targets maintain `>= 48dp` minimum interactive bounds.
- **Shape Geometry (`RavenShapes`)**:
  - `MicroShape`: `4.dp`; `BadgeShape`: `6.dp`; `SmallShape`: `8.dp`; `ControlShape`: `12.dp`.
  - `CardShape`: `RoundedCornerShape(16.dp)`; `ButtonShape`: `RoundedCornerShape(20.dp)`.
  - `DialogShape`: `RoundedCornerShape(28.dp)`; `SheetShape`: `RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)`.
  - `PillShape`: `CircleShape` (site switcher pill, filter chips, play/action pills).
- **Tactile Motion (`RavenMotion`)**:
  - Spring press feedback defaults to `scale = 0.968f`, driven by the responsive/interactive gravity spring specs; reduced-motion mode uses `snap()`.
  - `HarmonyDecelerationEasing = CubicBezierEasing(0.2f, 0.0f, 0.1f, 1.0f)` for route/modal/sheet/tab transitions.
  - Five-tier optical frosted materials use native API 31+ rendering when `reduceTransparency == false`; API 24–30 or reduced-transparency mode falls back to `#16151A @ 92%` plus `Hairline`. **Zero** third-party `backdrop` dependency.
- **Grouped Inset Settings & Sheets**:
  - All settings, advanced search filters, smart-shelf builders, playback preferences, and per-book reader overrides use **grouped inset rows** (`Surface1` `#16151A` rounded `16dp` containers with `Hairline` internal dividers) inside a single-screen `RavenBottomSheet` or sub-page.
  - **Prohibited**: Chained / recursive `AlertDialog` workflows.

### 4.3 Netflix Cinema & Gallery Showcase Patterns
- **Video Site Home (`MediaKind.VIDEO`)**:
  1. Full-bleed edge-to-edge **Hero Banner** carousel with bottom vignette gradient (`transparent -> #09090B`), title, metadata pill row, solid white **Play** CTA (`#F5F5F7` / `#09090B`), and frosted **Watch Later** CTA.
  2. **Continue Watching** horizontal shelf with `2.5dp` Raven Crimson (`#FF4D58`) resume progress bar along card bottom.
  3. **Top 10 Ranked** horizontal shelf with large outlined/tabular rank numerals (`1`–`10`).
  4. Horizontal category/latest shelves with `See All` action.
- **Comic & Photo Site Home (`MediaKind.COMIC` / `MediaKind.PHOTO`)**:
  - Frameless native-aspect-ratio `LazyVerticalStaggeredGrid` (2 cols phone / 3 cols `>=600dp` or compact comic / 4 cols `>=840dp` / 5 cols `>=1024dp` / 6 cols `>=1280dp`).
  - Compact resume card pinned at top when an unfinished book exists.
  - Collapsible single-row comic language filter bar (`全部 / 中文 / 日文 / 中＋日`) for sites declaring `SiteCapability.LANGUAGE_FILTER`.
- **Adaptive Navigation (`RavenAdaptiveScaffold`)**:
  - 5 top-level destinations: **首页 (Home)** · **发现 (Explore)** · **搜索 (Search)** · **资料库 (Library)** · **我的 (Profile)**.
  - `< 600dp` (`COMPACT`): Clean bottom bar (`Surface1` + top `Hairline`, crimson active indicator & icon tint).
  - `600dp..839dp` (`MEDIUM`): Persistent `72dp` `NavigationRail` + top bar site switcher pill.
  - `840dp..1199dp` (`EXPANDED`): Persistent `96dp` Extended `NavigationRail` (collapsible via `rail_extended`).
  - `>= 1200dp` (`LARGE` / `EXTRA_LARGE`): Permanent `NavigationDrawer` enabled via Material 3 Adaptive V2 `currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)`, paired with `RavenHeightClass` (`SHORT` / `NORMAL` / `TALL`) degradation for landscape/compact heights.

---

## 5. Type-Safe Navigation Compose Routes & Activity Strategy

### 5.1 Activity Topology (Eliminating Task-Stack Leaks)
Raven eliminates R34V's 4-Activity stacking leaks with a **clean 3-Activity boundary**:

1. **`MainActivity`** (`launchMode = "singleTop"`):
   - Hosts the entire adaptive shell, Browse, Search, Library, Profile, Gallery Detail, Reader, and Settings graphs inside one Type-Safe `NavHost`.
   - Receives `ACTION_SEND` (`text/plain`) and deep links cleanly via `onNewIntent`, resolving URLs through `SiteRegistry.resolveLinkFromText` without stacking duplicate `MainActivity` instances.
2. **`PlayerActivity`** (`launchMode = "singleTop"`, `supportsPictureInPicture = "true"`, `configChanges = "screenSize|smallestScreenSize|screenLayout|orientation"`):
   - Dedicated PiP-capable video playback shell so entering Picture-in-Picture never collapses the main browsing/reading shell, and clicking a related video switches media **in-place** inside `PlayerActivity` (zero unbounded Activity stacking!).
   - Navigating back to a tag/author feed fires `Intent(this, MainActivity::class.java).addFlags(FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP)`.
3. **`SiteAuthActivity`** (`FLAG_SECURE`, isolated WebView):
   - Dedicated secure Activity solely for `AuthMode.WebViewCookie` sites (E-Hentai / ExHentai 7-state official login FSM). Clears all WebView cookies on exit, disables JS bridge / file access / third-party cookies / mixed content, cancels all SSL errors, and enforces `allowedHosts` whitelist.

### 5.2 Type-Safe Navigation Compose Routes

`RavenRoute.kt` in `:core:model` declares 36 serializable classes and objects. The app registers 34 destinations. `ReaderParent` supplies a route argument and `VideoLookup` carries an internal navigation request. `VideoDetail` is a registered back-stack entry that relaunches `PlayerActivity` when the user returns to the video. [Route declarations](../core/model/src/main/kotlin/com/raven/app/core/model/RavenRoute.kt) · [Video detail return](../app/src/main/kotlin/com/raven/app/MediaDestinations.kt)

Selected route arguments:

```kotlin
sealed interface RavenRoute {
    // 5 Primary Top-Level Destinations
    @Serializable data object Home : RavenRoute
    @Serializable data object Explore : RavenRoute
    @Serializable data class Search(
        val initialQuery: String? = null,
        val crossSite: Boolean = false,
        val sourceSiteId: String? = null,
        val initialMediaKind: String? = null,
    ) : RavenRoute
    @Serializable data object Library : RavenRoute
    @Serializable data object Profile : RavenRoute

    // Browse & Site Detail Routes
    @Serializable data class SiteFeed(
        val siteId: String,
        val section: String? = null,
        val category: String? = null,
        val query: String? = null,
        val scope: String = "ALL",
        val title: String? = null,
        val sort: String? = null,
        val page: Int? = null,
        val mediaKind: String? = null,
        val includeTags: List<String> = emptyList(),
    ) : RavenRoute
    @Serializable data class SiteDirectory(val siteId: String, val section: String) : RavenRoute
    @Serializable data class SiteFunctions(val siteId: String) : RavenRoute

    // Media Detail, Reader & Audio Routes (Video opens PlayerActivity; Gallery/Reader/Audio stay in NavHost)
    @Serializable data class ReaderParent(val seriesId: String, val title: String = "", val url: String = "") : java.io.Serializable
    @Serializable data class GalleryDetail(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val offlineOnly: Boolean = false,
        val parent: ReaderParent? = null,
    ) : RavenRoute
    @Serializable data class Reader(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val startPage: Int = 0,
        val offlineOnly: Boolean = false,
        val queueToken: String? = null,
        val parent: ReaderParent? = null,
    ) : RavenRoute
    @Serializable data class AudioWork(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val title: String = "",
        val coverUrl: String = "",
    ) : RavenRoute

    // Library Sub-Routes (10)
    @Serializable data class Downloads(val siteId: String? = null) : RavenRoute
    @Serializable data class ShelfDetail(val shelfId: String) : RavenRoute
    @Serializable data class SmartShelfDetail(val smartShelfId: String) : RavenRoute
    @Serializable data class Favorites(val siteId: String? = null) : RavenRoute
    @Serializable data object History : RavenRoute
    @Serializable data object ImageFavorites : RavenRoute
    @Serializable data class Subscriptions(val siteId: String? = null) : RavenRoute
    @Serializable data object GlobalInbox : RavenRoute
    @Serializable data object LocalLibrary : RavenRoute
    @Serializable data object Stats : RavenRoute

    // Settings & Workflow Sub-Routes (10, zero chained dialogs)
    @Serializable data class Settings(val section: String? = null, val diagnosticsSiteId: String? = null) : RavenRoute
    @Serializable data class SiteAccount(val siteId: String) : RavenRoute
    @Serializable data class BlockedTerms(val siteId: String) : RavenRoute
    @Serializable data object TagDictionary : RavenRoute
    @Serializable data class BackupRestore(val showWebDav: Boolean = false) : RavenRoute
    @Serializable data object LanSync : RavenRoute
    @Serializable data object Feedback : RavenRoute
    @Serializable data object StorageMigration : RavenRoute
    @Serializable data object StorageHealth : RavenRoute
    @Serializable data object DuplicateScanner : RavenRoute
}
```

---

## 6. Persistence Architecture: Room Schema & DataStore Keys

Replaces R34V's monolithic single-key `SharedPreferences` JSON blob (`personal_library_v1`) and 13 blocking `.commit()` calls with normalized **Room SQLite (`2.8.5`)** + **Preferences DataStore (`1.3.0`)**.

### 6.1 Room Database (`RavenDatabase`, Schema v20, 35 Entities)

| Table Name | Primary Key | Key Indices | Purpose |
|---|---|---|---|
| `watch_progress` | `(site_id, media_id)` | `(updated_at DESC)`, `(site_id, updated_at DESC)` | Per-video watch position, duration, quality, completion |
| `reading_progress` | `(site_id, media_id)` | `(updated_at DESC)`, `(site_id, updated_at DESC)` | Per-comic/photo page, pixel offset, total pages, completion, and serial `series_id`/`series_title`/`series_url` |
| `favorites` | `(site_id, kind, target_id)` | `(added_at DESC)`, `(kind, added_at DESC)` | Works, tags, authors, characters across all sites |
| `shelves` | `id` | `(is_pinned DESC, modified_at DESC)` | Built-in `watch-later` + unlimited custom shelves (incl. `is_hidden` private space flag) |
| `shelf_items` | `(shelf_id, site_id, media_id)` | `(shelf_id, position ASC)`, `(shelf_id, added_at DESC)`, `(site_id, media_id)` | Ordered shelf memberships with FK cascade delete on `shelves.id` & `completion_changed_at` |
| `smart_shelves` | `id` | `(is_pinned DESC, created_at DESC)` | Dynamic rules (`UNFINISHED`, `OFFLINE_UNSEEN`, `RECENT`) + multi-site/tag `filter_json` |
| `page_bookmarks` | `id` | `(site_id, media_id, page)`, `(created_at DESC)` | Gallery/comic page + strip pixel-offset bookmarks |
| `time_bookmarks` | `id` | `(site_id, media_id, position_ms)`, `(created_at DESC)` | Video timestamp bookmarks & labeled clips (incl. optional `end_position_ms`) |
| `image_favorites` | `id` | `(site_id, media_id, page_index)`, `(added_at DESC)` | Single-page image favorites (1-based `page_index`, capped at 20,000) |
| `media_likes` | `(site_id, media_id)` | `(liked_at DESC)` | Liked works snapshotted with title/cover/author/tags for offline browsing |
| `series_follows` | `(site_id, series_id)` | `(site_id)` | Serial-comic follow records with seen chapter IDs, `auto_download`, and smart cadence columns (`avg_update_interval_ms`, `next_check_after_ms`) |
| `tag_subscriptions` | `(site_id, slug, scope)` | `(site_id, sort_order ASC)` | Per-site tag/author subscriptions with manual sort order and smart cadence columns (`last_checked_at`, `avg_update_interval_ms`, `next_check_after_ms`) |
| `saved_searches` | `id` | `(created_at DESC)` | Multi-site saved search recipes & filter snapshots |
| `update_inbox` | `id` | `(is_read, discovered_at DESC)`, `(source_kind, source_id)`, `(site_id, discovered_at DESC)` | Unified unread feed for tag subscriptions & saved searches |
| `inbox_dismissed` | `entry_key` | `(source_kind, source_id)` | Tombstones for inbox entries the user dismissed, so re-syncs never resurrect them |
| `blocked_terms` | `(site_id, term)` | `(site_id)` | Legacy records retained for backup and restore |
| `search_history` | `(site_id, query, scope)` | `(site_id, searched_at DESC)` | Recent 30 searches per site |
| `download_items` | `id` | `(status, priority DESC, updated_at DESC)`, `(site_id, media_id)` | Unified projection table for Video (Media3) & Gallery downloads, including `pinned_keep` and the recorded video source type |
| `playback_preferences` | `site_id` (`"*"` for global) | — | Per-site speed, long-press speed, seek step, sensitivity, quality |
| `reader_preferences` | `(site_id, media_id)` (`""` for site default) | `(site_id)` | 3-tier reader config: mode, fit, crop, color filter/intensity, auto-trim, auto-scroll speed, spread offset/shift & solo wide pages, `tap_zone_preset`, `strip_page_gap_dp`, `smart_edge_background`, `auto_webtoon_detect` |
| `browse_positions` | `position_key` | `(updated_at DESC)` | Last 32 cross-process scroll restoration anchors (`workId`, `throughPage`, `shelfId`) |
| `backup_restore_journal` | `id` (singleton row) | — | Single-row journal capturing settings + site-language snapshots inside the restore transaction for crash-safe replay |
| `tag_translations` | `(source, namespace, raw_slug)` | `(raw_slug)`, `(chinese_name)`, `(source)` | Synchronized community/user Chinese tag dictionary translations |
| `media_tag_cache` | `(site_id, media_id)` | `(updated_at DESC)` | Cached per-item tag metadata used for local filtering & blocking |
| `local_media_metadata` | `local_id` | — | Editable metadata (`title`, `author`, `series`, `language`, `tags_json`, `custom_cover_page`) for locally imported books (v10) |
| `series_skip_rules` | `(site_id, series_key)` | — | Offline per-series video intro/outro skip rules (`intro_start_ms`, `intro_end_ms`, `outro_start_ms`, `auto_skip`, v11) |
| `favorite_folders` | `id` | `(position)` | User-defined favorites folders, persisted even when empty (v14) |
| `favorite_folder_items` | `(folder_id, site_id, kind, target_id)` | `(site_id, kind, target_id)`, `(folder_id)` | Many-to-many favorites folder memberships with cascading FKs (v14) |
| `media_author_overrides` | `(site_id, media_id)` | — | User author-tag overrides superseding site-provided authors (v14) |
| `media_tag_overrides` | `(site_id, media_id)` | — | User per-work tag overrides replacing site tag cache for grouping/filtering/search (v15) |
| `library_search_fts` | `rowid` | FTS4 (`unicode61`, `prefix='2,3,4'`, `notindexed` incl. `sync_key`) | Local full-text search across 14 library source tables with transaction-safe triggers |
| `feed_events` | `id` (autoincrement) | `(site_id, media_id)`, `(occurred_at)` | Device-local recommendation event log (`IMPRESSION` / `PASS` / `SKIP` / `BLOCK`) for feed dedup and negative feedback; batched writes, 30-day/50k-row rolling cleanup with blocked rows exempt (own 2k budget), never part of the encrypted backup |
| `novel_annotations` | `id` (autoincrement) | `(site_id, media_id, chapter_id)`, `(created_at DESC)` | Per-work novel annotations (bookmarks/notes/highlights) with block/offset span and excerpt (v18) |
| `reading_sessions` | `id` (autoincrement) | `(media_kind ASC, started_at DESC)`, `(site_id ASC, media_id ASC, started_at DESC)` | Reading-time intervals per work (`media_kind`, `started_at`, `duration_ms`, `pages_read`) for stats (v18) |

All DAOs expose `Flow<List<T>>` / `Flow<T?>` so Compose screens react atomically with zero `revision++` hacks.

`RavenDatabase.build()` registers a migration for each schema step from v1 through v20. Schema v12 tracks the first successful saved search for each site and updates the audio-progress search index. Schema v13 records the selected video download source so retry can recover it from Room. Schema v14 adds favorites folders plus author-tag overrides; v15 adds per-work tag overrides; v16 adds persistent subtitle offset plus per-book novel typography; v17 aligns download-catalog and favorites indexes with their ORDER BY clauses; v18 adds novel annotations (`novel_annotations`), reading-time sessions (`reading_sessions`), and reader background palette/page animation/tap-zone actions; v19 adds the device-local feed interaction log (`feed_events`); v20 adds download tag snapshots (`download_items.tags_json`). Exported schemas `1.json` … `20.json` are present under `core/database/schemas/com.raven.app.core.database.RavenDatabase/`. [Migration history](DATA_MEDIA_SECURITY.md#14-当前-schema-v20-与迁移链)

### 6.2 Preferences DataStore (`raven_settings.preferences_pb`)

The current source declares **71 fixed keys**, including **44** in `PORTABLE_BACKUP_KEYS`, and **2 dynamic per-site key families** (`site_language_<siteId>` and `site_explore_filter_<siteId>`).

| Key | Type | Default | Description |
|---|---|---|---|
| `active_site_id` | `String` | `"hanime1"` (`SiteId.HANIME1`) | Currently selected live site in Browse shell (in-memory only while incognito) |
| `startup_default_site_id` | `String` | absent = remember last used | Cold-start default site, applied once per process |
| `pinned_site_ids` | `String` (JSON list) | `"[]"` | Pinned sites at top of Site Switcher drawer |
| `dynamic_site_sorting` | `Boolean` | `true` | Order home sites by open frequency |
| `cross_search_site_ids` | `String` (JSON list) | `"[]"` (empty = all searchable) | Selected sites for multi-site search |
| `site_open_counts` | `String` (JSON map) | `"{}"` | Per-site open counters for dynamic sorting |
| `section_open_counts` | `String` (JSON map) | `"{}"` | Per-site section open counters |
| `translate_tags` | `Boolean` | `true` | Enable Chinese tag translation |
| `auto_fullscreen` | `Boolean` | `false` | Auto-enter fullscreen on manual play only; autoplay never auto-fullscreens |
| `preferred_quality` | `String` | `"auto"` | Default playback quality preference |
| `default_playback_speed` | `Float` | `1.0f` | Global default playback speed (`0.25..3.0`) |
| `stream_cache_enabled` | `Boolean` | `false` | Optional 512 MiB LRU Media3 stream cache (forced off in incognito) |
| `seek_cache_enabled` | `Boolean` | `true` | 64 MiB MP4 + 32 MiB HLS session seek caches (forced off in incognito) |
| `download_unmetered_only` | `Boolean` | `false` | Pause active downloads on metered links |
| `offline_cleanup_days` | `Int` | `0` (`OFF`) | Age-based offline auto-cleanup threshold (`0`/`7`/`14`/`30` days) |
| `series_auto_cache_count` | `Int` | `2` | Unread chapter auto-cache count for followed series (`1..5`) |
| `series_retention_max_chapters` | `Int` | `0` (disabled) | Max newest downloaded chapters retained per series (`0` = unlimited; always protects `pinnedKeep`) |
| `auto_delete_read_chapters` | `Boolean` | `false` | Automatically prune completed comic chapters after reading (protects `pinnedKeep`) |
| `download_view` | `String` (JSON) | `RECENT` / `NONE` / `false` | Download sort, grouping, and tag-match presentation preferences |
| `storage_location` | `String` | `"PRIVATE"` | `PRIVATE` (`filesDir`) vs `SHARED` (`/storage/emulated/0/Raven`) |
| `pending_storage_location` | `String` | `""` | Deferred storage root applied on next cold start |
| `theme_mode` | `String` | `"DARK"` | Theme mode (`DARK` / `LIGHT` / `SYSTEM`) |
| `dynamic_color_enabled` | `Boolean` | `false` | Optional Android 12+ Material You dynamic color toggle |
| `reduce_transparency` | `Boolean` | `false` | Replace optical materials with the dark fallback scrim |
| `ui_sound_effects_enabled` | `Boolean` | `true` | Enable UI sound effects |
| `reduce_motion` | `Boolean` | `false` | Reduce animations and spring motion (`snap()`) |
| `haptic_feedback` | `Boolean` | `true` | Enable tactile haptic feedback on controls |
| `rail_extended` | `Boolean` | `false` | Remember expanded/collapsed state of medium/expanded `NavigationRail` |
| `auto_update_check` | `Boolean` | `true` | Startup GitHub Release check with a 12-hour per-installation throttle |
| `site_switch_tutorial_seen` | `Boolean` | `false` | One-shot site switcher hint state |
| `seen_tutorials` | `String` (JSON list) | `"[]"` | One-shot tutorial IDs already consumed |
| `tag_dict_auto_sync` | `Boolean` | `true` | Enable automatic tag dictionary sync |
| `tag_dict_etag` | `String` | `""` | Tag dictionary HTTP ETag |
| `tag_dict_release_tag` | `String` | `""` | Tag dictionary release marker |
| `tag_dict_updated_at` | `Long` | `0L` | Tag dictionary sync timestamp |
| `block_tags_globally` | `Boolean` | `true` | Legacy scope preference retained for backup compatibility |
| `blocked_terms_enabled` | `Boolean` | `true` | Legacy filter preference retained for backup compatibility |
| `autoplay_video` | `Boolean` | `true` | Enable automatic video playback/continuation; does not override the no-auto-fullscreen rule |
| `auto_continue_queue` | `Boolean` | `false` | Continue the playback queue after the current item ends |
| `background_audio_playback` | `Boolean` | `false` | Enable background audio playback |
| `subtitle_font_scale` | `Float` | `1.0f` | Persisted subtitle font scale (`0.5..2.0`) |
| `subtitle_bottom_margin_fraction` | `Float` | `0.08f` | Persisted subtitle bottom margin fraction (`0.0..0.30`) |
| `subtitle_stroke_alpha` | `Float` | `0.75f` | Persisted subtitle outline/stroke opacity (`0.0..1.0`) |
| `default_resize_mode` | `String` | `"FIT"` | Persisted default video resize/aspect mode |
| `volume_boost_percent` | `Int` | `100` | `LoudnessEnhancer` software volume boost (`100..200%`) |
| `reader_tap_zones_enabled` | `Boolean` | `true` | Enable reader tap-zone navigation |
| `reader_show_status_bar` | `Boolean` | `false` | Show the system status bar in the reader |
| `reader_prefetch_pages` | `Int` | `3` | Reader forward prefetch count (`1..6`) |
| `reader_memory_budget_mb` | `Int` | `24` | Off-screen reader bitmap budget (`16..96` MiB; adaptive default floor) |
| `reader_auto_split_wide_pages` | `Boolean` | `false` | Split wide reader pages automatically |
| `image_load_concurrency` | `Int` | `3` | Image decode/load concurrency (`2..3`) |
| `background_subscription_sync` | `Boolean` | `true` | Enable 12-hour background subscription inbox sync |
| `privacy_screen_secure` | `Boolean` | `false` | Apply `FLAG_SECURE` to main/player windows |
| `app_lock_enabled` | `Boolean` | `false` | Require PIN / biometric unlock |
| `app_lock_timeout_seconds` | `Int` | `0` | Background re-lock grace timeout (`0..3600`) |
| `hidden_site_ids` | `Set<String>` | `emptySet()` | Sites hidden inside the Private Space until unlocked |
| `incognito_mode` | `Boolean` | `false` | Global incognito mode; blocks DB history/search/position/tag-cache and media disk-cache writes |
| `incognito_site_ids` | `Set<String>` | `emptySet()` | Per-site automatic incognito set enforced by the same DB/cache write guards |
| `webdav_last_sync_at` | `Long` | `0L` | Last WebDAV sync epoch milliseconds |
| `update_notifications_enabled` | `Boolean` | `false` | Enable background update notifications |
| `webdav_auto_sync_state` | `String` (JSON) | absent = default state | Device-local sync target and resource identifiers, fingerprints, conflict flag, failure count, and retry deadline |
| `legacy_portable_settings` | `String` (JSON) | absent = none | Legacy portable settings snapshot, consumed once during migration |
| `site_language_<siteId>` (dynamic) | `String` | absent = `ALL` | Per-site `ComicLanguage` |
| `site_explore_filter_<siteId>` (dynamic) | `String` (JSON) | absent = empty filter | Last Explore filter state per site (in-memory only while incognito) |

WebDAV `endpointUrl`, username, password, backup passphrase, remote filename, and auto-sync flag are encrypted by `WebDavCredentialStore` (AndroidKeyStore AES-256-GCM, `raven_webdav_vault_v1`), not stored as DataStore preference keys.

---

## 7. Security & Backup Compatibility Strategy

### 7.1 Credential & Transport Security (`:core:security` + `:core:network`)
- **Unified `SessionVault`**: Encrypts cookies and Bearer tokens for **all** auth-capable sites (`r34v`, `hanime1`, `iwara`, `ehentai`, `exhentai`, `mangacopy`, `relamanhua`, `asmr100`, `copynovel`) using `AndroidKeyStore` AES-256-GCM (12-byte random IV + 128-bit auth tag). **Zero plaintext fallback.**
- **Cookie & Token Isolation**: `SiteCookieJar` partitions cookies strictly by `SiteDescriptor.matchesHost(host)` and encodes host-only cookies explicitly (`h\u0001<host>\u0001<raw>` vs `d\u0001<raw>`). Media CDNs and update hosts never receive cookies or Bearer tokens.
- **TLS & Proxy Invariants**:
  - `network_security_config.xml`: `cleartextTrafficPermitted="false"` in Release, trusts `system` + bundled `res/raw/isrg_root_x1.pem` (API 24 compatibility), never trusts user-installed CAs.
  - `Ipv4FirstDns`: Sorts IPv4 ahead of IPv6 to prevent broken dual-stack AAAA timeouts (`everia.club` etc.).
  - `SystemProxySelector`: Selects first system/PAC proxy without silently falling back to `DIRECT`; network/proxy callbacks flush connection pools and increment `routeEpoch`.

### 7.2 Encrypted backup format

New exports use `RVNBK02\0`. Every version uses a 36-byte header with an 8-byte magic value, a 16-byte salt, and a 12-byte IV. AES-256-GCM authenticates this header as associated data and encrypts up to 16 MiB of UTF-8 JSON.

| Format | Operation | Key derivation |
|---|---|---|
| `RVNBK02\0` | Export and restore | Argon2id v1.3, 32 MiB, three passes, parallelism one |
| `RVNBK01\0` | Restore | PBKDF2-HMAC-SHA1, 600,000 iterations |
| `R34VBK01` | Restore and convert | PBKDF2-HMAC-SHA1, 600,000 iterations |

New exports and WebDAV uploads require a passphrase of at least 12 characters. Use the original passphrase to restore an older backup, including a WebDAV backup saved before the requirement changed.

- **Legacy R34V data**
  - Legacy JSON (`LibraryBackup`: `schema`, `at`, `sites[]`, `personal`, `settings`) is decoded via a dedicated `@Serializable` legacy DTO adapter inside `:core:security` and converted losslessly into `RavenBackupPayload`:
    * `SiteBackup.favorites/watches/readings/subscriptions/blocked/searches/language` -> flattened into explicit `siteId` collections.
    * `PersonalLibrary.shelves/bookmarks/imageFavorites/timeBookmarks/inboxes/savedSearches/readerModes` -> mapped to Raven equivalents (preserving `watch-later` shelf ID and retired `kbj`/`netflav` records as read-only historical entries).
    * `r34local://<sha256>` local URIs accepted alongside `ravenlocal://<sha256>`.
- **Validation & Atomic Merge Policy**:
  1. Never export or overwrite cookies, JWTs, encryption keys, download directories, or media files.
  2. Before mutating Room, validate schema version, collection bounds, HTTPS host ownership against `SiteRegistry` (+ retired hosts), and local hash format.
  3. Present a structured summary preview (`favorites`, `history`, `shelves`, `bookmarks`, `subscriptions`) to the user.
  4. Apply inside a single Room `@Transaction`:
     - Watch/Reading progress: keep entry with newer `updatedAt`.
     - Shelf items: keep earliest `addedAt` and latest `completed` state.
     - Favorites, bookmarks, image favorites, blocked terms, subscriptions: deterministic union deduplicated by composite key.
     - On any error, roll back the transaction atomically and release temporary SAF URI grants.

---

## 8. 15 Non-Negotiable Site Protocol Invariants (Migration Checklist)

Every site builder in `:sites:video`, `:sites:comic`, `:sites:gallery`, `:sites:audio`, and `:sites:novel` must preserve these verified invariants:

1. **Global DNS**: `Ipv4FirstDns` prioritizes IPv4 ahead of IPv6.
2. **Global Proxy**: `SystemProxySelector` uses first proxy without silent `DIRECT` fallback; network/proxy events increment `routeEpoch` and flush pools.
3. **Global TLS**: Release disallows cleartext HTTP, embeds `isrg_root_x1.pem`, ignores user CAs.
4. **Credential Isolation**: Cookies/Bearer tokens NEVER sent to `mediaDomains` or update servers; logout clears only the target `SiteId`.
5. **Media Redirect Cache**: Network interceptor caches KVS `/get-file` 302 CDN redirects for 30 min and invalidates on `403/404/410`.
6. **`rou.video`**. `RouPngProtocol` in `:sites:video` recognizes `/api/hls/` and probes the response for a PNG prefix. `UnwrappingMediaDataSource` in `:core:media` reads wrapped responses from offset zero, delegates `roUd` decoding to the hook, and applies byte ranges to the decoded stream. Unwrapped responses stream through incrementally.
7. **`iwara`**: Search uses `type=videos`/`type=images` (never singular); `X-Version = SHA-1("${fileId}_${expires}_${salt}")` with dynamic salt hot-extraction; `Origin`/`x-site` headers; dynamic page count recalculation; `authEpoch` cancellation on logout/login.
8. **`missav` / `jable`**: MissAV uses `Base62Packer` single-pass decoding + `.ws`/`.media` mirror failover; Jable uses `jable.vip` primary (`jable.tv` mirror recognition), `JsExtractor.extractBraceObject(..., "player_aaaa")`, and `《...》` title extraction.
9. **`pornhub`**: Dual desktop (`li.pcVideoListItem`) + mobile (`li[data-video-vkey]`) DOM parsing and `mediaDefinitions` HLS/MP4 extraction.
10. **`ehentai` / `exhentai`**: 7-state `SiteAuthActivity` (`FLAG_SECURE`, no JS bridge, host whitelist, temp cookie cleanup), `nw=1` default cookie, `f_cats = 1023 xor catId`, `#unext` cursor paging, `?nl=` reload token on 403/TLS/cross-host redirect, `fullimg.php` original images, hard ExHentai auth gate.
11. **`nhentai`**: Public `/api/v2/*` endpoints with standard mobile browser UA, 60s LRU JSON cache + serialized requests, 1s page / 300ms site image pacing (`paceImageHosts`), 60s 429 cooldown, validated `/api/v2/cdn` servers reused across page retries, `HtmlUrlCleaner.deduplicateImageExtension`, and `DualLanguageMerger` for `CHINESE_AND_JAPANESE`.
12. **`hitomi`**: `.nozomi` HTTP 206 Range paging (`48B = 12 IDs`), SHA-256 464B disk B-Tree search, regex-only `gg.js` routing (zero JS eval), WebP URL bucket math.
13. **`wnacg` / `jmcomic`**. `:sites:comic` keeps WNACG's `DESKTOP_WINDOWS_UA`, `document.writeln` parsing, and `shoucang.jpg` filtering. JMComic uses `MirrorLeaseRouter` and implements `ImageUnscrambler` in `JmcomicStripMath`. The plugin computes the strip order, and `:core:media` renders the supplied plan.
14. **`cosplaytele` & Photo Sites**. `:sites:gallery` owns `WordPressPhotoEngine`, including its stateless `#flatIndex-contentPage-offset` addressing and 4-page drift tolerance. It also owns Cosplaytele's `#gallery-1` isolation and `CossoraAesProtocol` for embedded HLS decoding.
15. **`asmr100` & Declarative SPI Capabilities**: `:sites:audio` exposes `MediaKind.AUDIO` works via `AudioWork` route and foreground `AudioPlaybackService` with privacy-redacted notifications. Site-level pacing/cooldowns (`SitePacingPolicy.paceMediaRequests`, `rateLimitCooldownMs`) and tag filtering capabilities (`SiteCapability.LISTING_TAGS`, `SiteCapability.SERVER_EXCLUDE_TAGS`) are declared solely on plugins — never hard-coded inside `:core:network` or `:feature:*`.
