package dev.itedit.feature.editor

import android.content.Context
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Context.requestStore by preferencesDataStore("feature_request")

/**
 * Sends a feature request to the repo as an issue that mentions @claude, so the Claude workflow builds it and opens a PR.
 * The GitHub token is encrypted with Tink AEAD (Android Keystore master key) and kept in DataStore (AGENTS.md rule 4).
 * Network use is behind the user's tap on Send.
 */
internal class FeatureRequest(context: Context) {
    private val app = context.applicationContext
    private val key = stringPreferencesKey("token")

    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(app, "request_keyset", "itedit_request_keyset")
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://itedit_request_master")
            .build().keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    suspend fun hasToken() = app.requestStore.data.first()[key] != null

    suspend fun saveToken(token: String) = withContext(Dispatchers.IO) {
        val sealed = Base64.encodeToString(aead.encrypt(token.trim().toByteArray(), ASSOC), Base64.NO_WRAP)
        app.requestStore.edit { it[key] = sealed }
    }

    suspend fun forgetToken() { app.requestStore.edit { it.remove(key) } }

    /** Creates the issue. Returns its page URL, or throws with a short reason. */
    suspend fun send(text: String, antigravity: Boolean = false): String = withContext(Dispatchers.IO) {
        val sealed = app.requestStore.data.first()[key] ?: error("No token saved")
        val token = String(aead.decrypt(Base64.decode(sealed, Base64.NO_WRAP), ASSOC))
        val title = text.lineSequence().first().take(70)
        val body = if (antigravity) {
            "Antigravity: please build this ITEdit feature. Follow AGENTS.md, work on a new branch and open a pull request against main. Never push to main.\n\n$text"
        } else {
            "@claude Please build this ITEdit feature, follow AGENTS.md, and open a pull request against main with `gh pr create`.\n\n$text"
        }
        val conn = URL("https://api.github.com/repos/$REPO/issues").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("title", "Feature request: $title").put("body", body).apply { if (antigravity) put("labels", JSONArray().put("antigravity")) }.toString().toByteArray()) }
            when (val code = conn.responseCode) {
                201 -> JSONObject(conn.inputStream.bufferedReader().readText()).getString("html_url")
                401, 403, 404 -> error("GitHub refused the token (HTTP $code). Check it can write issues on $REPO.")
                else -> error("GitHub answered HTTP $code.")
            }
        } finally { conn.disconnect() }
    }

    private companion object {
        const val REPO = "Ismailtamer/ITEdit"
        val ASSOC = "itedit-feature-request".toByteArray()
    }
}

/** State of the request UI: who builds it (Claude by default, Antigravity as the alternative), the token box and the last result. */
internal class RequestState(context: Context, private val scope: kotlinx.coroutines.CoroutineScope) {
    private val req = FeatureRequest(context)
    var hasToken by mutableStateOf<Boolean?>(null)
    var token by mutableStateOf("")
    var antigravity by mutableStateOf(false)
    var replacing by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")

    init { scope.launch { hasToken = req.hasToken() } }

    val builderName get() = if (antigravity) "Antigravity" else "Claude"

    /** Saves the typed token right away, so it survives closing the sheet. */
    fun saveToken() {
        if (token.isBlank()) return
        scope.launch {
            status = runCatching { req.saveToken(token); hasToken = true; token = ""; replacing = false; "Token saved." }
                .getOrElse { "Couldn't save the token: ${it.message}" }
        }
    }

    fun send(text: String, onSent: () -> Unit = {}) {
        if (hasToken != true) { status = "Save your GitHub token first."; return }
        busy = true
        scope.launch {
            status = runCatching {
                
                req.send(text.trim(), antigravity)
                onSent()
                "Sent to $builderName. It opens a pull request; it arrives as a new version after review and merge."
            }.getOrElse {
                if (it.message?.startsWith("GitHub refused") == true) { req.forgetToken(); hasToken = false }
                it.message ?: "Couldn't send. Check the connection."
            }
            busy = false
        }
    }
}
