"""Exercise only a fresh, read-only RavenVerify AVD. Never use adb's default device."""
import os
from pathlib import Path
import re
import subprocess as sp
import time

REPO = Path(__file__).resolve().parents[2]
OUT = REPO / "build/audio-qa"
SDK = Path(os.environ["ANDROID_HOME"])
APP = REPO / "app/build/outputs/apk/debug/app-debug.apk"
TEST = REPO / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
PACKAGE = "com.raven.app.debug"
def require(condition, detail):
    if not condition:
        raise RuntimeError(detail)


def wait_until(predicate, seconds, detail):
    limit = time.monotonic() + seconds
    while time.monotonic() < limit:
        if predicate():
            return
        time.sleep(0.4)
    raise TimeoutError(detail)


class Device:
    def __init__(self, api):
        self.api = api
        self.name = f"RavenVerify{api}"
        self.port = 5564 if api == 24 else 5568
        self.serial = f"emulator-{self.port}"
        self.adb = str(SDK / "platform-tools/adb.exe")
        self.target = [self.adb, "-s", self.serial]

    def run(self, *args, optional=False, timeout=60):
        result = sp.run([*self.target, *args], stdout=sp.PIPE, stderr=sp.PIPE, timeout=timeout)
        if optional and result.returncode:
            return ""
        result.check_returncode()
        return result.stdout.decode("utf-8").strip()

    def read(self, path):
        return sp.check_output([*self.target, "exec-out", "run-as", PACKAGE, "cat", path], timeout=15)

    def verify_avd(self):
        require(self.process.poll() is None, "Read-only emulator exited")
        require(self.run("emu", "avd", "name").splitlines()[0] == self.name, "Wrong emulator")

    def check_offline(self):
        self.verify_avd()
        require(self.run("shell", "getprop", "ro.build.version.sdk") == str(self.api), "Wrong API")
        require(self.run("shell", "getprop", "ro.product.cpu.abi") == "x86_64", "Wrong ABI")
        require(self.run("shell", "getprop", "ro.hardware") in ("ranchu", "goldfish"), "Not an AVD")
        require(not re.search(r"^default", self.run("shell", "ip", "route"), re.M), "Has default route")

    def start(self, *, software_video=False):
        serials = sp.check_output([self.adb, "devices"], timeout=15).decode().split()
        require(self.serial not in serials, "AVD port is already in use")
        with (OUT / f"emulator-{self.api}.log").open("wb") as log:
            self.process = sp.Popen([
                SDK / "emulator/emulator.exe", "-avd", self.name, "-port", str(self.port),
                "-read-only", "-no-window", "-no-audio", "-no-snapshot", "-no-boot-anim",
                "-no-metrics", "-gpu", "swiftshader", "-feature", "-Vulkan",
                # Decode the fixture inside the guest instead of using the host AVC bridge.
                *(["-feature", "-HardwareDecoder"] if software_video else []),
            ], creationflags=sp.CREATE_NO_WINDOW, stdout=log, stderr=sp.STDOUT)

    def isolate(self):
        self.run("wait-for-device")
        self.verify_avd()
        # On a factory boot adbd may restart after wait-for-device has returned.
        # Retry only the read-only boot probe, then recheck ownership before svc.
        def booted():
            require(self.process.poll() is None, "Read-only emulator exited during boot")
            return self.run("shell", "getprop", "sys.boot_completed", optional=True) == "1"

        wait_until(booted, 180, "Boot failed")
        self.verify_avd()
        for feature in ("wifi", "data"):
            # Android 7 svc can exit 137 even after toggling the radio. Require
            # the actual route and ConnectivityManager checks before proceeding.
            self.run("shell", "svc", feature, "disable", optional=self.api == 24)
        wait_until(lambda: not re.search(r"^default", self.run("shell", "ip", "route"), re.M),
                   10, "Emulator still has network access")
        self.check_offline()

    def stop(self):
        if self.process.poll() is not None:
            return
        try:
            self.verify_avd()
            self.run("emu", "kill")
        except sp.CalledProcessError:
            # adb may disconnect before the emulator wrapper has reaped its child.
            # Preserve the instrumentation failure only when that process is gone.
            self.process.wait(timeout=5)
            return
        self.process.wait(timeout=30)
