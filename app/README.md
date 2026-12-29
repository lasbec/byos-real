# Mobile client

The Kotlin Multiplatform client runs its shared Compose UI and tests on the JVM. Native builds are pending.
Use JDK 17 and Gradle 8.14.3 in this directory.

- Run the preview with `gradle run`. Enter a trusted HTTPS origin or invitation link. Set `BYOS_SERVER` to
  prefill the address. The preview uses JPEG file dialogs for rear and front cameras in that order. It does
  not persist credentials or schedule device notifications. Only use test images that you intend to upload.
- Build with `gradle build`. Run unit tests with `gradle jvmTest` and checks with `gradle check`.
- Use the IDE's Kotlin formatter. No standalone style linter is configured.
- Run the extended integration check with `./test-server.sh`. It needs Docker, Go, Bash, curl, OpenSSL and keytool.
  This starts an isolated PostgreSQL container and a local HTTPS server, then runs the JVM client against it.
  Set `BYOS_TEST_PORT` to change the default port 18443. The generated certificate is trusted only for this test.

Create a `ByosClient` with a Ktor engine. Call `signIn` with an HTTPS origin such as `https://photos.example.org`,
a local username and password. Sign-in fetches the first schedule and feed. Call `refresh` on every update,
including after publishing or deleting. Supply JPEG bytes from both cameras and the displayed prompt start to
`publish`. Sign out before connecting to another server. The caller owns and closes the engine.
