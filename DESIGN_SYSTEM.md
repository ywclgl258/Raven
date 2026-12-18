# Raven Visual Language & Design System v4.0 (`DESIGN_SYSTEM.md`)

> **定位**：本文件是 Raven（渡鸦）全仓库的**唯一视觉与体验设计规范入口**，置于根目录以便所有人类开发者与 AI 工具（Codex / Antigravity / Claude / Pi / IDE）零障碍读取。  
> **版本**：v4.0（**Dark Obsidian × Apple Design (HIG) × Liquid Glass × Fluid Craft × Netflix Cinema** —— 完整融合 Apple 官方 [Liquid Glass](https://developer.apple.com/documentation/technologyoverviews/liquid-glass)、[Apple Design Skill](.agents/skills/apple-design-skill/SKILL.md) 全量 HIG 准则与 [Emil Kowalski 设计工程法则](.agents/skills/emil-design-eng/SKILL.md)）  
> **核心代码位置**：`core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/**`  
> **关联文档**：[`docs/DESIGN_AND_UI_GUIDE.md`](docs/DESIGN_AND_UI_GUIDE.md) · [`docs/UI_V4_TRANSFORMATION_PLAN.md`](docs/UI_V4_TRANSFORMATION_PLAN.md) · [`AGENTS.md`](AGENTS.md)

---

## 1. 核心视觉架构与刚性红线

1. **Dark Obsidian（纯黑曜石 OLED）**
   - 画布锁死 `#09090B`，表面采用 **路线 B** 三级阶梯：`Surface1 #16151A` → `Surface2 #23232B` → `Surface3 #33333E`（ΔLok 跨度 `0.184`）。
   - `surfaceTint = Color.Transparent` 严禁变更，杜绝 Material 3 tonal elevation 导致的 OLED 灰雾发污。
2. **唯一品牌点缀色 · Raven Crimson (`#FF4D58`)**
   - 仅限当前激活导航项、进度条、焦点光标、开关激活轨道、未读角标、主要 `GlassProminent` CTA 与渡鸦之眼；**严禁**作为卡片/页面/容器背景色，任一屏内 Crimson 填充面积 **≤ 视口 8%**。
   - 严禁旧版 R34V 粉红 `#FF8DB4`；`MaterialTheme.colorScheme.primary` 恒等于 Raven Crimson，绝不随封面取色改写（封面环境光仅限 Hero/详情顶部 `alpha <= 0.18f`）。
   - **双轨 + 文字三分离**：`Crimson #FF4D58`（描边/图标/进度/≥18sp SemiBold+）、`CrimsonFill #D02835`（填充按钮与角标，白字 4.78:1 AA）、`CrimsonText #FF8A92`（12–16sp 绯红文字/链接，s1 8.28:1）。
3. **Apple Design (HIG) × Liquid Glass 双层模型 × Netflix Cinema**
   - **严格双层分离**：
     - **Content Layer（内容层）**：列表、瀑布流、卡片、详情文本、媒体封面、设置分组卡片等**严禁铺设 Liquid Glass**，一律使用不透明暗面阶梯（`Canvas` / `Surface1..3`）与 `0.5dp Hairline`。唯一例外：内容层中的可交互滑块（`RavenSlider`）或开关拇指（`RavenSwitch`）**仅在手指按压/拖动操控的瞬态过程中**允许呈现玻璃态。
     - **Functional Layer（功能浮层）**：悬浮底栏胶囊、折叠顶栏/搜索条、侧栏、悬浮工具栏（`RavenFloatingToolbar`）、播放器/阅读器 HUD（`RavenVisualHud`）、`AudioMiniBar`、Sheet、Popover、Menu 与 Dialog 为 **Liquid Glass 专属层**，允许底层内容穿透滚动并在边缘柔化退场。
   - 装饰分割线与卡片描边优先 `0.5dp` `Hairline`（`#FFFFFF@8%`）与 `RimHighlight`（`#FFFFFF@12%`）；**但开关轨道、输入框、复选框、单选框、次按钮 5 类可交互控件边界必须使用 `ControlStroke`**。
   - 业务代码严禁硬编码 `Color(0x...)` / `Color.Red`；严禁套娃 `AlertDialog`（仅允许 `Sheet → Dialog(destructive)` 唯一例外）；组件库保持纯无状态（禁 `StateFlow`、禁 `Dialog.kt` 外弹窗宿主）。

---

## 2. 色彩、对比度与 Liquid Glass 用色体系

### 2.1 深色主题 · Dark Obsidian（路线 B · 36 Token）

| 类别 | Token | 值 | 用途与硬约束 |
|---|---|---|---|
| **表面** | `canvas` / `Canvas` | `#09090B` | 纯黑曜石 OLED 画布 |
| | `surface1` / `Surface1` | `#16151A` | 一级容器：卡片、分组列表、未选 Chip、导航底面 |
| | `surface2` / `Surface2` | `#23232B` | 二级容器：BottomSheet、搜索/输入框、次按钮、Snackbar |
| | `surface3` / `Surface3` | `#33333E` | 三级高亮：已选容器、按压态、顶层浮层。**⚠ `InkTertiary` 禁止压在 `Surface3` 上（3.75:1）** |
| **描边** | `hairline` / `Hairline` | `#FFFFFF @ 8%` | 0.5–1dp 装饰分割线/卡片边；禁止作控件唯一边界 |
| | `rimHighlight` / `RimHighlight` | `#FFFFFF @ 12%` | 毛玻璃顶部高光；降级时退为 `outlineSubtle` |
| | `outlineSubtle` / `OutlineSubtle` | `#2A2A33` | 装饰性不透明描边替身；禁止用于控件边界 |
| | `controlStroke` / `ControlStroke` | `#72727E` | **强制与路线 B 同批**：开关轨道、输入框、复选框、单选框、次按钮描边（s2 3.28:1）。不得压在 `surface3`（2.63:1），不得在 `surface2` 上作为唯一标识 |
| | `focusRing` / `FocusRing` | `#FF4D58 @ 85%` | 全局键盘焦点环：`1.25dp + 2dp 外偏移`，必须配底色提亮 6%（双通道） |
| **墨色四级** | `inkPrimary` / `InkPrimary` | `#F5F5F7` | 主标题、主正文、激活图标 |
| | `inkSecondary` / `InkSecondary` | `#9E9EA8` | 副标题、元数据、未选中导航项 |
| | `inkTertiary` / `InkTertiary` | `#8C8C98` | 时间戳与需阅读的三级文本（仅限 Canvas/Surface1/Surface2） |
| | `inkQuaternary` / `InkQuaternary` | `#6E6E7A` | 仅限：placeholder、disabled 文字/图标、拖拽把手、分组行箭头、VisualHud 次要图标 |
| **品牌** | `crimson` / `Crimson` | `#FF4D58` | 品牌绯红（描边/图标/进度/≥18sp SemiBold+） |
| | `crimsonFill` / `CrimsonFill` | `#D02835` | 填充绯红按钮与未读角标（白字 4.78:1 AA） |
| | `crimsonText` / `CrimsonText` | `#FF8A92` | 12–16sp 绯红文字/链接/文本按钮 |
| **语义色** | `success` / `Success` | `#4AE89C` | 成功（s1 11.85:1，deutan 下与 Crimson ΔE 0.147） |
| | `warning` / `Warning` | `#E8B828` | 警告（计费网络暂停、限速） |
| | `error` / `Error` | `#FF6B4A` | 错误文字/描边（与 Crimson 分离 ΔE 0.060） |
| | `errorFill` / `ErrorFill` | `#D2281C` | 填充危险按钮与错误语义图标（白字 4.75:1 AA） |
| **状态容器** | `errorContainer` / `onErrorContainer` | `#3B1517` / `#FFB4AB` | 错误容器（9.47:1） |
| | `successContainer` / `onSuccessContainer` | `#0F3D26` / `#9CF5C8` | 成功容器（9.50:1） |
| | `warningContainer` / `onWarningContainer` | `#3D2E00` / `#FFD98A` | 警告容器（9.78:1） |
| **CTA/材质** | `primaryCtaContainer` / `primaryCtaInk` | `#F5F5F7` / `#09090B` | 仅 Hero 主 CTA、重试、选中 Chip |
| | `secondaryCtaContainer` / `secondaryCtaInk` | `#23232B @ 78%` / `#F5F5F7` | 降级为不透明 `#23232B` |
| | `frostedSurfaceOverlay` / `frostedFallbackScrim` | `#16151A @ 78%` / `#16151A @ 92%` | 路线 B 同步基色 |
| | `scrimTop` / `scrimBottom` / `badgeBackdrop` | `#09090B@0%` / `#09090B` / `#09090B@80%` | 降级时保留渐变与角标底色 |
| | `shimmerBase` / `shimmerHighlight` | `#1A191F` / `#2A2933` | 高于 `surface1` 确保骨架可见 |
| | `lightRimTop` / `lightRimBottom` | `#FFFFFF@18%` / `#FFFFFF@4%` | 降级时关闭 |
| | `interactiveGlow` / `accentGlow` | `#FFFFFF@18%` / `#FF4D58@22%` | 降级时关闭 |

### 2.2 浅色主题关键 Token（`RavenLightColors` · 21 Token）

- 表面：`Canvas #F8F7FA` / `Surface #FFFFFF` / `SurfaceRaised #F0EFF3` / `SurfaceHighest #E6E4EB`
- 墨色：`InkPrimary #19191F` / `InkSecondary #484750` / `InkTertiary #5D5B65` / `InkQuaternary #8A8794`
- 描边：`Outline (= controlStroke) #76737F` / `OutlineVariant #C8C5D0`
- 品牌与语义：`Crimson (= crimsonText) #A31C30`、`CrimsonContainer #FFD9DA` / `OnCrimsonContainer #560917`、`Success #176336`、`Warning #765100`、`Error #9E241D`
- 状态容器：`ErrorContainer #FFDAD6` / `OnErrorContainer #410002`、`SuccessContainer #CFF5E0` / `OnSuccessContainer #06391E`、`WarningContainer #FFEFC2` / `OnWarningContainer #3D2A00`
- 新增浅色中性 Token 必须落在 OKLCH `H ∈ [285°, 302°]`、`C ≤ 0.02`。

### 2.3 色觉障碍（CVD）双通道硬规则（P0）

- 任何语义状态（成功 / 警告 / 错误 / 危险）必须同时具备 **颜色 + 形状/图标 + 文字** 中至少 2 项。
- **危险按钮必须带 `DeleteOutline` 前缀图标**（`crimsonFill` vs `errorFill` ΔEok = 0.022）。
- **`RavenStatusPill` 默认前缀图标（14dp + 4dp 间距）**：`NEUTRAL` 无、`SUCCESS` `CheckCircle`、`WARNING` `WarningAmber`、`ERROR` `ErrorOutline`；`ACCENT` 上下文相关，仅当调用方显式传 `icon` 时渲染。

### 2.4 Liquid Glass 用色、对比度与广色域铁律（v4.0）

- **玻璃无固有色**：Liquid Glass 容器底色跟随底层内容变化，不强铺品牌实色；其上图标与文字默认采用**单色自适应对比度**（暗背景亮字、亮背景暗字），**仅唯一主操作（`GlassProminent`）或激活态允许使用背景着色 / `Crimson`**。
- **静态对比度与高对比度模式**：所有文字（含 `InkSecondary`、`InkTertiary` 及玻璃表面文字）对实际衬底对比度统一以 **`≥ 4.5:1`（WCAG AA）** 为硬下限；深色模式小号重要信息追求 **`7:1`（AAA）**；浅色模式二级文本（`InkSecondary`）与占位文本（`Placeholder`）禁止过浅（对比度必须 ≥ 4.5:1）。系统开启 Increase Contrast / 降透明时增强背景不透明度与边框。
- **色彩分离**：禁止用同一强调色同时代表「可点击交互」与「非交互静态装饰」；视频/图片广色域屏幕启用 Display P3（按 `WindowColorModeController` 策略）。

---

## 3. 字体、排版字阶与截断分型体系（Apple Typography）

全站使用系统无衬线字体 `FontFamily.SansSerif`（零外挂字体包，遵循苹果动态字号与光学对齐原则），采用 **15 样式 · 11 字号** 阶梯与 **光学追踪（Optical Tracking）**：

| 样式 | 默认字重 | 强调字重 (`Emphasized`) | 字号 / 行高 | 光学字距 (`tracking`) | 典型场景与边界约束 |
|---|---|---|---|---|---|
| `displayLarge` | Bold | ExtraBold / Bold | `40sp / 46sp` | `-0.8sp` | Top 10 排行大号数字基座 |
| `displayMedium` | Bold | ExtraBold / Bold | `32sp / 38sp` | `-0.5sp` | 大屏展示标题 |
| `displaySmall` | Bold | ExtraBold / Bold | `28sp / 34sp` | `-0.4sp` | 引导/总览主标（一页最多 1 处） |
| `headlineLarge` | Bold | ExtraBold / Bold | `26sp / 32sp` | `-0.35sp` | 仅详情页主标题 |
| `headlineMedium` | Bold | ExtraBold / Bold | `22sp / 28sp` | `-0.25sp` | Hero Banner 标题 |
| `headlineSmall` | SemiBold | Bold | `19sp / 25sp` | `-0.15sp` | 次级页主标（不得与 `titleLarge` 同屏） |
| `titleLarge` | SemiBold | Bold | `18sp / 24sp` | `0sp` | TopBar / SectionHeader / Sheet / Dialog 标题 |
| `titleMedium` | SemiBold | Bold | `16sp / 22sp` | `0sp` | VideoCard 标题（与 `bodyLarge` 靠字重+行高区分） |
| `titleSmall` | SemiBold | Bold | `14sp / 19sp` | `0sp` | GalleryCard / CompactMediaRow 标题 |
| `bodyLarge` | Normal | SemiBold | `16sp / 23sp` | `0sp` | GroupedRow 主文案、正文 |
| `bodyMedium` | Normal | SemiBold | `14sp / 20sp` | `0sp` | 输入框、空态/错误说明、弹窗正文 |
| `bodySmall` | Normal | SemiBold | `12sp / 17sp` | `0sp` | 卡片元数据、副标题、脚注 |
| `labelLarge` | SemiBold | Bold | `14sp / 18sp` | `0sp` | Button、切换胶囊、Chip、滑块数值 |
| `labelMedium` | Medium | SemiBold | `12sp / 16sp` | `+0.05sp` | 分组节标题、查看全部 |
| `labelSmall` | Medium | SemiBold | `11sp / 14sp` | `+0.05sp` | 仅导航标签（`maxLines=1` 且中文 ≤2 字） |
| `RavenBodyParagraphStyle` | Normal | SemiBold | `16sp / 25sp` | `0sp` | 长段落专用（详情简介、更新日志、小说正文） |

### 3.1 排版精工与硬性底线（v4.0）
- **禁止小字细字重**：`≤ 14sp` 文本**严禁使用 `Thin`、`ExtraLight`、`Light`（`<= W300`）**；普通正文字号下限 `12sp`（`11sp` 仅限底栏导航标签）。
- **宽屏行宽与行距**：长段简介、更新日志、小说正文在宽屏下最大行宽 **`≤ 65ch`**（约 `620–680dp`）；3 行及以上的正文列表块禁止过度紧缩行高。
- **标题化与时间/复数细节**：分组节标题与标签采用自然标题格式，**严禁全大写强制转换**；相对时间超过 **7 天**自动切为绝对日期；统计与计数保持严格单复数格式。
- **等宽数字 `tnum`（`.tabular()`）**：满足「动画/定时变化、纵向对齐、定宽容器、参与布局测量」任一条件的数字必须启用（时长、页码、计数、字节、进度、HUD、角标、排名及 PIN/数值输入）。
- **200% 大字体与界面图标联动（P0）**：
  - 组件高度一律 `heightIn(min = ...)` 禁用固定 `height(...)`；大字体下优先切换上下堆叠布局、减少网格列数并避免不必要截断；
  - 传递核心语义的界面图标随字体比例合理联动放大，确保大字号下视觉重量匹配；
  - `RavenGroupedRow` 右侧数值：`maxValueWidth = (148.dp * fontScale).coerceAtMost(availableWidth * 0.45f)`，超宽或 `320dp × 200%` 折行到副文案行；320dp × 200% 下图标容器 `32→24dp`、箭头 `20→16dp`、水平边距 `16→12dp`。

### 3.2 长文本截断分型表（`break-ui` 准则）

| 数据类型 | 截断策略 | 规则细节 |
|---|---|---|
| 作品标题 / 作者名 / 详情标题 | **优先换行**（2–3 行） | 详情主标完整展开或折叠 3 行，禁止无提示单行切死 |
| 副文案 / 摘要预览 | **末尾截断（`Ellipsis`）** | 卡片内限制 `1–2` 行保持卡片齐整，详情页提供完整阅读路径 |
| 文件名 / 路径 / URL / 邮箱 / 哈希 | **中间截断（`MiddleEllipsis`）** | 保留头尾关键辨识段（如 `backup_2026…final.zip`），避免末尾相同信息被全部切掉 |
| 数字 / 时长 / 金额 / 日期 / 计数 | **严禁截断** | 必须留足空间或折行显示，不得出现 `12:3…` 或 `99.9…` |

---

## 4. 阴影高程、同心圆角与响应式布局

### 4.1 阴影与高程 5 档体系（`RavenElevation` · v4.0 新增）

遵循 **「暗色内容靠表面色阶、浮层靠双层柔影 + 顶部折射边、浅色用半透明柔影替代硬边框」** 原则：

| 档位 | 层级归属 | 阴影策略（深色 / 浅色） | 边界高光与降级策略 | 典型组件 |
|---|---|---|---|---|
| **Level 0 (`Content`)** | Content Layer | **零阴影**（深色靠 `Surface1..3` 阶梯，浅色靠白卡与 `Canvas` 对比） | `0.5dp Hairline`（浅色辅以极轻 `1dp` 柔影替实边） | 媒体卡片、`RavenGroupedSection`、设置项 |
| **Level 1 (`Control`)** | 瞬态操控控件 | 紧贴微接触影（`1dp` Y 偏置，低扩散 `4dp`，黑 16% / 8%） | 拖动时启用 `Clear(ULTRA_THIN)` 玻璃外缘 | `RavenSlider` 拇指、`RavenSwitch` 拇指、分段器滑块 |
| **Level 2 (`Chrome`)** | 悬浮功能栏 | **双层复合柔影**：接触影（`y=2dp, blur=4dp, 20%`）+ 环境影（`y=8dp, blur=20dp, 18%`） | 顶部 **`1px` 镜面内高光折射边**（`lightRimTop`） | 悬浮胶囊底栏、`RavenFloatingToolbar`、`AudioMiniBar` |
| **Level 3 (`Overlay`)** | 锚定浮层 | **双层复合柔影**：接触影（`y=4dp, blur=8dp, 24%`）+ 环境影（`y=14dp, blur=28dp, 22%`） | `0.75–1.5dp` 光学折射边 + 源点展开阴影同步淡入 | `RavenPopover`、`RavenMenu`、`RavenContextMenu`、`RavenTooltip`、`RavenSnackbar` |
| **Level 4 (`Modal`)** | 模态层 | **深度环境浮影**（`y=18dp, blur=36dp, 32%`）+ 窗级 `FLAG_BLUR_BEHIND`（API 31+） | 半屏内嵌 Sheet 透视边距；`LocalReduceTransparency` 时退化为 `1dp` 实线边界 | `RavenBottomSheet`、`RavenDialog`、`RavenAppLockOverlay` |

### 4.2 圆角与同心几何（`RavenShapes`）
- **9 档圆角**：`Micro 4dp` / `Badge 6dp` / `Small 8dp` / `Control 12dp` / `Card 16dp` / `Button 20dp` / `Dialog 28dp` / `Sheet 32dp(top)` / `Pill CircleShape`。
- **微层公式（高度 ≤20dp）**：`clamp(h × 0.33, 4dp, 8dp)`。
- **同心圆角硬规则**：嵌套圆角容器内边距为 `p` 时，内层圆角必须遵循 **`r_inner = max(4dp, R_outer - p)`**（覆盖卡片内封面、Sheet 内分组卡、悬浮导航内部激活胶囊、工具栏内按钮）；仅当 `p >= R_outer` 时独立取档。
- **半屏与全屏 Sheet 形态（Liquid Glass）**：`Medium` 半屏 Sheet 左右保留微内嵌边距并露出边缘底层内容，圆角取 `28–32dp`；上滑全展（`Large`）时平滑过渡为贴边与高不透明 `ULTRA_THICK` 表面，防止表单/输入背景干扰。
- **Snackbar 裁决**：保留 `ControlRadius 12dp` + **左侧 3dp 语义色条**（与胶囊形 `FloatingToolbar` 区分）。

### 4.3 窗口宽度、高度分级与网格公式（P0）
- **宽度 5 档**：`COMPACT (<600dp → 悬浮胶囊底栏)` / `MEDIUM (600–839dp → Rail 72dp)` / `EXPANDED (840–1199dp → Extended Rail 96dp)` / `LARGE (1200–1599dp → Drawer 280–320dp)` / `EXTRA_LARGE (≥1600dp → 网格上限 8 列、Dialog 最大 480dp)`。
- **高度 3 档 `RavenHeightClass`**：`SHORT (<480dp)` / `NORMAL (480–719dp)` / `TALL (≥720dp)`。
  - **SHORT 档 5 项强制降级**：① Hero `heightIn(min=240.dp, max=0.6×viewportHeight)`；② Rail 紧凑 48dp 无标签且可滚；③ ListDetail 禁用双栏；④ TopBar Expanded 上限 56dp；⑤ BottomSheet 上限 90% 可滚。
- **双栏主从固定列宽**：`<840` 单栏 / `840–1199 → 360dp` / `1200–1599 → 400dp` / `≥1600 → 440dp`（`SHORT` 档强制单栏）。
- **网格列数公式（唯一源 `RavenGridColumns.kt`）**：
  ```kotlin
  // MANGA_MIN_CARD_WIDTH_DP = 180, VIDEO_MIN_CARD_WIDTH_DP = 216
  // GRID_PAGE_MARGIN_DP = 16, GRID_ITEM_SPACING_DP = 12
  val usable = availableWidthDp - 2 * GRID_PAGE_MARGIN_DP
  val cols = (usable + GRID_ITEM_SPACING_DP) / (minCardWidthDp + GRID_ITEM_SPACING_DP)
  return cols.coerceIn(2, maxColumns) // 默认 6，EXTRA_LARGE 为 8
  ```
- **最小支持窗口**：`320dp × 360dp`（不抛异常、无负宽度）。

---

## 5. 图标、流体动效与 Liquid Glass 光学材质

### 5.1 界面图标与 App 启动图标全规范（v4.0 补强）
- **界面图标（口径 B · 光学一致）**：
  - 统一 `24f × 24f` 视口（安全区 `2.5f..21.5f`），仅导入 `RavenIcons`（禁 Material Icons，共 193 基名 / 260 图标）。
  - **口径 B 三档线宽 × 6 尺寸档**（缓存键含 `(name, strokeTier, sizeDp)`）：`24dp → Bold 2.0dp`（视口 `2.0f`）、`20/18/16dp → Normal 1.75dp`（`2.1f / 2.333f / 2.625f`）、`14/12dp → Fine 1.5dp`（`2.571f / 3.0f`，12dp 优先 Filled）。
  - **文字字重匹配**：图标粗细尽量匹配相邻文本字重；导航选中态、12dp 角标优先实心 `Filled`，未选态与常规动作采用描边 `Outlined`。
  - **非对称图标光学居中（Optical Alignment）**：`PlayArrow`（右偏 +1dp）、下载箭头、分享图标等非对称图形按**视觉重心**而非几何中心排布，消除肉眼偏移感。
  - **玻璃层图标铁律**：Liquid Glass 顶栏/底栏/工具栏上的图标**禁止加多余外圈方框或圆形描边**，默认单色自适应衬底亮度；常用语义固定映射标准图标（如删除 `DeleteOutline`、分享 `Share`、更多 `MoreHoriz`/`MoreVert`、返回/关闭独立语义），不随意自造生僻隐喻；非纯装饰图标必须提供中文 `contentDescription`。
- **App 启动图标规范（B 探头分层体系）**：
  - 保持 **前景主体层 + 纯色背景层 + 单色轮廓层** 分离架构，前景边缘**清晰硬朗、严禁羽化半透明虚边**，主体严格居中在 Adaptive Icon 安全区（防止不同 ROM 圆形/圆角矩形/水滴形裁切）。
  - 确保亮色、深色与 Android 13+ 系统单色主题图标（`ic_launcher_monochrome`）视觉重心完全一致。

### 5.2 流体物理动效、频次守门与可打断手势（P0 · v4.0）
- **频次裁决表（Frequency Gate，禁过度动画）**：
  - **100+ 次/天（高频工具操作）**：键盘快捷键、搜索框直达焦点、快进/切页连击、返回键 — **零动画（0ms 直切）**。
  - **数十次/天（列表导航/悬停/标签切换）**：**≤ 150ms** 极简微反馈或仅边框/亮度切换，禁止重缩放与弹跳。
  - **中低频（Sheet / Dialog / Popover / Snackbar / 切换控件）**：普通 UI 动效 **≤ 300ms**；Sheet/Dialog/Snackbar 为唯一允许豁免上限（**400–480ms**，且小尺寸浮层保持 **≤ 200ms**）。
  - **稀缺/首次（引导达成、锁定解锁、状态突破）**：允许克制仪式感；**< 300ms 完成的加载禁止闪出骨架屏**（设约 180–250ms 门控防闪烁）。
- **8 语义档 `RavenDuration` 与曲线铁律**：`Micro 120` / `MicroFast 110` / `State 180` / `StateLong 220` / `Enter 260` / `EnterStagger 33.33ms` / `Transition 280` / `Exit 480`。
  - **曲线铁律**：UI 入场/展开优先强 `ease-out`（`FluidEaseOut = CubicBezier(0.23, 1, 0.32, 1)`，兼容底层常量 `HarmonyDecelerationEasing`），Sheet 抽屉用 `SheetFluidCurve(0.32, 0.72, 0, 1)`，屏内位移/形变用 `FluidEaseInOut(0.77, 0, 0.175, 1)`，离场配加速离场曲线（`CubicBezier(0.3, 0, 0.8, 0.15)`）。**严禁 UI 控件使用 `ease-in` 入场**。
  - **非对称时序（退快于进 / 蓄力慢回弹快）**：退场时长低于入场（如 250ms 进 / 180ms 退）；长按危险/删除蓄力进度严格 `linear`，未完成松手瞬时 `ease-out` 弹回。
- **1:1 流体手势、可打断弹簧与物理入场**：
  - **按压零延迟（Pointer-Down）**：触摸按下即刻响应（`SPRING_PRESSED_SCALE = 0.960f`，`<47dp` 用 `1 - 1.5/size`，`20dp` Checkbox 禁用按压缩放），禁止等 `onClick` 抬手才反馈。
  - **Track / Release 两段式**：手指按住期间（Sheet 拖拽、进度条擦洗、卡片侧滑）**1:1 零延迟跟随指针并保留抓点偏移**，禁用缓动与弹簧；边界超出加 `~0.2` 橡皮筋阻力；抬手瞬间将释放速度注入弹簧（`pressScaleSpring(900f, 0.90f)`、`releaseScaleSpring(460f, 0.90f)`，手势甩动可用低阻尼 `damping ~0.82`），支持速度投影判断（`current + (v/1000)·d/(1-d)`）与**任意时刻反向抓回/点击打断**——动画从当前实时值继续并继承速度，绝不重置到起点，也绝不因动画未完而锁定点击。
  - **物理入场与原点锚定**：严禁 `scale(0f)` 出现；`Popover / Menu / ContextMenu` 必须从 **`scale(0.92f..0.96f) + alpha(0f)` 沿触发控件 `TransformOrigin` 展开**；模态 `Dialog` 保持屏幕居中缩放；同组 Tooltip 首个触发带延迟与淡入，后续相邻 Tooltip **跳过延迟与动画瞬时接力**。
- **进阶过渡技法（Emil Craft）**：
  - **状态切换微模糊桥接**：当按钮文字/图标两态交叉淡入（如「保存 → 保存中…」）出现硬叠影时，仅在过渡瞬态（≤ 200ms，API 31+）叠加极轻 **`blur(2dp)`** 融合两态，动态模糊严格控制在 `≤ 20dp` 且在 `LocalMotionReduced` 下关闭。
  - **Clip 剪切层过渡**：分段控件（`RavenSegmentedTabs`）与长按确认条优先使用**双层图形 + `Clip` 区域滑动裁剪**实现文字颜色与底色的像素级同步反色，取代生硬的文字逐色 tween。
- **帧率与步进**：禁用 `rememberInfiniteTransition`（用 `runAmbientFrameLoop`）；`RAVEN_STEPPED_PROGRESS_STEPS = 180`（33.33ms/步）；Hero 翻页暂停进度步进；纵向节奏序列重叠 `370ms`（t=0/70/110ms）；错峰单组仅 1 次统一编排（间隔 30–50ms 非均匀递减，不阻塞交互，不逐屏全局淡入）。
- **影院氛围 3 档 `RavenAmbientIntensity`**：`Off(0, 0, 0, false)` / `Cinema(0.14f, 24, 0.035f, true)` / `Showcase(0.18f, 48, 0.05f, true)`；连续停留 `>30s` 强制 Off；Hero 环境光中心随 `pageIndex` 偏移 `0.68f + (pageIndex % 3 - 1) * 0.08f`。
- **减弱动效与独立触感（P0）**：
  - `LocalMotionReduced` = 应用内 `reduce_motion` OR 系统三项缩放任一 `<=0f`；
  - `LocalHapticEnabled` = 应用内 `haptic_feedback`（默认开），**减弱动效绝不关闭触感**；
  - 减弱动效时：**全部 3 处视差置 0**、`ambientHeroGlow` 归零、过渡退化为短交叉淡入或 `snap()`、手势保留 1:1 跟随但关闭释放回弹与惯性滑行。

### 5.3 Liquid Glass 双语义变体 × 五档光学材质（v4.0）

所有玻璃表面先按语义选 **`RavenGlassVariant`**（`Regular` / `Clear`），再映射五档 `RavenMaterialTier`：

| 语义变体 | 适用范围 | 对应档位 | 亮底补偿 / 滚动柔边 |
|---|---|---|---|
| **`Regular`** | 悬浮底栏胶囊、顶栏、侧栏、Sheet、Popover、Menu、Dialog、锁屏浮层等含较多文字的常规功能浮层 | `REGULAR` / `THICK` / `ULTRA_THICK` | 配 **Scroll Edge Effect（滚动柔边）**：内容滚入玻璃栏下方时渐隐柔化 |
| **`Clear`** | 仅限照片、视频、封面、阅读器等**高视觉媒体之上**的紧凑控制条（`VisualHud`、`FloatingToolbar`、`AudioMiniBar`、操控态拇指） | `ULTRA_THIN` / `THIN` | 底层为高亮度画面时自动叠加 **`35%` 黑色 Dimming Layer**；暗色画面或自带暗角的播放器控制条不叠加 |

| 档位 | `blurSigmaDp` | `saturation` | `tintAlpha` (`noBlurLook`) | 折射边 `top→bottom` (`noBlurTop`) | `minTextLevel` | 典型组件 |
|---|---:|---:|---|---|---|---|
| `ULTRA_THIN` (`Clear`) | 10dp | 1.20 | `0.34` (`0.40`) | `0.14→0.03` (`0.16`) | `Primary` | `RavenVisualHud`、操控态滑块/开关拇指 |
| `THIN` (`Clear`) | 16dp | 1.40 | `0.48` (`0.54`) | `0.16→0.03` (`0.18`) | `Primary` | `RavenFloatingToolbar` / `CompactActionPill(Hud)` / `AudioMiniBar` |
| `REGULAR` (`Regular`) | 22dp | 1.60 | `0.60` (`0.66`) | `0.18→0.04` (`0.20`) | `Secondary` | 悬浮胶囊底栏 / `RavenTopBar` / `RavenBottomSheet` / `RavenMenu` |
| `THICK` (`Regular`) | 30dp | 1.80 | `0.72` (`0.78`) | `0.18→0.04` (`0.20`) | `Tertiary` | `RavenDialog` / `RavenSnackbar` |
| `ULTRA_THICK` (`Regular`) | 40dp | 2.00 | `0.82` (`0.88`) | `0.20→0.05` (`0.22`) | `Tertiary` | `RavenAppLockOverlay` / 登录与全展 Sheet |

- **同区编组与四级降级**：相邻多枚玻璃控件统一纳入 `RavenGlassGroup` 协调，**同屏活跃实时折射/模糊区并发 ≤ 2 处**；全部融合渐变使用 **≥ 5 停点非线性缓动渐变（Eased Gradient）**；跨版本按 **API 33+ AGSL 菲涅尔折射+触点高光 → API 31–32 原生模糊 → API 24–30 `noBlurLook` → `LocalReduceTransparency` 实色 `FrostedFallbackScrim`（`#16151A @ 92%`）** 四级无损降级。

---

## 6. 控件家族、模态规则、无障碍与核心状态机（v4.0 补强）

### 6.1 按钮家族与角色预算（Apple Buttons HIG）
- **2 轴 × 8 组合 + 玻璃双样式**：`RavenButtonEmphasis(High / Medium / Low)` × `RavenButtonTone(Brand / Neutral / Inverse / Danger)`；置于 Liquid Glass 浮层中的按钮明确区分 **`Glass`**（透明液态玻璃单色文字/图标）与 **`GlassProminent`**（高对比反色或唯一 `CrimsonFill` 主操作）。
- **按钮数量与角色硬规则**：
  - 单屏/单弹窗内高突出按钮（`High` / `GlassProminent`）**严格 `≤ 1–2` 个**；
  - 同组并列选项**只用样式（Emphasis）区分主次，严禁用不同按钮尺寸（Size）制造大小不一**；
  - **严禁将破坏性操作（`Danger`）设为默认 Primary 或回车默认触发按钮**（即使它是当前最可能被点击的操作，必须保留清晰阅读确认）；
  - 按钮加载态支持进行时动词切换（如「保存 → 保存中…」）+ 锁宽防位移 + 图标槽切紧凑旋转指示；
  - 引导次级面板/弹窗的按钮按语义在末尾补充引导标识或展开提示；保留 `Modifier.ravenFocusRing()` 与 `Modifier.ravenTouchTarget()`。

### 6.2 选择、滑块、输入与分段控件（Apple Controls HIG）
- **开关 vs 切换按钮（`Toggles`）**：`RavenSwitch` 仅用于分组列表行（`RavenGroupedSwitchRow`，行文已说明含义，右侧不加额外开关文字）；列表外工具栏/筛选区的两态切换必须使用 **Toggle Button / 选中胶囊**，禁止放裸 Switch。
- **复选框 vs 单选（`Checkboxes / Radios`）**：存在父子层级依赖的多选使用 `RavenCheckbox`（支持 `TriState` 混合态）；2–5 项互斥选择使用 `RavenRadioButton`，超过 5 项必须收敛至 `RavenMenu` / `RavenBottomSheet`。
- **滑块（`RavenSlider`）**：最小值在左、最大值在右（垂直则下小上大），长范围可配刻度标记与数值辅助读数，拖动过程实时反馈预览，**拇指仅在按压/拖动瞬态激活 `Clear(ULTRA_THIN)` 玻璃光学外观**。
- **分段控件（`RavenSegmentedTabs`）**：手机端 `≤ 5` 项（宽屏 `≤ 7` 项）、等宽均分、**单组内纯文或纯图严禁混搭**、**禁用在分段切换和动作执行之间混用角色**；滑块通过 Clip 剪切层实现文字无缝反色；200% 大字体三级降级。
- **输入、列表行与卡片**：`RavenTextField`（6 变体 × 7 态，`Surface2 + controlStroke`，行内即时校验 0 位移淡入 + `ErrorOutline` + `Assertive`）；`RavenDownloadRow`（13 态 + 320dp 尾部折叠）；`RavenAvatar`（`24/32/40/56dp` 锁定 `requiredSize`）；`RavenTag`（不可点纯标签）；`RavenContinueWatchingRow`；6 类骨架屏（`< 300ms` 快加载禁闪烁，几何差 `≤ 2dp`）。

### 6.3 模态与浮层规则（Apple Modality & Sheets HIG）
- **禁 Sheet 叠 Sheet**：主界面同一时刻只允许展示 **1 张 Sheet**；若 Sheet 内操作需拉起下一层级流程，应先收起前层或在单 Sheet 内分步推进（唯一例外：`Sheet → 破坏性确认 Dialog`）。
- **单视图 Sheet 顶栏与 Grabber**：
  - 单视图独立操作 Sheet 顶部左放「取消 / 关闭」、右放唯一主确认「完成 / 保存」，**有完成动作必须配取消或返回，严禁 Cancel / Done / Back 三键同现**；
  - 可多档调高 Sheet 必须提供顶部 **Grabber**（支持拖拽调高与 TalkBack 点击切换档位）；
  - 含未保存更改向下滑关时触发破坏性确认拦截。
- **浮层家族**：`RavenPopover` / `RavenMenu` / `RavenContextMenu` 从触发锚点 `TransformOrigin` 展开，`< 600dp` 自动降级 `RavenBottomSheet`，危险分组置底并带 `DeleteOutline`；`RavenTooltip`（≤2 行、Esc 关闭、同组瞬时接力、符合 WCAG 1.4.13）。

### 6.4 无障碍（WCAG 2.2 P0）与三大核心状态机
- **无障碍（WCAG 2.2）**：10 类语义标注齐备（标题 `heading()`、无冗余播报装饰图标）；18 行播报策略（Polite 报状态、Assertive 仅报错误/警告、500ms 去抖）；2.4.11 焦点不被浮层遮挡；2.5.7 6 处拖拽全有单指针替代（含 `DragMultiSelect` 长按进多选 + 点击勾选）；3.3.8 PIN 允许粘贴、禁自动提交、错误不清空；Hero TalkBack 下默认暂停（手动开启 12s）。
- **三大跨页状态机**：站点切换 4 态（`Idle/Switching/Settled/Failed` + 原子回滚 + `CancellationException` 不报错 + `site_switch_state`）、下载 13 态（计费网络暂停 `WARNING` + 失败原因分类 + 2Hz 节流）、播放器 5 姿态（`Portrait/Landscape/Fullscreen/PiP/Tabletop` + TalkBack 控制条不隐藏 + scrubber 方向判断）。
- **自动化防线**：Detekt + `RavenDesignSystemRulesTest`（含 v4.0 扩展静态规则）+ 专项单元测试 + Roborazzi 核心抽样截图基线。

---

## 7. 明确不做（v4.0 红线边界）

不引入繁琐全量 4dp 原子间距栅格（改用第 8 节语义留白 `RavenSpacing`）；严禁在 Content Layer 普通卡片/列表铺设 Liquid Glass；严禁给高频键盘快捷键与连续切页加动画；严禁引入第三方 `backdrop` 库；不引入 Toast / 面包屑 / ColorPicker / 独立 DatePicker 浮层 / Android TV 遥控适配；不改 24f 图标视口与 191 既有基名；不破坏 5 导航项上限与组件纯无状态约束。

---

## 8. 克制美学：留白节奏、信息密度预算、操作分级与特效白名单（P0）

### 8.1 语义留白节奏（`RavenSpacing`）
- `Tight 4dp`（行内紧邻图标/标签微距） / `Inline 8dp`（封面与标题、标题与副标题、单行动作槽间隔） / `Item 12dp`（同组卡片横距、相邻列表项、货架头与列表间隔） / `GridRow 16dp`（瀑布流与网格纵向行距） / `Section 28dp`（大区块呼吸留白） / `PageBottom 36dp`（列表底部留白）。
- **比例硬红线**：`Section >= 2 × Item`，`GridRow > Item`；页面左右边距 `ScreenHorizontal = 16dp`（`MEDIUM+` 跟随 `RavenLayout.gridSpecForWidth().margin` 扩至 `24/32dp`）。

### 8.2 高频信息密度预算
- **`RavenHeroBanner`**：元数据胶囊单行硬上限 **常规 `≤ 3` / 大字体或矮屏 `≤ 2`**（`FlowRow(maxLines = 1)`，不塞标签，不折行成胶囊墙）。
- **详情页 Hero 元数据行**（图集 / 视频 / 音声 / 小说）：统一走 `RavenMetadataRow`，单行胶囊 **≤ 3** + 紧凑文本 **≤ 3** 段（`·` 连接）。**溢出项一律降级为紧凑文本，不得静默丢弃信息**。
- **媒体卡片（`RavenVideoCard` / `RavenGalleryCard`）**：底部元数据行硬上限 **`≤ 2` 段**（`·` 分隔），封面角标 `≤ 2` 处；常规卡片边缘仅保留极轻静态 `0.5dp Hairline`，避免高光反光噪点。
- **分组列表行（`RavenGroupedRow`）**：默认 `subtitleMaxLines = 2`。
- **标签区（`RavenCollapsibleTagSection`）**：详情页默认展示 **`≤ 8` 个**标签，超出部分折叠至「+N 更多」胶囊按需展开。
- **顶部横幅互斥（`RavenTopBannerSlot`）**：信息流顶部同一时刻最多展示 **1 条**系统提示/恢复横幅（`位置恢复 > 站点切换轻提示`）。
- **语义色相并发上限**：除品牌 `Crimson` 与媒体封面外，单屏非中性语义状态容器（`Success / Warning / Error`）并发 **≤ 2 种**；常规分类与已完成状态优先用中性 `Surface1/2 + InkSecondary`。

### 8.3 核心 / 次要操作分级（零功能删减）
- 详情页统一采用 **「1 个高对比主 CTA + 单行 ≤ 4–5 个核心动作（`RavenDetailActionBar`）+『更多』分组 `RavenBottomSheet`」**；低频入口收敛进「更多操作」，严禁铺设多排等权工具按钮墙。

### 8.4 零废话微文案与非阻断原则
- 禁止在 `SectionHeader` / `TopBar` 副标题中常驻“轻点… · 长按…”操作说明书，或复述下方已可见的分区标题。
- 禁止在首次进入 5 大主 Tab、搜索、详情页或阅读器时自动弹出阻断式多步 `RavenFeatureTutorialDialog`；首入引导改为**非阻断内联提示**（`RavenInlineBanner` / `RavenCompactBanner` + 「知道了」），遵循新装显示一次、升级不打扰。

### 8.5 光学与装饰特效白名单（由 `RavenDesignSystemRulesTest` 锁定）
- `ambientHeroGlow`、`RavenAmbientBackdrop`、`ravenSpringTilt`、`RavenShimmerText` 仅限 **Hero Banner、详情页首屏、播放器/阅读器 HUD、目录加载态、锁屏浮层、资料库个人页**（`ProfileHeroCard` 的绯红环境光晕属资料库个性表达）与 **设计系统内部通用基元**（`RavenTopBarContainer` 的顶栏环境光、`RavenStatusPill` 的扫光脉冲态）；常规瀑布流、搜索结果与设置页禁止常驻装饰光晕与扫光。

---

## 9. Liquid Glass 导航、工具栏与零布局抖动精工（v4.0）

- **TabBar（导航栏）与 Sidebar（侧栏）规则（`tab-bars.md`）**：
  - TabBar 仅用于顶级页面切换（保留 5 项上限），**严禁把操作命令塞进 TabBar**，也**严禁因某版块暂时空态而隐藏或禁用 Tab 按钮**；
  - `COMPACT (<600dp)` 底部导航升级为**悬浮 Liquid Glass (`Regular`) 胶囊容器**，内容区穿透滚动并配 `RavenScrollEdgeMask` 多停点柔边；当界面存在伴随浮球 `AudioMiniBar` 且用户向下深滚时，支持 **TabBar 克制收拢并与 `AudioMiniBar` 内联并行**（点按 Tab 或回顶即刻展开）；
  - `MEDIUM+ (≥600dp)` 侧栏采用 `Regular` 玻璃层并让内容 Edge-to-Edge 延伸至侧栏下方，绝不用不透明条截断穿透感。
- **Toolbar（顶栏/工具栏）三区规则（`toolbars.md`）**：
  - **左区**放返回/关闭图标与页面标题（标题精炼 `< 15` 字符，严禁用应用名「Raven/渡鸦」充当常规页面标题）；**中区**放常用辅助控制（随窄屏自动收拢溢出）；**右区**放唯一 `.prominent` 主操作、搜索与「更多」；
  - 顶栏图标**去外框描边**，不铺设压死玻璃感的实色底条。
- **搜索栏与键盘联动**：搜索入口位于固定可预期认知位置；聚焦呼出软键盘时，搜索栏沿垂直轴跟随 IME 顺滑浮动对接。
- **零布局抖动（Zero CLS）与防挤压**：
  - `RavenAvatar`、封面、图标容器一律锁定 `requiredSize` / 固定宽高比 `aspectRatio`，禁止被相邻长文案挤压成椭圆；
  - 骨架屏 `< 300ms` 快加载抑制闪烁，几何尺寸与终态偏差 `≤ 2dp`；
  - 按钮文本状态切换（如「保存 → 保存中… / 已复制」）锁宽防抖，表单行内校验错误不顶跳下方提交按钮。

---

## 10. AI Agent 技能路由矩阵（`.agents/skills/`）

所有后续 UI 改造与审查均在本地 [`.agents/skills/`](.agents/skills/) 加载对应技能，**并按本手册规则转译为 Android Jetpack Compose（API 24–37）惯用法**：

| 改造场景 | 优先加载 Skill | 核心落地要求 |
|---|---|---|
| 视觉层次、Liquid Glass 材质、高程、控件角色与对比度审查 | `apple-design-skill`（含 `references/hig/liquid-glass.md`、`buttons.md`、`icons.md`、`sheets.md`、`tab-bars.md`、`toolbars.md`、`code-audit.md`） | 双层分离、`Regular/Clear` + 35% 亮底暗化、5 档阴影、单屏突出按钮 ≤2、Tab/Toolbar 分离、7:1 小字对比 |
| 动效品味、曲率、非对称时序、微模糊桥接与高频减法 | `emil-design-eng` · `review-animations` · `remove-animations` | 频次门控、禁 `ease-in`/`scale(0f)`、退快于进、`blur(2dp)` 交叉融合、Eased Gradient |
| 拖拽、Sheet、Slider 与可打断物理过渡 | `gestures` · `interrupt-ui` · `choreograph` | Track/Release 两段式、释放速度入弹簧、半途反转不重置、Clip 分段反色 |
| 零布局抖动、极端数据压力、截断分型与移动端原生手感 | `fix-layout-shift` · `break-ui` · `mobile-native` · `animation-performance` | 头像 `requiredSize`、65ch 限宽、`MiddleEllipsis` 文件/路径截断、200% 字号不崩、仅动画 `graphicsLayer`/Draw 阶段 |
