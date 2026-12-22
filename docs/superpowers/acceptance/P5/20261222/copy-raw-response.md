# P5 拷贝双站 `raw_response_to_complete_result`（2026-12-22，桌面 JNI）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P5：
> 「先在旧 Kotlin 提取器禁用时运行 `raw_response_to_complete_result`」。本文件记录 P5 的第一刀：
> 拷贝双站（`mangacopy`/`relamanhua`，`copynovel`）的原始响应→完整结果契约测试。
> **P5 其余部分未完成**，见第 4 节。

## 1. 交付物

| 文件 | 用例数 | 覆盖 |
|---|---:|---|
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/MangacopyRawResponseToCompleteResultTest.kt` | 10 | 首页五架（329/330）、列表游标与总数（398）、无游标搜索（398）、章节页去重/偏移（377）、章节图序置换（302）、详情元数据/描述/分类（381）、403/210 类型化错误、畸形与未知结构不伪造空页、真实空页 |
| `sites/novel/src/test/kotlin/com/raven/app/sites/novel/CopynovelRawResponseToCompleteResultTest.kt` | 7 | 目录响应→完整 `FeedPage`（361）、空目录页、非成功与畸形输入、分卷详情（322，`txt_addr` 不下发原生）、书籍详情+分卷（379）、目录请求规划（326）、插件级题材目录（362） |
| `sites/comic/src/test/kotlin/com/raven/app/sites/comic/MangacopyNativePluginFlowTest.kt` | 3 | 插件级 armed 流程：首页五架（329）+ 作者搜索（382/398）+ 详情/章节图序（381/302）+ 请求方法与参数断言；列表路由与游标续页（380/335/398）；210 挑战与 401 登录过期的类型化错误 |
| `sites/novel/src/test/kotlin/com/raven/app/sites/novel/CopynovelNativePluginFlowTest.kt` | 3 | 插件级 armed 流程：首页（361）+ 搜索（326/361）+ 书籍详情（379）+ 分卷章节分组（322/300）+ 401 登录过期类型化错误 |

## 2. 禁用旧 Kotlin 提取器的做法

测试体内统一用 `RustContract.setLegacyForbidden(true)`（`finally` 复位）：

- 旧路径（原生返回空帧后 Kotlin 自行解析）会被 `RustParsers.noteLegacyExecution` 直接抛 `IllegalStateException`；
- 因此「原生未覆盖却静默回退 Kotlin」在启用该模式的用例里＝失败，而不是被对比测试掩盖；
- 负例（非成功码 403/210、畸形 HTML/JSON）分两类断言：
  - 有类型化失败的（403/210）走原生帧内 `checkStatus`，测试断言 `SiteException.Forbidden`（`isChallenge` 分辨 403/210）；
  - 无成功帧的畸形输入断言原生返回 `null`（不伪造空列表），且不与 armed 模式混用（armed 下 `null` 也会被算作违例并抛出）。

> 说明：armed 模式是**运行期证伪**（证明原生路径被真实执行），并不等于已删除 Kotlin 回退代码；
> 回退代码的删除在 P9 清理阶段。

## 3. 验证命令与结果（2026-12-22 本机桌面）

```powershell
# 原生回归（加载宿主 dll，计 265 / 81 项）
.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :sites:comic:nativeRegression :sites:novel:nativeRegression --no-daemon

# 夹具覆盖
pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict
```

| 检查 | 结果 |
|---|---|
| `:sites:comic:nativeRegression` | `ran=265 skipped=0 ignored=0 failed=0` |
| `:sites:novel:nativeRegression` | `ran=81 skipped=0 ignored=0 failed=0` |
| 新增契约测试（原生加载时） | comic 10 + 3 = 13 项、novel 7 + 3 = 10 项，`skipped=0` |
| 纯 JVM `:sites:comic:test :sites:novel:test`（无原生库） | BUILD SUCCESSFUL；原生用例按 `assumeTrue` 跳过，负例在无原生库下按 `RustParsers.available` 分支断言 `null` |
| `check-site-coverage.ps1 -Fixtures -Strict` | `covered=19/19 previous=35`，`allMissing` 184→196（新增负例的预期 miss） |

夹具覆盖里 `missing` 增量来自负例（403/210/畸形/空结构/非对象行）：原生对这些输入返回空帧是**期望行为**，
不计为漏迁；但 `check-site-coverage.ps1` 在非夹具模式的 `-Strict` 下会把 `missing` 视为欠覆盖，届时需按负例分组看待。

## 4. 仍未完成（P5 剩余）

1. **Kotlin 仍在预切/补字段**：`CopyHotParsers.nativeSummaries`（376，Kotlin 逐行打包）、`nativeMetadata`（381，Kotlin 打包）、
   `orderChapterImages`（302，Kotlin 打包）、`nativeChapterPage`（377，Kotlin 打包）与
   `CopynovelModels.groupVolumeEntries`/`selectChapter`（300/334，Kotlin 打包）仍由 Kotlin 从 `JsonObject` 逐字段编码成 packet；
   已是 Rust 直读原始 JSON 的：`nativeHome`/`nativeFeed`（329/330/328/398）、`rustBooks`（361/362）、
   `CopynovelParsers.readBook`（379，Kotlin 只做 `toString`）、`parseVolumeDetail`（322，Kotlin 只过滤 `txt_addr`）。
2. **能力表未填**：`docs/superpowers/plans/2026-12-21-raven-rust-capabilities.csv` 的 mangacopy/copynovel 行仍为
   「待采集/未测/待提供」；本次测试未含真机、未采集基线行为。
3. **未覆盖能力**：账号写入（`request`/`login` 流程）、评论（`CopyCommentBook` 的 362/393 以外）、链接解析、限流、
   旧缓存、封面与图片处理、媒体钩子；`relamanhua` 只覆盖了首页/列表/章节页直调；插件级流程未覆盖 `relamanhua` 与
   `copynovel` 阅读正文（章节 TXT 解码与 301 段落过滤）。
**已覆盖（本轮补）**：插件级 armed 流程（`MangacopyNativePluginFlowTest`、`CopynovelNativePluginFlowTest`）——
首页/列表分页游标/作者搜索/详情/章节图序/书籍详情/分卷分组，请求方法、路径与查询参数已断言。

4. **真机**：平板离线（`adb connect 192.168.0.104:43593` 超时），真机业务链与回退次数未测。
5. **退役站兼容**：`coserslove`/`cospie` 的 `RETIRED_HOSTS` 断言等属 P5 另一条，不在本次范围。
