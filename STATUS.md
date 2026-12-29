# ByosReal project status

Snapshot of 29 December 2026 after implementation commit `bf1d203`.

The JVM preview works against the reference server over HTTPS. Docker recovery has been rehearsed locally.
Building the Android APK and testing it on a phone are the next milestones. Mobile release readiness is unverified.

## Implemented

- The [public API](api/openapi.yaml) covers server discovery, registration, sessions, daily prompts, photo
  uploads and downloads, profiles, friendships, comments, photo reactions and Memories.
- The [Go server](server/README.md) stores application data in PostgreSQL and photos in a private directory.
  Docker Compose supports an existing HTTPS proxy or optional Caddy. Snapshot scripts back up and restore both stores.
- The browser dashboard at `/admin` covers accounts, invitations, approvals, registration, posts, comments, reactions,
  free space, feed visibility and retention. Operators can search by username and page through results.
- The [Compose client](app/README.md) connects to one configurable server at a time. Every feed refresh checks the
  schedule and visible posts together. An unchanged result can reuse the active session's in-memory snapshot.
- Posting both photos unlocks the feed. Deleting the post locks it again. The same rules protect direct downloads.
  Authors retain access to their own archived photos until deletion.
- The server plans 30 days ahead and judges complete uploads with five seconds of grace. The countdown is an estimate.
  The UI supports photo retries and keeps failed submissions in memory while the relevant screen and session stay open.
- Android code covers sequential CameraX capture, invitation links, QR scanning, encrypted sessions and local reminders.
  The JVM preview uses JPEG file selection in place of cameras and does not schedule notifications.

## Last verification

| Check | Result |
| --- | --- |
| `make test` | Passed in 21 seconds with dependencies cached. Three-minute limit. |
| `make test-extended` | Passed in 16 seconds including OpenAPI, Go vet, PostgreSQL and HTTPS. |
| Sessions | Verified restore, rejection of revoked sessions and sign-out before changing HTTPS origins. |
| Compose | Tested invitation retry in compact dark mode, photo sharing, image retry, commenting and deletion. |
| Server | Tested concurrent uploads, failed commits, interrupted requests, clock changes, privacy and retention. |
| Administration | Tested moderation and paging. Chromium checks passed at two widths, including QR decoding. |
| Docker | Recovered an account and both photos byte for byte. Built Linux AMD64 and ARM64 images. |
| Android | Kotlin compiled against Robolectric and app dependencies with temporary resource identifiers. |
| CI | Workflow passed actionlint locally. Hosted execution remains unverified. |

## Next steps

1. Install Android SDK Platform 36 and Build Tools 35.0.0 after accepting the SDK license. Only the command-line tools
   are installed locally. Build and lint the APK using the [Android instructions](app/README.md#android).
2. Follow the [phone checklist](app/README.md#phone-checklist) against a configured HTTPS server.
3. Exercise deployment and recovery on representative hardware, including ARM64. Monitor disk space and keep
   private backups on separate encrypted storage.
4. Verify the [CI workflow](.github/workflows/checks.yml) on GitHub. Signing and distribution remain open.
5. Resume iOS work when a macOS development environment is available.

For a local walkthrough, follow the [server setup](server/README.md), then run `cd app && gradle run`.
See the [product concept](CONCEPT.md) for the intended release scope.
