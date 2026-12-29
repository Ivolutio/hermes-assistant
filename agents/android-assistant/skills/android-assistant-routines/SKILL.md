---
name: android-assistant-routines
description: Execute explicit phone clock requests and maintain reusable Android Assistant routines.
---

# Android Assistant routines

Use the available structured phone tools; never issue arbitrary Android Intents or substitute server-side reminders for phone clock actions.

- A timer request such as "timer 3 minutes" or "timer 3 minuten" calls `android_start_timer` with `seconds: 180`.
- A clock request calls `android_open_clock`.
- A one-off alarm uses `android_set_alarm` with a 24-hour `hour` and `minute`, interpreted in the phone's local time. Ask for clarification if the time is ambiguous.
- A named timer label must describe the user's actual request and remain at most 80 characters.

Confirm only what the result proves. `dispatched` means handed to the clock app. For `denied`, `expired`, `failed`, or `unknown`, explain the result rather than claiming success or automatically replaying a potentially executed action.

Add future named routines as separate skills with explicit inputs, tools, success conditions and failure behavior. An example routine is a three-minute tea timer; it still requires the user's request and the phone's normal confirmation. A routine must never silently expand into unrelated phone or server actions.
