package com.easyenglish.app.core.settings

import androidx.compose.runtime.Immutable

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** Used for both speech recognition and the coach's voice. */
enum class Accent(val languageTag: String, val label: String) {
    US("en-US", "American"),
    UK("en-GB", "British"),
    INDIA("en-IN", "Indian"),
    AUSTRALIA("en-AU", "Australian"),
}

/** Where the AI Coach gets its answers. */
enum class CoachSource(val label: String, val description: String) {
    AUTO("Automatic", "Your own key if you added one, otherwise this app's coach server"),
    OWN_KEY("My Gemini key", "Talk to Google Gemini directly with your free API key"),
    SERVER("Coach server", "Use a shared EasyEnglish coach server"),
}

@Immutable
data class AppSettings(
    // ----- General
    val onboarded: Boolean = false,
    val displayName: String = "",
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val accent: Accent = Accent.US,
    val speakReplies: Boolean = true,
    val speechRate: Float = 1.0f,
    val autoSendSpeech: Boolean = true,
    val haptics: Boolean = true,
    // ----- Advanced: AI Coach
    val coachSource: CoachSource = CoachSource.AUTO,
    val geminiModel: String = DEFAULT_MODEL,
    val creativity: Float = 0.7f,
    /** Blank = use the server baked into this build (if any). */
    val coachServerUrl: String = "",
    // ----- Advanced: calls & network
    /** Blank = use the signaling server baked into this build (if any). */
    val signalingUrl: String = "",
    /** With no signaling server set, relay call setup through a public ntfy server instead. */
    val ntfyFallback: Boolean = true,
    val ntfyServer: String = DEFAULT_NTFY,
    val stunServers: String = DEFAULT_STUN,
    val turnUrl: String = "",
    val turnUsername: String = "",
    val turnPassword: String = "",
    /** Route audio through the TURN relay only, so your IP address is never shown to the partner. */
    val relayOnly: Boolean = false,
    // ----- Advanced: audio
    val echoCancellation: Boolean = true,
    val noiseSuppression: Boolean = true,
) {
    val firstName: String get() = displayName.trim().substringBefore(' ')

    companion object {
        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
        const val FALLBACK_MODEL = "gemini-flash-latest"
        const val DEFAULT_NTFY = "https://ntfy.sh"
        const val DEFAULT_STUN = "stun:stun.l.google.com:19302, stun:stun1.l.google.com:19302"
        val SUGGESTED_MODELS = listOf("gemini-flash-lite-latest", "gemini-flash-latest", "gemini-2.5-flash-lite", "gemini-2.5-flash")
    }
}

/** Real usage numbers shown on the home screen. */
@Immutable
data class Progress(val streakDays: Int = 0, val sentences: Int = 0, val callMinutes: Int = 0)
