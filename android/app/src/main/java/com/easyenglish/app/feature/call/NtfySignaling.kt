package com.easyenglish.app.feature.call

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Zero-setup fallback: uses a public ntfy server (ntfy.sh by default) as the relay, so calls work
 * before anyone has deployed /signaling. It speaks the same [SignalEvent]s as the real server.
 *
 * Designed around ntfy.sh's limits (4 KB messages, ~250 messages/day per IP, public topics):
 * - topic names are a hash of the room code, and messages are sent with `Cache: no`;
 * - call setup data is deflated + base64'd; ICE candidates are batched (≈12 messages per call);
 * - roles are decided once both people are present: the smaller random peer ID makes the offer.
 *
 * Fine for trying the app and small groups. For real use, deploy /signaling (free on Cloudflare).
 */
class NtfySignalingConnector(
    client: OkHttpClient,
    baseUrl: String = DEFAULT_SERVER,
    private val discoveryWindowMs: Long = 1_200,
    private val candidateBatchMs: Long = 250,
) : SignalingConnector {
    private val http = client.newBuilder().pingInterval(30, TimeUnit.SECONDS).build()
    private val base = baseUrl.trim().trimEnd('/')

    override fun connect(path: String): SignalingConnection {
        if (path == OkHttpSignalingConnector.MATCH_PATH) return NtfyLobby(http, base)
        val match = ROOM_PATH.matchEntire(path) ?: throw IllegalArgumentException("Unknown signaling path: $path")
        val name = URLDecoder.decode(match.groupValues[2], "UTF-8").ifBlank { "Learner" }
        return NtfyRoom(http, base, match.groupValues[1], name, discoveryWindowMs, candidateBatchMs)
    }

    companion object {
        const val DEFAULT_SERVER = "https://ntfy.sh"
        /** ntfy.sh's per-message limit is 4,096 bytes; keep a margin. */
        const val MAX_MESSAGE = 3_900
        private const val VERSION = "ee1"
        private val ROOM_PATH = Regex("""/room/([A-Z0-9]+)\?name=(.*)""")

        /** Topic names are public on ntfy.sh, so never put the room code in them directly. */
        fun topicFor(roomCode: String): String = "$VERSION-" + sha256Hex("easyenglish-room:$roomCode").take(32)
        fun lobbyTopic(): String = "$VERSION-" + sha256Hex("easyenglish-lobby").take(32)

        internal fun pack(data: JsonObject): String {
            val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
            deflater.setInput(data.toString().toByteArray())
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
            deflater.end()
            return Base64.getEncoder().encodeToString(out.toByteArray())
        }

        internal fun unpack(z: String): JsonObject? = runCatching {
            val inflater = Inflater(true)
            inflater.setInput(Base64.getDecoder().decode(z))
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buf, 0, n)
                if (out.size() > 64 * 1024) error("too large")
            }
            inflater.end()
            Json.parseToJsonElement(out.toString(Charsets.UTF_8.name())).jsonObject
        }.getOrNull()

        internal fun newPeerId(): String = ByteArray(8).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

        private fun sha256Hex(s: String) =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** What the ntfy WebSocket delivers: "open" once subscribed, then "message"s. */
private sealed interface Inbox {
    data object Open : Inbox
    data class Message(val body: JsonObject) : Inbox
    data class Send(val data: JsonObject) : Inbox
    data object FlushCandidates : Inbox
}

/** Shared plumbing: one subscription, one ordered publisher. */
private abstract class NtfyChannel(
    private val http: OkHttpClient,
    private val base: String,
    private val topic: String,
) : SignalingConnection {
    protected val me = NtfySignalingConnector.newPeerId()
    private val inbox = Channel<Inbox>(Channel.UNLIMITED)
    private val outbox = Channel<JsonObject>(Channel.UNLIMITED)
    private var socket: WebSocket? = null
    @Volatile private var closed = false

    override val events: Flow<SignalEvent> = callbackFlow {
        // Publisher: one POST at a time, so messages arrive in the order they were sent. It runs in
        // its own scope so the final "bye" still goes out after the collector has gone away.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (msg in outbox) {
                runCatching {
                    http.newCall(
                        Request.Builder()
                            .url("$base/$topic")
                            .header("Cache", "no") // don't keep connection details on the public server
                            .header("Firebase", "no")
                            .post(msg.toString().toRequestBody("text/plain".toMediaType()))
                            .build(),
                    ).execute().use { r -> if (r.code == 429) trySend(SignalEvent.Failed(RATE_LIMITED)) }
                }
            }
        }
        val wsUrl = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/$topic/ws"
        val request = runCatching { Request.Builder().url(wsUrl).build() }.getOrElse {
            trySend(SignalEvent.Failed("The ntfy server address isn't valid."))
            close()
            return@callbackFlow
        }
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                when (event["event"]?.jsonPrimitive?.contentOrNull) {
                    "open" -> inbox.trySend(Inbox.Open)
                    "message" -> event["message"]?.jsonPrimitive?.contentOrNull
                        ?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
                        ?.takeIf { it.str("from") != me }
                        ?.let { inbox.trySend(Inbox.Message(it)) }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closed) {
                    trySend(
                        SignalEvent.Failed(
                            if (response?.code == 429) RATE_LIMITED else "Couldn't reach the public call relay (ntfy). Check your connection.",
                        ),
                    )
                }
                close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                close()
            }
        })
        val worker = launch {
            for (item in inbox) handle(item, this@callbackFlow)
        }
        awaitClose {
            closed = true
            goodbye()?.let(outbox::trySend)
            outbox.close() // the publisher drains the goodbye, then stops
            worker.cancel()
            socket?.close(1000, "bye")
        }
    }

    protected fun publish(msg: JsonObject) {
        outbox.trySend(msg)
    }

    protected fun post(item: Inbox) {
        inbox.trySend(item)
    }

    protected abstract suspend fun handle(item: Inbox, out: ProducerScope<SignalEvent>)
    protected open fun goodbye(): JsonObject? = null

    override fun close() {
        closed = true
        socket?.close(1000, "bye")
    }

    protected fun msg(type: String, block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("t", type)
        put("from", me)
        block()
    }

    companion object {
        const val RATE_LIMITED = "The free public relay is busy for your network right now. Try again later, or set up your own server in Settings → Advanced."
    }
}

private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull

/** A two-person room: hello / here discovery, then relayed signals. */
private class NtfyRoom(
    http: OkHttpClient,
    base: String,
    roomCode: String,
    private val name: String,
    private val discoveryWindowMs: Long,
    private val candidateBatchMs: Long,
) : NtfyChannel(http, base, NtfySignalingConnector.topicFor(roomCode)) {

    private var peer: String? = null
    private var welcomed = false
    private val candidates = mutableListOf<JsonObject>()
    private var flushScheduled: Job? = null

    override fun sendSignal(data: JsonObject) = post(Inbox.Send(data))

    override suspend fun handle(item: Inbox, out: ProducerScope<SignalEvent>) {
        when (item) {
            Inbox.Open -> {
                publish(hello())
                out.launch {
                    delay(discoveryWindowMs)
                    if (!welcomed) {
                        welcomed = true
                        out.send(SignalEvent.Welcome(isHost = true)) // alone for now
                    }
                    // Covers two people joining at the same instant (each missing the other's hello).
                    repeat(2) {
                        delay(discoveryWindowMs * 2)
                        if (peer == null) publish(hello())
                    }
                }
            }
            is Inbox.Message -> onMessage(item.body, out)
            is Inbox.Send -> {
                val p = peer ?: return
                if (item.data.containsKey("candidate")) {
                    candidates += item.data["candidate"]!!.jsonObject
                    if (flushScheduled?.isActive != true) {
                        flushScheduled = out.launch {
                            delay(candidateBatchMs)
                            post(Inbox.FlushCandidates)
                        }
                    }
                } else {
                    sendData(p, item.data, out)
                }
            }
            Inbox.FlushCandidates -> {
                val p = peer ?: return
                if (candidates.isEmpty()) return
                val batch = buildJsonArray { candidates.forEach { add(it) } }
                candidates.clear()
                sendData(p, buildJsonObject { put("candidates", batch) }, out)
            }
        }
    }

    private suspend fun onMessage(m: JsonObject, out: ProducerScope<SignalEvent>) {
        val from = m.str("from") ?: return
        val to = m.str("to")
        when (m.str("t")) {
            "hello" -> when (peer) {
                null -> {
                    publish(msg("here") { put("to", from); put("name", name) })
                    setPeer(from, m.str("name"), out)
                }
                from -> publish(msg("here") { put("to", from); put("name", name) })
                else -> publish(msg("full") { put("to", from) })
            }
            "here" -> if (to == me && peer == null) setPeer(from, m.str("name"), out)
            "full" -> if (to == me && peer == null) {
                out.send(SignalEvent.RoomFull)
                out.close()
            }
            "sig" -> if (to == me && from == peer) {
                val data = m.str("z")?.let(NtfySignalingConnector::unpack) ?: return
                val batch = data["candidates"] as? JsonArray
                if (batch != null) {
                    batch.forEach { c -> out.send(SignalEvent.Signal(buildJsonObject { put("candidate", c) })) }
                } else {
                    out.send(SignalEvent.Signal(data))
                }
            }
            "bye" -> if (from == peer) out.send(SignalEvent.PeerLeft)
        }
    }

    private suspend fun setPeer(id: String, peerName: String?, out: ProducerScope<SignalEvent>) {
        peer = id
        val isHost = me < id // both sides compute the same answer
        if (!welcomed) {
            welcomed = true
            out.send(SignalEvent.Welcome(isHost))
        }
        out.send(SignalEvent.PeerJoined(peerName?.take(40)?.ifBlank { null } ?: "Learner", isHost))
    }

    private suspend fun sendData(to: String, data: JsonObject, out: ProducerScope<SignalEvent>) {
        val message = msg("sig") { put("to", to); put("z", NtfySignalingConnector.pack(data)) }
        if (message.toString().length > NtfySignalingConnector.MAX_MESSAGE) {
            out.send(SignalEvent.Failed("Call setup is too large for the public relay. Set up your own server in Settings → Advanced."))
            return
        }
        publish(message)
    }

    private fun hello() = msg("hello") { put("name", name) }

    override fun goodbye(): JsonObject? = peer?.let { msg("bye") }
}

/**
 * Random matchmaking over one shared lobby topic. A learner already waiting proposes a room to each
 * newcomer; the newcomer accepts the first proposal. Proposals time out, so nobody gets stuck.
 */
private class NtfyLobby(http: OkHttpClient, base: String) : NtfyChannel(http, base, NtfySignalingConnector.lobbyTopic()) {
    private var matched = false
    private var proposedTo: String? = null
    private var proposedRoom: String? = null
    private var proposalTimeout: Job? = null

    override fun sendSignal(data: JsonObject) = Unit

    override suspend fun handle(item: Inbox, out: ProducerScope<SignalEvent>) {
        when (item) {
            Inbox.Open -> {
                out.send(SignalEvent.Waiting)
                publish(msg("seek"))
            }
            is Inbox.Message -> onMessage(item.body, out)
            else -> Unit
        }
    }

    private suspend fun onMessage(m: JsonObject, out: ProducerScope<SignalEvent>) {
        if (matched) return
        val from = m.str("from") ?: return
        val to = m.str("to")
        when (m.str("t")) {
            "seek" -> if (proposedTo == null) {
                val room = "M" + (1..7).map { RoomCode.ALPHABET.random() }.joinToString("")
                proposedTo = from
                proposedRoom = room
                publish(msg("propose") { put("to", from); put("room", room) })
                proposalTimeout = out.launch {
                    delay(5_000)
                    proposedTo = null
                    proposedRoom = null
                }
            }
            "propose" -> {
                val room = m.str("room") ?: return
                // Accept if we're free, or if we proposed to each other at once (smaller ID's room wins).
                if (to == me && (proposedTo == null || (proposedTo == from && from < me))) {
                    publish(msg("accept") { put("to", from); put("room", room) })
                    finish(room, out)
                }
            }
            "accept" -> if (to == me && from == proposedTo && m.str("room") == proposedRoom) finish(proposedRoom!!, out)
        }
    }

    private suspend fun finish(room: String, out: ProducerScope<SignalEvent>) {
        matched = true
        proposalTimeout?.cancel()
        out.send(SignalEvent.Matched(room))
    }
}
