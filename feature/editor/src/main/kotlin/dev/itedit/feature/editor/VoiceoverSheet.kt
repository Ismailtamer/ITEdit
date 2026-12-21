package dev.itedit.feature.editor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.itedit.core.media.VoiceRecorder
import dev.itedit.core.project.Voiceover
import kotlinx.coroutines.delay

private enum class VoPhase { IDLE, COUNTDOWN, RECORDING }

/**
 * Voiceover (N-01): 3-2-1 countdown, then records the microphone while the timeline plays from the playhead (so
 * narration can follow the picture). Stop drops the take on a free audio lane at the start point; a take that
 * overlaps another clip goes on a new lane, so earlier takes are never overwritten (punch-in by playhead).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceoverSheet(vm: EditorViewModel, playheadUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context.applicationContext) }
    var phase by remember { mutableStateOf(VoPhase.IDLE) }
    var count by remember { mutableIntStateOf(Voiceover.COUNTDOWN_S) }
    var level by remember { mutableFloatStateOf(0f) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var startUs by remember { mutableLongStateOf(playheadUs) }
    var playVideo by rememberSaveable { mutableStateOf(true) }
    var muteVideo by rememberSaveable { mutableStateOf(true) }
    var takes by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (ok) phase = VoPhase.COUNTDOWN
    }

    fun stop() {
        vm.preview.pause()
        vm.preview.setMuted(false)
        val ref = recorder.stop("Voiceover ${takes + 1}")
        phase = VoPhase.IDLE
        if (ref == null) { error = "That take was too short to keep"; return }
        error = null
        takes++
        vm.addVoiceover(ref, startUs)
    }

    LaunchedEffect(phase) {
        when (phase) {
            VoPhase.COUNTDOWN -> {
                startUs = playheadUs
                for (n in Voiceover.COUNTDOWN_S downTo 1) { count = n; delay(1_000) }
                try {
                    recorder.start()
                } catch (e: Exception) {
                    error = "Couldn't start the microphone: ${e.message}"
                    phase = VoPhase.IDLE
                    return@LaunchedEffect
                }
                if (playVideo) {
                    vm.preview.setMuted(muteVideo)
                    vm.seekTo(startUs)
                    vm.preview.play()
                }
                elapsedMs = 0
                phase = VoPhase.RECORDING
            }
            VoPhase.RECORDING -> {
                val t0 = System.currentTimeMillis()
                while (true) {
                    level = Voiceover.meterFill(recorder.maxAmplitude())
                    elapsedMs = System.currentTimeMillis() - t0
                    delay(50)
                }
            }
            VoPhase.IDLE -> level = 0f
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (recorder.isRecording) {
                vm.preview.pause()
                vm.preview.setMuted(false)
                recorder.cancel()
            }
        }
    }

    StudioSheetFrame(
        title = "Voiceover",
        onDismiss = { if (phase != VoPhase.RECORDING) onDismiss() },
    ) {
            when (phase) {
                VoPhase.IDLE -> {
                    Text(
                        "Records from the playhead (${formatTime(playheadUs)}). Each take lands on an audio lane; " +
                            "overlapping takes get their own lane.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = playVideo, onClick = { playVideo = !playVideo }, label = { Text("Play video while recording") })
                        if (playVideo) {
                            FilterChip(selected = muteVideo, onClick = { muteVideo = !muteVideo }, label = { Text("Mute video sound") })
                        }
                    }
                    if (playVideo && !muteVideo) {
                        Text("Use headphones so the video's sound isn't recorded.", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { if (granted) phase = VoPhase.COUNTDOWN else askMic.launch(Manifest.permission.RECORD_AUDIO) }) {
                            Text(if (takes == 0) "● Record" else "● Record another take")
                        }
                        OutlinedButton(onClick = onDismiss) { Text("Done") }
                    }
                    if (takes > 0) Text("$takes take(s) added.", style = MaterialTheme.typography.bodySmall)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (!granted) Text("Needs microphone permission.", style = MaterialTheme.typography.bodySmall)
                }
                VoPhase.COUNTDOWN -> {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("$count", fontSize = 56.sp, style = MaterialTheme.typography.displayLarge.tabular())
                    }
                    OutlinedButton(onClick = { phase = VoPhase.IDLE }) { Text("Cancel") }
                }
                VoPhase.RECORDING -> {
                    Text("● Recording  ${formatTime(elapsedMs * 1_000)}", color = DeleteRed, style = MaterialTheme.typography.titleSmall.tabular())
                    Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(
                            Modifier.fillMaxWidth(level).fillMaxHeight()
                                .background(if (level > 0.95f) DeleteRed else Color(0xFF43A047)),
                        )
                    }
                    Button(onClick = { stop() }, modifier = Modifier.fillMaxWidth()) { Text("■ Stop & save take") }
                }
            }
    }
}
