# Raven Visual Language & Design System v3.2 (`DESIGN_SYSTEM.md`)

> **定位**：本文件是 Raven（渡鸦）全仓库的**唯一视觉与体验设计规范入口**，置于根目录以便所有人类开发者与 AI 工具（Codex / Antigravity / Claude / Pi / IDE）零障碍读取。  
> **版本**：v3.2（在 v3.1 基础上增补第 8 节「克制美学：留白节奏、信息密度预算、操作分级与特效白名单」）  
> **核心代码位置**：`core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/**`  
> **详细架构与导航说明**：见 [`docs/DESIGN_AND_UI_GUIDE.md`](docs/DESIGN_AND_UI_GUIDE.md) 与 [`AGENTS.md`](AGENTS.md)

---

## 1. 三大核心原则与刚性红线

1. **Dark Obsidian（纯黑曜石 OLED）**
   - 画布锁死 `#09090B`，表面采用 **路线 B** 三级阶梯：`Surface1 #16151A` → `Surface2 #23232B` → `Surface3 #33333E`（ΔLok 跨度 `0.184`，+50%）。
   - `surfaceTint = Color.Transparent` 严禁变更，杜绝 M3 tonal elevation 导致的 OLED 灰雾发污。
2. **唯一品牌点缀色 · Raven Crimson (`#FF4D58`)**
   - 仅限激活导航项、进度条、焦点光标、开关激活轨道、未读角标与渡鸦之眼；**严禁**作为卡片/页面/容器背景色，任一屏内 Crimson 填充面积 **≤ 视口 8%**。
   - 严禁旧版 R34V 粉红 `#FF8DB4`；`MaterialTheme.colorScheme.primary` 恒等于 Raven Crimson，绝不随封面取色改写。
   - **双轨 + 文字三分离**：`Crimson #FF4D58`（描边/图标/进度/≥18sp SemiBold+）、`CrimsonFill #D02835`（填充按钮与角标，白字 4.78:1 AA）、`CrimsonText #FF8A92`（12–16sp 绯红文字/链接，s1 8.28:1）。
3. **Apple HIG Precision × Netflix Cinema**
   - 分割线与装饰卡片描边优先 `0.5dp` `Hairline`（`#FFFFFF@8%`）与 `RimHighlight`（`#FFFFFF@12%`）；**但任何可交互控件边界（5 类组件）必须使用 `ControlStroke`**。
   - 业务代码严禁硬编码 `Color(0x...)` / `Color.Red`；严禁套娃 `AlertDialog`（仅允许 `Sheet → Dialog(destructive)` 唯一例外）；组件库保持纯无状态（禁 `StateFlow`、禁 `Dialog.kt` 外弹窗宿主）。

---

## 2. 色彩体系（深色 36 Token + 浅色 21 Token）

### 2.1 深色主题 · Dark Obsidian（路线 B）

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

### 2.2 浅色主题关键 Token（`RavenLightColors`）

- 表面：`Canvas #F8F7FA` / `Surface #FFFFFF` / `SurfaceRaised #F0EFF3` / `SurfaceHighest #E6E4EB`
- 墨色：`InkPrimary #19191F` / `InkSecondary #484750` / `InkTertiary #5D5B65` / `InkQuaternary #8A8794`
- 描边：`Outline (= controlStroke) #76737F` / `OutlineVariant #C8C5D0`
- 品牌与语义：`Crimson (= crimsonText) #A31C30`、`CrimsonContainer #FFD9DA` / `OnCrimsonContainer #560917`、`Success #176336`、`Warning #765100`、`Error #9E241D`
- 状态容器：`ErrorContainer #FFDAD6` / `OnErrorContainer #410002`、`SuccessContainer #CFF5E0` / `OnSuccessContainer #06391E`、`WarningContainer #FFEFC2` / `OnWarningContainer #3D2A00`
- 新增浅色中性 Token 必须落在 OKLCH `H ∈ [285°, 302°]`、`C ≤ 0.02`。

### 2.3 色觉障碍双通道硬规则（P0）

- 任何语义状态（成功 / 警告 / 错误 / 危险）必须同时具备 **颜色 + 形状/图标 + 文字** 中至少 2 项。
- **危险按钮必须带 `DeleteOutline` 前缀图标**（`crimsonFill` vs `errorFill` ΔEok = 0.022）。
- **`RavenStatusPill` 默认前缀图标（14dp + 4dp 间距）**：`NEUTRAL` 无、`SUCCESS` `CheckCircle`、`WARNING` `WarningAmber`、`ERROR` `ErrorOutline`；`ACCENT` 上下文相关，仅当调用方显式传 `icon` 时渲染（如需要火焰图标由调用点显式指定）。

---

## 3. 排版字阶（15 样式 · 11 字号）与大字体规则

| 样式 | 字重 | 字号 / 行高 | 字距 | 边界约束 |
|---|---|---|---|---|
| `displayLarge` | Bold | `40sp / 46sp` | `-0.8sp` | Top 10 排行大号数字基座 |
| `displayMedium` | Bold | `32sp / 38sp` | `0sp` | 大屏展示标题 |
| `displaySmall` | Bold | `28sp / 34sp` | `0sp` | 引导/总览主标（一页最多 1 处） |
| `headlineLarge` | Bold | `26sp / 32sp` | `0sp` | 仅详情页主标题 |
| `headlineMedium` | Bold | `22sp / 28sp` | `0sp` | Hero Banner 标题 |
| `headlineSmall` | SemiBold | `19sp / 25sp` | `0sp` | 次级页主标（不得与 `titleLarge` 同屏） |
| `titleLarge` | SemiBold | `18sp / 24sp` | `0sp` | TopBar / SectionHeader / Sheet / Dialog 标题 |
| `titleMedium` | SemiBold | `16sp / 22sp` | `0sp` | VideoCard 标题（与 `bodyLarge` 靠字重+行高区分） |
| `titleSmall` | SemiBold | `14sp / 19sp` | `0sp` | GalleryCard / CompactMediaRow 标题 |
| `bodyLarge` | Normal | `16sp / 23sp` | `0sp` | GroupedRow 主文案、正文 |
| `bodyMedium` | Normal | `14sp / 20sp` | `0sp` | 输入框、空态/错误说明、弹窗正文 |
| `bodySmall` | Normal | `12sp / 17sp` | `0sp` | 卡片元数据、副标题、脚注 |
| `labelLarge` | SemiBold | `14sp / 18sp` | `0sp` | Button、切换胶囊、Chip、滑块数值 |
| `labelMedium` | Medium | `12sp / 16sp` | `+0.05sp` | 分组节标题、查看全部 |
| `labelSmall` | Medium | `11sp / 14sp` | `+0.05sp` | 仅导航标签（`maxLines=1` 且中文 ≤2 字） |
| `RavenBodyParagraphStyle` | Normal | `16sp / 25sp` | `0sp` | 可选长段落专用（详情简介、更新日志） |

- **等宽数字 `tnum`（`.tabular()`）**：满足「动画/定时变化、纵向对齐、定宽容器、参与布局测量」任一条件必须启用（覆盖时长、页码、计数、字节、进度、HUD、角标、排名及 19 类补充场景）。
- **200% 大字体与中文截断（P0）**：
  - 组件高度一律 `heightIn(min = ...)` 禁用固定 `height(...)`；
  - `RavenGroupedRow` 右侧数值：`maxValueWidth = (148.dp * fontScale).coerceAtMost(availableWidth * 0.45f)`，超宽或 `320dp × 200%` 折行到副文案行，**数值/时间/文件名严禁 Ellipsis 截断**；
  - 320dp × 200% 字体降级：图标容器 `32→24dp`、箭头 `20→16dp`、水平边距 `16→12dp`。

---

## 4. 形状、布局断点、高度分级与网格公式

### 4.1 圆角（9 档数值不变 · 按「容器尺寸 + 锚定 + 功能类型」选档）
- `Micro 4dp` / `Badge 6dp` / `Small 8dp` / `Control 12dp` / `Card 16dp` / `Button 20dp` / `Dialog 28dp` / `Sheet 32dp(top)` / `Pill CircleShape`。
- **微层公式（高度 ≤20dp）**：`clamp(h × 0.33, 4dp, 8dp)`。
- **同心软规则**：当 `p < R` 时内层取 `r = R − p`；`p ≥ R` 时规则不适用。
- **Snackbar 裁决**：保留 `ControlRadius 12dp` + **左侧 3dp 语义色条**（与胶囊形 `FloatingToolbar` 区分）。

### 4.2 窗口宽度与高度分级（P0）
- **宽度 5 档**：`COMPACT (<600dp → Bar)` / `MEDIUM (600–839dp → Rail 72dp)` / `EXPANDED (840–1199dp → Extended Rail 96dp)` / `LARGE (1200–1599dp → Drawer 280–320dp)` / `EXTRA_LARGE (≥1600dp → 网格上限 8 列、Dialog 最大 480dp)`。
- **高度 3 档 `RavenHeightClass`**：`SHORT (<480dp)` / `NORMAL (480–720dp)` / `TALL (>720dp)`。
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

## 5. 图标、动效与光学材质

### 5.1 图标体系（口径 B · 绝对 dp 线宽）
- 统一 `24f × 24f` 视口（安全区 `2.5f..21.5f`），仅导入 `RavenIcons`（禁 Material Icons）。
- **口径 B 3 档线宽 × 6 尺寸档**（缓存键必须含 `(name, strokeTier)`）：
  - `24dp → Bold 2.0dp`（视口 `2.0f`）
  - `20 / 18 / 16dp → Normal 1.75dp`（视口 `2.1f / 2.333f / 2.625f`）
  - `14 / 12dp → Fine 1.5dp`（视口 `2.571f / 3.0f`；12dp 优先 Filled）
- v3.1 补齐 4 变体：`FilterList` Filled、`VolumeUp` Filled、`RadioButtonChecked` Filled、`Downloading` Outlined（193 基名 / 260 图标）。

### 5.2 动效体系与全量减弱动效（P0）
- **8 语义档 `RavenDuration`**：`Micro 120` / `MicroFast 110` / `State 180` / `StateLong 220` / `Enter 260` / `EnterStagger 33.33ms` / `Transition 280` / `Exit 480`。入场与状态配 `HarmonyDecelerationEasing(0.2, 0, 0.1, 1)`，离场配 `HarmonyAccelerationEasing(0.3, 0, 0.8, 0.15)`。
- **物理弹簧与按压**：`pressScaleSpring(900f, 0.90f)`、`releaseScaleSpring(460f, 0.90f)`、`SPRING_PRESSED_SCALE = 0.960f`；`<47dp` 用 `1 - 1.5/size`，`20dp` Checkbox 禁用按压缩放。
- **帧率与步进**：禁用 `rememberInfiniteTransition`（用 `runAmbientFrameLoop`）；`RAVEN_STEPPED_PROGRESS_STEPS = 180`（33.33ms/步）；Hero 翻页暂停进度步进；纵向节奏序列重叠 `370ms`（t=0/70/110ms）；错峰 `n≤16` 逐项（下限 17ms）、`n>16` 分批（`ceil(n/16)`）。
- **影院氛围 3 档 `RavenAmbientIntensity`**：`Off(0, 0, 0, false)` / `Cinema(0.14f, 24, 0.035f, true)` / `Showcase(0.18f, 48, 0.05f, true)`；连续停留 `>30s` 强制 Off；Hero 环境光中心随 `pageIndex` 偏移 `0.68f + (pageIndex % 3 - 1) * 0.08f`。
- **减弱动效与独立触感（P0）**：
  - `LocalMotionReduced` = 应用内 `reduce_motion` OR 系统三项缩放任一 `<=0f`；
  - `LocalHapticEnabled` = 应用内 `haptic_feedback`（默认开），**减弱动效绝不关闭触感**；
  - 减弱动效时：**全部 3 处视差置 0**、`ambientHeroGlow` 归零、所有过渡与装饰动效 `snap()` / 静止。

### 5.3 毛玻璃五档 + `noBlurLook` + 1.5dp 折射边

| 档位 | `blurSigmaDp` | `saturation` | `tintAlpha` (`noBlurLook`) | 折射边 `top→bottom` (`noBlurTop`) | `minTextLevel` | 典型组件 |
|---|---:|---:|---|---|---|
| `ULTRA_THIN` | 10dp | 1.20 | `0.34` (`0.40`) | `0.14→0.03` (`0.16`) | `Primary` | `RavenVisualHud` |
| `THIN` | 16dp | 1.40 | `0.48` (`0.54`) | `0.16→0.03` (`0.18`) | `Primary` | `RavenFloatingToolbar` / `CompactActionPill(Hud)` |
| `REGULAR` | 22dp | 1.60 | `0.60` (`0.66`) | `0.18→0.04` (`0.20`) | `Secondary` | `RavenBottomSheet` / `RavenAdaptiveNavigation` |
| `THICK` | 30dp | 1.80 | `0.72` (`0.78`) | `0.18→0.04` (`0.20`) | `Tertiary` | `RavenDialog` / `RavenSnackbar` |
| `ULTRA_THICK` | 40dp | 2.00 | `0.82` (`0.88`) | `0.20→0.05` (`0.22`) | `Tertiary` | `RavenAppLockOverlay` / 登录与导入 Sheet |

- 强度由 `tintAlpha` 主导而非 `blur`；`RavenFrostedBox` 折射边 `1.5dp`（普通容器保持 `0.5–1dp`）。

---

## 6. 组件家族、无障碍与核心状态机

- **按钮 2 轴 × 8 组合**：`RavenButtonEmphasis(High / Medium / Low)` × `RavenButtonTone(Brand / Neutral / Inverse / Danger)`；`Medium + Neutral` 底色由容器推导；补 `loading`（锁宽 + >10s 显「取消」文字钮）、`selected` toggle、`Modifier.ravenFocusRing()`、`Modifier.ravenTouchTarget()`；原有 4 个包装函数保留薄委托并清理 4 个废弃枚举。
- **控件与浮层**：`RavenTextField`（6 变体 × 7 态，`Surface2 + controlStroke`，错误 0 位移淡入 + `ErrorOutline` + `Assertive`）、`RavenRadioButton`（10dp 圆点 + 固定 1.5dp 外圈 + 状态层光晕）、`RavenFilterChip`（8dp 间距 + 仅垂直扩热区 + 可删除态）、`RavenSegmentedTabs`（10dp 水平内边距 + 200% 三级降级）、`RavenDownloadRow`（12 态 + 320dp 尾部折叠）、`RavenAvatar`（24/32/40/56dp）、`RavenTag`（不可点纯标签）、`RavenContinueWatchingRow`、6 类骨架屏（尺寸差 ≤2dp）、浮层成员（`Menu / ContextMenu`，`<600dp` 时降级 `BottomSheet`）。
- **无障碍（WCAG 2.2 P0）**：10 类语义标注齐备；18 行播报策略（Polite 报状态、Assertive 仅报错误/警告、500ms 去抖）；2.4.11 焦点不被浮层遮挡；2.5.7 6 处拖拽全有单指针替代（含 `DragMultiSelect` 长按进多选 + 点击勾选）；3.3.8 PIN 允许粘贴、禁自动提交、错误不清空；Hero TalkBack 下默认暂停（手动开启 12s）。
- **三大跨页状态机**：站点切换 4 态（`Idle/Switching/Settled/Failed` + 原子回滚 + `CancellationException` 不报错 + `site_switch_state`）、下载 12 态（计费网络暂停 `WARNING` + 失败原因分类 + 2Hz 节流）、播放器 5 姿态（`Portrait/Landscape/Fullscreen/PiP/Tabletop` + TalkBack 控制条不隐藏 + scrubber 方向判断）。
- **自动化防线**：Detekt + `RavenDesignSystemRulesTest`（18 条静态规则）+ 8 组专项单元测试 + Roborazzi 核心抽样截图基线。

---

## 7. 明确不做（v3.2 红线边界）

不引入繁琐全量 4dp 原子间距栅格（改用第 8 节 5 档语义留白 `RavenSpacing`）；不引入 Toast / 面包屑 / ColorPicker / 独立 DatePicker 浮层 / Android TV 遥控适配；不实现 iOS vibrancy；不改 24f 图标视口与 191 既有基名；不破坏 5 导航项上限与组件纯无状态约束。

---

## 8. 克制美学：留白节奏、信息密度预算、操作分级与特效白名单（v3.2 P0）

### 8.1 5 档语义留白节奏（`RavenSpacing`）
- `Tight 4dp`（行内紧邻图标/标签微距） / `Inline 8dp`（封面与标题、标题与副标题、单行动作槽间隔） / `Item 12dp`（同组卡片横距、相邻列表项、货架头与列表间隔） / `GridRow 16dp`（瀑布流与网格纵向行距） / `Section 28dp`（大区块呼吸留白） / `PageBottom 36dp`（列表底部留白）。
- **比例硬红线**：`Section >= 2 × Item`（大区块留白至少为组内项距的两倍），`GridRow > Item`（行距略大于列距以建立水平阅读节律）；页面左右边距 `ScreenHorizontal = 16dp`（`MEDIUM+` 跟随 `RavenLayout.gridSpecForWidth().margin` 扩至 `24/32dp`）。

### 8.2 高频信息密度预算
- **`RavenHeroBanner`**：元数据胶囊单行硬上限 **常规 `≤ 3` / 大字体或矮屏 `≤ 2`**（`FlowRow(maxLines = 1)`，不塞标签，不折行成胶囊墙）。
- **详情页 Hero 元数据行**（图集 / 视频 / 音声）：统一走 `RavenMetadataRow`，单行胶囊 **≤ 3** + 紧凑文本 **≤ 3** 段（`·` 连接）。**溢出项一律降级为紧凑文本，不得静默丢弃信息**；首页轮播 Hero 沿用上条口径。
- **媒体卡片（`RavenVideoCard` / `RavenGalleryCard`）**：底部元数据行硬上限 **`≤ 2` 段**（`·` 分隔），封面角标 `≤ 2` 处；常规卡片边缘仅保留极轻静态 `0.5dp Hairline`，避免高光反光噪点。
- **分组列表行（`RavenGroupedRow`）**：默认 `subtitleMaxLines = 2`（`RavenExpandableSection` 及其衍生分组行保持同口径）。
- **标签区（`RavenCollapsibleTagSection`）**：详情页默认展示 **`≤ 8` 个**标签，超出部分折叠至「+N 更多」胶囊按需展开。
- **顶部横幅互斥（`RavenTopBannerSlot`）**：信息流顶部同一时刻最多展示 **1 条**系统提示/恢复横幅（`位置恢复 > 站点切换轻提示`）；已有「多本继续阅读」横排时不再叠放独立单本续读卡。
- **语义色相并发上限**：除品牌 `Crimson` 与媒体封面外，单屏非中性语义状态容器（`Success / Warning / Error`）并发 **≤ 2 种**；常规分类与已完成状态优先用中性 `Surface1/2 + InkSecondary`。

### 8.3 核心 / 次要操作分级（零功能删减）
- 三大媒体详情页（图集 / 视频 / 音声）统一采用 **「1 个高对比主 CTA + 单行 ≤ 4–5 个核心动作（`RavenDetailActionBar`）+『更多』分组 `RavenBottomSheet`」**。
- 导出、跨站搜同作、分享、浏览器/站外打开、投屏、片单补充入口统一收敛进「更多操作」`RavenBottomSheet`，严禁在首屏铺设多排等权工具按钮墙。

### 8.4 零废话微文案与非阻断原则
- 禁止在 `SectionHeader` / `TopBar` 副标题中常驻“轻点… · 长按…”操作说明书，或复述下方已可见的分区标题。
- 禁止在首次进入 5 大主 Tab、搜索、详情页或阅读器时自动弹出**阻断式**多步 `RavenFeatureTutorialDialog`；首次进入引导改为**非阻断内联提示**（`RavenInlineBanner` / `RavenCompactBanner` + 「知道了」按钮），与内容同屏共存、可随时关闭；完整功能指南保留于设置页按需查阅。
- 首入引导的可见性遵循**新装显示一次、升级不打扰**：全新安装时各引导在对应界面出现一次；旧版本升级时沿用历史行为，不打扰老用户。

### 8.5 光学与装饰特效白名单（由 `RavenDesignSystemRulesTest` 锁定）
- `ambientHeroGlow`、`RavenAmbientBackdrop`、`ravenSpringTilt`、`RavenShimmerText` 仅限 **Hero Banner、详情页首屏、播放器/阅读器 HUD、目录加载态、锁屏浮层、资料库个人页**（`ProfileHeroCard` 的绯红环境光晕属资料库个性表达）与 **设计系统内部两处通用基元**（`RavenTopBarContainer` 的顶栏环境光、`RavenStatusPill` 的扫光脉冲态）；常规瀑布流、搜索结果与设置页禁止常驻装饰光晕与扫光。白名单以文件级 + 场景级双重锁定，`feature/*` 外的设计系统内部用法由本节文字约束。
