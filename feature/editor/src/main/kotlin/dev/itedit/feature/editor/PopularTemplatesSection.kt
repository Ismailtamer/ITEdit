package dev.itedit.feature.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.PopularLooks
import dev.itedit.core.timeline.Clip
import kotlinx.coroutines.launch

/**
 * "Popular templates" in the effects sheet: looks of trending video styles (tributes, quotes, speeches, memories,
 * spiritual and inspirational first) built from ITEdit's own colour, effects and transitions. Update makes a new one
 * from a video link or an uploaded video; what ITEdit cannot do yet can be requested from Claude or Antigravity
 * (the request names the look in words and carries the link, never the video itself).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PopularTemplatesSection(vm: EditorViewModel, clip: Clip) {
    LaunchedEffect(Unit) { vm.loadPresets() }
    val presets by vm.presets.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val request = remember { RequestState(context, scope) }
    var updating by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<LookFinder.Result?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun analyse(uri: Uri, label: String, link: String) {
        busy = true; error = null; result = null; source = link
        scope.launch {
            runCatching { LookFinder.analyse(context, uri, label) }
                .onSuccess { result = it; vm.addPopularLook(it.preset) }
                .onFailure { error = it.message ?: "Couldn't analyse that video" }
            busy = false
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { analyse(it, "My video look", "") }
    }

    Text("Popular templates", style = MaterialTheme.typography.titleMedium)
    Text(
        "Looks of trending videos, tributes, quotes, speeches, memories and inspirational ones first. Only the look is matched, not the footage or music.",
        style = MaterialTheme.typography.bodySmall,
    )
    Button(onClick = { updating = !updating }) { Text("Update") }
    if (updating) {
        Text("Make a new look from a video: paste its link or upload it. It is measured on the phone; with a Gemini key it is also described.", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showLink = true }, enabled = !busy) { Text("Paste a link") }
            OutlinedButton(onClick = { pick.launch("video/*") }, enabled = !busy) { Text("Upload a video") }
        }
        if (busy) Text("Analysing…", style = MaterialTheme.typography.labelMedium)
        error?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error) }
        result?.let { r ->
            Text(
                "Added \"${r.preset.name}\" (${r.preset.summary}), made " + if (r.usedAi) "with Gemini." else "from frame measurements on the phone (add a Gemini key in AI tools for a closer match).",
                style = MaterialTheme.typography.labelMedium,
            )
            if (r.missing.isNotEmpty()) {
                Text("ITEdit can't do these yet: ${r.missing.joinToString("; ")}.", style = MaterialTheme.typography.labelMedium)
                RequestBox(
                    request,
                    "Add to ITEdit so it can recreate the \"${r.preset.name.removePrefix(PopularLooks.PREFIX)}\" video look: ${r.missing.joinToString("; ")}." +
                        if (source.isNotEmpty()) "\nReference video: $source" else "",
                )
            }
        }
    }
    for (p in presets.filter { PopularLooks.isPopular(it.name) }) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name.removePrefix(PopularLooks.PREFIX), style = MaterialTheme.typography.labelLarge)
                Text(p.summary, style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = { vm.applyPreset(clip.id, p, wholeTrack = false) }) { Text("Apply") }
            TextButton(onClick = { vm.applyPreset(clip.id, p, wholeTrack = true) }) { Text("Track") }
            if (!PopularLooks.isBuiltIn(p.name)) DeleteButton { vm.deletePreset(p.name) }
        }
    }
    if (showLink) LinkSheet(
        initialLink = "", onDismiss = { showLink = false }, onLink = { pasted = it },
        onFiles = { files -> showLink = false; files.firstOrNull()?.let { analyse(it, "Video look", pasted) } },
    )
}
