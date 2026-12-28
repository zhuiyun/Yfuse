"""Manual package-only runs must not reserve tags, deploy or publish assets."""

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ROOT / ".github" / "workflows"
GATE = "if: env.PUBLISH_UPDATE == 'true'"


def step(workflow, name):
    text = (WORKFLOWS / workflow).read_text()
    marker = "      - name: " + name + "\n"
    assert text.count(marker) == 1, name
    return re.split(r"\n      - (?:name:|uses:)", text.split(marker, 1)[1], maxsplit=1)[0]


def script(block):
    lines = []
    for line in block.split("        run: |\n", 1)[1].splitlines():
        # A job's last step runs into the next job; its script ends at the first shallower line.
        if line.strip() and not line.startswith(" " * 10):
            break
        lines.append(line[10:])
    return "\n".join(lines)


def run_with_fake(tool, body, step_script, env):
    with tempfile.TemporaryDirectory(prefix="yfuse-package-only-") as directory:
        work = Path(directory)
        fake = work / tool
        fake.write_text("#!/usr/bin/env bash\n" + body)
        fake.chmod(0o755)
        output = work / "github-output"
        environment = dict(os.environ, PATH=f"{work}{os.pathsep}{os.environ['PATH']}", GITHUB_OUTPUT=str(output), **env)
        # Git Bash's Windows launcher prepends its own tools to the inherited PATH. Put the
        # fixture first inside the shell too, so a mocked curl can never contact a real server.
        result = subprocess.run(["bash", "-c", 'export PATH="$PWD:$PATH"\n' + step_script], cwd=work, env=environment,
                                capture_output=True, text=True)
        return result, output.read_text() if output.exists() else ""


class PublishPackageOnlyTest(unittest.TestCase):
    def test_publication_is_disabled_until_the_request_is_resolved(self):
        workflow = (WORKFLOWS / "publish-android.yml").read_text()
        self.assertIn("      PUBLISH_UPDATE: 'false'\n", workflow)
        job_header = workflow.split("\n  request:\n", 1)[1].split("    steps:\n", 1)[0]
        self.assertIn("github.ref == 'refs/heads/master' && (github.event_name == 'push' || github.event_name == 'workflow_dispatch')", job_header)
        publish_input = workflow.split("      publish:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertIn("default: false", publish_input)
        self.assertIn("type: boolean", publish_input)

    def test_automatic_requests_cannot_publish(self):
        resolve = script(step("publish-android.yml", "Resolve publication mode"))
        cases = (
            ("workflow_run", "Release 1.0.89", "", None),
            ("workflow_run", "Release 1.0.89 [artifact only]", "", None),
            ("workflow_run", "Merge pull request #200\n\n[ARTIFACT ONLY]", "true", None),
            ("workflow_run", "[artifact only] $(exit 99) `exit 99`", "", None),
            ("push", "", "", "false"),
            ("push", "", "true", "false"),
            ("workflow_dispatch", "", "false", "false"),
            ("workflow_dispatch", "[artifact only]", "true", "true"),
            ("workflow_dispatch", "", "", None),
            ("workflow_dispatch", "", "yes", None),
            ("pull_request", "", "true", None),
        )
        for event, message, publish, expected in cases:
            with self.subTest(event=event, message=message, publish=publish):
                with tempfile.TemporaryDirectory(prefix="yfuse-publication-mode-") as directory:
                    output = Path(directory) / "github-env"
                    environment = dict(os.environ, GITHUB_ENV=str(output), REQUEST_EVENT=event,
                                       REQUEST_MESSAGE=message, REQUEST_PUBLISH=publish)
                    result = subprocess.run(["bash", "-c", resolve], env=environment,
                                            capture_output=True, text=True)
                    if expected is None:
                        self.assertNotEqual(0, result.returncode)
                        self.assertFalse(output.exists())
                    else:
                        self.assertEqual(0, result.returncode, result.stderr)
                        self.assertEqual(f"PUBLISH_UPDATE={expected}\n", output.read_text())

    def test_every_server_facing_step_is_skipped_without_publishing(self):
        self.assertIn(GATE, step("publish-android.yml", "Verify watch server protocol"))
        self.assertIn(GATE, step("publish-android.yml", "Reject duplicate or older version"))
        names = re.findall(r"^      - name: (.+)$", (WORKFLOWS / "publish-android.yml").read_text(), re.M)
        after_artifact = names[names.index("Save release artifact") + 1:]
        self.assertIn("Publish update atomically", after_artifact)
        for name in after_artifact:
            with self.subTest(step=name):
                block = step("publish-android.yml", name)
                # The rollback only runs after a successful activation, which is itself gated.
                self.assertTrue(GATE in block or "steps.activate.outcome == 'success'" in block, block)

    def test_publication_still_rejects_an_unavailable_feed_and_non_increasing_versions(self):
        check = script(step("publish-android.yml", "Reject duplicate or older version"))
        fake_curl = (
            'printf \'{"versionCode":%s}\\n\' "$FEED_VERSION" > build/current-update-v2.json\n'
            'printf "%s" "$FEED_STATUS"\n'
        )
        for status, version, accepted in (("000", "317", False), ("200", "318", False),
                                           ("200", "319", False), ("200", "317", True)):
            with self.subTest(status=status, version=version):
                result, _ = run_with_fake("curl", fake_curl, check, {
                    "UPDATE_BASE_URL": "https://update.example/yfuse",
                    "LEGACY_UPDATE_BASE_URL": "http://legacy.example/yfuse",
                    "VERSION_CODE": "318", "FEED_STATUS": status, "FEED_VERSION": version,
                })
                self.assertEqual(accepted, result.returncode == 0, result.stdout + result.stderr)

    def test_the_saved_artifact_is_required_only_when_it_is_the_deliverable(self):
        block = step("publish-android.yml", "Save release artifact")
        self.assertIn("continue-on-error: ${{ env.PUBLISH_UPDATE == 'true' }}", block)

    def test_gradle_is_told_when_the_package_is_not_published(self):
        build = script(step("publish-android.yml", "Build release APK without production signing"))
        for publish, package_only in (("true", "false"), ("false", "true")):
            with self.subTest(publish=publish):
                result, _ = run_with_fake("gradlew", 'printf "%s\\n" "$@"\n', build.replace("./gradlew", "gradlew"), {
                    "PUBLISH_UPDATE": publish, "VERSION_CODE": "248", "VERSION_NAME": "1.0.86", "SOURCE_COMMIT": "a" * 40,
                })
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn("-PyfusePackageOnly=" + package_only, result.stdout.splitlines())
                self.assertIn("-PyfuseNativeOnlyRuntime=true", result.stdout.splitlines())
                self.assertIn("-PyfuseBuildRevision=" + "a" * 40, result.stdout.splitlines())
                self.assertIn("-PyfuseIncludeMdk=false", result.stdout.splitlines())
                self.assertIn("-PyfusePlaybackProfile=ycore", result.stdout.splitlines())
                # The build job never holds the release keystore; the sign job replaces this
                # throwaway signature with the production one.
                self.assertIn("-PallowDebugSigning=true", result.stdout.splitlines())

    def test_a_release_is_created_only_after_a_successful_upload(self):
        release = (WORKFLOWS / "release.yml").read_text()
        self.assertIn("    needs: published\n    if: needs.published.outputs.published == 'true'\n", release)
        for guard in ("conclusion == 'success'", "event == 'workflow_dispatch'", "head_branch == 'master'",
                      "head_repository.full_name == github.repository", "path == '.github/workflows/publish-android.yml'"):
            self.assertIn("github.event.workflow_run." + guard, release)
        check = script(step("release.yml", "Check that the run uploaded the update"))
        # A stand-in gh answers with the run's jobs through the real jq, as gh --jq would.
        fake_gh = 'expr="${@: -1}"\njq -r "$expr" <<<"$RUN_JOBS"\n'
        for conclusion, published in (("success", "true"), ("skipped", "false"), (None, "false")):
            steps = [{"name": "Save release artifact", "conclusion": "success"}]
            if conclusion:
                steps.append({"name": "Publish update atomically", "conclusion": conclusion})
            # The publishing run has several jobs; the upload step lives in the last one.
            jobs = [{"name": "Sign release APK with the production key",
                     "steps": [{"name": "Verify APK metadata and signing certificate", "conclusion": "success"}]},
                    {"name": "Sign update manifests and publish", "steps": steps}]
            with self.subTest(conclusion=conclusion):
                result, output = run_with_fake("gh", fake_gh, check, {
                    "RUN_ID": "1", "GITHUB_REPOSITORY": "owner/repo",
                    "RUN_JOBS": json.dumps({"jobs": jobs}),
                })
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual("published=" + published + "\n", output)


if __name__ == "__main__":
    unittest.main()
