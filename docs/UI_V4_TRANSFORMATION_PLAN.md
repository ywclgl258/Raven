# Raven 前端与 UI/UX v4.0 全面改造方案 (`UI_V4_TRANSFORMATION_PLAN.md`)

> **目标体系**：**Dark Obsidian × Apple Design (HIG) × Liquid Glass × Fluid Craft × Netflix Cinema**（Design System v4.0）  
> **规范基线**：[`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md) · [`DESIGN_AND_UI_GUIDE.md`](DESIGN_AND_UI_GUIDE.md)  
> **本地技能依赖**：[`.agents/skills/apple-design-skill/`](../.agents/skills/apple-design-skill/SKILL.md)（含 [liquid-glass.md](../.agents/skills/apple-design-skill/references/hig/liquid-glass.md)、[buttons.md](../.agents/skills/apple-design-skill/references/hig/buttons.md)、[icons.md](../.agents/skills/apple-design-skill/references/hig/icons.md)、[sheets.md](../.agents/skills/apple-design-skill/references/hig/sheets.md)、[tab-bars.md](../.agents/skills/apple-design-skill/references/hig/tab-bars.md)、[toolbars.md](../.agents/skills/apple-design-skill/references/hig/toolbars.md)、[typography.md](../.agents/skills/apple-design-skill/references/hig/typography.md)、[code-audit.md](../.agents/skills/apple-design-skill/references/code-audit.md)）· [`.agents/skills/emil-design-eng/`](../.agents/skills/emil-design-eng/SKILL.md)（及 `review-animations` / `remove-animations` / `gestures` / `interrupt-ui` / `choreograph` / `fix-layout-shift` / `break-ui` / `mobile-native` / `animation-performance`）  
> **官方参考**：[Apple Liquid Glass Overview](https://developer.apple.com/documentation/technologyoverviews/liquid-glass)

---

## 1. 改造总览与 12 项现状差距诊断（v3.2 源码实测 → v4.0 目标）

当前代码已完成 v3.2 规范收口（`check-redlines.ps1` 零债务、`config/redlines-baseline.json` 清零、`RavenDesignSystemRulesTest` 18 条规则全部通过），但对照 **Apple Design (HIG 2025/2026) + Liquid Glass + Emil Kowalski 设计工程法则**，源码在 **材质、阴影、字体、控件、图标、动效、导航、零抖动** 全维度存在以下 **12 项核心差距**：

| # | 维度 | 现状源码证据 | 差距诊断 | v4.0 改造目标 |
|---|---|---|---|---|
| 1 | **玻璃材质** | `core/designsystem/.../theme/RavenOpticalSurface.kt` | `blurRadius` 标记 `@Suppress("UNUSED_PARAMETER")`，底层仅线性渐变遮罩；缺少 `Regular` / `Clear` 双语义变体、亮底 35% 暗化层、API 33+ AGSL 折射与触点高光、`GlassGroup` 与滚动柔边 | 引入 `RavenGlassVariant`（`Regular`/`Clear`）、亮底 35% Dimming、API 33+ `RuntimeShader` 菲涅尔折射与镜面光、`RavenGlassGroup` 与 `RavenScrollEdgeMask` |
| 2 | **阴影与高程** | `core/designsystem/.../theme/`（缺失独立 `RavenElevation.kt`） | 仅靠 `Surface1..3` 阶梯与单层 `shadowElevation`，无**接触影 + 环境影双层复合柔影**与**顶部 `1px` 镜面内高光折射边**体系，浅色缺柔和透明微影规范 | 新增 `RavenElevation.kt` 5 档体系（Level 0 零重影；Level 1–4 双层复合柔影 + 顶部 `1px` 内高光折射边；浅色微影替实边；降透明退化 `1dp` 实线） |
| 3 | **字体与截断** | `core/designsystem/.../theme/RavenTypography.kt` & 宽屏文块 | 仅 `displayLarge` 带 `-0.8sp` 负追踪，其余大字阶缺渐进光学负字距；缺强调态字重配对与 `≤14sp` 细字重禁令；宽屏正文缺 `≤ 65ch` 限宽；路径/文件名缺 `MiddleEllipsis` | 升级光学字距表与强调字重配对表、`≤14sp` 禁细字重守卫、`widthIn(max = 640.dp)`（`≤ 65ch`）、自然标题化、`>7天` 绝对日期与 `MiddleEllipsis` |
| 4 | **导航与顶栏** | `core/designsystem/.../component/RavenAdaptiveNavigation.kt` & `RavenTopBar.kt` | `COMPACT` 底栏仍为贴边全宽 `RectangleShape` 实底条；不支持下滚与 `AudioMiniBar` 内联最小化；顶栏部分页面缺严格左/中/右三区与 `<15` 字精炼标题 | 手机端升级悬浮 `Regular` 液态玻璃胶囊底栏 + 内容穿透 + Eased 柔边 + 下滚与 `AudioMiniBar` 内联最小化；宽屏侧栏内容 Edge-to-Edge；`RavenTopBar` 三区无边框图标 |
| 5 | **按钮角色与玻璃按钮** | `core/designsystem/.../component/RavenButton.kt` & `RavenButtonTokens.kt` | 缺少 Functional Layer 专用 `Glass` / `GlassProminent` 样式；无「单屏突出按钮 `≤ 2`」「同组禁用尺寸区分主次」「`Danger` 禁设默认 Primary」硬约束；加载态缺进行时动词切换 | 扩展 `RavenButton` 支持 `Glass`（透明玻璃单色）/ `GlassProminent`（高对比或 `CrimsonFill`）；加载态切动词（`保存 → 保存中…`）+ 锁宽；RulesTest 锁定角色红线 |
| 6 | **Sheet 与模态** | `core/designsystem/.../component/RavenBottomSheet.kt` | `Medium` 半屏无外围微内嵌边距；全展 `Large` 不切换高不透明表面；缺单视图左取消/右完成顶栏与可调高度 Grabber 规范、未保存滑关确认 | 半屏微内嵌透视，全展切贴边 + `ULTRA_THICK`；提供规范单视图 Cancel/Done 顶栏、可点击 Grabber（TalkBack 友好）与未保存滑关拦截 |
| 7 | **浮层源点与接力** | `core/designsystem/.../component/RavenDropdownMenu.kt` & `RavenMenu.kt` | `DropdownMenu` 无沿触发源点 `TransformOrigin` 的 `0.94 → 1.0` 缩放展开；文档规划的 `RavenPopover` / `RavenTooltip` 尚无独立实现 | 菜单接入触发源点 `TransformOrigin` 物理展开；新增 `RavenPopover` 与同组瞬时接力 `RavenTooltip`（≤2 行、Esc 关闭） |
| 8 | **图标与启动图标** | `core/designsystem/.../icon/RavenIcons.kt` & `RavenIcon.kt` | 口径 B 仅按尺寸调线宽，缺少**非对称图标（如 `PlayArrow` / 下载 / 分享）光学居中偏置**、邻近字重匹配及玻璃层单色自适应着色约束 | 为 `RavenIcon` 补齐非对称光学重心偏置表、玻璃表面默认单色自适应着色与工具栏去外框规则；持续锁定启动图标前景硬边与单色居中 |
| 9 | **流体动效与进阶过渡** | `core/designsystem/.../theme/RavenMotion.kt` & `RavenSegmentedTabs.kt` | 缺频次裁决表、强 `FluidEaseOut (0.23,1,0.32,1)` / 抽屉曲线 `(0.32,0.72,0,1)` 与 `RavenGesturePhysics` 1:1 可打断引擎；缺 `blur(2dp)` 状态桥接与分段器 Clip 反色 | 新增频次门控与流体曲线；构建 `RavenGesturePhysics`；分段器接入 Clip 剪切层反色；两态交叉切换在 API 31+ 支持 `blur(2dp)` 桥接；运行 `remove-animations` 减法 |
| 10 | **交互控件瞬态玻璃** | `core/designsystem/.../component/RavenSlider.kt` & `RavenSwitch.kt` | 滑块/开关拇指拖动无瞬态玻璃光学高亮；需规范 `Switch` 仅限列表行、列表外用 Toggle Button | 滑块与开关拇指在拖动/按压瞬态启用 `Clear(ULTRA_THIN)` 玻璃光学效果 + Level 1 接触影；列表外两态操作统一用 Toggle Button |
| 11 | **零布局抖动与防挤压** | `app/.../AudioMiniBar.kt` & `RavenAvatar.kt` & `RavenSkeletons.kt` | `AudioMiniBar` 入场缩放 `0.45f`（偏离 ≥0.90f 物理门槛）；`RavenAvatar` 用 `size` 而非 `requiredSize` 易被挤压；骨架屏无 `<300ms` 延迟防闪烁 | `AudioMiniBar` 改 `0.92f→1.0f` 与 `Clear(THIN)` 玻璃球；`RavenAvatar` 改 `requiredSize`；骨架屏接 `~200ms` 防闪屏门控 |
| 12 | **渐变过渡精工** | `core/designsystem/.../component/RavenHeroBanner.kt` & 遮罩渐变 | 底部融黑与滚动遮罩停点较线性，大屏/OLED 易现微弱分段边界 | 全仓渐变升级为 ≥5 停点非线性 `RavenEasedGradient` 与 `RavenScrollEdgeMask` |

---

## 2. 双 Skill 与官方手册协同模式 & Android Compose 转译表

### 2.1 三源协同分工

| 来源 | 在 Raven v4.0 中的职责边界 | 冲突裁决优先级 |
|---|---|---|
| [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md) | 最高工程不变量：Dark Obsidian `#09090B`、Route B 表面、Raven Crimson `#FF4D58`（≤8%）、CVD 双通道、WCAG 2.2、API 24–37 兼容性、红线行限 | **第 1 优先级（不可突破）** |
| **Apple Liquid Glass + `apple-design-skill`** | 双层架构（Content vs Functional）、`Regular`/`Clear` 选档、亮底 35% 暗化、5 档阴影与同心圆角、按钮角色与数量预算、TabBar/Toolbar/Sheet/Icons 全部 HIG 准则 | 材质、层级、控件角色、图标与 HIG 审计准则 |
| **`emilkowalski/skills`** | 动效频次减法、强 `ease-out` / `blur(2dp)` / Clip 过渡 / `TransformOrigin`、Track/Release 1:1 可打断手势、Zero CLS（防抖动/防闪烁）、Eased Gradient 与极端数据压测（`break-ui`） | 动效手感、代码减法、零抖动与细节打磨准则 |

### 2.2 Apple / Web 规范 → Android Jetpack Compose (API 24–37) 工程转译表

| Apple / Web 概念 | 严禁的错误照搬 | Raven Android Compose 正确实现 |
|---|---|---|
| `glassEffect(.regular / .clear)` / `backdrop-filter` | 引入第三方 `backdrop` 库；在每个列表卡片上做实时 `RenderEffect` 模糊 | `RavenGlassVariant.Regular / Clear` 映射 5 档 `RavenMaterialTier`；Content Layer 保持不透明；同屏活跃实时模糊/折射区并发 `≤ 2` |
| `GlassEffectContainer` | 多个相邻悬浮控件各自叠阴影和独立背景层 | `RavenGlassGroup` 协调相邻玻璃几何、共享光影边界与状态层，避免重叠双层混浊 |
| 双层柔影 + `inset 0 1px 0` 高光 | 暗色卡片堆大黑阴影；浅色卡片全部用 `1dp` 实灰黑死框 | `RavenElevation` 通过 `drawBehind` 绘制「接触影 + 环境影」双层复合柔影并叠顶部 `1px` 内高光折射边；降透明退化 `1dp` 实线 |
| Scroll Edge Effect | 在顶栏/底栏下方放一条纯色半透明条或硬阴影线 | `RavenScrollEdgeMask`（≥5 停点 `RavenEasedGradient`）在滚动内容进入底栏/顶栏边界时平滑融黑渐隐 |
| `Text` Optical Alignment / Sizing | 手工给每个文字算不同像素偏移 | `RavenTypography` 光学负追踪（`displayLarge -0.8sp` .. `headlineSmall -0.15sp`）+ `RavenIcon` 非对称图形视觉重心偏置表 |
| `Middle` Truncation（文件/路径/邮箱） | 对文件名和路径用 `TextOverflow.Ellipsis` 切掉后缀 | `TextOverflow.MiddleEllipsis`（或纯 Kotlin 头尾保留截断器）保留文件后缀与邮箱域名 |
| `filter: blur(2px)` 交叉融合 | 对整个大列表或慢动画加 `blur(24dp)` 造成 GPU 掉帧 | 仅对状态文字/按钮图标在 `≤ 200ms` 瞬态（API 31+ 且 `!LocalMotionReduced`）用 `RenderEffect.createBlurEffect(2.dp)` |
| `clip-path` 分段反色 | 用慢速逐字颜色 tween 导致半程灰糊 | `RavenSegmentedTabs` 用双层图形 + `Modifier.drawWithContent { clipRect(...) }` 随滑块几何同步裁剪 |
| `buttonStyle(.glass / .glassProminent)` | 所有弹窗和按钮全染满鲜红背景 | `Glass`（透明玻璃单色字）与 `GlassProminent`（高对比反色或唯一 `CrimsonFill`），单屏突出钮 `≤ 2`，`Danger` 禁设 Primary |
| Pointer Events + `useSpring(velocity)` | 用 `animateFloatAsState` 直接包 `offset` 导致拖拽滞后 | `pointerInput` + `VelocityTracker` 在 Track 阶段零缓动 `Animatable.snapTo`，Release 阶段 `animateTo(target, initialVelocity = v)` 支持任意时刻 `stop()` 反抓 |
| `transform-origin: var(--transform-origin)` | Popover/Menu 从屏幕或自身中心 `scale(0f)` 弹出 | 计算触发锚点相对浮层的 `TransformOrigin`，`graphicsLayer { transformOrigin = ...; scaleX/Y = ...; alpha = ... }` 从 `0.94f` 展开 |
| `max-width: 65ch` / `flex-shrink: 0` | 在 `Row` 中对头像使用 `Modifier.size()` 被长文压成椭圆 | 宽屏长正文使用 `widthIn(max = 640.dp)`；头像/定形图标使用 `Modifier.requiredSize(...)` |

---

## 3. 分阶段完全改造路线图（Phase 0 → Phase 5）

### Phase 0：门禁加固与对照基线先行
- **目标**：先把所有 v4.0 新红线锁进测试与静态检查，并记录改造前基准。
- **关键改动**：
  1. 扩展 [`RavenDesignSystemRulesTest.kt`](../core/designsystem/src/test/kotlin/com/raven/app/core/designsystem/RavenDesignSystemRulesTest.kt) 新增 v4.0 规则测试：
     - 禁止在业务模块中使用 `ease-in` 类入场缓动；
     - 禁止 `scaleIn(initialScale = 0f)` / `0f` 缩放出现；
     - 禁止 `≤ 14sp` 文本样式使用 `FontWeight.Thin` / `ExtraLight` / `Light`；
     - 禁止在普通列表卡片/分组行中滥用 `ravenFrostedSurface` / `RavenFrostedBox`（锁死 Functional Layer）；
     - 校验 `RavenAvatar` 保持 `requiredSize` 防挤压、校验 `Danger` 按钮不与 `imeAction` / 默认 Primary 混用。
  2. 参照 `.agents/skills/apple-design-skill/scripts/contrast.mjs` 补全 `RavenThemeContrastTest.kt`：覆盖 `Regular` / `Clear` 玻璃最浅/最亮衬底下的 `4.5:1` AA 下限及深色小字 `7:1` AAA 目标校验、浅色二级字与占位符对比度校验。
  3. 跑通当前 `:core:designsystem:verifyRoborazziDebug` 作为改造前基线快照。
- **验收标准**：`check-redlines.ps1`、`RavenDesignSystemRulesTest`、`RavenThemeContrastTest`、`verifyRoborazziDebug` 全绿。

### Phase 1：`:core:designsystem` Liquid Glass、阴影高程、字体与图标底座
- **目标**：一次性补齐底层四大基础设施：光学材质引擎、5 档阴影高程、Apple 光学字体排版与光学居中图标。
- **涉及文件**：
  - `core/designsystem/.../theme/RavenOpticalSurface.kt`、`RavenTypography.kt`、`RavenTypographyPresets.kt`、`RavenColors.kt`、`RavenLightColors.kt`、`RavenShapes.kt`
  - `core/designsystem/.../motion/RavenAgslShaders.kt` / `RavenAgslPrograms.kt`
  - `core/designsystem/.../component/RavenWindowBlur.kt`、`core/designsystem/.../icon/RavenIcon.kt`
  - 新增 `RavenElevation.kt`、`RavenEasedGradient.kt`、`RavenGlassGroup.kt`、`RavenScrollEdgeMask.kt`、`RavenTextTruncation.kt`
- **具体改造**：
  1. **Liquid Glass 引擎**：实现 `RavenGlassVariant { Regular, Clear }`、亮底 `35%` Dimming 遮罩、API 33+ AGSL 菲涅尔折射与触点镜面高光、API 31–32 原生模糊协同、API 24–30 `noBlurLook` 补偿、以及 `RavenGlassGroup`（同屏并发 `≤ 2` 守卫）。
  2. **5 档阴影高程 `RavenElevation.kt`**：封装接触影 + 环境影双层复合柔影 + 顶部 `1px` 内高光折射边（含浅色微柔影与 `LocalReduceTransparency` 1dp 实线降级）。
  3. **多停点渐隐与滚动柔边**：实现 ≥5 停点 `RavenEasedGradient` 与 `RavenScrollEdgeMask`，升级 `RavenHeroBanner` 底部融黑渐变与角标底色。
  4. **Apple 光学字阶与截断分型**：为 `displayMedium`–`headlineSmall` 补齐渐进光学负追踪、补齐 `Emphasized` 字重配对、长文限宽 `≤ 65ch`、新增文件名/路径/URL/邮箱 `MiddleEllipsis` 工具与 `>7天` 绝对日期格式化器。
  5. **图标光学居中与玻璃单色化**：在 `RavenIcon.kt` 引入非对称图形光学偏置表（`PlayArrow` 等）与邻近字重匹配、玻璃表面单色自适应着色，持续锁死启动图标前景硬边与单色居中。
- **验收标准**：`RavenDesignTokensTest`、`RavenThemeContrastTest`、`RavenTypographyAndLayoutTest`、`RavenAgslAndBlurTest`、`RavenWindowBlurContractTest`、`RavenIconsTest` 全部通过。

### Phase 2：`:core:designsystem` 流体物理动效、组件角色与控件家族精修
- **目标**：注入 Emil 流体手感与 Apple 控件/模态精工，并清理高频冗余动效。
- **涉及文件**：
  - `core/designsystem/.../theme/RavenMotion.kt`、`RavenSpringPress.kt`
  - 新增 `core/designsystem/.../motion/RavenGesturePhysics.kt`、`core/designsystem/.../component/RavenPopover.kt`、`RavenTooltip.kt`
  - 改造 `RavenButton.kt`、`RavenButtonTokens.kt`、`RavenSegmentedTabs.kt`、`RavenAnimatedLabel`/`RavenStateMotion.kt`、`RavenBottomSheet.kt`、`RavenDropdownMenu.kt`、`RavenMenu.kt`、`RavenContextMenu.kt`、`RavenSlider.kt`、`RavenSwitch.kt`、`RavenAvatar.kt`、`RavenSkeletons.kt`、`RavenVisualHud.kt`、`RavenFloatingToolbar.kt`
- **具体改造**：
  1. **动效减法审计（`remove-animations`）**：清理高频快捷键、切页、列表滚动的冗余过渡与延时，保证 100+ 次/天操作 0ms 直切。
  2. **流体曲线、手势引擎与进阶过渡**：
     - 补齐 `FluidEaseOut (0.23,1,0.32,1)`、`SheetFluidCurve (0.32,0.72,0,1)`、`FluidEaseInOut (0.77,0,0.175,1)`；
     - 实现 `RavenGesturePhysics`（1:1 指针 Track + 抓点偏移 + 橡皮筋 + `VelocityTracker` 速度投影 Release + 任意时刻反向打断）；
     - `RavenSegmentedTabs` 改造为 **Clip 剪切层驱动**的像素级同步反色（限 `≤ 5` 项，纯文或纯图禁混搭）；
     - `RavenStateMotion` / 按钮文本切换在 API 31+ 接入瞬态 `blur(2dp)` 交叉融合桥接。
  3. **按钮家族升级**：新增 `Glass` / `GlassProminent` 样式；加载态切进行时动词（`保存 → 保存中…`）+ 锁宽；落实单屏高突出按钮 `≤ 2`、同排同尺寸及 `Danger` 禁设 Primary 规则。
  4. **Sheet 与浮层家族重构**：
     - `RavenBottomSheet`：`Medium` 半屏保留微内嵌边距与 `28–32dp` 圆角，`Large` 全展切换贴边 + `ULTRA_THICK` 高不透明；新增单视图 Cancel/Done 顶栏插槽、TalkBack 可点击 Grabber 与未保存滑关拦截；禁止 Sheet 叠 Sheet。
     - `RavenDropdownMenu` / `RavenMenu` / `RavenContextMenu` 接入基于锚点的 `TransformOrigin`（`0.94→1.0 + alpha`）展开；新增 `RavenPopover` 与同组瞬时接力 `RavenTooltip`。
  5. **交互控件与 Zero CLS**：
     - `RavenSlider` / `RavenSwitch` 拇指在按压/拖动瞬态激活 `Clear(ULTRA_THIN)` 玻璃光学外观 + Level 1 接触影；列表外两态开关收敛至 Toggle Button；
     - `RavenAvatar` 改为 `Modifier.requiredSize(size.dp)` 杜绝挤压变形；
     - 骨架屏统一加 `~200ms` 延迟显隐门控，`< 300ms` 快加载零闪烁。
- **验收标准**：`RavenMotionRhythmTest`、`RavenMotionReducedTest`、`RavenControlsTest`、`RavenAccessibilitySemanticsTest` 通过；快速连续打断弹窗/菜单/Sheet 零跳帧、零卡死。

### Phase 3：`:app` 壳层、Liquid Glass 悬浮导航与 `AudioMiniBar` 改造
- **目标**：重塑全应用主视觉壳，实现真正的悬浮液态玻璃导航与三区顶栏。
- **涉及文件**：
  - `core/designsystem/.../component/RavenAdaptiveNavigation.kt`、`RavenAdaptiveScaffold.kt`、`RavenTopBar.kt`、`RavenCollapsingTopBar*.kt`
  - `app/src/main/kotlin/com/raven/app/AudioMiniBar.kt`、`AudioMiniBarOrb.kt`、`RavenShellScaffold.kt`
- **具体改造**：
  1. **悬浮胶囊底栏与伴随最小化（`< 600dp`）**：用 `RavenGlassGroup` + `Regular`（Level 2 阴影 + 顶部 `1px` 高光折射边）悬浮胶囊底栏替代贴边 `RectangleShape`；列表穿透底栏配合 `RavenScrollEdgeMask` 柔边；**向下深滚时支持底栏克制收拢并与 `AudioMiniBar` 内联并行**，点按或回顶即时恢复；严禁向 TabBar 塞动作或隐藏禁用 Tab。
  2. **宽屏侧栏内容延伸（`>= 600dp`）**：`NavigationRail` / `NavigationDrawer` 转为 `Regular` 透明玻璃层，内容 Edge-to-Edge 延伸至侧栏下方。
  3. **三区顶栏与搜索联动**：`RavenTopBar` / `RavenCollapsingTopBar` 落地「左返回标题（`<15` 字不用应用名）· 中常用 · 右唯一 `.prominent` + 更多」三区规则与无边框图标；搜索栏聚焦联动 `imeNestedScroll` 与 `imePadding` 随键盘上浮。
  4. **`AudioMiniBar` 升级**：取消 `0.45f` 过小缩放，改为 `0.92f → 1.0f` 展开与 `Clear(THIN)` 液态玻璃浮球。
- **验收标准**：`RavenNavigationAndWindowContractTest`、`RavenTopChromeMotionTest`、`RavenSmokeAndroidTest` 通过；360dp / 840dp / 1200dp 滚动穿透与收拢丝滑无遮挡。

### Phase 4：6 个 `:feature:*` 模块全维度逐屏改造
每个模块按 **「清冗余动效 → 补阴影/字体/截断/光学图标 → 落悬浮玻璃与手势 → `break-ui` 压测」** 四步推进：

1. **`:feature:browse`（首页 / 发现 / 搜索 / 站内目录）**
   - 首页/发现/目录全面启用底栏内容穿透 + `RavenScrollEdgeMask`；`RavenHeroBanner` 接入 `RavenEasedGradient`、Level 2 动作钮与光学居中 `PlayArrow`；
   - 搜索热词与 `AdvancedSearchFilterSheet` 升级为半屏内嵌 `RavenBottomSheet` + 源点展开菜单，单屏突出按钮 `≤ 2`，列表外筛选项全走 Toggle Button/Chip；
   - 修复封面/角标长文本截断与图片宽高比预锁定（Zero CLS）。
2. **`:feature:player`（视频播放器 / 音声详情与播放）**
   - 播放器手势进度条（scrubber）与 `RavenVisualHud` 接入 `RavenGesturePhysics` 1:1 跟踪与 `Clear(ULTRA_THIN)` 玻璃；底层亮画面自动激活 `35%` Dimming Layer；
   - 视频/音声详情页严格约束 `65ch` 简介行宽、高突出钮 `≤ 2`、Tabletop 半折区与队列 Sheet 适配全/半屏材质切换。
3. **`:feature:reader`（图集详情 / 漫画阅读器 / 轻小说详情与阅读器）**
   - `GalleryDetailScreen`、`NovelDetailScreen` 复用 `RavenWorkDetailScaffold` 接入顶部滚动柔边、`65ch` 简介限宽与 `RavenGlassGroup` 动作栏；
   - `ReaderScreen`、`NovelReaderScreen` 上下 HUD 改用 `Clear(THIN)` + 亮页 `35%` 暗化；滑块 1:1 零延迟可打断拖动；长按/更多菜单保持 `TransformOrigin` 展开。
4. **`:feature:library`（鸦巢 / 收藏 / 下载 / 历史 / 订阅 / 本地库）**
   - `RavenFloatingToolbar` 升级为 `Clear(THIN)` + Level 2 双层柔影胶囊，与悬浮底栏同组避让；
   - 下载文件名/路径强制 **`MiddleEllipsis`**；`ProfileHeroCard` 与订阅行完成 `RavenAvatar` `requiredSize` 防挤压、`tnum` 稳宽与 `>7天` 绝对日期升级。
5. **`:feature:settings`（设置 / 账号 / 备份 / 清理工具）**
   - 严格保持 Content Layer 分组设置卡片（`RavenGroupedSection`）零玻璃、Level 0 暗面阶梯（浅色微柔影）；
   - 登录导入、PIN 设置、网络诊断、存储健康全部升级为规范单视图 Cancel/Done 顶栏、带 Grabber 的半屏内嵌 / 全屏不透明 Sheet；
   - 本地路径/WebDAV URL/邮箱使用 `MiddleEllipsis`，以 `break-ui` 压测 200% 字号与 320dp 窄屏。
6. **`:feature:widget`（Glance 桌面微件）**
   - 对齐 v4.0 Dark Obsidian 色阶、同心微层圆角、光学居中图标与 CVD 双通道图标，保持轻量零复杂动画。

### Phase 5：慢放审查、性能剖析、极端压测与基线收口
1. **动画慢放审查**：在真机/模拟器开启 `2×–5×` 动画慢放，逐帧核查全部转场、Sheet 拖展、Popover 源点展开、Clip 分段器与 `blur(2dp)` 交叉切换，确保零初帧跳变与曲线断层。
2. **三项专项审计**：
   - **`apple-design-skill` 全量走查**：核对双层分离、亮底 35% 暗化、5 档阴影与顶部折射高光、同心圆角、按钮角色/数量预算、TabBar/Toolbar 分离、`LocalReduceTransparency` 与 TalkBack；
   - **`fix-layout-shift` 弱网审计**：冷启动空缓存下测试首页、搜索、详情、下载页，确保零按钮跳移与零图文跳动；
   - **`break-ui` 极值压测**：用长昵称、长文件名/长邮箱（测 `MiddleEllipsis`）、长标签、0/1/1000+ 条目与 200% 字体跑通 320dp 窄屏与 1600dp 大屏。
3. **LTPO 帧率与性能验收**：用 Android Studio Profiler / Perfetto 验证 120Hz 设备滑屏与玻璃拖动无掉帧，同屏实时玻璃并发 `≤ 2`，空闲时 LTPO 正常降频。
4. **基线重录与交付**：执行 `.\gradlew.bat :core:designsystem:recordRoborazziDebug --no-daemon` 更新视觉基线，全量运行 `:app:compileDebugKotlin`、`testDebugUnitTest`、`check-redlines.ps1`、`audit-stats.ps1 -Verify` 与 `:detekt`。

---

## 3.1 落地进度记录（2026-12-18）

- **第一至八批（Phase 0–4 全量收口）**：六个 feature 模块的逐屏改造已全部收口（首页/搜索/目录、下载/历史/收件箱、阅读器、播放器与详情页、鸦巢/片库、设置、微件）。
  - **Phase 0–3 底座与壳层**：v4.0 规则测试与对比度测试补强；`RavenGlassVariant`（`Regular`/`Clear`）+ 35% 亮底暗化、`RavenElevation` 5 档（`BlurMaskFilter` 真实接触/环境双层柔影 + 前景 `1px` 镜面高光 + 浅色 `Content` 微影）、`RavenEasedGradient` 5 停点、`RavenGlassGroup` 并发预算 ≤2 + 实时 `GraphicsLayer` 背景穿透（`LocalRavenGlassBackdrop`）、`RavenScrollEdgeMask`、`RavenTextTruncation`（`middleEllipsis` 与 >7 天绝对日期）、光学追踪表与 `RavenBodyParagraphStyle` 65ch 限宽、`RavenIcon` 光学偏置（`PlayArrow +1dp`）；`RavenGlassButton`（`Glass`/`GlassProminent`）、按钮加载态进行时动词 + API 31+ `blur(2dp)` 交叉融合桥接、滑块/开关瞬态 Clear 玻璃、骨架屏 200ms 防闪门控、菜单源点 `origin` 0.94→1.0 展开、`RavenPopover`/`RavenTooltip`（含 `RavenTooltipGroup` 同组瞬时接力与 Esc 关闭）、`RavenSegmentedTabs` 真 `clipRect` 双层同步反色、Sheet 半屏微内嵌 + 全展 `ULTRA_THICK` + 安全 48dp 可点击 Grabber；COMPACT 悬浮 Liquid Glass 胶囊底栏（内容全幅穿透 + `AudioMiniBar` 智能避让 + 200% 字号无裁切 + 降透明完整适配）。
  - **Phase 4 逐屏落地**：全部 16 处回顶按钮与列表底部避让（`ScrollEdgeClearanceTest`）；`RavenCompactMediaRow` 独立不截断 `readoutText` 行；下载/历史/收件箱/搜索发现防闪门控骨架；轻小说 65ch 限宽与漫画/小说阅读器 `Clear(THIN)` + 35% 亮页暗化 HUD；播放器 `RavenGesturePhysics` 1:1 抓取/橡皮筋/速度投影与 `TextureView` 亮画面 35% 暗化；详情页高强调预算 ≤2、队列 Sheet 双档材质、Tabletop 半折区；设置页 20 个 Sheet 顶栏全覆盖与路径 `middleEllipsis`；Glance 微件同心几何令牌。
- **Phase 5 第一批（本机自动化审计、实时 AGSL 折射与视觉强化）**：`:detekt`、全量 `testDebugUnitTest`、四项专项审计门禁（`RavenBreakUiStressTest`、`RavenZeroLayoutShiftTest`、`RavenPerformanceBudgetTest`、`RavenHigAuditTest`）与 Roborazzi 视觉基线（骨架屏推进时钟 ≥ 200ms 拍摄真实几何）全部通过；API 33+ `RavenGlassRefractionShader` 升级为带边缘棱镜色散、360° 菲涅尔边光、顶部弧面高光与触点高光的 AGSL 透镜，并在 uniform 变更时动态重建 `RenderEffect.createRuntimeShaderEffect` 与 `createBlurEffect` 串联（API 31–32 同步支持实时 `createBlurEffect` 背景模糊），叠加 `RavenGlassSurface` 斜向镜面光泽与 360° 光学棱边强化 Liquid Glass 辨识度。
- **Phase 5 仍需真机验收**：慢放逐帧审查（2×–5× 动画慢放）、LTPO 120Hz 帧率与 Perfetto 剖析、真机 320dp/1600dp 与 200% 字号的实机观感核对，以及 API 33+ 真机上的实时背景模糊 + AGSL 透镜折射/色散/触点高光实拍验收。

## 4. 单次改造标准执行卡（Prompt / Checklist 模板）

后续每开启一个 Phase 或单屏改造时，按以下固定闭环执行：

1. **前置加载**：读取 [`DESIGN_SYSTEM.md`](../DESIGN_SYSTEM.md) 对应章节 + [`.agents/skills/`](../.agents/skills/) 下对应技能（如手势读 `gestures` + `interrupt-ui`；组件/按钮读 `apple-design-skill/references/hig/buttons.md` + `sheets.md`；卡片/列表读 `fix-layout-shift` + `break-ui`；玻璃层读 `apple-design-skill/references/hig/liquid-glass.md`）。
2. **先审后改**：列出目标文件当前存在的动效、玻璃层级、阴影高程、字体截断、控件角色、图标居中与极值数据隐患。
3. **最小精准修改**：严格遵守方案 B 行限（`:core:designsystem` ≤ 350 有效行，其他生产文件 ≤ 450 有效行，单 `@Composable` ≤ 80 行），先抽公共基元再接入业务。
4. **四重验证门禁**：
   - `powershell -NoProfile -File .\scripts\check-redlines.ps1`
   - `.\gradlew.bat :core:designsystem:testDebugUnitTest --tests "*RavenDesignSystemRulesTest" --no-daemon`
   - 受影响模块单测与 `:core:designsystem:verifyRoborazziDebug`
   - 真机多状态核对（常规 / 降透明 / 减动效 / 浅色 / TalkBack / 200% 大字体 / 320dp & 平板宽度）。

---

## 5. 风险控制与不可妥协红线

1. **GPU 过载防护**：严禁在 `LazyColumn` / `LazyVerticalStaggeredGrid` 的每个 Item 上启用实时跨层模糊；同屏活跃实时玻璃区域严格限制 `≤ 2` 处；动态微模糊桥接严格 `≤ 2dp` 且时长 `≤ 200ms`；低端机与 API 24–30 统一由 `noBlurLook` 光学渐变兜底。
2. **红线零增长**：任何阶段不得新增 `config/redlines-baseline.json` 豁免条目；不得引入外部 `backdrop` 或 Material Icons 依赖；不得修改签名、包名或释放测试调试开关。
3. **分 Phase 独立交付**：按 Phase 0 → Phase 5 逐阶段独立验证并提交本地 Git（未经用户明确授权不执行 `git push` 或发版），任意阶段出现性能或视觉回退均可单点回滚。
