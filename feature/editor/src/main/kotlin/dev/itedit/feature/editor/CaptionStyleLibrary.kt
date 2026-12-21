package dev.itedit.feature.editor

import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.CaptionRenderer
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.CaptionPresets
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.project.WordAnimation
import dev.itedit.core.project.WordFx
import kotlin.math.roundToInt

private const val SAMPLE_US = 2_400_000L
private const val LOOP_US = 3_200_000L
private const val SAMPLE_AR = "كل كلمة تنبض مع الصوت"
private const val SAMPLE_EN = "Every word moves with you"

/**
 * Caption style library: a live, looping thumbnail per style, drawn by the same [CaptionRenderer] as the preview and
 * export, in Arabic when the captions are Arabic. Below it, the word effect, words per screen and highlight color
 * can be fine-tuned.
 */
@Composable
internal fun CaptionStyleLibrary(style: SubtitleStyle, captionText: String, typeface: Typeface?, showStyles: Boolean = true, showEffects: Boolean = true, showTuning: Boolean = true, onChange: (SubtitleStyle) -> Unit) {
    var category by rememberSaveable { mutableStateOf(CaptionPresets.Category.WORD_SYNC) }
    val arabic = ArabicText.hasArabic(captionText)
    val sample = remember(arabic) { CaptionWords.sample(if (arabic) SAMPLE_AR else SAMPLE_EN, SAMPLE_US) }
    // One clock for every tile; read inside each tile's Canvas draw block so chips & rows never recompose at 60-120 Hz.
    val clockUs = produceState(0L) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { value = ((it - start) * 1_000L) % LOOP_US }
    }
    val presets = remember(category) { CaptionPresets.ALL.filter { it.category == category } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showStyles) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CaptionPresets.Category.entries.forEach { c ->
                FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c.label) })
            }
        }
        if (showStyles) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(presets, key = { it.id }) { preset ->
                StyleTile(preset, selected = style.presetId == preset.id, sample, { clockUs.value }, typeface) {
                    onChange(CaptionPresets.apply(style, preset))
                }
            }
        }
        if (showEffects) {
        Text("Word effect", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WordFx.entries.forEach { fx ->
                FilterChip(selected = style.wordFx == fx, onClick = { onChange(style.copy(wordFx = fx, presetId = null)) }, label = { Text(fx.label) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Words on screen", style = MaterialTheme.typography.labelLarge)
            listOf(0, 1, 2, 3, 4).forEach { n ->
                FilterChip(
                    selected = style.wordsOnScreen == n,
                    onClick = { onChange(style.copy(wordsOnScreen = n, presetId = null)) },
                    label = { Text(if (n == 0) "All" else "$n") },
                )
            }
        }
        }
        if (showTuning && style.wordFx != WordFx.NONE) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Spoken word", style = MaterialTheme.typography.labelLarge)
            HIGHLIGHTS.forEach { c ->
                Box(
                    Modifier.size(28.dp).background(Color(c), CircleShape)
                        .border(if (style.highlightColor == c) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                        .clickable { onChange(style.copy(highlightColor = c, presetId = null)) },
                )
            }
            PickerSwatch(style.highlightColor, 28) { onChange(style.copy(highlightColor = it, presetId = null)) }
        }
        if (style.wordFx == WordFx.GLOW || style.wordFx == WordFx.FLICKER) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Glow", style = MaterialTheme.typography.labelLarge)
            HIGHLIGHTS.forEach { c ->
                Box(
                    Modifier.size(28.dp).background(Color(c), CircleShape)
                        .border(if (style.glowColor == c) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                        .clickable { onChange(style.copy(glowColor = c, presetId = null)) },
                )
            }
            PickerSwatch(style.glowColor, 28) { onChange(style.copy(glowColor = it, presetId = null)) }
        }
        if (style.wordFx != WordFx.NONE) {
            AdjustSlider("Speed", style.fxSpeed, 0.25f..3f, "${"%.1f".format(style.fxSpeed)}x") { onChange(style.copy(fxSpeed = it, presetId = null)) }
            AdjustSlider("Strength", style.fxStrength, 0f..2f, "${(style.fxStrength * 100).roundToInt()}%") { onChange(style.copy(fxStrength = it, presetId = null)) }
        }
        if (style.wordFx.directional) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Comes from", style = MaterialTheme.typography.labelLarge)
            listOf(0 to "Auto", WordAnimation.DIR_UP to "Above", WordAnimation.DIR_DOWN to "Below", WordAnimation.DIR_LEFT to "Left", WordAnimation.DIR_RIGHT to "Right").forEach { (d, label) ->
                FilterChip(selected = style.fxDirection == d, onClick = { onChange(style.copy(fxDirection = d, presetId = null)) }, label = { Text(label) })
            }
        }
        }
    }
}

@Composable
private fun AdjustSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onDone: (Float) -> Unit) {
    var drag by remember(value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.labelLarge)
        Slider(drag, { drag = it }, Modifier.weight(1f), valueRange = range, onValueChangeFinished = { onDone(drag) })
        Text(if (drag == value) shown else "", Modifier.width(48.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private val HIGHLIGHTS = listOf(0xFFFFE14D, 0xFF39E58C, 0xFF4DD2FF, 0xFFFF4FA3, 0xFF8B5CF6, 0xFFFF4D4D, 0xFFFFFFFF).map { it.toInt() }

@Composable
private fun StyleTile(
    preset: CaptionPresets.Preset,
    selected: Boolean,
    sample: CaptionWords.Cue,
    clockUs: () -> Long,
    typeface: Typeface?,
    onClick: () -> Unit,
) {
    val renderer = remember { CaptionRenderer() }
    // Thumbnail text is larger than on video so the effect reads at tile size.
    val look = remember(preset) { preset.style.copy(sizeFraction = (preset.style.sizeFraction * 2.4f).coerceIn(0.14f, 0.24f), positionY = 0.5f) }
    val shape = RoundedCornerShape(10.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Canvas(
            Modifier.size(128.dp, 80.dp).clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF2A3245), Color(0xFF12151D))))
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color(0x33FFFFFF), shape),
        ) {
            renderer.draw(drawContext.canvas.nativeCanvas, size.width.toInt(), size.height.toInt(), sample, look, clockUs(), typeface)
        }
        Text(
            preset.name,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
