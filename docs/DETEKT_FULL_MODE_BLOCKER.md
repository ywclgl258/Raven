# Detekt Full 分析模式落地受阻分析

> 状态：**未落地**。本文记录「让 `LongParameterList` 真正生效」这件事的完整问题、证据、卡点与候选路径，供决策。
> 记录时间：基于仓库 HEAD `77681500`，工具链 AGP 9.5.3 / Kotlin 2.4.21 / detekt 2.0.0-alpha.7 / Gradle 9.6.0 / JDK 17。

## 1. 问题是什么

`config/detekt/detekt.yml` 里配置了：

```yaml
complexity:
  LongParameterList:
    active: true
    allowedFunctionParameters: 10
    allowedConstructorParameters: 12
```

但这条规则**从未执行过**。原因不是配置写错，而是 detekt 2.0 的规则分两类执行方式：

| 类别 | 是否需要 Kotlin 编译器前端（Analysis API） | 运行条件 |
|---|---|---|
| 纯语法规则 | 否，只看 PSI | `light` 模式即可 |
| `RequiresAnalysisApi` 规则 | 是，需要 binding context | **必须** `full` 模式 + 完整 classpath |

根目录 [`build.gradle.kts`](../build.gradle.kts) 的 `detekt` 任务只传了 `--input / --config / --baseline / --base-path / --jvm-target / --parallel`，**没有 `--analysis-mode`**。detekt CLI 默认 `light`，帮助原文：

> `light` analysis cannot utilise compiler information and **some rules cannot be run in this mode**

在 `light` 模式下，需要 Analysis API 的规则被**静默跳过**：不报错、不警告、退出码 0，SARIF 里该规则 `defaultConfiguration.enabled=false`。

## 2. 影响范围（已用 javap 逐条核实）

反编译 `detekt-rules-*-2.0.0-alpha.7` 的规则类，检查是否 `implements RequiresAnalysisApi`：

| 规则 | 契约 | 实际执行 |
|---|---|---|
| `LongParameterList` | `implements RequiresAnalysisApi` | ❌ 被跳过 |
| `LongMethod` | 纯语法 | ✅ |
| `CyclomaticComplexMethod` | 纯语法 | ✅ |
| `NestedBlockDepth` | 纯语法 | ✅ |
| `TooManyFunctions` | 纯语法 | ✅ |
| `ForbiddenComment` | 纯语法 | ✅ |
| `GlobalCoroutineUsage` | 纯语法 | ✅ |
| `ExplicitGarbageCollectionCall` | 纯语法 | ✅ |

**结论：8 条规则里 7 条在工作，只有参数数量这一维度裸奔。** 方法长度、圈复杂度、嵌套深度、单文件函数数量都在真实生效。

### 行为验证

| 实验 | 结果 |
|---|---|
| 14 参数函数 + 仓库配置 | 只报 `ForbiddenComment`，**不报** `LongParameterList` |
| 9 行函数 + `allowedLines: 3` | 正常报 `LongMethod - The function is too long (9). The maximum length is 3.` |
| 含 `// FIXME:` 的文件 | 正常报 `ForbiddenComment` |

## 3. 存量规模（启用后立刻会暴露的债务）

静态扫描全部 1972 个 `src/main` 文件（按顶层逗号计参数个数）：

| 类别 | 数量 | 是否会被 detekt 判定 |
|---|---|---|
| 函数参数 > 10 | **40** | 会 |
| `data class` 参数 > 12 | 86 | **不会**（detekt 默认 `ignoreDataClasses: true`） |
| 非 `data class` 参数 > 12 | **21** | 会 |
| 合计会判定 | **≈ 61** | — |

非 data 类的超限者集中在控制器/仓库的构造注入，整改需要重组依赖，不是简单拆参数：

```
20  AdvancedFilterDraft        ExploreViewModel        HomeViewModel
19  BackupDataRepository       PaginationContext       SearchViewModel
20  BackupPayloadWriter        PlayerLibraryCoordinator SettingsViewModel
20  BackupSnapshotReader       RavenBackgroundMaintenanceWorker
19  DownloadsScreenControls    ReaderGalleryLoader      ShelfCatalogFlow
19  GalleryDetailLoader        GalleryDetailViewModel   SiteFeedViewModel
18  GalleryPersonalStateObserver  ReaderSessionControllers
18  SearchScreenStateFlow
```

**这意味着 `allowedFunctionParameters: 10` 这个阈值从未被现实校验过**，它与代码现状差距很大。任何让规则生效的方案都必须同时处理这 61 处，否则 CI 立刻红。

## 4. 卡点：三条路全部受阻或未验证

### 卡点 A：AGP 9 变体属性歧义（配置期解析）

尝试在根项目聚合各模块 `debugCompileClasspath`，报错：

```
Could not resolve all files for configuration ':feature:browse:debugCompileClasspath'.
> The consumer was configured to find a library for use during compile-time, preferably optimized
  for Android, as well as attribute 'com.android.build.api.attributes.AgpVersionAttr' with value
  '9.5.3', attribute 'com.android.build.api.attributes.BuildTypeAttr' with value 'debug',
  attribute 'org.jetbrains.kotlin.platform.type' with value 'androidJvm'.
  However we cannot choose between the following variants of project ':core:network':
    - Configuration ':core:network:debugApiElements' variant android-classes-jar ...
    - Configuration ':core:network:debugApiElements' variant android-lint ...
    - Configuration ':core:network:debugApiElements' variant android-lint-local-aar ...
    - Configuration ':core:network:debugApiElements' variant android-manifest ...
    - Configuration ':core:network:debugApiElements' variant android-renderscript ...
    - Configuration ':core:network:debugApiElements' variant android-symbol-with-package-name ...
    - Configuration ':core:network:debugApiElements' variant jar ...
    - Configuration ':core:network:debugApiElements' variant r-class-jar ...
```

`debugApiElements` 按 artifactType 派生 8 个变体，根项目里解析时消费端未携带 `VariantAttr` / artifactType，Gradle 无法唯一选择。

### 卡点 B：Gradle 9 配置隔离（执行期解析）

改为在任务 `doFirst` 里解析子项目 configuration 后，报 Gradle 9 明确禁止的错误：

```
Resolving unsafe configuration resolution errors
https://docs.gradle.org/9.6.0/userguide/viewing_debugging_dependencies.html
  #sub:resolving-unsafe-configuration-resolution-errors
```

Gradle 9 不允许在任务执行期间解析**其他项目**的 configuration，这是刻意收紧的约束。

### 卡点 C：Windows 命令行长度（**尚未实测，属推断**）

`--classpath` 是把全部条目拼成一个以 `;` 分隔的字符串传给 `java`，而 Windows `CreateProcess` 的命令行上限是 **32,767 字符**。粗算：

```
典型 Gradle 缓存路径长度 ≈ 110 字符/条目
20 个模块 × 50–150 条目 = 1000–3000 条目（去重后仍有数百）
→ 拼接长度远超 32,767，预期触发 CreateProcess error=206
```

本轮该测量命令被打断，**未取得实测数字**。但即使按最保守的去重估计，也大概率越界。这决定「单次全局调用」的写法不可行，必须改为**按模块分别调用 detekt**（每模块类路径小得多）。

## 5. 候选路径对比

| 路径 | 做法 | 优点 | 风险/成本 |
|---|---|---|---|
| A+ 单次全局 full | 根任务聚合 21 模块类路径，一次调用 | 一个任务、一份报告 | 卡点 A/B/C 全中；需 `build-logic` 里逐模块注册 `androidComponents.onVariants`；Windows 命令行几乎必然超限 |
| A++ 按模块 full | 每模块一个 `detekt` 子任务，各自 `--analysis-mode full --classpath <本模块>` | 规避命令行长度；类路径在模块自己的项目内解析，绕开变体歧义 | 21 次 JVM 启动，耗时上升；需要新的汇总报告与汇总退出码 |
| B 语法检查下沉 | 把参数上限检查写进 `scripts/check-redlines.ps1`（纯语法） | 确定生效、零新基建、与现有文件行数/Composable 行数检查同机制 | 需要在 `config/redlines-baseline.json` 登记 61 处存量，否则立刻红 |
| C 先整改再启用 | 同 B，但要求 61 处全部整改完再启用 | 阈值真实可信 | 涉及控制器/仓库依赖重组，工作量大，适合独立排期 |

## 6. 待决策问题

1. 是否接受「按模块调用 detekt」（A++）作为落地形态？它是唯一能绕开 Windows 命令行上限的 full 模式写法。
2. 若走 full 模式，61 处存量是整改还是登记基线？登记基线意味着阈值短期内是「不再恶化」而非「合规」。
3. `allowedFunctionParameters: 10` 是否合理？当前 40 个函数超标，是否应改为更贴近现实的阈值（例如 12–14）再渐进收紧。
4. 是否接受 `full` 模式带来的 CI 耗时上升（21 个模块做完整类型解析）。

## 7. 复现步骤

```powershell
# 1. 确认规则契约
#    解压 detekt-rules-complexity-2.0.0-alpha.7.jar，对 LongParameterList.class 执行 javap -p
#    应看到 implements dev.detekt.api.RequiresAnalysisApi

# 2. 确认默认模式为 light（帮助文本）
.\gradlew.bat detekt --help

# 3. 复现变体歧义
.\gradlew.bat :feature:browse:dependencies --configuration debugCompileClasspath

# 4. 复现配置隔离
#    在任何任务的 doFirst 中解析另一项目的 configuration 即可触发
```

## 8. 当前仓库状态

- 本主题**未做任何代码或构建脚本改动**，`build.gradle.kts` 与 `config/detekt/*` 均保持原样
- 工作区仅有另一项已完成改动：`ReadingSessionRecorder` 合并（feature/reader，5 个文件，编译+单测+detekt+红线+统计基线全通过）
- 本文仅为问题记录，不构成对现有闸门行为的修改
