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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.UpdateItem
import dev.itedit.core.project.UpdatesFeed

/** The Home bell: releases of ITEdit and what it builds on, plus curated suggestions. Tapping an entry opens its page. */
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
        var wish by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(
            wish, { wish = it }, label = { Text("Request a feature") },
            placeholder = { Text("Describe what ITEdit should do") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), minLines = 2, maxLines = 5,
        )
        Button(
            onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText("ITEdit request", "New ITEdit feature request: ${wish.trim()}"),
                )
                onCopied()
                wish = ""
                context.packageManager.getLaunchIntentForPackage("com.anthropic.claude")?.let { runCatching { context.startActivity(it) } }
            },
            enabled = wish.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        ) { Text("Copy request and open Claude") }
        Text(
            "Paste it in the ITEdit chat and it gets built.",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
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
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = item.url.isNotEmpty()) { uri.openUri(item.url) }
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

private fun kindLabel(kind: String) = when (kind) {
    UpdateItem.KIND_RELEASE -> "New ITEdit version"
    UpdateItem.KIND_DEPENDENCY -> "Update to a tool ITEdit uses"
    else -> "Suggestion"
}
