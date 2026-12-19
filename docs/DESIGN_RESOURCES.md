# Raven 设计资源指南（DESIGN_RESOURCES.md）

> **定位**：记录 Raven 采用的 HarmonyOS 官方设计资源入口、已引入仓库的资源清单、许可要求与更新流程。
> **配套手册**：[DESIGN_GUIDE.md](../DESIGN_GUIDE.md) · **官方资源库**：[developer.huawei.com/consumer/cn/design/resource](https://developer.huawei.com/consumer/cn/design/resource/) · **官方设计指南**：[design-guides](https://developer.huawei.com/consumer/cn/doc/design-guides/design-concepts-0000001795698445/)

---

## 1. 官方设计资源库分区

| 分区 | 内容 | 入口 |
|---|---|---|
| **设计组件** | 手机 / 折叠屏 / 平板 / 电脑、穿戴、智慧屏的 Sketch / PIX（Pixso）组件库与界面模板（更新于 2026/06/12） | [设计资源 · 设计组件](https://developer.huawei.com/consumer/cn/design/resource/#60272c45-248c-4367-9e5c-88bd3057d7f1) |
| **系统能力特征** | 通知、实况窗等系统能力特征的设计资源包 | [设计资源 · 系统能力特征](https://developer.huawei.com/consumer/cn/design/resource/#d0ef2aba-6edf-4b93-a8fe-bb7da429c8a7) |
| **产品机框** | 各机型展示机框素材 | [设计资源 · 产品机框](https://developer.huawei.com/consumer/cn/design/resource/#f0093452-6f52-4b90-951d-636016b70008) |
| **品牌与产品** | 品牌标识与产品素材 | [设计资源 · 品牌与产品](https://developer.huawei.com/consumer/cn/design/resource/#012589f7-4906-4ffc-ac39-eb7957fb4d76) |
| **字体与图标** | HarmonyOS Sans（鸿蒙黑体）字体包、HarmonyOS Symbol 图标库 | [设计资源 · 字体与图标](https://developer.huawei.com/consumer/cn/design/resource/#aca70492-8edf-4ae8-b789-74ed7daa2796) · [HarmonyOS Symbol](https://developer.huawei.com/consumer/cn/design/harmonyos-symbol/) |
| **工具** | 官方设计提效工具与插件 | [设计资源 · 工具](https://developer.huawei.com/consumer/cn/design/resource/#16196472-ba8e-46ab-9027-f668c66239f2) |

### 1.1 设计指南章节入口

| 章节 | 链接 |
|---|---|
| 设计理念（One · Harmonious · Universe） | [design-concepts-0000001795698445](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/design-concepts-0000001795698445) |
| 色彩 | [color-0000001776857164](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/color-0000001776857164) |
| 鸿蒙黑体 | [font-0000001828772001](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/font-0000001828772001) |
| 文本排版 | [typography-0000002622688363](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/typography-0000002622688363) |
| 圆角参数 | [corner-radius-parameter-0000002556468705](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/corner-radius-parameter-0000002556468705) |
| 间隔参数（多设备表，手机/折叠/平板/PC/智慧屏/穿戴） | [interval-parameter-0000002562577161](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/interval-parameter-0000002562577161) |
| 间隔参数（旧版 · 穿戴为主） | [spacing-parameters-0000002202912577](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/spacing-parameters-0000002202912577) |
| 布局基础 / 响应式布局方法 | [design-layout-basics-0000001795579413](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/design-layout-basics-0000001795579413) · [design-responsive-layout-method-0000001795698449](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/design-responsive-layout-method-0000001795698449) |
| 动效属性 / 动效设计原则 | [animation-attributes-0000001797117229](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/animation-attributes-0000001797117229) · [animation-design-principles-0000001750237392](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/animation-design-principles-0000001750237392) |
| 沉浸光感 | [immersivelight-0000002612101053](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/immersivelight-0000002612101053) |
| HarmonyOS Symbol | [system-icons-0000001929854962](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/system-icons-0000001929854962) |
| 深色模式 | [dark-mode-0000001823255497](https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/dark-mode-0000001823255497) |

> 官方文档站支持在任意文档 URL 末尾加 `.md` 获取 Markdown 原文（例如 `.../color-0000001776857164.md`），便于核对数值。

---

## 2. 已引入仓库的资源

| 资源 | 仓库路径 | 大小 | 来源 | 许可 |
|---|---|---|---|---|
| HarmonyOS Sans SC 可变字体 | `core/designsystem/src/main/res/font/harmonyos_sans_sc.ttf` | 20,617,156 bytes | 官方《鸿蒙黑体》字体资源下载（2026-06-27 包） | HarmonyOS Sans Fonts License Agreement |
| 字体许可协议原文 | `core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt` | 32,766 bytes | 字体包内 `LICENSE-update.txt` | 原样保留 |

**代码接入**：`theme/RavenTypography.kt` 的 `RavenFontFamily` 用 9 个 `Font(R.font.harmonyos_sans_sc, weight = ...)` 映射 Thin…Black；`RavenTypography` 全部 15 个 Material3 样式均绑定该字族。
**应用内声明**：`feature/settings/.../SettingsSheets.kt` 的「开源许可与免责说明」已列出 `HarmonyOS Sans Fonts (鸿蒙黑体) — HarmonyOS Sans Fonts License Agreement`。

### 2.1 许可要点（HarmonyOS Sans Fonts License Agreement）

1. 授予非独占、免版税、可撤销的版权许可：可**使用、复制、合并、嵌入、捆绑**未经修改的字体副本，可随应用分发。
2. **必须**在软件中显著注明使用了 HarmonyOS Sans Fonts（已在应用内开源许可页声明）。
3. **不得**对字体或任何单独组件做修改（因此不可子集化、不可改文件名以外的内容）。
4. **不得**将字体单独再分发或出售（随应用嵌入不受限；设计稿/截图等作品不受限）。
5. **必须**随字体副本保留版权声明与本协议（`core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt`）。
6. 违反条款协议自动终止；字体按「现状」提供，无担保。

### 2.2 体积与打包注意

- SC 可变字体约 19.7 MiB，会直接进入 APK；发布前关注 `scripts/audit-apk-size.ps1` 的体积变化。
- 如后续只需拉丁字符，可另行引入同包内 `HarmonyOS_Sans.ttf`（约 334 KB），但中文界面必须保留 SC。
- 字体文件以 Android 资源名 `harmonyos_sans_sc.ttf` 打包，资源名仅允许小写字母/数字/下划线。

---

## 3. 尚未引入仓库的官方资源（仅登记入口）

| 资源 | 说明 | 入口 |
|---|---|---|
| Sketch / PIX 设计组件库 | 手机/折叠屏/平板/电脑（33.0 MB / 13.1 MB）、穿戴（1.56 / 2.01 MB）、智慧屏（1.81 / 2.05 MB）等源文件 | [设计资源页](https://developer.huawei.com/consumer/cn/design/resource/) |
| 系统能力特征资源 | 通知（74.8 / 78.2 MB）、实况窗（5.04 MB）等 Sketch/PIX 包 | 同上 |
| HarmonyOS Symbol 图标库 | 字体属性图标库，命名即资源名（如 `plus`）；Raven 当前使用自绘 `RavenIcons`，按需对照选用 | [Symbol 图标库](https://developer.huawei.com/consumer/cn/design/harmonyos-symbol/) |
| 产品机框 / 品牌与产品 / 工具 | 展示机框、品牌素材与设计工具 | [设计资源页](https://developer.huawei.com/consumer/cn/design/resource/) |

> 设计源文件（Sketch/PIX）体积大且非运行时依赖，默认不入库；如确需入库，先在 `docs/` 下登记体积与许可后再提交。

---

## 4. 资源更新流程

1. 从官方入口重新下载字体包（《鸿蒙黑体》文档内「鸿蒙黑体字体资源下载」或设计资源页「字体与图标」）。
2. 核对压缩包内 `LICENSE-update.txt` 是否变化；如有变化，同步替换 `core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt` 并复核应用内声明文案。
3. 用包内 `HarmonyOS_Sans_SC.ttf` 原样覆盖 `core/designsystem/src/main/res/font/harmonyos_sans_sc.ttf`（禁止修改字体文件）。
4. 运行 `:core:designsystem:testDebugUnitTest`、`scripts/check-redlines.ps1`、`scripts/audit-apk-size.ps1` 复核。
5. 若官方新增资源包或章节，同步更新本文件与 [DESIGN_GUIDE.md](../DESIGN_GUIDE.md) 的数值表。
