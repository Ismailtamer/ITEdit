package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
    onApply: (UpdateItem) -> Unit, onCopied: () -> Unit, onDismiss: () -> Unit,
) {
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Updates", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        RequestBox()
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
                            Text(item.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                TextButton(onClick = {
                                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                                        ClipData.newPlainText("ITEdit update", "Add ${item.title} to ITEdit" + if (item.url.isNotEmpty()) ": ${item.url}" else ""),
                                    )
                                    onCopied()
                                }) { Text("Copy request") }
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

private fun kindLabel(kind: String) = when (kind) {
    UpdateItem.KIND_RELEASE -> "New ITEdit version"
    UpdateItem.KIND_DEPENDENCY -> "Update to a tool ITEdit uses"
    else -> "Suggestion"
}

/** Describe a feature; it goes to the repo as an issue and Claude builds it (needs a GitHub token saved once). */
@Composable
private fun RequestBox() {
    val context = LocalContext.current
    val store = remember { FeatureRequest(context) }
    val scope = rememberCoroutineScope()
    var wish by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    var hasToken by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { hasToken = store.hasToken() }
    val pad = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
    OutlinedTextField(
        wish, { wish = it }, label = { Text("Request a feature") }, placeholder = { Text("Describe what ITEdit should do") },
        modifier = pad, minLines = 2, maxLines = 5,
    )
    if (hasToken == false) {
        OutlinedTextField(
            token, { token = it }, label = { Text("GitHub token (saved once, encrypted)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = pad,
        )
    }
    Button(
        onClick = {
            busy = true
            scope.launch {
                status = runCatching {
                    if (hasToken != true) { store.saveToken(token); hasToken = true; token = "" }
                    store.send(wish.trim()).also { wish = "" }
                    "Sent. Claude builds it and opens a pull request; it arrives as a new version after review and merge."
                }.getOrElse {
                    if (it.message?.startsWith("GitHub refused") == true) { store.forgetToken(); hasToken = false }
                    it.message ?: "Couldn't send. Check the connection."
                }
                busy = false
            }
        },
        enabled = wish.isNotBlank() && !busy && hasToken != null && (hasToken == true || token.isNotBlank()),
        modifier = pad,
    ) { Text(if (busy) "Sending…" else "Send request") }
    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 20.dp))
}
