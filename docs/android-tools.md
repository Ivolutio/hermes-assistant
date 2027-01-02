# Android tools test build

This fork is an assistant client, with a configuration screen rather than a chat app.
The launcher opens connection settings, default-assistant setup and explicit local
Android-tool tests. The assistant gesture opens a small, transient voice surface.
All app-owned interface text is English. User speech, Hermes responses and Android's
own permission/clock screens retain their own content and system language.

## Automatic session recovery

The assistant starts a clean session when its configured server, profile path or
API key changes. Previous local conversations are saved separately; their history
and model overrides are not sent to another connection.

If the server explicitly rejects a session as `session_not_found`, the app creates
a replacement and resends the current request once. This works with HTTP errors,
stream error frames and the non-streaming transport. A second rejection ends the
attempt instead of creating a retry loop. Cancelling or starting another turn
invalidates the old attempt's callbacks.

After any response/tool activity, or on an ambiguous disconnect, the app does not
automatically replay the request. This prevents a potentially executed timer or
alarm from being repeated. Authentication failures still require a valid API key;
session recovery cannot repair an unavailable server or invalid credentials.

There is no Firebase, notification service, notification permission, push receiver
or WorkManager dependency. The phone polls for tools only while a Hermes activity
is **resumed**. Nothing runs as an always-on microphone or background tool executor.

## Available tools

| Tool | Arguments | Android destination |
| --- | --- | --- |
| `android_start_timer` | `seconds` (1–86400), optional `label` | `AlarmClock.ACTION_SET_TIMER` |
| `android_set_alarm` | `hour` (0–23), `minute` (0–59), optional `label` | `AlarmClock.ACTION_SET_ALARM`, phone's local time |
| `android_open_clock` | none | `AlarmClock.ACTION_SHOW_ALARMS` |
| `android_list_apps` | none | Current phone's launcher catalog |
| `android_open_app` | `package_name` from catalog | Fresh locally resolved launcher Intent |
| `android_media_control` | `action`: play/pause/next/previous/stop | Android media keys |
| `android_set_media_volume` | `percent` (0–100) | Android media stream volume |

Each action defaults to **Allow once** on the unlocked phone. The configuration
screen can persistently allow clock, app-opening and media categories separately.
These switches do not bypass unlock, foreground, session, expiry or replay checks.
Local action tests still require confirmation. Reading the launcher catalog has
no action prompt; enabling Android tools explicitly allows that catalog to be
shared with the configured server. It refreshes on foreground/session changes and
every 60 seconds while active. App labels are data; ambiguous app names must be clarified.

No arbitrary Intent, URI, component, non-catalog package, shell command or
accessibility automation is accepted. Result `dispatched` means Android accepted the hand-off;
it does **not** prove that the timer is running or that an alarm is scheduled.
`unknown` must never be treated as a reason to retry automatically.

The authenticated `device.apps` RPC atomically replaces a device's bounded app
catalog (up to 1,000 launchable packages). It permits a 128 KiB body; other RPC
operations keep their 8 KiB limit. Catalogs are device-scoped and removed on
revocation/stale cleanup. Model calls can only read the single recently polling
phone bound to that exact session. App opening revalidates the package against
the phone's fresh launcher catalog immediately before execution.

The assistant directly supports drawing over its screen image. Any stroke becomes
visible freehand ink while the finger is down. On release it briefly converts to
its bounding rectangle plus 12% context margin and is sent once automatically.
The whole-screen icon is an explicit send action too. Tiny taps and opening the
assistant do not send images. There is no additional crop/confirmation dialog;
the answer bubble supports typed/spoken follow-up in the same session. The source
screen, selected border and exact cropped-image preview remain visible after
submission and during follow-up. The capture action is an icon, not a text button.
The automatic image-analysis instruction is sent to Hermes but not displayed as
the user's transcript. The top drawing instruction is also omitted.
Images from the Android share target use the same flow; plain shared text retains
its question composer. Images use a native multimodal `message` array
in the existing session chat API, including its single safe missing-session
recovery. Local history stores text only, never image base64. Image inputs are
bounded before decoding, encoded to JPEG at up to 1600 pixels on the longest
edge, and uploaded only after a deliberate stroke or whole-screen send action. Android's secure
window and assistant screen-context restrictions remain in effect. There is no
MediaProjection service or notification listener.

Screenshot requests explicitly use the active voice interaction service. The
assistant hides its own bubble while requesting a fresh frame, supports screenshots
arriving before or after `onShow`, and accepts late frames after a bounded timeout.
An old activity cannot clear a newer share's capture token. If Android withholds
the screenshot, the app provides retry, assistant privacy settings and an image
picker. Screenshot access is a user-controlled Android assistant privacy setting;
the app never writes it itself or bypasses a protected app's screenshot policy.

Automatic listening begins when the assistant opens, including its drawing mode,
and resumes after spoken answers. It pauses for sending/thinking/speaking rather
than recording its own TTS. Previous answer text and the selected image stay in
view when follow-up listening starts. Closing/backgrounding the assistant still
stops recognition; there is no background microphone or notification service.

## Try the APK without installing a server plugin

1. Install the signed APK and open **Hermes configuration**.
2. Enable **Android tools**.
3. Use **Test 30-second timer**, **Test alarm in two minutes**, or **Open clock**.
4. Review the confirmation and choose **Allow once** or **Decline**.

These are real Android actions after approval, explicitly labeled local tests.
They do not require a Hermes connection and do not simulate server tool calls.

## Install the Hermes plugin

For the dedicated **Android Assistant** agent, also install
`server/android-tools-ingress/` beside `android-tools/` in that profile's
`plugins` directory. This small native platform adapter exposes the SDK broker
through Hermes' existing profile-aware platform event endpoint. It creates no
listener, background service or additional model tools.

```sh
hermes -p android-assistant plugins validate ~/.hermes/profiles/android-assistant/plugins/android-tools-ingress
hermes -p android-assistant plugins enable android-tools-ingress
hermes -p android-assistant config set platforms.android_tools.enabled true
```

The app first calls `POST /api/platforms/android_tools/events`, relative to the
configured server URL (including `/p/android-assistant`). The adapter verifies
only that agent's own `API_SERVER_KEY`. Use that profile's key in the app; the
general profile key is not the Android Assistant key. A reverse proxy must pass
the profile path and Authorization header. An unavailable endpoint (404/503)
falls back to the original SDK route for older single-profile installations.
Authentication or network failures are never retried through another route.

Both transports use the SDK plugin's same profile-local SQLite mailbox. Keep the
two plugin folders together. After a key rotation, reconnect just the
`android_tools` adapter so it captures the new key. Agent identity, model settings
and routines are documented in [the agent setup](../agents/android-assistant/README.md).

The server package is `server/android-tools/`. It uses the official Hermes Python
SDK (`hermes_sdk.Plugin`, `ToolCall` and `plugin.http_route`), not a new server or
an OpenAI assistant-response parser. A Hermes installation with the Python SDK
and authenticated plugin HTTP routes is required. The contract tests were checked
against upstream commit `80e1e943e539699f9792630a804dce47c54f43c1`.

On the machine running **your** Hermes profile, copy the folder to:

```text
~/.hermes/plugins/android-tools/
    plugin.yaml
    __init__.py
    broker.py
```

For a non-default profile, use its own Hermes home. Then use that installation's
plugin commands:

```sh
hermes plugins manifest ~/.hermes/plugins/android-tools --check
hermes plugins validate ~/.hermes/plugins/android-tools --require-sdk
hermes plugins enable android-tools
```

Restart/reload that gateway using its normal maintenance procedure. Enable the
`android-tools` toolset for `api_server` if you have saved custom tool selections.
Do not install this folder as an Android or ChatGPT plugin. No production gateway
is restarted by the APK or the build script.

The existing Hermes listener serves `POST /plugins/android-tools/rpc` **behind its
API_SERVER_KEY check**. Do not mount the handler as an unauthenticated standalone
route or forward it through a proxy that bypasses Hermes authentication. If a
reverse proxy allowlists routes, allow this path on the same origin as the API.

Configure the same HTTPS server URL and API key in the app, save and test, then
enable **Android tools**. Choose Hermes as the default Android assistant. Say:

* "Use android_start_timer to start a timer for 180 seconds."
* "Use android_set_alarm to set an alarm for 07:30."
* "Use android_open_clock to open my clock."

The plugin only targets the single foreground phone bound to **that exact Hermes
chat session**. It cannot select another device by a model-supplied ID. Multiple
phones in one session, stale presence, a missing plugin or a mismatched session
fail closed. It does not expose phone controls to unrelated CLI/Telegram sessions.
Session rollover on a particular Hermes installation must be checked in a live
integration test; the SDK mock tests do not simulate the complete gateway engine.

## Delivery and replay behavior

1. The app registers through the authenticated route and encrypts the returned
   device credential in Android Keystore-backed storage, scoped to endpoint/key.
2. Foreground polling advertises the current session and fetches a 45-second request.
3. The phone checks the allowlist, arguments, session, expiry, user approval,
   foreground activity and lock state.
4. It durably reserves the request ID before asking the server for a single-use
   execution claim. A cancellation/expired request cannot be newly claimed.
5. It hands a fixed Intent to Android, saves the outcome and ACKs it to the plugin.
6. A repeated request returns the saved receipt. A process death in the uncertain
   hand-off interval leaves `unknown`; it never automatically launches a second timer.

Changing endpoint/key disables the tool opt-in in the configuration UI. Every
pending request is checked again after approval and after the network claim.
Disabling tools stops polling and attempts to revoke the current registration.
The broker stores devices, hashed device secrets, commands and results in SQLite
under the SDK's profile-scoped `services.data_dir`. Retired command records are
pruned on registration. Local execution receipts are retained in app-private
storage; this initial build does not provide a receipt/history viewer.

## Verification

```sh
# Requires the target Hermes checkout/installation (including SDK) on PYTHONPATH.
python -m unittest discover -s server/tests -v
```

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:lintRelease
```

The Android instrumentation suite exercises the configuration-only launcher,
confirmation and real Android Intent extras. It intercepts the clock hand-off
instead of scheduling an actual alarm. Run it on a disposable emulator:

```sh
./gradlew :app:connectedDebugAndroidTest
```

Server tests use the real public SDK and a durable mailbox, but do not boot a
production Hermes gateway or call an LLM. Device-specific assistant gestures,
recognition/TTS provider behavior and Samsung Clock acceptance still require a
physical-device test. The requested phone installation remains skipped.
