package dev.itedit.app

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.feature.editor.ITEditRoot
import dev.itedit.feature.editor.IncomingShare
import dev.itedit.feature.editor.ITEditTheme

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        IncomingShare.handle(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (savedInstanceState == null) IncomingShare.handle(intent)
        val crash = if (savedInstanceState == null) CrashReport.take(this) else null
        setContent {
            ITEditTheme {
                var report by rememberSaveable { mutableStateOf(crash) }
                // The editor starts only after the report is closed, so a crash at launch can't hide its own report.
                if (report == null) ITEditRoot()
                report?.let { text ->
                    AlertDialog(
                        onDismissRequest = { report = null },
                        title = { Text("ITEdit closed unexpectedly last time") },
                        text = {
                            Text(
                                "Copy this report and send it in the chat so the cause can be fixed:\n\n$text",
                                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("ITEdit crash report", text))
                                Toast.makeText(this@MainActivity, "Report copied", Toast.LENGTH_SHORT).show()
                                report = null
                            }) { Text("Copy report") }
                        },
                        dismissButton = { TextButton(onClick = { report = null }) { Text("Close") } },
                    )
                }
            }
        }
    }
}
