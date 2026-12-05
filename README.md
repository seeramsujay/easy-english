<p align="center">
  <img src="assets/logo.svg" alt="EasyEnglish Logo" width="120" height="120" />
</p>

<h1 align="center">EasyEnglish</h1>

<p align="center">
  <strong>Practice speaking English out loud — with an AI coach or a real person. Free forever.</strong><br/>
  No ads · No subscriptions · No account · Open source
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-Jetpack%20Compose-3DDC84?style=flat-square&logo=android" alt="Android" />
  <img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Calls-WebRTC%20P2P-333333?style=flat-square&logo=webrtc" alt="WebRTC" />
  <img src="https://img.shields.io/badge/AI-Google%20Gemini-8E75B2?style=flat-square&logo=google" alt="Gemini" />
</p>

---

## What it does

| | |
| :--- | :--- |
| **🎙️ AI speaking coach** | Tap the mic and talk. Live captions show what you said; the coach replies out loud and shows a gentle, more natural way to say your sentence. Pick a topic (coffee shop, job interview, travel…) or chat freely. |
| **📞 Voice calls with people** | Create a room and share a 6-letter code with a friend, or get matched with a random learner. Audio goes directly phone-to-phone, encrypted end to end, with a 4-digit + emoji code to confirm nobody is listening in. |
| **📈 Real progress** | Daily streak, sentences practiced and call minutes — counted from what you actually do. |
| **⚙️ Settings** | *General*: name, theme (incl. Material You), accent (US/UK/Indian/Australian), voice speed, auto-send, haptics. *Advanced*: AI source, Gemini key & model, creativity, coach server, signaling server, public relay fallback, STUN/TURN, hide-my-IP relay mode, echo cancellation, noise suppression, diagnostics, resets. |

### How it stays free

- **AI Coach** — each learner pastes a **free Google Gemini API key** (about a minute, no card) on first use. The key is encrypted on the phone and only ever sent to Google. Operators can optionally host a shared coach server instead (`api/coach.js`).
- **Calls** — audio is peer-to-peer, so there are no media servers to pay for. Phones find each other through a tiny signaling server on Cloudflare's free tier (`signaling/`), deployed at `easyenglish-signaling.easyenglish-signaling.workers.dev` and built into the app. **If it can't be reached, calls automatically fall back to the free public ntfy.sh relay** (fine for small groups; ntfy.sh allows ~250 messages per network per day, and a call uses about 12).

---

## Repository layout

```
easy-english/
├── Makefile                 # every task is one command — run `make`
├── android/                 # the app (Kotlin, Jetpack Compose, Material 3)
│   └── app/src/main/java/com/easyenglish/app/
│       ├── MainActivity.kt           # navigation + app-wide state
│       ├── EasyEnglishApplication.kt # small manual dependency container
│       ├── core/settings/            # DataStore settings, progress, encrypted key store (Tink + Keystore)
│       ├── core/speech/              # speech-to-text (live captions) and text-to-speech
│       ├── feature/coach/            # Gemini / coach-server client, ViewModel, screen
│       ├── feature/call/             # signaling client, WebRTC, SAS, call service, screens
│       ├── feature/settings/         # General + Advanced tabs
│       ├── feature/home/, onboarding/
│       └── ui/                       # theme and shared components
├── signaling/               # Cloudflare Worker: rooms + random matchmaking (+ browser test client)
├── api/coach.js             # optional shared AI coach server (Vercel)
└── docs/                    # architecture, self-hosting, privacy, low-spec dev guide
```

---

## Quick start

**Needs:** a JDK (any version — Gradle downloads 17), the Android SDK (`ANDROID_HOME` or
`android/local.properties` with `sdk.dir=…`), and Node 22 for the servers. Gradle itself is bundled.

```bash
make            # list every command
make run        # build, install and open the app on your phone/emulator
make check      # everything CI runs: Android tests + lint, server tests, release build
```

The AI Coach works as soon as a learner adds their key. Calls work immediately through the built-in server. To develop against a local signaling server:

```bash
make signaling-dev        # local server on :8787
# then in the app: Settings → Advanced → Signaling server → http://10.0.2.2:8787 (emulator)
```

Open `http://localhost:8787/` on your laptop to join a room from the browser and talk to the phone.

### Ship it

```bash
make signaling-deploy     # one-time: deploys the signaling server to your free Cloudflare account
cd android && ./gradlew assembleRelease -PsignalingUrl=wss://easyenglish-signaling.<you>.workers.dev
```

See **[docs/SELF_HOSTING.md](docs/SELF_HOSTING.md)** for the full checklist (signing, optional coach
server, TURN).

### Build configuration

Read in this order: Gradle property (`-Pname=…`) → `android/local.properties` → environment variable.
Everything is optional; learners can also set both servers in Settings → Advanced.

| Setting | Property / env var | Purpose |
| :--- | :--- | :--- |
| Signaling server | `signalingUrl` / `SIGNALING_URL` | Call server; defaults to the project's Cloudflare Worker. Forks: deploy your own (`make signaling-deploy`) and set this |
| Coach server | `coachServerUrl` / `COACH_SERVER_URL` | Shared AI coach, so learners don't need their own key |
| Release signing | `android/key.properties` or `EE_KEYSTORE_*` | Otherwise release builds use the debug key (with a warning) |

Release builds produce one small APK per CPU type (9–15 MB) plus a universal APK; the Play Store
bundle (`make bundle`) is split automatically. The app keeps the original application ID, so it
installs as an update over the earlier Flutter version.

---

## Documentation

- [Architecture](docs/ARCHITECTURE.md) — how the app, calls and coach fit together
- [Self-hosting](docs/SELF_HOSTING.md) — deploy the signaling server and the optional coach server
- [Privacy & safety](docs/PRIVACY_AND_SAFETY.md) — what leaves the phone, and what doesn't
- [Low-spec development](docs/LOW_SPEC_DEV_GUIDE.md) — working comfortably on an 8 GB laptop
