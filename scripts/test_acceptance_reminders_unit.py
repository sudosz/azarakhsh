#!/usr/bin/env python3
"""Lightweight safety/unit checks for test_acceptance_reminders.py using a fake adb."""

from __future__ import annotations

import importlib.util
import json
import os
import stat
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
DRIVER_PATH = HERE / "test_acceptance_reminders.py"
SPEC = importlib.util.spec_from_file_location("acceptance_driver", DRIVER_PATH)
driver = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(driver)

PACKAGE = driver.PACKAGE
SERIAL = "emulator-5554"

FAKE_ADB = textwrap.dedent(
    r'''
    #!/usr/bin/env python3
    import html
    import json
    import os
    import sys

    PACKAGE = "io.github.sudosz.azarakhsh.acceptance"
    HEADING = "Acceptance Home reminders"
    APPROX = "Alert times are approximate."
    ENABLE = "Enable notifications"
    TEST = "Send test notification"

    args = sys.argv[1:]
    log_path = os.environ["FAKE_ADB_LOG"]
    with open(log_path, "a", encoding="utf-8") as log:
        log.write(json.dumps(args) + "\n")
    state_path = os.environ["FAKE_ADB_STATE"]
    with open(state_path, encoding="utf-8") as handle:
        state = json.load(handle)

    def save():
        with open(state_path, "w", encoding="utf-8") as handle:
            json.dump(state, handle)

    def out(value="", code=0):
        sys.stdout.write(value)
        sys.exit(code)

    if len(args) < 3 or args[0] != "-s":
        out("fake adb requires -s serial", 2)

    rest = args[2:]

    def ui_xml():
        labels = [HEADING]
        if state.get("notificationsEnabled") and state.get("exact"):
            labels.append(TEST)
        else:
            labels.extend([APPROX, ENABLE])
        labels.extend(["Reminders", "Today", "Calendar", "Settings"])
        nodes = "".join(
            f'<node text="{html.escape(label, quote=True)}" package="{PACKAGE}" '
            'bounds="[0,0][100,100]" clickable="true" />'
            for label in labels
        )
        return f'<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">{nodes}</hierarchy>'

    def tick(ms):
        state["now"] = state.get("now", 1700000000000) + ms
        due = sorted(at for at in state.get("alarms", []) if at <= state["now"])
        if due:
            state["alarms"] = [at for at in state.get("alarms", []) if at > state["now"]]
            if state.get("notificationsEnabled"):
                for at in due:
                    state["notif_seq"] = state.get("notif_seq", 0) + 1
                    state.setdefault("notifications", []).append(
                        {
                            "tag": "azarakhsh.reminder",
                            "id": 100 + state["notif_seq"],
                            "channel": "outage_reminders",
                            "postTime": at,
                            "title": "Planned outage · Acceptance Home",
                            "text": "Planned outage · 12:00–12:05",
                        }
                    )

    def status(command, nonce):
        alarms = sorted(state.get("alarms", []))
        return {
            "ok": True,
            "command": command,
            "nonce": nonce,
            "now": state["now"],
            "buildType": "acceptance",
            "providerConnectionEnabled": False,
            "package": PACKAGE,
            "sdk": int(state.get("sdk", "35")),
            "notificationsEnabled": bool(state.get("notificationsEnabled")),
            "canScheduleExactAlarms": bool(state.get("exact")),
            "approximate": not bool(state.get("exact")),
            "notify": bool(state.get("notify", False)),
            "demo": False,
            "watchReminders": False,
            "places": int(state.get("places", 0)),
            "planned": [{"at": at} for at in alarms],
            "queued": [{"at": at} for at in alarms],
            "notifications": list(state.get("notifications", [])),
        }

    if rest[0] == "shell":
        c = rest[1:]
        if c[0] == "getprop":
            prop = c[1]
            if prop == "ro.kernel.qemu":
                if state.get("fail_getprop_serial"):
                    sys.stderr.write(
                        "error: device 'emulator-5554' token acceptance-synthetic-token "
                        "0000000000000\n"
                    )
                    sys.exit(1)
                out(state.get("qemu", "1") + "\n")
            if prop == "ro.build.version.sdk":
                out(str(state.get("sdk", "35")) + "\n")
            if prop == "ro.build.version.release":
                out(str(state.get("release", "15")) + "\n")
            if prop == "sys.boot_completed":
                out("1\n")
            out("\n")
        if c[:2] == ["pm", "path"]:
            if state.get("installed") or state.get("existing_path"):
                out("package:/data/app/acceptance/base.apk\n")
            if state.get("path_failure"):
                out("Error: package manager unavailable", 1)
            out("", 1)  # API 35: missing package, no diagnostic
        if c[:2] == ["pm", "list"]:
            retained_query = "-u" in c
            if state.get("list_failure"):
                out("Error: service unavailable", 1)
            if state.get("list_empty"):
                out("")
            print("package:android")
            if (
                state.get("installed")
                or (state.get("existing_list") and not retained_query)
                or (state.get("existing_retained") and retained_query)
            ):
                out(f"package:{PACKAGE}\n")
            out("")
        if c[:2] == ["pm", "grant"]:
            state["notificationsEnabled"] = True
            save()
            out("")
        if c[:4] == ["cmd", "appops", "set", PACKAGE]:
            if len(c) > 4 and c[4] == "SCHEDULE_EXACT_ALARM":
                state["exact"] = True
                save()
            out("")
        if c[0] == "am" and len(c) > 1 and c[1] == "broadcast":
            extras = {}
            i = 0
            while i < len(c):
                token = c[i]
                if token == "--es" and i + 2 < len(c):
                    extras[c[i + 1]] = c[i + 2]
                    i += 3
                elif token == "--el" and i + 2 < len(c):
                    extras[c[i + 1]] = int(c[i + 2])
                    i += 3
                elif token in ("-a", "-n") and i + 1 < len(c):
                    i += 2
                else:
                    i += 1
            command = extras.get("cmd", "")
            nonce = extras.get("nonce", "")
            if command == "seed":
                first = extras["firstInSec"]
                second = extras.get("secondInSec")
                base = state["now"]
                alarms = [base + first * 1000]
                if second:
                    alarms.append(base + second * 1000)
                state["alarms"] = sorted(alarms)
                state["notifications"] = []
                state["notify"] = True
                state["places"] = 1
            elif command == "replace":
                first = extras["firstInSec"]
                tick(3000)
                state["alarms"] = [state["now"] + first * 1000]
                state["notify"] = True
                state["places"] = 1
                state["notifications"] = []
            elif command == "cancel":
                state["alarms"] = []
                state["notifications"] = []
            elif command == "reset":
                state["alarms"] = []
                state["notifications"] = []
                state["notify"] = False
                state["places"] = 0
            elif command == "status":
                tick(5000)
            elif command != "cancel":
                out("", 0)
            result = status(command, nonce)
            state["status_json"] = json.dumps(result)
            save()
            out(
                "Broadcasting: Intent { act=io.github.sudosz.azarakhsh.acceptance.FIXTURE }\n"
                "Broadcast completed: result=0\n"
            )
        if c[0] == "run-as":
            out(state.get("status_json", "{}"))
        if c[0] == "uiautomator":
            out("UI hierchary dumped to: /sdcard/acceptance-ui.xml\n")
        if c[0] == "dumpsys" and c[1] == "package":
            lines = ["requested permissions:"]
            if state.get("internet"):
                lines.append("  android.permission.INTERNET")
            if state.get("read_calendar"):
                lines.append("  android.permission.READ_CALENDAR")
            if state.get("write_calendar"):
                lines.append("  android.permission.WRITE_CALENDAR")
            lines.extend(
                [
                    "  android.permission.POST_NOTIFICATIONS",
                    "  android.permission.RECEIVE_BOOT_COMPLETED",
                    "  android.permission.SCHEDULE_EXACT_ALARM",
                    "pkgFlags=[ HAS_CODE DEBUGGABLE ]"
                    if state.get("debuggable", True)
                    else "pkgFlags=[ HAS_CODE ]",
                ]
            )
            out("\n".join(lines) + "\n")
        if c[0] == "dumpsys" and c[1] == "power":
            if state.get("screen_on", True):
                out("mWakefulness=Awake\nDisplay Power: state=ON\n")
            out("mWakefulness=Asleep\nDisplay Power: state=OFF\n")
        if c == ["dumpsys", "window", "policy"]:
            out("KeyguardServiceDelegate\n  showing={}\n".format("true" if state.get("locked") else "false"))
        if c[:2] == ["dumpsys", "window"]:
            focus = (
                f"{PACKAGE}/io.github.sudosz.azarakhsh.MainActivity"
                if state.get("activity_foreground")
                else "com.android.launcher/.Launcher"
            )
            out(f"mCurrentFocus=Window{{u0 {focus}}}\nmFocusedApp={focus}\n")
        if c[:2] == ["dumpsys", "activity"]:
            resumed = (
                f"ResumedActivity: ActivityRecord{{u0 {PACKAGE}/io.github.sudosz.azarakhsh.MainActivity}}"
                if state.get("activity_foreground")
                else "ResumedActivity: ActivityRecord{u0 com.android.launcher/.Launcher}"
            )
            out(resumed + "\n")
        if c[0] == "input":
            joined = " ".join(c)
            if "KEYCODE_HOME" in joined:
                state["activity_foreground"] = False
            if "KEYCODE_SLEEP" in joined:
                state["locked"] = True
                state["screen_on"] = False
            if "KEYCODE_WAKEUP" in joined:
                state["locked"] = False
                state["screen_on"] = True
            if "KEYCODE_MENU" in joined:
                state["locked"] = False
                state["screen_on"] = True
            save()
            out("")
        if c[0] == "wm":
            if len(c) > 1 and c[1] == "size":
                out("Physical size: 1080x2400\n")
            if len(c) > 1 and c[1] == "dismiss-keyguard":
                state["locked"] = False
                save()
            out("")
        if c[0] == "am" and len(c) > 1 and c[1] == "start":
            state["activity_foreground"] = True
            save()
            out("Status: ok\n")
        if c[0] == "date":
            tick(10000)
            save()
            out(str(state["now"] // 1000) + "\n")
        out("")

    if rest[0] == "exec-out":
        out(ui_xml())
    if rest[0] == "install":
        if state.get("install_fail"):
            sys.stderr.write("Failure [INSTALL_FAILED_TEST]\n")
            sys.exit(1)
        state["installed"] = True
        save()
        out("Performing Streamed Install\nSuccess\n")
    if rest[0] == "reboot":
        state["rebooted"] = True
        state["activity_foreground"] = False
        state["locked"] = True
        state["screen_on"] = False
        save()
        out("")
    if rest[0] == "logcat":
        out(f"E AndroidRuntime: acceptance failure in {PACKAGE}\n")
    out("")
    '''
).lstrip()


FAKE_AAPT = textwrap.dedent(
    r'''
    #!/usr/bin/env python3
    import json
    import os
    import sys

    args = sys.argv[1:]
    with open(os.environ["FAKE_AAPT_LOG"], "a", encoding="utf-8") as log:
        log.write(json.dumps(args) + "\n")
    if args[:2] != ["dump", "badging"] or len(args) != 3:
        sys.stderr.write("fake aapt: expected dump badging APK\n")
        sys.exit(2)
    try:
        with open(args[2], encoding="utf-8", errors="replace") as apk:
            content = apk.read()
    except OSError as exc:
        sys.stderr.write(f"fake aapt: {exc}\n")
        sys.exit(1)
    if "AAPT_FAIL" in content:
        sys.stderr.write("ERROR: failed to open APK\n")
        sys.exit(1)
    package = (
        "com.example.other"
        if "BAD_PACKAGE" in content
        else "io.github.sudosz.azarakhsh.acceptance"
    )
    version = "0.2.3-wrong" if "BAD_VERSION" in content else "0.2.3-acceptance"
    lines = [
        f"package: name='{package}' versionCode='6' versionName='{version}'",
        "sdkVersion:'24'",
        "targetSdkVersion:'35'",
        "application-label:'Azarakhsh Acceptance'",
    ]
    if "NOT_DEBUGGABLE" not in content:
        lines.append("application-debuggable")
    lines.extend(
        [
            "uses-permission: name='android.permission.ACCESS_NETWORK_STATE'",
            "uses-permission: name='android.permission.POST_NOTIFICATIONS'",
            "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'",
            "uses-permission: name='android.permission.SCHEDULE_EXACT_ALARM'",
            "uses-permission: name='android.permission.VIBRATE'",
        ]
    )
    if "BAD_INTERNET" in content:
        lines.append("uses-permission: name='android.permission.INTERNET'")
    if "BAD_READ_CALENDAR" in content:
        lines.append("uses-permission: name='android.permission.READ_CALENDAR'")
    if "BAD_WRITE_CALENDAR" in content:
        lines.append("uses-permission: name='android.permission.WRITE_CALENDAR'")
    print("\n".join(lines))
    '''
).lstrip()


class FakeAdbCase(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.dir = Path(self.temp.name)
        self.bin = self.dir / "bin"
        self.bin.mkdir()
        self.adb = self.bin / "adb"
        self.adb.write_text(FAKE_ADB, encoding="utf-8")
        self.adb.chmod(self.adb.stat().st_mode | stat.S_IXUSR)
        self.sdk = self.dir / "sdk"
        self.build_tools = self.sdk / "build-tools" / "35.0.0"
        self.build_tools.mkdir(parents=True)
        self.aapt = self.build_tools / "aapt"
        self.aapt.write_text(FAKE_AAPT, encoding="utf-8")
        self.aapt.chmod(self.aapt.stat().st_mode | stat.S_IXUSR)
        self.aapt_log = self.dir / "aapt.log"
        self.state_path = self.dir / "state.json"
        self.log_path = self.dir / "adb.log"
        self.evidence = self.dir / "evidence.json"
        self.apk = self.dir / "app-acceptance.apk"
        self.valid_apk = b"fake acceptance apk"
        self.apk.write_bytes(self.valid_apk)
        self.state = {
            "qemu": "1",
            "sdk": "35",
            "release": "15",
            "installed": False,
            "existing_path": False,
            "existing_list": False,
            "existing_retained": False,
            "notificationsEnabled": False,
            "exact": False,
            "notify": False,
            "places": 0,
            "alarms": [],
            "notifications": [],
            "now": 1700000000000,
            "locked": False,
            "screen_on": True,
            "activity_foreground": False,
            "internet": False,
            "read_calendar": False,
            "write_calendar": False,
            "debuggable": True,
        }
        self.write_state()
        self.env = mock.patch.dict(
            os.environ,
            {
                "PATH": f"{self.bin}{os.pathsep}{os.environ['PATH']}",
                "FAKE_ADB_STATE": str(self.state_path),
                "FAKE_ADB_LOG": str(self.log_path),
                "FAKE_AAPT_LOG": str(self.aapt_log),
                "ANDROID_HOME": str(self.sdk),
                "GITHUB_ACTIONS": "false",
                "RUNNER_ENVIRONMENT": "",
            },
        )
        self.env.start()

    def tearDown(self) -> None:
        self.env.stop()
        self.temp.cleanup()

    def write_state(self) -> None:
        self.state_path.write_text(json.dumps(self.state), encoding="utf-8")

    def run_main(self, args: list[str]) -> int:
        return driver.main(args)

    def valid_args(self, *extra: str) -> list[str]:
        return [
            "--serial",
            SERIAL,
            "--apk",
            str(self.apk),
            "--evidence",
            str(self.evidence),
            "--commit",
            "test",
            "--disposable-emulator",
            *extra,
        ]

    def reset_logs(self) -> None:
        for path in (self.log_path, self.aapt_log, self.evidence):
            if path.exists():
                path.unlink()

    def aapt_entries(self) -> list[list[str]]:
        if not self.aapt_log.exists():
            return []
        return [
            json.loads(line)
            for line in self.aapt_log.read_text(encoding="utf-8").splitlines()
            if line.strip()
        ]

    def log_entries(self) -> list[list[str]]:
        if not self.log_path.exists():
            return []
        return [
            json.loads(line)
            for line in self.log_path.read_text(encoding="utf-8").splitlines()
            if line.strip()
        ]

    def assert_all_calls_pinned(self, serial: str = SERIAL) -> None:
        entries = self.log_entries()
        self.assertTrue(entries, "expected at least one fake adb invocation")
        for entry in entries:
            self.assertGreaterEqual(len(entry), 3, entry)
            self.assertEqual(entry[0], "-s")
            self.assertEqual(entry[1], serial)

    def assert_no_destructive_calls(self) -> None:
        for entry in self.log_entries():
            self.assertNotIn("uninstall", entry)
            self.assertNotIn("-g", entry)
            self.assertNotIn("force-stop", entry)
            self.assertFalse(
                any("force-stop" in token or "uninstall" in token for token in entry),
                entry,
            )

    def mutation_entries(self) -> list[list[str]]:
        mutations: list[list[str]] = []
        for entry in self.log_entries():
            rest = entry[2:]
            if not rest:
                continue
            if rest[0] in {"install", "uninstall", "reboot"}:
                mutations.append(entry)
                continue
            if rest[0] == "shell":
                command = rest[1:]
                if (
                    command[:2] in (["pm", "grant"], ["pm", "uninstall"])
                    or command[:3] == ["cmd", "appops", "set"]
                    or command[:2]
                    in (
                        ["settings", "put"],
                        ["locksettings", "set-disabled"],
                        ["am", "broadcast"],
                        ["am", "start"],
                        ["wm", "dismiss-keyguard"],
                    )
                    or (command and command[0] == "input")
                ):
                    mutations.append(entry)
        return mutations

    def assert_no_mutations(self) -> None:
        self.assertEqual(self.mutation_entries(), [])

    def set_apk_marker(self, marker: str = "") -> None:
        self.apk.write_bytes(marker.encode("utf-8") if marker else self.valid_apk)

    def test_rejects_non_emulator_and_missing_serial_without_adb(self) -> None:
        for serial in ("R58M12345", "192.168.1.20:5555", "emulator-0x", "emulator-x"):
            self.reset_logs()
            code = self.run_main(
                [
                    "--serial",
                    serial,
                    "--apk",
                    str(self.apk),
                    "--evidence",
                    str(self.evidence),
                    "--commit",
                    "test",
                    "--disposable-emulator",
                ]
            )
            self.assertEqual(code, 1)
            self.assertEqual(self.log_entries(), [])
            self.assertEqual(self.aapt_entries(), [])
            self.assert_no_mutations()
            evidence_text = self.evidence.read_text(encoding="utf-8")
            self.assertNotIn(serial, evidence_text)
            evidence = json.loads(evidence_text)
            self.assertFalse(evidence["serialRecorded"])
            self.assertEqual(evidence["watch"]["result"], "unverified")
            self.assertEqual(evidence["result"]["phone"], "failed")
        with self.assertRaises(SystemExit) as raised:
            driver.parse_args(["--apk", str(self.apk)])
        self.assertEqual(raised.exception.code, 2)
        self.assertEqual(self.log_entries(), [])

    def test_missing_opt_in_and_self_hosted_ci_fail_without_any_adb(self) -> None:
        without_opt_in = [
            arg for arg in self.valid_args() if arg != "--disposable-emulator"
        ]
        code = self.run_main(without_opt_in)
        self.assertEqual(code, 1)
        self.assertEqual(self.log_entries(), [])
        self.assertEqual(self.aapt_entries(), [])
        self.assert_no_mutations()
        evidence_text = self.evidence.read_text(encoding="utf-8")
        self.assertNotIn(SERIAL, evidence_text)
        self.assertIn("disposable-emulator", evidence_text)

        for runner_environment in ("self-hosted", ""):
            with self.subTest(runner_environment=runner_environment):
                self.reset_logs()
                with mock.patch.dict(
                    os.environ,
                    {
                        "GITHUB_ACTIONS": "true",
                        "RUNNER_ENVIRONMENT": runner_environment,
                    },
                ):
                    code = self.run_main(self.valid_args())
                self.assertEqual(code, 1)
                self.assertEqual(self.log_entries(), [])
                self.assertEqual(self.aapt_entries(), [])
                self.assert_no_mutations()
                text = self.evidence.read_text(encoding="utf-8")
                self.assertNotIn(SERIAL, text)
                self.assertIn("github-hosted", text.lower())

    def test_invalid_local_apk_or_aapt_fails_before_any_adb(self) -> None:
        cases = [
            ("BAD_PACKAGE", "identity"),
            ("BAD_VERSION", "suffix"),
            ("NOT_DEBUGGABLE", "debuggable"),
            ("BAD_INTERNET", "internet"),
            ("BAD_READ_CALENDAR", "read_calendar"),
            ("BAD_WRITE_CALENDAR", "write_calendar"),
            ("AAPT_FAIL", "aapt"),
        ]
        for marker, expected in cases:
            with self.subTest(marker=marker):
                self.set_apk_marker(marker)
                self.reset_logs()
                code = self.run_main(self.valid_args())
                self.assertEqual(code, 1)
                self.assertEqual(self.log_entries(), [])
                self.assert_no_mutations()
                self.assertEqual(
                    self.aapt_entries(),
                    [["dump", "badging", str(self.apk)]],
                )
                text = self.evidence.read_text(encoding="utf-8")
                self.assertNotIn(SERIAL, text)
                self.assertIn(expected, text.lower())
                self.assertFalse(json.loads(text)["variant"]["internetPermission"])
                self.assertFalse(json.loads(text)["variant"]["calendarPermissions"])

        self.apk.unlink()
        self.reset_logs()
        code = self.run_main(self.valid_args())
        self.assertEqual(code, 1)
        self.assertEqual(self.log_entries(), [])
        self.assertEqual(self.aapt_entries(), [])
        self.assert_no_mutations()
        self.assertIn("not found", self.evidence.read_text(encoding="utf-8").lower())

        self.set_apk_marker()
        self.reset_logs()
        code = self.run_main(self.valid_args("--aapt", str(self.dir / "missing-aapt")))
        self.assertEqual(code, 1)
        self.assertEqual(self.log_entries(), [])
        self.assertEqual(self.aapt_entries(), [])
        self.assert_no_mutations()
        self.assertIn("aapt", self.evidence.read_text(encoding="utf-8").lower())

        empty_sdk = self.dir / "empty-sdk"
        empty_sdk.mkdir()
        self.reset_logs()
        with mock.patch.dict(os.environ, {"ANDROID_HOME": str(empty_sdk)}):
            code = self.run_main(self.valid_args())
        self.assertEqual(code, 1)
        self.assertEqual(self.log_entries(), [])
        self.assertEqual(self.aapt_entries(), [])
        self.assert_no_mutations()
        self.assertIn("aapt", self.evidence.read_text(encoding="utf-8").lower())

    def test_guard_qemu_sdk_existing_package_retained_and_no_mutations(self) -> None:
        base_state = dict(self.state)
        cases = [
            ("qemu", {"qemu": "0"}, "ro.kernel.qemu"),
            ("sdk33", {"sdk": "33"}, "API level"),
            ("sdk36", {"sdk": "36"}, "API level"),
            ("existing_path", {"existing_path": True}, "already exists"),
            ("path_failure", {"path_failure": True}, "absence"),
            ("list_failure", {"list_failure": True}, "inventory"),
            ("list_empty", {"list_empty": True}, "inventory"),
            ("existing_list", {"existing_list": True}, "already exists"),
            ("existing_retained", {"existing_retained": True}, "retained"),
        ]
        for name, overrides, expected in cases:
            with self.subTest(name=name):
                self.state = dict(base_state)
                self.state.update(overrides)
                self.write_state()
                self.set_apk_marker()
                self.reset_logs()
                code = self.run_main(self.valid_args())
                self.assertEqual(code, 1)
                evidence_text = self.evidence.read_text(encoding="utf-8")
                self.assertNotIn(SERIAL, evidence_text)
                self.assertIn(expected.lower(), evidence_text.lower())
                self.assertTrue(self.aapt_entries())
                self.assert_all_calls_pinned()
                self.assert_no_destructive_calls()
                self.assert_no_mutations()
                calls = self.log_entries()
                self.assertFalse(any("install" == token for entry in calls for token in entry))
                self.assertFalse(any("uninstall" in entry for entry in calls))

    def test_rejects_installed_variant_with_forbidden_permissions(self) -> None:
        base_state = dict(self.state)
        cases = [
            ("internet", "android.permission.INTERNET"),
            ("read_calendar", "android.permission.READ_CALENDAR"),
            ("write_calendar", "android.permission.WRITE_CALENDAR"),
        ]
        for flag, permission in cases:
            with self.subTest(permission=permission):
                self.state = dict(base_state)
                self.state[flag] = True
                self.write_state()
                self.set_apk_marker()
                self.reset_logs()
                code = self.run_main(self.valid_args())
                self.assertEqual(code, 1)
                text = self.evidence.read_text(encoding="utf-8")
                self.assertIn(permission.lower(), text.lower())
                self.assertNotIn(SERIAL, text)
                self.assert_all_calls_pinned()
                self.assert_no_destructive_calls()
                self.assertTrue(any("install" in entry for entry in self.log_entries()))

    def test_acceptance_variant_and_workflow_guards_are_present(self) -> None:
        root = HERE.parent
        gradle = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('create("acceptance")', gradle)
        self.assertIn('applicationIdSuffix = ".acceptance"', gradle)
        self.assertIn('signingConfig = signingConfigs.getByName("debug")', gradle)
        self.assertIn("isDebuggable = true", gradle)
        self.assertIn(
            'sourceSets["acceptance"].manifest.srcFile("src/androidAcceptance/AndroidManifest.xml")',
            gradle,
        )
        self.assertIn("val androidAcceptance by creating", gradle)
        self.assertIn('kotlin.srcDir("src/androidAcceptance/kotlin")', gradle)
        manifest = (
            root / "app/src/androidAcceptance/AndroidManifest.xml"
        ).read_text(encoding="utf-8")
        for permission in (
            "android.permission.INTERNET",
            "android.permission.READ_CALENDAR",
            "android.permission.WRITE_CALENDAR",
        ):
            self.assertIn(
                f'<uses-permission android:name="{permission}" tools:node="remove" />',
                manifest,
            )
        self.assertIn("AcceptanceFixtureReceiver", manifest)
        self.assertIn('android:exported="true"', manifest)
        self.assertIn('android:permission="android.permission.DUMP"', manifest)
        self.assertIn("io.github.sudosz.azarakhsh.acceptance.FIXTURE", manifest)
        fixture_path = (
            root
            / "app/src/androidAcceptance/kotlin/io/github/sudosz/azarakhsh/AcceptanceFixture.kt"
        )
        self.assertTrue(fixture_path.is_file())
        self.assertFalse(
            (
                root
                / "app/src/androidMain/kotlin/io/github/sudosz/azarakhsh/AcceptanceFixture.kt"
            ).exists()
        )
        fixture = fixture_path.read_text(encoding="utf-8")
        # The real receiver and the fake driver must use the same timed-entry schema.
        for field in ("planned", "queued"):
            self.assertIn(f'{field}.put(JSONObject().put("at", alert.at))', fixture)
        for token in (
            'BuildConfig.BUILD_TYPE == "acceptance"',
            "BuildConfig.APPLICATION_ID == ACCEPTANCE_PACKAGE",
            "FLAG_DEBUGGABLE",
            '"cancel"',
            '"seed"',
            '"replace"',
            "save(",
            "watchReminders = false",
            "demo = false",
        ):
            self.assertIn(token, fixture)
        workflow = (root / ".github/workflows/acceptance.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn("workflow_dispatch:", workflow)
        self.assertNotIn("push:", workflow)
        self.assertNotIn("pull_request:", workflow)
        self.assertNotIn("secrets.", workflow)
        self.assertNotIn("environment:", workflow)
        self.assertIn("permissions:\n  contents: read", workflow)
        self.assertIn("runs-on: ubuntu-24.04", workflow)
        self.assertNotIn("self-hosted", workflow)
        self.assertIn(":app:assembleAcceptance", workflow)
        self.assertIn("api-level: ${{ inputs.api_level }}", workflow)
        self.assertIn("emulator-port: 5554", workflow)
        self.assertIn("android.permission.READ_CALENDAR", workflow)
        self.assertIn("android.permission.WRITE_CALENDAR", workflow)
        self.assertIn("'34'", workflow)
        self.assertIn("'35'", workflow)
        self.assertIn("path: acceptance-evidence.json", workflow)
        self.assertIn("if: always()", workflow)
        self.assertNotIn("script: |", workflow)
        self.assertNotIn("script: >", workflow)
        script_lines = [
            line.strip()
            for line in workflow.splitlines()
            if line.strip().startswith("script:")
        ]
        self.assertEqual(len(script_lines), 1)
        self.assertTrue(
            script_lines[0].startswith("script: python3 scripts/test_acceptance_reminders.py")
        )
        self.assertIn("--serial emulator-5554", script_lines[0])
        self.assertIn(
            "--apk app/build/outputs/apk/acceptance/app-acceptance.apk",
            script_lines[0],
        )
        self.assertIn("--evidence acceptance-evidence.json", script_lines[0])
        self.assertIn("--disposable-emulator", script_lines[0])
        self.assertNotIn("app-acceptance.apk\n", workflow.split("path:")[-1])

    def test_adb_error_sanitizes_serial_and_fixture_secrets_in_evidence(self) -> None:
        self.state["fail_getprop_serial"] = True
        self.write_state()
        code = self.run_main(self.valid_args())
        self.assertEqual(code, 1)
        text = self.evidence.read_text(encoding="utf-8")
        self.assertNotIn(SERIAL, text)
        self.assertNotIn(driver.FIXTURE_TOKEN, text)
        self.assertNotIn(driver.FIXTURE_BILL, text)
        self.assertIn("<emulator>", text)
        self.assert_all_calls_pinned()
        self.assert_no_destructive_calls()
        self.assert_no_mutations()

    def test_fixture_command_shape_and_parse_failures(self) -> None:
        args = driver.fixture_args("seed", "abc123", 25, 60)
        self.assertEqual(args[:4], ["shell", "am", "broadcast", "--include-stopped-packages"])
        self.assertIn("--include-stopped-packages", args)
        self.assertEqual(args[args.index("-a") + 1], driver.FIXTURE_ACTION)
        self.assertEqual(args[args.index("-n") + 1], driver.COMPONENT)
        self.assertEqual(args[args.index("--es") + 1 : args.index("--es") + 3], ["cmd", "seed"])
        self.assertEqual(
            args[args.index("--el") + 1 : args.index("--el") + 3],
            ["firstInSec", "25"],
        )
        self.assertIn("secondInSec", args)
        self.assertEqual(args[args.index("secondInSec") - 1 :], ["--el", "secondInSec", "60"])

        base = {
            "ok": True,
            "command": "status",
            "nonce": "n",
            "now": 1,
            "buildType": "acceptance",
            "providerConnectionEnabled": False,
            "package": PACKAGE,
            "sdk": 35,
            "notificationsEnabled": False,
            "canScheduleExactAlarms": False,
            "approximate": True,
            "notify": False,
            "demo": False,
            "watchReminders": False,
            "places": 0,
            "planned": [],
            "queued": [],
            "notifications": [],
        }
        self.assertEqual(driver.parse_status(json.dumps(base), "n", "status")["now"], 1)
        with self.assertRaises(driver.GateError):
            driver.parse_status(json.dumps(dict(base, providerConnectionEnabled=True)), "n", "status")
        with self.assertRaises(driver.GateError):
            driver.parse_status(
                json.dumps({k: v for k, v in base.items() if k != "providerConnectionEnabled"}),
                "n", "status",
            )
        with self.assertRaises(driver.GateError):
            driver.parse_status("{not json", "n", "status")
        with self.assertRaises(driver.GateError):
            driver.parse_status(json.dumps(base), "wrong", "status")
        failed = dict(base, ok=False, error="boom acceptance-synthetic-token")
        with self.assertRaises(driver.GateError) as raised:
            driver.parse_status(json.dumps(failed), "n", "status")
        self.assertNotIn(driver.FIXTURE_TOKEN, str(raised.exception))
        with self.assertRaises(driver.GateError):
            driver.parse_status(json.dumps(dict(base, package="other")), "n", "status")
        with self.assertRaises(driver.GateError):
            driver.parse_status(
                json.dumps(dict(base, notifications=[{"tag": "x"}])), "n", "status"
            )

    def test_pure_safety_parsers(self) -> None:
        self.assertTrue(driver.screen_is_off("mWakefulness=Asleep\nDisplay Power: state=OFF\n"))
        self.assertFalse(driver.screen_is_off("mWakefulness=Awake\nDisplay Power: state=ON\n"))
        self.assertTrue(
            driver.keyguard_is_showing("KeyguardServiceDelegate\n  showing=true\n", "")
        )
        self.assertFalse(
            driver.keyguard_is_showing("KeyguardServiceDelegate\n  showing=false\n", "")
        )
        self.assertTrue(
            driver.app_is_foreground(
                f"ResumedActivity: ActivityRecord{{u0 {PACKAGE}/MainActivity}}", ""
            )
        )
        self.assertFalse(
            driver.app_is_foreground(
                "ResumedActivity: ActivityRecord{u0 com.android.launcher/.Launcher}",
                "mCurrentFocus=Window{u0 com.android.launcher/.Launcher}",
            )
        )
        with self.assertRaises(driver.GateError):
            driver.app_is_foreground("", "")

    def test_fake_adb_full_flow_and_evidence_sanitization(self) -> None:
        gate = driver.AcceptanceGate(
            serial=SERIAL,
            apk=self.apk,
            evidence_path=self.evidence,
            commit="fake-commit",
            poll_seconds=0.001,
            disposable_opt_in=True,
        )
        with mock.patch("time.sleep", lambda _seconds: None):
            with mock.patch.dict(
                os.environ,
                {
                    "GITHUB_ACTIONS": "true",
                    "RUNNER_ENVIRONMENT": "github-hosted",
                },
            ):
                gate.run()
            gate.write_evidence()
        evidence_text = self.evidence.read_text(encoding="utf-8")
        evidence = json.loads(evidence_text)
        self.assertEqual(evidence["result"]["phone"], "passed")
        self.assertEqual(evidence["result"]["watch"], "unverified")
        self.assertEqual(evidence["result"]["overall"], "phone_passed_watch_unverified")
        self.assertEqual(evidence["watch"]["result"], "unverified")
        self.assertFalse(evidence["watch"]["tested"])
        self.assertTrue(evidence["preflight"]["disposableOptIn"])
        self.assertTrue(evidence["preflight"]["freshPackageAbsent"])
        self.assertTrue(evidence["preflight"]["retainedDataAbsent"])
        self.assertTrue(evidence["preflight"]["localApk"]["inspectedWithSdkAapt"])
        self.assertFalse(evidence["stages"]["install"]["calendarPermissions"])
        self.assertFalse(evidence["stages"]["install"]["providerConnectionEnabled"])
        self.assertEqual(
            self.aapt_entries(),
            [["dump", "badging", str(self.apk)]],
        )
        for stage in ("install", "denied", "granted", "backgroundEditCancel", "reboot"):
            self.assertEqual(evidence["stages"][stage]["result"], "passed", stage)
        self.assertFalse(evidence["stages"]["denied"]["delivery"]["received"])
        self.assertEqual(evidence["stages"]["granted"]["delivery"]["count"], 1)
        edit = evidence["stages"]["backgroundEditCancel"]
        self.assertTrue(edit["backgroundLockedBeforeEdit"]["screenOff"])
        self.assertTrue(edit["backgroundLockedBeforeEdit"]["keyguardShowing"])
        self.assertFalse(edit["backgroundLockedBeforeEdit"]["appForeground"])
        self.assertTrue(edit["delivery"]["cancelledSecondReminderNoAlert"])
        self.assertNotIn(SERIAL, evidence_text)
        self.assertNotIn(driver.FIXTURE_TOKEN, evidence_text)
        self.assertNotIn(driver.FIXTURE_BILL, evidence_text)
        self.assertFalse(evidence["serialRecorded"])

        entries = self.log_entries()
        self.assert_all_calls_pinned()
        self.assert_no_destructive_calls()
        install = [entry for entry in entries if "install" in entry]
        self.assertEqual(len(install), 1)
        self.assertNotIn("-g", install[0])
        broadcasts = [
            entry
            for entry in entries
            if "broadcast" in entry and driver.FIXTURE_ACTION in entry
        ]
        self.assertTrue(broadcasts)
        commands = []
        for entry in broadcasts:
            if "--es" in entry:
                index = entry.index("--es")
                if index + 2 < len(entry) and entry[index + 1] == "cmd":
                    commands.append(entry[index + 2])
        for expected in ("status", "seed", "cancel", "replace"):
            self.assertIn(expected, commands)
        self.assertTrue(any("pm" in entry and "grant" in entry for entry in entries))
        self.assertTrue(
            any("appops" in entry and "SCHEDULE_EXACT_ALARM" in entry for entry in entries)
        )
        self.assertTrue(any("reboot" in entry for entry in entries))
        self.assertTrue(
            any(
                entry[2:] == ["shell", "pm", "list", "packages", "-u"]
                for entry in entries
            )
        )
        first_mutation = self.mutation_entries()[0]
        mutation_index = entries.index(first_mutation)
        preflight_calls = entries[:mutation_index]
        self.assertTrue(
            any("ro.kernel.qemu" in entry for entry in preflight_calls)
        )
        self.assertTrue(
            any(entry[2:6] == ["shell", "pm", "list", "packages"] for entry in preflight_calls)
        )


if __name__ == "__main__":
    unittest.main()
