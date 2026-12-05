package com.easyenglish.app.feature.coach

import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.CoachSource
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class CoachTurn(val role: String, val text: String)

@Serializable
data class CoachReply(val correctedText: String = "", val feedback: String = "", val reply: String = "")

class CoachException(message: String, val kind: Kind = Kind.OTHER) : Exception(message) {
    enum class Kind { SETUP, BAD_KEY, QUOTA, NETWORK, OTHER }
}

/** Which backend a request will use, given the settings — shown in the coach's top bar. */
sealed interface CoachRoute {
    data class OwnKey(val key: String, val model: String) : CoachRoute
    data class Server(val url: String) : CoachRoute
    data object NotConfigured : CoachRoute
}

fun resolveRoute(settings: AppSettings, apiKey: String?, buildServerUrl: String): CoachRoute {
    val server = settings.coachServerUrl.ifBlank { buildServerUrl }.trim()
    val key = apiKey?.trim().orEmpty()
    return when (settings.coachSource) {
        CoachSource.OWN_KEY -> if (key.isNotEmpty()) CoachRoute.OwnKey(key, settings.geminiModel) else CoachRoute.NotConfigured
        CoachSource.SERVER -> if (server.isNotEmpty()) CoachRoute.Server(server) else CoachRoute.NotConfigured
        CoachSource.AUTO -> when {
            key.isNotEmpty() -> CoachRoute.OwnKey(key, settings.geminiModel)
            server.isNotEmpty() -> CoachRoute.Server(server)
            else -> CoachRoute.NotConfigured
        }
    }
}

data class HttpResult(val code: Int, val body: String)

/** The one network seam: tests swap in a fake, the app uses OkHttp. */
fun interface HttpPost {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, json: String): HttpResult
}

class OkHttpPost(private val client: OkHttpClient) : HttpPost {
    override fun post(url: String, headers: Map<String, String>, json: String): HttpResult {
        val request = Request.Builder()
            .url(url)
            .post(json.toRequestBody("application/json".toMediaType()))
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        client.newCall(request).execute().use { return HttpResult(it.code, it.body?.string().orEmpty()) }
    }
}

class CoachClient(
    private val http: HttpPost,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun ask(
        route: CoachRoute,
        text: String,
        topic: String?,
        history: List<CoachTurn>,
        creativity: Float,
        installId: String,
    ): CoachReply = when (route) {
        is CoachRoute.OwnKey -> askGemini(route, text, topic, history, creativity)
        is CoachRoute.Server -> askServer(route, text, topic, history, installId)
        CoachRoute.NotConfigured -> throw CoachException("Add your free Gemini key to start talking.", CoachException.Kind.SETUP)
    }

    /** Quick round trip used by "Test connection" in settings. */
    suspend fun test(route: CoachRoute, installId: String): CoachReply =
        ask(route, "Hello! I am testing the connection.", null, emptyList(), 0.2f, installId)

    // ----- Direct to Google Gemini ---------------------------------------------------------------

    private suspend fun askGemini(route: CoachRoute.OwnKey, text: String, topic: String?, history: List<CoachTurn>, creativity: Float): CoachReply {
        val models = listOf(route.model, AppSettings.FALLBACK_MODEL).distinct()
        var last: CoachException? = null
        for (model in models) {
            val result = post(
                url = "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent",
                headers = mapOf("x-goog-api-key" to route.key),
                body = geminiRequest(text, topic, history, creativity).toString(),
            )
            if (result.code == 200) return parseGemini(result.body, text)
            last = geminiError(result, model)
            if (result.code != 404) break // only an unknown model is worth retrying with the fallback
        }
        throw last ?: CoachException("The AI Coach didn't answer.")
    }

    internal fun geminiRequest(text: String, topic: String?, history: List<CoachTurn>, creativity: Float): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", SYSTEM_PROMPT) } } }
        putJsonArray("contents") {
            history.takeLast(20).forEach { turn ->
                addJsonObject {
                    put("role", if (turn.role == "user") "user" else "model")
                    putJsonArray("parts") { addJsonObject { put("text", turn.text) } }
                }
            }
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { addJsonObject { put("text", if (topic != null) "[Topic: $topic] $text" else text) } }
            }
        }
        putJsonObject("generationConfig") {
            put("temperature", creativity)
            put("maxOutputTokens", 400)
            put("responseMimeType", "application/json")
            putJsonObject("responseSchema") {
                put("type", "OBJECT")
                putJsonObject("properties") {
                    listOf("correctedText", "feedback", "reply").forEach { putJsonObject(it) { put("type", "STRING") } }
                }
                putJsonArray("required") { add("correctedText"); add("feedback"); add("reply") }
            }
        }
    }

    private fun parseGemini(body: String, original: String): CoachReply {
        val raw = runCatching {
            json.parseToJsonElement(body).jsonObject["candidates"]!!.jsonArray[0].jsonObject["content"]!!
                .jsonObject["parts"]!!.jsonArray.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
        }.getOrNull()
        if (raw.isNullOrBlank()) throw CoachException("The AI Coach returned an empty answer. Try rephrasing.")
        return runCatching { json.decodeFromString(CoachReply.serializer(), raw) }
            .getOrElse { CoachReply(correctedText = original, reply = raw.trim()) }
    }

    private fun geminiError(result: HttpResult, model: String): CoachException {
        val detail = runCatching {
            json.parseToJsonElement(result.body).jsonObject["error"]!!.jsonObject["message"]!!.jsonPrimitive.content
        }.getOrNull().orEmpty()
        return when {
            result.code == 400 && detail.contains("API key", ignoreCase = true) ->
                CoachException("That Gemini API key isn't valid. Check that you copied all of it.", CoachException.Kind.BAD_KEY)
            result.code == 401 || result.code == 403 ->
                CoachException("Google rejected the API key. Make sure the Generative Language API is enabled for it.", CoachException.Kind.BAD_KEY)
            result.code == 404 -> CoachException("The model \"$model\" isn't available. Pick another one in Settings → Advanced.")
            result.code == 429 -> CoachException("Gemini's free limit is reached for now. Wait a minute and try again.", CoachException.Kind.QUOTA)
            result.code >= 500 -> CoachException("Gemini is busy right now. Please try again in a moment.")
            else -> CoachException(detail.ifBlank { "Gemini returned error ${result.code}." })
        }
    }

    // ----- Coach server (api/coach.js) -----------------------------------------------------------

    private suspend fun askServer(route: CoachRoute.Server, text: String, topic: String?, history: List<CoachTurn>, installId: String): CoachReply {
        val body = buildJsonObject {
            put("mode", topic ?: "conversation")
            put("text", text)
            putJsonArray("conversationHistory") {
                history.takeLast(20).forEach { addJsonObject { put("role", it.role); put("text", it.text) } }
            }
        }
        val result = post(route.url, mapOf("Authorization" to "Bearer $installId"), body.toString())
        if (result.code == 200) {
            return runCatching { json.decodeFromString(CoachReply.serializer(), result.body) }
                .getOrElse { throw CoachException("The coach server sent an unexpected reply.") }
        }
        val detail = runCatching { json.parseToJsonElement(result.body).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
        throw when (result.code) {
            429 -> CoachException(detail ?: "The free coach server's daily limit is reached.", CoachException.Kind.QUOTA)
            else -> CoachException(detail ?: "The coach server returned error ${result.code}.")
        }
    }

    private suspend fun post(url: String, headers: Map<String, String>, body: String): HttpResult = withContext(io) {
        try {
            http.post(url, headers, body)
        } catch (e: IOException) {
            throw CoachException("Can't reach the AI Coach. Check your internet connection.", CoachException.Kind.NETWORK)
        } catch (e: IllegalArgumentException) {
            throw CoachException("The coach server address isn't a valid URL.", CoachException.Kind.SETUP)
        }
    }

    companion object {
        /** Kept in sync with api/coach.js. */
        const val SYSTEM_PROMPT = """You are EasyEnglish Coach, a warm, encouraging native English speaking partner.
The learner's message is a transcript of what they said aloud.
Respond with JSON only:
- "correctedText": the learner's sentence rewritten in natural, correct English (identical if it was already fine).
- "feedback": one short, friendly tip about the most useful correction, or "" if nothing needed fixing.
- "reply": a natural conversational reply under 30 words that ends with a question to keep them talking."""
    }
}
