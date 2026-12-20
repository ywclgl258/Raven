# Raven × HarmonyOS 设计手册（DESIGN_GUIDE.md）

> **版本**：v5.0（完全采用 HarmonyOS 设计语言，替代已移除的旧版设计手册）
> **官方依据**：[HarmonyOS 设计理念](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/design-concepts-0000001795698445) · [HarmonyOS 设计指南](https://developer.huawei.com/consumer/cn/doc/design-guides/design-concepts-0000001795698445/) · [设计资源库](https://developer.huawei.com/consumer/cn/design/resource/)
> **代码唯一事实来源**：`:core:designsystem`（`core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/`）· 资源引入见 [docs/DESIGN_RESOURCES.md](docs/DESIGN_RESOURCES.md)
> **平台转译约定**：HarmonyOS 文档中的 `vp` 对应 Android `dp`，`fp` 对应 `sp`；所有 Token 已落地在 `:core:designsystem`，业务模块禁止硬编码色值/字号/圆角。

---

## 1. 设计理念：One · Harmonious · Universe

| 理念 | HarmonyOS 原意 | Raven 的落地 |
|---|---|---|
| **One** 万物归一，回归本源 | 以人为本，经人因研究保证文字清晰、图标精确、色彩舒适、动效流畅；界面层级清晰、直觉、无需思考 | 媒体浏览优先：信息层级收敛、每屏一个主操作、正文只用主/次文本色、交互符合直觉 |
| **Harmonious** 一生为二，平衡共生 | 在物理世界找数字映射，通过光影、材质转化到界面，熟悉印象帮助快速理解 | 沉浸光感（Immersive Light）作为材质语言；虚实层次靠光感与表面阶梯而非堆阴影 |
| **Universe** 三生万物，演化自如 | 多设备自适应；一致性与差异性平衡；无障碍、全球化 | 手机/折叠屏/平板/横屏按断点自适应；一致的是组件与 Token，差异的是布局与密度 |

---

## 2. 设计原则

1. **自然流畅**：帧率稳定、响应及时、跟手操作；交互类动效保持 60FPS。
2. **简洁高效**：元素运动尽可能少且简洁，减少路径与不必要元素。
3. **快速响应**：短动画 ≤150ms，短距离 ≤250ms，长距离 ≤350ms。
4. **运动一致**：同类动作路径一致，引导聚焦当前任务。
5. **隐藏等待**：用转场与骨架屏减少等待焦虑，优先并行处理。
6. **凸显品牌**：系统级元素特效（拖尾、融球、发光、磁吸）只在合适界面使用，不喧宾夺主。

---

## 3. 色彩

采用 HarmonyOS **三层 Token 架构**（基础 Token → 语义 Token → 控件 Token），配色**保留 Raven 原品牌风格**：深色 Dark Obsidian（`#09090B`）+ **渡鸦绯红（Raven Crimson `#FF4D58`）**，浅色 `#F8F7FA` + `#A31C30`。同一 Token 在浅色/深色下名称相同、数值不同；正文 ≥ **4.5:1**、控件边界/焦点环 ≥ **3:1** 对比度。

### 3.1 系统 Token 全量表（Raven 保留原配色）

| Token | 场景 | Light | Dark | Raven 属性 |
|---|---|---|---|---|
| `brand` | 品牌色 | `#A31C30` | `#FF4D58` | `RavenLightColors.Crimson` / `RavenColors.Brand`（`Crimson` 别名） |
| `font_primary` | 一级文本 | `#19191F` | `#F5F5F7` | `InkPrimary` |
| `font_secondary` | 二级文本 | `#484750` | `#9E9EA8` | `InkSecondary` |
| `font_tertiary` | 三级文本 | `#5D5B65` | `#8C8C98` | `InkTertiary`（AA 4.5:1 on Canvas/Surface1/Surface2） |
| `font_fourth` | 四级文本 | `#8A8794` | `#6E6E7A` | `InkQuaternary` |
| `icon_primary/secondary/tertiary/fourth` | 图标四级 | 同上 | 同上 | 复用 `Ink*` |
| `icon_emphasize` / `font_emphasize` | 高亮 | `#A31C30` | `#FF4D58` | `Crimson` / `Brand` |
| `background_primary` | 一级背景 | `#FFFFFF` | `#09090B` | 浅 `Surface` / 深 `Canvas` |
| `background_secondary` | 二级背景 | `#F8F7FA` | `#16151A` | 浅 `Canvas` / 深 `Surface1` |
| `background_tertiary` | 三级背景 | `#F0EFF3` | `#23232B` | 浅 `SurfaceRaised` / 深 `Surface2` |
| `background_fourth` | 四级背景 | `#E6E4EB` | `#33333E` | 浅 `SurfaceHighest` / 深 `Surface3` |
| `comp_background_primary` | 控件一级背景 | `#FFFFFF` | `#16151A` | 卡片底色 |
| `comp_divider` | 分割线 | `#C8C5D0` | `#14FFFFFF` | `Hairline`（浅色动态/主题 `ink@12%`） |
| `interactive_focus/active` | 获焦/激活 | `#A31C30@85%` | `#D9FF4D58` | `FocusRing` |
| `interactive_pressed` | 按压 | `#19000000` | `#19FFFFFF` | 按压叠加 |
| `interactive_hover` | 悬停 | `#0C000000` | `#0CFFFFFF` | 悬停叠加 |
| `interactive_select` | 选择 | `#33A31C30` | `#33FF4D58` | 选择态叠加 |
| `confirm` | 确认 | `#176336` | `#4AE89C` | `Success` |
| `warning` / `alert` | 一/二级警示 | `#765100` | `#E8B828` | `Warning` / `Alert` |
| `error` | 错误 | `#9E241D` | `#FF6B4A` | `Error` |

### 3.2 Raven 扩展色与状态色

| 语义 | Dark | Light | 用途 |
|---|---|---|---|
| `Crimson` / `Brand` | `#FF4D58` | `#A31C30` | 激活导航、进度、选中、焦点、品牌点缀 |
| `CrimsonFill` / `BrandFill` | `#D02835` | `#A31C30` | 填充按钮/角标底（配 `InkPrimary` ≥4.5:1） |
| `CrimsonText` / `BrandText` | `#FF8A92` | `#A31C30` | 12–16sp 链接/强调文字（各表面 ≥4.5:1） |
| `PrimaryCtaContainer/Ink` | `#F5F5F7` / `#09090B` | `inverseSurface` / `inverseOnSurface` | 高强调主按钮 |
| `SecondaryCtaContainer/Ink` | `Surface2@78%` / `InkPrimary` | — | 次按钮 |
| `FrostedSurfaceOverlay` | `Surface1@78%` | — | 毛玻璃覆盖层 |
| `FrostedFallbackScrim` | `Surface1@92%` | — | 降透明/低版本回退遮罩 |
| `LightRimTop / Bottom` | `#2EFFFFFF` / `#0AFFFFFF` | — | 沉浸光感顶/底折射高光 |
| `InteractiveGlow` | `#2EFFFFFF` | — | 指针起点按压光 |
| `AccentGlow` | `#38FF4D58` | — | 品牌焦点光晕 |
| `ErrorFill` / `OnErrorFill` | `#D2281C` / `#F5F5F7` | `#9E241D` / 白 | 破坏性按钮 |

**用色红线**
- 业务代码严禁硬编码 `Color(0x...)` / `Color.Red`；一律消费 `RavenColors` / `LocalRavenColors` / `MaterialTheme.colorScheme`。
- 品牌绯红只用于激活、进度、焦点、开关激活、未读角标与品牌标识；**不得作为整屏/整卡背景**；单屏品牌色填充面积 ≤ 视口 8%。
- 严禁旧版粉红 `#FF8DB4` 回流。
- 封面环境光仅限 Hero/详情顶部，`alpha ≤ 0.18f`，不得改写 `MaterialTheme.colorScheme.primary`。
- 可交互控件边界用 `ControlStroke`（深 `#72727E` / 浅 `#76737F`，≥3:1），不得用 `Hairline` 作为唯一边界。

---

## 4. 字体与排版

**字体**：`HarmonyOS Sans SC`（鸿蒙黑体）可变字体，`RavenFontFamily` 绑定 9 档字重（Thin / UltraLight / Light / Regular / Medium / SemiBold / Bold / Heavy / Black）。支持简体/繁体中文及拉丁、希腊、西里尔、阿拉伯语系；支持 `tnum` 等宽数字等字体特性。

**官方手机端字阶（Raven 采用值，PC/Watch 列见官方文档）**

| 类别 | Token | 字重 | 字号 | Raven 行高 | Material3 映射 |
|---|---|---|---|---|---|
| 展示 Display | Display_L | Light | 56sp | 66sp | `displayLarge` |
| 展示 Display | Display_M | Light | 48sp | 57sp | `displayMedium` |
| 展示 Display | Display_S | Light | 38sp | 46sp | `displaySmall` |
| 标题 Title | Title_L | Bold | 30sp | 38sp | `headlineLarge` |
| 标题 Title | Title_M | Bold | 24sp | 31sp | `headlineMedium` |
| 标题 Title | Title_S | Bold | 20sp | 26sp | `headlineSmall` |
| 副标题 Subtitle | Subtitle_L | Medium | 18sp | 24sp | `titleLarge` |
| 副标题 Subtitle | Subtitle_M | Medium | 16sp | 22sp | `titleMedium` |
| 副标题 Subtitle | Subtitle_S | Medium | 14sp | 20sp | `titleSmall` |
| 正文 Body | Body_L | Medium | 16sp | 24sp | `bodyLarge` |
| 正文 Body | Body_M | Regular | 14sp | 20sp | `bodyMedium` |
| 正文 Body | Body_S | Regular | 12sp | 17sp | `bodySmall` |
| 说明 Caption | Caption_L | Medium | 12sp | 16sp | `labelLarge` |
| 说明 Caption | Caption_M | Medium | 10sp | 14sp | `labelMedium` / `labelSmall` |

**排版规则**
- 字距统一 `0sp`（中性字距）；所有样式使用 `RavenLineHeightStyle` 垂直居中，不裁切上下伸部。
- 排版体验要求：最小可读字号之上使用；保证色彩对比度；字重/风格一致；避免过多字号/粗细/颜色层级；支持系统大字体（100%–200%）。
- 动态数字（时长、计数、页码、体积、HUD）必须 `.tabular()` 启用 `tnum`。
- 长文正文最大宽度 `640dp`（约 65ch）；长路径/URL/邮箱使用 `MiddleEllipsis`。
- ≤14sp 禁止 Thin / ExtraLight / Light 字重（Display 大字号除外）。
- 长文段落样式 `RavenBodyParagraphStyle` = Body_L 16sp / 24sp。

---

## 5. 圆角与几何

**官方通用圆角**：`4vp` 标签/角标 · `8vp` 图片/图标/小容器 · `16vp` 卡片/内容容器/通知卡片 · `20vp` 按钮/菜单/选项卡/高频交互控件 · `32vp` 半模态/弹出框/顶层浮层。
**使用原则**：同层统一（同类型控件圆角一致）；层级正相关（层级越高圆角越大）。

| Raven Token | 值 | 场景 |
|---|---|---|
| `MicroRadius` / `BadgeRadius` | 4dp | 标签、角标、小型状态标识 |
| `SmallRadius` | 8dp | 图片、图标、小容器、列表内模块 |
| `CardRadius` | 16dp | 卡片、分组容器、内容容器 |
| `ControlRadius` / `ButtonRadius` | 20dp | 按钮、菜单、输入框、高频交互控件 |
| `DialogRadius` / `SheetRadius` | 32dp | 半模态、弹出框、顶层浮层 |
| `CapsuleShape` / `PillShape` | 全圆角 | 胶囊按钮、筛选 Chip |

同心规则：`r_inner = max(4dp, R_outer - padding)`；4–16dp 滚动项用 `RoundedCornerShape`，20dp+ 按钮/弹窗/浮层用 G2 连续曲率路径。

---

## 6. 间隔、布局与多设备

**间隔（8vp 网格，细粒度 4vp/2vp）**

> 依据官方《间隔参数》多设备表（泛手机列）：屏幕边缘 **左右 16vp / 顶部 36vp / 底部 28vp**；卡片之间 12vp；控件间普通间隔 8vp、有明显边界 16vp；主次文本上下 2vp、左右 8vp。折叠屏/平板/PC/智慧屏/穿戴分别 24/32/40/48/26vp 左右边距。遵循 4vp/8vp 栅格体系，层级越高间距越大，同类元素间距一致。

| Raven Token | 值 | 对应官方 |
|---|---|---|
| `Tight` | 4dp | 图标/小控件对齐、8vp 网格细分 |
| `TextTight` | 2dp | 主次文本上下间隔 2vp |
| `Inline` / `TextCompact` | 8dp | 控件间普通间隔 8vp、文本左右间隔 8vp |
| `Item` | 12dp | 卡片之间间隔 12vp |
| `GridRow` / `TextRelaxed` | 16dp | 控件间较大间隔 16vp |
| `ScreenHorizontal` | 16dp | 手机屏幕左右边距 16vp |
| `ScreenTop` | 36dp | 手机屏幕顶部边距 36vp |
| `Section` | 28dp | 页面区块留白（≥ 2×Item） |
| `PageBottom` | 28dp | 手机屏幕底部边距 28vp |

**断点与栅格（按窗口宽度）**
- `0–599vp`：4 列栅格，margin 16vp，gutter 8vp（宽松型 gutter 16vp）
- `600–839vp`：8 列栅格，margin 24vp，gutter 12vp
- `≥840vp`：12 列栅格，margin 32vp，gutter 16vp（宽松型 20vp）
- 栅格最大使用宽度 **2220vp**，超出部分左右留白。
- 横向断点按窗口宽度，纵向断点按宽高比；窗口变化（分屏/多窗/折叠）以实际窗口尺寸为准。
- 响应式 8 法：自适应拉伸、自适应缩放、自适应延伸/隐藏、自适应折行、缩进布局、挪移布局、重复布局、分栏布局（水平 ≥600vp）。
- 移动优先：先保证最小屏幕完整，再向大屏延展。
- 安全区：避让顶部状态栏、底部导航条、挖孔、折叠屏转轴；手机底部固定控件/悬浮按钮需避让系统导航条。

**Raven 统一导航 Dock**：手机、折叠屏、平板与桌面全断点统一使用底部居中悬浮玻璃 Dock（`RavenAdaptiveScaffold`：`32dp` G2 胶囊、最大宽度 `420dp`、内缩 `5dp` 同心 `27dp` 弹性滑块指示器，不再区分侧栏或常驻抽屉）。

---

## 7. 沉浸光感与材质（Immersive Light）

**光设计语言**：界面元素不是实色填充或阴影层叠的平面图层，而是具备光学扩散与动态透光特性的数字介质；光线在介质表面折射与漫反射，前景与背景自然交融。适用于**交互过程中会与内容区重叠**的界面元素（悬浮顶栏、底栏、工具栏、HUD、Sheet、Dialog、Popover）。

**三档用户强度**：强档（强化光影折射与粒子）/ 均衡档（默认）/ 弱档（轻盈克制高对比）。Raven 通过 `reduceTransparency` 与系统设置降级，不单独实现三档 UI。

**五档材质枚举与场景规范**

| 档位 | 官方场景 | Raven `RavenMaterialTier` |
|---|---|---|
| `ULTRA_THIN` | 顶部悬浮组件 + 渐变模糊延展 | `ULTRA_THIN` |
| `THIN` | 底部悬浮组件 + 渐变蒙层延展 | `THIN` |
| `REGULAR` | 常规悬浮层（Raven 扩展） | `REGULAR` |
| `THICK` | 任意位置弹出的浮层/气泡 | `THICK` |
| `ULTRA_THICK` | 半模态、弹出框等大面积浮层 | `ULTRA_THICK` |

**约束**
- 内容层（列表、卡片、正文、封面、分组设置行）**禁止**铺玻璃材质，使用不透明表面阶梯；仅按压/拖动瞬态的滑块与开关拇指允许玻璃态。
- 同屏活跃实时模糊/折射区并发 ≤ 2 处；亮底 Clear 材质叠加 35% 暗化层；降透明时退化为 1dp 实线边界。
- 无第三方 `backdrop` 依赖；API 33+ AGSL 折射 → API 31–32 原生模糊 → API 24–30 渐变遮罩回退。
- 阴影：内容层暗色零重影靠表面阶梯；浮层使用接触影 + 环境影双层柔影 + 顶部 1px 镜面内高光（`RavenElevation` 5 档）。

---

## 8. 动效

**时长（官方阶梯）**

| 场景 | 时长 | Raven 常量 |
|---|---|---|
| 简单颜色变化 | 100ms | `RavenDuration.Micro` / `MicroFast` |
| 小范围运动（开关、Chip） | 150ms | `CHIP_TRANSITION_DURATION_MS` / `LABEL_SWAP_MS` |
| 局部范围（列表行、Tab、图片淡入） | 200ms | `NAV_TRANSITION_DURATION_MS` / `CONTENT_REVEAL_MS` / `IMAGE_CROSSFADE_MILLIS` |
| 转场（页面、弹层） | 250ms | `TAB_TRANSITION_DURATION_MS` |
| 复杂动画（路由 Push） | 300ms | `PUSH_TRANSITION_DURATION_MS` |
| 全屏范围 / 退场 | 350ms | `HUD_DISMISS_DURATION_MS` |

**曲线（官方定义）**
- 标准曲线（前后都在视线内：缩放、Tab 切换、开关）：`cubic-bezier(0.40, 0.00, 0.20, 1.00)`
- 减速曲线（新出现元素：弹框入场）：`cubic-bezier(0.00, 0.00, 0.40, 1.00)`
- 加速曲线（出场/消失）：`cubic-bezier(0.30, 0.00, 0.80, 0.15)`
- 弹性曲线（跟手/弹簧）：`interpolatingSpring(Stiffness 128, Damping 12, Mass 1, Velocity 0)` ≈ `springMotion(Response 0.555, DampingFraction 0.53)`；支持可打断、继承速度、自然时长。

**Raven 代码现状（`RavenMotion.kt`）**：`HarmonyDecelerationEasing` = (0.2, 0.0, 0.1, 1.0) 用于转场/弹层/Chip 淡入淡出；`HarmonyAccelerationEasing` = (0.3, 0.0, 0.8, 0.15) 用于退场；`FluidEaseOut` = (0.23, 1, 0.32, 1) 用于内容入场与缩放；`SheetFluidCurve` = (0.32, 0.72, 0, 1) 用于半模态落位；`HarmonyStandardEasing` = (0.2, 0.0, 0.0, 1.0) 用于微强调淡入。上述曲线均落在官方三类贝塞尔（标准/减速/加速）的等效形态内，具体取值以代码常量为准。

**红线**
- 入场禁止 ease-in 曲线与 `scale(0f)`（起始 ≥0.90f）；高频键盘/翻页动作零动画。
- `LocalMotionReduced` 下所有转场直接 `None`/Snap；减少动效不得关闭触觉反馈（`LocalHapticEnabled` 独立）。
- 交互类动效保持 60FPS；纯引导动画不低于 24FPS。

---

## 9. 图标（HarmonyOS Symbol）

- 标准图标 **24×24vp**，主体保留在 22×22vp 安全区；线条描边 **1.5vp**、圆头端点、断口 1.3vp、外圆角 3vp，避免尖锐直角。
- 图标具备字体属性：与文本基线对齐、粗细无极变化（随字重联动）、支持单色（SINGLE）/分层（MULTIPLE_OPACITY 100%/50%）/多色（MULTIPLE_COLOR）渲染策略。
- 动效策略：出现、消失、弹跳、缩放、替换、快速替换、脉冲、可变颜色、禁用（默认无动效）；底部页签切换推荐弹跳。
- **Raven 落地**：全仓唯一图标来源为 `RavenIcons`（禁止导入 `androidx.compose.material.icons`）；三档线宽 BOLD 2.0dp / NORMAL 1.75dp / FINE 1.5dp；应用启动图标沿用现有自适应图标规范，不在图标内叠加促销/节日/版本角标。

---

## 10. 组件规范要点

| 组件 | 规范要点 |
|---|---|
| **按钮** | 两档尺寸 NORMAL（48dp）/ SMALL（40dp），Raven 另有 Large 52dp；胶囊/圆形/文本按钮；大屏单按钮最大宽度 448dp，半模态内左右留 16dp；多按钮间距 12vp；触控热区 ≥48×48dp（最小不低于 40×40dp） |
| **底部页签（统一 Dock）** | 5 个一级目的地：首页/发现/搜索/鸦巢/我的；手机/折叠/平板统一底部居中悬浮 `32dp` G2 玻璃胶囊（最大宽 `420dp`，内缩 `5dp` 同心 `27dp` 滑块，最小高 `56dp`）；激活项用品牌绯红 + Symbol 弹跳动效 + 键盘焦点环；适配底部导航条安全区 |
| **半模态面板** | 单一面板；顶部圆角 32vp；标题栏 + Grabber（可点击切换半/全屏）+ 完成/取消；最大宽度 480vp |
| **弹出框** | 圆角 32vp；边距 40/40/20vp；同一层级只弹一个；**禁止套娃 AlertDialog**（仅 Sheet → Dialog(destructive) 唯一例外） |
| **列表与分组** | 卡片 16vp 圆角；分割线 `Hairline`；分组行最小高度 ≥56dp；设置项统一分组内嵌行（Surface1/Surface2 容器 + Hairline 分隔） |
| **输入框/搜索框** | 圆角 20vp；`ControlStroke` 边界；placeholder 用 `InkQuaternary`；错误态用 `Error` |
| **进度/滑动/开关** | 进度条品牌绯红；开关激活轨道品牌绯红；滑块/开关拇指按压瞬态可用玻璃态 |
| **Snackbar/提示** | 圆角 12dp + 左侧 3dp 语义色条；文案用 `InkPrimary`，操作文字用 `CrimsonText` |

---

## 11. 无障碍、全球化与界面用语

- **对比度**：正文与关键信息 ≥4.5:1；大字号/图标/控件边界/焦点环 ≥3:1（`RavenThemeContrastTest` 锁定）。
- **触控热区**：≥48×48dp（Raven 全仓 `ravenTouchTarget` 保证）；视觉尺寸可小于热区。
- **焦点导航**：键盘/手柄焦点环 1.25dp + 2dp 外偏移，配底色提亮 6% 双通道。
- **大字体**：支持 200% 字体缩放不截断、不重叠；动态数字 `tnum` 防抖。
- **减少动效 / 降低透明度 / 高对比**：分别由 `LocalMotionReduced`、`LocalReduceTransparency` 驱动。
- **全球化**：RTL 自动镜像、多语言行高变化（阿拉伯语等）；文案简洁、无废话、不承诺无依据能力。
- **界面用语**：动词开头、避免术语堆砌；按钮文案表达结果（「保存」「删除」），进行中显示现在进行时（「保存中…」）。

---

## 12. 代码落地映射

| 规范章节 | 代码位置 |
|---|---|
| 色彩 Token / ColorScheme | `theme/RavenColors.kt`（深色 + `RavenDarkColorScheme`）、`theme/RavenLightColors.kt`（浅色 + `RavenLightColorScheme`）、`theme/RavenThemePalette.kt`、`theme/RavenSilkAmbientCanvas.kt`（主题色丝绸环境底幕） |
| 字体与排版 | `theme/RavenTypography.kt`（`RavenFontFamily`、`RavenTypography`）、`theme/RavenVariableFontSpec.kt`（API 26+ 内置 `HarmonyOS Sans SC` 可变字轴统一绑定）、`theme/RavenTypographyPresets.kt` |
| 圆角与几何 | `theme/RavenShapes.kt`、`theme/RavenContinuousShape.kt` |
| 间隔与布局 | `theme/RavenSpacing.kt`、`theme/RavenLayout.kt` |
| 动效 | `theme/RavenMotion.kt`、`RavenMotionTransitions.kt`、`RavenMotionInteractions.kt`、`RavenMotionGeometry.kt` |
| 沉浸光感 / 材质 | `theme/RavenOpticalSurface.kt`、`RavenGlassGroup.kt`、`RavenElevation.kt`、`RavenScrollEdgeMask.kt` |
| 图标 | `icon/RavenIcons*.kt` |
| 无障碍语义 | `component/RavenFocusAndTouchModifiers.kt`、各组件 `semantics`/`testTag` |
| 门禁测试 | `core/designsystem/src/test/.../RavenDesignTokensTest.kt`、`RavenThemeContrastTest.kt`、`RavenDesignSystemRulesTest.kt`、`RavenHigAuditTest.kt` |

**验收闸门**：`:core:designsystem:testDebugUnitTest`、`scripts/check-redlines.ps1`、`scripts/audit-stats.ps1 -Verify`、Detekt。

---

## 13. 红线（不可突破）

1. 业务代码禁止硬编码 `Color(0x...)` / 字号 / 圆角；统一走 `:core:designsystem` Token。
2. 品牌绯红不得整屏铺底；单屏品牌色面积 ≤ 8% 视口；封面环境光 ≤ 0.18 alpha。
3. 严禁旧版粉红 `#FF8DB4` 回流；保留 Raven 原 Dark Obsidian `#09090B` / Raven Crimson `#FF4D58`（浅色 `#F8F7FA` / `#A31C30`）品牌配色。
4. 严禁套娃 `AlertDialog`；仅允许 Sheet → Dialog(destructive)。
5. 内容层禁止玻璃材质；同屏实时折射/模糊并发 ≤ 2；降透明必须可读。
6. 严禁导入 `androidx.compose.material.icons`；图标只走 `RavenIcons`。
7. 入场禁止 ease-in 与 `scale(0f)`；减少动效不得关闭触觉反馈。
8. 图标/启动页不得叠加促销、节日、版本号角标；启动页仅品牌元素（建议 0.3–0.8s，上限 3s）。
9. 触控热区不得小于 48×48dp（视觉可小）；不得省略焦点环。
10. 字体资源不得修改或单独再分发；必须保留 `core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt` 并在应用内注明使用 HarmonyOS Sans Fonts。
