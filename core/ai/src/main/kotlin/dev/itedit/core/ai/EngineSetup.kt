package dev.itedit.core.ai

/**
 * What the AI engine form needs for each provider (P3-02b): the fields it shows, the group it sits in in the
 * engine dropdown, and checks on what the user typed before it is saved or tested.
 */
object EngineSetup {

    enum class Field { KEY, MODEL, ADDRESS }

    enum class Group(val title: String) {
        FREE("Free"),
        LOCAL("Your own computer"),
        PAID("Your own key, may cost money"),
    }

    /** Only what the provider needs: the Claude app needs nothing, Ollama needs an address but no key. */
    fun fields(p: AiProvider): List<Field> = when (p) {
        AiProvider.CLIPBOARD, AiProvider.ADDED -> emptyList()
        AiProvider.OLLAMA -> listOf(Field.ADDRESS, Field.MODEL)
        else -> listOfNotNull(Field.KEY.takeIf { p.needsKey }, Field.MODEL)
    }

    fun group(p: AiProvider): Group = when {
        p == AiProvider.OLLAMA -> Group.LOCAL
        p.cost != null -> Group.PAID
        else -> Group.FREE
    }

    /** Providers for the dropdown, grouped, in settings order. Added engines are listed separately. */
    fun byGroup(): Map<Group, List<AiProvider>> =
        AiProvider.entries.filter { it != AiProvider.ADDED }.groupBy(::group).toSortedMap(compareBy { it.ordinal })

    /** Known key beginnings, used only for a soft hint: a provider may change its format. */
    private val PREFIX = mapOf(
        AiProvider.GEMINI to "AIza",
        AiProvider.OPENROUTER to "sk-or-",
        AiProvider.GROQ to "gsk_",
        AiProvider.ANTHROPIC to "sk-ant-",
        AiProvider.XAI to "xai-",
    )

    /** A problem that blocks saving the typed [key], or null. Blank keeps a saved key. */
    fun keyProblem(p: AiProvider, key: String, hasSaved: Boolean): String? {
        if (!p.needsKey) return null
        val k = key.trim()
        return when {
            k.isEmpty() -> if (hasSaved) null else "Paste your API key"
            k.any { it.isWhitespace() } -> "The key has a space or line break in it; copy it again"
            k.length < 16 -> "That key looks too short; copy the whole key"
            else -> null
        }
    }

    /** A warning that does not block saving: the key does not start the way this provider's keys usually do. */
    fun keyHint(p: AiProvider, key: String): String? {
        val k = key.trim()
        val prefix = PREFIX[p] ?: return null
        return if (k.isEmpty() || k.startsWith(prefix)) null else "${short(p)} keys usually start with \"$prefix\". Check you copied the right one."
    }

    /** Everything that blocks saving or testing [config] with the typed [key]. */
    fun problems(config: ProviderConfig, key: String, hasSaved: Boolean): List<String> =
        listOfNotNull(keyProblem(config.provider, key, hasSaved), config.problem())

    /** "Gemini" from "Gemini (Google AI Studio, free tier)". */
    fun short(p: AiProvider): String = p.label.substringBefore(" (")
}
