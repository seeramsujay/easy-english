package com.easyenglish.app.feature.call

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface CallMode {
    data object CreateRoom : CallMode
    data class JoinRoom(val code: String) : CallMode
    data object Random : CallMode
}

sealed interface CallPhase {
    /** Random mode: waiting in the lobby for another learner. */
    data object Matching : CallPhase
    /** In a room on our own; share [code] with a friend. */
    data class WaitingForFriend(val code: String) : CallPhase
    data object Joining : CallPhase
    data class Connecting(val partner: String) : CallPhase
    data class Connected(val partner: String) : CallPhase
    data class Reconnecting(val partner: String) : CallPhase
    data class Ended(val title: String, val detail: String?, val canRetry: Boolean, val seconds: Int) : CallPhase
}

data class CallUiState(
    val phase: CallPhase = CallPhase.Joining,
    val muted: Boolean = false,
    val speakerOn: Boolean = true,
    val sas: SasCode? = null,
)

/**
 * One practice call: signaling → WebRTC → audio. Lives as long as the call screen, survives
 * rotation, and always cleans up (socket, peer connection, audio mode, notification).
 */
class CallViewModel(
    private val mode: CallMode,
    private val settingsRepo: SettingsRepository,
    private val connectorFor: (AppSettings) -> SignalingConnector,
    /** Backup relay (the public ntfy one) tried once if [connectorFor]'s server can't be reached. */
    private val fallbackFor: (AppSettings) -> SignalingConnector? = { null },
    private val media: MediaSessionFactory,
    private val environment: CallEnvironment,
    /** Outlives the screen, so practice time is saved even when the user leaves right away. */
    private val appScope: CoroutineScope,
    private val connectTimeoutMs: Long = 30_000,
) : ViewModel() {

    private val _state = MutableStateFlow(CallUiState())
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    /** Separate so the once-a-second tick only redraws the timer. */
    private val _seconds = MutableStateFlow(0)
    val seconds: StateFlow<Int> = _seconds.asStateFlow()

    private var signaling: SignalingConnection? = null
    private var session: MediaSession? = null
    private var callJob: Job? = null
    private var ticker: Job? = null
    private var timeout: Job? = null
    private var partner = "your partner"
    private var everConnected = false
    private var finished = false

    init {
        start()
    }

    fun retry() {
        cleanup()
        finished = false
        everConnected = false
        _seconds.value = 0
        _state.value = CallUiState()
        start()
    }

    private fun start() {
        callJob = viewModelScope.launch {
            val settings = settingsRepo.current()
            iceConfigError(settings)?.let { return@launch end("Can't start the call", it, canRetry = false) }
            val relays = listOfNotNull(connectorFor(settings), fallbackFor(settings))
            val code = when (mode) {
                CallMode.CreateRoom -> RoomCode.generate() // same code on every relay we try
                is CallMode.JoinRoom -> mode.code
                CallMode.Random -> null
            }
            for ((i, relay) in relays.withIndex()) {
                val canFailOver = i < relays.lastIndex
                val room = code ?: run {
                    _state.update { it.copy(phase = CallPhase.Matching) }
                    when (val r = matchmake(relay, canFailOver)) {
                        is Lobby.Room -> r.code
                        Lobby.Unreachable -> null
                        Lobby.Ended -> return@launch
                    }
                } ?: continue
                if (joinRoom(relay, settings, room, canFailOver)) return@launch
            }
        }
    }

    private sealed interface Lobby {
        data class Room(val code: String) : Lobby
        data object Unreachable : Lobby
        data object Ended : Lobby
    }

    /** Waits in the lobby. [Lobby.Unreachable] means the relay never answered and another may be tried. */
    private suspend fun matchmake(connector: SignalingConnector, canFailOver: Boolean): Lobby {
        val lobby = connector.connect(OkHttpSignalingConnector.MATCH_PATH)
        signaling = lobby
        var room: String? = null
        var heard = false
        var unreachable = false
        lobby.events.collect { event ->
            when (event) {
                is SignalEvent.Matched -> {
                    room = event.room
                    lobby.close()
                }
                is SignalEvent.Failed -> if (!heard && canFailOver) {
                    unreachable = true
                    lobby.close()
                } else {
                    end("Couldn't find a partner", event.message, canRetry = true)
                }
                else -> heard = true
            }
        }
        room?.let { return Lobby.Room(it) }
        if (unreachable) return Lobby.Unreachable
        if (!finished) end("Couldn't find a partner", "The call server closed the connection.", canRetry = true)
        return Lobby.Ended
    }

    /** Returns false if the relay never answered and another may be tried; true once the call is handled. */
    private suspend fun joinRoom(connector: SignalingConnector, settings: AppSettings, code: String, canFailOver: Boolean): Boolean {
        val conn = connector.connect(OkHttpSignalingConnector.roomPath(code, settings.displayName))
        signaling = conn
        var isHost = false
        var heard = false
        var unreachable = false
        conn.events.collect { event ->
            if (event !is SignalEvent.Failed) heard = true
            when (event) {
                is SignalEvent.Welcome -> {
                    isHost = event.isHost
                    // Alone in the room: show the code (random rooms just say "connecting").
                    if (isHost && mode != CallMode.Random) _state.update { it.copy(phase = CallPhase.WaitingForFriend(code)) }
                }
                is SignalEvent.PeerJoined -> {
                    event.isHost?.let { isHost = it }
                    partner = event.name
                    startMedia(settings, conn, isHost)
                }
                is SignalEvent.Signal -> runCatching { session?.handleSignal(event.data) }
                SignalEvent.PeerLeft -> end(
                    title = if (everConnected) "Call ended" else "Your partner left",
                    detail = if (everConnected) "$partner hung up." else null,
                    canRetry = !everConnected,
                )
                SignalEvent.RoomFull -> end("That room is full", "Two people are already talking in room $code.", canRetry = false)
                is SignalEvent.Failed -> when {
                    !heard && canFailOver -> {
                        unreachable = true
                        conn.close()
                    }
                    !everConnected -> end("Couldn't connect", event.message, canRetry = true)
                }
                SignalEvent.Waiting, is SignalEvent.Matched -> Unit
            }
        }
        if (unreachable) return false
        // The socket closed. Once audio is flowing peer-to-peer the call carries on without it.
        if (!everConnected && !finished) end("Couldn't connect", "The call server closed the connection.", canRetry = true)
        return true
    }

    private suspend fun startMedia(settings: AppSettings, conn: SignalingConnection, isHost: Boolean) {
        session?.close()
        _state.update { it.copy(phase = CallPhase.Connecting(partner)) }
        val s = runCatching { media.create(settings) }.getOrElse {
            return end("Couldn't start audio", it.message, canRetry = true)
        }
        session = s
        s.setMuted(_state.value.muted)
        environment.start(partner, _state.value.speakerOn)
        // UNDISPATCHED: subscribe before createOffer() below emits, so no signal is ever missed.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            s.events.collect { event ->
                when (event) {
                    is MediaEvent.LocalSignal -> conn.sendSignal(event.data)
                    is MediaEvent.State -> onMediaState(event.state)
                }
            }
        }
        timeout?.cancel()
        timeout = viewModelScope.launch {
            delay(connectTimeoutMs)
            if (!everConnected) end("Couldn't connect audio", NAT_HINT, canRetry = true)
        }
        if (isHost) runCatching { s.createOffer() }.onFailure { end("Couldn't start audio", it.message, canRetry = true) }
    }

    private fun onMediaState(state: MediaState) {
        when (state) {
            MediaState.CONNECTED -> {
                everConnected = true
                timeout?.cancel()
                _state.update { it.copy(phase = CallPhase.Connected(partner), sas = session?.sas() ?: it.sas) }
                if (ticker == null) {
                    ticker = viewModelScope.launch {
                        while (true) {
                            delay(1_000)
                            _seconds.update { it + 1 }
                        }
                    }
                }
            }
            MediaState.DISCONNECTED -> if (everConnected) _state.update { it.copy(phase = CallPhase.Reconnecting(partner)) }
            MediaState.FAILED -> end(
                if (everConnected) "Call dropped" else "Couldn't connect audio",
                if (everConnected) "The connection to $partner was lost." else NAT_HINT,
                canRetry = true,
            )
            MediaState.CONNECTING -> Unit
        }
    }

    fun toggleMute() {
        val muted = !_state.value.muted
        session?.setMuted(muted)
        _state.update { it.copy(muted = muted) }
    }

    fun toggleSpeaker() {
        val on = !_state.value.speakerOn
        environment.setSpeaker(on)
        _state.update { it.copy(speakerOn = on) }
    }

    fun hangUp() = end("Call ended", if (everConnected) "Nice practice with $partner!" else null, canRetry = false)

    private fun end(title: String, detail: String?, canRetry: Boolean) {
        if (finished) return
        finished = true
        val secs = _seconds.value
        cleanup()
        _state.update { it.copy(phase = CallPhase.Ended(title, detail, canRetry, secs)) }
        if (secs > 0) appScope.launch { settingsRepo.recordCall(secs.toLong()) }
    }

    private fun cleanup() {
        timeout?.cancel()
        ticker?.cancel()
        ticker = null
        signaling?.close()
        signaling = null
        session?.close()
        session = null
        environment.stop()
        callJob?.cancel()
    }

    override fun onCleared() {
        // Screen closed mid-call (e.g. back gesture): end properly so the time still counts.
        end("Call ended", null, canRetry = false)
    }

    companion object {
        const val NAT_HINT = "Some networks block direct calls. Try Wi-Fi on both phones, or add a TURN server in Settings → Advanced."

        fun formatDuration(totalSeconds: Int): String = "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    }
}
