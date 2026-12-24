# Meeting Notes — Roadmap

Native Kotlin Android meeting recorder (successor to the omalauncher OWL app
`minutes.owl`). Bot-free, phone-native: offline on-device speech recognition,
proactive live AI participant ("Galadriel"), audio kept locally.

**Current baseline:** v1.0.6 (versionCode 31). Update this file when features
change: move items between Implemented and Pending.

## Implemented

### Recording
- Foreground-service recording that works screen-off; instant stop (finalize in background)
- Pause/resume with gapless timestamps (clock excludes paused time; capture discarded while paused)
- Live transcript with partials, timestamps, level meter, timer
- Bookmarks while recording (also while paused); per-bookmark clip export (±15 s)
- Pre-meeting talking points (drafted on Home, saved to the meeting, coverage auto-detected)
- Next-calendar-event card (optional READ_CALENDAR): add as talking point, record now
- Headset mic connected → capture prefers built-in mic; mid-recording plug-in handled via AudioDeviceCallback
- Optional headphone-only call/media audio mixing via MediaProjection with per-recording consent
- Audio priority: mic thread `URGENT_AUDIO`, decode threads high priority, ~1 s AudioRecord buffer; AAC encoder at background priority; live partials throttled; transcript snapshots throttled to avoid O(n²) slowdown; bounded 60 s decode backlog; speaker diarisation deferred while another recording is active

### Speech recognition (offline, on-device) — Settings model picker
- **Zipformer EN 20M** (~66 MB, streaming, fast) — default
- **Parakeet TDT 0.6B int8** (~661 MB, best English accuracy, `nemo_transducer`
  implementation, 15 s energy-VAD segments; preferred over Zipformer when downloaded)
- **IndicConformer Hindi** (~198 MB, VAD-segmented NeMo CTC) — high-accuracy Hindi
  with Devanagari output (replaces the Korean-only model)
- **IndicConformer Gujarati** (~198 MB, VAD-segmented NeMo CTC) — high-accuracy
  Gujarati with Gujarati-script output
- **Zipformer Multi-lingual** AR/EN/ID/JA/RU/TH/VI/ZH (~339 MB, streaming)
- **Auto-pick model from audio** — optional Whisper-tiny language detector
  (~103 MB) classifies the first ~4 s of speech (waiting up to ~12 s for speech),
  picks the matching downloaded model, and still transcribes the buffered speech;
  Whisper's Hindi/Urdu confusion is mapped to the Hindi model
- Android `SpeechRecognizer` text-only fallback (Auto mode before any download)
- Exact-size + pinned SHA-256 verification, storage pre-check, cancellable `.part`
  downloads, corrupt-model Repair flow per model

### Galadriel — live AI participant
- Silent live feed (POINT / QUESTION+answer / SUGGESTION / ACTION) during recording,
  debounced, de-duplicated, persisted; floating overlay bubble over other apps
- Wake-by-name summon: say "Galadriel, …?" → forced spoken answer (TTS), 2.5 s merge,
  10 s timeout, 12 s echo cooldown ("Galadrial" mis-hearing tolerated)
- TTS for normal answers is opt-in (default off); summoned answers always speak
- DuckDuckGo web grounding (free, no key) with citations; toggle in Settings
- Model-driven `search_query` two-phase grounded answers, with a 45-second throttled
  fallback; numbered sources persisted and clickable (`[1]` citations open matching source)

### Minutes, Ask, follow-through
- Final minutes at stop (WorkManager, offline retry): summary / decisions /
  action items (owner+due only when stated) / open questions / follow-ups
- Auto AI titles (set once, never overwrites a manual rename) and auto chapters
- Long-transcript chunked summarization (map-reduce over ~8k-char segment groups)
- Minutes templates: Auto (classified from the transcript), General, Standup, 1:1,
  Decision log, Interview, Sales call; per-meeting picker regenerates
- Action-items center: tracked items from final minutes (backfilled), grouped
  Overdue / Upcoming / No-date / Done, check-off, tap → meeting
- Ask AI: per-meeting (Detail tab) + cross-meeting (bottom Ask tab), transcript-
  grounded answers with tappable [mm:ss] / [Meeting · mm:ss] citations

### Library & Detail
- Merged Home: record bar + live panels while recording, history when idle
- Library search: title/AI-title/date + full-text transcript segment hits
- Detail tabs: Transcript (chapters, speaker labels, jump-to-segment) / Minutes /
  Galadriel (talking-point checklist + timeline + clip export) / Ask / Audio
- Rename, delete, share, copy; exports to Download/MeetingNotes: Markdown, SRT,
  PDF, single-file HTML share page; audio playback + share

### Speaker identification
- Post-stop diarisation (pyannote segmentation + WeSpeaker embeddings, ~28 MB
  download): "Speaker 1/2…" labels in transcript and exports; auto-runs for WAV
  meetings ≤ 30 min, manual "Identify speakers" button otherwise; names only when spoken

### Platform & settings
- Home widget (latest meeting glance, tap opens app) and Quick Settings tile
  (record / stop / resume)
- Appearance: Theme (System/Light/Flexoki Light/Dark), text size S/M/L/XL, font Sans/Serif/Mono
- Battery-optimisation flow (system settings flow, Samsung-aware Unrestricted hint),
  overlay permission flow
- LLM: any OpenAI-compatible endpoint (default OpenCode Go, BYOK encrypted on
  device); shared HTTP client, cancellation-safe, JSON-mode retry scoping

### Reliability, privacy & build
- WAV-guaranteed audio (AAC compressed only on verified clean finish), orphan-audio
  recovery at startup, serialized record lifecycle, flush-after-insert watermark
- Room v8 with non-destructive migrations 1→8 and exported schemas in `app/schemas`
- Release signing fails closed when no release signing is configured; explicit
  `-PmeetingNotesAllowDebugSigning=true` opt-in for debug-signed sideload builds
  (see `RELEASE-KEYSTORE.txt`, `PRIVACY.md`, `store-listing.md`)
- Unit/regression test suite covering exports, minutes parsing, API key storage,
  search sources, web search, model metadata/downloads, URL validation, and templates

## Pending

1. **On-device LiteRT-LM engine** — behind the `Summarizer` interface
   (LOCAL provider currently an honest disabled stub). Needs a model
   hosting/gating decision and on-device performance spike. Effort M–L.
2. **Galadriel Phase 2 — true wake word** — sherpa KWS parallel stream;
   custom keyword token encoding (GALADRIEL/GALADRIAL) needs a generation step.
3. **Galadriel Phase 3 — same-phone call capture** — MediaProjection +
   AudioPlaybackCapture spike (per-session consent; Android 15 stops
   projection on keyguard lock). Effort L.
4. **Instrumented test suite** — Room migration tests against exported schemas
   and Compose UI tests.
5. **Store release keystore** — rotate the local release key before any Play Store
   or external distribution; use `keystore.properties` or CI `RELEASE_*` variables.

## Decisions log

| Decision | Why |
|---|---|
| Sherpa-onnx primary STT, Android recognizer fallback | True offline streaming + screen-off FGS |
| Hybrid LLM: cloud-first (OpenCode-compatible), LiteRT-LM interface-ready | Best minutes quality now; offline path preserved |
| Structured JSON minutes (no tool-calling loop) | Reliable, validatable, cheap to parse |
| Final-only summary (no rolling minutes) | Live Galadriel feed already captures points/actions live |
| Keep raw audio per meeting (WAV-guaranteed, AAC when clean) | Playback, clips, re-transcription, diarisation |
| No diarisation during recording | Post-stop on saved WAV is accurate enough and cheap |
| English-first models, multilingual as downloads | Model size/accuracy trade-off |
| Brand palette over Material dynamic color | Production identity (store-app look) |
| Slim single-row record bar; instant-stop finalize in background | Top block ate half the screen; stop felt slow |
| Summoned Galadriel answers always spoken | Explicit name call is the opt-in; normal answers obey TTS toggle |

## Known limits

- Zipformer transcript is ALL-CAPS (model trait; minutes are normalised by the LLM).
  Parakeet/IndicConformer/Multi models return natural case.
- Auto-pick adds ~4 s of speech (plus language-detector inference) before live
  text begins, with that speech buffered and transcribed afterwards. Whisper-tiny
  sometimes labels Hindi as Urdu; both route to IndicConformer Hindi.
- Build host is aarch64 proot: `aapt2` runs via qemu + amd64 sysroot
  (`~/.gradle/gradle.properties` override) — see `ARCHITECTURE.md`.
- Sideload builds are debug-signed unless release signing credentials are provided.
- Participant/Q&A answers are web-grounded when web research is on; otherwise
  model knowledge, uncertainty-flagged — treat as drafts, verify important facts.
- Live participant calls the cloud API per segment-batch: watch Go quota on long meetings.
- Diarisation: WAV meetings ≤ 30 min only (M4A/long recordings skipped); same-mic
  room audio limits accuracy.
- Overlay bubble needs the "Display over other apps" permission.
