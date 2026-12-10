package dev.itedit.core.ai

import java.net.URI

/**
 * The free AI back ends the router can use (P3-02). Keys are the user's own (BYOK); nothing here costs money:
 * OpenRouter is limited to free models and Ollama runs on the user's own computer.
 */
enum class AiProvider(
    val label: String,
    val needsKey: Boolean,
    val defaultModel: String,
    val defaultUrl: String,
    /** Where the user gets a free key, or null. */
    val keyPage: String?,
    /** False for speech-only services: the text router skips them. */
    val chat: Boolean = true,
) {
    GEMINI(
        "Gemini (Google AI Studio, free tier)", true, "gemini-flash-latest",
        "https://generativelanguage.googleapis.com/v1beta", "https://aistudio.google.com/apikey",
    ),
    OPENROUTER(
        "OpenRouter (free models)", true, "openrouter/free",
        "https://openrouter.ai/api/v1", "https://openrouter.ai/keys",
    ),
    GROQ(
        "Groq (free tier)", true, "llama-3.3-70b-versatile",
        "https://api.groq.com/openai/v1", "https://console.groq.com/keys",
    ),
    /** Not free: billed to the user's own OpenAI account, so it is off until they turn it on. */
    OPENAI(
        "OpenAI (your own key, may cost money)", true, "gpt-5-mini",
        "https://api.openai.com/v1", "https://platform.openai.com/api-keys",
    ),
    COHERE(
        "Cohere Transcribe (free trial key, speech only)", true, "cohere-transcribe-2.0-nano",
        "https://api.cohere.com/v2", "https://dashboard.cohere.com/api-keys", chat = false,
    ),
    OLLAMA("Ollama on your network", false, "llama3.2", "http://192.168.1.2:11434", null),
    CLIPBOARD("Claude app (copy and paste)", false, "", "", null),

    /** An engine added from a GitHub link ([AddedEngine]): any OpenAI-compatible chat endpoint. Not in settings. */
    ADDED("Added engine", false, "", "", null),
}

/** One provider's settings. [apiKey] is only held in memory; it is stored encrypted on the device. */
data class ProviderConfig(
    val provider: AiProvider,
    val enabled: Boolean = false,
    val apiKey: String = "",
    val model: String = provider.defaultModel,
    val baseUrl: String = provider.defaultUrl,
    /** Shown in messages; an added engine's own name. */
    val name: String = provider.label,
) {
    val usable: Boolean get() = enabled && (!provider.needsKey || apiKey.isNotBlank())

    override fun toString() = "ProviderConfig($provider, enabled=$enabled, model=$model, baseUrl=$baseUrl)"

    /** Why this config may not be used, or null. Keeps the router on free models and local-only plain HTTP. */
    fun problem(): String? = when (provider) {
        AiProvider.OPENROUTER ->
            if (model == "openrouter/free" || model.endsWith(":free")) null
            else "OpenRouter model must be free (openrouter/free or a name ending in :free)"
        AiProvider.OLLAMA -> addressProblem(baseUrl, "Ollama address must look like http://192.168.1.2:11434")
        AiProvider.ADDED -> addressProblem(baseUrl, "Engine address must start with https://")
            ?: if (model.isBlank()) "Model name is empty" else null
        else -> if (model.isBlank()) "Model name is empty" else null
    }

    companion object {
        /** Null when [url] is https, or plain http to a computer on the user's own network. */
        fun addressProblem(url: String, malformed: String): String? = runCatching { URI(url.trim()) }.getOrNull().let { uri ->
            when {
                uri?.host == null || uri.scheme !in setOf("http", "https") -> malformed
                uri.scheme == "http" && !isLocalHost(uri.host) -> "Plain http is only allowed for computers on your own network"
                else -> null
            }
        }

        /** Loopback, private IPv4 ranges and mDNS names: hosts that can only be on the user's own network. */
        fun isLocalHost(host: String): Boolean {
            val h = host.lowercase().trim('[', ']')
            if (h == "localhost" || h.endsWith(".local") || h == "::1") return true
            val parts = h.split('.').map { it.toIntOrNull() }
            if (parts.size != 4 || parts.any { it == null || it !in 0..255 }) return false
            val p = parts.map { it!! }
            return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
        }
    }
}

/** A plain text completion: [system] sets the role and rules, [prompt] carries the data. */
data class AiRequest(val system: String, val prompt: String)

sealed interface AiResult {
    data class Ok(val text: String, val provider: AiProvider, val via: String = provider.label) : AiResult

    /** The chosen path is the Claude app: copy [prompt], paste the reply back. */
    data class Clipboard(val prompt: String) : AiResult

    data class Failed(val message: String) : AiResult
}
