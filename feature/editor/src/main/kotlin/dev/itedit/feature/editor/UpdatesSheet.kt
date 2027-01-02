package dev.itedit.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.UpdateItem
import dev.itedit.core.project.UpdatesFeed

/** The Home bell: releases of ITEdit and what it builds on, plus curated suggestions. Tapping an entry opens its details: brief, size, what it means, options, action item and the GitHub link. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdatesSheet(
    items: List<UpdateItem>, seen: String, applying: Pair<String, Int>?, installedBuild: Long,
    onApply: (UpdateItem) -> Unit, onDismiss: () -> Unit,
) {
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val request = remember { RequestState(context, scope) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Updates", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        RequestBox(request)
        HorizontalDivider(Modifier.padding(top = 8.dp))
        if (items.isEmpty()) {
            Text(
                "Nothing yet. New releases and suggestions show up here when you're online.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp),
            )
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            items(items, key = { it.id }) { item ->
                val unread = item.date > seen
                var open by rememberSaveable(item.id) { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clickable { open = !open }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape)
                        .background(if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            kindLabel(item.kind) + if (item.date.length >= 10) " · ${item.date.take(10)}" else "",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        )
                        if (item.body.isNotBlank()) {
                            Text(
                                if (open) item.body else briefBody(item.body), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (open) Int.MAX_VALUE else 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        val stale = item.apply == UpdateItem.APPLY_APK && UpdatesFeed.releaseNumber(item.id.substringAfter('#')) <= installedBuild
                        if (open) {
                            if (item.details.isNotBlank()) Text(item.details, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                            DetailLine("Size", item.size.ifBlank { "not known" })
                            DetailLine("What it means", item.impact.ifBlank { "not checked yet" })
                            if (item.options.isNotEmpty() && !stale) DetailLine("Options", item.options.joinToString(" · "))
                            if (item.action.isNotBlank() && !stale) DetailLine("Action Item", item.action)
                            if (item.url.isNotEmpty()) TextButton(onClick = { uri.openUri(item.url) }) { Text("Open on GitHub") }
                        } else {
                            Text("Tap for details", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val busy = applying?.first == item.id
                        val newer = item.apply != UpdateItem.APPLY_APK || UpdatesFeed.releaseNumber(item.id.substringAfter('#')) > installedBuild
                        when {
                            item.apply.isNotEmpty() && newer -> Button(
                                onClick = { onApply(item) }, enabled = applying == null, modifier = Modifier.padding(top = 8.dp),
                            ) {
                                Text(
                                    when {
                                        busy -> if (applying!!.second >= 0) "Downloading ${applying.second}%" else "Downloading…"
                                        item.apply == UpdateItem.APPLY_APK -> "Update ITEdit"
                                        else -> "Add to ITEdit"
                                    },
                                )
                            }
                            item.apply == UpdateItem.APPLY_APK -> Text("Installed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            item.kind != UpdateItem.KIND_RELEASE -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Needs a new ITEdit build", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { request.send("Add ${item.title} to ITEdit" + if (item.url.isNotEmpty()) ": ${item.url}" else "") },
                                    enabled = !request.busy,
                                ) { Text("Send to ${request.builderName}") }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, text: String) {
    Text(
        buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("$label: ") }; append(text) },
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
    )
}

/** Collapsed view of an entry: just what changed. Drops headings (#), links and bare URLs. */
internal fun briefBody(body: String): String = body.lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .map { it.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), "").trim() }
    .filter { it.isNotEmpty() }
    .joinToString("\n")

private fun kindLabel(kind: String) = when (kind) {
    UpdateItem.KIND_RELEASE -> "New ITEdit version"
    UpdateItem.KIND_DEPENDENCY -> "Update to a tool ITEdit uses"
    else -> "Suggestion"
}

/** Describe a feature; it goes to the repo as an issue and the chosen builder makes a pull request (needs a GitHub token saved once). */
@Composable
internal fun RequestBox(r: RequestState, initial: String = "") {
    var wish by rememberSaveable(initial) { mutableStateOf(initial) }
    val pad = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
    OutlinedTextField(
        wish, { wish = it }, label = { Text("Request a feature") }, placeholder = { Text("Describe what ITEdit should do") },
        modifier = pad, minLines = 2, maxLines = 5,
    )
    BuilderChoice(r)
    if (r.hasToken == false || r.replacing) {
        OutlinedTextField(
            r.token, { r.token = it }, label = { Text(if (r.replacing) "New GitHub token" else "GitHub token (saved once, encrypted)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = pad,
        )
        Button(onClick = { r.saveToken() }, enabled = r.token.isNotBlank(), modifier = pad) { Text("Save token") }
    } else if (r.hasToken == true) {
        Row(pad, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("GitHub token saved ✓", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { r.replacing = true }) { Text("Replace") }
        }
    }
    Button(
        onClick = { r.send(wish) { wish = "" } },
        enabled = wish.isNotBlank() && !r.busy && r.hasToken == true,
        modifier = pad,
    ) { Text(if (r.busy) "Sending…" else "Send to ${r.builderName}") }
    if (r.status.isNotEmpty()) Text(r.status, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 20.dp))
}

/** Claude builds by default; Antigravity is alternative 1. */
@Composable
private fun BuilderChoice(r: RequestState) {
    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Built by", style = MaterialTheme.typography.labelMedium)
        FilterChip(!r.antigravity, { r.antigravity = false }, label = { Text("Claude") })
        FilterChip(r.antigravity, { r.antigravity = true }, label = { Text("Antigravity") })
    }
}
