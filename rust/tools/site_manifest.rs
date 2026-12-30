use regex::Regex;
use std::collections::BTreeMap;
use std::path::Path;

#[cfg(test)]
pub fn parse_site_manifest_entries(root: &Path) -> Vec<(String, String)> {
    parse_site_manifest(root)
        .into_iter()
        .map(|(id, kind, _)| (id, kind))
        .collect()
}

pub fn parse_site_manifest(root: &Path) -> Vec<(String, String, Vec<String>)> {
    let site_id_src = std::fs::read_to_string(
        root.join("core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt"),
    )
    .expect("read SiteModels.kt");
    let id_re =
        Regex::new(r#"val\s+([A-Z0-9_]+)\s*=\s*SiteId\(\s*"([^"]+)"\s*\)"#).expect("id regex");
    let mut enum_to_id = BTreeMap::new();
    for cap in id_re.captures_iter(&site_id_src) {
        enum_to_id.insert(cap[1].to_string(), cap[2].to_string());
    }

    let manifest_src = std::fs::read_to_string(
        root.join("core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt"),
    )
    .expect("read SiteManifest.kt");
    let entry_re = Regex::new(
        r#"(?m)^\s*entry\(\s*SiteId\.([A-Z0-9_]+)\s*,\s*SiteGroup\.([A-Z_]+)\s*,([^)]*)\)"#,
    )
    .expect("entry regex");
    let mut entries = Vec::new();
    for cap in entry_re.captures_iter(&manifest_src) {
        let enum_name = &cap[1];
        let group = cap[2].to_string();
        let site_id = enum_to_id
            .get(enum_name)
            .cloned()
            .unwrap_or_else(|| panic!("SiteId.{enum_name} missing in SiteModels.kt"));
        let hosts: Vec<_> = cap[3]
            .trim()
            .trim_end_matches(',')
            .split(',')
            .map(|literal| {
                let host = literal
                    .trim()
                    .strip_prefix('"')
                    .and_then(|v| v.strip_suffix('"'))
                    .expect("SiteManifest hosts must be string literals");
                assert!(
                    !host.is_empty()
                        && host
                            .bytes()
                            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-')),
                    "Invalid SiteManifest host for {site_id}"
                );
                host.to_ascii_lowercase()
            })
            .collect();
        entries.push((site_id, group, hosts));
    }
    entries
}
