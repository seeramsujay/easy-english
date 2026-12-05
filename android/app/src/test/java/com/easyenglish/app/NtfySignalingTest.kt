package com.easyenglish.app

import com.easyenglish.app.feature.call.NtfySignalingConnector
import com.easyenglish.app.feature.call.OkHttpSignalingConnector
import com.easyenglish.app.feature.call.SignalEvent
import com.easyenglish.app.feature.call.SignalingConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** A tiny in-process ntfy: WebSocket subscribe on /<topic>/ws, publish with POST /<topic>. */
class FakeNtfy : Dispatcher() {
    val server = MockWebServer()
    private val subscribers = ConcurrentHashMap<String, CopyOnWriteArrayList<WebSocket>>()
    val publishes = CopyOnWriteArrayList<RecordedRequest>()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        if (path.endsWith("/ws")) {
            val topic = path.removePrefix("/").removeSuffix("/ws")
            return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    subscribers.getOrPut(topic) { CopyOnWriteArrayList() } += webSocket
                    webSocket.send("""{"event":"open","topic":"$topic"}""")
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    subscribers[topic]?.remove(webSocket)
                    webSocket.close(1000, null)
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    subscribers[topic]?.remove(webSocket)
                }
            })
        }
        if (request.method == "POST") {
            publishes += request
            val topic = path.removePrefix("/")
            val body = request.body.readUtf8()
            val event = buildJsonObject {
                put("event", "message")
                put("topic", topic)
                put("message", body)
            }.toString()
            subscribers[topic]?.forEach { it.send(event) }
            return MockResponse().setBody("{}")
        }
        return MockResponse().setResponseCode(404)
    }

    fun start(): String {
        server.dispatcher = this
        server.start()
        return server.url("/").toString().removeSuffix("/")
    }
}

class NtfySignalingTest {
    private val fake = FakeNtfy()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var connector: NtfySignalingConnector

    @Before fun setUp() {
        connector = NtfySignalingConnector(OkHttpClient(), fake.start(), discoveryWindowMs = 300, candidateBatchMs = 100)
    }

    @After fun tearDown() {
        scope.cancel()
        fake.server.shutdown()
    }

    /** Collects a connection's events into a channel we can await. */
    private inner class Peer(val conn: SignalingConnection) {
        val events = Channel<SignalEvent>(Channel.UNLIMITED)
        init {
            scope.launch { conn.events.collect { events.send(it) } }
        }
        suspend inline fun <reified T : SignalEvent> next(ms: Long = 5_000): T = withTimeout(ms) {
            var found: T? = null
            while (found == null) found = events.receive() as? T
            found
        }
    }

    private fun room(code: String, name: String) = Peer(connector.connect(OkHttpSignalingConnector.roomPath(code, name)))

    private fun sdp(type: String) = buildJsonObject { putJsonObject("sdp") { put("type", type); put("sdp", SAMPLE_SDP) } }
    private fun candidate(n: Int) = buildJsonObject {
        putJsonObject("candidate") { put("candidate", "candidate:$n 1 udp 2122260223 192.168.1.$n 5${n}000 typ host"); put("sdpMid", "0"); put("sdpMLineIndex", 0) }
    }

    @Test
    fun `two people find each other, agree on roles and exchange signals`() = runBlocking {
        val a = room("ABC234", "Asha")
        assertTrue("alone at first", a.next<SignalEvent.Welcome>().isHost)
        val b = room("ABC234", "Ben")
        val joinedA = a.next<SignalEvent.PeerJoined>()
        val joinedB = b.next<SignalEvent.PeerJoined>()
        assertEquals("Ben", joinedA.name)
        assertEquals("Asha", joinedB.name)
        assertNotEquals("exactly one side makes the offer", joinedA.isHost, joinedB.isHost)

        val (host, guest) = if (joinedA.isHost == true) a to b else b to a
        host.conn.sendSignal(sdp("offer"))
        assertEquals(sdp("offer"), guest.next<SignalEvent.Signal>().data)
        guest.conn.sendSignal(sdp("answer"))
        assertEquals(sdp("answer"), host.next<SignalEvent.Signal>().data)

        val before = fake.publishes.size
        repeat(5) { host.conn.sendSignal(candidate(it + 1)) }
        val got = (1..5).map { guest.next<SignalEvent.Signal>().data }
        assertEquals((1..5).map { candidate(it) }, got)
        assertEquals("candidates are batched into one message", 1, fake.publishes.size - before)

        assertTrue("never cached on the relay", fake.publishes.all { it.getHeader("Cache") == "no" })
        assertTrue("room code never appears in the topic", fake.publishes.none { it.path!!.contains("ABC234") })
        a.conn.close()
        b.conn.close()
    }

    @Test
    fun `a third person is turned away`() = runBlocking {
        val a = room("FULL22", "A")
        a.next<SignalEvent.Welcome>()
        val b = room("FULL22", "B")
        b.next<SignalEvent.PeerJoined>()
        val c = room("FULL22", "C")
        c.next<SignalEvent.RoomFull>()
        listOf(a, b).forEach { it.conn.close() }
    }

    @Test
    fun `leaving tells the other person`() = runBlocking {
        val a = room("BYE234", "A")
        a.next<SignalEvent.Welcome>()
        val b = room("BYE234", "B")
        a.next<SignalEvent.PeerJoined>()
        b.next<SignalEvent.PeerJoined>()
        b.conn.close()
        // Closing the socket ends b's flow, whose awaitClose sends "bye".
        a.next<SignalEvent.PeerLeft>()
        a.conn.close()
    }

    @Test
    fun `random matchmaking puts two seekers in the same room`() = runBlocking {
        val a = Peer(connector.connect(OkHttpSignalingConnector.MATCH_PATH))
        a.next<SignalEvent.Waiting>()
        val b = Peer(connector.connect(OkHttpSignalingConnector.MATCH_PATH))
        val ma = a.next<SignalEvent.Matched>()
        val mb = b.next<SignalEvent.Matched>()
        assertEquals(ma.room, mb.room)
        assertTrue(ma.room.matches(Regex("M[A-Z0-9]{7}")))
    }

    @Test
    fun `audio offers fit ntfy's 4 KB limit once packed`() {
        val typical = sdp("offer")
        assertEquals(typical, NtfySignalingConnector.unpack(NtfySignalingConnector.pack(typical)))
        assertTrue(NtfySignalingConnector.pack(typical).length < NtfySignalingConnector.MAX_MESSAGE - 200)

        // A heavy ~6 KB offer with varied (poorly compressible) lines still fits.
        val heavySdp = SAMPLE_SDP + (1..65).joinToString("") { "a=candidate:${it * 7919} 1 udp ${2122260223 - it} 10.${it}.${it * 3 % 255}.${it * 11 % 255} ${50000 + it * 37} typ host generation 0 network-id ${it % 4}\r\n" }
        assertTrue("heavy SDP is ${heavySdp.length} bytes", heavySdp.length > 6_000)
        val heavy = buildJsonObject { putJsonObject("sdp") { put("type", "offer"); put("sdp", heavySdp) } }
        val packed = NtfySignalingConnector.pack(heavy)
        assertTrue("packed heavy offer is ${packed.length} bytes", packed.length < NtfySignalingConnector.MAX_MESSAGE - 200)
        assertEquals(heavy, NtfySignalingConnector.unpack(packed))
    }

    @Test
    fun `topics are valid ntfy names and differ per room`() {
        val t = NtfySignalingConnector.topicFor("ABC234")
        assertTrue(t.matches(Regex("[-_A-Za-z0-9]{1,64}")))
        assertNotEquals(t, NtfySignalingConnector.topicFor("ABC235"))
        assertEquals(t, NtfySignalingConnector.topicFor("ABC234"))
    }

    companion object {
        /** A typical libwebrtc audio-only offer. */
        val SAMPLE_SDP = buildString {
            append("v=0\r\no=- 4611731400430051336 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\na=group:BUNDLE 0\r\n")
            append("a=extmap-allow-mixed\r\na=msid-semantic: WMS ee-stream\r\n")
            append("m=audio 9 UDP/TLS/RTP/SAVPF 111 63 9 0 8 13 110 126\r\nc=IN IP4 0.0.0.0\r\na=rtcp:9 IN IP4 0.0.0.0\r\n")
            append("a=ice-ufrag:Kq3x\r\na=ice-pwd:8hXvM2c9Lr0pZy4QeT7sWnBd\r\na=ice-options:trickle renomination\r\n")
            append("a=fingerprint:sha-256 03:0A:11:18:1F:26:2D:34:3B:42:49:50:57:5E:65:6C:73:7A:81:88:8F:96:9D:A4:AB:B2:B9:C0:C7:CE:D5:DC\r\n")
            append("a=setup:actpass\r\na=mid:0\r\n")
            listOf(
                "urn:ietf:params:rtp-hdrext:ssrc-audio-level",
                "http://www.webrtc.org/experiments/rtp-hdrext/abs-send-time",
                "http://www.ietf.org/id/draft-holmer-rmcat-transport-wide-cc-extensions-01",
                "urn:ietf:params:rtp-hdrext:sdes:mid",
            ).forEachIndexed { i, ext -> append("a=extmap:${i + 1} $ext\r\n") }
            append("a=sendrecv\r\na=msid:ee-stream ee-audio\r\na=rtcp-mux\r\na=rtcp-rsize\r\n")
            append("a=rtpmap:111 opus/48000/2\r\na=rtcp-fb:111 transport-cc\r\na=fmtp:111 minptime=10;useinbandfec=1\r\n")
            append("a=rtpmap:63 red/48000/2\r\na=fmtp:63 111/111\r\na=rtpmap:9 G722/8000\r\na=rtpmap:0 PCMU/8000\r\n")
            append("a=rtpmap:8 PCMA/8000\r\na=rtpmap:13 CN/8000\r\na=rtpmap:110 telephone-event/48000\r\na=rtpmap:126 telephone-event/8000\r\n")
            append("a=ssrc:1001469322 cname:Jx8w0n3QbKf2LzVt\r\na=ssrc:1001469322 msid:ee-stream ee-audio\r\n")
        }
    }
}

/**
 * Opt-in check against the real public ntfy.sh (uses ~10 of its daily messages):
 *   ./gradlew testDebugUnitTest --tests '*NtfyLiveTest*' -Pntfy.live=true
 */
class NtfyLiveTest {
    @Test
    fun `two peers connect through the real ntfy_sh`() = runBlocking {
        assumeTrue("set -Pntfy.live=true to run", System.getProperty("ntfy.live") == "true")
        val connector = NtfySignalingConnector(OkHttpClient())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val code = "LIVE" + (1000..9999).random()
        fun open(name: String): Channel<SignalEvent> {
            val ch = Channel<SignalEvent>(Channel.UNLIMITED)
            val conn = connector.connect(OkHttpSignalingConnector.roomPath(code, name))
            scope.launch { conn.events.collect { ch.send(it) } }
            if (name == "A") scope.launch {
                // Offer as soon as we know we're the host; else wait.
                while (true) {
                    val e = ch.receive()
                    if (e is SignalEvent.PeerJoined) {
                        conn.sendSignal(buildJsonObject { putJsonObject("sdp") { put("type", "offer"); put("sdp", NtfySignalingTest.SAMPLE_SDP) } })
                        break
                    }
                }
            }
            return ch
        }
        open("A")
        Thread.sleep(1_500)
        val b = open("B")
        val sig = withTimeout(20_000) {
            var got: JsonObject? = null
            while (got == null) {
                val e = b.receive()
                if (e is SignalEvent.Signal) got = e.data
            }
            got
        }
        assertEquals(
            NtfySignalingTest.SAMPLE_SDP,
            sig["sdp"]!!.jsonObject["sdp"]!!.jsonPrimitive.content,
        )
        scope.cancel()
        Unit
    }
}
