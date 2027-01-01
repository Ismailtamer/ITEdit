package dev.itedit.feature.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.LibraryItem
import dev.itedit.core.project.LibrarySection
import dev.itedit.core.project.LibrarySort
import dev.itedit.core.project.LibraryView
import dev.itedit.core.project.ProjectLibrary
import dev.itedit.core.project.UpdatesFeed
import java.time.ZoneId

/**
 * Home: the project library. Projects grouped Today / Past 30 days / Older with covers, search, sort, grid or
 * list, folders, templates, a 30-day Recently deleted list and multi-select. Every action, archive export included, is free.
 */
@Composable
internal fun HomeScreen(vm: EditorViewModel, onNewProject: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val holder = rememberSaveableStateHolder()
    // The holder keeps each tab's saved state (folder, search, view) while the other tab is showing.
    HomeScaffold(tab, { tab = it }, onNewProject) {
        holder.SaveableStateProvider(tab) { if (tab == 0) LibraryPane(vm, onNewProject) else SettingsScreen(vm) }
    }
}

/** Home's frame: the tab content fills the space above the bottom bar (screenshot-tested). */
@Composable
internal fun HomeScaffold(tab: Int, onTab: (Int) -> Unit, onNewProject: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { content() }
        NavigationBar {
            NavigationBarItem(tab == 0, { onTab(0) }, { Icon(HomeIcons.Folder, null) }, label = { Text("Projects") })
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Surface(onClick = onNewProject, shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(HomeIcons.Add, "New project", tint = MaterialTheme.colorScheme.onPrimary) }
                }
            }
            NavigationBarItem(tab == 1, { onTab(1) }, { Icon(HomeIcons.Settings, null) }, label = { Text("Settings") })
        }
    }
}

@Composable
private fun LibraryPane(vm: EditorViewModel, onNewProject: () -> Unit) {
    val all by vm.library.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf(LibraryView.PROJECTS) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var sort by remember { mutableStateOf(vm.homeSort) }
    var grid by remember { mutableStateOf(vm.homeGrid) }
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var sheetFor by rememberSaveable { mutableStateOf<String?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var moving by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var showFonts by rememberSaveable { mutableStateOf(false) }
    var showBackup by rememberSaveable { mutableStateOf(false) }
    var showOnline by rememberSaveable { mutableStateOf(false) }
    var showUpdates by rememberSaveable { mutableStateOf(false) }
    val updates by vm.updates.collectAsStateWithLifecycle()
    val updatesSeen by vm.updatesSeen.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadUpdates() }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }

    val openProject = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::open) }
    val changeFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::setProjectsFolder)
    }
    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importArchive) }
    val exportArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = pendingId
        pendingId = null
        if (uri != null && id != null) vm.exportArchive(id, uri)
    }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = pendingId
        pendingId = null
        if (uri != null && id != null) vm.setCover(id, uri)
    }

    // Drop selections of projects that left this view (trashed, restored, deleted).
    val zone = remember { ZoneId.systemDefault() }
    val now = System.currentTimeMillis()
    val groups = ProjectLibrary.arrange(all, view, folder.takeIf { view == LibraryView.PROJECTS }, query, sort, now, zone)
    val visibleIds = groups.flatMap { g -> g.items.map { it.id } }.toSet()
    val selection = selected.filter { it in visibleIds }
    val selecting = selection.isNotEmpty()
    val folders = ProjectLibrary.folders(all)
    if (folder != null && folder != ProjectLibrary.DEFAULT_FOLDER && folder !in folders) folder = null

    BackHandler(enabled = selecting || searching) {
        if (selecting) selected = emptyList() else { searching = false; query = "" }
    }

    if (showFonts) FontLibrarySheet(vm, onDismiss = { showFonts = false })
    if (showBackup) BackupSheet(vm, onDismiss = { showBackup = false })
    if (showOnline) OnlineTemplatesSheet(vm, onDismiss = { showOnline = false })
    val applying by vm.applying.collectAsStateWithLifecycle()
    if (showUpdates) UpdatesSheet(updates, updatesSeen, applying, vm.installedBuild, vm::applyUpdate, onCopied = vm::requestCopied, onDismiss = { vm.markUpdatesSeen(); showUpdates = false })
    // Library changes made here (trash, folders, renames) back up after a short quiet spell; also covers app start.
    LaunchedEffect(all) { vm.backUpIfDue(HOME_BACKUP_DELAY_MS) }
    fun toggle(id: String) {
        selected = if (id in selection) selection - id else selection + id
    }
    fun open(item: LibraryItem) = when {
        selecting -> toggle(item.id)
        view == LibraryView.PROJECTS -> vm.open(item.bundleUri.toUri())
        else -> sheetFor = item.id
    }

    Column(Modifier.fillMaxSize()) {
        // ---- Top bar
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                IconButton(onClick = { selected = emptyList() }) { Icon(HomeIcons.Close, "Cancel selection") }
                Text("${selection.size} selected", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { selected = visibleIds.toList() }) { Text("Select all") }
            } else {
                Text(
                    when (view) {
                        LibraryView.PROJECTS -> "Your projects"
                        LibraryView.TEMPLATES -> "Templates"
                        LibraryView.TRASH -> "Recently deleted"
                    },
                    style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f),
                )
                val unread = UpdatesFeed.unread(updates, updatesSeen)
                IconButton(onClick = { showUpdates = true }) {
                    BadgedBox(badge = { if (unread > 0) Badge() }) {
                        Icon(HomeIcons.Bell, if (unread > 0) "Updates, $unread new" else "Updates")
                    }
                }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(HomeIcons.Search, "Search") }
                SortMenu(sort) { sort = it; vm.homeSort = it }
                IconButton(onClick = { grid = !grid; vm.homeGrid = grid }) {
                    Icon(if (grid) HomeIcons.ListView else HomeIcons.GridView, if (grid) "Show as list" else "Show as grid")
                }
                OverflowMenu(
                    onOpenFolder = { openProject.launch(null) },
                    onImport = { importArchive.launch(arrayOf("application/zip", "application/octet-stream")) },
                    onFonts = { showFonts = true },
                    onBackup = { showBackup = true },
                    onChangeFolder = { changeFolder.launch(null) },
                    onSelect = { visibleIds.firstOrNull()?.let { selected = listOf(it) } },
                )
            }
        }
        if (searching) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("Search projects") }, singleLine = true,
                leadingIcon = { Icon(HomeIcons.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(HomeIcons.Close, "Clear") } },
                textStyle = TextStyle(textDirection = TextDirection.Content),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        // ---- View and folder chips
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            fun count(v: LibraryView) = ProjectLibrary.arrange(all, v, null, "", sort, now, zone).sumOf { it.items.size }
            LibraryView.entries.forEach { v ->
                val label = when (v) {
                    LibraryView.PROJECTS -> "Projects"
                    LibraryView.TEMPLATES -> "Templates"
                    LibraryView.TRASH -> "Recently deleted"
                }
                FilterChip(selected = view == v, onClick = { view = v; selected = emptyList() }, label = { Text("$label ${count(v)}") })
            }
            FilterChip(selected = false, onClick = { showOnline = true }, label = { Text("Open-source templates") })
        }
        if (view == LibraryView.PROJECTS && folders.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = folder == null, onClick = { folder = null }, label = { Text("All folders") })
                (listOf(ProjectLibrary.DEFAULT_FOLDER) + folders).forEach { f ->
                    FilterChip(
                        selected = folder == f, onClick = { folder = f },
                        leadingIcon = { Icon(HomeIcons.Folder, null, Modifier.size(16.dp)) },
                        label = { Text(folderLabel(f), style = TextStyle(textDirection = TextDirection.Content)) },
                    )
                }
            }
        }
        if (view == LibraryView.TRASH && groups.isNotEmpty() && !selecting) {
            Text(
                "Deleted projects stay here for ${ProjectLibrary.TRASH_DAYS} days, then are removed for good. Restore puts them back where they were.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        // ---- Projects
        Box(Modifier.weight(1f)) {
            if (groups.isEmpty()) {
                EmptyLibrary(view, query.isNotBlank(), Modifier.align(Alignment.Center))
            } else {
                val wide = LocalConfiguration.current.screenWidthDp >= 600
                val gridState = rememberLazyGridState()
                val hero = if (view == LibraryView.PROJECTS && !selecting && query.isBlank() && folder == null) {
                    groups.flatMap { it.items }.maxByOrNull { it.editedAtMs }
                } else null
                LazyVerticalGrid(
                    state = gridState,
                    columns = if (grid) GridCells.Adaptive(if (wide) 180.dp else 150.dp) else GridCells.Fixed(if (wide) 2 else 1),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    hero?.let { h ->
                        item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                            ContinueHero(vm, h, now, zone, onClick = { open(h) })
                        }
                    }
                    groups.forEach { group ->
                        group.section?.let { section ->
                            item(key = "h-$section", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    sectionLabel(section).uppercase(), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                        items(group.items, key = { it.id }) { item ->
                            Box(Modifier.recede(gridState, item.id)) {
                                ProjectCard(
                                    { m -> Cover(vm, item, m) }, item, grid, now, zone,
                                    isSelected = item.id in selection, selecting = selecting,
                                    onClick = { open(item) }, onLongClick = { toggle(item.id) }, onMore = { sheetFor = item.id },
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- Bulk actions
        if (selecting) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                if (view == LibraryView.TRASH) {
                    TextButton(onClick = { vm.restore(selection); selected = emptyList() }) { Text("Restore") }
                    DeleteButton("Delete forever") { confirmDelete = selection }
                } else {
                    if (view == LibraryView.PROJECTS) TextButton(onClick = { moving = selection }) { Text("Move to folder") }
                    DeleteButton("Delete") { vm.trash(selection); selected = emptyList() }
                }
            }
        }
    }

    // ---- Sheets and dialogs
    sheetFor?.let { id -> all.firstOrNull { it.id == id } }?.let { item ->
        ProjectSheet(
            item, now, zone,
            onDismiss = { sheetFor = null },
            onAction = { action ->
                sheetFor = null
                when (action) {
                    SheetAction.MOVE -> moving = listOf(item.id)
                    SheetAction.EXPORT -> { pendingId = item.id; exportArchive.launch("${item.name}.itedit.zip") }
                    SheetAction.RENAME -> renaming = item.id
                    SheetAction.TEMPLATE -> vm.duplicate(item.id, asTemplate = true)
                    SheetAction.USE_TEMPLATE -> vm.duplicate(item.id, open = true)
                    SheetAction.DUPLICATE -> vm.duplicate(item.id, asTemplate = item.isTemplate)
                    SheetAction.COVER -> {
                        pendingId = item.id
                        pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    SheetAction.AUTO_COVER -> vm.setCover(item.id, null)
                    SheetAction.TRASH -> vm.trash(listOf(item.id))
                    SheetAction.RESTORE -> vm.restore(listOf(item.id))
                    SheetAction.DELETE -> confirmDelete = listOf(item.id)
                }
            },
        )
    }
    renaming?.let { id -> all.firstOrNull { it.id == id } }?.let { item ->
        RenameDialog(item.name, onDismiss = { renaming = null }) { vm.rename(item.id, it); renaming = null }
    }
    moving?.let { ids ->
        val current = all.filter { it.id in ids }.map { it.folder }.distinct().singleOrNull()
        MoveDialog(folders, current, onDismiss = { moving = null }) { target ->
            vm.moveToFolder(ids, target)
            moving = null
            selected = emptyList()
        }
    }
    confirmDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(if (ids.size == 1) "Delete this project forever?" else "Delete ${ids.size} projects forever?") },
            text = {
                Text(
                    "This deletes the .itedit folder with its project file and any media copied into it. " +
                        "Your original videos and photos stay where they are. This can't be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.deleteForever(ids); confirmDelete = null; selected = emptyList() }) {
                    Text("Delete forever", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun ProjectCard(
    cover: @Composable (Modifier) -> Unit,
    item: LibraryItem,
    grid: Boolean,
    now: Long,
    zone: ZoneId,
    isSelected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val date = ProjectLibrary.dateLabel(item.editedAtMs, now, zone, locale)
    val shape = RoundedCornerShape(12.dp)
    val click = Modifier.clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick)
    val nameStyle = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content)
    if (grid) {
        Column(click) {
            Box {
                cover(Modifier.fillMaxWidth().aspectRatio(1f))
                SelectMark(selecting, isSelected, Modifier.align(Alignment.TopStart).padding(6.dp))
                if (!selecting) MoreButton(onMore, Modifier.align(Alignment.TopEnd))
            }
            Text(item.name, style = nameStyle, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            MetaLine(date, item)
        }
    } else {
        Row(click.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box {
                cover(Modifier.size(width = 112.dp, height = 84.dp))
                SelectMark(selecting, isSelected, Modifier.align(Alignment.TopStart).padding(4.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.name, style = nameStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                MetaLine(date, item)
            }
            if (!selecting) IconButton(onClick = onMore) { Icon(HomeIcons.More, "Options for ${item.name}") }
        }
    }
}

@Composable
private fun MetaLine(date: String, item: LibraryItem) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("  ·  ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(HomeIcons.Folder, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            " " + folderLabel(item.folder), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Cover(vm: EditorViewModel, item: LibraryItem, modifier: Modifier) {
    val version by vm.coverVersion.collectAsState()
    val picture by produceState<ImageBitmap?>(null, item.id, item.editedAtMs, version) { value = vm.cover(item) }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(
                TrackIcons.Movie, null, Modifier.align(Alignment.Center).size(32.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        if (item.durationUs > 0) {
            Text(
                ProjectLibrary.durationBadge(item.durationUs),
                style = MaterialTheme.typography.labelSmall, color = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SelectMark(selecting: Boolean, isSelected: Boolean, modifier: Modifier) {
    if (!selecting) return
    Surface(
        shape = CircleShape, modifier = modifier.size(24.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f),
        border = androidx.compose.foundation.BorderStroke(2.dp, Color.White),
    ) {
        if (isSelected) Icon(HomeIcons.Check, "Selected", Modifier.padding(3.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun MoreButton(onClick: () -> Unit, modifier: Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(HomeIcons.More, "Options", Modifier.size(20.dp), tint = Color.White)
        }
    }
}

@Composable
private fun EmptyLibrary(view: LibraryView, searched: Boolean, modifier: Modifier) {
    Text(
        when {
            searched -> "No projects match that search."
            view == LibraryView.TEMPLATES -> "No templates yet. Open ⋯ on a project and choose Save as template."
            view == LibraryView.TRASH -> "Nothing was deleted recently."
            else -> "No projects yet. Tap + to start, or import an .itedit archive from ⋮."
        },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(32.dp),
    )
}

@Composable
private fun SortMenu(sort: LibrarySort, onSort: (LibrarySort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(HomeIcons.Sort, "Sort") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LibrarySort.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(sortLabel(s)) },
                    leadingIcon = { if (s == sort) Icon(HomeIcons.Check, null) else Spacer(Modifier.size(24.dp)) },
                    onClick = { onSort(s); open = false },
                )
            }
        }
    }
}

@Composable
private fun OverflowMenu(
    onOpenFolder: () -> Unit,
    onImport: () -> Unit,
    onFonts: () -> Unit,
    onBackup: () -> Unit,
    onChangeFolder: () -> Unit,
    onSelect: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(HomeIcons.MoreVert, "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                "Select projects" to onSelect,
                "Open .itedit folder" to onOpenFolder,
                "Import archive (.itedit.zip)" to onImport,
                "Back up to Google Drive" to onBackup,
                "Fonts" to onFonts,
                "Change where new projects are saved" to onChangeFolder,
            ).forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
            }
        }
    }
}

private enum class SheetAction { MOVE, EXPORT, RENAME, TEMPLATE, USE_TEMPLATE, DUPLICATE, COVER, AUTO_COVER, TRASH, RESTORE, DELETE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectSheet(item: LibraryItem, now: Long, zone: ZoneId, onDismiss: () -> Unit, onAction: (SheetAction) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(
                item.name, style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Content),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Edited ${ProjectLibrary.dateLabel(item.editedAtMs, now, zone, locale)} · " +
                    "${ProjectLibrary.durationBadge(item.durationUs)} · ${folderLabel(item.folder)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            @Composable
            fun row(icon: ImageVector, label: String, action: SheetAction, hint: String? = null, danger: Boolean = false) {
                val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onAction(action) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = tint)
                    Column(Modifier.padding(start = 20.dp)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
                        hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            when {
                item.trashedAtMs != null -> {
                    row(HomeIcons.Restore, "Restore", SheetAction.RESTORE)
                    row(HomeIcons.Close, "Delete forever", SheetAction.DELETE, danger = true)
                }
                else -> {
                    if (item.isTemplate) row(TrackIcons.Add, "New project from template", SheetAction.USE_TEMPLATE)
                    else row(HomeIcons.Folder, "Move to folder", SheetAction.MOVE)
                    row(
                        HomeIcons.Share, "Share / export project", SheetAction.EXPORT,
                        hint = "An .itedit.zip with all media. Save it to Drive, a card or any app. Always free.",
                    )
                    row(HomeIcons.Edit, "Rename", SheetAction.RENAME)
                    if (!item.isTemplate) row(HomeIcons.Template, "Save as template", SheetAction.TEMPLATE)
                    row(HomeIcons.Copy, "Duplicate", SheetAction.DUPLICATE)
                    row(HomeIcons.Image, "Change cover", SheetAction.COVER, hint = "Pick a photo")
                    row(HomeIcons.Restore, "Automatic cover", SheetAction.AUTO_COVER, hint = "A frame from the first clip")
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    row(HomeIcons.Close, "Delete", SheetAction.TRASH, danger = true)
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                name, { name = it }, singleLine = true,
                textStyle = TextStyle(textDirection = TextDirection.Content),
            )
        },
        confirmButton = { TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank()) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MoveDialog(folders: List<String>, current: String?, onDismiss: () -> Unit, onMove: (String) -> Unit) {
    var choice by rememberSaveable { mutableStateOf(current ?: ProjectLibrary.DEFAULT_FOLDER) }
    var newFolder by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column {
                (listOf(ProjectLibrary.DEFAULT_FOLDER) + folders).forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clickable { choice = f; newFolder = "" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = newFolder.isBlank() && choice == f, onClick = { choice = f; newFolder = "" })
                        Text(folderLabel(f), style = TextStyle(textDirection = TextDirection.Content))
                    }
                }
                OutlinedTextField(
                    newFolder, { newFolder = it }, singleLine = true,
                    label = { Text("New folder") }, modifier = Modifier.padding(top = 8.dp),
                    textStyle = TextStyle(textDirection = TextDirection.Content),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onMove(newFolder.trim().ifEmpty { choice }) }) { Text("Move") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun folderLabel(folder: String) = folder.ifEmpty { "Default" }

private fun sectionLabel(section: LibrarySection) = when (section) {
    LibrarySection.TODAY -> "Today"
    LibrarySection.PAST_30_DAYS -> "Past 30 days"
    LibrarySection.OLDER -> "Older"
}

internal fun sortLabel(sort: LibrarySort) = when (sort) {
    LibrarySort.EDITED -> "Last edited"
    LibrarySort.CREATED -> "Date created"
    LibrarySort.NAME -> "Name"
    LibrarySort.DURATION -> "Length"
}

/** Material icons (Apache 2.0 path data), built in code like [TrackIcons] to avoid the whole icon library. */
internal object HomeIcons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

    val Add = TrackIcons.Add
    val Bell = icon("notifications", "M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.89,2 2,2zM18,16v-5c0,-3.07 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.63,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2z")
    val Play = icon("play", "M8,5v14l11,-7z")
    val Settings = icon("settings", "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z")
    val More = icon("more_horiz", "M6,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z")
    val MoreVert = icon("more_vert", "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z")
    val Search = icon("search", "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z")
    val Folder = icon("folder", "M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z")
    val Share = icon("share", "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.61 1.31,2.92 2.92,2.92 1.61,0 2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z")
    val Edit = icon("edit", "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z")
    val Copy = icon("content_copy", "M16,1H4c-1.1,0 -2,0.9 -2,2v14h2V3h12V1zM19,5H8c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
    val GridView = icon("grid_view", "M3,3v8h8V3H3zM9,9H5V5h4V9zM3,13v8h8v-8H3zM9,19H5v-4h4V19zM13,3v8h8V3H13zM19,9h-4V5h4V9zM13,13v8h8v-8H13zM19,19h-4v-4h4V19z")
    val ListView = icon("view_list", "M3,13h2v-2H3v2zM3,17h2v-2H3v2zM3,9h2V7H3v2zM7,13h14v-2H7v2zM7,17h14v-2H7v2zM7,7v2h14V7H7z")
    val Sort = icon("sort", "M3,18h6v-2H3v2zM3,6v2h18V6H3zM3,13h12v-2H3v2z")
    val Restore = icon("restore", "M13,3c-4.97,0 -9,4.03 -9,9H1l3.89,3.89 0.07,0.14L9,12H6c0,-3.87 3.13,-7 7,-7s7,3.13 7,7 -3.13,7 -7,7c-1.93,0 -3.68,-0.79 -4.94,-2.06l-1.42,1.42C8.27,19.99 10.51,21 13,21c4.97,0 9,-4.03 9,-9s-4.03,-9 -9,-9z")
    val Close = icon("close", "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z")
    val Check = icon("check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
    val Image = icon("image", "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z")
    val Template = icon("dashboard", "M3,13h8V3H3v10zM3,21h8v-6H3v6zM13,21h8V11h-8v10zM13,3v6h8V3h-8z")
}

private const val HOME_BACKUP_DELAY_MS = 30_000L
