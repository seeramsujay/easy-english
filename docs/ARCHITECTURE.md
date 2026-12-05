# Architecture

EasyEnglish is a native Android app (Kotlin, Jetpack Compose, Material 3) plus two small, optional,
free-tier servers. Nothing costs money to run.

```
 ┌──────────────── Android app ────────────────┐
 │  Compose screens ── ViewModels ── StateFlow   │
 │        │                                     │
 │  core/settings  (DataStore, Tink key store)  │
 │  core/speech    (SpeechRecognizer, TTS)      │
 │  feature/coach ─────────────┐                │        ┌──────────────────────┐
 │  feature/call ──┐           │ HTTPS          │        │ Google Gemini API    │
 └─────────────────┼───────────┼────────────────┘        │ (learner's own key)  │
                   │ WSS       ├──────────────────────▶ │                      │
                   │           │   or                    └──────────────────────┘
                   │           └──────────▶ api/coach.js (optional, Vercel) ──▶ Gemini
                   ▼
   signaling/ (Cloudflare Worker + Durable Objects)
                   ▲
                   │ WSS: offers, answers, ICE candidates only
 ┌─────────────────┴────── other phone / browser ─┐
 └────────────────────────────────────────────────┘
        ◀════ audio: WebRTC, DTLS-SRTP, peer-to-peer ════▶
```

## App structure

- **One activity, type-safe Navigation Compose.** Routes: Onboarding, Home, Coach, Voice-call lobby,
  Call, Settings (General/Advanced tabs). A guard ignores taps on a screen that is already leaving,
  so a double-tap never opens a screen twice.
- **Manual dependency container** (`AppContainer` in `EasyEnglishApplication.kt`). ViewModels are
  created with `viewModel { … container … }`.
- **State:** each screen has a ViewModel exposing `StateFlow`; screens collect with
  `collectAsStateWithLifecycle()`. Fast-changing values (call timer, mic level) are separate flows
  read by small composables, so only those redraw.
- **Settings** live in Preferences DataStore (`SettingsRepository`). The Gemini key is encrypted
  with AES-256-GCM via Tink, and the AES key is wrapped by an Android Keystore key (`TinkSecretStore`).
- **Progress** (streak, sentences, call minutes) is stored next to settings and only counts real
  practice: a coach exchange, or a call of at least 30 seconds.

## AI Coach

1. `SpeechInput` wraps Android's `SpeechRecognizer` (accent from settings) and streams partial
   results (live captions), mic level, and the final sentence.
2. `CoachViewModel` sends the sentence with the recent history to `CoachClient`, which picks a route
   (`resolveRoute`):
   - **Own key** → `generativelanguage.googleapis.com/v1beta/models/<model>:generateContent`, key in
     the `x-goog-api-key` header, JSON response schema `{correctedText, feedback, reply}`. Unknown
     model → retries with `gemini-flash-latest`.
   - **Coach server** → `api/coach.js` with an anonymous per-install ID as the bearer token (used
     only for its daily quota).
3. The reply is spoken with `TextToSpeech`; the correction is shown under the learner's bubble.
4. The conversation lives in an app-wide `coachSession`, so leaving the screen doesn't lose it.

## Calls

**Signaling server** (`signaling/src/index.js`): one Durable Object per room, using WebSocket
hibernation, so idle rooms cost nothing.

| Message | Direction | Meaning |
| :--- | :--- | :--- |
| `{"type":"welcome","role":"host"\|"guest"}` | server → client | First person in is the host |
| `{"type":"peer-joined","name":"…"}` | server → both | Two people are in; the host creates the offer |
| `{"type":"signal","data":{"sdp":…}\|{"candidate":…}}` | client ↔ client | Relayed verbatim |
| `{"type":"peer-left"}` / `{"type":"full"}` | server → client | Partner gone / room has two people |
| `/match` → `{"type":"matched","room":"M…"}` | server → both | Random matchmaking, then both join that room |

**ntfy fallback** (`NtfySignalingConnector`): used when no server is configured, or automatically
when the server can't be reached at call start (`CallViewModel` tries relays in order; a relay counts
as unreachable only if it fails before sending anything, and a created room keeps its code across
relays). It produces the same events over a public ntfy topic. Rooms use `ee1-<sha256(room code)>`; peers announce with
`hello`/`here`, and the smaller random peer ID makes the offer. Signals are deflated and base64'd
(under ntfy's 4 KB limit) and ICE candidates are batched, so a call uses about 12 messages. Messages
are sent with `Cache: no`. Random matchmaking uses a shared lobby topic: a waiting learner proposes a
room to a newcomer, who accepts the first proposal.

**On the phone** (`feature/call/`):

- `OkHttpSignalingConnector`: the WebSocket client with a 20 s ping.
- `WebRtcEngine` / `WebRtcSession`: built on `stream-webrtc-android`. They provide one audio track
  with echo cancellation and noise suppression, ICE servers from settings, and an optional
  relay-only mode that hides your IP.
- Events travel through a buffered channel, so no ICE candidate is lost before the ViewModel
  subscribes.
- `CallViewModel`: the state machine. Its phases are Matching → WaitingForFriend / Joining →
  Connecting → Connected ⇄ Reconnecting → Ended. It times out after 30 s with a NAT/TURN hint and
  always cleans up the socket, peer connection, audio mode and notification.
- `AndroidCallEnvironment` + `CallService`: switches to voice-call audio mode and routes the
  speaker. A microphone foreground service keeps audio working while you glance at another app.

**SAS verification:** both sides hash their two DTLS certificate fingerprints, smaller one first
(SHA-256 → 4 digits + 4 emojis). WebRTC already encrypts the audio; matching codes prove the
signaling server didn't swap keys. The browser tester uses the same algorithm, and a unit test pins
a cross-checked vector.

## Testing

| Suite | Command | What it covers |
| :--- | :--- | :--- |
| Android unit tests (50) | `make test` | Settings & streaks on a real DataStore, coach client & ViewModel (fake HTTP/speech), call ViewModel state machine, SAS vector, signaling client against a local WebSocket server, ntfy relay against an in-process fake ntfy (+ opt-in live test against ntfy.sh) |
| Signaling server (9) | `make signaling-test` | Runs the Worker in local workerd: roles, relay, full room, leave, ping, matchmaking |
| Coach proxy (4) | `make coach-test` | Mocked Gemini: no paywall, model fallback, validation, outage |
