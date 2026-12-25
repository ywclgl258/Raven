//! Process-global registry of bounded TTL/LRU media redirect caches. Each
//! Kotlin instance owns an isolated handle; account and epoch stay explicit.
use super::flag;
use crate::wire::Reader;
use crate::{put_int, put_text};
use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{LazyLock, Mutex};

#[derive(Clone)]
struct Entry {
    target_url: String,
    expires_at_ms: i64,
    account_id: Option<String>,
    epoch: Option<i64>,
    seq: u64,
}

struct RedirectCache {
    ttl_ms: i64,
    max_entries: usize,
    hits: i64,
    misses: i64,
    next_seq: u64,
    entries: HashMap<String, Entry>,
}

impl RedirectCache {
    fn new(ttl_ms: i64, max_entries: i32) -> Option<Self> {
        if ttl_ms <= 0 || max_entries <= 0 {
            return None;
        }
        Some(Self {
            ttl_ms,
            max_entries: max_entries as usize,
            hits: 0,
            misses: 0,
            next_seq: 0,
            entries: HashMap::new(),
        })
    }

    fn next_seq(&mut self) -> u64 {
        self.next_seq = self.next_seq.wrapping_add(1);
        self.next_seq
    }

    fn evict_expired(&mut self, now_ms: i64) {
        self.entries.retain(|_, entry| entry.expires_at_ms > now_ms);
    }

    fn evict_lru(&mut self) {
        while self.entries.len() > self.max_entries {
            let Some(oldest) = self
                .entries
                .iter()
                .min_by_key(|(_, entry)| entry.seq)
                .map(|(key, _)| key.clone())
            else {
                break;
            };
            self.entries.remove(&oldest);
        }
    }

    fn lookup(
        &mut self,
        origin_url: &str,
        account_id: Option<&str>,
        epoch: Option<i64>,
        now_ms: i64,
        count_lookup: bool,
    ) -> Option<Entry> {
        self.evict_expired(now_ms);
        let hit = self
            .entries
            .get(origin_url)
            .filter(|entry| {
                entry.expires_at_ms > now_ms
                    && entry.account_id.as_deref() == account_id
                    && (account_id.is_none() || entry.epoch == epoch)
            })
            .cloned();
        if hit.is_some() {
            let seq = self.next_seq();
            if let Some(stored) = self.entries.get_mut(origin_url) {
                stored.seq = seq;
            }
        }
        if count_lookup {
            if hit.is_some() {
                self.hits += 1;
            } else {
                self.misses += 1;
            }
        }
        hit
    }

    fn put(
        &mut self,
        origin_url: &str,
        target_url: &str,
        account_id: Option<&str>,
        epoch: Option<i64>,
        now_ms: i64,
    ) {
        if self.entries.len() >= self.max_entries {
            self.evict_expired(now_ms);
        }
        let store = match self.entries.get(origin_url) {
            None => true,
            Some(existing) => {
                existing.expires_at_ms <= now_ms
                    || existing.account_id.as_deref() != account_id
                    || existing.epoch != epoch
            }
        };
        if !store {
            return;
        }
        let seq = self.next_seq();
        self.entries.insert(
            origin_url.to_owned(),
            Entry {
                target_url: target_url.to_owned(),
                expires_at_ms: now_ms.saturating_add(self.ttl_ms),
                account_id: account_id.map(str::to_owned),
                epoch,
                seq,
            },
        );
        self.evict_lru();
    }

    fn remove_key(&mut self, origin_url: &str) {
        self.entries.remove(origin_url);
    }

    fn remove_matching(
        &mut self,
        origin_url: &str,
        target_url: &str,
        account_id: Option<&str>,
        epoch: Option<i64>,
    ) {
        let matches = self.entries.get(origin_url).is_some_and(|entry| {
            entry.target_url == target_url
                && entry.account_id.as_deref() == account_id
                && entry.epoch == epoch
        });
        if matches {
            self.entries.remove(origin_url);
        }
    }

    fn invalidate_account(&mut self, account_id: &str) {
        self.entries
            .retain(|_, entry| entry.account_id.as_deref() != Some(account_id));
    }

    fn clear(&mut self) {
        self.entries.clear();
    }
}

static NEXT_CACHE_ID: AtomicI64 = AtomicI64::new(1);
static CACHES: LazyLock<Mutex<HashMap<i64, RedirectCache>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

fn with_cache<T>(id: i64, f: impl FnOnce(&mut RedirectCache) -> T) -> Option<T> {
    let mut guard = CACHES.lock().ok()?;
    guard.get_mut(&id).map(f)
}

fn result_flag(value: bool) -> Vec<u8> {
    let mut out = Vec::with_capacity(4);
    put_int(&mut out, i32::from(value));
    out
}

fn create(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let ttl_ms = r.long()?;
    let max_entries = r.int()?;
    r.finish()?;
    let cache = RedirectCache::new(ttl_ms, max_entries)?;
    let id = NEXT_CACHE_ID.fetch_add(1, Ordering::Relaxed);
    let mut guard = CACHES.lock().ok()?;
    guard.insert(id, cache);
    Some(id.to_be_bytes().to_vec())
}

fn lookup(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let id = r.long()?;
    let origin_url = r.text()?;
    let account_present = flag(&mut r)?;
    let account = r.text()?;
    let epoch_present = flag(&mut r)?;
    let epoch = r.long()?;
    let now_ms = r.long()?;
    let count_lookup = flag(&mut r)?;
    r.finish()?;
    let account = account_present.then_some(account);
    let epoch = epoch_present.then_some(epoch);
    let Some(result) = with_cache(id, |cache| {
        cache.lookup(origin_url, account, epoch, now_ms, count_lookup)
    }) else {
        return Some(result_flag(false));
    };
    let mut out = Vec::new();
    match result {
        Some(entry) => {
            put_int(&mut out, 1);
            put_text(&mut out, &entry.target_url);
            out.extend_from_slice(&entry.expires_at_ms.to_be_bytes());
        }
        None => put_int(&mut out, 0),
    }
    Some(out)
}

fn put(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let id = r.long()?;
    let origin_url = r.text()?;
    let target_url = r.text()?;
    let account_present = flag(&mut r)?;
    let account = r.text()?;
    let epoch_present = flag(&mut r)?;
    let epoch = r.long()?;
    let now_ms = r.long()?;
    r.finish()?;
    let account = account_present.then_some(account);
    let epoch = epoch_present.then_some(epoch);
    let stored = with_cache(id, |cache| {
        cache.put(origin_url, target_url, account, epoch, now_ms);
    })
    .is_some();
    Some(result_flag(stored))
}

fn remove(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let id = r.long()?;
    let mode = r.int()?;
    match mode {
        0 => {
            let origin_url = r.text()?;
            r.finish()?;
            with_cache(id, |cache| cache.remove_key(origin_url));
        }
        1 => {
            let origin_url = r.text()?;
            let target_url = r.text()?;
            let account_present = flag(&mut r)?;
            let account = r.text()?;
            let epoch_present = flag(&mut r)?;
            let epoch = r.long()?;
            r.finish()?;
            let account = account_present.then_some(account);
            let epoch = epoch_present.then_some(epoch);
            with_cache(id, |cache| {
                cache.remove_matching(origin_url, target_url, account, epoch);
            });
        }
        2 => {
            let account = r.text()?;
            r.finish()?;
            with_cache(id, |cache| cache.invalidate_account(account));
        }
        3 => {
            r.finish()?;
            with_cache(id, |cache| cache.clear());
        }
        4 => {
            r.finish()?;
            if let Ok(mut guard) = CACHES.lock() {
                guard.remove(&id);
            }
        }
        _ => return None,
    }
    Some(result_flag(true))
}

fn stats(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let id = r.long()?;
    let now_ms = r.long()?;
    r.finish()?;
    let (size, hits, misses) = with_cache(id, |cache| {
        cache.evict_expired(now_ms);
        (cache.entries.len(), cache.hits, cache.misses)
    })
    .unwrap_or((0, 0, 0));
    let mut out = Vec::with_capacity(20);
    put_int(&mut out, i32::try_from(size).unwrap_or(i32::MAX));
    out.extend_from_slice(&hits.to_be_bytes());
    out.extend_from_slice(&misses.to_be_bytes());
    Some(out)
}

pub(super) fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    match kind {
        624 => create(Reader(data)),
        625 => lookup(Reader(data)),
        626 => put(Reader(data)),
        627 => remove(Reader(data)),
        628 => stats(Reader(data)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn create_cache(ttl_ms: i64, max_entries: i32) -> i64 {
        let mut packet = Vec::new();
        packet.extend_from_slice(&ttl_ms.to_be_bytes());
        put_int(&mut packet, max_entries);
        let out = run(624, &packet).unwrap();
        i64::from_be_bytes(out.try_into().unwrap())
    }

    fn lookup_raw(
        id: i64,
        origin_url: &str,
        account: Option<&str>,
        epoch: Option<i64>,
        now_ms: i64,
        count_lookup: bool,
    ) -> Vec<u8> {
        let mut packet = Vec::new();
        packet.extend_from_slice(&id.to_be_bytes());
        put_text(&mut packet, origin_url);
        put_int(&mut packet, i32::from(account.is_some()));
        put_text(&mut packet, account.unwrap_or(""));
        put_int(&mut packet, i32::from(epoch.is_some()));
        packet.extend_from_slice(&epoch.unwrap_or(0).to_be_bytes());
        packet.extend_from_slice(&now_ms.to_be_bytes());
        put_int(&mut packet, i32::from(count_lookup));
        run(625, &packet).unwrap()
    }

    fn lookup(
        id: i64,
        origin_url: &str,
        account: Option<&str>,
        epoch: Option<i64>,
        now_ms: i64,
        count_lookup: bool,
    ) -> Option<(String, i64)> {
        let out = lookup_raw(id, origin_url, account, epoch, now_ms, count_lookup);
        let mut r = Reader(&out);
        if r.int().unwrap() == 0 {
            return None;
        }
        let target = r.text().unwrap().to_owned();
        let expires = r.long().unwrap();
        r.finish().unwrap();
        Some((target, expires))
    }

    fn put_call(
        id: i64,
        origin_url: &str,
        target_url: &str,
        account: Option<&str>,
        epoch: Option<i64>,
        now_ms: i64,
    ) -> bool {
        let mut packet = Vec::new();
        packet.extend_from_slice(&id.to_be_bytes());
        put_text(&mut packet, origin_url);
        put_text(&mut packet, target_url);
        put_int(&mut packet, i32::from(account.is_some()));
        put_text(&mut packet, account.unwrap_or(""));
        put_int(&mut packet, i32::from(epoch.is_some()));
        packet.extend_from_slice(&epoch.unwrap_or(0).to_be_bytes());
        packet.extend_from_slice(&now_ms.to_be_bytes());
        let out = run(626, &packet).unwrap();
        Reader(&out).int().unwrap() == 1
    }

    fn remove_simple(id: i64, mode: i32, text: Option<&str>) -> bool {
        let mut packet = Vec::new();
        packet.extend_from_slice(&id.to_be_bytes());
        put_int(&mut packet, mode);
        if let Some(value) = text {
            put_text(&mut packet, value);
        }
        let out = run(627, &packet).unwrap();
        Reader(&out).int().unwrap() == 1
    }

    fn remove_matching(
        id: i64,
        origin_url: &str,
        target_url: &str,
        account: Option<&str>,
        epoch: Option<i64>,
    ) -> bool {
        let mut packet = Vec::new();
        packet.extend_from_slice(&id.to_be_bytes());
        put_int(&mut packet, 1);
        put_text(&mut packet, origin_url);
        put_text(&mut packet, target_url);
        put_int(&mut packet, i32::from(account.is_some()));
        put_text(&mut packet, account.unwrap_or(""));
        put_int(&mut packet, i32::from(epoch.is_some()));
        packet.extend_from_slice(&epoch.unwrap_or(0).to_be_bytes());
        let out = run(627, &packet).unwrap();
        Reader(&out).int().unwrap() == 1
    }

    fn stats(id: i64, now_ms: i64) -> (i32, i64, i64) {
        let mut packet = Vec::new();
        packet.extend_from_slice(&id.to_be_bytes());
        packet.extend_from_slice(&now_ms.to_be_bytes());
        let out = run(628, &packet).unwrap();
        let mut r = Reader(&out);
        let size = r.int().unwrap();
        let hits = r.long().unwrap();
        let misses = r.long().unwrap();
        r.finish().unwrap();
        (size, hits, misses)
    }

    #[test]
    fn create_validates_limits_and_returns_unique_ids() {
        let first = create_cache(1_000, 2);
        let second = create_cache(1_000, 2);
        assert!(first > 0 && second > 0 && first != second);

        let mut packet = 0i64.to_be_bytes().to_vec();
        put_int(&mut packet, 2);
        assert!(run(624, &packet).is_none());

        let mut packet = 1_000i64.to_be_bytes().to_vec();
        put_int(&mut packet, 0);
        assert!(run(624, &packet).is_none());

        remove_simple(first, 4, None);
        remove_simple(second, 4, None);
    }

    #[test]
    fn ttl_expiration_is_inclusive_and_evicts_entries() {
        let id = create_cache(1_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            None,
            None,
            5_000
        ));
        assert_eq!(
            lookup(id, "https://origin/a", None, None, 5_999, false),
            Some(("https://cdn/a".to_owned(), 6_000))
        );
        assert_eq!(
            lookup(id, "https://origin/a", None, None, 6_000, false),
            None
        );
        assert_eq!(stats(id, 6_000), (0, 0, 0));
        remove_simple(id, 4, None);
    }

    #[test]
    fn account_and_epoch_are_isolated() {
        let id = create_cache(10_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            Some("account-a"),
            Some(1),
            0
        ));
        assert_eq!(
            lookup(id, "https://origin/a", Some("account-b"), Some(1), 1, false),
            None
        );
        assert_eq!(
            lookup(id, "https://origin/a", Some("account-a"), Some(2), 1, false),
            None
        );
        assert_eq!(lookup(id, "https://origin/a", None, None, 1, false), None);
        assert_eq!(
            lookup(id, "https://origin/a", Some("account-a"), Some(1), 1, false),
            Some(("https://cdn/a".to_owned(), 10_000))
        );

        assert!(put_call(
            id,
            "https://origin/guest",
            "https://cdn/guest",
            None,
            None,
            0
        ));
        assert_eq!(
            lookup(id, "https://origin/guest", None, None, 1, false),
            Some(("https://cdn/guest".to_owned(), 10_000))
        );
        remove_simple(id, 4, None);
    }

    #[test]
    fn lru_eviction_promotes_entries_on_lookup() {
        let id = create_cache(10_000, 2);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            None,
            None,
            0
        ));
        assert!(put_call(
            id,
            "https://origin/b",
            "https://cdn/b",
            None,
            None,
            0
        ));
        assert!(lookup(id, "https://origin/a", None, None, 1, false).is_some());
        assert!(put_call(
            id,
            "https://origin/c",
            "https://cdn/c",
            None,
            None,
            2
        ));
        assert_eq!(lookup(id, "https://origin/b", None, None, 3, false), None);
        assert!(lookup(id, "https://origin/a", None, None, 3, false).is_some());
        assert!(lookup(id, "https://origin/c", None, None, 3, false).is_some());
        remove_simple(id, 4, None);
    }

    #[test]
    fn put_keeps_fresh_entry_for_same_account_but_replaces_other_owner() {
        let id = create_cache(10_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/1",
            Some("a"),
            Some(1),
            0
        ));
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/2",
            Some("a"),
            Some(1),
            100
        ));
        assert_eq!(
            lookup(id, "https://origin/a", Some("a"), Some(1), 100, false),
            Some(("https://cdn/1".to_owned(), 10_000))
        );
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/3",
            Some("b"),
            Some(1),
            100
        ));
        assert_eq!(
            lookup(id, "https://origin/a", Some("b"), Some(1), 100, false),
            Some(("https://cdn/3".to_owned(), 10_100))
        );
        remove_simple(id, 4, None);
    }

    #[test]
    fn remove_if_matching_requires_every_field() {
        let id = create_cache(10_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            Some("a"),
            Some(1),
            0
        ));
        assert!(remove_matching(
            id,
            "https://origin/a",
            "https://cdn/other",
            Some("a"),
            Some(1)
        ));
        assert!(lookup(id, "https://origin/a", Some("a"), Some(1), 1, false).is_some());
        assert!(remove_matching(
            id,
            "https://origin/a",
            "https://cdn/a",
            Some("b"),
            Some(1)
        ));
        assert!(lookup(id, "https://origin/a", Some("a"), Some(1), 1, false).is_some());
        assert!(remove_matching(
            id,
            "https://origin/a",
            "https://cdn/a",
            Some("a"),
            Some(2)
        ));
        assert!(lookup(id, "https://origin/a", Some("a"), Some(1), 1, false).is_some());
        assert!(remove_matching(
            id,
            "https://origin/a",
            "https://cdn/a",
            Some("a"),
            Some(1)
        ));
        assert_eq!(
            lookup(id, "https://origin/a", Some("a"), Some(1), 1, false),
            None
        );
        remove_simple(id, 4, None);
    }

    #[test]
    fn invalidate_account_only_drops_that_account() {
        let id = create_cache(10_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            Some("a"),
            Some(1),
            0
        ));
        assert!(put_call(
            id,
            "https://origin/b",
            "https://cdn/b",
            Some("b"),
            Some(1),
            0
        ));
        assert!(put_call(
            id,
            "https://origin/g",
            "https://cdn/g",
            None,
            None,
            0
        ));
        assert!(remove_simple(id, 2, Some("a")));
        assert_eq!(
            lookup(id, "https://origin/a", Some("a"), Some(1), 1, false),
            None
        );
        assert!(lookup(id, "https://origin/b", Some("b"), Some(1), 1, false).is_some());
        assert!(lookup(id, "https://origin/g", None, None, 1, false).is_some());
        remove_simple(id, 4, None);
    }

    #[test]
    fn clear_and_destroy_remove_state_without_touching_siblings() {
        let id = create_cache(10_000, 8);
        let sibling = create_cache(10_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            None,
            None,
            0
        ));
        assert!(put_call(
            sibling,
            "https://origin/a",
            "https://cdn/a",
            None,
            None,
            0
        ));
        assert!(remove_simple(id, 3, None));
        assert_eq!(stats(id, 1), (0, 0, 0));
        assert!(lookup(sibling, "https://origin/a", None, None, 1, false).is_some());

        assert!(remove_simple(id, 4, None));
        assert_eq!(lookup(id, "https://origin/a", None, None, 1, false), None);
        assert_eq!(stats(id, 1), (0, 0, 0));
        assert!(lookup(sibling, "https://origin/a", None, None, 1, false).is_some());
        remove_simple(sibling, 4, None);
    }

    #[test]
    fn stats_count_only_requested_lookups_and_evict_expired() {
        let id = create_cache(1_000, 8);
        assert!(put_call(
            id,
            "https://origin/a",
            "https://cdn/a",
            None,
            None,
            0
        ));
        assert!(lookup(id, "https://origin/a", None, None, 1, false).is_some());
        assert!(lookup(id, "https://origin/missing", None, None, 1, false).is_none());
        assert_eq!(stats(id, 1), (1, 0, 0));

        assert!(lookup(id, "https://origin/a", None, None, 2, true).is_some());
        assert!(lookup(id, "https://origin/missing", None, None, 2, true).is_none());
        assert_eq!(stats(id, 2), (1, 1, 1));
        assert_eq!(stats(id, 1_001), (0, 1, 1));
        remove_simple(id, 4, None);
    }
}
