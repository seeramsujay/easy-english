package com.easyenglish.app.feature.call

import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface SignalEvent {
    data class Welcome(val isHost: Boolean) : SignalEvent
    /** [isHost] is set by relays that decide roles only once both people are present (ntfy). */
    data class PeerJoined(val name: String, val isHost: Boolean? = null) : SignalEvent
    data class Signal(val data: JsonObject) : SignalEvent
    data object PeerLeft : SignalEvent
    data object RoomFull : SignalEvent
    data object Waiting : SignalEvent
    data class Matched(val room: String) : SignalEvent
    data class Failed(val message: String) : SignalEvent
}

/** A live connection to the signaling relay (see /signaling). */
interface SignalingConnection {
    val events: Flow<SignalEvent>
    fun sendSignal(data: JsonObject)
    fun close()
}

fun interface SignalingConnector {
    fun connect(path: String): SignalingConnection
}

/** Converts what a user types ("my-worker.workers.dev", "https://…") into a ws(s):// base URL. */
fun normalizeSignalingUrl(raw: String): String? {
    val s = raw.trim().trimEnd('/')
    if (s.isEmpty()) return null
    return when {
        s.startsWith("wss://") || s.startsWith("ws://") -> s
        s.startsWith("https://") -> "wss://" + s.removePrefix("https://")
        s.startsWith("http://") -> "ws://" + s.removePrefix("http://")
        else -> "wss://$s"
    }
}

class OkHttpSignalingConnector(
    client: OkHttpClient,
    private val baseUrl: String,
) : SignalingConnector {
    private val ws = client.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()

    override fun connect(path: String): SignalingConnection = OkHttpSignalingConnection(ws, baseUrl + path)

    companion object {
        fun roomPath(code: String, name: String) = "/room/$code?name=" + URLEncoder.encode(name.ifBlank { "Learner" }, "UTF-8")
        const val MATCH_PATH = "/match"
    }
}

private class OkHttpSignalingConnection(private val client: OkHttpClient, private val url: String) : SignalingConnection {
    private val json = Json { ignoreUnknownKeys = true }
    private var socket: WebSocket? = null

    override val events: Flow<SignalEvent> = callbackFlow {
        val request = runCatching { Request.Builder().url(url).build() }.getOrElse {
            trySend(SignalEvent.Failed("The signaling server address isn't valid."))
            close()
            return@callbackFlow
        }
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                parse(text)?.let { trySend(it) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                trySend(SignalEvent.Failed("Couldn't reach the call server. Check your connection and try again."))
                close()
            }
        })
        awaitClose { socket?.close(1000, "bye") }
    }

    private fun parse(text: String): SignalEvent? {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "welcome" -> SignalEvent.Welcome(isHost = obj["role"]?.jsonPrimitive?.contentOrNull == "host")
            "peer-joined" -> SignalEvent.PeerJoined(obj["name"]?.jsonPrimitive?.contentOrNull ?: "Learner")
            "signal" -> (obj["data"] as? JsonObject)?.let { SignalEvent.Signal(it) }
            "peer-left" -> SignalEvent.PeerLeft
            "full" -> SignalEvent.RoomFull
            "waiting" -> SignalEvent.Waiting
            "matched" -> obj["room"]?.jsonPrimitive?.contentOrNull?.let { SignalEvent.Matched(it) }
            else -> null
        }
    }

    override fun sendSignal(data: JsonObject) {
        socket?.send(buildJsonObject { put("type", "signal"); put("data", data) }.toString())
    }

    override fun close() {
        socket?.close(1000, "bye")
    }
}
