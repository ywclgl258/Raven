# 站点专用入口与隔离请求验证

2026-12-28。默认 Android 宿主 1.2.6-debug / 63。沿用上一批 v3 r13 索引和工作进程 DEX。站点包、基础包固定摘要和最低宿主版本保持不变。

## 决策与执行

| 入口 | Rust 决策 | 宿主执行与约束 |
|---|---|---|
| `874 TYPED_HOME`、`HOME_UPDATES` | 指定类型且存在本地实现时优先宿主。收集首页更新时复核会话和认证条件 | 保留宿主逐次发出的首页快照。只有插件实现时沿用只传语言的旧协议 |
| `874 FEED`、`GALLERY`、`CHAPTER` | 受保护频道、匹配的一次性解锁、专用章节解码直达宿主。缺少必需的宿主时拒绝矛盾输入 | 不在这些直达路径上查询通用会话或重放失败请求。普通读取继续经过 `START` 和返回前复核，普通图集仍核对权威页数 |
| `875 OPEN` | 活跃站点的首页、频道、搜索上限 24 次，其他调用 12 次。符合条件的本地索引 60 秒，活跃站点搜索和频道 45 秒，其余 20 秒 | 只有匹配站点的频道或视频读取才可使用本地索引，登录和签名来源排除。请求仍须与本地索引请求完整相等 |
| `875 REQUEST` | 活跃站点的非登录读取，须有账号代次、站点会话范围且允许 Cookie 才能启用站点会话。单次正超时上限 40 秒 | 保留来源、方法、凭据头、写入目标和提交内容校验。单次超时与整次调用时限独立。操作只收状态和数值，不传代次值或凭据内容 |
| `875 RETRY` | 无登录和账号句柄的视频调用，仅首次匿名、隔离、无 Cookie、无授权头、无 Range 的页面 GET 在前六层异常链出现 EOF 时允许再试一次 | 重试前检查取消，并扣减原额度。第二次失败、非 EOF 及缺少重试决策均保留网络错误 |

对应实现见 [PublicSitePlugin](../../../../app/src/main/kotlin/com/raven/app/PublicSitePlugin.kt)、[SiteCallPolicy](../../../../app/src/main/kotlin/com/raven/app/SiteCallPolicy.kt)、[宿主选路](../../../../rust/raven-parsers/crates/raven-core/src/sites/public_route.rs)和[隔离请求](../../../../rust/raven-parsers/crates/raven-core/src/sites/public_call.rs)。

## 验证结果

- Rust 工作区 `rust/raven-parsers` 全特性 855 项通过，无跳过。覆盖[入口事件](../../../../rust/raven-parsers/crates/raven-core/tests/public_site_route.rs)与[请求决策](../../../../rust/raven-parsers/crates/raven-core/tests/public_site_call.rs)，包括 64 种读取条件与 6 个超时边界值的组合、非法标志、缺失和多余字段。
- [专用入口](../../../../app/src/test/kotlin/com/raven/app/PublicSitePluginTest.kt)切换前后同组 JVM 契约各 64 项通过。[请求策略](../../../../app/src/test/kotlin/com/raven/app/SiteCallPolicyTest.kt)扩充后在原实现运行 10 项通过。合并后共 71 项通过，含公开站点 26 项、作品互动 11 项、账号列表 11 项、账号写入 9 项、请求策略 10 项、隔离进程池 4 项。
- API 34 x86_64 模拟器关闭外网。中间版、最终版分别运行 [specialSiteReadsUseThePackagedHostPolicy](../../../../app/src/androidTest/kotlin/com/raven/app/NativeBoundaryAndroidTest.kt)，均通过。使用同一测试 APK 在下表三个宿主运行 [四站签名更新及回滚](../../../../app/src/androidTest/kotlin/com/raven/app/SiteCatalogUpdateAndroidTest.kt)，每版均通过 14 项。执行方、回退次数、站点摘要、三方请求数及[匿名配置探测次数](../20261228-http/discovery.csv)逐条相同。
- [章节补充检查](../../../../app/src/androidTest/kotlin/com/raven/app/SignedUpdateReplay.kt)用本地适配器分别向基础包和更新后的宿主提供同一分卷与 UTF-8 文本。三版均返回预期两段正文，完整结果与基础包相同。每方正文只下载一次，宿主再次读取未新增请求。另一受限分卷返回对应站点的登录要求，没有下载正文。全程没有章节工作进程调用。此检查与小说详情共用一个台账键，不重复计数。
- 最终版全站回放 156 项，152 项已核验、4 项受阻。合并四站共 166 项已核验，4 项受阻，687 项未覆盖。ExHentai 两项在发请求前要求认证，JMComic 两项由宿主收到受控错误，未触发工作进程请求。和[上一批](../20261228-http/verification.md)的 170 条原始记录按站点、能力、场景、入口逐项匹配，没有差异。离线回放不衡量线上时延。
- 默认 ARM64 Debug 构建通过。APK 中的 `libraven_parsers.so` 仅含 arm64-v8a 变体，与 Cargo 产物逐一比对 20 个有文件内容的可加载区段，全部一致。App Lint 与 Detekt 均无发现。未在 ARM64 平板安装或运行应用。
- 严格边界检查登记 25 处平台桥，违规 0 条。重试决策缺失时明确记录诊断并抛出原网络异常。没有在 Kotlin 重算重试条件，也没有改动扫描规则。

## 复核材料

沿用[签名回放步骤](../20261228-routing/verification.md)和[记录脚本](../../../../scripts/record-site-replay.py)。四站对照依次保留原宿主、仅切换专用入口、再加入请求策略三个阶段的回放。全站对照使用上一批原始记录及本批最终版记录。

| 文件 | SHA-256 |
|---|---|
| 上一批 x86_64 Debug | `b286a888e49445f7951190a24c127931357ec23c9f9a866afda5e92f2c43ecb7` |
| 专用入口 x86_64 Debug | `fbb9be0478c50e325ad78ae7b355754dbd1f93a2cb23e33ae48c3e924341a7d9` |
| 合并后 x86_64 Debug | `fca0fc5858819f8e97c325ff00a2181c6f536075e5653604d63c6cb83073e85c` |
| 共用 AndroidTest APK | `02b2f30abec949670e46e0d5787582a438263b600115fbda5785ba49c24266a7` |
| v3 r13 索引 | `32c0d06889e02f676a3ca43c59a30d7098de201d2738ead0fd9263512c014420` |
| 两批 replay.csv | `90244268b3678bc1bdb5e69fb5c8367b2442c509c752caea7fe0ed68e61e4df9` |
| 两批 pending.csv | `149b8179ed0ae68ca219ea67f6e57134494883362c28ae20e03a4bad81091fb3` |
