"""Build the module with its signed companion APK and optionally the release bundle."""
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
import argparse
import hashlib
import os
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
MODULE = ROOT / "module"
# Module releases may advance independently of the two signed/versioned clients.
NAME = "ChargeTune-1.6.1"
INSTALL = NAME + "-Module.zip"
APK = NAME + ".apk"
EXE = NAME + ".exe"
APP_CODE = "12"
APP_VERSION = "1.6.1"
APP_ID = "com.chargetune.tuner"
ENGINE_DIGEST = "d38020534be59e2c8ba641bf7911ed72209909db212532699b48e72319379aad"
APP_CERT = "ec3e07ab6640be3cbad5795214a2c0cbd19c3a157eb9e2a973128af5ac53cb66"
APP_SHA256 = "609bf3b36428c18d0527f8fa57297e53712f095c39873e9241dc4a329e7f374b"
EXE_SHA256 = "84adcbf2b0ec799a2efdf9645aaa92d0078cc6dc1514a32e802ef9672097bd5f"
CONTENTS = (
    "module.prop", "skip_mount", "customize.sh", "service.sh", "uninstall.sh",
    "action.sh", "ctl.sh", "lib/power.sh", "lib/thermal.sh", "lib/xiaomi.sh", "lib/Eclipse", "lib/companion.sh",
    "webroot/index.html", "webroot/app.js", "webroot/style.css",
)


def sdk_roots():
    for name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.getenv(name):
            yield Path(os.environ[name])
    properties = ROOT / "local.properties"
    if properties.is_file():
        for line in properties.read_text(encoding="utf-8").splitlines():
            if line.startswith("sdk.dir="):
                yield Path(line.split("=", 1)[1].replace(r"\:", ":").replace("\\\\", "\\"))
    if os.getenv("LOCALAPPDATA"):
        yield Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"
    yield Path.home() / "Android/Sdk"
    yield Path.home() / "Library/Android/sdk"


def verification_tools():
    suffix = ".exe" if os.name == "nt" else ""
    java_home = os.getenv("JAVA_HOME")
    java = Path(java_home) / "bin" / ("java" + suffix) if java_home else None
    if not java or not java.is_file():
        java = shutil.which("java")
    if not java:
        raise RuntimeError("Cannot run apksigner. Set JAVA_HOME or add Java to PATH.")
    for sdk in sdk_roots():
        versions = (p for p in (sdk / "build-tools").glob("*") if re.fullmatch(r"\d+(\.\d+)*", p.name))
        for folder in sorted(versions, key=lambda p: tuple(map(int, p.name.split("."))), reverse=True):
            aapt = folder / ("aapt" + suffix)
            signer = folder / "lib/apksigner.jar"
            if aapt.is_file() and signer.is_file():
                return aapt, java, signer
    raise RuntimeError("Android build-tools with aapt and apksigner.jar not found. Set ANDROID_HOME.")


def run_tool(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, timeout=60).stdout.decode("utf-8")


def verified_apk(path, *, release=True):
    raw = path.read_bytes()
    with ZipFile(BytesIO(raw)) as apk:
        entries = apk.namelist()
        if len(set(entries)) != len(entries) or "AndroidManifest.xml" not in entries or apk.testzip() is not None:
            raise ValueError("Invalid APK entries or CRC")
        if any(name.startswith("assets/test") for name in entries):
            raise ValueError("Test assets in APK")
        engine = "lib/arm64-v8a/libchargetune.so"
        if apk.read(engine) != (ROOT / "app/src/main/jniLibs/arm64-v8a/libchargetune.so").read_bytes():
            raise ValueError("Native engine does not match the project")
    aapt, java, signer = verification_tools()
    badging = run_tool(aapt, "dump", "badging", path)
    package = re.search(r"^package: (.+)$", badging, re.MULTILINE)
    fields = dict(re.findall(r"(\w+)='([^']*)'", package[1])) if package else {}
    if (fields.get("name"), fields.get("versionName"), fields.get("versionCode")) != (APP_ID, APP_VERSION, APP_CODE):
        raise ValueError("Wrong Android package name or version")
    if re.search(r"^application-debuggable\b", badging, re.MULTILINE):
        raise ValueError("Expected a non-debuggable release APK")
    # Verify the existing signature without rebuilding, re-signing or extracting the APK.
    report = run_tool(java, "-jar", signer, "verify", "--print-certs", path)
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([\da-fA-F]{64})\r?$", report, re.MULTILINE)
    if len(certs) != 1 or (release and certs[0].lower() != APP_CERT):
        raise ValueError("Unexpected APK signing certificate")
    if release and hashlib.sha256(raw).hexdigest() != APP_SHA256:
        raise ValueError("APK differs from the original release")
    if not release:
        print("Local build, signing certificate SHA256", certs[0].lower())
    return raw


def archive(data):
    # No test doubles, sample images, reference modules or developer settings.
    buffer = BytesIO()
    with ZipFile(buffer, "w") as z:
        for member, raw in data.items():
            item = ZipInfo(member, (2026, 1, 1, 0, 0, 0))
            item.create_system = 3
            item.external_attr = (0o100755 if member == "lib/Eclipse" or (member.endswith(".sh") and "/" not in member) else 0o100644) << 16
            z.writestr(item, raw, compress_type=ZIP_DEFLATED, compresslevel=9)
    with ZipFile(buffer) as z:
        if z.testzip() or z.namelist() != list(data) or any(z.read(k) != v for k, v in data.items()):
            raise ValueError("ZIP failed verification")
    return buffer.getvalue()


def preset_generator(path):
    """Accept only the expected generator, never execute or extract an installer."""
    path = path or MODULE / "lib/Eclipse"
    if path.is_symlink() or not path.is_file():
        raise ValueError("Provide Eclipse v6.2 with --engine (file or original ZIP). See README.md.")
    if path.suffix.lower() == ".zip":
        with ZipFile(path) as source:
            entries = [i for i in source.infolist() if i.filename in {"lib/Eclipse", "functions/Eclipse"}]
            if len(entries) != 1 or entries[0].file_size != 154784:
                raise ValueError("Expected a single Eclipse v6.2 generator")
            payload = source.read(entries[0])
    else:
        if path.stat().st_size != 154784:
            raise ValueError("Unexpected preset generator size")
        payload = path.read_bytes()
    if hashlib.sha256(payload).hexdigest() != ENGINE_DIGEST:
        raise ValueError("Unrecognized Xiaomi preset generator")
    return payload


def build_module(apk, engine=None):
    data = {}
    for member in CONTENTS:
        src = MODULE / member
        if src.is_symlink() or not src.resolve().is_relative_to(MODULE.resolve()):
            raise ValueError(member)
        if member == "lib/Eclipse":
            data[member] = preset_generator(engine)
            continue
        body = src.read_text(encoding="utf-8")
        if body.startswith("\ufeff") or "\0" in body:
            raise ValueError(member)
        if member.endswith(".sh") and "/" not in member and not body.startswith("#!/system/bin/sh\n"):
            raise ValueError(member)
        if member == "skip_mount":
            if body:
                raise ValueError(member)
        elif not body.strip():
            raise ValueError(member)
        elif not body.endswith("\n"):
            body += "\n"
        data[member] = body.encode("utf-8")
    prop = dict(line.split("=", 1) for line in data["module.prop"].decode("utf-8").splitlines())
    if (prop["id"], prop["version"], prop["versionCode"]) != ("chargetune", "v1.6.1", "13"):
        raise ValueError("Unexpected module id or version")
    data["app/ChargeTune.apk"] = apk
    data["app/ChargeTune.sha256"] = (hashlib.sha256(apk).hexdigest() + "\n").encode("ascii")
    data["app/versionCode"] = (APP_CODE + "\n").encode("ascii")
    return archive(data)


def bundle(apk, module):
    exe = (ROOT / EXE).read_bytes()
    if not exe.startswith(b"MZ") or hashlib.sha256(exe).hexdigest() != EXE_SHA256:
        raise ValueError("EXE differs from the original release")
    guide = NAME + ".md"
    data = {EXE: exe, APK: apk, INSTALL: module, guide: (ROOT / guide).read_bytes()}
    hashes = "".join(f"{hashlib.sha256(v).hexdigest()}  {k}\n" for k, v in data.items())
    data["SHA256SUMS.txt"] = hashes.encode("utf-8")
    return archive(data)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--bundle", action="store_true")
    parser.add_argument("--local", action="store_true", help="Package your signed release APK into build/local only")
    parser.add_argument("--engine", type=Path, help="Path to the matching Eclipse v6.2 generator or ZIP containing it")
    parser.add_argument("--check", action="store_true", help="Check release files byte-for-byte without writing them")
    args = parser.parse_args()
    if args.local and args.bundle:
        parser.error("--local cannot replace an official bundle")
    folder = ROOT / "build/local" if args.local else ROOT
    source = ROOT / "app/build/outputs/apk/release/app-release.apk" if args.local else ROOT / APK
    apk = verified_apk(source, release=not args.local)
    outputs = {INSTALL: build_module(apk, args.engine)}
    if args.bundle:
        outputs[NAME + "-Bundle.zip"] = bundle(apk, outputs[INSTALL])
    for name, raw in outputs.items():
        dest = folder / name
        if args.check:
            if not dest.is_file() or dest.read_bytes() != raw:
                raise ValueError(f"Missing or stale release: {name}")
        else:
            folder.mkdir(parents=True, exist_ok=True)
            temp = dest.with_suffix(".zip.tmp")
            temp.write_bytes(raw)
            if temp.read_bytes() != raw:
                raise ValueError("ZIP write failed verification")
            temp.replace(dest)
            if dest.read_bytes() != raw:
                raise ValueError(f"Final release read-back failed: {name}")
        print(dest.relative_to(ROOT), len(raw), hashlib.sha256(raw).hexdigest())
