#[path = "../../tools/site_manifest.rs"]
mod site_manifest;

use std::collections::HashSet;
use std::path::PathBuf;

fn main() {
    let root = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../..");
    let model = root.join("core/model/src/main/kotlin/com/raven/app/core/model");
    for name in ["SiteModels.kt", "SiteManifest.kt"] {
        println!("cargo:rerun-if-changed={}", model.join(name).display());
    }
    println!("cargo:rerun-if-changed=../../tools/site_manifest.rs");
    let entries = site_manifest::parse_site_manifest(&root);
    let sites: Vec<_> = entries.iter().map(|(id, kind, _)| (id, kind)).collect();
    let unique: HashSet<_> = sites.iter().map(|(id, _)| id).collect();
    assert!(
        !sites.is_empty() && unique.len() == sites.len(),
        "Invalid site manifest"
    );
    let output = PathBuf::from(std::env::var_os("OUT_DIR").unwrap());
    std::fs::write(output.join("live_sites.rs"), format!("&{sites:?}"))
        .expect("write live site identities");
    let hosts: String = entries
        .iter()
        .map(|(id, _, aliases)| format!("({id:?}, &{aliases:?}),"))
        .collect();
    std::fs::write(output.join("live_hosts.rs"), format!("&[{hosts}]"))
        .expect("write live site hosts");
}
