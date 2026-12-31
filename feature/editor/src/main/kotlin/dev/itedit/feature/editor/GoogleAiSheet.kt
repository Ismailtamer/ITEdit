package dev.itedit.feature.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** A Google AI tool the user's own account can use. [web] is null when no verified web address exists; then the Play page opens. */
internal data class GoogleAiTool(val name: String, val about: String, val packageName: String, val web: String?)

internal object GoogleAiTools {
    val all = listOf(
        GoogleAiTool("Flow", "Make video clips from a prompt or a photo.", "com.google.android.apps.labs.whisk", "https://labs.google/fx/tools/flow"),
        GoogleAiTool("Flow Music", "Make songs and background music.", "com.google.android.apps.labs.reuben", null),
        GoogleAiTool("Gemini", "Make images, and ask for ideas or scripts.", "com.google.android.apps.bard", "https://gemini.google.com"),
    )

    /** Opens the installed app, else the web page (or the Play page when none). Signing in is left to Google's own app or browser. */
    fun open(c: Context, t: GoogleAiTool) {
        val app = c.packageManager.getLaunchIntentForPackage(t.packageName)
        val intent = app ?: Intent(Intent.ACTION_VIEW, Uri.parse(t.web ?: "https://play.google.com/store/apps/details?id=${t.packageName}"))
        runCatching { c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { android.widget.Toast.makeText(c, "Couldn't open ${t.name}", android.widget.Toast.LENGTH_SHORT).show() }
    }
}

/**
 * Shortcuts to Google's AI tools, used with the user's own Google account (no key, no billing in ITEdit).
 * The result comes back through ITEdit's existing share-in (Share > ITEdit) or the Add media picker ([onBringBack]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GoogleAiSheet(onDismiss: () -> Unit, onBringBack: (() -> Unit)?) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Google AI", style = MaterialTheme.typography.titleLarge)
            Text(
                "Opens Google's own apps with your Google account, so your Google AI plan pays. Save or download the result, then bring it into ITEdit.",
                style = MaterialTheme.typography.bodySmall,
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoogleAiTools.all.forEach { t ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(t.name, style = MaterialTheme.typography.titleSmall)
                            Text(t.about, style = MaterialTheme.typography.bodySmall)
                            OutlinedButton({ GoogleAiTools.open(context, t) }) { Text("Open ${t.name}") }
                        }
                    }
                }
                Text(
                    "Shortcut: in the Google app, tap Share on the result and pick ITEdit. It lands in your project.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (onBringBack != null) Button(onBringBack, Modifier.fillMaxWidth()) { Text("Bring the result into this project") }
        }
    }
}
