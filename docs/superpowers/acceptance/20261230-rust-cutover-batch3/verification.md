# 2026-12-30 · Rust 迁移第三批平板验收

目标设备：`25079RPDCC`（`adb-XCZPV8IVCYEUJJ8D-r5yLYE._adb-tls-connect._tcp`，API 37，`arm64-v8a`）。
未启动模拟器，未卸载或清除数据，未修改 `com.raven.app` 与 `com.raven.app.debug.test`，未切换电源状态，未修改 `release.properties` 或提交/推送 Git。

## 包体核对（[build.json](build.json)）

- 构建产物：`app/build/outputs/apk/debug/app-debug.apk`
- APK SHA-256：`09085b06c5615590b97893772757d2dff3e3227ac5e3b93b40d47d39cd274232`
- `libraven_core.so` SHA-256：`20b0c34376c41fb0ae98aea755551d714839fc20ccfb3547949b5346e6cfaf42`
- 内置 `.wasm` 组件数量：`39`
- 独立 `libraven_parsers.so`：`false`（仅打包统一库 `libraven_core.so`）

## 覆盖安装与运行冒烟（[tablet.json](tablet.json)）

- 单次 `adb install -r` 成功（`Success`），已安装 APK SHA-256 与构建产物完全一致。
- `appId=10381`、`versionCode=63`、`firstInstallTime=2026-12-20 02:09:28` 保持不变，`lastUpdateTime` 更新为 `2026-12-30 02:08:12`。
- `com.raven.app`（`8cce0376dc0a1e85d36ca46cf479ef62566eaed2d7d887909752c18ae5d2002d`）与 `com.raven.app.debug.test`（`cf2eae357da840bb26d44e3ede5c16025db1a7b6b1f11551325b7d7403c770d8`）摘要前后完全一致。
- 单次启动 `com.raven.app.debug/com.raven.app.MainActivity` 后，`/proc/17924/maps` 显示已映射新安装目录的 `lib/arm64/libraven_core.so`，未映射 `libraven_parsers.so`。
- 依次点击底栏完成 `发现` → `搜索` → `鸦巢` → `我的` → `首页` 五页冒烟切换，全程 `PID=17924` 未崩溃、未重启；返回 `首页` 后 `uiautomator dump` 确认 5 个导航标签齐备。
- `logcat` 零 `FATAL EXCEPTION`、零 `UnsatisfiedLinkError`、零 `RustParsers` / 应用侧 `unavailable` 异常（仅见系统级 `MediaCodec: media_quality service unavailable, skipping updatePictureProfile` 与 `uiautomator` 的 `AndroidRuntime` 信息日志）。
- 测试结束清理 `/sdcard/window_dump.xml`，设备电源状态维持 `Awake`。

## 未覆盖边界

本次仅执行覆盖安装、原生库映射、正式版五页导航冒烟及异常日志检查，**未操作**：
- 账号登录与 Cookie 文件导入（op `782` 实机交互）；
- 局域网同步配对与实际设备互传（op `781` 实机交互）；
- 音声播放/离线音轨替换、小说阅读与整本下载、长时间后台任务；
- Release 正式包构建、验签或覆盖安装。
