package com.easyenglish.app.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Settings and progress, persisted with DataStore. The API key lives in [SecretStore]. */
class SettingsRepository(
    private val store: DataStore<Preferences>,
    private val today: () -> LocalDate = LocalDate::now,
) {
    constructor(context: Context) : this(context.applicationContext.dataStore)

    val settings: Flow<AppSettings> = store.data.map(::read)

    val progress: Flow<Progress> = store.data.map { p ->
        Progress(
            streakDays = visibleStreak(p[K.streak] ?: 0, p[K.lastPracticeDay], today().toEpochDay()),
            sentences = p[K.sentences] ?: 0,
            callMinutes = (p[K.callSeconds] ?: 0L).toInt() / 60,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { p -> write(p, transform(read(p))) }
    }

    /** Anonymous random ID, only used as the coach server's daily-quota key. */
    suspend fun installId(): String {
        store.data.first()[K.installId]?.let { return it }
        val id = UUID.randomUUID().toString()
        store.edit { if (it[K.installId] == null) it[K.installId] = id }
        return store.data.first()[K.installId] ?: id
    }

    suspend fun recordSentence() = store.edit { p ->
        p[K.sentences] = (p[K.sentences] ?: 0) + 1
        bumpStreak(p)
    }

    suspend fun recordCall(seconds: Long) = store.edit { p ->
        p[K.callSeconds] = (p[K.callSeconds] ?: 0L) + seconds
        if (seconds >= 30) bumpStreak(p)
    }

    suspend fun resetProgress() = store.edit { p ->
        listOf(K.streak, K.lastPracticeDay, K.sentences, K.callSeconds).forEach { p.remove(it) }
    }

    /** Back to defaults, but keep onboarding done and the name, so the user isn't sent back to the start. */
    suspend fun resetSettings() = update { AppSettings(onboarded = it.onboarded, displayName = it.displayName) }

    private fun bumpStreak(p: MutablePreferences) {
        val day = today().toEpochDay()
        p[K.streak] = nextStreak(p[K.streak] ?: 0, p[K.lastPracticeDay], day)
        p[K.lastPracticeDay] = day
    }

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            onboarded = p[K.onboarded] ?: d.onboarded,
            displayName = p[K.displayName] ?: d.displayName,
            theme = enumOr(p[K.theme], d.theme),
            dynamicColor = p[K.dynamicColor] ?: d.dynamicColor,
            accent = enumOr(p[K.accent], d.accent),
            speakReplies = p[K.speakReplies] ?: d.speakReplies,
            speechRate = p[K.speechRate] ?: d.speechRate,
            autoSendSpeech = p[K.autoSendSpeech] ?: d.autoSendSpeech,
            haptics = p[K.haptics] ?: d.haptics,
            coachSource = enumOr(p[K.coachSource], d.coachSource),
            geminiModel = p[K.geminiModel] ?: d.geminiModel,
            creativity = p[K.creativity] ?: d.creativity,
            coachServerUrl = p[K.coachServerUrl] ?: d.coachServerUrl,
            signalingUrl = p[K.signalingUrl] ?: d.signalingUrl,
            ntfyFallback = p[K.ntfyFallback] ?: d.ntfyFallback,
            ntfyServer = p[K.ntfyServer] ?: d.ntfyServer,
            stunServers = p[K.stunServers] ?: d.stunServers,
            turnUrl = p[K.turnUrl] ?: d.turnUrl,
            turnUsername = p[K.turnUsername] ?: d.turnUsername,
            turnPassword = p[K.turnPassword] ?: d.turnPassword,
            relayOnly = p[K.relayOnly] ?: d.relayOnly,
            echoCancellation = p[K.echoCancellation] ?: d.echoCancellation,
            noiseSuppression = p[K.noiseSuppression] ?: d.noiseSuppression,
        )
    }

    private fun write(p: MutablePreferences, s: AppSettings) {
        p[K.onboarded] = s.onboarded
        p[K.displayName] = s.displayName.trim().take(40)
        p[K.theme] = s.theme.name
        p[K.dynamicColor] = s.dynamicColor
        p[K.accent] = s.accent.name
        p[K.speakReplies] = s.speakReplies
        p[K.speechRate] = s.speechRate.coerceIn(0.5f, 2f)
        p[K.autoSendSpeech] = s.autoSendSpeech
        p[K.haptics] = s.haptics
        p[K.coachSource] = s.coachSource.name
        p[K.geminiModel] = s.geminiModel.trim().ifEmpty { AppSettings.DEFAULT_MODEL }
        p[K.creativity] = s.creativity.coerceIn(0f, 1f)
        p[K.coachServerUrl] = s.coachServerUrl.trim()
        p[K.signalingUrl] = s.signalingUrl.trim()
        p[K.ntfyFallback] = s.ntfyFallback
        p[K.ntfyServer] = s.ntfyServer.trim().trimEnd('/').ifEmpty { AppSettings.DEFAULT_NTFY }
        p[K.stunServers] = s.stunServers.trim()
        p[K.turnUrl] = s.turnUrl.trim()
        p[K.turnUsername] = s.turnUsername.trim()
        p[K.turnPassword] = s.turnPassword
        p[K.relayOnly] = s.relayOnly
        p[K.echoCancellation] = s.echoCancellation
        p[K.noiseSuppression] = s.noiseSuppression
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        name?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: fallback

    private object K {
        val onboarded = booleanPreferencesKey("onboarded")
        val displayName = stringPreferencesKey("display_name")
        val theme = stringPreferencesKey("theme")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val accent = stringPreferencesKey("accent")
        val speakReplies = booleanPreferencesKey("speak_replies")
        val speechRate = floatPreferencesKey("speech_rate")
        val autoSendSpeech = booleanPreferencesKey("auto_send_speech")
        val haptics = booleanPreferencesKey("haptics")
        val coachSource = stringPreferencesKey("coach_source")
        val geminiModel = stringPreferencesKey("gemini_model")
        val creativity = floatPreferencesKey("creativity")
        val coachServerUrl = stringPreferencesKey("coach_server_url")
        val signalingUrl = stringPreferencesKey("signaling_url")
        val ntfyFallback = booleanPreferencesKey("ntfy_fallback")
        val ntfyServer = stringPreferencesKey("ntfy_server")
        val stunServers = stringPreferencesKey("stun_servers")
        val turnUrl = stringPreferencesKey("turn_url")
        val turnUsername = stringPreferencesKey("turn_username")
        val turnPassword = stringPreferencesKey("turn_password")
        val relayOnly = booleanPreferencesKey("relay_only")
        val echoCancellation = booleanPreferencesKey("echo_cancellation")
        val noiseSuppression = booleanPreferencesKey("noise_suppression")
        val installId = stringPreferencesKey("install_id")
        val streak = intPreferencesKey("streak_days")
        val lastPracticeDay = longPreferencesKey("last_practice_epoch_day")
        val sentences = intPreferencesKey("sentences")
        val callSeconds = longPreferencesKey("call_seconds")
    }

    companion object {
        fun nextStreak(streak: Int, lastDay: Long?, today: Long): Int = when (lastDay) {
            today -> maxOf(streak, 1)
            today - 1 -> streak + 1
            else -> 1
        }

        /** A streak survives until the end of the day after the last practice. */
        fun visibleStreak(streak: Int, lastDay: Long?, today: Long): Int =
            if (lastDay != null && today - lastDay <= 1) streak else 0
    }
}
