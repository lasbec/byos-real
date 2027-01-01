# Reference server

Use Go 1.27.5 or newer and a dedicated PostgreSQL 18 database. Run these commands in this directory.

- Set `DATABASE_URL` to the PostgreSQL connection URI and run `go mod download`.
- Build with `go build .`. Format with `go fmt ./...` and lint with `go vet ./...`.
- Run unit tests with `go test ./...`. For the extended suite use `go test -tags integration ./...`.
  It needs permission to create a temporary schema in the configured database.
- Benchmark feed refreshes with `go test -tags integration -run '^$' -bench BenchmarkCommunityFeed ./...`.
  This uses a temporary schema with 1,000 members and 31,000 posts to compare both feed visibility settings.
- Create a member with `./server create-user alice < password-file` (one line, 12 to 72 bytes).
- Start with `./server`. Set `TLS_CERT` and `TLS_KEY` to PEM paths or terminate HTTPS at a reverse proxy.
  The default listener is `127.0.0.1:8080`. Set `LISTEN` to override. Never expose a plain HTTP listener publicly.

Startup and `create-user` apply pending migrations. Use `./server migrate` to apply them and exit. The first
migration also adopts the existing unversioned schema. A database lock serializes runs. Each batch commits
atomically and can be retried after correcting a failure. Append numbered SQL files in `migrations/` starting
with `002_description.sql`. Keep published files unchanged and use transactional SQL without transaction control.

Feed and schedule settings seed the database on first launch.
Later restarts preserve the stored configuration. Set `FRIENDS_ONLY=false` for a community-wide feed. By default
only mutual friends see each other's posts after uploading. Each row in `approvals(member, friend)` represents
one person's consent. Setting `members.suspended` to true revokes all sessions. Sessions expire after 30 days.

New prompts use `TIMEZONE` (UTC), `START_HOUR` (9 inclusive), `END_HOUR` (21 exclusive) and `WINDOW_SECONDS` (120).
If a clock change skips the entire range, the prompt uses the start hour shifted forward by the gap.
Scheduled prompts are preserved on restart. The server keeps 30 days ahead and allows five seconds for upload delay.

Set `MEDIA_DIR` to a private, persistent directory (default `media`). Never serve it as static files.
Stop the server to back up PostgreSQL and media together. Operators must provision and monitor disk space.
At 2 MiB per photo, 20 daily contributors use about 2.4 GiB per month before backups and database overhead.
Deletion removes access immediately. Interrupted file cleanup retries automatically.

## Docker Compose

Install Docker Engine with Compose on an AMD64 or ARM64 host. From this directory, create a private `.env`
once. Keep its credentials for the lifetime of the database volume.

```sh
(umask 077; set -C; echo "DB_PASSWORD=$(openssl rand -hex 32)" > .env)
docker compose up -d --build --wait
docker compose exec -T server byosreal create-user alice < password-file
```

Set optional settings in `.env`. The app listens behind your HTTPS proxy at `127.0.0.1:8080`.
Use `LOCAL_PORT` to change the host port. Allow 11 MiB requests. Forward the complete path without caching.
For automatic HTTPS, point a DNS name to this host, open ports 80 and 443, set `DOMAIN` to that name and
use `docker compose -f compose.yaml -f compose.caddy.yaml up -d --build --wait` instead.
Use the same file flags for subsequent commands. Use `docker compose ps` to check health.
The server health check reads the current registration policy from PostgreSQL. Inspect failures with
`docker compose logs server`.

## Compose maintenance

Use Bash, GNU coreutils, grep, cmp, jq, util-linux flock and Docker Compose. Keep settings in `.env`.
Use the same `COMPOSE_PROJECT_NAME` and port settings as the running server. Avoid concurrent maintenance or
deployments. Check available space on the backup device and Docker host first.

### Update the server

Run `./update.sh /mnt/backups/byos-$(date +%F-%H%M%S)` with both services running. Use a new private backup
directory as described below. Keep the current source checkout or pinned image version for recovery.
Use recent Compose with `!reset` support. The published image must include the `migrate` command.

The script pulls `ghcr.io/lasbec/byos-real:latest`, stops the API and backs up the database, photos and `.env`.
It runs migrations with the downloaded image and starts that image in the same project, waiting up to 120 seconds
for health. This also upgrades source builds. The database, volumes, settings and optional Caddy stay in place.
For subsequent Compose commands use `docker compose -f compose.yaml -f compose.release.yaml` and append
`-f compose.caddy.yaml` if needed. Omit `--build`. Use the script again to pull a newer image.

A backup failure aborts the update and attempts to restart the old server if stopped. A migration failure leaves
the API stopped. Check the error before restarting with `docker compose start --wait server`. For failed health
checks inspect `docker compose logs server` and stop the API with `docker compose stop server`. Migrations may
already have committed. Recover with the pre-update version in a fresh project using the restore steps below.

### Backup and recovery

- Run `./snapshot.sh backup /mnt/backups/byos-$(date +%F)` with both services running. Use a new directory each time.
  The API stops while PostgreSQL is dumped and photos are archived. It restarts before checksums are generated.
  Only keep complete snapshots with `SHA256SUMS`. These contain private photos and plaintext secrets in `.env`.
  Store them outside the repository on a separate encrypted device.
- On a fresh host with the same project version, run `./snapshot.sh restore /mnt/backups/byos-2026-12-29`.
  Use trusted backups only. Checksums detect corruption. Restore copies `.env`, refuses existing volumes or a
  different `.env` and starts PostgreSQL and the API. For a rehearsal use a separate project and free port, e.g.
  `COMPOSE_PROJECT_NAME=drill LOCAL_PORT=8081 ./snapshot.sh restore /mnt/backups/byos-2026-12-29`.
  After a failed restore retry with a fresh project. Keep the original volumes until recovery is verified.
- Check login, Memories and both photos before reconnecting the HTTPS proxy. Review account access, active sessions
  and invitations as they return to their state at backup time. Start optional Caddy separately as described above.
  `docker compose down` keeps volumes. Adding `--volumes` destroys stored data.

Check syntax with `bash -n snapshot.sh && bash -n update.sh && bash -n test-snapshot.sh`. Run `./test-snapshot.sh`
to test an update and recovery with temporary Compose projects and a local registry. It also needs OpenSSL,
curl, GNU sed and Python 3 with Pillow.

### Enable browser updates on Linux

Over SSH, install Python 3.10+, systemd, Docker Buildx and the Compose maintenance tools above. Use one trusted
server directory per project. The service runs as root with Docker access. Only trusted operators may write
this checkout, its configuration and the backup location. Keep the admin key and project settings in .env.
For private images authenticate root with GHCR. Use a release that includes the dashboard and build label.

As root, from the existing server directory, obtain the matching scripts, service and Compose files from
this checkout. Preserve .env, the Compose project name and the original source for recovery. Set WorkingDirectory
in the installed unit to this absolute server directory and the last ExecStart argument to a private, existing
backup directory. If you normally export COMPOSE_PROJECT_NAME, set it in the unit with Environment= too.

```sh
install -m 644 byosreal-update.service /etc/systemd/system/
editor /etc/systemd/system/byosreal-update.service
systemctl daemon-reload
systemctl enable --now byosreal-update.service
systemctl status byosreal-update.service
cp compose.updater.yaml.example compose.updater.yaml
./update.sh /mnt/backups/byosreal/first-upgrade
```

Adjust the example backup path. This CLI upgrade also works from source builds. The overlay mounts only the
service socket directory read-only into the API. Never mount the Docker socket. Keep the state directory private
(mode 0700). Use the same overlay after compose.release.yaml for manual Compose commands and set BYOS_TAG=run-N
to the installed build before recreating the server. Keep any Caddy overlay last. Both update paths lock the
server directory with flock. Leave the service running during updates.

In Overview, review the installed build and last successful registry check. The service checks hourly and on
request. Confirm the offered run number to install that exact tag. After the interruption, sign back in to see
the result and backup location. For failures use `journalctl -u byosreal-update.service` on the VPS and follow
the recovery steps above. Keep the backup containing SHA256SUMS until recovery is verified. Manage retention
manually. Test the service with `python3 -B -m unittest test_updater`.

## Browser administration

Run `../design/fonts.sh` before building the binary or Docker image to embed Erode and Recia from
`admin/fonts/`. See the [design guide](../design/DESIGN.md). The release workflow runs this step automatically.
Local builds without the files use a system serif. Browsers make no requests to external font services.

Generate an independent random key with `openssl rand -hex 32`. Put it in `ADMIN_TOKEN` in the private
`.env` file for Compose or export it for a local process. Open `/admin` over HTTPS. The proxy must preserve the
original Host header. A missing key or a key shorter than 32 characters disables administration. Signing in
replaces the previous browser session. Sessions end at logout, on restart or after one hour.

After expiry, sign in again to return to the same page. Submit any interrupted action again.
Use the dashboard to create accounts, reset passwords, suspend members, moderate content and edit settings.
Search by username to filter members, posts and replies. Each list shows up to 25 entries per page.
Deleting a comment or photo reaction keeps both related posts. Deleting a post also removes its replies.
On Linux and macOS the dashboard warns when the media volume has less than 1 GiB or 5% available.
This check runs when Overview loads. Monitor database and backup storage separately.
Suspension and password resets invalidate existing sessions. New schedule settings apply from tomorrow.
Retention is unlimited by default. A positive duration permanently removes past posts and their files after
that many 24-hour periods from the prompt. Active posts survive until the next prompt. Cleanup runs every minute.
The dashboard includes a local copy of HTMX 2.0.11 under the Zero-Clause BSD license.

Registration defaults to invitation only. Choose a validity period in days and a registration limit per link.
Both default to finite limits (seven days and one registration). Zero removes either limit independently.
Share links privately. Revoke a link to prevent further use. The dashboard retains link history.
Give members Invitation rights to issue finite links within the caps in Overview & settings.
Extended invitation allows unlimited links and grants. Removing rights revokes links outside the remaining
permissions. Suspending an account revokes all its links. Existing registrations remain unchanged.
Switch to open registration, manual approval or
administrator-created accounts only in server settings. Pending members cannot sign in until approved.
The server generates invitation QR codes. The HTTPS invitation page shows the server and offers **Open in Hunlov**.
New Android users can choose **Download Android APK** to install the signed release from GitHub, then return to
the same tab and open the app. The tab keeps the latest invitation in session storage across reloads. If it is
missing, reopen the original link. The app signs in after registration unless the account needs approval.

## Server images

Pull the [latest image](https://github.com/lasbec/byos-real/pkgs/container/byos-real) or replace `latest`
with an `X.Y.Z` version or `run-N` tag from the
[version history](https://github.com/lasbec/byos-real/pkgs/container/byos-real/versions).
Each tag supports Linux AMD64 and ARM64. Sign in to `ghcr.io` with package read access if the package is private.

```sh
docker pull ghcr.io/lasbec/byos-real:latest
```

Maintainers can select **Publish server** in GitHub Actions and run it on `main`. The first push creates
a private package by default. To allow downloads without signing in, select **Change visibility** in
[Package settings](https://github.com/lasbec/byos-real/pkgs/container/byos-real) and confirm **Public**.
This is permanent. The workflow embeds the version in the server and logs it at startup. It checks both
architectures before promoting the versioned image to `run-N` and `latest`. Only a higher run number advances
`latest`. Reserve all three tag formats for the workflow.

## Building both server architectures

From the repository root, use a multi-platform Docker Buildx builder to create a local OCI archive.

```sh
docker buildx build --platform linux/amd64,linux/arm64 --output type=oci,dest=/tmp/byosreal.tar server
```
