# P3 媒体 / 封面 / 下载零整包消费（2026-12-24）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P3 剩余项。

## 改动摘要

- **Rust 传输层（`rust/raven-parsers/src/`）**：
  - `network.rs`：`public_read` 扩展至 `PAGE`/`API`/`PROBE`/`IMAGE`/`MEDIA`；新增 `allow_range`（仅 `IMAGE`/`MEDIA` 允许 `Range`）。
  - `network/exchange.rs`：允许 `IMAGE`/`MEDIA` 在带 `Range` 时进入 `publicRead`。
  - `network/https.rs`：`public_header` 允许 `"range"`；请求包 `limit == 0` 表示无上限流式读取（仍保留分块背压队列、`read_ms` 停滞超时与 `total_ms` 预算）。
- **Kotlin 网络与媒体桥接**：
  - `PublicHttpTransport.kt`：`NativePublicRead` 改为公开类型；支持 `IMAGE`/`MEDIA` 与 `Range`；`NoImageRedirects` 标记强制 `followRedirects = false` 并在 3xx 时抛出 `ProtocolException`；无 `Content-Encoding`（或 `identity`）时透传精确 `Content-Length` 以支持 206 `Range` 拖动，压缩/未知响应保持 `-1L`；响应完成时调用 `MediaRedirectCache.recordRedirect` 记录跨域 CDN 跳转。
  - `RavenOkHttpClientVariants.kt`：`imageClient` 与 `mediaClient` 接入 `PublicHttpTransport`（`mediaClient` 传入 `mediaRedirectCache`）。
  - `SiteTagBridgingCallFactory.kt`：为 Coil 封面请求附加 `SiteRequestTag`（`kind = IMAGE`, `allowCookies = false`）与 `NativePublicRead(32 MiB)`。
  - `GalleryImageFetcher.kt`：非 `originalLocation` 且 `siteId.isLive` 的图页请求附加 `NativePublicRead(MAX_GALLERY_IMAGE_BYTES)`。
  - `MediaTransportDataSourceFactory.kt`：抽离 `tagMediaRequest(...)`；匿名非签名源、非投屏 `MEDIA` 请求附加 `NativePublicRead(0)`（无上限流式直喂 Media3 与 `AudioFileDownloadSource` `.part` 落盘）。
- **文档与测试**：
  - 更新 `docs/DATA_MEDIA_SECURITY.md` §2.1.1「原生传输归属现状（P3）」。
  - `TransportOwnershipTest.kt` 更新为验证 5 类匿名读进原生、`PAGE`/`API`/`PROBE` 带 `Range` 及所有凭据/写入/签名源/`ISOLATED` 仍留在 OkHttp。
  - `NativeSiteExchangeTest.kt` 新增 `anonymousImageAndMediaRangeStreamThroughNativeTransport`（含 `PacedTlsServer` 分块与 `NativePublicRead(0)` + 206 `Range` + `contentLength() == 12`）。
  - 新增 `AudioFileDownloadSourceStreamingTest.kt`（3 项 JVM 标记/隔离契约）与 `AudioFileDownloadSourceStreamingAndroidTest.kt`（1 项真机流中断/取消后零 `.part`/目标残留）。

## 迁移前失败依据

- Rust：`cargo test --locked range_header_is_accepted_and_limit_zero_streams_unbounded` → `FAILED: range + limit=0 must parse`。

## 验证结果

- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked` → `369 passed; 0 failed`
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features` → `396 passed; 0 failed` + `6 passed` 集成测试
- `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings` → 通过（零警告）
- `:core:network:testDebugUnitTest` → 通过
- `:core:network:nativeRegression` → 通过
- `:core:media:testDebugUnitTest` → 通过
- `:core:media:nativeRegression` → 通过
- `:core:media:compileDebugAndroidTestKotlin` → 通过
- 平板（API 37 `arm64-v8a`，`25079RPDCC`）：
  - `com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest` → `OK (1 test)`（`0.036s`，流中断/取消后无 `.part` 与目标残留）
  - `com.raven.app.RustTransportAndroidTest` → `OK (3 tests)`（`1.004s`，未传 `ravenPublicTransport` 时跳过 `publicPageOpensANativeConnection`）
  - `com.raven.app.RustTransportAndroidTest#publicPageOpensANativeConnection -e ravenPublicTransport true` → `OK (1 test)`（`2.375s`）

## 边界与未迁项

- 仍留在 OkHttp 的流量：带凭据/Cookie/签名源请求、`POST/PUT/DELETE` 写入、投屏中继（`ISOLATED`）、`originalLocation` 原图跳转、外部更新/备份下载、`PAGE`/`API`/`PROBE` 的 `Range` 与可缓存读。
