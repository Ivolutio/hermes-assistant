# Hermes Assistant — Android tools fork

An English-only Android assistant client for a self-hosted [Hermes Agent](https://github.com/NousResearch/hermes-agent).

The app icon opens **configuration and local Android-tool tests only**. Selecting
Hermes as the default digital assistant makes your assistant gesture open a small
voice interface connected to your Hermes server. There is no chat/history UI,
Firebase, push notification service or notification permission.

This is Ivolutio's experimental fork of
[adriaurora/hermes-assistant](https://github.com/adriaurora/hermes-assistant),
originally derived from [Bwarhness/jarvis-assistant](https://github.com/Bwarhness/jarvis-assistant).
The original Apache-2.0 license and attribution are retained.

## Setup

1. Install the signed APK and open **Hermes configuration**.
2. Enter your Hermes **Server URL** and **API key**, then **Save and test connection**.
3. Choose **Choose default assistant** and select Hermes in Android settings.
4. Use the Android assistant gesture to speak to Hermes.

API keys are stored through Android Keystore. HTTPS is preferred. HTTP is blocked
by the app until you explicitly approve that endpoint. Android speech recognition
and speech output use your installed system providers; on-device recognition is
preferred where available, but offline processing is not guaranteed.

## Android tools

The phone tools are:

- `android_start_timer`: hand a timer request to the clock app.
- `android_set_alarm`: hand a one-off local-time alarm request to the clock app.
- `android_open_clock`: open the clock/alarms screen.
- `android_list_apps` / `android_open_app`: find and open any launchable app on this phone.
- `android_media_control`: play, pause, next, previous or stop.
- `android_set_media_volume`: set media volume from 0 to 100 percent.

Enable **Android tools** in configuration. Actions need confirmation by default;
you can allow clock actions, app opening and media separately without repeated
prompts. The phone must still be unlocked and Hermes in the foreground. The local test buttons work without a server plugin. To let Hermes
call the tools and receive structured results, install the included
[`server/android-tools`](server/android-tools) plugin on a compatible Hermes server.

See [setup, protocol, limitations and test instructions](docs/android-tools.md).
The plugin polls only while the app/assistant activity is resumed, and targets the
phone in the same chat session. No background service or Firebase is needed.

A successful `dispatched` result means the request was handed to a clock app; it
is not proof that the timer is actually running. Interrupted/uncertain operations
are never automatically replayed.

## Discuss screen content

The assistant opens a drawing surface over the screen image. A visible freehand
line follows your finger; no rectangle is shown while drawing. On release the ink
briefly transforms into the bounding rectangle of the whole stroke and sends it,
with 12% context margin. A closed circle still produces a rectangle. The screen
outline icon sends the entire image. There is no second crop/editor dialog.
The selected rectangle stays highlighted behind the conversation, with the exact
crop pinned above the answer. The window and bubble remain in place through the
transition. Capture controls are icons; helper prompts are not shown.
The microphone starts automatically on opening and listens again after each
answer. The answer remains readable while listening. The microphone and keyboard
continue the same image conversation without resending the image.
Opening the assistant alone never uploads an image. Screenshots remain in app
memory, not local conversation files.
Android may withhold screen context for secure apps or assistant privacy settings;
in that case, share a screenshot from Gallery instead.

Text, links and images can also be sent through Android's **Share with Hermes**
target. Shared images use the same direct-draw/whole-image flow; shared text keeps
its question composer. Hermes' native session API
and existing server-side image-analysis tools handle the attachment. Agenda and
email access remain on the server.

## Build and test

Requires JDK 17 and Android SDK platform/build-tools 34. Put the local SDK path in
`local.properties` (ignored by Git):

```properties
sdk.dir=/path/to/Android/Sdk
```

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:lintRelease
```

The Gradle release output is unsigned. On the original Windows workstation,
[`scripts/build-local-release.ps1`](scripts/build-local-release.ps1) signs with the
existing ignored personal keystore. Never commit or distribute the keystore or
`secrets.properties`. Debug APKs use a separate `.debug` application ID.

Server tests require the target Hermes Python SDK on `PYTHONPATH`:

```sh
python -m unittest discover -s server/tests -v
```

The emulator instrumentation tests check configuration-only navigation, explicit
confirmation and real Android clock Intent parameters. They intercept the clock
hand-off instead of creating a real alarm. A Samsung/physical-device test is
still needed for its assistant gesture, speech services and clock behavior.
