package dev.itedit.core.project

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

open class ProjectFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The file is valid but written by a newer app. Never fall back to a backup on this error. */
class NewerSchemaException(val schemaVersion: Int) :
    ProjectFormatException("Project was saved by a newer ITEdit (schema $schemaVersion). Update the app.")

/** Reads and writes `project.json`, migrating older schema versions forward. */
object ProjectCodec {
    const val CURRENT_SCHEMA = 1

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true // newer minor fields from a later app build must not break loading
    }

    /** Migrations from version N to N+1, applied to the raw JSON before decoding. */
    private val migrations: Map<Int, (JsonObject) -> JsonObject> = emptyMap()

    fun encode(doc: ProjectDocument): String {
        val dangling = doc.danglingMediaIds()
        if (dangling.isNotEmpty()) throw ProjectFormatException("Clips reference unknown media: $dangling")
        return json.encodeToString(ProjectDocument.serializer(), doc.copy(schemaVersion = CURRENT_SCHEMA))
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
