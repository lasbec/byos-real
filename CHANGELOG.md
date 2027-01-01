# Changelog

## Unreleased

### App

- Patch — Keep the Friends search field above the navigation bar while scrolling.
- Patch — Start the smaller photo at the bottom right and keep Today reactions on the opposite side.
- Patch — Reuse decoded Today photos in memory across scrolling, tab changes and conversations.
- Minor — Show app and server versions before login and in Profile. Update the server to display its version.
- Minor — Check for Android updates on demand, including previously dismissed releases.
- Patch — Rename the app to Hunlov and refresh the icon, typography and dark theme.

- Minor — Offer Android releases in the app, check server compatibility and open the system installer.
- Minor — Open invitations in registration, sign in after creation and remember previous server logins.
- Minor — Allow choosing an excuse until posting, including after the deadline. Update older servers for this.
- Patch — Keep selfie capture controls above the RealMoji editor.
- Minor — React on Today photos with servers advertising todayReactions. Update the server to enable it.
- Minor — Prioritize requests, count incoming requests and show Invite to eligible members.
- Patch — Keep the posted excuse next to the Late label and capture time.
- Minor — Give Today photos more room, scroll the header and shorten the navigation bar.
- Minor — Confirm registration passwords and briefly reveal typed characters when enabled.
- Minor — Submit Friends searches from the keyboard and use Name alongside Username.
- Minor — Check compatibility before connecting, including legacy v1 servers.
- Minor — Publish versioned Android releases with update metadata.

### Server

- Minor — Expose the running server version publicly as the optional serverVersion field in GET /api.
- Patch — Use Hunlov branding and bundled fonts for administration and invitations.
- Minor — Run versioned database migrations and support backed-up updates through Compose or the admin page.
- Minor — Keep an invitation in its browser tab during Android installation.
- Minor — Accept excuses until posting and allow admins to add shared excuses.
- Patch — Paginate the pending account queue.
- Minor — Include the viewer’s Today reaction, incoming request count and invitation rights in updates.
- Minor — Advertise supported API versions and capabilities at GET /api.
- Minor — Publish versioned images alongside existing build tags and log the server version at startup.
