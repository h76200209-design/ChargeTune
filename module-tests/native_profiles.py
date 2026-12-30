"""Exercise the production ARM64 preset generator and codec on the project's synthetic samples.

Usage: python module-tests/native_profiles.py [--legacy PATH] [--wsl DISTRO] [--engine FILE]
The default fixtures are generated in memory. Optional legacy fixtures are
parsed as literals only. Mounts and services stay mocked.
"""
import argparse
import ast
import hashlib
import io
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED

sys.dont_write_bytecode = True
from backend import ROOT, MODULE, ENGINE_SHA, FAKE_SHA, copy_controller

CORE_SHA = "ca6498b1de765aa46346f01a0333d299edc44925c051382873ac04e25b6d3860"

RUNNER = r'''
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import io, sys, subprocess, os, hashlib, json

def command(*args, data=b""):
    p = subprocess.run(args, input=data, capture_output=True, timeout=50)
    if p.returncode:
        raise RuntimeError((args, p.returncode, p.stdout[-600:], p.stderr[-300:]))
    return p.stdout.decode("utf-8")

def native(*args):
    assert json.loads(command("qemu-aarch64","./core",*args))["ok"]

def ctl(*args, data=b""):
    text = command("sh","module/ctl.sh",*args,data=data)
    status = dict(line.split("=",1) for line in text.splitlines())
    assert status["ok"]=="1" and status["xiaomi"]=="builtin",status
    return status

with TemporaryDirectory(prefix="ct-native-") as tmp:
    os.chdir(tmp)
    with ZipFile(io.BytesIO(sys.stdin.buffer.read())) as z:
        for name in z.namelist():
            target = Path(name).resolve()
            assert target.is_relative_to(Path(tmp))
            target.parent.mkdir(exist_ok=True, parents=True)
            target.write_bytes(z.read(name))
    for name in ("core","module/lib/Eclipse"):
        Path(name).chmod(0o700)
    Path("vendor-etc").mkdir()
    Path("eclipse-config").mkdir()
    Path("eclipse-config/private.ini").write_text("kept")
    Path("boot_id").write_text("boot1\n")
    for source, name in (("SAMPLE_NORMAL","normal"),("SAMPLE_GAME","mgame"),("SAMPLE_HP","hp-normal")):
        path = "vendor-etc/thermal-" + name + ".conf"
        native("thermal-enc",source,path)
        native("thermal-dec",path,"decoded")
        assert Path("decoded").read_bytes() == Path(source).read_bytes()
    print("PASS native codec round trips for all three synthetic vendor files")
    assert ctl("status")["eclipse"]=="official"
    for mode in ("cool","pro","extreme","danger"):
        s=ctl("xiaomi","mode",mode)
        assert s["eclipse"]==mode
        folder=Path("state/xiaomi")/s["xiaomi_slot"]/"conf"
        assert sorted(f.name for f in folder.iterdir())==sorted(f.name for f in Path("vendor-etc").iterdir())
        for f in folder.iterdir():
            native("thermal-dec",str(f),"decoded")
            assert Path("decoded").stat().st_size
        print("PASS generated and read",mode,len(list(folder.iterdir())),"profiles")
    s=ctl("xiaomi","mode","pro")
    s=ctl("xiaomi","lock","1")
    folder=Path("state/xiaomi")/s["xiaomi_slot"]/"conf"
    old=folder/"thermal-normal.conf"
    native("thermal-dec",str(old),"decoded")
    edited=Path("decoded").read_bytes()+b"\n"
    Path("edit").write_bytes(edited)
    native("thermal-enc","edit","next","--ref",str(old))
    raw=Path("next").read_bytes()
    sha=lambda b:hashlib.sha256(b).hexdigest()
    s=ctl("xiaomi","edit",old.name,sha(old.read_bytes()),sha(raw),data=raw)
    assert s["xiaomi_lock"]=="1" and s["eclipse"]=="pro"
    final=Path("state/xiaomi")/s["xiaomi_slot"]/"conf"/old.name
    assert final.read_bytes()==raw
    native("thermal-dec",str(final),"decoded")
    assert Path("decoded").read_bytes()==edited
    assert ctl("xiaomi","mode","official")["eclipse"]=="official"
    assert Path("eclipse-config/private.ini").read_text()=="kept"
    print("PASS locked edit, round-trip verification and official restoration")
'''


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--legacy", type=Path)
    parser.add_argument("--engine", type=Path)
    parser.add_argument("--wsl")
    args = parser.parse_args()
    core = ROOT / "app/src/main/jniLibs/arm64-v8a/libchargetune.so"
    sys.path.insert(0, str(ROOT / "tools"))
    from package_module import preset_generator
    generator = preset_generator(args.engine)
    assert hashlib.sha256(core.read_bytes()).hexdigest() == CORE_SHA
    assert hashlib.sha256(generator).hexdigest() == ENGINE_SHA
    buf = io.BytesIO()
    with TemporaryDirectory(prefix="ct-runner-") as home, ZipFile(buf, "w", ZIP_DEFLATED) as archive:
        root = Path(home)
        copy_controller(root)
        if args.legacy:
            src = (args.legacy / "tests/test_thermal.py").read_text(encoding="utf-8-sig")
            for node in ast.parse(src).body:
                if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name):
                    name = node.targets[0].id
                    if name in ("SAMPLE_NORMAL", "SAMPLE_GAME", "SAMPLE_HP"):
                        archive.writestr(name, ast.literal_eval(node.value).encode())
        else:
            # Tiny, fictional inputs. They are never written to a vendor directory.
            for index, scenario in enumerate(("NORMAL", "GAME", "HP")):
                high = 39600 + index * 350
                body = ("[BAT_SOC]\nalgo_type\tsimulated\npolling\t10800\n\n"
                        "[SS-CPU0]\nalgo_type\tss\ndevice\tcpu0\n"
                        f"trig\t{high}\t{high+2800}\nclr\t{high-1800}\t{high+1000}\ntarget\t2080000\t1360000\n\n"
                        "[MONITOR-BAT]\nalgo_type\tmonitor\nsensor\tbattery\ndevice\tbattery\npolling\t9200\n"
                        f"trig\t{high+500}\t{high+2650}\nclr\t{high-1100}\t{high+950}\ntarget\t320\t590\n")
                archive.writestr("SAMPLE_" + scenario, body.encode())
        archive.write(core, "core")
        (root / "module/lib/Eclipse").write_bytes(generator)
        x = root / "module/lib/xiaomi.sh"
        # Replace the test generator stub with a QEMU invocation. Keep the
        # production hash guard, paths, controller transaction and verification.
        src = x.read_text(encoding="utf-8").replace(FAKE_SHA, ENGINE_SHA)
        stub = '    sh "$MOD/lib/Eclipse" "$xi_src" "$XHOME/generated"'
        assert src.count(stub)==1 and 'mount() {' in src and 'xi_reload() {' in src
        x.write_bytes(src.replace(stub, stub.replace("    sh ", "    qemu-aarch64 ") + " >/dev/null").encode())
        ctl = root / "module/ctl.sh"
        body = ctl.read_text(encoding="utf-8").replace('main "$@"', '''
getprop() {
    case "$1" in
        ro.product.brand|ro.product.manufacturer) echo Xiaomi ;;
        ro.product.device) echo annibale ;;
        ro.build.fingerprint) echo synthetic ;;
    esac
}
main "$@"''')
        ctl.write_bytes(body.encode())
        for entry in root.rglob("*"):
            if entry.is_file():
                archive.write(entry, entry.relative_to(root).as_posix())
    prefix = ["wsl.exe","-d",args.wsl,"--exec","/usr/bin/python3"] if args.wsl else [sys.executable]
    subprocess.run(prefix + ["-c", RUNNER], input=buf.getvalue(), check=True, timeout=100)


if __name__ == "__main__":
    main()
