import json
import subprocess
import tempfile
import unittest
from pathlib import Path

from automatic_release_metadata import automatic_version, prepare


class KeepVersionNameTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.git("init", "-q")
        self.git("config", "user.name", "Release test")
        self.git("config", "user.email", "release-test@example.invalid")
        anchor = self.commit(452, "3.0.0", "Previously delivered")
        self.baseline = {"branch": "master", "commit": anchor, "versionCode": 452, "versionName": "3.0.0"}
        (self.root / "config").mkdir()
        (self.root / "config/automatic-release-baseline.json").write_text(json.dumps(self.baseline), encoding="utf-8")

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.root), *args], text=True).strip()

    def commit(self, code, name, message):
        (self.root / "version.properties").write_text(f"VERSION_CODE={code}\nVERSION_NAME={name}\n", encoding="utf-8")
        (self.root / "release-notes.txt").write_text(f"{name}\n\n- Test release notes\n", encoding="utf-8")
        self.git("add", "version.properties", "release-notes.txt")
        self.git("commit", "--allow-empty", "-qm", message)
        return self.git("rev-parse", "HEAD")

    def test_keep_name_during_automatic_and_manual_release(self):
        commit = self.commit(453, "3.0.0", "Fix modal\n\nRelease-Keep-Version-Name: true")
        env = {"GITHUB_REF": "refs/heads/master", "VERSION_CODE": "453",
               "VERSION_NAME": "3.0.0", "RELEASE_NOTES": "Test release notes"}
        for mode in ("automatic", "manual"):
            with self.subTest(mode=mode):
                release = prepare(self.root, self.root / mode, commit, mode, env)
                self.assertEqual((release["versionCode"], release["versionName"]), (453, "3.0.0"))

    def test_normal_bump_resumes_after_retry(self):
        commit = self.commit(453, "3.0.0", "Fix modal\n\nRelease-Keep-Version-Name: true")
        retry = self.commit(453, "3.0.0", f"Retry\n\nRelease-Retry-Of: {commit}")
        self.assertEqual(automatic_version(self.root, retry, self.baseline), (453, "3.0.0"))
        later = self.commit(453, "3.0.0", "Another change")
        self.assertEqual(automatic_version(self.root, later, self.baseline), (454, "3.0.1"))

    def test_rejects_changed_name_or_missing_code_increment(self):
        for code, name in ((453, "3.0.1"), (452, "3.0.0")):
            with self.subTest(code=code, name=name):
                self.git("reset", "--hard", self.baseline["commit"])
                commit = self.commit(code, name, "Invalid\n\nRelease-Keep-Version-Name: true")
                with self.assertRaisesRegex(ValueError, "same name and exactly one new version code"):
                    automatic_version(self.root, commit, self.baseline)


if __name__ == "__main__":
    unittest.main()
