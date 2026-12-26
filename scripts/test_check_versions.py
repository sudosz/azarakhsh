"""Small isolated tests for release version guards."""

from pathlib import Path
import plistlib
import tempfile
import unittest

from check_versions import Versions, expected_packages, verify_plist


class ReleaseVersionTests(unittest.TestCase):
    def test_canonical_version_and_tag(self):
        with tempfile.TemporaryDirectory() as directory:
            metadata = Path(directory) / "Version.xcconfig"
            metadata.write_text("MARKETING_VERSION = 0.2.3\nCURRENT_PROJECT_VERSION = 6\n")
            versions = Versions.read(metadata)
            self.assertEqual(versions, Versions("0.2.3", 6))
            self.assertEqual(versions.mac_package, "1.0.6")
            versions.verify_tag("v0.2.3")
            with self.assertRaises(ValueError):
                versions.verify_tag("v1.0.0")

    def test_invalid_metadata(self):
        with tempfile.TemporaryDirectory() as directory:
            metadata = Path(directory) / "Version.xcconfig"
            for marketing, build in (("0.02.3", "6"), ("0.2.3-alpha", "6"),
                                     ("256.2.3", "6"), ("0.2.65536", "6"),
                                     ("0.2.3", "0"), ("0.2.3", "06")):
                with self.subTest(marketing=marketing, build=build):
                    metadata.write_text(f"MARKETING_VERSION = {marketing}\n"
                                        f"CURRENT_PROJECT_VERSION = {build}\n")
                    with self.assertRaises(ValueError):
                        Versions.read(metadata)

    def test_expected_desktop_package_names_and_rejects_stale(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            names = (
                "deb/azarakhsh_0.2.3-1_amd64.deb",
                "rpm/azarakhsh-0.2.3-1.x86_64.rpm",
                "msi/Azarakhsh-0.2.3.msi",
                "dmg/Azarakhsh-1.0.6.dmg",
            )
            for name in names:
                path = root / name
                path.parent.mkdir()
                path.touch()
            version = Versions("0.2.3", 6)
            for os_name, extensions in (("Linux", {"deb", "rpm"}),
                                        ("Windows", {"msi"}), ("macOS", {"dmg"})):
                with self.subTest(os_name=os_name):
                    self.assertEqual(set(expected_packages(root, os_name, version)), extensions)
            (root / "dmg/Azarakhsh-1.0.0.dmg").touch()
            with self.assertRaises(ValueError):
                expected_packages(root, "macOS", version)
            with self.assertRaises(ValueError):
                expected_packages(root, "Windows", Versions("0.2.4", 7))

    def test_actual_plist_metadata_is_checked(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "Info.plist"
            path.write_bytes(plistlib.dumps({"CFBundleShortVersionString": "1.0.6",
                                             "CFBundleVersion": "6"}))
            verify_plist(path, "1.0.6", 6)
            with self.assertRaises(ValueError):
                verify_plist(path, "0.2.3", 6)
            with self.assertRaises(ValueError):
                verify_plist(path, "1.0.6", 7)


if __name__ == "__main__":
    unittest.main()
