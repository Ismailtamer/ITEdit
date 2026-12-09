package dev.itedit.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.WaveformCache
import dev.itedit.core.project.Mixer
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.math.roundToInt

/**
 * Mixer (P2-19): one strip per lane that plays sound, with a level meter at the playhead, a dB fader, and
 * mute (M) and solo (S). Meters read the cached waveforms, so they follow scrubbing as well as playback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MixerSheet(
    vm: EditorViewModel,
    doc: ProjectDocument,
    playable: ProjectDocument,
    playheadUs: Long,
    waveforms: WaveformCache,
    onDismiss: () -> Unit,
) {
    val tracks = doc.timeline.tracks.filter { it.kind in Edits.MIXABLE && !it.muted }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Mixer", style = MaterialTheme.typography.titleLarge)
            if (tracks.isEmpty()) Text("Add a clip with sound to mix it.")
            var videoN = 0
            var overlayN = 0
            var audioN = 0
            tracks.forEach { track ->
                val name = when (track.kind) {
                    TrackKind.VIDEO -> if (videoN++ == 0) "Main video" else "Video ${videoN}"
                    TrackKind.OVERLAY -> "Overlay ${++overlayN}"
                    else -> "Audio ${++audioN}"
                }
                val gain = Mixer.laneGain(track, doc.timeline.tracks)
                val peak = track.clips.maxOfOrNull { clip ->
                    val media = playable.mediaById(clip.mediaId) ?: return@maxOfOrNull 0f
                    val wf = waveforms.get(media) ?: return@maxOfOrNull 0f
                    Mixer.clipPeak(clip, playheadUs, wf, gain)
                } ?: 0f
                LaneStrip(vm, track, name, Mixer.meterDb(peak))
            }
        }
    }
}

@Composable
private fun LaneStrip(vm: EditorViewModel, track: Track, name: String, levelDb: Float) {
    var drag by remember(track.id, track.gainDb) { mutableFloatStateOf(track.gainDb) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text("${if (drag > 0) "+" else ""}${(drag * 10).roundToInt() / 10f} dB", style = MaterialTheme.typography.labelMedium)
            FilterChip(
                selected = track.audioMuted,
                onClick = { vm.edit { Edits.setTrackMix(it, track.id, track.gainDb, track.solo, !track.audioMuted) } },
                label = { Text("M") },
            )
            FilterChip(
                selected = track.solo,
                onClick = { vm.edit { Edits.setTrackMix(it, track.id, track.gainDb, !track.solo, track.audioMuted) } },
                label = { Text("S") },
            )
        }
        Meter(levelDb)
        Slider(
            value = drag,
            onValueChange = { drag = (it * 2).roundToInt() / 2f },
            onValueChangeFinished = { vm.edit { Edits.setTrackMix(it, track.id, drag, track.solo, track.audioMuted) } },
            valueRange = Track.MIN_GAIN_DB..Track.MAX_GAIN_DB,
        )
    }
}

/** Horizontal peak meter: green to -12 dB, yellow to -3 dB, red above. */
@Composable
private fun Meter(db: Float) {
    val fraction = Mixer.meterFraction(db)
    val color = when {
        db > -3f -> Color(0xFFE53935)
        db > -12f -> Color(0xFFFDD835)
        else -> Color(0xFF43A047)
    }
    Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color))
    }
}
