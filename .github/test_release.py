import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from release import BUILD, VERSION, REVISION, android, android_version, next_version, server


class ReleaseTest(unittest.TestCase):
    def test_versions(self):
        self.assertEqual(next_version(None, "Minor"), "0.1.0")
        self.assertEqual(next_version("3.9.4", "Major"), "4.0.0")
        self.assertEqual(next_version("3.9.4", "Minor"), "3.10.0")
        self.assertEqual(next_version("3.9.4", "Patch"), "3.9.5")
        with self.assertRaises(ValueError):
            next_version(None, "")

    def test_android_history(self):
        legacy = dict(tag_name="android-main-9", draft=False, prerelease=False)
        self.assertIsNone(android_version([legacy], 8, "Minor"))
        self.assertEqual(android_version([legacy], 10, "Minor"), "0.1.0")
        release = dict(legacy, tag_name="android-v0.1.0", name="Android 0.1.0 · build 10")
        history = [dict(release, name="Android 0.2.0 · build 12", draft=True), release, legacy]
        self.assertIsNone(android_version(history, 10, "Minor"))
        self.assertEqual(android_version(history, 11, "Patch"), "0.1.1")

    @patch("release.subprocess.run")
    @patch("release.subprocess.check_output")
    def test_android_draft_ownership(self, history, run):
        with tempfile.TemporaryDirectory() as directory, patch.dict(
            os.environ, RUNNER_TEMP=directory, GITHUB_OUTPUT=str(Path(directory) / "output")
        ):
            history.return_value = b""
            android(4, "Patch", "revision", publish=False)
            metadata = Path(directory) / "byos-real.json"
            self.assertEqual(json.loads(metadata.read_text()), {
                "version": "0.1.0", "versionCode": 5, "apiVersions": [1],
            })
            draft = dict(tag_name="android-v0.1.0", draft=True, name="Android 0.1.0 · build 3",
                         target_commitish="revision")
            history.return_value = json.dumps(draft)
            with self.assertRaises(ValueError):
                android(4, "Patch", "revision", publish=True)
            run.assert_not_called()
            history.return_value = json.dumps(dict(draft, name="Android 0.1.0 · build 4"))
            android(4, "Patch", "revision", publish=True)
            self.assertIn(metadata, run.call_args_list[0].args[0])
            self.assertIn("--latest", run.call_args_list[1].args[0])

    @patch.dict(os.environ, GITHUB_REPOSITORY="owner/repo", GITHUB_SERVER_URL="https://github.com")
    @patch("release.subprocess.run")
    @patch("release.inspect")
    def test_server_promotion_and_retries(self, inspect, run):
        latest = {BUILD: "run-6"}
        current = {BUILD: "run-7", VERSION: "0.1.0", REVISION: "revision"}
        inspect.side_effect = [latest, None, None, current, current, current]
        server(7, "Patch", "revision")
        self.assertIn("VERSION=0.1.0", run.call_args_list[0].args[0])
        self.assertIn("ghcr.io/owner/repo:run-7", run.call_args_list[1].args[0])
        self.assertIn("ghcr.io/owner/repo:latest", run.call_args_list[2].args[0])
        run.reset_mock()
        inspect.side_effect = [latest, current, current, current]
        server(7, "Patch", "revision")
        run.assert_called_once()
        self.assertIn("ghcr.io/owner/repo:latest", run.call_args.args[0])
        run.reset_mock()
        inspect.side_effect = [latest, None, current]
        with self.assertRaises(ValueError):
            server(8, "Patch", "different")
        inspect.side_effect = [current, current]
        server(7, "Patch", "revision")
        server(5, "Major", "older")
        run.assert_not_called()
