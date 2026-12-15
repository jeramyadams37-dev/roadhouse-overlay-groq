# RoadHouse Overlay — offline voice (sherpa-onnx) v9

Built Dec 15, 2026 on the Groq clone (v8, ea7b782) — the installed build.
Package unchanged: com.atothei.roadhouse.overlay.groq, versionCode 9.
NOT pushed. Commit-ready working copy.

## How it works
- Mic tap -> sherpa-onnx streaming Zipformer (en-20M int8) on-device,
  16 kHz mono, endpoint detection, partials shown live.
- Empty/garbage offline result + online -> Android SpeechRecognizer
  cloud fallback. Empty + offline -> "didn't catch that" (no guessing).
- Model (~44 MB) downloads on first mic tap / Settings button to
  app-private storage, progress spoken/shown, .part + rename so a
  dropped connection never leaves a corrupt model. Not in the APK.
- Dictionary cleanup (FED Dictate pattern) on every result, seeded
  AutoHustle/RoadHouse/Spark/DoorDash/Instacart/Petersburg/Greenview/
  Riverton + editable in Settings ("heard = Correct", one per line).
- Settings: offline-voice toggle (default on), model status + download
  button, dictionary editor. Command matching/TTS untouched.

## Files
New: SherpaEngine.kt, SherpaModelManager.kt, VoiceDictionary.kt,
VoiceFallback.kt, app/src/test/.../VoiceLogicTest.kt
Changed: VoiceManager.kt, Prefs.kt, SettingsActivity.kt,
activity_settings.xml, app/build.gradle.kts (sherpa dep via JitPack,
arm64-only, v9, junit), settings.gradle.kts (jitpack repo),
.github/workflows/build-apk.yml (unit-test step before assemble).

## Tests
- Node mirror of dictionary/fallback logic: 12/12 pass.
- JUnit VoiceLogicTest (12 tests) runs in CI before the APK build.
- NOT compiled locally (no SDK here) — GitHub Actions is the compile
  check. Risks: sherpa-onnx v1.13.5 Kotlin API drift, JitPack build.

## Jeramy steps (Termux)
1. Unzip roadhouse-overlay-voice.zip into ~/roadhouse-overlay-groq
   (overwrite), or copy changed files into the existing clone.
2. cd ~/roadhouse-overlay-groq && git add -A && git status
   (verify only the files above; never push from ~)
3. git commit -m "Offline voice: sherpa-onnx streaming + cloud fallback + dictionary (v9)" && git push
4. Watch Actions: unit tests, then APK artifact
   RoadHouse-Overlay-Groq-debug-apk.
5. rm -f ~/storage/downloads/app-debug.apk, download artifact, verify
   fresh date/size (expect bigger than v8 — native libs), install
   over the top (no uninstall; same signing key).
6. Open Settings -> Download offline voice model (~44 MB, do it on
   good signal) -> status "ready".
7. Test: airplane mode ON, tap mic, say "open DoorDash" /
   "what's the weather" — should answer with no signal.
   Airplane mode OFF test again (normal path).
8. If it mishears a name, add "heard = Correct" in Settings dictionary.
