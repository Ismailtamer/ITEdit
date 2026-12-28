package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Asks Gemini (with Google Search) which song a rough caption is, and for its published lyrics. */
object LyricsLookup {
    data class Found(val title: String, val artist: String, val lyrics: String, val sources: List<String> = emptyList(), val via: LyricsRoute.Via? = null, val others: List<Found> = emptyList())

    /** [hint] is what the user typed (song, singer, a few words); [heard] the rough captions, which may be misheard. */
    fun request(hint: String, heard: String, speech: Boolean = false): AiRequest {
        val system = if (speech) {
            "You identify speeches, sermons, lectures and statements and find their published transcript with web search. Never invent " +
                "text: if you are not sure which one it is, or cannot find the full text on a web page, say found=false. Reply with one JSON " +
                "object only: {\"found\": boolean, \"title\": string, \"artist\": string (the speaker), \"lyrics\": string}. " +
                "\"lyrics\" is the transcript text, one sentence or phrase per line, in the original language and spelling, copied from the page, " +
                "with no translation or notes."
        } else {
            "You identify songs and find their published lyrics with Google Search. Never invent lyrics: if you are not " +
                "sure which song it is, or cannot find the full text on a web page, say found=false. Reply with one JSON object only: " +
                "{\"found\": boolean, \"title\": string, \"artist\": string, \"lyrics\": string}. \"lyrics\" is the original text, " +
                "one sung line per line, in the original language and spelling, copied from the page, with no translation or notes."
        }
        val parts = listOfNotNull(
            hint.trim().takeIf { it.isNotEmpty() }?.let { "The user says: $it" },
            heard.trim().takeIf { it.isNotEmpty() }?.let { "Speech recognition heard this from the recording, and it may be wrong where there is music or the words are unclear: ${it.take(600)}" },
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

    /** What Gemini made of a short piece of the clip: the words it hears, any lyrics printed on screen, its guess at the song. */
    data class Listened(val heard: String, val printed: String, val guess: String) {
        /** All of it as one clue for [request]. */
        fun clue(): String = listOf(guess.takeIf { it.isNotBlank() }?.let { "Possible song: $it." }, printed.takeIf { it.isNotBlank() }?.let { "Lyrics printed on screen: $it" }, heard.takeIf { it.isNotBlank() }?.let { "Heard: $it" })
            .filterNotNull().joinToString(" ")
    }

    /** One plain (no search) Gemini call: [wav] is a short audio piece, [frames] are JPEG stills from the video. */
    fun listenCall(config: ProviderConfig, wav: ByteArray, frames: List<ByteArray>): HttpCall {
        val prompt = "This is a short piece of a video that may be a song. Listen and look. Reply with one JSON object only: " +
            "{\"heard\": the sung or spoken words as best you can, in the original language, \"printed\": lyrics or subtitles " +
            "printed on the video frames, copied exactly (empty if none), \"guess\": the song title and artist if you recognise the tune " +
            "or words, else empty}. Do not invent: leave a field empty when unsure."
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject { putJsonObject("inline_data") { put("mime_type", "audio/wav"); put("data", java.util.Base64.getEncoder().encodeToString(wav)) } }
                        frames.forEach { f -> addJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", java.util.Base64.getEncoder().encodeToString(f)) } } }
                        addJsonObject { put("text", prompt) }
                    }
                }
            }
            putJsonObject("generationConfig") { put("responseMimeType", "application/json"); put("temperature", 0) }
        }.toString()
        return HttpCall(
            "${config.baseUrl.trim().trimEnd('/')}/models/${config.model.trim()}:generateContent",
            mapOf("x-goog-api-key" to config.apiKey.trim()),
            body,
        )
    }

    fun parseListen(text: String): Listened? = runCatching {
        val o = Json.parseToJsonElement(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)) as JsonObject
        fun f(k: String) = o[k]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        Listened(f("heard"), f("printed"), f("guess")).takeIf { it.clue().isNotEmpty() }
    }.getOrNull()

    /** One chat turn: [say] is true for the user's messages. */
    data class Turn(val user: Boolean, val text: String, val details: String = "")
    data class Reply(val text: String, val song: Found?)

    /** The whole conversation so far for a Google-Search-grounded reply: Gemini may ask, answer, or offer lyrics. */
    fun chatRequest(turns: List<Turn>, clue: String, speech: Boolean = false): AiRequest {
        val what = if (speech) "the speech, sermon or statement in their clip and its published transcript" else "the song in their clip and its published lyrics"
        val system = "You help a video editor find $what, using web search. Arabic and English " +
            "are both fine: answer in the language the user writes in. Say plainly what you think the song is and how sure you are, and ask " +
            "one short question when you need more. Never invent text. Reply with one JSON object only: {\"reply\": string (your message), " +
            "\"found\": boolean (true only when you are giving the published text), \"title\": string, \"artist\": string, " +
            "\"lyrics\": string (the published text, one sung line per line, in the original language and spelling, only the part the user " +
            "wants; empty unless found)}."
        val talk = turns.joinToString("\n") { (if (it.user) "User: " else "You: ") + it.text }
        val prompt = (if (clue.isNotBlank()) "Clues from the clip itself (may be wrong): ${clue.take(800)}\n\n" else "") + talk
        return AiRequest(system, prompt)
    }

    fun parseChat(text: String, sources: List<String> = emptyList()): Reply? = runCatching {
        val o = Json.parseToJsonElement(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)) as JsonObject
        val reply = o["reply"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val song = parse(text, sources)
        if (reply.isEmpty() && song == null) null else Reply(reply.ifEmpty { song?.title.orEmpty() }, song)
    }.getOrNull()
}
