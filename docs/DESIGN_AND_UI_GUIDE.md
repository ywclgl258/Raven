# Raven（渡鸦）设计系统与 UI 架构手册 (`DESIGN_AND_UI_GUIDE.md`)

> **版本**：v4.0（同步根规范 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md) · **Dark Obsidian × Apple Design (HIG) × Liquid Glass × Fluid Craft × Netflix Cinema**）  
> **适用范围**：`:core:designsystem`、`com.raven.app` 壳层（`MainActivity` / `PlayerActivity` / `RavenNavHost`）以及全部 6 个 `:feature:*` 模块（含 `:feature:widget`）的视觉规范、组件调用与导航开发  
> **单一事实来源**：根目录 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md) · `core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/**` · `core/model/.../RavenRoute.kt` · `app/src/main/kotlin/com/raven/app/**` · [`UI_V4_TRANSFORMATION_PLAN.md`](UI_V4_TRANSFORMATION_PLAN.md)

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
| **前景层** | `app/src/main/res/drawable/ic_launcher_foreground.xml`（包裹 `app/src/main/res/drawable-xxxhdpi/raven_portrait_foreground.webp`） | `108dp × 108dp` 位图包装（源图无损 `432×432px` PNG 与 `1024px` 合成稿保留于 `docs/icon-concepts/01-raven-portrait-android/`） | 保留高马尾、豆豆眼与绯红羽饰，头像上移以收紧顶部留白；**前景硬边禁羽化、主体居中安全区** |
| **单色层** | `app/src/main/res/drawable/ic_launcher_monochrome.xml`（包裹 `app/src/main/res/drawable-xxxhdpi/raven_portrait_monochrome.webp`） | `108dp × 108dp` 白色剪影，保留眼睛与笑脸镂空 | 适配 Android 13+ 系统主题图标着色，与亮/暗版本保持统一视觉重心 |

### 1.3 三大视觉原则：**Dark Obsidian × Liquid Glass & Fluid Craft × Netflix Cinema**

1. **Dark Obsidian（纯黑曜石 OLED）**
   - 以纯黑曜石 `#09090B` 为画布底座，配合 **路线 B** 三级暗色表面阶梯（`Surface1 #16151A` → `Surface2 #23232B` → `Surface3 #33333E`，ΔLok 跨度 `0.184`、较 v3.0 提升 50%）表达层级。
   - `RavenDarkColorScheme` 强制设定 `surfaceTint = Color.Transparent`，彻底消除 Material 3 tonal elevation 叠加导致的 OLED 灰雾发污。
   - **唯一品牌点缀色**：**Raven Crimson `#FF4D58`**（双轨 + 文字三分离：`Crimson #FF4D58` / `CrimsonFill #D02835` / `CrimsonText #FF8A92`）严格限定于当前激活导航项、播放/阅读进度条、焦点光标、开关激活轨道、未读角标与渡鸦之眼，任一屏内 Crimson 填充面积 **≤ 视口 8%**，**严禁**作为卡片/页面/容器背景色；彻底废弃旧版 R34V 粉红 `#FF8DB4`（由 `RavenDesignTokensTest` 与 `RavenDesignSystemRulesTest` 双重锁定）。
2. **Liquid Glass 双层模型 & Fluid Craft（苹果级材质分层与流体物理精工）**
   - **严格双层分离**：Content Layer（列表、瀑布流、卡片、详情文本、设置分组）严禁铺设 Liquid Glass，仅滑块/开关拇指在手指拖拽操控的瞬态允许玻璃化；Functional Layer（悬浮底栏胶囊、顶栏/搜索条、悬浮工具栏、播放器/阅读器 HUD、`AudioMiniBar`、Sheet、Popover、Menu、Dialog）专属承载 `Regular` / `Clear` 液态玻璃。
   - 分割线与装饰卡片描边优先使用 `0.5dp` 半透明白线 `Hairline`（`#FFFFFF @ 8%`）与 `RimHighlight`（`#FFFFFF @ 12%`）；**但开关、输入框、复选框、单选框、次按钮 5 类可交互控件边界必须使用 `ControlStroke`（`#72727E`，s2 对比度 3.28:1）**。
   - **频次守门与零延迟流体手感**：100+ 次/天高频键盘/切页动作零动画，普通 UI 动效 `≤ 300ms` 强 `ease-out`（严禁 `ease-in` 与 `scale(0f)`），退快于进；`pointer-down` 零延迟按压微缩（`SPRING_PRESSED_SCALE = 0.960f`），手势跟随 1:1 Track + 释放速度入弹簧可打断反向；`< 300ms` 加载禁闪骨架屏，头像/卡片/按钮零布局抖动（Zero CLS），宽屏正文限宽 `≤ 65ch`。
   - 设置项、高级筛选、播放偏好与阅读器配置统一采用 **Apple 风格分组内嵌卡片（`RavenGroupedSection`）+ 单屏 `RavenBottomSheet`**，彻底禁止套娃 `AlertDialog`（仅允许 `Sheet → Dialog(destructive)` 唯一例外）。
   - 原生兼容应用内 `reduce_motion` + 系统三项缩放减弱动效、独立 `haptic_feedback` 触感开关与 `reduce_transparency` 降低透明度开关。
3. **Netflix Cinema（流媒体影院氛围）**
   - **视频站点首页（`MediaKind.VIDEO`）**：全出血 Hero Banner 轮播（`430dp`）+ 顶部状态栏暗角与受限环境光（`alpha <= 0.18f`）+ 底部多段渐隐融黑 + 纯白高对比主 CTA「播放」与毛玻璃次 CTA「+ 稍后看」+「继续观看」横向货架（`2.5dp` 绯红底条）+ Top 10 超大排行货架 + 分类横向片单。
   - **漫画 / 写真站点首页（`MediaKind.COMIC` / `MediaKind.PHOTO`）**：无边框原生宽高比瀑布流 `LazyVerticalStaggeredGrid`（按宽度自动 `2–6` 列，`EXTRA_LARGE >= 1600dp` 上限 `8` 列）+ 置顶紧凑续读卡 + 多本未完成作品“继续阅读”横排 + 随滚动自动收起的单行语言筛选栏（`RavenLanguageBar`）。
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
    themeMode = appSettings.themeMode,
    reduceMotion = appSettings.reduceMotion,
    hapticFeedbackEnabled = appSettings.hapticFeedbackEnabled,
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
| `LocalRavenColors` / `RavenTheme.colors` | `RavenExtendedColors` | `RavenColors` / `RavenLightColors` | 扩展语义色板（深色 36 Token / 浅色 21 Token，含 `canvas` / `surface1..3` / `controlStroke` / `focusRing` / `crimsonText` / 状态容器等） |
| `LocalRavenDarkTheme` | `Boolean` | `resolveRavenDarkTheme(themeMode)` | 当前生效是否为深色主题 |
| `LocalReduceTransparency` / `RavenTheme.reduceTransparency` | `Boolean` | `false`（来自 DataStore `reduce_transparency`） | 为 `true` 时将毛玻璃降级为路线 B 暗色遮罩 `#16151A @ 92%`，关闭环境光与光学折射边 |
| `LocalMotionReduced` / `RavenTheme.motionReduced` | `Boolean` | 应用内 `reduce_motion` **OR** 系统三项动画缩放（`ANIMATOR` / `TRANSITION` / `WINDOW`）任一 `<= 0f` | 为 `true` 时弹簧退化为 `snap()`、全部 3 处视差归零、`ambientHeroGlow` 归零、关闭 Shimmer/轮播/交叉淡入。**绝不关闭触感** |
| `LocalHapticEnabled` / `RavenTheme.hapticEnabled` | `Boolean` | `true`（来自 DataStore `haptic_feedback`） | 独立硬件触感开关，与 `reduce_motion` 完全解耦 |
| `LocalSafeCoverMode` / `RavenTheme.safeCoverMode` | `Boolean` | `false`（会话级 Boss Key 一键切换） | **Boss Key（一键封面模糊 / 安全封面模式）**：开启后，`RavenImage`（`allowPrivacyBlur = true`）在 API 31+ 应用模糊效果，在 API 24–30 降级为不透明 Dark Obsidian 遮罩防窥 |
| `RavenTheme.shapes` | `RavenShapes` | `RavenShapes` | 9 档圆角常量、微层公式、同心软规则与 `RoundedCornerShape` 单例 |

### 2.2 色板令牌（`RavenColors.kt` · `RavenLightColors.kt`）

- 完整深色 **36 Token（Dark Obsidian 路线 B）** 与浅色 **21 Token（`RavenLightColors`）** 色值及 Liquid Glass 用色/对比度铁律由根规范 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md#2-色彩对比度与-liquid-glass-用色体系) 唯一定义。
- 业务代码通过 `LocalRavenColors.current` / `RavenTheme.colors` 读取扩展语义色，严禁硬编码 `Color(0x...)` 或静态直引 `RavenColors.*`（`scripts/check-redlines.ps1` 与 `RavenDesignSystemRulesTest` 双重拦截）；`AMBIENT_GLOW_MAX_ALPHA = 0.18f` 为顶部环境光硬上限。
- 对比度基线：文本硬下限 `4.5:1`（AA），深色小号核心信息追求 `7:1`（AAA）；Liquid Glass 表面无固有色，图标/文字默认单色自适应亮度，仅唯一主动作或激活态允许 `Crimson` / `GlassProminent` 背景着色。

> **Material 3 映射要点（`RavenDarkColorScheme`，已勘误 v3.0 `outline` 笔误）**：`primary = Crimson`、`onPrimary = Canvas`、`secondary = PrimaryCtaContainer`、`onSecondary = PrimaryCtaInk`、`background = Canvas`、`surface = Surface1`、`surfaceVariant = Surface2`、`surfaceTint = Color.Transparent`、**`outline = InkTertiary`**、`outlineVariant = Hairline`、`error = Error`、`errorContainer = ErrorContainer`、`onErrorContainer = OnErrorContainer`。

#### 色觉障碍（CVD）双通道硬规则（P0）

- 任何语义状态（成功 / 警告 / 错误 / 危险）必须同时具备 **颜色 + 形状/图标 + 文字** 中至少 2 项。
- **危险按钮（`RavenButtonTone.Danger`）强制前缀 `DeleteOutline` 图标**（因 `CrimsonFill` 与 `ErrorFill` ΔEok = 0.022）。
- **`RavenStatusPill` 默认语义前缀图标（`14dp + 4dp` 间距）**：`NEUTRAL` 无、`SUCCESS` `CheckCircle`、`WARNING` `WarningAmber`、`ERROR` `ErrorOutline`；`ACCENT` 上下文相关，仅当调用方显式传 `icon` 时渲染。

### 2.3 排版字阶、光学字距与截断分型（`RavenTypography.kt` · `RavenTypographyPresets.kt`）

- **15 样式 · 11 字号** 阶梯、**光学负字距追踪**（`displayLarge -0.8sp` → `headlineSmall -0.15sp`，正文 `0sp`，小标签 `+0.05sp`）、**强调字重配对（`Normal → SemiBold`、`SemiBold → Bold`）** 及长文本截断分型表见 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md#3-字体排版字阶与截断分型体系apple-typography)；全站使用系统无衬线字体 `FontFamily.SansSerif`。
- **硬底线**：`≤ 14sp` 严禁 `Thin`/`ExtraLight`/`Light` 细字重；普通正文字号 `≥ 12sp`（`11sp` 仅限底栏导航标签）；宽屏长正文限宽 **`≤ 65ch`**；相对时间 `> 7 天` 切绝对日期；文件名/路径/URL/邮箱使用 **`MiddleEllipsis`**，数值与日期严禁截断。
- **等宽数字强制规范（`RAVEN_TABULAR_FONT_FEATURE = "tnum"`）**：满足「动画/定时变化、纵向对齐、定宽容器、参与布局测量」任一条件的数字——视频时长（`12:34`）、阅读页码（`14 / 120`）、观看/收藏数、字节大小（`1.5 MB / 2.4 GB`）、下载进度、倍速/音量/亮度 HUD、未读角标、Top 10 排名及 PIN/数值输入框——**必须**使用 `RavenTabular*TextStyle` 或对任意样式调用 `.tabular()`。
- **可变字体与光学行高（`RavenTypography.kt`）**：全站统一接入 `RavenLineHeightStyle`（光学居中不裁切）；提供 `RavenVariableFontSpec` 与带量化缓存的 `rememberRavenInterpolatedTextStyle` / `rememberRavenEmphasisTextStyle`（API 26+ 绑定系统可变字重/字宽轴，API < 26 或异常 ROM 优雅回退 `FontFamily.SansSerif`），长段落可选用 `RavenBodyParagraphStyle`（`16.sp / 25.sp`）。

### 2.4 阴影高程与形状几何（`RavenElevation.kt` · `RavenShapes.kt`）

- **5 档阴影与高程体系（`RavenElevation`）**：Content Layer（Level 0）暗色零阴影靠 `Surface1..3` 分层、浅色用半透明微柔影替实边；滑块/开关拇指（Level 1）配微接触影；悬浮胶囊底栏/FloatingToolbar/AudioMiniBar（Level 2）、Popover/Menu/Tooltip/Snackbar（Level 3）与 Sheet/Dialog（Level 4）统一采用 **接触影 + 环境影双层复合柔影 + 顶部 `1px` 镜面内高光折射边**，降透明时退化为 `1dp` 实线边界（详细数值见 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md#41-阴影与高程-5-档体系ravenelevation--v40-新增)）。
- 9 档圆角数值（`Micro 4dp` / `Badge 6dp` / `Small 8dp` / `Control 12dp` / `Card 16dp` / `Button 20dp` / `Dialog 28dp` / `Sheet 32dp` / `Pill CircleShape`）与 Snackbar 形态裁决（`ControlRadius 12dp` + 左侧 `3dp` 语义色条）见 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md#42-圆角与同心几何ravenshapes)。
- **微层公式（高度 ≤ 20dp，`resolveMicroCornerRadius`）**：`clamp(h × 0.33, 4dp, 8dp)` 离散归入 `4 / 6 / 8dp`。
- **同心圆角硬规则（`resolveConcentricCornerRadius`）**：当 `0 ≤ p < R` 时内层圆角强制取 `r = max(4dp, R − p)`；当 `p ≥ R` 时返回 `null`。

### 2.5 动效、五档毛玻璃、环境光与口径 B 图标体系

#### 8 语义档时长（`RavenDuration`）与弹簧/按压参数（`RavenMotion.kt`）

| 令牌 / API | 参数与行为 | 兼容与降级规则 |
|---|---|---|
| `RavenDuration`（8 档） | `Micro 120ms` / `MicroFast 110ms` / `State 180ms` / `StateLong 220ms` / `Enter 260ms` / `EnterStaggerMs 33.33ms` / `Transition 280ms` / `Exit 480ms` | 入场与状态配 `HarmonyDecelerationEasing(0.2, 0, 0.1, 1)`，离场配 `HarmonyAccelerationEasing(0.3, 0, 0.8, 0.15)`；`LocalMotionReduced` 时统一 `snap()` |
| `pressScaleSpring` / `releaseScaleSpring` / `gentleSpatialSpringSpec` | 按压弹簧 `900 / 0.90`、释放/切换弹簧 `460 / 0.90`、空间容器弹簧 `280 / 0.88`（`visibilityThreshold = 0.0004f`） | 减弱动效时退化为 `snap()` |
| `Modifier.ravenSpringPress(interactionSource, pressedScale = 0.960f, enabled)` | 默认 `SPRING_PRESSED_SCALE = 0.960f`；`< 47dp` 控件按 `1 - 1.5 / sizeDp` 计算微缩，`20dp` `RavenCheckbox` 禁用按压缩放 | `LocalMotionReduced` 时降级 `snap()`；Disabled 无缩放 |
| `Modifier.ravenSpringTilt` / `Modifier.ravenInteractiveLight` | 3D 触点起源微倾（钳制 `<= 8°`）与指针起源径向互动光（响应 Press / Hover / Focus） | Disabled 无光效；`LocalMotionReduced` 时归零/直切 |
| `RavenAmbientIntensity`（3 档） & `Modifier.ambientHeroGlow` | `Off(0, 0, 0, false)` / `Cinema(0.14f, 24, 0.035f, true)` / `Showcase(0.18f, 48, 0.05f, true)`；连续停留 `> 30s` 强制降为 `Off`；Hero 环境光中心按 `ambientHeroGlowCenterXFraction` 随 `pageIndex` 偏移 `0.68f + (pageIndex % 3 - 1) * 0.08f` | `LocalReduceTransparency` 或 `LocalMotionReduced` 时光晕归零；不透明度硬上限 `0.18f` |
| `RavenAmbientBackdrop`（`RavenAgslShaders.kt` + `RavenStardust.kt`） | 确定性星尘 + AGSL `RuntimeShader` 弥散光晕与微胶片噪点（API 33+，独立图层 + ~30fps 节流） | API < 33 或降低透明度回退径向渐变；`LocalMotionReduced` 定格零循环 |
| `RavenWindowBlurEffect`（`RavenWindowBlur.kt`） | API 31+ 跨窗背景模糊（`setBackgroundBlurRadius` + `FLAG_BLUR_BEHIND` + `isCrossWindowBlurEnabled` 动态监听） | API < 31、系统关闭或 `LocalReduceTransparency` 回退暗色遮罩 |
| `RavenHapticComposer`（`RavenFeedback.kt`） | Android 11+ `VibrationEffect.Composition` 精密 LRA 触感编排，受独立开关 `LocalHapticEnabled`（`haptic_feedback`）控制 | **减弱动效绝不关闭触感**；低版本/无原语回退标准 `HapticFeedback` |
| `RavenShimmerText` / `RavenSlidingText` / `RavenHighlightContainer` / `RavenAnimatedCounter` | 扫光文字、逐字滑入滑出、共享弹簧滑块与逐位滚动里程表 | `LocalMotionReduced` 时直显终态；无障碍仅暴露最新完整文本 |
| `extractAmbientCoverColor`（`RavenAmbientColor.kt`） | 纯 Kotlin 16×16 采样 + HCT 感知亮度（Tone `46..60`）与 WCAG 对比度护栏 | 仅驱动 `ambientHeroGlow`，绝不改写 `MaterialTheme.colorScheme.primary` |

#### Liquid Glass 双语义变体 × 五档光学材质（`RavenOpticalSurface.kt`）

- 玻璃材质按语义分为 **`Regular`**（`REGULAR`/`THICK`/`ULTRA_THICK`，用于悬浮胶囊底栏、顶栏、侧栏、Sheet、Popover/Menu、Dialog，配滚动柔边 Scroll Edge Effect）与 **`Clear`**（`ULTRA_THIN`/`THIN`，仅限高视觉媒体之上的 `VisualHud`、`FloatingToolbar`、`AudioMiniBar` 与操控态滑块/开关拇指，亮底自动叠加 **`35%` Dimming Layer**）；五档参数表与四级降级矩阵详见 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md#53-liquid-glass-双语义变体--五档光学材质v40)。
- `RavenFrostedBox` 默认折射边 **`1.5dp`**，同区相邻玻璃组件须纳入容器编组（v4.0 目标基元 `RavenGlassGroup` / `RavenEasedGradient` / `RavenScrollEdgeMask` / `RavenGesturePhysics` / `RavenElevation`，分阶段落地计划见 [`UI_V4_TRANSFORMATION_PLAN.md`](UI_V4_TRANSFORMATION_PLAN.md)）；同屏活跃实时折射/模糊区并发 `≤ 2` 处。
- API < 31 或不支持原生模糊时启用 `noBlurLook` 补偿（提高 `tintAlpha` 与顶部折射边）；`LocalReduceTransparency = true` 时降级为 `FrostedFallbackScrim`（`#16151A @ 92%`）+ 实线描边。

#### v4.0 流体动效与频次工程契约（`RavenMotion.kt`）
- **频次与曲率门控**：100+ 次/天操作（快捷键/切页/返回）零动画；数十次/天 `≤ 150ms`；普通 UI 动效 `≤ 300ms` 且入场必须采用强 `ease-out`（`FluidEaseOut` / `HarmonyDecelerationEasing`）或抽屉曲线（`0.32, 0.72, 0, 1`），**严禁 `ease-in` 与 `scale(0f)`**；退场快于入场；长按危险操作蓄力 `linear`、未满松手瞬时弹回。
- **可打断手势、状态微模糊与 Clip 剪切过渡**：拖拽/擦洗/Sheet 手势严格分离 Track（1:1 零延迟跟随指针 + 保留抓点偏移 + 边界橡皮筋）与 Release（释放速度注入弹簧 + 速度投影 + 随时反向打断）；状态交叉淡入可在 API 31+ 叠加 `blur(2dp)` 瞬态桥接（禁止 `> 20dp` 动态模糊）；`RavenSegmentedTabs` 与长按蓄力采用 **Clip 剪切层**实现同步反色；`RavenDropdownMenu` / `RavenMenu` / `Popover` 从触发控件 `TransformOrigin` 以 `0.94→1.0 + alpha` 展开，模态 `Dialog` 居中。

#### 口径 B 图标与光学居中体系（`RavenIcons.kt` · `RavenIcon.kt`）

- 全仓**唯一**图标来源为 `RavenIcons`（禁止导入 `androidx.compose.material.icons`），共 **193 基名 / 260 图标**；三档线宽（`BOLD 2.0dp` / `NORMAL 1.75dp` / `FINE 1.5dp`）与 6 尺寸档视口映射见 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md#51-界面图标与-app-启动图标全规范v40-补强)。
- 图标粗细匹配相邻文本字重；`PlayArrow`/下载/分享等非对称图形按视觉重心做**光学居中偏置**；Liquid Glass 顶栏/底栏图标禁多余外框描边，默认单色自适应亮度；通过 `RavenIcon(imageVector, contentDescription, size)` / `ImageVector.withOpticalStroke(sizeDp)` 动态补偿并缓存（缓存键含 `(name, strokeTier, sizeDp)`，上限 512 条）。

### 2.6 纯 Kotlin 格式化工具（`RavenFormatters.kt`）

与 `tnum` 搭配使用，全部区域无关、可纯 JVM 单测：
- 宽高比常量：`VIDEO_ASPECT_RATIO = 16f / 9f`、`DEFAULT_GALLERY_ASPECT_RATIO = 0.72f`、`MIN_ASPECT_RATIO = 0.45f`、`MAX_ASPECT_RATIO = 2.2f`。
- `formatDuration(seconds: Int?)` / `formatDurationMs(durationMs: Long)`：`MM:SS` 或 `H:MM:SS`（负数/`null` 返回 `""`）。
- `formatCount(count: Long?)`：紧凑计数（`999`、`1K`、`1.2K`、`12.5K`、`1.5M`、`2.3B`）。
- `formatByteSize(bytes: Long)`：1024 进制字节格式化（`0 B`、`512 B`、`1.5 MB`、`2.4 GB`）。唯一实现在 `:core:common` 的 `ByteSizeFormatter.kt`，下载通知与本地导入进度共用同一规则，此处仅保留同名门面。
- `clampAspectRatio(aspectRatio, defaultRatio, minRatio, maxRatio)`：防异常封面比例撑爆瀑布流。
- `formatPageCount(pageCount: Int?)`（如 `"42P"`）与 `formatPageProgress(currentPage, totalPages)`（如 `"14 / 120"`）。

### 2.7 节奏与状态反馈（Rhythm & State Feedback）

按压反馈在手势开始时触发。动画时长用于描绘状态变化，实际响应速度通过界面测试和设备测量确认。

| 令牌 | 值 | 用途 |
|---|---:|---|
| `LABEL_EXIT_MS` (`RavenDuration.MicroFast`) | `110` | 旧状态文字的淡出与位移（t = 0ms） |
| `LABEL_SWAP_MS` (`RavenDuration.State`) | `180` | 新状态文字的淡入与位移（t = 70ms） |
| `CONTENT_REVEAL_MS` (`RavenDuration.Enter`) | `260` | 稳定内容的入场动画（t = 110ms；三段重叠总长 `VERTICAL_RHYTHM_TOTAL_MS = 370ms`） |
| `RAVEN_FRAME_ALIGNED_STEP_MS` / `STAGGER_STEP_MS` | `33.33ms` / `33` | 错峰步进：`n <= 16` 逐项错峰（下限 `17ms`），`n > 16` 分批（`ceil(n / 16)`） |
| `TAB_TRANSITION_DURATION_MS` / `PUSH_TRANSITION_DURATION_MS` | `220` / `280` | 顶级切换与压栈页面（与 `RavenDuration.StateLong` / `Transition` 对齐） |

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
3. **长时间线性进度**（如 Hero 6 秒自动轮播进度条）用 `runSteppedProgress` 定时离散步进（`RAVEN_STEPPED_PROGRESS_STEPS = 180`，`33.33ms`/步，翻页时暂停步进），不要用逐帧 `tween`。
4. 新增无限循环动效时，不要直接用 `rememberInfiniteTransition` 或 `withInfiniteAnimationFrameNanos`，应使用上述工具。动画值只在 `graphicsLayer {}` 或 draw lambda 中读取，避免逐帧重组。

回归测试见 `RavenFrameRateTest` 与 `DisplayRefreshRateSelectorTest`。

### 2.9 Android 12–16 原生窗口、通知与媒体体验升级

| 能力域 | 实现位置 | 核心行为与红线 |
|---|---|---|
| **原生 Splash 无缝退出** | `app/src/main/res/values-v31/themes.xml`、`WindowExperienceController` | Android 12+（API 31+）通过 `SplashScreen.setOnExitAnimationListener` 执行图标缩放 + 淡出无缝衔接首页；不覆写启动图标以兼容伪装 alias；严格遵循系统减弱动效 |
| **广色域（Display P3）与按需 HDR** | `WindowColorModeController`（`MainActivity` / `PlayerActivity`） | API 26+ 在广色域屏幕启用 `COLOR_MODE_WIDE_COLOR_GAMUT`；播放器窗口仅在前台播放、未锁屏、非 PiP、非 `safeCoverMode` 且设备具备有效 HDR 余量（API 34+ `hdrSdrRatio >= 1.05f`）时启用 `COLOR_MODE_HDR` |
| **无缝画中画（PiP）与大屏自适应** | `PlayerActivity`、`WindowExperienceController`、`RavenAdaptiveScaffold`、`RavenListDetailLayout`、`RavenNavHost`、`RavenTutorialOverlay` | API 31+ 补齐 `setAutoEnterEnabled` / `setSeamlessResizeEnabled` / 视口裁剪 `sourceRectHint`（**自动播放绝不自动全屏**）；大屏/自由窗口启用 `resizeableActivity="true"` + `LookaheadScope`/`Modifier.animateBounds` 平滑分栏 + Edge-to-Edge 柔边渐隐；API 34+ 预测性返回（`ravenPredictivePopExitTransition` / `OnBackAnimationCallback`）；搜索与表单页接入 `imeNestedScroll` 键盘手势联动 |
| **原生通知体系与 API 36 `ProgressStyle`** | `DownloadNotifications`、`VideoDownloadService`、`GalleryDownloadService`、`RavenUpdateNotifications` | 统一 24dp 纯白单色矢量小图标与品牌强调色（隐私/伪装态中性化防泄密）；Android 16（API 36）下载通知启用 `Notification.ProgressStyle` 分段实时进度并附带“暂停”快捷 Action，低版本/隐私态优雅回退标准进度条并保持 `VISIBILITY_SECRET` / `setPublicVersion` |
| **MediaSession 封面加载器与 `AudioMiniBar`** | `RavenMediaBitmapLoader`、`PlayerBackgroundPlayback`、`AudioPlaybackController`、`RavenPlaybackService`、`AudioMiniBar` | 复用共享 `OkHttpClient`/站点请求头为系统媒体控制与锁屏稳定渲染封面与动态取色波浪背景（严禁每请求新建 `OkHttpClient`，严格遵守应用锁/无痕/Boss Key/私密库脱敏）；点击音声通知直达当前 `RavenRoute.AudioWork`（须通过应用锁、非伪装会话与 `privateLibrary` 门控）；`AudioMiniBar` 采用左下角 56dp 悬浮磨砂播放球（点击展开快速控制面板、长按进入作品详情）与弹簧缩放动效 |
| **锁屏弹簧与 API 30+ 生物识别** | `RavenAppLockOverlay`、`BiometricAuthPolicy`、`MainActivity` | PIN 输错升级为高刚度低阻尼初速度弹簧抖动 + 圆点/键帽微弹；API 30+ 使用 `BiometricManager.canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK)` 与 `BiometricPrompt.Builder.setAllowedAuthenticators`（API 28–29 保持兼容），全程保留伪装标题防泄密与 `FLAG_SECURE` |

---

## 3. `:core:designsystem` 组件速查目录

全部位于 `package com.raven.app.core.designsystem.component`，所有卡片与展示组件均保持**纯无状态（Stateless）**——零内部 `StateFlow`、零内嵌弹窗宿主。

### 3.1 导航与顶栏壳组件（`RavenAdaptiveScaffold.kt`）

| Composable / 符号 | 核心签名与默认参数 | 内置 `testTag` / 关键细节 |
|---|---|---|
| `RavenAdaptiveScaffold` | `(currentDestination: RavenTopDestination, onDestinationSelected, modifier, showNavigation = true, badges = emptyMap(), isIncognito = false, bottomOverlay = null, onExitIncognito = null, content)` | `raven_adaptive_scaffold`、`raven_incognito_strip`、`raven_incognito_exit`；通过 Material 3 Adaptive V2 **`currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)`** 激活三级自适应壳（`< 600dp` 悬浮液态玻璃胶囊底栏、`600–1199dp` `NavigationRail`、`>= 1200dp` 永久 `NavigationDrawer`）；TabBar 禁放动作、禁隐藏禁用 Tab，且支持向下滚动时与 `AudioMiniBar` 内联最小化；无痕条开启时内容区自动挂载 **`Modifier.consumeWindowInsets(WindowInsets.statusBars)`** 消除双倍状态栏黑带；未读徽标采用 WCAG AA `CrimsonFill` |
| `RavenTopDestination` | 枚举 5 项：`HOME` (`首页`/`nav_home`)、`EXPLORE` (`发现`/`nav_explore`)、`SEARCH` (`搜索`/`nav_search`)、`LIBRARY` (`鸦巢`/`nav_library`)、`PROFILE` (`我的`/`nav_profile`) | 每项携带 `route`、`selectedIcon`、`unselectedIcon`、`testTag` 及 `matchesRoute(current)` |
| `RavenTopBar` | `(modifier, title = null, subtitle = null, frosted = false, showBottomHairline = true, applyStatusBarsPadding = true, navigationIcon = null, titleContent = null, actions = {})` | 默认带 `statusBarsPadding()` 与 `heightIn(min = 56.dp)`；遵循 Toolbar 左返回/标题（`< 15` 字不用应用名）、中常用、右唯一 `.prominent` + 更多三区规范，顶栏图标去边框；`frosted = true` 自动包 `RavenFrostedBox`；标题带 `semantics { heading() }` |
| `RavenSiteSwitcherPill` | 重载 1：`(site: SiteDescriptor, onClick, modifier, frosted = false)`<br>重载 2：`(shortName: String, mediaKind: MediaKind, onClick, modifier, frosted = false)` | `raven_site_switcher_pill`；强制 `>= 48dp` 触控区 + `ravenSpringPress`；按 `MediaKind`（含 `VIDEO` / `COMIC` / `SERIAL_COMIC` / `PHOTO` / `AUDIO`）区分指示点色与图标 |
| `RavenBrandWordmark` | `(modifier, title = "RAVEN")` | 粗黑紧字距 `RAVEN.`（末尾绯红圆点） |

### 3.2 影院展示、媒体卡片与货架组件

| Composable | 所在文件 | 核心参数与默认行为 | 内置 `testTag` |
|---|---|---|---|
| `RavenHeroBanner` | `RavenHeroBanner.kt` | `(items, onPlayClick, onWatchLaterClick, onItemClick, modifier, isInWatchLater = { false }, primaryActionLabel = "播放", watchLaterLabel = "稍后看", inWatchLaterLabel = "已加入", bannerHeight = 430.dp, ambientTint = Crimson, ambientGlowAlpha = 0.15f, autoAdvanceMillis = 6_000L)` | `raven_hero_banner`, `hero_play_cta`, `hero_watch_later_cta`, `hero_page_indicators`, `hero_pause_toggle` |
| `RavenVideoCard` | `RavenVideoCard.kt` | `(item: MediaItem, onClick, modifier, onLongClick = null, progressFraction = null, badgeText = null, subtitleOverride = null, showMetadata = true)` — 普通视频固定 16:9，番剧先用 2:3 占位，加载后按海报原比例完整显示。右下等宽时长角标，底部可选 `2.5dp` 绯红进度条 | `raven_video_card_${item.id}` |
| `RavenRankedVideoCard` | `RavenMediaCard.kt` | `(rank: Int, item: MediaItem, onClick, modifier, onLongClick = null, cardWidth = 204.dp（番剧 142.dp）, progressFraction = null, badgeText = null)` — 左侧 `54.sp` 超大等宽排行数字 + 右侧 `RavenVideoCard` | `raven_ranked_card_$rank` |
| `RavenGalleryCard` | `RavenMediaCard.kt` | `(item: MediaItem, onClick, modifier, onLongClick = null, aspectRatioOverride = null, onAspectRatioResolved = null, progressFraction = null, badgeText = null, showCaption = true)` — 原生宽高比（经 `clampAspectRatio` 钳制），图片解码后回传真实比例防跳动，右下角显示 `42P` 页数胶囊 | `raven_gallery_card_${item.id}` |
| `RavenCompactMediaRow` | `RavenMediaCard.kt` | `(item: MediaItem, onClick, modifier, onLongClick = null, subtitle = null, progressFraction = null, badgeText = null, statusContent = null, trailingContent = null)` — 横向列表行（视频缩略图 `118×68dp`，图集 `68×90dp`），用于搜索结果、历史、收藏、片单与下载列表 | `raven_compact_row_${item.id}` |
| `RavenCrimsonProgressBar` | `RavenMediaCard.kt` | `(fraction: Float, modifier, trackHeight = 2.5.dp)` — 续播/续读底条 | — |
| `RavenSectionHeader` | `RavenSectionHeader.kt` | `(title, modifier, subtitle = null, actionLabel = null, onActionClick = null)` — 右侧可选 `>= 48dp`「查看全部」箭头按钮 | — |
| `RavenHorizontalShelf` | `RavenSectionHeader.kt` | `(modifier, title = null, subtitle = null, actionLabel = null, onActionClick = null, state = rememberLazyListState(), contentPadding = horizontal(16.dp), itemSpacing = 12.dp, content: LazyListScope.() -> Unit)` | — |

### 3.3 搜索、筛选、分组列表与底部表单组件

| Composable | 所在文件 | 核心参数与典型用法 | 内置 `testTag` |
|---|---|---|---|
| `RavenSearchField` | `RavenSearchField.kt` | `(query, onQueryChange, modifier, placeholder = "搜索作品、标签、作者…", onSearch = null, onClear = null, enabled = true, readOnly = false, trailingContent = null)` — 全应用**唯一**搜索胶囊（`Surface2`、`heightIn(min = 48.dp)`、聚焦绯红描边与光标、一键清空） | `raven_search_field`, `raven_search_clear` |
| `RavenTextField` / `RavenStyledTextField` | `RavenTextField.kt` · `RavenStyledTextField.kt` | v3.1 统一输入框：`Surface2 + ControlStroke` 描边、`ErrorFill` 错误框、错误 0 位移淡入 + `ErrorOutline` + `Assertive` 播报；`RavenStyledTextField` 覆盖 6 变体（`SingleLine` / `MultiLine` / `Password` / `Number` / `Pin` / `Url`）× 7 交互态 | — |
| `RavenSegmentedTabs` | `RavenSegmentedTabs.kt` | 等宽分段标签、滑动选中底板、`10dp` 水平内边距、键盘焦点环（`focusRing`）与 200% 大字体三级降级（自动扩高至 `56dp` 并启用可滚轨道） | 调用方通过 `itemModifier` 提供 |
| `RavenFilterChip` / `RavenFilterChipRow` | `RavenFilterChipRow.kt` | 胶囊筛选条（`8dp` 水平间距、仅垂直扩展 `>= 48dp` 触控热区、可选独立尾部移除按钮 `onDismiss`、共享弹簧滑块与 `ravenSpringPress`） | — |
| `RavenTag` | `RavenTag.kt` | 纯静态元数据标签（`Surface1 + 0.5dp Hairline`、`heightIn(min = 34.dp)`、零点击与焦点语义，与 `RavenFilterChip` 严格区分） | — |
| `RavenCollapsibleTagSection` | `RavenCollapsibleTagSection.kt` | v3.2 统一可折叠标签区：默认显示 `RAVEN_DEFAULT_COLLAPSED_TAG_COUNT (8)` 个标签并支持平滑展开/收起 | `raven_tags_toggle` |
| `RavenDetailActionBar` | `RavenDetailActionBar.kt` | v3.2 统一详情页单行核心动作栏（`<= 5` 等宽槽、`>= 52dp` 触控区、`ravenSpringPress`、可选 `frosted` 表面与溢出「更多」入口） | 由调用方 `RavenDetailActionItem.testTag` 指定 |
| `RavenTopBannerSlot` | `RavenTopBannerSlot.kt` | v3.2 信息流顶部唯一横幅仲裁槽：按优先级裁决强制同屏 `<= 1` 条系统横幅 | — |
| `RavenSpacing` | `theme/RavenSpacing.kt` | v3.2 5 档语义留白常数（`Tight 4dp` / `Inline 8dp` / `Item 12dp` / `GridRow 16dp` / `Section 28dp` / `PageBottom 36dp`） | — |
| `RavenRadioButton` / `RavenCheckbox` / `RavenSwitch` | `RavenRadioButton.kt` · `RavenSelectionControls.kt` · `RavenSwitch.kt` | 全部未选态描边统一使用 `ControlStroke`：`RavenRadioButton`（固定 `1.5dp` 外圈 + `10dp` 弹簧实心圆点 + 交互态光晕）、`RavenCheckbox`/`RavenTriStateCheckbox`（20dp 禁用按压缩放 + 渐进勾勒）、`RavenSwitch`（弹性拉伸拇指 + 独立语义） | — |
| `RavenLanguageBar` | `RavenLanguageBar.kt` | `(selected: ComicLanguage, onSelected, modifier, visible = true, languages = ComicLanguage.entries, showBottomHairline = true)` — 带 `AnimatedVisibility` 垂直折叠的单行语言条（`全部 / 中文 / 日文 / 中＋日`），用于声明 `SiteCapability.LANGUAGE_FILTER` 的漫画站 | `raven_language_bar`, `lang_pill_${language.name.lowercase()}` |
| `RavenGroupedSection` | `RavenGroupedList.kt` | `(modifier, title = null, footer = null, content: ColumnScope.() -> Unit)` — 圆角内嵌分组卡（`Surface1`、`RavenShapes.CardRadius = 16dp`、`0.5dp Hairline`） | — |
| `RavenGroupedDivider` | `RavenGroupedList.kt` | `(modifier, insetWithIcon = false)` — 分组行间 `0.5dp` 细线（已勘误 v3.0 笔误：带图标时缩进 **`56.dp`**，否则 `16.dp`） | — |
| `RavenGroupedRow` | `RavenGroupedRow.kt` | 最小高度 **`56.dp`**（已勘误 v3.0 `52.dp` 笔误）；右侧 `value` 自动 `.tabular()`，超宽或 `320dp × 200%` 大字体时折行至副文案行**绝不 Ellipsis 截断**，并自动触发 320dp×200% 紧凑降级（图标底框 `32→24dp`、箭头 `20→16dp`、水平边距 `16→12dp`） | — |
| `RavenGroupedSwitchRow` | `RavenGroupedControlRows.kt` | `(title, checked, onCheckedChange, modifier, subtitle = null, icon = null, ...)` — 整行可点 `Role.Switch`，激活轨道为 `Crimson` | — |
| `RavenGroupedSliderRow` | `RavenGroupedControlRows.kt` | `(title, value, onValueChange, valueLabel, modifier, subtitle = null, icon = null, valueRange = 0f..1f, steps = 0, enabled = true, onValueChangeFinished = null)` — 右上角实时等宽读数 + 绯红轨道滑块 | — |
| `RavenBottomSheet` / `RavenSheetSurface` | `RavenBottomSheet.kt` | `(onDismissRequest, modifier, sheetState, presentation = Bottom/Center/Auto, detent = Auto/Medium/Large/Fixed(dp), title, subtitle, trailingAction, contentPadding, dismissOnScrimClick = true, confirmValueChange, content)` — `Surface2`、`32dp` 顶圆角（宽屏居中 `28dp` / 最大宽 `480dp`）、支持 Esc 关闭、禁 Sheet 叠 Sheet；单视图顶栏左取消右完成（禁三键同现），可调高度必带 Grabber，含未保存变更滑关触发确认；v4.0 Medium 半屏内嵌透视、Large 全展切 `ULTRA_THICK` 不透明 | `raven_bottom_sheet` |
| `RavenButton` 家族（2 轴 × 8 组合 + 玻璃双样式） | `RavenButton.kt` · `RavenButtonTokens.kt` · `RavenButtonCompat.kt` | 规范入口 `RavenButton(...)`：包含 `Glass`（透明玻璃单色）/ `GlassProminent`（高对比反色或 `CrimsonFill`）；单屏高突出按钮 `≤ 1–2` 个；同组并列用样式区分不用尺寸区分；**严禁 `Danger` 设 Primary**；`loading` 支持动词切换（如「保存 → 保存中…」）+ 锁宽；原有 4 个包装函数保留薄委托 | — |
| `RavenDialog` 家族 | `RavenDialog.kt` · `RavenAlertDialog.kt` · `RavenInputDialog.kt` | 唯一允许使用 `androidx.compose.ui.window.Dialog` 的组件宿主；宽度 `min(屏宽-32dp, 400dp)`（`EXTRA_LARGE >= 1600dp` 上限 `480dp`）、最大高度 `90%`、圆角 `28dp`、Esc 关闭、高风险 `destructive = true` 默认禁用遮罩误关 | `raven_dialog` |
| 浮层家族（`Menu` / `DropdownMenu` / `ContextMenu` / v4.0 `Popover`·`Tooltip`） | `RavenMenu.kt` · `RavenDropdownMenu.kt` · `RavenContextMenu.kt` | `RavenMenu` / `RavenDropdownMenu` / `RavenContextMenu` 在 `< 600dp` 视口自动降级为 `RavenBottomSheet`，危险操作分组置底并带 `DeleteOutline`；`RavenContextMenu` 同时提供长按与单指针溢出触发钮（WCAG 2.5.7）；v4.0 Phase 2 补齐触发源点 `TransformOrigin` 展开、`RavenPopover` 与同组瞬时接力 `RavenTooltip`（≤2 行、Esc 关闭、WCAG 1.4.13） | — |

#### Sheet vs Dialog 选型表（强制约束）

| 场景类型 | 选用组件 | 规则 |
|---|---|---|
| 高风险确认（删除、清空、登出、覆盖、重置） | `RavenConfirmDialog` / `RavenAlertDialog(destructive = true)` | 强打断模态，默认禁用 scrim 误关，主操作用 `RavenButton(High, Danger)` / `RavenDangerButton` |
| 单字段轻量输入（重命名、新建片单） | `RavenInputDialog` | 自动请求键盘焦点，支持回车确认与 Esc 取消 |
| 筛选、排序、片单选择、轻量操作菜单 | `RavenBottomSheet(presentation = Bottom, detent = Medium/Auto)` | 手机底部弹出，支持拖拽与点击遮罩关闭 |
| 登录/Cookie 导入、PIN 设置、网络诊断、更新详情 | `RavenBottomSheet(presentation = Center)` | 手机端底部弹出；折叠屏/平板/桌面（`>= 600dp` 且高度 `>= 480dp`）自动居中为 `480dp` 面板 |
| 浮层菜单与上下文操作 | `RavenPopover` / `RavenMenu` / `RavenContextMenu` | `>= 600dp` 锚定弹出，`< 600dp` 自动降级 `RavenBottomSheet` |
| 多窗口自适应断点（`RavenWindowClass` + `RavenHeightClass`） | `RavenLayout.kt` / `RavenWindowMetrics.kt` | 宽度 5 档（`COMPACT` / `MEDIUM` / `EXPANDED` / `LARGE` / `EXTRA_LARGE >= 1600dp`）+ 高度 3 档（`SHORT < 480dp` / `NORMAL` / `TALL >= 720dp`） |

### 3.4 媒体浮层、分站图片、列表行与骨架反馈组件

| Composable | 所在文件 | 核心参数与关键设计 | 内置 `testTag` |
|---|---|---|---|
| `RavenVisualHud` | `RavenVisualHud.kt` | `(visible: Boolean, icon: ImageVector, label: String, modifier, progress: Float? = null, accentColor = InkPrimary)` — 播放器亮度/音量/快进/倍速、阅读器亮度/缩放的居中毛玻璃胶囊 HUD（`ULTRA_THIN`），进度条 `108×4dp`，文案强制 `tnum` | `raven_visual_hud` |
| `RavenSnackbar` / `RavenSnackbarHost` | `RavenSnackbar.kt` | `Surface2`、`ControlShape (12dp)` + **左侧 `3dp` 语义色条** + `18dp` 语义图标（`NEUTRAL` / `SUCCESS` / `WARNING` / `ERROR`），错误与警告采用 `Assertive` liveRegion；`resolveSnackbarDurationMs` 按字数/操作/错误与 TalkBack 1.5× 计算驻留时长 | — |
| `RavenAvatar` | `RavenAvatar.kt` | `RavenAvatarSize` 四档（`XS 24dp` / `SM 32dp` / `MD 40dp` / `LG 56dp`），无图或加载失败时优雅回退 `Surface3 + InkPrimary` 首字头像 | — |
| `RavenDownloadRow` | `RavenDownloadRow.kt` | 覆盖下载 13 态（`QUEUED` / `DOWNLOADING` / `PAUSED_USER` / `PAUSED_METERED` / `FAILED` / `VERIFYING` / `EXTRACTING` / `COMPLETED` / `CANCELLED` / `NO_SPACE` / `PERMISSION_DENIED` / `RATE_LIMITED` / `FILE_MISSING`），含 `4dp` 进度条、`tnum` 字节摘要、双通道 `RavenStatusPill`、2Hz 节流辅助与 `<= 320dp` 尾部操作自动折叠 | — |
| `RavenContinueWatchingRow` | `RavenContinueWatchingRow.kt` | `118×68dp` 缩略图 + `2.5dp` 绯红续播底条 + `tnum` 剩余时长 + 独立 `48dp` 移除按钮（不与进度条重叠） | — |
| `RavenImage` + `LocalRavenImageRequestDecorator` | `RavenImage.kt` | 通过 `LocalRavenImageRequestDecorator` 注入 `:core:network` 的 `::ravenImageRequestDecorator`（附加 `SiteIdKey`、站点 Referer/UA 与分站缓存键）；同时消费 `LocalSafeCoverMode`（Boss Key 防窥） | `raven_image_ready`, `raven_image_error` |
| `RavenFloatingToolbar` + `RavenToolbarAction` | `RavenFloatingToolbar.kt` | 悬浮毛玻璃胶囊操作栏（`THIN` + `PillShape` + `1.5dp` 折射边 + `>= 48dp` 动作区），支持选中计数、取消选择与 `LocalReduceTransparency` 降级 | `raven_floating_toolbar`, `raven_floating_toolbar_action_${action.id}` |
| `Modifier.ravenDragMultiSelect` + `computeDragSelectRange` | `RavenDragMultiSelect.kt` | 长按滑动连续多选修饰符（同时配合长按进多选 + 单击勾选满足 WCAG 2.5.7 单指针替代） | — |
| `RavenStatusPill` | `RavenStates.kt` | `(text, modifier, tone: RavenStatusTone = NEUTRAL, icon = null, tabular = true, pulsing = false)` — 5 语义色 + 强制双通道 `14dp` 图标 | — |
| `RavenEmptyState` / `RavenErrorState` | `RavenStates.kt` · `RavenErrorCatalog.kt` | `RavenEmptyState`（默认 `RavenIcons.Outlined.Inbox`）与 `RavenErrorState`（支持 `RavenErrorCategory` 预设分类 + `Assertive` 播报 + 重试/次操作按钮） | `raven_empty_state`, `raven_error_state`, `raven_error_retry` |
| 6 类场景骨架屏 + 基础骨架 | `RavenSkeletons.kt` · `RavenStates.kt` | `RavenHeroSkeleton`、`RavenDetailSkeleton`（自适应单/双栏）、`RavenSettingsSkeleton`（`56dp` 分组行）、`RavenShelfSkeleton`（`204dp` 货架槽）、`RavenSearchResultSkeleton`（按 `resolveGridColumns` 列数）、`RavenDownloadListSkeleton`（匹配 `RavenDownloadRow` 与 `4dp` 进度条），与实态几何差 ≤ 2dp | `raven_loading_skeleton` |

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

### 3.6 响应式媒体网格、高度分级、宽屏双栏与折叠屏姿态适配

#### 宽度 5 档（`RavenWindowClass`）与高度 3 档（`RavenHeightClass`）
- **宽度 5 档**：`COMPACT (< 600dp → Bar)` / `MEDIUM (600–839dp → Rail 72dp)` / `EXPANDED (840–1199dp → Extended Rail 96dp)` / `LARGE (1200–1599dp → Permanent Drawer 280–320dp)` / **`EXTRA_LARGE (>= 1600dp → 网格上限 8 列，Dialog 上限 480dp)`**；最小支持窗口 `320dp × 360dp`。
- **高度 3 档 `RavenHeightClass`**：`SHORT (< 480dp)` / `NORMAL (480–719dp)` / `TALL (>= 720dp)`。
  - **`SHORT` 档 5 项强制降级**：① `RavenHeroBanner` / `RavenHeroSkeleton` 高度钳制 `heightIn(min = 240.dp, max = 0.6 × viewportHeight)`；② `NavigationRail` 切为紧凑 `48dp` 无标签可滚（`RavenShortNavigationRail.kt`）；③ `RavenListDetailLayout` 强制退回单栏；④ `RavenTopBar` 展开高度上限 `56dp`；⑤ `RavenBottomSheet` 上限 `90%` 且内容可滚。

#### 网格列数唯一公式（`RavenGridColumns.kt`）
全仓所有漫画瀑布流与视频网格统一调用 `resolveGridColumns(availableWidthDp, minCardWidthDp, maxColumns)`（`MANGA_MIN_CARD_WIDTH_DP = 180`、`VIDEO_MIN_CARD_WIDTH_DP = 216`、`GRID_PAGE_MARGIN_DP = 16`、`GRID_ITEM_SPACING_DP = 12`）：

```kotlin
val usable = availableWidthDp - 2 * GRID_PAGE_MARGIN_DP
val cols = (usable + GRID_ITEM_SPACING_DP) / (minCardWidthDp + GRID_ITEM_SPACING_DP)
return cols.coerceIn(2, maxColumns) // 默认上限 6，EXTRA_LARGE (>= 1600dp) 上限 8
```

#### 宽屏双栏主从视图（`RavenListDetailLayout`）
- **主栏固定宽度表**：`< 840dp` 单栏 / `840–1199dp → 360dp` / `1200–1599dp → 400dp` / `>= 1600dp → 440dp`（`SHORT` 高度档强制单栏）。
- **已覆盖页面**：设置页（`SettingsScreen`）、资料库主页（`LibraryHubScreen`）、发现页（`ExploreScreen`），以及视频播放器（`>= 840dp`）。漫画、图集、音声和小说使用第 7 节的共用详情布局。

#### 折叠屏 Tabletop / Book 姿态适配（`androidx.compose.material3.adaptive` + `windowPosture`）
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
        NAV["Type-Safe NavHost (34 个已注册 RavenRoute)<br/>Browse · Library · GalleryDetail · Reader · AudioWork · Novel · Settings"]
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
   - 托管 `RavenAppShell`（34 个已注册目的地 Type-Safe `NavHost`）与实现 `MainActivityHostActions`：启动 `PlayerActivity` / `SiteAuthActivity`、SAF 文件创建/打开/目录授权（`ACTION_CREATE_DOCUMENT` / `OpenDocument` / `OpenDocumentTree`）、`FileProvider` 分享、`RavenUpdateInstaller` 未知来源权限与 APK 安装、以及阅读器窗口控制（沉浸系统栏、独立屏幕亮度、`FLAG_KEEP_SCREEN_ON`、硬件音量键短按/长按翻页）。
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

### 4.2 全部 34 个已注册 Type-Safe `RavenRoute` 清单（`RavenRoute.kt`）

`RavenRoute.kt` 共定义 36 个 `@Serializable` 类型，其中 **34 个已注册为 `NavHost` 目的地**（由 `BrowseDestinations.kt` / `LibraryDestinations.kt` / `MediaDestinations.kt` / `SettingsDestinations.kt` 注册，`AppDiGraphTest` 验证双向编解码）；另有 2 个非独立目的地辅助类型：**`ReaderParent`**（嵌套父作品信息）与 **`VideoLookup`**（`VideoDetail` 与 `LookupResults` 的内部跳转包装）。

| 组别 | # | 路由类型 (`RavenRoute.*`) | 参数签名 | 目标 Screen（所属模块） | 显示主导航壳 |
|---|---:|---|---|---|---|
| **5 顶级入口** | 1 | `Home` | `data object` | `HomeScreen` (`:feature:browse`) | 是 |
| | 2 | `Explore` | `data object` | `ExploreScreen` (`:feature:browse`) | 是 |
| | 3 | `Search` | `initialQuery = null, crossSite = false, sourceSiteId = null, initialMediaKind = null, savedSearchId = null` | `SearchScreen` (`:feature:browse`) | 是 |
| | 4 | `Library` | `data object` | `LibraryHubScreen` (`:feature:library`) | 是 |
| | 5 | `Profile` | `data object` | `ProfileScreen` (`:feature:library`) | 是（带未读收件箱角标） |
| **3 浏览子页** | 6 | `SiteFeed` | `siteId, section, category, query, scope = "ALL", title, sort, page, mediaKind, includeTags` | `SiteFeedScreen` (`:feature:browse`) | 否 |
| | 7 | `SiteDirectory` | `siteId: String, section: String, parentTitle: String? = null` | `SiteDirectoryScreen` (`:feature:browse`) | 否 |
| | 8 | `SiteFunctions` | `siteId: String` | `SiteFunctionsScreen` (`:feature:browse`) | 否 |
| **6 图集/阅读/音声/视频/小说** | 9 | `GalleryDetail` | `siteId, mediaId, url, offlineOnly = false, parent: ReaderParent? = null` | `GalleryDetailScreen` (`:feature:reader`) | 否 |
| | 10 | `Reader` | `siteId, mediaId, url, startPage = 0 (UNSPECIFIED_START_PAGE), offlineOnly = false, queueToken = null, parent: ReaderParent? = null` | `ReaderScreen` (`:feature:reader`) | 否（连读下一本时 `popUpTo<Reader>(inclusive = true)` 原地替换防栈堆积） |
| | 11 | `VideoDetail` | `siteId, mediaId, url, title = "", coverUrl = "", offlineOnly = false, queueToken = null, positionMs = null` | `MediaDestinations` 恢复后拉起 `PlayerActivity` | 否（视频查标签/作者返回后恢复播放） |
| | 12 | `AudioWork` | `siteId, mediaId, url, title = "", coverUrl = "", queueToken = null, showDownloadOptions = false, offlineOnly = false` | `AudioWorkScreen` (`:feature:player`) | 否（离开页面后可经 `AudioMiniBar` 后台续播） |
| | 13 | `NovelDetail` | `siteId, mediaId, url, title = "", coverUrl = "", notice = "", offlineOnly = false` | `NovelDetailScreen` (`:feature:reader`) | 否 |
| | 14 | `NovelReader` | `siteId, mediaId, novelUrl, chapterId, chapterUrl, novelTitle = "", coverUrl = "", offlineOnly = false` | `NovelReaderScreen` (`:feature:reader`) | 否 |
| **10 资料库子页** | 15 | `Downloads` | `data class(siteId: String? = null)` | `Downloads` 标签页 / `LibraryHubScreen` (`:feature:library`) | 否 |
| | 16 | `ShelfDetail` | `shelfId: String` | `ShelfDetailScreen` (`:feature:library`) | 否 |
| | 17 | `SmartShelfDetail` | `smartShelfId: String` | `SmartShelfDetailScreen` (`:feature:library`) | 否 |
| | 18 | `Favorites` | `data class(siteId: String? = null)` | `Favorites` 标签页 / `LibraryHubScreen` (`:feature:library`) | 否 |
| | 19 | `History` | `data object` | `HistoryScreen` (`:feature:library`) | 否 |
| | 20 | `ImageFavorites` | `data object` | `ImageFavorites` 标签页 / `LibraryHubScreen` (`:feature:library`) | 否 |
| | 21 | `Subscriptions` | `siteId: String? = null` | `SubscriptionsUpdatesScreen` (`:feature:library`) | 否 |
| | 22 | `GlobalInbox` | `data object` | `SubscriptionsUpdatesScreen` (`:feature:library`) | 否 |
| | 23 | `LocalLibrary` | `data object` | `LocalLibrary` 标签页 / `LibraryHubScreen` (`:feature:library`) | 否 |
| | 24 | `Stats` | `data object` | `StatsScreen` (`:feature:library`) | 否 |
| **10 设置子页** | 25 | `Settings` | `section: String? = null, diagnosticsSiteId: String? = null` | `SettingsScreen` (`:feature:settings`) | 否 |
| | 26 | `SiteAccount` | `siteId: String` | `SiteAccountScreen` (`:feature:settings`) | 否 |
| | 27 | `BlockedTerms` | `siteId: String` | `BlockedTermsScreen` (`:feature:settings`) | 否（保留历史返回栈 ID） |
| | 28 | `TagDictionary` | `data object` | `TagDictionaryScreen` (`:feature:settings`) | 否 |
| | 29 | `BackupRestore` | `showWebDav: Boolean = false` | `BackupRestoreScreen` (`:feature:settings`) | 否 |
| | 30 | `LanSync` | `data object` | `LanSyncScreen` (`:feature:settings`) | 否 |
| | 31 | `Feedback` | `data object` | `FeedbackScreen` (`:feature:settings`) | 否 |
| | 32 | `StorageMigration` | `data object` | `StorageMigrationScreen` (`:feature:settings`) | 否 |
| | 33 | `StorageHealth` | `data object` | `StorageHealthScreen` (`:feature:settings`) | 否 |
| | 34 | `DuplicateScanner` | `data object` | `DuplicateScannerScreen` (`:feature:settings`) | 否 |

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

## 5. 无障碍（WCAG 2.2）、三大状态机、`testTag` 与自动化验证防线

### 5.1 WCAG 2.2 P0 无障碍与 200% 大字体强制规范

1. **最小触控面积 `>= 48dp`**：所有按钮、Chip（仅垂直扩热区保留 8dp 水平间距）、站点切换胶囊、顶栏图标、轮播暂停按钮与分组行均需满足 `>= 48dp`（`RavenGroupedRow` 最小高度 **`56.dp`**，可用 `Modifier.ravenTouchTarget()`）。
2. **10 类语义标注与 18 行播报策略**：
   - 所有页面顶栏标题、Sheet 标题、货架节标题、分组标题必须标注 `Modifier.semantics { heading() }`。
   - **LiveRegion 分级**：一般状态变更用 `LiveRegionMode.Polite`（500ms 去抖）；**仅错误与警告**（输入校验错、错误态、错误/警告 Snackbar）使用 `LiveRegionMode.Assertive`。
   - 纯图标按钮必须提供清晰中文 `contentDescription`；装饰性图标传 `contentDescription = null` 避免 TalkBack 冗余播报。
3. **WCAG 2.2 专项达标**：
   - **2.4.11 焦点不遮挡**：键盘焦点环统一走 `Modifier.ravenFocusRing()`（`1.25dp FocusRing + 2dp` 偏移 + `6%` 底色提亮双通道），不被底部悬浮条/Sheet 遮挡。
   - **2.5.7 拖拽单指针替代（6 处全覆盖）**：包括 `RavenDragMultiSelect` 支持长按进多选 + 单击勾选、`RavenContextMenu` 附带溢出按钮、Sheet/Slider/排序项全具备单击替代路径。
   - **3.3.8 无认知障碍认证**：`RavenAppLockOverlay` PIN 允许粘贴、禁止输满自动提交、输错不清空输入。
   - **Hero 轮播无障碍**：TalkBack 开启时默认暂停自动轮播，用户手动开启后驻留延长至 `12s`。
4. **200% 大字体与 `320dp` 窄屏弹性排版**：
   - 顶栏、搜索框、按钮、卡片行一律使用 `heightIn(min = ...)` 替代固定 `height(...)`。
   - `RavenGroupedRow` 右侧数值按 `maxValueWidth = (148.dp * fontScale).coerceAtMost(availableWidth * 0.45f)` 测算，超宽或 `320dp × 200%` 折行到副文案行，**数值/时间/文件名严禁 Ellipsis 截断**。
5. **减弱动效、独立触感与降低透明度**：
   - 新增任何动画/视差/轮播/交叉淡入必须检查 `LocalMotionReduced.current`（减弱动效时全部 3 处视差与 `ambientHeroGlow` 归零，但**绝不关闭 `LocalHapticEnabled`**）。
   - 新增任何毛玻璃容器必须走 `RavenFrostedBox` / `ravenFrostedSurface` 自动响应 `LocalReduceTransparency.current`。

### 5.2 三大跨页核心状态机

| 状态机 | 状态集合与流转约束 | 关键工程不变量 |
|---|---|---|
| **站点切换（4 态）** | `Idle → Switching → Settled / Failed` | 切换失败执行原子回滚保留原站点；`CancellationException` 静默取消不报错；通过 `site_switch_state` 统一同步导航栏与浏览页 |
| **下载生命周期（13 态）** | `QUEUED` / `DOWNLOADING` / `PAUSED_USER` / `PAUSED_METERED` / `VERIFYING` / `EXTRACTING` / `COMPLETED` / `FAILED` / `NO_SPACE` / `PERMISSION_DENIED` / `RATE_LIMITED` / `FILE_MISSING` / `CANCELLED` | 计费网络暂停映射 `WARNING` 胶囊；失败原因细分可恢复与权限类；进度字节播报强制 **2Hz（`>= 500ms`）** 节流 |
| **播放器姿态（5 态）** | `Portrait` / `Landscape` / `Fullscreen` / `PiP` / `Tabletop` | **自动播放绝不自动全屏**；TalkBack 开启时播放控制条不自动隐藏；scrubber 手势按水平/垂直方向准确判定避免误触 |

### 5.3 自动化质量防线（RulesTest + Roborazzi + Detekt + Redlines）

修改 `:core:designsystem` 或任何 UI 屏后，必须运行对应自动化验证：

```powershell
# 1. 仓库静态红线扫描（方案 B：:core:designsystem <= 350 有效行、其余模块 <= 450 有效行、单 @Composable <= 80 行、禁硬编码色/裸 AlertDialog 等）
powershell -NoProfile -File .\scripts\check-redlines.ps1

# 2. 架构静态规则单测（当前 18 条静态规则 + v4.0 扩展门禁：零 #FF8DB4、零组件硬编码色、纯无状态禁 StateFlow、Dialog 宿主边界、禁 Material Icons、禁 rememberInfiniteTransition、RenderEffect 门控、禁 Crimson 容器底、Feature 零互依、ControlStroke 契约、特效白名单、零废话文案、禁 feature 模态教程；v4.0 Phase 0 增补禁 UI ease-in / 禁 scale(0f) / 禁 ≤14sp 细字重 / 禁内容层玻璃滥用 / 65ch 行宽与 Danger 禁设 Primary 守卫）
.\gradlew.bat :core:designsystem:testDebugUnitTest --tests "*RavenDesignSystemRulesTest" --no-daemon

# 3. 核心组件 Roborazzi 视觉回归基线（core/designsystem/src/test/snapshots/）
.\gradlew.bat :core:designsystem:verifyRoborazziDebug --no-daemon
# 刻意变更视觉规范并经确认后更新基线：
.\gradlew.bat :core:designsystem:recordRoborazziDebug --no-daemon

# 4. 全量设计系统单测与 Detekt 静态检查
.\gradlew.bat :core:designsystem:testDebugUnitTest :detekt --no-daemon
```

### 5.4 稳定 `testTag` 命名约定

- **命名风格**：全小写蛇形 `snake_case`，按 `<模块或组件前缀>_<语义角色>[_<动态id>]` 组织；复杂模块（如播放器、阅读器）集中收敛到 `object *TestTags` 常量类，避免测试与 UI 漂移。
- **核心已锁定 `testTag` 索引**（部分已由 `app/src/androidTest/kotlin/com/raven/app/RavenSmokeAndroidTest.kt` 强断言，**修改需同步更新测试**）：
  - **导航壳与公共组件**：`raven_adaptive_scaffold`、`nav_home` / `nav_explore` / `nav_search` / `nav_library` / `nav_profile`、`raven_site_switcher_pill`、`raven_hero_banner`、`hero_play_cta`、`hero_watch_later_cta`、`raven_language_bar`、`lang_pill_<lang>`、`raven_search_field`、`raven_search_clear`、`raven_bottom_sheet`、`raven_visual_hud`、`raven_empty_state`、`raven_error_state`、`raven_error_retry`、`raven_loading_skeleton`、`raven_image_ready` / `raven_image_error`。
  - **浏览 / 资料库 / 设置核心屏幕**：`browse_home_screen`、`browse_explore_screen`、`browse_search_screen`、`site_switcher_sheet`、`site_switcher_content`、`site_tile_<siteId>`、`library_hub_screen`、`profile_screen`、`profile_settings_button`、`settings_screen`、`settings_list`、`settings_reduce_transparency`、`settings_backup_restore_row`、`settings_back_button`、`site_auth_activity_root`。
  - **集中常量对象**：
    - `PlayerTestTags`（`feature/player/.../PlayerContracts.kt`）：36 个稳定常量（`player_screen`、`player_surface`、`player_gesture_layer`、`player_scrubber`、`player_*_sheet` 等）。
    - `ReaderTestTags`（`feature/reader/.../ReaderTestTags.kt`）：23 个稳定常量（`gallery_detail_screen`、`reader_screen`、`reader_top_bar`、`reader_chapter_picker`、`reader_open_detail`、`reader_*_sheet` 等）。

---

## 6. 大屏文件分层与拆分约定

按照方案 B 有效行红线（`AGENTS.md` §2.1 与 `scripts/check-redlines.ps1`：`:core:designsystem` ≤ **350 有效行**，其余生产模块 ≤ **450 有效行**，单个 `@Composable` ≤ **80 行**；`scripts/audit-stats.ps1` 的 `> 1200 行` 巡检另用于排查超大测试与夹具文件），`Screen` 按「职责层」拆成同包多文件，本仓库固定使用下列命名与可见性规则：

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

---

### 6.2 参数承载对象约定（红线参数上限的落地形态）

`scripts/check-redlines.ps1` 对参数数量设硬上限（`@Composable` ≤ 14、普通函数 ≤ 10、非 `data class` 构造 ≤ 12）。当一个 Screen 入口需要承载大量回调与状态时，按下表收敛，而不是继续追加参数：

| 承载类型 | 形态 | 职责 | 已落地示例 |
|---|---|---|---|
| `XxxActions` | `internal class`（字段 ≤ 12）或 `internal data class` | 一组同类回调（查询 / 选择 / 批量 / 条目 / 分组）；字段过多时再拆子包 | `DownloadsScreenActions` 的 `filters`/`selection`/`item`/`tools`/`batch`/`groups` 子包、`SearchQueryActions`、`BrowseSiteActions` |
| `XxxCallbacks` / `XxxChrome` | `internal data class` | 一次性回调与呈现态（操作提示条、安全封面、返回、教程） | `SearchScreenCallbacks`、`SearchScreenChrome` |
| `XxxState` / `XxxBundle` | `internal data class` | 跨层传递的只读状态（站点切换器、卡片集合、分页） | `SiteSwitcherState`、`BrowseCardBundle`、`BrowseGridPaging` |
| `XxxDependencies` | `data class` | ViewModel 的构造依赖；`data class` 构造器被门禁显式豁免 | `SearchViewModelDependencies`、`ExploreViewModelDependencies`、`HomeViewModelDependencies` |

硬性规则：

1. **入口装配、内容层只收**：动作对象在 Screen 入口（`XxxScreen`）构建，`XxxScreenContent` 与其下游只接收承载对象，不再逐个透传 lambda。
2. **只搬不改**：拆分只搬运参数与回调归属；渲染分支、回调执行顺序、默认值语义必须逐条保持不变，`@Stable` 标注范围不得缩小。
3. **可见性与命名**：承载类型一律 `internal`（ViewModel 依赖包因 `ViewModel` 为 `public` 而随之为 `public`）；纯值集合用 `data class`，需要独立持有 `MutableState` 的用 `internal class` + `@Stable`。
4. **红线只降不升**：新增参数前先确认能否归入既有承载对象；存量条目在 `config/redlines-baseline.json` 中只允许减少（`-UpdateBaseline` 后核对差异只删不增）。

## 7. 作品详情页

漫画、图集、音声和小说共用 `:core:designsystem` 的页面布局。站点提供作品数据，功能模块负责阅读、播放、缓存和导航回调。首页轮播继续使用 `RavenHeroBanner`。

### 7.1 布局和滚动

- `RavenWorkDetailScaffold` 负责画布、顶栏、封面取色和滚动联动。作品标题随滚动进入顶栏。减少动效或降低透明度时关闭环境光。
- `RavenWorkDetailList` 在可用宽度至少 840dp、高度至少 480dp 时显示双栏。左栏宽度为容器的 40%，限制在 336–420dp，右侧目录独立滚动。其余尺寸使用单列，作品概览占列表第一项。小说的章节定位通过 `resumeCatalogIndex(twoPane)` 扣除双栏中移到左侧的概览。
- `RavenWorkOverview` 顺序固定为封面与标题、创作者与元数据、主操作、工具栏、简介、标签。可用内容宽度小于 280dp 或字号缩放达到 150% 时，封面与文字改为上下排列。
- `RavenDetailTitle` 默认显示三行，超长标题可以展开。`RavenMetadataRow` 按实测宽度将放不下的胶囊转为可换行文字。`RavenDetailDescription` 只在简介超出三行时提供展开操作。`RavenCollapsibleTagSection` 默认显示八个标签。

### 7.2 媒体交互

| 页面 | 首屏操作 | 后续内容 |
|---|---|---|
| 漫画、图集 | 阅读、续读、选择章节或离线阅读，封面保留阅读进度 | 内嵌视频、章节、预览、评论、推荐 |
| 音声 | 播放、暂停、从头播放，封面可切换播放状态 | 音轨、文件夹、评论、推荐，底部保留播放控制 |
| 小说 | 阅读、续读、定位上次章节，封面可放大 | 目录排序、分卷展开、按卷缓存 |
| 视频 | 保留播放器，详情位于画面下方或侧栏 | 共用标题、元数据、工具栏、简介和标签，时间戳仍可跳转 |

`RavenWorkPrimaryAction` 统一阅读和播放按钮。`RavenDetailActionBar` 提供最多五个等宽操作位，非视频作品的首项为收藏。音声的片单、小说的浏览器打开和清缓存收在「更多」中。新媒体接入时复用这些组件，具体能力由功能模块决定。

### 7.3 阅读设置与作品评论

- 漫画和小说阅读器共用 `ReaderSettingsMenu`。分类列表和二级设置在同一张底部面板里切换，返回时保留列表的滚动位置。关闭按钮直接回到正文。
- 详情页和阅读器通过 `SitePlugin.workFeatures()` 读取站点声明。宿主维护原生组件、导航、主题和用户偏好，插件可调整已有模块的可见性与顺序。详见[站点插件指南](SITE_PLUGIN_GUIDE.md#16-作品详情和阅读设置)。
- 拷贝漫画和拷贝轻小说通过 `SitePlugin.commentSource` 提供作品评论。详情页顶栏的「评论」和阅读设置中的「作品评论」共用只读列表。章节入口也读取所属作品的讨论。离线阅读和不支持评论分页的站点不显示这两个入口。
- 评论按需分页，加载失败时保留已显示的内容并允许重试。漫画详情原有的评论预览继续保留。
