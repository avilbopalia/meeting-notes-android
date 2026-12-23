# Meeting Notes — Privacy Policy (draft for store listing)

Meeting Notes is a local-first meeting recorder. This policy describes what
data the app handles and where it goes. **No data is sent to the developer;
there are no analytics, ads, or tracking SDKs.**

## Data stored on your device
- Recordings (audio), transcripts, minutes, action items, bookmarks and
  talking points are stored only in the app's private storage on your phone.
- Offline speech models (~66 MB–1 GB, your choice) are downloaded once from
  Hugging Face / GitHub release servers over HTTPS and kept on-device.
- Your optional AI-provider API key is stored on-device (encrypted where the
  platform supports it) and is only ever sent to the endpoint **you** configure.

## Data sent off-device (only when you use cloud features)
- **Minutes / Ask / live assistant:** transcript text (and, for web-grounded
  answers, the search query) is sent to the AI endpoint you configure in
  Settings (default: OpenCode Go). Nothing is sent if you have not configured
  a provider/key.
- **Web research (optional, on by default):** questions detected during a
  meeting are searched via DuckDuckGo, which receives the query text.
- **Model downloads:** Hugging Face / GitHub see your IP address and which
  model files you download, as with any HTTPS download.

## Permissions
- Microphone: recording and on-device transcription.
- Notifications / foreground service: keeps recording alive screen-off.
- Display over other apps: optional floating Galadriel overlay.
- Calendar (optional): shows your next meeting on Home to prefill talking
  points. Calendar data is read locally and never transmitted.
- Battery-optimisation exemption: requested so long recordings are not killed.

## Your control
Delete any meeting (and its audio) from the app at any time; uninstalling the
app removes all on-device data. Exports you trigger are written to
`Download/MeetingNotes/` on your device or shared via the Android share sheet
you control.
