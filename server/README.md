# Reference server

Use Go 1.27.5 or newer and a dedicated PostgreSQL 18 database. Run these commands in this directory.

- Set `DATABASE_URL` to the PostgreSQL connection URI and run `go mod download`.
- Build with `go build .`. Format with `go fmt ./...` and lint with `go vet ./...`.
- Run unit tests with `go test ./...`. For the extended suite use `go test -tags integration ./...`.
  It needs permission to create a temporary schema in the configured database.
- Create a member with `./server create-user alice < password-file` (one line, 12 to 72 bytes).
- Start with `./server`. Set `TLS_CERT` and `TLS_KEY` to PEM paths or terminate HTTPS at a reverse proxy.
  The default listener is `127.0.0.1:8080`. Set `LISTEN` to override. Never expose a plain HTTP listener publicly.

The server initializes its schema at startup. Set `FRIENDS_ONLY=false` for a community-wide feed. By default
only mutual friends see each other's posts after uploading. Each row in `approvals(member, friend)` represents
one person's consent. Setting `members.suspended` to true revokes all sessions. Sessions expire after 30 days.

New prompts use `TIMEZONE` (UTC), `START_HOUR` (9 inclusive), `END_HOUR` (21 exclusive) and `WINDOW_SECONDS` (120).
Scheduled prompts are preserved on restart. The server keeps 30 days ahead and allows five seconds for upload delay.

Set `MEDIA_DIR` to a private, persistent directory (default `media`). Never serve it as static files.
Stop the server to back up PostgreSQL and media together. Operators must provision and monitor disk space.
At 2 MiB per photo, 20 daily contributors use about 2.4 GiB per month before backups and database overhead.
Deletion removes access immediately. Interrupted file cleanup retries automatically.
