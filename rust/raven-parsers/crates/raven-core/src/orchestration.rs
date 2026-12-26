//! Bounded admission and page lifetimes. The host owns coroutine continuations,
//! plugin calls and card objects. Neither query nor credentials enter a queue.
mod bridge;
pub use bridge::run;
use std::{
    collections::{BTreeSet, HashMap},
    sync::{
        atomic::{AtomicUsize, Ordering},
        Arc, LazyLock, Mutex,
    },
};

#[derive(Default)]
struct State {
    next: i32,
    queues: HashMap<i32, Queue>,
    pages: HashMap<i32, Page>,
}

static STATE: LazyLock<Mutex<State>> = LazyLock::new(|| Mutex::new(State::default()));

impl State {
    fn handle(&mut self) -> Option<i32> {
        if self.queues.len() + self.pages.len() >= 4096 {
            return None;
        }
        self.next = self.next.checked_add(1)?;
        Some(self.next)
    }
}

struct Queue {
    limit: usize,
    next: i32,
    // The first 'limit' live tickets are admitted. Removing a cancelled
    // waiter cannot displace an active owner or disturb FIFO order.
    live: BTreeSet<i32>,
}

pub fn enter(mut id: i32, limit: i32) -> Option<(i32, i32, bool)> {
    let limit = usize::try_from(limit).ok()?;
    if !(1..=64).contains(&limit) {
        return None;
    }
    let mut state = STATE.lock().ok()?;
    if id == 0 {
        id = state.handle()?;
        state.queues.insert(
            id,
            Queue {
                limit,
                next: 0,
                live: BTreeSet::new(),
            },
        );
    }
    let queue = state.queues.get_mut(&id)?;
    if queue.limit != limit || queue.live.len() >= 65536 {
        return None;
    }
    queue.next = queue.next.checked_add(1)?;
    queue.live.insert(queue.next);
    Some((id, queue.next, queue.live.len() <= limit))
}

pub fn leave(id: i32, ticket: i32) -> Option<(i32, bool)> {
    let mut state = STATE.lock().ok()?;
    let queue = state.queues.get_mut(&id)?;
    let active = queue.live.iter().take(queue.limit).any(|t| *t == ticket);
    if !queue.live.remove(&ticket) {
        return None;
    }
    let wake = if active {
        queue.live.iter().nth(queue.limit - 1).copied()
    } else {
        None
    };
    let empty = queue.live.is_empty();
    if empty {
        state.queues.remove(&id);
    }
    Some((wake.unwrap_or(0), empty))
}

#[derive(PartialEq)]
pub struct Epochs {
    pub intent: i64,
    pub session: i64,
    pub route: i64,
}

enum Decision {
    Stale,
    Commit,
    Continue(i32),
}

struct Page {
    epochs: Epochs,
    requested: Option<i32>,
    skips_left: i32,
    // Only the outstanding request retains the cursor. History uses fingerprints.
    scope: Option<Scope>,
    cursors: BTreeSet<[u8; 32]>,
}

struct Scope {
    ticket: i32,
    cursor: Option<Arc<Cursor>>,
}

static CURSOR_BYTES: AtomicUsize = AtomicUsize::new(0);
const MAX_CURSOR: usize = 1 << 20;
const MAX_CURSORS: usize = 16 << 20;

struct Cursor {
    text: Option<String>,
    key: Fingerprint,
}

impl Cursor {
    fn retain(value: &str, key: Fingerprint) -> Arc<Self> {
        let size = value.len();
        // If there is no room, the host can still use the candidate it supplied.
        // The request ticket and cycle detection are independent of this budget.
        let text = if size > MAX_CURSOR {
            None
        } else if CURSOR_BYTES.fetch_add(size, Ordering::Relaxed) <= MAX_CURSORS - size {
            Some(value.to_owned())
        } else {
            CURSOR_BYTES.fetch_sub(size, Ordering::Relaxed);
            None
        };
        Arc::new(Self { text, key })
    }
}

impl Drop for Cursor {
    fn drop(&mut self) {
        if let Some(value) = self.text.take() {
            let mut bytes = value.into_bytes();
            crate::security::zeroize_bytes(&mut bytes);
            CURSOR_BYTES.fetch_sub(bytes.len(), Ordering::Relaxed);
        }
    }
}

fn begin(
    epochs: Epochs,
    current: i32,
    next_page: Option<i32>,
    skips_left: i32,
) -> Option<(i32, i32)> {
    register(epochs, current, next_page, skips_left, None)
}

pub fn begin_scoped(
    epochs: Epochs,
    current: i32,
    next_page: Option<i32>,
    skips_left: i32,
    cursor: Option<&str>,
) -> Option<(i32, i32, i32)> {
    let ticket = 1;
    let scope = Scope {
        ticket,
        cursor: cursor.map(|value| Cursor::retain(value, fingerprint(value))),
    };
    let (handle, page) = register(epochs, current, next_page, skips_left, Some(scope))?;
    Some((handle, page, ticket))
}

fn register(
    epochs: Epochs,
    current: i32,
    next_page: Option<i32>,
    skips_left: i32,
    scope: Option<Scope>,
) -> Option<(i32, i32)> {
    let requested = next_page.unwrap_or_else(|| current.wrapping_add(1));
    if !(0..=64).contains(&skips_left) {
        return None;
    }
    let mut state = STATE.lock().ok()?;
    let handle = state.handle()?;
    state.pages.insert(
        handle,
        Page {
            epochs,
            requested: Some(requested),
            skips_left,
            scope,
            cursors: BTreeSet::new(),
        },
    );
    Some((handle, requested))
}

type Fingerprint = [u8; 32];

fn fingerprint(cursor: &str) -> Fingerprint {
    let hash = ring::digest::digest(&ring::digest::SHA256, cursor.as_bytes());
    let mut key = [0; 32];
    key.copy_from_slice(hash.as_ref());
    key
}

impl Page {
    fn track_cursor(
        &mut self,
        prior: Option<Fingerprint>,
        candidate: Option<Fingerprint>,
        progressed: bool,
    ) -> bool {
        // Some plugins reuse a partition name while advancing by page number.
        if progressed {
            self.cursors.clear();
        } else if self.cursors.len() >= 66 {
            return false;
        } else if let Some(value) = prior {
            self.cursors.insert(value);
        }
        candidate.is_none_or(|key| self.cursors.insert(key))
    }

    fn decide(&mut self, requested: i32, next_page: Option<i32>, skip: bool) -> Decision {
        if skip && self.skips_left > 0 {
            self.skips_left -= 1;
            let next = next_page.unwrap_or_else(|| requested.wrapping_add(1));
            self.requested = Some(next);
            Decision::Continue(next)
        } else {
            Decision::Commit
        }
    }
}

pub struct PageResponse<'a> {
    pub handle: i32,
    pub epochs: Epochs,
    pub requested: i32,
    pub next_page: Option<i32>,
    pub more: bool,
    pub filtered: bool,
    pub previous: Option<&'a str>,
    pub next: Option<&'a str>,
    pub progressed: bool,
}

#[derive(Default)]
pub struct PageOutcome {
    pub accepted: bool,
    pub more: bool,
    pub continuing: bool,
    pub page: i32,
    pub ticket: i32,
    cursor: Option<Arc<Cursor>>,
}

impl PageOutcome {
    /// The supplied next cursor is retained only for continued, in-budget requests.
    pub fn retained_cursor(&self) -> Option<&str> {
        self.cursor.as_ref()?.text.as_deref()
    }
}

// Consume one outstanding request and decide whether to continue under a
// single lock. Hashing is bounded by the reader and never holds the queue lock.
pub fn accept_page(response: PageResponse<'_>, ticket: Option<i32>) -> Option<PageOutcome> {
    let mut prior = response.previous.map(fingerprint);
    let candidate = response.next.map(fingerprint);
    // Drop after the lock guard so wiping a large cursor does not block the queues.
    let retired;
    let mut state = STATE.lock().ok()?;
    let page = state.pages.get_mut(&response.handle)?;
    if page.requested != Some(response.requested) || page.scope.as_ref().map(|s| s.ticket) != ticket
    {
        return Some(PageOutcome::default());
    }
    if let Some(scope) = &mut page.scope {
        retired = scope.cursor.take();
        prior = retired.as_ref().map(|cursor| cursor.key);
    }
    page.requested = None;
    if page.epochs != response.epochs {
        return Some(PageOutcome::default());
    }
    let more = response.more && page.track_cursor(prior, candidate, response.progressed);
    let decision = page.decide(
        response.requested,
        response.next_page,
        more && response.filtered,
    );
    let mut result = PageOutcome {
        accepted: true,
        more,
        page: response.requested,
        ..PageOutcome::default()
    };
    if let Decision::Continue(next) = decision {
        result.continuing = true;
        result.page = next;
        if let Some(scope) = &mut page.scope {
            // A cursor-only plugin can request page 1 repeatedly. A unique ticket
            // prevents a late duplicate for page 1 from consuming its successor.
            scope.ticket += 1;
            scope.cursor = response
                .next
                .zip(candidate)
                .map(|(value, key)| Cursor::retain(value, key));
            result.ticket = scope.ticket;
            result.cursor.clone_from(&scope.cursor);
        }
    }
    Some(result)
}

// The original split operations remain available to older callers.
fn advance(
    handle: i32,
    epochs: Epochs,
    requested: i32,
    next_page: Option<i32>,
    more: bool,
    filtered: bool,
) -> Option<Decision> {
    let mut state = STATE.lock().ok()?;
    let page = state.pages.get_mut(&handle)?;
    if page.scope.is_some() || page.requested != Some(requested) {
        return None;
    }
    page.requested = None;
    Some(if page.epochs != epochs {
        Decision::Stale
    } else {
        page.decide(requested, next_page, more && filtered)
    })
}

fn cursor_progress(
    handle: i32,
    epochs: Epochs,
    requested: i32,
    previous: Option<&str>,
    next: &str,
    progressed: bool,
) -> Option<bool> {
    let prior = previous.map(fingerprint);
    let candidate = fingerprint(next);
    let mut state = STATE.lock().ok()?;
    let page = state.pages.get_mut(&handle)?;
    if page.scope.is_some() || page.epochs != epochs || page.requested != Some(requested) {
        return Some(false);
    }
    Some(page.track_cursor(prior, Some(candidate), progressed))
}

pub fn close(handle: i32) -> Option<bool> {
    let removed = STATE.lock().ok()?.pages.remove(&handle);
    Some(removed.is_some())
}

#[cfg(test)]
#[test]
fn scoped_cursor_budget_releases_on_replacement_and_close() {
    let value = "x".repeat(MAX_CURSOR);
    let epochs = || Epochs {
        intent: 7,
        session: 3,
        route: 4,
    };
    let windows = (0..MAX_CURSORS / MAX_CURSOR)
        .map(|_| begin_scoped(epochs(), 1, None, 2, Some(&value)).unwrap().0)
        .collect::<Vec<_>>();
    assert_eq!(CURSOR_BYTES.load(Ordering::Relaxed), MAX_CURSORS);
    let omitted = Cursor::retain("extra", fingerprint("extra"));
    assert!(omitted.text.is_none());
    assert_eq!(omitted.key, fingerprint("extra"));
    let response = PageResponse {
        handle: windows[0],
        epochs: epochs(),
        requested: 2,
        next_page: Some(3),
        more: true,
        filtered: true,
        previous: None,
        next: None,
        progressed: true,
    };
    assert!(accept_page(response, Some(1)).unwrap().continuing);
    assert_eq!(
        CURSOR_BYTES.load(Ordering::Relaxed),
        MAX_CURSORS - MAX_CURSOR
    );
    for handle in windows {
        assert_eq!(close(handle), Some(true));
    }
    assert_eq!(CURSOR_BYTES.load(Ordering::Relaxed), 0);
}

pub fn subscription(
    kind: i32,
    unread: bool,
    force: bool,
    now: i64,
    next_check: Option<i64>,
    title: &str,
) -> Option<bool> {
    let early = next_check.is_some_and(|due| now < due);
    let skip = match kind {
        0 => false, // Tag without a persisted baseline.
        1 => unread || early,
        2 => {
            unread || early || {
                let title = title.to_ascii_lowercase();
                [
                    "已完结",
                    "[完结]",
                    "【完结】",
                    "(完)",
                    "（完）",
                    "[completed]",
                ]
                .iter()
                .any(|marker| title.contains(marker))
            }
        }
        _ => return None,
    };
    Some(!force && skip)
}
