# Mobile client

The Kotlin Multiplatform client runs its shared Compose UI and tests on the JVM. iOS is pending.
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

## Android

Open `android/` as a Gradle project. The Android build includes the same Kotlin sources from
`src/commonMain/kotlin` as the JVM preview. Use Android SDK platform 36, Build Tools 35.0.0, JDK 17 and
Gradle 8.14.3. Point `ANDROID_HOME` at the SDK. From `app/` run these commands.

- Build a debug APK with `gradle -p android assembleDebug`. Install on a connected device with
  `gradle -p android installDebug` and launch ByosReal. Android 8 or later and both cameras are required.
- Run lint with `gradle -p android lintDebug`. Run shared tests with `gradle jvmTest`.
- On a device, enter the server URL, scan the operator's QR code or share the invitation as plain text.
  Opening an HTTPS invitation in the browser also offers an Android link for the installed app.
  If another account is active, sign out to review the incoming invitation.
  Confirm the origin before creating an account. Allow camera access for capture and notifications for reminders.

If you decline camera or notification access, the app offers a shortcut to system settings.
You can still paste an invitation without camera access. Android Back closes a photo preview or conversation.

CameraX captures the rear photo followed by the front photo. Review both before posting.
The client stores one encrypted session with Android Keystore and refreshes the schedule on foreground updates.
Reminders use local inexact alarms. Device power management can delay them. Opening the app replenishes
the next 30 prompts. Sign out to remove the saved session and cancel reminders before switching servers.
