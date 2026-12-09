package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.FontEntry
import dev.itedit.core.storage.FontLibrary

/**
 * Font picker over the user's assets folder: every row previews in its own font, pull down to rescan
 * after dropping new files into `fonts/` (P1-07).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FontPickerSheet(vm: EditorViewModel, state: EditorUiState, onDismiss: () -> Unit) {
    val fonts by vm.fonts.fonts.collectAsState()
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setAssetsFolder(uri)
    }
    LaunchedEffect(Unit) { vm.refreshFonts() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Fonts", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { chooseFolder.launch(vm.fonts.assetsFolder) }) {
                Text(if (vm.fonts.assetsFolder == null) "Choose assets folder" else "Change folder")
            }
        }
        PullToRefreshBox(
            isRefreshing = state.fontsRefreshing,
            onRefresh = vm::refreshFonts,
            modifier = Modifier.fillMaxWidth().height(420.dp),
        ) {
            LazyColumn(Modifier.fillMaxWidth()) {
                if (fonts.isEmpty() && !state.fontsRefreshing) {
                    item {
                        Text(
                            if (vm.fonts.assetsFolder == null) {
                                "Pick a folder (for example \"ITEdit Assets\") with a fonts/ folder of .ttf or .otf files."
                            } else {
                                "No .ttf or .otf files in fonts/. Add some, then pull down to refresh."
                            },
                            Modifier.padding(16.dp),
                        )
                    }
                }
                items(fonts, key = { it.key }) { font ->
                    FontRow(vm.fonts, font, selected = font.key == state.fontKey) { vm.pickFont(font.key) }
                }
            }
        }
    }
}

@Composable
private fun FontRow(library: FontLibrary, font: FontEntry, selected: Boolean, onClick: () -> Unit) {
    val family by produceState<FontFamily?>(null, font.key) {
        value = library.typeface(font.key)?.let { FontFamily(it) }
    }
    val highlight = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Column(
        Modifier.fillMaxWidth().background(highlight).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "${font.family} ${font.style}",
            fontFamily = family,
            fontSize = 22.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (family == null) "${font.fileName} · loading or unreadable" else font.fileName,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
