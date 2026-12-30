//! Host policy for a single isolated plugin call. No URL, header value or account identifier
//! is part of these frames. The host owns the HTTP adapter and enforces the returned budget.
use crate::{
    put_int,
    wire::{flag, Reader},
};

pub(crate) fn run(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let mut out = Vec::new();
    match r.text()? {
        "OPEN" => {
            let operation = r.text()?;
            let live = flag(&mut r)?;
            let signed_origins = flag(&mut r)?;
            let login = flag(&mut r)?;
            let handle = flag(&mut r)?;
            let matching_index = flag(&mut r)?;
            let use_index = matching_index
                && !signed_origins
                && !login
                && matches!(operation, "feed" | "video");
            let limit = if live && matches!(operation, "home" | "feed" | "search") {
                24
            } else {
                12
            };
            let timeout_ms = if use_index {
                60_000
            } else if live && matches!(operation, "search" | "feed") {
                45_000
            } else {
                20_000
            };
            put_int(&mut out, limit);
            put_int(&mut out, timeout_ms);
            put_int(&mut out, use_index.into());
            put_int(&mut out, (operation == "video" && !login && !handle).into());
        }
        "REQUEST" => {
            let post = flag(&mut r)?;
            let login = flag(&mut r)?;
            let live = flag(&mut r)?;
            let epoch = flag(&mut r)?;
            let site_scope = flag(&mut r)?;
            let cookies = flag(&mut r)?;
            let requested_ms = r.long()?;
            let read = !post && !login && live;
            let session = read && epoch && site_scope && cookies;
            let timeout_ms = if read {
                requested_ms.clamp(0, 40_000) as i32
            } else {
                0
            };
            put_int(&mut out, session.into());
            put_int(&mut out, timeout_ms);
        }
        "RETRY" => {
            let anonymous_video = flag(&mut r)?;
            let attempts = r.int()?;
            let get = flag(&mut r)?;
            let page = flag(&mut r)?;
            let cookies = flag(&mut r)?;
            let isolated = flag(&mut r)?;
            let range = flag(&mut r)?;
            let authorization = flag(&mut r)?;
            let eof = flag(&mut r)?;
            let retry = anonymous_video
                && attempts == 1
                && get
                && page
                && !cookies
                && isolated
                && !range
                && !authorization
                && eof;
            put_int(&mut out, retry.into());
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}
