package dev.itedit.feature.editor

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.itedit.core.media.GalleryAccess
import dev.itedit.core.media.GalleryItem
import dev.itedit.core.media.MediaStoreGallery
import dev.itedit.core.project.PickerSelection
import dev.itedit.core.project.PickerTab
import dev.itedit.core.project.formatBadgeDuration
import dev.itedit.core.storage.FileShelf
import dev.itedit.core.storage.ShelfFile

private const val GOOGLE_PHOTOS = "com.google.android.apps.photos"
private const val THUMB_PX = 256

/**
 * Full-screen media picker in the style of CapCut / VN: Videos, Images, Audio and Files tabs over the phone's
 * own library, numbered multi-select across tabs, plus shortcuts to Google Photos, any other app that shares
 * files, and the system file browser. [onPicked] receives the chosen items in tap order.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPicker(
    title: String,
    onDismiss: () -> Unit,
    onPicked: (List<Uri>) -> Unit,
    onSkip: (() -> Unit)? = null,
    onLink: (() -> Unit)? = null,
    onGoogleAi: (() -> Unit)? = null,
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val gallery = remember { MediaStoreGallery(context) }
    val shelf = remember { FileShelf(context) }
    var tab by remember { mutableStateOf(PickerTab.VIDEOS) }
    var selection by remember { mutableStateOf(PickerSelection()) }
    val uris = remember { mutableStateMapOf<String, Uri>() }
    // Bumped when returning to the app or after a permission answer, so lists and access state reload.
    var reload by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }

    val requestAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload++ }
    val fromApp = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked = urisOf(result.data)
            if (picked.isNotEmpty()) onPicked(picked)
        }
    }
    val browseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) onPicked(it)
    }
    val chooseFilesFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let { shelf.setFolder(it); reload++ }
    }
    val hasGooglePhotos = remember {
        runCatching { context.packageManager.getPackageInfo(GOOGLE_PHOTOS, 0) }.isSuccess
    }

    fun toggle(key: String, uri: Uri) {
        uris[key] = uri
        selection = selection.toggle(key)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Close") }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (onSkip != null) TextButton(onClick = onSkip) { Text("Empty project") }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasGooglePhotos && tab != PickerTab.FILES) {
                    OutlinedButton(onClick = { fromApp.launch(getContent(tab).setPackage(GOOGLE_PHOTOS)) }) {
                        Text("Google Photos")
                    }
                }
                OutlinedButton(onClick = {
                    fromApp.launch(Intent.createChooser(getContent(tab), "Pick ${tab.label.lowercase()} from"))
                }) { Text("Other apps") }
                OutlinedButton(onClick = { browseFiles.launch(tab.mimeTypes.toTypedArray()) }) { Text("Browse files") }
                if (onLink != null) OutlinedButton(onClick = onLink) { Text("From link") }
                if (onGoogleAi != null) OutlinedButton(onClick = onGoogleAi) { Text("Google AI") }
            }
            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                PickerTab.entries.forEach { t ->
                    Tab(selected = t == tab, onClick = { tab = t }, text = { Text(t.label) })
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab == PickerTab.FILES) {
                    FilesTab(shelf, reload, selection, onChooseFolder = { chooseFilesFolder.launch(null) }) { f ->
                        toggle(f.uri.toString(), f.uri)
                    }
                } else {
                    val access = remember(tab, reload) { gallery.access(tab) }
                    if (access == GalleryAccess.NONE) {
                        AccessPrompt(
                            tab = tab,
                            onAllow = { requestAccess.launch(MediaStoreGallery.permissionsFor(tab)) },
                            onSettings = {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
                                )
                            },
                        )
                    } else {
                        val items by produceState(emptyList<GalleryItem>(), tab, reload) { value = gallery.load(tab) }
                        Column {
                            if (access == GalleryAccess.PARTIAL) {
                                PartialBanner { requestAccess.launch(MediaStoreGallery.permissionsFor(tab)) }
                            }
                            when {
                                items.isEmpty() -> Hint("Nothing here yet. Try Google Photos, Other apps or Browse files above.")
                                tab == PickerTab.AUDIO -> AudioList(gallery, items, selection) { toggle(it.key, it.uri) }
                                else -> MediaGrid(gallery, items, selection) { toggle(it.key, it.uri) }
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (selection.size == 0) "Tap items to select them" else "${selection.size} selected",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (selection.size > 0) TextButton(onClick = { selection = selection.clear() }) { Text("Clear") }
                Button(
                    enabled = selection.size > 0,
                    onClick = { onPicked(selection.keys.mapNotNull { uris[it] }) },
                ) { Text("Add") }
            }
        }
    }
}

/** ACTION_GET_CONTENT for a tab: lets Google Photos, Drive, file managers etc. return one or more items. */
private fun getContent(tab: PickerTab): Intent = Intent(Intent.ACTION_GET_CONTENT).apply {
    addCategory(Intent.CATEGORY_OPENABLE)
    type = tab.mimeTypes.singleOrNull() ?: "*/*"
    if (tab.mimeTypes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, tab.mimeTypes.toTypedArray())
    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
}

private fun urisOf(data: Intent?): List<Uri> {
    data ?: return emptyList()
    val clip = data.clipData
    if (clip != null && clip.itemCount > 0) return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    return listOfNotNull(data.data)
}

@Composable
private fun MediaGrid(
    gallery: MediaStoreGallery,
    items: List<GalleryItem>,
    selection: PickerSelection,
    onToggle: (GalleryItem) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        modifier = Modifier.fillMaxSize().padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(items, key = { it.key }) { item ->
            val number = selection.numberOf(item.key)
            Box(
                Modifier.aspectRatio(1f).background(Color(0xFF222222)).clickable { onToggle(item) }
                    .then(if (number > 0) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier),
            ) {
                Thumbnail(gallery, item, Modifier.fillMaxSize())
                if (item.durationUs > 0) {
                    Text(
                        formatBadgeDuration(item.durationUs),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                    )
                }
                SelectionBadge(number, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
    }
}

@Composable
private fun AudioList(
    gallery: MediaStoreGallery,
    items: List<GalleryItem>,
    selection: PickerSelection,
    onToggle: (GalleryItem) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(items, key = { it.key }) { item ->
            val number = selection.numberOf(item.key)
            Row(
                Modifier.fillMaxWidth().clickable { onToggle(item) }
                    .background(if (number > 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF333333))) {
                    Thumbnail(gallery, item, Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(item.artist, item.folder.ifEmpty { null }, formatBadgeDuration(item.durationUs))
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SelectionBadge(number)
            }
        }
    }
}

@Composable
private fun FilesTab(
    shelf: FileShelf,
    reload: Int,
    selection: PickerSelection,
    onChooseFolder: () -> Unit,
    onToggle: (ShelfFile) -> Unit,
) {
    val folder = remember(reload) { shelf.folder }
    val files by produceState(emptyList<ShelfFile>(), folder, reload) { value = shelf.list() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (folder == null) "Subtitles (SRT, VTT, ASS, SSA, SBV) and fonts" else "From ${folder.lastPathSegment?.substringAfter(':')?.ifEmpty { "storage" }}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = onChooseFolder) { Text(if (folder == null) "Choose folder" else "Change") }
        }
        when {
            folder == null -> Hint(
                "Android only lets apps list photos, videos and music. Choose a folder once (for example Download) " +
                    "and ITEdit lists the subtitle and font files in it here. Or use Browse files above.",
            )
            files.isEmpty() -> Hint("No subtitle or font files in this folder yet.")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(files, key = { it.uri.toString() }) { f ->
                    val number = selection.numberOf(f.uri.toString())
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggle(f) }
                            .background(if (number > 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            f.name.substringAfterLast('.', "").uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.width(48.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (f.folder.isNotEmpty()) Text(f.folder, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                        SelectionBadge(number)
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(gallery: MediaStoreGallery, item: GalleryItem, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, item.key) { value = gallery.thumbnail(item, THUMB_PX) }
    bitmap?.let {
        Image(it.asImageBitmap(), contentDescription = item.name, contentScale = ContentScale.Crop, modifier = modifier)
    }
}

@Composable
private fun SelectionBadge(number: Int, modifier: Modifier = Modifier) {
    val selected = number > 0
    Box(
        modifier.size(24.dp).clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color(0x66000000))
            .border(2.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Text("$number", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun AccessPrompt(tab: PickerTab, onAllow: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Allow ITEdit to show your ${tab.label.lowercase()}", style = MaterialTheme.typography.titleMedium)
        Text(
            "Your files stay on your phone. ITEdit only reads them to edit; nothing is uploaded.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = onAllow) { Text("Allow access") }
        TextButton(onClick = onSettings) { Text("Open app settings") }
        Spacer(Modifier.size(8.dp))
        Text(
            "You can also pick single items with Google Photos, Other apps or Browse files above, without giving access.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PartialBanner(onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "You gave access to some photos and videos only.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onChange) { Text("Manage") }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp))
}
