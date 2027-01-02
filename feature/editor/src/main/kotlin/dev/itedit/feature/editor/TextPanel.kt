package dev.itedit.feature.editor

import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.media.SpectrumStore
import dev.itedit.core.media.TitleRenderer
import dev.itedit.core.project.BehindMode
import dev.itedit.core.project.Branding
import dev.itedit.core.project.Depth3D
import dev.itedit.core.project.Echo
import dev.itedit.core.project.LogoSpot
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.TitleAlign
import dev.itedit.core.project.TitleAnim
import dev.itedit.core.project.VizKind
import dev.itedit.core.project.VizStyle
import dev.itedit.core.project.TitleBlock
import dev.itedit.core.project.TitleLayer
import dev.itedit.core.project.TitleShape
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.KineticFx
import dev.itedit.core.project.TextCamera
import dev.itedit.core.project.TextFx
import dev.itedit.core.project.TextReveal
import dev.itedit.core.project.TextSparkle
import dev.itedit.core.project.Titles
import dev.itedit.core.project.ParticleKind
import dev.itedit.core.project.ParticleMath
import dev.itedit.core.project.Particles
import dev.itedit.core.storage.FontLibrary
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Draws the titles over the preview with the same renderer as export (P2-09). */
@Composable
internal fun TitlePreview(doc: ProjectDocument, playheadUs: Long, fonts: FontLibrary, brand: BrandStore, elements: ElementLibrary, modifier: Modifier = Modifier, settledId: String? = null, loopId: String? = null) {
    // The selected title shows fully settled (no fade/pop at its first frame), so it never looks invisible while editing.
    val layers = remember(doc, settledId) {
        Titles.layers(doc).map { if (it.clipId == settledId) it.copy(style = it.style.copy(animIn = TitleAnim.NONE, animOut = TitleAnim.NONE)) else it }
    }
    // The title being edited replays on its own (clip start to end, then a short hold) so effects that build over
    // time show as soon as they are picked, wherever the playhead is.
    val loop = layers.firstOrNull { it.clipId == loopId }
    if (layers.none { it.isActive(playheadUs) } && loop == null) return
    val keys = layers.flatMap { it.style.fontKeys }.toSet()
    val faces by produceState(emptyMap<String, Typeface>(), keys) {
        value = keys.mapNotNull { k -> fonts.typeface(k)?.let { k to it } }.toMap()
    }
    val logoKeys = layers.mapNotNull { it.style.logo }.toSet()
    val logos by produceState(emptyMap<String, Bitmap>(), logoKeys) {
        value = withContext(Dispatchers.IO) { logoKeys.mapNotNull { k -> brand.logo(k)?.let { k to it } }.toMap() }
    }
    // Stickers missing from this phone's cache (project from elsewhere, cache cleared) download again; each
    // finished download bumps the version so the preview redraws.
    val stickerKeys = layers.mapNotNull { it.style.sticker }.toSet()
    LaunchedEffect(stickerKeys) { elements.ensureAll(stickerKeys) }
    val stickerVersion by elements.version.collectAsState()
    // Visualizer layers analyse their audio in the background; each finished file bumps the version.
    val context = androidx.compose.ui.platform.LocalContext.current
    val vizSources = layers.mapNotNull { it.style.viz }.map { it.sourceKey to it.sourceUri }.toSet()
    LaunchedEffect(vizSources) { vizSources.forEach { (k, u) -> SpectrumStore.prepare(context, k, u) } }
    val spectrumVersion by SpectrumStore.version.collectAsState()
    val loopClock = produceState(0L, loop != null) {
        if (loop == null) return@produceState
        val t0 = System.nanoTime()
        while (true) { withFrameNanos { }; value = (System.nanoTime() - t0) / 1000 }
    }
    Canvas(modifier) {
        drawIntoCanvas { c ->
            if (stickerVersion >= 0 && spectrumVersion >= 0) {
                val w = size.width.toInt(); val h = size.height.toInt()
                val (others, mine) = if (loop == null) layers to emptyList() else layers.partition { it !== loop }
                TitleRenderer.draw(c.nativeCanvas, w, h, others, playheadUs, { logos[it] }, elements.frames) { k -> k?.let(faces::get) }
                if (loop != null) {
                    val period = loop.durationUs + 1_000_000L
                    val t = loop.startUs + (loopClock.value % period).coerceAtMost(loop.durationUs - 1)
                    TitleRenderer.draw(c.nativeCanvas, w, h, mine, t, { logos[it] }, elements.frames) { k -> k?.let(faces::get) }
                }
            }
        }
    }
}

/**
 * Which title the docked text panel edits, and its look while a slider is being dragged ([draft]). The preview draws
 * the draft so every change shows on the video at once; it becomes one undo step when the finger lifts.
 */
internal class TextPanelState {
    var clipId by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf<TitleStyle?>(null)
    val open get() = clipId != null

    fun open(id: String) { clipId = id; draft = null }
    fun close() { clipId = null; draft = null }

    /** [doc] with the draft look on the edited title, for the preview; a logo follows its spot ([frameAspect] wide). */
    fun previewDoc(doc: ProjectDocument, frameAspect: Float): ProjectDocument {
        val d = draft ?: return doc
        val clip = doc.timeline.tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == clipId } } ?: return doc
        if (d.isPicture) runCatching { Branding.restyle(doc, clip.id, d, frameAspect) { "draft" } }.getOrNull()?.let { return it }
        return doc.copy(titles = doc.titles + (clip.mediaId to d))
    }
}

private enum class TextTab(val glyph: String, val label: String) {
    LOOKS("T", "Styles"), FONT("Ff", "Font"), SIZE("AA", "Size"), COLOR("", "Color"), FORMAT("≡", "Format"),
    ANIMATION("✦", "Animation"), FX("✧", "Effects"), BEHIND("◐", "Behind"), LAYERS("⧉", "Layers"), SAVED("☆", "Saved"),
    POSITION("✥", "Position"), KIT("★", "Brand kit"), VIZ("🎚", "Visualizer"), PARTICLES("✨", "Particles"),
}

private val TEXT_TABS = listOf(TextTab.LOOKS, TextTab.FONT, TextTab.SIZE, TextTab.COLOR, TextTab.FORMAT, TextTab.ANIMATION, TextTab.FX, TextTab.BEHIND, TextTab.LAYERS, TextTab.SAVED)

/** Logo layers (P3-08a): the color tab edits the plate. */
private val LOGO_TABS = listOf(TextTab.POSITION, TextTab.SIZE, TextTab.COLOR, TextTab.ANIMATION, TextTab.KIT)

/** Catalog stickers (P3-06e): like a logo without the brand kit. */
private val STICKER_TABS = listOf(TextTab.POSITION, TextTab.SIZE, TextTab.COLOR, TextTab.ANIMATION)

/** Audio visualizer layers: its style and live controls, size, colours (top, bottom, plate) and the in/out animation. */
private val VIZ_TABS = listOf(TextTab.VIZ, TextTab.SIZE, TextTab.COLOR, TextTab.ANIMATION)

/** Particle layers (gold dust, snow, embers): the field controls and its colour. */
private val PARTICLE_TABS = listOf(TextTab.PARTICLES, TextTab.COLOR)

private enum class ColorTarget(val label: String) { TEXT("Text"), STROKE("Stroke"), SHADOW("Shadow"), BACKGROUND("Background"), GLOW("Glow"), GRADIENT("Gradient") }

/**
 * Text panel (P3-06a), docked where the timeline was so the video stays in view while styling, the way VN and
 * CapCut do it: the words on top, a tab row (styles, font, size, color, format, animation, layers, saved), and a
 * short options area below. Colors cover text, stroke, shadow, background (opacity, corner radius, padding), glow
 * and gradient. Position, scale and rotation: drag and pinch on the preview.
 */
@Composable
internal fun TextPanel(
    vm: EditorViewModel,
    doc: ProjectDocument,
    clip: Clip,
    panel: TextPanelState,
    onPickFont: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saved = Titles.style(doc, clip)
    val style = panel.draft ?: saved
    fun live(s: TitleStyle) { panel.draft = s }
    fun commit(s: TitleStyle = style) {
        if (s != saved) vm.setTitle(clip.id, s)
        panel.draft = null
    }
    // Picking an object takes seconds: apply it to the style as it is then, not as it was when the pick started.
    val latestStyle by androidx.compose.runtime.rememberUpdatedState(style)
    val latestCommit by androidx.compose.runtime.rememberUpdatedState<(TitleStyle) -> Unit>({ s -> commit(s) })
    val isLogo = saved.isLogo
    val isPicture = saved.isPicture
    val isViz = saved.viz != null
    val isParticles = saved.particles != null
    val tabs = if (isParticles) PARTICLE_TABS else if (isViz) VIZ_TABS else if (isLogo) LOGO_TABS else if (isPicture) STICKER_TABS else TEXT_TABS
    var chosenTab by rememberSaveable { mutableStateOf(TextTab.LOOKS) }
    val tab = chosenTab.takeIf { it in tabs } ?: tabs.first()
    val logoBitmap by produceState<Bitmap?>(null, style.logo, style.sticker) {
        value = style.logo?.let { k -> withContext(Dispatchers.IO) { vm.brand.logo(k) } } ?: style.sticker?.let { vm.elements.frames.frame(it, 500_000) }
    }
    var text by remember(clip.id) { mutableStateOf(saved.text) }
    // Typing shows on the video at once and lands as one undo step after a short pause.
    LaunchedEffect(text) {
        if (text == saved.text) return@LaunchedEffect
        live(style.copy(text = text))
        delay(600)
        commit(style.copy(text = text))
    }
    val done = { commit(style.copy(text = text)); panel.close() }
    BackHandler(onBack = done)
    val fontKey = style.fontKey
    val face by produceState<Typeface?>(null, fontKey) { value = fontKey?.let { vm.fonts.typeface(it) } }

    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isPicture || isViz || isParticles) {
                Text(if (isParticles) "Particles" else if (isViz) "Audio visualizer" else if (isLogo) "Logo" else "Sticker", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
            } else OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                maxLines = 3,
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text(saved.hint.ifBlank { "Enter text" }) },
            )
            TextButton(onClick = done) { Text("✓", fontSize = 22.sp) }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (t in tabs) {
                val on = tab == t
                val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.width(58.dp).clip(RoundedCornerShape(8.dp)).clickable { commit(); chosenTab = t }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (t == TextTab.COLOR) ColorWheel(Modifier.size(20.dp)) else Text(t.glyph, color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(if (isLogo && t == TextTab.COLOR) "Plate" else t.label, color = tint, style = MaterialTheme.typography.labelSmall)
                    Box(Modifier.padding(top = 2.dp).size(16.dp, 2.dp).background(if (on) tint else Color.Transparent))
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (tab) {
                TextTab.LOOKS -> LooksTab(style, face, { commit(it) }) { commit(style.withLook(it)) }
                TextTab.FONT -> FontTab(vm, style, onPickFont) { commit(style.copy(fontKey = it)) }
                TextTab.SIZE -> if (isPicture || isViz) {
                    ValueSlider(if (isViz) "Height" else "Size", style.sizeFraction, 0.02f..0.5f, ::percent, { live(style.copy(sizeFraction = it)) }, { commit() })
                    style.viz?.let { v -> ValueSlider("Width", v.widthFraction, 0.1f..1f, ::percent, { live(style.copy(viz = v.copy(widthFraction = it))) }, { commit() }) }
                    ValueSlider("Opacity", style.opacity, 0f..1f, ::percent, { live(style.copy(opacity = it)) }, { commit() })
                } else {
                    ValueSlider("Size", style.sizeFraction, 0.02f..0.3f, { "${(it * 1000).roundToInt()}" }, { live(style.copy(sizeFraction = it)) }, { commit() }, scale = 1000f)
                    Chips {
                        for ((i, s) in TitleStyle.SIZES.withIndex()) {
                            FilterChip(selected = style.sizeFraction == s, onClick = { commit(style.copy(sizeFraction = s)) }, label = { Text(listOf("Content", "Subtitle", "Title", "Headline")[i]) })
                        }
                    }
                }
                TextTab.COLOR -> ColorTab(style, if (isParticles) listOf(ColorTarget.TEXT) else if (isViz) listOf(ColorTarget.TEXT, ColorTarget.GRADIENT, ColorTarget.BACKGROUND) else if (isPicture) listOfNotNull(ColorTarget.TEXT.takeIf { style.stickerTint }, ColorTarget.BACKGROUND) else ColorTarget.entries, ::live, ::commit)
                TextTab.FORMAT -> FormatTab(style, ::live, ::commit)
                TextTab.ANIMATION -> AnimationTab(style, face, logoBitmap, ::live, ::commit)
                TextTab.FX -> FxTab(style, face, ::live, ::commit)
                TextTab.BEHIND -> BehindTab(vm, style.behind, titles = true) { latestCommit(latestStyle.copy(behind = it)) }
                TextTab.LAYERS -> TitleLayers(vm, style, clip.id) { commit(it) }
                TextTab.SAVED -> TitleStylePresets(vm, style, clip.id)
                TextTab.POSITION -> LogoPosition(style, ::live, ::commit)
                TextTab.KIT -> LogoKit(vm, style, ::commit)
                TextTab.PARTICLES -> style.particles?.let { p -> ParticlesTab(style, p, ::live, ::commit) { commit() } }
                TextTab.VIZ -> style.viz?.let { v -> VizTab(v, { live(style.copy(viz = it)) }, { commit() }, { commit(style.copy(viz = it)) }) }
            }
        }
    }
}

/** A small hue ring, the usual "color" tab icon. */
@Composable
internal fun ColorWheel(modifier: Modifier) = Canvas(modifier) {
    drawCircle(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
    drawCircle(Color.White, radius = size.minDimension * 0.18f)
}

private const val SAMPLE = "Title"

/** One still or moving sample of a look, drawn by the export renderer. */
@Composable
private fun LookTile(style: TitleStyle, face: Typeface?, label: String, selected: Boolean, timeUs: Long = 1_500_000, durationUs: Long = 3_000_000, logo: Bitmap? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val sample = remember(style) {
        // A sticker sample draws through the logo path with the bitmap given here.
        val s = if (style.sticker != null) style.copy(logo = "sticker", sticker = null) else style
        listOf(TitleLayer(0, durationUs, 0, ClipProps(), s.copy(text = if (s.isLogo) "" else s.text.ifBlank { SAMPLE }.take(12), sizeFraction = if (s.isLogo) 0.5f else 0.3f, blocks = emptyList())))
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp).clickable(onClick = onClick)) {
        Canvas(
            Modifier.size(72.dp, 52.dp).clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF3A4256), Color(0xFF161A22))))
                .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color(0x33FFFFFF), shape),
        ) {
            TitleRenderer.draw(drawContext.canvas.nativeCanvas, size.width.toInt(), size.height.toInt(), sample, timeUs, { logo }) { face }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LooksTab(style: TitleStyle, face: Typeface?, onSet: (TitleStyle) -> Unit, onPick: (TitleStyle) -> Unit) {
    Label("Styles")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(TitleStyle.LOOKS, key = { it.first }) { (name, look) ->
            val applied = style.withLook(look)
            LookTile(applied.copy(animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, name, selected = applied == style) { onPick(look) }
        }
    }
    Label("Text colour")
    Swatches(TitleStyle.PALETTE, style.color, false) { c -> c?.let { onSet(style.copy(color = TitleStyle.withOpacity(it, TitleStyle.opacity(style.color)))) } }
    Label("Stroke")
    Swatches(TitleStyle.PALETTE, style.outlineColor.takeIf { style.outlineFraction > 0f }, true) { c ->
        onSet(if (c == null) style.copy(outlineFraction = 0f) else style.copy(outlineColor = c, outlineFraction = style.outlineFraction.takeIf { it > 0f } ?: 0.005f))
    }
    Label("Templates")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(TitleStyle.PRESETS, key = { it.first }) { (name, preset) ->
            LookTile(preset.copy(text = style.text, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, name, selected = false) {
                onPick(preset)
            }
        }
    }
}

@Composable
private fun FontTab(vm: EditorViewModel, style: TitleStyle, onMore: () -> Unit, onPick: (String?) -> Unit) {
    val fonts by vm.fonts.fonts.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label("Font")
        Box(Modifier.weight(1f))
        TextButton(onClick = onMore) { Text("+ More fonts") }
    }
    FontRow("Default", null, style.fontKey == null, style.text, vm) { onPick(null) }
    for (f in fonts) FontRow(f.family, f.key, style.fontKey == f.key, style.text, vm) { onPick(f.key) }
}

/** A font name with a sample of the title's own words drawn in that font. */
@Composable
internal fun FontRow(name: String, key: String?, selected: Boolean, text: String, vm: EditorViewModel, onClick: () -> Unit) {
    val face by produceState<Typeface?>(null, key) { value = key?.let { vm.fonts.typeface(it) } }
    val family = remember(face) { face?.let { FontFamily(it) } }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.width(120.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(text.ifBlank { SAMPLE }, fontFamily = family, fontWeight = if (family == null) FontWeight.Bold else null, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ColorTab(style: TitleStyle, targets: List<ColorTarget>, live: (TitleStyle) -> Unit, commit: (TitleStyle) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(ColorTarget.TEXT) }
    val target = chosen.takeIf { it in targets } ?: targets.first()
    if (targets.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for (t in targets) {
            Text(
                t.label,
                color = if (t == target) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { chosen = t }.padding(vertical = 4.dp),
            )
        }
    }
    val current: Int? = when (target) {
        ColorTarget.TEXT -> style.color
        ColorTarget.STROKE -> style.outlineColor.takeIf { style.outlineFraction > 0f }
        ColorTarget.SHADOW -> style.shadowColor.takeIf { style.shadow }
        ColorTarget.BACKGROUND -> style.boxColor
        ColorTarget.GLOW -> style.glowColor
        ColorTarget.GRADIENT -> style.gradientColor
    }
    fun withColor(s: TitleStyle, c: Int?): TitleStyle = when (target) {
        ColorTarget.TEXT -> s.copy(color = c ?: s.color)
        ColorTarget.STROKE -> if (c == null) s.copy(outlineFraction = 0f) else s.copy(outlineColor = c, outlineFraction = s.outlineFraction.takeIf { it > 0f } ?: 0.005f)
        ColorTarget.SHADOW -> if (c == null) s.copy(shadow = false) else s.copy(shadowColor = c, shadow = true)
        ColorTarget.BACKGROUND -> s.copy(boxColor = c)
        ColorTarget.GLOW -> s.copy(glowColor = c)
        ColorTarget.GRADIENT -> s.copy(gradientColor = c)
    }
    // A new swatch keeps the opacity already set (background starts at 80%, like the usual default).
    val keepOpacity = current?.let(TitleStyle::opacity) ?: if (target == ColorTarget.BACKGROUND) 0.8f else 1f
    Swatches(TitleStyle.PALETTE, current, allowNone = target != ColorTarget.TEXT) { c ->
        commit(withColor(style, c?.let { TitleStyle.withOpacity(it, keepOpacity) }))
    }
    if (current != null) {
        ValueSlider("Opacity", TitleStyle.opacity(current), 0f..1f, ::percent, { live(withColor(style, TitleStyle.withOpacity(current, it))) }, { commit(style) })
    }
    when (target) {
        ColorTarget.STROKE -> if (style.outlineFraction > 0f) {
            ValueSlider("Width", style.outlineFraction, 0.001f..0.02f, { "${(it * 1000).roundToInt()}" }, { live(style.copy(outlineFraction = it)) }, { commit(style) }, scale = 1000f)
        }
        ColorTarget.SHADOW -> if (style.shadow) {
            ValueSlider("Blur", style.shadowBlur, 0f..0.03f, { "${(it * 1000).roundToInt()}" }, { live(style.copy(shadowBlur = it)) }, { commit(style) }, scale = 1000f)
            ValueSlider("X offset", style.shadowDx, -0.03f..0.03f, { "${(it * 1000).roundToInt()}" }, { live(style.copy(shadowDx = it)) }, { commit(style) }, scale = 1000f)
            ValueSlider("Y offset", style.shadowDy, -0.03f..0.03f, { "${(it * 1000).roundToInt()}" }, { live(style.copy(shadowDy = it)) }, { commit(style) }, scale = 1000f)
        }
        ColorTarget.BACKGROUND -> if (style.boxColor != null) {
            ValueSlider("Radius", style.boxRadius, 0f..1f, ::percent, { live(style.copy(boxRadius = it)) }, { commit(style) })
            ValueSlider("X padding", style.boxPadX, 0f..1.5f, ::percent, { live(style.copy(boxPadX = it)) }, { commit(style) })
            ValueSlider("Y padding", style.boxPadY, 0f..1.5f, ::percent, { live(style.copy(boxPadY = it)) }, { commit(style) })
        }
        else -> Unit
    }
}

@Composable
private fun FormatTab(style: TitleStyle, live: (TitleStyle) -> Unit, commit: (TitleStyle) -> Unit) {
    Chips {
        for ((a, g) in listOf(TitleAlign.LEFT to "⇤ Left", TitleAlign.CENTER to "↔ Center", TitleAlign.RIGHT to "Right ⇥")) {
            FilterChip(selected = style.align == a, onClick = { commit(style.copy(align = a)) }, label = { Text(g) })
        }
    }
    Chips {
        FilterChip(selected = style.bold, onClick = { commit(style.copy(bold = !style.bold)) }, label = { Text("B", fontWeight = FontWeight.Black) })
        FilterChip(selected = style.italic, onClick = { commit(style.copy(italic = !style.italic)) }, label = { Text("I  Italic") })
        FilterChip(selected = style.underline, onClick = { commit(style.copy(underline = !style.underline)) }, label = { Text("U  Underline") })
        FilterChip(selected = style.uppercase, onClick = { commit(style.copy(uppercase = !style.uppercase)) }, label = { Text("AA  Caps") })
    }
    ValueSlider("Letter spacing", style.letterSpacing, -0.1f..0.6f, { "${(it * 100).roundToInt()}" }, { live(style.copy(letterSpacing = it)) }, { commit(style) })
    ValueSlider("Line spacing", style.lineSpacing, 0.6f..2.5f, { "%.1f".format(it) }, { live(style.copy(lineSpacing = it)) }, { commit(style) })
}

@Composable
private fun AnimationTab(style: TitleStyle, face: Typeface?, logo: Bitmap?, live: (TitleStyle) -> Unit, commit: (TitleStyle) -> Unit) {
    // One looping clock: each tile replays its entrance (or exit) so the motion is visible before picking.
    val loopUs = style.animDurationUs.coerceIn(200_000, 2_000_000) + 700_000
    val clockUs by produceState(0L, loopUs) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { value = ((it - start) * 1_000L) % loopUs }
    }
    val durationUs = 4_000_000L
    Label("In")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(TitleAnim.entries, key = { it.name }) { a ->
            LookTile(style.copy(animIn = a, animOut = TitleAnim.NONE), face, a.label, style.animIn == a, timeUs = clockUs, durationUs = durationUs, logo = logo) {
                commit(style.copy(animIn = a))
            }
        }
    }
    Label("Out")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(TitleAnim.entries, key = { it.name }) { a ->
            val t = (durationUs - loopUs + clockUs).coerceAtMost(durationUs - 1)
            LookTile(style.copy(animIn = TitleAnim.NONE, animOut = a), face, a.label, style.animOut == a, timeUs = t, durationUs = durationUs, logo = logo) {
                commit(style.copy(animOut = a))
            }
        }
    }
    ValueSlider("Duration", style.animDurationUs / 1e6f, 0.1f..2f, { "%.1fs".format(it) }, { live(style.copy(animDurationUs = (it * 1e6f).toLong())) }, { commit(style) })
    ValueSlider("Strength", style.animStrength, 0f..2f, ::percent, { live(style.copy(animStrength = it)) }, { commit(style) })
}

/**
 * Special effects tab: one-tap moving presets, then three stackable groups (letters build along their outlines,
 * cinematic camera, glitter / shine / glow), each with speed and amount. Sliders update the preview live.
 */
@Composable
private fun FxTab(style: TitleStyle, face: Typeface?, live: (TitleStyle) -> Unit, commit: (TitleStyle) -> Unit) {
    val fx = style.fx ?: TextFx()
    fun set(f: TextFx) = commit(style.copy(fx = f.takeIf { it.isOn }))
    fun tweak(f: TextFx) = live(style.copy(fx = f))
    val arabic = ArabicText.hasArabic(style.text)
    val loopUs = 3_000_000L
    val clockUs by produceState(0L) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { value = ((it - start) * 1_000L) % loopUs }
    }
    // Effects and kinetic motion are separate rows that stack with each other and with the style; None clears only its row.
    if (style.fx != null) FilterChip(selected = false, onClick = { commit(style.copy(fx = null)) }, label = { Text("↺ Reset all effects") })
    Label("Presets")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "off") { LookTile(style.copy(fx = fx.clearBase().takeIf { it.isOn }, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, "None", !fx.base().isOn, timeUs = 1_500_000) { commit(style.copy(fx = fx.clearBase().takeIf { it.isOn })) } }
        items(TextFx.PRESETS, key = { it.first }) { (name, preset) ->
            val merged = fx.withBase(preset).withoutWriteClash(false)
            LookTile(style.copy(fx = merged, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, name, fx.base() == preset, timeUs = clockUs, durationUs = loopUs) { commit(style.copy(fx = merged)) }
        }
    }
    // The speed / amount sliders of each effect sit right under its picker, so they are in view when it is chosen.
    TextFxBaseControls(fx, ::tweak, ::set) { commit(style) }
    Label("Kinetic")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "kinetic-off") { LookTile(style.copy(fx = fx.clearKinetic().takeIf { it.isOn }, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, "None", !fx.kinetic.isOn, timeUs = 1_500_000) { commit(style.copy(fx = fx.clearKinetic().takeIf { it.isOn })) } }
        items(KineticFx.PRESETS, key = { it.first }) { (name, preset) ->
            val merged = fx.copy(kinetic = preset).withoutWriteClash(true)
            LookTile(style.copy(fx = merged, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, name, fx.kinetic == preset, timeUs = clockUs, durationUs = loopUs) { commit(style.copy(fx = merged)) }
        }
    }
    KineticControls(fx.kinetic, arabic, false, { tweak(fx.copy(kinetic = it)) }, { set(fx.copy(kinetic = it).withoutWriteClash(true)) }) { commit(style) }
    Label("3D")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "depth-off") { LookTile(style.copy(fx = fx.clearDepth().takeIf { it.isOn }, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, "None", !fx.depth.isOn, timeUs = 1_500_000) { commit(style.copy(fx = fx.clearDepth().takeIf { it.isOn })) } }
        items(Depth3D.PRESETS, key = { it.first }) { (name, preset) ->
            val merged = fx.copy(depth = preset)
            LookTile(style.copy(fx = merged, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, name, fx.depth == preset, timeUs = clockUs, durationUs = loopUs) { commit(style.copy(fx = merged)) }
        }
    }
    DepthControls(fx.depth, { tweak(fx.copy(depth = it)) }, { set(fx.copy(depth = it)) }) { commit(style) }
    Label("Echo")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "echo-off") { LookTile(style.copy(fx = fx.clearEcho().takeIf { it.isOn }, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, "None", !fx.echo.isOn, timeUs = 1_500_000) { commit(style.copy(fx = fx.clearEcho().takeIf { it.isOn })) } }
        items(Echo.PRESETS, key = { it.first }) { (name, preset) ->
            val merged = fx.copy(echo = preset)
            LookTile(style.copy(fx = merged, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE), face, name, fx.echo == preset, timeUs = clockUs, durationUs = loopUs) { commit(style.copy(fx = merged)) }
        }
    }
    EchoControls(fx.echo, { tweak(fx.copy(echo = it)) }) { commit(style) }
}

/** The three stackable effect groups (build the letters, camera, light) with their speed and amount sliders; shared by titles and captions. */
@Composable
internal fun TextFxControls(fx: TextFx, onLive: (TextFx) -> Unit, onSet: (TextFx) -> Unit, onDone: () -> Unit, arabic: Boolean = false, speechSync: Boolean = false) {
    TextFxBaseControls(fx, onLive, onSet, onDone)
    KineticControls(fx.kinetic, arabic, speechSync, { onLive(fx.copy(kinetic = it)) }, { onSet(fx.copy(kinetic = it).withoutWriteClash(true)) }, onDone)
    DepthControls(fx.depth, { onLive(fx.copy(depth = it)) }, { onSet(fx.copy(depth = it)) }, onDone)
    EchoControls(fx.echo, { onLive(fx.copy(echo = it)) }, onDone)
}

/** Letters build, camera and light with their speed and amount sliders. */
@Composable
internal fun TextFxBaseControls(fx: TextFx, onLive: (TextFx) -> Unit, onSet: (TextFx) -> Unit, onDone: () -> Unit) {
    Label("Build the letters")
    Chips { for (r in TextReveal.entries) FilterChip(selected = fx.reveal == r, onClick = { onSet(fx.copy(reveal = r).withoutWriteClash(false)) }, label = { Text(r.label) }) }
    if (fx.reveal != TextReveal.NONE) {
        ValueSlider("Speed", fx.revealSpeed, 0.2f..4f, { "%.1fx".format(it) }, { onLive(fx.copy(revealSpeed = it)) }, { onDone() })
        ValueSlider("Line width", fx.traceWidth, 0.01f..(if (fx.reveal == TextReveal.WRITE) 0.4f else 0.15f), ::percent, { onLive(fx.copy(traceWidth = it)) }, { onDone() })
        if (fx.reveal == TextReveal.WRITE) {
            ValueSlider("Pen light", fx.penGlow, 0f..2f, ::percent, { onLive(fx.copy(penGlow = it)) }, { onDone() })
            if (fx.penGlow > 0f) Swatches(TitleStyle.PALETTE, fx.traceColor, true) { onSet(fx.copy(traceColor = it)) }
            ValueSlider("Zoom", if (fx.camera == TextCamera.PUSH_IN) fx.cameraAmount else 0f, 0f..1f, ::percent, { onLive(fx.copy(camera = if (it > 0f) TextCamera.PUSH_IN else TextCamera.NONE, cameraAmount = it)) }, { onDone() })
        } else Swatches(TitleStyle.PALETTE, fx.traceColor, true) { onSet(fx.copy(traceColor = it)) }
    }
    Label("Camera")
    Chips { for (c in TextCamera.entries) FilterChip(selected = fx.camera == c, onClick = { onSet(fx.copy(camera = c)) }, label = { Text(c.label) }) }
    if (fx.camera != TextCamera.NONE) {
        ValueSlider("Start size", fx.cameraAmount, 0f..1f, ::percent, { onLive(fx.copy(cameraAmount = it)) }, { onDone() })
        ValueSlider("Speed", fx.cameraSpeed, 0.2f..4f, { "%.1fx".format(it) }, { onLive(fx.copy(cameraSpeed = it)) }, { onDone() })
    }
    Label("Light")
    Chips { for (l in TextSparkle.entries.filter { !it.legacy }) FilterChip(selected = fx.sparkle == l, onClick = { onSet(fx.copy(sparkle = l)) }, label = { Text(l.label) }) }
    if (fx.sparkle != TextSparkle.NONE) {
        ValueSlider("Speed", fx.sparkleSpeed, 0.2f..4f, { "%.1fx".format(it) }, { onLive(fx.copy(sparkleSpeed = it)) }, { onDone() })
        ValueSlider("Amount", fx.sparkleAmount, 0.2f..2f, ::percent, { onLive(fx.copy(sparkleAmount = it)) }, { onDone() })
        Swatches(TitleStyle.PALETTE, fx.sparkleColor, false) { it?.let { c -> onSet(fx.copy(sparkleColor = c)) } }
    }
}

internal fun percent(v: Float) = "${(v * 100).roundToInt()}%"

/** Label, slider and value on one line; [onLive] while dragging, [onDone] when the finger lifts. */
@Composable
internal fun ValueSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, show: (Float) -> String, onLive: (Float) -> Unit, onDone: () -> Unit, scale: Float = 100f) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(36.dp)) {
        Text(label, Modifier.width(96.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value = value.coerceIn(range), onValueChange = onLive, onValueChangeFinished = onDone, valueRange = range, modifier = Modifier.weight(1f))
        TypeInValue(show(value), Modifier.width(48.dp).padding(start = 6.dp)) { onLive((it / scale).coerceIn(range)); onDone() }
    }
}

/** Extra text, emoji and shape layers inside the title (P2-20). */
@Composable
private fun TitleLayers(vm: EditorViewModel, style: TitleStyle, clipId: String, set: (TitleStyle) -> Unit) {
    fun update(i: Int, b: TitleBlock) = set(style.copy(blocks = style.blocks.toMutableList().also { it[i] = b }))
    Label("Layers")
    style.behind?.takeIf { it.mode == BehindMode.HIDE }?.let { b ->
        Chips {
            FilterChip(selected = !b.mainInFront, onClick = { set(style.copy(behind = b.copy(mainInFront = false))) }, label = { Text("Main text behind object") })
            FilterChip(selected = b.mainInFront, onClick = { set(style.copy(behind = b.copy(mainInFront = true))) }, label = { Text("Main text in front") })
        }
    }
    Chips {
        FilterChip(selected = false, onClick = { set(style.copy(blocks = style.blocks + TitleBlock(text = "Text"))) }, label = { Text("+ Text") })
        FilterChip(selected = false, onClick = { set(style.copy(blocks = style.blocks + TitleBlock(text = "★"))) }, label = { Text("+ Emoji/icon") })
        for (shape in TitleShape.entries.drop(1).filter { it != TitleShape.FRAME && it != TitleShape.LINE }) {
            FilterChip(
                selected = false,
                onClick = { set(style.copy(blocks = style.blocks + TitleBlock(shape = shape, color = 0x99000000.toInt(), sizeFraction = 0.1f, offsetY = 0f))) },
                label = { Text("+ ${shape.label}") },
            )
        }
    }
    style.blocks.forEachIndexed { i, b ->
        Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)).padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. ${if (b.shape == TitleShape.NONE) "Text" else b.shape.label}", Modifier.weight(1f))
                IconButton(onClick = { set(style.copy(blocks = style.blocks.filterIndexed { j, _ -> j != i })) }) { DeleteMark() }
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
            if (b.shape == TitleShape.NONE) {
                val fonts by vm.fonts.fonts.collectAsState()
                Chips {
                    FilterChip(selected = b.fontKey == null, onClick = { update(i, b.copy(fontKey = null)) }, label = { Text("Title font") })
                    for (f in fonts) FilterChip(selected = b.fontKey == f.key, onClick = { update(i, b.copy(fontKey = f.key)) }, label = { Text(f.family) })
                }
            }
            Chips {
                FilterChip(selected = !b.aboveText, onClick = { update(i, b.copy(aboveText = false)) }, label = { Text("Under main text") })
                FilterChip(selected = b.aboveText, onClick = { update(i, b.copy(aboveText = true)) }, label = { Text("Over main text") })
            }
            if (style.behind?.mode == BehindMode.HIDE) Chips {
                FilterChip(selected = !b.inFront, onClick = { update(i, b.copy(inFront = false)) }, label = { Text("Behind the object") })
                FilterChip(selected = b.inFront, onClick = { update(i, b.copy(inFront = true)) }, label = { Text("In front of the object") })
            }
            Swatches(TitleStyle.PALETTE + listOf(0x99000000.toInt()), b.color, allowNone = false) { c -> c?.let { update(i, b.copy(color = it)) } }
            BlockSlider("Size", b.sizeFraction, 0.01f..0.4f, "$clipId$i") { update(i, b.copy(sizeFraction = it)) }
            BlockSlider("Left/right", b.offsetX, -0.5f..0.5f, "$clipId$i") { update(i, b.copy(offsetX = it)) }
            BlockSlider("Up/down", b.offsetY, -0.5f..0.5f, "$clipId$i") { update(i, b.copy(offsetY = it)) }
        }
    }
}

@Composable
private fun BlockSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, value) { mutableStateOf(value) }
    ValueSlider(label, drag, range, { "${(it * 100).roundToInt()}" }, { drag = it }, { onCommit(drag) })
}

/** Save this title's look and reuse it on other titles (P2-20); the words stay. */
@Composable
private fun TitleStylePresets(vm: EditorViewModel, style: TitleStyle, clipId: String) {
    LaunchedEffect(Unit) { vm.loadPresets() }
    val presets by vm.presets.collectAsState()
    var name by remember { mutableStateOf("") }
    Label("My text styles")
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

/** Logo spot on a 3 x 3 grid, or free (where it was dragged), and the gap from the edges (P3-08a). */
@Composable
private fun LogoPosition(style: TitleStyle, live: (TitleStyle) -> Unit, commit: (TitleStyle) -> Unit) {
    Label("Position")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.size(132.dp, 84.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A3040)).padding(4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            for (row in 0..2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (spot in LogoSpot.entries.filter { it.row == row }) {
                        val on = style.logoSpot == spot
                        Box(
                            Modifier.size(34.dp, 22.dp).clip(RoundedCornerShape(4.dp))
                                .background(if (on) MaterialTheme.colorScheme.primary else Color(0x33FFFFFF))
                                .clickable { commit(style.copy(logoSpot = spot)) },
                        )
                    }
                }
            }
        }
        Column {
            Text(style.logoSpot?.label ?: "Free", style = MaterialTheme.typography.labelLarge)
            Text("Drag on the video to fine-tune", style = MaterialTheme.typography.bodySmall)
            FilterChip(selected = style.logoSpot == null, onClick = { commit(style.copy(logoSpot = null)) }, label = { Text("Free") })
        }
    }
    if (style.logoSpot != null) {
        Label("Movement")
        Chips {
            FilterChip(selected = style.logoMotion == null, onClick = { commit(style.copy(logoMotion = null)) }, label = { Text("Still") })
            for (m in dev.itedit.core.project.LogoMotion.entries) {
                FilterChip(selected = style.logoMotion == m, onClick = { commit(style.copy(logoMotion = m)) }, label = { Text(m.label) })
            }
        }
        ValueSlider("Margin", style.logoMargin, 0f..0.15f, ::percent, { live(style.copy(logoMargin = it)) }, { commit(style) })
    }
}

/** Swap to another brand-kit logo, or save this look as the logo's default (P3-08a). */
@Composable
private fun LogoKit(vm: EditorViewModel, style: TitleStyle, commit: (TitleStyle) -> Unit) {
    LaunchedEffect(Unit) { vm.loadBrandKit() }
    val kit by vm.brandKit.collectAsState()
    TextButton(onClick = { vm.saveLogoLook(style) }) { Text("☆ Save this look as the logo's default") }
    if (kit.logos.size > 1) {
        Label("Swap logo")
        Chips {
            for (l in kit.logos) {
                FilterChip(
                    selected = l.key == style.logo,
                    onClick = { commit(style.copy(logo = l.key, logoAspect = l.style.logoAspect)) },
                    label = { Text(l.name, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
internal fun Label(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

@Composable
internal fun Chips(content: @Composable () -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** A sideways-scrolling swatch row; with [allowNone], a ∅ swatch turns the part off. */
@Composable
internal fun Swatches(palette: List<Int>, selected: Int?, allowNone: Boolean, onPick: (Int?) -> Unit) {
    val opaque = selected?.let { it or 0xFF000000.toInt() }
    // Brand colors (P3-08a) come first, marked with a dot.
    val brandColors by BrandColors.colors.collectAsState()
    val brand = brandColors.map { it or 0xFF000000.toInt() }
    val recent by RecentColors.colors.collectAsState()
    val colors = brand + recent.filter { it !in brand } + palette.filter { it !in brand && it !in recent }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (allowNone) {
            item {
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(6.dp))
                        .border(if (selected == null) 2.dp else 1.dp, if (selected == null) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(6.dp))
                        .clickable { onPick(null) },
                    contentAlignment = Alignment.Center,
                ) { Text("∅", fontSize = 14.sp) }
            }
        }
        items(colors) { c ->
            val on = c == opaque
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Color(c))
                    .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else Color(0x33FFFFFF), RoundedCornerShape(6.dp))
                    .clickable { onPick(c) },
                contentAlignment = Alignment.BottomEnd,
            ) { if (c in brand) Text("★", fontSize = 9.sp, color = if (Color(c).luminance() > 0.5f) Color.Black else Color.White, modifier = Modifier.padding(2.dp)) }
        }
        item { PickerSwatch(selected) { onPick(it) } }
    }
}

/** Particle field controls: presets, how many, how big, how fast, twinkle, softness and opacity. Sliders update the preview live. */
@Composable
private fun ParticlesTab(style: TitleStyle, p: Particles, live: (TitleStyle) -> Unit, commit: (TitleStyle) -> Unit, done: () -> Unit) {
    fun with(n: Particles) = style.copy(particles = n)
    Text("Look", style = MaterialTheme.typography.labelLarge)
    Chips {
        for ((name, preset, color) in Particles.PRESETS) {
            FilterChip(selected = false, onClick = { commit(style.copy(particles = preset.copy(seed = p.seed), color = color)) }, label = { Text(name) })
        }
    }
    Chips {
        for (k in ParticleKind.entries) FilterChip(selected = p.kind == k, onClick = { commit(with(p.copy(kind = k))) }, label = { Text(k.label) })
    }
    ValueSlider("Amount", p.count.toFloat(), 5f..ParticleMath.MAX_COUNT.toFloat(), { "${it.roundToInt()}" }, { live(with(p.copy(count = it.roundToInt()))) }, done, scale = 1f)
    ValueSlider("Size", p.sizeFraction, 0.001f..0.02f, { "${(it * 1000).roundToInt()}" }, { live(with(p.copy(sizeFraction = it))) }, done, scale = 1000f)
    ValueSlider("Speed", p.speed, 0.1f..4f, { "%.1fx".format(it) }, { live(with(p.copy(speed = it))) }, done)
    ValueSlider("Twinkle", p.twinkle, 0f..1f, ::percent, { live(with(p.copy(twinkle = it))) }, done)
    ValueSlider("Softness", p.glow, 0f..1f, ::percent, { live(with(p.copy(glow = it))) }, done)
    ValueSlider("Opacity", style.opacity, 0f..1f, ::percent, { live(style.copy(opacity = it)) }, done)
    Chips { FilterChip(selected = false, onClick = { commit(with(p.copy(seed = p.seed + 1))) }, label = { Text("Shuffle") }) }
}

/** Audio visualizer controls: look, bars, sensitivity, smoothing, thickness and options. Sliders update the preview live. */
@Composable
private fun VizTab(viz: VizStyle, live: (VizStyle) -> Unit, done: () -> Unit, commit: (VizStyle) -> Unit) {
    Text("Look", style = MaterialTheme.typography.labelLarge)
    Chips {
        for (k in VizKind.entries) FilterChip(selected = viz.kind == k, onClick = { commit(viz.copy(kind = k)) }, label = { Text(k.label) })
    }
    ValueSlider("Bars", viz.bands.toFloat(), VizStyle.MIN_BANDS.toFloat()..VizStyle.MAX_BANDS.toFloat(), { "${it.roundToInt()}" }, { live(viz.copy(bands = it.roundToInt())) }, done, scale = 1f)
    ValueSlider("Sensitivity", viz.sensitivity, 0.2f..3f, { "%.1fx".format(it) }, { live(viz.copy(sensitivity = it)) }, done)
    ValueSlider("Smoothing", viz.smoothing, 0f..1f, ::percent, { live(viz.copy(smoothing = it)) }, done)
    ValueSlider("Thickness", viz.thickness, 0.1f..1f, ::percent, { live(viz.copy(thickness = it)) }, done)
    if (viz.kind == VizKind.CIRCLE) ValueSlider("Spin", viz.spin, 0f..10f, { "%.1f".format(it) }, { live(viz.copy(spin = it)) }, done)
    Chips {
        FilterChip(selected = viz.rainbow, onClick = { commit(viz.copy(rainbow = !viz.rainbow)) }, label = { Text("Rainbow") })
        FilterChip(selected = viz.glow, onClick = { commit(viz.copy(glow = !viz.glow)) }, label = { Text("Glow") })
        FilterChip(selected = viz.rounded, onClick = { commit(viz.copy(rounded = !viz.rounded)) }, label = { Text("Rounded") })
    }
    Text("Colours are on the Color tab (top and bottom). It shows the sound of the clip it was added on.", style = MaterialTheme.typography.bodySmall)
}
