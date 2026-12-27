"""Check the actual debug assets and stage only the immutable release DEX for compatibility."""
import argparse
import hashlib
import re
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
SOURCES = (
    "https://raw.githubusercontent.com/ywclgl258/Raven-Plugins/main/android/v1",
    "https://ywclgl258.us.ci:8443/raven/sites",
)
MAX_BYTES = 8 << 20


def digest(data):
    if not 0 < len(data) <= MAX_BYTES:
        raise ValueError("Invalid site baseline length")
    return hashlib.sha256(data).hexdigest()


def check_debug(apk, built):
    with ZipFile(apk) as archive:
        expected = archive.read("assets/rust-sites/sha256.txt").decode("ascii").strip()
        actual = digest(archive.read("assets/rust-sites/classes.dex"))
    if actual != expected or actual != digest(built.read_bytes()):
        raise ValueError("Debug APK does not match its bundled site DEX or the Gradle output")


def pinned_base(pin, folder):
    if not re.fullmatch("[a-f0-9]{64}", pin):
        raise ValueError("Invalid release site pin")
    path = folder / f"{pin}.dex"
    if path.exists() and digest(path.read_bytes()) == pin:
        return path
    for source in SOURCES:
        try:
            with urlopen(f"{source}/packages/{pin}.dex", timeout=30) as response:
                data = response.read(MAX_BYTES + 1)
        except OSError as failure:
            last_error = failure
            continue
        if digest(data) != pin:
            raise ValueError("Release site baseline digest mismatch")
        folder.mkdir(exist_ok=True, parents=True)
        path.write_bytes(data)
        return path
    raise RuntimeError("Could not obtain the pinned release site baseline") from last_error


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--compatibility", action="store_true")
    options = parser.parse_args()
    check_debug(ROOT / "app/build/outputs/apk/debug/app-debug.apk",
                ROOT / "tools/site-canary/build/site-base/classes.dex")
    if options.compatibility:
        pin = (ROOT / "app/site-base.sha256").read_text(encoding="ascii").strip()
        print(pinned_base(pin, ROOT / "build/device-site-base"))
