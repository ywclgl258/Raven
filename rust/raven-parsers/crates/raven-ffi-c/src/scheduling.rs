//! Typed scheduling calls borrow their inputs for one call. All conversions run
//! before changing state, including validation of the output pointer.
use super::{facade::scheduling as api, RAVEN_EMPTY, RAVEN_INVALID_ARG, RAVEN_OK, RAVEN_PANIC};
use std::panic::{catch_unwind, UnwindSafe};

mod generated;
pub use generated::*;

type Checked<T> = Result<T, i32>;

fn flag(value: u8) -> Checked<bool> {
    match value {
        0 => Ok(false),
        1 => Ok(true),
        _ => Err(RAVEN_INVALID_ARG),
    }
}

unsafe fn text<'a>(value: RavenText, max: usize) -> Checked<&'a str> {
    if value.len > max || (value.len != 0 && value.data.is_null()) {
        return Err(RAVEN_INVALID_ARG);
    }
    // SAFETY: the exported API borrows caller-provided UTF-8 for this call.
    let bytes = unsafe { super::input_slice(value.data, value.len) };
    std::str::from_utf8(bytes).map_err(|_| RAVEN_INVALID_ARG)
}

unsafe fn optional_text<'a>(value: RavenText) -> Checked<Option<&'a str>> {
    if value.data.is_null() && value.len == 0 {
        Ok(None)
    } else {
        unsafe { text(value, 16 << 20) }.map(Some)
    }
}

#[cfg(feature = "sqlite")]
unsafe fn file_units(input: RavenFileUnits) -> Checked<api::Window> {
    if input.len == 0 {
        return Ok(api::Window::new());
    }
    if input.len > api::MAX_UNITS || input.data.is_null() || !input.data.is_aligned() {
        return Err(RAVEN_INVALID_ARG);
    }
    // SAFETY: the caller provides a readable aligned array for this call.
    let units = unsafe { std::slice::from_raw_parts(input.data, input.len) };
    units
        .iter()
        .map(|unit| {
            let name = unsafe { text(unit.name, api::MAX_NAME_BYTES) }?;
            Ok((name.to_owned(), unit.expected))
        })
        .collect()
}

unsafe fn output<T>(out: *mut T, work: impl FnOnce() -> Checked<T> + UnwindSafe) -> i32 {
    if out.is_null() || !out.is_aligned() {
        return RAVEN_INVALID_ARG;
    }
    match catch_unwind(work) {
        Ok(Ok(result)) => {
            // SAFETY: the caller provides writable, non-overlapping output storage.
            unsafe { out.write(result) };
            RAVEN_OK
        }
        Ok(Err(code)) => code,
        Err(_) => RAVEN_PANIC,
    }
}
