# P3 设备侧复跑（2026-12-22）

平板恢复在线（Wi-Fi adb `192.168.0.104:43593`，与 mDNS 通道同一台设备：型号 `25079RPDCC`，
`ro.product.cpu.abilist=arm64-v8a`，API 37）。使用当天重编的带 Rust 插件 Debug 包，不触碰正式包。

| 产物 | 说明 |
|---|---|
| `app/build/outputs/apk/debug/app-debug.apk` | 66,351,418 字节，SHA-256 `A8C1CFC930B3764ADF454C75511B0FD8447BB887C91F114BCA7CA5D79F890EA3`；`lib/arm64-v8a/libraven_parsers.so` 重编于 18:05（含 P5 的 376/377/381 原始 JSON 改动） |
| `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` | 4,150,584 字节，SHA-256 `C0625D85A8F4905A04A898BC91AD7747D92B442FA5DC800F8B12CA27BD9595AD` |

重编与安装：

```powershell
.\gradlew.bat "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
adb -s 192.168.0.104:43593 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s 192.168.0.104:43593 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

`runner = com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`。

## 1. 交接清单第 1 项的四条

| 用例 | 参数 | 结果 | 原始输出 |
|---|---|---|---|
| `RustTransportAndroidTest#controlledServerCapturesUnmigratedKindsAndErrors` | — | `OK (1 test)`，0.849s | [device-transport-controlled-20261222.txt](device-transport-controlled-20261222.txt) |
| `CopyVersionComparisonAndroidTest#controlledServerMatchesBothVersions` | `-e ravenCopyCompare controlled` | `OK (1 test)`，4.869s | [device-copy-controlled-20261222.txt](device-copy-controlled-20261222.txt) |
| `RustTransportAndroidTest#publicPageOpensANativeConnection` | `-e ravenPublicTransport true` | `OK (1 test)`，0.682s（断言 811 原生读计数增长） | [device-public-page-native-20261222.txt](device-public-page-native-20261222.txt) |
| 拷贝双站真机实时对照 | 见下方分项 | `OK (1 test)` | — |

### 拷贝双站真机实时对照（分项）

| 运行 | 参数 | 结果 | 输出 |
|---|---|---|---|
| `LiveSiteTimingAndroidTest#firstAndRepeat` | `-e ravenSites mangacopy+copynovel -e ravenMetrics true` | 8 阶段全部 `ok`（mangacopy/copynovel × H1/H2/D1/D2）；26 条 `ravenNative` 中除 `802`/`809` 各 1 次外均为 0 miss；见下方取消说明 | [device-live-copy-20261222.txt](device-live-copy-20261222.txt) |
| `CopyVersionComparisonAndroidTest#comparePublicHome` | `-e ravenCopyCompare fixture -e ravenMetrics true -e ravenStrictNative true` | `fixture|mangacopy|equal|2`、`fixture|copynovel|equal|2`，`OK (1 test)` | [device-copy-fixture-compare-20261222.txt](device-copy-fixture-compare-20261222.txt) |
| `CopyVersionComparisonAndroidTest#comparePublicHome` | `-e ravenCopyCompare live -e ravenMetrics true` | 两站 `home|populated`，current 各请求 `matched`，`OK (1 test)` | [device-copy-live-compare-20261222.txt](device-copy-live-compare-20261222.txt) |
| `LiveJourneyAndroidTest#searchToContent` | `-e ravenSites mangacopy+copynovel -e ravenMetrics true -e explore true` | `OK (1 test)`；mangacopy：search cards-9 → detail reader → chapters tiles1-current1 → toolbar ok → reader ok → return ok → anchor dy0；copynovel：search cards-9 → detail **catalog**（分卷懒加载，用例未继续进入小说正文） | [device-live-journey-copy-20261222.txt](device-live-journey-copy-20261222.txt) |
| `LiveJourneyAndroidTest#searchToContent`（copynovel 正文） | 同上，`-e ravenSites copynovel -e card 2` | `OK (1 test)`；`detail|novel → content|text → novel|ok → return|ok` | [device-live-journey-copynovel-novel-20261222.txt](device-live-journey-copynovel-novel-20261222.txt) |

### 关于 `802`/`809` 的 1 次未返回

本次 `LiveSiteTimingAndroidTest` 记录到：

- `ravenRead=mangacopy|API|GET|2|true|true|cancelled|1`（按 P3 分类规则：调用方与底层两层取消证据都为 true → 归「调用方取消」）；
- 对应 `ravenNative=802|18|1`、`ravenNative=809|0|1`（被取消的正文读取：809 是底层流异常的记录点，802 记一次未成功读取）。

按 [read-interruption-classification.md](../20261221/read-interruption-classification.md) 与 `check-site-coverage.ps1 -StrictTransport` 的口径，
`interrupted(802 miss=1) = read(809 miss=1) = cancelled(1)` 自洽；P0 18:34 的基线是 0 miss，这次多出的一次取消属可解释差异，
不是新失败。P0 记录里两次被强杀/中止的历史中断结论不变。

## 2. 仍未由本次设备运行覆盖

- ~~copynovel 的小说正文阅读页~~：第二轮用 `-e card 2` 命中带章节的作品，`LiveJourneyAndroidTest` 走到
  `detail|novel → content|text → novel|ok → return|ok → anchor|dy0`
  （[device-live-journey-copynovel-novel-20261222.txt](device-live-journey-copynovel-novel-20261222.txt)）。
- 封面直连（`CopyVersionComparisonAndroidTest#splitRoutingAndCovers`）需要用户开启拷贝直连并配置系统 HTTP 代理；
  本次未改动用户的系统/应用设置，故未跑（与计划「未经允许不更改用户的系统设置」一致）。
- 目录、漫画图页的独立 UI 断言：mangacopy 的 LiveJourney 走到了章节目录与 reader `ok`，但没有单独逐页断言。
- 其余 P5 桌面契约与 P3 桌面原生回归见各自验收文档；真机不能替代桌面原生回归。

## 3. 与旧文档的关系

[../20261221/README.md](../20261221/README.md)「待补（依赖设备）」列出的四项现已复跑；
[transport-ownership-checklist.md](transport-ownership-checklist.md) §6「未测项（依赖设备）」同步更新。
