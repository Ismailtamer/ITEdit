package dev.itedit.feature.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.TemplateCatalog
import dev.itedit.core.project.TemplateCatalog.Sort

/**
 * Open-source project templates (home screen): searchable, sorted by popularity, newest, oldest or name. Each is a
 * free archive under an open licence; Use downloads it and opens it as a new project. Credits are shown per entry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OnlineTemplatesSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    val catalog by vm.templateCatalog.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(Sort.POPULAR) }
    LaunchedEffect(Unit) { vm.loadTemplateCatalog(); vm.loadPopularTemplates() }
    val mine by vm.popularTemplates.collectAsStateWithLifecycle()
    val missing by vm.popularMissing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val request = remember { RequestState(context, scope) }
    var updating by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { vm.makePopularTemplate(it, "") } }
    val shown = remember(catalog, query, sort) { catalog?.arrange(query, sort).orEmpty() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Open-source templates", style = MaterialTheme.typography.titleLarge)
            Text(
                "Free starter projects under open licences (no watermark, no paywall). Each picture shows how the titles look. Pick one to start a new project from it.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search templates") }, singleLine = true,
                textStyle = TextStyle(textDirection = TextDirection.Content),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Popular templates: trending looks (tributes, quotes, speeches, memories, spiritual) are tagged "popular".
                FilterChip(selected = query == "popular", onClick = { query = if (query == "popular") "" else "popular" }, label = { Text("Popular templates") })
                Sort.entries.forEach { s ->
                    FilterChip(selected = s == sort, onClick = { sort = s }, label = { Text(sortName(s)) })
                }
            }
            // Update: make a new Popular template from a video link or an uploaded video.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { updating = !updating }) { Text("Update") }
                Text("Make a Popular template from a video", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (updating) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showLink = true }) { Text("Paste a link") }
                OutlinedButton(onClick = { pick.launch("video/*") }) { Text("Upload a video") }
            }
            missing?.let { (name, things) ->
                Text("ITEdit can't do these yet: ${things.joinToString("; ")}.", style = MaterialTheme.typography.labelMedium)
                RequestBox(request, "Add to ITEdit so it can recreate the \"${name.removePrefix("Popular: ")}\" video look: ${things.joinToString("; ")}.")
            }
            mine.forEach { f ->
                val label = f.name.removeSuffix(".itedit.zip").substringAfter('-')
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("$label (made on this phone)", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Button(onClick = { vm.useLocalTemplate(f); onDismiss() }) { Text("Use") }
                }
            }
            when {
                catalog == null -> Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                shown.isEmpty() -> Text("No templates match.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shown, key = { it.id }) { e -> TemplateRow(vm, e) { vm.useOnlineTemplate(e); onDismiss() } }
                }
            }
        }
    }
    if (showLink) LinkSheet(initialLink = "", onDismiss = { showLink = false }, onLink = { pasted = it }, onFiles = { files -> showLink = false; files.firstOrNull()?.let { vm.makePopularTemplate(it, pasted) } })
}

@Composable
private fun TemplateRow(vm: EditorViewModel, e: TemplateCatalog.Entry, onUse: () -> Unit) {
    val thumb by produceState<ImageBitmap?>(null, e.thumb) { value = vm.templateThumb(e) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let { Image(it, e.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${e.author} · ${e.license} · ${e.added}" + (if (e.tags.isEmpty()) "" else " · " + e.tags.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onUse) { Text("Use") }
        }
    }
}

private fun sortName(s: Sort) = when (s) {
    Sort.POPULAR -> "Popular"
    Sort.NEWEST -> "Newest"
    Sort.OLDEST -> "Oldest"
    Sort.NAME -> "A–Z"
}
