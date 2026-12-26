//! Op 650 (legacy actions), 653 (stage), 654 (rollback proof) and 655 (commit).
//! Signatures use op 771 over the original bytes. The host supplies normalized descriptors.
use crate::{network::flag, put_int, put_text, wire::Reader};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

const DEX: &str = "kotlin-dex";
const RULES: &str = "rust-rules";

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Index {
    schema_version: i32,
    revision: i64,
    entries: Vec<Entry>,
    worker_sha256: Option<String>,
}

#[derive(Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Entry {
    id: String,
    status: String,
    #[serde(default)]
    version: i64,
    sha256: Option<String>,
    entry: Option<String>,
    descriptor: Option<Value>,
    min_host_version: Option<i64>,
    engine: Option<String>,
}

#[derive(Deserialize, Serialize, Clone)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Accepted {
    hash: String,
    version: i64,
    engine: String,
    status: String,
    host: String,
    capabilities: BTreeSet<String>,
    entry: Option<String>,
    manifest: Option<String>,
    worker_sha256: Option<String>,
    min_host_version: Option<i64>,
}

fn sha256(s: &str) -> bool {
    s.len() == 64
        && s.bytes()
            .all(|b| b.is_ascii_hexdigit() && !b.is_ascii_uppercase())
}

fn class_name(s: &str) -> bool {
    let Some((group, name)) = s
        .strip_prefix("com.raven.app.sites.")
        .and_then(|s| s.split_once('.'))
    else {
        return false;
    };
    !group.is_empty()
        && group.bytes().all(|b| b.is_ascii_lowercase())
        && name
            .strip_suffix("SitePlugin")
            .is_some_and(|n| !n.is_empty() && n.bytes().all(|b| b.is_ascii_alphanumeric()))
}

impl Entry {
    fn valid(&self) -> bool {
        let id = self.id.as_bytes();
        (1..=40).contains(&id.len())
            && id[0].is_ascii_alphanumeric()
            && id
                .iter()
                .all(|&b| b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'-' | b'_'))
            && matches!(
                self.status.as_str(),
                "active" | "disabled" | "maintenance" | "retired"
            )
            && self
                .sha256
                .as_deref()
                .map_or(self.version == 0, |h| self.version > 0 && sha256(h))
            && self.min_host_version.is_none_or(|n| n > 0)
            && matches!(self.engine.as_deref(), None | Some(DEX | RULES))
            && self.entry.as_deref().is_none_or(|s| {
                self.version > 0 && class_name(s) && self.engine.as_deref() != Some(RULES)
            })
            && self.descriptor.as_ref().is_none_or(|d| {
                self.entry.is_some() && d["id"] == self.id && d["defaultHost"].is_string()
            })
    }

    fn upgrades(&self, old: &Self, signed_origins: bool) -> bool {
        let host = |row: &Self| row.descriptor.as_ref().map(|d| d["defaultHost"].clone());
        (old.status != "retired" || self.status == "retired")
            && ((signed_origins && self.descriptor.is_some()) || host(self) == host(old))
            && (self.version > old.version
                || (self.version == old.version
                    && self.sha256 == old.sha256
                    && self.entry == old.entry
                    && self.descriptor == old.descriptor
                    && self.min_host_version == old.min_host_version
                    && self.engine == old.engine))
    }
}

struct Host<'a> {
    version: i64,
    engines: Vec<&'a str>,
    blocked: Vec<&'a str>,
    code_enabled: bool,
}

impl Host<'_> {
    fn supports(&self, engine: &str, minimum: Option<i64>) -> bool {
        minimum.unwrap_or_default() <= self.version && self.engines.contains(&engine)
    }

    fn rollback(&self, row: &Entry, old: &Accepted) -> bool {
        if row.status != "active"
            || old.status != "active"
            || row.sha256.is_none()
            || old.version <= 0
            || !sha256(&old.hash)
            || !old.manifest.as_deref().is_some_and(sha256)
            || !self.supports(&old.engine, old.min_host_version)
        {
            return false;
        }
        if let Some(name) = &old.entry {
            // The old DEX must run only with its independently signed worker.
            if !self.code_enabled
                || old.engine != DEX
                || !class_name(name)
                || !old.worker_sha256.as_deref().is_some_and(sha256)
            {
                return false;
            }
        }
        row.descriptor.as_ref().is_none_or(|d| {
            let caps: HashSet<_> = d["capabilities"]
                .as_array()
                .into_iter()
                .flatten()
                .filter_map(Value::as_str)
                .collect();
            d["defaultHost"] == old.host
                && caps.len() == old.capabilities.len()
                && old.capabilities.iter().all(|s| caps.contains(s.as_str()))
        })
    }
}

fn contains(index: Option<&Index>, next: &Index, row: &Entry) -> bool {
    index.is_some_and(|i| i.worker_sha256 == next.worker_sha256 && i.entries.contains(row))
}

/// A rejection is a domain result, not a missing native operation.
fn reject(reason: &str) -> Vec<u8> {
    let mut out = vec![0; 4];
    put_text(&mut out, reason);
    out
}

pub(crate) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    if kind == 654 {
        return rollback_proof(r);
    }
    let next: Index = serde_json::from_str(r.text()?).ok()?;
    let previous: Option<Index> = serde_json::from_str(r.text()?).ok()?;
    let baseline: Option<Index> = serde_json::from_str(r.text()?).ok()?;
    let mut accepted: HashMap<String, Accepted> = serde_json::from_str(r.text()?).ok()?;
    let host = Host {
        version: r.long()?,
        engines: r.strings()?,
        blocked: r.strings()?,
        code_enabled: flag(&mut r)?,
    };
    let installed = flag(&mut r)?;
    let last = r.long()?;
    let same_digest = flag(&mut r)?;
    let (expected, digest) = if kind == 650 {
        ("", "")
    } else {
        let expected = r.text()?;
        let digest = r.text()?;
        if !sha256(digest)
            || same_digest != (expected == digest)
            || !(last == 0 && expected.is_empty() || last > 0 && sha256(expected))
            || previous
                .as_ref()
                .is_some_and(|index| index.revision != last)
            || (previous.is_none() && last > 0 && !same_digest)
        {
            return Some(reject("Invalid catalog history"));
        }
        // A legacy receipt without a proof may be upgraded only from verified history.
        if let Some(prior) = &previous {
            for row in &prior.entries {
                if let Some(old) = accepted.get_mut(&row.id).filter(|old| {
                    old.manifest.is_none()
                        && row.version == old.version
                        && row.sha256.as_ref() == Some(&old.hash)
                }) {
                    old.manifest = Some(expected.to_owned());
                    old.worker_sha256 = prior.worker_sha256.clone().filter(|_| row.entry.is_some());
                    old.min_host_version = row.min_host_version;
                }
            }
        }
        (expected, digest)
    };
    if kind != 655 {
        Reader(r.0).finish()?;
    }
    let executable = next.schema_version >= 2;
    if !(1..=3).contains(&next.schema_version)
        || next.revision <= 0
        || next.entries.len() > 128
        || next.revision < last
        || (next.revision == last && !same_digest)
        || executable != next.worker_sha256.is_some()
        || executable != next.entries.iter().any(|row| row.entry.is_some())
        || next.worker_sha256.as_deref().is_some_and(|h| !sha256(h))
    {
        return Some(reject("Invalid catalog schema or revision"));
    }
    let by_id: HashMap<_, _> = next.entries.iter().map(|row| (&row.id, row)).collect();
    if by_id.len() != next.entries.len() || !next.entries.iter().all(Entry::valid) {
        return Some(reject("Invalid catalog entry"));
    }
    if let Some(old) = &previous {
        if (old.schema_version == 3 && next.schema_version != 3)
            || old.entries.iter().any(|prior| {
                !by_id
                    .get(&prior.id)
                    .is_some_and(|row| row.upgrades(prior, next.schema_version == 3))
            })
        {
            return Some(reject("Incomplete catalog or package downgrade"));
        }
    }
    // The APK embeds the reviewed index. A stale source must not shadow the
    // next channel, even on first install with no DataStore history.
    let superseded = baseline
        .as_ref()
        .is_some_and(|base| next.revision < base.revision);
    if superseded && !same_digest {
        return Some(reject("Catalog predates the installed base"));
    }
    let mut out = 1_i32.to_be_bytes().to_vec();
    let mut selected = BTreeMap::new();
    for row in &next.entries {
        let prior = accepted.get(&row.id);
        if row.sha256.is_some() && prior.is_some_and(|old| row.version < old.version) {
            return Some(reject("Site package version must not go backwards"));
        }
        let action = if host.blocked.contains(&row.id.as_str())
            || (!host.code_enabled && row.descriptor.is_some())
        {
            "IGNORE"
        } else if superseded {
            // Restore signed restrictions and history, never the older executable.
            "BASE"
        } else if !host.supports(row.engine.as_deref().unwrap_or(DEX), row.min_host_version) {
            let base_version = baseline
                .as_ref()
                .and_then(|index| {
                    index
                        .entries
                        .iter()
                        .find(|entry| entry.id == row.id)
                        .map(|entry| entry.version)
                })
                .unwrap_or_default();
            if prior.is_some_and(|old| old.version >= base_version && host.rollback(row, old)) {
                "ROLLBACK"
            } else {
                "BASE"
            }
        } else if row.sha256.is_none() || (row.entry.is_some() && !host.code_enabled) {
            "BASE"
        } else if row.entry.is_none() {
            "RULE"
        } else if row.status != "active"
            || (row.descriptor.is_none() && contains(baseline.as_ref(), &next, row))
        {
            "IDENTITY"
        } else if installed
            && previous
                .as_ref()
                .is_some_and(|i| i.schema_version == next.schema_version)
            && contains(previous.as_ref(), &next, row)
        {
            "UNCHANGED"
        } else {
            "CODE"
        };
        put_text(&mut out, action);
        if kind != 650 {
            let package = match action {
                "ROLLBACK" => {
                    if prior?.manifest.as_deref() == Some(digest) {
                        return Some(reject("Rollback requires an earlier signed manifest"));
                    }
                    prior?.clone()
                }
                "CODE" | "UNCHANGED" | "RULE" => Accepted {
                    hash: row.sha256.clone()?,
                    version: row.version,
                    engine: row.engine.clone().unwrap_or_else(|| DEX.to_owned()),
                    status: row.status.clone(),
                    host: String::new(),
                    capabilities: BTreeSet::new(),
                    entry: row.entry.clone(),
                    manifest: Some(digest.to_owned()),
                    worker_sha256: next.worker_sha256.clone().filter(|_| row.entry.is_some()),
                    min_host_version: row.min_host_version,
                },
                _ => continue,
            };
            selected.insert(row.id.as_str(), package);
        }
    }
    if kind == 650 {
        return Some(out);
    }
    if kind == 655 {
        let current_revision = r.long()?;
        let current_digest = r.text()?;
        if current_revision != last || current_digest != expected {
            return Some(reject("Catalog changed while staging"));
        }
        return commit(r, selected, &next, digest);
    }
    let assets = assets(&next, &selected, digest)?;
    put_text(&mut out, &serde_json::to_string(&selected).ok()?);
    put_int(&mut out, assets.len() as i32);
    for asset in assets {
        put_text(&mut out, asset.hash);
        put_text(&mut out, asset.extension);
        put_int(&mut out, asset.limit);
        put_int(&mut out, asset.offline.into());
    }
    Some(out)
}

struct Asset<'a> {
    hash: &'a str,
    extension: &'static str,
    limit: i32,
    offline: bool,
}

/// Preserve catalog order within each class. Shared blobs must meet the strictest
/// size limit, and a rollback dependency must already exist in local storage.
fn assets<'a>(
    next: &Index,
    selected: &'a BTreeMap<&str, Accepted>,
    digest: &str,
) -> Option<Vec<Asset<'a>>> {
    let mut assets: Vec<Asset<'_>> = Vec::new();
    let mut add = |hash: &'a str, extension, limit, offline| {
        if let Some(existing) = assets.iter_mut().find(|asset| asset.hash == hash) {
            existing.limit = existing.limit.min(limit);
            existing.offline |= offline;
        } else {
            assets.push(Asset {
                hash,
                extension,
                limit,
                offline,
            });
        }
    };
    let mut rows = next
        .entries
        .iter()
        .filter_map(|row| selected.get(row.id.as_str()))
        .collect::<Vec<_>>();
    rows.sort_by_key(|row| (row.manifest.as_deref() != Some(digest), row.entry.is_none()));
    for row in rows {
        let offline = row.manifest.as_deref() != Some(digest);
        if row.entry.is_some() {
            add(row.worker_sha256.as_deref()?, "dex", 8 << 20, offline);
            add(&row.hash, "dex", 1 << 20, offline);
        } else {
            add(&row.hash, "json", 64 << 10, offline);
        }
    }
    Some(assets)
}

fn rollback_proof(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let prior: Index = serde_json::from_str(r.text()?).ok()?;
    let next: Index = serde_json::from_str(r.text()?).ok()?;
    let digest = r.text()?;
    let selected: HashMap<String, Accepted> = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
    let valid = sha256(digest)
        && prior.revision > 0
        && prior.revision < next.revision
        && !selected.is_empty()
        && selected.iter().all(|(id, old)| {
            let mut rows = prior.entries.iter().filter(|row| row.id == *id);
            let Some(signed) = rows.next() else {
                return false;
            };
            rows.next().is_none()
                && signed.valid()
                && old.manifest.as_deref() == Some(digest)
                && signed.status == "active"
                && old.status == signed.status
                && signed.sha256.as_ref() == Some(&old.hash)
                && signed.version == old.version
                && signed.engine.as_deref().unwrap_or(DEX) == old.engine
                && signed.entry == old.entry
                && signed.min_host_version == old.min_host_version
                && if signed.entry.is_some() {
                    old.worker_sha256.is_some() && old.worker_sha256 == prior.worker_sha256
                } else {
                    old.worker_sha256.is_none()
                }
                && next.entries.iter().any(|row| {
                    row.id == *id
                        && row.status == "active"
                        && row.version >= old.version
                        && row.descriptor == signed.descriptor
                })
        });
    Some(i32::from(valid).to_be_bytes().to_vec())
}

#[derive(Deserialize)]
struct Identity {
    host: String,
    capabilities: BTreeSet<String>,
}

/// Recompute the required package set at the DataStore transaction boundary.
/// Actual hashes are op 651 results over the same byte arrays supplied to the loaders.
fn commit(
    mut r: Reader<'_>,
    mut selected: BTreeMap<&str, Accepted>,
    next: &Index,
    digest: &str,
) -> Option<Vec<u8>> {
    let mut identities: HashMap<String, Identity> = serde_json::from_str(r.text()?).ok()?;
    let mut required = HashMap::new();
    let mut optional = HashSet::new();
    for asset in assets(next, &selected, digest)? {
        required.insert(asset.hash.to_owned(), (asset.hash.to_owned(), asset.limit));
    }
    for (id, package) in &mut selected {
        let Some(identity) = identities.remove(*id) else {
            return Some(reject("Missing loaded site identity"));
        };
        let manifest = package.manifest.as_deref()?;
        if manifest != digest {
            if package.host != identity.host || package.capabilities != identity.capabilities {
                return Some(reject("Rollback site identity mismatch"));
            }
            let prefix = format!("rollback/{manifest}");
            required.insert(format!("{prefix}/index"), (manifest.to_owned(), 64 << 10));
            required.insert(format!("{prefix}/signature"), (String::new(), 512));
            let code = format!("{prefix}/code_signature");
            if package.entry.is_some() {
                required.insert(code, (String::new(), 512));
            } else {
                optional.insert(code);
            }
        }
        package.host = identity.host;
        package.capabilities = identity.capabilities;
    }
    let mut total = 0_i32;
    let mut seen = HashSet::new();
    for _ in 0..r.count()? {
        let name = r.text()?;
        let size = r.int()?;
        let actual = r.text()?;
        let Some((expected, limit)) = required
            .remove(name)
            .or_else(|| optional.remove(name).then_some((String::new(), 512)))
        else {
            return Some(reject("Unexpected catalog asset"));
        };
        if !seen.insert(name)
            || !(1..=limit).contains(&size)
            || (expected.is_empty() && size < 256)
            || (!expected.is_empty() && actual != expected)
        {
            return Some(reject("Invalid staged catalog asset"));
        }
        total += size;
        if total > 16 << 20 {
            return Some(reject("Catalog exceeds storage limit"));
        }
    }
    r.finish()?;
    if !required.is_empty() || !identities.is_empty() {
        return Some(reject("Incomplete catalog snapshot"));
    }
    let mut out = 1_i32.to_be_bytes().to_vec();
    put_text(&mut out, &serde_json::to_string(&selected).ok()?);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn packet(index: &Value, prior: Value, accepted: Value) -> Vec<u8> {
        packet_with_base(index, prior, accepted, &Value::Null, false)
    }

    fn packet_with_base(
        index: &Value,
        prior: Value,
        accepted: Value,
        base: &Value,
        same: bool,
    ) -> Vec<u8> {
        let mut input = vec![];
        for value in [index, &prior, base, &accepted] {
            put_text(&mut input, &value.to_string());
        }
        input.extend(50_i64.to_be_bytes());
        put_int(&mut input, 1);
        put_text(&mut input, DEX);
        put_int(&mut input, 1);
        put_text(&mut input, "frozen");
        for n in [1, 0] {
            put_int(&mut input, n);
        }
        input.extend(1_i64.to_be_bytes());
        put_int(&mut input, i32::from(same));
        input
    }

    fn row(id: &str) -> Value {
        json!({"id":id,"version":2,"status":"active","sha256":"f".repeat(64)})
    }

    fn stage(index: &Value, previous: Value, accepted: Value) -> Vec<u8> {
        let mut request = packet(index, previous, accepted);
        put_text(&mut request, &"a".repeat(64));
        put_text(&mut request, &"b".repeat(64));
        request
    }

    fn dispatch(kind: i32, mut request: Vec<u8>) -> Vec<u8> {
        crate::run_operation(kind, &mut request, 0, 0, false).unwrap()
    }

    #[test]
    fn apk_revision_blocks_stale_network_code_and_restores_only_status_from_old_cache() {
        let old = json!({"schemaVersion":3,"revision":1,"workerSha256":"d".repeat(64),
            "entries":[{"id":"example","version":1,"status":"maintenance",
            "entry":"com.raven.app.sites.video.ExampleSitePlugin","sha256":"e".repeat(64)}]});
        let mut base = old.clone();
        base["revision"] = json!(2);
        base["schemaVersion"] = json!(2);
        let fresh = packet_with_base(&old, Value::Null, json!({}), &base, false);
        let bytes = dispatch(650, fresh);
        assert_eq!(Reader(&bytes).int(), Some(0));
        let cached = packet_with_base(&old, old.clone(), json!({}), &base, true);
        let bytes = dispatch(650, cached);
        let mut response = Reader(&bytes);
        assert_eq!(response.int(), Some(1));
        assert_eq!(response.text(), Some("BASE"));
        let mut current = old.clone();
        current["revision"] = json!(3);
        let updated = packet_with_base(&current, old, json!({}), &base, false);
        assert_eq!(Reader(&dispatch(650, updated)).int(), Some(1));
    }

    #[test]
    fn staging_deduplicates_worker_and_rules_and_omits_frozen_assets() {
        let mut code = row("code");
        code["entry"] = json!("com.raven.app.sites.video.OneSitePlugin");
        code["sha256"] = json!("c".repeat(64));
        let next = json!({"schemaVersion":2,"revision":2,"workerSha256":"d".repeat(64),
            "entries":[row("first"),row("frozen"),code,row("second")]});
        let prior = json!({"schemaVersion":1,"revision":1,"entries":[]});
        let input = stage(&next, prior, json!({}));
        let out = dispatch(653, input.clone());
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        for action in ["RULE", "IGNORE", "CODE", "RULE"] {
            assert_eq!(r.text(), Some(action));
        }
        let selected: Value = serde_json::from_str(r.text().unwrap()).unwrap();
        assert!(selected.get("frozen").is_none());
        assert_eq!(selected["code"]["workerSha256"], "d".repeat(64));
        assert_eq!(r.count(), Some(3));
        for (digest, ext, limit) in [
            ("d", "dex", 8 << 20),
            ("c", "dex", 1 << 20),
            ("f", "json", 64 << 10),
        ] {
            assert_eq!(r.text().unwrap(), digest.repeat(64));
            assert_eq!(r.text(), Some(ext));
            assert_eq!(r.int(), Some(limit));
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
        assert!(run(653, Reader(&input[..input.len() - 1])).is_none());
    }

    #[test]
    fn rollback_needs_exact_earlier_manifest_for_the_same_identity() {
        let mut old = row("x");
        old["version"] = json!(1);
        let prior = json!({"schemaVersion":1,"revision":1,"entries":[old]});
        let mut future = row("x");
        future["minHostVersion"] = json!(51);
        let next = json!({"schemaVersion":1,"revision":2,"entries":[future]});
        let legacy = json!({"x":{"hash":"f".repeat(64),"version":1,"engine":DEX,"host":"x.example",
            "capabilities":["FEED"],"status":"active"}});
        let base = json!({"schemaVersion":1,"revision":2,"entries":[row("x")]});
        let mut receipt = legacy.clone();
        receipt["x"]["manifest"] = json!("a".repeat(64));
        let input = packet(&next, prior.clone(), receipt.clone());
        let bytes = dispatch(650, input);
        let mut plan = Reader(&bytes);
        assert_eq!(plan.int(), Some(1));
        assert_eq!(plan.text(), Some("ROLLBACK"));
        let input = packet_with_base(&next, prior.clone(), receipt, &base, false);
        let bytes = dispatch(650, input);
        let mut plan = Reader(&bytes);
        assert_eq!(plan.int(), Some(1));
        assert_eq!(plan.text(), Some("BASE"));
        let out = dispatch(653, stage(&next, prior.clone(), legacy));
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("ROLLBACK"));
        let selected: Value = serde_json::from_str(r.text().unwrap()).unwrap();
        assert_eq!(selected["x"]["manifest"], "a".repeat(64));
        assert_eq!(r.count(), Some(1));
        assert_eq!(r.text().unwrap(), "f".repeat(64));
        assert_eq!(r.text(), Some("json"));
        assert_eq!(r.int(), Some(64 << 10));
        assert_eq!(r.int(), Some(1));
        r.finish().unwrap();
        let verify = |old: &Value, receipts: &Value| {
            let mut input = Vec::new();
            for field in [
                old.to_string(),
                next.to_string(),
                "a".repeat(64),
                receipts.to_string(),
            ] {
                put_text(&mut input, &field);
            }
            Reader(&dispatch(654, input)).int().unwrap()
        };
        assert_eq!(verify(&prior, &selected), 1);
        for (key, value) in [
            ("version", json!(2)),
            ("hash", json!("c".repeat(64))),
            ("manifest", json!("b".repeat(64))),
            ("engine", json!(RULES)),
            ("minHostVersion", json!(7)),
        ] {
            let mut tampered = selected.clone();
            tampered["x"][key] = value;
            assert_eq!(verify(&prior, &tampered), 0);
        }
        let mut replayed = prior.clone();
        replayed["revision"] = json!(2);
        assert_eq!(verify(&replayed, &selected), 0);
    }

    #[test]
    fn commit_compares_generation_and_requires_an_exact_set_of_verified_assets() {
        let prior = json!({"schemaVersion":1,"revision":1,"entries":[]});
        let index = json!({"schemaVersion":1,"revision":2,"entries":[row("x")]});
        let stage = stage(&index, prior, json!({}));
        let commit = |revision: i64, digest: &str, assets: &[(&str, i32, &str)]| {
            let mut input = stage.clone();
            input.extend(revision.to_be_bytes());
            put_text(&mut input, &digest.repeat(64));
            put_text(
                &mut input,
                r#"{"x":{"host":"x.example","capabilities":["FEED"]}}"#,
            );
            put_int(&mut input, assets.len() as i32);
            for (name, size, actual) in assets {
                put_text(&mut input, &name.repeat(64));
                put_int(&mut input, *size);
                put_text(&mut input, &actual.repeat(64));
            }
            dispatch(655, input)
        };
        let valid = ("f", 64 << 10, "f");
        let out = commit(1, "a", &[valid]);
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        let accepted: Value = serde_json::from_str(r.text().unwrap()).unwrap();
        assert_eq!(accepted["x"]["host"], "x.example");
        assert_eq!(accepted["x"]["manifest"], "b".repeat(64));
        r.finish().unwrap();
        assert_eq!(out, commit(1, "a", &[valid]));
        for rejected in [
            commit(2, "b", &[valid]),
            commit(1, "b", &[valid]),
            commit(2, "a", &[valid]),
            commit(1, "a", &[]),
            commit(1, "a", &[valid, valid]),
            commit(1, "a", &[("f", 42, "c")]),
            commit(1, "a", &[("c", 42, "c")]),
            commit(1, "a", &[("f", 0, "f")]),
            commit(1, "a", &[("f", 65537, "f")]),
        ] {
            assert_eq!(Reader(&rejected).int(), Some(0));
        }
    }

    #[test]
    fn blocked_packages_never_enter_the_download_plan() {
        let mut refused = row("old");
        refused["minHostVersion"] = json!(51);
        let mut unsupported = row("future");
        unsupported["engine"] = json!(RULES);
        let index = json!({"schemaVersion":1,"revision":2,"entries":[row("frozen"), refused, unsupported, row("new")]});
        let accepted = json!({"old":{"hash":"e".repeat(64),"manifest":"d".repeat(64),"version":1,"engine":DEX,"host":"old.example","capabilities":[],"status":"active"}});
        let mut input = packet(&index, Value::Null, accepted);
        let out = crate::network::run(650, &input).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        for action in ["IGNORE", "ROLLBACK", "BASE", "RULE"] {
            assert_eq!(r.text(), Some(action));
        }
        r.finish().unwrap();
        input.push(0);
        assert!(run(650, Reader(&input)).is_none());
    }

    #[test]
    fn missing_retired_or_changed_same_version_rejects_the_whole_snapshot() {
        let index = json!({"schemaVersion":1,"revision":2,"entries":[row("x")]});
        for (field, replacement) in [
            ("id", json!("missing")),
            ("status", json!("retired")),
            ("sha256", json!("1".repeat(64))),
            ("version", json!(3)),
        ] {
            let mut old = index.clone();
            old["revision"] = json!(1);
            old["entries"][0][field] = replacement;
            let input = packet(&index, old, json!({}));
            let out = run(650, Reader(&input)).unwrap();
            assert_eq!(Reader(&out).int(), Some(0));
        }
    }
}
