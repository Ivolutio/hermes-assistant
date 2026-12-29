# Android Assistant agent

The dedicated Hermes agent uses internal ID `android-assistant` and display name
**Android Assistant**. It has its own identity, skills, memory and model settings.
It is the intended agent for this Android app, not a replacement for the user's
general Hermes default.

`SOUL.md` defines its persistent behavior. The adjacent skill directory is the
starting point for programmed phone routines. Install/update these files only in
this agent's Hermes home; keep machine-specific credentials and runtime state out
of this repository.

The initial server setup inherits the existing provider/model and copies its
reasoning effort. Provider credentials remain server-side. To change the defaults
later, select **Android Assistant** in Hermes settings, or target it explicitly:

```sh
hermes -p android-assistant config set model.default '<model-id>'
hermes -p android-assistant config set agent.reasoning_effort '<supported-level>'
```

Use the model/provider picker for a provider change; a bare model ID is not a
provider configuration. Reasoning levels only take effect where the selected
model/provider supports them. Session-specific model locks may override agent
defaults until a new assistant conversation is started.

On a multiplexed Hermes API server the Android app can target this agent with
its server URL set to `https://your-hermes.example/p/android-assistant`. Check that
your deployed API server and reverse proxy serve that profile path before changing
the phone's connection. Use this agent's own API key, then start a new assistant
conversation. Do not switch the global sticky profile just to route the Android
app. Both `android-tools` and `android-tools-ingress` must be enabled in this agent,
with `platforms.android_tools.enabled: true`. See the
[Android tools setup](../../docs/android-tools.md).
