wit_bindgen::generate!({
    path: "../../wit",
    world: "site-world",
});

use exports::raven::plugin::site_plugin::{Guest, SiteDescriptor};
use raven::plugin::host_kit;

struct SampleEchoPlugin;

impl Guest for SampleEchoPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: "sample-echo".to_string(),
            name: "Sample Echo (WASM)".to_string(),
            primary_kind: "COMIC".to_string(),
            version: "0.1.0".to_string(),
        }
    }

    fn ping(input: String) -> String {
        let normalized = host_kit::normalize_url(&input);
        let hash = host_kit::sha256_hex(&normalized);
        format!("echo|{normalized}|{hash}")
    }
}

export!(SampleEchoPlugin);
