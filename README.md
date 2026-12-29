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
Run the [client integration test](app/README.md) to exercise the API and Compose screens over HTTPS.
The [Android project](app/README.md) shares the preview UI.
Manage the community through the [server dashboard](server/README.md).

See [Repository Guidelines](AGENTS.md) for contribution guidance.

## Verification

Run `make test` frequently for Go and Kotlin unit tests. The command enforces a three-minute wall-clock limit.
Run `make test-extended` sparingly for major changes or releases. It validates OpenAPI, runs Go vet, exercises
PostgreSQL and checks the Kotlin client and Compose UI against a temporary HTTPS server. The 15-minute limit
includes setup. Both commands use GNU Make and GNU timeout. The extended suite additionally needs Node.js with
npx and the prerequisites in [app/README.md](app/README.md). It requires no emulator or real photos.

[Checks](.github/workflows/checks.yml) runs the unit suite, Android debug build and Android lint on pull requests
and pushes to main. Run it manually for a significant change or push a `v*` tag to include the extended suite and
the two server image architectures. The workflow retains build artifacts for seven days.
Pushes and manual runs on `main` publish a signed APK after the required checks pass.
See the [Android downloads](app/README.md#android-downloads).
