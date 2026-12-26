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
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import dev.itedit.core.project.TextFx
import dev.itedit.core.project.TrendStyle
import dev.itedit.core.project.Trends
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.project.WordAnimation
import dev.itedit.core.project.LyricStack
import dev.itedit.core.project.WordEmphasis
import dev.itedit.core.project.WordFx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
internal fun CaptionStyleLibrary(style: SubtitleStyle, captionText: String, typeface: Typeface?, showStyles: Boolean = true, showEffects: Boolean = true, showTuning: Boolean = true, trendSettings: AiSettingsStore? = null, onChange: (SubtitleStyle) -> Unit) {
    var category by rememberSaveable { mutableStateOf(CaptionPresets.Category.WORD_SYNC) }
    val arabic = ArabicText.hasArabic(captionText)
    val context = androidx.compose.ui.platform.LocalContext.current
    val trendStore = remember { TrendStore(context) }
    var trends by remember { mutableStateOf(emptyList<TrendStyle>()) }
    var trendsTick by remember { mutableStateOf(0) }
    var showTrends by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(trendsTick) { trends = withContext(Dispatchers.IO) { trendStore.list() } }
    if (showTrends && trendSettings != null) TrendsSheet(trendSettings, onAdopted = { trendsTick++ }, onDismiss = { showTrends = false })
    val sample = remember(arabic) { CaptionWords.sample(if (arabic) SAMPLE_AR else SAMPLE_EN, SAMPLE_US) }
    // One clock for every tile; LazyRow composes only the tiles on screen.
    val clockUs by produceState(0L) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { value = ((it - start) * 1_000L) % LOOP_US }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showStyles) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CaptionPresets.Category.entries.forEach { c ->
                FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c.label) })
            }
        }
        if (showStyles) {
            // Effects add to the chosen style and styles keep the chosen effect; None clears each on its own.
            val inFx = category == CaptionPresets.Category.TEXT_FX
            val inKinetic = category == CaptionPresets.Category.KINETIC
            val inDepth = category == CaptionPresets.Category.DEPTH
            val inEcho = category == CaptionPresets.Category.ECHO
            val rowIsFx = inFx || inKinetic || inDepth || inEcho
            val fxNow = style.fx ?: TextFx()
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "none") {
                    val plain = when {
                        inFx -> style.copy(fx = fxNow.clearBase().takeIf { it.isOn })
                        inKinetic -> style.copy(fx = fxNow.clearKinetic().takeIf { it.isOn })
                        inDepth -> style.copy(fx = fxNow.clearDepth().takeIf { it.isOn })
                        inEcho -> style.copy(fx = fxNow.clearEcho().takeIf { it.isOn })
                        else -> CaptionPresets.apply(style, CaptionPresets.NONE)
                    }
                    val noneOn = when {
                        inFx -> !fxNow.base().isOn
                        inKinetic -> !fxNow.kinetic.isOn
                        inDepth -> !fxNow.depth.isOn
                        inEcho -> !fxNow.echo.isOn
                        else -> style.presetId == "none"
                    }
                    StyleTile(CaptionPresets.NONE.copy(style = plain), selected = noneOn, sample, clockUs, typeface) { onChange(plain) }
                }
                if (category == CaptionPresets.Category.TRENDING) {
                    if (trendSettings != null) item(key = "update") { OutlinedButton(onClick = { showTrends = true }) { Text("Update") } }
                    items(trends, key = { "trend:" + it.id }) { t ->
                        val look = Trends.apply(style, t)
                        StyleTile(CaptionPresets.Preset("trend:${t.id}", t.name, look, category), selected = style.presetId == "trend:${t.id}", sample, clockUs, typeface) { onChange(look) }
                    }
                } else items(CaptionPresets.ALL.filter { it.category == category }, key = { it.id }) { preset ->
                    val shown = if (rowIsFx) preset.copy(style = CaptionPresets.apply(style, preset)) else preset
                    val on = when {
                        inFx -> fxNow.base() == preset.style.fx?.base()
                        inKinetic -> fxNow.kinetic == preset.style.fx?.kinetic
                        inDepth -> fxNow.depth == preset.style.fx?.depth
                        inEcho -> fxNow.echo == preset.style.fx?.echo
                        else -> style.presetId == preset.id
                    }
                    StyleTile(shown, selected = on, sample, clockUs, typeface) {
                        onChange(CaptionPresets.apply(style, preset))
                    }
                }
            }
            if (rowIsFx) CaptionFxControls(style, ArabicText.hasArabic(captionText), onChange) else StyleTune(style, onChange)
        }
        if (showEffects) {
        Text("Word effect", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WordFx.entries.forEach { fx ->
                FilterChip(selected = style.wordFx == fx, onClick = { onChange(style.copy(wordFx = fx, presetId = null)) }, label = { Text(fx.label) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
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

/** Effect controls (build the letters, camera, light: speed, amount, colour wheel); picking an effect leaves the style alone. */
@Composable
internal fun CaptionFxControls(style: SubtitleStyle, arabic: Boolean, onChange: (SubtitleStyle) -> Unit) {
    var drag by remember { mutableStateOf<TextFx?>(null) }
    val fx = drag ?: style.fx ?: TextFx()
    fun save(f: TextFx) = onChange(style.copy(fx = f.takeIf { it.isOn }))
    TextFxControls(fx, { drag = it }, { drag = null; save(it) }, { drag?.let(::save); drag = null }, arabic = arabic, speechSync = true)
    EmphasisControls(style, onChange)
    LyricStackControls(style, onChange)
}

/** Key words in colour and bigger, plus auto emoji (AutoCut-style); the word list is comma separated, empty = automatic. */
@Composable
private fun EmphasisControls(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit) {
    val e = style.emphasis ?: WordEmphasis()
    fun save(n: WordEmphasis) = onChange(style.copy(emphasis = n.takeIf { it.isOn }))
    Text("Key words", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(e.keywords, { save(e.copy(keywords = !e.keywords)) }, { Text("Highlight key words") })
        FilterChip(e.emoji, { save(e.copy(emoji = !e.emoji)) }, { Text("Auto emoji") })
    }
    if (e.keywords) {
        Swatches(SubtitleStyle.COLORS + TitleStyle.PALETTE, e.color, allowNone = false) { c -> c?.let { save(e.copy(color = it)) } }
        StyleSlider("Size", e.scale, 1f..1.6f) { save(e.copy(scale = it)) }
        var words by remember { mutableStateOf(e.list.joinToString(", ")) }
        OutlinedTextField(
            words, { words = it; save(e.copy(list = it.split(',', '،').map(String::trim).filter(String::isNotEmpty))) },
            Modifier.fillMaxWidth(), label = { Text("Your words (empty = automatic)") }, singleLine = true,
        )
    }
}

/** Mixed-size lyric layout: a big hero word with small words above and below. */
@Composable
private fun LyricStackControls(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit) {
    val s = style.stack
    Text("Lyric layout", style = MaterialTheme.typography.labelLarge)
    FilterChip(s != null, { onChange(style.copy(stack = if (s == null) LyricStack() else null)) }, { Text("Big word with small words around it") })
    if (s != null) {
        StyleSlider("Big word", s.big, 1f..3f) { onChange(style.copy(stack = s.copy(big = it))) }
        StyleSlider("Small words", s.small, 0.3f..1f) { onChange(style.copy(stack = s.copy(small = it))) }
        Text("Use it with 3 to 6 words on screen. The longest word, or your key word, is the big one.", style = MaterialTheme.typography.bodySmall)
    }
}

/** Quick controls for the picked style, right under the style row: colours (with the colour wheel) and stroke. */
@Composable
private fun StyleTune(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit) {
    val palette = SubtitleStyle.COLORS + TitleStyle.PALETTE
    fun keep(old: Int?, c: Int) = TitleStyle.withOpacity(c, old?.let(TitleStyle::opacity) ?: 1f)
    Text("Text colour", style = MaterialTheme.typography.labelLarge)
    Swatches(palette, style.color, allowNone = false) { c -> c?.let { onChange(style.copy(color = keep(style.color, it), presetId = null)) } }
    Text("Stroke", style = MaterialTheme.typography.labelLarge)
    Swatches(palette, style.outlineColor.takeIf { style.outlineFraction > 0f }, allowNone = true) { c ->
        onChange(if (c == null) style.copy(outlineFraction = 0f, presetId = null) else style.copy(outlineColor = c, outlineFraction = style.outlineFraction.takeIf { it > 0f } ?: SubtitleStyle().outlineFraction, presetId = null))
    }
    if (style.outlineFraction > 0f) StyleSlider("Stroke width", style.outlineFraction, 0.001f..0.02f, { "${(it * 1000).roundToInt()}" }, 1000f) { onChange(style.copy(outlineFraction = it, presetId = null)) }
    Text("Glow", style = MaterialTheme.typography.labelLarge)
    Swatches(palette, style.glowColor, allowNone = true) { c -> onChange(style.copy(glowColor = c, presetId = null)) }
    Text("Background", style = MaterialTheme.typography.labelLarge)
    Swatches(palette, style.boxColor, allowNone = true) { c -> onChange(style.copy(boxColor = c?.let { TitleStyle.withOpacity(it, style.boxColor?.let(TitleStyle::opacity) ?: 0.8f) }, presetId = null)) }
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
    clockUs: Long,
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
            renderer.draw(drawContext.canvas.nativeCanvas, size.width.toInt(), size.height.toInt(), sample, look, clockUs, typeface)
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
