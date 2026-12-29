# Reference server

Use Go 1.27.5 or newer and a dedicated PostgreSQL 18 database. Run these commands in this directory.

- Set `DATABASE_URL` to the PostgreSQL connection URI and run `go mod download`.
- Build with `go build .`. Format with `go fmt ./...` and lint with `go vet ./...`.
- Run unit tests with `go test ./...`. For the extended suite use `go test -tags integration ./...`.
  It needs permission to create a temporary schema in the configured database.
- Create a member with `./server create-user alice < password-file` (one line, 12 to 72 bytes).
- Start with `./server`. Set `TLS_CERT` and `TLS_KEY` to PEM paths or terminate HTTPS at a reverse proxy.
  The default listener is `127.0.0.1:8080`. Set `LISTEN` to override. Never expose a plain HTTP listener publicly.

The server initializes its schema at startup. Feed and schedule settings seed the database on first launch.
Later restarts preserve the stored configuration. Set `FRIENDS_ONLY=false` for a community-wide feed. By default
only mutual friends see each other's posts after uploading. Each row in `approvals(member, friend)` represents
one person's consent. Setting `members.suspended` to true revokes all sessions. Sessions expire after 30 days.

New prompts use `TIMEZONE` (UTC), `START_HOUR` (9 inclusive), `END_HOUR` (21 exclusive) and `WINDOW_SECONDS` (120).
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

Back up the `photos` and `database` volumes with the services stopped, plus the private `.env`.
Restore both volumes from the same snapshot with the same PostgreSQL major version.
Check available space on the Docker data filesystem. Keep encrypted backups on a separate device.
`docker compose down` keeps volumes. Adding `--volumes` destroys stored data.

## Browser administration

Generate an independent random key with `openssl rand -hex 32`. Put it in `ADMIN_TOKEN` in the private
`.env` file for Compose or export it for a local process. Open `/admin` over HTTPS. The proxy must preserve the
original Host header. A missing key or a key shorter than 32 characters disables administration. Signing in
replaces the previous browser session. Sessions end at logout, on restart or after one hour.

Use the dashboard to create accounts, reset passwords, suspend members, review recent photos and edit settings.
Suspension and password resets invalidate existing sessions. New schedule settings apply from tomorrow.
Retention is unlimited by default. A positive duration permanently removes past posts and their files after
that many 24-hour periods from the prompt. Active posts survive until the next prompt. Cleanup runs every minute.
The dashboard includes a local copy of HTMX 2.0.11 under the Zero-Clause BSD license.

Registration defaults to invitation only. Issue a seven-day single-use code in the dashboard and share its
link privately. The operator can revoke it before use. Switch to open registration, manual approval or
administrator-created accounts only in server settings. Pending members cannot sign in until approved.
Invitation QR codes are generated on the server. Opening a link displays the origin and code for manual entry.
