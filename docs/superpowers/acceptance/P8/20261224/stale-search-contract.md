# P8 搜索过期分页隔离契约测试验收

## 改动范围

- `feature/browse/src/test/kotlin/com/raven/app/feature/browse/StaleSearchPaginationContractTest.kt`（新增 2 条契约测试）：
  - `search_stale_page_cannot_merge`：使用 `NonCancellable` + `CompletableDeferred` 挂起跨站搜索 `"first"` 第 2 页，发起新搜索 `"second"` 并确认 `"fresh-item"` 落地后释放旧分页响应，断言 `stale-page-2` 未并入结果、`isLoadingMore == false` 且 `currentPage == 1`。
  - `search_stale_site_switch_pagination_cannot_merge`：挂起单站 `"first"` 第 2 页，切换站点至 `other`（`SiteId.R34V`）并确认新站点结果落地后释放旧分页响应，断言 `activeSite == other.id`、仅保留 `"fresh-item"` 且 `singleSiteLoadingMore == false`。

## 验证命令与实际结果

- `.\gradlew.bat :feature:browse:testDebugUnitTest --tests "com.raven.app.feature.browse.StaleSearchPaginationContractTest" --no-daemon`：`BUILD SUCCESSFUL in 1m 1s`。
- 本轮最终全量门禁亦覆盖 `:feature:browse:testDebugUnitTest`。

## 真机状态

本轮 `adb devices -l` 为空（平板未连接），未执行真机 instrumentation 复测。
