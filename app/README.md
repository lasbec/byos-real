# Mobile client

The Kotlin Multiplatform client runs its shared Compose UI and tests on the JVM. iOS is pending.
Use JDK 17 and Gradle 8.14.3 in this directory.
Run `../design/fonts.sh` before building to bundle Erode and Recia. See the [design guide](../design/DESIGN.md).
Both clients fall back to a system serif if the local files are missing.
Export the stacked SVG at 784 × 704 in each color scheme and the icon at 192 × 192 into `app/brand/`.

- Run the preview with `gradle run`. Enter a trusted HTTPS origin or invitation link. Set `BYOS_SERVER` to
  prefill the address. The preview uses JPEG file dialogs for both cameras in the selected order. It does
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

In Memories, use the download icon beside a prompt date. Save either JPEG or a ZIP of that post, month or year.
Dates follow the server's prompt calendar. Choose a destination and keep the app open during the transfer.

Find the installed app version and build number at the bottom of Sign in, Create account or Profile.
The JVM preview shows `dev`. Entering an HTTPS origin checks the server version before sign-in.
Older servers show `Server version unknown`. A failed check keeps the last known version for that origin.

## Android

Open `android/` as a Gradle project. The Android build includes the same Kotlin sources from
`src/commonMain/kotlin` as the JVM preview. Use Android SDK platform 36, Build Tools 35.0.0, JDK 17 and
Gradle 8.14.3. Point `ANDROID_HOME` at the SDK. From `app/` run these commands.

- Build a debug APK with `gradle -p android assembleDebug`. Install on a connected device with
  `gradle -p android installDebug` and launch Hunlov. Android 8 or later and both cameras are required.
- Run lint with `gradle -p android lintDebug`. Run shared tests with `gradle jvmTest`.
- On a device, enter the server URL, scan the operator's QR code or share the invitation as plain text.
  Open an HTTPS invitation in the browser and choose **Open in Hunlov**. If you need the app, choose
  **Download Android APK**, install it and return to the same tab. Reloading that tab keeps the invitation
  when session storage is available. If the code is missing, reopen the original invitation.
  If another account is active, sign out to review the incoming invitation.
  Invitations open Create account. Confirm the displayed server before registering, or choose
  **Already registered? Log in** to sign in on that server without using the invitation.
  Allow camera access for capture and notifications for reminders.

The fullscreen ZXing scanner uses a portrait SurfaceView and requests continuous autofocus on the rear camera.
On a Fairphone 6 with /e/OS, check that the preview and frame are upright. Move from a distant object to a server
URL code at arm's length, then move closer until it fills the frame. Check that the preview sharpens and the code
scans. Repeat with an invitation. Reopen the scanner and press Back to check the previous form is unchanged.
Also check for yellow artifacts on a Pixel 9a.

Enter a username and password and choose Yes or No for locality sharing. Expand **Advanced settings** to
set a display name, bio or camera order. Registering signs you in and starts reminder setup unless the account
needs approval. If automatic sign-in fails, retry **Sign in** with the same account.

You can change locality sharing under Profile. With sharing enabled,
posting asks Android for approximate location and uses its geocoder. Only the locality name goes to the
Hunlov server. If permission or lookup fails, the post goes through without a name. Switching sharing off
does not remove names from existing posts. The JVM preview has no location provider.

If you decline camera or notification access, the app offers a shortcut to system settings.
You can still paste an invitation without camera access. Android Back closes a photo preview or conversation.

CameraX starts with the front camera by default. Wait for the preview, tap, then switch to the next view.
Tap again or wait five seconds for automatic capture. Resume restarts the countdown. Review both before posting.
If the second camera fails, Retry keeps your first photo.
After a successful sign-in, Android remembers the server address and last username for that server.
Use the **Previous servers** arrow in the address field to fill both in. This history survives sign-out
and restarts. It contains no passwords, invitation codes or session tokens.

The client stores one encrypted session with Android Keystore and refreshes the schedule on foreground updates.
Reminders use local inexact alarms. Device power management can delay them. Opening the app replenishes
the next 30 prompts. Sign out to remove the saved session and cancel reminders before switching servers.

## Android downloads

At launch and when returning to the foreground, the app checks the official GitHub release at most every six
hours. A failed check can retry after one hour. **Check for updates** beside the versions always requests the
latest release, including a dismissed one. Select **Update** to check the selected server, download the
versioned APK and open Android's installer. A known API mismatch prompts for confirmation. A missing or
unreachable server does not block the download. Dismissing a release hides only that version code.

If Android asks, allow installs from Hunlov and confirm the update. Android checks the existing signing key.
After a failed transfer, use **Retry**. To verify the flow, install a previous signed release, check the
progress and installer, and confirm the new version opens with the same account.

Each signed APK includes an adjacent `byos-real.json` asset with `version`, `versionCode` and `apiVersions`.

- [Download the latest APK from main](https://github.com/lasbec/byos-real/releases/latest/download/byos-real.apk).
- Find [earlier APKs](https://github.com/lasbec/byos-real/releases) under `android-vX.Y.Z` or `android-main-*`.

`Publish app` publishes after the unit tests, Android lint and APK builds pass in a manual run on `main`.
Version codes equal the workflow run number plus one. Keep the workflow filename, release titles and tags intact.
Only a higher run number advances the latest APK. The signed APK and `byos-real.json` share a release.
The JSON lists `version`, `versionCode` and `apiVersions`. Update the API list in `.github/release.py` with the app.
Install newer builds over a release signed with the same key. Switching from an APK signed with a different key
requires uninstalling it first, which removes the local app data.

To set up signing, run `keytool` from JDK 17 and `gh` from an authenticated checkout with repository admin access.
Create and back up the PKCS#12 keystore outside the checkout. Use the same keystore and password for future builds.

```sh
keytool -genkeypair -storetype PKCS12 -keystore "$HOME/byos-real-android.p12" \
  -alias byos-real -keyalg RSA -keysize 3072 -validity 10000
base64 < "$HOME/byos-real-android.p12" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEYSTORE_PASSWORD
```

Enter the keystore password when prompted by `gh secret set`. Once both repository secrets are set, run `Publish app`
on `main` from the Actions tab to publish the first APK.

## Phone checklist

After reviewing the SDK license, run `sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"`.
Use a phone with USB debugging authorized. Check `adb devices`, then build, lint and install as above.
Use a test community with HTTPS, a second member and photos intended for testing.

1. Open a single-use invitation in the browser, then in Hunlov. Check the displayed origin before registering.
   Also try scanning a QR code and pasting a server URL. Confirm a used invitation cannot register another member.
2. Decline camera permission and return through settings. Check the rear and front photos in portrait and landscape,
   cancel a retake, then post. Confirm both members must post to see each other and be mutual friends by default.
3. Toggle connectivity while viewing a photo and sending a comment. Retry after reconnecting.
   Check a photo reaction, then delete the daily post and confirm that the feed locks.
4. Allow notifications, open the app to sync the schedule, reboot and wait for a prompt. Check the reminder opens
   the app, including after power saving. Record any delay relative to the server's prompt time.
5. Relaunch after closing the app. Confirm it restores the original session. Open an invitation for another origin,
   sign out and verify old photos and reminders are gone before continuing with that server.
