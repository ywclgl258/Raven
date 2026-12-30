# 2026-12-30 · Rust 迁移路线 A 最终收口与第四 + 五批合并平板验收

架构决策：**路线 A**（正式版 Android 保持唯一 Kotlin/Compose UI，以统一 `libraven_core.so` + 既有 JNI 操作号 + Rust SQLite `raven.db` v20 + Rust `transport_v2.rs` + 39 个 `.wasm` 站点组件作为最终生产架构；不将主应用强切至独立 `raven-v2.db`）。

## 包体与静态边界（[build.json](build.json)）

- 构建产物：`app/build/outputs/apk/debug/app-debug.apk`
- APK SHA-256：`20e2f4a9e79abaa27522b5b0dbedd8320dcad5b015d5970682ed0a5695f28d1d`
- `libraven_core.so` SHA-256：`b6fab6b29ba73c798e4fa1d974ad37ba75729b6c1ef5595090250c8b453b4cc7`
- 内置 `.wasm` 组件数量：`39`；未打包独立 `libraven_parsers.so`
- 清理 `RavenImageLoaderFactory.kt` 未使用的 `import okhttp3.OkHttpClient` 并修正 KDoc 引用后，全仓生产代码 `OkHttpClient` 实例化数为 **`0`**
- 严格边界扫描 `& .\tools\plugin-bench\check-rust-boundary.ps1 -Strict` 退出码 `0`：22 模块 / 2,270 生产源码文件，**边界违规 `0` 条**，已登记平台桥 `27` 条（报告：`D:\Raven\build\rust-acceptance\P0\boundary-20261230-084745`）

## 第四 + 五批合并平板验收（[tablet.json](tablet.json)）

目标设备：`25079RPDCC`（`192.168.0.105:35453`，API 37，`arm64-v8a`）。
未启动模拟器，未卸载或清除数据，未修改 `com.raven.app` 与 `com.raven.app.debug.test`，未切换电源状态，未修改 `release.properties` 或提交/推送 Git。

- 单次 `adb install -r` 覆盖安装成功（`Success`），已安装 APK SHA-256 与本地构建产物精确一致。
- `appId=10381`、`versionCode=63`、`firstInstallTime=2026-12-20 02:09:28` 保持不变，`lastUpdateTime` 更新为 `2026-12-30 08:49:26`。
- `com.raven.app`（`8cce0376dc0a1e85d36ca46cf479ef62566eaed2d7d887909752c18ae5d2002d`）与 `com.raven.app.debug.test`（`cf2eae357da840bb26d44e3ede5c16025db1a7b6b1f11551325b7d7403c770d8`）摘要前后完全一致。
- 冷启动 `com.raven.app.debug/com.raven.app.MainActivity` 成功（`TotalTime: 930ms`，`WaitTime: 932ms`，`PID=997`）；`/proc/997/maps` 显示已映射新安装目录的 `lib/arm64/libraven_core.so`，未映射 `libraven_parsers.so`。
- 依次点击底栏完成 `发现 → 搜索 → 鸦巢 → 我的 → 首页` 五页遍历，全程 `PID=997` 未崩溃、未重启；`uiautomator dump` 确认核心区块渲染正常：
  - `鸦巢`：`收藏 | 片单 | 离线下载 | 本地导入 | 单图收藏`
  - `我的`：`历史记录 (共 68 条) | 订阅与更新 | 使用统计 | 继续观看与阅读 (64 项未完成)`
  - `首页`：`上次浏览至第 3 页 | 站点账号 | 原站收藏 | 稍后再看 | 全部频道 | 本周热门 | 最新更新 | 角色与作品 | 作者字母索引 | 标签索引`
- `logcat` 零 `FATAL EXCEPTION`、零 `UnsatisfiedLinkError`、零 `RustParsers` / 应用侧 `unavailable` 异常（仅见两条系统桌面针对 `com.raven.app.debug.test` `EmptyActivity` 的 info 日志）。
- 已清理 `/sdcard/window_dump.xml`，设备电源状态维持 `Awake`。

## 未覆盖边界

本次未操作：账号登录与 Cookie 文件导入（op `782`）、局域网同步配对互传（op `781`）、在线播放与长时间后台下载续传、Release 正式包构建与验签覆盖安装。
