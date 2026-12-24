# P8 DLsite 作品页解析迁入 Rust（op 726）验收

## 改动范围

- 新增 `rust/raven-parsers/src/media/dlsite.rs`，并在 `rust/raven-parsers/src/media.rs` 注册 `726 => dlsite::detail(&mut r)?`：
  - 直读 `(html, product_code)`，覆盖新版 BEM DOM、旧版 `table#work_outline` 与 OG-only 回退，完整输出 `DlsiteWorkDetail` 全部字段（含 `split_inclusive(')')` 语言拆分、`<br>` 多行段落折叠、价格 `847円` inline span 拼接、样例图 `100x100`/`240x240` 过滤与 `//` 协议补全）。
  - 含 3 条 Rust 单测。
- `feature/player/src/main/kotlin/com/raven/app/feature/player/DlsiteDetailClient.kt`：`DlsiteDetailParser.parse` 优先调用 `op 726`，保留原 Jsoup 解析作为 `fallbackParse`（待 P9 统一移除）。
- `tools/plugin-bench/native-tests.init.gradle`：将 `:feature:player` 纳入 `nativeRegression`（过滤 `.*(AudioFolderAndDlsite|DlsiteRawResponseToCompleteResult)Test`）。
- 新增 `feature/player/src/test/kotlin/com/raven/app/feature/player/DlsiteRawResponseToCompleteResultTest.kt`（3 条 armed 契约测试：`bemPage`、`legacyOutline`、`openGraphOnly`，启用 `RustContract.setLegacyForbidden(true)` 校验无回退、无拒帧）。

## 验证结果

- `cargo fmt -- --check`、`cargo clippy --locked --all-targets --all-features -- -D warnings`：通过（零警告）。
- `cargo test --locked`：`376 passed; 0 failed`；`cargo test --locked --all-features`：`406 passed; 0 failed` + `6 passed` 集成测试。
- `:feature:player:testDebugUnitTest :feature:player:nativeRegression`：`ran=15 skipped=0 ignored=0 failed=0`，`op=726 cleanTests=6 returned=6 missing=0 rejected=0`。
- `scripts/check-redlines.ps1`：`Raven static redlines passed.`。
