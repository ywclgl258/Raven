# P8 备份与账号恢复契约 · 2026-12-24

本表记录测试覆盖范围。Rust、JVM、detekt、nativeRegression 和平板验证由协调者统一执行，结果待回填。

## Rust 请求与增量计划

`rust/raven-parsers/src/database/backup.rs`

- `invalid_counts_tokens_and_inbox_flags_reject_the_entire_frame` 检查负数、超大计数、非法值标识、来源和布尔标志。
- `only_drop_absent_favorites_by_all_three_key_columns`、`locked_export_keeps_covers_local_to_their_shelf_and_redacts_inbox_sources`、`repeated_merge_preserves_unchanged_rows_and_replays_the_last_edit` 分别覆盖 506、508、509。逐字节截断或添加尾部数据均应返回 `None`，不输出部分结果。完整请求检查收藏三列键、封面归属和隐藏来源。
- `repeated_merge_preserves_unchanged_rows_and_replays_the_last_edit` 与 `favorite_delta_handles_edits_back_to_original_and_repeated_inserts` 检查重复键按输入顺序处理。冲突重放可产生中间编辑，最终值一致。相同已合并快照的增量为空。

## JVM 编解码

`core/security/src/test/kotlin/com/raven/app/core/security/BackupCodecTest.kt`

- `native RVNBK02 encrypts with Argon2id and round-trips` 与 `RVNBK01 imports with the existing backup password` 检查 v2 往返、v1 旧密码导入、错误密码拒绝及升级至 v2 后的完整内容和摘要。
- `rejects weak password wrong password tampered header AAD tampered tag and unknown formats` 检查错误密码、损坏的魔数、盐、密文、认证标签及截断。
- `decodes legacy R34VBK01 encrypted backup losslessly preserving watch-later retired sites and r34local` 检查旧站转换。旧格式样本在测试中生成，历史客户端实物文件仍待验证。

## JVM 导入与恢复

`feature/settings/src/test/kotlin/com/raven/app/feature/settings/BackupRestoreViewModelTest.kt`

- `native RVNBK02 export encrypts with valid magic releases SAF grant and round-trips through import preview and atomic merge` 比较错误密码、截断文件前后的本地导出快照，并比较同一文件两次确认恢复后的快照。固定时钟使导出时间可比较。
- `legacy R34VBK01 import renders structured preview with retired-site warnings and merges losslessly` 在库记录写入后让 DataStore 写入失败。检查错误、预览清除、授权释放、原设置及待恢复日志。重放一次应补齐设置，第二次应无待办，已写入的收藏保持原样。

## JVM 会话隔离与密钥保留

`core/security/src/test/kotlin/com/raven/app/core/security/SessionVaultMigrationTest.kt`

- `recordSealedForDifferentOwnerIsRejectedEvenWhenAliasHoldsAValidRecord` 检查错误 AAD、认证通过但 JSON 不完整、密文截断均抛出 `SessionVaultException`。保留损坏记录，IWARA 密文不变且仍可用原软件密钥解密。
- `canonicalRecordWinsAndLogoutClearsBothKeysBeforeRelogin` 检查重复登出后两个存储键均已清除。每次登出可推进 epoch。重新登录后旧快照不得改写新会话或推进新 epoch。

## 设备与界面待验

- 用历史版本文件走系统文件选择器，核对错误提示、重试、取消、授权释放及重复导入后的收藏夹关系。
- 内存 DAO 无法验证 Room 回滚。需在事务中及提交后设置写入前分别中断进程，重启核对回滚或日志恢复。
- 用 Android Keystore 验证损坏记录、登出及备份恢复后原密钥仍可解开无关站点会话，确认界面未回退到旧账号。
