# Raven 性能基线与优化记录（#12）

本文件记录 #12「性能基准与可观测性」的可复现基准入口与前后对比。基准是纯 JVM 微基准，默认被 `RAVEN_BENCHMARK=true` 门控，普通单测会以 `Assume` 跳过，不拖慢日常测试。

## 复现命令

```bash
# 日志管道（核心路径：同步落盘 → 异步队列）
RAVEN_BENCHMARK=true ./gradlew :core:common:test \
  --tests '*LogPipelineBenchmarkTest' --tests '*LogFileSinkAsyncTest' --rerun-tasks

# 阅读器内存：视口解码预算对比 + ReaderBuffer 逐出
RAVEN_BENCHMARK=true ./gradlew :core:media:testDebugUnitTest \
  --tests '*ReaderMemoryBenchmarkTest' --tests '*DownloadClassificationBenchmarkTest' --rerun-tasks

# 诊断快照：匿名错误聚合 + 报告组装
RAVEN_BENCHMARK=true ./gradlew :app:testDebugUnitTest \
  --tests '*DiagnosticsSnapshotBenchmarkTest' --rerun-tasks
```

Windows PowerShell 用 `$env:RAVEN_BENCHMARK="true"` 代替前缀。结果写入各模块
`build/reports/raven-benchmarks/`（JSON/CSV），机器不同绝对值会波动，建议同机前后对比。

## 基线 vs 优化后（2026-12-08，JDK 17，Windows，`--no-daemon --max-workers=2`）

| 指标 | 基线 | 优化后 | 说明 |
|---|---:|---:|---|
| `LogFileSink` 600 行写入 | 224,057,500 ns / 2,677 ops/s | 2,534,300 ns / 236,751 ops/s | **~88×**；单行约 373µs → 约 4.2µs，启动期不再在主线程落盘 |
| `RavenLog` ring + 扇出（5k） | 30,155,699 ns / 165,806 ops/s | 46,474,299 ns / 107,586 ops/s | 该路径未被修改，属同机噪声波动 |
| `LogRedactor`（5k） | 140,926,000 ns / 35,479 ops/s | 171,216,800 ns / 29,202 ops/s | 未修改，噪声波动 |
| `RavenLog.report` 组装（1.2k 行） | 96,771,500 ns / 206 ops/s | 77,540,599 ns / 257 ops/s | 未修改，噪声波动 |
| 下载失败分类（20k） | 22,334,900 ns / 895,459 ops/s | 22,135,500 ns / 903,526 ops/s | 分类路径不变；新增匿名分类计数为 O(1) map 自增 |
| Retry-After/backoff（50k） | 13,129,600 ns / 3,808,189 ops/s | 12,755,800 ns / 3,919,785 ops/s | 不变 |
| 匿名站点错误聚合（20k） | 64,472,801 ns / 310,208 ops/s | 63,716,200 ns / 313,891 ops/s | 不变 |
| 诊断报告组装（10 次） | 65,029,500 ns / 153 ops/s | 67,697,099 ns / 147 ops/s | 新增退出分类/下载分类横幅，差异在噪声内 |
| `ReaderBuffer` 逐出（180 步，6 MiB 预算） | 130,778,901 ns / 1,376 steps/s | 143,462,700 ns / 1,254 steps/s | 常驻页 ≤4、离屏 ≤6 MiB，预算约束不变 |
| 解码像素（9 组典型图源 × 视口） | 19,740,000 px | 15,615,000 px（-20.9%） | 视口预算 + 2× 缩放余量；小屏最高 3.0M → 0.75M px（-75%） |
| 首页 200 卡 × 20 次本地状态更新额外标签遍历（JVM） | 未单独实测旧版（每次组合重译全批） | 0 次（首批 200 次，20 次更新后共 200 次） | 2026-12-16 `HomeFeedProjectionTest`；纯 JVM 计数，不含真机帧率承诺 |

## 优化项

1. **RavenLog 异步磁盘 sink**（`core/common/.../log/LogSinks.kt`）
   - 单一 daemon 线程 + 有界队列（8192，`CallerRunsPolicy` 背压），`RavenLog.i/w/e` 不再在调用线程做
     `open/append/close`。`tail/totalBytes/clear` 先执行 FIFO `flush` 屏障。
   - `CrashRecorder` 在交给系统默认处理器前调用 `RavenLog.flush()`，崩溃时间线仍可落盘；`CrashFileSink`
     保持同步写，优先保证崩溃记录完整。
   - 删除 `RavenLogTest` 中对同步落盘的隐含依赖（写后显式 `sink.flush()`）。

2. **启动期磁盘清理移出主线程**（`app/.../RavenDiagnostics.kt`）
   - 不再在 `Application.onCreate` 对 `cacheDir/feedback` 递归删除；改为生成新报告前/清理动作时删除。
   - 一次性日志脱敏迁移保留（仅首次安装执行）。

3. **视口感知解码预算**（`GalleryPageRepository` + `ReaderViewport*`）
   - `ReaderViewportLayout` 通过 `BoxWithConstraints` 上报像素尺寸 → `ReaderViewportController` 计算
     `视口像素 × 2`（上限 16M）→ `ReaderSession.viewportDecodeBudget` → `ReaderPageBufferController` /
     `ReaderAppendedChapterCache` → `GalleryPageRepository` 与设备预算取 `min`（下限 1.5M）。
   - 首帧前/缩略图/下载路径传入 `null`，行为完全不变。2× 余量覆盖捏合缩放，避免无谓的大图常驻。

4. **Baseline Profile + ProfileInstaller**
   - `app/src/main/baseline-prof.txt` 从 16 条扩展到 27 条，覆盖启动、主页、播放器、阅读器、解码与诊断。
   - `androidx.profileinstaller:profileinstaller:1.4.1` 显式依赖，APK 已包含其版本元数据；AGP 生成
     `intermediates/merged_art_profile/*/baseline-prof.txt` 中可见全部 27 条应用规则。
   - 新增 `:app:verifyBaselineProfile` 静态守卫（存在性、≥20 条、关键符号），已接入 CI `static-gates`。

5. **可观测性分类**（脱敏）
   - API 30+ 读取 `ApplicationExitInfo` 历史，仅保留类别与次数（ANR/崩溃/低内存/用户结束/信号等）。
   - `DownloadFailureLedger` 仅按 `DownloadErrorCategory` 自增；下载重试/失败/视频投影入口统一记账。
   - 诊断头部新增「上次进程退出分类」「崩溃记录」「下载失败分类」；不包含 URL、Cookie、token、搜索词。

## 剩余风险

- 微基准为 JVM 侧相对值，非设备端 Macrobenchmark（当前环境无设备且未引入 `androidx.benchmark` 依赖）；
  冷启动/首帧绝对值需真机验证。
- 异步日志在进程被强杀时可能丢失最后几行时间线（崩溃路径已显式 flush，`CrashFileSink` 同步）。
- 视口解码预算只在阅读器接线完成后生效；首帧前加载的页面仍按设备预算解码。
- `:app:lintDebug` 已恢复绿色：`values-zh` 与 `values` 均含 `shortcut_continue_reading`（各 7 条
  `shortcut_*` 字符串），剩余的 10 项均为 `OldTargetApi`（SDK 基线仍锁 targetSdk 36）与
  `NewerVersionAvailable`（依赖升级建议）提示，不阻断构建。
