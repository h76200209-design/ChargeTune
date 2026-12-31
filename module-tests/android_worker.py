"""Run the real background loop with local test files on emulator-5582 only.

Usage: python module-tests/android_worker.py
The Android shell must be unprivileged and the emulator already running.
This test never starts an emulator, installs packages or launches applications.
The companion script is a recorder and its APK fixture contains plain text.
"""
import hashlib
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import uuid

sys.dont_write_bytecode = True
from backend import mock_votes, BUILD, MODULE, ENGINE_SHA, FAKE_SHA, copy_controller, text, wired_table


SERIAL = "emulator-5582"
ADB = shutil.which("adb")
REMOTE = "/data/local/tmp/chargetune-test-" + uuid.uuid4().hex
CPU = "sys/devices/system/cpu/cpufreq/policy0"
BAT = "sys/class/power_supply/battery"
SLOW = "sys/class/oplus_chg/battery/slow_chg_en"
QTI = "sys/class/qcom-battery"
MCA = "sys/class/xm_power/charger/charger_thermal"
TABLE = "sys/firmware/devicetree/base/soc/mca_charger_thermal/wired_thermal"


def adb(*args):
    result = subprocess.run(
        [str(ADB), "-s", SERIAL, *args], capture_output=True, timeout=25,
        encoding="utf-8", errors="replace", stdin=subprocess.DEVNULL,
    )
    if result.returncode:
        raise RuntimeError("ADB %s: %s %s" % (args, result.stdout, result.stderr))
    return result.stdout.strip()


def run(command):
    return adb("shell", "cd " + REMOTE + " && " + command)


def prepare(home):
    copy_controller(home)
    mock_votes(home)
    text(home / "other", "10500 13500")
    text(home / "interface.fixture", "buck eff_client:battery 2300\nquick single:eff_client:system 10500 multi:eff_client:system 13500\nwl_buck eff_client:wireless 2500")
    (home / "flat.table").write_bytes((17600).to_bytes(4, "big")*150)
    path = home / "module/ctl.sh"
    source = path.read_text(encoding="utf-8")
    stub = 'start_worker() { :; }\n'
    if source.count(stub) != 1:
        raise RuntimeError("Expected exactly one test-only worker stub")
    fake_props = ('getprop() { case "$1" in ro.product.brand) echo Redmi ;; '
                  'ro.product.manufacturer) echo Xiaomi ;; '
                  'ro.product.device|ro.product.model) cat "./$1" ;; *) command getprop "$@" ;; esac; }\n')
    path.write_bytes(source.replace(stub, fake_props).encode("utf-8"))
    for entry in ("service.sh", "uninstall.sh", "customize.sh", "action.sh",
                  "webroot/index.html", "webroot/app.js", "webroot/style.css"):
        dest = home / "module" / entry
        body = (MODULE / entry).read_text(encoding="utf-8")
        if entry == "customize.sh":
            assert body.count(ENGINE_SHA) == 1
            body = body.replace(ENGINE_SHA, FAKE_SHA)
        if entry == "service.sh":
            if "/data/adb/chargetune/live/profile" not in body:
                raise RuntimeError("Unexpected service profile path")
            body = body.replace("/data/adb/chargetune/live/profile", "./state/profile")
        dest.parent.mkdir(exist_ok=True)
        dest.write_bytes(body.encode("utf-8"))
    # Never copy the actual installer helper or the application into this test.
    module = home / "module"
    apk = module / "app/ChargeTune.apk"
    text(apk, "ChargeTune mock package for the shell test")
    text(module / "app/ChargeTune.sha256", hashlib.sha256(apk.read_bytes()).hexdigest())
    text(module / "app/versionCode", 5)
    text(module / "lib/companion.sh", '''#!/system/bin/sh
root=${0%/*}/..
echo "$*" >> "$root/mock-companion.calls" || exit 1
[ "$#" = 1 ] && [ "$1" = auto ] || exit 1
[ -f "$root/install-app.pending" ] || exit 1
rm -f "$root/install-app.pending"''')
    text(home / "boot_id", str(uuid.uuid4()))
    text(home / "ro.product.device", "annibale")
    text(home / "ro.product.model", "2510DRK44C")
    text(home / "vendor-etc/thermal-normal.conf", "original stock")
    text(home / "eclipse-config/other.ini", "untouched")
    text(home / MCA / "wired_thermal_remove", 0)
    text(home / MCA / "wired_chg_curr", 10000000)
    text(home / MCA / "wired_ctrl_limit", 0)
    (home / TABLE).parent.mkdir(parents=True, exist_ok=True)
    (home / TABLE).write_bytes(wired_table(False))
    (home / "warsaw.table").write_bytes(wired_table(True))
    text(home / BAT / "capacity", 70)
    text(home / BAT / "temp", 335)
    text(home / BAT / "current_now", -1800000)
    text(home / BAT / "voltage_now", 4140000)
    text(home / BAT / "status", "Charging")
    text(home / SLOW, "60,20,0")
    text(home / QTI / "restrict_cur", 2650000)
    text(home / QTI / "restrict_chg", 0)
    text(home / CPU / "cpuinfo_max_freq", 2000000)
    text(home / CPU / "scaling_min_freq", 500000)
    text(home / CPU / "scaling_max_freq", 1900000)
    text(home / CPU / "scaling_available_frequencies", "500000 1000000 1500000 1900000")


def expect(data, **fields):
    for key, wanted in fields.items():
        if data.get(key) != str(wanted):
            raise AssertionError((key, wanted, data))


def ctl(command="status", **fields):
    raw = run("sh ./module/ctl.sh " + command)
    data = dict(line.split("=", 1) for line in raw.splitlines())
    expect(data, ct=1, ok=1, error="none", therm_error="none", **fields)
    return data


def wait_for(**fields):
    deadline = time.monotonic() + 16
    while True:
        data = ctl()
        if all(data.get(k) == str(v) for k, v in fields.items()):
            print("Observed", fields, flush=True)
            return
        if time.monotonic() >= deadline:
            raise TimeoutError((fields, data))
        time.sleep(0.65)


def verify_nodes(control, ceiling):
    values = run("cat " + SLOW + " " + CPU + "/scaling_max_freq").splitlines()
    if values != [control, str(ceiling)]:
        raise AssertionError(values)


def exercise():
    # ADB on Windows drops Unix mode bits. Restore only the test generator executable bit.
    run("chmod 0755 ./module/lib/Eclipse")
    run("for f in module/*.sh module/lib/*.sh; do sh -n \"$f\" || exit 1; done")
    run("ui_print() { echo \"$*\"; }; abort() { exit 1; }; "
        "set_perm() { [ -f \"$1\" ] || exit 1; }; MODPATH=./module; . ./module/customize.sh")
    run("test -f ./module/install-app.pending && test ! -e ./module/mock-companion.calls")
    # A first boot without a profile must still consume the pending marker.
    run("test ! -e ./state/profile && sh ./module/service.sh")
    run("test ! -e ./module/install-app.pending")
    if run("cat ./module/mock-companion.calls") != "auto":
        raise AssertionError("Expected exactly one pending companion request")
    print("PASS installer marker and first boot with mock companion", flush=True)
    ctl(driver="oplus", thermal="off", enabled=0, cpus=1, worker=0, ua=-1800000)
    run("echo Discharging > " + BAT + "/status")
    ctl("queue watts 25 75", queue="pending", worker=1, enabled=0)
    time.sleep(1.5)
    verify_nodes("60,20,0", 1900000)
    run("echo Charging > " + BAT + "/status")
    wait_for(queue="idle", manual=1, watts=25, percent=75, worker=0)
    ctl("restore", enabled=0, saved=0)
    print("PASS unplugged one-shot power queue and restoration", flush=True)
    ctl("watts 30 80", saved=1, manual=1, watts=30, percent=80)
    ctl("thermal pro", thermal="pro", stage="normal", worker=1)
    # Only change the plain sensor file. The live worker must apply each phase.
    for temp, stage, watts, ceiling in (
        (405, "warm", 15, 1500000),
        (440, "hot", 8, 1000000),
        (360, "normal", 30, 1900000),
    ):
        run("echo %d > %s/temp" % (temp, BAT))
        wait_for(worker=1, stage=stage, watts=watts, base_w=30, caps="0:" + str(ceiling))
        verify_nodes("80,%d,1" % watts, ceiling)
    ctl("thermal off", thermal="off", stage="normal", manual=1)
    wait_for(worker=0, thermal="off", watts=30)
    ctl("restore", enabled=0, saved=0, manual=0)
    verify_nodes("60,20,0", 1900000)
    run("mv " + SLOW + " " + SLOW + ".inactive")
    run("mv " + MCA + "/wired_ctrl_limit " + MCA + "/inactive")
    ctl(driver="qti", max_ma=3000, max_w=12, enabled=0)
    ctl("watts 8", ma=1932, enabled=1, manual=1, saved=1)
    if run("cat " + QTI + "/restrict_cur") != "1932000":
        raise AssertionError("Unexpected QTI microamp value")
    # The non-integral millivolt changes floor(8e9 / voltage_uv) by 1 mA.
    run("echo 4140999 > " + BAT + "/voltage_now")
    ctl("watts 8", ma=1931, enabled=1, manual=1, saved=1)
    ctl("restore", ma=2650, enabled=0, saved=0, manual=0)
    print("PASS QTI 8 W at 4.14 V -> 1932 mA, 4.140999 V -> 1931 mA and restore", flush=True)
    ctl("thermal custom 38 44 75 55", worker=1)
    run("sh module/ctl.sh _shutdown")
    ctl(thermal="custom", worker=0)
    run("echo next-boot > boot_id && echo 446 > " + BAT + "/temp && sh module/service.sh")
    wait_for(worker=1, thermal="custom", stage="hot", ma=750, caps="0:1000000")
    ctl("thermal custom 50 52 75 55", hot=52, warm=50, stage="normal")
    run("echo 520 > " + BAT + "/temp")
    wait_for(stage="hot", ma=750, worker=1)
    ctl("current 1800", base_ma=1800, ma=750)
    ctl("xiaomi mode pro", xiaomi="builtin", eclipse="pro", paused=1, ma=1800, xiaomi_slot="A")
    ctl("xiaomi lock 1", xiaomi_lock=1, xiaomi_slot="B")
    ctl("xiaomi mode official", eclipse="official", paused=0, ma=750)
    run("test \"$(cat eclipse-config/other.ini)\" = untouched")
    print("PASS integrated Xiaomi profile, lock and resume with mock mounts", flush=True)
    run("mkdir -p modules/Eclipse eclipse-config && echo id=Eclipse > modules/Eclipse/module.prop "
        "&& echo pro > eclipse-config/files.ini && echo 'exit 7' > modules/Eclipse/thermal.sh")
    wait_for(eclipse="pro", paused=1, stage="normal", ma=1800, caps="0:1900000", worker=1)
    run("echo official > eclipse-config/files.ini")
    wait_for(eclipse="official", paused=0, stage="hot", ma=750, base_ma=1800, worker=1)
    print("PASS custom 50/52, Eclipse handoff and automatic resume", flush=True)
    if run("cat ./module/mock-companion.calls") != "auto":
        raise AssertionError("Unexpected companion request on a later boot")
    run("sh module/uninstall.sh")
    ctl(worker=0, thermal="off", stage="normal", ma=2650, enabled=0, caps="0:1900000", saved=0)
    run("test ! -e state/profile")
    print("PASS mocked installer, boot service, persisted profile and uninstall", flush=True)
    run("mv " + QTI + "/restrict_cur " + QTI + "/inactive && echo 4000000 > " + BAT + "/voltage_now")
    run("mv " + MCA + "/inactive " + MCA + "/wired_ctrl_limit")
    ctl("watts 30", driver="mca", family="k90", ma=7000, mca_level=5, max_w=70, ceiling_w=54)
    ctl("watts 70", driver="mca", base_w=70, ma=13500, mca_level=1)
    ctl("current 11000", driver="mca", mca_level=2)
    ctl("restore", enabled=0, mca_level=0)
    run("cp warsaw.table " + TABLE + " && echo warsaw > ro.product.device && echo M332BF > ro.product.model")
    ctl("watts 49", driver="mca", family="k90ultra", ma=12000, mca_level=2, max_w=70, ceiling_w=60)
    ctl("restore", enabled=0, mca_level=0)
    run("test \"$(cat " + MCA + "/wired_thermal_remove)\" = 0")
    print("PASS K90 and K90 Ultra table detection and real mksh arithmetic", flush=True)
    run("echo Charging > " + BAT + "/status && echo 2 > " + MCA + "/wired_ctrl_limit && echo 10500000 > " + MCA + "/wired_chg_curr")
    run("echo other > ro.product.device && mv " + TABLE + " ./held.table")
    ctl("now sic watts 30", driver="sic", mca_level=2, ma=7500, max_ma=10500)
    ctl("now sic watts 70", driver="sic", ma=10500, max_w=70, base_w=70, ceiling_w=42)
    ctl("restore", driver="sic", ma=10500)
    run("echo 20000000 > " + MCA + "/wired_chg_curr")
    ctl("now sic watts 70", driver="sic", ma=17500, base_w=70)
    ctl("restore", driver="sic", ma=20000)
    run("echo 10500000 > " + MCA + "/wired_chg_curr")
    print("PASS 70 W with a lower system cap and a 17500 mA target", flush=True)
    run("mkdir -p ./mock-proc/device-tree/soc@4/mca_charger_thermal && dd if=held.table of=./mock-proc/device-tree/soc@4/mca_charger_thermal/wired_thermal bs=40 count=12")
    ctl("now mca watts 30", driver="mca", family="none", ma=7000, mca_level=5, mca_source="proc")
    ctl("restore", mca_level=2, saved=0)
    print("PASS live other-board 12-row MCA, missing-table SIC and nonzero restore", flush=True)
    ci="sys/class/xm_power/charger/charge_interface"
    run("mkdir -p "+ci+" && cp interface.fixture "+ci+"/ichg_limit && cp flat.table ./mock-proc/device-tree/soc@4/mca_charger_thermal/wired_thermal && echo 1 > "+MCA+"/wired_thermal_remove")
    ctl(driver="vote", mca_count=15, mca_reason="flat", vote_reason="ready")
    ctl("now vote watts 30", ma=7500, vote_state="active", vote_single=7500, vote_multi=7500)
    ctl("now vote watts 70", ma=10500, base_ma=17500, vote_state="masked", vote_multi=13500)
    ctl("restore", saved=0, vote_state="idle")
    assert run("cat sent").splitlines()==["ctune quick 7500#7500","ctune quick 17500#17500","ctune quick 30000#30000"]
    assert run("cat "+MCA+"/wired_thermal_remove")=="1"
    print("PASS flat 15-row dual pump client, stricter system limits and client-only restore", flush=True)


def main():
    if ADB is None or not re.fullmatch(r"/data/local/tmp/chargetune-test-[0-9a-f]{32}", REMOTE):
        raise RuntimeError("ADB or test directory unavailable")
    info = adb("shell", "id -u; getprop ro.kernel.qemu; getprop ro.build.version.sdk; "
               "getprop ro.boot.qemu.avd_name").splitlines()
    if len(info) != 4 or info[:2] != ["2000", "1"] or info[3] != "tune":
        raise RuntimeError("Expected an unprivileged Android emulator shell, got " + repr(info))
    print("Testing", SERIAL, "API", info[2], "in", REMOTE, flush=True)
    BUILD.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD, prefix="android-worker-") as folder:
        prepare(Path(folder))
        adb("shell", "mkdir -m 700 " + REMOTE)
        try:
            adb("push", folder + "/.", REMOTE + "/")
            exercise()
        finally:
            try:
                run("if [ -e state/run/worker ]; then sh ./module/ctl.sh _shutdown; fi")
            finally:
                adb("shell", "rm -r " + REMOTE)
    print("PASS Android shell background worker, manual overlay and shutdown")


if __name__ == "__main__":
    main()
