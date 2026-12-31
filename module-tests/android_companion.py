"""Test the packaged app on a fresh, disposable tune AVD on emulator-5582 only.

This test really installs and removes its own test APK in that AVD. It will not
start if the package already exists. Neither root nor a module manager is used.
"""
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import subprocess
import uuid

ROOT = Path(__file__).resolve().parents[1]
ARCHIVE = ROOT / "ChargeTune-1.6.1-Module.zip"
PKG = "com.chargetune.tuner"
SERIAL = "emulator-5582"
REMOTE = "/data/local/tmp/ct-companion-" + uuid.uuid4().hex


def adb(*args):
    proc = subprocess.run(["adb", "-s", SERIAL, *args], encoding="utf-8", errors="replace",
                          stdin=subprocess.DEVNULL, capture_output=True, timeout=100)
    if proc.returncode != 0:
        raise RuntimeError((args, proc.stdout, proc.stderr))
    return proc.stdout.strip()


def run(line):
    return adb("shell", "cd " + REMOTE + " && " + line)


def require_avd():
    props = adb("shell", "id -u; getprop ro.kernel.qemu; getprop ro.boot.qemu.avd_name; "
                         "getprop sys.boot_completed; am get-current-user").splitlines()
    if props != ["2000", "1", "tune", "1", "0"]:
        raise RuntimeError(("Requires an isolated tune AVD", props))


def installed():
    return adb("shell", "pm list packages --show-versioncode --user 0 " + PKG)


def expect_version(code):
    result = installed()
    if result != f"package:{PKG} versionCode:{code}":
        raise AssertionError(result)


def activate():
    run("ui_print() { echo \"$*\"; }; abort() { echo \"$*\"; exit 1; }; "
        "set_perm() { [ -f \"$1\" ] || exit 1; }; MODPATH=./module; . ./module/customize.sh")
    run("test -f module/install-app.pending")


def boot(expected):
    print(run("sh module/service.sh"), flush=True)
    run("test ! -f module/install-app.pending")
    status = run("cat module/install-app.status")
    if status != expected:
        raise AssertionError((expected, status))
    expect_version(12)


def exercise():
    activate()
    boot("installed")
    print("PASS first auto-install, Android package manager confirmed code 12", flush=True)
    activate()
    boot("current")
    print("PASS duplicate skipped", flush=True)
    # Only uninstall our fresh fixture, never an app found at test startup.
    require_avd()
    expect_version(12)
    if "Success" not in adb("uninstall", PKG):
        raise RuntimeError("Could not remove fixture")
    run("sh module/service.sh")
    if installed():
        raise AssertionError("Manually removed app was installed again")
    print("PASS no automatic resurrection on later boot", flush=True)
    print(run("sh module/action.sh"), flush=True)
    expect_version(12)
    run("sleep 3; pidof com.chargetune.tuner")
    state = adb("shell", "dumpsys activity activities")
    if PKG + ".POWER" not in state or PKG + "/.MainActivity" not in state:
        raise AssertionError("Action did not open the power page")
    print("PASS action installs the app and starts the power page", flush=True)
    require_avd()
    expect_version(12)
    if "Success" not in adb("uninstall", PKG):
        raise RuntimeError("Could not remove fixture")
    old = ROOT / "ChargeTune-1.6.0.apk"
    if not old.is_file():
        print("SKIP upgrade, no archived 1.6.0 APK")
        return
    if sha256(old.read_bytes()).hexdigest() != "de5fd58fb5f710af860c3e3f24f99a0c8f69693115f589f00655e16ce653bbdc":
        raise RuntimeError("Unexpected archived build")
    adb("install", str(old))
    expect_version(11)
    activate()
    boot("installed")
    print("PASS upgrade 1.6.0 to 1.6.1", flush=True)


def main():
    require_avd()
    if adb("shell", "pm list packages -u " + PKG):
        raise RuntimeError("Only use a fresh emulator with no ChargeTune app")
    with TemporaryDirectory(dir=ROOT / "build", prefix="ct-apk-") as directory:
        module = Path(directory) / "module"
        with ZipFile(ARCHIVE) as archive:
            if archive.testzip() is not None:
                raise ValueError("Corrupt module")
            for name in archive.namelist():
                dest = module / name
                if not dest.resolve().is_relative_to(module.resolve()):
                    raise ValueError(name)
                raw = archive.read(name)
                if not name.startswith("app/"):
                    source = (ROOT / "module" / name).read_bytes()
                    if name != "lib/Eclipse":
                        source = source.replace(b"\r\n", b"\n")
                    if source != raw:
                        raise ValueError("Module differs from local sources")
                if name == "service.sh":
                    raw = raw.replace(b"/data/adb/chargetune/live/profile", b"$MODDIR/no-profile")
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(raw)
        if (module / "app/ChargeTune.apk").read_bytes() != (ROOT / "ChargeTune-1.6.1.apk").read_bytes():
            raise ValueError("Unexpected APK")
        adb("shell", "mkdir -m 700 " + REMOTE)
        try:
            adb("push", str(module), REMOTE + "/")
            exercise()
        finally:
            adb("shell", "rm -r " + REMOTE)


if __name__ == "__main__":
    main()
