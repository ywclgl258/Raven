//! Host decisions for public plugin reads. The worker cannot authorize its own fallback.
use crate::{
    put_text,
    wire::{flag, Reader},
};

fn requires_host(r: &mut Reader<'_>) -> Option<bool> {
    let needs_host = flag(r)?;
    let host_only = flag(r)?;
    let network_gate = flag(r)?;
    let auth_gate = flag(r)?;
    let age_confirmation = flag(r)?;
    Some(needs_host || host_only || network_gate || auth_gate || age_confirmation)
}

pub(crate) fn run(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let event = r.text()?;
    let adapter = flag(&mut r)?;
    let action = match event {
        // START enters the normal read policy. It never grants worker access by itself.
        // A legacy worker only has a language-based home, not per-kind streams.
        "TYPED_HOME" if adapter => "HOST",
        "TYPED_HOME" => "START",
        "HOME_UPDATES" => {
            let typed = flag(&mut r)?;
            let gated = adapter && requires_host(&mut r)?;
            if gated || (adapter && typed) {
                "HOST"
            } else {
                "START"
            }
        }
        // Protected section, pending unlock or installed-only decoder, respectively.
        // Refuse inconsistent input rather than forwarding a private read to a worker.
        "FEED" | "GALLERY" | "CHAPTER" => match (adapter, flag(&mut r)?) {
            (true, true) => "HOST",
            (false, true) => return None,
            (_, false) => "START",
        },
        // A catalogue-only capability has no installed implementation or account state.
        "START" if adapter && requires_host(&mut r)? => "HOST",
        "START" => "WORKER",
        // Ignore a public reply if a challenge or worker failure intervened.
        "SUCCESS" if adapter && flag(&mut r)? => "HOST",
        "SUCCESS" => "ACCEPT",
        "CANCELLED" => "PROPAGATE",
        "INDEX_FAILURE" => "INDEX_ERROR",
        // A series sync must retain its old baseline when the catalogue is partial.
        "TRUNCATED" if flag(&mut r)? => "PROPAGATE",
        "TRUNCATED" | "SITE_ERROR" if adapter => "HOST",
        "TRUNCATED" | "SITE_ERROR" => "PROPAGATE",
        "INVALID_REPLY" if adapter => "DISABLE_AND_HOST",
        "INVALID_REPLY" => "PARSE_ERROR",
        _ => return None,
    };
    r.finish()?;
    let mut reply = Vec::new();
    put_text(&mut reply, action);
    Some(reply)
}
