package dev.itedit.core.project

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive

open class ProjectFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The file is valid but written by a newer app. Never fall back to a backup on this error. */
class NewerSchemaException(val schemaVersion: Int) :
    ProjectFormatException("Project was saved by a newer ITEdit (schema $schemaVersion). Update the app.")

/** Reads and writes `project.json`, migrating older schema versions forward. */
object ProjectCodec {
    const val CURRENT_SCHEMA = 2

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true // newer minor fields from a later app build must not break loading
    }

    /** Migrations from version N to N+1, applied to the raw JSON before decoding. */
    private val migrations: Map<Int, (JsonObject) -> JsonObject> = mapOf(1 to ::migrate1to2)

    /**
     * v1 kept cues per track (`subtitles`) matched to clips by start time; v2 gives each caption clip its own
     * media id and keeps only the text (`captions`), so timeline edits carry captions along.
     */
    internal fun migrate1to2(v1: JsonObject): JsonObject {
        val cuesByTrack = v1["subtitles"]?.jsonObject.orEmpty()
        val captions = mutableMapOf<String, JsonElement>()
        val timeline = v1["timeline"]?.jsonObject ?: return JsonObject(v1 - "subtitles")
        val tracks = timeline["tracks"]?.jsonArray.orEmpty().map { trackEl ->
            val track = trackEl.jsonObject
            val trackId = track["id"]?.jsonPrimitive?.content
            val cues = cuesByTrack[trackId]?.jsonArray.orEmpty().map { it.jsonObject }
            val clips = track["clips"]?.jsonArray.orEmpty().map { clipEl ->
                val clip = clipEl.jsonObject
                if (clip["mediaId"]?.jsonPrimitive?.content != ProjectDocument.SUBTITLE_MEDIA_PREFIX + trackId) {
                    return@map clip
                }
                val start = clip["startUs"]?.jsonPrimitive?.long
                val text = cues.firstOrNull { it["startUs"]?.jsonPrimitive?.long == start }?.get("text") ?: JsonPrimitive("")
                val mediaId = ProjectDocument.SUBTITLE_MEDIA_PREFIX + clip["id"]!!.jsonPrimitive.content
                captions[mediaId] = text
                JsonObject(clip + ("mediaId" to JsonPrimitive(mediaId)))
            }
            JsonObject(track + ("clips" to JsonArray(clips)))
        }
        val newTimeline = JsonObject(timeline + ("tracks" to JsonArray(tracks)))
        return JsonObject(v1 - "subtitles" + ("timeline" to newTimeline) + ("captions" to JsonObject(captions)))
    }

    fun encode(doc: ProjectDocument): String {
        val dangling = doc.danglingMediaIds()
        if (dangling.isNotEmpty()) throw ProjectFormatException("Clips reference unknown media: $dangling")
        return json.encodeToString(ProjectDocument.serializer(), Captions.prune(doc).copy(schemaVersion = CURRENT_SCHEMA))
    }

    fun decode(text: String): ProjectDocument {
        try {
            var obj = json.parseToJsonElement(text).jsonObject
            var version = obj["schemaVersion"]?.jsonPrimitive?.int ?: throw ProjectFormatException("Missing schemaVersion")
            if (version > CURRENT_SCHEMA) {
                throw NewerSchemaException(version)
            }
            while (version < CURRENT_SCHEMA) {
                val step = migrations[version] ?: throw ProjectFormatException("No migration from schema $version")
                obj = step(obj)
                version++
            }
            return json.decodeFromJsonElement(ProjectDocument.serializer(), obj).copy(schemaVersion = CURRENT_SCHEMA)
        } catch (e: SerializationException) {
            throw ProjectFormatException("Corrupt project.json: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ProjectFormatException("Invalid project.json: ${e.message}", e)
        }
    }
}
