// Run: node --test api/test/   (mocks Gemini; no network or key needed)
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

process.env.GEMINI_API_KEY = 'test-key';
const { default: handler } = await import('../coach.js');

let calls;
beforeEach(() => {
  calls = [];
  globalThis.fetch = async (url, init) => {
    calls.push({ url, init });
    return new Response(JSON.stringify({
      candidates: [{ content: { parts: [{ text: '{"correctedText":"I go to school.","feedback":"Use go.","reply":"Which one?"}' }] } }],
    }));
  };
});

function run(req) {
  return new Promise((resolve) => {
    const res = {
      headers: {}, code: 200,
      setHeader(k, v) { this.headers[k] = v; },
      status(c) { this.code = c; return this; },
      json(b) { resolve({ code: this.code, body: b }); },
      end() { resolve({ code: this.code }); },
    };
    handler({ method: 'POST', headers: {}, ...req }, res);
  });
}

test('answers without any subscription check', async () => {
  const r = await run({ headers: { authorization: 'Bearer device-1' }, body: { text: 'I goes to school' } });
  assert.equal(r.code, 200);
  assert.equal(r.body.correctedText, 'I go to school.');
  assert.equal(calls.length, 1);
  assert.match(calls[0].url, /gemini-flash-lite-latest:generateContent$/);
  assert.equal(calls[0].init.headers['x-goog-api-key'], 'test-key');
  assert.ok(!calls[0].url.includes('key='), 'key must not be in the URL');
});

test('falls back to the next model when the first fails', async () => {
  let n = 0;
  globalThis.fetch = async (url) => {
    calls.push({ url });
    if (n++ === 0) return new Response('{}', { status: 404 });
    return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: '{"correctedText":"a","feedback":"","reply":"b"}' }] } }] }));
  };
  const r = await run({ body: { text: 'hello' } });
  assert.equal(r.code, 200);
  assert.match(calls[1].url, /gemini-flash-latest/);
});

test('rejects missing text and wrong methods', async () => {
  assert.equal((await run({ body: {} })).code, 400);
  assert.equal((await run({ method: 'GET' })).code, 405);
  assert.equal((await run({ method: 'OPTIONS' })).code, 204);
});

test('Gemini outage becomes a friendly 502', async () => {
  globalThis.fetch = async () => new Response('{}', { status: 500 });
  const r = await run({ body: { text: 'hello' } });
  assert.equal(r.code, 502);
});
