package dev.itedit.feature.editor

import android.annotation.SuppressLint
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
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.AddedEngines
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.ImageGenAi
import dev.itedit.core.ai.InstructionPreset
import dev.itedit.core.ai.Instructions
import dev.itedit.core.ai.ProviderConfig
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.aiStore by preferencesDataStore("ai_settings")

/**
 * AI provider settings (P3-02). API keys are encrypted with Tink AEAD whose keyset is wrapped by an Android
 * Keystore master key, then kept in DataStore (AGENTS.md rule 4). Backups are off, so keys never leave the phone.
 */
internal class AiSettingsStore(context: Context) {

    private val app = context.applicationContext

    private fun enabledKey(p: AiProvider) = booleanPreferencesKey("${p.name}_enabled")
    private fun modelKey(p: AiProvider) = stringPreferencesKey("${p.name}_model")
    private fun urlKey(p: AiProvider) = stringPreferencesKey("${p.name}_url")
    private fun secretKey(p: AiProvider) = stringPreferencesKey("${p.name}_key")

    /** Settings without keys, for the UI. [Saved.hasKey] tells whether a key is stored. */
    data class Saved(val config: ProviderConfig, val hasKey: Boolean) {
        /** Turned on and has what it needs to run. */
        val ready: Boolean get() = config.enabled && (!config.provider.needsKey || hasKey)
    }

    val saved: Flow<List<Saved>> = app.aiStore.data.map { prefs ->
        PROVIDERS.map { p -> Saved(read(prefs, p), prefs[secretKey(p)] != null) }
    }

    /** Full configs with decrypted keys, in router order. Tink decryption runs on [Dispatchers.IO]. */
    suspend fun configs(): List<ProviderConfig> {
        val prefs = app.aiStore.data.first()
        return withContext(Dispatchers.IO) {
            PROVIDERS.map { p ->
                val key = prefs[secretKey(p)]?.let { decrypt(p, it) }.orEmpty()
                read(prefs, p).copy(apiKey = key)
            }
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

    // ---- Engines added from a GitHub link (P3-01f) ----------------------------------------------------------

    private val enginesKey = stringPreferencesKey("added_engines")
    private fun engineSecret(id: String) = stringPreferencesKey("engine_${id}_key")

    /** An added engine and whether a key is stored for it. */
    data class SavedEngine(val engine: AddedEngine, val hasKey: Boolean)

    val engines: Flow<List<SavedEngine>> = app.aiStore.data.map { prefs ->
        readEngines(prefs).map { SavedEngine(it, prefs[engineSecret(it.id)] != null) }
    }

    /** The stored engine's key, decrypted on [Dispatchers.IO], or blank. */
    suspend fun engineKey(id: String): String =
        app.aiStore.data.first()[engineSecret(id)]?.let { decrypt("engine:$id", it) }.orEmpty()

    /** Enabled translation engines as router configs, with keys decrypted on [Dispatchers.IO]. */
    suspend fun translationConfigs(): List<ProviderConfig> {
        val prefs = app.aiStore.data.first()
        return withContext(Dispatchers.IO) {
            readEngines(prefs)
                .filter { it.enabled && it.kind == AddedEngine.Kind.TRANSLATION }
                .map { e -> e to (prefs[engineSecret(e.id)]?.let { decrypt("engine:${e.id}", it) }.orEmpty()) }
                .filter { (e, key) -> !e.needsKey || key.isNotBlank() }
                .map { (e, key) -> e.config(key) }
        }
    }

    /** Adds or replaces [engine] (same id). [newKey] null keeps the stored key, blank removes it. */
    suspend fun saveEngine(engine: AddedEngine, newKey: String? = null) {
        val sealed = newKey?.trim()?.takeIf { it.isNotEmpty() }?.let { encrypt("engine:${engine.id}", it) }
        app.aiStore.edit { prefs ->
            prefs[enginesKey] = AddedEngines.encode(readEngines(prefs).filter { it.id != engine.id } + engine)
            when {
                newKey == null -> Unit
                sealed == null -> prefs.remove(engineSecret(engine.id))
                else -> prefs[engineSecret(engine.id)] = sealed
            }
        }
    }

    private val instructionsKey = stringPreferencesKey("instructions")
    private val activeInstructionsKey = stringPreferencesKey("instructions_active")

    /** Saved instruction presets and the active one's id (null = none). */
    data class SavedInstructions(val presets: List<InstructionPreset>, val activeId: String?) {
        val active: InstructionPreset? get() = presets.firstOrNull { it.id == activeId }
    }

    val instructions: Flow<SavedInstructions> = app.aiStore.data.map { prefs ->
        SavedInstructions(Instructions.decode(prefs[instructionsKey]), prefs[activeInstructionsKey])
    }

    /** The active preset, or null. Call off the main thread. */
    suspend fun activeInstructions(): InstructionPreset? = instructions.first().active

    /** Adds or replaces [presets] (same id) and makes [activate] the active one when set. */
    suspend fun saveInstructions(presets: List<InstructionPreset>, activate: String? = null) {
        app.aiStore.edit { prefs ->
            val ids = presets.map { it.id }.toSet()
            prefs[instructionsKey] = Instructions.encode(Instructions.decode(prefs[instructionsKey]).filter { it.id !in ids } + presets)
            if (activate != null) prefs[activeInstructionsKey] = activate
        }
    }

    suspend fun removeInstructions(id: String) {
        app.aiStore.edit { prefs ->
            prefs[instructionsKey] = Instructions.encode(Instructions.decode(prefs[instructionsKey]).filter { it.id != id })
            if (prefs[activeInstructionsKey] == id) prefs.remove(activeInstructionsKey)
        }
    }

    /** [id] null turns instructions off. */
    suspend fun setActiveInstructions(id: String?) {
        app.aiStore.edit { prefs -> if (id == null) prefs.remove(activeInstructionsKey) else prefs[activeInstructionsKey] = id }
    }

    /** Forgets the engine and its key. */
    suspend fun removeEngine(id: String) {
        app.aiStore.edit { prefs ->
            prefs[enginesKey] = AddedEngines.encode(readEngines(prefs).filter { it.id != id })
            prefs.remove(engineSecret(id))
        }
    }

    // ---- Music library keys and added catalogs (GitHub links) ------------------------------------------------

    private fun musicSecret(source: String) = stringPreferencesKey("music_${source}_key")
    private val musicCatalogsKey = stringPreferencesKey("music_catalogs")

    /** The stored key for a music source (e.g. "JAMENDO"), decrypted on [Dispatchers.IO], or blank. */
    suspend fun musicKey(source: String): String =
        app.aiStore.data.first()[musicSecret(source)]?.let { decrypt("music:$source", it) }.orEmpty()

    suspend fun saveMusicKey(source: String, key: String) {
        val k = key.trim()
        val sealed = if (k.isEmpty()) null else encrypt("music:$source", k)
        app.aiStore.edit { if (sealed == null) it.remove(musicSecret(source)) else it[musicSecret(source)] = sealed }
    }

    /** A link-downloader plugin setting (instance address, key), stored encrypted next to the music keys. */
    suspend fun pluginSetting(pluginId: String, fieldId: String): String = musicKey("plugin_${pluginId}_$fieldId")

    suspend fun savePluginSetting(pluginId: String, fieldId: String, value: String) = saveMusicKey("plugin_${pluginId}_$fieldId", value)

    /** Added music catalog links, one per line. */
    val musicCatalogs: Flow<List<String>> = app.aiStore.data.map { it[musicCatalogsKey].orEmpty().lines().filter(String::isNotBlank) }

    suspend fun setMusicCatalogs(links: List<String>) {
        app.aiStore.edit { if (links.isEmpty()) it.remove(musicCatalogsKey) else it[musicCatalogsKey] = links.joinToString("\n") }
    }

    // ---- Image generation: saved prompts and image model names -----------------------------------------------

    private val imagePromptsKey = stringPreferencesKey("image_prompts")
    private fun imageModelKey(p: AiProvider) = stringPreferencesKey("${p.name}_image_model")

    /** Saved image prompts, newest first. */
    val imagePrompts: Flow<List<String>> = app.aiStore.data.map { it[imagePromptsKey].orEmpty().lines().filter(String::isNotBlank) }

    suspend fun saveImagePrompt(prompt: String) {
        val p = prompt.replace('\n', ' ').trim().ifEmpty { return }
        app.aiStore.edit { prefs ->
            val all = listOf(p) + prefs[imagePromptsKey].orEmpty().lines().filter { it.isNotBlank() && it != p }
            prefs[imagePromptsKey] = all.take(30).joinToString("\n")
        }
    }

    suspend fun removeImagePrompt(prompt: String) {
        app.aiStore.edit { prefs ->
            val rest = prefs[imagePromptsKey].orEmpty().lines().filter { it.isNotBlank() && it != prompt }
            if (rest.isEmpty()) prefs.remove(imagePromptsKey) else prefs[imagePromptsKey] = rest.joinToString("\n")
        }
    }

    /** The image model the user typed for each engine that can draw (blank = built-in default). */
    suspend fun imageModels(): Map<AiProvider, String> = app.aiStore.data.first().let { prefs ->
        ImageGenAi.PROVIDERS.associateWith { prefs[imageModelKey(it)].orEmpty() }
    }

    suspend fun setImageModel(p: AiProvider, model: String) {
        app.aiStore.edit { if (model.isBlank()) it.remove(imageModelKey(p)) else it[imageModelKey(p)] = model.trim() }
    }

    /** Engines that can draw, as router configs with keys: the ones set up in Engines, then enabled added engines. */
    suspend fun imageConfigs(): List<ProviderConfig> = configs() + translationConfigs()

    private fun readEngines(prefs: Preferences): List<AddedEngine> = AddedEngines.decode(prefs[enginesKey])

    // The provider name is bound as associated data, so a key can't be swapped onto another provider.
    private suspend fun encrypt(p: AiProvider, key: String): String = encrypt(p.name, key)

    private suspend fun decrypt(p: AiProvider, sealed: String): String? = decrypt(p.name, sealed)

    private suspend fun encrypt(slot: String, key: String): String = withContext(Dispatchers.IO) {
        val plain = key.toByteArray()
        val aad = slot.toByteArray()
        val current = aead(app)
        val cipher = try {
            current.encrypt(plain, aad)
        } catch (_: GeneralSecurityException) {
            synchronized(aeadLock) {
                if (cachedAead === current) {
                    cachedAead = null
                    resetKeyset(app)
                }
            }
            aead(app).encrypt(plain, aad)
        }
        Base64.encodeToString(cipher, Base64.NO_WRAP)
    }

    private suspend fun decrypt(slot: String, sealed: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            String(aead(app).decrypt(Base64.decode(sealed, Base64.NO_WRAP), slot.toByteArray()))
        }.getOrNull()
    }

    private companion object {
        private const val KEYSET_NAME = "ai_keyset"
        private const val KEYSET_PREF_FILE = "itedit_ai_keyset"
        private const val MASTER_KEY_ALIAS = "itedit_ai_master"
        private const val MASTER_KEY_URI = "android-keystore://$MASTER_KEY_ALIAS"

        private val aeadLock = Any()
        @Volatile private var cachedAead: Aead? = null

        private fun aead(app: Context): Aead {
            cachedAead?.let { return it }
            synchronized(aeadLock) {
                cachedAead?.let { return it }
                val created = try {
                    buildAead(app)
                } catch (_: GeneralSecurityException) {
                    resetKeyset(app)
                    buildAead(app)
                } catch (_: IOException) {
                    resetKeyset(app)
                    buildAead(app)
                }
                cachedAead = created
                return created
            }
        }

        private fun buildAead(app: Context): Aead {
            AeadConfig.register()
            return AndroidKeysetManager.Builder()
                .withSharedPref(app, KEYSET_NAME, KEYSET_PREF_FILE)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }

        @SuppressLint("ApplySharedPref")
        private fun resetKeyset(app: Context) {
            // Synchronous commit so AndroidKeysetManager reads a clean file on immediate rebuild.
            app.getSharedPreferences(KEYSET_PREF_FILE, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (ks.containsAlias(MASTER_KEY_ALIAS)) ks.deleteEntry(MASTER_KEY_ALIAS)
            }
        }

        /** Providers shown in settings; added engines are managed in their own list. */
        val PROVIDERS = AiProvider.entries - AiProvider.ADDED
    }
}
