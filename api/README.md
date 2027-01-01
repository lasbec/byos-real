# Hunlov API

[OpenAPI](openapi.yaml) defines the first authenticated photo flows. Use the configured HTTPS origin at
`/api/v1/`. Never forward credentials across redirects. All responses are private and must not be cached.
Use one server at a time. Discard local credentials, photos and reminders on logout or HTTP 401.
Suspending an account permanently invalidates its current sessions. Unsuspending requires a new sign-in.

Before submitting credentials or resuming a session, GET `/api` without authorization on the selected HTTPS origin.
A 200 response lists positive integer `apiVersions` and optional string `capabilities` (default empty). Use the
highest common version under `/api/vN`. Ignore unknown capabilities and hide unadvertised extensions. The v1
baseline includes the existing versioned operations. Only on 404, accept a valid `GET /api/v1/server` registration
policy as v1 with no extensions. Report failed checks separately from a valid list with no common version. In the
latter case send no account requests. Update the older client or ask the operator to update the server.
The optional `serverVersion` string identifies the running server release for display. If absent, the release
is unknown. Always use `apiVersions` and `capabilities` to determine compatibility.

For each breaking change, publish its replacement version and support both versions for at least 90 days after
compatible app and server releases are available. Announce the retirement date and required actions in release notes.

Send JSON bodies as one UTF-8 document with `Content-Type: application/json`. The maximum body sizes are 4 KiB
for registration and sign-in, 8 KiB for a profile edit and 16 KiB for a comment. Malformed requests return 400.

Check `server` before registration. Usernames are case-sensitive. Invitation links and QR codes encode
`https://host[:port]/join#code`. The fragment holds the URL-safe invitation code. Show the origin to the user
for confirmation. Only `invite` requires and honors a code in the registration body. Each successful new account
uses one registration. A rejected code returns 403 with an `Invitation-Status` header. With `closed`, only
operators can create accounts.

On HTTP 201, sign in automatically by posting the submitted username and password to `session` on that origin.
If sign-in fails, retry sign-in only. After sign-in, fetch `updates` and schedule reminders as usual.
On HTTP 202, wait for the operator to approve the account before signing in.

Require an explicit yes or no for `shareLocality` when registering. Operator-created accounts start with it off.
Return the setting in updates and the owner's profile. Send it on profile replacement. When enabled, a client
may include a single locality name in a daily upload. Never send coordinates or a street address. Omit the
field when permission or lookup fails. Ignore it if sharing is off when publishing. Changing this setting
leaves earlier post names visible under the same access rules as their photos.

In `invite` mode, members with `invitation` can create links with positive validity in 24-hour days and
positive registration limits within the advertised caps. They must use grant `none`. Members with `extended`
can exceed either cap, set either limit to zero for unlimited and grant any one invitation right. Refresh
`invitations` after creating or revoking. Share only the HTTPS link. The grant applies only to new accounts.
Losing rights revokes links the creator can no longer issue. Existing accounts keep their grants.

The optional `incomingRequestCount` and `invitationRight` in `updates` summarize incoming friend requests and
invitation permissions. When absent, derive them from `friends` and `invitations`.

A client holding the current `updates` snapshot in memory may send its ETag in `If-None-Match` on the next
refresh in that session. The server checks authorization and visibility on every request. A 304 confirms the
entire snapshot still applies, including the schedule. A 200 replaces both snapshot and validator. Never persist
the snapshot or reuse a validator across sessions. A server may always return a full snapshot.

Fetch `updates` at sign-in, on launch and on every refresh, even while the feed is locked. Replace the local
schedule with the returned snapshot. All times are Unix seconds in UTC. The latest started prompt stays active
until the next starts. Upload for the displayed prompt only. The server marks a post late if it receives the
complete request after the prompt deadline plus five seconds. The phone clock and camera timestamps do not count.
The optional `capturedAt` is the first shutter time of the submitted pair, in Unix seconds. Replace it on retake.
Display it beside “Late” in the viewer's time zone when available. It is the author's unverified device time.

Until you post for the current prompt, you can select or clear an excuse even after the deadline.
The server saves the last selection on the post. You can remove a published excuse but cannot replace it.

Each account may have one post for the active prompt. Deleting it locks the feed again. A locked feed has no
posts. Once unlocked, it includes your post and posts by eligible members for that prompt. In friends-only
mode both sides must have confirmed the friendship. A photo URL grants no rights. Every download checks these
same rules, with the sole exception that authors can retrieve their own retained photos from earlier prompts.
Unavailable posts and unauthorized access both return 404. Deletion covers both photos.

Clients may reuse decoded front and rear images in memory while the same post remains in the current unlocked
`updates` snapshot. Discard them when the post disappears, the prompt changes, the feed locks or the session ends.
Never persist this image cache or share it between accounts or servers.

Comments and reactions are visible only while both the parent and the responder's own post are visible
in the current feed. Removing either post deletes the reply. A nonblank comment has up to 1000 Unicode
characters. Photo reactions use the same JPEG limits and metadata stripping as daily photos.

RealMojis use five stable numbered slots per server. Each member can save one selfie per slot, with the same
JPEG limits and stripping as a photo reaction. A post can have one RealMoji per responder alongside other replies.
Changing the slot preserves the reply ID. Refresh replies to see the current emoji and selfie version, even on
older reactions. Show a large emoji without a selfie. Otherwise download the current selfie by reply ID with the
same access checks as a photo reaction. The selfie version itself grants no access. Deleting the reply keeps the
saved selfie. Removing the selfie switches all reactions using that slot back to its emoji.

With `todayReactions`, each post in `updates` includes `myRealMoji` only if the viewer has a RealMoji on it.
Return the viewer's selected slot with its current emoji and optional selfie version. Fetch that image from
`realmojis/{slot}`. Setting or deleting the reaction changes the snapshot, including its ETag when present.

Each entry in `memories` includes the server's prompt date. Download `memories/YYYY`, `memories/YYYY-MM` or
`memories/{post-id}` for a ZIP of your retained posts, including those outside the current page. Each post has
flat entries named `YYYY_MM_DD_<post-id>_front.jpg` and `YYYY_MM_DD_<post-id>_rear.jpg` with the stored JPEGs.
A nonempty title adds `YYYY_MM_DD_<post-id>_title.txt` in UTF-8. Append `?camera=front` or `?camera=rear` to
the single-post request for just that JPEG. Discard incomplete downloads if the stream fails.

Validate from this directory with `npx --yes @redocly/cli@2.99.0 lint --extends=minimal openapi.yaml`.
