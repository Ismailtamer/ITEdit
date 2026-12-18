package dev.itedit.core.project

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Saves the undo/redo stacks next to project.json so undo survives closing the project. Bounded in steps and bytes. */
object HistoryCodec {
    const val FILE = "history.json"
    const val MAX_STEPS = 30
    const val MAX_CHARS = 6_000_000

    fun encode(h: History<ProjectDocument>): String {
        var past = h.past.takeLast(MAX_STEPS).map(ProjectCodec::encode)
        var future = h.future.take(MAX_STEPS).map(ProjectCodec::encode)
        var size = past.sumOf { it.length } + future.sumOf { it.length }
        // Over the byte budget: drop the oldest undo steps first, then the furthest redo steps.
        while (size > MAX_CHARS && past.isNotEmpty()) { size -= past.first().length; past = past.drop(1) }
        while (size > MAX_CHARS && future.isNotEmpty()) { size -= future.last().length; future = future.dropLast(1) }
        val present = ProjectCodec.encode(h.present)
        return JsonObject(
            mapOf(
                "present" to JsonPrimitive(present),
                "past" to JsonArray(past.map(::JsonPrimitive)),
                "future" to JsonArray(future.map(::JsonPrimitive)),
            ),
        ).toString()
    }

    private fun sameContent(a: ProjectDocument, b: ProjectDocument) =
        ProjectCodec.encode(a.copy(modifiedAtMs = 0)) == ProjectCodec.encode(b.copy(modifiedAtMs = 0))

    /**
     * Rebuilds the history for [opened]. When the saved present is not the opened document (crash recovery), the
     * saved present becomes one more undo step. Any damage or a different project gives a fresh history.
     */
    fun decode(text: String?, opened: ProjectDocument): History<ProjectDocument> {
        val fresh = History(present = opened)
        if (text == null) return fresh
        return runCatching {
            val o = Json.parseToJsonElement(text).jsonObject
            val saved = ProjectCodec.decode(o.getValue("present").jsonPrimitive.content)
            if (saved.id != opened.id) return fresh
            fun list(k: String) = o.getValue(k).jsonArray.map { ProjectCodec.decode(it.jsonPrimitive.content) }
            val past = list("past")
            val future = list("future")
            if (sameContent(saved, opened)) History(past, opened, future)
            else History((past + saved).takeLast(MAX_STEPS), opened, emptyList())
        }.getOrDefault(fresh)
    }
}
