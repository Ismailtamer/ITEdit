package dev.itedit.feature.editor

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.itedit.core.media.ShaderPackStore
import dev.itedit.core.project.ShaderPack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Community effect packs: the imported list, importing a shader file (checked first) and removing one. */
internal class ShaderPackController(private val context: Context, private val scope: CoroutineScope, private val toast: (String) -> Unit) {
    private val store = ShaderPackStore.of(context)
    private val _packs = MutableStateFlow<List<ShaderPack>>(emptyList())
    val packs: StateFlow<List<ShaderPack>> = _packs.asStateFlow()
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    fun load() {
        scope.launch { _packs.value = withContext(Dispatchers.IO) { store.all() } }
    }

    fun import(uri: Uri) {
        scope.launch {
            _checking.value = true
            val result = try {
                withContext(Dispatchers.IO) { store.import(context, uri, displayName(uri)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ShaderPackStore.Imported.Rejected("Could not read the file.")
            } finally {
                _checking.value = false
            }
            when (result) {
                is ShaderPackStore.Imported.Ok -> {
                    val p = result.pack
                    toast("Added ${p.name} by ${p.author}. Licence: ${p.license}")
                    _packs.value = withContext(Dispatchers.IO) { store.all() }
                }
                is ShaderPackStore.Imported.Rejected -> toast("Not added: ${result.reason}")
            }
        }
    }

    fun delete(id: String) {
        scope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            _packs.value = withContext(Dispatchers.IO) { store.all() }
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
}
