package dev.itedit.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.subtitle.SrtCodec
import dev.itedit.core.timeline.Timeline

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Scaffold { padding ->
                    BootScreen(Modifier.padding(padding))
                }
            }
        }
    }
}

@Composable
private fun BootScreen(modifier: Modifier = Modifier) {
    // Placeholder until feature:editor lands (Phase 1, task P1-06).
    val emptyTimeline = Timeline.empty()
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("ITEdit", style = MaterialTheme.typography.headlineLarge)
        val context = LocalContext.current
        val versionName = remember {
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                .getOrNull() ?: "dev"
        }
        Text("Build $versionName", style = MaterialTheme.typography.bodyMedium)
        Text("Tracks: ${emptyTimeline.tracks.size} · SRT codec: ${SrtCodec.NAME}")
    }
}
