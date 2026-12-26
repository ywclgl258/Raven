#!/usr/bin/env python3
"""Atomic publisher for Raven v2 Windows x64 update channel (`/raven/releases/windows/`)."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import sys
import tempfile
from pathlib import Path

PLATFORM = "windows-x64"
SCHEMA_VERSION = 1
MAX_ARTIFACT_BYTES = 512 * 1024 * 1024
ALLOWED_EXTENSIONS = {".msi", ".zip"}
SEMVER_RE = re.compile(r"^\d+\.\d+\.\d+$")
SAFE_NAME_RE = re.compile(r"[^A-Za-z0-9._-]+")
RELEASE_ID_BASE = 9_000_000
MAX_HISTORY_ENTRIES = 20


class PublishError(Exception):
    """Fail-closed validation rejection (exit code 2)."""


def compute_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(64 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def parse_semver(value: str) -> tuple[int, int, int]:
    if not SEMVER_RE.match(value):
        raise PublishError(f"versionName must match X.Y.Z: {value!r}")
    major, minor, patch = value.split(".")
    return int(major), int(minor), int(patch)


def sanitize_filename(name: str) -> str:
    cleaned = SAFE_NAME_RE.sub("-", name).strip("-")
    if not cleaned:
        raise PublishError(f"Invalid artifact filename: {name!r}")
    return cleaned


def atomic_write_json(target: Path, payload: dict) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{target.name}.", dir=str(target.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as fh:
            json.dump(payload, fh, ensure_ascii=False, indent=2)
            fh.write("\n")
        os.replace(tmp_name, target)
    except Exception:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)
        raise


def load_ledger(path: Path) -> list[dict]:
    if not path.is_file():
        return []
    data = json.loads(path.read_text(encoding="utf-8"))
    return data if isinstance(data, list) else []


def validate_inputs(args: argparse.Namespace) -> tuple[Path, int, str, str]:
    artifact = Path(args.artifact).resolve()
    if not artifact.is_file():
        raise PublishError(f"Artifact not found: {artifact}")
    ext = artifact.suffix.lower()
    if ext not in ALLOWED_EXTENSIONS:
        raise PublishError(f"Unsupported Windows artifact extension: {ext!r} (expected .msi or .zip)")
    size_bytes = artifact.stat().st_size
    if size_bytes <= 0 or size_bytes > MAX_ARTIFACT_BYTES:
        raise PublishError(f"Artifact size out of range (1..{MAX_ARTIFACT_BYTES}): {size_bytes}")
    parse_semver(args.version_name)
    if args.version_code < 1:
        raise PublishError(f"versionCode must be >= 1: {args.version_code}")
    base_url = args.base_url.rstrip("/")
    if not base_url.startswith("https://"):
        raise PublishError(f"base_url must use HTTPS: {base_url!r}")
    sha256 = compute_sha256(artifact)
    return artifact, size_bytes, sha256, base_url


def publish_windows(args: argparse.Namespace) -> dict:
    artifact, size_bytes, sha256, base_url = validate_inputs(args)
    web_root = Path(args.web_root).resolve()
    state_dir = Path(args.state_dir).resolve() if args.state_dir else web_root.parent / ".raven-update-state"
    channel_dir = web_root / "raven" / "releases" / "windows"
    assets_dir = channel_dir / "assets"
    ledger_path = state_dir / "windows-publish-history.json"
    manifest_path = channel_dir / "latest.json"

    ledger = load_ledger(ledger_path)
    idempotent = False
    if ledger:
        latest = ledger[0]
        prev_code = int(latest["versionCode"])
        prev_name = str(latest["versionName"])
        prev_sha = str(latest["sha256"])
        if args.version_code < prev_code:
            raise PublishError(f"Version downgrade rejected: {args.version_code} < {prev_code}")
        if args.version_code == prev_code:
            if args.version_name != prev_name:
                raise PublishError(
                    f"Same versionCode {prev_code} with different versionName: {args.version_name} != {prev_name}"
                )
            if sha256 != prev_sha:
                raise PublishError(f"Same version {prev_name} ({prev_code}) with different artifact bytes")
            idempotent = True
        elif parse_semver(args.version_name) < parse_semver(prev_name):
            raise PublishError(f"versionName downgrade rejected: {args.version_name} < {prev_name}")

    release_id = RELEASE_ID_BASE + args.version_code
    safe_name = sanitize_filename(artifact.name)
    asset_file_name = f"{release_id}-{safe_name}"
    asset_path = assets_dir / asset_file_name
    asset_url = f"{base_url}/raven/releases/windows/assets/{asset_file_name}"

    assets_dir.mkdir(parents=True, exist_ok=True)
    if not idempotent or not asset_path.is_file():
        tmp_asset = assets_dir / f".{asset_file_name}.tmp"
        shutil.copy2(artifact, tmp_asset)
        if compute_sha256(tmp_asset) != sha256:
            tmp_asset.unlink(missing_ok=True)
            raise PublishError("Staged artifact SHA-256 verification failed")
        os.replace(tmp_asset, asset_path)

    history = [
        {"versionName": entry["versionName"], "versionCode": entry["versionCode"], "releaseNotes": entry.get("releaseNotes", "")}
        for entry in ledger
        if not (int(entry["versionCode"]) == args.version_code)
    ][:MAX_HISTORY_ENTRIES]

    manifest = {
        "schemaVersion": SCHEMA_VERSION,
        "platform": PLATFORM,
        "versionName": args.version_name,
        "versionCode": args.version_code,
        "assetUrl": asset_url,
        "assetFileName": asset_file_name,
        "sizeBytes": size_bytes,
        "sha256": sha256,
        "releaseNotes": args.release_notes or "",
        "history": history,
    }
    atomic_write_json(manifest_path, manifest)

    new_entry = {
        "versionName": args.version_name,
        "versionCode": args.version_code,
        "assetFileName": asset_file_name,
        "sizeBytes": size_bytes,
        "sha256": sha256,
        "releaseNotes": args.release_notes or "",
    }
    updated_ledger = [new_entry] + [e for e in ledger if int(e["versionCode"]) != args.version_code]

    keep_count = max(0, int(args.keep_previous)) + 1
    retained = updated_ledger[:keep_count]
    retained_files = {entry["assetFileName"] for entry in retained}
    pruned_files: list[str] = []
    for entry in updated_ledger[keep_count:]:
        fname = entry["assetFileName"]
        if fname in retained_files:
            continue
        candidate = assets_dir / fname
        if candidate.is_file():
            candidate.unlink()
            pruned_files.append(fname)

    state_dir.mkdir(parents=True, exist_ok=True)
    atomic_write_json(ledger_path, updated_ledger[: MAX_HISTORY_ENTRIES + keep_count])

    return {
        "status": "ok",
        "platform": PLATFORM,
        "versionName": args.version_name,
        "versionCode": args.version_code,
        "assetFileName": asset_file_name,
        "assetUrl": asset_url,
        "sizeBytes": size_bytes,
        "sha256": sha256,
        "idempotent": idempotent,
        "retainedAssets": [e["assetFileName"] for e in retained],
        "prunedAssets": pruned_files,
    }


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Publish Raven v2 Windows x64 update artifact")
    parser.add_argument("--artifact", required=True, help="Path to .msi or .zip release artifact")
    parser.add_argument("--version-name", required=True, help="3-part semver versionName (e.g. 2.0.0)")
    parser.add_argument("--version-code", required=True, type=int, help="Strictly increasing positive integer")
    parser.add_argument("--web-root", required=True, help="Update server web root directory")
    parser.add_argument("--base-url", required=True, help="Public HTTPS base URL of update server")
    parser.add_argument("--release-notes", default="", help="Optional release notes text")
    parser.add_argument("--state-dir", default=None, help="Retention ledger directory outside web root")
    parser.add_argument("--keep-previous", type=int, default=2, help="Number of previous assets to retain")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        summary = publish_windows(args)
    except PublishError as exc:
        print(json.dumps({"status": "rejected", "reason": str(exc)}, ensure_ascii=False), file=sys.stderr)
        return 2
    print(json.dumps(summary, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
