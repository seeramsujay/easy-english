package com.easyenglish.app

import com.easyenglish.app.feature.call.OkHttpSignalingConnector
import com.easyenglish.app.feature.call.SignalEvent
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talks to a real local WebSocket server speaking the signaling protocol. */
class SignalingConnectionTest {
    private val server = MockWebServer()
    private val received = LinkedBlockingQueue<String>()

    @After fun tearDown() = server.shutdown()

    @Test
    fun `parses server messages and sends signals in the protocol format`() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"welcome","role":"host"}""")
                webSocket.send("""{"type":"peer-joined","name":"Ben"}""")
                webSocket.send("""{"type":"something-new"}""")
                webSocket.send("""{"type":"signal","data":{"sdp":{"type":"answer","sdp":"v=0"}}}""")
                webSocket.send("""{"type":"peer-left"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                received += text
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        server.start()
        val base = server.url("/").toString().removeSuffix("/").replaceFirst("http", "ws")
        val conn = OkHttpSignalingConnector(OkHttpClient(), base).connect(OkHttpSignalingConnector.roomPath("ABC234", "Asha Rao"))

        val events = mutableListOf<SignalEvent>()
        val collecting = launch {
            conn.events.collect { event ->
                events += event
                // Like the app: reply while the connection is live.
                if (event is SignalEvent.PeerJoined) conn.sendSignal(buildJsonObject { put("x", JsonPrimitive(1)) })
            }
        }
        withTimeout(5_000) { while (events.size < 4) delay(20) }
        assertEquals(SignalEvent.Welcome(isHost = true), events[0])
        assertEquals(SignalEvent.PeerJoined("Ben"), events[1])
        assertTrue("unknown message types are ignored", events[2] is SignalEvent.Signal)
        assertEquals(SignalEvent.PeerLeft, events[3])
        assertEquals("/room/ABC234?name=Asha+Rao", server.takeRequest(2, TimeUnit.SECONDS)!!.path)
        assertEquals("""{"type":"signal","data":{"x":1}}""", received.poll(2, TimeUnit.SECONDS))
        collecting.cancel()
        conn.close()
    }
}
