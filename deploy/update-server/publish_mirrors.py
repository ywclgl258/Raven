"""Install an offline-signed mirror revision in the local nginx web root (Linux VPS)."""
import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
from urllib.parse import urlsplit


WEB_SITES = {"jmcomic", "baozimh", "manwa2", "missav"}
API_SITES = {"mangacopy", "relamanhua"}
LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")


def unique_pairs(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"Duplicate field: {key}")
        result[key] = value
    return result


def revision(body):
    data = json.loads(body.decode("utf-8"), object_pairs_hook=unique_pairs)
    if not isinstance(data, dict) or set(data) != {"schemaVersion", "publishedAt", "entries"}:
        raise ValueError("Unexpected manifest fields")
    if type(data["schemaVersion"]) is not int or data["schemaVersion"] != 1:
        raise ValueError("Unsupported schema version")
    stamp = data["publishedAt"]
    if type(stamp) is not int or not 0 < stamp <= 2**63 - 1:
        raise ValueError("Expected positive epoch milliseconds")
    if not isinstance(data["entries"], dict):
        raise ValueError("Expected site map")
    for site, patch in data["entries"].items():
        if site not in WEB_SITES | API_SITES or not isinstance(patch, dict):
            raise ValueError("Unsupported mirror router")
        if patch.keys() - {"hosts", "apiHosts", "disabledReason"}:
            raise ValueError("Unexpected patch field")
        reason = patch.get("disabledReason")
        if reason is not None and (not isinstance(reason, str) or not reason.strip() or
                                   len(reason.encode("utf-16-le")) > 512 or
                                   any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in reason)):
            raise ValueError("Invalid disabledReason")
        for field in ("hosts", "apiHosts"):
            urls = patch.get(field, [])
            if not isinstance(urls, list) or len(urls) > 16:
                raise ValueError("Expected up to 16 HTTPS origins")
            if urls and (site in WEB_SITES) != (field == "hosts"):
                raise ValueError(f"Unsupported host group for {site}")
            seen = set()
            for url in urls:
                if not isinstance(url, str):
                    raise ValueError("Expected an HTTPS origin")
                parts = urlsplit(url)
                host = parts.hostname or ""
                labels = host.split(".")
                if (url not in (f"https://{host}", f"https://{host}/") or len(host) > 253 or
                        len(labels) < 2 or not all(LABEL.fullmatch(label) for label in labels) or
                        not re.fullmatch("[a-z]+", labels[-1]) or
                        labels[-1] in {"local", "localhost", "internal", "lan", "onion"} or host in seen):
                    raise ValueError("Invalid or duplicate HTTPS origin")
                seen.add(host)
    return stamp


def publish(manifest, signature, public_key, web_root):
    # fcntl is only required on the publishing host. Schema/signature fixtures can live on Windows.
    import fcntl
    from publish import _fsync_dir
    with manifest.open("rb") as stream:
        body = stream.read(65537)
    with signature.open("rb") as stream:
        sig = stream.read(513)
    if not 0 < len(body) <= 65536 or not 256 <= len(sig) <= 512:
        raise ValueError("Invalid mirror payload size")
    stamp = revision(body)
    digest = hashlib.sha256(body).hexdigest()
    with tempfile.TemporaryDirectory() as verify_dir:
        sig_file = Path(verify_dir) / "signature"
        sig_file.write_bytes(sig)
        subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", str(public_key),
                        "-signature", str(sig_file)], input=body, check=True)

    channel = web_root / "raven" / "mirror-channel"
    channel.mkdir(parents=True, exist_ok=True)
    with (channel / ".lock").open("a+b") as lock:
        fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
        current = channel / "current"
        previous = current / "mirrors.json"
        if previous.exists():
            prior_body = previous.read_bytes()
            if prior_body == body and (current / "mirrors.json.sig").read_bytes() == sig:
                return digest
            if revision(prior_body) >= stamp:
                raise ValueError("Expected strictly increasing publishedAt")
        target = channel / digest
        if not target.exists():
            with tempfile.TemporaryDirectory(dir=channel) as scratch:
                stage = Path(scratch) / "revision"
                stage.mkdir(mode=0o755)
                stage.chmod(0o755)
                for name, payload in (("mirrors.json", body), ("mirrors.json.sig", sig)):
                    with (stage / name).open("wb") as stream:
                        stream.write(payload)
                        stream.flush()
                        os.fchmod(stream.fileno(), 0o644)
                        os.fsync(stream.fileno())
                # nginx's static ETag includes length and seconds-resolution mtime.
                if previous.exists():
                    modified = max(int(previous.stat().st_mtime) + 1, int((stage / "mirrors.json").stat().st_mtime))
                    os.utime(stage / "mirrors.json", (modified, modified))
                _fsync_dir(stage)
                stage.rename(target)
                _fsync_dir(channel)
        if (target / "mirrors.json").read_bytes() != body or (target / "mirrors.json.sig").read_bytes() != sig:
            raise ValueError("Staged revision conflicts with signed bytes")
        link = channel / ".next"
        with contextlib.suppress(FileNotFoundError):
            link.unlink()
        link.symlink_to(target.name, target_is_directory=True)
        os.replace(link, current)
        _fsync_dir(channel)
    return digest


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("manifest", "signature", "public-key", "web-root"):
        parser.add_argument(f"--{name}", type=Path, required=True)
    args = parser.parse_args()
    try:
        print(publish(args.manifest, args.signature, args.public_key, args.web_root))
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        parser.exit(2, f"Mirror revision rejected: {error}\n")
