# P5 EH op 307 单页图片原始 HTML 解析验收

## 改动范围

- `rust/raven-parsers/src/books.rs`：分派表新增 `307 => eh::page_image(Reader(input))`。
- `rust/raven-parsers/src/books/eh.rs`：新增 `pub(super) fn page_image(mut r: Reader<'_>) -> Option<Vec<u8>>` 及 Rust 单测 `page_image_returns_four_raw_fields_even_when_missing`，直接从原始 HTML 提取 `img#img[src]`、`nl('...')` 重载令牌、`a[href*="fullimg.php"]` 原图链接与 `original_size`（4 字段输出帧）；未改动 `op 373/374/375/384/393`。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhHtmlParser.kt`：`parsePageImage` 优先调用 `op 307`，保留 `checkAccess`、配额超限（`509.gif`/`509s.gif`）与缺图错误映射、HTTPS 校验及 Jsoup 回退（原生与回退共享后续领域构造，无重复代码）。
- `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhRawResponseToCompleteResultTest.kt`：新增 2 条 armed 契约测试（`pageImageDecodesDisplayOriginalTokenAndSizeThroughNativeParserWhenArmed`、`pageImageQuotaExceededAndMissingImageWorkThroughNativeParserWhenArmed`）。

## 验证结果

- `cargo fmt -- --check`、`cargo clippy --locked --all-targets --all-features -- -D warnings`：通过（零警告）。
- `cargo test --locked`：`376 passed; 0 failed`；`cargo test --locked --all-features`：`406 passed; 0 failed` + `6 passed` 集成测试。
- `:sites:comic:test :sites:comic:nativeRegression`：`ran=329 skipped=0 ignored=0 failed=0`，`op=307 cleanTests=10 returned=32 missing=0 rejected=0`。
- `check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=241 returned=5317 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
- `scripts/check-redlines.ps1`：`Raven static redlines passed.`。
- 至此 `EhHtmlParser` / `EhFeedParser` / `EhGalleryDetailParser` / `EhGalleryComments` 五大公共 HTML 解析入口（`op 307/373/375/384/393`）均已实现 Rust 直读原始 HTML。
