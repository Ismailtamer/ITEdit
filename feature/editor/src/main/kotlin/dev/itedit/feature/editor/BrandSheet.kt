package dev.itedit.feature.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.BrandLogo
import dev.itedit.core.project.Branding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** Brand colors (P3-08a), offered first in every color picker. Kept current by [EditorViewModel]. */
internal object BrandColors {
    val colors = MutableStateFlow<List<Int>>(emptyList())
}

/**
 * Brand kit (P3-08a): logos (PNG, JPG, WebP or SVG) that land as logo layers at their saved spot, look and
 * animation, and brand colors entered as #hex or R, G, B, picked from a logo with the eyedropper, or taken from a
 * logo's main colors.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrandSheet(vm: EditorViewModel, onAdded: () -> Unit, onDismiss: () -> Unit, placing: Boolean = true) {
    LaunchedEffect(Unit) { vm.loadBrandKit() }
    val kit by vm.brandKit.collectAsState()
    val suggested by vm.logoColors.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importLogo) }
    val pickCredit = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importCredit) }
    var wholeVideo by rememberSaveable { mutableStateOf(true) }
    var dropperKey by rememberSaveable { mutableStateOf<String?>(null) }
    var input by rememberSaveable { mutableStateOf("") }
    var making by rememberSaveable { mutableStateOf(false) }
    var logoText by rememberSaveable { mutableStateOf("") }
    var logoColor by rememberSaveable { mutableStateOf(0xFFFFFFFF.toInt()) }
    var logoBold by rememberSaveable { mutableStateOf(true) }
    val parsed = Branding.parseColor(input)
    fun addColor(c: Int) {
        if (c !in kit.colors) vm.setBrandKit(kit.copy(colors = kit.colors + c))
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp)) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(if (placing) "Brand kit" else "Branding", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Logos", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (placing) {
                    Text("Whole video", style = MaterialTheme.typography.labelMedium)
                    Switch(wholeVideo, { wholeVideo = it }, Modifier.padding(start = 6.dp))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (logo in kit.logos) {
                    LogoTile(vm, logo, onAdd = { if (placing) { vm.addLogo(logo, wholeVideo); onAdded() } }, onRemove = {
                        vm.setBrandKit(kit.copy(logos = kit.logos - logo))
                    })
                }
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Color.Gray, RoundedCornerShape(10.dp))
                        .clickable { pick.launch(arrayOf("image/png", "image/jpeg", "image/webp", "image/svg+xml", "image/*")) },
                    contentAlignment = Alignment.Center,
                ) { Text("＋\nImport logo", style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Color.Gray, RoundedCornerShape(10.dp)).clickable { making = !making },
                    contentAlignment = Alignment.Center,
                ) { Text("Aa\nText logo", style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
            if (kit.logos.isEmpty()) Text("Import a logo or type one once; it is kept for every project." + if (placing) " Tap a logo to add it." else "", style = MaterialTheme.typography.bodySmall)
            if (making) {
                OutlinedTextField(
                    value = logoText, onValueChange = { logoText = it }, label = { Text("Logo text (any language)") },
                    modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 3,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Colour", style = MaterialTheme.typography.labelLarge)
                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Color(logoColor)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(6.dp)))
                    PickerSwatch(logoColor) { logoColor = it }
                    Text(Branding.hex(logoColor), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                    FilterChip(selected = logoBold, onClick = { logoBold = !logoBold }, label = { Text("Bold") })
                }
                if (kit.colors.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in kit.colors) Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(Color(c)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(6.dp)).clickable { logoColor = c or 0xFF000000.toInt() })
                }
            }

            Text("Credit video", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = false, onClick = { pickCredit.launch(arrayOf("video/*", "image/*")) }, label = { Text(if (kit.credit == null) "＋ Import intro/outro" else "Replace: ${kit.credit?.name}") })
                if (kit.credit != null) {
                    FilterChip(selected = false, onClick = { vm.addCredit(intro = true); onAdded() }, label = { Text("Add as intro") })
                    FilterChip(selected = false, onClick = { vm.addCredit(intro = false); onAdded() }, label = { Text("Add as outro") })
                    TextButton(onClick = { vm.setBrandKit(kit.copy(credit = null)) }) { Text("Remove") }
                }
            }
            Text("Brand colors", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in kit.colors) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(Color(c)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(8.dp)).clickable { input = Branding.hex(c) })
                        Text(Branding.hex(c), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        DeleteMark(16.dp, Modifier.clickable { vm.setBrandKit(kit.copy(colors = kit.colors - c)) })
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("#hex or R, G, B") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    leadingIcon = { Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(parsed?.let(::Color) ?: Color.Transparent).border(1.dp, Color.Gray, RoundedCornerShape(4.dp))) },
                    supportingText = { Text(parsed?.let { "${Branding.hex(it)}  ·  RGB ${Branding.rgb(it)}" } ?: if (input.isBlank()) "e.g. #1E90FF or 30, 144, 255" else "Not a color") },
                )
                TextButton(onClick = { parsed?.let { addColor(it); input = "" } }, enabled = parsed != null) { Text("Add") }
            }
            if (suggested.isNotEmpty()) {
                Text("From your logo", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in suggested.filter { it !in kit.colors }) {
                        FilterChip(selected = false, onClick = { addColor(c) }, label = { Text("+ ${Branding.hex(c)}") }, leadingIcon = {
                            Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(Color(c)))
                        })
                    }
                }
            }
            if (kit.logos.isNotEmpty()) {
                Text("Eyedropper: tap a color on a logo", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (logo in kit.logos) FilterChip(selected = dropperKey == logo.key, onClick = { dropperKey = logo.key }, label = { Text(logo.name, maxLines = 1) })
                }
                val key = dropperKey ?: kit.logos.first().key
                Eyedropper(vm, key) { input = Branding.hex(it) }
            }
        }
        if (making) Button(
            onClick = { vm.createTextLogo(logoText, logoColor, logoBold); logoText = ""; making = false },
            enabled = logoText.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) { Text("Save text logo") }
        }
    }
}

@Composable
private fun rememberLogo(vm: EditorViewModel, key: String): Bitmap? =
    produceState<Bitmap?>(null, key) { value = withContext(Dispatchers.IO) { vm.brand.logo(key) } }.value

@Composable
internal fun LogoTile(vm: EditorViewModel, logo: BrandLogo, onAdd: () -> Unit, onRemove: () -> Unit) {
    val bitmap = rememberLogo(vm, logo.key)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(84.dp)) {
        Box(
            Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)).background(Checker).clickable(onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let { Image(it.asImageBitmap(), logo.name, Modifier.size(72.dp), contentScale = ContentScale.Fit) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(logo.name, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            DeleteMark(16.dp, Modifier.clickable(onClick = onRemove))
        }
    }
}

/** The logo shown large; a tap reads the color under the finger. */
@Composable
private fun Eyedropper(vm: EditorViewModel, key: String, onColor: (Int) -> Unit) {
    val bitmap = rememberLogo(vm, key) ?: return
    val ratio = bitmap.width.toFloat() / bitmap.height
    Box(Modifier.fillMaxWidth().height(140.dp).background(Checker), contentAlignment = Alignment.Center) {
        Image(
            bitmap.asImageBitmap(), null,
            Modifier.height(140.dp).width((140 * ratio).coerceAtMost(320f).dp).pointerInput(bitmap) {
                detectTapGestures { p ->
                    val x = (p.x / size.width * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                    val y = (p.y / size.height * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                    val c = bitmap.getPixel(x, y)
                    if (c ushr 24 > 0) onColor(c or 0xFF000000.toInt())
                }
            },
            contentScale = ContentScale.FillBounds,
        )
    }
}

/** Mid grey, so white and black logos both show. */
private val Checker = Color(0xFF6B7080)
