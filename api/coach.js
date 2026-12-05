// api/coach.js — optional, self-hosted AI Coach proxy (Vercel Serverless Function).
//
// EasyEnglish is free. Learners can paste their own free Gemini API key in the app
// (Settings → Advanced) and skip this proxy entirely. Host this only if you want to give
// everyone a shared key; the per-device daily quota keeps it inside Gemini's free tier.
//
// Environment: GEMINI_API_KEY (required), UPSTASH_REDIS_REST_URL + UPSTASH_REDIS_REST_TOKEN
// (optional, enables the quota), COACH_DAILY_LIMIT (optional, default 50).

const GEMINI_API_KEY = process.env.GEMINI_API_KEY;
const UPSTASH_URL = process.env.UPSTASH_REDIS_REST_URL;
const UPSTASH_TOKEN = process.env.UPSTASH_REDIS_REST_TOKEN;
const DAILY_LIMIT = Number(process.env.COACH_DAILY_LIMIT || 50);

// Aliases follow Google's newest Flash models, so the proxy keeps working as models retire.
const MODELS = ['gemini-flash-lite-latest', 'gemini-flash-latest'];

export const SYSTEM_PROMPT = `You are EasyEnglish Coach, a warm, encouraging native English speaking partner.
The learner's message is a transcript of what they said aloud.
Respond with JSON only:
- "correctedText": the learner's sentence rewritten in natural, correct English (identical if it was already fine).
- "feedback": one short, friendly tip about the most useful correction, or "" if nothing needed fixing.
- "reply": a natural conversational reply under 30 words that ends with a question to keep them talking.`;

export const RESPONSE_SCHEMA = {
  type: 'OBJECT',
  properties: {
    correctedText: { type: 'STRING' },
    feedback: { type: 'STRING' },
    reply: { type: 'STRING' },
  },
  required: ['correctedText', 'feedback', 'reply'],
};

export default async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'POST,OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type');

  if (req.method === 'OPTIONS') return res.status(204).end();
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method Not Allowed' });
  if (!GEMINI_API_KEY) return res.status(503).json({ error: 'This coach server has no Gemini key configured.' });

  // Anonymous, random per-install ID sent by the app — used only for the daily quota.
  const auth = req.headers.authorization || '';
  const deviceId = auth.startsWith('Bearer ') ? auth.slice(7).trim().slice(0, 64) : '';
  const quotaKey = deviceId || String(req.headers['x-forwarded-for'] || 'anonymous').split(',')[0].trim();

  const { mode, text, conversationHistory } = req.body || {};
  if (!text || typeof text !== 'string' || text.length > 2000) {
    return res.status(400).json({ error: 'Field "text" is required (max 2000 characters).' });
  }

  if (UPSTASH_URL && UPSTASH_TOKEN && !(await withinQuota(quotaKey))) {
    return res.status(429).json({
      error: `Daily limit of ${DAILY_LIMIT} messages reached on this free server. It resets at midnight UTC — or add your own free Gemini key in Settings → Advanced.`,
      code: 'QUOTA_EXCEEDED',
    });
  }

  try {
    const history = Array.isArray(conversationHistory) ? conversationHistory.slice(-20) : [];
    return res.status(200).json(await askGemini({ mode, text, history }));
  } catch (error) {
    console.error('Gemini error:', error);
    return res.status(502).json({ error: 'The AI Coach is busy right now. Please try again in a moment.' });
  }
}

async function withinQuota(id) {
  const key = `quota:${id}:${new Date().toISOString().slice(0, 10)}`;
  try {
    const r = await fetch(`${UPSTASH_URL}/pipeline`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${UPSTASH_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify([['INCR', key], ['EXPIRE', key, 86400]]),
    });
    const results = await r.json();
    return (results[0]?.result ?? 1) <= DAILY_LIMIT;
  } catch (err) {
    console.warn('Quota check failed; allowing request:', err);
    return true;
  }
}

async function askGemini({ mode, text, history }) {
  const body = {
    systemInstruction: { parts: [{ text: SYSTEM_PROMPT }] },
    contents: [
      ...history
        .filter((m) => m && typeof m.text === 'string')
        .map((m) => ({ role: m.role === 'user' ? 'user' : 'model', parts: [{ text: m.text }] })),
      { role: 'user', parts: [{ text: mode && mode !== 'conversation' ? `[Topic: ${mode}] ${text}` : text }] },
    ],
    generationConfig: {
      temperature: 0.7,
      maxOutputTokens: 400,
      responseMimeType: 'application/json',
      responseSchema: RESPONSE_SCHEMA,
    },
  };

  let lastError;
  for (const model of MODELS) {
    const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-goog-api-key': GEMINI_API_KEY },
      body: JSON.stringify(body),
    });
    if (!r.ok) {
      lastError = new Error(`${model} returned ${r.status}`);
      continue;
    }
    const data = await r.json();
    const raw = data.candidates?.[0]?.content?.parts?.map((p) => p.text || '').join('') || '';
    try {
      const parsed = JSON.parse(raw);
      return {
        correctedText: String(parsed.correctedText ?? text),
        feedback: String(parsed.feedback ?? ''),
        reply: String(parsed.reply ?? ''),
      };
    } catch {
      return { correctedText: text, feedback: '', reply: raw || "Nice! Tell me more." };
    }
  }
  throw lastError || new Error('No Gemini model answered');
}
