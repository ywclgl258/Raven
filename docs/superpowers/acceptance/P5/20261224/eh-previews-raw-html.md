# P5 EH op 375 预览链接原始 HTML 解析验收

## 改动范围

- `rust/raven-parsers/src/books/eh.rs`：
  - `op 375`（`eh::previews`）改为直接接收 `(base_url, allowed_hosts, html)`，使用 `reqwest::Url::parse` 解析基址并用与 `SiteDescriptor.matchesHost` 一致的规则（exact / bare / `www.`）先过滤同源 HTTPS 链接，再匹配 `^/s/([a-fA-F0-9]+)/([0-9]+)-([0-9]+)/?$` 提取正整数页码、保留首个合法同源锚点去重并按页码升序排序，输出 `(page_index, resolved_href, data_src, src)`。
  - 更新 `previews` Rust 单测覆盖异站排除不抢占去重槽位、重复页码保留首个、乱序升序、`www.` 别名及原始缩略图属性输出；未改动 `op 373/374/384/393`。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhHtmlParser.kt`：新增 `parsePreviewLinks(html: String, baseUrl: String)` 入口移除索引预切 packet，`exhentai.org/t/` 缩略图规范化（`ehNormalizeThumbUrl`）保留在 Kotlin；保留 `parsePreviewLinks(doc: Document)` 兼容入口与 `fallbackPreviewLinks` 回退。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhGalleryDetailParser.kt`：`parsePreviewLinks(body, canonical)` 直传原始 HTML。
- `sites/comic/src/main/kotlin/com/raven/app/sites/comic/EhGallerySource.kt`：`htmlParser.parsePreviewLinks(html, pagedUrl)` 直传原始 HTML。
- `sites/comic/src/test/kotlin/com/raven/app/sites/comic/EhRawResponseToCompleteResultTest.kt`：新增 `previewLinksDecodeRawHtmlThroughNativeParserWhenArmed`（覆盖 `EHENTAI`/`EXHENTAI` 双站）。

## 验证命令与实际结果

- `cargo fmt --manifest-path rust/raven-parsers/Cargo.toml -- --check`：通过。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked`：`372 passed; 0 failed`。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features`：`402 passed; 0 failed`（单测）+ `6 passed; 0 failed`（集成测试）。
- `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings`：通过（零警告）。
- `.\gradlew.bat -I tools/plugin-bench/native-tests.init.gradle "-Praven.nativeCoverage=true" "-Praven.rustPlugins=true" "-Praven.testInstalledBase=true" :sites:comic:test :sites:comic:nativeRegression --no-daemon`：`BUILD SUCCESSFUL in 1m 13s`。
  - `sites/comic/build/native-tests/result.txt` 首行：`ran=327 skipped=0 ignored=0 failed=0`（较上一轮 `326` 新增 1 条）。
  - `op=375 cleanTests=8 returned=11 missing=0 rejected=0`。
  - `op=373 cleanTests=19 returned=40 missing=1 rejected=0`；`op=384 cleanTests=6 returned=7 missing=1 rejected=0`；`op=393 cleanTests=9 returned=10 missing=0 rejected=0`。
- `pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=240 returned=5285 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
- `pwsh -NoProfile -File scripts/check-redlines.ps1`：`Raven static redlines passed.`。
