/**
 * EasyEnglish signaling relay — Cloudflare Worker + Durable Objects (free plan).
 *
 * It only introduces two phones and passes WebRTC offers/answers/ICE candidates between them.
 * Audio never touches this server: it flows peer-to-peer, encrypted with DTLS-SRTP.
 *
 *   GET /health          -> {"ok":true,...}
 *   GET /                -> small browser client for testing a room from a laptop
 *   WS  /room/<CODE>     -> join a two-person room (first = host, second = guest)
 *   WS  /match           -> wait for a random partner; both receive {"type":"matched","room":CODE}
 *
 * Room protocol (JSON text frames):
 *   server -> {"type":"welcome","role":"host"|"guest"}
 *   server -> {"type":"peer-joined","name":"…"}      (sent to both once two people are in)
 *   either -> {"type":"signal","data":{…}}           (relayed verbatim to the other peer)
 *   server -> {"type":"peer-left"}
 *   server -> {"type":"full"}                         (then closes; a room holds two people)
 *   either -> {"type":"ping"}  server -> {"type":"pong"}
 */
/* global WebSocketPair, WebSocket */ // provided by the Workers runtime
import { DurableObject } from 'cloudflare:workers'
import { TEST_PAGE } from './test-page.js'

const VERSION = '1.0.0'
const CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789' // no 0/O, 1/I/L
const ROOM_PATH = /^\/room\/([A-Z0-9]{4,12})$/
const MAX_FRAME = 64 * 1024

export default {
  async fetch (request, env) {
    const url = new URL(request.url)

    if (url.pathname === '/health') {
      return Response.json({ ok: true, service: 'easyenglish-signaling', version: VERSION })
    }
    if (url.pathname === '/' && request.method === 'GET' && !isUpgrade(request)) {
      return new Response(TEST_PAGE, { headers: { 'content-type': 'text/html; charset=utf-8' } })
    }

    const room = url.pathname.match(ROOM_PATH)
    if (room) {
      if (!isUpgrade(request)) return new Response('Expected a WebSocket upgrade', { status: 426 })
      return env.ROOMS.get(env.ROOMS.idFromName(room[1])).fetch(request)
    }
    if (url.pathname === '/match') {
      if (!isUpgrade(request)) return new Response('Expected a WebSocket upgrade', { status: 426 })
      return env.LOBBY.get(env.LOBBY.idFromName('global')).fetch(request)
    }
    return new Response('Not found', { status: 404 })
  }
}

/** One two-person room. Uses WebSocket hibernation, so an idle room costs nothing. */
export class Room extends DurableObject {
  async fetch (request) {
    const name = cleanName(new URL(request.url).searchParams.get('name'))
    const others = this.ctx.getWebSockets()
    const { 0: client, 1: server } = new WebSocketPair()
    this.ctx.acceptWebSocket(server)

    if (others.length >= 2) {
      server.send(JSON.stringify({ type: 'full' }))
      server.close(4001, 'room full')
      return new Response(null, { status: 101, webSocket: client })
    }

    const hostTaken = others.some((ws) => ws.deserializeAttachment()?.role === 'host')
    const role = hostTaken ? 'guest' : 'host'
    server.serializeAttachment({ name, role })
    server.send(JSON.stringify({ type: 'welcome', role }))

    for (const peer of others) {
      const peerName = peer.deserializeAttachment()?.name ?? 'Learner'
      send(peer, { type: 'peer-joined', name })
      server.send(JSON.stringify({ type: 'peer-joined', name: peerName }))
    }
    return new Response(null, { status: 101, webSocket: client })
  }

  async webSocketMessage (ws, message) {
    if (typeof message !== 'string' || message.length > MAX_FRAME) return
    let msg
    try {
      msg = JSON.parse(message)
    } catch {
      return
    }
    if (msg.type === 'ping') {
      ws.send(JSON.stringify({ type: 'pong' }))
    } else if (msg.type === 'signal' && msg.data && typeof msg.data === 'object') {
      for (const peer of this.ctx.getWebSockets()) {
        if (peer !== ws) send(peer, { type: 'signal', data: msg.data })
      }
    }
  }

  async webSocketClose (ws, code) {
    this.leave(ws, code)
  }

  async webSocketError (ws) {
    this.leave(ws, 1011)
  }

  leave (ws, code) {
    for (const peer of this.ctx.getWebSockets()) {
      if (peer !== ws) send(peer, { type: 'peer-left' })
    }
    try {
      ws.close(code === 1005 || code === 1006 ? 1000 : code, 'bye')
    } catch {
      // already closed
    }
  }
}

/** Random matchmaking: the first learner waits, the next one is paired with them. */
export class Lobby extends DurableObject {
  async fetch (request) {
    const waiting = this.ctx.getWebSockets()
    const { 0: client, 1: server } = new WebSocketPair()
    this.ctx.acceptWebSocket(server)

    const partner = waiting.find((ws) => ws.readyState === WebSocket.OPEN)
    if (partner) {
      const room = 'M' + randomCode(7)
      send(partner, { type: 'matched', room })
      server.send(JSON.stringify({ type: 'matched', room }))
      partner.close(1000, 'matched')
      server.close(1000, 'matched')
    } else {
      server.send(JSON.stringify({ type: 'waiting' }))
    }
    return new Response(null, { status: 101, webSocket: client })
  }

  async webSocketMessage (ws, message) {
    if (message === '{"type":"ping"}') ws.send(JSON.stringify({ type: 'pong' }))
  }

  async webSocketClose (ws, code) {
    try {
      ws.close(code === 1005 || code === 1006 ? 1000 : code, 'bye')
    } catch {
      // already closed
    }
  }
}

function isUpgrade (request) {
  return request.headers.get('Upgrade')?.toLowerCase() === 'websocket'
}

function send (ws, obj) {
  try {
    ws.send(JSON.stringify(obj))
  } catch {
    // peer went away mid-send; its close handler tidies up
  }
}

function cleanName (raw) {
  // Drop control characters and angle brackets.
  const name = [...(raw ?? '')].filter((ch) => ch.charCodeAt(0) >= 32 && ch !== '<' && ch !== '>').join('').trim().slice(0, 40)
  return name || 'Learner'
}

function randomCode (length) {
  const bytes = crypto.getRandomValues(new Uint8Array(length))
  return Array.from(bytes, (b) => CODE_ALPHABET[b % CODE_ALPHABET.length]).join('')
}
