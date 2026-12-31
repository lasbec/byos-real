import json
import os
from pathlib import Path
import re
import subprocess
import sys


def next_version(previous, bump):
    index = ("Major", "Minor", "Patch").index(bump)
    if previous is None:
        return "0.1.0"
    if not re.fullmatch(r"\d+\.\d+\.\d+", previous):
        raise ValueError(f"Invalid previous version {previous}")
    parts = list(map(int, previous.split(".")))
    parts[index] += 1
    return ".".join(map(str, parts[:index + 1] + [0] * (2 - index)))


def android_version(releases, run, bump):
    highest, previous = 0, None
    for release in releases:
        if release["draft"] or release["prerelease"]:
            continue
        tag = release["tag_name"]
        if match := re.fullmatch(r"android-main-(\d+)", tag):
            number, version = int(match[1]), None
        elif match := re.fullmatch(r"android-v(\d+\.\d+\.\d+)", tag):
            title = re.fullmatch(r"Android (\S+) · build (\d+)", release["name"])
            if not title or title[1] != match[1]:
                raise ValueError(f"Unknown build for {tag}")
            number, version = int(title[2]), match[1]
        else:
            continue
        if number > highest:
            highest, previous = number, version
    if run > highest:
        return next_version(previous, bump)


def android(run, bump, revision, publish):
    lines = subprocess.check_output([
        "gh", "api", "--paginate", "repos/{owner}/{repo}/releases?per_page=100",
        "--jq", ".[] | {tag_name, name, target_commitish, draft, prerelease} | @json",
    ])
    releases = [json.loads(line) for line in lines.splitlines()]
    version = android_version(releases, run, bump)
    if not version:
        print("This or a newer Android build is already published.")
        return
    metadata = {"version": version, "versionCode": run + 1, "apiVersions": [1]}
    directory = Path(os.environ["RUNNER_TEMP"])
    path = directory / "byos-real.json"
    if not publish:
        path.write_text(json.dumps(metadata) + "\n")
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            print(f"version={version}", file=output)
        return
    if json.loads(path.read_text()) != metadata:
        raise ValueError("Stale APK artifact")
    tag = f"android-v{version}"
    title = f"Android {version} · build {run}"
    draft = next((r for r in releases if r["tag_name"] == tag), None)
    if draft:
        if not draft["draft"] or draft["name"] != title or draft["target_commitish"] != revision:
            raise ValueError(f"{tag} belongs to another build. Resume its publishing run.")
    else:
        subprocess.run(["gh", "release", "create", tag, "--draft", "--target", revision, "--title", title,
                        "--notes", f"Built from {revision} (Android version code {run + 1})."], check=True)
    subprocess.run(["gh", "release", "upload", tag, directory / "byos-real.apk", path, "--clobber"], check=True)
    subprocess.run(["gh", "release", "edit", tag, "--draft=false", "--latest"], check=True)


BUILD = "org.opencontainers.image.version"
VERSION = "org.byosreal.version"
REVISION = "org.opencontainers.image.revision"


def inspect(image, tag):
    result = subprocess.run(["docker", "buildx", "imagetools", "inspect", "--raw", f"{image}:{tag}"],
                            capture_output=True, text=True)
    if result.returncode:
        if f"{image}:{tag}: not found" in result.stderr or "MANIFEST_UNKNOWN" in result.stderr:
            return None
        raise RuntimeError(result.stderr)
    manifest = json.loads(result.stdout)
    platforms = [item["platform"] for item in manifest["manifests"]]
    if sorted(p["architecture"] for p in platforms if p["os"] == "linux") != ["amd64", "arm64"]:
        raise ValueError(f"Missing architectures for {tag}")
    return manifest["annotations"]


def server(run, bump, revision):
    repo = os.environ["GITHUB_REPOSITORY"]
    image = f"ghcr.io/{repo.lower()}"
    latest = inspect(image, "latest")
    if latest is not None:
        number = re.fullmatch(r"run-([1-9]\d*)", latest[BUILD])
        if not number:
            raise ValueError("Invalid latest build")
        if int(number[1]) >= run:
            print("This or a newer server build is already published.")
            return
    version = next_version(latest and latest.get(VERSION), bump)
    build = f"run-{run}"
    labels = {BUILD: build, VERSION: version, REVISION: revision}
    pinned = inspect(image, build)
    current = inspect(image, version)
    if current is None and pinned is None:
        args = ["docker", "buildx", "build", "--platform", "linux/amd64,linux/arm64",
                "--tag", f"{image}:{version}", "--push", "--build-arg", f"VERSION={version}",
                "--label", f"org.opencontainers.image.source={os.environ['GITHUB_SERVER_URL']}/{repo}"]
        for key, value in labels.items():
            args.extend(["--annotation", f"index:{key}={value}", "--label", f"{key}={value}"])
        subprocess.run([*args, "server"], check=True)
        current = inspect(image, version)
    if not current or not labels.items() <= current.items() or (pinned is not None and pinned != current):
        raise ValueError(f"Conflicting tags for {build} and {version}. Resume the original publishing run.")
    for tag in ([build, "latest"] if pinned is None else ["latest"]):
        subprocess.run(["docker", "buildx", "imagetools", "create", "--tag", f"{image}:{tag}",
                        f"{image}:{version}"], check=True)
        if inspect(image, tag) != current:
            raise ValueError(f"Failed to verify {tag}")


if __name__ == "__main__":
    command = sys.argv[1]
    args = int(os.environ["GITHUB_RUN_NUMBER"]), os.environ["BUMP"], os.environ["GITHUB_SHA"]
    if command == "server":
        server(*args)
    elif command in ("prepare-android", "publish-android"):
        android(*args, publish=command == "publish-android")
    else:
        raise ValueError(command)
