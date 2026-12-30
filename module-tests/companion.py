"""Local companion installer regression tests. Run python module-tests/companion.py.

Only a temporary copy runs under Git dash or /bin/sh. Android commands are
shell functions backed by files. The APK is synthetic data, never a package.
"""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
from backend import BUILD, MODULE, SHELL, text


PACKAGE = "com.chargetune.tuner"
PAYLOAD = b"ChargeTune test fixture\x00\xff\r\nAPK payload\n"
LIST = "list packages --show-versioncode --user 0 " + PACKAGE
PATH = "path --user 0 " + PACKAGE
INSTALL = "install -r --user 0 -S %d" % len(PAYLOAD)


# Command substitutions and pipelines spawn subshells. Use a file-backed
# package database so even the post-install query must see the new version.
FAKES = r'''
sleep() { :; }
getprop() {
    [ "$*" = ro.build.version.sdk ] || return 1
    printf '%s\n' "$MOCK_SDK"
}
pm() {
    printf '%s\n' "$*" >> calls
    case "$1" in
        list)
            case "$MOCK_QUERY" in
                failure) return 1 ;;
                malformed) echo 'package:com.chargetune.tuner versionCode:missing'; return 0 ;;
                unversioned) echo 'package:com.chargetune.tuner'; return 0 ;;
                hidden) return 0 ;;
                disabled) echo disabled > module/disable ;;
            esac
            echo 'package:com.chargetune.tuner.other versionCode:100'
            if [ -s installed ]; then
                echo "package:com.chargetune.tuner versionCode:$(cat installed)"
            fi ;;
        path)
            [ -s installed ] || return 1
            echo 'package:mock/base.apk' ;;
        install)
            cat > streamed
            case "$MOCK_INSTALL" in
                success) echo 5 > installed; echo Success ;;
                unconfirmed) echo Success ;;
                *) echo "Failure [$MOCK_INSTALL]" >&2; return 1 ;;
            esac ;;
        *) return 2 ;;
    esac
}
'''


class Companion(unittest.TestCase):
    def setUp(self):
        BUILD.mkdir(exist_ok=True)
        sandbox = tempfile.TemporaryDirectory(prefix="companion-test-", dir=BUILD)
        self.addCleanup(sandbox.cleanup)
        self.work = Path(sandbox.name)
        self.mod = self.work / "module"
        self.app = self.mod / "app"
        self.pending = self.mod / "install-app.pending"
        self.status = self.mod / "install-app.status"
        self.installed = self.work / "installed"
        self.apk = self.app / "ChargeTune.apk"
        self.digest = self.app / "ChargeTune.sha256"
        self.app.mkdir(parents=True)
        self.apk.write_bytes(PAYLOAD)
        text(self.digest, hashlib.sha256(PAYLOAD).hexdigest())
        text(self.app / "versionCode", 5)
        text(self.pending, "pending")
        source = (MODULE / "lib/companion.sh").read_text(encoding="utf-8")
        script = self.mod / "lib/companion.sh"
        script.parent.mkdir()
        script.write_bytes((FAKES + "\n" + source).encode("utf-8"))

    def attempt(self, result, *, code=0, action="auto", sdk="33",
                install="success", query="ok", attempts=0):
        calls = self.work / "calls"
        streamed = self.work / "streamed"
        for path in (calls, streamed):
            if path.exists():
                path.unlink()
        env = dict(LC_ALL="C", HOME=".", TMPDIR=".", PATH="/usr/bin:/bin",
                   MOCK_SDK=sdk, MOCK_QUERY=query, MOCK_INSTALL=install)
        if os.name == "nt":
            env.update(SystemRoot=os.environ["SystemRoot"], PATH=str(SHELL.parent),
                       TMP=str(self.work), TEMP=str(self.work))
        previous = self.status.read_bytes() if self.status.exists() else None
        pending = self.pending.is_file()
        proc = subprocess.run(
            [str(SHELL), "module/lib/companion.sh", action], cwd=self.work, env=env,
            stdin=subprocess.DEVNULL, capture_output=True, timeout=15,
            encoding="utf-8", errors="replace",
        )
        log = (action, proc.returncode, proc.stdout, proc.stderr)
        self.assertEqual(proc.returncode, code, log)
        self.assertFalse((self.mod / "install-app.lock").exists(), log)
        if result is None:
            self.assertEqual(self.pending.is_file(), pending, log)
            self.assertEqual(self.status.read_bytes() if self.status.exists() else None, previous, log)
        else:
            self.assertFalse(self.pending.exists(), log)
            self.assertEqual(self.status.read_text(encoding="ascii").strip(), result, log)
        events = calls.read_text(encoding="ascii").splitlines() if calls.exists() else []
        # Reject extra flags or any uninstall, clear, grant or unknown operation.
        for event in events:
            self.assertIn(event, (LIST, PATH, INSTALL), (log, events))
        self.assertEqual(events.count(INSTALL), attempts, (log, events))
        self.assertEqual(streamed.exists(), bool(attempts), log)
        if attempts:
            self.assertEqual(streamed.read_bytes(), PAYLOAD)
        return events

    def test_apk_checksum_failure(self):
        self.apk.write_bytes(PAYLOAD + b"changed")
        self.assertEqual(self.attempt("invalid", code=1), [])
        self.assertFalse(self.installed.exists())

    def test_empty_payload_with_matching_checksum(self):
        self.apk.write_bytes(b"")
        text(self.digest, hashlib.sha256(b"").hexdigest())
        self.assertEqual(self.attempt("invalid", code=1), [])

    def test_malformed_version(self):
        text(self.app / "versionCode", "005")
        self.assertEqual(self.attempt("invalid", code=1), [])

    def test_android_below_13(self):
        self.assertEqual(self.attempt("sdk", code=1, sdk="32"), [])
        self.assertFalse(self.installed.exists())

    def test_first_boot_installs_once(self):
        self.assertEqual(self.attempt("installed", attempts=1), [LIST, PATH, INSTALL, LIST])
        self.assertEqual(self.installed.read_bytes(), b"5\n")
        self.assertEqual(self.attempt(None), [])

    def test_manual_install_after_failed_auto(self):
        self.attempt("storage", code=1, install="INSTALL_FAILED_INSUFFICIENT_STORAGE", attempts=1)
        self.assertEqual(self.attempt(None), [])
        self.attempt("installed", action="manual", attempts=1)
        self.assertEqual(self.installed.read_bytes(), b"5\n")

    def test_no_pending_manual_install(self):
        self.pending.unlink()
        self.assertEqual(self.attempt(None), [])
        self.attempt("installed", action="manual", attempts=1, sdk="37")

    def test_same_and_newer_packages_are_preserved(self):
        for version in (5, 6, 3000000000):
            with self.subTest(version=version):
                text(self.pending, "pending")
                text(self.installed, version)
                self.assertEqual(self.attempt("current"), [LIST])
                self.assertEqual(self.installed.read_text().strip(), str(version))

    def test_upgrade_verifies_the_installed_version(self):
        text(self.installed, 4)
        self.assertEqual(self.attempt("installed", attempts=1), [LIST, INSTALL, LIST])
        self.assertEqual(self.installed.read_bytes(), b"5\n")

    def test_unconfirmed_upgrade_is_not_success(self):
        text(self.installed, 4)
        self.attempt("failed", code=1, install="unconfirmed", attempts=1)
        self.assertEqual(self.installed.read_bytes(), b"4\n")

    def test_upgrade_failures_keep_existing_app(self):
        cases = (
            ("INSTALL_FAILED_UPDATE_INCOMPATIBLE", "signature"),
            ("INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES", "signature"),
            ("INSTALL_FAILED_VERSION_DOWNGRADE", "newer"),
            ("INSTALL_FAILED_NO_MATCHING_ABIS", "abi"),
        )
        for failure, status in cases:
            with self.subTest(failure=failure):
                text(self.pending, "pending")
                text(self.installed, 4)
                self.attempt(status, code=1, install=failure, attempts=1)
                self.assertEqual(self.installed.read_bytes(), b"4\n")

    def test_uncertain_package_queries_never_replace_app(self):
        for case in ("failure", "malformed", "unversioned", "hidden"):
            with self.subTest(query=case):
                text(self.pending, "pending")
                text(self.installed, 6)
                self.attempt("unavailable", code=1, query=case)
                self.assertEqual(self.installed.read_bytes(), b"6\n")

    def test_disabled_or_removing_modules_skip(self):
        for flag in ("disable", "remove"):
            text(self.mod / flag, "")
            for action in ("auto", "manual"):
                with self.subTest(flag=flag, action=action):
                    self.assertEqual(self.attempt(None, code=1, action=action), [])
            (self.mod / flag).unlink()

    def test_disable_during_package_query(self):
        self.assertEqual(self.attempt(None, code=1, query="disabled"), [LIST, PATH])
        self.assertFalse(self.installed.exists())

    def test_unknown_action(self):
        self.assertEqual(self.attempt(None, code=2, action="unexpected"), [])


if __name__ == "__main__":
    unittest.main(verbosity=2)
