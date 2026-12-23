# P5 armed 契约扩展、op 303 原 JSON 与平板 update 回放（2026-12-24）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P5。

## 1. 新增 armed `raw_response_to_complete_result` 测试

全部使用 `RustContract.setLegacyForbidden(true)` 验证原生路径真实执行、拒绝静默回退 Kotlin：

| 模块 | 文件 | 用例数 |
|---|---|---:|
| `:sites:comic` | `RelamanhuaRawResponseToCompleteResultTest.kt` | 3 |
| `:sites:comic` | `WnacgRawResponseToCompleteResultTest.kt` | 3 |
| `:sites:comic` | `JmcomicRawResponseToCompleteResultTest.kt` | 2 |
| `:sites:comic` | `Manwa2RawResponseToCompleteResultTest.kt` | 2 |
| `:sites:comic` | `HitomiRawResponseToCompleteResultTest.kt` | 1 |
| `:sites:novel` | `LinovelibRawResponseToCompleteResultTest.kt` | 2 |

## 2. op 303（`Manwa2Parser.parseChapters`）消除 Kotlin packet 预切

- `rust/raven-parsers/src/books/chapters.rs`：`manwa2_chapters` 改为直读原始 JSON（数组或 `{"list":[...]}` / `{"chapters":[...]}`），稳定按 `sortId` 排序并按 `id` 去重，输出 `(id, title, sortIdBits, date)`；同步更新 `sort_then_deduplicate` 单测。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/Manwa2Parser.kt`：改为 `RustParsers.request(303, { text(data.toString()) })`。
- `rust/raven-parsers/src/books.rs` 仅含 `cargo fmt` 格式调整。
- 验证：
  - `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked` → `369 passed; 0 failed`
  - `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features` → `396 passed; 0 failed` + `6 passed` 集成
  - `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings` → 通过
  - `:sites:comic:test :sites:comic:nativeRegression` → `ran=321 skipped=0 ignored=0 failed=0`，`op=303 cleanTests=1 returned=1 missing=0 rejected=0`（`Manwa2RawResponseToCompleteResultTest#cateHtmlAndChaptersDecodeThroughNativeParsers count=1`）
  - `:sites:novel:test :sites:novel:nativeRegression` → `ran=88 skipped=0 ignored=0 failed=0`
  - `pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict` → `Site operations=240 returned=5118 targetReturned=556`, `Fixtures covered=19/19 previous=35 allMissing=214 allRejected=13`

## 3. 平板签名 `update` 通道回放与能力表回填

- 扩展 `app/src/androidTest/kotlin/com/raven/app/SiteCatalogUpdateAndroidTest.kt` 的 `resolverProbe` 覆盖 `hanime1`（合法 `/watch?v=12345` 与异站 URL）。
- 使用本次构建（含 `-Praven.rustPlugins=true -Praven.testInstalledBase=true -Praven.rustSqlite=true`）在平板（API 37 `arm64-v8a`，`25079RPDCC`）运行：
  `adb shell am instrument -w -r -e class com.raven.app.SiteCatalogUpdateAndroidTest -e ravenUpdatePackages /data/user/0/com.raven.app.debug/files/raven-update com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner`
- 结果：`OK (1 test)`（`1.23s`），`mangacopy`、`copynovel`、`hanime1` 三站在测试签名 `update` 包（v99）激活前后的 `linkResolver` 探测结果逐项相等；篡改包拒绝、高 `minHostVersion` 拒绝与重启恢复均通过。
- 原始输出：[device-update-replay.txt](device-update-replay.txt) 与 [device-update-replay-logcat.txt](device-update-replay-logcat.txt)。
- **CSV 回填**：仅回填实际验证过的 6 行 `update`「链接解析」（`hanime1` 新增 2 行、`mangacopy`/`copynovel` 更新复跑证据 4 行）；CSV 累计已填 **891/1730**（`base` 885/885 + `update` 6/845），其余 839 行 `update` 保持待采集。
- **诚实边界**：`PublicSitePlugin` 经 `SitePlugin by host` 委托宿主 `linkResolver`，非 worker 内独立 resolver；该用例未启用 `setLegacyForbidden`/`legacyCounts`，故 `是否回退` 保持 `未测`。

## 4. 仍未完成

- `EhGalleryComments.kt`（op 393）、`EhGalleryDetailParser.kt`（op 374）、`HitomiGalleryDetailParser.kt`（op 331）等仍保留 Kotlin 字段预切。
- `rust-rules` 解释器与其余 839 行 `update` 能力项待后续批次。
