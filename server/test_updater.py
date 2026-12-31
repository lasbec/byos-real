from pathlib import Path
import subprocess
import tempfile
import threading
import unittest
from unittest.mock import patch

from updater import Updater, build


class UpdateTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.service = Updater(self.root, self.root)
        self.addCleanup(self.service.server_close)
        installed = patch("updater.installed", return_value=7)
        installed.start()
        self.addCleanup(installed.stop)

    def request(self, command):
        replies = []
        self.service.handle_command(command, replies.append)
        return replies[0]

    def test_build(self):
        self.assertEqual(build("run-42"), 42)
        for tag in ("latest", "run-1 extra", "run-0"):
            with self.assertRaises(ValueError):
                build(tag)

    def test_checks(self):
        with patch("updater.latest", side_effect=[9, OSError(), 10]), patch("traceback.print_exc"):
            self.service.service_actions()
            self.service.service_actions()
            previous = self.request("status")
            failure = self.request("check")
            self.assertTrue(failure["unavailable"])
            self.assertEqual(previous["checked"], failure["checked"])
            self.assertEqual(self.request("check")["latest"], 10)

    def test_pinned_update(self):
        self.service.save(latest=9)
        for bad in ("install 8", "install 11", "install 9 extra"):
            self.assertTrue(self.request(bad)["rejected"])
        completed = threading.Event()
        launch = self.service.install

        def install(*args):
            launch(*args)
            completed.set()

        with patch.object(self.service, "install", install), patch("subprocess.run") as run:
            run.return_value.returncode = 2
            def ack(data):
                self.assertTrue(data["running"])
                run.assert_not_called()
            self.service.handle_command("install 9", ack)
            self.assertTrue(completed.wait(3))
            self.assertEqual(run.call_args.args[0][-1], "run-9")
            self.assertIn("Download failed", self.request("status")["result"])
            self.assertTrue(self.service.file.is_file())

    def test_repeat_request_observes_the_confirmed_build(self):
        self.service.save(latest=9)
        started = threading.Event()
        finish = threading.Event()
        completed = threading.Event()
        launch = self.service.install

        def install(*args):
            try:
                launch(*args)
            finally:
                completed.set()

        def run(*args, **kwargs):
            started.set()
            finish.wait(5)
            return subprocess.CompletedProcess(args[0], 0)

        with patch.object(self.service, "install", install), patch("subprocess.run", side_effect=run) as command:
            try:
                self.assertTrue(self.request("install 9")["running"])
                self.assertTrue(started.wait(3))
                with patch("updater.latest", return_value=10):
                    self.service.check()
                for request in ("install 9", "install 10", "status"):
                    self.assertEqual(self.request(request)["result"], "Updating to build 9")
            finally:
                finish.set()
                self.assertTrue(completed.wait(3))
            command.assert_called_once()
            self.assertEqual(command.call_args.args[0][-1], "run-9")
            self.assertEqual(self.request("status")["result"], "Updated to build 9.")
