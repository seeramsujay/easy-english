# Self-hosting

Both servers are optional and fit in free tiers. Without them:

- the **AI Coach** still works — each learner adds their own free Gemini key;
- **calls** show a friendly "add a connection server" screen.

## 1. Signaling server (needed for calls) — Cloudflare Workers, free

```bash
make signaling-test      # optional: run its tests locally first
make signaling-deploy    # logs in to Cloudflare (browser), then deploys
```

Wrangler prints the URL, e.g. `https://easyenglish-signaling.<you>.workers.dev`. Check it:

```bash
curl https://easyenglish-signaling.<you>.workers.dev/health
# {"ok":true,"service":"easyenglish-signaling","version":"1.0.0"}
```

Bake it into the app so calls work out of the box:

```bash
cd android && ./gradlew assembleRelease -PsignalingUrl=wss://easyenglish-signaling.<you>.workers.dev
```

(or put `signalingUrl=…` in `android/local.properties`, or set `SIGNALING_URL` in CI). Learners can
also enter it in **Settings → Advanced → Signaling server**, and **Test server** confirms it.

Opening the worker URL in a browser shows a small tester: enter a room code created on a phone to
talk from your laptop.

**Local development:** `make signaling-dev`, then use `http://10.0.2.2:8787` from the emulator (or
your laptop's LAN IP from a phone). Only debug builds accept plain `http://`/`ws://`.

## 2. TURN server (optional)

Phones on strict networks (some mobile carriers, offices) can't connect directly. If calls time out
with the network hint, add a TURN server in **Settings → Advanced → TURN server** (`turn:host:3478`,
plus username and password). Free options include a self-hosted
[coturn](https://github.com/coturn/coturn) on a free-tier VM. TURN also enables **Hide my IP address**.

## 3. Shared AI coach server (optional) — Vercel, free

Host `api/coach.js` if you want learners to use the coach without their own key.

1. Import the repo into Vercel. `api/coach.js` becomes `https://<project>.vercel.app/api/coach`.
2. Environment variables:
   - `GEMINI_API_KEY`: from <https://aistudio.google.com/apikey> (required)
   - `UPSTASH_REDIS_REST_URL`, `UPSTASH_REDIS_REST_TOKEN`: free Redis at upstash.com. Optional;
     enables a per-device daily limit so a shared key stays inside Gemini's free tier.
   - `COACH_DAILY_LIMIT` (optional, default 50)
3. Build the app with `-PcoachServerUrl=https://<project>.vercel.app/api/coach`.

In **Automatic** mode the app prefers a learner's own key and falls back to your server.

## 4. Release signing

Create `android/key.properties` (git-ignored):

```properties
storeFile=/absolute/path/to/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

or set `EE_KEYSTORE_FILE`, `EE_KEYSTORE_PASSWORD`, `EE_KEY_ALIAS`, `EE_KEY_PASSWORD` in CI. Then
run `make release` (APKs) or `make bundle` (Play Store `.aab`).
