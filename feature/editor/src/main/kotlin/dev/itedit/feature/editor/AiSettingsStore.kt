package dev.itedit.feature.editor

import android.content.Context
import android.util.Base64
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.ProviderConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.aiStore by preferencesDataStore("ai_settings")

/**
 * AI provider settings (P3-02). API keys are encrypted with Tink AEAD whose keyset is wrapped by an Android
 * Keystore master key, then kept in DataStore (AGENTS.md rule 4). Backups are off, so keys never leave the phone.
 */
internal class AiSettingsStore(context: Context) {

    private val app = context.applicationContext

    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(app, "ai_keyset", "itedit_ai_keyset")
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://itedit_ai_master")
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private fun enabledKey(p: AiProvider) = booleanPreferencesKey("${p.name}_enabled")
    private fun modelKey(p: AiProvider) = stringPreferencesKey("${p.name}_model")
    private fun urlKey(p: AiProvider) = stringPreferencesKey("${p.name}_url")
    private fun secretKey(p: AiProvider) = stringPreferencesKey("${p.name}_key")

    /** Settings without keys, for the UI. [Saved.hasKey] tells whether a key is stored. */
    data class Saved(val config: ProviderConfig, val hasKey: Boolean)

    val saved: Flow<List<Saved>> = app.aiStore.data.map { prefs ->
        AiProvider.entries.map { p -> Saved(read(prefs, p), prefs[secretKey(p)] != null) }
    }

    /** Full configs with decrypted keys, in router order. Call off the main thread. */
    suspend fun configs(): List<ProviderConfig> {
        val prefs = app.aiStore.data.first()
        return AiProvider.entries.map { p ->
            val key = prefs[secretKey(p)]?.let { decrypt(p, it) }.orEmpty()
            read(prefs, p).copy(apiKey = key)
        }
    }

    /** Saves [config]. [newKey] null keeps the stored key, blank removes it. */
    suspend fun save(config: ProviderConfig, newKey: String?) {
        val p = config.provider
        val sealed = newKey?.trim()?.takeIf { it.isNotEmpty() }?.let { encrypt(p, it) }
        app.aiStore.edit { prefs ->
            prefs[enabledKey(p)] = config.enabled
            prefs[modelKey(p)] = config.model.trim()
            prefs[urlKey(p)] = config.baseUrl.trim()
            when {
                newKey == null -> Unit
                sealed == null -> prefs.remove(secretKey(p))
                else -> prefs[secretKey(p)] = sealed
            }
        }
    }

    private fun read(prefs: Preferences, p: AiProvider) = ProviderConfig(
        provider = p,
        enabled = prefs[enabledKey(p)] ?: false,
        model = prefs[modelKey(p)]?.takeIf { it.isNotBlank() } ?: p.defaultModel,
        baseUrl = prefs[urlKey(p)]?.takeIf { it.isNotBlank() } ?: p.defaultUrl,
    )

    // The provider name is bound as associated data, so a key can't be swapped onto another provider.
    private fun encrypt(p: AiProvider, key: String): String =
        Base64.encodeToString(aead.encrypt(key.toByteArray(), p.name.toByteArray()), Base64.NO_WRAP)

    private fun decrypt(p: AiProvider, sealed: String): String? = runCatching {
        String(aead.decrypt(Base64.decode(sealed, Base64.NO_WRAP), p.name.toByteArray()))
    }.getOrNull()
}
