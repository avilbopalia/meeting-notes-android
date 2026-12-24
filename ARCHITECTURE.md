# Meeting Notes — architecture

Native Kotlin/Jetpack Compose Android app replacing the omalauncher OWL
`minutes.owl` v1.3. One module (`app/`), since 1.3.1 hardened for data safety.

## Recording pipeline (`service/RecordingService.kt`)

- Microphone foreground service (`START_NOT_STICKY`, never auto-restarts).
  Lifecycle start/stop is serialized (`lifecycleLock`, `startInProgress`,
  `stopRequested`, `sessionToken`): a stop arriving during startup waits for
  startup to finish; a finishing stop cannot `stopSelf()` a newer session.
- Capture thread: `AudioRecord` 16 kHz mono → WAV PCM written first-class on
  the capture thread + AAC (.m4a) beside it as compression, plus Sherpa PCM
  handoff. Read errors back off and terminate the session instead of spinning;
  mic-open failure stops the recording.
- STT: five selectable offline sherpa-onnx models (Settings → Speech recognition,
  each downloaded/repaired independently with exact-size + pinned SHA-256
  verification, storage pre-check, `.part` streaming and cancellation cleanup):
  **Zipformer EN-20M** (streaming, ~66 MB), **IndicConformer Hindi** and
  **IndicConformer Gujarati** (VAD-segmented NeMo CTC, ~198 MB each, language-
  specific vocab masks), **Zipformer Multi-lingual** (~339 MB, upstream fp32
  decoder), and **Parakeet-TDT-0.6B-v2-int8** (~661 MB; `nemo_transducer`
  implementation with energy-VAD segmentation capped at 15 s + throttled partial
  re-decode). Live Zipformer partials are emitted at most every 300 ms, complete
  transcript snapshots at most every 500 ms (avoids O(n²) growth on long meetings),
  decode queues hold up to 60 s of bounded backlog, AAC encoding runs at background
  priority, and speaker diarisation is deferred while another recording is active
  (single low-priority thread). Optional Auto-pick downloads a
  Whisper-tiny int8 spoken-language detector (~103 MB), buffers up to ~4 s of
  speech (sliding the window up to ~12 s if the user starts speaking later),
  then selects a matching downloaded model and feeds the buffered frames to it
  so no speech is lost. Sherpa models decode on a
  dedicated thread fed by a bounded queue — the microphone thread never blocks
  on JNI. Android `SpeechRecognizer` is the text-only fallback (no audio file in
  that mode) with per-session generation tokens so stale callbacks/restarts
  cannot destroy a new session.
- Optional call/media audio mixing (`PlaybackCaptureHolder`,
  `createPlaybackRecorder`): only with headphones connected and fresh
  MediaProjection consent, mic and playback chunks are aligned on
  `elapsedRealtime` and resampled continuously to 16 kHz before mixing.
  Consent is one-shot with a five-minute TTL, synchronized, and cleared on
  stop/failure.
- Pause/resume/stop/bookmark are serialized behind `lifecycleMutex`; session
  tokens gate engine callbacks, participant turns, and playback capture so a
  stale session cannot mutate the next meeting. `onDestroy` detaches resources
  on main and tears down threads/codecs off-main to avoid ANR.
- **Bookmarks**: Home bookmark button during recording inserts a `BOOKMARK`
  participant event at the current offset (live feed + Detail timeline).
- **Pause/resume** (Home bar button): pausing finalizes the current utterance,
  freezes the elapsed clock (paused span excluded → gapless timestamps), and
  the capture thread drains + discards mic frames so nothing is written to
  WAV/STT; resume continues the same session files. Android-STT mode stops/
  restarts its recognizer with a rebased clock.
- Segments flush to Room under a mutex; the watermark advances only after a
  successful insert, and stop awaits pending flushes before finalizing.
- Stop writes the RECORDED row fresh from the DB (endedAt/duration/audioPath),
  then flips that same copy to SUMMARIZING and enqueues `FinalSummaryWorker`.
- Audio truth (1.3.1): WAV is always written; the .m4a replaces it only when
  the encoder confirmed EOS queued + EOS seen + no carry + clean muxer stop.
  Process death is covered at next launch: stale RECORDING rows heal and
  orphaned `meeting-<id>.m4a/.wav` files re-attach to rows with null audioPath.

## Galadriel (live participant)

- Every-segment debounced turns behind the `Summarizer` interface (no overlap,
  30 s backoff after a failed turn). Silent by default; TTS opt-in.
- Wake-by-name: transcript text matching `galadriel|galadrial` arms a summoned
  turn with the following question; answered with the SUMMONED persona, always
  spoken, 12 s echo cooldown. Wake-word (KWS) detection is Phase 2 research.
- Grounding: DuckDuckGo `SearchProvider` (Instant Answer API + HTML scrape,
  10-min bounded cache, ~1 q/s throttle) injects cited snippets into answers;
  malformed Instant Answer responses fall through to HTML, and HTTP calls are
  cancellation-aware through response-body read. Normal turns let the model
  propose `search_query` (two-phase grounded answer); the last-question fallback
  shares a 45-second process-wide `SearchThrottle`. Grounded contributions
  persist numbered sources (`searchSourcesJson`, JSON codec `SearchSourcesCodec`)
  so Detail/Home show clickable source rows and `[1]` citations open the
  matching URL. Settings toggle `webSearchEnabled` (default on).

## LLM (`llm/`)

- One `Summarizer` interface: `summarize`, `participantTurn`, `testConnection`.
- `OpenCodeGoSummarizer`: any OpenAI-compatible `/chat/completions` endpoint
  (default `https://opencode.ai/zen/go/v1`); shared OkHttp client + stable
  session id for the process; cancellation is rethrown (not turned into API
  failure); JSON-mode retry only on response_format rejections.
- `LocalLiteRtSummarizer`: honest stub behind the same interface — fails with
  an actionable message; Settings disables the LOCAL option until implemented.
- Final minutes run in WorkManager with network constraint + backoff.
  Transcripts > 12k chars are summarised chunk-by-chunk (map, ~8k/segment
  groups, rolling accumulation) then consolidated (reduce).

## Data (`data/Entities.kt`, Room v8, schemas exported to `app/schemas/`)

SQLite via Room. Tables: `meetings` (incl. AI title + per-meeting template),
`segments` (incl. speaker label), `summaries`, `participant_events` (incl.
search query + persisted source JSON), `chapters`, `action_items`,
`meeting_points`.
Migrations: 1→2 participant_events; 2→3 aiTitle + chapters; 3→4 action_items
(backfilled from stored FINAL JSON at startup); 4→5 meeting_points; 5→6
`segments.speaker`; 6→7 meeting template + participant event search query;
7→8 participant event `searchSourcesJson` (clickable web sources).
Action items are also replaced on each regenerate. No destructive fallback — a
missing migration path fails loudly instead of erasing the archive. The active
RECORDING meeting cannot be deleted or regenerated from Detail.

API key storage (`ApiKeyStore`): EncryptedSharedPreferences with a private
plain-preferences fallback. Transient keystore failures never delete the
encrypted store; migration uses `commit()` and clears legacy plaintext only
after the encrypted write succeeds; failed encrypted writes mark the fallback
value so a recovered store migrates the newer key instead of losing it.

## UI

Merged Home (record bar + live panels when recording, history when idle),
Detail (Transcript + chapters + speaker labels / Minutes / Galadriel / Ask AI /
Audio; lazy lists; guarded MediaPlayer with inline error; exports on IO),
Settings (Appearance, STT engine + model picker, LLM, battery exemption).
Home also surfaces the next calendar event (optional READ_CALENDAR) to prefill
talking points. A home-screen widget (latest meeting) and Quick Settings tile
(record toggle) are included. Brand ink/amber/teal, no dynamic color.
Release builds are R8-minified with targeted sherpa/Room/enum keep-rules (~28 MB);
signing activates from keystore.properties or RELEASE_* environment variables and
release packaging fails closed without them. Personal sideload builds can opt in
to the debug key with `-PmeetingNotesAllowDebugSigning=true` (see RELEASE-KEYSTORE.txt).
Battery exemption opens the system settings list (or App Info) instead of
requesting the restricted direct-exemption permission. Cleartext base URLs are
limited to localhost/127.0.0.1/10.0.2.2 in both `UrlValidator` and
`network_security_config.xml`.
