// A minimal browser client speaking the same room protocol as the Android app.
// Open the worker's URL on a laptop, enter the code shown on the phone, and talk.
export const TEST_PAGE = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>EasyEnglish Room Tester</title>
<style>
  :root { color-scheme: light dark; --accent: #059669; }
  body { font: 16px/1.5 system-ui, sans-serif; max-width: 520px; margin: 40px auto; padding: 0 16px; }
  h1 { font-size: 22px; margin-bottom: 4px; }
  p.sub { margin-top: 0; opacity: .7; }
  input, button { font: inherit; padding: 10px 14px; border-radius: 10px; border: 1px solid #94a3b8; }
  input { text-transform: uppercase; letter-spacing: 3px; width: 140px; }
  button { background: var(--accent); color: #fff; border: 0; cursor: pointer; }
  #log { margin-top: 20px; padding: 12px; border-radius: 10px; background: rgba(148,163,184,.15);
         font: 13px/1.5 ui-monospace, monospace; white-space: pre-wrap; min-height: 120px; }
  #status { font-weight: 600; }
</style>
</head>
<body>
<h1>EasyEnglish Room Tester</h1>
<p class="sub">Join a room created on the phone. Audio is peer-to-peer.</p>
<form id="join">
  <input id="code" placeholder="CODE" maxlength="12" required autocomplete="off">
  <button>Join</button>
</form>
<p>Status: <span id="status">idle</span> <span id="sas"></span></p>
<audio id="remote" autoplay></audio>
<div id="log"></div>
<script>
const EMOJIS = ["🐱","🚀","🌟","🍎","🎸","🐬","🍕","🎯","💎","🌈","⚽","🌸","⚡","🔔","🍦","🏆"];
const $ = (id) => document.getElementById(id);
const log = (m) => { $("log").textContent += m + "\\n"; console.log("[room] " + m); };
const setStatus = (s) => { $("status").textContent = s; console.log("[status] " + s); };
const params = new URLSearchParams(location.search);
let pc, ws, role;

$("join").onsubmit = (e) => { e.preventDefault(); join($("code").value.trim().toUpperCase()); };
if (params.get("room")) { $("code").value = params.get("room"); join(params.get("room")); }

async function join(code) {
  const mic = await navigator.mediaDevices.getUserMedia({ audio: true });
  const proto = location.protocol === "https:" ? "wss" : "ws";
  ws = new WebSocket(proto + "://" + location.host + "/room/" + code + "?name=" + encodeURIComponent(params.get("name") || "Browser"));
  setStatus("waiting for partner");
  pc = new RTCPeerConnection({ iceServers: [{ urls: "stun:stun.l.google.com:19302" }] });
  mic.getTracks().forEach((t) => pc.addTrack(t, mic));
  pc.ontrack = (e) => { $("remote").srcObject = e.streams[0]; };
  pc.onicecandidate = (e) => e.candidate && send({ candidate: e.candidate.toJSON() });
  pc.onconnectionstatechange = async () => {
    setStatus(pc.connectionState);
    if (pc.connectionState === "connected") {
      const code = await sas();
      $("sas").textContent = "· SAS " + code;
      console.log("[sas] " + code);
    }
  };
  ws.onmessage = async (ev) => {
    const msg = JSON.parse(ev.data);
    log("<- " + msg.type);
    if (msg.type === "welcome") role = msg.role;
    if (msg.type === "full") setStatus("room full");
    if (msg.type === "peer-left") setStatus("partner left");
    if (msg.type === "peer-joined" && role === "host") {
      await pc.setLocalDescription(await pc.createOffer());
      send({ sdp: pc.localDescription.toJSON() });
    }
    if (msg.type === "signal") {
      const d = msg.data;
      if (d.sdp) {
        await pc.setRemoteDescription(d.sdp);
        if (d.sdp.type === "offer") {
          await pc.setLocalDescription(await pc.createAnswer());
          send({ sdp: pc.localDescription.toJSON() });
        }
      } else if (d.candidate) {
        await pc.addIceCandidate(d.candidate).catch((err) => log("ice error " + err));
      }
    }
  };
  ws.onclose = () => log("socket closed");
  setInterval(() => ws.readyState === 1 && ws.send('{"type":"ping"}'), 20000);
}

function send(data) { ws.send(JSON.stringify({ type: "signal", data })); }

function fingerprint(sdp) {
  const m = /a=fingerprint:sha-256 ([0-9A-Fa-f:]+)/.exec(sdp);
  return new Uint8Array(m[1].split(":").map((h) => parseInt(h, 16)));
}

// Same derivation as the app: SHA-256 over both DTLS fingerprints, smaller one first.
async function sas() {
  const a = fingerprint(pc.localDescription.sdp), b = fingerprint(pc.remoteDescription.sdp);
  const cmp = a.findIndex((v, i) => v !== b[i]);
  const [x, y] = cmp >= 0 && a[cmp] > b[cmp] ? [b, a] : [a, b];
  const h = new Uint8Array(await crypto.subtle.digest("SHA-256", new Uint8Array([...x, ...y])));
  const code = (((h[0] << 8) | h[1]) % 9000) + 1000;
  return code + " " + [2, 3, 4, 5].map((i) => EMOJIS[h[i] % EMOJIS.length]).join(" ");
}
</script>
</body>
</html>`;
