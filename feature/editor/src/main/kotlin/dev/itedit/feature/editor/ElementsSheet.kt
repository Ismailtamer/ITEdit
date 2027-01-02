package dev.itedit.feature.editor

import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import dev.itedit.core.media.TitleRenderer
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.TitleAnim
import dev.itedit.core.project.TitleLayer
import dev.itedit.core.timeline.ClipProps
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.Elements
import dev.itedit.core.project.TitleShape

/**
 * Elements picker (P3-06c, P3-06e): text templates (English and Arabic), animated emoji, 3D emoji, icons, shapes
 * and Arabic ornaments from the online catalog, plus the classic built-in set. Everything lands at the playhead on a
 * text lane; pictures download on first use and work offline after that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ElementsSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    val lib = vm.elements
    val catalog by lib.catalog.collectAsState()
    var section by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var offline by remember { mutableStateOf(false) }
    var showBrand by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadBrandKit() }
    if (showBrand) BrandSheet(vm, onAdded = { showBrand = false; onDismiss() }, onDismiss = { showBrand = false })
    LaunchedEffect(Unit) { offline = !lib.load() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Elements", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (offline) Text("Offline: showing saved items", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val pickGif = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) { vm.addGifSticker(uri); onDismiss() }
            }
            TextButton(onClick = { pickGif.launch("image/gif") }) { Text("🎞 Add your own animated GIF") }
            TextButton(onClick = { vm.addParticles(); onDismiss() }) { Text("✨ Particles: gold dust, fireflies, snow, embers") }
            TextButton(onClick = { vm.addVisualizer(); onDismiss() }) { Text("🎚 Audio visualizer: bars, wave, circle that move with the sound") }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search stickers, icons, emoji… / ابحث") },
            )
            val c = catalog
            val current = section ?: c?.sections?.firstOrNull()?.id ?: CLASSIC
            if (query.isBlank()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (sec in c?.sections.orEmpty()) {
                    val label = if (sec.id.startsWith(ElementCatalog.ARABIC) && sec.nameAr.isNotEmpty()) "${sec.nameAr} · ${sec.name}" else sec.name
                    FilterChip(selected = sec.id == current, onClick = { section = sec.id }, label = { Text(label) })
                }
                FilterChip(selected = current == CLASSIC, onClick = { section = CLASSIC }, label = { Text("Classic") })
                FilterChip(selected = current == LOGOS, onClick = { section = LOGOS }, label = { Text("Logos") })
            }
            val sec = c?.sections?.firstOrNull { it.id == current }
            when {
                query.isBlank() && current == LOGOS -> LogoSection(vm, onDismiss) { showBrand = true }
                c == null -> Text("Loading…")
                query.isNotBlank() -> StickerGrid(vm, c, c.search(query), onDismiss)
                current == CLASSIC -> ClassicGrid(vm, onDismiss)
                sec?.templates == true -> TemplateGrid(vm, c.templates(current), onDismiss)
                else -> StickerGrid(vm, c, c.items(current), onDismiss)
            }
            if (c != null) Text(
                "Credits: " + c.credits.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val CLASSIC = "classic"
private const val LOGOS = "logos"

/** The saved brand-kit logos (P3-08): tap to add at the playhead; the kit sheet imports, types and edits them. */
@Composable
private fun LogoSection(vm: EditorViewModel, onDismiss: () -> Unit, onManage: () -> Unit) {
    val kit by vm.brandKit.collectAsState()
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (logo in kit.logos) LogoTile(vm, logo, onAdd = { vm.addLogo(logo, false); onDismiss() }, onRemove = { vm.setBrandKit(kit.copy(logos = kit.logos - logo)) })
    }
    if (kit.logos.isEmpty()) Text("No saved logos yet. Import one or type one, and it is kept for every project.", style = MaterialTheme.typography.bodySmall)
    Button(onClick = onManage, modifier = Modifier.fillMaxWidth()) { Text("Import or create a logo, brand colours") }
}

@Composable
private fun StickerGrid(vm: EditorViewModel, catalog: ElementCatalog, items: List<ElementCatalog.Item>, onDismiss: () -> Unit) {
    if (items.isEmpty()) return Text("Nothing found", Modifier.padding(16.dp))
    LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.height(320.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(items, key = { it.key }) { item ->
            val tint = catalog.source(item.s)?.tint == true
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A3040))
                    .clickable { vm.addSticker(item); onDismiss() },
                contentAlignment = Alignment.Center,
            ) { StickerThumb(vm.elements, item.key, tint) }
        }
    }
}

@Composable
private fun StickerThumb(lib: ElementLibrary, key: String, tint: Boolean) {
    val ready by produceState(lib.isReady(key), key) { value = lib.ensure(key) }
    val bitmap = remember(key, ready) { if (ready) lib.frames.frame(key, 600_000)?.copy(Bitmap.Config.ARGB_8888, false) else null }
    if (bitmap == null) Text("…", color = Color(0x88FFFFFF))
    else Image(
        bitmap.asImageBitmap(), null, Modifier.size(48.dp), contentScale = ContentScale.Fit,
        colorFilter = if (tint) ColorFilter.tint(Color.White) else null,
    )
    if (ElementCatalog.isAnimated(key)) Box(Modifier.fillMaxSize().padding(3.dp), contentAlignment = Alignment.TopEnd) {
        Text("▶", fontSize = 8.sp, color = Color(0xCCFFFFFF))
    }
}

@Composable
private fun TemplateGrid(vm: EditorViewModel, templates: List<ElementCatalog.Template>, onDismiss: () -> Unit) {
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.height(340.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(templates, key = { it.id }) { t ->
            val face by produceState<Typeface?>(null, t.id) { value = vm.elements.previewFont(t) }
            val layer = remember(t) {
                val st = t.style.copy(animIn = TitleAnim.NONE, animOut = TitleAnim.NONE, sizeFraction = (t.style.sizeFraction * 2.2f).coerceAtMost(0.34f))
                listOf(TitleLayer(0, 3_000_000, 0, ClipProps(), st))
            }
            Canvas(
                Modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF3A4256), Color(0xFF161A22))))
                    .clickable { vm.addTemplate(t); onDismiss() },
            ) {
                drawIntoCanvas { c -> TitleRenderer.draw(c.nativeCanvas, size.width.toInt(), size.height.toInt(), layer, 1_500_000) { face } }
            }
        }
    }
}

@Composable
private fun ClassicGrid(vm: EditorViewModel, onDismiss: () -> Unit) {
    var category by rememberSaveable { mutableStateOf(Elements.Category.EMOJI) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (c in Elements.Category.entries) FilterChip(selected = c == category, onClick = { category = c }, label = { Text(c.label) })
    }
    LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.height(280.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(Elements.of(category), key = { it.name }) { e ->
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A3040))
                    .clickable { vm.addTitle(e.style); onDismiss() },
                contentAlignment = Alignment.Center,
            ) { ElementThumb(e) }
        }
    }
}

@Composable
private fun ElementThumb(e: Elements.Element) {
    val s = e.style
    val block = s.blocks.firstOrNull()
    when {
        block != null && s.text.isBlank() -> {
            val c = Color(block.color)
            when (block.shape) {
                TitleShape.BAR -> Box(Modifier.size(48.dp, if (block.sizeFraction > 0.03f) 14.dp else 6.dp).clip(RoundedCornerShape(50)).background(c))
                TitleShape.CIRCLE -> Box(Modifier.size(if (block.sizeFraction > 0.1f) 40.dp else 16.dp).clip(CircleShape).background(c))
                TitleShape.LINE -> Box(Modifier.size(48.dp, 3.dp).background(c))
                TitleShape.FRAME -> Box(Modifier.size(40.dp).border(3.dp, c))
                else -> Box(Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(c))
            }
        }
        s.boxColor != null -> Text(
            s.shownText, color = Color(s.color), fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(s.boxColor!!)).padding(horizontal = 6.dp, vertical = 3.dp),
        )
        else -> Text(s.text, fontSize = 30.sp)
    }
}
