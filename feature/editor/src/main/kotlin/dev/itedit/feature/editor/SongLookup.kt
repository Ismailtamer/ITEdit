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

/** The Gemini and Groq engines the user turned on with a key; either may be missing. */
internal class SongEngines(val gemini: ProviderConfig?, val groq: ProviderConfig?) {
    val any: Boolean get() = gemini != null || groq != null
}

internal suspend fun songEngines(store: AiSettingsStore): SongEngines {
    val configs = withContext(Dispatchers.IO) { store.configs() }
    fun pick(p: AiProvider) = configs.firstOrNull { it.provider == p && it.enabled && it.apiKey.isNotBlank() }
    return SongEngines(pick(AiProvider.GEMINI), pick(AiProvider.GROQ))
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
internal class LyricsOutcome(val found: LyricsLookup.Found?, val notes: List<String>) {
    val plain: String get() = LyricsRoute.plainMiss(listenOffered = false)
}

/** Finds lyrics by every free route in turn, checking open-database hits against the clues. */
internal suspend fun findLyrics(engines: SongEngines, hint: String, clue: String, listened: LyricsLookup.Listened?): LyricsOutcome {
    if (!engines.any) return LyricsOutcome(null, listOf("Add a Gemini or Groq key first (AI > Engines)."))
    val transport = UrlConnectionTransport()
    val req = LyricsLookup.request(hint, clue)
    // Each clue is scored on its own against a database entry, so misheard captions cannot sink a match made by the typed words.
    val clues = listOfNotNull(hint, clue, listened?.heard, listened?.printed, listened?.guess).filter { it.isNotBlank() }
    return withContext(Dispatchers.IO) {
        val (hit, notes) = LyricsRoute.search(
            transport, engines.gemini, engines.groq, req,
            between = {
                val query = listened?.guess?.takeIf { it.isNotBlank() } ?: hint.trim().takeIf { it.isNotEmpty() } ?: listened?.printed?.lineSequence()?.firstOrNull { it.isNotBlank() }
                val lrc = query?.let { LyricsRoute.lrclib(transport, it, clues) }
                when {
                    lrc != null -> LyricsRoute.Hit(lrc, LyricsRoute.Via.LRCLIB)
                    listened?.printed?.isNotBlank() == true -> LyricsRoute.Hit(LyricsLookup.Found(listened.guess, "", listened.printed.trim()), LyricsRoute.Via.PRINTED)
                    else -> null
                }
            },
            parse = { text, sources -> LyricsLookup.parse(text, sources) },
        )
        LyricsOutcome(hit?.let { it.value.copy(lyrics = LyricsMatch.clean(it.value.lyrics), via = it.via) }, notes)
    }
}
