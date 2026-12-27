"""Host-neutral negative and positive tests for the CI gates. No installers executed."""
import os
from pathlib import Path
import struct
import tempfile
import unittest
from unittest import mock
import xml.etree.ElementTree as ET
import zipfile

import windows_ci as ci


def pe(architecture=0x8664, dll=False):
    return (b"MZ".ljust(60, b"\0") + struct.pack("<I", 64)
            + struct.pack("<4sH16xHH", b"PE\0\0", architecture, 0x2002 if dll else 2, 0x20B))


class Gates(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.baseline = "1.2.9/50"

    def metadata(self, version="1.3.0", code=51, notes="Windows x64", history="1.2.9"):
        (self.root / "version.properties").write_text(
            f"VERSION_NAME={version}\nVERSION_CODE={code}\n", encoding="utf-8")
        (self.root / "release-notes.txt").write_text(
            f"{version}\n{notes}\n\n{history}\nPrevious release\n", encoding="utf-8")

    def test_verified_baseline_and_carry(self):
        self.metadata()
        self.assertEqual(ci.check_delivery(self.root, self.baseline), ("1.3.0", 51))

    def test_missing_malformed_or_conflicting_baseline(self):
        self.metadata()
        for value in ("", "1.2.9", "1.3.0/50", "1.3.1/50", "1.2.9/51", "1.2.9/999",
                      "1.2.9/50 & anything", "1.2.9/50\n"):
            with self.subTest(previous=value), self.assertRaises(ValueError):
                ci.check_delivery(self.root, value)

    def test_notes_version_and_history(self):
        for values in (dict(version="1.2.10"), dict(notes="macOS only"), dict(history="1.1.9")):
            self.metadata(**values)
            with self.subTest(fields=values), self.assertRaises(ValueError):
                ci.check_delivery(self.root, self.baseline)

    def test_offline_never_invokes_wrapper(self):
        with self.assertRaises(ValueError):
            ci.gradle_command(False, self.root)
        tool = self.root / "wrapper/dists/gradle-9.9.4-bin/example/gradle-9.9.4/bin/gradle.bat"
        tool.parent.mkdir(parents=True)
        tool.touch()
        offline = ci.gradle_command(False, self.root)
        self.assertEqual(tool, offline[0])
        self.assertIn("--offline", offline)
        online = ci.gradle_command(True, self.root)
        self.assertEqual(ci.ROOT / "gradlew.bat", online[0])
        for command in (offline, online):
            self.assertIn("-Pcompose.desktop.application.downloadWix=false", command)
            self.assertIn("-Porg.gradle.java.installations.auto-download=false", command)
            self.assertIn("-PwindowsYCore=true", command)
            self.assertEqual("windowsApp", command[command.index("-p") + 1])

    def test_changed_wrapper_blocks_both_paths(self):
        with mock.patch.object(ci, "sha", return_value="unreviewed"):
            for enabled in (False, True):
                with self.assertRaisesRegex(ValueError, "wrapper"):
                    ci.gradle_command(enabled, self.root)

    def test_rejects_wrong_machine_truncated_or_wrong_file_type(self):
        path = self.root / "candidate.dll"
        for blob in (b"", b"MZ", b"MZ" + bytes(58) + b"\xff" * 4, pe(), pe(0xAA64, True),
                     pe(0x14C, True), pe(dll=True).replace(b"PE", b"XX"), pe(dll=True)[:-1]):
            path.write_bytes(blob)
            with self.assertRaises(ValueError):
                ci.check_pe(path, dll=True)

    def image(self):
        app = self.root / "app"
        app.mkdir()
        (app / "Yfuse.cfg").write_text("app.mainclass=com.yfuse.windows.MainKt")
        (self.root / "Yfuse.exe").write_bytes(pe())
        runtime = self.root / "runtime/bin/server"
        runtime.mkdir(parents=True)
        (runtime / "jvm.dll").write_bytes(pe(dll=True))
        dll = self.root / "tested.dll"
        dll.write_bytes(pe(dll=True))
        digest = ci.sha(dll)
        with zipfile.ZipFile(app / "main.jar", "w") as jar:
            jar.writestr("ycore.dll", dll.read_bytes())
            jar.writestr("ycore.sha256", digest)
            for asset in ("com/yfuse/windows/MainKt.class", "manrope_variable.ttf", "yfuse-mark.png"):
                jar.writestr(asset, b"fixture")
        return digest

    def test_image_pins_tested_native_and_rejects_duplicates(self):
        digest = self.image()
        self.assertEqual(self.root / "Yfuse.exe", ci.check_image(self.root, digest))
        with self.assertRaises(ValueError):
            ci.check_image(self.root, "0" * 64)
        jar = self.root / "app/main.jar"
        (jar.parent / "duplicate.jar").write_bytes(jar.read_bytes())
        with self.assertRaises(ValueError):
            ci.check_image(self.root, digest)

    def test_image_needs_windows_entrypoint(self):
        digest = self.image()
        (self.root / "app/Yfuse.cfg").write_text("app.mainclass=com.example.Other")
        with self.assertRaises(ValueError):
            ci.check_image(self.root, digest)

    def junit(self, marker=True, missing=False, skipped=False, suffix="()"):
        methods = [
            ("WindowsPlatformTest", "windowsDpapiRoundTripInTemporaryDirectory"),
            ("WinPlaybackTest", "directPlayFailureRetriesHlsAndOnlyReportsDecodedFrames"),
            ("ProfileInteractionTest", "profileLinksAndCollectionTabsRespondToClicks"),
            ("WindowsRuntimeTest", "verifyDesktopRuntimeAndVault"),
        ]
        for cls, method in methods[1 if missing else 0:]:
            suite = ET.Element("testsuite", tests="1")
            case = ET.SubElement(suite, "testcase", classname=f"com.yfuse.windows.{cls}", name=method + suffix)
            if skipped and cls == "WindowsPlatformTest":
                ET.SubElement(case, "skipped")
            if marker and cls == "WindowsRuntimeTest":
                ET.SubElement(suite, "system-out").text = "YFUSE_CI_WINDOWS_JNA_DPAPI_OK\n"
            ET.ElementTree(suite).write(self.root / f"TEST-{cls}.xml")

    def test_empty_or_missing_test_report(self):
        with self.assertRaises(ValueError):
            ci.check_junit(self.root)
        self.junit(missing=True)
        with self.assertRaises(ValueError):
            ci.check_junit(self.root)

    def test_skipped_or_early_return_is_not_acceptance(self):
        self.junit(skipped=True)
        with self.assertRaises(ValueError):
            ci.check_junit(self.root)
        self.junit(marker=False)
        with self.assertRaises(ValueError):
            ci.check_junit(self.root)
        self.junit()
        self.assertEqual(4, ci.check_junit(self.root))
        self.junit(suffix="()[jvm]")
        self.assertEqual(4, ci.check_junit(self.root))

    def test_missing_discovered_case_fails(self):
        self.junit()
        (self.root / "WinRegressionTest.kt").write_text("@Test fun notRun() {}", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "WinRegressionTest.notRun"):
            ci.check_junit(self.root, self.root)

    def test_compiled_code_must_match(self):
        constants = 'String VERSION_NAME = "1.3.0";\nString VERSION_CODE = "51";'
        with mock.patch.object(ci.subprocess, "check_output", return_value=constants):
            ci.check_build_config("javap", "fixture", ("1.3.0", 51))
            with self.assertRaisesRegex(ValueError, "VERSION_CODE"):
                ci.check_build_config("javap", "fixture", ("1.3.0", 52))

    def test_installer_gate_before_any_gradle_command(self):
        env = {"VSCMD_ARG_TGT_ARCH": "x64", "YFUSE_STAGE": "installers", "GITHUB_ACTIONS": "true",
               "GITHUB_SHA": "a" * 40, "RUNNER_ARCH": "X64", "RUNNER_ENVIRONMENT": "github-hosted"}
        with mock.patch.dict(os.environ, env, clear=True), \
                mock.patch.object(ci.sys, "platform", "win32"), \
                mock.patch.object(ci.platform, "machine", return_value="AMD64"), \
                mock.patch.object(ci, "BUILD", self.root / "fresh"), \
                mock.patch.object(ci.subprocess, "check_output", return_value=env["GITHUB_SHA"]), \
                mock.patch.object(ci.subprocess, "run") as run:
            with self.assertRaisesRegex(ValueError, "prior APK"):
                ci.main()
            run.assert_not_called()

    def test_default_stage_has_no_gradle_or_installer_step(self):
        with mock.patch.dict(os.environ, {"VSCMD_ARG_TGT_ARCH": "x64"}, clear=True), \
                mock.patch.object(ci.sys, "platform", "win32"), \
                mock.patch.object(ci.platform, "machine", return_value="AMD64"), \
                mock.patch.object(ci, "system_dpapi") as dpapi, \
                mock.patch.object(ci, "native_checks") as probe, \
                mock.patch.object(ci.subprocess, "run") as run:
            ci.main()
            dpapi.assert_called_once()
            probe.assert_called_once()
            run.assert_not_called()

    def test_dpapi_probe_has_no_media_or_jvm_dependency(self):
        with mock.patch.object(ci.subprocess, "run") as run, mock.patch.object(ci, "report"):
            ci.system_dpapi(self.root)
            self.assertEqual(2, run.call_count)
            compiler = run.call_args_list[0].args[0]
            self.assertIn("crypt32.lib", compiler)
            self.assertNotIn("ycore.lib", compiler)
            self.assertNotIn("mfplat.lib", compiler)
            self.assertEqual([self.root / "dpapi_probe.exe"], run.call_args_list[1].args[0])

    def test_non_windows_host_stops_before_execution(self):
        with mock.patch.object(ci.sys, "platform", "darwin"), mock.patch.object(ci.subprocess, "run") as run:
            with self.assertRaisesRegex(ValueError, "Windows x64"):
                ci.main()
            run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
