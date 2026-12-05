package com.easyenglish.app

import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.CoachSource
import com.easyenglish.app.feature.coach.CoachClient
import com.easyenglish.app.feature.coach.CoachException
import com.easyenglish.app.feature.coach.CoachRoute
import com.easyenglish.app.feature.coach.CoachTurn
import com.easyenglish.app.feature.coach.HttpPost
import com.easyenglish.app.feature.coach.HttpResult
import com.easyenglish.app.feature.coach.resolveRoute
import java.io.IOException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CoachClientTest {
    private data class Call(val url: String, val headers: Map<String, String>, val body: String)
    private val calls = mutableListOf<Call>()

    private fun geminiOk(json: String) =
        HttpResult(200, """{"candidates":[{"content":{"parts":[{"text":${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(json))}}]}}]}""")

    private fun client(vararg responses: HttpResult) = CoachClient(
        HttpPost { url, headers, body ->
            calls += Call(url, headers, body)
            responses[minOf(calls.size - 1, responses.lastIndex)]
        },
    )

    private val ownKey = CoachRoute.OwnKey("AIzaTESTKEY1234567890", "gemini-flash-lite-latest")

    @Test
    fun `own key talks to Gemini with the key in a header, never the URL`() = runTest {
        val c = CoachClient({ url, h, b -> calls += Call(url, h, b); geminiOk("""{"correctedText":"I go to school.","feedback":"Use go.","reply":"Which school?"}""") }, StandardTestDispatcher(testScheduler))
        val r = c.ask(ownKey, "I goes to school", null, listOf(CoachTurn("model", "Hi"), CoachTurn("user", "Hello")), 0.7f, "id")
        assertEquals("I go to school.", r.correctedText)
        assertEquals("Which school?", r.reply)
        val call = calls.single()
        assertTrue(call.url.endsWith("/models/gemini-flash-lite-latest:generateContent"))
        assertTrue("key" !in call.url)
        assertEquals("AIzaTESTKEY1234567890", call.headers["x-goog-api-key"])
        val body = Json.parseToJsonElement(call.body).jsonObject
        val contents = body["contents"]!!.jsonArray
        assertEquals(3, contents.size)
        assertEquals("model", contents[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("application/json", body["generationConfig"]!!.jsonObject["responseMimeType"]!!.jsonPrimitive.content)
    }

    @Test
    fun `topic is prefixed to the learner's text`() {
        val body = CoachClient({ _, _, _ -> HttpResult(200, "") }).geminiRequest("Hi", "Job Interview", emptyList(), 0.5f)
        val text = body["contents"]!!.jsonArray.last().jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertEquals("[Topic: Job Interview] Hi", text)
    }

    @Test
    fun `unknown model falls back to the stable alias`() = runTest {
        val c = client(HttpResult(404, """{"error":{"message":"not found"}}"""), geminiOk("""{"correctedText":"","feedback":"","reply":"Hi!"}"""))
        assertEquals("Hi!", c.ask(CoachRoute.OwnKey("k".repeat(30), "gemini-old"), "hello", null, emptyList(), 0.5f, "id").reply)
        assertTrue(calls[1].url.contains(AppSettings.FALLBACK_MODEL))
    }

    @Test
    fun `invalid key is reported clearly and not retried`() = runTest {
        val e = expectCoach { client(HttpResult(400, """{"error":{"message":"API key not valid. Please pass a valid API key."}}""")).ask(ownKey, "hi", null, emptyList(), 0.5f, "id") }
        assertEquals(CoachException.Kind.BAD_KEY, e.kind)
        assertEquals(1, calls.size)
    }

    @Test
    fun `rate limit maps to quota`() = runTest {
        assertEquals(CoachException.Kind.QUOTA, expectCoach { client(HttpResult(429, "{}")).ask(ownKey, "hi", null, emptyList(), 0.5f, "id") }.kind)
    }

    @Test
    fun `non-JSON model text still becomes a reply`() = runTest {
        val r = client(geminiOk("Great sentence!")).ask(ownKey, "hello", null, emptyList(), 0.5f, "id")
        assertEquals("Great sentence!", r.reply)
        assertEquals("hello", r.correctedText)
    }

    @Test
    fun `server route sends the anonymous install id and surfaces errors`() = runTest {
        val c = client(HttpResult(200, """{"correctedText":"a","feedback":"","reply":"b"}"""))
        c.ask(CoachRoute.Server("https://x.test/api/coach"), "hello", null, emptyList(), 0.5f, "install-123")
        assertEquals("Bearer install-123", calls.single().headers["Authorization"])
        val e = expectCoach { client(HttpResult(429, """{"error":"Daily limit reached"}""")).ask(CoachRoute.Server("https://x.test"), "hi", null, emptyList(), 0.5f, "id") }
        assertEquals("Daily limit reached", e.message)
    }

    @Test
    fun `network errors are friendly`() = runTest {
        val c = CoachClient({ _, _, _ -> throw IOException("down") })
        assertEquals(CoachException.Kind.NETWORK, expectCoach { c.ask(ownKey, "hi", null, emptyList(), 0.5f, "id") }.kind)
    }

    @Test
    fun `route resolution prefers the learner's key in automatic mode`() {
        val s = AppSettings()
        assertEquals(CoachRoute.NotConfigured, resolveRoute(s, null, ""))
        assertTrue(resolveRoute(s, null, "https://built.in") is CoachRoute.Server)
        assertTrue(resolveRoute(s, "key", "https://built.in") is CoachRoute.OwnKey)
        assertEquals(CoachRoute.NotConfigured, resolveRoute(s.copy(coachSource = CoachSource.OWN_KEY), null, "https://built.in"))
        assertTrue(resolveRoute(s.copy(coachSource = CoachSource.SERVER, coachServerUrl = "https://mine"), "key", "") is CoachRoute.Server)
    }

    private suspend fun expectCoach(block: suspend () -> Unit): CoachException {
        try {
            block()
        } catch (e: CoachException) {
            return e
        }
        fail("Expected CoachException")
        throw AssertionError()
    }
}
