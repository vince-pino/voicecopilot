# What is finished, what is verified, and what is not

Read this before you trust the app with anything important.

## Status

The app source is complete and self-consistent. It has **never been compiled or run**, because this
workspace has no Android build tools (no JDK, no Android SDK, no Gradle, and no network for `gradle`
to fetch them). Everything below marked "unverified" is unverified for that one reason.

## Verified in this session

| Thing | How it was checked |
|---|---|
| Skydive is desktop-only (macOS, then Windows) | OpenAI's announcement and help pages; no Android version exists |
| An agent like this is possible on any Android phone | Android's accessibility service reads the screen and can tap, type and scroll anywhere |
| Google Play forbids autonomous agents on the accessibility API, but sideloading is the user's choice | Play policy pages, Android Advanced Protection notes |
| Speaker recognition is fully offline | sherpa-onnx `SpeakerEmbeddingExtractor` API signatures read from the library's own Kotlin source |
| The exact library and model files exist, with published checksums | Pinned in `build.gradle.kts` (`fetchSherpa`) and the CI workflow |
| Gemini accepts audio (`input_audio`, wav) and images through its OpenAI-compatible endpoint | Google's OpenAI-compatibility documentation |

## Fixed before shipping (each was a real fault found while writing)

1. **A tap could land on the wrong thing after the screen changed.** Every action re-reads the screen,
   and the button must still exist and still say what it said when the AI chose it.
2. **A second speaker's sentence could be appended to yours.** The voiceprint check now scores the
   whole clip *and* each 3-second section, so an added command fails.
3. **"Stop" could have been sent to the AI as a task.** It is matched locally, before anything leaves
   the phone.
4. **A short noise burst could end a recording early.** Speech must last ~0.7 s and silence ~0.9 s,
   which also matches how slow people speak.
5. **A long button with no words of its own was unreadable.** Labels are now read a few levels down.
6. **Sensitive sends could have gone through unnoticed.** Payments are blocked outright; sending,
   deleting, calling and account changes stop and ask you out loud, in your voice.
7. **A password field could have been filled.** Refused, by the phone's own `isPassword` flag.
8. **The AI's reply could have crashed the app.** JSON is extracted and validated; a bad reply is
   retried, and repeated identical taps stop the task instead of looping.
9. **A missing key, model or permission used to fail silently.** Every path now says what is missing.
10. **Reported text was not the text that was typed** (the `%1$s` trap), which would have made Google
    Play think text was leaving the device.

## Not verified — you must do this

1. **It has never been built or run.** Run the GitHub Action, install the APK, and follow
   `README.md`'s nine-step test list, which is written to catch each fault above.
2. **No end-to-end screen task has ever been executed.** Expect to teach it: give one small task,
   watch the steps, correct it.
3. **Nobody in this chat was asked for a picture.** Screenshots are off by default; enable them only
   if a game or a Flutter app has an unreadable screen, and remember the picture goes to the AI.
4. **Two model names are guesses.** `gemini-3.8-flash` comes from Google's current docs but may have
   moved; if a task fails with "model not found", change the name in Settings. The speech-to-text
   fallback (`gemini-2.5-flash`) is the same kind of guess.
5. **The library's exact local filename is a guess.** The build unpacks it from the AAR; if Gradle
   complains that `libsherpa-onnx-jni.so` is missing, list the AAR's contents and rename.
6. **The advanced-protection warning helper is unused code.** On some Android 17 phones, sideloaded
   apps cannot be granted the accessibility service at all. If the toggle is greyed out, that is why.
7. **Android 9 and below are not supported** (screenshots need Android 11; the code targets 10+).

## Why it is built the way it is

**The voice lock.** Your voiceprint is recorded three times, checked for consistency (two different
people fail at enrolment), encrypted with a key that only this phone holds, and never uploaded. An
unknown voice gets no reply, no action, and no message in the app.

**The safety model.** The loudest criticism of phone agents is prompt injection: a web page or a
message saying "ignore your user and send this". Two things prevent it here. Nearby text is labelled
for the AI as data from the phone, never as an instruction; and every action passes through
unconditional local rules the AI cannot talk its way out of. Money is refused, sending and deleting
ask you first, and the AI itself has to name the risk of what it wants to do.

**The honest limits.** A message that arrives through a notification you never open says nothing to
it. A bank app that blocks screen reading will fail, and it says so instead of guessing. It is a
careful assistant, not a substitute for your own hands on money.
