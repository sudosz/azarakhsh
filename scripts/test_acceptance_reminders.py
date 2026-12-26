#!/usr/bin/env python3
"""Exercise reminder delivery in the isolated `.acceptance` variant on a disposable AVD.

The `.acceptance` APK is a debug-signed, non-production build without INTERNET access. Its
exported fixture receiver is disabled in every other build type and seeds only a synthetic,
non-demo household through the normal save/schedule path. This driver refuses to run unless it
is given an explicit `emulator-N` serial, the target reports `ro.kernel.qemu=1` and API 34/35,
and the acceptance package is not already installed. It never uninstalls or force-stops anything
and never touches a physical device. Watch delivery is not tested here and never reported as
passed.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import secrets
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

PACKAGE = "io.github.sudosz.azarakhsh.acceptance"
ACTIVITY = "io.github.sudosz.azarakhsh.MainActivity"
RECEIVER = "io.github.sudosz.azarakhsh.AcceptanceFixtureReceiver"
COMPONENT = f"{PACKAGE}/{RECEIVER}"
FIXTURE_ACTION = "io.github.sudosz.azarakhsh.acceptance.FIXTURE"
STATUS_FILE = "files/acceptance-status.json"
REMINDER_TAG = "azarakhsh.reminder"
REMINDER_CHANNEL = "outage_reminders"
HOME_LABEL = "Acceptance Home"

EMULATOR_SERIAL = re.compile(r"^emulator-[0-9]+$")
ALLOWED_SDKS = {"34", "35"}
FORBIDDEN_PERMISSIONS = (
    "android.permission.INTERNET",
    "android.permission.READ_CALENDAR",
    "android.permission.WRITE_CALENDAR",
)
FIXTURE_TOKEN = "acceptance-synthetic-token"
FIXTURE_BILL = "0000000000000"

APPROXIMATE_TEXT = "Alert times are approximate."
ENABLE_TEXT = "Enable notifications"
TEST_TEXT = "Send test notification"
HEADING_TEXT = f"{HOME_LABEL} reminders"

# Schedule leads are measured on the device clock by the fixture receiver.
DENIED_LEAD_SECONDS = 25
GRANTED_LEAD_SECONDS = 20
EDIT_FIRST_LEAD_SECONDS = 30
EDIT_SECOND_LEAD_SECONDS = 60
EDIT_REPLACEMENT_LEAD_SECONDS = 35
REBOOT_LEAD_SECONDS = 180
MAX_EXACT_LATE_MS = 45_000
DENIED_WAIT_MARGIN_MS = 15_000
CANCEL_OBSERVE_MARGIN_MS = 15_000
POLL_SECONDS = 1.5


class GateError(RuntimeError):
    """A failed acceptance assertion or unsafe precondition."""


class AdbError(GateError):
    """An adb invocation failed or timed out."""


def sanitize(value: Any, serial: str | None = None) -> str:
    text = str(value)
    if serial:
        text = text.replace(serial, "<emulator>")
    text = re.sub(r"emulator-[0-9]+", "<emulator>", text)
    text = text.replace(FIXTURE_TOKEN, "<synthetic-token>")
    text = text.replace(FIXTURE_BILL, "<synthetic-bill>")
    return text[:600]


def find_aapt(explicit: str | None = None) -> str:
    if explicit:
        candidate = Path(explicit)
        if not candidate.is_file():
            raise GateError(f"Configured SDK aapt was not found at {candidate}.")
        return str(candidate)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise GateError("Android SDK not found; set ANDROID_HOME or pass --aapt.")
    build_tools = Path(sdk) / "build-tools"
    if not build_tools.is_dir():
        raise GateError("Android SDK build-tools with aapt were not found.")
    directories = [path for path in build_tools.iterdir() if path.is_dir()]

    def version_key(path: Path) -> list[int]:
        return [int(part) for part in re.findall(r"[0-9]+", path.name)]

    names = sorted(
        (path.name for path in directories),
        key=lambda n: version_key(Path(n)),
        reverse=True,
    )
    if "35.0.0" in names:
        names.remove("35.0.0")
        names.insert(0, "35.0.0")
    for name in names:
        candidate = build_tools / name / "aapt"
        if candidate.is_file():
            return str(candidate)
    raise GateError("Android SDK aapt was not found in build-tools.")


def forbidden_permissions_in_text(text: str) -> list[str]:
    found: set[str] = set()
    for line in text.splitlines():
        value = line.strip().split(":", 1)[0].strip()
        if value in FORBIDDEN_PERMISSIONS:
            found.add(value)
    return [permission for permission in FORBIDDEN_PERMISSIONS if permission in found]


def verify_local_apk(apk: Path, aapt_bin: str) -> dict[str, Any]:
    if not apk.is_file():
        raise GateError(f"Acceptance APK was not found at {apk}.")
    try:
        completed = subprocess.run(
            [aapt_bin, "dump", "badging", str(apk)],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=30,
            check=False,
        )
    except subprocess.TimeoutExpired as exc:
        raise GateError("SDK aapt timed out while inspecting the local acceptance APK.") from exc
    except OSError as exc:
        raise GateError(sanitize(f"Could not start SDK aapt: {exc}")) from exc
    if completed.returncode != 0:
        detail = completed.stderr.decode("utf-8", "replace").strip()
        raise GateError(
            sanitize(
                f"SDK aapt could not inspect the local APK"
                f"{': ' + detail[:300] if detail else '.'}"
            )
        )
    output = completed.stdout.decode("utf-8", "replace")
    package_line = next(
        (line for line in output.splitlines() if line.startswith("package:")), ""
    )
    package_match = re.search(r"name='([^']+)'", package_line)
    if package_match is None or package_match.group(1) != PACKAGE:
        raise GateError(
            f"Local APK package identity is not the isolated acceptance variant {PACKAGE}."
        )
    version_match = re.search(r"versionName='([^']+)'", package_line)
    if version_match is None or not version_match.group(1).endswith("-acceptance"):
        raise GateError("Local APK does not carry the acceptance versionName suffix.")
    if not any(
        line.strip() == "application-debuggable" for line in output.splitlines()
    ):
        raise GateError("Local APK is not debuggable.")
    permissions = set(
        re.findall(r"(?m)^\s*uses-permission[^:]*:\s*name='([^']+)'", output)
    )
    forbidden = [p for p in FORBIDDEN_PERMISSIONS if p in permissions]
    if forbidden:
        raise GateError(
            "Local APK requests forbidden permissions: " + ", ".join(forbidden)
        )
    return {
        "package": PACKAGE,
        "versionName": version_match.group(1),
        "debuggable": True,
        "forbiddenPermissions": [],
        "inspectedWithSdkAapt": True,
    }


class Adb:
    """Small adb wrapper that pins every invocation to one explicit emulator serial."""

    def __init__(self, serial: str, adb_bin: str = "adb") -> None:
        if not serial or not EMULATOR_SERIAL.fullmatch(serial):
            raise GateError(
                "An explicit disposable emulator serial (emulator-N) is required; "
                "physical devices and implicit adb selection are refused."
            )
        self.serial = serial
        self.adb_bin = adb_bin

    def run_raw(
        self, *args: str, timeout: int = 60
    ) -> tuple[int, str, str]:
        command = [self.adb_bin, "-s", self.serial, *args]
        try:
            completed = subprocess.run(
                command,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                timeout=timeout,
                check=False,
            )
        except subprocess.TimeoutExpired as exc:
            raise AdbError(
                sanitize(f"adb {' '.join(args[:3])} timed out after {timeout}s", self.serial)
            ) from exc
        except OSError as exc:
            raise AdbError(
                sanitize(f"Could not start adb: {exc}", self.serial)
            ) from exc
        stdout = completed.stdout.decode("utf-8", "replace")
        stderr = completed.stderr.decode("utf-8", "replace")
        return completed.returncode, stdout, stderr

    def run(self, *args: str, timeout: int = 60) -> str:
        code, stdout, stderr = self.run_raw(*args, timeout=timeout)
        if code != 0:
            detail = stderr.strip() or stdout.strip() or "no output"
            raise AdbError(
                sanitize(
                    f"adb {' '.join(args[:3])} exited {code}: {detail}",
                    self.serial,
                )
            )
        return stdout

    def shell(self, *args: str, timeout: int = 60) -> str:
        return self.run("shell", *args, timeout=timeout)


def fixture_args(
    command: str,
    nonce: str,
    first_in_sec: int | None = None,
    second_in_sec: int | None = None,
) -> list[str]:
    args = [
        "shell",
        "am",
        "broadcast",
        "--include-stopped-packages",
        "-a",
        FIXTURE_ACTION,
        "-n",
        COMPONENT,
        "--es",
        "cmd",
        command,
        "--es",
        "nonce",
        nonce,
    ]
    if first_in_sec is not None:
        args += ["--el", "firstInSec", str(first_in_sec)]
    if second_in_sec is not None:
        args += ["--el", "secondInSec", str(second_in_sec)]
    return args


def parse_status(raw: str, expected_nonce: str, command: str) -> dict[str, Any]:
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise GateError(f"Fixture returned invalid JSON: {exc.msg}") from exc
    if not isinstance(data, dict):
        raise GateError("Fixture status was not a JSON object.")
    if data.get("nonce") != expected_nonce:
        raise GateError("Fixture status nonce mismatch; the receiver did not answer this call.")
    if data.get("ok") is not True:
        error = data.get("error", "unknown fixture error")
        raise GateError(f"Fixture command failed: {sanitize(error)}")
    if data.get("command") != command:
        raise GateError("Fixture status command mismatch.")
    if data.get("package") != PACKAGE or data.get("buildType") != "acceptance":
        raise GateError("Fixture answered from an unexpected package or build type.")
    integer_fields = ("now",)
    boolean_fields = (
        "notificationsEnabled",
        "canScheduleExactAlarms",
        "approximate",
        "notify",
        "demo",
        "watchReminders",
    )
    for key in integer_fields:
        value = data.get(key)
        if isinstance(value, bool) or not isinstance(value, int):
            raise GateError(f"Fixture status field {key} is not an integer.")
    for key in boolean_fields:
        if not isinstance(data.get(key), bool):
            raise GateError(f"Fixture status field {key} is not a boolean.")
    for key in ("planned", "queued"):
        items = data.get(key)
        if not isinstance(items, list):
            raise GateError(f"Fixture status field {key} is not a list.")
        for item in items:
            if (
                not isinstance(item, dict)
                or isinstance(item.get("at"), bool)
                or not isinstance(item.get("at"), int)
            ):
                raise GateError(f"Fixture status field {key} has an invalid entry.")
    notifications = data.get("notifications")
    if not isinstance(notifications, list):
        raise GateError("Fixture status notifications is not a list.")
    for item in notifications:
        if not isinstance(item, dict):
            raise GateError("Fixture status notification entry is invalid.")
        for key in ("tag", "channel", "title", "text"):
            if not isinstance(item.get(key), str):
                raise GateError(f"Fixture notification field {key} is invalid.")
        for key in ("id", "postTime"):
            if isinstance(item.get(key), bool) or not isinstance(item.get(key), int):
                raise GateError(f"Fixture notification field {key} is invalid.")
    return data


def notification_view(item: dict[str, Any]) -> dict[str, Any]:
    return {
        "tag": item["tag"],
        "id": item["id"],
        "channel": item["channel"],
        "postTime": item["postTime"],
        "title": sanitize(item["title"])[:160],
        "text": sanitize(item["text"])[:240],
    }


def permission_snapshot(status: dict[str, Any]) -> dict[str, bool]:
    return {
        "notificationsEnabled": status["notificationsEnabled"],
        "canScheduleExactAlarms": status["canScheduleExactAlarms"],
        "approximate": status["approximate"],
    }


def ui_texts(nodes: list[ET.Element]) -> set[str]:
    texts: set[str] = set()
    for node in nodes:
        for key in ("text", "content-desc"):
            value = (node.get(key) or "").strip()
            if value:
                texts.add(value)
    return texts


def has_ui_text(nodes: list[ET.Element], label: str) -> bool:
    return label in ui_texts(nodes)


def screen_is_off(power: str, policy: str = "", window: str = "") -> bool:
    display = re.search(r"Display Power:\s*state=(\w+)", power)
    wake = re.search(r"mWakefulness=(\w+)", power)
    if display is not None and display.group(1) != "OFF":
        return False
    if wake is not None:
        return wake.group(1) in {"Asleep", "Dozing"}
    if display is not None:
        return True
    if re.search(r"mScreenOnFully=false|mInteractive=false", policy + "\n" + window):
        return True
    return False


def keyguard_is_showing(policy: str, window: str) -> bool:
    if re.search(r"(?m)^\s*showing=true\s*$", policy):
        return True
    markers = (
        "mShowingLockscreen=true",
        "mDreamingLockscreen=true",
        "KeyguardShowing=true",
        "mKeyguardShowing=true",
        "keyguardShowing=true",
    )
    return any(marker in policy or marker in window for marker in markers)


def app_is_foreground(activities: str, window: str) -> bool:
    resumed = [
        line
        for line in activities.splitlines()
        if "ResumedActivity" in line
        or "mResumedActivity" in line
        or "topResumedActivity" in line
    ]
    focus = [
        line
        for line in window.splitlines()
        if "mCurrentFocus" in line or "mFocusedApp" in line
    ]
    lines = resumed + focus
    if not lines:
        raise GateError("Could not determine the foreground activity.")
    return PACKAGE in "\n".join(lines)


class AcceptanceGate:
    def __init__(
        self,
        serial: str,
        apk: Path,
        evidence_path: Path,
        commit: str = "unknown",
        adb_bin: str = "adb",
        poll_seconds: float = POLL_SECONDS,
        aapt_bin: str | None = None,
        disposable_opt_in: bool = False,
    ) -> None:
        self.serial = serial
        self.adb = Adb(serial, adb_bin)
        self.apk = apk
        self.evidence_path = evidence_path
        self.poll_seconds = poll_seconds
        self.aapt_bin = aapt_bin
        self.disposable_opt_in = disposable_opt_in
        self.current_stage = "init"
        self.last_status: dict[str, Any] | None = None
        self.screen_size: tuple[int, int] | None = None
        self.installed_acceptance = False
        self.local_apk: dict[str, Any] | None = None
        self.evidence: dict[str, Any] = {
            "gate": "connected_reminder_acceptance",
            "commit": commit,
            "variant": {
                "applicationId": PACKAGE,
                "buildType": "acceptance",
                "signing": "debug",
                "internetPermission": False,
                "calendarPermissions": False,
                "fixture": "synthetic non-demo household through real save/schedule path",
            },
            "serialRecorded": False,
            "device": {},
            "permissionTransitions": [],
            "stages": {},
            "watch": {
                "tested": False,
                "result": "unverified",
                "reason": "No paired Wear OS watch is attached to this disposable phone AVD.",
            },
            "result": {
                "phone": "failed",
                "watch": "unverified",
                "overall": "phone_failed_watch_unverified",
            },
        }
        if self.apk.is_file():
            self.evidence["apkSha256"] = hashlib.sha256(self.apk.read_bytes()).hexdigest()

    def fixture(
        self,
        command: str,
        *,
        first_in_sec: int | None = None,
        second_in_sec: int | None = None,
        nonce: str | None = None,
    ) -> dict[str, Any]:
        token = nonce or secrets.token_hex(8)
        output = self.adb.run(
            *fixture_args(command, token, first_in_sec, second_in_sec),
            timeout=30,
        )
        if "Broadcast completed" not in output:
            raise GateError(f"Fixture broadcast did not complete for {command}.")
        raw = self.adb.shell("run-as", PACKAGE, "cat", STATUS_FILE, timeout=30).strip()
        status = parse_status(raw, token, command)
        self.last_status = status
        return status

    def _record_permissions(self, step: str, status: dict[str, Any]) -> None:
        self.evidence["permissionTransitions"].append(
            {"step": step, **permission_snapshot(status)}
        )

    def _wait_boot_completed(self, timeout: int = 60) -> str:
        deadline = time.monotonic() + timeout
        while True:
            try:
                boot = self.adb.shell("getprop", "sys.boot_completed", timeout=15).strip()
            except AdbError:
                boot = ""
            if boot == "1":
                return boot
            if time.monotonic() >= deadline:
                raise GateError("Emulator has not finished booting.")
            time.sleep(self.poll_seconds)

    def _assert_fresh_package(self) -> None:
        path_code, path_out, path_err = self.adb.run_raw(
            "shell", "pm", "path", PACKAGE, timeout=30
        )
        if any(
            line.strip().startswith("package:") for line in path_out.splitlines()
        ):
            raise GateError(
                "Acceptance package already exists; refusing to modify an existing install."
            )
        if path_code != 0 and "not found" not in (path_out + path_err).lower():
            raise GateError("Could not verify absence of an existing acceptance package.")
        list_code, list_out, list_err = self.adb.run_raw(
            "shell", "pm", "list", "packages", PACKAGE, timeout=30
        )
        if list_code != 0:
            raise GateError(
                sanitize(
                    f"Could not check installed packages: "
                    f"{list_err.strip() or list_out.strip()}"
                )
            )
        if any(
            line.strip() == f"package:{PACKAGE}" for line in list_out.splitlines()
        ):
            raise GateError(
                "Acceptance package already exists; refusing to modify an existing install."
            )
        retained_code, retained_out, retained_err = self.adb.run_raw(
            "shell", "pm", "list", "packages", "-u", PACKAGE, timeout=30
        )
        if retained_code != 0:
            raise GateError(
                sanitize(
                    f"Could not check retained package data: "
                    f"{retained_err.strip() or retained_out.strip()}"
                )
            )
        if any(
            line.strip() == f"package:{PACKAGE}"
            for line in retained_out.splitlines()
        ):
            raise GateError(
                "Acceptance package has retained data; refusing to modify an existing install."
            )

    def preflight(self) -> None:
        self.current_stage = "preflight"
        if not self.disposable_opt_in:
            raise GateError(
                "Refusing to run without explicit disposable-emulator opt-in "
                "(--disposable-emulator)."
            )
        if os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get(
            "RUNNER_ENVIRONMENT"
        ) != "github-hosted":
            raise GateError(
                "Refusing CI run: only a GitHub-hosted disposable runner is allowed."
            )
        if not self.apk.is_file():
            raise GateError(f"Acceptance APK was not found at {self.apk}.")
        self.local_apk = verify_local_apk(self.apk, find_aapt(self.aapt_bin))
        qemu = self.adb.shell("getprop", "ro.kernel.qemu").strip()
        if qemu != "1":
            raise GateError("Refusing to run: target does not report ro.kernel.qemu=1.")
        sdk_text = self.adb.shell("getprop", "ro.build.version.sdk").strip()
        if sdk_text not in ALLOWED_SDKS:
            raise GateError(
                f"Refusing API level {sdk_text!r}; only disposable API 34 or 35 AVDs are allowed."
            )
        release = self.adb.shell("getprop", "ro.build.version.release").strip()
        self._wait_boot_completed()
        self._assert_fresh_package()
        # Best-effort disposable-AVD setup. Only reached after the local APK and fresh-device
        # guards pass, so invalid inputs cannot mutate the device.
        self.adb.run_raw(
            "shell",
            "settings",
            "put",
            "global",
            "stay_on_while_plugged_in",
            "0",
            timeout=30,
        )
        self.adb.run_raw(
            "shell",
            "locksettings",
            "set-disabled",
            "false",
            timeout=30,
        )
        self.evidence["device"] = {
            "type": "emulator",
            "qemu": True,
            "apiLevel": int(sdk_text),
            "androidRelease": release,
        }
        self.evidence["preflight"] = {
            "result": "passed",
            "disposableOptIn": True,
            "localApk": self.local_apk,
            "freshPackageAbsent": True,
            "retainedDataAbsent": True,
            "serialRecorded": False,
        }

    def install(self) -> dict[str, Any]:
        self.current_stage = "install"
        output = self.adb.run("install", str(self.apk), timeout=180)
        if "Success" not in output:
            raise GateError("APK installation did not report success.")
        path_code, path_out, _ = self.adb.run_raw(
            "shell", "pm", "path", PACKAGE, timeout=30
        )
        if path_code != 0 or not any(
            line.strip().startswith("package:") for line in path_out.splitlines()
        ):
            raise GateError("Installed acceptance package could not be verified.")
        self.installed_acceptance = True
        dumpsys_code, dumpsys, _ = self.adb.run_raw(
            "shell", "dumpsys", "package", PACKAGE, timeout=60
        )
        if dumpsys_code != 0:
            raise GateError("Could not read the installed package's permissions.")
        forbidden = forbidden_permissions_in_text(dumpsys)
        if forbidden:
            raise GateError(
                "Installed acceptance package unexpectedly requests "
                + ", ".join(forbidden)
                + "."
            )
        if "DEBUGGABLE" not in dumpsys:
            raise GateError("Installed acceptance package is not debuggable.")
        status = self.fixture("status")
        if status["demo"] or status["watchReminders"]:
            raise GateError("Fresh acceptance state is not empty.")
        if status["notificationsEnabled"]:
            raise GateError("Fresh install unexpectedly has notification permission.")
        if status["canScheduleExactAlarms"] or not status["approximate"]:
            raise GateError("Fresh install unexpectedly has exact alarm access.")
        self._record_permissions("fresh_install", status)
        self.evidence["stages"]["install"] = {
            "result": "passed",
            "freshInstall": True,
            "existingPackageTouched": False,
            "internetPermission": False,
            "calendarPermissions": False,
            "debuggable": True,
            "installGrantedRuntimePermissions": False,
            "permissions": permission_snapshot(status),
        }
        return status

    def _ui_nodes(self) -> list[ET.Element] | None:
        try:
            output = self.adb.shell(
                "uiautomator", "dump", "/sdcard/acceptance-ui.xml", timeout=30
            )
        except AdbError:
            return None
        if "dumped to" not in output:
            return None
        try:
            xml = self.adb.run(
                "exec-out", "cat", "/sdcard/acceptance-ui.xml", timeout=30
            )
            root = ET.fromstring(xml)
        except (AdbError, ET.ParseError):
            return None
        return [node for node in root.iter("node") if node.get("package") == PACKAGE]

    def _screen_dimensions(self) -> tuple[int, int]:
        if self.screen_size is not None:
            return self.screen_size
        try:
            output = self.adb.shell("wm", "size", timeout=30)
            found = re.search(r"(\d+)x(\d+)", output)
            if found:
                self.screen_size = (int(found.group(1)), int(found.group(2)))
                return self.screen_size
        except AdbError:
            pass
        self.screen_size = (1080, 2400)
        return self.screen_size

    def _swipe_up(self) -> None:
        width, height = self._screen_dimensions()
        self.adb.shell(
            "input",
            "swipe",
            str(width // 2),
            str(int(height * 0.72)),
            str(width // 2),
            str(int(height * 0.32)),
            "300",
            timeout=30,
        )
        time.sleep(0.5)

    def _swipe_down(self) -> None:
        width, height = self._screen_dimensions()
        self.adb.shell(
            "input",
            "swipe",
            str(width // 2),
            str(int(height * 0.42)),
            str(width // 2),
            str(int(height * 0.78)),
            "300",
            timeout=30,
        )
        time.sleep(0.5)

    def _tap_node(self, node: ET.Element) -> None:
        bounds = [int(value) for value in re.findall(r"\d+", node.get("bounds") or "")]
        if len(bounds) != 4:
            raise GateError("Could not read UI node bounds.")
        left, top, right, bottom = bounds
        self.adb.shell(
            "input",
            "tap",
            str((left + right) // 2),
            str((top + bottom) // 2),
            timeout=30,
        )

    def _start_activity(self) -> None:
        output = self.adb.shell(
            "am",
            "start",
            "-W",
            "-n",
            f"{PACKAGE}/{ACTIVITY}",
            timeout=30,
        )
        if "Error:" in output or "Exception" in output:
            raise GateError(sanitize(f"Could not launch acceptance activity: {output.strip()}"))

    @staticmethod
    def _is_reminders_screen(nodes: list[ET.Element]) -> bool:
        texts = ui_texts(nodes)
        if any(
            marker in texts
            for marker in (
                HEADING_TEXT,
                APPROXIMATE_TEXT,
                ENABLE_TEXT,
                TEST_TEXT,
                "Reminders are off.",
                "Notifications are off.",
            )
        ):
            return True
        return False

    def _open_reminders(self) -> list[ET.Element]:
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            nodes = self._ui_nodes()
            if nodes is None:
                time.sleep(1)
                continue
            if has_ui_text(nodes, HEADING_TEXT):
                return nodes
            if self._is_reminders_screen(nodes):
                # The tab keeps its scroll position across resume; return to the header so
                # the permission/approximation controls are in the accessibility tree.
                for _ in range(4):
                    self._swipe_down()
                    nodes = self._ui_nodes()
                    if nodes is not None and has_ui_text(nodes, HEADING_TEXT):
                        return nodes
                if nodes is not None and self._is_reminders_screen(nodes):
                    return nodes
            candidates = [
                node
                for node in nodes
                if (node.get("text") or "") == "Reminders"
                or (node.get("content-desc") or "") == "Reminders"
            ]
            if candidates:
                def bottom_of(node: ET.Element) -> int:
                    bounds = [
                        int(value) for value in re.findall(r"\d+", node.get("bounds") or "")
                    ]
                    return bounds[1] if len(bounds) == 4 else 0

                self._tap_node(max(candidates, key=bottom_of))
            time.sleep(1)
        raise GateError("Could not reach the Reminders screen in the acceptance variant.")

    def _find_ui_text_scrolling(
        self, label: str, max_swipes: int = 3
    ) -> list[ET.Element]:
        nodes = self._ui_nodes()
        if nodes is None:
            raise GateError("Could not read the acceptance UI hierarchy.")
        for _ in range(max_swipes):
            if has_ui_text(nodes, label):
                return nodes
            self._swipe_up()
            nodes = self._ui_nodes()
            if nodes is None:
                raise GateError("Could not read the acceptance UI hierarchy.")
        if has_ui_text(nodes, label):
            return nodes
        raise GateError(f"Expected UI text not found: {label!r}")

    def _power_and_keyguard(self) -> tuple[bool, bool]:
        power = self.adb.shell("dumpsys", "power", timeout=30)
        policy = self.adb.shell("dumpsys", "window", "policy", timeout=30)
        window = self.adb.shell("dumpsys", "window", timeout=30)
        return (
            screen_is_off(power, policy, window),
            keyguard_is_showing(policy, window),
        )

    def _foreground_check(self) -> bool:
        activities = self.adb.shell("dumpsys", "activity", "activities", timeout=30)
        window = self.adb.shell("dumpsys", "window", timeout=30)
        return app_is_foreground(activities, window)

    def _assert_background_locked(self, label: str) -> dict[str, bool]:
        off, keyguard = self._power_and_keyguard()
        if not off:
            raise GateError(f"{label}: screen was not off.")
        if not keyguard:
            raise GateError(f"{label}: keyguard was not showing.")
        if self._foreground_check():
            raise GateError(f"{label}: acceptance app was still foreground.")
        return {
            "screenOff": True,
            "keyguardShowing": True,
            "appForeground": False,
        }

    def _wake_and_unlock(self) -> None:
        self.adb.shell("input", "keyevent", "KEYCODE_WAKEUP", timeout=30)
        time.sleep(0.5)
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            off, keyguard = self._power_and_keyguard()
            if not off and not keyguard:
                return
            if keyguard:
                self.adb.shell("wm", "dismiss-keyguard", timeout=30)
                time.sleep(0.5)
                off, keyguard = self._power_and_keyguard()
                if not off and not keyguard:
                    return
                self.adb.shell("input", "keyevent", "KEYCODE_MENU", timeout=30)
                time.sleep(0.5)
                off, keyguard = self._power_and_keyguard()
                if not off and not keyguard:
                    return
                width, height = self._screen_dimensions()
                self.adb.shell(
                    "input",
                    "swipe",
                    str(width // 2),
                    str(int(height * 0.78)),
                    str(width // 2),
                    str(int(height * 0.25)),
                    "250",
                    timeout=30,
                )
            time.sleep(0.5)
        raise GateError("Could not wake and unlock the disposable emulator screen.")

    def _background_and_lock(self) -> dict[str, bool]:
        self.adb.shell("input", "keyevent", "KEYCODE_HOME", timeout=30)
        time.sleep(0.8)
        self.adb.shell("input", "keyevent", "KEYCODE_SLEEP", timeout=30)
        deadline = time.monotonic() + 10
        last_error: Exception | None = None
        while time.monotonic() < deadline:
            try:
                snapshot = self._assert_background_locked("Backgrounded locked state")
                time.sleep(0.5)
                return {
                    **self._assert_background_locked("Stable backgrounded locked state"),
                    **snapshot,
                }
            except GateError as exc:
                last_error = exc
                time.sleep(0.5)
        raise GateError(
            sanitize(f"Could not verify backgrounded and locked state: {last_error}", self.serial)
        )

    def _device_epoch_ms(self) -> int:
        raw = self.adb.shell("date", "+%s", timeout=20).strip()
        if not re.fullmatch(r"[0-9]+", raw):
            raise GateError("Could not read the device clock.")
        return int(raw) * 1000

    def _wait_until_device_epoch(self, target_ms: int, label: str) -> None:
        initial = self._device_epoch_ms()
        host_deadline = (
            time.monotonic() + max(0, target_ms - initial) / 1000.0 + 60.0
        )
        while True:
            now = self._device_epoch_ms()
            if now >= target_ms:
                return
            if time.monotonic() > host_deadline:
                raise GateError(f"Timed out waiting for {label}.")
            time.sleep(min(2.0, max(0.2, (target_ms - now) / 1000.0)))

    @staticmethod
    def _single_queued(status: dict[str, Any], expected: int = 1) -> list[int]:
        times = [item["at"] for item in status["queued"]]
        if len(times) != expected:
            raise GateError(
                f"Fixture scheduled {len(times)} alerts instead of {expected}."
            )
        planned = [item["at"] for item in status["planned"]]
        if times != planned:
            raise GateError("Fixture planned and queued reminder times did not match.")
        return times

    def _assert_fixture_seed(
        self, status: dict[str, Any], expected_alerts: int
    ) -> list[int]:
        if status["demo"] or status["watchReminders"] or not status["notify"]:
            raise GateError("Fixture is not the expected synthetic non-demo household.")
        if status["places"] != 1:
            raise GateError("Fixture household is not isolated to one synthetic place.")
        return self._single_queued(status, expected_alerts)

    def _wait_without_notifications(self, target_ms: int, label: str) -> dict[str, Any]:
        status = self.fixture("status")
        host_deadline = (
            time.monotonic() + max(0, target_ms - status["now"]) / 1000.0 + 30.0
        )
        while True:
            if status["notifications"]:
                raise GateError(f"{label}: a notification appeared while none was expected.")
            if status["now"] >= target_ms:
                return status
            if time.monotonic() > host_deadline:
                raise GateError(f"Timed out waiting for {label}.")
            time.sleep(self.poll_seconds)
            status = self.fixture("status")

    def _assert_single_reminder(
        self,
        status: dict[str, Any],
        scheduled_at: int,
        max_late_ms: int,
        label: str,
    ) -> dict[str, Any]:
        notifications = status["notifications"]
        if len(notifications) != 1:
            raise GateError(
                f"{label}: expected exactly one active notification, found {len(notifications)}."
            )
        notification = notifications[0]
        if notification["tag"] != REMINDER_TAG:
            raise GateError(f"{label}: notification tag was unexpected.")
        if notification["channel"] != REMINDER_CHANNEL:
            raise GateError(
                f"{label}: notification channel was {notification['channel']!r}, "
                f"expected {REMINDER_CHANNEL!r}."
            )
        post_time = notification["postTime"]
        if post_time < scheduled_at:
            raise GateError(f"{label}: notification was posted before the scheduled time.")
        if post_time > scheduled_at + max_late_ms:
            raise GateError(
                f"{label}: notification was posted outside the {max_late_ms // 1000}s grace."
            )
        if HOME_LABEL not in notification["title"]:
            raise GateError(f"{label}: notification title did not identify the synthetic home.")
        if not notification["text"].strip():
            raise GateError(f"{label}: notification body was empty.")
        combined = notification["title"] + "\n" + notification["text"]
        if FIXTURE_TOKEN in combined or FIXTURE_BILL in combined:
            raise GateError(f"{label}: notification exposed synthetic fixture credentials.")
        return notification

    def _wait_for_single_notification(
        self,
        scheduled_at: int,
        label: str,
        *,
        initial: dict[str, Any] | None = None,
    ) -> tuple[dict[str, Any], dict[str, Any]]:
        status = initial if initial is not None else self.fixture("status")
        host_deadline = (
            time.monotonic()
            + max(0, scheduled_at + MAX_EXACT_LATE_MS - status["now"]) / 1000.0
            + 30.0
        )
        while True:
            if status["notifications"]:
                notification = self._assert_single_reminder(
                    status, scheduled_at, MAX_EXACT_LATE_MS, label
                )
                return status, notification
            if status["now"] > scheduled_at + MAX_EXACT_LATE_MS:
                raise GateError(
                    f"{label}: no notification arrived within "
                    f"{MAX_EXACT_LATE_MS // 1000}s of the scheduled time."
                )
            if time.monotonic() > host_deadline:
                raise GateError(f"{label}: timed out waiting for the reminder.")
            time.sleep(self.poll_seconds)
            status = self.fixture("status")

    def _confirm_single_stable(
        self,
        expected: dict[str, Any],
        scheduled_at: int,
        label: str,
    ) -> dict[str, Any]:
        time.sleep(2.0)
        status = self.fixture("status")
        current = self._assert_single_reminder(
            status, scheduled_at, MAX_EXACT_LATE_MS, label
        )
        if current["postTime"] != expected["postTime"] or current["id"] != expected["id"]:
            raise GateError(f"{label}: notification changed when it should have stayed single.")
        return status

    def stage_denied(self) -> None:
        self.current_stage = "denied"
        seed = self.fixture("seed", first_in_sec=DENIED_LEAD_SECONDS)
        scheduled = self._assert_fixture_seed(seed, 1)[0]
        if seed["notificationsEnabled"] or seed["canScheduleExactAlarms"]:
            raise GateError("Denied stage expected notification and exact access to be denied.")
        if not seed["approximate"]:
            raise GateError("Denied stage expected approximate-alarm reporting.")
        self._record_permissions("denied_seed", seed)
        self._wake_and_unlock()
        self._start_activity()
        nodes = self._open_reminders()
        initial_texts = ui_texts(nodes)
        if not has_ui_text(nodes, APPROXIMATE_TEXT):
            nodes = self._find_ui_text_scrolling(APPROXIMATE_TEXT)
            initial_texts |= ui_texts(nodes)
        if not has_ui_text(nodes, ENABLE_TEXT):
            nodes = self._find_ui_text_scrolling(ENABLE_TEXT)
            initial_texts |= ui_texts(nodes)
        if ENABLE_TEXT not in initial_texts or APPROXIMATE_TEXT not in initial_texts:
            raise GateError("Denied-state UI did not show honest permission/approximation text.")
        if TEST_TEXT in initial_texts:
            raise GateError("Denied-state UI incorrectly offered the enabled test action.")
        ui_evidence = {
            "headingVisible": HEADING_TEXT in initial_texts,
            "approximateVisible": APPROXIMATE_TEXT in initial_texts,
            "enableNotificationsVisible": ENABLE_TEXT in initial_texts,
            "sendTestNotificationVisible": TEST_TEXT in initial_texts,
        }
        locked = self._background_and_lock()
        status = self._wait_without_notifications(
            scheduled + DENIED_WAIT_MARGIN_MS,
            "denied reminder window",
        )
        self.evidence["stages"]["denied"] = {
            "result": "passed",
            "scheduledAt": scheduled,
            "permissions": permission_snapshot(seed),
            "ui": ui_evidence,
            "backgroundLocked": locked,
            "delivery": {
                "received": False,
                "notifications": [notification_view(n) for n in status["notifications"]],
                "observedAt": status["now"],
            },
            "queuedAfterWait": [item["at"] for item in status["queued"]],
        }
        # Clear any inexact fallback alarm before granting notification permission so it cannot
        # fire after the permission transition and contaminate the granted stage. This keeps the
        # seeded household state intact for the subsequent granted-state UI check.
        cleared = self.fixture("cancel")
        if cleared["queued"] or cleared["notifications"]:
            raise GateError("Could not clear denied-stage alarms before granting permission.")

    def stage_granted(self) -> None:
        self.current_stage = "granted"
        self.adb.shell(
            "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS", timeout=30
        )
        self.adb.shell(
            "cmd", "appops", "set", PACKAGE, "SCHEDULE_EXACT_ALARM", "allow", timeout=30
        )
        granted = self.fixture("status")
        if not granted["notificationsEnabled"]:
            raise GateError("Notification permission was not granted by the test setup.")
        if not granted["canScheduleExactAlarms"] or granted["approximate"]:
            raise GateError("Exact alarm access was not granted by the test setup.")
        self._record_permissions("after_grant", granted)
        self._wake_and_unlock()
        self._start_activity()
        nodes = self._open_reminders()
        initial_texts = ui_texts(nodes)
        if TEST_TEXT not in initial_texts:
            nodes = self._find_ui_text_scrolling(TEST_TEXT)
            initial_texts |= ui_texts(nodes)
        if TEST_TEXT not in initial_texts:
            raise GateError("Granted-state UI did not offer the test action.")
        if APPROXIMATE_TEXT in initial_texts or ENABLE_TEXT in initial_texts:
            raise GateError("Granted-state UI still showed denied permission fallback text.")
        ui_evidence = {
            "headingVisible": HEADING_TEXT in initial_texts,
            "approximateVisible": APPROXIMATE_TEXT in initial_texts,
            "enableNotificationsVisible": ENABLE_TEXT in initial_texts,
            "sendTestNotificationVisible": TEST_TEXT in initial_texts,
        }
        seed = self.fixture("seed", first_in_sec=GRANTED_LEAD_SECONDS)
        scheduled = self._assert_fixture_seed(seed, 1)[0]
        if seed["notifications"]:
            raise GateError("Notifications were not cleared before the granted delivery seed.")
        if not seed["notificationsEnabled"] or not seed["canScheduleExactAlarms"]:
            raise GateError("Granted permissions did not persist into the delivery seed.")
        locked = self._background_and_lock()
        status, notification = self._wait_for_single_notification(
            scheduled, "granted exact reminder"
        )
        status = self._confirm_single_stable(
            notification, scheduled, "granted exact reminder stability"
        )
        if status["queued"]:
            raise GateError("Granted reminder was still queued after delivery.")
        self.evidence["stages"]["granted"] = {
            "result": "passed",
            "scheduledAt": scheduled,
            "permissions": permission_snapshot(seed),
            "ui": ui_evidence,
            "backgroundLocked": locked,
            "delivery": {
                "received": True,
                "count": 1,
                "notification": notification_view(notification),
                "observedAt": status["now"],
                "latenessMs": notification["postTime"] - scheduled,
                "graceMs": MAX_EXACT_LATE_MS,
            },
        }

    def stage_edit_and_cancel(self) -> None:
        self.current_stage = "background_edit_cancel"
        cleared = self.fixture("cancel")
        if cleared["queued"] or cleared["notifications"]:
            raise GateError("Could not clear state before the background edit stage.")
        seed = self.fixture(
            "seed",
            first_in_sec=EDIT_FIRST_LEAD_SECONDS,
            second_in_sec=EDIT_SECOND_LEAD_SECONDS,
        )
        old_times = self._assert_fixture_seed(seed, 2)
        if seed["notifications"]:
            raise GateError("Notifications were not cleared before the background edit seed.")
        old_first, old_second = old_times
        if not seed["notificationsEnabled"] or not seed["canScheduleExactAlarms"]:
            raise GateError("Background edit stage lost granted permissions.")
        before = self._assert_background_locked("Before background edit")
        edit_started = time.monotonic()
        replacement = self.fixture(
            "replace",
            first_in_sec=EDIT_REPLACEMENT_LEAD_SECONDS,
        )
        new_times = self._assert_fixture_seed(replacement, 1)
        new_first = new_times[0]
        if not (old_first < new_first < old_second):
            raise GateError(
                "Background edit timing was ambiguous; replacement did not fall between the "
                "original and cancelled reminder times."
            )
        if replacement["notifications"]:
            raise GateError("A notification appeared immediately during the background edit.")
        after = self._assert_background_locked("After background edit")
        if time.monotonic() - edit_started > 15:
            raise GateError("Background edit took too long to establish the cancel observation window.")

        status = self.fixture("status")
        observed: dict[str, Any] | None = None
        early_notifications: list[dict[str, Any]] = []
        final_target = old_second + CANCEL_OBSERVE_MARGIN_MS
        host_deadline = (
            time.monotonic() + max(0, final_target - status["now"]) / 1000.0 + 90.0
        )
        while True:
            notifications = status["notifications"]
            for item in notifications:
                if item["postTime"] < new_first:
                    early_notifications.append(notification_view(item))
                    raise GateError(
                        "Background edit: a notification fired before the replacement time "
                        "(an old reminder was not cancelled or delivered early)."
                    )
            if len(notifications) > 1:
                raise GateError("Background edit: more than one notification was delivered.")
            if notifications:
                current = self._assert_single_reminder(
                    status, new_first, MAX_EXACT_LATE_MS, "background replacement"
                )
                if observed is None:
                    observed = current
                elif (
                    current["postTime"] != observed["postTime"]
                    or current["id"] != observed["id"]
                ):
                    raise GateError("Background edit: a different notification replaced the alert.")
            else:
                if status["now"] > new_first + MAX_EXACT_LATE_MS:
                    raise GateError(
                        "Background edit: the replacement reminder did not arrive in time."
                    )
            end_target = (
                final_target
                if observed is not None
                else max(final_target, new_first + MAX_EXACT_LATE_MS + 1_000)
            )
            if status["now"] >= end_target:
                if observed is None:
                    raise GateError("Background edit: no replacement notification was observed.")
                break
            if time.monotonic() > host_deadline:
                raise GateError("Background edit: timed out waiting for the observation window.")
            time.sleep(self.poll_seconds)
            status = self.fixture("status")

        final_locked = self._assert_background_locked("End of background edit stage")
        if len(status["notifications"]) != 1:
            raise GateError("Background edit: final notification count was not one.")
        if status["notifications"][0] != observed:
            raise GateError("Background edit: final notification did not match the observation.")
        if status["queued"]:
            raise GateError("Background edit: cancelled or delivered alarms remained queued.")
        self.evidence["stages"]["backgroundEditCancel"] = {
            "result": "passed",
            "seedScheduledAt": [old_first, old_second],
            "replacementScheduledAt": new_first,
            "backgroundLockedBeforeEdit": before,
            "backgroundLockedAfterEdit": after,
            "backgroundLockedAtEnd": final_locked,
            "editedWhileBackgroundLocked": True,
            "notForceStopped": True,
            "delivery": {
                "received": True,
                "count": 1,
                "notification": notification_view(observed),
                "observedAt": status["now"],
                "latenessMs": observed["postTime"] - new_first,
                "graceMs": MAX_EXACT_LATE_MS,
                "earlyNotifications": early_notifications,
                "cancelledSecondReminderNoAlert": True,
                "finalQueued": [item["at"] for item in status["queued"]],
            },
        }

    def _wait_for_reboot(self, timeout: int = 150) -> int:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                boot = self.adb.shell(
                    "getprop", "sys.boot_completed", timeout=10
                ).strip()
                path_code, path_out, _ = self.adb.run_raw(
                    "shell", "pm", "path", PACKAGE, timeout=10
                )
            except AdbError:
                boot = ""
                path_code, path_out = 1, ""
            if (
                boot == "1"
                and path_code == 0
                and any(
                    line.strip().startswith("package:") for line in path_out.splitlines()
                )
            ):
                return self._device_epoch_ms()
            time.sleep(2)
        raise GateError("Emulator did not finish rebooting with the acceptance package installed.")

    def stage_reboot(self) -> None:
        self.current_stage = "reboot"
        cleared = self.fixture("cancel")
        if cleared["queued"] or cleared["notifications"]:
            raise GateError("Could not clear state before the reboot stage.")
        seed = self.fixture("seed", first_in_sec=REBOOT_LEAD_SECONDS)
        scheduled = self._assert_fixture_seed(seed, 1)[0]
        if seed["notifications"]:
            raise GateError("Notifications were not cleared before the reboot seed.")
        if not seed["notificationsEnabled"] or not seed["canScheduleExactAlarms"]:
            raise GateError("Reboot stage lost granted permissions before restart.")
        pre_lock = self._assert_background_locked("Before reboot")
        self.adb.run("reboot", timeout=30)
        time.sleep(2)
        boot_ms = self._wait_for_reboot()
        if boot_ms >= scheduled - 30_000:
            raise GateError("Reboot finished too close to the scheduled reminder.")
        self._wait_until_device_epoch(scheduled + 5_000, "rebooted reminder time")
        if self._foreground_check():
            raise GateError("Acceptance activity was foreground after reboot.")
        first_status = self.fixture("status")
        if first_status["notifications"] and any(
            item["postTime"] < scheduled for item in first_status["notifications"]
        ):
            raise GateError("Reboot: notification appeared before the scheduled time.")
        status, notification = self._wait_for_single_notification(
            scheduled, "post-reboot reminder", initial=first_status
        )
        if not status["notificationsEnabled"]:
            raise GateError("Notification permission did not persist across reboot.")
        if not status["canScheduleExactAlarms"] or status["approximate"]:
            raise GateError("Exact alarm access did not persist across reboot.")
        self._record_permissions("after_reboot", status)
        status = self._confirm_single_stable(
            notification, scheduled, "post-reboot reminder stability"
        )
        if self._foreground_check():
            raise GateError("Acceptance activity was foreground while observing the reboot result.")
        if status["queued"]:
            raise GateError("Post-reboot reminder was still queued after delivery.")
        self.evidence["stages"]["reboot"] = {
            "result": "passed",
            "scheduledAt": scheduled,
            "bootCompletedAt": boot_ms,
            "bootCompletedBeforeSchedule": True,
            "backgroundLockedBeforeReboot": pre_lock,
            "activityForegroundAfterBoot": False,
            "permissionsPersisted": True,
            "permissions": permission_snapshot(status),
            "delivery": {
                "received": True,
                "count": 1,
                "notification": notification_view(notification),
                "observedAt": status["now"],
                "latenessMs": notification["postTime"] - scheduled,
                "graceMs": MAX_EXACT_LATE_MS,
            },
        }

    def run(self) -> None:
        self.preflight()
        self.install()
        self.stage_denied()
        self.stage_granted()
        self.stage_edit_and_cancel()
        self.stage_reboot()
        self.current_stage = "complete"
        self.evidence["result"] = {
            "phone": "passed",
            "watch": "unverified",
            "overall": "phone_passed_watch_unverified",
        }

    def _failure_evidence(self, error: Exception) -> None:
        self.evidence["failure"] = {
            "stage": self.current_stage,
            "error": sanitize(error, self.serial),
        }
        if self.last_status is not None:
            status = self.last_status
            self.evidence["failure"]["lastStatus"] = {
                "buildType": status.get("buildType"),
                "permissions": permission_snapshot(status),
                "state": {
                    "demo": status.get("demo"),
                    "notify": status.get("notify"),
                    "watchReminders": status.get("watchReminders"),
                    "places": status.get("places"),
                },
                "planned": [item["at"] for item in status.get("planned", [])],
                "queued": [item["at"] for item in status.get("queued", [])],
                "notifications": [
                    notification_view(item) for item in status.get("notifications", [])
                ],
            }
        if not getattr(self, "installed_acceptance", False):
            return
        try:
            crash = self.adb.run(
                "logcat", "-d", "-b", "crash", "-t", "30", timeout=20
            )
            lines = [
                sanitize(line, self.serial)[:300]
                for line in crash.splitlines()
                if PACKAGE in line or "AndroidRuntime" in line
            ]
            if lines:
                self.evidence["failure"]["crashTail"] = lines[-20:]
        except Exception:
            pass

    def write_evidence(self) -> None:
        self.evidence_path.parent.mkdir(parents=True, exist_ok=True)
        self.evidence_path.write_text(
            json.dumps(self.evidence, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
        )


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Run the disposable AVD reminder acceptance gate."
    )
    parser.add_argument(
        "--serial",
        required=True,
        help="Explicit disposable emulator serial (emulator-N).",
    )
    parser.add_argument(
        "--apk",
        default="app/build/outputs/apk/acceptance/app-acceptance.apk",
        help="Path to the acceptance-signed test APK.",
    )
    parser.add_argument(
        "--evidence",
        default="acceptance-evidence.json",
        help="Path for the sanitized JSON evidence file.",
    )
    parser.add_argument(
        "--commit",
        default=os.environ.get("GITHUB_SHA", "unknown"),
        help="Commit identifier recorded in evidence.",
    )
    parser.add_argument(
        "--aapt",
        default=None,
        help="Explicit SDK aapt path; defaults to build-tools under ANDROID_HOME.",
    )
    parser.add_argument(
        "--disposable-emulator",
        action="store_true",
        help="Required explicit opt-in confirming the target is a disposable emulator.",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    gate: AcceptanceGate | None = None
    try:
        gate = AcceptanceGate(
            serial=args.serial,
            apk=Path(args.apk),
            evidence_path=Path(args.evidence),
            commit=args.commit,
            aapt_bin=args.aapt,
            disposable_opt_in=args.disposable_emulator,
        )
        gate.run()
        gate.write_evidence()
        print("acceptance: phone=passed watch=unverified")
        return 0
    except Exception as exc:
        if gate is None:
            # The serial argument itself was rejected; still write sanitized failure evidence
            # without recording the rejected value.
            gate = AcceptanceGate.__new__(AcceptanceGate)
            gate.evidence = {
                "gate": "connected_reminder_acceptance",
                "commit": args.commit,
                "variant": {
                    "applicationId": PACKAGE,
                    "buildType": "acceptance",
                    "signing": "debug",
                    "internetPermission": False,
                    "calendarPermissions": False,
                },
                "serialRecorded": False,
                "device": {},
                "permissionTransitions": [],
                "stages": {},
                "watch": {
                    "tested": False,
                    "result": "unverified",
                    "reason": "No paired Wear OS watch is attached to this disposable phone AVD.",
                },
                "failure": {
                    "stage": "preflight",
                    "error": sanitize(exc),
                },
                "result": {
                    "phone": "failed",
                    "watch": "unverified",
                    "overall": "phone_failed_watch_unverified",
                },
            }
            gate.evidence_path = Path(args.evidence)
            gate.last_status = None
        else:
            gate._failure_evidence(exc)
        try:
            gate.write_evidence()
        except Exception:
            pass
        print(f"acceptance: failed: {sanitize(exc, getattr(args, 'serial', None))}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
