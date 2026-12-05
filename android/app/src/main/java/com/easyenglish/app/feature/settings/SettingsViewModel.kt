package com.easyenglish.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.easyenglish.app.AppContainer
import com.easyenglish.app.BuildConfig
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.feature.call.normalizeSignalingUrl
import com.easyenglish.app.feature.coach.CoachException
import com.easyenglish.app.feature.coach.CoachRoute
import com.easyenglish.app.feature.coach.resolveRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** Result of a "Test" button: null = idle. */
data class TestResult(val running: Boolean = false, val ok: Boolean = false, val message: String = "")

class SettingsViewModel(private val c: AppContainer) : ViewModel() {

    val settings: StateFlow<AppSettings?> = c.settings.settings
        .map<AppSettings, AppSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val keyHint: StateFlow<String?> = c.secrets.keyHint

    private val _coachTest = MutableStateFlow<TestResult?>(null)
    val coachTest: StateFlow<TestResult?> = _coachTest.asStateFlow()

    private val _serverTest = MutableStateFlow<TestResult?>(null)
    val serverTest: StateFlow<TestResult?> = _serverTest.asStateFlow()

    val speechRecognitionAvailable: Boolean get() = c.speechInput.isAvailable
    val buildCoachServer: String = BuildConfig.COACH_SERVER_URL
    val buildSignalingServer: String = BuildConfig.SIGNALING_URL
    val version: String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { c.settings.update(transform) }
        if (_coachTest.value?.running == false) _coachTest.value = null
    }

    fun saveApiKey(key: String) = viewModelScope.launch {
        if (key.isBlank()) return@launch
        runCatching { c.secrets.saveApiKey(key) }
            .onSuccess { testCoach() }
            .onFailure { _coachTest.value = TestResult(ok = false, message = it.message ?: "Couldn't save the key.") }
    }

    fun clearApiKey() = viewModelScope.launch {
        c.secrets.clearApiKey()
        _coachTest.value = null
    }

    fun testCoach() {
        _coachTest.value = TestResult(running = true)
        viewModelScope.launch {
            val s = c.settings.current()
            val route = resolveRoute(s, c.secrets.apiKey(), c.buildCoachServerUrl)
            _coachTest.value = try {
                if (route == CoachRoute.NotConfigured) {
                    TestResult(ok = false, message = "Nothing to test yet — add a Gemini key or a coach server.")
                } else {
                    val reply = c.coach.test(route, c.settings.installId())
                    TestResult(ok = true, message = "Connected. The coach says: “${reply.reply.take(80)}”")
                }
            } catch (e: CoachException) {
                TestResult(ok = false, message = e.message.orEmpty())
            }
        }
    }

    /** Hits the signaling server's /health endpoint. */
    fun testSignaling() {
        _serverTest.value = TestResult(running = true)
        viewModelScope.launch {
            val s = c.settings.current()
            val base = c.signalingUrl(s)
            _serverTest.value = if (base == null && s.ntfyFallback) {
                testNtfy(s.ntfyServer)
            } else if (base == null) {
                TestResult(ok = false, message = "No server address set.")
            } else {
                val health = base.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://") + "/health"
                withContext(Dispatchers.IO) {
                    runCatching {
                        c.http.newCall(Request.Builder().url(health).build()).execute().use { r ->
                            val body = r.body?.string().orEmpty()
                            if (r.isSuccessful && body.contains("easyenglish-signaling")) {
                                TestResult(ok = true, message = "Server is up and ready for calls.")
                            } else {
                                TestResult(ok = false, message = "That address answered, but it isn't an EasyEnglish signaling server (HTTP ${r.code}).")
                            }
                        }
                    }.getOrElse { TestResult(ok = false, message = "Couldn't reach $health") }
                }
            }
        }
    }

    /** ntfy exposes /v1/health → {"healthy":true}. */
    private suspend fun testNtfy(server: String): TestResult = withContext(Dispatchers.IO) {
        val url = server.trimEnd('/') + "/v1/health"
        runCatching {
            c.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful && r.body?.string().orEmpty().contains("\"healthy\":true")) {
                    TestResult(ok = true, message = "No server set — calls will use the public relay at ${server.removePrefix("https://")}, which is reachable.")
                } else {
                    TestResult(ok = false, message = "The public relay answered with HTTP ${r.code}.")
                }
            }
        }.getOrElse { TestResult(ok = false, message = "Couldn't reach the public relay at $url") }
    }

    fun clearServerTest() {
        _serverTest.value = null
    }

    fun previewVoice() = viewModelScope.launch {
        val s = c.settings.current()
        c.speechOutput.speak("Hi! This is how your English coach sounds.", s.accent.languageTag, s.speechRate)
    }

    fun resetProgress() = viewModelScope.launch { c.settings.resetProgress() }

    fun resetSettings() = viewModelScope.launch {
        c.settings.resetSettings()
        _coachTest.value = null
        _serverTest.value = null
    }

    companion object {
        /**
         * Error message for a signaling address, or null if it's fine. Blank means "use the build
         * default". Release builds only allow encrypted (wss/https) connections.
         */
        fun signalingUrlError(raw: String, allowInsecure: Boolean = BuildConfig.DEBUG): String? {
            if (raw.isBlank()) return null
            val ws = normalizeSignalingUrl(raw) ?: return "That isn't a valid server address"
            if (ws.replaceFirst("ws", "http").toHttpUrlOrNull() == null) return "That isn't a valid server address"
            if (!allowInsecure && ws.startsWith("ws://")) return "Use a secure address (https:// or wss://)"
            return null
        }

        fun httpUrlError(raw: String, allowInsecure: Boolean = BuildConfig.DEBUG): String? {
            if (raw.isBlank()) return null
            val url = raw.trim().toHttpUrlOrNull() ?: return "Enter a full https:// URL"
            if (!allowInsecure && !url.isHttps) return "Use a secure https:// address"
            return null
        }
    }
}
