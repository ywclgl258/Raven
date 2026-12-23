# P5 全 5 组站点 armed `raw_response_to_complete_result` 契约（2026-12-24）

> 对应计划 [2026-12-21-raven-rust-core.md](../../../plans/2026-12-21-raven-rust-core.md) P5。
> 本批 3 份测试文件由 OMP（`magpie/auto/deepseek-v4.1-flash --thinking=low`）编写；代码审核、夹具修正（`VideoRawResponseToCompleteResultTest.kt:153`）、统一 Gradle 原生回归验收与本地提交由主控完成。

## 新增测试文件

| 模块 | 文件 | 用例数 | 覆盖范围 |
|---|---|---:|---|
| `:sites:audio` | `sites/audio/src/test/kotlin/com/raven/app/sites/audio/Asmr100RawResponseToCompleteResultTest.kt` | 3 | `rustTags`(30)、`rustAuthors`(2/3)、`nativeWorks`(33)、`nativeFeedPlan`(32)、`parseTrackTree`(31)、畸形 JSON 拒绝回退 |
| `:sites:gallery` | `sites/gallery/src/test/kotlin/com/raven/app/sites/gallery/GalleryRawResponseToCompleteResultTest.kt` | 3 | `CoswivesParsers.listing`(225)/`post`(226)、`foamGirlArchiveUrl`(212)/`foamArchive`(239)、畸形 HTML 拒绝回退 |
| `:sites:video` | `sites/video/src/test/kotlin/com/raven/app/sites/video/VideoRawResponseToCompleteResultTest.kt` | 4 | `HohojParser.nativeCategories`(134)/`nativeStream`(198)、`IwaraFeed.publicPage`(177)/`nativeIwaraDiscussion`(148)、`LeakGalleryParser.nativeFeed`(192)/`nativeDetail`(193)、畸形 HTML/JSON 拒绝回退 |

连同此前已落地的 `:sites:comic`（`Mangacopy` / `Relamanhua` / `Wnacg` / `Jmcomic` / `Manwa2` / `Hitomi` / `Nhentai`）与 `:sites:novel`（`Copynovel` / `Linovelib`），**全部 5 组站点模块**均具备 `RustContract.setLegacyForbidden(true)` armed 原始响应契约覆盖。

## 审核修正

- 拦截并弃用前次默认 `magpie/group/dsf` 截断草稿（`2B` 超 8K 截断、`2C` 含幻觉 API），切到 `magpie/auto/deepseek-v4.1-flash --thinking=low` 重生成。
- 修正 `VideoRawResponseToCompleteResultTest.kt:153` 中 `<script id="ng-state">` JSON 字面量的 `"Example &amp; Clip"` → `"Example & Clip"`（JSON 不做 HTML 实体解码）。

## 验收结果（本机桌面 JNI）

- `:sites:audio:test :sites:audio:nativeRegression` → `ran=47 skipped=0 ignored=0 failed=0`
- `:sites:gallery:test :sites:gallery:nativeRegression` → `ran=190 skipped=0 ignored=0 failed=0`
- `:sites:video:test :sites:video:nativeRegression` → `ran=248 skipped=0 ignored=0 failed=0`
- `pwsh -NoProfile -File tools/plugin-bench/check-site-coverage.ps1 -Fixtures -Strict` → `Site operations=240 returned=5265 targetReturned=569`，`Fixtures covered=19/19 previous=35 allMissing=230 allRejected=15`（新增 miss/rejected 来自 armed 畸形负例拒绝回退，属于预期行为）
- `pwsh -NoProfile -File scripts/check-redlines.ps1` → `Raven static redlines passed.`
