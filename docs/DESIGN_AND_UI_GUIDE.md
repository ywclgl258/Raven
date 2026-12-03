# Raven（渡鸦）设计系统与 UI 架构手册 (`DESIGN_AND_UI_GUIDE.md`)

> **适用范围**：`:core:designsystem`、`com.raven.app` 壳层（`MainActivity` / `PlayerActivity` / `RavenNavHost`）以及全部 5 个 `:feature:*` 模块的视觉规范、组件调用与导航开发  
> **单一事实来源**：`core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/**` · `core/model/.../RavenRoute.kt` · `app/src/main/kotlin/com/raven/app/**`

---

## 1. 品牌定位、自适应图标与三大视觉原则

### 1.1 应用品牌与构建身份

| 维度 | Release | Debug | 资源位置 |
|---|---|---|---|
| **英文名称** | `Raven` | `Raven Debug` | `app/src/main/res/values/strings.xml` / `app/src/debug/res/values/strings.xml` |
| **中文名称** | `渡鸦` | `渡鸦 开发版` | `app/src/main/res/values-zh/strings.xml` / `app/src/debug/res/values-zh/strings.xml` |
| **Application ID** | `com.raven.app` | `com.raven.app.debug` | `app/build.gradle.kts` (`applicationIdSuffix = ".debug"`) |
| **品牌字标** | `RAVEN.`（绯红点缀 `.`） | 同左 | `RavenBrandWordmark`（`RavenAdaptiveScaffold.kt`） |

### 1.2 自适应启动图标矢量规范

Raven 的启动图标采用 **B 探头**纯白底设计，自适应图标入口配置在 `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`（及 `ic_launcher_round.xml`），同时附带 `mdpi`–`xxxhdpi`（48×48px–192×192px）传统圆角方形（`ic_launcher.png`）及圆形（`ic_launcher_round.png`）PNG 兼容 API 24–25：

| 图层 | 文件路径 | 画布与安全区参数 | 视觉定义 |
|---|---|---|---|
| **背景层** | `app/src/main/res/drawable/ic_launcher_background.xml` | `108dp × 108dp`（`viewport 108×108`） | 纯白 `#FFFFFF` 背景铺满画布 |
| **前景层** | `app/src/main/res/drawable/ic_launcher_foreground.xml`（包裹 `app/src/main/res/drawable-xxxhdpi/raven_portrait_foreground.png`） | `108dp × 108dp` 位图包装（源图 `432×432px` 透明 PNG，主体宽约 `62dp`） | 保留高马尾、豆豆眼与绯红羽饰，头像上移以收紧顶部留白 |
| **单色层** | `app/src/main/res/drawable/ic_launcher_monochrome.xml`（包裹 `app/src/main/res/drawable-xxxhdpi/raven_portrait_monochrome.png`） | `108dp × 108dp` 白色剪影，保留眼睛与笑脸镂空 | 适配 Android 13+ 系统主题图标着色 |

### 1.3 三大视觉原则：**Dark Obsidian × Apple HIG Precision × Netflix Cinema**

1. **Dark Obsidian（纯黑曜石 OLED）**
   - 以纯黑曜石 `#09090B` 为画布底座，配合三级暗色表面阶梯（`Surface1 #121216` → `Surface2 #1B1B22` → `Surface3 #24242D`）表达层级。
   - `RavenDarkColorScheme` 强制设定 `surfaceTint = Color.Transparent`，彻底消除 Material 3 tonal elevation 叠加导致的 OLED 灰雾发污。
   - **唯一品牌点缀色**：**Raven Crimson `#FF4D58`** 严格限定于当前激活导航项、播放/阅读进度条、未读角标与渡鸦之眼，**严禁**铺满大面积背景；彻底废弃旧版 R34V 粉红主题 `#FF8DB4`（由 `RavenDesignTokensTest` 单元测试锁定回归防线）。
2. **Apple HIG Precision（苹果级克制与精致）**
   - 优先使用 `0.5dp` 半透明白线 `Hairline`（`#FFFFFF @ 8%`）与 `RimHighlight`（`#FFFFFF @ 12%`）勾勒边界，而非厚重阴影。
   - 字距采用 HarmonyOS 可读性策略：正文与标题为 `0.sp`，仅 `displayLarge` 为 `-0.1.sp`，小标签为 `0.05..0.1.sp`；所有数字指标强制开启等宽数字 `tnum` 防止跳动。
   - 设置项、高级筛选、播放偏好与阅读器配置统一采用 **Apple 风格分组内嵌卡片（`RavenGroupedSection`）+ 单屏 `RavenBottomSheet`**，彻底禁止套娃 `AlertDialog`。
   - 交互元素附带物理弹簧按压微缩（默认 `scale = 0.968f`），并原生兼容系统减弱动效与降低透明度开关。
3. **Netflix Cinema（流媒体影院氛围）**
   - **视频站点首页（`MediaKind.VIDEO`）**：全出血 Hero Banner 轮播（`430dp`）+ 顶部状态栏暗角与受限环境光（`alpha <= 0.18f`）+ 底部多段渐隐融黑 + 纯白高对比主 CTA「播放」与毛玻璃次 CTA「+ 稍后看」+「继续观看」横向货架（`2.5dp` 绯红底条）+ Top 10 超大排行货架 + 分类横向片单。
   - **漫画 / 写真站点首页（`MediaKind.COMIC` / `MediaKind.PHOTO`）**：无边框原生宽高比瀑布流 `LazyVerticalStaggeredGrid`（按宽度自动 `2–6` 列）+ 置顶紧凑续读卡 + 多本未完成作品“继续阅读”横排 + 随滚动自动收起的单行语言筛选栏（`RavenLanguageBar`）。
   - **资料库统一呈现**：订阅更新、下载与收藏默认瀑布流，并共用 `LibraryCollectionLayoutButton` 切换为列表；标签与作者长按打开操作 Sheet（复制、订阅、编辑译名、屏蔽、单站/跨站搜索），作品详情末尾展示相似推荐。

---

## 2. 完整 Design Token 参考

所有视觉令牌集中在 `:core:designsystem` 的 `com.raven.app.core.designsystem.theme` 包中。业务代码通过 `RavenTheme.colors`（等价于 `LocalRavenColors.current`）与 `MaterialTheme.typography` / `RavenShapes` 消费，**严禁硬编码 `Color(0x...)`**。

### 2.1 `RavenTheme` 与 `CompositionLocal` 体系（`RavenTheme.kt`）

```kotlin
RavenTheme(
    reduceTransparency = appSettings.reduceTransparency,
    uiSoundEffectsEnabled = appSettings.uiSoundEffectsEnabled,
    safeCoverMode = safeCoverMode,
) {
    CompositionLocalProvider(
        LocalRavenImageRequestDecorator provides ::ravenImageRequestDecorator,
    ) {
        // 应用内容
    }
}
```

| 提供器 / 访问器 | 类型 | 默认值 / 来源 | 说明 |
|---|---|---|---|
| `LocalRavenColors` / `RavenTheme.colors` | `RavenExtendedColors` | `RavenColors` 语义色板 | 扩展 OLED 色板（含 `canvas` / `surface1..3` / `hairline` / `crimson` / `crimsonFill` / `errorFill` 等） |
| `LocalReduceTransparency` / `RavenTheme.reduceTransparency` | `Boolean` | `false`（来自 DataStore `reduce_transparency`） | 为 `true` 时将 API 31+ 模糊毛玻璃降级为 `#121216 @ 92%` 暗色遮罩 |
| `LocalMotionReduced` / `RavenTheme.motionReduced` | `Boolean` | 读取系统 `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` | 为 `true` 时弹簧退化为 `snap()`、关闭 Shimmer 动画/Hero 自动轮播/图片 Crossfade |
| `LocalSafeCoverMode` / `RavenTheme.safeCoverMode` | `Boolean` | `false`（会话级 Boss Key 一键切换） | **Boss Key（一键封面模糊 / 安全封面模式）**：开启后，`RavenImage`（`allowPrivacyBlur = true`）在 API 31+ 应用模糊效果，在 API 24–30 降级为不透明 Dark Obsidian 遮罩防窥 |
| `RavenTheme.shapes` | `RavenShapes` | `RavenShapes` | 圆角常量与 `RoundedCornerShape` 单例 |

### 2.2 色板令牌（`RavenColors.kt`）

| `RavenColors` 常量 | `RavenExtendedColors` 字段 | 十六进制 / ARGB | 角色与使用约束 |
|---|---|---|---|
| `Canvas` / `Background` | `canvas` | `#FF09090B` | 纯黑曜石 OLED 画布背景 |
| `Surface1` | `surface1` | `#FF121216` | 一级容器：卡片底色、分组内嵌列表容器、未选 Chip、底部导航栏/侧栏 |
| `Surface2` | `surface2` | `#FF1B1B22` | 二级容器：`ModalBottomSheet`、搜索框、图标徽章底、次按钮 |
| `Surface3` | `surface3` | `#FF24242D` | 三级高亮：已选容器、滑块未激活轨道、按压态/顶层浮层 |
| `Hairline` | `hairline` | `#14FFFFFF`（`#FFFFFF @ 8%`） | Apple HIG `0.5dp`–`1dp` 半透明发丝分割线与卡片描边 |
| `RimHighlight` | `rimHighlight` | `#1FFFFFFF`（`#FFFFFF @ 12%`） | 毛玻璃表面顶部高光描边 |
| `OutlineSubtle` | `outlineSubtle` | `#FF2A2A33` | 控件不透明描边回退（如 `OutlinedButton`、`Switch` 边框） |
| `InkPrimary` | `inkPrimary` | `#FFF5F5F7` | 主标题、主正文、激活图标（苹果柔白，减轻 OLED 炫光） |
| `InkSecondary` | `inkSecondary` | `#FF9E9EA8` | 副标题、元数据、未选中导航项 |
| `InkTertiary` | `inkTertiary` | `#FF868692` | 时间戳、占位提示、禁用文字、拖拽把手（在 `Canvas`/`Surface1`/`Surface2` 上均满足 `>= 4.66:1` WCAG AA） |
| `Crimson` | `crimson` | `#FFFF4D58` | **Raven Crimson** 品牌绯红（激活导航图标/进度条/焦点光标/开关轨道；严禁铺满整屏背景） |
| `CrimsonFill` | `crimsonFill` | `#FFD02835` | **WCAG AA 填充绯红**（与 `InkPrimary #F5F5F7` 对比度 **`4.78:1` AA**），专用于绯红填充主按钮与未读角标 `RavenPopBadge` |
| `PrimaryCtaContainer` | `primaryCtaContainer` | `#FFF5F5F7` | Netflix 风格高对比主按钮背景（播放/重试/选中 Chip） |
| `PrimaryCtaInk` | `primaryCtaInk` | `#FF09090B` | 主按钮纯黑文字/图标 |
| `SecondaryCtaContainer` | `secondaryCtaContainer` | `#FF1B1B22 @ 78%` | Hero 次按钮（稍后看）半透底色，配合 `RimHighlight` 描边 |
| `SecondaryCtaInk` | `secondaryCtaInk` | `#FFF5F5F7` | 次按钮文字 |
| `FrostedSurfaceOverlay` | `frostedSurfaceOverlay` | `#FF121216 @ 78%` | 毛玻璃覆盖层参考色 |
| `FrostedFallbackScrim` | `frostedFallbackScrim` | `#FF121216 @ 92%` | API 24–30 或 `reduceTransparency = true` 时的毛玻璃降级底色 |
| `ScrimTop` | `scrimTop` | `#0009090B` | 顶部全透明渐隐起点 |
| `ScrimBottom` | `scrimBottom` | `#FF09090B` | 底部与画布无缝融合的暗角终点 |
| `BadgeBackdrop` | `badgeBackdrop` | `#CC09090B`（`80%`） | 海报角标（时长、页数、元数据胶囊）底色 |
| `Success` | `success` | `#FF30D158` | 成功状态（下载完成、已登录、校验通过） |
| `Warning` | `warning` | `#FFFFD60A` | 警告状态（计费网络暂停、限速、待迁移） |
| `Error` | `error` | `#FFFF453A` | 错误文字、图标与语义警示色 |
| `ErrorFill` | `errorFill` | `#FFD2281C` | **WCAG AA 填充危险色**（与 `InkPrimary #F5F5F7` 对比度 **`4.75:1` AA**），专用于 `RavenDangerButton` 等破坏性填充按钮 |
| `ShimmerBase` / `ShimmerHighlight` | `shimmerBase` / `shimmerHighlight` | `#FF16161C` / `#FF262630` | 暗色骨架屏微光渐变起止色 |
| `LightRimTop` / `LightRimBottom` | `lightRimTop` / `lightRimBottom` | `#2EFFFFFF` / `#0AFFFFFF` | 顶部/底部光学折射边（白色 18% / 4%） |
| `InteractiveGlow` / `AccentGlow` | `interactiveGlow` / `accentGlow` | `#26FFFFFF` / `#38FF4D58` | 指针互动光（白色 15%）与绯红焦点光晕（22%） |
| `FloatingBarScrim` | `floatingBarScrim` | `#E0121216` | 浮动导航/Sheet 半透明背景 |
| `AMBIENT_GLOW_MAX_ALPHA` | —（常量） | **`0.18f`** | Hero/详情页顶部环境光不透明度硬上限 |

> **Material 3 映射要点（`RavenDarkColorScheme`）**：`primary = Crimson`、`secondary = PrimaryCtaContainer`、`onSecondary = PrimaryCtaInk`、`background = Canvas`、`surface = Surface1`、`surfaceVariant = Surface2`、`surfaceTint = Color.Transparent`、`outline = OutlineSubtle`、`outlineVariant = Hairline`、`errorContainer = #3B1517`、`onErrorContainer = #FFB4AB`。

### 2.3 排版字阶与等宽数字（`RavenTypography.kt`）

全站使用系统默认无衬线字体 `FontFamily.SansSerif`（不打包额外字体文件），采用 **HarmonyOS 可读性字距策略**（去强负字距压缩，正文与标题均为 `0.sp`，仅超大 `displayLarge` 为 `-0.1.sp`，小标签 `0.05..0.1.sp`），并针对 200% 系统字体缩放预留合理行高：

| Material 3 样式 | `FontWeight` | `fontSize` | `lineHeight` | `letterSpacing` | 典型场景 |
|---|---|---:|---:|---:|---|
| `displayLarge` | `Bold` | `40.sp` | `46.sp` | `-0.1.sp` | Top 10 排行大号数字基座 |
| `displayMedium` | `Bold` | `32.sp` | `38.sp` | `0.sp` | 大屏展示标题 |
| `displaySmall` | `Bold` | `28.sp` | `34.sp` | `0.sp` | 引导/总览主标 |
| `headlineLarge` | `Bold` | `26.sp` | `32.sp` | `0.sp` | 详情页主标题 |
| `headlineMedium` | `Bold` | `22.sp` | `28.sp` | `0.sp` | Hero Banner 标题 |
| `headlineSmall` | `SemiBold` | `19.sp` | `25.sp` | `0.sp` | 次级页主标 |
| `titleLarge` | `SemiBold` | `18.sp` | `24.sp` | `0.sp` | `RavenTopBar`、`RavenSectionHeader`、`RavenBottomSheet` / `RavenDialog` 标题 |
| `titleMedium` | `SemiBold` | `15.sp` | `20.sp` | `0.sp` | `RavenVideoCard` 标题 |
| `titleSmall` | `SemiBold` | `13.sp` | `18.sp` | `0.sp` | `RavenGalleryCard`、`RavenCompactMediaRow` 标题 |
| `bodyLarge` | `Normal` | `16.sp` | `23.sp` | `0.sp` | `RavenGroupedRow` 主文案、正文段落 |
| `bodyMedium` | `Normal` | `14.sp` | `20.sp` | `0.sp` | 搜索框输入、空态/错误说明、弹窗正文 |
| `bodySmall` | `Normal` | `12.sp` | `17.sp` | `0.sp` | 卡片元数据、分组副标题、脚注 |
| `labelLarge` | `SemiBold` | `14.sp` | `18.sp` | `0.sp` | `RavenButton`、站点切换胶囊、筛选 Chip、滑块数值 |
| `labelMedium` | `Medium` | `12.sp` | `16.sp` | `0.05.sp` | 分组节标题、查看全部按钮、`RavenTabularTextStyle` 基础样式 |
| `labelSmall` | `Medium` | `11.sp` | `14.sp` | `0.1.sp` | 底部导航栏 / `NavigationRail` / `NavigationDrawer` 标签 |

**等宽数字强制规范（`RAVEN_TABULAR_FONT_FEATURE = "tnum"`）**：
- 凡涉及动态刷新或纵向对齐的数字——**视频时长（`12:34`）、阅读页码（`14 / 120`）、观看/收藏数、字节大小（`1.5 MB`）、下载进度、倍速/音量/亮度 HUD、未读角标、Top 10 排名**——**必须**使用 `RavenTabularTextStyle` 或对任意样式调用 `.tabular()`（即 `copy(fontFeatureSettings = "tnum")`）。
- **可变字体与光学行高（`RavenTypography.kt`）**：全站统一接入 `RavenLineHeightStyle`（光学居中不裁切）；提供 `RavenVariableFontSpec` 与带量化缓存的 `rememberRavenInterpolatedTextStyle` / `rememberRavenEmphasisTextStyle`（API 26+ 绑定系统可变字重/字宽轴，API < 26 或异常 ROM 优雅回退 `FontFamily.SansSerif`），已用于顶栏折叠标题、分段 Tab 与双栏选中项强调。

### 2.4 形状几何（`RavenShapes.kt`）

采用 HarmonyOS Design Z 轴分层圆角体系：

| 常量 | 半径 / 形状 | 映射至 `MaterialShapes` | 适用组件 |
|---|---|---|---|
| `MicroRadius` / `MicroShape` | `4.dp` | — | 微小角标/分割装饰 |
| `BadgeRadius` / `BadgeShape` | `6.dp` | `extraSmall` | 封面角标（时长 / `42P` 页数） |
| `SmallRadius` / `SmallShape` | `8.dp` | — | 紧凑徽章/次级标签 |
| `ControlRadius` / `ControlShape` | `12.dp` | `small` | 列表缩略图、分组图标底框、输入框、骨架屏条块 |
| `CardRadius` / `CardShape` | `16.dp` | `medium` | 视频/图集卡片、`RavenCompactMediaRow`、`RavenGroupedSection` |
| `ButtonRadius` / `ButtonShape` | `20.dp` | — | `RavenPrimaryButton` / `RavenSecondaryButton` / `RavenDangerButton` / `RavenTextButton` |
| `DialogRadius` / `DialogShape` | `28.dp` | `large` | `RavenDialog` 家族、宽屏居中 `RavenBottomSheet` |
| `SheetRadius` / `SheetShape` | `32.dp`（仅 `topStart` / `topEnd`） | `extraLarge` | 底部锚定 `RavenBottomSheet`（`BindSheet`） |
| `PillShape` | `CircleShape` | — | 站点切换胶囊、搜索框、筛选 Chip、`RavenIconButton`、`RavenVisualHud`、`RavenStatusPill` |

### 2.5 动效、磨砂与环境光（`RavenMotion.kt`）

| API | 关键参数与行为 | 兼容与降级规则 |
|---|---|---|
| `RavenMotion.HarmonyDecelerationEasing` | HarmonyOS 官方 Friction 曲线 `CubicBezierEasing(0.2f, 0.0f, 0.1f, 1.0f)`，用于页面 push/pop、Tab、Sheet/Dialog 转场（旧别名 `AppleDecelerationEasing` 已 `@Deprecated` 并委托至此） | `LocalMotionReduced.current == true` 时统一 `snap()` |
| `responsiveSpringSpec` / `interactiveSpringSpec` / `gentleSpatialSpringSpec` | 三组物理重力弹簧，用于手势跟手、按压回弹与可中断切换 | 减弱动效时退化为 `snap()` |
| `Modifier.ravenSpringPress(interactionSource, pressedScale = 0.968f, enabled)` | 弹簧按压缩放 `1.0f -> 0.968f`，传 `interactionSource` 时与 `clickable` 联动 | `LocalMotionReduced.current == true` 时降级为 `snap()`；Disabled 无缩放 |
| `Modifier.ravenSpringTilt(interactionSource, maxTiltDegrees = 3.0f, enabled)` | 3D 触点起源弹簧微倾（仅改 `rotationX`/`rotationY`/`cameraDistance`，与 `ravenSpringPress` 正交叠加），已接入 `RavenVideoCard` / `RavenGalleryCard` | `LocalMotionReduced` 时归零；角度强制钳制 `<= 8°` |
| `Modifier.ravenInteractiveLight(interactionSource, shape, enabled, glowColor)` | HarmonyOS 指针起源径向互动光 + 顶部高光描边，同时响应 **Press / Mouse Hover / Keyboard Focus** | Disabled 无光效；`LocalMotionReduced` 时直接切换 |
| `RavenAmbientBackdrop`（`RavenAmbientBackdrop.kt` + `motion/RavenAgslShaders.kt` + `motion/RavenStardust.kt`） | 确定性星尘（上升视差漂移 + 闪烁）与 7 秒 Crimson 呼吸光晕；API 33+ 且非降低透明度时升级为 **AGSL `RuntimeShader` 弥散流体光晕 + 细微胶片颗粒噪点**，独立图层 + ~30fps 节流，已接入 `RavenAppLockOverlay` 与 `RavenEmptyState` | 光晕 alpha 钳制 `<= 0.18f`；API < 33 或 `LocalReduceTransparency` 回退径向渐变；`LocalMotionReduced` 时定格零循环 |
| `RavenWindowBlurEffect`（`RavenWindowBlur.kt`） | API 31+ 跨进程窗口背景模糊（`Window.setBackgroundBlurRadius` + `FLAG_BLUR_BEHIND` + `WindowManager.isCrossWindowBlurEnabled` 动态监听），已接入 `RavenDialog` 与 `RavenBottomSheet`（含宽屏居中面板） | API < 31、系统关闭跨窗模糊或 `LocalReduceTransparency` 时自动退回暗色遮罩，dispose 时还原窗口属性 |
| `RavenHapticComposer`（`RavenFeedback.kt`） | Android 11+ (API 30+/31+) `VibrationEffect.Composition` 精密硬件触感编码（按效应探测 `areAllPrimitivesSupported`，编排 `THUD`/`LOW_TICK`/`CLICK`/`TICK`/`QUICK_RISE` 多段曲线；需 `VIBRATE` 权限） | API < 30、无权限或硬件不支持对应 LRA 原语时优雅降级至 `HapticFeedback` |
| `RavenShimmerText` / `RavenSlidingText`（`RavenTextEffects.kt`） | 周期性扫光文字（间歇期零帧回调，已接入 `RavenStatusPill(pulsing = true)` 与搜索进行中横条）与逐字错峰滑入滑出（已接入 Hero 稍后看/已加入 CTA） | 减弱动效时退化为静态文本；无障碍始终暴露最新文案 |
| `RavenHighlightContainer` + `Modifier.ravenHighlightTarget`（`RavenSharedHighlight.kt`） | 共享弹簧滑块原语（对相对位移差 `delta` 做弹簧动画，列表滚动零拖尾、切换可打断接力），已内置于 `RavenFilterChipRow` | 仅滑动期间投票高刷；减弱动效时直接切换胶囊底色 |
| `RavenAnimatedCounter`（`RavenStates.kt`） | 逐位滚动里程表计数器（按右对齐位槽驱动，仅变动位沿增减方向弹簧滚动） | `LocalMotionReduced` 时直显终态；无障碍仅读最新完整值 |
| `RavenAppLockOverlay`（`RavenAppLockOverlay.kt`） | PIN 输错采用**高刚度低阻尼物理弹簧衰减抖动**（带初速度冲量回弹归零，`resolvePinErrorShakeSpec`），配合圆点填入/清除微弹与键帽按压微交互 | `LocalMotionReduced` 时瞬时归位；仅在弹簧运行与按压期间投票高刷 |
| `Modifier.ravenFrostedSurface` / `RavenFrostedBox` | 五档光学毛玻璃（`ULTRA_THIN` -> `ULTRA_THICK`）+ 顶部高光折射边，不模糊前景文字与图标 | `API < 31` 或 `reduceTransparency = true` 时降级为 `FrostedFallbackScrim`（`#121216 @ 92%`）+ `Hairline` |
| `Modifier.ambientHeroGlow(tint = Crimson, alpha = 0.14f)` | Hero 与详情顶栏共享径向微光，中心为 `(0.68w, 0.18h)` | 光晕透明度上限为 `0.18f`，降低透明度时关闭 |
| `rememberRavenCoverTint(coverUrl, siteId)` | 首页、音频详情与图集详情共用分站装饰器和封面取色 | 降低透明度、Boss Key 或封面为空时跳过取色 |
| `RavenMotion.mediaChromeEnter/Exit` | 播放器与阅读器的悬浮控件共用 160 ms 淡入和 120 ms 淡出 | 减弱动效时直接切换 |
| `extractAmbientCoverColor(bitmap, fallback = Crimson)`（`RavenAmbientColor.kt`） | 零第三方依赖纯 Kotlin 16×16 网格采样封面主色，结合 **HCT 感知亮度（Tone `46..60`）与 WCAG 对比度约束**（`harmonizeAmbientTintForObsidian` / `ensureMinimumContrastOnObsidian`） | 空图/回收/纯灰图自动回退 `fallback`；仅驱动 Hero/详情 `ambientHeroGlow`，绝不改写 `MaterialTheme.colorScheme.primary` |

### 2.6 纯 Kotlin 格式化工具（`RavenFormatters.kt`）

与 `tnum` 搭配使用，全部区域无关、可纯 JVM 单测：
- 宽高比常量：`VIDEO_ASPECT_RATIO = 16f / 9f`、`DEFAULT_GALLERY_ASPECT_RATIO = 0.72f`、`MIN_ASPECT_RATIO = 0.45f`、`MAX_ASPECT_RATIO = 2.2f`。
- `formatDuration(seconds: Int?)` / `formatDurationMs(durationMs: Long)`：`MM:SS` 或 `H:MM:SS`（负数/`null` 返回 `""`）。
- `formatCount(count: Long?)`：紧凑计数（`999`、`1K`、`1.2K`、`12.5K`、`1.5M`、`2.3B`）。
- `formatByteSize(bytes: Long)`：1024 进制字节格式化（`0 B`、`512 B`、`1.5 MB`、`2.4 GB`）。
- `clampAspectRatio(aspectRatio, defaultRatio, minRatio, maxRatio)`：防异常封面比例撑爆瀑布流。
- `formatPageCount(pageCount: Int?)`（如 `"42P"`）与 `formatPageProgress(currentPage, totalPages)`（如 `"14 / 120"`）。

### 2.7 节奏与状态反馈（Rhythm & State Feedback）

按压反馈在手势开始时触发。动画时长用于描绘状态变化，实际响应速度通过界面测试和设备测量确认。

| 令牌 | 值 | 用途 |
|---|---:|---|
| `LABEL_EXIT_MS` | `110` | 旧状态文字的淡出与位移 |
| `LABEL_SWAP_MS` | `180` | 新状态文字的淡入与位移 |
| `CONTENT_REVEAL_MS` | `260` | 稳定内容的入场动画 |
| `STAGGER_STEP_MS` / `STAGGER_MAX_ITEMS` | `34` / `8` | 入场错峰间隔与可动画项上限 |
| `TAB_TRANSITION_DURATION_MS` / `PUSH_TRANSITION_DURATION_MS` | `220` / `320` | 顶级切换与压栈页面 |

1. 异步任务在操作附近显示等待与结果。失败时保留可用内容或草稿，并提示如何恢复。
2. `RavenAnimatedLabel` 用于低频状态变化。动画期间只向无障碍服务暴露最新文本。下载百分比等高频数据保持稳定显示。
3. 反馈页分区只在入场时错峰，滚动返回已显示的字段时保持稳定。
4. 系统减弱动效开启时，状态文字和入场分区直接呈现终态。

实现位置：`:core:designsystem` 的 `RavenStateMotion.kt`（`RavenAnimatedLabel`、`rememberStaggeredRevealModifier`、`RavenStaggeredReveal`）与 `theme/RavenMotion.kt`（令牌与 `listStaggerDelayMs`），回归测试见 `RavenMotionRhythmTest`。

### 2.8 高刷与 LTPO 帧率策略

窗口级（`:app` 的 `DisplayRefreshRateController` + `RefreshRateEnvironmentObserver`）：

| 策略 | 触发条件 | 行为 |
|---|---|---|
| `ADAPTIVE_VOTING` | API 36+ 且 `Display.hasArrSupport()` | 不钉死显示模式，由图层按需投票；空闲时面板可降频 |
| `LOCKED_PEAK` | 其他高刷面板 | 锁定同分辨率、不超过系统峰值的最高模式 |
| `SYSTEM_DEFAULT` | 省电模式、系统峰值 ≤ 60Hz、纯视频播放 | 清除窗口偏好，交给系统与 Media3 帧率匹配 |

省电模式切换与 `peak_refresh_rate` 变化会在前台实时重新应用，不依赖 `onResume`。

组件级（`motion/RavenFrameRate.kt`）：

1. **交互与转场动效**用 `Modifier.ravenMotionFrameRate(active)` 投票 `FrameRateCategory.High`（API 35+；更低版本为空操作）。图层只在内容或属性变化的帧投票，静止时不拉高刷新率。已接入：`RavenMorphIcon` 形变、Bloub 情绪形变与点按回弹、Hero 翻页、共享滑块（`RavenHighlightContainer` / `RavenFilterChipRow`）、`RavenSegmentedTabs`、`RavenExpandableSection`、`RavenFloatingToolbar`、`RavenScrollToTopButton`、`RavenVisualHud`、`RavenAppLockOverlay` 弹簧抖动/圆点/键帽、`RavenAdaptiveScaffold` / `RavenListDetailLayout` 分栏过渡、导航转场（`rememberRavenMotionBoost` 在路由变化后保持 520ms）、阅读器条漫自动滚动。
2. **常驻装饰动效**（呼吸点、Bloub 待机、骨架屏流光、星尘与 AGSL 呼吸光晕背景、周期扫光文字）用 `runAmbientFrameLoop` / `runAmbientFrameLoopFor` / `rememberRavenAmbientTime` 按 vsync 整数分频推进：120Hz 下约 60fps，144Hz 下约 72fps，60/90Hz 不分频；数 dp 的点缀与星尘/AGSL 背景用 30fps，扫光文字间歇期不请求帧。这类动效放在独立 `graphicsLayer` 中，逐帧重绘不会重录父图层。
3. **长时间线性进度**（如 Hero 6 秒自动轮播进度条）用 `runSteppedProgress` 定时离散步进（默认 96 步），不要用逐帧 `tween`。
4. 新增无限循环动效时，不要直接用 `rememberInfiniteTransition` 或 `withInfiniteAnimationFrameNanos`，应使用上述工具。动画值只在 `graphicsLayer {}` 或 draw lambda 中读取，避免逐帧重组。

回归测试见 `RavenFrameRateTest` 与 `DisplayRefreshRateSelectorTest`。

### 2.9 Android 12–16 原生窗口、通知与媒体体验升级

| 能力域 | 实现位置 | 核心行为与红线 |
|---|---|---|
| **原生 Splash 无缝退出** | `app/src/main/res/values-v31/themes.xml`、`WindowExperienceController` | Android 12+（API 31+）通过 `SplashScreen.setOnExitAnimationListener` 执行图标缩放 + 淡出无缝衔接首页；不覆写启动图标以兼容伪装 alias；严格遵循系统减弱动效 |
| **广色域（Display P3）与按需 HDR** | `WindowColorModeController`（`MainActivity` / `PlayerActivity`） | API 26+ 在广色域屏幕启用 `COLOR_MODE_WIDE_COLOR_GAMUT`；播放器窗口仅在前台播放、未锁屏、非 PiP、非 `safeCoverMode` 且设备具备有效 HDR 余量（API 34+ `hdrSdrRatio >= 1.05f`）时启用 `COLOR_MODE_HDR` |
| **无缝画中画（PiP）与大屏自适应** | `PlayerActivity`、`WindowExperienceController`、`RavenAdaptiveScaffold`、`RavenListDetailLayout`、`RavenNavHost`、`RavenTutorialOverlay` | API 31+ 补齐 `setAutoEnterEnabled` / `setSeamlessResizeEnabled` / 视口裁剪 `sourceRectHint`（**自动播放绝不自动全屏**）；大屏/自由窗口启用 `resizeableActivity="true"` + `LookaheadScope`/`Modifier.animateBounds` 平滑分栏 + Edge-to-Edge 柔边渐隐；API 34+ 预测性返回（`ravenPredictivePopExitTransition` / `OnBackAnimationCallback`）；搜索与表单页接入 `imeNestedScroll` 键盘手势联动 |
| **原生通知体系与 API 36 `ProgressStyle`** | `DownloadNotifications`、`VideoDownloadService`、`GalleryDownloadService`、`RavenUpdateNotifications` | 统一 24dp 纯白单色矢量小图标与品牌强调色（隐私/伪装态中性化防泄密）；Android 16（API 36）下载通知启用 `Notification.ProgressStyle` 分段实时进度并附带“暂停”快捷 Action，低版本/隐私态优雅回退标准进度条并保持 `VISIBILITY_SECRET` / `setPublicVersion` |
| **MediaSession 封面加载器与 `AudioMiniBar`** | `RavenMediaBitmapLoader`、`PlayerBackgroundPlayback`、`AudioPlaybackController`、`RavenPlaybackService`、`AudioMiniBar` | 复用共享 `OkHttpClient`/站点请求头为系统媒体控制与锁屏稳定渲染封面与动态取色波浪背景（严禁每请求新建 `OkHttpClient`，严格遵守应用锁/无痕/Boss Key/私密库脱敏）；点击音声通知直达当前 `RavenRoute.AudioWork`（须通过应用锁、非伪装会话与 `privateLibrary` 门控）；`AudioMiniBar` 采用悬浮磨砂胶囊与弹簧动效 |
| **锁屏弹簧与 API 30+ 生物识别** | `RavenAppLockOverlay`、`BiometricAuthPolicy`、`MainActivity` | PIN 输错升级为高刚度低阻尼初速度弹簧抖动 + 圆点/键帽微弹；API 30+ 使用 `BiometricManager.canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK)` 与 `BiometricPrompt.Builder.setAllowedAuthenticators`（API 28–29 保持兼容），全程保留伪装标题防泄密与 `FLAG_SECURE` |

---

## 3. `:core:designsystem` 组件速查目录

全部位于 `package com.raven.app.core.designsystem.component`，所有卡片与展示组件均保持**纯无状态（Stateless）**——零内部 `StateFlow`、零内嵌弹窗宿主。

### 3.1 导航与顶栏壳组件（`RavenAdaptiveScaffold.kt`）

| Composable / 符号 | 核心签名与默认参数 | 内置 `testTag` / 关键细节 |
|---|---|---|
| `RavenAdaptiveScaffold` | `(currentDestination: RavenTopDestination, onDestinationSelected, modifier, showNavigation = true, badges = emptyMap(), isIncognito = false, bottomOverlay = null, onExitIncognito = null, content)` | `raven_adaptive_scaffold`、`raven_incognito_strip`、`raven_incognito_exit`；通过 Material 3 Adaptive V2 **`currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)`** 激活三级自适应壳（`< 600dp` `NavigationBar`、`600–1199dp` `NavigationRail`、`>= 1200dp` 永久 `NavigationDrawer`）；无痕条开启时内容区自动挂载 **`Modifier.consumeWindowInsets(WindowInsets.statusBars)`** 消除双倍状态栏黑带；`bottomOverlay` 独占 `Column` 底部槽位承载 `AudioMiniBar` 零覆压；未读徽标采用 WCAG AA `CrimsonFill` |
| `RavenTopDestination` | 枚举 5 项：`HOME` (`首页`/`nav_home`)、`EXPLORE` (`发现`/`nav_explore`)、`SEARCH` (`搜索`/`nav_search`)、`LIBRARY` (`鸦巢`/`nav_library`)、`PROFILE` (`我的`/`nav_profile`) | 每项携带 `route`、`selectedIcon`、`unselectedIcon`、`testTag` 及 `matchesRoute(current)` |
| `RavenTopBar` | `(modifier, title = null, subtitle = null, frosted = false, showBottomHairline = true, applyStatusBarsPadding = true, navigationIcon = null, titleContent = null, actions = {})` | 默认带 `statusBarsPadding()` 与 `heightIn(min = 56.dp)`（开启无痕时由父层 `consumeWindowInsets` 自动去重）；`frosted = true` 自动包 `RavenFrostedBox`；标题带 `semantics { heading() }` |
| `RavenSiteSwitcherPill` | 重载 1：`(site: SiteDescriptor, onClick, modifier, frosted = false)`<br>重载 2：`(shortName: String, mediaKind: MediaKind, onClick, modifier, frosted = false)` | `raven_site_switcher_pill`；强制 `>= 48dp` 触控区 + `ravenSpringPress`；按 `MediaKind`（含 `VIDEO` / `COMIC` / `SERIAL_COMIC` / `PHOTO` / `AUDIO`）区分指示点色与图标 |
| `RavenBrandWordmark` | `(modifier, title = "RAVEN")` | 粗黑紧字距 `RAVEN.`（末尾绯红圆点） |

### 3.2 影院展示、媒体卡片与货架组件

| Composable | 所在文件 | 核心参数与默认行为 | 内置 `testTag` |
|---|---|---|---|
| `RavenHeroBanner` | `RavenHeroBanner.kt` | `(items, onPlayClick, onWatchLaterClick, onItemClick, modifier, isInWatchLater = { false }, primaryActionLabel = "播放", watchLaterLabel = "稍后看", inWatchLaterLabel = "已加入", bannerHeight = 430.dp, ambientTint = Crimson, ambientGlowAlpha = 0.15f, autoAdvanceMillis = 6_000L)` | `raven_hero_banner`, `hero_play_cta`, `hero_watch_later_cta`, `hero_page_indicators`, `hero_pause_toggle` |
| `RavenVideoCard` | `RavenMediaCard.kt` | `(item: MediaItem, onClick, modifier, onLongClick = null, progressFraction = null, badgeText = null, subtitleOverride = null, showMetadata = true)` — 固定 16:9，右下等宽时长角标，底部可选 `2.5dp` 绯红进度条 | `raven_video_card_${item.id}` |
| `RavenRankedVideoCard` | `RavenMediaCard.kt` | `(rank: Int, item: MediaItem, onClick, modifier, onLongClick = null, cardWidth = 204.dp, progressFraction = null, badgeText = null)` — 左侧 `54.sp` 超大等宽排行数字 + 右侧 `RavenVideoCard` | `raven_ranked_card_$rank` |
| `RavenGalleryCard` | `RavenMediaCard.kt` | `(item: MediaItem, onClick, modifier, onLongClick = null, aspectRatioOverride = null, onAspectRatioResolved = null, progressFraction = null, badgeText = null, showCaption = true)` — 原生宽高比（经 `clampAspectRatio` 钳制），图片解码后回传真实比例防跳动，右下角显示 `42P` 页数胶囊 | `raven_gallery_card_${item.id}` |
| `RavenCompactMediaRow` | `RavenMediaCard.kt` | `(item: MediaItem, onClick, modifier, onLongClick = null, subtitle = null, progressFraction = null, badgeText = null, statusContent = null, trailingContent = null)` — 横向列表行（视频缩略图 `118×68dp`，图集 `68×90dp`），用于搜索结果、历史、收藏、片单与下载列表 | `raven_compact_row_${item.id}` |
| `RavenCrimsonProgressBar` | `RavenMediaCard.kt` | `(fraction: Float, modifier, trackHeight = 2.5.dp)` — 续播/续读底条 | — |
| `RavenSectionHeader` | `RavenSectionHeader.kt` | `(title, modifier, subtitle = null, actionLabel = null, onActionClick = null)` — 右侧可选 `>= 48dp`「查看全部」箭头按钮 | — |
| `RavenHorizontalShelf` | `RavenSectionHeader.kt` | `(modifier, title = null, subtitle = null, actionLabel = null, onActionClick = null, state = rememberLazyListState(), contentPadding = horizontal(16.dp), itemSpacing = 12.dp, content: LazyListScope.() -> Unit)` | — |

### 3.3 搜索、筛选、分组列表与底部表单组件

| Composable | 所在文件 | 核心参数与典型用法 | 内置 `testTag` |
|---|---|---|---|
| `RavenSearchField` | `RavenSearchField.kt` | `(query, onQueryChange, modifier, placeholder = "搜索作品、标签、作者…", onSearch = null, onClear = null, enabled = true, readOnly = false, trailingContent = null)` — 全应用**唯一**搜索胶囊（`Surface2`、`heightIn(min = 48.dp)`、聚焦绯红描边与光标、一键清空） | `raven_search_field`, `raven_search_clear` |
| `RavenSegmentedTabs` | `RavenSegmentedTabs.kt` | 搜索模式、发现和片库共用等宽标签、滑动选中底板与键盘焦点提示。窄屏或大字体时可横向滚动 | 调用方通过 `itemModifier` 提供 |
| `RavenFilterChip` / `RavenFilterChipRow` | `RavenFilterChipRow.kt` | 胶囊筛选条（选中态纯白高对比 `PrimaryCtaContainer/Ink`，未选 `Surface1 + Hairline`，保证 `>= 48dp` 触控区与 `ravenSpringPress`） | — |
| `RavenLanguageBar` | `RavenLanguageBar.kt` | `(selected: ComicLanguage, onSelected, modifier, visible = true, languages = ComicLanguage.entries, showBottomHairline = true)` — 带 `AnimatedVisibility` 垂直折叠的单行语言条（`全部 / 中文 / 日文 / 中＋日`），用于声明 `SiteCapability.LANGUAGE_FILTER` 的漫画站 | `raven_language_bar`, `lang_pill_${language.name.lowercase()}` |
| `RavenGroupedSection` | `RavenGroupedList.kt` | `(modifier, title = null, footer = null, content: ColumnScope.() -> Unit)` — 圆角内嵌分组卡（`Surface1`、`RavenShapes.CardRadius = 16dp`、`0.5dp Hairline`） | — |
| `RavenGroupedDivider` | `RavenGroupedList.kt` | `(modifier, insetWithIcon = false)` — 分组行间 `0.5dp` 细线（带图标时缩进 `60.dp`，否则 `16.dp`） | — |
| `RavenGroupedRow` | `RavenGroupedList.kt` | `(title, modifier, subtitle = null, value = null, icon = null, iconTint, iconContainerColor, showChevron = false, destructive = false, enabled = true, onClick = null, trailingContent = null)` — 最小高度 `52.dp`，右侧 `value` 自动 `.tabular()` | — |
| `RavenGroupedSwitchRow` | `RavenGroupedList.kt` | `(title, checked, onCheckedChange, modifier, subtitle = null, icon = null, ...)` — 整行可点 `Role.Switch`，激活轨道为 `Crimson` | — |
| `RavenGroupedSliderRow` | `RavenGroupedList.kt` | `(title, value, onValueChange, valueLabel, modifier, subtitle = null, icon = null, valueRange = 0f..1f, steps = 0, enabled = true, onValueChangeFinished = null)` — 右上角实时等宽读数 + 绯红轨道滑块 | — |
| `RavenBottomSheet` / `RavenSheetSurface` | `RavenBottomSheet.kt` | `(onDismissRequest, modifier, sheetState, presentation = Bottom/Center/Auto, detent = Auto/Medium/Large/Fixed(dp), title, subtitle, trailingAction, contentPadding, dismissOnScrimClick = true, confirmValueChange, content)` — `Surface2`、`32dp` 顶圆角（宽屏居中 `28dp` / 最大宽 `480dp`）、支持 Esc 关闭、自带 `navigationBarsPadding()` + `imePadding()` | `raven_bottom_sheet` |
| `RavenButton` 家族 + `RavenButtonRow` | `RavenButton.kt` | `RavenPrimaryButton`（Crimson / Cta）、`RavenSecondaryButton`、`RavenTextButton`、`RavenIconButton`、`RavenDangerButton`；三档高度 `Small(40dp)/Medium(48dp)/Large(52dp)`、单按钮最大 `448dp`、双按钮等宽 `12dp` 间距、三按钮及以上纵向 `12dp` 排列、内置 Loading/Success/Hover/Focus 与触感反馈 | — |
| `RavenDialog` 家族 | `RavenDialog.kt` | `RavenDialog`、`RavenAlertDialog`、`RavenConfirmDialog`、`RavenInputDialog`、`RavenLoadingDialog`；宽度 `min(屏宽-32dp, 400dp)`、最大高度 `90%`、圆角 `28dp`、Esc 关闭、高风险 `destructive = true` 默认禁用点击遮罩误关 | `raven_dialog` |

#### Sheet vs Dialog 选型表（强制约束）

| 场景类型 | 选用组件 | 规则 |
|---|---|---|
| 高风险确认（删除、清空、登出、覆盖、重置） | `RavenConfirmDialog` / `RavenAlertDialog(destructive = true)` | 强打断模态，默认禁用 scrim 误关，主操作用 `RavenDangerButton` |
| 单字段轻量输入（重命名、新建片单） | `RavenInputDialog` | 自动请求键盘焦点，支持回车确认与 Esc 取消 |
| 筛选、排序、片单选择、轻量操作菜单 | `RavenBottomSheet(presentation = Bottom, detent = Medium/Auto)` | 手机底部弹出，支持拖拽与点击遮罩关闭 |
| 登录/Cookie 导入、PIN 设置、网络诊断、更新详情 | `RavenBottomSheet(presentation = Center)` | 手机端底部弹出；折叠屏/平板/桌面（`>= 600dp`）自动居中为 `480dp` 面板 |
| 多窗口自适应断点（`RavenWindowClass`） | `RavenLayout.kt` / `rememberRavenWindowClass()` | `COMPACT(<600dp)` 底栏、`MEDIUM(600-839dp)` Rail、`EXPANDED(840-1199dp)` Rail/双栏、`LARGE(>=1200dp)` Permanent Drawer |

### 3.4 媒体浮层、分站图片与状态反馈组件

| Composable | 所在文件 | 核心参数与关键设计 | 内置 `testTag` |
|---|---|---|---|
| `RavenVisualHud` | `RavenVisualHud.kt` | `(visible: Boolean, icon: ImageVector, label: String, modifier, progress: Float? = null, accentColor = InkPrimary)` — 播放器亮度/音量/快进/倍速、阅读器亮度/缩放的居中毛玻璃胶囊 HUD，进度条 `108×4dp`，文案强制 `tnum` | `raven_visual_hud` |
| `RavenImage` + `LocalRavenImageRequestDecorator` | `RavenImage.kt` | `RavenImage(url, modifier, siteId = null, contentDescription = null, contentScale = Crop, crossfadeMillis = 180, placeholderTopColor = surface2, placeholderBottomColor = surface1, showErrorIcon = true, allowPrivacyBlur = true, onAspectRatioResolved = null)` — 通过 `LocalRavenImageRequestDecorator` 注入 `:core:network` 的 `::ravenImageRequestDecorator`（附加 `RavenImageExtras.SiteIdKey`、站点 Referer/UA 与分站缓存键）；同时消费 `LocalSafeCoverMode`（Boss Key 开启时 API 31+ 模糊，API 24–30 覆暗色遮罩） | `raven_image_ready`, `raven_image_error` |
| `RavenFloatingToolbar` + `RavenToolbarAction` | `RavenFloatingToolbar.kt` | 悬浮毛玻璃胶囊操作栏（`RavenFrostedBox` + `PillShape` + `LightRimTop` 折射边 + `>= 48dp` 动作区），支持选中计数胶囊、取消选择、水平滚动与 `LocalReduceTransparency` 降级，用于收藏/下载/片单/本地库等批量整理 | `raven_floating_toolbar`, `raven_floating_toolbar_action_${action.id}` |
| `Modifier.ravenDragMultiSelect` + `computeDragSelectRange` | `RavenDragMultiSelect.kt` | 长按滑动连续多选修饰符，内置 `LazyListState` / `LazyGridState` / `LazyStaggeredGridState` 与自定义命中解析重载；跨条目时通过 `LocalRavenFeedback` 触发轻触感反馈 | — |
| `RavenStatusPill` | `RavenStates.kt` | `(text, modifier, tone: RavenStatusTone = NEUTRAL, icon = null, tabular = true)` — 支持 `NEUTRAL` / `ACCENT` / `SUCCESS` / `WARNING` / `ERROR` 五种语义胶囊 | — |
| `RavenEmptyState` | `RavenStates.kt` | `(title, message, modifier, icon = Icons.Outlined.Inbox, actionLabel = null, onActionClick = null)` | `raven_empty_state` |
| `RavenErrorState` | `RavenStates.kt` | `(message, onRetry, modifier, title = "加载失败", retryLabel = "重试", secondaryActionLabel = null, onSecondaryActionClick = null)` — 支持第二操作按钮（如「前往登录」） | `raven_error_state`, `raven_error_retry` |
| `RavenLoadingSkeleton` 家族 | `RavenStates.kt` | `rememberRavenShimmerBrush()`、`RavenSkeletonBox`、`RavenVideoCardSkeleton`、`RavenGalleryCardSkeleton`、`RavenCompactRowSkeleton`、`RavenLoadingSkeleton(rowCount = 5)` | `raven_loading_skeleton` |

### 3.5 典型用法片段（Apple HIG 分组 Sheet + 分站图片）

```kotlin
// 1. 单屏分组 BottomSheet（替代递归 AlertDialog）
RavenBottomSheet(
    onDismissRequest = onDismiss,
    title = "播放偏好",
    subtitle = activeSite.displayName,
) {
    RavenGroupedSection(title = "播放行为") {
        RavenGroupedSwitchRow(
            title = "手动播放自动全屏",
            subtitle = "仅手动点击播放时按视频方向全屏（自动播放不触发）",
            checked = prefs.autoFullscreen,
            onCheckedChange = onToggleAutoFullscreen,
        )
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "默认倍速",
            value = prefs.defaultSpeed,
            valueRange = 0.5f..2.5f,
            steps = 7,
            valueLabel = "${prefs.defaultSpeed}x",
            onValueChange = onSpeedChange,
        )
    }
}

// 2. 分站图片加载（务必传 siteId，确保同域名不同站点缓存隔离与正确 Referer）
RavenImage(
    url = item.coverUrl,
    siteId = item.siteId,
    contentDescription = item.title,
    modifier = Modifier.fillMaxSize(),
)
```

### 3.6 响应式媒体网格、宽屏双栏与折叠屏姿态适配

| 屏幕可用宽度 (`maxWidth`) | 漫画/写真瀑布流 `computeGalleryGridColumns` | 16:9 视频网格 `computeVideoGridColumns` |
|---|---:|---:|
| `< 600dp`（手机竖屏） | **2 列** | **2 列** |
| `600dp .. 839dp`（折叠屏展开 / 小平板） | **3 列** | **3 列** |
| `840dp .. 959dp` | **4 列** | **3 列** |
| `960dp .. 1023dp` | **4 列** | **4 列** |
| `1024dp .. 1279dp`（横屏平板） | **5 列** | **4 列** |
| `>= 1280dp`（大屏平板 / 桌面窗口） | **6 列** | **5 列** |

#### 宽屏双栏主从视图
- **公共双栏容器（`RavenListDetailLayout`）**：已覆盖设置页（`SettingsScreen`）、资料库主页（`LibraryHubScreen`）与发现页（`ExploreScreen`）。
- **媒体详情双栏**：视频播放器（`VideoPlayerScreen`，`>= 840dp`）、音声作品页（`AudioWorkScreen`，`>= 600dp`）以及图集/漫画详情页（**`GalleryDetailScreen`**，`containerMaxWidth >= RavenLayout.BREAKPOINT_LG_DP.dp` 即 **`>= 840dp`** 时采用左 38% 封面/主操作区 + 右 62% 详情/章节/标签/推荐区双栏布局）。

#### 折叠屏 Tabletop / Book 姿态适配（`androidx-window:1.3.0` + `windowPosture`）
- **播放器 Tabletop 桌面态（`PlayerTabletopControlDeck`，`feature/player/.../PlayerTabletopDeck.kt`）**：当折叠屏进入水平半折桌面姿态（`currentWindowAdaptiveInfo().windowPosture.isTabletop`）时，视频画面固定在铰链上半屏零遮挡播放，下半屏呈现专用的进度条、快进/快退、跳过片头、倍速/清晰度/队列与时间书签操作台。
- **阅读器 Book 书本态（`rememberBookPostureSplit` / `computeBookPostureSplit`，`feature/reader/.../ReaderErgonomics.kt`）**：监听 `windowPosture.hingeList` 中的垂直分离铰链（`hinge.isVertical`），当左右两侧可用宽度均 `>= 120dp` 时返回精确的 `BookPostureSplit(leftPaneWidthDp, hingeWidthDp, rightPaneWidthDp)`，双页模式自动避开中缝折痕渲染。

---

## 4. 导航架构与 3-Activity 拓扑规范

### 4.1 3-Activity 零堆栈泄漏拓扑

Raven 用清晰的 **3-Activity 边界** 彻底消除了旧版多 Activity 无限堆叠的问题：

```mermaid
flowchart LR
    EXT["外部应用 ACTION_SEND (text/plain)"] -->|onNewIntent| MAIN

    subgraph MAIN["MainActivity (singleTop · Edge-to-Edge)"]
        SHELL["RavenAppShell<br/>RavenAdaptiveScaffold (<600dp Bar / 600-1199dp Rail / >=1200dp Drawer)"]
        NAV["Type-Safe NavHost (31 条 RavenRoute)<br/>Browse · Library · GalleryDetail · Reader · AudioWork · Settings"]
        SHEET["SharedLinkConfirmationSheet<br/>(SiteRegistry.resolveLinkFromText)"]
        SHELL --> NAV
    end

    subgraph PLAYER["PlayerActivity (singleTop · API 26+ PiP)"]
        PVM["PlayerViewModel + VideoPlayerScreen<br/>相关视频/队列全程 in-place 原地切换"]
    end

    subgraph AUTH["SiteAuthActivity (FLAG_SECURE · :feature:settings)"]
        FSM["7 状态 WebView 官方登录 FSM<br/>(SiteAuthPhase · 退出彻底清空 Cookie/缓存)"]
    end

    MAIN -->|"PlayerLaunchArgs + FLAG_ACTIVITY_SINGLE_TOP"| PLAYER
    PLAYER -->|"onNewIntent -> viewModel.open(nextArgs)"| PLAYER
    PLAYER -->|"MainActivityIntentContract<br/>CLEAR_TOP | SINGLE_TOP + finish()"| MAIN
    MAIN -->|"SiteAuthActivity.createIntent(siteId)"| AUTH
    AUTH -->|"RESULT_OK / RESULT_CANCELED"| MAIN
```

#### 三个 Activity 的硬性职责与安全不变量

1. **`MainActivity`**（`app/src/main/kotlin/com/raven/app/MainActivity.kt`，`launchMode="singleTop"`、`windowSoftInputMode="adjustResize"`）：
   - `onCreate` 首行启用 `enableEdgeToEdge` 透明暗色状态栏与导航栏，根部挂载 `RavenTheme(reduceTransparency)` + `LocalRavenImageRequestDecorator provides ::ravenImageRequestDecorator`。
   - 托管 `RavenAppShell`（31 条 Type-Safe `NavHost`）与实现 `MainActivityHostActions`：启动 `PlayerActivity` / `SiteAuthActivity`、SAF 文件创建/打开/目录授权（`ACTION_CREATE_DOCUMENT` / `OpenDocument` / `OpenDocumentTree`）、`FileProvider` 分享、`RavenUpdateInstaller` 未知来源权限与 APK 安装、以及阅读器窗口控制（沉浸系统栏、独立屏幕亮度、`FLAG_KEEP_SCREEN_ON`、硬件音量键短按/长按翻页）。
   - `onNewIntent` 按优先级消费：（1）来自 `PlayerActivity` 的 `EXTRA_NAVIGATE_ROUTE`（经 `MainActivityIntentContract` JSON 反序列化后导航至标签/作者/图集/账号）；（2）外部 `ACTION_SEND` `text/plain`，调用 `siteRegistry.resolveLinkFromText` 弹出 `SharedLinkConfirmationSheet` 确认后跳转，绝不堆叠重复 `MainActivity`。

2. **`PlayerActivity`**（`app/src/main/kotlin/com/raven/app/PlayerActivity.kt`，`launchMode="singleTop"`、`supportsPictureInPicture="true"`、`resizeableActivity="true"`、`configChanges="screenSize|smallestScreenSize|screenLayout|orientation|keyboardHidden"`）：
   - 通过 `PlayerLaunchArgs` 传递轻量播放目标（播放队列仅传 UUID `queueToken` 指向 `PlaybackQueueStore`，避免 Android Binder Intent 超限）。
   - 点击相关视频或队列下一条时，通过 `onNewIntent` -> `playerViewModel.open(nextArgs)` 或 ViewModel 内部 **in-place** 原地切源并调用 `onActiveMediaChanged` 同步 Intent，**零 Activity 堆栈增长**。
   - 播放队列通过统一 Sheet 展示完整条目，可原地选择/移除；自动连播默认关闭，仅在播放器前台以可取消倒计时推进，禁止后台轮询或重复切源。
   - **PiP 生命周期**：`onUserLeaveHint()` 在 `uiState.isPlaying == true` 且非主动跳出（`!suppressAutoPipOnce`）时自动调用 `enterPipMode`，宽高比由 `clampPipDimensions` 严格钳制在 **`0.42f .. 2.38f`**（避开 Android 系统 `1:2.39 ~ 2.39:1` 越界异常）。
   - 全屏切换按视频方向设置 `SCREEN_ORIENTATION_SENSOR_LANDSCAPE` / `SCREEN_ORIENTATION_SENSOR_PORTRAIT` 与 `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`；回跳标签/作者/图集/站点账号时置 `suppressAutoPipOnce = true` 并以 `FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP` 返回 `MainActivity` 后 `finish()`。

3. **`SiteAuthActivity`**（`feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt`，声明于 `feature/settings/src/main/AndroidManifest.xml`）：
   - `onCreate` 在 `super.onCreate` / `setContent` 之前硬性设置 **`WindowManager.LayoutParams.FLAG_SECURE`**（防截屏/录屏/最近任务缩略图泄露）。
   - 仅服务声明 `AuthMode.WebViewCookie` 的站点（E-Hentai / ExHentai），由 7 状态有限状态机 `SiteAuthPhase`（`RESETTING` → `FORUM` → `COPYING_IDENTITY` → `LOADING_TARGET` → `TARGET_READY` / `TARGET_FAILED` → `VERIFYING`）驱动。
   - 严格安全隔离：零 JS 桥接、`allowFileAccess = false`、`allowContentAccess = false`、`acceptThirdPartyCookies = false`、`MIXED_CONTENT_NEVER_ALLOW`、`LOAD_NO_CACHE`、`allowedHosts` HTTPS 白名单、所有 `onReceivedSslError` 无条件 `handler.cancel()`；退出时彻底清除 `WebStorage`、全部 WebView `CookieManager` 缓存、历史与表单数据。

### 4.2 全部 31 条 Type-Safe `RavenRoute` 清单（`RavenRoute.kt`）

所有 31 条页面路由定义于 `:core:model` 的 `@Serializable sealed interface RavenRoute`，由 `RavenNavHost.kt` 全部注册（31/31）。`AppDiGraphTest` 验证路由的 `kotlinx.serialization` 双向编解码；另有辅助嵌套参数类型 `ReaderParent`（不作为独立目的地）。

| 组别 | # | 路由类型 (`RavenRoute.*`) | 参数签名 | 目标 Screen（所属模块） | 显示主导航壳 |
|---|---:|---|---|---|---|
| **5 顶级入口** | 1 | `Home` | `data object` | `HomeScreen` (`:feature:browse`) | 是 |
| | 2 | `Explore` | `data object` | `ExploreScreen` (`:feature:browse`) | 是 |
| | 3 | `Search` | `initialQuery: String? = null, crossSite: Boolean = false, sourceSiteId: String? = null, initialMediaKind: String? = null` | `SearchScreen` (`:feature:browse`) | 是 |
| | 4 | `Library` | `initialTab: String? = null, siteId: String? = null` | `LibraryHubScreen` (`:feature:library`) | 是 |
| | 5 | `Profile` | `data object` | `ProfileScreen` (`:feature:library`) | 是（带未读收件箱角标） |
| **3 浏览子页** | 6 | `SiteFeed` | `siteId, section, category, query, scope = "ALL", title, sort, page, mediaKind, includeTags` | `SiteFeedScreen` (`:feature:browse`) | 否 |
| | 7 | `SiteDirectory` | `siteId: String, section: String` | `SiteDirectoryScreen` (`:feature:browse`) | 否 |
| | 8 | `SiteFunctions` | `siteId: String` | `SiteFunctionsScreen` (`:feature:browse`) | 否 |
| **3 图集/阅读/音声** | 9 | `GalleryDetail` | `siteId: String, mediaId: String, url: String, offlineOnly: Boolean = false, parent: ReaderParent? = null` | `GalleryDetailScreen` (`:feature:reader`) | 否 |
| | 10 | `Reader` | `siteId: String, mediaId: String, url: String, startPage: Int = 1, offlineOnly: Boolean = false, queueToken: String? = null, parent: ReaderParent? = null` | `ReaderScreen` (`:feature:reader`) | 否（连读下一本时 `popUpTo<Reader>(inclusive = true)` 原地替换防栈堆积） |
| | 11 | `AudioWork` | `siteId: String, mediaId: String, url: String, title: String = "", coverUrl: String = ""` | `AudioWorkScreen` (`:feature:player`) | 否（离开页面后可经 `AudioMiniBar` 后台续播） |
| **10 资料库子页** | 12 | `Downloads` | `data class(siteId: String? = null, initialTab: String = "downloads")` | `DownloadsScreen` (`:feature:library`) | 否 |
| | 13 | `ShelfDetail` | `shelfId: String` | `ShelfDetailScreen` (`:feature:library`) | 否 |
| | 14 | `SmartShelfDetail` | `smartShelfId: String` | `SmartShelfDetailScreen` (`:feature:library`) | 否 |
| | 15 | `Favorites` | `data class(siteId: String? = null)` | `FavoritesScreen` (`:feature:library`) | 否 |
| | 16 | `History` | `data object` | `HistoryScreen` (`:feature:library`) | 否 |
| | 17 | `ImageFavorites` | `data object` | `ImageFavoritesScreen` (`:feature:library`) | 否 |
| | 18 | `Subscriptions` | `siteId: String? = null` | `SubscriptionsScreen` (`:feature:library`) | 否 |
| | 19 | `GlobalInbox` | `data object` | `GlobalInboxScreen` (`:feature:library`) | 否 |
| | 20 | `LocalLibrary` | `data object` | `LocalLibraryScreen` (`:feature:library`) | 否 |
| | 21 | `Stats` | `data object` | `StatsScreen` (`:feature:library`) | 否 |
| **10 设置子页** | 22 | `Settings` | `section: String? = null, diagnosticsSiteId: String? = null` | `SettingsScreen` (`:feature:settings`) | 否 |
| | 23 | `SiteAccount` | `siteId: String` | `SiteAccountScreen` (`:feature:settings`) | 否 |
| | 24 | `BlockedTerms` | `siteId: String` | `BlockedTermsScreen` (`:feature:settings`) | 否 |
| | 25 | `TagDictionary` | `data object` | `TagDictionaryScreen` (`:feature:settings`) | 否 |
| | 26 | `BackupRestore` | `showWebDav: Boolean = false` | `BackupRestoreScreen` (`:feature:settings`) | 否 |
| | 27 | `LanSync` | `data object` | `LanSyncScreen` (`:feature:settings`) | 否 |
| | 28 | `Feedback` | `data object` | `FeedbackScreen` (`:feature:settings`) | 否 |
| | 29 | `StorageMigration` | `data object` | `StorageMigrationScreen` (`:feature:settings`) | 否 |
| | 30 | `StorageHealth` | `data object` | `StorageHealthScreen` (`:feature:settings`) | 否 |
| | 31 | `DuplicateScanner` | `data object` | `DuplicateScannerScreen` (`:feature:settings`) | 否 |

> **主导航壳自适应与状态保留（`RavenNavHost.kt`）**：
> - `RavenAdaptiveScaffold` 通过 `currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)` 联合窗口实测宽度，在 **`< 600dp` 底部导航栏**、**`600–1199dp` 左侧持久 `NavigationRail`** 与 **`>= 1200dp` 永久 `NavigationDrawer`** 之间自动切换。
> - 仅当 `currentDestination` 命中上述 5 条顶级路由时 `showNavigation = true`；进入任意子路由后自动隐藏主导航栏，释放全屏空间。
> - 切换顶级 Tab 时统一执行 `popUpTo(graph.findStartDestination().id) { saveState = true } + launchSingleTop = true + restoreState = true`，保证各 Tab 滚动位置与筛选态不丢失。

### 4.3 Feature Navigator 解耦模式

Raven 严禁 Feature 模块互相依赖，也严禁向 Feature Screen 传递 `NavHostController` 或 `Activity`。5 个 Feature 模块各自声明面向业务的 Navigator 接口，统一在 `:app` 接线：

| Feature 模块 | Navigator 接口 | 接线位置 | 特色能力 |
|---|---|---|---|
| `:feature:browse` | `BrowseNavigator` | `RavenNavHost.kt` | 内置 `openMedia` / `openResolvedLink` / `openDirectoryEntry` / `openSearchResultItem` 默认分发扩展（按 `MediaItem.kind` 支持双媒体站点，零 `when(siteId)`） |
| `:feature:library` | `LibraryNavigator` | `RavenNavHost.kt` | 内置 `openMedia`（支持 `offlineOnly`、`queueToken`、`SiteId.LOCAL`）、`openFavorite`、`openWatchProgress`、`openReadingProgress` |
| `:feature:player` | `PlayerNavigator` | `PlayerActivity.kt` | 抽象 PiP、横竖屏全屏、窗口亮度、外部链接、原位切源同步及回跳 `MainActivity` |
| `:feature:reader` | `ReaderNavigator` | `RavenNavHost.kt` | 抽象沉浸系统栏、独立亮度、常亮、SAF 导出/选目录、`FileProvider` 分享与连续队列切换 `openQueueItem` |
| `:feature:settings` | `SettingsNavigator` | `RavenNavHost.kt` | 抽象 `SiteAuthActivity` 启动、SAF 备份创建/导入、APK 安装器拉起 |

---

## 5. 无障碍、大字体（200%）与 `testTag` 约定

### 5.1 无障碍与 200% 大字体强制规范

1. **最小触控面积 `>= 48dp`**：所有按钮、Chip、站点切换胶囊、顶栏图标、轮播暂停按钮与分组行均需附加 `minimumInteractiveComponentSize()`、`defaultMinSize(48.dp, 48.dp)` 或 `heightIn(min = 48.dp)`（分组行最小 `52.dp`）。
2. **语义标注**：
   - 所有页面顶栏标题、Sheet 标题、货架节标题、分组标题必须标注 `Modifier.semantics { heading() }`。
   - 关键状态变更提示（如 `SiteAuthActivity` 登录阶段状态文本）标注 `Modifier.semantics { liveRegion = LiveRegionMode.Polite }`。
   - 纯图标按钮必须提供清晰中文 `contentDescription`；装饰性图标传 `contentDescription = null` 避免 TalkBack 冗余播报。
3. **大字体弹性排版**：
   - 顶栏、搜索框、按钮、卡片行一律使用 `heightIn(min = ...)` 替代固定 `height(...)`，防止 200% 字体缩放截断文字。
   - 文本明确设置 `maxLines` + `TextOverflow.Ellipsis`；多标签行使用 `FlowRow` 自动折行。
4. **减弱动效与降低透明度**：
   - 新增任何动画/轮播/交叉淡入必须检查 `LocalMotionReduced.current`；
   - 新增任何毛玻璃容器必须走 `RavenFrostedBox` / `ravenFrostedSurface` 自动响应 `LocalReduceTransparency.current`。

### 5.2 稳定 `testTag` 命名约定

- **命名风格**：全小写蛇形 `snake_case`，按 `<模块或组件前缀>_<语义角色>[_<动态id>]` 组织；复杂模块（如播放器、阅读器）集中收敛到 `object *TestTags` 常量类，避免测试与 UI 漂移。
- **核心已锁定 `testTag` 索引**（部分已由 `app/src/androidTest/kotlin/com/raven/app/RavenSmokeAndroidTest.kt` 强断言，**修改需同步更新测试**）：
  - **导航壳与公共组件**：`raven_adaptive_scaffold`、`nav_home` / `nav_explore` / `nav_search` / `nav_library` / `nav_profile`、`raven_site_switcher_pill`、`raven_hero_banner`、`hero_play_cta`、`hero_watch_later_cta`、`raven_language_bar`、`lang_pill_<lang>`、`raven_search_field`、`raven_search_clear`、`raven_bottom_sheet`、`raven_visual_hud`、`raven_empty_state`、`raven_error_state`、`raven_error_retry`、`raven_loading_skeleton`、`raven_image_ready` / `raven_image_error`。
  - **浏览 / 资料库 / 设置核心屏幕**：`browse_home_screen`、`browse_explore_screen`、`browse_search_screen`、`site_switcher_sheet`、`site_switcher_content`、`site_tile_<siteId>`、`library_hub_screen`、`profile_screen`、`profile_settings_button`、`settings_screen`、`settings_list`、`settings_reduce_transparency`、`settings_backup_restore_row`、`settings_back_button`、`site_auth_activity_root`。
  - **集中常量对象**：
    - `PlayerTestTags`（`feature/player/.../PlayerContracts.kt`）：36 个稳定常量（`player_screen`、`player_surface`、`player_gesture_layer`、`player_scrubber`、`player_*_sheet` 等）。
    - `ReaderTestTags`（`feature/reader/.../ReaderTestTags.kt`）：23 个稳定常量（`gallery_detail_screen`、`reader_screen`、`reader_top_bar`、`reader_chapter_picker`、`reader_open_detail`、`reader_*_sheet` 等）。

---

## 6. 大屏文件分层与拆分约定

`Screen` 超过约 1200 行时按「职责层」拆成同包多文件，本仓库当前固定使用下列命名与可见性规则（改代码后运行 `pwsh -File .\scripts\audit-stats.ps1` 会列出仍超过 1200 行的文件）：

| 分层 | 典型文件 | 内容边界 |
|---|---|---|
| 入口 | `XxxScreen.kt` | 仅 `XxxScreen`（取 ViewModel/导航器）与 `XxxScreenContent`（状态装配、滚动与首次进入副作用） |
| 控件层 | `XxxChrome.kt` / `XxxControls.kt` | 顶栏下方的模式切换、排序、筛选条与分组控件 |
| 面板层 | `XxxDiscovery.kt` / `XxxPanels.kt` | 空态、发现面板、导入面板等可独立预览的整块区域 |
| 结果层 | `XxxResults.kt` / `XxxCards.kt` | 列表/瀑布流主体与条目卡片 |
| Sheet 层 | `XxxSheets.kt` / `XxxDeviceSheets.kt` | 全部 `RavenBottomSheet` 弹层；按「播放参数 / 设备与队列」等主题再分文件 |
| 状态契约 | `XxxState.kt` / `XxxUiState.kt` | `XxxUiState`、派生属性、`XxxEvent`、Sheet 状态数据类 |

硬性规则：

1. **同包、`internal`、零改名**：跨文件调用一律用 `internal`（不用 `public` 扩大 API），`testTag`、无障碍语义与 `Modifier` 参数保持原样，禁止借拆分顺手改行为。
2. **不搬状态**：拆分只移动声明，不引入新的 `remember` / 新的 `LaunchedEffect`，`ViewModel` 仍是唯一状态源。
3. **拆分后用模块级编译验证**：`.\gradlew.bat :feature:<module>:compileDebugKotlin --no-daemon`；涉及测试时再跑 `:feature:<module>:testDebugUnitTest`。
4. **`ViewModel` 不做机械拆分**：Kotlin 无局部类，状态机应按「队列 / 进度持久化 / 下载协调」提炼协作者（构造注入），属于设计性重构，需单独立项并补测试。

### 6.1 ViewModel 协作者命名与拆分检查表

超过约 1500 行的 `ViewModel` 按「协作职责」而不是「代码块」拆，协作者以构造注入，ViewModel 保留薄委托以维持公开 API：

| 后缀 | 职责 | 已落地示例 |
|---|---|---|
| `*Runner` | 一次检索/任务流水线（含 Job 与结果状态） | `CrossSiteSearchRunner`、`SingleSiteSearchRunner` |
| `*Controller` | 交互动作集合（弹层、队列、倒计时） | `GalleryTagActionController`、`PlayerQueueController` |
| `*Planner` | 参数校验与提交计划 | `GalleryDownloadPlanner` |
| `*Store` | 持久化与防抖管线 | `ReaderProgressStore` |
| `*Cache` | 内存缓冲/解码窗口生命周期 | `ReaderAppendedChapterCache` |
| `*Prefetcher` | 预取与相邻项准备 | `ReaderChapterPrefetcher` |
| `*Timer` | 单调时钟倒计时 | `PlayerSleepTimer` |
| `*State` / `*UiState` | UI 状态契约与事件 | `ReaderState`、`GalleryDetailState`、`SearchUiState` |

拆分检查表（每次都要过一遍）：

1. 被移动的 `private` 顶层声明改 `internal`；跨文件共享的私有常量/枚举一并提升。
2. **保留 `androidx.compose.runtime.getValue` / `setValue` 导入** —— 它们只服务于 `by remember` 委托，文本检索不到简单名，自动清理 import 时极易被误删并导致编译失败。
3. 新文件以「切分点前一个空行」为界，不要把下一个函数的 `@Composable`/`@OptIn`/KDoc 留在上一个文件尾部。
4. 拆分后立即跑 `:module:compileDebugKotlin`，再跑对应 `*ViewModelTest`。
