package dev.itedit.feature.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.FontEntry
import dev.itedit.core.project.font.FontScript
import dev.itedit.core.project.font.FontSource
import dev.itedit.core.project.font.GoogleFamily
import dev.itedit.core.project.font.OpenArabicFonts
import dev.itedit.core.project.font.OpenFont
import dev.itedit.core.project.font.WebFont
import dev.itedit.core.storage.FontAddResult
import kotlinx.coroutines.delay

/** Banner text after fonts were added: what was saved and where to find it, plus anything that failed. */
data class FontNotice(val text: String, val ok: Boolean) {
    companion object {
        fun of(result: FontAddResult): FontNotice {
            val saved = result.saved.map { "${it.family} ${it.style}" }
            val parts = buildList {
                if (saved.isNotEmpty()) {
                    val names = saved.take(3).joinToString() + if (saved.size > 3) " and ${saved.size - 3} more" else ""
                    add("✓ Saved ${saved.size} font${if (saved.size == 1) "" else "s"} to My fonts: $names.")
                }
                result.failed.forEach { add("✗ Not added: $it") }
            }
            return FontNotice(parts.joinToString("\n").ifEmpty { "Nothing to add." }, ok = result.failed.isEmpty())
        }
    }
}

private enum class FontTab(val title: String) { MINE("My fonts"), FAVOURITES("Favourites"), GOOGLE("Google Fonts"), ARABIC("Arabic fonts"), WEB("From a website") }

/**
 * The font library: fonts saved in ITEdit (imported from the phone or downloaded from Google Fonts or the free Arabic list) and fonts in a
 * linked assets folder. Each row previews two words in the font's own script. Tapping a font uses it for captions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FontLibrarySheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(FontTab.MINE) }
    var googleQuery by rememberSaveable { mutableStateOf("") }
    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.importFonts(uris)
        tab = FontTab.MINE
    }
    val importFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) { vm.importFontFolder(uri); tab = FontTab.MINE }
    }
    val launchImport = { importFiles.launch(arrayOf("*/*")) } // font MIME types are unreliable; the content decides
    LaunchedEffect(Unit) { vm.refreshFonts() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding().navigationBarsPadding()) {
            Text("Fonts", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
            Text(
                "Tap a font to use it for captions.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            state.fontNotice?.let { NoticeBanner(it, vm::dismissFontNotice) }
            PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                FontTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.title, maxLines = 1) }) }
            }
            when (tab) {
                FontTab.MINE -> MyFonts(vm, state, launchImport, { importFolder.launch(null) }, { tab = FontTab.WEB })
                FontTab.FAVOURITES -> FavouriteFonts(vm, state)
                FontTab.GOOGLE -> GoogleFontsTab(vm, state, googleQuery) { googleQuery = it }
                FontTab.ARABIC -> OpenArabicTab(vm, state)
                FontTab.WEB -> WebFontsTab(vm, state)
            }
        }
    }
}

@Composable
private fun NoticeBanner(notice: FontNotice, onDismiss: () -> Unit) {
    LaunchedEffect(notice) { delay(if (notice.ok) 6_000 else 15_000); onDismiss() }
    Surface(
        color = if (notice.ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(notice.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyFonts(vm: EditorViewModel, state: EditorUiState, onImport: () -> Unit, onImportFolder: () -> Unit, onWebsite: () -> Unit) {
    val fonts by vm.fonts.fonts.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var scriptFilter by rememberSaveable { mutableStateOf<FontScript?>(null) }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.setAssetsFolder(uri)
    }
    val shown = remember(fonts, query, scriptFilter) {
        val q = query.trim()
        fonts.filter { f ->
            (scriptFilter == null || vm.fonts.scriptOf(f) == scriptFilter) &&
                (q.isEmpty() || f.family.contains(q, ignoreCase = true) || f.style.contains(q, ignoreCase = true))
        }
    }
    val scripts = remember(fonts) {
        fonts.mapNotNull { vm.fonts.scriptOf(it) }.distinct().sortedBy { it.label }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        var menu by remember { mutableStateOf(false) }
        Box {
            Button(onClick = { menu = true }) { Text("Import ▾") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Font files or .zip packs") }, onClick = { menu = false; onImport() })
                DropdownMenuItem(text = { Text("A whole folder (with subfolders)") }, onClick = { menu = false; onImportFolder() })
                DropdownMenuItem(
                    text = { Text(if (vm.fonts.assetsFolder == null) "Link a fonts folder (stays in place)" else "Change linked folder") },
                    onClick = { menu = false; chooseFolder.launch(vm.fonts.assetsFolder) },
                )
                DropdownMenuItem(text = { Text("From a website link…") }, onClick = { menu = false; onWebsite() })
            }
        }
    }
    if (fonts.isNotEmpty()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = bidiTextStyle(MaterialTheme.typography.bodyMedium),
            placeholder = { Text("Search ${fonts.size} fonts…") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        if (scripts.size > 1) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "__my_all__") { FilterChip(selected = scriptFilter == null, onClick = { scriptFilter = null }, label = { Text("All") }) }
                items(scripts, key = { it.name }) { s ->
                    FilterChip(selected = scriptFilter == s, onClick = { scriptFilter = if (scriptFilter == s) null else s }, label = { Text(s.label) })
                }
            }
        }
    }
    if (EditorViewModel.IMPORTING in state.fontsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    PullToRefreshBox(isRefreshing = state.fontsRefreshing, onRefresh = vm::refreshFonts, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (fonts.isEmpty() && !state.fontsRefreshing) {
                item {
                    Text(
                        "No fonts yet. Import .ttf, .otf, .ttc, .woff or .woff2 files, .zip packs or a whole folder from your phone, " +
                            "get free fonts in the Google Fonts tab, or link a folder (subfolders & .zip packs are scanned automatically).",
                        Modifier.padding(16.dp),
                    )
                }
            } else if (shown.isEmpty() && !state.fontsRefreshing) {
                item { Text("No matching fonts.", Modifier.padding(16.dp)) }
            }
            shown.groupBy { it.source }.toSortedMap().forEach { (source, list) ->
                item(key = "h-$source") {
                    Text(
                        "${source.label} · ${list.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(list, key = { it.key }) { font -> MyFontRow(vm, font, selected = font.key == state.fontKey) }
            }
        }
    }
}

@Composable
private fun MyFontRow(vm: EditorViewModel, font: FontEntry, selected: Boolean) {
    val family by produceState<FontFamily?>(null, font.key) { value = vm.fonts.typeface(font.key)?.let { FontFamily(it) } }
    val script = if (family != null) vm.fonts.scriptOf(font) else font.script
    FontRow(
        sample = script?.sample ?: font.family,
        fontFamily = family,
        title = "${font.family} ${font.style}",
        subtitle = listOfNotNull(script?.label, if (family == null) "loading…" else null).joinToString(" · "),
        selected = selected,
        onClick = { vm.pickFont(font.key) },
    ) {
        StarButton(vm, font.key)
        if (font.source != FontSource.FOLDER) DeleteButton("Remove") { vm.removeFont(font.key) }
    }
}

@Composable
private fun StarButton(vm: EditorViewModel, key: String) {
    val starred = key in vm.fonts.favourites.collectAsState().value
    TextButton(onClick = { vm.fonts.toggleFavourite(key) }) {
        Text(if (starred) "★" else "☆", fontSize = 22.sp, color = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
    }
}

/** Starred fonts, newest library first; fonts that were removed or unlinked simply drop out. */
@Composable
private fun FavouriteFonts(vm: EditorViewModel, state: EditorUiState) {
    val fonts by vm.fonts.fonts.collectAsState()
    val stars by vm.fonts.favourites.collectAsState()
    val shown = remember(fonts, stars) { fonts.filter { it.key in stars } }
    LazyColumn(Modifier.fillMaxSize()) {
        if (shown.isEmpty()) item { Text("No favourites yet. Tap ☆ on a font in My fonts to keep it here.", Modifier.padding(16.dp)) }
        items(shown, key = { it.key }) { font -> MyFontRow(vm, font, selected = font.key == state.fontKey) }
    }
}

@Composable
private fun FontRow(
    sample: String,
    fontFamily: FontFamily?,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val highlight = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Row(
        Modifier.fillMaxWidth().background(highlight).clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Placeholder keeps the row height stable while the font loads, so the list does not jump.
            Text(
                sample,
                fontFamily = fontFamily,
                fontSize = 26.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (fontFamily == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                if (subtitle.isEmpty()) title else "$title · $subtitle",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) Text("In use", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        trailing()
    }
}

@Composable
private fun GoogleFontsTab(vm: EditorViewModel, state: EditorUiState, query: String, onQuery: (String) -> Unit) {
    val catalog by vm.fonts.catalog.collectAsStateWithLifecycle()
    val mine by vm.fonts.fonts.collectAsStateWithLifecycle()
    var script by rememberSaveable { mutableStateOf<FontScript?>(null) }
    LaunchedEffect(Unit) { vm.loadFontCatalog() }

    val saved = remember(mine) { mine.filter { it.source == FontSource.GOOGLE }.associateBy { it.family.lowercase() } }
    val scripts = remember(catalog) { catalog.groupingBy { it.script }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val shown = remember(catalog, query, script) {
        catalog.filter { (script == null || it.script == script) && (query.isBlank() || it.family.contains(query.trim(), ignoreCase = true)) }
    }

    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        placeholder = { Text("Search ${if (catalog.isEmpty()) "" else "${catalog.size} "}families") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    )
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "__all__") { FilterChip(selected = script == null, onClick = { script = null }, label = { Text("All") }) }
        items(scripts, key = { it.name }) { s -> FilterChip(selected = script == s, onClick = { script = if (script == s) null else s }, label = { Text(s.label) }) }
    }
    when {
        state.catalogLoading && catalog.isEmpty() -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator()
        }
        state.catalogError != null && catalog.isEmpty() -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.catalogError)
            Button(onClick = { vm.loadFontCatalog(force = true) }) { Text("Try again") }
        }
        else -> LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.family }) { family ->
                val savedEntry = saved[family.family.lowercase()]
                GoogleFontRow(vm, family, savedEntry, busy = family.family in state.fontsBusy, selected = savedEntry?.key == state.fontKey)
            }
            if (shown.isEmpty() && catalog.isNotEmpty()) item { Text("No family matches.", Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun GoogleFontRow(vm: EditorViewModel, family: GoogleFamily, saved: FontEntry?, busy: Boolean, selected: Boolean) {
    val preview by produceState<FontFamily?>(null, family.family) { value = vm.fonts.preview(family)?.let { FontFamily(it) } }
    FontRow(
        sample = family.script.sample,
        fontFamily = preview,
        title = family.family,
        subtitle = listOf(family.script.label, family.category).filter { it.isNotBlank() }.joinToString(" · "),
        selected = selected,
        onClick = { if (saved != null) vm.pickFont(saved.key) else vm.downloadGoogleFont(family) },
    ) {
        when {
            busy -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            saved != null -> { StarButton(vm, saved.key); TextButton(onClick = { vm.pickFont(saved.key) }) { Text("Saved ✓") } }
            else -> FilledTonalButton(onClick = { vm.downloadGoogleFont(family) }, modifier = Modifier.padding(end = 8.dp)) { Text("Get") }
        }
    }
}

@Composable
private fun OpenArabicTab(vm: EditorViewModel, state: EditorUiState) {
    val mine by vm.fonts.fonts.collectAsStateWithLifecycle()
    val saved = remember(mine) { mine.filter { it.source == FontSource.OPEN_ARABIC }.associateBy { it.family.lowercase() } }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "Free Arabic and Persian fonts (open licenses) downloaded straight from GitHub. More Arabic families are in " +
                    "the Google Fonts tab: pick the Arabic chip.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        }
        items(OpenArabicFonts.all, key = { it.family }) { font ->
            val savedEntry = saved[font.family.lowercase()]
            OpenFontRow(vm, font, savedEntry, busy = font.family in state.fontsBusy, selected = savedEntry?.key == state.fontKey)
        }
    }
}

@Composable
private fun OpenFontRow(vm: EditorViewModel, font: OpenFont, saved: FontEntry?, busy: Boolean, selected: Boolean) {
    val preview by produceState<FontFamily?>(null, font.family) { value = vm.fonts.previewOpen(font)?.let { FontFamily(it) } }
    FontRow(
        sample = font.script.sample,
        fontFamily = preview,
        title = font.family,
        subtitle = "${font.note} · ${font.license}",
        selected = selected,
        onClick = { if (saved != null) vm.pickFont(saved.key) else vm.downloadOpenFont(font) },
    ) {
        when {
            busy -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            saved != null -> { StarButton(vm, saved.key); TextButton(onClick = { vm.pickFont(saved.key) }) { Text("Saved ✓") } }
            else -> FilledTonalButton(onClick = { vm.downloadOpenFont(font) }, modifier = Modifier.padding(end = 8.dp)) { Text("Get") }
        }
    }
}

@Composable
private fun WebFontsTab(vm: EditorViewModel, state: EditorUiState) {
    val mine by vm.fonts.fonts.collectAsState()
    val saved = remember(mine) { mine.filter { it.source == FontSource.WEB }.map { it.family.lowercase() }.toSet() }
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<WebFont>?>(null) }
    var filter by rememberSaveable { mutableStateOf("") }
    var zipsOnly by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val shown = remember(found, filter, zipsOnly) {
        val q = filter.trim()
        found.orEmpty().filter { f ->
            (zipsOnly == null || f.isZip == zipsOnly) && (q.isEmpty() || f.family.contains(q, true) || f.url.contains(q, true))
        }.sortedBy { it.family.lowercase() }
    }
    val scan = {
        loading = true; error = null
        scope.launch {
            try {
                found = vm.fonts.scanSite(url)
            } catch (e: Exception) {
                found = null
                error = "Could not open that page: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                loading = false
            }
        }
        Unit
    }
    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        singleLine = true,
        placeholder = { Text("Paste a website link") },
        trailingIcon = { TextButton(onClick = scan, enabled = url.isNotBlank() && !loading) { Text("Find fonts") } },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    )
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (!found.isNullOrEmpty()) {
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            placeholder = { Text("Filter ${found!!.size} results by keyword or family…") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(selected = zipsOnly == null, onClick = { zipsOnly = null }, label = { Text("All") }) }
            item { FilterChip(selected = zipsOnly == false, onClick = { zipsOnly = false }, label = { Text("Single fonts") }) }
            item { FilterChip(selected = zipsOnly == true, onClick = { zipsOnly = true }, label = { Text("Zip packs") }) }
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "Finds font files a page offers (font rules and direct .ttf/.otf/.woff/.zip links). Pages that need a login " +
                    "(like Behance) or that load fonts with scripts show nothing. Only save fonts whose license lets you use them.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            if (found?.isEmpty() == true) Text("No downloadable fonts found on that page.", Modifier.padding(16.dp))
            else if (found != null && shown.isEmpty()) Text("No result matches the filter.", Modifier.padding(16.dp))
        }
        items(shown, key = { it.url }) { font ->
            WebFontRow(vm, font, isSaved = font.family.lowercase() in saved && !font.isZip, busy = font.url in state.fontsBusy)
        }
    }
}

@Composable
private fun WebFontRow(vm: EditorViewModel, font: WebFont, isSaved: Boolean, busy: Boolean) {
    val preview by produceState<FontFamily?>(null, font.url) { value = vm.fonts.previewWeb(font)?.let { FontFamily(it) } }
    FontRow(
        sample = font.family,
        fontFamily = preview,
        title = font.family,
        subtitle = if (font.isZip) "Font pack (.zip)" else font.url.substringAfter("://").substringBefore('/'),
        selected = false,
        onClick = { if (!busy) vm.downloadWebFont(font) },
    ) {
        when {
            busy -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            isSaved -> Text("Saved ✓", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelLarge)
            else -> FilledTonalButton(onClick = { vm.downloadWebFont(font) }, modifier = Modifier.padding(end = 8.dp)) { Text("Get") }
        }
    }
}
