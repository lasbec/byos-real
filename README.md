# Hunlov

Hunlov is a mobile photo-sharing app project built around spontaneous photo check-ins. Its bring-your-own-server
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

See the [Hunlov design guide](design/DESIGN.md) and [Repository Guidelines](AGENTS.md) for guidance.

## Verification

Run `make test` frequently for Go and Kotlin unit tests. The command enforces a three-minute wall-clock limit.
Run `make test-extended` sparingly for major changes or releases. It validates OpenAPI, runs Go vet, exercises
PostgreSQL and checks the Kotlin client and Compose UI against a temporary HTTPS server. The 15-minute limit
includes setup. Both commands use GNU Make and GNU timeout. The extended suite additionally needs Node.js with
npx and the prerequisites in [app/README.md](app/README.md). It requires no emulator or real photos.

## Releases

Open GitHub Actions, select a workflow and choose **Run workflow**. Select **Major** for breaking changes,
**Minor** for compatible features or **Patch** for compatible fixes. Each component starts at 0.1.0, then
increments its own last published version. Check [Unreleased](CHANGELOG.md) for recommended increments.
If publication stops after reserving a version, retry the same run. A different build cannot claim that version.
Test version selection and retries locally with Python 3 using `python3 -B -m unittest discover .github`.

- [Publish app](.github/workflows/checks.yml) runs both suites, builds a debug APK and runs Android lint.
  On `main` it also signs and publishes the [Android release](app/README.md#android-downloads).
  APK artifacts expire after seven days.
- [Publish server](.github/workflows/server.yml) tests and publishes the
  [multi-platform image](server/README.md#server-images) from `main`.
