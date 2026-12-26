//! File permits are transferred under the queue lock. An event-driven host
//! wakes exactly the returned ticket after its JNI call has finished.
use std::{
    cmp::Reverse,
    collections::{BTreeSet, HashMap},
    sync::{Arc, LazyLock, Mutex},
};
use tokio::sync::{OwnedSemaphorePermit, Semaphore};

type Order = (Reverse<i32>, i64, i64);

struct Slots {
    capacity: Arc<Semaphore>,
    next: i64,
    live: HashMap<i64, Ticket>,
    waiting: BTreeSet<Order>,
}

enum Ticket {
    Waiting(Order),
    Active(OwnedSemaphorePermit),
}

impl Default for Slots {
    fn default() -> Self {
        Self {
            capacity: Arc::new(Semaphore::new(2)),
            next: 0,
            live: HashMap::new(),
            waiting: BTreeSet::new(),
        }
    }
}

impl Slots {
    fn enter(&mut self, priority: i32, created: i64) -> Option<(i64, bool)> {
        self.next = self.next.checked_add(1)?;
        let id = self.next;
        let ticket = match self.capacity.clone().try_acquire_owned() {
            Ok(permit) => Ticket::Active(permit),
            Err(_) => {
                let key = (Reverse(priority), created, id);
                self.waiting.insert(key);
                Ticket::Waiting(key)
            }
        };
        let ready = matches!(ticket, Ticket::Active(_));
        self.live.insert(id, ticket);
        Some((id, ready))
    }

    fn leave(&mut self, id: i64) -> Option<i64> {
        match self.live.remove(&id)? {
            Ticket::Waiting(key) => {
                self.waiting.remove(&key);
            }
            Ticket::Active(permit) => {
                if let Some((_, _, next)) = self.waiting.pop_first() {
                    self.live.insert(next, Ticket::Active(permit));
                    return Some(next);
                }
            }
        }
        Some(0)
    }
}

// Polling clients cannot deliver an event to another host's coroutine.
// Keep their original FIFO domain independent of Android's event queue.
static POLLED: LazyLock<Mutex<Slots>> = LazyLock::new(Default::default);
static EVENTS: LazyLock<Mutex<Slots>> = LazyLock::new(Default::default);

pub fn acquire_file(version: i32) -> Option<(i64, bool)> {
    if version != 1 {
        return None;
    }
    POLLED.lock().ok()?.enter(0, 0)
}

pub fn file_ready(ticket: i64) -> Option<bool> {
    let slots = POLLED.lock().ok()?;
    Some(matches!(slots.live.get(&ticket)?, Ticket::Active(_)))
}

pub fn release_file(ticket: i64) -> Option<bool> {
    Some(POLLED.lock().ok()?.leave(ticket).is_some())
}

pub fn reserve_file(priority: i32, created: i64) -> Option<(i64, bool)> {
    EVENTS.lock().ok()?.enter(priority, created)
}

pub fn return_file(ticket: i64) -> Option<i64> {
    EVENTS.lock().ok()?.leave(ticket)
}

#[test]
fn cancellations_release_waiters_and_active_permits() {
    use crate::{orchestration::run, wire::Reader};
    let acquire = || {
        let bytes = run(853, &1i32.to_be_bytes()).unwrap();
        let mut r = Reader(&bytes);
        (r.long().unwrap(), r.int().unwrap())
    };
    let check = |kind, id: i64| run(kind, &id.to_be_bytes()).and_then(|v| Reader(&v).int());
    let (a, first) = acquire();
    let (b, second) = acquire();
    let (c, third) = acquire();
    let (d, fourth) = acquire();
    assert_eq!([first, second, third, fourth], [1, 1, 0, 0]);
    assert_eq!(check(855, c), Some(1));
    assert_eq!(check(854, d), Some(0));
    assert_eq!(check(855, b), Some(1));
    assert_eq!(check(854, d), Some(1));
    assert_eq!(check(854, c), None);
    assert_eq!(check(855, a), Some(1));
    assert_eq!(check(855, d), Some(1));
    assert_eq!(POLLED.lock().unwrap().capacity.available_permits(), 2);
}

#[test]
fn release_notifies_one_owner_and_a_cancelled_grant_is_handed_on() {
    use crate::{media::run, put_int, put_text, wire::Reader};
    let enter = |priority, created: i64| {
        let mut data = Vec::new();
        put_text(&mut data, "ENTER");
        put_int(&mut data, priority);
        data.extend(created.to_be_bytes());
        data.push(0);
        assert!(run(859, &data).is_none());
        data.pop();
        let result = run(859, &data).unwrap();
        let mut r = Reader(&result);
        (r.long().unwrap(), r.int().unwrap())
    };
    let leave = |id: i64| {
        let mut data = Vec::new();
        put_text(&mut data, "LEAVE");
        data.extend(id.to_be_bytes());
        data.push(0);
        assert!(run(859, &data).is_none());
        data.pop();
        run(859, &data).and_then(|bytes| Reader(&bytes).long())
    };
    let (a, first) = enter(0, 0);
    let (b, second) = enter(0, 0);
    let (c, third) = enter(1, 10);
    let (d, fourth) = enter(i32::MAX, 20);
    let (e, fifth) = enter(i32::MAX, 10);
    let (f, sixth) = enter(i32::MAX, 10);
    assert_eq!(
        [first, second, third, fourth, fifth, sixth],
        [1, 1, 0, 0, 0, 0]
    );
    assert_eq!(leave(c), Some(0));
    assert_eq!(leave(a), Some(e));
    assert_eq!(leave(e), Some(f));
    assert_eq!(leave(e), None);
    assert_eq!(leave(b), Some(d));
    assert_eq!(leave(d), Some(0));
    assert_eq!(leave(f), Some(0));
    let slots = EVENTS.lock().unwrap();
    assert!(slots.waiting.is_empty() && slots.live.is_empty());
    assert_eq!(slots.capacity.available_permits(), 2);
}
