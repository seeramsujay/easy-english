package com.easyenglish.app.feature.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.SecretStore
import com.easyenglish.app.core.settings.SettingsRepository
import com.easyenglish.app.core.speech.SpeechEvent
import com.easyenglish.app.core.speech.SpeechInput
import com.easyenglish.app.core.speech.SpeechOutput
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CoachError(val message: String, val kind: CoachException.Kind, val retryText: String?)

data class CoachUiState(
    val messages: List<CoachMessage> = listOf(welcome(WELCOME)),
    val thinking: Boolean = false,
    val error: CoachError? = null,
    val topic: Topic? = null,
    val listening: Boolean = false,
    /** Live transcript while listening. */
    val caption: String = "",
    val micLevel: Float = 0f,
    val savingKey: Boolean = false,
) {
    companion object {
        const val WELCOME = "Hi! I'm your English coach. Tap the mic and say anything, or pick a topic above."
        const val NEW_SESSION = "Fresh start! What would you like to talk about?"
        fun welcome(text: String) = CoachMessage(id = 0, fromUser = false, text = text)
    }
}

/** Which backend is active, for the top bar and the setup card. */
data class CoachStatus(val ready: Boolean, val label: String)

class CoachViewModel(
    private val settingsRepo: SettingsRepository,
    private val secrets: SecretStore,
    private val client: CoachClient,
    private val speechIn: SpeechInput,
    private val speechOut: SpeechOutput,
    private val buildServerUrl: String,
    /** App-wide, so the conversation survives leaving the screen (until "New conversation"). */
    private val session: MutableStateFlow<CoachUiState> = MutableStateFlow(CoachUiState()),
) : ViewModel() {

    private val _state = session.apply {
        // Anything in flight belonged to the previous screen instance; settle it.
        update { s ->
            val dangling = if (s.thinking) s.messages.lastOrNull()?.takeIf { it.fromUser } else null
            s.copy(
                messages = if (dangling != null) s.messages - dangling else s.messages,
                thinking = false, listening = false, caption = "", micLevel = 0f, savingKey = false,
            )
        }
    }
    val state: StateFlow<CoachUiState> = _state.asStateFlow()

    val status: StateFlow<CoachStatus?> = combine(settingsRepo.settings, secrets.keyHint) { s, hint ->
        when (val route = resolveRoute(s, hint?.let { "set" }, buildServerUrl)) {
            is CoachRoute.OwnKey -> CoachStatus(true, "Gemini · ${route.model.removePrefix("gemini-")}")
            is CoachRoute.Server -> CoachStatus(true, "EasyEnglish coach server")
            CoachRoute.NotConfigured -> CoachStatus(false, "Not set up")
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Recognized speech to drop into the text box when auto-send is off. */
    private val _drafts = Channel<String>(Channel.CONFLATED)
    val drafts: Flow<String> = _drafts.receiveAsFlow()

    private var nextId = (session.value.messages.maxOfOrNull { it.id } ?: 0L) + 1
    private var request: Job? = null
    private var listening: Job? = null

    fun selectTopic(topic: Topic) {
        _state.update { it.copy(topic = topic) }
        send("Let's talk about ${topic.label.lowercase()}. Please ask me the first question.", countsAsPractice = false)
    }

    fun send(raw: String, countsAsPractice: Boolean = true) {
        val text = raw.trim()
        if (text.isEmpty() || _state.value.thinking) return
        stopListening()
        speechOut.stop()
        val history = _state.value.messages
            .filter { it.id != 0L }
            .map { CoachTurn(role = if (it.fromUser) "user" else "model", text = it.text) }
        val mine = CoachMessage(id = nextId++, fromUser = true, text = text)
        _state.update { it.copy(messages = it.messages + mine, thinking = true, error = null) }

        request = viewModelScope.launch {
            val settings = settingsRepo.current()
            try {
                val route = resolveRoute(settings, secrets.apiKey(), buildServerUrl)
                val reply = client.ask(route, text, _state.value.topic?.label, history, settings.creativity, settingsRepo.installId())
                val answer = reply.reply.ifBlank { "Nice! Tell me more." }
                _state.update { s ->
                    val updated = s.messages.map {
                        if (it.id == mine.id && countsAsPractice) it.copy(correctedText = reply.correctedText, feedback = reply.feedback) else it
                    }
                    s.copy(messages = updated + CoachMessage(id = nextId++, fromUser = false, text = answer), thinking = false)
                }
                if (settings.speakReplies) speak(answer, settings)
                if (countsAsPractice) settingsRepo.recordSentence()
            } catch (e: CoachException) {
                val retry = text.takeIf { e.kind == CoachException.Kind.NETWORK || e.kind == CoachException.Kind.OTHER }
                _state.update {
                    it.copy(thinking = false, error = CoachError(e.message.orEmpty(), e.kind, retry), messages = it.messages - mine)
                }
            }
        }
    }

    fun retry() {
        val text = _state.value.error?.retryText ?: return
        _state.update { it.copy(error = null) }
        send(text)
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    fun replay(message: CoachMessage) = viewModelScope.launch { speak(message.text, settingsRepo.current()) }

    private fun speak(text: String, settings: AppSettings) = speechOut.speak(text, settings.accent.languageTag, settings.speechRate)

    /** Starts listening; tapping again stops. The caller has already obtained mic permission. */
    fun toggleListening() {
        if (_state.value.listening) {
            stopListening()
            return
        }
        if (_state.value.thinking) return
        speechOut.stop()
        _state.update { it.copy(listening = true, caption = "", micLevel = 0f, error = null) }
        listening = viewModelScope.launch {
            val settings = settingsRepo.current()
            speechIn.listen(settings.accent.languageTag).collect { event ->
                when (event) {
                    SpeechEvent.Ready -> Unit
                    is SpeechEvent.Level -> _state.update { it.copy(micLevel = event.value) }
                    is SpeechEvent.Partial -> _state.update { it.copy(caption = event.text) }
                    is SpeechEvent.Final -> {
                        _state.update { it.copy(listening = false, caption = "", micLevel = 0f) }
                        if (settings.autoSendSpeech) send(event.text) else _drafts.trySend(event.text)
                    }
                    is SpeechEvent.Failed -> _state.update {
                        it.copy(listening = false, caption = "", micLevel = 0f, error = CoachError(event.message, CoachException.Kind.OTHER, null))
                    }
                }
            }
            _state.update { it.copy(listening = false, micLevel = 0f) }
        }
    }

    private fun stopListening() {
        listening?.cancel()
        listening = null
        _state.update { it.copy(listening = false, caption = "", micLevel = 0f) }
    }

    fun micPermissionDenied() = _state.update {
        it.copy(error = CoachError("Allow microphone access to speak with the coach — or type below.", CoachException.Kind.OTHER, null))
    }

    /**
     * Inline setup: check the pasted key with one tiny request, then save it. The key is saved
     * before the check only fails for reasons other than the key itself (e.g. no internet).
     */
    fun saveApiKey(key: String) {
        val clean = key.trim()
        if (clean.isBlank() || _state.value.savingKey) return
        _state.update { it.copy(savingKey = true, error = null) }
        viewModelScope.launch {
            val s = settingsRepo.current()
            val failure = try {
                client.test(CoachRoute.OwnKey(clean, s.geminiModel), settingsRepo.installId())
                null
            } catch (e: CoachException) {
                e
            }
            if (failure?.kind != CoachException.Kind.BAD_KEY) {
                runCatching { secrets.saveApiKey(clean) }.onFailure {
                    _state.update { st -> st.copy(savingKey = false, error = CoachError(it.message.orEmpty(), CoachException.Kind.SETUP, null)) }
                    return@launch
                }
            }
            _state.update { it.copy(savingKey = false, error = failure?.let { e -> CoachError(e.message.orEmpty(), e.kind, null) }) }
        }
    }

    fun newSession() {
        request?.cancel()
        stopListening()
        speechOut.stop()
        _state.value = CoachUiState(messages = listOf(CoachUiState.welcome(CoachUiState.NEW_SESSION)))
    }

    override fun onCleared() {
        speechOut.stop()
    }
}
