<p align="center">
  <img src="docs/images/icon.png" alt="Aria" width="112" height="112" />
</p>

<h1 align="center">Aria for Android</h1>

<p align="center">
  <strong>Your business phone line, on your Android phone.</strong><br/>
  Part of <a href="https://github.com/5060-Solutions/aria">Aria</a>, the softphone for every device, by <a href="https://5060solutions.com">5060 Solutions</a>.
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.solutions5060.aria"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="72" /></a>
</p>

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/play-in-call.webp" alt="Crystal-clear calls: an encrypted call with Amelia Chen" width="190" /></td>
    <td align="center" width="25%"><img src="docs/images/play-call-waiting.webp" alt="Call waiting, handled: a second call with Decline, End and Answer, and Hold and Answer" width="190" /></td>
    <td align="center" width="25%"><img src="docs/images/play-messages-thread.webp" alt="Business texting: a thread with Amelia Chen" width="190" /></td>
    <td align="center" width="25%"><img src="docs/images/play-move-to.webp" alt="Switch devices mid-call: Move this call to a desk phone or Aria on Mac" width="190" /></td>
  </tr>
</table>

## What it does

Aria puts your business extension on your Android phone. Calls ring like ordinary phone calls, with a full-screen incoming call and the system's own call handling, and they go out on your business number, not your personal one.

- **Calls that feel native**: Android Telecom integration and push, so calls ring even when the app is closed
- **Encrypted calls**: the padlock appears only when the call audio really is encrypted (SRTP)
- **Call waiting, conference and transfer**: hold and answer, swap, merge into a three-way call, transfer
- **Move a live call** to your desk phone or computer, or pull one from them, without hanging up
- **A call that comes back** after a move that could not finish rings as the other party with "Your call is coming back" (the PBX marks it `X-Aria-Returning`), on the phone and the watch
- **Business texting** (SMS and MMS) on the numbers assigned to you
- **Visual voicemail**
- **QR setup**: scan the code from your administrator, nothing to type
- Material 3 design; English, Spanish, German and French; light and dark
- **One-to-one video** with a private preview and a separate Share video button
- **Searchable settings** for calls, account details, security and codec preferences
- **Privacy** with app lock, encrypted history and recordings, and an option to require encrypted calls

<table>
  <tr>
    <td align="center" width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/dialer-dark.webp" /><img src="docs/images/dialer-light.webp" alt="The dialer" width="190" /></picture><br/><sub>Dialer</sub></td>
    <td align="center" width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/in-call-two-calls-dark.webp" /><img src="docs/images/in-call-two-calls-light.webp" alt="Two calls, one on hold, with Complete transfer" width="190" /></picture><br/><sub>Two calls and transfer</sub></td>
    <td align="center" width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/voicemail-playing-dark.webp" /><img src="docs/images/voicemail-playing-light.webp" alt="The voicemail list with one message playing" width="190" /></picture><br/><sub>Visual voicemail</sub></td>
    <td align="center" width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/contacts-dark.webp" /><img src="docs/images/contacts-light.webp" alt="Contacts with search" width="190" /></picture><br/><sub>Contacts</sub></td>
  </tr>
</table>

**Requires** Android 8.0 or later and an extension on an Aria PBX, such as [AriaRoute](https://ariaroute.com), the hosted cloud PBX from 5060 Solutions. Your administrator gives you a setup QR code or link.

## Choose an outgoing line

To add a second line, open **Settings → Account → Add account** and sign in to the other extension. The menu changes to **Accounts** once you have more than one. Every connected line can ring, whichever one you use for outgoing calls.

With two or more accounts, tap **From** above the keypad to choose the line for new calls. Aria remembers your choice after restarting. With one account, the picker disappears automatically.

Incoming calls show a name or number. With several accounts, **On Support** tells you which line rang. A private call has no number, contact photo or callback action.

Returning a call from **History** uses the line that rang. If Sales and Support both have extension 204, returning a missed call on Support uses Support and keeps the SIP destination when available. Your **From** choice for the next new call stays the same.

<table>
  <tr>
    <td align="center"><img src="docs/images/outgoing-lines.png" width="212" alt="Two connected lines in the outgoing call picker on Android" /><br/><strong>Choose before you call</strong></td>
    <td align="center"><img src="docs/images/calling-accounts.png" width="212" alt="Accounts settings on Android with two extensions and Add account" /><br/><strong>Manage your accounts</strong></td>
  </tr>
</table>

You can hold one call and answer another across lines. To merge calls or complete an attended transfer, use the same account for both calls. Voicemail, messages and the paired watch stay with the primary account. Adding a line requires a PBX and push gateway with multiple-account support.

## Move to a new Android phone

<img src="docs/images/restore-on-a-new-phone.png" align="right" width="172" alt="Restore on a new phone enabled in Android Account settings" />

On the old phone, open Aria while signed in. In **Settings → Account** (or **Accounts**), look for **Restore on a new phone**. When you see that your lines are ready, use Android’s device setup to copy your apps directly or restore an encrypted Google backup. Keep the old phone signed in until you’ve checked the new one.

Aria tries to sign in during setup and tries again the first time you open it. Eligible lines get new registrations so they can all ring. When Android transfers the app settings too, Aria restores your outgoing line, language, appearance, codec order, video and voice preferences. If you switched off **Set up watches automatically**, that choice carries over with your settings. A watch still needs a fresh pairing. If you used app lock, set a screen lock on the new phone before restoring. Android may ask for microphone, notifications or other permissions again.

This requires a Google Play build on Android 9 or later, compatible Google Play services and an AriaRoute account with server support. Cloud transfer needs Android backup and a screen lock. A direct phone transfer also works when encrypted cloud backup is unavailable. Sign in manually for accounts on other servers, or if Android could not transfer a key. The setting can be switched off at any time.

Android’s [Restore Credentials](https://developer.android.com/identity/sign-in/restore-credentials) supplies one key for the app. The server checks each line again before returning its current configuration. The app backup excludes passwords, login tokens, call history, recordings, messages and watch pairing. Signing out clears the key and requests revocation on the server.

<br clear="both" />

## For businesses

Aria is free for personal and other non-commercial use. Businesses can get per-seat commercial licenses, branded and custom builds, and [AriaRoute](https://ariaroute.com), where Aria is at its best. Write to [sales@5060solutions.com](mailto:sales@5060solutions.com).

Aria is also on [macOS, Windows and Linux](https://github.com/5060-Solutions/aria) and [iPhone](https://github.com/5060-Solutions/aria-ios).

---

# Development

Native Android softphone built with Jetpack Compose, Android Telecom ConnectionService, and Firebase Cloud Messaging. Uses [aria-mobile-core](https://github.com/5060-Solutions/aria-mobile-core) (Rust via UniFFI) for SIP signaling and RTP media.

## Implementation notes

- **Telecom integration** -- a self-managed ConnectionService: every call, incoming and outgoing, is a Telecom connection, so the system arbitrates audio focus, routing and other calls
- **FCM push** -- high-priority data messages are reported to Telecom, which raises one full-screen, call-style incoming notification with Answer and Decline actions
- **Event-driven call state** -- call state comes from the engine's event handler and is mirrored to the Telecom connection and the UI; nothing polls
- **Full dial pad** -- Material 3 design with haptic feedback
- **Mid-call controls** -- mute, hold, DTMF keypad, blind transfer, and audio routing (earpiece, speaker, headset, Bluetooth) through Telecom
- **Encryption indicator** -- the call screen shows whether media was actually negotiated as SRTP
- **Contacts integration** -- search and call from Android contacts
- **Call history** -- recorded when a call ends, including missed, declined and transferred calls
- **Voicemail** -- list, play, mark read and delete messages through the Aria PBX API
- **Messages** -- business SMS/MMS on the numbers assigned to the seat: conversations with unread state, threads with delivery status and the server's error, photos, a segment counter, tap-to-call numbers, live refresh over the PBX event socket, and an SMS push that opens the thread
- **Hold for me** -- on an outgoing call, the call screen's overflow menu offers to wait on hold and ring you when a person answers: choose what they hear (silence, a short message, or an AI assistant that shows you what they say), follow the wait from an ongoing notification and an in-app card, and rejoin or hang up. The default greeting is in Settings, and a missed pickup's notification opens a banner with Call again. Everything is hidden unless `GET /api/v1/me` lists `hold_for_me` in `features`
- **Bluetooth proximity** -- opt-in (Settings → Calls & video → Call handoff, off by default, Android 12+): while the app is open or a call is up, the phone advertises the PBX-issued rotating token and scans for the user's other devices, per the PBX's `docs/ble-proximity.md`, so a call can be offered on a nearby device. No service of its own; the permissions are asked for only when it is turned on
- **Provisioning** -- scan an `aria://provision` QR code; the endpoints are shown for confirmation before sign-in, and signaling defaults to TLS
- **On-device transcription** -- opt-in, with transcripts encrypted at rest (arm64 builds with `AI=1`)
- **Splash and icon** -- AndroidX Splash Screen API; adaptive icon with monochrome (themed) layer

## Finding a setting

Open **Settings** from the bottom bar or the navigation rail. Search for **Opus** to open codec preferences, **DND** for Do Not Disturb or **camera** for video calls. Back returns to your results.

Open **Account** for connection details and sign-out. If your company directory supports photos, **Your photo** lets you change your picture or confirm its removal.

## Audio codecs

Opus, G.711 µ-law and G.711 A-law are enabled by default. To add G.722
wideband audio, enable it in **Settings → Advanced → Codecs** and move it below Opus.
G.722 uses 16 kHz audio with an 8 kHz RTP clock. Existing codec choices
stay in place after an upgrade. G.729 is also available on compatible routes.

## One-to-one video

Video is off by default. Turn on **Video calls** in **Settings → Calls & video** and use the video
button beside Call on the keypad or choose a video answer inside the app. Ordinary
answers keep the call audio-only. Both phones and any anchoring PBX relay
must agree on video. An audio-only answer keeps the voice call connected.

**Preview camera** opens a local preview after permission. Only **Share
video** sends camera frames. **Stop video**, dismissing the panel, hold
and leaving the foreground stop sharing. Returning to the call needs a
new Share action. Check the encryption label on the video panel.

CameraX and MediaCodec handle H.264 constrained baseline at level 3.1 and VP8 when the device has compatible encoders and decoders. The camera targets 640 × 360 or 360 × 640 at up to 24 fps.
Build with [Aria Mobile Core](https://github.com/5060-Solutions/aria-mobile-core) and regenerate
bindings and native libraries together. For example, from this checkout
run `RUST_DIR=../aria-mobile-core AI=0 ./build-rust.sh debug`.

`CodecPictureTest` exercises both codecs in portrait and landscape. `PreviewConsentTest` uses the emulator camera to check local preview, sharing and stopping. Use a physical phone to measure heat and battery.

## Requirements

- Android SDK 36 (minSdk 26 / Android 8.0+)
- Android Studio Ladybug or later
- JDK 17 or 21 for Gradle (Android Studio's bundled JBR works; Gradle 8.11 does not run on JDK 24)
- Rust toolchain with Android targets:
  ```bash
  rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
  ```
- Android NDK (set `ANDROID_NDK_HOME`)

## Building

### 1. Build the Rust core

```bash
./build-rust.sh        # SIP only
AI=1 ./build-rust.sh   # with on-device transcription on arm64
```

This cross-compiles `aria-mobile-core` (at `../aria-mobile-core`, or wherever `RUST_DIR` points: `RUST_DIR=~/src/aria-mobile-core ./build-rust.sh release`) for all Android ABIs into `engine/src/main/jniLibs/`, and regenerates the UniFFI Kotlin bindings with the settings in `uniffi-android.toml`. The native libraries are not committed, so run this before the first build; the generated bindings are committed and must match the libraries they were built with.

### 2. Build the APK

```bash
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew assembleDebug
```

Unit tests and lint:

```bash
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew :app:testDebugUnitTest :app:lint
```

Or open in Android Studio and run.

### 3. Release build

```bash
./build-rust.sh release
./gradlew :app:bundleRelease      # app/build/outputs/bundle/release/app-release.aab
./gradlew :app:assembleRelease    # app/build/outputs/apk/release/
```

Release builds are minified with R8 and resource shrinking (`app/proguard-rules.pro`
explains every rule), ship one `libaria_mobile_core.so` per ABI (arm64-v8a,
armeabi-v7a, x86_64), and put the core's native symbol tables in the bundle for
Play's crash symbolication.

**Version.** `ariaVersionName` / `ariaVersionCode` in `gradle.properties` are the
single source of truth (Settings shows `BuildConfig.VERSION_NAME`). Bump
`ariaVersionCode` for every Play upload, or override per build:
`./gradlew :app:bundleRelease -PariaVersionCode=42`.

**Release signing.** Without signing material the release outputs are unsigned.
To sign with the Play upload key, either create a gitignored `keystore.properties`
in the repo root:

```properties
storeFile=/absolute/or/repo-relative/path/upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

or set `ARIA_KEYSTORE_FILE`, `ARIA_KEYSTORE_PASSWORD`, `ARIA_KEY_ALIAS` and
`ARIA_KEY_PASSWORD` (environment variables win over the file). All four must be
present or the build stays unsigned. `keystore.properties`, `*.jks` and
`*.keystore` are gitignored; never commit them.

### 4. Firebase Setup

1. Create a Firebase project at console.firebase.google.com
2. Add an Android app with package `com.solutions5060.aria`
3. Download `google-services.json` to `app/`
4. The FCM token is auto-fetched and used during device registration


**Uploading to Google Play.** Aria’s official phone builds include AI Voice.
On a trusted release machine, set `ARIA_MOBILE_STORE_TOOLS` to the absolute
path of the approved store scripts directory. Use Python 3.12 or later and
clean checkouts of the app, core and store tooling. Ordinary local builds,
Wear OS and projects using a different application ID can build independently.

```sh
scripts/play-release.sh --dry-run                  # inspect the release target
scripts/play-release.sh --track internal           # prepare, sign and upload
scripts/play-release.sh --skip-core --track alpha  # reuse a matching store project
scripts/play-upload.sh path/to/app.aab             # verify and upload a signed bundle
```

The release script prepares an isolated phone project with the matching
native libraries. `--skip-core` checks the prepared project’s source revisions
and library hashes. Both upload paths verify the final phone bundle before
sending it to Play. A missing or incomplete package stops the upload.
A conflicting submission under review also stops the release.

Check the release state without uploading a bundle or opening a Play edit.

```sh
scripts/play-upload.sh --release-status --track production
scripts/play-upload.sh --release-status --track wear:production
```

The columns show track, release name, version codes, and review state. Use
`internal` or `wear:internal` to check tester access. Look for `PUBLISHED`
on the intended track. A previous release can still be public while an
update is in review. After a rejection, `NOT_SENT_FOR_REVIEW` means Google
saved the change and requires you to [send it for review in Publishing
overview](https://support.google.com/googleplay/android-developer/answer/9859654).
Check the pending changes before submitting them.

After a policy rejection, check for the affected version on every configured
track, including custom tests. Run the audit when no other release tool is
using the same Play account. Track discovery opens and discards a temporary
[Play edit](https://developers.google.com/android-publisher/edits), which
can invalidate another open edit for that account.

```sh
scripts/play-upload.sh --audit-version 47
```

The columns show the track, configured rollouts and release summaries.
The command exits with 3 when a complete check finds the version, 0 when
it is absent and 1 when the inspection is incomplete. Check any `UNKNOWN`
result in Play Console. The audit never uploads a bundle or commits an edit.

Compare the two Play-generated base APKs offline before a watch rollout.
Use the **published** phone version from the release summary and the
candidate watch version. Select the signed base APK for each, with the
same delivery channel that users will receive. Set `ANDROID_HOME` or pass
`--sdk` for an Android SDK with Build Tools and Command-line Tools installed.

```sh
python3 scripts/verify-play-companions.py phone/base.apk watch/base.apk
```

This checks the [Data Layer requirements](https://developer.android.com/training/wearables/data/overview),
the companion declaration, capabilities, listener filters and message paths.
Exit 0 means the static checks passed, 1 flags a mismatch and 2 means the
check could not finish.

For a Wear submission, run the check again with Play credentials configured.
This reads the production release summary without creating an edit. It
rejects a phone APK that is only in testing, in review, or rejected.

```sh
python3 scripts/verify-play-companions.py phone/base.apk watch/base.apk --require-published-phone
```

Check every version in `publishedPhoneCodes`. Play can mark a partial or
halted rollout as [published](https://developers.google.com/android-publisher/api-ref/rest/v3/applications.tracks.releases).
Confirm that the phone update is available to all intended users before
submitting the watch. Verify signing key rotation and sign-in on paired hardware.

Before releasing Wear OS, install the public phone build from Google Play
and confirm that **Settings → Watch** is available. Check setup on a small
and a large round watch with notifications both enabled and disabled. After
reinstalling Aria on a previously paired watch, search phone Settings for
**Set up again** and confirm the watch name. If discovery fails, tap
**Refresh** after reconnecting. Verify incoming and outgoing calls on a
paired device and keep reviewer sign-in steps in Play Console.

The release script asks Play for the next version code. With no explicit track, a
checkout without a release tag goes to internal testing, `v1.2.0-beta.3`
selects closed testing (`alpha`), and `v1.2.0` creates a production draft.
A tag sets the version name. The script leaves `gradle.properties` unchanged.

It needs a Google Cloud service account with the Google Play Android Developer
API enabled, invited in Play Console under *Users and permissions* with release
rights for this app. Keep its JSON key at
`~/.config/aria/play-upload/service-account.json` or point
`ARIA_PLAY_SERVICE_ACCOUNT` at it. The upload key comes from the usual signing
settings above, falling back to `~/.config/aria/play-upload/keystore.properties`.
The uploader uses bash, curl, jq and openssl. If Play requires a first-release
draft, complete that rollout in Play Console.

### Wear OS

Aria for Wear OS 4+ needs a paired Android phone for setup. After setup, the watch registers directly with your PBX. The PBX must support `wearos`. AI Voice runs on the phone.

1. Install or update Aria on your Android phone and your watch from the same Google Play channel. Sign in on the phone and unlock Aria. The watch uses your primary account.
2. Open Aria on the watch. If the phone needs the companion app, tap **Open Play** to open its listing on the phone. If the watch asks you to reconnect, check the phone connection first.
3. Leave **Set up watches automatically** on for automatic setup. To start it yourself, tap **Set up** on the watch and approve the Aria notification on the phone. You can also open **Settings → Watch** on the phone and tap **Set up**.
4. On Home, **Incoming calls pending** means the watch is paired and can dial while it sets up incoming call alerts. Keep it online and allow notifications. Once it says **Ready**, test an incoming call with the phone out of range.

A new phone has to establish its own watch pairing. The watch keeps its own device registration while it sets up alerts, including if Aria closes and opens again.

For local builds, both apps must have the same application ID and signing certificate. A debug watch app cannot connect to a Play-signed phone app.

```sh
./gradlew :wear:assembleDebug     # wear/build/outputs/apk/debug/wear-debug.apk
./gradlew :wear:bundleRelease     # wear/build/outputs/bundle/release/wear-release.aab (unsigned without the upload key)
```

To try it on an emulator, create a Wear OS AVD (API 33 or newer), start it, then:

```sh
adb install wear/build/outputs/apk/debug/wear-debug.apk
```

To release, run the same script with `--wear`. It uses the `wear:` tracks (`wear:internal` by default, `wear:alpha` for a beta tag, `wear:production` as a draft) and the same version-code flow as the phone, so the two never share a code. `AI` must be unset. `--dry-run` prints the track, Gradle task and bundle path without a key, Gradle or Play; `scripts/test-play-release.sh` checks it.

```sh
scripts/play-release.sh --wear --dry-run
scripts/play-release.sh --wear --track internal
```

Publish the compatible phone app before rolling out the watch. Check the actual Play downloads on a paired phone and watch, including a clean install and a phone update.

The uploader checks for a watch manifest and the native calling engine on both ARM targets before opening a Play edit. To check a built bundle offline, run `python3 scripts/verify-wear-bundle.py wear/build/outputs/bundle/release/wear-release.aab`.

Run `./gradlew :wear:connectedDebugAndroidTest` on a dedicated round emulator at 192 dp and 228 dp. The large text tests temporarily change the emulator font size. They check the initial rows against the round display, scroll through each screen and verify that tapping the bezel cannot trigger a hidden Sign out button.

The Wear OS form factor must be opted in once in Play Console (*Release > Setup > Advanced settings > Form factors*) before the first Wear release. On the first real upload, a person should confirm that `edits.tracks.list` includes the `wear:` tracks; if it does not, stop and report it instead of uploading.

## Architecture

```
engine/src/main/kotlin/com/solutions5060/aria/
  bridge/uniffi/                  -- UniFFI-generated Kotlin bindings (from build-rust.sh)
  service/                        -- AudioBridge, AudioSessionGate, GatewayTokenRenewal, GatewayDeviceId, DnsServers
  originate/                      -- OriginateRefer, OriginatePushOffer

app/src/main/kotlin/com/solutions5060/aria/
  AriaApplication.kt              -- App init, notification channels, phone account
  MainActivity.kt                 -- Compose entry point, notification Answer action
  call/
    CallManager.kt                -- Owns the call: engine events <-> Telecom connection <-> UI state
    CallStateMapping.kt           -- Pure engine-state -> Telecom/UI mapping
    AudioRoutes.kt                -- Telecom audio routes / call endpoints -> UI options
    IncomingCallNotifier.kt       -- The incoming-call notification (full-screen intent)
    TelecomAccount.kt             -- Self-managed PhoneAccount
  service/
    AriaConnectionService.kt      -- Telecom ConnectionService and Connection
    AriaFirebaseMessagingService.kt -- FCM: incoming-call pushes, token refresh
    EngineManager.kt              -- Builds and registers the engine from the saved account
    AudioBridge.kt                -- AudioTrack/AudioRecord with AEC, NS, AGC
    IncomingCallService.kt        -- Foreground service while a call is connected
    PbxApiClient.kt               -- Aria PBX REST API (login, devices, voicemail)
  history/                        -- Call history model, recording rules and storage
  provisioning/                   -- QR payload parsing and validation
  voicemail/                      -- Voicemail API model and repository
  security/                       -- Encrypted preferences, sensitive clipboard
  ui/
    permissions/                  -- Contextual runtime-permission helpers
    AriaApp.kt                    -- Navigation + call screen overlay
    call/CallScreen.kt            -- Call UI (renders CallManager state)
    dialer/, contacts/, history/, voicemail/, settings/, transcripts/
    theme/Theme.kt                -- Material 3 + dynamic color
```

## Permissions

| Permission | Purpose |
|-----------|---------|
| `INTERNET` | SIP/RTP network traffic |
| `RECORD_AUDIO` | Microphone for calls (asked before the first call) |
| `READ_CONTACTS` | Contacts screen (asked on the Contacts tab) |
| `CAMERA` | Provisioning QR scanner and local video preview, requested when you choose either action |
| `MANAGE_OWN_CALLS` | Self-managed ConnectionService |
| `FOREGROUND_SERVICE_PHONE_CALL` / `FOREGROUND_SERVICE_MICROPHONE` | Active call service |
| `POST_NOTIFICATIONS` | Incoming call notifications (asked after sign-in, with the reason) |
| `USE_FULL_SCREEN_INTENT` | Lock screen call UI |

## Ecosystem

| Component | Repository |
|-----------|-----------|
| Desktop softphone | [aria](https://github.com/5060-Solutions/aria) |
| RTP media engine | [rtp-engine](https://github.com/5060-Solutions/rtp-engine) |
| Push gateway | [aria-push-gateway](https://github.com/5060-Solutions/aria-push-gateway) |
| Mobile core (Rust) | [aria-mobile-core](https://github.com/5060-Solutions/aria-mobile-core) |
| iOS app | [aria-ios](https://github.com/5060-Solutions/aria-ios) |
| **Android app** | **aria-android** |

## License

Proprietary: free for personal and other non-commercial use; commercial use needs a license from 5060 Solutions ([sales@5060solutions.com](mailto:sales@5060solutions.com)). See [LICENSE](LICENSE).
