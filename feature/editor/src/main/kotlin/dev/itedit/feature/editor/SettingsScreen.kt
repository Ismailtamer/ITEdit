package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.LibrarySort

/** Settings tab on Home: personalization, AI engines, data and about. Everything here is free and stored on the phone. */
@Composable
internal fun SettingsScreen(vm: EditorViewModel) {
    val context = LocalContext.current
    var showFonts by rememberSaveable { mutableStateOf(false) }
    var showBackup by rememberSaveable { mutableStateOf(false) }
    var showOnline by rememberSaveable { mutableStateOf(false) }
    var showBrand by rememberSaveable { mutableStateOf(false) }
    var showAi by rememberSaveable { mutableStateOf(false) }
    var showTrends by rememberSaveable { mutableStateOf(false) }
    var showAddOns by rememberSaveable { mutableStateOf(false) }
    var grid by remember { mutableStateOf(vm.homeGrid) }
    var sort by remember { mutableStateOf(vm.homeSort) }
    val accent = Personalization.selected(context)
    val mode = Personalization.mode(context)
    val changeFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::setProjectsFolder) }
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }

    if (showFonts) FontLibrarySheet(vm, onDismiss = { showFonts = false })
    if (showBackup) BackupSheet(vm, onDismiss = { showBackup = false })
    if (showOnline) OnlineTemplatesSheet(vm, onDismiss = { showOnline = false })
    if (showBrand) BrandSheet(vm, onAdded = {}, onDismiss = { showBrand = false }, placing = false)
    if (showAi) AiConfigSheet(vm.captionAi, onDismiss = { showAi = false })
    if (showAddOns) AddOnsSheet(onDismiss = { showAddOns = false })
    if (showTrends) TrendsSheet(vm.captionAi.settings, onAdopted = {}, onDismiss = { showTrends = false })

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))

        SectionTitle("Personalization")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("System", "Dark", "Light").forEachIndexed { m, label ->
                        FilterChip(mode == m, { Personalization.setMode(context, m) }, label = { Text(label) })
                    }
                }
                HorizontalDivider()
                Text("Accent colour", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Personalization.accents.forEachIndexed { i, (name, color) ->
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(36.dp).clip(CircleShape).background(color)
                                .then(if (i == accent) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                .clickable(onClickLabel = name) { Personalization.select(context, i) },
                        )
                    }
                }
                HorizontalDivider()
                Text("Projects on Home", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(grid, { grid = true; vm.homeGrid = true }, label = { Text("Grid") })
                    FilterChip(!grid, { grid = false; vm.homeGrid = false }, label = { Text("List") })
                }
                Text("Sort by", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibrarySort.entries.forEach { s -> FilterChip(sort == s, { sort = s; vm.homeSort = s }, label = { Text(sortLabel(s)) }) }
                }
            }
        }

        SectionTitle("Branding")
        Card(Modifier.fillMaxWidth()) {
            SettingRow("Logos and brand colours", "Upload a logo or type one, pick colours by wheel, #hex or RGB. Also under Elements in the editor.") { showBrand = true }
        }

        SectionTitle("AI")
        Card(Modifier.fillMaxWidth()) {
            Column {
                SettingRow("AI engines and keys", "Gemini, Groq, OpenRouter, Ollama, your own engines. Keys stay on this phone.") { showAi = true }
                HorizontalDivider()
                SettingRow("Update trending styles and effects", "Fetch the latest caption styles and effects") { showTrends = true }
            }
        }

        SectionTitle("Add-ons and connectors")
        Card(Modifier.fillMaxWidth()) {
            SettingRow("Add-ons and connectors", "Voice engines, link downloaders and sound libraries: set them up once, use them in any project") { showAddOns = true }
        }

        SectionTitle("Library and data")
        Card(Modifier.fillMaxWidth()) {
            Column {
                SettingRow("Back up to Google Drive", "One backup file Drive keeps versions of") { showBackup = true }
                HorizontalDivider()
                SettingRow("Fonts", "Google Fonts, Arabic fonts, your own") { showFonts = true }
                HorizontalDivider()
                SettingRow("Open-source templates", "Browse and download project templates") { showOnline = true }
                HorizontalDivider()
                SettingRow("Where new projects are saved", "Pick a folder") { changeFolder.launch(null) }
            }
        }

        SectionTitle("About")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("ITEdit $version", style = MaterialTheme.typography.titleSmall)
                Text(
                    "No watermark, no paywall, no ads, no analytics. Editing works offline.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** AI engines and instructions without a project open (the same screens as the editor's AI sheet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiConfigSheet(ai: CaptionAiController, onDismiss: () -> Unit) {
    val saved by ai.settings.saved.collectAsStateWithLifecycle(initialValue = emptyList())
    val added by ai.settings.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("AI settings", style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Engines", "Instructions").forEachIndexed { i, label ->
                    SegmentedButton(tab == i, { tab = i }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            if (tab == 0) EnginesTab(ai, saved, added) else {
                Text("Rules and a glossary sent with every caption and translation job.", style = MaterialTheme.typography.bodySmall)
                InstructionsCard(ai.settings)
            }
        }
    }
}
