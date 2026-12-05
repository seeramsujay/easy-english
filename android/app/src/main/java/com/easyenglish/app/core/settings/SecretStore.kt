package com.easyenglish.app.core.settings

import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Holds one secret — the learner's Gemini API key. */
interface SecretStore {
    /** Last 4 characters of the saved key (for display), or null when none is saved. */
    val keyHint: StateFlow<String?>
    suspend fun apiKey(): String?
    suspend fun saveApiKey(key: String)
    suspend fun clearApiKey()
}

/**
 * The key is encrypted with AES-256-GCM (Tink); the AES key itself is wrapped by a hardware-backed
 * Android Keystore key. It never leaves the phone except in requests to Google.
 */
class TinkSecretStore(context: Context) : SecretStore {
    private val prefs = context.applicationContext.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    private val aead: Aead? by lazy {
        runCatching {
            AeadConfig.register()
            AndroidKeysetManager.Builder()
                .withSharedPref(appContext, "keyset", "secrets_keyset")
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri("android-keystore://easyenglish_master_key")
                .build()
                .keysetHandle
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }.onFailure { Log.e("SecretStore", "Keystore unavailable", it) }.getOrNull()
    }

    private val _keyHint = MutableStateFlow(prefs.getString(HINT, null))
    override val keyHint: StateFlow<String?> = _keyHint.asStateFlow()

    override suspend fun apiKey(): String? = withContext(Dispatchers.IO) {
        val sealed = prefs.getString(KEY, null) ?: return@withContext null
        runCatching {
            String(requireNotNull(aead).decrypt(Base64.decode(sealed, Base64.NO_WRAP), AD))
        }.getOrNull()
    }

    override suspend fun saveApiKey(key: String) = withContext(Dispatchers.IO) {
        val clean = key.trim()
        val sealed = requireNotNull(aead) { "Secure storage is not available on this device." }
            .encrypt(clean.toByteArray(), AD)
        val hint = clean.takeLast(4)
        prefs.edit().putString(KEY, Base64.encodeToString(sealed, Base64.NO_WRAP)).putString(HINT, hint).apply()
        _keyHint.value = hint
    }

    override suspend fun clearApiKey() = withContext(Dispatchers.IO) {
        prefs.edit().remove(KEY).remove(HINT).apply()
        _keyHint.value = null
    }

    private companion object {
        const val KEY = "gemini_api_key"
        const val HINT = "gemini_api_key_hint"
        val AD = "easyenglish:gemini_api_key".toByteArray()
    }
}
