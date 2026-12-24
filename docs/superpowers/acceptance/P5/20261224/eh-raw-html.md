# P5 EH op 393 / op 384 原始 HTML 解析验收

## 改动范围

- `rust/raven-parsers/src/books/eh.rs`：
  - `op 393`（`eh::comments`）改为直接解析原始画廊 HTML，输出 5 字段帧格式不变；按 `#cdiv .c1` 枚举索引再过滤 `.c6`，保留占位编号（如 `c2`），保留 `<br>` 与 `\\n` 换行、匿名作者与负分提取。
  - `op 384`（`eh::detail`）改为直接解析原始画廊 HTML 与 `last_preview`，输出 8 字段帧格式不变，保留非 ASCII 数字拒帧行为。
  - `op 374`（`parseDetailTaxonomy`）未改动。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhGalleryComments.kt`：新增 `parseEhGalleryComments(html: String)` 入口调用 `op 393`，保留 `parseEhGalleryComments(doc: Document)` 兼容入口与 Kotlin 回退。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhGalleryDetailParser.kt`：`galleryFacts` 改为传递 `(body, lastPreview)` 给 `op 384`，保留 Kotlin 回退 `fallbackGalleryFacts` 与原有校验。
- `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhRawResponseToCompleteResultTest.kt`：新增 3 条 armed 契约测试（原始评论 HTML、原始详情 HTML、非 ASCII 数字在 armed 模式下拒绝 Kotlin 回退）。

## 验证命令与实际结果

- `cargo fmt --manifest-path rust/raven-parsers/Cargo.toml -- --check`：通过（exit 0）。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked`：`370 passed; 0 failed`。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features`：首次并发运行遇到 `network::https::tests::gzip_encoded_bodies_are_decoded_by_the_native_read` 瞬时失败（`src\network\https.rs:937:82`），单独重跑全量通过：`400 passed; 0 failed`（单测）+ `6 passed; 0 failed`（集成测试 `sqlite_v20_schema.rs`）。
- `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings`：通过（exit 0）。
- `.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :sites:comic:test :sites:comic:nativeRegression --no-daemon`：`BUILD SUCCESSFUL in 1m 2s`。
  - `sites/comic/build/native-tests/result.txt` 首行：`ran=324 skipped=0 ignored=0 failed=0`（较上一轮 `321` 新增 3 条）。
  - `op=384 cleanTests=6 returned=7 missing=1 rejected=0`（新增的 1 次 `missing` 来自 `nonAsciiDigitsInDetailRefuseKotlinFallbackWhenArmed` 预期触发的非 ASCII 数字拒帧，armed 模式下抛出包含 `operation 384` 的 `IllegalStateException`）。
  - `op=393 cleanTests=9 returned=10 missing=0 rejected=0`。
- `pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=240 returned=5276 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=231 allRejected=15`。
- `pwsh -NoProfile -File scripts/check-redlines.ps1`：`Raven static redlines passed.`。

## 真机状态

本轮 `adb devices -l` 为空（平板未连接），未执行真机 instrumentation 复测。
