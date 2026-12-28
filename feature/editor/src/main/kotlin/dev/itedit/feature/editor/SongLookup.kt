package dev.itedit.feature.editor

import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.LyricsLookup
import dev.itedit.core.ai.LyricsMatch
import dev.itedit.core.ai.LyricsRoute
import dev.itedit.core.ai.ProviderCalls
import dev.itedit.core.ai.ProviderConfig
import dev.itedit.core.ai.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The search services the user turned on with a key (any may be missing). [readers] are the free chat engines that read the
 * pages Tavily finds.
 */
internal class SongEngines(val gemini: ProviderConfig?, val groq: ProviderConfig?, val tavily: ProviderConfig? = null, val readers: List<ProviderConfig> = emptyList()) {
    val any: Boolean get() = gemini != null || groq != null || (tavily != null && readers.isNotEmpty())

    /** Limited to one service when the user picked it for this search ("gemini", "groq", "tavily"); anything else keeps all. */
    fun only(choice: String): SongEngines = when (choice) {
        "gemini" -> SongEngines(gemini, null, null, readers)
        "groq" -> SongEngines(null, groq, null, readers)
        "tavily" -> SongEngines(null, null, tavily, readers)
        else -> this
    }
}

internal suspend fun songEngines(store: AiSettingsStore): SongEngines {
    val configs = withContext(Dispatchers.IO) { store.configs() }
    fun pick(p: AiProvider) = configs.firstOrNull { it.provider == p && it.enabled && it.apiKey.isNotBlank() }
    val readers = configs.filter { it.usable && it.provider.chat && it.provider != AiProvider.CLIPBOARD && it.problem() == null }
    return SongEngines(pick(AiProvider.GEMINI), pick(AiProvider.GROQ), pick(AiProvider.TAVILY), readers)
}

/** Rough captions plus, when [listen] is on, what Gemini makes of 30 s of audio and two frames (sent to Google). */
internal suspend fun songClue(vm: EditorViewModel, clipIds: Set<String>, listen: Boolean, heardText: String, gemini: ProviderConfig?): Pair<String, LyricsLookup.Listened?> {
    val listened = if (listen && gemini != null) vm.songSample(clipIds)?.let { (wav, frames) ->
        withContext(Dispatchers.IO) { runCatching { UrlConnectionTransport().post(LyricsLookup.listenCall(gemini, wav, frames)) }.getOrNull() }
            ?.takeIf { it.code in 200..299 }
            ?.let { ProviderCalls.parse(AiProvider.GEMINI, it.body) }
            ?.let { LyricsLookup.parseListen(it) }
    } else null
    return listOf(heardText, listened?.clue().orEmpty()).filter { it.isNotBlank() }.joinToString(" ") to listened
}

/** What a lookup returned: the lyrics (or null), the per-route notes for a Details tap, and whether listening could still help. */
internal class LyricsOutcome(val found: LyricsLookup.Found?, val notes: List<String>, val links: List<Pair<String, String>> = emptyList()) {
    val plain: String get() = LyricsRoute.plainMiss(listenOffered = false)
}

/** Finds lyrics by every free route in turn, checking open-database hits against the clues. */
internal suspend fun findLyrics(engines: SongEngines, hint: String, clue: String, listened: LyricsLookup.Listened?, speech: Boolean = false, onStep: (String) -> Unit = {}): LyricsOutcome {
    if (!engines.any) return LyricsOutcome(null, listOf("Add a free Gemini, Groq or Tavily key first (AI > Engines)."))
    val transport = UrlConnectionTransport()
    val req = LyricsLookup.request(hint, clue, speech)
    val query = (hint.trim().ifEmpty { clue.take(100) }) + if (speech) " speech transcript" else " lyrics"
    // Each clue is scored on its own against a database entry, so misheard captions cannot sink a match made by the typed words.
    val clues = listOfNotNull(hint, clue, listened?.heard, listened?.printed, listened?.guess).filter { it.isNotBlank() }
    val links = mutableListOf<Pair<String, String>>()
    return withContext(Dispatchers.IO) {
        val (hit, notes) = LyricsRoute.search(
            transport, engines.gemini, engines.groq, req,
            tavily = engines.tavily, readers = engines.readers, query = query, links = links, onStep = onStep,
            between = {
                if (speech) return@search null
                val song = listened?.guess?.takeIf { it.isNotBlank() } ?: hint.trim().takeIf { it.isNotEmpty() } ?: listened?.printed?.lineSequence()?.firstOrNull { it.isNotBlank() }
                val lrc = song?.let { LyricsRoute.lrclib(transport, it, clues) }
                when {
                    lrc != null -> LyricsRoute.Hit(lrc, LyricsRoute.Via.LRCLIB)
                    listened?.printed?.isNotBlank() == true -> LyricsRoute.Hit(LyricsLookup.Found(listened.guess, "", listened.printed.trim()), LyricsRoute.Via.PRINTED)
                    else -> null
                }
            },
            parse = { text, sources -> LyricsLookup.parse(text, sources) },
        )
        var found = hit?.let { it.value.copy(lyrics = LyricsMatch.clean(it.value.lyrics), via = it.via) }
        // A result from the web or memory still gets the database's other entries as "see other results" (songs only; one quick call).
        if (found != null && found.others.isEmpty() && !speech && found.via != LyricsRoute.Via.LRCLIB) {
            val name = listOf(found.title, found.artist).filter { it.isNotBlank() }.joinToString(" ").ifBlank { hint.trim() }
            if (name.isNotBlank()) found = found.copy(others = LyricsMatch.others(clues + found.lyrics, LyricsRoute.lrclibAll(transport, name), found))
        }
        LyricsOutcome(found, notes, links.distinctBy { it.second })
    }
}
