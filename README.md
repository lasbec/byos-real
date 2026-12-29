# ByosReal

ByosReal is a mobile photo-sharing app project built around spontaneous photo check-ins. Its bring-your-own-server
model lets users choose which compatible server the app connects to. Server operators can self-host the reference
backend, and developers can implement the public interface independently.

| Component | Purpose |
| --- | --- |
| [API specification](api/README.md) | Defines the contract clients and servers implement. |
| [Reference backend](server/README.md) | Implements the contract for self-hosting. |
| [Mobile app](app/README.md) | Connects to a compatible server configured by the user. |

The first working flow covers local sign-in, daily schedules, private photo uploads and feed access.
Run the [client integration test](app/README.md) to exercise the API over HTTPS with two accounts.
The [Android project](app/README.md) shares the preview UI.
Manage the community through the [server dashboard](server/README.md).

See [Repository Guidelines](AGENTS.md) for contribution guidance.
