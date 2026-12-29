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

The initial tools are:

- `android_start_timer`: hand a timer request to the clock app.
- `android_set_alarm`: hand a one-off local-time alarm request to the clock app.
- `android_open_clock`: open the clock/alarms screen.

Enable **Android tools** in configuration. Each action needs confirmation on the
unlocked phone. The local test buttons work without a server plugin. To let Hermes
call the tools and receive structured results, install the included
[`server/android-tools`](server/android-tools) plugin on a compatible Hermes server.

See [setup, protocol, limitations and test instructions](docs/android-tools.md).
The plugin polls only while the app/assistant activity is resumed, and targets the
phone in the same chat session. No background service or Firebase is needed.

A successful `dispatched` result means the request was handed to a clock app; it
is not proof that the timer is actually running. Interrupted/uncertain operations
are never automatically replayed.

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
