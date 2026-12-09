package dev.itedit.feature.editor

import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import dev.itedit.core.project.TitleBlock
import dev.itedit.core.project.TitleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.TitleRenderer
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.TitleAlign
import dev.itedit.core.project.TitleAnim
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.project.Titles
import dev.itedit.core.storage.FontLibrary
import dev.itedit.core.timeline.Clip

/** Draws the titles over the preview with the same renderer as export (P2-09). */
@Composable
internal fun TitlePreview(doc: ProjectDocument, playheadUs: Long, fonts: FontLibrary, modifier: Modifier = Modifier) {
    val layers = remember(doc) { Titles.layers(doc) }
    if (layers.none { it.isActive(playheadUs) }) return
    val keys = layers.mapNotNull { it.style.fontKey }.toSet()
    val faces by produceState(emptyMap<String, Typeface>(), keys) {
        value = keys.mapNotNull { k -> fonts.typeface(k)?.let { k to it } }.toMap()
    }
    Canvas(modifier) {
        drawIntoCanvas { c ->
            TitleRenderer.draw(c.nativeCanvas, size.width.toInt(), size.height.toInt(), layers, playheadUs) { k -> k?.let(faces::get) }
        }
    }
}

/**
 * Text panel (P2-09): text, ready-made looks, font, size, colors, box, alignment and in/out animations.
 * Position, scale and rotation: drag/pinch on the preview or the Adjust panel (keyframes work there).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitleSheet(vm: EditorViewModel, doc: ProjectDocument, clip: Clip, onDismiss: () -> Unit) {
    val style = Titles.style(doc, clip)
    val set = { s: TitleStyle -> vm.setTitle(clip.id, s) }
    var text by remember(clip.id) { mutableStateOf(style.text) }
    val fonts by vm.fonts.fonts.collectAsState()

    ModalBottomSheet(onDismissRequest = { if (text != style.text) set(style.copy(text = text)); onDismiss() }) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Text", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Title text") },
            )
            if (text != style.text) {
                FilterChip(selected = false, onClick = { set(style.copy(text = text)) }, label = { Text("Apply text") })
            }
            Label("Looks")
            Chips {
                for ((name, preset) in TitleStyle.PRESETS) {
                    FilterChip(
                        selected = false,
                        onClick = { set(preset.copy(text = text, fontKey = style.fontKey)) },
                        label = { Text(name) },
                    )
                }
            }
            Label("Font")
            Chips {
                FilterChip(selected = style.fontKey == null, onClick = { set(style.copy(fontKey = null)) }, label = { Text("Default") })
                for (f in fonts) {
                    FilterChip(selected = style.fontKey == f.key, onClick = { set(style.copy(fontKey = f.key)) }, label = { Text(f.family) })
                }
            }
            Label("Size")
            Chips {
                for ((i, s) in TitleStyle.SIZES.withIndex()) {
                    FilterChip(selected = style.sizeFraction == s, onClick = { set(style.copy(sizeFraction = s)) }, label = { Text(listOf("S", "M", "L", "XL")[i]) })
                }
            }
            Label("Color")
            Swatches(TitleStyle.COLORS, style.color) { c -> c?.let { set(style.copy(color = it)) } }
            Label("Background")
            Swatches(TitleStyle.BOXES, style.boxColor) { set(style.copy(boxColor = it)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Outline", Modifier.weight(1f))
                Switch(checked = style.outlineFraction > 0f, onCheckedChange = { set(style.copy(outlineFraction = if (it) 0.005f else 0f)) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Shadow", Modifier.weight(1f))
                Switch(checked = style.shadow, onCheckedChange = { set(style.copy(shadow = it)) })
            }
            Label("Align")
            Chips {
                for (a in TitleAlign.entries) {
                    FilterChip(selected = style.align == a, onClick = { set(style.copy(align = a)) }, label = { Text(a.name.lowercase()) })
                }
            }
            Label("Animation in")
            Chips {
                for (a in TitleAnim.entries) FilterChip(selected = style.animIn == a, onClick = { set(style.copy(animIn = a)) }, label = { Text(a.label) })
            }
            Label("Animation out")
            Chips {
                for (a in TitleAnim.entries) FilterChip(selected = style.animOut == a, onClick = { set(style.copy(animOut = a)) }, label = { Text(a.label) })
            }
            TitleLayers(style, clip.id, set)
            TitleStylePresets(vm, style, clip.id)
        }
    }
}

/** Extra text, emoji and shape layers inside the title (P2-20). */
@Composable
private fun TitleLayers(style: TitleStyle, clipId: String, set: (TitleStyle) -> Unit) {
    fun update(i: Int, b: TitleBlock) = set(style.copy(blocks = style.blocks.toMutableList().also { it[i] = b }))
    Label("Layers")
    Chips {
        FilterChip(selected = false, onClick = { set(style.copy(blocks = style.blocks + TitleBlock(text = "Text"))) }, label = { Text("+ Text") })
        FilterChip(selected = false, onClick = { set(style.copy(blocks = style.blocks + TitleBlock(text = "★"))) }, label = { Text("+ Emoji/icon") })
        for (shape in TitleShape.entries.drop(1)) {
            FilterChip(
                selected = false,
                onClick = { set(style.copy(blocks = style.blocks + TitleBlock(shape = shape, color = 0x99000000.toInt(), sizeFraction = 0.1f, offsetY = 0f))) },
                label = { Text("+ ${shape.label}") },
            )
        }
    }
    style.blocks.forEachIndexed { i, b ->
        Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant).padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. ${if (b.shape == TitleShape.NONE) "Text" else b.shape.label}", Modifier.weight(1f))
                TextButton(onClick = { set(style.copy(blocks = style.blocks.filterIndexed { j, _ -> j != i })) }) { Text("✕") }
            }
            if (b.shape == TitleShape.NONE) {
                var t by remember(clipId, i, b.text) { mutableStateOf(b.text) }
                OutlinedTextField(
                    value = t,
                    onValueChange = { t = it },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = { if (t != b.text) TextButton(onClick = { update(i, b.copy(text = t)) }) { Text("OK") } },
                )
            }
            Swatches(TitleStyle.COLORS + listOf(0x99000000.toInt()), b.color) { c -> c?.let { update(i, b.copy(color = it)) } }
            BlockSlider("Size", b.sizeFraction, 0.01f..0.4f, "$clipId$i") { update(i, b.copy(sizeFraction = it)) }
            BlockSlider("Left/right", b.offsetX, -0.5f..0.5f, "$clipId$i") { update(i, b.copy(offsetX = it)) }
            BlockSlider("Up/down", b.offsetY, -0.5f..0.5f, "$clipId$i") { update(i, b.copy(offsetY = it)) }
        }
    }
}

@Composable
private fun BlockSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(80.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value = drag, onValueChange = { drag = it }, onValueChangeFinished = { onCommit(drag) }, valueRange = range, modifier = Modifier.weight(1f))
    }
}

/** Save this title's look and reuse it on other titles (P2-20); the words stay. */
@Composable
private fun TitleStylePresets(vm: EditorViewModel, style: TitleStyle, clipId: String) {
    LaunchedEffect(Unit) { vm.loadPresets() }
    val presets by vm.presets.collectAsState()
    var name by remember { mutableStateOf("") }
    Label("My title styles")
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Style name") }, singleLine = true, modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.saveTitlePreset(style, name); name = "" }) { Text("Save") }
    }
    Chips {
        for (p in presets.filter { it.title != null }) {
            FilterChip(selected = false, onClick = { vm.applyTitlePreset(clipId, p) }, label = { Text(p.name) })
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

@Composable
private fun Chips(content: @Composable () -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Swatches(colors: List<Int?>, selected: Int?, onPick: (Int?) -> Unit) = Chips {
    for (c in colors) {
        Box(
            Modifier.size(32.dp)
                .border(if (c == selected) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                .padding(3.dp)
                .background(c?.let { Color(it) } ?: Color.Transparent, CircleShape)
                .clickable { onPick(c) },
            contentAlignment = Alignment.Center,
        ) { if (c == null) Text("∅") }
    }
}
