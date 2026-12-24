# P5 JavGuru 重定向解析迁入 Rust（op 426）验收

## 改动范围

- 新增 `rust/raven-parsers/src/video/javguru.rs`，并在 `rust/raven-parsers/src/video.rs` 注册 `426 => javguru::redirect(Reader(input))`：
  - 直读 `(search, key, html)`，使用 `dom::document` 与 `dom::balanced` 提取 `script:not([src])` 中的 `window.cfg = { ... }`（支持单/双引号与无引号 JS 字段名且不误改引号内字符串），按 `[id]` 精确匹配 `cid`（免疫 CSS 特殊字符），校验 `base == search`、`rtype == key`、3 个互不相同 `data-[a-zA-Z0-9_-]{1,64}` 属性名（不区分大小写读取属性）与 `[a-zA-Z0-9]{1,256}` 令牌，拼接反转返回 `{search}?{key}r={reversed}`。
  - 区分“合法输入无重定向（输出帧 `found=0`）”与“非法帧/超限 DOM（返回 `None`）”，使 armed 模式下无重定向场景也不触发 Kotlin 回退。
  - 新增 4 项 Rust 单测。
- `sites/video/src/main/kotlin/com/raven/app/sites/video/JavGuruPlayback.kt`：`redirectUrl` 优先走 `op 426`（`RedirectOutcome` 包装区分 `found=0` 与 `null`），保留原 Jsoup 回退。
- 新增 `sites/video/src/test/kotlin/com/raven/app/sites/video/JavGuruRedirectRawResponseTest.kt`（armed 模式覆盖合法、非法、残缺与缺失配置）。

## 验证结果

- `cargo fmt -- --check`、`cargo clippy --locked --all-targets --all-features -- -D warnings`：通过（零警告）。
- `cargo test --locked`：`380 passed; 0 failed`；`cargo test --locked --all-features`：`410 passed; 0 failed` + `6 passed` 集成测试。
- `:sites:video:test :sites:video:nativeRegression`：`ran=249 skipped=0 ignored=0 failed=0`，`op=426 cleanTests=13 returned=63 missing=0 rejected=0`。
- `check-site-coverage.ps1 -Fixtures -Strict`：`Site operations=242 returned=5380 targetReturned=569`、`Fixtures covered=19/19 previous=35 allMissing=232 allRejected=15`。
- `scripts/check-redlines.ps1`：`Raven static redlines passed.`。
