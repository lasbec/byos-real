# ByosReal project status

Snapshot of 29 December 2026 at commit `0ca924a`.

The core photo-sharing flow works in the JVM preview against the reference server over HTTPS.
Android device testing is the next milestone. The mobile app is not ready for release.

## Implemented

- The [public API](api/openapi.yaml) covers server discovery, registration, sessions, daily prompts, photo
  uploads and downloads, profiles, friendships, comments, photo reactions and Memories.
- The [Go server](server/README.md) stores application data in PostgreSQL and photos in a private directory.
  Docker Compose supports an existing HTTPS proxy or optional Caddy.
- The browser dashboard at `/admin` manages registration policies, single-use invitations, approval requests,
  account suspension, password resets, recent posts, storage usage, feed visibility and retention.
- The [Compose client](app/README.md) connects to one configurable server at a time. Every feed refresh
  retrieves the schedule. The server plans 30 days ahead and judges complete uploads with five seconds of grace.
- Posting both photos unlocks the current feed. Deleting the post locks it again. Direct photo requests use
  the same visibility rules. Authors retain access to their own archived photos until deletion.
- Android code covers sequential CameraX capture, QR scanning, encrypted session storage and local reminders.
  The JVM preview uses JPEG file selection in place of cameras and does not schedule notifications.

## Last verification

| Check | Result |
| --- | --- |
| `make test` | Passed in 7.6 seconds with dependencies cached. Three-minute limit. |
| `make test-extended` | Passed in 10.4 seconds with dependencies cached. Run sparingly. 15-minute limit. |
| HTTPS integration | Two accounts exchanged photos. Compose published and deleted a simulated capture. |
| Access controls | Tested locked feeds, revoked friendships, suspended sessions and file deletion. |
| Administration | Chromium checks passed at desktop and mobile widths. Invitation QR decoding passed. |
| Hosting | Compose health checks passed. A test account survived a server restart. |
| ARM64 | Server cross-compilation passed. Hardware execution remains unverified. |
| Android | Kotlin compiled against Robolectric and app dependencies using temporary resource identifiers. |

## Next steps

1. Build and lint the Android APK with SDK platform 36 and Build Tools 35.0.0. Only the command-line tools
   were installed locally. SDK license acceptance and platform installation remain pending.
2. Test on a physical Android device against a configured HTTPS server. Check camera switching, image orientation,
   notification delivery after reboot, QR scanning, session restoration and sign-out before switching servers.
3. Exercise backup and restore on representative self-hosted hardware. Operators must provision and monitor disk
   space and back up the database and photos together.
4. Resume iOS work when a macOS development environment is available. Signing and distribution remain open.

For a local walkthrough, follow the [server setup](server/README.md), then run `cd app && gradle run`.
See the [product concept](CONCEPT.md) for the intended release scope.
