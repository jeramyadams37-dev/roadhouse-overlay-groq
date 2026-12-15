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

## v10 fix (Dec 15, Jeramy report: clipped first words, cut off early,
## apps only opened if visible on screen)
- Pre-roll: mic captures instantly on tap (~4 s buffer) before model
  load; recognizer prewarms at service start.
- Endpoint: 1.5 s trailing silence, 8 s to start, 30 s max, tail flush.
- Apps: any installed app by spoken label (PackageManager), aliases
  (Maps/Messages/Phone/Camera/Settings/Chrome/Gmail), "open app
  drawer" via ACTION_ALL_APPS with home fallback. Manifest <queries>
  launcher intent added. Questions and start-shift/recording/journal/
  timer commands guarded from the generic open/start match.
- versionCode 10. Tests: +10 JUnit (endpoint + app match), node
  mirror 9/9. CI compiles.

## v10 addendum (Dec 15, drag-to-dismiss bubble)
- Drag the floating bubble: X remove target appears bottom-center;
  it turns red and grows when the bubble is over it. Release there
  to remove the overlay (spoken + toast confirmation; bring it back
  via app -> Start overlay). Release elsewhere: bubble snaps to the
  nearest edge and the spot is saved/restored next start.
- Tap (under 24px movement) still starts voice; stationary
  long-press still runs the offer check; drag cancels long-press.
- New: BubbleDragLogic.kt (pure math), ic_close + bg_remove_target
  (+_hot) drawables; Prefs bubble_x/bubble_y. Tests: +5 JUnit
  (BubbleDragTest), node mirror 9/9.

## v10 addendum 2 (Dec 15, bubble icon: Option 12 chrome CB mic)
- Floating bubble now uses Jeramy's chosen chrome CB microphone badge
  (drawable-nodpi/ic_bubble_cb.png, 384px circular-cropped PNG)
  instead of white mic on amber disc. No background disc; the badge
  art carries its own amber ring.
- Listening state: bubble gently pulses (scale 1.0-1.12) while
  listening; stops on command, error, tap-to-stop, or service stop.
- Bubble only: launcher icon unchanged; notification small icon
  stays the ic_mic silhouette (Android requires a flat silhouette).

- Compile fix Dec 15: EndpointConfig takes EndpointRule objects
  (rule1/rule2/rule3), not flat floats. Values unchanged:
  8s no-speech, 1.5s trailing silence, 30s max utterance.

## v11 addendum (Dec 15, "open facebook" heard as "D FACE BOOK")
- Root cause: clipped verb left no "open " for isOpenApp, so the
  command fell through to Groq (which then hit a Helium DNS error).
- Dictionary seeds added: face book/face-book, you tube, whats app,
  tick tock/tik tok, snap chat, insta gram (+ joined forms).
- AppSwitcher.clippedOpenAppName: short utterance (<=4 words) naming
  a known/installed app with clipped-verb/junk prefix ("d facebook",
  "pen face book", "op doordash") or bare name/"facebook please"
  opens the app. Matching is space/punctuation-insensitive.
  Guards: questions, >4 words, casual prefixes ("my facebook"),
  and shift/recording/journal/timer commands never launch apps.
- Package aliases: Facebook/Messenger/Instagram/WhatsApp/TikTok/
  Snapchat/YouTube. Installed labels cached.
- versionCode 11 / 1.0.11. Tests: +6 JUnit (ClippedOpenAppTest),
  node mirror 24/24.
