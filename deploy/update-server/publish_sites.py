"""Prepare an offline-signable site catalog and publish a verified snapshot to nginx."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time

from publish import PublishLock, _fsync_dir, atomic_write_text
from publish_mirrors import LABEL, unique_pairs


def bounded(path, limit):
    with path.open("rb") as stream:
        body = stream.read(limit + 1)
    if not 0 < len(body) <= limit:
        raise ValueError(f"Invalid file size: {path.name}")
    return body


def positive(value):
    return type(value) is int and 0 < value < 2**63


def parse_index(body, *, draft=False):
    data = json.loads(body.decode(), object_pairs_hook=unique_pairs)
    if not isinstance(data, dict):
        raise ValueError("Invalid index")
    fields = {"schemaVersion", "revision", "entries"}
    if data.get("schemaVersion") in (2, 3) and not draft:
        fields.add("workerSha256")
        require_hash(data.get("workerSha256"))
    if set(data) != fields:
        raise ValueError("Unexpected site catalog fields")
    if not positive(data["schemaVersion"]) or data["schemaVersion"] not in (1, 2, 3) or not positive(data["revision"]):
        raise ValueError("Unsupported schema or revision")
    entries = data["entries"]
    if not isinstance(entries, list) or len(entries) > 128:
        raise ValueError("Expected up to 128 sites")
    seen = set()
    for entry in entries:
        if not isinstance(entry, dict) or not isinstance(entry.get("id"), str):
            raise ValueError("Expected a site entry")
        site = entry["id"]
        if not re.fullmatch("[a-z0-9][a-z0-9_-]{0,39}", site) or site == "local" or site in seen:
            raise ValueError("Invalid or duplicate site ID")
        seen.add(site)
        if entry.get("status") not in ("active", "maintenance", "disabled", "retired"):
            raise ValueError(f"Unsupported status for {site}")
        fields = {"id", "status"}
        if "engine" in entry:
            if ("version" not in entry or entry["engine"] not in ("rust-rules", "kotlin-dex")
                    or ("entry" in entry) != (entry["engine"] == "kotlin-dex")):
                raise ValueError("Engine does not match the package type")
            fields.add("engine")
        if "minHostVersion" in entry:
            if "version" not in entry or not positive(entry["minHostVersion"]):
                raise ValueError("Invalid host version")
            fields.add("minHostVersion")
        if "entry" in entry:
            fields.add("entry")
            name = entry["entry"]
            if (data["schemaVersion"] < 2 or "version" not in entry or not isinstance(name, str)
                    or not re.fullmatch(r"com\.raven\.app\.sites\.[a-z]+\.[A-Za-z0-9]+SitePlugin", name)):
                raise ValueError("Invalid executable entry")
        if "descriptor" in entry:
            fields.add("descriptor")
            if "entry" not in entry:
                raise ValueError("Standalone site requires code")
            check_descriptor(site, entry["descriptor"], signed_origins=data["schemaVersion"] == 3)
        if "version" in entry:
            if not positive(entry["version"]):
                raise ValueError("Invalid rule version")
            fields.add("version")
            if not draft:
                fields.add("sha256")
                require_hash(entry.get("sha256"))
        if set(entry) != fields:
            raise ValueError("Unexpected site fields")
    if (data["schemaVersion"] >= 2) != any("entry" in row for row in entries):
        raise ValueError("Executable entries require at least schema 2")
    return data


def require_hash(value):
    if not isinstance(value, str) or not re.fullmatch("[0-9a-f]{64}", value):
        raise ValueError("Invalid SHA-256")


def dex(folder, site, limit):
    body = bounded(folder / f"{site}.dex", limit)
    if not re.match(rb"dex\n[0-9]{3}\x00", body):
        raise ValueError("Expected DEX")
    return body


def assets(folder, data, *, publishing=False):
    size = 0
    if data["schemaVersion"] >= 2:
        body = dex(folder, "worker", 8 << 20)
        size += len(body)
        yield data, "workerSha256", "dex", body
    for row in data["entries"]:
        if "version" not in row or (publishing and row["status"] == "retired"):
            continue
        site = row["id"]
        native = "entry" in row
        body = dex(folder, site, 1 << 20) if native else rule(folder, site, row)
        size += len(body)
        if size > 16 << 20:
            raise ValueError("Site packages exceed cache budget")
        yield row, "sha256", "dex" if native else "json", body


TEMPLATES = {"cosblay": "cosblay.com", "4khd": "www.4khd.com", "4kup": "4kup.net", "everia": "everia.club"}


def check_host(host):
    labels = host.split(".") if isinstance(host, str) else []
    if (len(labels) < 2 or len(host) > 253 or not all(LABEL.fullmatch(label) for label in labels)
            or not re.fullmatch("[a-z]+", labels[-1]) or labels[-1] in {"localhost", "local", "internal", "lan", "onion"}):
        raise ValueError("Invalid origin")


PUBLIC_CAPABILITIES = {
    "FEED", "EXPLORE", "SEARCH", "ADVANCED_SEARCH", "DIRECTORY", "TAGS", "AUTHORS",
    "CHARACTERS", "COMMENTS", "RELATED", "LANGUAGE_FILTER", "STREAM_QUALITIES", "DUAL_MEDIA",
    "PREVIEW_ONLY", "LISTING_TAGS", "SERVER_EXCLUDE_TAGS",
}
KINDS = {"VIDEO", "AUDIO", "NOVEL", "PHOTO", "COMIC", "SERIAL_COMIC"}


def check_descriptor(site, info, *, signed_origins=False):
    if not isinstance(info, dict) or info.get("id") != site or site == "worker":
        raise ValueError("Invalid standalone identity")
    host = info.get("defaultHost")
    check_host(host)
    root = host.removeprefix("www.")
    mirrors = info.get("mirrorHosts", [])
    if not isinstance(mirrors, list) or not signed_origins and mirrors:
        raise ValueError("Invalid standalone mirrors")
    if "." not in root or info.get("nativeTagSettingsUrl") is not None:
        raise ValueError("Unsupported standalone origin")
    name = info.get("displayName")
    for label in (name, info.get("shortName", name)):
        if not isinstance(label, str) or not label.strip() or len(label.encode("utf-16-le")) > 96 or not label.isprintable():
            raise ValueError("Invalid display name")
    capabilities = info.get("capabilities")
    kind = info.get("primaryKind")
    kinds = info.get("supportedKinds", [kind])
    if (not isinstance(capabilities, list) or "FEED" not in capabilities or
            not all(isinstance(v, str) and v in PUBLIC_CAPABILITIES for v in capabilities) or
            not isinstance(kinds, list) or kind not in kinds or
            not all(isinstance(v, str) and v in KINDS for v in kinds)):
        raise ValueError("Unsupported site capabilities")
    sections = info.get("sections", [])
    if not isinstance(sections, list) or any(
            not isinstance(row, dict) or row.get("requiresAuth") or row.get("mediaKind", kind) not in kinds
            for row in sections):
        raise ValueError("Invalid standalone section")
    profile = info.get("networkProfile", {})
    if not isinstance(profile, dict) or profile.keys() - {"apiHosts", "mediaDomains"}:
        raise ValueError("Unsupported network profile")
    groups = [mirrors, *profile.values()]
    if any(not isinstance(domains, list) for domains in groups):
        raise ValueError("Invalid host list")
    if signed_origins and 1 + sum(map(len, groups)) > 24:
        raise ValueError("Too many signed origins")
    for domains in groups:
        for domain in domains:
            check_host(domain)
            if not signed_origins and domain != root and not domain.endswith("." + root):
                raise ValueError("Unrelated host")


def rule(folder, site, row):
    body = bounded(folder / f"{site}.json", 4096)
    data = json.loads(body.decode(), object_pairs_hook=unique_pairs)
    if not isinstance(data, dict) or data.get("engine") not in ("wordpress-photo-v1", "json-photo-v1"):
        raise ValueError("Unknown rule engine")
    host = data.get("host")
    check_host(host)
    if site in TEMPLATES and host != TEMPLATES[site]:
        raise ValueError("Invalid template origin")
    if site == "everia":
        if row.get("engine") != "rust-rules" or "minHostVersion" not in row:
            raise ValueError("The dated archive requires rust-rules and an explicit host floor")
    elif host.removeprefix("www.") == TEMPLATES["everia"]:
        raise ValueError("The dated archive belongs to the built-in site")
    name = data.get("name")
    if not isinstance(name, str) or not name.strip() or len(name.encode("utf-16-le")) > 96 or not name.isprintable():
        raise ValueError("Invalid name")
    if "search" in data and (site in TEMPLATES or data["search"] != "s"):
        raise ValueError("Unsupported search mode")
    is_json = data["engine"] == "json-photo-v1"
    if is_json and (site in TEMPLATES or row.get("engine") != "rust-rules"
                    or "minHostVersion" not in row or not {"item", "title", "link", "container"} <= data.keys()):
        raise ValueError("JSON rules require an independent site, field paths and an explicit host floor")
    selectors = {"item", "link", "thumb", "container", "image", "pager"}
    if site == "everia":
        selectors.update({"archive", "contentPager"})
    if is_json:
        selectors.add("title")
    identifier = r"(?:[A-Za-z_]|-[A-Za-z_-])[A-Za-z0-9_-]*"
    segment = rf"[.#]?{identifier}(?:[.#]{identifier})*"
    pattern = r"[a-zA-Z0-9_-]+(?:\.[a-zA-Z0-9_-]+){0,4}" if is_json else rf"{segment}(?: {segment}){{0,4}}"
    for key in data.keys() - {"engine", "name", "host", "search"}:
        value = data[key]
        if key not in selectors or not isinstance(value, str) or len(value) > 96 or not re.fullmatch(pattern, value):
            raise ValueError("Invalid photo selector")
    return body


def prepare(source, index):
    data = parse_index(bounded(source, 65536), draft=True)
    for row, key, _, payload in assets(index.parent, data):
        row[key] = hashlib.sha256(payload).hexdigest()
    text = json.dumps(data, indent=2) + "\n"
    if len(text.encode()) > 65536:
        raise ValueError("Index too large")
    atomic_write_text(index, text)


def same_package(left, right):
    # Match the immutable fields checked by Entry::upgrades in catalog_sync.rs.
    return all(left.get(key) == right.get(key)
               for key in ("sha256", "entry", "descriptor", "engine", "minHostVersion"))


def prepare_pair(source, legacy_index, signed_index, retire, min_host_version=None):
    """Stage both Android paths together from one reviewed DEX build, without signing."""
    draft = parse_index(bounded(source, 65536), draft=True)
    if min_host_version is not None and not positive(min_host_version):
        raise ValueError("Expected a positive minimum host version")
    previous = [parse_index(bounded(path, 65536)) for path in (legacy_index, signed_index)]
    if [p["schemaVersion"] for p in previous] != [2, 3] or draft["schemaVersion"] < 2:
        raise ValueError("Expected the current v2 and v3 manifests and an executable draft")
    old = [{e["id"]: e for e in p["entries"]} for p in previous]
    live = {e["id"] for e in draft["entries"]}
    missing = (old[0].keys() | old[1].keys()) - live
    if missing != set(retire):
        raise ValueError("Every omitted identity needs explicit retirement, and must be absent from the build")
    for row, key, _, payload in assets(source.parent, draft):
        row[key] = hashlib.sha256(payload).hexdigest()
    outputs = []
    revision = max(p["revision"] for p in previous)
    for prior_index, prior_rows in zip(previous, old):
        schema = prior_index["schemaVersion"]
        revision += 1
        data = dict(schemaVersion=schema, revision=revision,
                    entries=[], workerSha256=draft["workerSha256"])
        for position, site in enumerate(draft["entries"]):
            row = site.copy()
            identity = row["id"]
            prior = prior_rows.get(identity)
            historical = [rows[identity] for rows in old if identity in rows]
            if "entry" not in row:
                raise ValueError("Paired build requires a full DEX draft")
            row["minHostVersion"] = max(
                min_host_version or 1, row.get("minHostVersion", 1),
                *[item.get("minHostVersion", 1) for item in historical],
            )
            if schema == 2 and prior and "descriptor" not in prior:
                row.pop("descriptor", None)
            if any(e["status"] != "active" for e in historical) and row["status"] == "active":
                raise ValueError("Review maintenance and disabled states before restoring service")
            # A version-only change prevents the host from reusing its bundled DEX.
            if (prior and prior_index["workerSha256"] == data["workerSha256"]
                    and same_package(prior, row)):
                row["version"] = max(site["version"], prior["version"])
            else:
                highest = max((e.get("version", 0) for e in historical), default=0)
                row["version"] = max(site["version"], highest + 1)
            if schema == 3:
                legacy = outputs[0]["entries"][position]
                minimum = legacy["version"] + (0 if same_package(legacy, row) else 1)
                row["version"] = max(row["version"], minimum)
            data["entries"].append(row)
        for identity in sorted(missing):
            # Keep the last signed identity, but never rebuild or distribute frozen code.
            last = max((rows[identity] for rows in old if identity in rows),
                       key=lambda e: e.get("version", 0))
            data["entries"].append(dict(last, status="retired"))
        parse_index(json.dumps(data).encode())
        check_upgrade(prior_index, data)
        outputs.append(data)
    # A client may already have accepted the newly published v2 before it sees v3.
    check_upgrade(outputs[0], outputs[1])
    texts = [json.dumps(data, indent=2) + "\n" for data in outputs]
    if any(len(text.encode()) > 65536 for text in texts):
        raise ValueError("Index too large")
    paths = [source.with_name(f"index-v{version}.json") for version in (2, 3)]
    if {path.resolve() for path in paths} & {p.resolve() for p in (source, legacy_index, signed_index)}:
        raise ValueError("Do not overwrite source manifests")
    for path, text in zip(paths, texts):
        atomic_write_text(path, text)


def check_upgrade(old, new):
    if new["revision"] <= old["revision"]:
        raise ValueError("Revision must increase")
    current = {row["id"]: row for row in new["entries"]}
    for previous in old["entries"]:
        row = current.get(previous["id"])
        if row is None or previous["status"] == "retired" and row["status"] != "retired":
            raise ValueError("A published identity cannot disappear or leave retirement")
        permits_move = new["schemaVersion"] == 3 and "descriptor" in row
        if not permits_move and row.get("descriptor", {}).get("defaultHost") != previous.get("descriptor", {}).get("defaultHost"):
            raise ValueError("A standalone identity cannot move to a different origin")
        if row.get("version", 0) < previous.get("version", 0) or (
                row.get("version") == previous.get("version") and not same_package(row, previous)):
            raise ValueError("A changed package requires a higher version")


def install(path, body, *, mutable=False):
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists() and not mutable:
        if path.read_bytes() != body:
            raise ValueError("Immutable package conflict")
        return
    with tempfile.TemporaryDirectory(dir=path.parent) as scratch:
        target = Path(scratch) / path.name
        with target.open("xb") as stream:
            stream.write(body)
            stream.flush()
            os.fsync(stream.fileno())
        target.chmod(0o644)
        if mutable and path.exists():
            # nginx ETags combine second-resolution mtime and size.
            stamp = max(int(time.time()), int(path.stat().st_mtime) + 1)
            os.utime(target, (stamp, stamp))
        os.replace(target, path)
        _fsync_dir(path.parent)


def verify(body, sig, public_key):
    with tempfile.TemporaryDirectory() as scratch:
        proof = Path(scratch) / "index.sig"
        proof.write_bytes(sig)
        subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", str(public_key),
                        "-signature", str(proof)], input=body, check=True)


def publish_base(folder, pin, web_root):
    require_hash(pin)
    payload = dex(folder, "classes", 8 << 20)
    if hashlib.sha256(payload).hexdigest() != pin:
        raise ValueError("Base DEX differs from the APK pin")
    install(web_root / f"raven/sites/packages/{pin}.dex", payload)
    return pin


def publish(index, signature, public_key, web_root, code_signature=None, code_public_key=None):
    body = bounded(index, 65536)
    sig = bounded(signature, 512)
    digest = hashlib.sha256(body).hexdigest()
    verify(body, sig, public_key)
    data = parse_index(body)
    code_sig = None
    if data["schemaVersion"] >= 2:
        if not code_signature or not code_public_key or public_key.read_bytes() == code_public_key.read_bytes():
            raise ValueError("Independent code signature required")
        code_sig = bounded(code_signature, 512)
        verify(body, code_sig, code_public_key)
    packages = {}
    for row, key, ext, payload in assets(index.parent, data, publishing=True):
        if hashlib.sha256(payload).hexdigest() != row[key]:
            raise ValueError("Unverified package contents")
        packages[f"{row[key]}.{ext}"] = payload
    root = web_root / "raven/sites"
    if data["schemaVersion"] == 3:
        root /= "v3"
    root.mkdir(parents=True, exist_ok=True)
    current = root / "index.json"
    with PublishLock(root / ".lock"):
        old = bounded(current, 65536) if current.exists() else None
        if old and old != body:
            check_upgrade(parse_index(old), data)
        for key, package in packages.items():
            install(root / f"packages/{key}", package)
        if code_sig:
            install(root / f"signatures/{digest}.code.sig", code_sig)
        install(root / f"signatures/{digest}.sig", sig)
        if old != body:
            install(current, body, mutable=True)
    return digest


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="mode", required=True)
    build = commands.add_parser("prepare")
    build.add_argument("source", type=Path)
    build.add_argument("index", type=Path)
    pair = commands.add_parser("prepare-pair")
    pair.add_argument("source", type=Path)
    pair.add_argument("legacy_index", type=Path)
    pair.add_argument("signed_index", type=Path)
    pair.add_argument("--min-host-version", type=int, help="Raise the plugin runtime floor only for a new ABI")
    pair.add_argument("--retire", action="append", default=[])
    base = commands.add_parser("base")
    base.add_argument("folder", type=Path)
    base.add_argument("pin")
    base.add_argument("--web-root", type=Path, required=True)
    upload = commands.add_parser("publish")
    for name in ("index", "signature", "public-key", "web-root"):
        upload.add_argument("--" + name, type=Path, required=True)
    upload.add_argument("--code-signature", type=Path)
    upload.add_argument("--code-public-key", type=Path)
    args = parser.parse_args()
    if args.mode == "prepare":
        prepare(args.source, args.index)
    elif args.mode == "prepare-pair":
        prepare_pair(args.source, args.legacy_index, args.signed_index, args.retire, args.min_host_version)
    elif args.mode == "base":
        print(publish_base(args.folder, args.pin, args.web_root))
    else:
        print(publish(args.index, args.signature, args.public_key, args.web_root,
                      args.code_signature, args.code_public_key))
