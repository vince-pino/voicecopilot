# Pilot — voice control for any Android phone

Say **"Pilot, open Settings and turn on airplane mode"** and it does the taps for you.
Only your voice is accepted. Everything happens on your phone except the words and the screen you
are looking at, which go to the AI key you save.

Skydive, the thing this is modelled on, is desktop-only (macOS and Windows). There is no Android
version, so this is the phone equivalent, built from Android's own accessibility tools.

**Read [LIMITATIONS.md](LIMITATIONS.md) first.** The source is complete; it has not been compiled or
run in the place it was written, and that file says exactly what to test.

## Get an APK (no computer needed)

This repository is set up so GitHub builds the app for you.

1. Create a repository and upload these files (GitHub's website can do this: *Add file → Upload
   files*, then drag the whole folder).
2. Optional but recommended: *Settings → Secrets and variables → Actions → New repository secret*,
   name it `GEMINI_API_KEY`, and paste your key from
   [aistudio.google.com/apikey](https://aistudio.google.com/apikey). The build then bakes the key
   into the app, so a fresh install can talk straight away.
3. Open the **Actions** tab, choose *Build Pilot*, press **Run workflow**.
4. When it finishes green, open the run and download the **pilot-apk** file. Unzip it to get
   `app-debug.apk`.
5. Copy the APK to your phone and tap it. Android will ask you to allow installs from that app
   (Chrome or Files): allow it, then install.

## First five minutes on the phone

1. **Open Pilot.** Read the disclosure and agree — this is the notice Android requires for a screen
   agent, and it explains exactly what leaves the phone.
2. **Turn on the screen service.** Your phone's Settings opens. Find **Pilot screen control** in the
   list under *Installed apps* or *Downloaded apps* and turn it on. Accept the system warning.
3. **Save your voice.** You record three short sentences. If two of them sound like different people,
   it refuses — that is the point.
4. **Check the key.** If GitHub had a key, "AI key saved" is already ticked. Otherwise paste your own
   in the box and press *Save*.
5. **Turn on hands-free listening.** A small notification appears, and tapping the floating **🎤**
   button also works at any time.

Then try, in this order:

- Tap **🎤**, say *"open the camera"*.
- Say *"Pilot, open Settings"*, then *"Pilot, go home"*.
- Ask someone else to say *"Pilot, open the camera"* — nothing should happen at all.
- Say *"Pilot, stop"* mid-task.
- Try one thing that matters: *"open Messages and draft hello to mom"*. It types, then asks you out
  loud before sending.

## What it will not do

- **Pay, buy or transfer money.** Blocked, always.
- **Send, post, delete, call or change account settings without asking.** It stops and asks out loud;
  only your saved voice can say yes.
- **Fill a password field.** You type those.
- **Act without you.** No timer, no trigger, no notification watching. Android itself forbids it, and
  so does the design: every task starts with your voice.

## If something is wrong

| What you see | What to do |
|---|---|
| "Turn on the Pilot screen service first" | The service was switched off, or Android 17 Advanced Protection is blocking it. Turn Protection off in Settings → Security, then enable the service again. |
| "That voice is not the owner" every time | Re-record your voice somewhere quiet, holding the phone the same distance away. You can also lower the strictness in code (`VoicePolicy.DEFAULT_THRESHOLD`). |
| "AI model not found" | Change the model name in the app's Settings box. Names change; `gemini-3.8-flash` may have moved on. |
| "Nothing readable on screen" | That app blocks screen reading (banking apps often do). Nothing can be done about it. |
| It taps the wrong thing | Say "stop". Try a smaller task, and use the app's activity log to see what it thought it saw. |
| No floating button | Android 12+ hides overlays from background apps: open Pilot once after it starts listening. |

## Every file

```
VoicePilot/
├─ .github/workflows/build.yml      builds the APK, runs the tests
├─ build.gradle.kts                 downloads + checksum-checks the offline voice library
├─ settings.gradle.kts
├─ README.md
├─ LIMITATIONS.md                   what is verified and what is not: read this
└─ app/
   ├─ build.gradle.kts
   ├─ libs/                         the offline voice library lands here (fetched by the build)
   └─ src/
      ├─ main/AndroidManifest.xml
      ├─ main/assets/speaker.onnx   the voice model is saved here at runtime
      ├─ main/java/com/voicepilot/
      │   ├─ Core.kt                voice matching, speech detection, safety rules, reply parsing
      │   ├─ Platform.kt            offline voiceprint, microphone, AI calls, encrypted settings
      │   ├─ PhoneService.kt        reads the screen, taps, types, scrolls, floating button
      │   ├─ Session.kt             the task loop, voice confirmation, what the AI is told
      │   ├─ ListenService.kt       "Pilot, …" hands-free, stop button in the notification
      │   ├─ Setup.kt               model download, voice enrolment, health check
      │   ├─ MainActivity.kt        setup screen and the required disclosure
      │   └─ ActionReceiver.kt      the Stop button
      ├─ main/res/…                 layout, strings, theme, service config
      └─ test/java/…/PilotTest.kt   tests for everything above that is pure logic
```

## For a real release later

- Replace `signingConfig = signingConfigs.getByName("debug")` with your own keystore.
- Google Play will not allow this app while it uses the accessibility API for a voice agent. Ship it
  as its own download, or keep it private. That is a policy fact, not a bug.
- Register your developer identity for 2027 if you distribute widely; the Android developer
  verification rules start applying to more stores then.

Licence of the offline voice library and model: Apache-2.0 (sherpa-onnx) and CC-BY-4.0 (WeSpeaker
weights) — keep those credits in the app if you publish it.
