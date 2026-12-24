# Meeting Notes — native Android app

Kotlin + Jetpack Compose replacement for the omalauncher OWL app `minutes.owl`.
See `ARCHITECTURE.md` for the design and decisions.

## What it does

- **Record** a meeting with live transcription and a sound-level meter.
  - *Sherpa-onnx offline STT* — five selectable models downloaded from Settings:
    Zipformer EN 20M (~66 MB, streaming, default), IndicConformer Hindi (~198 MB)
    and IndicConformer Gujarati (~198 MB, both VAD-segmented NeMo CTC with
    high Indic accuracy), Zipformer Multi-lingual (~339 MB), and Parakeet TDT
    0.6B (~661 MB, offline recognizer with VAD). Every model file is verified
    against an exact size and pinned SHA-256 digest before use; downloads are
    cancellable, space-checked, and written via a `.part` file.
  - *Auto-pick model from audio (optional)* — downloads the on-device Whisper-tiny
    language detector (~103 MB), listens to the first ~4 s of speech (waiting up
    to ~12 s for speech to start), and picks a matching downloaded model
    (English → Parakeet (accuracy) / Zipformer (speed), Hindi → IndicConformer
    Hindi, Gujarati → IndicConformer Gujarati, other supported languages →
    Multi-lingual), falling back to the selected model when detection or the
    matching model is unavailable. Live partial updates are throttled and offline
    clips are capped at 15 s to avoid decode backlog on long meetings.
  - *Android SpeechRecognizer (fallback, Auto mode)* — text-only, sessions restart
    automatically; used until a Sherpa model is downloaded or when selected.
  - Runs screen-off in a microphone foreground service and saves the raw audio
    (WAV always; compressed `.m4a` when AAC encoding finishes cleanly).
  - Optional headphone-only call/media audio mixing uses MediaProjection with
    per-recording consent and a five-minute consent freshness window.
- **Post-stop speaker diarisation** — optional ~28 MB pyannote segmentation +
  WeSpeaker embedding model download; labels transcript segments Speaker 1/2/…
  in WorkManager, names only when spoken.
- **Final minutes** at Stop only: Summary / Decisions / Action items (owner + due only
  when stated) / Open questions / Follow-ups, as structured JSON from your model.
  Endpoint is OpenAI-compatible; default base URL is OpenCode Go
  (`https://opencode.ai/zen/go/v1`), key stored on-device (encrypted where supported).
  Final generation runs in WorkManager with offline retry; long transcripts are
  summarised in chunks. Minutes template Auto is classified from the transcript.
- **Galadriel**, the live AI participant: silent key points/answers while you record,
  or say "Galadriel" + a question to summon her (spoken answer, DuckDuckGo-grounded
  when web research is on in Settings). Normal turns can request a web search via
  the model's `search_query` tool, with a 45-second throttled fallback.
  Persisted web sources appear under grounded answers as numbered clickable
  links matching `[1]`, `[2]` citations (and citations in the answer open the
  matching source).
- **Ask AI across all meetings** (bottom Ask tab) plus per-meeting Ask in Detail,
  transcript-grounded with tappable [Meeting · mm:ss] citations.
- **Library** with title + full-text transcript search, **Detail** with Transcript
  (auto chapters, speaker labels) / Minutes / Galadriel / Ask AI / Audio tabs,
  rename, delete, share, copy, save `.md` to `Download/MeetingNotes/`, share audio.
- **Appearance** — System / Light / Flexoki Light / Dark themes (Flexoki Light uses
  the warm offwhite paper palette), four text sizes, and Sans / Serif / Monospace fonts.

## First-run setup

1. Install the latest built APK (`app/build/outputs/apk/release/app-release.apk`).
2. Settings → Speech recognition → Download an offline model (Wi-Fi). Or skip:
   Auto falls back to Android recognition (text-only). For Hindi/Gujarati use
   **IndicConformer Hindi** / **IndicConformer Gujarati**; optionally turn on
   **Auto-pick model from audio** and download the ~103 MB language detector to
   choose models automatically.
3. Settings → Minutes AI: paste your OpenCode Go key → Save API key →
   Save endpoint & model → Test connection.
4. Record tab → tap mic → allow microphone (+ notifications). Speak to see live
   words; say "Galadriel, …?" to summon a spoken answer.
5. Tap stop → meeting saved → View minutes. Check the Audio tab.
6. Optional: Settings → battery optimisation to open the system exemption flow
   (long recordings need the app unrestricted on aggressive OEM skins).

## Build

```bash
# Personal sideload build signed with the debug key (upgrades in place):
./gradlew :app:assembleRelease -PmeetingNotesAllowDebugSigning=true

# Release-signed build (requires keystore.properties or RELEASE_* env vars):
./gradlew :app:assembleRelease
```

If `./gradlew` is not executable in a fresh checkout, run `chmod +x gradlew`
(or `sh gradlew ...`). The Gradle wrapper jar and the arm64 Sherpa-onnx native
libraries are fetched and SHA-256-verified automatically on the first build.

Release packaging fails closed when no release signing is configured; the
explicit `-PmeetingNotesAllowDebugSigning=true` opt-in is only for sideload
builds that must keep the existing install signature. See `RELEASE-KEYSTORE.txt`.

### Automated releases

Pushing to `main` runs `.github/workflows/android-release.yml`:

1. Runs unit tests and builds a signed minified release APK.
2. If the current `versionName` has not been released yet, tags and releases it; otherwise bumps
   the patch version and `versionCode` in `app/build.gradle.kts` and commits that bump.
3. Pushes the `vX.Y.Z` tag and creates a GitHub Release with
   `MeetingNotes-vX.Y.Z-release.apk`.

Configure these repository secrets once (Settings → Secrets and variables → Actions):

- `ANDROID_KEYSTORE_BASE64` — base64 of `release.jks` (e.g. `base64 -w0 release.jks`)
- `ANDROID_STORE_PASSWORD`
- `ANDROID_KEY_ALIAS` — `meetingnotes`
- `ANDROID_KEY_PASSWORD`

Local builds remain available as a backup and for quick checks.

Host notes: this project's dev environment is an aarch64 proot Linux on the phone.
Google publishes no linux-aarch64 `aapt2`, so the x86-64 `aapt2` runs under
`qemu-x86_64` with an amd64 sysroot, wired via `android.aapt2FromMavenOverride`
in `~/.gradle/gradle.properties` (see `ARCHITECTURE.md`). On a normal x86-64
machine, delete that property and build as usual. JDK 21, SDK platform 35.

Sherpa-onnx: Kotlin API sources vendored from `k2-fsa/sherpa-onnx v1.12.35`
(`app/src/main/java/com/k2fsa/sherpa/onnx/`, Apache-2.0). The official arm64
`libsherpa-onnx-jni.so` + matched `libonnxruntime.so` are downloaded from that
pinned upstream release on the first build (into `app/src/main/jniLibs/arm64-v8a/`)
and verified against fixed SHA-256 digests; the build also restores the Gradle
wrapper jar from its checked-in base64 copy on first `./gradlew` run.

## Known v1 limits

- On-device LLM (LiteRT-LM) is behind the same `Summarizer` interface but remains
  a disabled stub; cloud provider is default.
- Speaker diarisation labels generic "Speaker N" clusters; names are attributed
  only when spoken in the transcript.
- Sideload builds are debug-signed unless release signing credentials are
  provided; R8 minify + resource shrink are ON with targeted sherpa/Room keep
  rules (~28 MB APK).
