package dev.itedit.feature.editor

import android.content.Context
import dev.itedit.core.project.TrendStyle
import dev.itedit.core.project.Trends
import java.io.File

/** Trending styles the user adopted, as one JSON file in app storage (`files/trends.json`). Call off the main thread. */
internal class TrendStore(context: Context) {
    private val file = File(context.filesDir, "trends.json")

    fun list(): List<TrendStyle> = if (file.exists()) Trends.parse(file.readText()) else emptyList()

    fun add(styles: List<TrendStyle>) {
        val ids = styles.map { it.id }.toSet()
        file.writeText(Trends.encode(list().filter { it.id !in ids } + styles))
    }

    fun remove(id: String) = file.writeText(Trends.encode(list().filter { it.id != id }))
}
