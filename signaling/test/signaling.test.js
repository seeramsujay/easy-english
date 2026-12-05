// Starts the worker with `wrangler dev` (local workerd, no Cloudflare account) and drives it
// with Node's built-in WebSocket client.
import { spawn } from "node:child_process";
import { after, before, test } from "node:test";
import assert from "node:assert/strict";

const PORT = 8790 + Math.floor(Math.random() * 100);
const HTTP = `http://127.0.0.1:${PORT}`;
const WS = `ws://127.0.0.1:${PORT}`;
let server;

before(async () => {
  server = spawn("npx", ["wrangler", "dev", "--port", String(PORT), "--ip", "127.0.0.1"], {
    cwd: new URL("..", import.meta.url),
    stdio: "ignore",
    detached: true,
  });
  for (let i = 0; i < 120; i++) {
    try {
      if ((await fetch(`${HTTP}/health`)).ok) return;
    } catch {}
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error("wrangler dev did not start");
});

after(() => {
  try {
    process.kill(-server.pid);
  } catch {}
});

/** Opens a socket and returns helpers that await the next message of a given type. */
function client(path) {
  const ws = new WebSocket(WS + path);
  const inbox = [];
  const waiters = [];
  ws.onmessage = (e) => {
    const msg = JSON.parse(e.data);
    const i = waiters.findIndex((w) => w.type === msg.type);
    if (i >= 0) waiters.splice(i, 1)[0].resolve(msg);
    else inbox.push(msg);
  };
  const closed = new Promise((r) => (ws.onclose = (e) => r(e.code)));
  return {
    ws,
    closed,
    send: (obj) => ws.send(JSON.stringify(obj)),
    next(type, ms = 5000) {
      const i = inbox.findIndex((m) => m.type === type);
      if (i >= 0) return Promise.resolve(inbox.splice(i, 1)[0]);
      return new Promise((resolve, reject) => {
        waiters.push({ type, resolve });
        setTimeout(() => reject(new Error(`timed out waiting for ${type}`)), ms);
      });
    },
  };
}

const code = () => "T" + Math.random().toString(36).slice(2, 8).toUpperCase();

test("health endpoint answers", async () => {
  const body = await (await fetch(`${HTTP}/health`)).json();
  assert.equal(body.ok, true);
});

test("serves the browser tester", async () => {
  const html = await (await fetch(`${HTTP}/`)).text();
  assert.match(html, /EasyEnglish Room Tester/);
});

test("first joiner hosts, second is guest, both learn each other's names", async () => {
  const room = code();
  const a = client(`/room/${room}?name=Asha`);
  assert.equal((await a.next("welcome")).role, "host");
  const b = client(`/room/${room}?name=Ben`);
  assert.equal((await b.next("welcome")).role, "guest");
  assert.equal((await a.next("peer-joined")).name, "Ben");
  assert.equal((await b.next("peer-joined")).name, "Asha");
  a.ws.close();
  b.ws.close();
});

test("signals are relayed only to the other peer", async () => {
  const room = code();
  const a = client(`/room/${room}`);
  await a.next("welcome");
  const b = client(`/room/${room}`);
  await b.next("welcome");
  a.send({ type: "signal", data: { sdp: { type: "offer", sdp: "v=0" } } });
  assert.deepEqual((await b.next("signal")).data, { sdp: { type: "offer", sdp: "v=0" } });
  b.send({ type: "signal", data: { candidate: { candidate: "c1" } } });
  assert.equal((await a.next("signal")).data.candidate.candidate, "c1");
  a.ws.close();
  b.ws.close();
});

test("a third person is told the room is full", async () => {
  const room = code();
  const a = client(`/room/${room}`);
  await a.next("welcome");
  const b = client(`/room/${room}`);
  await b.next("welcome");
  const c = client(`/room/${room}`);
  await c.next("full");
  assert.equal(await c.closed, 4001);
  a.ws.close();
  b.ws.close();
});

test("the remaining peer hears when the other leaves", async () => {
  const room = code();
  const a = client(`/room/${room}`);
  await a.next("welcome");
  const b = client(`/room/${room}`);
  await b.next("peer-joined");
  b.ws.close();
  await a.next("peer-left");
  a.ws.close();
});

test("ping gets pong", async () => {
  const a = client(`/room/${code()}`);
  await a.next("welcome");
  a.send({ type: "ping" });
  await a.next("pong");
  a.ws.close();
});

test("random match pairs two waiting learners into the same room", async () => {
  const a = client("/match");
  await a.next("waiting");
  const b = client("/match");
  const [ma, mb] = await Promise.all([a.next("matched"), b.next("matched")]);
  assert.equal(ma.room, mb.room);
  assert.match(ma.room, /^M[A-Z0-9]{7}$/);
});

test("non-websocket requests to a room are rejected", async () => {
  assert.equal((await fetch(`${HTTP}/room/ABCDEF`)).status, 426);
  assert.equal((await fetch(`${HTTP}/nope`)).status, 404);
});
