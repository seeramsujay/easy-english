package com.easyenglish.app.feature.call

import android.content.Context
import com.easyenglish.app.core.settings.AppSettings
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule

enum class MediaState { CONNECTING, CONNECTED, DISCONNECTED, FAILED }

sealed interface MediaEvent {
    /** Something to forward to the other phone through the signaling server. */
    data class LocalSignal(val data: JsonObject) : MediaEvent
    data class State(val state: MediaState) : MediaEvent
}

/** One audio call's peer connection. */
interface MediaSession {
    val events: Flow<MediaEvent>
    suspend fun createOffer()
    suspend fun handleSignal(data: JsonObject)
    fun setMuted(muted: Boolean)
    fun sas(): SasCode?
    fun close()
}

fun interface MediaSessionFactory {
    fun create(settings: AppSettings): MediaSession
}

data class IceConfig(val servers: List<PeerConnection.IceServer>, val relayOnly: Boolean)

fun iceServerUrls(settings: AppSettings): List<String> =
    settings.stunServers.split(',', '\n', ' ').map { it.trim() }.filter { it.startsWith("stun:") || it.startsWith("stuns:") }

fun iceConfigError(settings: AppSettings): String? = when {
    settings.relayOnly && settings.turnUrl.isBlank() -> "Relay-only mode needs a TURN server (Settings → Advanced)."
    settings.turnUrl.isNotBlank() && !(settings.turnUrl.startsWith("turn:") || settings.turnUrl.startsWith("turns:")) ->
        "The TURN address must start with turn: or turns:"
    else -> null
}

/** Owns the process-wide PeerConnectionFactory (created on first call, reused afterwards). */
class WebRtcEngine(private val context: Context) : MediaSessionFactory {
    private val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
        )
        val adm = JavaAudioDeviceModule.builder(context.applicationContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        PeerConnectionFactory.builder().setAudioDeviceModule(adm).createPeerConnectionFactory()
    }

    override fun create(settings: AppSettings): MediaSession {
        val servers = buildList {
            iceServerUrls(settings).forEach { add(PeerConnection.IceServer.builder(it).createIceServer()) }
            if (settings.turnUrl.isNotBlank()) {
                add(
                    PeerConnection.IceServer.builder(settings.turnUrl.trim())
                        .setUsername(settings.turnUsername)
                        .setPassword(settings.turnPassword)
                        .createIceServer(),
                )
            }
        }
        return WebRtcSession(factory, IceConfig(servers, settings.relayOnly), settings.echoCancellation, settings.noiseSuppression)
    }
}

private class WebRtcSession(
    factory: PeerConnectionFactory,
    ice: IceConfig,
    echoCancellation: Boolean,
    noiseSuppression: Boolean,
) : MediaSession {

    // A buffered channel, not a SharedFlow: ICE candidates gathered before anyone collects must not be lost.
    private val _events = Channel<MediaEvent>(Channel.UNLIMITED)
    override val events: Flow<MediaEvent> = _events.receiveAsFlow()

    private val pendingCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet = false

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) {
            _events.trySend(
                MediaEvent.LocalSignal(
                    buildJsonObject {
                        putJsonObject("candidate") {
                            put("candidate", candidate.sdp)
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                        }
                    },
                ),
            )
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            val mapped = when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> MediaState.CONNECTED
                PeerConnection.PeerConnectionState.DISCONNECTED -> MediaState.DISCONNECTED
                PeerConnection.PeerConnectionState.FAILED -> MediaState.FAILED
                PeerConnection.PeerConnectionState.NEW, PeerConnection.PeerConnectionState.CONNECTING -> MediaState.CONNECTING
                PeerConnection.PeerConnectionState.CLOSED -> return
            }
            _events.trySend(MediaEvent.State(mapped))
        }

        // Remote audio plays through the audio device module automatically.
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private val pc: PeerConnection = requireNotNull(
        factory.createPeerConnection(
            PeerConnection.RTCConfiguration(ice.servers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                iceTransportsType = if (ice.relayOnly) PeerConnection.IceTransportsType.RELAY else PeerConnection.IceTransportsType.ALL
            },
            observer,
        ),
    ) { "Could not create a peer connection" }

    private val audioSource: AudioSource = factory.createAudioSource(
        MediaConstraints().apply {
            mandatory += MediaConstraints.KeyValuePair("googEchoCancellation", echoCancellation.toString())
            mandatory += MediaConstraints.KeyValuePair("googNoiseSuppression", noiseSuppression.toString())
            mandatory += MediaConstraints.KeyValuePair("googAutoGainControl", "true")
            mandatory += MediaConstraints.KeyValuePair("googHighpassFilter", "true")
        },
    )
    private val track: AudioTrack = factory.createAudioTrack("ee-audio", audioSource).also {
        pc.addTrack(it, listOf("ee-stream"))
    }

    override suspend fun createOffer() {
        val offer = pc.awaitCreate(offer = true)
        pc.awaitSetLocal(offer)
        _events.trySend(MediaEvent.LocalSignal(sdpJson(offer)))
    }

    override suspend fun handleSignal(data: JsonObject) {
        val sdp = data["sdp"] as? JsonObject
        val candidate = data["candidate"] as? JsonObject
        when {
            sdp != null -> {
                val type = sdp["type"]?.jsonPrimitive?.contentOrNull ?: return
                val text = sdp["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                pc.awaitSetRemote(SessionDescription(SessionDescription.Type.fromCanonicalForm(type), text))
                remoteDescriptionSet = true
                pendingCandidates.forEach(pc::addIceCandidate)
                pendingCandidates.clear()
                if (type == "offer") {
                    val answer = pc.awaitCreate(offer = false)
                    pc.awaitSetLocal(answer)
                    _events.trySend(MediaEvent.LocalSignal(sdpJson(answer)))
                }
            }
            candidate != null -> {
                val ice = IceCandidate(
                    candidate["sdpMid"]?.jsonPrimitive?.contentOrNull ?: "0",
                    candidate["sdpMLineIndex"]?.jsonPrimitive?.intOrNull ?: 0,
                    candidate["candidate"]?.jsonPrimitive?.contentOrNull ?: return,
                )
                if (remoteDescriptionSet) pc.addIceCandidate(ice) else pendingCandidates += ice
            }
        }
    }

    override fun setMuted(muted: Boolean) {
        track.setEnabled(!muted)
    }

    override fun sas(): SasCode? {
        val local = pc.localDescription?.description ?: return null
        val remote = pc.remoteDescription?.description ?: return null
        return Sas.fromSdp(local, remote)
    }

    override fun close() {
        _events.close()
        runCatching { pc.dispose() }
        runCatching { track.dispose() }
        runCatching { audioSource.dispose() }
    }

    private fun sdpJson(desc: SessionDescription) = buildJsonObject {
        putJsonObject("sdp") {
            put("type", desc.type.canonicalForm())
            put("sdp", desc.description)
        }
    }
}

private suspend fun PeerConnection.awaitCreate(offer: Boolean): SessionDescription = suspendCancellableCoroutine { cont ->
    val observer = object : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) = cont.resume(desc)
        override fun onCreateFailure(error: String?) = cont.resumeWithException(IllegalStateException(error ?: "createSdp failed"))
        override fun onSetSuccess() = Unit
        override fun onSetFailure(error: String?) = Unit
    }
    val constraints = MediaConstraints().apply { mandatory += MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true") }
    if (offer) createOffer(observer, constraints) else createAnswer(observer, constraints)
}

private suspend fun PeerConnection.awaitSetLocal(desc: SessionDescription) = awaitSet { setLocalDescription(it, desc) }

private suspend fun PeerConnection.awaitSetRemote(desc: SessionDescription) = awaitSet { setRemoteDescription(it, desc) }

private suspend fun awaitSet(block: (SdpObserver) -> Unit) = suspendCancellableCoroutine { cont ->
    block(object : SdpObserver {
        override fun onSetSuccess() = cont.resume(Unit)
        override fun onSetFailure(error: String?) = cont.resumeWithException(IllegalStateException(error ?: "setSdp failed"))
        override fun onCreateSuccess(desc: SessionDescription?) = Unit
        override fun onCreateFailure(error: String?) = Unit
    })
}
