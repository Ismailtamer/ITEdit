package dev.itedit.core.ai

import java.net.URI

/**
 * The AI back ends the router can use (P3-02). Keys are the user's own (BYOK). Free ones come first: OpenRouter is
 * limited to free models and Ollama runs on the user's own computer. Paid ones carry a [cost] note and stay off until
 * the user turns them on.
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
    /** Shown in red when set: this provider may bill the user's own account. */
    val cost: String? = null,
    /** Model names worth one tap: label to model. The model field still takes any name. */
    val models: List<Pair<String, String>> = emptyList(),
) {
    GEMINI(
        "Gemini (Google AI Studio, free tier)", true, "gemini-flash-latest",
        "https://generativelanguage.googleapis.com/v1beta", "https://aistudio.google.com/apikey",
        models = listOf("Flash" to "gemini-flash-latest", "Pro (stronger, may not be on the free tier)" to "gemini-pro-latest"),
    ),
    OPENROUTER(
        "OpenRouter (free models)", true, "openrouter/free",
        "https://openrouter.ai/api/v1", "https://openrouter.ai/keys",
    ),
    GROQ(
        "Groq (free tier)", true, "openai/gpt-oss-120b",
        "https://api.groq.com/openai/v1", "https://console.groq.com/keys",
    ),
    /** Alibaba Model Studio (international): new accounts get a free token quota, then it bills. */
    QWEN(
        "Qwen (Alibaba Model Studio, free quota then paid)", true, "qwen-plus",
        "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "https://modelstudio.console.alibabacloud.com/",
        cost = "Qwen is free only until the new-account quota runs out, then it bills your Alibaba account.",
        models = listOf("Qwen Plus" to "qwen-plus", "Qwen Max" to "qwen-max"),
    ),
    /** Not free: billed to the user's own OpenAI account, so it is off until they turn it on. */
    OPENAI(
        "OpenAI (your own key, may cost money)", true, "gpt-5-mini",
        "https://api.openai.com/v1", "https://platform.openai.com/api-keys",
        cost = "OpenAI bills your own account for each use.",
    ),
    /** Claude through Anthropic's Messages API. Not free. */
    ANTHROPIC(
        "Claude (Anthropic, your own key, may cost money)", true, "claude-opus-5-5",
        "https://api.anthropic.com/v1", "https://console.anthropic.com/settings/keys",
        cost = "Anthropic bills your own account for each use.",
        models = listOf("Opus 5.5 (best)" to "claude-opus-5-5", "Sonnet 5.5" to "claude-sonnet-5-5", "Haiku 5.5 (cheapest)" to "claude-haiku-5-5"),
    ),
    XAI(
        "Grok (xAI, your own key, may cost money)", true, "grok-4.7",
        "https://api.x.ai/v1", "https://console.x.ai/",
        cost = "xAI bills your own account for each use.",
    ),
    DEEPSEEK(
        "DeepSeek (your own key, may cost money)", true, "deepseek-flash",
        "https://api.deepseek.com", "https://platform.deepseek.com/api_keys",
        cost = "DeepSeek bills your own account for each use (low prices).",
        models = listOf("Flash" to "deepseek-flash", "V4 Pro" to "deepseek-v4-pro"),
    ),
    COHERE(
        "Cohere Transcribe (free trial key, speech only)", true, "cohere-transcribe-2.0-nano",
        "https://api.cohere.com/v2", "https://dashboard.cohere.com/api-keys", chat = false,
    ),
    /** Web search only (lyrics and speech lookup): 1,000 free searches a month, no card (docs.tavily.com). Not a chat engine. */
    TAVILY(
        "Tavily web search (free key, search only)", true, "",
        "https://api.tavily.com", "https://app.tavily.com/home", chat = false,
    ),
    /** Open Arabic models (Jais) run here for free; Ollama pulls GGUF builds straight from Hugging Face. */
    OLLAMA(
        "Ollama on your network", false, "llama3.2", "http://192.168.1.2:11434", null,
        models = listOf(
            "Jais 3 7B (Arabic)" to "hf.co/IFM/Jais-3-7B-GGUF",
            "Jais 2 8B Chat (Arabic)" to "hf.co/inception42/Jais-2-8B-Chat-GGUF",
        ),
    ),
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
        AiProvider.TAVILY -> null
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
