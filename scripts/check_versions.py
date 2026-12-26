#!/usr/bin/env python3
"""Verify the canonical release metadata and the versions in built artifacts."""

from __future__ import annotations

import argparse
import os
import plistlib
import re
import subprocess
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Versions:
    marketing: str
    build: int

    @classmethod
    def read(cls, path: Path) -> Versions:
        values: dict[str, str] = {}
        for line in path.read_text().splitlines():
            key, separator, value = line.partition("=")
            key = key.strip()
            if not separator or key in values:
                raise ValueError(f"Invalid or duplicate release metadata: {line!r}")
            values[key] = value.strip()
        if values.keys() != {"MARKETING_VERSION", "CURRENT_PROJECT_VERSION"}:
            raise ValueError("Version.xcconfig must declare both canonical version settings")
        marketing = values["MARKETING_VERSION"]
        build = values["CURRENT_PROJECT_VERSION"]
        number = r"(?:0|[1-9][0-9]*)"
        if not re.fullmatch(rf"{number}\.{number}\.{number}", marketing):
            raise ValueError("Marketing version must have three canonical numeric components")
        if any(int(component) > maximum for component, maximum in
               zip(marketing.split("."), (255, 255, 65535))):
            raise ValueError("Marketing version exceeds MSI limits")
        if not re.fullmatch(r"[1-9][0-9]*", build) or int(build) > 2_100_000_000:
            raise ValueError("Invalid Android version code")
        return cls(marketing, int(build))

    @property
    def mac_package(self) -> str:
        return f"1.0.{self.build}"

    def verify_tag(self, tag: str) -> None:
        require_equal(tag, f"v{self.marketing}", "release tag")


def require_equal(actual: str, expected: str, label: str) -> None:
    if actual != expected:
        raise ValueError(f"{label}: expected {expected!r}, got {actual!r}")


def run(*args: str, env: dict[str, str] | None = None) -> str:
    return subprocess.check_output(args, env=env, text=True).strip()


def verify_plist(path: Path, version: str, build: int) -> None:
    with path.open("rb") as file:
        values = plistlib.load(file)
    require_equal(values["CFBundleShortVersionString"], version, f"{path}: release")
    require_equal(values["CFBundleVersion"], str(build), f"{path}: build")


def verify_apple(root: Path, versions: Versions) -> None:
    phone = root / "apple/build/DerivedData/Build/Products/Debug-iphonesimulator/Azarakhsh.app"
    for app in (phone, phone / "Watch/AzarakhshWatch.app"):
        verify_plist(app / "Info.plist", versions.marketing, versions.build)


def verify_android(root: Path, versions: Versions, variant: str) -> None:
    sdk = Path(os.environ["ANDROID_HOME"])
    aapt = str(sdk / "build-tools/35.0.0/aapt")
    suffix = "-unsigned" if variant == "release" else ""
    for module in ("app", "wear"):
        apk = root / f"{module}/build/outputs/apk/{variant}/{module}-{variant}{suffix}.apk"
        badging = run(aapt, "dump", "badging", str(apk))
        package = next(line for line in badging.splitlines() if line.startswith("package:"))
        values = dict(re.findall(r"(\w+)='([^']*)'", package))
        require_equal(values["name"], "io.github.sudosz.azarakhsh", f"{module}: package")
        require_equal(values["versionName"], versions.marketing, f"{module}: release")
        require_equal(values["versionCode"], str(versions.build), f"{module}: build")


def expected_packages(directory: Path, os_name: str, versions: Versions) -> dict[str, Path]:
    suffix_patterns = {
        "Linux": {
            "deb": rf"azarakhsh_{re.escape(versions.marketing)}-1_(amd64|arm64)\.deb",
            "rpm": rf"azarakhsh-{re.escape(versions.marketing)}-1\.(x86_64|aarch64)\.rpm",
        },
        "Windows": {"msi": rf"Azarakhsh-{re.escape(versions.marketing)}\.msi"},
        "macOS": {"dmg": rf"Azarakhsh-{re.escape(versions.mac_package)}\.dmg"},
    }[os_name]
    packages = {}
    for extension, pattern in suffix_patterns.items():
        candidates = list(directory.glob(f"{extension}/*.{extension}"))
        if len(candidates) != 1 or not re.fullmatch(pattern, candidates[0].name):
            raise ValueError(f"{os_name}: expected exactly one current {extension} package "
                             f"matching {pattern!r}; found {candidates}")
        packages[extension] = candidates[0]
    return packages


def msi_version(path: Path) -> str:
    # Windows Installer automation opens the database read-only (mode 0).
    env = dict(os.environ, AZARAKHSH_MSI_PATH=str(path.resolve()))
    script = """
$ErrorActionPreference = 'Stop'
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $installer, @($env:AZARAKHSH_MSI_PATH, 0))
$query = 'SELECT `Value` FROM `Property` WHERE `Property` = ''ProductVersion'''
$view = $database.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $database, @($query))
$view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null) | Out-Null
$record = $view.GetType().InvokeMember('Fetch', 'InvokeMethod', $null, $view, $null)
$record.GetType().InvokeMember('StringData', 'GetProperty', $null, $record, @([int]1))
"""
    return run("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script, env=env)


def verify_desktop(root: Path, os_name: str, versions: Versions) -> None:
    directory = root / "app/build/compose/binaries/main-release"
    packages = expected_packages(directory, os_name, versions)
    if os_name == "Linux":
        deb = run("dpkg-deb", "-f", str(packages["deb"]), "Version")
        rpm = run("rpm", "-qp", "--queryformat", "%{VERSION}", str(packages["rpm"]))
        require_equal(deb, versions.marketing + "-1", "DEB version")
        require_equal(rpm, versions.marketing, "RPM version")
    elif os_name == "Windows":
        require_equal(msi_version(packages["msi"]), versions.marketing, "MSI ProductVersion")
    else:
        plist = directory / "app/Azarakhsh.app/Contents/Info.plist"
        verify_plist(plist, versions.mac_package, versions.build)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag")
    parser.add_argument("--android", choices=("debug", "release"))
    parser.add_argument("--apple", action="store_true")
    parser.add_argument("--desktop", choices=("Linux", "Windows", "macOS"))
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent
    versions = Versions.read(root / "apple/Version.xcconfig")
    if args.tag is not None:
        versions.verify_tag(args.tag)
    if args.android is not None:
        verify_android(root, versions, args.android)
    if args.apple:
        verify_apple(root, versions)
    if args.desktop is not None:
        verify_desktop(root, args.desktop, versions)
    print(f"Version checks passed: {versions.marketing}, build {versions.build}, "
          f"macOS package {versions.mac_package}")


if __name__ == "__main__":
    main()
