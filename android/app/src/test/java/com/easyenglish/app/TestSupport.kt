package com.easyenglish.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.easyenglish.app.core.settings.SecretStore
import com.easyenglish.app.core.settings.SettingsRepository
import com.easyenglish.app.core.speech.SpeechEvent
import com.easyenglish.app.core.speech.SpeechInput
import com.easyenglish.app.core.speech.SpeechOutput
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow

/** A real DataStore in a temp file — same code path as on the phone. */
fun testSettings(today: () -> LocalDate = LocalDate::now): SettingsRepository {
    val dir = Files.createTempDirectory("ee-settings").toFile().apply { deleteOnExit() }
    val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + SupervisorJob())) {
        File(dir, "settings.preferences_pb")
    }
    return SettingsRepository(store, today)
}

class FakeSecrets(initial: String? = null) : SecretStore {
    private var key = initial
    private val hint = MutableStateFlow(initial?.takeLast(4))
    override val keyHint: StateFlow<String?> = hint
    override suspend fun apiKey() = key
    override suspend fun saveApiKey(key: String) {
        this.key = key.trim()
        hint.value = key.takeLast(4)
    }
    override suspend fun clearApiKey() {
        key = null
        hint.value = null
    }
}

class FakeSpeechInput(var script: List<SpeechEvent> = emptyList()) : SpeechInput {
    override val isAvailable = true
    var lastLanguage: String? = null
    override fun listen(languageTag: String): Flow<SpeechEvent> = flow {
        lastLanguage = languageTag
        script.forEach {
            kotlinx.coroutines.delay(100)
            emit(it)
        }
    }
}

class FakeSpeechOutput : SpeechOutput {
    val spoken = mutableListOf<Pair<String, String>>()
    override fun speak(text: String, languageTag: String, rate: Float) {
        spoken += text to languageTag
    }
    override fun stop() = Unit
}

/** In-memory DataStore for ViewModel tests: no threads, fully driven by the test scheduler. */
class MemoryDataStore : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
    private val state = MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
    override val data: Flow<androidx.datastore.preferences.core.Preferences> = state
    override suspend fun updateData(
        transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
    ): androidx.datastore.preferences.core.Preferences = transform(state.value).also { state.value = it }
}

fun memorySettings(today: () -> LocalDate = LocalDate::now) = SettingsRepository(MemoryDataStore(), today)
