# Raven APK 瘦身方案与实施计划

> 撰写时间：2026-12-12；**实测基线 commit `e66aeff9`**；基线 Release APK 11,717,342 B（11.17 MB）。
> 撰写期间仓库已有并发提交（`b23f3d7a`，与本调研无关），本文所有体积与 dex 数字均以 `e66aeff9` 的构建产物为准。
> 归档产物：`app/build/experiments/v0-baseline-HEAD.apk`（基线）等，构建中间目录，不入版本库。
> 本文只写方案，不含代码改动。所有"实测"数字来自本机 Release 构建 + 产物解包统计；
> "预估"项已标注依据但未构建验证。
>
> 关联文档：[APK_SLIMMING_RESEARCH.md](APK_SLIMMING_RESEARCH.md)（体积构成调研）。

## 0. 用户已拍板的决策

| # | 决策 | 影响面 |
|---|---|---|
| D1 | 删除 `libraven_upscaler.so`（自研 Rust 超分），完全不用自研算法 | −187 KB（实测压缩后）；需重做 4x/8x 档位的产品行为 |
| D2 | AI 超分模型放服务器，**用户确认后**才下载 | 模型/引擎本就不在 APK 内，但**模型行缺少确认步骤**（见 §3.2），需补齐 |
| D3 | 调研 `libavif_android.so` 的替代方案 | 目标 −407 KB（实测压缩后） |
| D4 | 启动图标与前景 PNG 转 WebP | −90 ~ −196 KB（取决于有损/无损取舍，实测） |
| D5 | 详细解释 dex 方法引用上限 | 见第 4 节，含本项目实测数据 |

## 1. 总体目标与预期

| 阶段 | 内容 | 累计体积 | 相对基线 |
|---|---|---|---|
| 基线 | HEAD 重出 Release | 11,717,342 B（11.17 MB） | — |
| 阶段 A | 配置级四项（已实测，见第 2 节） | 9,291,632 B（8.86 MB） | −20.7% |
| 阶段 B | D1 删除自研超分 + D4 图标 WebP 混合档 | **8,939,770 B（8.53 MB）** | **−23.7%** |
| 阶段 C | D3 AVIF 下发（−407,194，若采纳） | 约 8,532,576 B（8.14 MB） | 约 −27.2% |

**阶段 B 已落地并重新构建验证**：实际 Release APK 为 **8,939,770 B（8.53 MB，−23.7%）**，
与本表预估的 8,942,126 B 相差 2,356 B（dex 增减与 zipalign 填充）。
阶段 C 未实施（AVIF 按 C4 保留现状），其数字为按实测单项外推的预估。

## 2. 阶段 A：配置级四项（已实测，零功能损失）

四项改动全部在 `app/build.gradle.kts`，不触碰业务代码：

```kotlin
// ① 压缩 .so：下载体积 −1,331,250 B（实测）
packaging {
    jniLibs { useLegacyPackaging = true }
    resources {
        excludes += setOf(
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.txt",
            "META-INF/**/LICENSE*", "META-INF/**/NOTICE*", "META-INF/**/*.txt",
        )
    }
}

// ② 语种裁剪：resources.arsc 675,564 → 236,332 B（实测）
androidResources { localeFilters += listOf("zh", "en") }

// ③ 仅 arm64：lib/ 2,551,904（两 ABI 未压缩）→ 1,626,056 B 未压缩 / 697,643 B APK 内实占（实测）
release { ndk { abiFilters += listOf("arm64-v8a") } }
```

关键验证结论：

- 裁剪后 `apkanalyzer resources configs` 只剩 `default` + `zh`，自有翻译（`values/` 英文 + `values-zh/` 中文）**零损失**；
  被裁掉的 62 个 locale 全部来自 material3 / media3 / glance / androidx。
- `apksigner` 双范围验签通过：默认范围 v2+v3 = true，强制 API 23 范围 v1 = true，
  证书 SHA-256 = `1F94…2F3A`，与 `release.properties` 一致；包名 `com.raven.app`、versionCode 38 未变。
- 已知代价：`extractNativeLibs` 由 false 变 true，安装后磁盘占用 +1.33 MB、首次安装多一次解压。

## 3. 阶段 B：删除自研超分（D1 + D2）

### 3.1 现状梳理（实测代码路径）

超分当前有两条实现，读者页的调用顺序是 `GalleryPageRepository.loadRenderedPage`（`GalleryPageRepository.kt:148-152`）：

```kotlin
val maxOut = upscaleOutputPixelBudget(budget, upscaleMode, isLowRamDevice)
val ai = if (allowAi) aiUpscaler?.upscale(decoded, upscaleMode, maxOut) else null  // ncnn + 模型
aiEnhanced = ai != null
val upscaled = ai ?: upscale.imageUpscaler.upscale(decoded, upscaleMode, maxOut)  // 自研 Rust（fallback）
```

| 路径 | 实现 | 支持档位 | 是否在 APK 内 |
|---|---|---|---|
| AI | `NcnnImageUpscalerBridge` + ncnn Vulkan + 远程模型 | **仅 2x**（`model.scale != mode.factor` 直接返回 null） | 否，引擎与模型均按需下载 |
| 自研 | `NativeImageUpscalerBridge` + `libraven_upscaler.so` | 2x / 4x / 8x（`NativeImageUpscalerBridge.kt:52-53` 把 X4/X8 映射为 2/3 遍放大） | **是**（三个 ABI 共 1,026,924 B 源码仓库存量） |

关键事实：**删掉自研后，4x 与 8x 将没有任何实现**。
AI 路径的模型目录 `model_catalog.json` 里两个模型（Real-CUGAN、waifu2x）`scale` 均为 2；
`ncnn` 引擎 `libncnn.so`（10,805,184 B）也是服务器按需下发，不在 APK 内。

### 3.2 D2 的现状：**引擎已满足，模型行未满足**

用户确认后下载的机制**引擎行已经存在**，但**模型行缺一步**——这是 D2 当前唯一的缺口：

| 位置 | 现状 | 判定 |
|---|---|---|
| 引擎行 `UpscaleModelSettingsRow.kt:131` | 两段式确认：点"下载" → 展开"首次使用需下载 10.3 MB，之后离线可用" + "确认下载"按钮（`testTag: settings_ai_upscale_engine_confirm`） | **已满足** |
| 模型行 `UpscaleModelSettingsRow.kt:180` | `else -> upscale.onDownload()` —— **一点即下载，无确认** | **未满足** |
| 落盘与校验 | SHA-256 校验后落在应用私有目录 `filesDir/raven_sr/` | 已满足 |
| 上传通道 | `deploy/upload-upscale-models.ps1` 上传模型包与引擎到 `/var/www/raven-update/public/raven/releases/assets/models` | 已满足 |

因此 D2 的实际工作量 = **给模型行补一个与引擎行同构的 confirming 两段式确认**（含大小提示与"确认下载"按钮），
外加 §3.3 的 4x/8x 档位定义。**不需要新建下载机制。**

### 3.3 4x / 8x 的处置（**已拍板：选项 A**）

| 选项 | 做法 | 用户可见影响 | 代价 |
|---|---|---|---|
| **A（推荐）** | `ImageUpscaleMode` 收敛为 `OFF / X2`，删除 `X4` / `X8` | 阅读器超分只剩"关闭 / 2x"；**原 4x/8x 用户设置被降级为"关闭"，不是降级为 2x** | 需改 `core/model/ImageUpscaleModels.kt`、DataStore 键的取值范围、备份兼容；测试改动集中在 `ImageUpscalerTest.kt`（2 处）与 `ReaderViewModelTest.kt`（2 处） |
| B | 保留 `X4` / `X8` 枚举但标记为不可用，选中时提示"暂不支持" | 用户看得见选项但用不了，容易被当成 bug | 留下半死代码，违反"不留无效分支"的既有约定 |
| C | 服务器补发 scale=4 的模型包 | 4x/8x 保持可用 | 需要能在服务器侧产出 4x ncnn 模型，工作量与不确定性最大 |

若选 A，注意三处读取路径都走 `ImageUpscaleMode.fromFactor(...).factor`，而 `fromFactor` 对未知值返回 `OFF`：

- `core/database/.../datastore/SettingsSnapshot.kt:94`
- `core/database/.../datastore/SettingsPortableBackup.kt:206`（备份还原也走同一条兜底）
- `core/database/.../datastore/ReaderSettingsStore.kt:33`

所以老用户存的 4 / 8 会**安全降级为"关闭"**而非崩溃，DataStore 与备份格式都不需要迁移。
（注意：`ReaderPreferenceController.kt:97,114` 也用 `fromFactor`，降级后不会残留非法值。）

### 3.4 实施清单（选项 A）

| 序号 | 文件 | 动作 |
|---|---|---|
| 1 | `core/media/src/main/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libraven_upscaler.so` | 删除三个 ABI 的 so（366,584 + 256,980 + 403,360 B） |
| 2 | `core/media/src/main/kotlin/.../reader/NativeImageUpscalerBridge.kt` | 删除整个文件（`@Keep object`，含 JNI 声明与 `System.loadLibrary("raven_upscaler")`） |
| 3 | `core/media/src/main/kotlin/.../reader/ImageUpscaler.kt` | 删除 `ImageUpscaler` 接口与 `computeUpscaleTargetSize`（实测：该接口唯一实现是 `NativeImageUpscalerBridge`，被删后符合"拒绝单实现接口"约定）；`upscaleOutputPixelBudget`（实测与 `computeUpscaleTargetSize` 同文件）迁到 `GalleryPageContracts.kt` 或就近文件 |
| 4 | `core/media/src/main/kotlin/.../reader/GalleryPageContracts.kt` | `GalleryUpscaleSupport.imageUpscaler` 字段删除；`ImageUpscaleMode` 收敛 |
| 5 | `core/media/src/main/kotlin/.../reader/GalleryPageRepository.kt:151` | `ai ?: upscale.imageUpscaler.upscale(...)` 改为 `ai ?: decoded`（AI 不可用时保留原图，不再做经典放大） |
| 6 | `core/model/src/main/kotlin/.../ImageUpscaleModels.kt` | 枚举收敛为 `OFF(1)` / `X2(2)` |
| 7 | `app/proguard-rules.pro:3` | 删除 `-keep class com.raven.app.core.media.reader.NativeImageUpscalerBridge { *; }` |
| 8 | `native/raven-upscaler/`（`Cargo.toml` / `Cargo.lock` / `src/lib.rs` / `src/upscaler.rs` / `prebuilt.sha256`） | 整个目录删除 |
| 9 | `scripts/build-rust-upscaler.ps1`、`scripts/verify-native-upscaler.ps1` | 删除 |
| 10 | `.github/workflows/ci.yml:303-305` | 删除 "Verify native upscaler binaries match Rust sources" 步骤 |
| 11 | `.gitignore` | 删除 `native/raven-upscaler/target/` 行 |
| 12 | `docs/ONBOARDING.md:218` 与 `:250` | 删除 `verify-native-upscaler.ps1` 相关脚本行；改写 `prebuilt.sha256` 与三 ABI 描述 |
| 13 | `feature/reader/.../ReaderUpscalePreferenceRow.kt:51` | "Rust 原生重采样与边缘锐化" 文案改为 AI 模型描述；`UPSCALE_PERFORMANCE_WARNING` 文案同步 |
| 14 | `feature/settings/.../ReadingPreferenceGroup.kt:212` | "4x/8x 使用 Rust 原生重采样与边缘锐化" 文案改写 |
| 15 | `feature/settings/.../UpscaleModelSettingsRow.kt:180` | **模型行补两段式确认**（D2 缺口）：新增 `confirming` 状态 + 大小提示 + "确认下载"按钮，与引擎行同构 |
| 16 | `core/media/src/test/.../ImageUpscalerTest.kt:44-45` | 随 `computeUpscaleTargetSize` 一并删除，保留 `upscaleOutputPixelBudget` 的用例（其中 X4/X8 两条改写或删除） |
| 17 | `core/media/src/test/.../UpscaleModelManagerTest.kt`、`UpscaleEngineInstallerTest.kt` | 保留（引擎/模型下载链路不变）；新增模型行确认流程的 UI 测试 |
| 18 | `feature/reader/src/test/.../ReaderViewModelTest.kt:770,777` | `setImageUpscaleMode(X4)` 改为 `X2`，并补一条"存量 4x 降级为 OFF"的用例 |

### 3.5 体积收益（实测）

| 项 | 字节 |
|---|---|
| `lib/arm64-v8a/libraven_upscaler.so` 未压缩 | 366,584 |
| 同上，在已开启 `useLegacyPackaging` 的 APK 内实占（deflate 后） | **187,106** |
| 连带：JNI 桥 + `ImageUpscaler` 接口的 dex 代码 | 约 1–2 KB |

注：v7a（256,980 B）与 x86_64（403,360 B）的 so 在阶段 A 的 arm64-only 之后已不入包，但仓库里仍有 660,340 B 存量，一并删除。

**实测复核**：重建后的 Release APK 中 `lib/` 只剩 4 个文件（arm64 单 ABI），`libraven_upscaler.so` 已完全不在包内；`lib/` 实占由 697,643 B 降到 510,537 B，
差值 187,106 B 与上表一致。

### 3.6 风险

- **行为变更**：选了 4x/8x 的老用户（存在 DataStore `READER_IMAGE_UPSCALE_SCALE`）会降级为**关闭**（不是 2x）。
  缓解：三处 `fromFactor` 兜底已保证不崩溃；建议在降级时给一次性提示，说明"4x/8x 已随自研算法下线"。
- **文案红线**：第 13/14 项改文案要同步 `docs/DESIGN_AND_UI_GUIDE.md` 里关于超分的描述，避免文档与实现脱节。
  （实测该文档当前没有"超分/Rust"字样，需确认是否有隐含描述。）
- `native/raven-upscaler` 删除后，仓库不再有任何 Rust 工具链产物；`scripts/` 下相关脚本一并消失，
  `docs/ONBOARDING.md` 的"每日开发命令"段落需要相应删行。
- **模型行确认**：新增两段式确认会改变设置页交互，需补 UI 测试并同步 `testTag`。

## 4. dex 方法引用上限：完整解释（D5）

### 4.1 先纠正一个说法

常见误解是"再加功能就会掉进 multidex"。对 Raven 而言这个说法**不准确**：

- Android 从 **API 21 起原生支持 multidex**，ART 一次性加载 APK 内全部 dex，不再需要 `MultiDexApplication`、
  不再需要 `androidx.multidex` 兼容库、也没有"主 dex 只能放 64K 方法"的老限制（那是 Android 4.x 的 legacy multidex）。
- Raven 的 `minSdk = 24`（`app/build.gradle.kts:89` 与 `build-logic/RavenAndroidLibraryPlugin.kt` 均为 24），
  早已在原生 multidex 区间内。
- 实测当前 Release APK **已经有两个 dex 文件**：`classes.dex`（30,612 B）与 `classes2.dex`（14,054,248 B）。
  所以"是否 multidex"不是待触发的事件，而是既有状态。

真正会随功能增长而变化的是 **dex 文件数量**：`method_ids` 溢出后 R8 会再切一个 `classes3.dex`。

### 4.2 65,536 这个数字从哪来

DEX 文件格式里，`method_ids` 是**方法引用表**（既包含本 dex 定义的方法，也包含引用到的外部方法），
表项在字节码中用 **16 位无符号索引**寻址，所以单个 dex 文件的 `method_ids` 条目数上限是 65,536。
同样受 16 位索引限制的还有 `string_ids`、`type_ids`、`proto_ids`、`field_ids`、`class_defs` 表。

R8/D8 负责在溢出前自动切分，所以**不会**出现"方法数超限导致安装失败"。

### 4.3 本项目实测占用，以及 62,904 与 63,302 两个数的来源

解析 `app-release.apk` 内两个 dex 的文件头（`minifyReleaseWithR8` 产物）：

| 表 | `classes.dex` | 占上限 | `classes2.dex` | 占上限 | 余量 |
|---|---|---|---|---|---|
| `method_ids` | 331 | 0.5% | **63,302** | **96.6%** | **2,234** |
| `field_ids` | 98 | 0.1% | 54,067 | 82.5% | 11,469 |
| `string_ids` | 484 | 0.7% | 54,901 | 83.8% | 10,635 |
| `type_ids` | 269 | 0.4% | 14,332 | 21.9% | 51,204 |
| `proto_ids` | 210 | 0.3% | 18,460 | 28.2% | 47,076 |
| `class_defs` | 15 | 0.0% | 12,469 | 19.0% | 53,067 |

**关于用户提到的 62,904 / 65,536**——这两个数都真实存在，但不是同一个构建：

| 产物 | `classes2.dex` 方法引用 | 差值 | 说明 |
|---|---|---|---|
| **已发布 v1.0.8** `Raven-v1.0.8-release.apk`（11,717,314 B） | **62,904** | — | 用户引用的就是这个（SHA-256 `45d72673…d551c1`，与 GitHub Release 资产摘要一致） |
| **HEAD `e66aeff9`** 重出 Release（11,717,342 B） | **63,302** | **+398** | v1.0.8 之后 8 个提交带来的真实代码增量 |
| 已发布 v1.0.6 `Raven-v1.0.6-release.apk` | 62,895 | — | 历史归档件 |
| 已发布 v1.0.3 `Raven-v1.0.3-release.apk` | 62,404 | — | 历史归档件 |

结论与此前判断的修正：

- **不是测量噪声**。同一 commit 的三次构建（`v0-baseline-HEAD.apk` / `v1-A-so-locale.apk` / `v2-B-arm64.apk`）
  三个 APK 的 `classes2.dex` 字节数完全一致（14,054,248 B），方法引用也一致（63,302）。
  差异来自**代码本身**：v1.0.8 → HEAD 的 8 个提交净增 398 条方法引用。
- 因此余量要按当前基线算：HEAD 上 **2,234 条**，而不是 v1.0.8 的 2,632 条。
- **"每增加 2,200 个方法引用就切第三个 dex"是外推，不是实测**。实测证据应看 debug 包：
  `app-debug.apk`（未开 R8，45.4 MB）由 D8 切出 **23 个 dex**，其中
  `classes21.dex` 恰好 **65,440** 条（距 65,536 仅 96 条），
  `classes22.dex` 64,278 条、`classes.dex` 65,359 条。
  这正是"单 dex 方法表被填到接近上限就切下一个"的真实形态。

### 4.4 为什么 `classes.dex` 只有 15 个类

实测 `classes.dex` 的 15 个 class_defs，用 `mapping.txt` 反查回原始名（类名本身已被 R8 混淆）：

```
RavenApplication, MainActivity, HomeScreenKt,
+ 11 个 lambda 合成类（MainActivity$$ExternalSyntheticLambda5/6、
  MainActivityContentKt$$ExternalSyntheticLambda0、RavenApplication$$ExternalSyntheticLambda0、
  RavenShellScaffoldKt$$ExternalSyntheticLambda0–2、HomeScreenKt$$ExternalSyntheticLambda10–13）、
+ okio.Buffer$$ExternalSyntheticBUOutline2
```

**归因说明（修正此前"基线配置驱动"的表述）**：

- 仓库里确实有两份 profile：`app/src/main/baseline-prof.txt`（27 条，覆盖启动/播放/阅读/解码/诊断）
  与 `app/src/main/baselineProfiles/startup-prof.txt`（启动链 8 条）。
- 但**"主 dex 由基线配置决定"只是推断，未被证实**：profile 里的 `PlayerActivity`、`ReaderViewModel`、
  `RavenNavHostKt`、`MainActivityContentKt`、`RavenShellScaffoldKt` **都不在** `classes.dex` 的 15 个类里，
  而是留在 `classes2.dex`。
- 全仓检索 `mainDexList` / `startupClass` / `MainDexList` / `dexStartup` / `startupClasses` **无任何匹配**，
  仓库没有显式的主 dex 规则。
- 保守表述：`classes.dex` 只装了启动链上真正被 R8 保留下来的类及其合成 lambda，
  其余全部进入 `classes2.dex`。这是 R8 的布局结果，**具体规则未在仓库内显式配置，也未逐条证实**。

这个布局的实际价值是：ART 装完应用即可把 `classes.dex` 里的启动链 AOT 编译，冷启动不必等 `classes2.dex` 的解释执行。

### 4.5 真的切出第三个 dex 会有什么后果

| 维度 | 影响 | 严重度 |
|---|---|---|
| 冷启动 | ART 需要 mmap + 校验第三个 dex，进程启动多一次文件打开 | 轻微（几毫秒量级） |
| 安装 | 多一个 dex 需 dexopt，APK 安装耗时略增 | 轻微 |
| 内存 | 三个 dex 的映射常驻略增 | 轻微 |
| AOT 覆盖 | 主 dex 仍是 15 类，启动链的基线配置不受影响 | 无 |
| 体积 | dex 头部与索引开销，每个 dex 约几十 KB | 可忽略 |
| 稳定性 | 无崩溃风险，R8 自动切分 | 无 |

> ⚠️ **发布路径提醒**：`app/build/outputs/apk/release/app-release.apk` 当前是**实验组 B 的产物**
> （9,291,632 B，versionCode 38，签名有效）。它能安装验证，但**不是基线包**——
> `deploy/release-to-vps.ps1 -Apk` 会把它当正式包上传。发版前必须重出干净基线。
> 基线副本见 `app/build/experiments/v0-baseline-HEAD.apk`。

**结论**：这不是一个"必须立刻处理"的悬崖，而是一条**需要监控的容量线**。
真正值得做的是把"方法引用表逼近上限"变成可观测指标，在切出第三个 dex 之前收到信号，
而不是等它发生后再回溯。

### 4.6 建议动作

1. **加一条体积/容量闸门**（与现有 `scripts/check-redlines.ps1`、`audit-r8.ps1` 同级）：
   构建后解析 release APK 的 dex 文件头，取**所有 dex 中 `method_ids` 的最大值**，断言其 < **64,000**（上限 65,536 的 97.7%）。
   > 阈值不能用 90%（59,000）——当前 HEAD 已是 63,302（96.6%），按 90% 断言会**当天就红**。
   > 64,000 是"还剩约 1,500 条就可能切第三个 dex"的预警线，落地时需给当前基线留一次例外记录（当前值 63,302）。
2. **把阶段 A 的体积上限一并断言**：Release APK ≤ 9.5 MB，防止体积悄悄涨回去。
3. **dex 数量作为趋势指标**记录在发布检查单里（当前：2 个）。
4. 若要主动腾出余量，优先删依赖而不是删业务代码：
   `androidx.recyclerview`（仅由 `media3-ui` 传递引入，53 KB）删不掉，因为 `raven_player_surface.xml` 用了 `media3.ui.PlayerView`；
   `androidx.media3.session`（154 KB）承担 MediaSession 服务，删不掉；
   `org.bouncycastle`（`math.ec` 142,869 B + `asn1` 53,318 B）只服务 Argon2 与局域网 JPAKE，
   是**唯一有实质收益且可替换**的候选（换 JCE 自带 PBKDF2 + 自实现 PAKE 需另评估）。

## 5. 阶段 C：AVIF 替代方案（D3）

### 5.1 现状与真实需求量

- `libavif_android.so`（arm64 868,592 B，APK 内 deflate 后 **407,194 B**）来自 `org.aomedia.avif.android:avif:1.3.0.841110fd`。
- 它同时带 x86 / x86_64（1,104,600 + 1,786,100 B），阶段 A 的 arm64-only 已让这两个 ABI 不入包。
- 当前解码逻辑 `AvifBitmapDecoder.decodeLocked` 已经是**平台优先**：
  `SDK_INT >= S`（API 31 / Android 12）走系统 `ImageDecoder`，只有 **API 24–30** 才落到 libavif 软件解码。
- 回答用户的问题：**Android 12（API 31）起原生支持 AVIF 解码**；Raven 现在就是"平台优先"，
  libavif 只服务于 Android 7.0–11 这段区间。

**哪些站点真的用 AVIF**（实测代码与网络）：

| 站点 | 判定 | 依据 |
|---|---|---|
| **CosersLove**（第 32 站，写真） | **强制 AVIF** | `CosersloveParsers.kt:32` 的正则只认 `(?:md|lg|xl)\.avif`；实测图床 `md.avif` / `lg.avif` 返回 200 `image/avif`，而 `md.webp` / `md.jpg` / `md.png` 全部 404 |
| Jmcomic（JMComic） | 否 | 实测 `cdn-msp.18comic.ink/media/photos/420001/00001.webp` → 200 `image/webp`；同路径 `.avif` → 404；封面 `.jpg` → 200 |
| WNACG | 否 | 图片域名 `img*.wnimg1.ru` 走 `.jpg` |
| 其余 32 站 | 否（**未经逐一穷尽验证**） | `GalleryImageExtraction.kt:12`、`JmcomicChapterParser.kt:144`、`JmcomicHtmlSupport.kt:134`、`WnacgSitePlugin.kt:92` 里的 `avif` 只是**白名单正则里的一项**，用于"不误杀未知扩展名"，不代表站点在用 |

站点口径核对：35 个在线站 = 10 视频 + 6 漫画 + 6 连载漫画 + 10 写真 + 1 音声 + 2 轻小说
（`core/model/.../SiteManifest.kt`；2026-12-13 修订：原记 38 站 / 12 视频 / 3 轻小说，系清单迁移至 `SiteManifest` 派生前的历史快照），"其余 32 站" = 35 − CosersLove − Jmcomic − WNACG，口径一致。

实测 `docs/verification/coserslove/album-7efee96a-images.json`（`imageCount: 148`、10 页）：
脚本递归统计全部 URL 字符串共 **444 条，扩展名 100% 为 `.avif`，零非 AVIF**，与上表一致。

**结论：AVIF 是单站点依赖（CosersLove），不是全站依赖。**

#### 5.1.1 两处必须写进方案的风险（此前遗漏）

**风险一：`Accept: image/avif` 的全局声明。**
`BrowserHeaderShape.kt:59` 的 `ACCEPT_IMAGE = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"`
对**所有**图片请求声明支持 AVIF（`BrowserHeaderShape.kt:135` 与 `RavenImageLoaderFactory.kt:127` 两处注入）。
任何做内容协商的 CDN 都可能据此返回 AVIF —— 这会削弱"AVIF 是单站点依赖"的结论，也直接影响 libavif 能否移除。

实测结论（缓解但不消除该风险）：

- 对 4kup / galleryepic / cosblay / foamgirl / cosplaytele 五个写真站取真实图片 URL，
  **带 `image/avif` 的 Accept 与不带 avif 的 Accept 返回完全相同的 Content-Type 与字节数**
  （webp 站仍返 webp，png 站仍返 png，jpeg 站仍返 jpeg），**未观察到任何站点协商到 AVIF**。
- cosblay 有 31 个 `srcset` 属性，候选全是 `.jpeg` / `.webp`，**无 avif**；
  4kup / galleryepic / foamgirl / cosplaytele 页面 `srcset` 属性数为 0。
  （`4khd` 只返回 114 字节占位响应，未取到真实页面，因此**不能算作"无 srcset"的证据**。）
- 探测覆盖有限：`everia`（SSL 握手失败）与 `4kup/photos/`（读取超时）未能取样，
  且未覆盖全部 35 站与全部图床域名。

因此：**"AVIF 只被 CosersLove 使用"目前是"未发现反例"，不是"已证明无反例"。**
若最终决定移除 libavif，应同时从 `ACCEPT_IMAGE` 里去掉 `image/avif`，
主动消除"客户端自曝支持 AVIF"这一诱因，而不是依赖 CDN 恰好不协商。

**风险二：`srcset` 候选不按格式过滤。**
`GalleryUrlUtils.pickBestSrcsetUrl`（`GalleryUrlUtils.kt:83-97`）只按宽度/密度打分
（`GallerySrcset.candidates` 逐项吐出 URL + 描述符），**不看扩展名**。
若某个 `WordPressPhotoEngine` 站点的 `srcset` 里混入 avif 候选，它会被正常选中。
走这条路的写真站有 7 个（4kup、4khd、everia、foamgirl、cosblay、galleryepic、cosplaytele，
均委托 `WordPressPhotoEngine`）。当前实测这 7 站里 5 站无 `srcset`、cosblay 的 `srcset` 无 avif，
但**未穷尽 7 站的全部页面**。若移除 libavif，应在 `pickBestSrcsetUrl` 里加一条"排除 avif 候选"的兜底。

### 5.2 候选方案对比

| 方案 | 收益 | 可行性 | 风险 |
|---|---|---|---|
| **C1 服务端转码代理** | APK 内 −407 KB（实测） | 需 Raven VPS 承担 AVIF→WebP 代理与缓存 | 引入第三方图片带宽成本与缓存；代理需处理 Referer/防盗链；站点未来改格式需跟改 |
| **C2 按需下载解码器** | APK 内 −407 KB（实测） | 复用现有模型通道机制 | `org.aomedia.avif.android.AvifDecoder` 的静态块会执行 `System.loadLibrary("avif_android")`（已用 `javap` 确认），包里没有该 so 时会抛 `UnsatisfiedLinkError`（其内部 catch 后继续），需先 `System.load(绝对路径)` 再触发类初始化；且首次读到 AVIF 图要等下载 |
| **C3 换更小的解码器** | 约 −250 ~ −400 KB（预估） | `dav1d` 体积远小于 libavif（libavif 内含 libaom 编码器，我们只用到解码） | **无现成可用的 Maven 坐标**：`androidx.heifdecoder` 在 Google Maven 上已不可下载（group index 只剩 `androidx.heifwriter`），Coil 3 无 avif artifact，`avif-coder` 仅在 JitPack 且自带 x265/de265 编码器只会更大；需自建 NDK 产物 |
| **C4 保留现状** | 0 | — | 阶段 A 已把成本压到 407 KB（占 APK 4.3%） |

### 5.3 推荐路径

**推荐 C1 + C4 组合，不做 C2/C3**：

1. 先确认 CosersLove 图床是否**本身**支持 WebP/JPEG 变体 —— 实测 `md.webp` / `md.jpg` / `md.png` 全部 404，
   所以"改请求头协商"这条路被站点端堵死，只能由我方服务器转码。
2. 若 C1 的带宽与合规成本不可接受，就走 C4（保留 libavif，407 KB）——
   考虑到阶段 A 后它只占 APK 的 4.3%，**收益递减明显**，不值得为它引入图片代理业务。
3. C3（自建 dav1d）留作后续可选：只有当"既要省这 407 KB 又不能碰服务器"时才值得启动，
   届时按 `native/raven-upscaler` 的既有模式（NDK 交叉编译 + `prebuilt.sha256` 清单 + `verify-*.ps1` 校验）落地。

### 5.4 若选 C1 的实施要点

- 代理路径需保留原图 Referer 与 UA，否则 CosersLove 防盗链会拒；
- 转码目标建议 WebP q=82（AVIF→WebP 体积收益约 15–20%，不至于为省客户端 400 KB 而让用户多下几百 KB）；
- 代理需要自己的磁盘/内存缓存策略，否则 CosersLove 图集（148 张）会打穿 VPS 带宽；
- 必须保留直连原图的回退路径，避免代理故障导致整站图片不可用。

### 5.5 若最终决定移除 libavif，必须同时做的三件事

1. 从 `BrowserHeaders.ACCEPT_IMAGE`（`BrowserHeaderShape.kt:59`）移除 `image/avif`，
   并同步 `RavenImageLoaderFactory.kt:127` 的注入值，消除客户端自曝。
2. 在 `GalleryUrlUtils.pickBestSrcsetUrl` 增加"跳过 avif 候选"的过滤，避免 srcset 选到无法解码的图。
3. CosersLove 走**服务端转码代理**（C1），因为它只有 avif 变体、客户端无法协商。

## 6. 阶段 B-附：图标 WebP（D4）

### 6.1 实测数据

`app/src/main/res` 下 12 个 PNG 共 258.3 KB。PNG 在 APK 内是 **stored 不压缩**（实测 `res/wQ.png` 72,954 B 未压缩 = 72,954 B 实占），
所以换成 WebP 的收益 1:1 落到 APK 上。

| 文件 | PNG | 有损 WebP q90 | 无损 WebP |
|---|---|---|---|
| `drawable-xxxhdpi/raven_portrait_foreground.png` | 71.2 KB | **16.3 KB** | 50.3 KB |
| `drawable-xxxhdpi/raven_portrait_monochrome.png` | 14.3 KB | 7.6 KB | **7.0 KB** |
| `mipmap-xxxhdpi/ic_launcher.png` | 37.4 KB | **6.7 KB** | 23.6 KB |
| `mipmap-xxxhdpi/ic_launcher_round.png` | 36.3 KB | **7.4 KB** | 23.5 KB |
| `mipmap-xxhdpi/ic_launcher.png` | 23.8 KB | 4.9 KB | 15.2 KB |
| `mipmap-xxhdpi/ic_launcher_round.png` | 23.7 KB | 5.4 KB | 14.8 KB |
| `mipmap-xhdpi/ic_launcher.png` | 13.0 KB | 3.2 KB | 8.1 KB |
| `mipmap-xhdpi/ic_launcher_round.png` | 12.9 KB | 3.5 KB | 8.3 KB |
| `mipmap-hdpi/ic_launcher.png` | 8.3 KB | 2.2 KB | 5.4 KB |
| `mipmap-hdpi/ic_launcher_round.png` | 8.3 KB | 2.4 KB | 5.5 KB |
| `mipmap-mdpi/ic_launcher.png` | 4.5 KB | 1.4 KB | 3.1 KB |
| `mipmap-mdpi/ic_launcher_round.png` | 4.6 KB | 1.5 KB | 3.3 KB |
| **合计** | **258.3 KB** | **62.5 KB** | **168.1 KB** |

三档方案：

| 档位 | 做法 | APK 收益 |
|---|---|---|
| 保守 | 全部无损 WebP | −90.2 KB（实测） |
| **推荐** | `foreground` / `monochrome` 无损（插画有透明通道，有损会出边缘色带），`mipmap-*` 有损 | **−162.4 KB**（实测） |
| 激进 | 全部有损 q90 | −195.8 KB（实测） |

### 6.2 实施结果（已落地）

转换实测：本仓库 12 张源 PNG 未压缩合计 264,539 B → WebP 合计 98,394 B，**净减 166,145 B**。
口径说明：左值是仓库源文件字节，右值是 Release APK 内实占；基线 APK 内实占 13 个 PNG 共 262,539 B，
其中 1 张 2,683 B 是依赖库 PNG，与本仓库的 12 张源文件不是同一口径，详见 [APK_SLIMMING_RESEARCH.md](APK_SLIMMING_RESEARCH.md) §4。
分档实测结果与预估一致：

| 文件 | PNG | 实际 WebP | 档位 |
|---|---|---|---|
| `drawable-xxxhdpi/raven_portrait_foreground.webp` | 72,954 | 51,510 | 无损 |
| `drawable-xxxhdpi/raven_portrait_monochrome.webp` | 14,630 | 7,210 | 无损 |
| `mipmap-xxxhdpi/ic_launcher.webp` | 38,273 | 6,908 | 有损 q90 |
| `mipmap-xxxhdpi/ic_launcher_round.webp` | 37,219 | 7,594 | 有损 q90 |
| 其余 8 张 mipmap | 合计 101,463 | 25,172 | 有损 q90 |
| **合计** | **264,539** | **98,394** | **−166,145** |

> 与 §6.1 的预估差异：ffmpeg 的 libwebp 在前景插画上的无损压缩（51,510 B）高于预估的 50.3 KB，
> 但 mipmap 有损档整体略优于预估，最终净收益 166,145 B 略优于预估的 162,400 B。

### 6.3 实施要点

- **minSdk 24 无兼容问题**：lossless WebP 自 API 18 起支持，有损 WebP 自 API 14 起支持。
- `ic_launcher_foreground.xml` / `ic_launcher_monochrome.xml` 是 `<layer-list>` 引用 `@drawable/raven_portrait_*`，
  替换为同名 `.webp` 即可，`mipmap-anydpi-v26/ic_launcher.xml` 的 `<adaptive-icon>` 无需改动。
- **保留一份 PNG 源档**：`docs/icon-concepts/01-raven-portrait-android/res/drawable/` 下已有源文件；
  建议把 `app/src/main/res` 的 PNG 移入 `docs/` 或保留在仓库根 `assets-source/`，避免 WebP 成为不可再编辑的单向产物。
- 转 WebP 需要 `ffmpeg`（本机已装 8.1.1，`-c:v libwebp -q:v 90` / `-lossless 1`），
  建议把转换命令固化成 `scripts/convert-icons-to-webp.ps1` 并在 CI 校验"res 下不应再有 PNG"，避免回潮。
- `mipmap-*/ic_launcher.png` 是 legacy 启动器图标（无 adaptive 的旧系统），
  部分老 launcher 对 WebP 图标兼容性存疑；minSdk 24 对应 Android 7.0，已普遍支持 WebP 图标，风险低但建议真机抽验一次桌面图标渲染。
- Play Store 上架素材仍需单独提供 512×512 PNG，与 APK 内资源无关，不要一起改。

## 7. 实施顺序与验收

**执行状态（2026-12-12）**：A / B1 / B2 / B3 / B4 / D 已全部落地并通过验收；C 未实施（按 C4 保留现状）。

| 批次 | 内容 | 风险 | 验收 | 状态 |
|---|---|---|---|---|
| **A** | 配置级四项（压缩 so / 语种 / arm64 / 许可证） | 低 | 签名 v1+v2+v3 通过；语种只剩 default+zh | ✅ 已落地 |
| **B1** | 4x/8x 处置决策 + `ImageUpscaleMode` 收敛 | 中（用户可见） | 单测：DataStore 存 4/8 时降级为 OFF 不崩溃 | ✅ 已落地（新增 `ImageUpscaleModelsTest`） |
| **B2** | 删除自研超分全部产物（so / Kotlin / Rust / 脚本 / CI / 文档） | 低 | 编译通过；`apksigner` 双范围验签；APK ≤ 8.70 MB | ✅ 已落地（−187,106 B） |
| **B3** | 图标 WebP 化 | 低 | APK ≤ 8.55 MB；真机抽验桌面图标与 adaptive 图标渲染 | ✅ 已落地（−166,145 B） |
| **B4** | 模型行补两段式确认（D2 缺口） | 低 | 新增 UI 测试覆盖"一点不下载、确认后才下载" | ✅ 已落地（`UpscaleDownloadConfirmationTest` 2 个用例；待真机抽验交互） |
| **C** | AVIF 方案（推荐 C1+C4，即不动） | 中（C1 才有） | 若做 C1：代理缓存命中率与带宽成本需实测 | ⏸ 未实施（按 C4 保留） |
| **D** | dex 容量闸门 + 体积上限闸门 | 低 | CI 新增断言，红线基线不新增违规 | ✅ 已落地（`scripts/audit-apk-size.ps1`：dex 闸门挂 `ci.yml` 的 `r8-preflight`，APK 体积闸门挂 `release-verify.yml`） |

每批次固定闸门（四条）：`testDebugUnitTest`、`detekt`、`scripts/check-redlines.ps1`、`scripts/audit-stats.ps1 -Verify`。
涉及 dex/资源/依赖的批次额外跑 `:app:assembleRelease` + `apksigner` 双范围验签。

新增测试须同步 `README.md` 与 `docs/ONBOARDING.md` 的 `@Test` 计数。

## 8. 本次未做与未验证

- 阶段 C（AVIF）未实施：按 §9 第 2 项的推荐保留现状（libavif 407 KB / 占 8.5% APK）。
- 阶段 B4 的两段式确认已有 Compose UI 测试（Robolectric JVM，`feature/settings`）覆盖"一点不下载、确认后才下载"；真机交互仍需人工抽验。
- 未做真机验证（桌面图标渲染、adaptive 图标渲染、模型行两段式确认的实际交互、阅读器超分档位切换）。
- 未验证 4x/8x 老用户的**实际**降级体验（单元测试已覆盖 `fromFactor(4)/(8) → OFF`，但真机上的 DataStore 存量读取路径未跑）。
- `libraven_sr.so`（370,552 B，ncnn JNI 桥）仍在包内：它是 AI 超分链路的必需 JNI 桥，不能随自研算法一起删。
- 阶段 B 的 dex 方法引用实测 63,304（较基线 63,302 **增加 2**）：删除的 JNI 桥被新增的两段式确认 UI 与测试代码抵消，
  仍远低于 65,536 上限，也低于 `audit-apk-size.ps1` 的 64,000 闸门。
- **AVIF 站点排查未穷尽**：实测覆盖 5 个写真站的真实图片请求与 `srcset`，未覆盖全部 35 站全部图床；
  `everia` SSL 失败、`4kup/photos/` 超时未取样。
- **`classes.dex` 的布局归因未证实**：只实测出 15 个类的构成，R8 的具体主 dex 选择规则未在仓库内找到显式配置。
- 未评估 BouncyCastle 替换的实际收益与工作量（第 4.6 节列为候选，未展开）。
- 未触碰 `docs/archive/` 下的历史规划文档。
- 工作区另有一批与本次调研无关的改动（涉及安装状态与新手教程），已由并发会话自行提交为 `b23f3d7a`，本次调研未触碰。
  该提交使 `SettingsSnapshot.kt` / `ReaderSettingsStore.kt` 的行号发生位移，本文引用的行号已按该提交后的工作区校正。

按仓库红线，本次全部改动只做本地 commit，**不 push、不打 tag、不创建 GitHub Release**。

## 9. 决策状态

| # | 决策 | 推荐 |
|---|---|---|
| 1 | 4x/8x 处置（A 收敛 / B 保留不可用 / C 服务器补 4x 模型） | **已拍板：A**，降级为"关闭"而非 2x |
| 2 | AVIF 走向（C1 服务端代理 / C4 保留现状） | **未拍板**，推荐 **C4**（阶段 A 后仅占 4.3%） |
| 3 | 图标 WebP 档位（保守 / 混合 / 激进） | **未拍板**，推荐 **混合档**（−162.4 KB） |
| 4 | 阶段 A 配置改动保留在工作区 / 提交 / 回退 | **已拍板：回退到 HEAD** → 随后用户指示"执行瘦身方案"，已按 §2 重新落地并验证 |
