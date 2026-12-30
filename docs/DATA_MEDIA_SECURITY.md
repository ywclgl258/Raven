# Raven（渡鸦）数据持久化、媒体内核、下载存储与安全备份手册

> 适用范围：`:core:database`、`:core:network`、`:core:media`、`:core:security`、`:feature:player`、`:feature:reader`、`:feature:settings`、`:app`。  
> 关联文档：[ARCHITECTURE.md](ARCHITECTURE.md) · [ONBOARDING.md](ONBOARDING.md) · [SITE_PLUGIN_GUIDE.md](SITE_PLUGIN_GUIDE.md)

---

## 总览：冷启动编排与核心基础设施依赖

在进入各子系统前，先明确进程启动时的严格初始化顺序（详见 `app/src/main/kotlin/com/raven/app/RavenApplication.kt`）：

```mermaid
flowchart LR
    APP["RavenApplication.onCreate()"] --> KOIN["startKoin(allRavenKoinModules)\n+ workManagerFactory()"]
    KOIN --> COIL["SingletonImageLoader.setSafe(this)\n(单一 Coil 3 ImageLoader)"]
    COIL --> NET["NetworkMonitor.start()\n(路由/代理/计量网络监听)"]
    NET --> IO["ApplicationScope (IO 协程)"]
    IO --> ROOT["1. StorageRootManager.applyPendingOnColdStart()\n(延迟存储切换 / 重装自动接管共享库)"]
    ROOT --> DL["2. DownloadCoordinator.start()\n(打开 Media3 缓存、同步磁盘、启动策略监听)"]
```

- **零主线程阻塞 I/O**：`StorageRootManager` 冷启动切换与 `DownloadCoordinator.start()` 全部在 `ApplicationScope` 的 `dispatchers.io` 上按严格先后顺序执行，保证存储根切完之后才打开 Media3 `SimpleCache` 与磁盘元数据旁车文件。
- **零循环依赖**：`:core:network`、`:core:security`、`:core:media` 在持有 `SiteRegistry` 或跨引擎回调时统一采用延迟提供器 `{ get<SiteRegistry>() }`，彻底规避 Koin 启动环。

---

## 1. 数据持久化层（`:core:database`）

### 1.1 `RavenDatabase` 与全部 35 张表结构

[Android 入口](../core/database/src/main/kotlin/com/raven/app/core/database/CoreDatabaseModule.kt)将应用私有路径和时钟交给 [Rust 操作 569](../rust/raven-parsers/crates/raven-core/src/database/cutover.rs)。Rust 在创建缺失文件前先检查上一次切换，按 [v1 至 v20 的 19 段迁移](../rust/raven-parsers/crates/raven-core/src/database/schema.rs)升级旧库。兼容性校验使用 [v20 导出文件](../core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json)的 `identityHash`，保留 `room_master_table`。[Room 夹具](../core/database/src/testFixtures/kotlin/com/raven/app/core/database/RavenDatabase.kt)用于历史库回读和写入对照。生产代码使用普通 Kotlin 记录与查询接口。

全新安装由 Rust 创建主库时，在建表和初始化后校验 Room 身份、SQLite 完整性、外键和 FTS4，成功才写入 `SWITCHED`。第二次启动保留原文件，避免已创建的 v21 比对基线失去对应的源库。已有但尚未完成接管的数据库仍执行原有快照、验证和原子替换。升级副本与原库的身份不再一致时，回退检查会拒绝给出差异结论。

启动时核对 14 张源表的 42 个 FTS4 触发器名称。缺失时在同一事务内安装并重建索引，同时按需补建系统片单 `watch-later`（稍后看）。正常重开不重建索引，也不改已有片单时间。

| 切换日志 | 启动行为 |
|---|---|
| 无记录、`PREPARED`、`SEALED` | 仅在没有恢复痕迹时才允许初始化空库。已有库先完成升级和初始化，再截断 WAL 并生成快照 |
| `VERIFIED`、`SWITCHING` | 快照存在时先校验。主库仍在就从主库重新生成快照，保留更新的同一条记录。主库缺失时须确认没有未封存日志才可恢复。快照已被重命名时校验当前主库再补写完成标记 |
| `SWITCHED` | 禁止回放旧快照。清理残留快照前完整检查主库，损坏时保留副本并返回错误 |

切换要求独占维护窗口。检查版本、身份、SQLite 完整性、外键、FTS4 和关键表计数。主库与快照都不能携带未封存的 WAL 或回滚日志进入替换。阶段文件先写入同目录临时文件并同步，再原子改名。主库替换也使用同目录改名，不预删目标。详见[故障与重开验证](superpowers/acceptance/20261228-database/verification.md)。

| # | 表名 (`tableName`) | Entity 类 | 主键 (PK) | 外键 (FK) | 索引 (Indices) | 容量上限 / 语义备注 |
| :-: | :--- | :--- | :--- | :--- | :--- | :--- |
| 1 | `watch_progress` | `WatchProgressEntity` | `(site_id, media_id)` | 无 | `(updated_at DESC)`, `(site_id ASC, updated_at DESC)` | 每站点上限 **500** 条 (`WatchProgressDao.MAX_PER_SITE`) |
| 2 | `reading_progress` | `ReadingProgressEntity` | `(site_id, media_id)` | 无 | `(updated_at DESC)`, `(site_id ASC, updated_at DESC)` | 每站保留最近阅读的 500 部作品；含 `series_id`/`series_title`/`series_url`，各集独立保留页码、滚动位置与已读状态 |
| 3 | `favorites` | `FavoriteEntity` | `(site_id, kind, target_id)` | 无 | `(added_at DESC)`, `(kind ASC, added_at DESC)` | 支持作品/作者/角色/标签等 `FavoriteKind`；作品收藏的 `extra` 保存标签与作者快照（`tags_json`/`authors_json`） |
| 4 | `shelves` | `ShelfEntity` | `id` | 无 | `(is_pinned DESC, modified_at DESC)` | 内置 `watch-later` (`is_system = 1`)；含私密空间标志 `is_hidden`；名称 `<= 80`，备注 `<= 1000` |
| 5 | `shelf_items` | `ShelfItemEntity` | `(shelf_id, site_id, media_id)` | **`shelf_id -> shelves(id) ON DELETE CASCADE`** | `(shelf_id ASC, position ASC)`, `(shelf_id ASC, added_at DESC)`, `(site_id, media_id)` | **全库唯一外键约束**；含 `completion_changed_at`；批量覆写时须先删子表再删父表、先插父表再插子表 |
| 6 | `smart_shelves` | `SmartShelfEntity` | `id` | 无 | `(is_pinned DESC, created_at DESC)` | 动态规则片单（`UNFINISHED` / `OFFLINE_UNSEEN` / `RECENT`）+ 多站点/标签规则 `filter_json` |
| 7 | `page_bookmarks` | `PageBookmarkEntity` | `id` | 无 | `(site_id, media_id, page)`, `(created_at DESC)` | 漫画/写真页码与滚动偏移书签 |
| 8 | `time_bookmarks` | `TimeBookmarkEntity` | `id` | 无 | `(site_id, media_id, position_ms)`, `(created_at DESC)` | 视频时间点书签与区间片段（`end_position_ms`）；`label <= 500`，`group_name <= 80` |
| 9 | `image_favorites` | `ImageFavoriteEntity` | `id` | 无 | `(site_id, media_id, page_index)`, `(added_at DESC)` | 1-based `page_index`，全局上限 **20,000** 条 (`ImageFavoriteDao.MAX_IMAGE_FAVORITES`) |
| 10 | `tag_subscriptions` | `TagSubscriptionEntity` | `(site_id, slug, scope)` | 无 | `(site_id ASC, sort_order ASC)` | 支持手动拖拽排序 `sort_order` 与智能周期预测列（`last_checked_at`, `avg_update_interval_ms`, `next_check_after_ms`） |
| 11 | `saved_searches` | `SavedSearchEntity` | `id` | 无 | `(created_at DESC)` | 跨站/单站保存搜索（含 `AdvancedSearchFilters` JSON） |
| 12 | `update_inbox` | `UpdateInboxEntity` | `id` | 无 | `(is_read ASC, discovered_at DESC)`, `(source_kind, source_id)`, `(site_id ASC, discovered_at DESC)` | 订阅与保存搜索更新通知；覆盖写入时保留已读态 `is_read = true` |
| 13 | `blocked_terms` | `BlockedTermEntity` | `(site_id, term)` | 无 | `(site_id)` | 保留旧版记录，供备份导出与恢复 |
| 14 | `search_history` | `SearchHistoryEntity` | `(site_id, query, scope)` | 无 | `(site_id ASC, searched_at DESC)` | 每站点上限 **30** 条 (`SearchHistoryDao.MAX_PER_SITE`) |
| 15 | `download_items` | `DownloadItemEntity` | `id` | 无 | `(status ASC, priority DESC, updated_at DESC)`, `(site_id, media_id)` | 视频与图集统一下载队列投影表，包含 `pinned_keep` 保留保护标志、视频下载来源与离线标签快照 `tags_json` |
| 16 | `playback_preferences` | `PlaybackPreferencesEntity` | `site_id` | 无 | 无 | 2 级覆盖：`site_id = "*"` 为全局默认，具体 `siteId` 为按站覆盖 |
| 17 | `reader_preferences` | `ReaderPreferencesEntity` | `(site_id, media_id)` | 无 | `(site_id)` | 3 级覆盖：`("*", "")` 全局 → `("<site>", "")` 按站 → `("<site>", "<mediaId>")` 按本；含色彩滤镜/自动裁边/自动滚动速度/跨页偏移与校正/宽图单页/点击区预设 `tap_zone_preset`/条漫间距 `strip_page_gap_dp`/智能边缘融合色 `smart_edge_background`/自动条漫识别 `auto_webtoon_detect` |
| 18 | `browse_positions` | `BrowsePositionEntity` | `position_key` | 无 | `(updated_at DESC)` | 全局上限 **32** 条，跨进程恢复列表浏览锚点 |
| 19 | `tag_translations` | `TagTranslationEntity` | `(source, namespace, raw_slug)` | 无 | `(raw_slug)`, `(chinese_name)`, `(source)` | 中文标签词典；由 `MIGRATION_1_2` 引入 |
| 20 | `media_tag_cache` | `MediaTagCacheEntity` | `(site_id, media_id)` | 无 | `(updated_at DESC)` | 作品标签缓存，用于本地过滤与屏蔽；由 `MIGRATION_1_2` 引入 |
| 21 | `media_likes` | `MediaLikeEntity` | `(site_id, media_id)` | 无 | `(liked_at DESC)` | 点赞作品与时间；由 `MIGRATION_3_4` 引入 |
| 22 | `backup_restore_journal` | `BackupRestoreJournalEntity` | `id`（单例行固定为 `1`） | 无 | 无 | 单行恢复日志：在替换片库行的同一 SQLite 事务内绑定待写入 `SettingsDataStore` 的设置快照，进程崩溃后幂等重放；由 `MIGRATION_4_5` 引入 |
| 23 | `series_follows` | `SeriesFollowEntity` | `(site_id, series_id)` | 无 | `(site_id)` | 连载追更记录与已见章节 ID，含 `auto_download` 与智能周期列（`avg_update_interval_ms`, `next_check_after_ms`）；由 `MIGRATION_5_6` 引入 |
| 24 | `inbox_dismissed` | `InboxDismissedEntity` | `entry_key` | 无 | `(source_kind, source_id)` | 收件箱墓碑：已忽略条目在同步后不再复活；由 `MIGRATION_7_8` 引入 |
| 25 | `local_media_metadata` | `LocalMediaMetadataEntity` | `local_id` | 无 | 无 | 本地导入作品自定义元数据（标题/作者/系列/语言/标签/封面页）；由 `MIGRATION_9_10` 引入 |
| 26 | `series_skip_rules` | `SeriesSkipRuleEntity` | `(site_id, series_key)` | 无 | 无 | 本地离线片头/片尾跳过规则（`intro_start_ms`, `intro_end_ms`, `outro_start_ms`, `auto_skip`）；由 `MIGRATION_10_11` 引入 |
| 27 | `library_search_fts` | `LibrarySearchEntity` | FTS4 `rowid` | 无 | `unicode61`, `prefix='2,3,4'`, `notindexed` 含 `sync_key` | 索引 14 张源表（含 `local_media_metadata` 与 1-based `image_favorites`）；源表触发器在同一事务内同步，备份恢复期通过 `runWithoutFtsTriggers` 暂停并重建 |
| 28 | `favorite_folders` | `FavoriteFolderEntity` | `id` | 无 | `(position)` | 用户自定义收藏夹；空收藏夹也持久保存并可排序 |
| 29 | `favorite_folder_items` | `FavoriteFolderItemEntity` | `(folder_id, site_id, kind, target_id)` | `folder_id -> favorite_folders(id) ON DELETE CASCADE`；`(site_id, kind, target_id) -> favorites(...) ON DELETE CASCADE` | `(site_id, kind, target_id)`, `(folder_id)` | 收藏夹多对多成员关系，父级删除自动级联 |
| 30 | `media_author_overrides` | `MediaAuthorOverrideEntity` | `(site_id, media_id)` | 无 | 无 | 用户对作品作者的覆盖（`authors_json`），优先级高于站点标签缓存 |
| 31 | `media_tag_overrides` | `MediaTagOverrideEntity` | `(site_id, media_id)` | 无 | 无 | 用户对作品标签的覆盖（`tags_json`），用于分组、筛选与本地搜索 |
| 32 | `novel_preferences` | `NovelPreferencesEntity` | `(site_id, media_id)` | 无 | `(site_id)` | 小说排版 3 级覆盖：全局 `"*"` → 按站（`media_id = ''`）→ 按书；由 `MIGRATION_15_16` 引入 |
| 33 | `novel_annotations` | `NovelAnnotationEntity` | `id`（自增） | 无 | `(site_id, media_id, chapter_id)`, `(created_at DESC)` | 小说书签/划线/笔记；`start_offset = -1` 表示无字符范围的书签；由 `MIGRATION_17_18` 引入 |
| 34 | `reading_sessions` | `ReadingSessionEntity` | `id`（自增） | 无 | `(media_kind ASC, started_at DESC)`, `(site_id, media_id, started_at DESC)` | 前台阅读时长区间（COMIC / SERIAL_COMIC / NOVEL），标题快照用于统计；由 `MIGRATION_17_18` 引入 |
| 35 | `feed_events` | `FeedEventEntity` | `id`（自增） | 无 | `(site_id, media_id)`, `(occurred_at)` | 端侧推荐事件流（`event_type` 取 `IMPRESSION` 曝光 / `PASS` 滑动划过 / `SKIP` 显式划走 / `BLOCK` 屏蔽）；仅存站点与作品标识，**不进入加密备份载荷**；曝光与滑动划过往期按 30 天保留窗与 5 万行上限滚动清理，显式划走保留 7 天，屏蔽行豁免过期并单独限制 2000 行；由 `MIGRATION_18_19` 引入 |

### 1.2 22 个 Domain Repository、隐私访问屏障与无痕统一写守卫

全部由 `coreDatabaseModule`（`core/database/src/main/kotlin/com/raven/app/core/database/CoreDatabaseModule.kt`）注册为单例，通过 `DatabaseTransactionRunner`（生产实现 `RustConnectionTransactionRunner`，提供 `invoke` 与 `runWithoutFtsTriggers`）抽象事务边界，便于 JVM 单元测试注入假实现。

- **无痕模式 DB / 缓存层统一写守卫**：
  - `SettingsDataStore` 维护内存镜像 `_incognitoMode` 与 `_incognitoSiteIds`，对外提供 `isIncognitoForSite(siteId)` / `isIncognitoForSiteAsync(siteId)`（合并全局无痕 `incognito_mode` 与按站自动无痕 `incognito_site_ids`）。
  - 小说阅读器在读取无痕策略后才决定是否自动缓存章节和预取下一章。无痕期间仅更新界面位置，退出时不会补写无痕位置。用户主动发起的离线下载保持可用。
  - 在 `:core:database` 层统一注入 `HistoryRepository`、`SearchHistoryRepository`、`BrowsePositionRepository`、`MediaTagCacheRepository`、`NovelAnnotationRepository`、`ReadingSessionRepository`、`FeedEventRepository` 与 `LikeRepository` 的写入口作为最终防线（仅撤销删除等用户显式恢复操作通过 `bypassIncognito = true` 放行）；无痕态切站与探索筛选仅留存在 `SettingsDataStore` 内存叠加层，不写 `ACTIVE_SITE_ID` 与 `site_explore_filter_<siteId>`。
  - 在 `:core:media` 层：`PlayerSessionController` / `PlayerMediaSourceAssembler` 强制关闭流式缓存与 Seek 缓存写盘（`streamCacheEnabled && !incognito`、`seekCacheEnabled && !incognito`）；`GalleryPageRepository` 在无痕态改走纯内存瞬态 `incognitoCache`（支持 `clearIncognitoCache()`），不向磁盘写入图集 JSON/链接/图片缓存。
- **私密空间屏障（`PrivateLibraryAccess`）**：统一过滤隐藏站点与隐藏片单（含 `DownloadStateRepository`、`LibrarySearchRepository` 的多站智能片单二次过滤与未读连载 `HIDDEN_LIBRARY_CTE`）；`duringRestore` 具备 `try/finally` 异常复位，杜绝恢复超时永久锁死资料库。

| Repository | 负责表 / 存储 | 核心业务规则 |
| :--- | :--- | :--- |
| `HistoryRepository` | `watch_progress`, `reading_progress` | 内置 `CompletionPolicy`（短视频 `<= 40s` 播满算完、长视频余 `< 20s` 算完）与无痕写守卫；每次写入自动裁剪超 500/站的历史记录 |
| `FavoriteRepository` | `favorites` | 跨站/单站收藏切换、存在性流订阅与按 `FavoriteKind` 筛选 |
| `ShelfRepository` | `shelves`, `shelf_items`, `smart_shelves` + 关联 DAO | 保护内置 `watch-later` 不可删除改名。`observeCatalog()` 共享节流热流，并为智能片单提供已缓存标签。 |
| `BookmarkRepository` | `page_bookmarks`, `time_bookmarks`, `image_favorites` | 管理页码/时间戳书签与 1-based 单图收藏；维持 `20,000` 单图上限 |
| `SubscriptionRepository` | `tag_subscriptions`, `saved_searches`, `update_inbox`, `series_follows`, `inbox_dismissed` | 管理标签订阅排序/智能周期、保存搜索、追更与更新收件箱；批量 upsert 按 500 参数分片且保留 `isRead = true` |
| `SearchHistoryRepository` | `search_history` | 按站点维护最近 30 条搜索记录，受无痕写守卫保护 |
| `DownloadStateRepository` | `download_items` | 为下载引擎与 UI 提供统一 SQLite 投影（含 `pinned_keep` 保护字段与 `PrivateLibraryAccess` 可见性过滤） |
| `BrowsePositionRepository` | `browse_positions` | 持久化最近 32 个列表滚动位置与页码锚点，受无痕写守卫保护 |
| `TagDictionaryRepository` | `tag_translations` | 合并远程/用户标签翻译并维护本地词典运行时快照 |
| `MediaTagCacheRepository` | `media_tag_cache` | 按作品读写标签 JSON 缓存，供片单条件筛选和推荐使用，受无痕写守卫保护 |
| `LikeRepository` | `media_likes` | 本地点赞/取消点赞（原子事务）、按站点/全库订阅点赞流，并通过 `LikeRecommendationEngine` 计算加权标签偏好；写入受无痕写守卫保护，取消点赞与清空始终放行 |
| `SeriesSkipRuleRepository` | `series_skip_rules` | 持久化本地离线片头/片尾跳过规则（不触发外网请求） |
| `LibrarySearchRepository` | `library_search_fts`, `smart_shelves` | 封装 FTS4 全文检索并在私密空间锁定时对多站 `smart_shelves.filter_json` 命中项做二次可见性校验 |
| `PreferencesRepository` | `SettingsDataStore`, `playback_preferences`, `reader_preferences` | 偏好统一门面：解析 2 级播放偏好与 3 级阅读偏好合并生效值，并代理无痕/保留策略设置 |
| `BackupDataRepository` | 便携数据表 + `backup_restore_journal` + `SettingsDataStore` | 同一互斥锁串行化导出与恢复；恢复全程包在 `privateLibrary.duringRestore` 屏障与 `transactionRunner.runWithoutFtsTriggers` 单一 SQLite 事务内（先卸载 FTS 触发器 → 合并写库 + 写恢复日志 → 批量重建 FTS 索引 → 重装触发器）；**严禁在 SQLite 事务提交前修改 `SettingsDataStore`**，事务失败时全量回滚且 DataStore 保持原封不动 |

### 1.3 `SettingsDataStore` 固定偏好与动态站点键

- `SettingsKeys.kt` 声明 **71** 个由 `KEY_*` 常量命名的固定偏好字段和 **2** 类动态站点键。`SettingsDataStore.kt` 提供读写入口，两个文件均位于 `core/database/src/main/kotlin/com/raven/app/core/database/datastore/`。
- **首入引导可见性**：`seen_tutorials` 键缺失时的语义由安装态决定——全新安装视为「未读」（各引导在对应界面出现一次），从旧版本升级视为「已读」（不打扰老用户）。安装态由 `RavenInstallState` 依据系统包信息的首次安装时间与最后更新时间判定（两者相同即全新安装），探测失败按升级处理。
- 带恢复 ID 的偏好恢复会在同一次 DataStore 写入中保存 `applied_backup_restore_id`，供重试识别已经应用的恢复。`discovery_scope` 和 `discovery_interest` 是 `DiscoverySettings` 的本地键。
- **持久化文件**：`raven_settings.preferences_pb` 损坏时由 `ReplaceFileCorruptionHandler` 重置偏好。若主 PIN 仍存在且没有保存明确的停用设置，应用保持锁定，只接受主 PIN 或已启用的生物识别。暂时的 `IOException` 仍按读取场景报告或重试。
- 主页面和播放器在窗口创建时启用 `FLAG_SECURE`。锁状态未初始化、数据目录被独占、使用应急偏好、处于锁定或已解锁私密空间时，普通防截屏开关不能解除保护。生物识别只接受当前会话发起的有效回调。锁状态或授权变化后，旧回调不能解锁或覆盖当前错误提示。
- `SettingsPortableBackup.kt` 维护 `PORTABLE_BACKUP_KEYS` 的 **40** 项。设备本地存储根、引导已读状态、WebDAV 本地同步元数据、主/访客 PIN 与站点凭证保留在本机。
- **WebDAV 边界**：DataStore 仅保存 `webdav_last_sync_at` 和 `webdav_auto_sync_state`；服务器地址、账号、密码、备份口令、远端文件名与自动同步开关由 `WebDavCredentialStore` 使用 AndroidKeyStore AES-256-GCM 加密保存。

| # | Key 名称 | 值类型 | 默认值 | 可跨设备备份 (`PORTABLE_BACKUP_KEYS`) | 说明与约束 |
| :-: | :--- | :--- | :--- | :-: | :--- |
| 1 | `active_site_id` | `String` | `"hanime1"` (`SiteId.HANIME1`) | 是 | 当前选中站点 ID（无痕态仅更新内存叠加层） |
| 2 | `startup_default_site_id` | `String` | 键缺失 = 记住上次使用 | 是 | 冷启动默认站点；仅进程启动应用一次 |
| 3 | `pinned_site_ids` | `String` (JSON 数组) | `"[]"` | 是 | 置顶站点列表，自动去重 |
| 4 | `dynamic_site_sorting` | `Boolean` | `true` | 是 | 首页站点是否按打开频次动态排序 |
| 5 | `cross_search_site_ids` | `String` (JSON 数组) | `"[]"` | 是 | 跨站搜索勾选站点（兼容读取逗号分隔旧值） |
| 6 | `site_open_counts` | `String` (JSON map) | `"{}"` | 否 | 站点打开次数（无痕态跳过递增） |
| 7 | `section_open_counts` | `String` (JSON 嵌套 map) | `"{}"` | 否 | 站点内各分区打开次数（无痕态跳过递增） |
| 8 | `translate_tags` | `Boolean` | `true` | 是 | 是否开启标签中文词典翻译 |
| 9 | `auto_fullscreen` | `Boolean` | `false` | 是 | 仅手动起播可自动全屏；自动播放/连播绝不触发 |
| 10 | `preferred_quality` | `String` | `"auto"` | 是 | 首选画质（如 `"auto"`, `"1080p"`, `"720p"`） |
| 11 | `default_playback_speed` | `Float` | `1.0f` | 是 | 默认播放倍速，钳制在 `0.25f..3.0f` |
| 12 | `stream_cache_enabled` | `Boolean` | `false` | 是 | 是否启用 512 MiB 在线流式缓存（无痕态强制禁用写盘） |
| 13 | `seek_cache_enabled` | `Boolean` | `true` | 是 | 是否启用会话级 MP4/HLS Seek 缓存（无痕态强制禁用写盘） |
| 14 | `download_unmetered_only` | `Boolean` | `false` | 是 | 仅在非计量网络下载 |
| 15 | `offline_cleanup_days` | `Int` | `0` (`OFF`) | 是 | 离线自动清理过期天数（`0` / `7` / `14` / `30`） |
| 16 | `series_auto_cache_count` | `Int` | `2` | 是 | 追更连载自动预缓存未读话数，钳制在 `1..5` |
| 17 | `download_view` | `String` (JSON) | `RECENT` / `NONE` / `false` | 是 | 下载排序、分组与标签匹配展示偏好 |
| 18 | `storage_location` | `String` | `PRIVATE` | 否 | 当前生效的下载存储根（设备相关） |
| 19 | `pending_storage_location` | `String` | `""`（映射为 `null`） | 否 | 待下次冷启动生效的存储根 |
| 20 | `reduce_transparency` | `Boolean` | `false` | 是 | 降低半透明材质/视觉透明度 |
| 21 | `ui_sound_effects_enabled` | `Boolean` | `true` | 是 | 是否启用界面音效 |
| 22 | `auto_update_check` | `Boolean` | `true` | 是 | 是否启用 12 小时自动检查更新 |
| 23 | `site_switch_tutorial_seen` | `Boolean` | `false` | 否 | 站点切换引导状态；严格单次消费 |
| 24 | `seen_tutorials` | `String` (JSON 数组) | `"[]"` | 否 | 已读引导 ID 集合；键缺失时按安装态判定：全新安装视为未读（各出现一次），升级视为已读（不打扰） |
| 25 | `tag_dict_auto_sync` | `Boolean` | `true` | 是 | 是否自动同步标签词典 |
| 26 | `tag_dict_etag` | `String` | `""` | 否 | 标签词典 HTTP ETag |
| 27 | `tag_dict_release_tag` | `String` | `""` | 否 | 标签词典 Release 标记 |
| 28 | `tag_dict_updated_at` | `Long` | `0L` | 否 | 标签词典同步时间 |
| 29 | `block_tags_globally` | `Boolean` | `true` | 是 | 旧版屏蔽范围偏好，供备份兼容 |
| 30 | `blocked_terms_enabled` | `Boolean` | `true` | 是 | 旧版屏蔽总开关，供备份兼容 |
| 31 | `autoplay_video` | `Boolean` | `true` | 是 | 自动播放/连播开关，不覆盖“自动播放不自动全屏”规则 |
| 32 | `auto_continue_queue` | `Boolean` | `false` | 是 | 播放结束后是否自动续播队列 |
| 33 | `background_audio_playback` | `Boolean` | `false` | 是 | 是否允许后台音频播放 |
| 34 | `reader_tap_zones_enabled` | `Boolean` | `true` | 是 | 是否启用阅读器点击翻页区 |
| 35 | `reader_show_status_bar` | `Boolean` | `false` | 是 | 阅读器是否显示状态栏 |
| 36 | `reader_prefetch_pages` | `Int` | `3` | 是 | 向后预读页数，钳制在 `1..6` |
| 37 | `reader_memory_budget_mb` | `Int` | `24` | 否 | 屏外位图预算，钳制在 `16..96` MiB（按屏幕自适应推荐下限） |
| 38 | `reader_auto_split_wide_pages` | `Boolean` | `false` | 是 | 是否自动拆分宽图 |
| 39 | `image_load_concurrency` | `Int` | `3` | 否 | 图片加载并发，钳制在 `2..3` |
| 40 | `background_subscription_sync` | `Boolean` | `true` | 是 | 是否启用后台订阅更新同步 |
| 41 | `privacy_screen_secure` | `Boolean` | `false` | 否 | 是否在主页面/播放器窗口启用 `FLAG_SECURE` |
| 42 | `app_lock_enabled` | `Boolean` | `false` | 否 | 是否启用 PIN/生物识别应用锁 |
| 43 | `app_lock_timeout_seconds` | `Int` | `0` | 否 | 后台再锁定宽限秒数，钳制在 `0..3600` |
| 44 | `hidden_site_ids` | `Set<String>` | `emptySet()` | 是 | 私密空间隐藏站点集合（加密备份时以标准 JSON 数组编码） |
| 45 | `incognito_mode` | `Boolean` | `false` | 否 | 全局无痕模式；由 DB/缓存统一守卫阻断落盘 |
| 46 | `incognito_site_ids` | `Set<String>` | `emptySet()` | 是 | 按站点自动无痕集合；接入同一 DB/缓存无痕写守卫 |
| 47 | `webdav_last_sync_at` | `Long` | `0L` | 否 | 最近一次 WebDAV 同步的 epoch milliseconds |
| 48 | `update_notifications_enabled` | `Boolean` | `false` | 否 | 是否启用后台更新通知 |
| 49 | `webdav_auto_sync_state` | `String` (JSON) | 键缺失 = `WebDavAutoSyncState()` | 否 | 记录自动同步目标、远端资源标识与 ETag、本地快照指纹、冲突状态、失败次数及重试时间 |
| 50 | `legacy_portable_settings` | `String` (JSON) | 键缺失 = 无 | 否 | 旧版便携设置快照，仅用于一次性迁移合并 |
| 51 | `subtitle_font_scale` | `Float` | `1.0f` | 是 | 持久化字幕字号缩放（`0.5f..2.0f`） |
| 52 | `subtitle_bottom_margin_fraction` | `Float` | `0.08f` | 是 | 持久化字幕底部边距比例（`0.0f..0.30f`） |
| 53 | `subtitle_stroke_alpha` | `Float` | `0.75f` | 是 | 持久化字幕描边不透明度（`0.0f..1.0f`） |
| 54 | `default_resize_mode` | `String` | `"FIT"` | 是 | 持久化默认视频画幅模式 |
| 55 | `volume_boost_percent` | `Int` | `100` | 是 | `LoudnessEnhancer` 音量放大百分比（`100..200`） |
| 56 | `series_retention_max_chapters` | `Int` | `0`（不限） | 是 | 单连载最大保留已下载最新话数（`0` 为关闭，始终保护 `pinnedKeep`） |
| 57 | `auto_delete_read_chapters` | `Boolean` | `false` | 是 | 读完的连载章节是否自动清理离线缓存（始终保护 `pinnedKeep`） |
| 58 | `theme_mode` | `String` | `"DARK"` | 是 | 应用主题模式 |
| 59 | `dynamic_color_enabled` | `Boolean` | `false` | 是 | 是否启用动态配色 |
| D1 | `site_language_<siteId>` | `String`（动态前缀） | 键缺失 = `ALL` | 是（经 `siteLanguages` 字段） | 按站点语言偏好；设为 `ALL` 时移除该键 |
| D2 | `site_explore_filter_<siteId>` | `String`（JSON，动态前缀） | 键缺失 = 空筛选 | 否 | 按站点保存 `ExploreFilterState`；无痕态仅保内存、为空时移除 |

### 1.4 当前 Schema v20 与迁移链

Rust 按版本逐段升级。[Room 迁移测试](../core/database/src/androidTest/kotlin/com/raven/app/core/database/RavenTestDatabase.kt)通过操作 `507` 取得相同的 SQL，使用 `MigrationTestHelper` 对照导出的结构。各版导出的表结构位于 `core/database/schemas/com.raven.app.core.database.RavenDatabase/`（`1.json` … `20.json`）。

| 迁移 | 数据变化 |
|---|---|
| 1 → 2 | 创建标签译名、作品标签缓存及索引。 |
| 2 → 3 | 为片单条目和订阅更新增加查询索引。 |
| 3 → 4 | 创建 `media_likes` 并按点赞时间建立索引。 |
| 4 → 5 | 为 `shelf_items` 增加可空的 `completion_changed_at`；创建 `backup_restore_journal` 单行恢复日志表。旧条目继续根据原完成标志和观看、阅读历史判断。手动标记后，该条目按用户的选择显示。 |
| 5 → 6 | 增加 `series_follows` 以保存追更记录。 |
| 6 → 7 | 阅读进度增加作品 ID、标题和地址。旧连载的复合章节 ID 可直接恢复作品归属，仅含独立章节 ID 的记录在加载该作品目录时补全。 |
| 7 → 8 | 创建 `inbox_dismissed` 收件箱墓碑表，避免同步时已忽略条目重新出现。 |
| 8 → 9 | 为三级阅读偏好增加色彩滤镜、强度和自动裁边字段。创建并回填 `library_search_fts`，安装源表同步触发器。 |
| 9 → 10 | 为 `smart_shelves` 增 `filter_json`、`time_bookmarks` 增 `end_position_ms`、`reader_preferences` 增自动滚动与跨页列、`shelves` 增 `is_hidden`、`series_follows` 增 `auto_download`、`download_items` 增 `pinned_keep`；创建 `local_media_metadata` 并挂载 FTS 触发器。 |
| 10 → 11 | 为 `tag_subscriptions`（`last_checked_at`, `avg_update_interval_ms`, `next_check_after_ms`）与 `series_follows`（`avg_update_interval_ms`, `next_check_after_ms`）增加智能周期预测列；为 `reader_preferences` 增加 `spread_page_shift`、`tap_zone_preset`、`strip_page_gap_dp`、`smart_edge_background`、`auto_webtoon_detect`；创建 `series_skip_rules`；重建 `library_search_fts`（增加 `notindexed=sync_key` 并修正 `image_favorites` 1-based 页码索引）。 |
| 11 → 12 | 保存搜索改为逐站记录首次成功。旧版多站搜索从收件箱及已忽略记录识别曾成功的站点，其余站点首次返回时静默建立基线。重建观看进度的搜索索引和触发器以识别音声音轨。 |
| 12 → 13 | 为 `download_items` 增加可空的 `is_site_download`。视频下载写入原站文件或播放流的选择。旧条目保留原有数据，来源仍可空。 |
| 13 → 14 | 增加收藏夹 `favorite_folders`/`favorite_folder_items` 多对多关系、逐作品作者覆盖 `media_author_overrides`，并为标签缓存补充作者列。 |
| 14 → 15 | 增加逐作品标签覆盖表 `media_tag_overrides`，本地覆盖该作品的站点标签缓存。 |
| 15 → 16 | 为 `playback_preferences` 增加持久化字幕偏移；创建逐书阅读排版表 `novel_preferences`。 |
| 16 → 17 | 为 `download_items` 增加 `(status, priority, created_at)` 索引、为 `favorites` 增加 `(site_id, kind, added_at)` 索引，使查询排序与 DAO `ORDER BY` 对齐，避免临时 B-tree 排序。 |
| 17 → 18 | 创建 `novel_annotations`（书签/划线/笔记）与 `reading_sessions`（前台阅读时长）及对应索引；为 `reader_preferences` 增加 `background_palette`、`page_animation` 与可空 `tap_zone_actions`，NOT NULL 列带默认值。 |
| 18 → 19 | 创建 `feed_events` 端侧推荐事件流与 `(site_id, media_id)`、`(occurred_at)` 索引。新表仅追加、无历史行需要回填，且不进入加密备份载荷。 |
| 19 → 20 | 为 `download_items` 增加 `tags_json`（`TEXT NOT NULL DEFAULT '[]'`）保存离线下载标签快照，旧行默认空数组，无需回填。 |

后续表结构变更必须延续显式迁移，不得回退到破坏性重建：

1. 在 [Rust 迁移链](../rust/raven-parsers/crates/raven-core/src/database/schema.rs)增加确定性升级步骤，更新建库、版本校验、查询和写入。同步调整 Android 记录映射、测试夹具中的实体、DAO、版本和迁移语句计数。
2. 运行 `./gradlew :core:database:kspDebugTestFixturesKotlin`，检查 `core/database/build/roomFixtures/com.raven.app.core.database.RavenDatabase/` 中新版本的 JSON。逐项核对表、列、默认值、主键、外键、索引和 FTS。将核实的新文件加入历史目录，保留旧版文件不变。
3. 同步更新 Rust 引用的版本与身份、夹具的 `ROOM_IDENTITY_HASH` 和 [构建检查](../core/database/build.gradle.kts)的版本路径。运行 `:core:database:verifyRoomIsolation` 和 `:core:database:testDebugUnitTest`。
4. 在 `RavenDatabaseMigrationTest` 增加旧库升级和数据保留用例。用独立数据库测试包验证升级、中断恢复及两次重开，在隔离环境运行应用写入对照和旧版回读，分别记录结果。

---

## 2. 网络与图片层（`:core:network`）

### 2.1 共享连接池与 8 类主 `OkHttpClient`

- **实现路径**：`core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt`、`CoreNetworkModule.kt`、`NetworkQualifiers.kt`
- **核心架构约束**：整个应用仅持有 **1 个 `ConnectionPool(12, 5, TimeUnit.MINUTES)`**、**1 个 `Dispatcher()`**、**1 个 `32 MiB` HTTP 磁盘缓存（`cacheDir/http`）**、**1 个 `Ipv4FirstDns`**、**1 个 `SystemProxySelector`** 和 **1 个 `PeerTracker`**。全部 8 类主客户端（及内部的无重试/无重定向/无 Cookie 变体）均在启动时**预构建一次**，**严禁在任何模块（含 `:core:media`）新建独立 `OkHttpClient()` / `OkHttpClient.Builder()` 或按请求 `newBuilder().build()`**（已由 `scripts/check-redlines.ps1` 全仓静态门禁守护）。

| Koin Qualifier / 属性 | 属性名 | Connect / Read / Call 超时 | CookieJar | HTTP 磁盘缓存 | 重定向 / 特殊拦截器 | 典型消费者 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `NetworkQualifiers.PAGE` (`"page"`) | `pageClient` | `5s / 12s / 25s` | `SiteCookieJar` | `32 MiB` | `cookieEpochGuard` → `SiteRequestHeaderInterceptor` → `credentialGuard` | 站点 HTML 列表/详情页解析 (`SiteHttpClient`) |
| `NetworkQualifiers.API` (`"api"`) | `apiClient` | `5s / 15s / 25s` | `SiteCookieJar` | `32 MiB` | `cookieEpochGuard` → `SiteRequestHeaderInterceptor` → `credentialGuard` | 站点 JSON/REST API |
| `NetworkQualifiers.IMAGE` (`"image"`) | `imageClient` | `5s / 30s / 无限制 (0)` | `SiteCookieJar` | 无 | `cookieEpochGuard` → `SiteRequestHeaderInterceptor` → `SiteImageTransportUnwrapInterceptor` → `credentialGuard` | Coil 3 单例 `ImageLoader`、`GalleryPageRepository` |
| `NetworkQualifiers.MEDIA` (`"media"`) | `mediaClient` | `5s / 30s / 无限制 (0)` | `SiteCookieJar` | 无 | `cookieEpochGuard` → **`SiteRequestHeaderInterceptor` 先于 `MediaRedirectCache`（应用 + 网络双拦截器）** → `credentialGuard` | Media3 `MediaTransportDataSourceFactory` |
| `NetworkQualifiers.PROBE` (`"probe"`) | `probeClient` | `3s / 4s / 5s` | `CookieJar.NO_COOKIES` | 无 | `followRedirects(false)`、`retryOnConnectionFailure(false)` | `NetworkDiagnostics` 探活、镜像健康检测 |
| `NetworkQualifiers.LAN` (`"lan"`) | `lanClient` | `3s / 5s / 8s` | `CookieJar.NO_COOKIES` | 无 | `Proxy.NO_PROXY`、`followRedirects(false)`、零站点请求头装饰 | `LanCastManager` 局域网 DLNA/UPnP 投屏（复用主连接池） |
| `RavenOkHttpPool.externalApiClient` | `externalApiClient` | `5s / 15s / 25s` | `CookieJar.NO_COOKIES` | 无 | `followSslRedirects(false)`、零站点 Cookie/拦截器 | `RavenUpdater` 元数据、`WebDavSyncClient`、`FeedbackClient`、词典/镜像清单同步 |
| `RavenOkHttpPool.externalDownloadClient` | `externalDownloadClient` | `5s / 30s / 无限制 (0)` | `CookieJar.NO_COOKIES` | 无 | 无总超时、零站点 Cookie/拦截器 | `RavenUpdater` APK 下载、外部大文件下载 |

### 2.1.1 原生传输归属现状（全量 Rust 传输收口）

生产代码已全部切换至共享 Rust HTTP/HTTPS 流式传输内核（`rust/raven-parsers/src/network/transport_v2.rs` + `:core:common` 的 `NativeHttpBridge` + `:core:network` 的 `RavenHttpClient`），`tools/plugin-bench/check-rust-boundary.ps1 -Strict` 的 `java_network` 边界违规已清零至 **`0`**。

- **统一内核模式（`NativeHttpBridge.MODE_*`）**：
  - `MODE_PUBLIC_HTTPS`（0）：匿名 GET/HEAD，公开请求头白名单，仅 HTTPS；
  - `MODE_EXTERNAL_EXCHANGE`（1）：无 Cookie，显式 `Authorization` / 写方法头，仅 HTTPS；
  - `MODE_SITE_AUTH_HTTPS`（2）：允许站点 `Cookie` / `Authorization`（标记 sensitive），仅 HTTPS；
  - `MODE_SIGNED_ORIGIN_ISOLATED`（3）：禁用代理、重定向与重试，强制公网 IP 与独立连接池，仅 HTTPS；
  - `MODE_LAN_OR_LOOPBACK_HTTP`（4）：仅允许回环与局域网/链路本地 IP 的无代理 `http://`（投屏、回环测试等）。
- **纵深防御不变量**：
  - `SiteHttpRequest.allowCookies == false` 或 `RequestSessionScope.ISOLATED` 强制走 `CookieJar.NO_COOKIES`；
  - 跨源重定向自动剥离凭据头并恢复原始 `User-Agent`，同源重定向按最新 `CookieJar` 重载；
  - `CopyDirectNetwork` 的 `directRouteOnly` 守卫在允许名单外 host、关闭直连路由或 3xx 跳往允许名单外站点时立即 fail-closed 拦截（即使 `followRedirects = false`）；
  - `RavenHttpClient` 与 `:tools:site-canary` 的 `CanaryHttpClient` 共享同一 `NativeHttpBridge`；独立 `CURRENT_GENERATION_V2` 避免旧代次清理误伤活跃请求。
- **生产零 `OkHttpClient` / 零 `Room` 写路径**：
  - 全部 `:core:network`、`:core:media`（含 `RustMediaDataSource` 与 `RustCoilNetworkClient`）、`:feature:*`、`:app` 与 `:tools:site-canary` 生产路径均不再构建 `OkHttpClient`；
  - `:core:database` 生产 DI 全切 Rust SQLite + `SettingsPreferenceImport`（op `567` proto3 解码器），主查询和写入直接绑定 Rust SQLite。Room 建库、迁移对照和代码生成留在测试侧。数据库模块的生产编译与运行依赖均不含 Room 和 AndroidX SQLite。WorkManager 自己的任务库仍使用 Room。
  - 交互式 WebView（4 条已登记平台桥）继续沿用系统 WebView 网络栈。

| 业务流 | 客户端 | 执行引擎 | 状态 |
| :--- | :--- | :--- | :--- |
| 站点页面读（kind=PAGE） | `pageClient` | Rust `transport_v2` | 已全量迁入 |
| 站点接口读（kind=API） | `apiClient` | Rust `transport_v2` | 已全量迁入 |
| 站点写与认证请求（`SITE` / `ISOLATED`） | `RavenHttpClient` 对应变体 | Rust `transport_v2`（Sensitive 头 + 逐跳凭据/Cookie 守卫） | 已全量迁入 |
| 签名源隔离请求 | `signedSiteClient` / `siteOriginCalls` | Rust `transport_v2` `MODE_SIGNED_ORIGIN_ISOLATED` | 已全量迁入 |
| 拷贝直连（物理非 VPN 网卡） | `NetworkBoundClients` | Rust `transport_v2`（Android `android_setsocknetwork` + `tokio_rustls` + `hyper`） | 已全量迁入 |
| 封面与图库图片（Coil、`GalleryImageFetcher`） | `imageClient` / `RustCoilNetworkClient` | Rust `transport_v2`（`NoImageRedirects` + 443 原图校验） | 已全量迁入 |
| 视频与音频播放（Media3） | `mediaClient` / `RustMediaDataSource` | Rust `transport_v2`（无上限流式 206 `Range`） | 已全量迁入 |
| 媒体与音频离线下载 | `mediaClient` / `externalDownloadClient` | Rust `transport_v2` | 已全量迁入 |
| 局域网投屏中继 | `lanClient` / `lanCastClient` | Rust `transport_v2`（`lanMode` / `publicOnly`） | 已全量迁入 |
| 外部公开与认证写（Updater、WebDAV、Feedback、DLsite、词库、目录同步） | `externalApiClient` / `externalDownloadClient` | Rust `transport_v2` | 已全量迁入 |
| 站点金丝雀 CLI | `CanaryHttpClient` | Rust `transport_v2`（经 `NativeHttpBridge`） | 已全量迁入 |
| 超分模型与引擎（`UpscaleModelManager`、`UpscaleEngineInstaller`） | `imageClient` | Rust HTTPS，流式下载并校验 SHA-256 | 已迁（匿名公开） |
| 站点目录与基础包签名更新通道（`SignedChannel`） | 隔离的外部客户端 | `executeExternalPublicGet` 允许匿名 HTTPS 经 `PublicHttpTransport` 读取，禁用 Cookie、认证器与自动跳转。保留同源检查和 ETag。原生层使用 `limit=0`，由通道探读上限外一个字节并按原规则拒绝超限响应 | 已迁（匿名公开） |
| 反馈（`FeedbackClient`） | `externalApiClient` | Rust HTTPS POST，保留 multipart 表单与可选日志 | 已迁 |
| WebDAV 备份（`WebDavSyncClient`） | `syncClient` | Rust HTTPS PROPFIND / HEAD / GET / PUT，显式 Basic 认证。宿主手动检查同源跳转，条件请求遇跳转即报冲突，写入仅可在同源 307 / 308 后保留方法和正文 | 已迁 |
| 镜像清单同步 | 外部客户端 | OkHttp | 未迁 |
| 站点挑战回退 | `ChallengeFallbackHttpClient`（包装 `HttpClientAdapter`） | 随被代理的请求种类 | 未迁 |
| 第三方 TTS 合成（`NovelApiTtsSynthesizer`） | `apiClient` | Rust HTTPS POST，显式 Bearer 认证，保留音频与 JSON 错误检查 | 已迁 |
| 登录与浏览器验证页面 | 系统 WebView | WebView 自带网络栈 | 按计划单列，不纳入迁移 |
| 挑战页同源 fetch（站点业务读走 WebView 栈） | 系统 WebView | WebView 自带网络栈（注入 `fetch(url, {credentials:"include"})`） | 未迁（计划禁止用 WebView 偷做常规业务请求） |

其它要点：

- 逐类归属核对表（原生 / OkHttp / 不适用 / 未测）见 [docs/superpowers/acceptance/P3/20261222/transport-ownership-checklist.md](superpowers/acceptance/P3/20261222/transport-ownership-checklist.md)。

- 拷贝双站直连开启时 `CopyDirectNetwork` 会移除 `PublicHttpTransport`：原生传输自行建连，无法继承 `Network.getSocketFactory()`，直连流量因此留在 OkHttp。
- 原生连接池按网络代次隔离：网络或代理变更时 `NetworkMonitor.invalidateRoute()` 调用 `NativePublicHttp.evictIdle()`，Rust 侧推进代次并丢弃旧代次客户端，下一次读取重建 TLS 会话与 DNS 结果。
- 原生读自行完成 TLS、代理 CONNECT、gzip 解压、读超时与长度上限；宿主不再二次解压。
- 原生读的重试与 OkHttp 对齐：只有连接阶段失败（尚未收到响应头）且请求允许重试、并且走直连路由时才重试一次；已经开始传输正文的读取、代理隧道失败都不重放。
- 原生读改为后台任务增量交付：`openV1` 在当前调用线程完成请求校验与信任根加载后，把整次读取交给 Rust 运行时线程；响应头与正文块经有界队列（4 个事件）由 `nextV1(handle, waitMs)` 按需拉取，单个正文块不超过 64KB。读取结束、失败、调用方关闭或请求取消时，`closeV1` 移除句柄并中止后台任务；宿主每 50ms 轮询一次取消标记，覆盖 OkHttp 调用取消与上层协程取消。
- 请求级超时跨跳共享：请求包携带本跳剩余的调用超时，原生在响应头与每个正文块投递前判定该预算，因此停滞的正文不会越过请求超时；读超时仍然单独生效并保留「超时」分类。流式正文不把整包字节一次性放在原生内存里，`ResponseBody.contentLength()` 返回 `-1`，长度上限仍由 Rust 在读取过程中执行，Kotlin 侧再按同一上限兜底。
- 仅 `SITE` 作用域且允许 Cookie 时，响应头到达即保存站点 Cookie（与 OkHttp 的 `BridgeInterceptor` 一致）。即使正文随后截断失败，响应头里的 `Set-Cookie` 也已经落库。页面读取的消费方仍通过 `NativePublicBody.readBounded` 在 Kotlin 侧收集为 `ByteArray`（保持 `SiteHttpResponse` 契约，并避免再经 JNI 走一遍 Rust 整包读取），真正边读边消费的媒体与下载链路留给后续阶段。

### 2.2 DNS、代理与网络路由感知

#### 拷贝站点直连

“设置 → 站点与网络 → 网络诊断 → 拷贝站点直连”仅保存在本机，默认关闭。启用后，拷贝漫画和拷贝轻小说的已知 HTTPS 主站、API、镜像和图片域名会看到本机网络的出口 IP。其他站点继续使用原有网络设置，VPN 是否覆盖这些应用流量取决于系统和 VPN 自身的配置。

[Android 分流适配](../core/network/src/main/kotlin/com/raven/app/core/network/CopyDirectNetwork.kt)要求显式站点身份和域名同时匹配，仅接受 HTTPS 默认端口。无站点身份、其他站点复用同一域名、未列入的动态节点和第三方备用站点均不取得直连权限。独立签名插件仍使用已有的隔离通道。直连途中遇到范围外的重定向会停止，禁止把直连权限传至其他网站。

程序被动监听已验证的非 VPN 网络，优先选择以太网、Wi-Fi，其次为已连接的移动网络。DNS 和连接均经同一个 [Android Network](https://developer.android.com/reference/android/net/Network) 创建。每个物理网络的客户端复用原有凭据保护、超时和调度器，使用独立的 DNS 缓存及连接池。直连请求停用共享 HTTP 缓存和会自行建连的 Rust HTTPS 传输，Rust 请求规划和解析仍工作。切换开关或更换物理网络时会淘汰原直连客户端，已开始传输的请求不会重放。

VPN 必须[允许应用选择其他网络](https://developer.android.com/reference/android/net/VpnService.Builder#allowBypass())。应用不会变更系统设置、停止 VPN 或绑定整个进程。缺少可用的物理网络时，直连请求失败，可关闭开关恢复跟随系统。

#### 系统默认路径

- **`Ipv4FirstDns`**：对 `Dns.SYSTEM.lookup(hostname)` 返回的列表执行稳定排序，把所有 `Inet4Address` 排在 `Inet6Address` 之前。既能规避双栈站点（如 `everia.club`）AAAA 记录超时黑洞，又保留纯 IPv6 环境下的连通能力。
- **`SystemProxySelector`**：委托系统 `ProxySelector.getDefault()`（兼容系统 Wi-Fi 代理与 PAC）；当系统返回代理列表时，仅返回**首个代理**（若无则返回 `Proxy.NO_PROXY`），**代理不可达时不静默降级 `DIRECT`**，避免意外绕过用户代理策略。
- **`NetworkMonitor`**：
  - 同时注册 `ConnectivityManager.registerDefaultNetworkCallback` 与 `Proxy.PROXY_CHANGE_ACTION` 广播接收器。
  - 任意默认网络切换、能力变化或系统代理变化时：立即递增 `routeEpoch: StateFlow<Long>`、调用 `connectionPool.evictAll()` 清理旧路由死连接、通知监听器（如 `LinkSpeedEstimator` 重置带宽估计），并更新 `isMetered` 与 `isConnected`。
  - 提供 `currentRouteKey(urls)` 组合 `(networkHandle, routeEpoch, proxyDescriptions)`，供缓存/探测隔离使用。

### 2.3 协程限速、`MediaRedirectCache`、`SiteCookieJar` 与 `SiteHttpClient`

```mermaid
sequenceDiagram
    participant Plugin as SitePlugin (纯 JVM)
    participant Client as SiteHttpClient
    participant Vault as SessionVault (authEpoch)
    participant Pacer as HostPacer (Coroutine Mutex)
    participant OkHttp as OkHttpClient + SiteCookieJar

    Plugin->>Client: get / post (HttpRequestSpec)
    Client->>Vault: 记录 epochBefore = authEpoch(siteId)
    Client->>Pacer: awaitSlot(host, kind) [无 Thread.sleep]
    Client->>Vault: 校验 authEpoch(siteId) == epochBefore
    Client->>OkHttp: executeCancellable()
    OkHttp-->>Client: HttpResponse
    Client->>Vault: 再次校验 authEpoch(siteId) == epochBefore
    Client-->>Plugin: 返回响应或抛出 SiteException
```

- **`HostPacer`**（`core/network/.../HostPacer.kt`）：
  - 基于每个 Host 独立的协程 `Mutex` + `delay()` 实现非阻塞节流（**零 `Thread.sleep`**）。
  - 节流与限流冷却策略全部由站点插件声明的 **`SitePacingPolicy`**（`paceMediaRequests`、`rateLimitCooldownMs`）及 `SiteNetworkProfile`（`pageIntervalMs` 默认 `400ms`、`imageIntervalMs` 默认 `150ms`）驱动，`:core:network` 内零站点 ID/域名硬编码。
  - [Rust 操作 658](../rust/raven-parsers/crates/raven-core/src/network/pacing.rs)按请求方法、账号代次是否存在和显式凭据头是否存在决定并发资格。匿名 `GET` 或 `HEAD` 读取非图片的 `PAGE`、`API` 时，空闲主机可立即发出一批请求。间隔不超过 500ms 时为 3 个，501–999ms 为 2 个，至少 1000ms 时逐个放行。账号请求、显式凭据、写入、图片与媒体不使用匿名并发额度。
  - 收到 429 后，操作 `43` 将冷却时长限制为最多 15 分钟。`658` 只延长已有冷却，截止时间加法饱和到整型上限。等待中的请求发现冷却版本变化后重新预约。`42` 在冷却结束后 60 秒内仍逐个放行。
- **逐跳凭据检查**由 [Rust 操作 657](../rust/raven-parsers/crates/raven-core/src/network/credentials.rs)决定，宿主在本地读取会话和修改请求头。决策报文仅含事件名和布尔状态。
  - 站点启用验证会话时，普通请求清理旧验证 Cookie，再按请求来源、代次和签发源决定是否补入有效值。过期账号请求不得借用新会话。独立登录保留调用方提供的候选 Cookie，禁止合并已存会话。
  - 请求规划、浏览器请求头、HTTP 响应分类和失败映射的 Kotlin 参考实现仅用于[对照测试](../core/network/src/test/kotlin/com/raven/app/core/network/HttpPolicyReference.kt)。默认构建要求 Rust 返回有效决策。
- **HTTP 响应处理**由 [Rust 操作 656](../rust/raven-parsers/crates/raven-core/src/network/http_redirect.rs) 与 [623](../rust/raven-parsers/crates/raven-core/src/network/http_cache.rs) 协作。
  - 在启用磁盘缓存的客户端中，命中可用缓存时直接读取。仅允许读缓存时可使用已有过期条目，缺失则返回 504。常规过期条目发起网络验证，304 命中后合并响应头并复用正文。
  - 允许跳转时最多跟随 20 次。307、308 保留方法与请求体。300、301、302、303 保留 GET 和 HEAD，其他方法改为无请求体的 GET。图片限制、禁止重放、直连范围、协议变化和 HTTPS 降级检查先于实际跳转。
- **`MediaRedirectCache`**（`core/network/.../MediaRedirectCache.kt`）：
  - 缓存上限 **256 条**、TTL **30 分钟**的 LRU 缓存，仅对 `SiteRegistry.isRegisteredSiteHost(host)` 的站内源地址生效。
  - 两条客户端路径通过同一入口查询直链。仅允许请求策略接受重定向的非隔离 GET 或 HEAD 参与，仍需通过站点来源检查。命中时改写为 CDN 地址并在跨主机时清除凭据头。
  - CDN 返回 403、404 或 410 时只失效本次命中的条目。[Rust 操作 604](../rust/raven-parsers/crates/raven-core/src/network/recovery.rs) 仅在允许重试、账号代次仍匹配且请求未取消时指示记录诊断并回源。跨主机成功响应在账号代次仍匹配时回填。
- **`SiteCookieJar`**（`core/network/.../SiteCookieJar.kt`）：
  - **严格域隔离**：仅对 `SiteDescriptor.matchesHost(host)` 匹配的站点主域名读写 Cookie；`mediaDomains`、`apiHosts`、CDN 与 GitHub 更新域名永远不会收到或写入站点 Cookie。
  - **作用域保真编码**：在 `SessionVault` secret `__raven_okhttp_cookie_jar_v1` 中区分 Host-only（`h\u0001<host>\u0001<raw>`）与 Domain Cookie（`d\u0001<raw>`），并与平铺 Cookie Map 及 `authEpoch` 双向同步。
  - **默认 Cookie 自动注入**：每次发包自动合并 `AuthProvider.defaultCookies(host)`（如 E-Hentai 的 `nw=1`）。
- **`SiteHttpClient`**：实现 `:core:site-spi` 的 `HttpClientAdapter`，在上述 **3 个检查点**校验 `authEpoch`（防止登出/换号时旧请求回写污染），并通过 `SiteHttpErrorMapper` 将 HTTP 状态码/TLS/超时异常映射为标准 `SiteException`。

### 2.4 单实例 Coil 3 `ImageLoader` 与 `NetworkDiagnostics`

- **实现路径**：`core/network/src/main/kotlin/com/raven/app/core/network/RavenImageLoaderFactory.kt`
- **单实例设计**：`RavenApplication` 实现 `SingletonImageLoader.Factory` 并注入 Koin 中唯一的 Coil 3 `ImageLoader`（彻底替代旧版 19 个按站重复创建的 ImageLoader Map）：
  - 网络层：复用 `NetworkQualifiers.IMAGE`（无全请求超时）。
  - 缓存预算：内存缓存 **48 MiB**，磁盘缓存 **64 MiB**（`cacheDir/coil-covers`）。
  - 动图解码：API 28+ 自动使用 `AnimatedImageDecoder`，低版本回退 `GifDecoder`。
- **站点分区与安全剥离**：
  - `SiteImageHeadersInterceptor` 读取 `RavenImageExtras.SiteIdKey`，为该站点自动注入 UA / `Referer` / `Sec-Fetch-*` 头，同时**显式剥离 `Authorization` 与 `Cookie`**，并将内存/磁盘缓存 Key 统一改写为 `"<siteId>|<url>"`（配合 `SitePartitionedUriKeyer` / `SitePartitionedStringKeyer`），杜绝跨站防盗链与缓存串图。
  - Compose 侧加载远程封面/缩略图时，必须透传 `siteId`：

```kotlin
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.raven.app.core.network.ravenSiteId

AsyncImage(
    model = ImageRequest.Builder(context)
        .data(item.coverUrl)
        .ravenSiteId(item.siteId)
        .build(),
    contentDescription = item.title,
)
```

- **`NetworkDiagnostics`**（`core/network/.../NetworkDiagnostics.kt`）：
  - `snapshot()`：同步读取当前网络状态、代理描述、`PeerTracker.lastPeer`、`routeEpoch`、`isMetered` 与近期 `RateLimitLog`。
  - `diagnose(targetUrl)`：使用 `probeClient`（无缓存、无 Cookie、短超时）发起实时探活，返回结构化 `NetworkDiagnosticReport` 供设置页网络诊断面板展示。

---

## 3. 视频播放内核（`:core:media/playback` + `:feature:player` + `:app`）

### 3.1 `PlayerSessionController` 核心职责

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/playback/PlayerSessionController.kt`
- **职责边界**：`PlayerSessionController` 管理 `ExoPlayer` 生命周期、A-B 循环、播放倍速、卡顿追踪与过期直链单次刷新。`PlayerMediaSourceAssembler` 负责在线 MP4/HLS、离线和本地媒体源与 Seek 缓存。`PlayerTrackSelectorBridge` 负责音轨和字幕选项及切换。
- **换流与缓冲**：切换清晰度时复用同一 `ExoPlayer` 和视频表面。`BufferPlan` 记录选流使用的缓冲档位，内核使用统一的 `LoadControl`。

### 3.2 4 重 `SimpleCache` 严格隔离策略（`DownloadCaches`）

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/playback/DownloadCaches.kt`、`HlsSeekSession.kt`

```mermaid
flowchart TB
    DC["DownloadCaches"]
    DC --> C1["1. 永久下载缓存\nStorageRootManager.videoCacheDir\nNoOpCacheEvictor\n离线播放: upstream = null (零外网回源)"]
    DC --> C2["2. 可选流式缓存\ncacheDir/raven-streams\n512 MiB LRU\n仅 stream_cache_enabled == true 时写入"]
    DC --> C3["3. 会话级 MP4 Seek 缓存\ncacheDir/raven-seeks\n64 MiB LRU\n切换 sessionKey 自动驱逐旧会话"]
    DC --> C4["4. 会话级 HLS VOD Seek 缓存\ncacheDir/raven-hls-seeks\n32 MiB LRU (2 MiB 分片)\n仅 hasEndTag==true 的 VOD 写入，关会话即删前缀"]
```

| 缓存层 | 目录位置 | 容量 / 驱逐器 | 生效开关与生命周期策略 |
| :--- | :--- | :--- | :--- |
| 1. 永久离线下载缓存 | `StorageRootManager.videoCacheDir`（随存储根切换） | 无容量驱逐 (`NoOpCacheEvictor`) | 专供已下载视频；离线播放构造 `CacheDataSource` 时显式设置 **`upstreamDataSourceFactory = null`**，严格零外网回源 |
| 2. 可选流式缓存 | `cacheDir/raven-streams` | `512 MiB` LRU | 受 `stream_cache_enabled` 控制（默认 **`false`**）；关闭时只读不写 |
| 3. MP4 Seek 缓存 | `cacheDir/raven-seeks` | `64 MiB` LRU | 受 `seek_cache_enabled` 控制（默认 `true`）；绑定 `sessionKey`，切换视频时自动驱逐上一会话全部 Key |
| 4. HLS VOD Seek 缓存 | `cacheDir/raven-hls-seeks` | `32 MiB` LRU（分片 `2 MiB`） | 冷启动清理孤儿 Key；`HlsSeekSession` 仅在解析 `HlsMediaPlaylist.hasEndTag == true` 时缓存 **VOD** 分片（绝不缓存直播/滑动窗口），活跃租约归零后立即按会话 UUID 前缀物理删除 |

### 3.3 带宽估计、探测、稳定选流与缓冲恢复

| 组件 | 路径 (`core/media/.../playback/`) | 核心参数与决策规则 |
| :--- | :--- | :--- |
| `LinkSpeedEstimator` | `LinkSpeedEstimator.kt` | 封装 `DefaultBandwidthMeter`，**纯进程内、不落盘**；`NetworkMonitor.routeEpoch` 变化或超过 `ESTIMATE_TTL_MS = 5 分钟` 自动失效；自动忽略 `.m3u8` 播放列表与 `< 16 KiB` 小样本 |
| [播放恢复](../rust/raven-parsers/crates/raven-core/src/media/playback_recovery.rs) | [PlaybackRecovery.kt](../core/media/src/main/kotlin/com/raven/app/core/media/playback/PlaybackRecovery.kt) | `728` 先处理字幕合并失败，再处理解码重试。HTTP 状态优先决定最终提示。Android 最多读取 64 层异常，按对象身份识别循环，不传异常文本和地址。离线与本地播放不切换在线来源。换源和降低画质候选由 `705` 选择，拒绝无效数据包时终止换源并记录日志 |
| `StreamSelector` | `StreamSelection.kt` | `HEADROOM = 0.7`、`DEFAULT_CEILING_HEIGHT = 720`、参考码率阶梯 `144p = 200 kbps .. 2160p = 18000 kbps`。[操作 705](../rust/raven-parsers/crates/raven-core/src/media/stream.rs)统一初次选择、刷新、兼容候选、码率和缓冲档位。无法编码的候选集不触发换源。操作 `730` 拒绝过时刷新，取消和用户改选会释放本次额度。明确选择的清晰度不因瞬时测速而降低；`auto` 按偏好上限选择。过期地址刷新优先保持同一清晰度，不自动降档 |
| `BufferPlanner` | `BufferPlanner.kt` | 3 档预定义缓冲方案：<br>• `HIGH_BITRATE_PLAN`（`>= 4200 kbps`）：min `8s` / max `40s` / play `500ms` / rebuffer `800ms`<br>• `STANDARD_720P_PLAN`（`>= 2000 kbps`）：min `4s` / max `15s` / play `500ms` / rebuffer `1s`<br>• `LOW_NET_PLAN`（`< 2000 kbps` 或弱网受压）：min `2.5s` / max `12s` / play `500ms` / rebuffer `1s` |
| `StallPolicy` / `StallTracker` | `StallTracker.kt` | 保留卡顿诊断与计数。`evaluateStallTick()` 等待当前流恢复，无法恢复时显示真实播放错误。 |
| `Media3PlayerSurface` | `feature/player/.../VideoPlayerScreen.kt`, `raven_player_surface.xml` | 使用 `TextureView`。更换媒体源或从后台音频恢复视频时重置画面状态。仅 `onRenderedFirstFrame` 确认首帧，音频进度、可用的视频格式和尺寸都不能代替出帧。前台已有视频轨且播放 3.5 秒仍未出帧时先重绑一次表面。再等 3.5 秒仍无画面，在线播放可换到同清晰度备用源。没有可用备用源时仅向用户建议降画质。 |

### 3.4 协议无感传输桥与本地 Seek 缩略图

- **`MediaTransportDataSourceFactory` & `UnwrappingMediaDataSource`**：
  - 将 `SitePlugin.mediaTransportHook` 与 `NetworkQualifiers.MEDIA` 桥接到 Media3 `DataSource.Factory`，全程**零 `when (siteId)`**，并在发包前强制剥离 `Cookie` / `Authorization`。
  - `UnwrappingMediaDataSource` 将有包装可能的响应交给站点钩子判断，按 `responseProbeBytes` 读取前缀，并通过 `shouldBufferResponse` 传入前缀和长度。默认钩子只缓冲长度已知且不超过 **8 MiB** 的候选响应。`:sites:video` 的 `RouPngProtocol` 按 PNG 前缀决定是否缓冲。
  - 核心逐块读取无需缓冲的响应，对包装响应施加 **64 MiB** 的读入上限。完成解包后按 Media3 请求应用字节范围，并更新内容类型和长度。
- **`LocalSeekPreviewDecoder`**（`core/media/.../playback/LocalSeekPreviewDecoder.kt`）：
  - 使用 `Mutex` 串行保护的 `MediaMetadataRetriever` 读取本地视频和完整离线 MP4。`DownloadCaches` 通过 `OfflineMp4MediaDataSource` 提供完整缓存的视频数据。
  - 缩略图尺寸 `160 × 90`，时间轴按 **500ms 量化步进**，内置 **12 帧 LRU 缓存**，`close()` 时释放底层 Native 资源。

### 3.5 自动播放不自动全屏规则与 PiP 生命周期约定

- **自动播放绝不自动全屏**：
  - `PlaybackPreferences.autoFullscreen`、`AppSettings.autoFullscreen`、`SettingsDataStore` 默认值均为 **`false`**。
  - 在 `feature/player/src/main/kotlin/com/raven/app/feature/player/PlayerMediaLoader.kt` 的播放状态监听中，自动全屏的触发条件被严格限定为：
    ```kotlin
    !target.autoplay && engine.isInitialized && engine.isPlaying && ... && prefs.autoFullscreen
    ```
  - 因此无论用户是否开启了“自动全屏”，**自动连播 / `autoplay = true` 的视频绝不会自动劫持切入横屏全屏**；手动点击全屏按钮与屏幕中央双击切换全屏始终正常工作。
- **`PlayerActivity` 与画中画（PiP）生命周期**（`app/src/main/kotlin/com/raven/app/PlayerActivity.kt`、`AndroidManifest.xml`）：
  - Manifest 声明 `android:launchMode="singleTop"`、`android:exported="false"`、`android:supportsPictureInPicture="true"` 与完整 `configChanges`。
  - 播放相关推荐或队列下一集时，通过 `onNewIntent -> playerViewModel.open(nextArgs)` **原地切换视频**，不反复重建 Activity。
  - 播放态自动维护 `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON`。
  - `onUserLeaveHint()` 仅在**正在播放且 `!suppressAutoPipOnce`** 时自动进入 PiP；点击返回主界面或打开外部链接前会置位 `suppressAutoPipOnce` 防止误入 PiP。
  - PiP 宽高比经 `clampPipDimensions` 钳制在 `0.42f..2.38f`（`PlayerSessionController.computePipAspectRatio` 为 `[1/2.39, 2.39]`），满足 Android `Rational` 硬约束；退出 PiP 若仍处于全屏态则自动重新隐藏系统栏。

### 3.6 后台音频与系统媒体控制

- 开启 `background_audio_playback` 后，退出前台时若已有待继续播放的媒体且播放器不在 PiP，会将同一播放会话交给非导出的 `RavenPlaybackService`。Media3 以 `mediaPlayback` 类型启动前台服务，并提供通知、锁屏和耳机播放控制。后台只解码音频，返回播放器时恢复视频轨道和当前进度。
- 通知和系统媒体会话在应用锁或无痕模式下显示“正在播放媒体”和默认图标。通知回到当前 `PlayerActivity`，继续现有会话且不触发自动全屏。
- 瞬时音频焦点丢失或耳机断开时暂停。关闭后台音频、结束播放或从最近任务中移除播放器会终止后台会话。未开启后台音频时，退出播放器前台仍按原规则处理 PiP 或暂停。

---

## 4. 漫画 / 写真阅读内核（`:core:media/reader` + `:feature:reader`）

### 4.1 `ReaderBuffer`：预读窗口、并发与内存预算

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/reader/ReaderBuffer.kt`
- **生命周期解耦**：页面解码与缓存完全独立于 Compose `LazyColumn`/`HorizontalPager` item 生命周期，快速滑动或重组不会打断正在解码的邻近页。
- **核心参数**：
  - **预读窗口**：`[anchor - 1 .. anchor + 3]`（前 1 页 + 后 3 页）并集当前 `visiblePages`。
  - **解码并发限制**默认最多 3 路。对图片或页面请求间隔较长的站点收紧为最多 2 路。
  - **屏外内存预算**按设备调整。低内存设备为 **32 MiB**，默认 **48 MiB**，平板 **64 MiB**，高密度平板 **96 MiB**。当前锚点和可见页独立保留，屏外页优先保留下一页，其余按距锚点由近及远分配预算。
  - **绝对禁令：严禁调用 `Bitmap.recycle()`**——Android 硬件加速管线（RenderThread）可能仍在异步提交上一帧的绘制命令，直接 `recycle()` 会触发致命 Native 崩溃；仅从内存 Map 解除引用交由 GC 安全回收。

### 4.2 几何变换与双页跨页（`ReaderGeometry` & `SpreadNavigator`）

- **`ReaderGeometry`**（`core/media/.../reader/ReaderGeometry.kt`）：纯 Kotlin 可单测几何运算，缩放区间 `1.0f..5.0f`（双击放大 `2.0f`）、裁边 `0..20%`，并针对 `ReaderFit.WIDTH` / `HEIGHT` / `ORIGINAL` 提供精确对称的 `computePanLimit`，防止放大拖拽越界或边缘抖动。
- **`SpreadNavigator`**（`core/media/.../reader/SpreadNavigator.kt`）：`computeSpreadPairs(pages, spread, combineCover)` 负责跨页编排；双页模式（`spread == 2`）默认将第 1 页封面单独成页，仅当 `combineCover == true` 时才与第 2 页合并。

### 4.3 `GalleryPageRepository`：256 MiB LRU、容器校验与 `?nl=` 自愈

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/reader/GalleryPageRepository.kt`、`ImageStructureValidator.kt`
- **磁盘缓存**默认位于 `cacheDir/gallery-cache/<siteId>`，按 **`256 MiB` LRU**（`READING_CACHE_MAX_BYTES`）回收。单图下载上限为 **`24 MiB`**，写入 `.part` 临时文件并校验后再原子重命名。旧目录 `filesDir/gallery-cache` 仍计入总量统计，清理全部缓存时一并处理。
- **解码像素预算**默认为 4 MP。低内存设备使用 3 或 4 MP，其余平板使用 6 或 8 MP，屏幕密度达到 `320 dpi` 时使用较高档。常规位图解码按原始宽高和预算计算 `inSampleSize`，限制大图的内存占用。
- **`ImageStructureValidator` 容器完整性校验**（防止半截残图写入缓存）：
  - **JPEG**：必须包含 SOS 段且其后存在完整 EOI (`0xFFD9`)。
  - **PNG**：必须包含 `IDAT` 与 `IEND` 块且末尾校验匹配 CRC `0xAE426082`。
  - **GIF**：校验文件尾 `0x3B` Trailer。
  - **WebP / BMP / ISO BMFF (AVIF/HEIF/HEIC)**：校验 RIFF 长度或 box 结构完整性。
- **链路自愈**：
  1. 缓存图片链接过期时，自动 `forgetCachedPageLink` 并重新解析单页直链 1 次。
  2. 遵守 `GallerySource.rejectCrossHostImageRedirect`，发现恶意/劫持跨站重定向直接拒收。
  3. 下载或容器校验失败时，若插件实现了 `GallerySource.reloadUrlOnError`（如 E-Hentai 的 `?nl=` 切节点机制），自动获取新节点 URL 重试 1 次。

### 4.4 条带重组与图集导出（`JmcomicBitmapUnscrambler` & `GalleryExporter`）

- **`JmcomicBitmapUnscrambler`**（`core/media/.../reader/JmcomicBitmapUnscrambler.kt`）：
  - `:sites:comic` 的 `JmcomicStripMath` 提供 `ImageUnscrambler` 几何计划。核心校验正尺寸、12 MP 像素预算和输出体积，再用 `BitmapRegionDecoder` 和 `Canvas` 拼接并重编码图页。JPEG 和 WebP 的质量参数为 `92`，PNG 保持无损。
  - 另提供 `decodeUnscrambledThumbnail()`，先降采样再拼图，供书架/目录缩略图低内存渲染。
- **`GalleryExporter`**（`core/media/.../reader/GalleryExporter.kt`）：
  - 暂存目录 `cacheDir/raven-exports`（启动导出前自动清理超过 2 天的旧临时目录）。
  - 支持 3 种 `ExportMode`，出错或协程取消时自动清理本次新建的全部 SAF 文档，保持目录干净：

| `ExportMode` | 交付机制 | 页数 / 体积硬上限 |
| :--- | :--- | :--- |
| `SAVE_IMAGES` | SAF 单图 / 目录（`DocumentFile`） | `<= 2,000` 页、总计 `<= 1 GiB`、单页 `<= 50 MiB` |
| `SHARE_IMAGES` | `FileProvider` (`${applicationId}.fileprovider`) 系统分享 | `<= 100` 页 |
| `CBZ` | SAF 输出标准 `application/vnd.comicbook+zip` 压缩包 | `<= 2,000` 页、总计 `<= 1 GiB` |

---

## 5. 统一下载、双存储根与本地库（`:core:media/download` & `storage`）

### 5.1 统一下载编排与网络门禁

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/download/DownloadCoordinator.kt`、`DownloadPolicyController.kt`

```mermaid
flowchart LR
    UI["Feature UI / ViewModel"] --> COORD["DownloadCoordinator\n(统一入队/暂停/恢复/删除/批量/审计/迁移)"]
    POLICY["DownloadPolicyController\ncombine(isConnected, isMetered, downloadUnmeteredOnly)"] -->|Requirements| VENG["VideoDownloadEngine\n+ VideoDownloadService\n+ DeletionGenerationGuard"]
    POLICY -->|networkAllowed| GENG["GalleryDownloadEngine\n+ GalleryDownloadService\n+ DownloadErrorClassifier"]
    POLICY -->|networkAllowed| FILES["FileDownloadEngine\n音声和小说"]
    COORD --> VENG & GENG & FILES
    COORD --> ROOT["StorageRootManager\n(PRIVATE / SHARED)"]
    VENG & GENG & FILES --> DB["DownloadStateRepository\n(Rust SQLite: download_items)"]
```

- **`DownloadCoordinator`**：统一对外暴露单条入队、可取消批量入队（`enqueueBatch`）、暂停/恢复/重试/删除、优先级与分组管理、完整性审计与修复、重装后扫描恢复 `syncFromDisk()`、`findOfflineHandle` 以及协同迁移 `migrateToSharedStorage`（先暂停视频、音声和小说下载，等待写入结束，并通过 `withWritersStopped` 排空图集写入器后再拷贝文件）。
- **`DownloadPolicyController`**：响应式组合 `NetworkMonitor.isConnected`、`isMetered` 与 `SettingsDataStore.settings` 中的 `downloadUnmeteredOnly`，动态下发 Media3 `Requirements(NETWORK_UNMETERED / NETWORK)` 与图集、音声和小说的下载网络门禁；**仅在自动等待态与恢复态之间切换，绝不覆盖用户手动暂停的任务**。

图集队列仅接收漫画和写真。音声和小说按单元写入临时文件，写完后原子替换。文件引擎在网络策略就绪后才开始传输。网络受限时，正在下载的任务回到排队状态，已完成的单元会保留。清单缺失或损坏时，用户需要重新添加下载。

[任务领取与恢复](superpowers/acceptance/20261228-file-stream/verification.md)沿用 v20 的 `id`、`kind` 和 `created_at` 标记任务代次。重新入队时若旧行仍在，创建时间至少递增 1 毫秒。操作 `858` 重新核对任务代次和重试时间。操作 `729` 每批最多处理 128 个文件名，排除路径分隔符、清单本身和保留的临时文件名。恢复时先读取清单，随后在短事务中通过 Rust SQLite 变更 `704` 核对当前代次、存储位置、状态和重试时间。旧结果不更新已暂停、删除或被替换的任务。只移动目录时保留已有进度和错误，用户主动恢复时才把可恢复任务重新排队。

### 5.2 视频下载引擎与“防僵尸复活”（`VideoDownloadEngine` & `VideoDownloadService`）

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/download/VideoDownloadEngine.kt`、`DeletionGenerationGuard.kt`、`VideoDownloadService.kt`
- **Media3 下载器参数**：`maxParallelDownloads = 2`、`minRetryCount = 3`、`PlatformScheduler`（Job ID `41`）、通知 ID `40`（渠道 `"raven-video-downloads"`）；`core/media/src/main/AndroidManifest.xml` 中声明 `android:exported="false"` 与 `android:foregroundServiceType="dataSync"`。
- **`DeletionGenerationGuard` 防复活机制**：
  - 视频因直链过期触发 `STATE_FAILED` 时，引擎会自动发起 1 次异步直链刷新并重新入队。
  - 若用户在异步刷链期间删除了该任务，普通异步回调容易把旧任务重新入队造成“删不掉/僵尸复活”。
  - `DeletionGenerationGuard` 为每个 `downloadId` 维护单调递增的**删除代次（generation）**与 `inFlightRemovals` `CompletableDeferred`：刷链前记录代次，刷链返回准备重新入队前必须校验代次未递增且无在途删除，否则直接丢弃；若删除在刷链期间发生，后续重下还会等待物理删除完成。
- **API 35 `dataSync` 超时与旁车落盘**：`VideoDownloadService.onTimeout()` 立即调用 `pauseAllForTimeout()` + `stopSelf()` 避免系统抛 `ForegroundServiceDidNotStopInTimeException`；下载完成与 Media3 初始化投影时都会校验/补写 `DiskSidecarRecord` 元数据文件，使卸载重装后仍可从共享目录重建下载索引。仅当完整缓存确实位于当前存储根时才写旁车；临时文件先 `fd.sync()` 再原子重命名，发布失败保留旧索引并在下载记录/下载页标记 `STORAGE` 警告，后续启动自动重试；投影与删除通过同一代次互斥，避免已删记录被延迟任务复活。

### 5.3 图集下载引擎、错因分类与审计修复（`GalleryDownloadEngine` & `DownloadErrorClassifier`）

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/download/GalleryDownloadEngine.kt`、`DownloadErrorClassifier.kt`、`GalleryDownloadService.kt`
- **按页续传与选页**：单本串行按页下载（避免并发冲爆站方限流），支持 `selectedPages` 局部选页与任务优先级队列。
- **`DownloadErrorClassifier` 重试与 `Retry-After` 策略**：
  - `MAX_ATTEMPTS = 3`，线性/指数退避：`1s -> 2s -> 4s`。
  - `MAX_AUTO_WAIT_MS = 30_000L`（30 秒），`MAX_RETRY_AFTER_MS = 7 天`。
  - 当源站返回 `429 / 503` 且携带 `Retry-After`（支持秒数与 3 种 HTTP Date 格式）：若等待 `<= 30s` 则在 Worker 内直接协程等待重试；若 `> 30s` 则转入 **`RETRY_WAIT`** 状态并挂起定时唤醒（唤醒时执行条件状态转移，**绝不覆写用户的手动暂停或删除操作**）。
  - **TLS 精确区分**：连接重置/读超时等瞬态 TLS 中断归为可重试的 `NETWORK`；真实证书链/主机名校验失败归为不可重试的 `TLS`，**严禁关闭证书校验**。
- **完整性审计与定向修复**：
  - `inspect()` 扫描已落盘页文件与容器完整性，产出缺失/损坏页清单。
  - `repair()` **仅重下缺失或损坏页**；若全页完好但缺少完成标记则直接补写 `complete` 标记，无需整本重下。
- **`GalleryDownloadService`**：`foregroundServiceType="dataSync"`、`exported="false"`、有上限保护的 `PARTIAL_WAKE_LOCK`、200ms 通知刷新防抖、API 35 `onTimeout -> pauseForTimeout()`。

### 5.4 顺序播放队列（`PlaybackQueueStore`）

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/download/PlaybackQueueStore.kt`
- **设计目的**：以轻量 UUID Token 代替在 `Intent` 中传递大列表，彻底避免 Android `TransactionTooLargeException`（1 MiB Binder 限制）。
- **持久化约束**：原子写入 `filesDir/playback-queue.json`，上限 **`50,000` 项** / **`16 MiB`** JSON；支持 `startOfflineFiltered()`（离线模式自动过滤未下载项）与失败回滚 `restore()`。

### 5.5 双存储根与 SHA-256 迁移（`StorageRootManager`）

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/storage/StorageRootManager.kt`

| 存储根 (`StorageLocation`) | 根目录 | 视频缓存 | 视频元数据 | 图集 / 漫画目录 | 本地导入库 | 权限要求 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `PRIVATE`（默认） | `context.filesDir` | `downloads/` | `download-meta/` | `gallery-downloads/` | `local-library/` | 无（应用私有沙盒，卸载随清） |
| `SHARED`（跨重装留存） | `/storage/emulated/0/Raven`（自动创建 `.nomedia`） | `videos/cache/` | `videos/meta/` | `comics/` | 仍位于私有 `local-library/` | API 30+：`MANAGE_EXTERNAL_STORAGE`；API 24–29：`WRITE_EXTERNAL_STORAGE` |

- **冷启动切换与重装自动接管**：`applyPendingOnColdStart()` 在 `RavenApplication` 中优先于 `DownloadCoordinator.start()` 执行：
  1. 若 `pending_storage_location` 非空且对应权限就绪，将其原子切换为 `storage_location` 并清空 pending。
  2. 若全新重装后私有目录为空且用户已授予共享目录权限、`/storage/emulated/0/Raven` 中已有历史离线库，则自动接管并重建索引。
- **`migratePrivateToShared()` 安全迁移保障**：
  - 由 `DownloadCoordinator.migrateToSharedStorage()` 编排，先停止所有视频与图集写入器。
  - 逐文件复制并比对源/目标 **SHA-256** 校验和，确保 0 字节损坏。
  - 严格将每本漫画的 **`complete` 标记文件留到最后写入**（中途中断不会产生假完成本子）。
  - **绝不删除私有目录源文件**（零数据丢失风险）。
  - 全部拷贝校验完成后写入 `pending_storage_location = SHARED`，提示用户重启应用生效。

### 5.6 本地库导入（Zip-Bomb 防护）与重复本扫描（F41）

- **`LocalLibraryImporter`**（`core/media/src/main/kotlin/com/raven/app/core/media/storage/LocalLibraryImporter.kt`）：
  - 支持导入 CBZ/ZIP 压缩包、SAF 图片目录与本地视频到 `filesDir/local-library/<sha256>/`，生成规范化本地 URI `ravenlocal://<sha256>`（同时向下兼容读取旧版 `r34local://<sha256>`）。
  - **Zip-Slip 免疫**：输出文件名一律按 `NaturalSortComparator` 自然排序后的页号重新生成（两阶段重命名），**绝不拼接压缩包 Entry 的相对路径**；自动跳过 `__MACOSX` 与点文件，按整本内容 SHA-256 去重。
  - **Zip-Bomb 与磁盘空间硬限参数**：

| 防护常量 | 阈值 | 说明 |
| :--- | :--- | :--- |
| `MAX_ARCHIVE_ENTRIES` | `10,000` | 单个 ZIP/CBZ 最大条目数 |
| `MAX_PAGES` | `2,000` | 单本漫画最大页数 |
| `MAX_SINGLE_IMAGE_BYTES` | `50 MiB` | 单张图片解压/复制上限 |
| `MAX_BOOK_BYTES` | `1 GiB` | 单本漫画总大小上限（且需磁盘剩余 `> 16 MiB`） |
| `MAX_DIRECTORY_DEPTH` | `8` | SAF 目录递归最大深度 |
| `MAX_VIDEO_BYTES` | `8 GiB` | 单个本地视频导入上限（且需磁盘剩余 `> 1 GiB`） |

- **`DuplicateScanner`（F41）**（`core/media/src/main/kotlin/com/raven/app/core/media/storage/DuplicateScanner.kt`）：
  - 联合扫描完整已下载图集与本地导入漫画。
  - **两阶段零浪费扫描**：先按 `(pageCount, totalBytes)` 预分桶，跳过唯一桶；仅对 `size >= 2` 的候选桶按自然页序逐页流式计算 SHA-256 再汇总成整本 SHA-256，并在哈希前后核验文件大小与 `lastModified` 稳定性防止扫描期间文件变动。
  - **只读报告原则**：仅输出 `DuplicateScanReport`（含重复组与 `totalReclaimableBytes`），**绝不自动删除任何文件**；删除操作必须在设置页经用户显式勾选后由 `DuplicateCopyDeleter` 执行。

### 5.7 离线清理、`pinnedKeep` 保护与连载留存策略（`OfflineAutoCleanup`）

- **实现路径**：`core/media/src/main/kotlin/com/raven/app/core/media/download/OfflineAutoCleanup.kt`、`feature/library/.../DownloadsViewModel.kt`、`feature/settings/.../StorageHealthRepository.kt`
- **三条自动清理规则（预览与后台维护共用同一候选集合）**：
  1. **按天数过期**（`offline_cleanup_days`：`7 / 14 / 30` 天）：清理超过指定未访问天数的已完成离线项；
  2. **连载章节留存上限**（`series_retention_max_chapters > 0`）：按 `(siteId, seriesId)` 分组并按更新时间倒序，仅保留每部连载最新的 `N` 话，超额旧章节进入候选队列；
  3. **已读完章节自动清理**（`auto_delete_read_chapters == true`）：结合 `reading_progress.completed == true` 自动清理已读完的漫画/连载章节。
- **全链路统一保护与根目录透传红线**：
  - `OfflineAutoCleanup`、`DownloadsViewModel.deleteCompletedDownloads()` 与 `StorageHealthRepository.clearDownloads()` 三处清理入口**一律跳过 `pinnedKeep == true` 的永久保留条目**、隐藏站点条目以及当前正在播放/阅读的活动作品（执行删除前二次复核行状态）；
  - 所有删除调用**必须透传 `sourceRoot = item.localPath.orEmpty()`** 给 `DownloadCoordinator.delete(id, sourceRoot)`，确保双存储根迁移后旧根目录的离线文件同步清理，不留孤儿文件。

---

## 6. 安全、隔离认证、加密备份与更新验签（`:core:security` + `:feature:settings` + `:app`）

### 6.1 凭证金库（`SessionVault` & `VaultCipher`）

- **实现路径**：`core/security/src/main/kotlin/com/raven/app/core/security/SessionVault.kt`、`VaultCipher.kt`、`CoreSecurityModule.kt`
- **加密算法与零明文降级**：
  - 生产实现 `AndroidKeyStoreVaultCipher` 使用系统硬件/OS 托管的 `AndroidKeyStore` 密钥（Alias：`raven_session_vault_aes256_v1`），参数：AES-256-GCM（`AES/GCM/NoPadding`）、12 字节随机 IV（`setRandomizedEncryptionRequired(true)`）、128-bit 认证标签。
  - 密文存储结构：`Base64(iv[12] || aesGcmCiphertext || gcmTag[16])`，落在 `SharedPreferences`（`raven_session_vault_v1`, `MODE_PRIVATE`），键名 `vault:v1:<siteId>`。
  - **每站独立 AAD**：`raven-session-vault:v1:<siteId>`，防止跨站密文拷贝重放。
  - **零明文降级**：任何 KeyStore 不可用、密文截断、Tag 篡改或 AAD 不匹配均直接抛出 `SessionVaultException`（`SecurityException` 子类），绝不回退明文落盘；加解密结束在 `finally` 中 `fill(0)` 擦零临时明文字节数组。
- **保护范围与测试双替身**：保护全部 5 个认证站点（`r34v`、`hanime1`、`iwara`、`ehentai`、`exhentai`）及未来新站点的 Cookie、Bearer JWT、用户名与扩展 Secret；纯 JVM 单元测试可直接注入真实 JCA 加密的 `SoftwareAesGcmVaultCipher` + `InMemoryVaultStorage` 验证篡改拦截。
- **WebDAV 独立凭据金库**：`WebDavCredentialStore` 以同一 AndroidKeyStore AES-256-GCM 机制加密完整 `WebDavConfig`（`endpointUrl`、用户名、密码、备份口令、远端文件名、自动同步开关），密文落在独立的 `raven_webdav_vault_v1` SharedPreferences。Preferences DataStore 仅保存最后同步时间和本地自动同步状态。WebDAV 配置及同步元数据均排除在加密备份载荷外。
- **应用锁、单调时钟防爆破与访客/诱饵 PIN（`PrivacyLockStore`，Decoy Vault）**：
  - 实现路径：`core/security/src/main/kotlin/com/raven/app/core/security/PrivacyLockStore.kt`。
  - **加密存储与隔离**：主 PIN（`KEY_PIN_RECORD`）与可选的访客/诱饵 PIN（`KEY_DECOY_PIN_RECORD`）均使用独立 AAD 的 AndroidKeyStore AES-256-GCM 加密保存加盐 PBKDF2-HMAC-SHA1 摘要，绝不落明文，**严格排除在加密备份载荷与 `SessionVault.clearAll()` 之外**。
  - **权限边界**：`verifyPinWithResult` 返回三态 `PinVerifyResult`（`MAIN` / `DECOY` / `INVALID`）；设置访客 PIN 时强制要求与主 PIN 不同且需验证主 PIN；修改/清除/关闭主 PIN 必须经过当前主 PIN 或生物识别二次校验，**访客 PIN 绝不能授权关闭或清除主 PIN**，清除主 PIN 时联动清除访客 PIN。
  - **单调时钟防暴力破解锁定**：`AttemptRecord` 持久化 `lockoutUntilElapsedMs` 与 `recordedElapsedMs`（基于 `SystemClock.elapsedRealtime()`），在同一次开机周期内严格以单调时钟判定剩余锁定时间，手动拨快或回拨系统墙钟均无法绕过冷却（重启后单调时钟重置则安全清空过期锁定）。

### 6.2 隔离 WebView 登录安全红线与 7 状态机（`SiteAuthActivity` & `SiteAuthFsm`）

- **实现路径**：`feature/settings/src/main/kotlin/com/raven/app/feature/settings/auth/SiteAuthActivity.kt`、`SiteAuthFsm.kt`、`feature/settings/src/main/AndroidManifest.xml`

```mermaid
stateDiagram-v2
    [*] --> RESETTING : 清空 WebView 临时 Cookie
    RESETTING --> FORUM : 加载 authMode.loginUrl
    FORUM --> COPYING_IDENTITY : 检测到必需身份 Cookie 或用户点“验证登录”
    COPYING_IDENTITY --> LOADING_TARGET : 写入目标域 HttpOnly/Secure 临时 Cookie
    COPYING_IDENTITY --> FORUM : Cookie 写入失败
    LOADING_TARGET --> TARGET_READY : 目标页合法加载完成
    LOADING_TARGET --> TARGET_FAILED : HTTP/网络/TLS 错误或域外跳转
    TARGET_FAILED --> COPYING_IDENTITY : 点“验证登录”重试同步
    TARGET_FAILED --> FORUM : 身份失效回退登录页
    TARGET_READY --> VERIFYING : 调用 plugin.authProvider.importCookies() 实网验权
    VERIFYING --> [*] : 验权通过 -> RESULT_OK 并全量清场
    VERIFYING --> TARGET_READY : 验权失败 / Activity 重建回退 (afterRecreation)
```

**6 条 WebView 安全硬红线（禁止任何 PR 放宽）**：

1. **防截屏与私有导出**：`window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)` 必须在 `super.onCreate` / `setContent` 之前调用；Manifest 中 `SiteAuthActivity` 必须保持 `android:exported="false"`。
2. **零站点分支**：状态机与安全策略完全由插件声明的 `AuthMode.WebViewCookie`（`loginUrl`、`targetUrl`、`allowedHosts`、`requiredCookies`、`optionalCookies`）驱动，严禁 `when (siteId)`。
3. **最小化 WebView 权限**：虽开启 `javaScriptEnabled = true` 与 `domStorageEnabled = true` 以兼容官方论坛表单，但**零 `addJavascriptInterface` 桥接**，且强制关闭：
   - `allowFileAccess = false`、`allowContentAccess = false`
   - `allowFileAccessFromFileURLs = false`、`allowUniversalAccessFromFileURLs = false`
   - `CookieManager.setAcceptThirdPartyCookies(web, false)`
   - `mixedContentMode = MIXED_CONTENT_NEVER_ALLOW`、`cacheMode = LOAD_NO_CACHE`
   - `javaScriptCanOpenWindowsAutomatically = false`、`setSupportMultipleWindows(false)`
4. **严格 HTTPS 主机白名单**：`SiteAuthPolicy.isAllowedUrl()` 仅放行 `https://` 且 Host 属于 `allowedHosts` 的主框架导航，一切明文 HTTP、`javascript:`、`file:`、`data:`、`content:` 或域外重定向均被阻断或直接转 `TARGET_FAILED`。
5. **TLS 错零容忍**：`onReceivedSslError` 无条件执行 `handler.cancel()`，永不弹“继续访问”。
6. **先验权再落库 + 退出全清场**：仅提取白名单内且无控制字符的安全 Cookie（含 `ipb_member_id > 0`、`ipb_pass_hash` 正则校验），且必须通过 `plugin.authProvider.importCookies(values)` 实网验权才写入 `SessionVault`；`onDestroy()` 退出时执行 `clearCache(true)`、`clearHistory()`、`clearFormData()`、`WebStorage.deleteAllData()` 与 `CookieManager.removeAllCookies()`。

### 6.3 传输层安全与系统备份隔离

- **`app/src/main/res/xml/network_security_config.xml`**：
  ```xml
  <network-security-config>
      <base-config cleartextTrafficPermitted="false">
          <trust-anchors>
              <certificates src="system" />
              <certificates src="@raw/isrg_root_x1" />
          </trust-anchors>
      </base-config>
  </network-security-config>
  ```
  - 全局禁止明文 HTTP（`cleartextTrafficPermitted="false"`）。
  - 随包附带 `app/src/main/res/raw/isrg_root_x1.pem`（Let's Encrypt ISRG Root X1 根证书），确保 Android 7.0–7.1.1（API 24–25）旧设备无需降级 TLS 即可正常校验现代 Let's Encrypt 证书。
- **阻断系统自动备份与换机抓取**：
  - `app/src/main/AndroidManifest.xml` 设置 `android:allowBackup="false"`。
  - `backup_rules.xml` 和 `data_extraction_rules.xml` 排除私有文件、数据库、偏好和应用的外部文件目录，也覆盖设备加密存储对应的数据域。
  - 唯一合法的用户数据迁移通道是下方密码保护的 `BackupCodec` 加密备份。

### 6.4 加密备份报文格式、校验与事务合并

- **实现路径**：`core/security/src/main/kotlin/com/raven/app/core/security/BackupCodec.kt`、`BackupValidator.kt`、`LegacyR34vBackupAdapter.kt`；合并执行位于 `core/database/.../domain/BackupMerger.kt` 与 `BackupDataRepository.kt`。

#### 二进制线格式

```text
+-----------------------+-------------------+--------------+----------------------------------------+--------------------+
|      magic (8 B)      |    salt (16 B)    |   iv (12 B)  |       AES-256-GCM Ciphertext (N B)     |  GCM Auth Tag (16B)|
+-----------------------+-------------------+--------------+----------------------------------------+--------------------+
|<------------- 36-byte Header (整块作为 GCM AAD) ------------>|<---------- 加密明文 JSON (<= 16 MiB) + 认证标签 ---------->|
```

| 参数 | 精确规范 |
| :--- | :--- |
| 新导出 | `RVNBK02\0`，使用 Argon2id v1.3（32 MiB、3 次迭代、并行度 1）派生 256 位密钥 |
| 旧版恢复 | `RVNBK01\0` 和 `R34VBK01` 使用 PBKDF2-HMAC-SHA1（600,000 次）派生 256 位密钥 |
| 口令 | 新导出和 WebDAV 上传至少 12 个字符。恢复历史备份时使用原口令。 |
| 对称加密与认证 | `AES/GCM/NoPadding`，256-bit Key，128-bit Tag；整块 36 字节头作为 GCM AAD（防篡改魔数/盐值/IV） |
| 明文上限 | `RavenBackupPayload.MAX_PLAINTEXT_BYTES = 16 MiB`（超出直接拒收/拒导出） |

#### 兼容解码、纵深校验与原子合并策略

1. **旧版无损适配（`LegacyR34vBackupAdapter`）**：自动识别 `R34VBK01` 并转换为 `RavenBackupPayload`——将旧版秒级观看进度转为毫秒级、无损保留 `watch-later` 与自定义片单、保留已退役站点（`kbj`、`netflav`）历史及 `r34local://<sha256>` 本地 URI、将旧版设置键（如 `auto_update -> auto_update_check`、`quality -> preferred_quality`）映射到新键。
2. **纵深前置校验（`BackupValidator`）**：在触碰数据库前完成全量校验并输出 `BackupSummary` 预览：
   - 校验 `schemaVersion == CURRENT_SCHEMA_VERSION` 与全部集合/字段上限（`500` 历史/站、`50,000` 收藏/站、`1,000` 片单、`50,000` 条目/片单、`20,000` 单图收藏、`30` 搜索历史/站、URL `<= 16,384`、名称 `<= 80`、备注 `<= 1,000`）。
   - 校验每条记录的域名归属（必须匹配 `SiteRegistry` 对应站点 `matchesRequestHost` 或 `SiteId.RETIRED_HOSTS`）及 HTTPS 约束；校验 `LOCAL` 单图收藏必须为 64 位 SHA-256 且**禁止携带本地文件路径**。
   - **设置白名单**：仅放行 `ALLOWED_SETTINGS_KEYS` 与 `legacy_subscription_order_*`，彻底阻断 Cookie、Token、密钥、密码或本地存储路径混入备份。
3. **备份合并和 FTS 触发器重建**

   [备份仓储](../core/database/src/main/kotlin/com/raven/app/core/database/repository/BackupDataRepository.kt)在 `privateLibrary.duringRestore` 屏障内调用 [runWithoutFtsTriggers](../core/database/src/main/kotlin/com/raven/app/core/database/DatabaseTransactionRunner.kt)。默认路径在同一 Rust SQLite 事务中卸载同步触发器、合并便携记录、写入 `backup_restore_journal`、重建 FTS4 索引并恢复触发器。

   事务失败时回滚全部更改。提交后才写入 `SettingsDataStore` 并清除恢复日志。若此时进程退出，下次冷启动通过 `recoverPendingSettings()` 幂等重放。

   - **冲突解决规则**：
     - 收藏夹和成员关系保留在本机。恢复时只删除合并结果中已移除的收藏，其余收藏原位更新，避免级联删除成员关系。
     - 小说笔记按站点、书籍、章节、段落位置、字符范围和创建时间匹配。同一笔记保留较新内容，行号冲突时重新分配本机编号。缺少创建时间的旧记录使用位置、原编号和内容辅助匹配。
     - 观看与阅读进度按 `updatedAt` 合并。每站保留最近的 500 部阅读作品及其章节进度。
     - 片单条目：取最早正值 `addedAt`，`completed` 状态按父片单最新 `modifiedAt`（平局按 `addedAt` 再按逻辑 OR）合并；清理悬空 `coverCompositeKey`。
     - 更新收件箱：同一条目合并时强制保留已读态（`isRead = prev.isRead || entry.isRead`）。
     - 收藏、书签、单图收藏、订阅、保存搜索和旧版屏蔽词按复合主键确定性合并。旧版屏蔽词恢复后保留为备份数据。
4. **WebDAV 冲突与局域网配对**
   - **WebDAV 冲突差异卡**：`BackupRestoreScreen` 的 `WebDavConflictDiffCard` 在检测到远端与本地版本分叉时并排呈现逐项数量差异，支持通过 `BackupRestoreViewModel.smartMergeWebDavConflict()` 执行确定性智能合并，或显式选择以本地/远端为准，避免盲目覆盖。
   - **局域网同步 v2**：二维码包含私有 IPv4 地址、端口、一次性六位配对码和完整设备标识。手动与二维码配对使用 J-PAKE 完成双向密钥确认。配对码 5 分钟过期，成功后立即失效。两端都需支持 v2。已受信任的设备以保存的密钥认证，并用临时 ECDH 密钥派生新会话。同步数据通过 AES-256-GCM 加密。

### 6.5 应用内更新与签名链路核验（`RavenUpdater` & `AndroidApkSignatureVerifier`）

- **实现路径**：`feature/settings/src/main/kotlin/com/raven/app/feature/settings/RavenUpdater.kt`、`UpdateApkFiles.kt`、`RavenApkVerification.kt`、`SettingsFeatureModule.kt`
- 更新检查、WebDAV 和词典同步使用独立的外部请求客户端，与站点请求共享连接池。外部客户端不装配站点 CookieJar、账号拦截器或站点响应缓存。更新清单限制为解压后 1 MiB，APK 下载使用 30 秒读取超时。
- **端到端校验与安装流水线**：
  1. **防误触与节流**：Debug 构建直接返回 `UpdateCheckOutcome.DebugBuildSkipped`；自动检查执行 **12 小时节流**（`AUTO_CHECK_INTERVAL_MS`），状态通过临时文件原子重命名持久到 `cacheDir/updates/updater-state.json`。
  2. **版本与 ABI 选包**：`isRemoteVersionNewer()` 按语义化版本比较（同版本号正式版 > 预发布版）；`selectReleaseAsset()` 剔除 `debug` 与非 `.apk` 资产，按设备 `Build.SUPPORTED_ABIS` 优先级与旧签名 `-compat` 兼容标识（`needsCompatibilityPackage()`）选择最匹配资产。
     - 冷启动在首帧后检查，解锁进入主界面后才显示「新版本已准备好」。弹窗按版本倒序列出本机版本之后、目标版本及以前的正式版要点，可切换摘要和详情。历史说明来自分页读取的 GitHub Releases 或备用清单的 `history`。历史加载不完整时允许重试，历史记录不参与选包。
     - 仅在用户点击「下载并安装」或「立即安装」后准备安装。缓存包也需重新校验。下载可以取消，失败可在原弹窗重试。安装器只在应用回到前台且处于主用户解锁状态后拉起一次。
  3. **字节与 SHA-256 校验**：下载前检查可用空间，并独立限制 APK 体积为 512 MiB。流式写入临时文件时按清单大小限制读取，下载完成后核对精确长度和公告摘要。
  4. **安装包签名谱系核验（`AndroidApkSignatureVerifier.verify`）**：
     - 校验候选 APK `packageName == appInfo.packageName`。
     - 校验 `candidateVersionCode > appInfo.versionCode`，并要求包内版本名与发布标签（去掉开头的 `v`）一致。缓存命中也执行这两项检查。
     - **API 28+（Android 9+）**：要求当前已安装应用的所有活跃签名者（`installed.signingInfo.apkContentsSigners`）**全部**出现在候选 APK 的 `signingCertificateHistory + apkContentsSigners` 中，既防伪造包又合法支持 APK Signature Scheme v3 证书轮换。
     - **API 24–27**：要求候选 APK 与当前已安装应用的签名 SHA-256 列表完全一致。
  5. **原子发布与安装拉起**：验签全部通过后才原子重命名为 `<sha256>.apk` 并清理历史缓存 APK；交由 `RavenUpdateInstaller` 检查 Android 8+ 未知来源安装权限（`canRequestPackageInstalls()`），再通过 `FileProvider`（`${applicationId}.fileprovider`）生成 `FLAG_GRANT_READ_URI_PERMISSION` 只读 URI 拉起系统安装器。

### 6.6 更新渠道发布闸门（`deploy/update-server/publish.py`）

- **权威校验，无自实现密码学**：发布入口不包含任何手工 PKCS#7 / APK Signing Block / AXML 解析，全部委托 Android SDK 官方工具：
  - `aapt2 dump badging` 读取真实包名、`versionCode`、`versionName`、`split` 与 `minSdkVersion`；
  - `apksigner verify --verbose --print-certs` 跑两次：默认范围（v2/v3）与 `--min-sdk-version 23 --max-sdk-version 23`（强制 v1）。因为默认范围在存在 v2/v3 时会跳过 JAR 校验，而 API 24–27 设备仍依赖 v1 才能安装。
  - 工具发现顺序：`--apksigner/--aapt2` → `RAVEN_APKSIGNER`/`RAVEN_AAPT2` → `ANDROID_BUILD_TOOLS`/`ANDROID_HOME`/`ANDROID_SDK_ROOT` → 仓库 `local.properties` 的 `sdk.dir` → `PATH`。任一缺失或 `java` 不可用即 **fail-closed** 拒发。
- **入口拒绝项（均在写 web 根之前判定）**：普通 ZIP、Debug 包（`com.raven.app.debug`）、包名/`versionCode`/`versionName` 与 `release.properties` 不符、`minSdkVersion > 24`、拆分 APK、证书指纹 ≠ `releaseCertificate`、v1/v2/v3 任一未通过、多签名者/多证书。
- **发布顺序与原子性**：`flock` → 落资产并 fsync → 原子改名资产 → 写保留账本 → 原子改名清单 → 清理超窗资产。清单是客户端唯一读取的指针，始终最后替换；注入清单写入失败时旧清单与其资产仍然可下载（`tests/test_publish.py` 覆盖）。同版本号不同字节重发被拒（资产按 `Cache-Control: immutable` 分发），同字节重发幂等跳过；`versionCode` 必须严格递增、`versionName` 不得回退、新码同名拒发。
- **保留窗口**：`--keep-previous`（默认 2）保留历史资产，已取旧清单的客户端仍可下载；更旧的资产在成功换代后清理。
- **操作手册与自测**：见 [deploy/update-server/README.md](../deploy/update-server/README.md)；`python -m unittest discover -s deploy/update-server/tests` 用已产出的正式/调试 APK 跑官方工具，覆盖正例、ZIP、Debug、版本不符、异证书、篡改包与缺工具兜底。
