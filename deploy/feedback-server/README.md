# Raven 反馈后台

官网与 Android 客户端共用这一套后端。服务只监听 `127.0.0.1:8765`，由现有官网 nginx 反代。

## 部署

首次安装时在终端提供至少 12 位的管理口令。安装程序以服务用户身份将 scrypt 哈希写入数据库。

```bash
read -rsp 'Admin password: ' RAVEN_FEEDBACK_ADMIN_PASSWORD
export RAVEN_FEEDBACK_ADMIN_PASSWORD
sudo --preserve-env=RAVEN_FEEDBACK_ADMIN_PASSWORD bash deploy/feedback-server/install.sh
unset RAVEN_FEEDBACK_ADMIN_PASSWORD
```

再次安装时直接运行 `sudo bash deploy/feedback-server/install.sh`。安装程序预先构建新的应用与虚拟环境，再切换 `/opt/raven-feedback`。已有数据库继续使用，`/etc/raven-feedback.env` 中的其他设置会保留，旧版留下的明文口令项会移除。

需要更换管理员口令时运行 `sudo bash deploy/feedback-server/install.sh --rotate-admin-password`。新口令生效时，数据库会同时撤销全部后台会话。

安装后：

- 公开提交：`https://ywclgl258.us.ci/api/feedback`
- 后台：`https://ywclgl258.us.ci/admin`
- 数据：`/var/lib/raven-feedback/feedback.sqlite3`
- 日志：`/var/lib/raven-feedback/logs/`

本地一键整理：

```powershell
.\deploy\pull-feedback.ps1
```

脚本会把未关闭反馈和日志摘录下载到 `$HOME/.raven/feedback/FEEDBACK_INBOX.md`（仓库外）。
把这个文件交给本地 Agent 即可按编号处理；不要提交到 Git，`docs/agent/FEEDBACK_INBOX.md` 已加入忽略列表。
导出以 SQLite `mode=ro` 读取数据库，不会建表、切换 WAL 或留下 root 属主文件；`-MarkExported` 以服务用户身份
（`runuser`/`sudo -u raven-feedback`）执行一次显式 `BEGIN IMMEDIATE` 事务。

## 安全边界

- 公开接口只接受标题、描述、设备信息和可选日志，不接收账号、Cookie 或备份。
- 客户端与服务端均对诊断日志脱敏。日志中的 URL 仅保留来源信息，搜索值、凭据和私钥内容会被移除。
- 后台使用 HttpOnly + Strict Cookie，口令用 scrypt 保存；`/admin` 由 nginx 下发独立 CSP，
  页面脚本是静态 `/admin/app.js`，不依赖内联脚本哈希。
- 单条日志上限 1.5 MB；`versionCode` 与 `sdkInt` 在写入前按 Android 范围截断，超过 SQLite INTEGER 的溢出值直接返回 422。
- 公开提交与后台登录按客户端 IP 做进程内限流（默认 30 次/60 秒、10 次/300 秒，超限返回 429）；
  可用 `RAVEN_FEEDBACK_PUBLIC_RATE_LIMIT`、`RAVEN_FEEDBACK_PUBLIC_RATE_WINDOW`、
  `RAVEN_FEEDBACK_LOGIN_RATE_LIMIT`、`RAVEN_FEEDBACK_LOGIN_RATE_WINDOW` 调整。
- 全局默认每 60 秒最多接收 120 次请求，由 `RAVEN_FEEDBACK_GLOBAL_RATE_LIMIT` 控制，并复用公开接口时间窗口。数据库还限制每小时最多接收 60 条工单，由 `RAVEN_FEEDBACK_MAX_TICKETS_PER_WINDOW` 和 `RAVEN_FEEDBACK_TICKET_WINDOW_SECONDS` 控制。
- 默认最多保存 500 条工单和合计 256 MiB 附件，可用 `RAVEN_FEEDBACK_MAX_TICKETS` 和 `RAVEN_FEEDBACK_MAX_TOTAL_LOG_BYTES` 调整。达到存储上限时，服务会提示稍后再提交或关闭附件。
- 工单默认保存 180 天（`RAVEN_FEEDBACK_RETENTION_DAYS`）。服务启动时及每小时同步清理过期工单、事件、附件和未完成的附件写入。

## 客户端日志采集

应用侧日志实现在 `:core:common` 的 `com.raven.app.core.common.log`，`:app` 的 `RavenDiagnostics` 负责 Android 装配：

- 采集包含滚动时间线（`filesDir/diagnostics/raven.log`，384 KB 轮转，保留上一份）、崩溃记录（`crash.log`）和最多 1,200 条进程内事件。可从存储管理清除这些记录和临时报告。
- 记录级别：INFO 及以上始终记录；DEBUG/VERBOSE 只在 debug 包或用户在反馈页临时开启「记录详细日志」时记录（不持久化，避免长期磁盘与隐私开销）。
- 诊断报告只在用户预览或选择「附带诊断日志」后生成。报告包含环境信息、错误与警告、事件时间线、异常类型与堆栈、滚动文件尾部和匿名站点错误统计。
- 诊断报告排除系统 logcat 和安装 ID。应用也会在工单字段中省略安装 ID，并在预览或提交结束后删除临时报告。
- 接入点：应用启动、网络请求失败与 429、更新检查与安装包校验、批量下载失败、反馈提交本身都会写一条带标签的事件，便于按标签定位子系统。

## 站点 Canary 巡检工单

独立 Canary 工作流按站点累积连续失败。将仓库 Actions 密钥 `CANARY_FEEDBACK_URL` 设为维护者运营的 HTTPS `/api/feedback` 完整地址后，默认在同站第二次连续失败时创建故障工单。恢复后才会重新累计。未配置地址时，工作流仍保留报告和计数，达到阈值时在运行日志提示。

工作流每日 UTC 04:23 运行，并保留连续失败状态 90 天。需要调整阈值时，将 Actions 变量 `CANARY_FAILURE_THRESHOLD` 设为至少 2 的整数。手动运行只生成诊断报告，连续失败计数与工单由定时运行处理。

工单包含站点 ID、失败次数、探测阶段、HTTP 状态码及错误类型。报告中的站点 URL、请求头和响应内容不会随工单提交。若反馈服务暂时无法接收，工作流保留该站的待告警状态，在下一次故障报告时重试。
