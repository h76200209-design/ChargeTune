"""Run ChargeTune's shell controller on disposable plain files only.

From the project root: python module-tests/backend.py
On Windows, use Git for Windows' dash (or bash). No ADB or phone is needed.
"""
import os
import hashlib
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
MODULE = ROOT / "module"


def shell():
    if os.name != "nt":
        return Path("/bin/sh")
    bases = [Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Git"]
    if shutil.which("git"):
        bases.append(Path(shutil.which("git")).resolve().parents[1])
    for base in bases:
        for name in ("dash.exe", "bash.exe"):
            candidate = base / "usr/bin" / name
            if candidate.is_file():
                return candidate
    raise RuntimeError("Git for Windows dash.exe or bash.exe is required")


SHELL = shell()


def text(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes((str(value) + "\n").encode("ascii"))


def wired_table(ultra):
    """Flat big-endian property from the matching P11/P12X base DT overlay."""
    conventional = ([(1800, 1500, 1800, 3000)] * 5 + [
        (1800, 1400, 1800, 2800), (1800, 1300, 1800, 2600),
        (1800, 1150, 1800, 2310), (1700, 1100, 1700, 2200),
        (1600, 1000, 1600, 2000), (1400, 900, 1400, 1800),
        (1200, 850, 1200, 1600), (1100, 750, 1100, 1500),
        (1100, 650, 1000, 1000), (1100, 600, 500, 500)])
    fast = ([15000, 12000] if ultra else [13500, 11000]) + [
        9000, 8000, 7000, 6000, 5000, 4000, 3500, 3000,
        2400 if ultra else 2500, 2000, 1500, 1200 if ultra else 1000, 1000 if ultra else 500]
    return b''.join(struct.pack(">10I", *c, *([f]*6)) for c, f in zip(conventional, fast))


ENGINE_SHA = "d38020534be59e2c8ba641bf7911ed72209909db212532699b48e72319379aad"
FAKE_ENGINE = Path(__file__).with_name("fixture_generator.sh").read_bytes().replace(b"\r\n", b"\n")
FAKE_SHA = hashlib.sha256(FAKE_ENGINE).hexdigest()


def copy_controller(directory):
    # Fail closed if the production paths or guard change. Only the copy
    # knows about ordinary files, a simulated boot ID and a manual clock.
    module = directory / "module"
    (module / "lib").mkdir(parents=True)
    fixture = Path(__file__).with_name("xiaomi_fixture.sh").read_text(encoding="utf-8")
    generator = module / "lib/Eclipse"
    generator.write_bytes(FAKE_ENGINE)
    generator.chmod(0o755)
    text(directory / "mock-proc/self/mountinfo", "")
    for name in ("power.sh", "thermal.sh", "xiaomi.sh"):
        code = (MODULE / "lib" / name).read_text(encoding="utf-8")
        if name == "power.sh" and os.name == "nt":
            # NTFS does not permit a colon inside a directory name.
            code = code.replace("/soc:mca_charger_thermal", "/soc-mca_charger_thermal")
        if name == "xiaomi.sh":
            assert code.count(ENGINE_SHA) == 1
            code = code.replace(ENGINE_SHA, FAKE_SHA) + "\n" + fixture
        (module / "lib" / name).write_bytes(code.encode("utf-8"))
    script = (MODULE / "ctl.sh").read_text(encoding="utf-8")
    for source, local in (
        ("MOD=/data/adb/modules/chargetune", "MOD=./module"),
        ("MODULES=/data/adb/modules", "MODULES=./modules"),
        ("ECLIPSE_CONFIG=/data/vendor/thermal/config", "ECLIPSE_CONFIG=./eclipse-config"),
        ("DATA=/data/adb/chargetune/live", "DATA=./state"),
        ("VENDOR_ETC=/vendor/etc", "VENDOR_ETC=./vendor-etc"),
        ("ODM_ETC=/odm/etc", "ODM_ETC=./odm-etc"),
        ("PROC=/proc", "PROC=./mock-proc"),
        ("XGLOBAL=$PROC/1/root$ECLIPSE_CONFIG", "XGLOBAL=$ECLIPSE_CONFIG"),
        ("SYS=/sys", "SYS=./sys"),
        ("BOOT=/proc/sys/kernel/random/boot_id", "BOOT=./boot_id"),
    ):
        if script.count(source + "\n") != 1:
            raise RuntimeError("Unexpected controller path: " + source)
        script = script.replace(source + "\n", local + "\n")
    guard = '[ "$(id -u)" = 0 ]'
    main = 'main "$@"'
    if script.count(guard) != 1 or not script.rstrip().endswith(main):
        raise RuntimeError("Unexpected controller entry point")
    script = script.replace(guard, ":")
    script = script.rstrip()[:-len(main)] + 'start_worker() { :; }\n' + main + "\n"
    (module / "ctl.sh").write_bytes(script.encode("utf-8"))
    for source in module.rglob("*.sh"):
        if re.search(r"(?<![.A-Za-z0-9_])/(?:sys|data/adb|data/vendor|proc|vendor|odm)(?:/|\b)", source.read_text(encoding="utf-8")):
            raise RuntimeError("Unmapped Android path in " + source.name)


def mock_votes(home):
    power=home / "module/lib/power.sh"
    code=power.read_text(encoding="utf8")
    needle='write_node "$ICHG"'
    assert code.count(needle)==1
    code=code.replace(needle,'mock_ichg "$ICHG"')
    power.write_bytes((code + r"""
# Model the store/show split of MCA rather than reflecting the written bytes.
mock_ichg() {
    local x y s m a=ctune b=ctune
    [ "$1" = "$ICHG" ] || return 1
    printf '%s\n' "$2" >> ./sent
    case "$2" in "ctune quick "*'#'*) ;; *) return 1 ;; esac
    x=${2##* }; s=${x%#*} m=${x#*#}
    [ "$s" = "$m" ] && uint "$s" 500 30000 || return 1
    if [ -e ./reject ]; then return 0; fi
    read -r x y < ./other
    if [ "$s" -ge "$x" ]; then s=$x; a=volt_thermal_limit; fi
    if [ "$m" -ge "$y" ]; then m=$y; b=system; fi
    if [ -e ./partial ] && [ "$m" != 30000 ]; then m=30000; fi
    printf 'buck eff_client:battery 2300\nquick single:eff_client:%s %s multi:eff_client:%s %s\nwl_buck eff_client:wireless 2500\n' "$a" "$s" "$b" "$m" > "$1"
}
""").encode("utf8"))


class Backend(unittest.TestCase):
    def setUp(self):
        BUILD.mkdir(exist_ok=True)
        temp = tempfile.TemporaryDirectory(prefix="module-test-", dir=BUILD)
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        copy_controller(self.home)
        self.boot = self.home / "boot_id"
        text(self.boot, "23456789-abcd-4000-8000-0123456789ab")
        self.sys = self.home / "sys"
        self.bat = self.sys / "class/power_supply/battery"
        self.cpu = self.sys / "devices/system/cpu/cpufreq"
        self.slow = self.sys / "class/oplus_chg/battery/slow_chg_en"
        self.cur = self.sys / "class/qcom-battery/restrict_cur"
        self.en = self.sys / "class/qcom-battery/restrict_chg"
        self.temp = self.bat / "temp"
        text(self.temp, 325)
        text(self.bat / "capacity", 69)
        text(self.bat / "voltage_now", 4000000)
        text(self.bat / "current_now", -1785000)
        text(self.bat / "status", "Charging")

    def call(self, args="status", error=None, stdin_data=None, **fields):
        env = {"PATH": "/usr/bin:/bin", "LC_ALL": "C", "HOME": ".", "TMPDIR": "."}
        if os.name == "nt":
            env.update(SystemRoot=os.environ["SystemRoot"], PATH=str(SHELL.parent),
                       TMP=str(self.home), TEMP=str(self.home))
        result = subprocess.run(
            [str(SHELL), "module/ctl.sh", *args.split()], cwd=self.home,
            input=stdin_data or "", capture_output=True, env=env, timeout=20,
            encoding="utf-8", errors="replace",
        )
        log = (args, result.returncode, result.stdout, result.stderr)
        self.assertEqual(result.returncode == 0, error is None, log)
        if args in {"_tick", "_shutdown", "_boot", "_uninstall"} and not result.stdout.strip():
            if fields:
                return self.call(**fields)
            return {}
        lines = result.stdout.strip().splitlines()
        self.assertEqual(lines[:1], ["ct=1"], log)
        data = dict(line.split("=", 1) for line in lines)
        self.assertEqual(len(data), len(lines), log)
        fields.update(ok=int(error is None), error=error or "none")
        for key, expected in fields.items():
            self.assertEqual(data.get(key), str(expected), (key, log))
        return data

    def tick(self, temp, **expected):
        text(self.temp, temp)
        self.call("_tick", **expected)

    def check(self, path, value):
        self.assertEqual(path.read_text(encoding="ascii").strip(), str(value), path.name)

    def qti(self, current=2200000, enabled=0):
        text(self.cur, current)
        text(self.en, enabled)

    def policy(self, idx=0, peak=2000000, ceiling=1900000, floor=500000, table=None):
        root = self.cpu / ("policy%d" % idx)
        text(root / "cpuinfo_max_freq", peak)
        text(root / "scaling_min_freq", floor)
        text(root / "scaling_max_freq", ceiling)
        if table:
            text(root / "scaling_available_frequencies", table)
        return root / "scaling_max_freq"

    def test_mca_readings_do_not_grant_write_access(self):
        script = self.home / "module/ctl.sh"
        code = script.read_text(encoding="utf8")
        script.write_bytes(code.replace('main "$@"',
            'getprop() { cat "./$1"; }\nmain "$@"').encode("utf8"))
        device = self.home / "ro.product.device"
        product = self.home / "ro.product.model"
        thermal = self.sys / "class/xm_power/charger/charger_thermal"
        cur = thermal / "wired_chg_curr"
        text(cur, 10500000)
        text(thermal / "wired_ctrl_limit", 0)
        text(device, "annibale")
        text(product, "2510DRK44C")
        self.call(driver="none", family="k90", mca_ma=10500, mca_level=0)
        self.call("watts 15", error="unsupported")
        self.check(cur, 10500000)
        text(product, "2510DPC44G")
        self.call(family="none", driver="none", mca_ma=10500, mca_level=0)
        text(device, "warsaw")
        text(product, "M332BF")
        self.call(family="k90ultra", mca_ma=10500, mca_level=0)
        text(cur, "not a number")
        text(thermal / "wired_ctrl_limit", -1)
        self.call(family="k90ultra", mca_ma="", mca_level="")
        text(product, "M786BC")
        self.call(family="none", mca_ma="", mca_level="")

    def mca_fixture(self, ultra=False):
        script = self.home / "module/ctl.sh"
        script.write_bytes(script.read_text(encoding="utf8").replace(
            'main "$@"', 'getprop() { cat "./$1"; }\nmain "$@"').encode("utf8"))
        text(self.home / "ro.product.device", "warsaw" if ultra else "annibale")
        text(self.home / "ro.product.model", "M332BF" if ultra else "2510DRK44C")
        text(self.home / "ro.product.brand", "Redmi")
        text(self.home / "ro.product.manufacturer", "Xiaomi")
        self.mca = self.sys / "class/xm_power/charger/charger_thermal"
        self.lim = self.mca / "wired_ctrl_limit"
        self.wired = self.sys / "firmware/devicetree/base/soc/mca_charger_thermal/wired_thermal"
        self.wired.parent.mkdir(parents=True)
        self.wired.write_bytes(wired_table(ultra))
        text(self.mca / "wired_chg_curr", 10000000)
        text(self.mca / "wired_thermal_remove", 0)
        text(self.lim, 0)

    def test_p11_mca_manual_derate_and_restore(self):
        self.mca_fixture()
        self.call(driver="mca", family="k90", min_ma=500, max_ma=13500, max_w=70, ceiling_w=54, min_w=2, enabled=0)
        self.call("watts 30", ma=7000, mca_level=5, mca_ma=10000, base_ma=7000, base_w=30, enabled=1)
        self.call("current 499", error="range", ma=7000)
        self.call("thermal custom 39 43 80 55")
        self.tick(399, stage="warm", ma=1500, mca_level=13)
        self.tick(435, stage="hot", ma=500, mca_level=15)
        self.call("current 5010", base_ma=5000, ma=500, mca_level=15, base_w="")
        self.call("thermal off", ma=5000, mca_level=7, manual=1)
        self.call("restore", enabled=0, saved=0, mca_level=0)
        self.check(self.mca / "wired_thermal_remove", 0)
        self.check(self.mca / "wired_chg_curr", 10000000)

    def test_p12x_mca_respects_existing_limit_and_guard(self):
        self.mca_fixture(True)
        text(self.lim, 4)
        self.call(driver="mca", family="k90ultra", min_ma=1000, max_ma=8000, max_w=70, ceiling_w=32, ma=8000)
        self.call("watts 71", error="range", saved=0)
        self.call("watts 3", error="range", saved=0)
        self.call("current 2500", base_ma=2400, ma=2400, mca_level=11)
        self.call("restore", ma=8000, saved=0, mca_level=4)
        self.call("thermal custom 33 35 80 55")
        self.tick(381, ma=1000, mca_level=15)
        text(self.lim, 14)
        self.tick(391, conflict=1, mca_level=14)
        self.call("thermal off", conflict=1, mca_level=14)
        self.call("forget", conflict=0, ma=1200)
        self.check(self.lim, 14)

    def test_mca_rejects_unverified_table_and_driver(self):
        self.mca_fixture(True)
        for raw in [b"", wired_table(True)[:-1], wired_table(True)[:16] + b"\xff" * 4 + wired_table(True)[20:]]:
            self.wired.write_bytes(raw)
            self.call("watts 25", error="unsupported", driver="none", mca_reason="format")
        self.wired.write_bytes(wired_table(True))
        text(self.mca / "wired_thermal_remove", 1)
        self.call("watts 25", error="unsupported", driver="none", mca_reason="control")
        self.check(self.lim, 0)
        text(self.mca / "wired_thermal_remove", 0)
        text(self.lim, 18)
        self.call(driver="none", mca_level=18)
        text(self.lim, 0)
        text(self.home / "ro.product.model", "M786BC")
        self.call(driver="mca", family="none")
        self.check(self.lim, 0)

    def test_k90_live_other_table_proc_and_nonzero_restore(self):
        self.mca_fixture()
        text(self.lim, 2)
        text(self.mca / "wired_chg_curr", 10500000)
        rows = [14500,10500,8900,7200,6000,3000,1500,750,500]
        table = self.home / "mock-proc/device-tree/soc@500/mca_charger_thermal/wired_thermal"
        table.parent.mkdir(parents=True)
        self.wired.unlink()
        table.write_bytes(b"".join(struct.pack(">10I", *([v]*10)) for v in rows))
        self.call(driver="mca", family="k90", mca_ma=10500, mca_level=2, mca_source="proc",
                  mca_steps=",".join(map(str,rows)), max_w=70, ceiling_w=42, instant=1)
        self.call("now mca watts 30", ma=7200, mca_level=4, base_w=30, manual=1)
        self.call("now mca watts 71", error="range")
        self.check(self.lim,4)
        self.call("restore", mca_level=2, saved=0)
        self.check(self.mca / "wired_chg_curr", 10500000)

    def test_mca_unlisted_generic_and_dynamic_thermal(self):
        self.mca_fixture()
        text(self.home / "ro.product.device","other_board")
        text(self.home / "ro.product.model","other_model")
        table = self.sys / "firmware/devicetree/base/platformXYZ/mca_charger_thermal@1/wired_thermal"
        table.parent.mkdir(parents=True)
        self.wired.unlink()
        rows = [20000, 18000, 14500, 10000, 10000, 6500, 5000, 3300, 1300, 800]
        table.write_bytes(b"".join(struct.pack(">10I", *([v]*10)) for v in rows))
        self.call("now mca watts 30", driver="mca", family="none", ma=6500, mca_level=6)
        self.call("thermal custom 39 43 80 55")
        self.tick(396, stage="warm", ma=1300, mca_level=9)
        self.tick(452, stage="hot", ma=800, mca_level=10)
        self.call("thermal off", ma=6500, manual=1)
        table.write_bytes(wired_table(False))
        self.call("now mca watts 20", error="conflict")
        self.check(self.lim,6)

    def votes(self, single=13500, multi=16500):
        self.mca_fixture()
        self.wired.write_bytes(struct.pack(">10I", *([17600]*10))*15)
        text(self.lim, 2)
        text(self.mca / "wired_thermal_remove", 1)
        text(self.mca / "wired_chg_curr", 10500000)
        self.iface=self.sys / "class/xm_power/charger/charge_interface/ichg_limit"
        text(self.iface, "buck eff_client:battery 2300\n"
            f"quick single:eff_client:volt_thermal_limit {single} multi:eff_client:system {multi}\n"
            "wl_buck eff_client:wireless 2500")
        text(self.home / "other", f"{single} {multi}")
        mock_votes(self.home)

    def test_vote_flat_named_request_restore(self):
        self.votes()
        self.call(driver="vote", mca_reason="flat", mca_count=15, vote_reason="ready", max_w=70, saved=0)
        self.assertFalse((self.home/"sent").exists())
        self.call("now vote watts 30", base_w=30, base_ma=7500, ma=7500, vote_state="active", vote_single=7500, vote_multi=7500)
        self.call("now vote watts 70", base_w=70, base_ma=17500, ma=13500, vote_state="masked", vote_multi=16500)
        self.call("now vote watts 71",error="range")
        self.call("now vote current 6000",base_ma=6000,ma=6000)
        self.call("restore",manual=0, saved=0,vote_state="idle")
        self.assertEqual((self.home/"sent").read_text().splitlines(),
            ["ctune quick 7500#7500","ctune quick 17500#17500","ctune quick 6000#6000","ctune quick 30000#30000"])
        self.check(self.lim,2)
        self.check(self.mca/"wired_chg_curr",10500000)
        self.check(self.mca/"wired_thermal_remove",1)

    def test_vote_partial_write_rolls_back(self):
        self.votes()
        text(self.home/"partial",1)
        self.call("now vote watts 15",error="readback",saved=0,manual=0)
        self.assertEqual((self.home/"sent").read_text().splitlines()[-1],"ctune quick 30000#30000")
        text(self.home/"reject",1)
        self.call("now vote watts 15",error="readback",saved=0)

    def test_vote_malformed_never_written(self):
        self.votes()
        good=self.iface.read_text()
        for bad in (good+good,good.replace("quick ","wl_quick "),good.replace("13500","9999999999"),good.replace("16500","bad"),""):
            text(self.iface,bad)
            self.call(driver="none",mca_reason="flat",mca_count=15,vote_reason="format",sic_reason="thermal")
        self.assertFalse((self.home/"sent").exists())

    def test_vote_lower_system_and_thermal(self):
        self.votes(4500,5500)
        self.call("now vote watts 30",vote_state="masked",ma=4500)
        self.call("thermal custom 39 43 80 55")
        self.tick(445,stage="hot",ma=750)
        self.tick(325,stage="normal",ma=4500,base_w=30)
        self.call("thermal off")
        self.call("_shutdown")
        self.assertTrue((self.home/"sent").read_text().endswith("ctune quick 30000#30000\n"))

    def test_vote_queue_driver_identity(self):
        self.votes()
        text(self.bat/"status","Discharging")
        self.call("queue watts 30",queue="pending",queue_driver="vote")
        self.call("now vote watts 30",error="changed")
        self.assertFalse((self.home/"sent").exists())
        text(self.bat/"status","Charging")
        self.tick(325,base_w=30,ma=7500)
        self.call("restore",saved=0)

    def test_sic_missing_or_flat_table_ceiling_and_restore(self):
        self.mca_fixture()
        text(self.lim,2)
        sic=self.mca / "wired_chg_curr"
        text(sic,10500000)
        self.wired.unlink()
        self.call(driver="sic", mca_level=2, ma=10500, max_w=70, ceiling_w=42, min_w=2)
        self.call("now sic watts 30", ma=7500, base_w=30, manual=1)
        self.check(sic,7500000)
        self.call("now sic current 10501", error="range")
        self.call("now sic current 5000", ma=5000)
        self.call("restore", ma=10500, manual=0)
        self.check(sic,10500000)
        self.wired.write_bytes(struct.pack(">10I", *([17600]*10))*15)
        self.call("now sic watts 12", driver="sic", ma=3000, mca_reason="flat")
        text(sic,2100000)
        self.call("restore", error="conflict")
        self.check(sic,2100000)
        self.check(self.lim,2)
        self.check(self.mca / "wired_thermal_remove",0)

    def test_mca_seventy_watts_respects_initial_level_and_thermal_overlay(self):
        self.mca_fixture()
        text(self.lim,2)
        self.call("now mca watts 15", ma=3500, mca_level=9)
        self.call("now mca watts 70", max_w=70, ceiling_w=44, base_w=70, ma=11000, mca_level=2)
        self.call("now mca watts 71", error="range", ma=11000, base_w=70)
        self.call("thermal custom 39 43 80 55")
        self.tick(440, ma=500, base_w=70, mca_level=15)
        self.tick(320, ma=11000, base_w=70, mca_level=2)
        self.call("thermal off")
        self.call("restore", mca_level=2, manual=0)
        self.check(self.mca / "wired_thermal_remove", 0)
        text(self.lim,0)
        self.call("now mca watts 70", ma=13500, mca_level=1, ceiling_w=54)
        self.call("restore", mca_level=0)

    def test_mca_seventy_watts_high_table_recalculates_when_plugged(self):
        self.mca_fixture()
        rows = [20000,17500,15000,10000,8000,1500,500]
        self.wired.write_bytes(b"".join(struct.pack(">10I", *([v]*10)) for v in rows))
        self.call("now mca watts 70", base_w=70, ma=17500, max_w=70, ceiling_w=80, mca_level=2)
        self.call("restore", mca_level=0)
        text(self.bat / "status","Discharging")
        self.call("queue watts 70", queue="pending", queue_amount=70)
        self.call("queue watts 71", error="range", queue_amount=70)
        self.check(self.lim,0)
        text(self.bat / "voltage_now",4200000)
        text(self.bat / "status","Charging")
        self.tick(320, queue="idle", ma=15000, base_w=70, mca_level=3)
        self.call("restore", mca_level=0)
        text(self.bat / "voltage_now",0)
        self.call("now mca watts 70", error="voltage", max_w=0)

    def test_sic_seventy_watts_never_exceeds_initial_microamps(self):
        self.mca_fixture()
        self.wired.unlink()
        node = self.mca / "wired_chg_curr"
        text(node,10500000)
        self.call("now sic watts 15", ma=3750)
        self.call("now sic watts 70", base_w=70, ma=10500, max_w=70, ceiling_w=42)
        self.check(node,10500000)
        self.call("now sic watts 71", error="range")
        self.call("now sic current 10501", error="range")
        self.call("restore", saved=0)
        text(node,20000000)
        self.call("now sic watts 70", ma=17500, base_w=70)
        self.check(node,17500000)
        text(self.bat / "voltage_now",4140999)
        self.call("now sic watts 70", ma=70000000000 // 4140999)
        self.call("restore", ma=20000)
        self.check(node,20000000)

    def test_instant_unplug_or_driver_change_never_queues(self):
        self.mca_fixture()
        self.call("now qti watts 8", error="changed")
        self.call("now mca restore", error="invalid")
        text(self.bat/"status","Discharging")
        self.call("now mca watts 8", error="changed")
        self.call("status", queue="idle", saved=0)
        self.check(self.lim,0)

    def test_mca_platform_alias_and_conflicting_device_tree_views(self):
        self.mca_fixture()
        alias = self.sys / "devices/platform/soc" / ("soc-mca_charger_thermal" if os.name == "nt" else "soc:mca_charger_thermal")
        alias.parent.mkdir(parents=True)
        self.mca.rename(alias)
        prop = alias / "of_node/wired_thermal"
        prop.parent.mkdir()
        prop.write_bytes(wired_table(True))
        self.call("watts 30", error="unsupported", driver="none")
        prop.write_bytes(wired_table(False))
        self.call("watts 30", driver="mca", ma=7000)
        self.call("restore", mca_level=0)
        self.wired.unlink()
        self.call("current 9000", driver="mca", ma=9000)
        self.check(alias / "wired_ctrl_limit", 3)

    def test_old_firmware_queue_and_excess_saved_targets_never_replay(self):
        self.mca_fixture()
        text(self.home / "ro.build.fingerprint", "fw-original")
        text(self.lim, 8)
        self.call("queue watts 12", queue="pending")
        text(self.home / "ro.build.fingerprint", "fw-next")
        self.call(queue="failed", queue_error="invalid")
        self.call("cancel", queue="idle")
        self.call("current 2000", mca_level=12)
        text(self.home / "state/run/power", "mca 8,11 12,11 1,11")
        self.call("restore", error="conflict", conflict=1)
        self.check(self.lim,12)
        self.call("forget")
        self.lim.unlink()
        self.qti(1400000, 1)
        text(self.home / "state/run/power", "qti 1400000,1 1400000,1 8000000,1")
        self.call("restore", error="conflict", conflict=1)
        self.check(self.cur,1400000)

    def test_standalone_delayed_charge_one_shot(self):
        self.qti()
        text(self.bat / "status", "Discharging")
        self.call("queue watts 8", queue="pending", queue_amount=8, queue_kind="watts", saved=0)
        self.tick(335, queue="pending", saved=0, enabled=0)
        self.check(self.cur, 2200000)
        text(self.boot, "23456789-abcd-4000-8000-0123456789ac")
        self.call("_boot")
        self.call(queue="pending", saved=0)
        text(self.bat / "voltage_now", 4140999)
        text(self.bat / "status", "Charging")
        self.tick(340, queue="idle", manual=1, ma=1931, base_w=8)
        self.call("restore", enabled=0, saved=0, queue="idle")
        self.check(self.cur, 2200000)
        self.call("queue current 1300", queue="pending")
        self.call("cancel", queue="idle", enabled=0)
        self.call("queue current 1200")
        self.call("current 1000", queue="idle", ma=1000)
        self.call("queue forget", error="invalid")
        self.call("queue restore", error="invalid")

    def test_queue_consumes_once_with_temperature_and_conflicts(self):
        text(self.bat / "status", "Not charging")
        text(self.slow, "60,20,0")
        self.call("thermal custom 39 43 80 55")
        self.call("queue watts 25 70", queue="pending", queue_pct=70)
        self.call("queue watts 40 75", queue="pending", queue_pct=75, queue_amount=40)
        self.call("queue watts 70 110", error="range", queue="pending", queue_pct=75)
        self.tick(330, enabled=0)
        text(self.bat / "status", "Charging")
        self.tick(445, queue="idle", manual=1, base_w=40, watts=8)
        self.tick(350, watts=40, percent=75)
        self.call("queue watts 15 80", queue="pending")
        text(self.slow, "80,13,1")
        self.tick(340, queue="failed", queue_error="conflict", watts=13)
        self.call("cancel", queue="idle", conflict=1)
        self.check(self.slow, "80,13,1")

    def test_queued_calls_check_driver_type_and_stored_data(self):
        self.qti()
        self.call("queue current 1150")
        text(self.slow, "60,20,0")
        self.tick(320, queue="failed", queue_error="unsupported", enabled=0)
        self.check(self.slow, "60,20,0")
        text(self.home / "state/next_charge", "unknown oplus watts 12 45;echo")
        self.call(queue="failed", queue_error="invalid")
        self.call("cancel", queue="idle")

    def test_monitor_and_cpu_only(self):
        self.call(driver="none", level=69, temp=325, status="Charging", uv=4000000,
                  ua=-1785000, saved=0, manual=0, thermal="off", cpus=0)
        self.call("watts 8", error="unsupported")
        self.call("thermal cool", error="unsupported")
        limit = self.policy()
        text(self.temp, 425)
        self.call("thermal cool", driver="none", cpus=1, stage="hot", saved=0)
        self.check(limit, 900000)
        self.call("thermal off", stage="normal", saved=0)
        self.check(limit, 1900000)

    def test_oplus_percentage_and_original_state(self):
        text(self.slow, "35,11,1,913")
        self.call(driver="oplus", enabled=1, watts=11, percent=35, max_w=120)
        self.call("current 1200", error="invalid")
        self.call("watts 121 45", error="range")
        self.call("watts 12 0", error="range")
        self.check(self.slow, "35,11,1,913")
        self.call("watts 36 82", base_w=36, base_pct=82, manual=1, saved=1, conflict=0)
        self.check(self.slow, "82,36,1")
        self.call("watts 8 60", watts=8, percent=60)
        self.call("restore", watts=11, percent=35, enabled=1, manual=0, saved=0)
        self.check(self.slow, "35,11,1")

    def test_dormant_oplus_restores_disabled(self):
        text(self.slow, "0,0,0")
        self.call("watts 20 65", enabled=1, saved=1)
        self.call("restore", enabled=0, saved=0)
        self.check(self.slow, "65,20,0")

    def test_qti_voltage_precision_on_mksh(self):
        self.qti()
        for uv in (1000999, 3666667, 4000001, 4239876, 19999999, 20000000):
            text(self.bat / "voltage_now", uv)
            watts = uv * 3000 // 10**9
            self.call(f"watts {watts}", max_w=watts, ma=watts * 10**9 // uv)
        self.call("restore", saved=0)

    def test_qti_limits_and_voltage(self):
        self.qti(2700000, 1)
        self.call(driver="qti", max_ma=2700, max_w=10, enabled=1)
        self.call("watts 11", error="range")
        self.call("current 2701", error="range")
        self.check(self.cur, 2700000)
        self.call("watts 8", ma=2000, base_ma=2000, manual=1, max_ma=2700)
        self.check(self.cur, 2000000)
        text(self.bat / "voltage_now", "unavailable")
        self.call(uv="", max_w=0, max_ma=2700)
        self.call("watts 6", error="voltage")
        self.call("current 600", ma=600, base_ma=600)
        self.call("restore", saved=0, ma=2700, enabled=1)
        self.check(self.cur, 2700000)

    def test_modes_and_validation(self):
        self.qti()
        self.call("thermal cool", thermal="cool", warm=37, hot=41, warm_cpu=70, hot_cpu=45)
        self.call("thermal pro", thermal="pro", warm=39, hot=43, warm_cpu=80, hot_cpu=55)
        self.call("thermal extreme", thermal="extreme", warm=41, hot=44, warm_cpu=90, hot_cpu=70)
        for args in ("thermal custom 32 42 60 50", "thermal custom 40 41 80 60",
                     "thermal custom 39 53 70 50", "thermal custom 39 43 70 80"):
            self.call(args, error="range")
        self.call(thermal="extreme", stage="normal", enabled=0)
        self.call("thermal off", thermal="off", manual=0, saved=0)
        self.check(self.cur, 2200000)
        self.check(self.en, 0)

    def test_custom_trigger_range(self):
        self.qti()
        self.call("thermal custom 39 46 70 50", hot=46)
        self.call("thermal custom 50 52 70 50", warm=50, hot=52)
        self.tick(499, stage="normal")
        self.tick(500, stage="warm", ma=1500)
        self.tick(520, stage="hot", ma=750)
        self.tick(501, stage="hot")
        self.tick(500, stage="warm")
        self.call("thermal custom 51 52 70 50", error="range")
        self.call("thermal custom 33 35 70 50", hot=35)

    def builtin(self):
        script = self.home / "module/ctl.sh"
        script.write_bytes(script.read_text(encoding="utf8").replace(
            'main "$@"', 'getprop() { cat "./$1"; }\nmain "$@"').encode("utf8"))
        for key, val in (("brand", "Redmi"), ("manufacturer", "Xiaomi"), ("device", "annibale")):
            text(self.home / ("ro.product." + key), val)
        text(self.home / "ro.build.fingerprint", "build-A")
        self.stock = self.home / "vendor-etc/thermal-normal.conf"
        self.config = self.home / "eclipse-config"
        self.slots = self.home / "state/xiaomi"
        text(self.stock, "stock version")
        text(self.config / "unrelated.ini", "must survive")
        self.call(eclipse="official", xiaomi="builtin", xiaomi_slot="none")

    def test_builtin_switch_pauses_and_resumes_without_erasing_originals(self):
        self.builtin()
        self.qti()
        cap = self.policy()
        text(self.temp, 450)
        self.call("current 1800")
        self.call("thermal custom 39 43 80 55", ma=750)
        self.call("xiaomi mode cool", eclipse="cool", xiaomi_slot="A", paused=1, ma=1800, stage="normal")
        self.check(cap, 1900000)
        self.check(self.slots / "A/conf/thermal-normal.conf", "cool normal data")
        self.call("xiaomi mode pro", eclipse="pro", xiaomi_slot="B", paused=1)
        self.call("xiaomi lock 1", xiaomi_lock=1, xiaomi_slot="A", eclipse="pro")
        self.call("xiaomi mode extreme", xiaomi_lock=1, eclipse="extreme")
        self.call("xiaomi lock 0", xiaomi_lock=0)
        self.call("xiaomi mode official", eclipse="official", paused=0, ma=750, stage="hot", manual=1)
        self.check(cap, 1100000)
        self.assertFalse((self.home / "mounted").exists())
        self.assertFalse((self.slots / "active").exists())
        self.check(self.config / "unrelated.ini", "must survive")
        self.check(self.stock, "stock version")

    def test_builtin_rejects_foreign_marker_device_source_and_invalid_args(self):
        self.builtin()
        for args in ("mode other", "mode pro extra", "lock 2", "edit ../thermal-normal.conf a b", "mode"):
            self.call("xiaomi " + args, error="invalid")
        for brand in ["oppo", "realme", "OnePlus"]:
            text(self.home / "ro.product.brand", brand)
            self.call("xiaomi mode pro", error="xi_unsupported", xiaomi="none")
        text(self.home / "ro.product.brand", "POCO")
        text(self.config / "thermal-old.conf", "third party")
        self.call("xiaomi mode cool", error="xi_unsupported", xiaomi_error="occupied")
        self.check(self.config / "thermal-old.conf", "third party")
        (self.config / "thermal-old.conf").unlink()
        text(self.home / "old-kernel", 1)
        self.call("xiaomi mode cool", error="xi_unsupported", xiaomi_error="kernel")
        (self.home / "old-kernel").unlink()
        self.stock.unlink()
        self.call("xiaomi mode cool", error="xi_unsupported", xiaomi_error="source")
        text(self.home / "odm-etc/thermal-normal.conf", "fallback")
        self.call(xiaomi="builtin")
        text(self.home / "modules/Eclipse/module.prop", "id=Eclipse")
        text(self.home / "modules/Eclipse/thermal.sh", "exit 7")
        self.call("xiaomi mode cool", error="xi_unsupported", xiaomi="external")
        self.assertFalse((self.home / "mounted").exists())

    def test_builtin_modes_fail_closed_and_rollback(self):
        self.builtin()
        for marker, err in [("bad-name", "xi_engine"), ("truncated", "xi_engine"), ("bad-marker", "xi_engine"),
                            ("engine-fail", "xi_engine"), ("private-view", "xi_unsupported"),
                            ("label-fail", "xi_mount"), ("no-daemon", "xi_restart")]:
            text(self.home / marker, 1)
            self.call("xiaomi mode pro", error=err, eclipse="official")
            (self.home / marker).unlink()
        self.call("xiaomi mode cool", eclipse="cool")
        for marker, err in [("mount-fail", "xi_mount"), ("restart-fail", "xi_restart"),
                            ("detach-fail", "xi_mount"), ("lock-fail", "xi_mount")]:
            text(self.home / marker, 1)
            self.call("xiaomi lock 1", error=err, eclipse="cool", xiaomi_lock=0, xiaomi_slot="A")
            self.check(self.slots / "active", "A")
            (self.home / marker).unlink(missing_ok=True)
        text(self.slots / "A/conf/thermal-game.conf", "externally modified")
        self.call("xiaomi mode pro", error="xi_modified", eclipse="cool")
        self.call("xiaomi mode official", eclipse="official")

    def test_builtin_editor_hash_race_locked_mode_and_uninstall(self):
        self.builtin()
        self.call("xiaomi mode pro")
        self.call("xiaomi lock 1")
        f = self.slots / "B/conf/thermal-normal.conf"
        old = hashlib.sha256(f.read_bytes()).hexdigest()
        new = hashlib.sha256(b"edited").hexdigest()
        cmd = "xiaomi edit thermal-normal.conf " + old + " " + new
        self.call(cmd, stdin_data="truncated", error="xi_modified", xiaomi_slot="B")
        self.call(cmd, stdin_data="edited", xiaomi_slot="A", xiaomi_lock=1)
        self.check(self.slots / "A/conf/thermal-normal.conf", "edited")
        self.call(cmd, stdin_data="edited", error="xi_modified", xiaomi_slot="A")
        self.call("_uninstall", eclipse="official")
        self.assertFalse(self.slots.exists())
        self.check(self.config / "unrelated.ini", "must survive")

    def test_builtin_restore_failure_does_not_rearm_preset(self):
        self.builtin()
        self.call("xiaomi mode pro")
        text(self.home / "restart-fail", 1)
        self.call("xiaomi mode official", error="xi_stock_restart", eclipse="official",
                  xiaomi_error="stock_restart", xiaomi_slot="none")
        self.assertFalse((self.slots / "active").exists())
        self.assertFalse((self.home / "mounted").exists())
        self.call("_boot", eclipse="official", xiaomi_slot="none")
        self.check(self.config / "unrelated.ini", "must survive")

    def test_builtin_uninstall_in_private_view_keeps_slot_without_rearming(self):
        self.builtin()
        self.call("xiaomi mode pro")
        text(self.home / "private-view", 1)
        self.call("_uninstall")
        self.assertTrue((self.slots / "A/conf/thermal-normal.conf").is_file())
        self.assertFalse((self.slots / "active").exists())
        self.check(self.home / "mounted", "A")
        (self.home / "private-view").unlink()
        text(self.home / "ro.product.manufacturer", "realme")
        self.call("_uninstall")
        self.assertFalse((self.home / "mounted").exists())
        self.assertFalse(self.slots.exists())
        self.check(self.config / "unrelated.ini", "must survive")

    def test_builtin_boot_identity_check_and_one_boot_risky_mode(self):
        self.builtin()
        self.call("xiaomi mode pro")
        (self.home / "mounted").unlink()
        self.call("_boot", eclipse="pro", xiaomi_slot="A")
        text(self.home / "ro.build.fingerprint", "build-B")
        (self.home / "mounted").unlink()
        self.call("_boot", eclipse="official", xiaomi_error="changed")
        self.call("xiaomi mode danger")
        (self.home / "mounted").unlink()
        self.call("_boot", eclipse="official", xiaomi_error="manual")
        self.call("xiaomi mode cool")
        (self.home / "mounted").unlink()
        text(self.home / "restart-fail", 1)
        self.call("_boot", eclipse="official", xiaomi_error="restart")
        self.call("_boot", eclipse="official", xiaomi_error="restart")
        self.call("xiaomi mode cool")
        self.call("_shutdown", eclipse="official")
        self.check(self.config / "unrelated.ini", "must survive")

    def test_xiaomi_eclipse_coexistence(self):
        script = self.home / "module/ctl.sh"
        script.write_bytes(script.read_text(encoding="utf8").replace(
            'main "$@"', 'getprop() { cat "./$1"; }\nmain "$@"').encode("utf8"))
        folder = self.home / "modules/Eclipse"
        marker = self.home / "eclipse-config/files.ini"
        brand = self.home / "ro.product.brand"
        text(brand, "Redmi")
        text(self.home / "ro.product.manufacturer", "Xiaomi")
        text(folder / "thermal.sh", "exit 9")
        text(folder / "module.prop", "id=Eclipse\r")
        self.qti()
        cap = self.policy()
        text(self.temp, 450)
        self.call("current 1800", eclipse="official")
        self.call("thermal custom 39 43 80 55", ma=750, stage="hot", paused=0)
        self.check(cap, 1100000)
        text(marker, " Pro\r")
        self.tick(450, eclipse="pro", paused=1, stage="normal", ma=1800, manual=1, thermal="custom")
        self.check(cap, 1900000)
        self.call("thermal custom 43 52 90 80", error="eclipse", paused=1, hot=43)
        self.call("current 1700", paused=1, ma=1700)
        self.check(marker, "Pro")
        text(marker, "official")
        self.tick(450, eclipse="official", paused=0, stage="hot", ma=750, base_ma=1700)
        self.check(cap, 1100000)
        text(marker, "cool\nunknown")
        self.tick(450, eclipse="unknown", paused=1, ma=1700)
        self.call("thermal off", paused=0, thermal="off", ma=1700)
        marker.unlink()
        text(marker.parent / "test.conf", "data")
        self.call("thermal pro", error="eclipse", eclipse="unknown")
        text(marker, "extreme")
        for flag in ("remove", "disable"):
            text(folder / flag, "")
            self.call(eclipse="none")
            (folder / flag).unlink()
        text(brand, "realme")
        self.call("thermal custom 41 44 90 70", eclipse="none", paused=0)
        text(brand, "POCO")
        text(folder / "module.prop", "id=OtherThermal")
        self.call(eclipse="none")
        text(folder / "module.prop", "id=eclipse")
        self.call(eclipse="extreme", paused=1)

    def test_hysteresis_and_manual_overlay(self):
        text(self.slow, "50,25,0")
        little = self.policy(table="500000 800000 1000000 1400000 1500000 1900000 2000000")
        big = self.policy(4, 3000000, 2800000, 1300000)
        self.call("watts 30 80", watts=30, percent=80)
        self.call("thermal custom 38 43 78 55", thermal="custom", stage="normal", cpus=2)
        self.tick(379, stage="normal", watts=30)
        self.tick(380, stage="warm", watts=15, base_w=30, percent=80)
        self.check(little, 1500000)
        self.check(big, 2340000)
        self.tick(430, stage="hot", watts=8, base_w=30)
        self.check(little, 1000000)
        self.check(big, 1650000)
        self.call("watts 11 60", stage="hot", watts=8, base_w=11, percent=60)
        self.tick(411, stage="hot", watts=8)
        self.tick(410, stage="warm", watts=11, manual=1)
        self.tick(361, stage="warm", watts=11)
        self.tick(360, stage="normal", watts=11)
        self.check(little, 1900000)
        self.check(big, 2800000)
        self.tick(400, stage="warm", watts=11)
        self.call("restore", manual=0, stage="warm", watts=15, saved=1)
        self.call("thermal off", manual=0, saved=0, enabled=0, stage="normal")
        self.check(self.slow, "50,25,0")
        self.check(little, 1900000)
        self.check(big, 2800000)
        self.check(big.parent / "scaling_min_freq", 1300000)

    def test_cpu_bounds_and_existing_charge_cap(self):
        self.qti(550000, 1)
        limited = self.policy(0, 2000000, 750000, 500000)
        high_floor = self.policy(4, 2500000, 2400000, 1600000)
        text(self.temp, 449)
        self.call("thermal pro", stage="hot", ma=550, saved=0)
        self.check(limited, 750000)
        self.check(high_floor, 1600000)
        self.call("thermal off", ma=550, enabled=1)
        self.check(high_floor, 2400000)
        self.check(self.cur, 550000)

    def test_lost_sensor_recovers(self):
        self.qti()
        text(self.temp, "bad")
        self.call("thermal pro", error="sensor")
        text(self.temp, 360)
        self.call("thermal pro", stage="normal")
        self.tick("missing", stage="sensor", ma=750, therm_error="sensor")
        self.tick(412, stage="hot", ma=750, therm_error="none")
        self.tick(375, stage="warm", ma=1500)
        self.tick(370, stage="normal", saved=0, enabled=0)
        self.check(self.cur, 2200000)

    def test_conflict_preserves_external_driver(self):
        self.qti()
        self.call("current 1900", manual=1, saved=1)
        self.call("forget", error="invalid")
        self.call("thermal pro", stage="normal")
        self.tick(400, stage="warm", ma=1500, base_ma=1900)
        text(self.cur, 1100000)
        self.call(conflict=1, saved=1)
        self.call("current 1500", error="conflict")
        self.call("restore", error="conflict")
        self.tick(450, conflict=1, ma=1100, therm_error="conflict")
        self.call("forget", conflict=0, manual=0, saved=0)
        self.tick(450, stage="hot", ma=1100, saved=0, therm_error="charge")
        self.check(self.cur, 1100000)
        self.call("thermal off", ma=1100, enabled=1)

    def test_rounded_cpu_ceiling_is_not_rewritten(self):
        limit = self.policy()
        text(self.temp, 430)
        path = self.home / "module/ctl.sh"
        code = path.read_text(encoding="utf-8")
        signature = "write_node() {\n"
        path.write_bytes(code.replace(signature, signature +
            '    if [ "$2" = 1100000 ]; then echo hit >> ./calls; echo 1050000 > "$1"; return; fi\n'
        ).encode("utf-8"))
        self.call("thermal pro", stage="hot")
        self.tick(435, stage="hot", therm_error="none")
        self.assertEqual((self.home / "calls").read_text().splitlines(), ["hit"])
        self.check(limit, 1050000)
        self.call("thermal off")
        self.check(limit, 1900000)

    def test_foreign_cpu_changes_are_left_alone(self):
        limit = self.policy()
        text(self.temp, 430)
        self.call("thermal pro", stage="hot")
        self.check(limit, 1100000)
        text(limit, 1000000)
        self.tick(415, therm_error="cpu")
        self.call("thermal off")
        self.check(limit, 1000000)

    def test_profile_persists_but_snapshots_expire_on_boot(self):
        self.qti()
        limit = self.policy()
        self.call("current 1800", saved=1, manual=1)
        text(self.temp, 420)
        self.call("thermal cool", stage="hot", base_ma=1800, ma=750)
        self.check(limit, 900000)
        text(self.boot, "3456789a-abcd-4000-8000-0123456789ab")
        self.qti(2300000, 1)
        text(limit, 1750000)
        text(self.temp, 310)
        self.call("_boot", thermal="cool", stage="normal", saved=0, manual=0, ma=2300, conflict=0)
        self.tick(405, stage="warm", ma=1500, manual=0)
        self.check(limit, 1400000)
        self.call("thermal off", ma=2300, enabled=1, saved=0)
        self.check(limit, 1750000)

    def test_disable_shutdown_and_uninstall(self):
        self.qti()
        limit = self.policy()
        self.call("current 1800", manual=1)
        text(self.temp, 444)
        self.call("thermal pro", stage="hot", ma=750)
        flag = self.home / "module/disable"
        text(flag, "")
        self.call("status", error="disabled")
        self.call("watts 4", error="disabled")
        self.call("_shutdown")
        self.check(limit, 1900000)
        self.check(self.cur, 2200000)
        self.check(self.en, 0)
        flag.unlink()
        self.call("_boot", thermal="pro", manual=0, saved=0)
        self.tick(444, stage="hot", ma=750)
        self.call("_uninstall", thermal="off", saved=0, enabled=0, manual=0)
        self.assertFalse((self.home / "state/profile").exists())
        self.check(limit, 1900000)
        self.check(self.cur, 2200000)
        self.check(self.en, 0)

    def test_disabling_can_restore_even_with_a_damaged_profile(self):
        self.qti()
        limit = self.policy()
        text(self.temp, 450)
        self.call("thermal pro", ma=750, stage="hot")
        text(self.home / "state/profile", "custom invalid")
        text(self.home / "module/disable", "")
        self.call("_shutdown")
        self.check(self.cur, 2200000)
        self.check(self.en, 0)
        self.check(limit, 1900000)

    def test_malformed_state_requires_explicit_resolution(self):
        self.qti()
        self.call("current 1950", manual=1, saved=1)
        text(self.home / "state/run/power", "qti invalid")
        self.call(saved=1, conflict=1)
        self.call("restore", error="conflict")
        self.call("forget", saved=0, conflict=0, ma=1950)
        text(self.home / "state/profile", "custom 40 41 60 65")
        self.call("status", error="backup")
        self.call("thermal off", thermal="off", ma=1950)
        self.check(self.cur, 1950000)
        self.check(self.en, 1)

    def test_partial_qti_write_is_rolled_back(self):
        self.qti()
        # Simulate a driver rejecting only the second half of a QTI write.
        # Keep the real controller's write, verification and rollback paths.
        path = self.home / "module/ctl.sh"
        code = path.read_text(encoding="utf-8")
        signature = "write_node() {\n"
        self.assertEqual(code.count(signature), 1)
        path.write_bytes(code.replace(
            signature, signature + '    [ "$1" != "$EN" ] || return 1\n'
        ).encode("utf-8"))
        self.call("current 1800", error="readback", saved=0, manual=0, enabled=0)
        self.check(self.cur, 2200000)
        self.check(self.en, 0)
        text(self.temp, 416)
        self.call("thermal cool", error="readback", therm_error="charge", saved=0)
        path.write_bytes(code.encode("utf-8"))
        self.tick(420, therm_error="charge", saved=0, enabled=0)
        self.call("thermal cool", therm_error="none", ma=750, saved=1, enabled=1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
