package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Describe an animated sticker in Arabic or English; the AI picks shapes and motions, it loops here, then goes on the timeline. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnimGenSheet(gen: AnimGenController, onDismiss: () -> Unit) {
    val state by gen.state.collectAsStateWithLifecycle()
    var description by rememberSaveable { mutableStateOf("") }
    var pasted by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current

    ModalBottomSheet(onDismissRequest = { gen.dismiss(); onDismiss() }) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Describe an animation", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Say what you want, e.g. \"a gold star that pops and twinkles\" or \"فرحة: نجوم وقلوب تتطاير\". " +
                        "Your AI engines (AI > Engines) build it from shapes and motions; it has no words inside, so add text as a normal title.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), label = { Text("Describe it") }, minLines = 2)
                when (val s = state) {
                    is AnimGenController.State.Working -> {
                        ProgressLine("Building the animation…", null)
                        OutlinedButton(onClick = gen::dismiss) { Text("Cancel") }
                    }
                    is AnimGenController.State.Paste -> {
                        Text("Copy this, paste it in the Claude app, then paste its reply here.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("ITEdit animation prompt", s.prompt)) }, Modifier.fillMaxWidth()) { Text("Copy prompt") }
                        OutlinedTextField(pasted, { pasted = it }, Modifier.fillMaxWidth(), label = { Text("Claude's reply") }, minLines = 3)
                        OutlinedButton(onClick = { gen.usePasted(pasted) }, Modifier.fillMaxWidth(), enabled = pasted.isNotBlank()) { Text("Use reply") }
                    }
                    is AnimGenController.State.Ready -> {
                        Preview(gen, s.made.key)
                        Text("${s.made.name}, made by ${s.made.via}", style = MaterialTheme.typography.bodySmall)
                    }
                    is AnimGenController.State.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> Unit
                }
            }
            // Pinned so the action is always reachable.
            when (state) {
                is AnimGenController.State.Ready -> {
                    Button(onClick = { gen.addToTimeline(); onDismiss() }, Modifier.fillMaxWidth()) { Text("Add to timeline") }
                    OutlinedButton(onClick = gen::again, Modifier.fillMaxWidth()) { Text("Make another version") }
                }
                is AnimGenController.State.Working -> Unit
                else -> Button(onClick = { gen.generate(description) }, Modifier.fillMaxWidth(), enabled = description.isNotBlank()) { Text("Create animation") }
            }
        }
    }
}

/** The saved animation looping, drawn by the same renderer the timeline and export use. */
@Composable
private fun Preview(gen: AnimGenController, key: String) {
    val frame by produceState<Bitmap?>(null, key) {
        val start = System.nanoTime()
        while (true) {
            withFrameNanos { }
            value = gen.frames.frame(key, (System.nanoTime() - start) / 1000)?.copy(Bitmap.Config.ARGB_8888, false)
        }
    }
    Box(Modifier.fillMaxWidth().height(220.dp).background(Color(0xFF20242E)), contentAlignment = Alignment.Center) {
        frame?.let { Image(it.asImageBitmap(), null, Modifier.height(200.dp)) } ?: Text("…", color = Color(0x88FFFFFF))
    }
}
