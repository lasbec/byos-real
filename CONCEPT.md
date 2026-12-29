# ByosReal

ByosReal is a mobile photo-sharing app for private communities. Once a day, everyone on a server gets a prompt to share a moment using both phone cameras. Each community chooses who runs its server and where its photos live.

The first release focuses on daily photos and interactions within each community. Public discovery feeds, chat, and gamification are outside its scope.

## Bring your own server

The app signs in to one server at a time. Users sign out before switching servers. Each server manages its own accounts, friendships, daily prompts, posts, and archive.

Users choose a server by entering its URL, scanning a QR code, or opening an invitation link. On invitation-only servers, new members enter an invitation code or use a link or QR code that includes it. They sign in with a username and password local to that server. ByosReal requires no central account or notification service.

## The daily photo

1. Each server picks one random time per day within a time range set by its administrator. It calculates the schedule 30 days in advance.
2. The app syncs the server's schedule on launch and whenever it checks for updates and schedules local notifications on the device.
3. Users capture a front-camera photo and a rear-camera photo for one post. The posting window defaults to two minutes. The server judges timeliness when it receives the complete upload, allowing a short grace period. Users can still post afterward, and the feed marks late posts.
4. Each user can have one post per prompt. Posting unlocks the feed until the next prompt. Deleting the post locks the feed again. Members can comment and respond with photo reactions.

Users have profiles, can add friends, and can revisit their own posts in **Memories**, subject to the server's retention policy.

## Community settings

The backend serves a web interface where administrators can suspend users, issue invitations, review registration requests, moderate content, check storage usage, and configure the server. All administrative tasks are available through the browser without installing the mobile app.

| Setting | Options |
| --- | --- |
| Registration | Invitation only (default), open, administrator approval, or accounts created by administrators only |
| Feed visibility | All server members or friends only, subject to the daily posting requirement |
| Daily prompt | Configurable time range and posting window (two minutes by default) |
| Photo retention | Unlimited by default, with an optional automatic deletion period |

HTTPS protects data in transit. Members trust their server operator with stored photos, which the operator can access.

## Architecture

ByosReal follows an API-first approach. The public specification is the source of truth for client-server behavior. Developers should be able to build a compatible server for the official app or an alternative client for the reference server using the specification alone.

| Component | Technology and responsibilities |
| --- | --- |
| [API specification](api/README.md) | OpenAPI in YAML. Versioned REST endpoints under `/api/v1/` use HTTPS and JSON. Photos use `multipart/form-data` for uploads and the appropriate image MIME type for downloads. |
| [Reference server](server/README.md) | Go backend, PostgreSQL for application data and media references, and a local directory for photos. Go HTML templates and HTMX power the administration interface. |
| [Mobile app](app/README.md) | Kotlin Multiplatform and Compose Multiplatform share application logic and UI across Android and iOS. |

The app combines pull-to-refresh with periodic polling while active. Daily reminders use the locally stored schedule independently of feed updates. Remote push notifications are a possible future extension.

## Hosting and distribution

The reference server targets private deployments on a Raspberry Pi, NAS, home server, or VPS. Docker Compose runs the Go backend and PostgreSQL. Operators can use an existing reverse proxy for HTTPS or enable Caddy through an optional Compose configuration. Operators are responsible for provisioning and monitoring storage. Backups must cover both PostgreSQL and the media directory.

Planned distribution channels are Google Play, the Apple App Store, and direct Android APK downloads through GitHub Releases.

## Implementation proposals

The following details are candidates for evaluation during implementation.

- Refresh the feed on launch and after sign-in. Poll every 30 seconds in the foreground and use HTTP ETags to avoid downloading unchanged data.
- Capture the two photos in quick succession to support devices that can only use one camera at a time.
- Serve the administration interface at `/admin` with vanilla CSS and locally bundled assets.
- Publish Docker images for AMD64 and ARM64.
