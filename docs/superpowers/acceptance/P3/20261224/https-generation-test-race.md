# P3 Rust `network::https::tests` `CURRENT_GENERATION` 并发竞态修复验收

## 根因与修复

- **根因**：`eviction_drops_clients_from_older_network_generations_and_rebuilds_them` 在默认并发测试中调用 `next_generation()` 递增全局 `CURRENT_GENERATION`，导致同时执行 `request()` → `parse()` 的其他用例因 `generation < newest` 返回 `None` 并触发 `.unwrap()` panic（此前分别复现于 `gzip_encoded_bodies_are_decoded_by_the_native_read` 与 `only_a_connection_failure_may_be_retried_once`）。
- **修复**：仅修改 `rust/raven-parsers/src/network/https.rs` 的 `#[cfg(test)] mod tests`，新增 `static GENERATION_TEST_LOCK: Mutex<()> = Mutex::new(());` 与 `generation_guard()`（使用 `.unwrap_or_else(|e| e.into_inner())` 防止 panic 毒化），在 17 个读写/间接依赖 `CURRENT_GENERATION` 的测试入口获取一次锁；辅助函数内不加锁以避免重入死锁。**零生产代码改动**。

## 验证命令与实际结果

- `cargo fmt --manifest-path rust/raven-parsers/Cargo.toml -- --check`：通过。
- 连续 10 轮默认并发压测（`network::https::tests`）：**10/10 轮全通过**（每轮 20 项，共 200 项，零失败、零死锁）。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked`：`372 passed; 0 failed`。
- `cargo test --manifest-path rust/raven-parsers/Cargo.toml --locked --all-features`：`402 passed; 0 failed`（单测）+ `6 passed; 0 failed`（集成测试）。
- `cargo clippy --manifest-path rust/raven-parsers/Cargo.toml --locked --all-targets --all-features -- -D warnings`：通过（零警告）。
