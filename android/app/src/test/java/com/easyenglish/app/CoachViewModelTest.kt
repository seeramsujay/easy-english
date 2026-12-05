package com.easyenglish.app

import com.easyenglish.app.core.settings.Accent
import com.easyenglish.app.core.speech.SpeechEvent
import com.easyenglish.app.feature.coach.COACH_TOPICS
import com.easyenglish.app.feature.coach.CoachClient
import com.easyenglish.app.feature.coach.CoachException
import com.easyenglish.app.feature.coach.CoachUiState
import com.easyenglish.app.feature.coach.CoachViewModel
import com.easyenglish.app.feature.coach.HttpPost
import com.easyenglish.app.feature.coach.HttpResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoachViewModelTest {
    private lateinit var main: TestDispatcher
    private val bodies = mutableListOf<String>()
    private var response = gemini("""{"correctedText":"I go to school.","feedback":"Use go with I.","reply":"Nice! Which school?"}""")
    private val settings = memorySettings()
    private val secrets = FakeSecrets("AIzaTESTKEY1234567890")
    private val speechIn = FakeSpeechInput()
    private val speechOut = FakeSpeechOutput()

    @Before fun setUp() {
        main = StandardTestDispatcher()
        Dispatchers.setMain(main)
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun gemini(text: String) = HttpResult(
        200,
        """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}}]}""",
    )

    private val session = kotlinx.coroutines.flow.MutableStateFlow(CoachUiState())

    private fun vm() = CoachViewModel(
        settings, secrets,
        CoachClient(HttpPost { _, _, body -> bodies += body; response }, io = main),
        speechIn, speechOut, buildServerUrl = "", session = session,
    )

    @Test
    fun `the conversation survives leaving and reopening the coach`() = runTest(main) {
        vm().send("Hello")
        advanceUntilIdle()
        val reopened = vm()
        assertEquals(3, reopened.state.value.messages.size)
        reopened.send("Second")
        advanceUntilIdle()
        assertEquals("message ids stay unique", 5, reopened.state.value.messages.map { it.id }.toSet().size)
    }

    @Test
    fun `a request cut off by leaving the screen doesn't leave a dangling bubble`() = runTest(main) {
        vm().send("Hello")
        // Not advanced: the request is still in flight when the screen goes away.
        val reopened = vm()
        assertFalse(reopened.state.value.thinking)
        assertEquals(1, reopened.state.value.messages.size)
    }

    @Test
    fun `a sentence gets a correction, a spoken reply, and counts as practice`() = runTest(main) {
        val vm = vm()
        vm.send("I goes to school")
        advanceUntilIdle()
        val s = vm.state.value
        assertFalse(s.thinking)
        assertEquals(3, s.messages.size)
        assertTrue(s.messages[1].hasCorrection)
        assertEquals("Nice! Which school?", s.messages[2].text)
        assertEquals("Nice! Which school?" to "en-US", speechOut.spoken.single())
        assertEquals(1, settings.progress.first().sentences)
        assertFalse("welcome bubble is not sent as history", bodies.single().contains(CoachUiState.WELCOME))
    }

    @Test
    fun `replies are not spoken when turned off`() = runTest(main) {
        settings.update { it.copy(speakReplies = false) }
        val vm = vm()
        vm.send("Hello")
        advanceUntilIdle()
        assertTrue(speechOut.spoken.isEmpty())
    }

    @Test
    fun `status says setup is needed without a key or server`() = runTest(main) {
        secrets.clearApiKey()
        val vm = vm()
        advanceUntilIdle()
        assertFalse(vm.status.value!!.ready)
        secrets.saveApiKey("AIzaANOTHERKEY123456789")
        advanceUntilIdle()
        assertTrue(vm.status.value!!.ready)
    }

    @Test
    fun `network failure drops the bubble and offers retry`() = runTest(main) {
        response = HttpResult(503, "{}")
        val vm = vm()
        vm.send("Hello")
        advanceUntilIdle()
        assertEquals("Hello", vm.state.value.error!!.retryText)
        assertEquals(1, vm.state.value.messages.size)
        response = gemini("""{"correctedText":"Hello","feedback":"","reply":"Hi!"}""")
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertEquals(3, vm.state.value.messages.size)
    }

    @Test
    fun `bad key points to settings instead of retry`() = runTest(main) {
        response = HttpResult(400, """{"error":{"message":"API key not valid"}}""")
        val vm = vm()
        vm.send("Hello")
        advanceUntilIdle()
        assertEquals(CoachException.Kind.BAD_KEY, vm.state.value.error!!.kind)
        assertNull(vm.state.value.error!!.retryText)
    }

    @Test
    fun `speech shows live captions in the chosen accent, then sends`() = runTest(main) {
        settings.update { it.copy(accent = Accent.UK) }
        speechIn.script = listOf(SpeechEvent.Ready, SpeechEvent.Level(0.6f), SpeechEvent.Partial("I want"), SpeechEvent.Final("I want a coffee"))
        val vm = vm()
        vm.toggleListening()
        advanceTimeBy(350)
        assertTrue(vm.state.value.listening)
        assertEquals("I want", vm.state.value.caption)
        assertEquals("en-GB", speechIn.lastLanguage)
        advanceUntilIdle()
        assertFalse(vm.state.value.listening)
        assertEquals("I want a coffee", vm.state.value.messages[1].text)
    }

    @Test
    fun `with auto-send off, speech becomes an editable draft`() = runTest(main) {
        settings.update { it.copy(autoSendSpeech = false) }
        speechIn.script = listOf(SpeechEvent.Final("Draft me"))
        val vm = vm()
        vm.toggleListening()
        advanceUntilIdle()
        assertEquals("Draft me", vm.drafts.first())
        assertEquals(1, vm.state.value.messages.size)
    }

    @Test
    fun `speech errors are shown without a retry`() = runTest(main) {
        speechIn.script = listOf(SpeechEvent.Failed("I didn't catch that.", retryable = true))
        val vm = vm()
        vm.toggleListening()
        advanceUntilIdle()
        assertEquals("I didn't catch that.", vm.state.value.error!!.message)
        assertFalse(vm.state.value.listening)
    }

    @Test
    fun `topic starter does not count as a practiced sentence`() = runTest(main) {
        val vm = vm()
        vm.selectTopic(COACH_TOPICS[1])
        advanceUntilIdle()
        assertEquals(COACH_TOPICS[1], vm.state.value.topic)
        assertTrue(bodies.single().contains("[Topic: Job Interview]"))
        assertEquals(0, settings.progress.first().sentences)
        assertFalse(vm.state.value.messages[1].hasCorrection)
    }

    @Test
    fun `a good key is saved after it is checked`() = runTest(main) {
        secrets.clearApiKey()
        val vm = vm()
        vm.saveApiKey("  AIzaGOODKEY12345678901  ")
        advanceUntilIdle()
        assertEquals("AIzaGOODKEY12345678901", secrets.apiKey())
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.savingKey)
    }

    @Test
    fun `a bad key is never saved`() = runTest(main) {
        secrets.clearApiKey()
        response = HttpResult(400, """{"error":{"message":"API key not valid"}}""")
        val vm = vm()
        vm.saveApiKey("AIzaWRONGKEY1234567890")
        advanceUntilIdle()
        assertNull(secrets.apiKey())
        assertEquals(CoachException.Kind.BAD_KEY, vm.state.value.error!!.kind)
    }
}
