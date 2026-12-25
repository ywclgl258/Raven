//! Bounded response-body reading and transfer. Host adapters supply the stream
//! operations; every limit, growth step and cancellation check lives here.
pub const MAX: i32 = 48 << 20;
pub const STEP: i32 = 32 << 10;
pub const CHUNK: i32 = 64 << 10;
pub const LIMIT_ERROR: &str = "com/raven/app/core/common/ResponseLimitExceeded";

pub enum ReadFailure {
    LimitBefore { expected: i64, limit: i32 },
    LimitDuring { limit: i32 },
    LengthMismatch,
    Io,
}

pub trait ReadSink {
    fn guard(&mut self) -> bool;
    fn allocate(&mut self, len: i32) -> bool;
    fn resize(&mut self, len: i32) -> bool;
    fn set(&mut self, index: i32, byte: u8) -> bool;
    fn read_byte(&mut self) -> Option<i32>;
    fn read(&mut self, offset: i32, len: i32) -> Option<i32>;
}

pub fn read_body(
    sink: &mut impl ReadSink,
    expected: i64,
    limit: i32,
    exact: bool,
) -> Result<(), ReadFailure> {
    if expected > i64::from(limit) {
        return Err(ReadFailure::LimitBefore { expected, limit });
    }
    let hint = i32::try_from(expected).unwrap_or(0);
    let mut capacity = if hint > 0 { hint.min(256 << 10) } else { 8192 }.min(limit);
    if !sink.allocate(capacity) {
        return Err(ReadFailure::Io);
    }
    let mut used = 0;
    loop {
        // Preserve the pending exception. Diagnostics only identify the failed phase.
        if !sink.guard() {
            return Err(ReadFailure::Io);
        }
        if used == capacity {
            // Probe before growing. An exact-length response returns the original array.
            let next = match sink.read_byte() {
                Some(value) => value,
                None => return Err(ReadFailure::Io),
            };
            if next == -1 {
                break;
            }
            if used == limit {
                return Err(ReadFailure::LimitDuring { limit });
            }
            let byte = match u8::try_from(next) {
                Ok(value) => value,
                Err(_) => return Err(ReadFailure::Io),
            };
            capacity = (capacity * 2).max(hint).max(1).min(limit);
            if !sink.resize(capacity) {
                return Err(ReadFailure::Io);
            }
            if !sink.set(used, byte) {
                return Err(ReadFailure::Io);
            }
            used += 1;
            continue;
        }
        let requested = (capacity - used).min(STEP);
        let n = match sink.read(used, requested) {
            Some(value) => value,
            None => return Err(ReadFailure::Io),
        };
        if n == -1 {
            break;
        }
        if !(1..=requested).contains(&n) {
            return Err(ReadFailure::Io);
        }
        used += n;
    }
    if exact && i64::from(used) != expected {
        return Err(ReadFailure::LengthMismatch);
    }
    if used == capacity || sink.resize(used) {
        Ok(())
    } else {
        Err(ReadFailure::Io)
    }
}

pub trait TransferIo {
    fn guard(&mut self) -> bool;
    fn capacity(&mut self) -> Option<i32>;
    fn read(&mut self, requested: i32, relay: bool) -> Option<i32>;
    fn write(&mut self, count: i32) -> bool;
    fn progress(&mut self, total: i64) -> bool;
    fn throw_limit(&mut self, limit: i64);
}

pub fn transfer(io: &mut impl TransferIo, limit: i64, relay: bool) -> Option<i64> {
    let capacity = io.capacity()?;
    if capacity <= 0 {
        return None;
    }
    let mut total = 0;
    loop {
        // Range responses stop exactly at their declared end. A file transfer
        // instead checks for trailing data before accepting the file.
        if relay && total == limit {
            return Some(total);
        }
        if !io.guard() {
            return None;
        }
        let requested = if relay {
            (limit - total).min(i64::from(capacity)) as i32
        } else {
            capacity
        };
        let count = io.read(requested, relay)?;
        if count == -1 || relay && count == 0 {
            return Some(total);
        }
        if !(1..=requested).contains(&count) {
            return None;
        }
        if i64::from(count) > limit - total {
            io.throw_limit(limit);
            return None;
        }
        if !io.guard() {
            return None;
        }
        if !io.write(count) {
            return None;
        }
        total += i64::from(count);
        if !io.progress(total) {
            return None;
        }
    }
}
