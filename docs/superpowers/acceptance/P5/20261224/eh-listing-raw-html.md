# P5 EH op 373 列表原始 HTML 解析验收

## 改动范围

- `rust/raven-parsers/src/books/eh.rs`：
  - `op 373`（`eh::listing`）改为直接接收 `(languages, html)` 并解析原始画廊列表 HTML；按 `table.itg tr` 后接 `.itg .gl1t` 的文档顺序用 `NodeId` 去重，先按 `gid` 去重再按语言过滤，保留 `style` 含 `url`/`: //` 与非 ASCII 宽/高/页数拒帧语义，并输出 `href`/`title`/`data-src`/`src`/`width`/`height`/`pages`/`language`/`category`/`date_label`/`uploader`/`tags`/`has_category_tag`。
  - 未修改 `comments`（393）、`detail`（384）、`taxonomy`（374）与 `previews`（375）。
  - 更新 `eh.rs` 中 `listing` 相关 Rust 单测覆盖原始 HTML 输入、混合去重、先去重后过滤、Unicode 标题与非 ASCII 页数拒帧、`style` 安全拦截以及日期/上传者/`data-src` 提取。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhFeedParser.kt`：
  - 移除行级 DOM 预切 packet，`nativeListings(body, languages, baseUrl)` 直接传递原始 `body` 给 `op 373`，拿到 `href` 后在 Kotlin 端执行同源规范化（`ehCanonicalGalleryUrl`）与封面规范化（`ehNormalizeThumbUrl`）；先完整消费行内 `tags` 帧再跳过非法链接行；保留 `personal`（`watched`/`favorites`）账号链路、`validateAccountAccess`、`validateEmptyFeed`、`ehExtractNextCursor` 与 Kotlin 回退 `kotlinListings`。
  - 当 `native != null` 且结果为空时，仍按原文档是否存在画廊行判定是否触发 `validateEmptyFeed(doc)`，避免把语言过滤后为空的正常页误判为空页。
- `sites/comic/src/test/kotlin/com/raven/app/sites/comic/PublicComicParserParityTest.kt`：更新 `bothEhHostsFilterAfterDeduplicationAndPreserveDisplayTags` 中对 `nativeListings` 的新签名调用，保持双站一致性断言。
- `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhRawResponseToCompleteResultTest.kt`：新增 2 条 armed 契约测试（`feedListingsDecodeRawHtmlThroughNativeParserWhenArmed`、`nonAsciiPageCountInFeedRefusesKotlinFallbackWhenArmed`）。

## 验证命令与实际结果

- `cargo fmt --manifest-path rust/raven-parsers/Cargo.toml -- --check`：通过（exit 0）。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked`：首次出现 1 次并发瞬时失败（`network::https::tests::only_a_connection_failure_may_be_retried_once`），重跑全量通过：`371 passed; 0 failed`。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features`：`401 passed; 0 failed`（单测）+ `6 passed; 0 failed`（集成测试 `sqlite_v20_schema.rs`）。
- `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings`：通过（exit 0）。
- `.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :sites:comic:test :sites:comic:nativeRegression --no-daemon`：`BUILD SUCCESSFUL in 1m 17s`。
  - `sites/comic/build/native-tests/result.txt` 首行：`ran=326 skipped=0 ignored=0 failed=0`（较上一轮 `324` 新增 2 条）。
  - `op=373 cleanTests=19 returned=40 missing=1 rejected=0`（新增的 1 次 `missing` 来自 `nonAsciiPageCountInFeedRefusesKotlinFallbackWhenArmed` 预期触发的非 ASCII 页数拒帧，armed 模式下抛出包含 `operation 373` 的 `IllegalStateException`）。
  - `op=384 cleanTests=6 returned=7 missing=1 rejected=0`；`op=393 cleanTests=9 returned=10 missing=0 rejected=0`。
- `pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=240 returned=5283 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。

## 真机状态

本轮 `adb devices -l` 为空（平板离线），未执行真机 instrumentation 复测。
