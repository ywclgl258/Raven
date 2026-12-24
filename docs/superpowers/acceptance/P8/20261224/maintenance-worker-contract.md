# P8 后台维护 Worker 行为契约测试验收

## 改动范围

- 新增 `app/src/test/kotlin/com/raven/app/RavenBackgroundMaintenanceWorkerTest.kt`（5 条 Robolectric 单元测试，零生产代码改动，零构建脚本改动）：
  - `incognitoModeSkipsNetworkSyncAndWebDavButRunsLocalCleanup`：隐身模式下跳过订阅同步、追更同步与 WebDAV 自动同步，仍执行 `updateInboxDao.prune`、`offlineCleanup.run` 与过期 `.tmp` 缓存清理并返回 `Result.success()`。
  - `backgroundStepFailureStillRunsRemainingStepsAndReturnsSuccess`：订阅同步抛出 `RuntimeException("offline")` 且 WebDAV 抛出 `IOException("timeout")` 时，后续本地清理仍继续执行且返回 `Result.success()`。
  - `cancellationExceptionIsRethrownInsteadOfSwallowed`：订阅同步抛出 `CancellationException("worker stopped")` 时，`doWork()` 向上传播 `CancellationException`（消息为 `"worker stopped"`）且中断后续 WebDAV / 本地清理。
  - `pruneAppTempCachesRemovesOnlyStaleExportsAndTmpFiles`：仅清理超过 24h 的 `raven-exports` 子目录/文件与 `.tmp` 文件，保留新鲜文件与过期非 `.tmp` 普通文件。
  - `disabledSyncSkipsSubscriptionsWhileKeepingWebDavAndCleanup`：关闭 `backgroundSubscriptionSync` 时跳过订阅与追更同步，保留 WebDAV 自动同步与本地清理。

## 审核修正

- 首次实跑 4/5 通过，唯一失败为 `cancellationExceptionIsRethrownInsteadOfSwallowed` 的 `assertSame(stopped, actual)`（`kotlinx.coroutines` 在 `withContext` 切换时拷贝了 `CancellationException` 实例，类型与消息均为 `CancellationException: worker stopped`）。已改为断言 `assertEquals("worker stopped", actual.message)` 并移除未使用的 `assertSame` 导入。

## 验证命令与实际结果

- `.\gradlew.bat :app:testDebugUnitTest --tests "com.raven.app.RavenBackgroundMaintenanceWorkerTest" --no-daemon`：`BUILD SUCCESSFUL in 59s`（5/5 通过）。
- `pwsh -NoProfile -File scripts/check-redlines.ps1`：`Raven static redlines passed.`。

## 真机状态

本轮 `adb devices -l` 为空（平板离线），未执行真机 instrumentation 复测。
