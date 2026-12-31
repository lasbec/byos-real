import datetime
import fcntl
import json
import os
from pathlib import Path
import re
import socketserver
import subprocess
import sys
import threading
import time
import traceback


def output(*args):
    return subprocess.check_output(args, timeout=15, text=True).strip()


def build(tag):
    if not re.fullmatch(r"run-[1-9][0-9]{0,14}", tag):
        raise ValueError("Missing or invalid build number")
    return int(tag[4:])


def installed():
    server = output("docker", "compose", "-f", "compose.yaml", "ps", "-q", "server")
    return build(output("docker", "inspect", "-f",
                        '{{index .Config.Labels "org.opencontainers.image.version"}}', server))


def latest():
    raw = output("docker", "buildx", "imagetools", "inspect", "--raw",
                 "ghcr.io/lasbec/byos-real:latest")
    return build(json.loads(raw)["annotations"]["org.opencontainers.image.version"])


def timestamp():
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class Updater(socketserver.UnixStreamServer):
    def __init__(self, state, backups):
        self.backups = backups
        self.file = state / "status.json"
        self.data = json.loads(self.file.read_text()) if self.file.exists() else {}
        self.lock = threading.Lock()
        self.next_check = 0
        directory = state / "socket"
        directory.mkdir(exist_ok=True)
        directory.chmod(0o711)
        path = directory / "control"
        path.unlink(missing_ok=True)
        super().__init__(str(path), Request)
        path.chmod(0o666)
        if self.data.pop("running", False):
            self.save(result="Update interrupted. Check the service log before retrying.")

    def save(self, **changes):
        self.data.update(changes)
        temp = self.file.with_suffix(".tmp")
        temp.write_text(json.dumps(self.data))
        temp.replace(self.file)

    def service_actions(self):
        if time.monotonic() >= self.next_check:
            self.check()

    def check(self):
        self.next_check = time.monotonic() + 3600
        try:
            number = latest()
        except Exception:
            traceback.print_exc()
            self.save(unavailable=True)
        else:
            self.save(latest=number, checked=timestamp(), unavailable=False)

    def handle_command(self, command, reply):
        with self.lock:
            if self.data.get("running"):
                return reply(self.data)
            if command == "check":
                self.check()
            fd = os.open(".", os.O_RDONLY)
            try:
                try:
                    fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError:
                    return reply(dict(self.data, busy=True))
                current = installed()
                status = dict(self.data, installed=current)
                target = self.data.get("latest", 0)
                if command in ("check", "status"):
                    return reply(status)
                if command != f"install {target}" or target <= current:
                    return reply(dict(status, rejected=True))
                path = self.backups / f"byos-{timestamp()}-run-{target}"
                self.save(running=True, result=f"Updating to build {target}", backup=str(path))
                try:
                    reply(self.data)
                finally:
                    threading.Thread(target=self.install, args=(os.dup(fd), target, path)).start()
            finally:
                os.close(fd)

    def install(self, fd, target, path):
        result = "Update failed. Check the service log."
        try:
            process = subprocess.run(["./update.sh", str(path), f"run-{target}"],
                                     env=dict(os.environ, BYOS_LOCK_FD=str(fd)), pass_fds=(fd,))
            result = {
                0: f"Updated to build {target}.",
                1: "Backup failed. Check free space and the service log.",
                2: "Download failed. The running server was left untouched.",
                3: "Migration failed. Check the service log before restarting.",
                4: "Startup failed after migration. Manual recovery required.",
                75: "Another update is running.",
            }.get(process.returncode, result)
        finally:
            os.close(fd)
            with self.lock:
                self.save(running=False, result=result, backup=str(path) if (path / "SHA256SUMS").is_file() else "")


class Request(socketserver.StreamRequestHandler):
    timeout = 5

    def handle(self):
        command = self.rfile.readline(64).decode("ascii").removesuffix("\n")

        def reply(data):
            self.wfile.write(json.dumps(data).encode() + b"\n")
            if data.get("running"):
                self.rfile.read(1)

        self.server.handle_command(command, reply)


if __name__ == "__main__":
    with Updater(Path(os.environ["STATE_DIRECTORY"]), Path(sys.argv[1]).absolute()) as service:
        service.serve_forever()
