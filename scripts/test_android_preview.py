"""Exercise the offline APK on a clean CI emulator with notifications granted."""

import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.github.sudosz.azarakhsh.preview"
ACTIVITY = "io.github.sudosz.azarakhsh.MainActivity"
LANGUAGE_TITLES = ("زبان", "Language", "Dil")
LANGUAGE_LABELS = ("فارسی", "English", "Türkçe")


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=30)


def get_nodes():
    # Read the accessibility tree so the test is independent of screen density.
    result = adb("shell", "uiautomator", "dump", "/sdcard/preview.xml")
    if "dumped to" not in result:
        return None
    view = ET.fromstring(adb("exec-out", "cat", "/sdcard/preview.xml"))
    return [node for node in view.iter("node") if node.get("package") == PACKAGE]


def tap_node(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    adb(
        "shell",
        "input",
        "tap",
        str((left + right) // 2),
        str((top + bottom) // 2),
    )


def is_language_button(node):
    description = node.get("content-desc") or ""
    return any(title in description for title in LANGUAGE_TITLES)


def find_text_node(nodes, label):
    matches = [node for node in nodes if node.get("text") == label]
    for node in matches:
        if node.get("clickable") == "true":
            return node
    return matches[0] if matches else None


def find_language_button(nodes):
    described = [node for node in nodes if is_language_button(node)]
    for node in described:
        if node.get("clickable") == "true":
            return node
    if described:
        return described[0]
    matches = []
    for node in nodes:
        if node.get("clickable") != "true" or node.get("checkable") == "true":
            continue
        texts = [node.get("text") or ""]
        texts.extend(child.get("text") or "" for child in node.iter("node"))
        if any(text in LANGUAGE_LABELS for text in texts):
            matches.append(node)
    if matches:
        matches.sort(key=lambda node: int(re.findall(r"\d+", node.get("bounds"))[1]))
        return matches[0]
    return None


def select_english():
    deadline = time.monotonic() + 35
    while time.monotonic() < deadline:
        nodes = get_nodes()
        if nodes is None:
            time.sleep(1)
            continue
        if find_text_node(nodes, "Explore offline demo") is not None:
            return
        matches = [
            node
            for node in nodes
            if node.get("text") == "English" and not is_language_button(node)
        ]
        english = next(
            (node for node in matches if node.get("clickable") == "true"),
            matches[0] if matches else None,
        )
        if english is not None:
            tap_node(english)
        else:
            button = find_language_button(nodes)
            if button is not None:
                tap_node(button)
        time.sleep(1)
    raise AssertionError("Could not open the language menu and select English")


def tap(label):
    deadline = time.monotonic() + 35
    while time.monotonic() < deadline:
        nodes = get_nodes()
        if nodes is not None:
            node = find_text_node(nodes, label)
            if node is not None:
                tap_node(node)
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
    select_english()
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
