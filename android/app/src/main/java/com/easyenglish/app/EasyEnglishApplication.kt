package com.easyenglish.app

import android.app.Application
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.SecretStore
import com.easyenglish.app.core.settings.SettingsRepository
import com.easyenglish.app.core.settings.TinkSecretStore
import com.easyenglish.app.core.speech.AndroidSpeechInput
import com.easyenglish.app.core.speech.AndroidSpeechOutput
import com.easyenglish.app.core.speech.SpeechInput
import com.easyenglish.app.core.speech.SpeechOutput
import com.easyenglish.app.feature.call.AndroidCallEnvironment
import com.easyenglish.app.feature.call.CallEnvironment
import com.easyenglish.app.feature.call.NtfySignalingConnector
import com.easyenglish.app.feature.call.OkHttpSignalingConnector
import com.easyenglish.app.feature.call.SignalingConnector
import com.easyenglish.app.feature.call.WebRtcEngine
import com.easyenglish.app.feature.call.normalizeSignalingUrl
import com.easyenglish.app.feature.coach.CoachClient
import com.easyenglish.app.feature.coach.CoachUiState
import kotlinx.coroutines.flow.MutableStateFlow
import com.easyenglish.app.feature.coach.OkHttpPost
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

class EasyEnglishApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** The whole dependency graph. Small enough that a DI framework would only add build time. */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsRepository(app)
    val secrets: SecretStore = TinkSecretStore(app)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    val coach = CoachClient(OkHttpPost(http))
    /** The current coach conversation, kept in memory while the app runs. */
    val coachSession = MutableStateFlow(CoachUiState())
    val speechInput: SpeechInput = AndroidSpeechInput(app)
    val speechOutput: SpeechOutput by lazy { AndroidSpeechOutput(app) }
    val webRtc = WebRtcEngine(app)
    val callEnvironment: CallEnvironment = AndroidCallEnvironment(app)

    /** Built-in defaults from the build (see android/app/build.gradle.kts); settings can override. */
    val buildCoachServerUrl: String = BuildConfig.COACH_SERVER_URL
    fun signalingUrl(s: AppSettings): String? = normalizeSignalingUrl(s.signalingUrl.ifBlank { BuildConfig.SIGNALING_URL })

    /** Calls work if a signaling server is set, or via the public ntfy relay when allowed. */
    fun callsAvailable(s: AppSettings): Boolean = signalingUrl(s) != null || s.ntfyFallback
    fun usingNtfy(s: AppSettings): Boolean = signalingUrl(s) == null && s.ntfyFallback

    fun signalingConnector(s: AppSettings): SignalingConnector {
        signalingUrl(s)?.let { return OkHttpSignalingConnector(http, it) }
        check(s.ntfyFallback) { "No signaling server configured" }
        return NtfySignalingConnector(http, s.ntfyServer)
    }

    /** When a real server is in use, the public relay becomes its automatic backup. */
    fun fallbackConnector(s: AppSettings): SignalingConnector? =
        if (signalingUrl(s) != null && s.ntfyFallback) NtfySignalingConnector(http, s.ntfyServer) else null
}

/** Keeps ViewModel factories one line: `viewModel { MyViewModel(container.settings) }`. */
val CreationExtras.container: AppContainer
    get() = (this[APPLICATION_KEY] as EasyEnglishApplication).container
