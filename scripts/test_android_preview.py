"""Exercise the offline APK on a clean CI emulator with notifications granted."""

import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.github.sudosz.azarakhsh.preview"
ACTIVITY = "io.github.sudosz.azarakhsh.MainActivity"


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=30)


def tap(label):
    deadline = time.monotonic() + 35
    while time.monotonic() < deadline:
        # Read the accessibility tree so the test is independent of screen density.
        result = adb("shell", "uiautomator", "dump", "/sdcard/preview.xml")
        if "dumped to" not in result:
            time.sleep(1)
            continue
        view = ET.fromstring(adb("exec-out", "cat", "/sdcard/preview.xml"))
        for node in view.iter("node"):
            if node.get("package") == PACKAGE and node.get("text") == label:
                left, top, right, bottom = map(
                    int, re.findall(r"\d+", node.get("bounds"))
                )
                adb(
                    "shell",
                    "input",
                    "tap",
                    str((left + right) // 2),
                    str((top + bottom) // 2),
                )
                return
        time.sleep(1)
    raise AssertionError(f"Could not find {label!r} in the preview")


def main():
    apk = "app/build/outputs/apk/preview/app-preview.apk"
    subprocess.run(["adb", "uninstall", PACKAGE], check=False, timeout=30)
    adb("install", "-g", apk)
    adb("shell", "wm", "size", "1080x2400")
    adb("shell", "wm", "density", "380")
    adb("shell", "svc", "wifi", "disable")
    adb("shell", "svc", "data", "disable")
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/{ACTIVITY}")
    tap("فارسی")
    tap("English")
    tap("Explore offline demo")
    tap("Reminders")
    # In the reminders view the toggle appears before the navigation bar.
    tap("Reminders")
    tap("Test in 1 minute")
    tap("Cancel test reminder")
    tap("Test in 1 minute")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    deadline = time.monotonic() + 140
    while time.monotonic() < deadline:
        notices = adb("shell", "cmd", "notification", "list")
        if any(
            PACKAGE in line and "azarakhsh.reminder" in line
            for line in notices.splitlines()
        ):
            print(
                "The scheduled preview notification arrived offline in the background."
            )
            return
        time.sleep(3)
    raise AssertionError("No scheduled offline reminder arrived")


if __name__ == "__main__":
    try:
        if not adb("get-serialno").strip().startswith("emulator-"):
            raise SystemExit("This check only runs on the CI emulator.")
        main()
    except Exception:
        Path("emulator.png").write_bytes(
            subprocess.check_output(["adb", "exec-out", "screencap", "-p"])
        )
        print(adb("logcat", "-d", "-b", "crash", "-t", "60"))
        raise
