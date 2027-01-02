package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.ClipPreset
import dev.itedit.core.project.Presets
import dev.itedit.core.project.ShaderPack
import dev.itedit.core.project.PopularLooks
import dev.itedit.core.project.VideoLooks
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.FxParam
import kotlin.math.roundToInt

/**
 * Effects panel (P2-10, P2-14): tap an effect to add it to the stack (same effect twice is fine). The stack runs
 * top to bottom; each row can move, switch off, change strength or go. Presets save and apply a clip's whole look.
 */
/** The extra controls an effect offers (speed, size, direction, colour), as listed in [EffectKind.params]. */
@Composable
private fun FxAdjustments(vm: EditorViewModel, clipId: String, index: Int, e: ClipEffect, pack: ShaderPack?) {
    Column(Modifier.padding(start = 8.dp)) {
        pack?.params?.forEachIndexed { i, p ->
            val norm = e.args.getOrNull(i) ?: p.defaultNorm
            FxSlider(p.label, norm, 0f..1f, "%.2f".format(p.value(norm))) { v ->
                vm.updateClipEffect(clipId, index, args = List(pack.params.size) { j -> if (j == i) v else e.args.getOrNull(j) ?: pack.params[j].defaultNorm })
            }
        }
        for (p in e.kind.params) when (p) {
            FxParam.SPEED -> FxSlider("Speed", e.speed, 0.25f..3f, "${"%.1f".format(e.speed)}x") { vm.updateClipEffect(clipId, index, speed = it) }
            FxParam.SIZE -> FxSlider("Size", e.size, 0f..1f, "${(e.size * 200).roundToInt()}%") { vm.updateClipEffect(clipId, index, size = it) }
            FxParam.ANGLE -> FxSlider("Direction", e.angle, -180f..180f, "${e.angle.roundToInt()}°") { vm.updateClipEffect(clipId, index, angle = it) }
            FxParam.COLOR -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Colour", Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium)
                Swatches(TitleStyle.PALETTE, e.color.takeIf { it != 0 }, allowNone = true) { c -> vm.updateClipEffect(clipId, index, color = c ?: 0) }
            }
        }
    }
}

@Composable
private fun FxSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onDone: (Float) -> Unit) {
    var drag by remember(value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium)
        Slider(drag, { drag = it }, Modifier.weight(1f), valueRange = range, onValueChangeFinished = { onDone(drag) })
        Text(if (drag == value) shown else "", Modifier.width(48.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EffectsSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Effects", style = MaterialTheme.typography.titleLarge)
            Text("Tap an effect to add it to the stack.", style = MaterialTheme.typography.bodySmall)
            LaunchedEffect(Unit) { vm.shaderPacks.load() }
            val packs by vm.shaderPacks.packs.collectAsState()
            val checking by vm.shaderPacks.checking.collectAsState()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (kind in EffectKind.entries.filter { it != EffectKind.CUSTOM }) {
                    val id = FxThumbnails.effect(kind)
                    FxTile(
                        label = kind.label,
                        selected = clip.effects.any { it.kind == kind && it.enabled },
                        key = Triple(clip.mediaId, clip.sourceStartUs + clip.sourceEndUs, id),
                        onClick = { vm.addClipEffect(clip.id, kind) },
                    ) { vm.fxThumb(clip, id) }
                }
            }
            CommunitySection(vm, clip, packs, checking)
            if (clip.effects.isNotEmpty()) Text("Stack (applied top to bottom)", style = MaterialTheme.typography.titleSmall)
            clip.effects.forEachIndexed { i, e ->
                var drag by remember(clip.id, i, e) { mutableFloatStateOf(e.intensity) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(88.dp)) {
                        Text(if (e.kind == EffectKind.CUSTOM) packs.firstOrNull { it.id == e.pack }?.name ?: "Missing effect" else e.kind.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        Text("${(drag * 100).roundToInt()}", style = MaterialTheme.typography.labelSmall)
                    }
                    Slider(
                        value = drag,
                        onValueChange = { drag = it },
                        onValueChangeFinished = { vm.updateClipEffect(clip.id, i, intensity = drag) },
                        enabled = e.enabled,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = e.enabled, onCheckedChange = { vm.updateClipEffect(clip.id, i, enabled = it) })
                    TextButton(onClick = { vm.moveClipEffect(clip.id, i, i - 1) }, enabled = i > 0) { Text("▲") }
                    TextButton(onClick = { vm.moveClipEffect(clip.id, i, i + 1) }, enabled = i < clip.effects.lastIndex) { Text("▼") }
                    IconButton(onClick = { vm.removeClipEffect(clip.id, i) }) { DeleteMark() }
                }
                if (e.enabled) FxAdjustments(vm, clip.id, i, e, packs.firstOrNull { it.id == e.pack })
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            PopularTemplatesSection(vm, clip)
            PresetSection(vm, clip)
        }
    }
}

/** Effects imported from shader files made by other people: import button, tiles with licence, remove. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommunitySection(vm: EditorViewModel, clip: Clip, packs: List<ShaderPack>, checking: Boolean) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm.shaderPacks::import) }
    Text("Community effects", style = MaterialTheme.typography.titleSmall)
    Text(
        "Import a shader file (ShaderToy style .glsl or .frag). It is tested first; slow or broken ones are refused.",
        style = MaterialTheme.typography.bodySmall,
    )
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !checking) { Text(if (checking) "Checking effect…" else "Import effect file…") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (p in packs) {
            val id = FxThumbnails.pack(p.id)
            FxTile(
                label = p.name,
                selected = clip.effects.any { it.pack == p.id && it.enabled },
                key = Triple(clip.mediaId, clip.sourceStartUs + clip.sourceEndUs, id),
                onClick = { vm.addCommunityEffect(clip.id, p) },
            ) { vm.fxThumb(clip, id) }
        }
    }
    for (p in packs) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.labelLarge)
                Text(
                    "by ${p.author} · ${p.license}" + if (p.commercialOk) "" else " · personal use only",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = { vm.shaderPacks.delete(p.id) }) { DeleteMark() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetSection(vm: EditorViewModel, clip: Clip) {
    LaunchedEffect(Unit) { vm.loadPresets() }
    val presets by vm.presets.collectAsState()
    var name by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf<ClipPreset?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importPreset)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val p = exporting
        if (uri != null && p != null) vm.exportPreset(p, uri)
        exporting = null
    }
    val parts = Presets.partsOf(clip)
    Text("Presets", style = MaterialTheme.typography.titleMedium)
    Text(
        "Save this clip's look (color, effects, mask, green screen, audio, speed, transition) and reuse it.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Preset name") }, singleLine = true, modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.savePreset(clip, name); name = "" }, enabled = parts.isNotEmpty()) { Text("Save") }
    }
    if (parts.isEmpty()) Text("Change the clip's color, effects or other settings first.", style = MaterialTheme.typography.bodySmall)
    for (p in presets.filter { it.title == null && !PopularLooks.isPopular(it.name) }) {
        Column {
            Text(p.name, style = MaterialTheme.typography.labelLarge)
            Text(p.summary, style = MaterialTheme.typography.labelSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { vm.applyPreset(clip.id, p, wholeTrack = false) }) { Text("Apply") }
                TextButton(onClick = { vm.applyPreset(clip.id, p, wholeTrack = true) }) { Text("Apply to track") }
                TextButton(onClick = { exporting = p; exportLauncher.launch(p.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_") + ".itpreset.json") }) { Text("Export") }
                if (!VideoLooks.isBuiltIn(p.name)) DeleteButton { vm.deletePreset(p.name) }
            }
        }
    }
    TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) { Text("Import preset file…") }
}
