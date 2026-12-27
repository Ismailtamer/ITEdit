package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Asks Gemini (with Google Search) which song a rough caption is, and for its published lyrics. */
object LyricsLookup {
    data class Found(val title: String, val artist: String, val lyrics: String, val sources: List<String> = emptyList())

    /** [hint] is what the user typed (song, singer, a few words); [heard] the rough captions, which may be misheard. */
    fun request(hint: String, heard: String): AiRequest {
        val system = "You identify songs and find their published lyrics with Google Search. Never invent lyrics: if you are not " +
            "sure which song it is, or cannot find the full text on a web page, say found=false. Reply with one JSON object only: " +
            "{\"found\": boolean, \"title\": string, \"artist\": string, \"lyrics\": string}. \"lyrics\" is the original text, " +
            "one sung line per line, in the original language and spelling, copied from the page, with no translation or notes."
        val parts = listOfNotNull(
            hint.trim().takeIf { it.isNotEmpty() }?.let { "The user says: $it" },
            heard.trim().takeIf { it.isNotEmpty() }?.let { "Speech recognition heard this from a recording of the song, and it may be wrong where the music is loud or the words are unclear: ${it.take(600)}" },
        )
        return AiRequest(system, parts.joinToString("\n").ifEmpty { "No clue was given." })
    }

    /** The song found, or null when the model was not sure, said nothing usable, or gave no lyrics. */
    fun parse(text: String, sources: List<String> = emptyList()): Found? = runCatching {
        val json = text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)
        val o = Json.parseToJsonElement(json) as JsonObject
        if (o["found"]?.jsonPrimitive?.booleanOrNull != true) return@runCatching null
        val lyrics = o["lyrics"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (lyrics.isEmpty()) return@runCatching null
        Found(
            o["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            o["artist"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            lyrics, sources,
        )
    }.getOrNull()
}
