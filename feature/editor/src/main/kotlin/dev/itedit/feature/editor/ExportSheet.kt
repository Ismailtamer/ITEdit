package dev.itedit.feature.editor

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Slider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.VideoCodec
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.FfmpegArgs
import dev.itedit.core.project.LaneExport
import dev.itedit.core.subtitle.SubtitleFormats
import dev.itedit.core.timeline.TrackKind
import kotlin.math.roundToInt

private data class Preset(val label: String, val settings: ExportSettings)

private val PRESETS = listOf(
    Preset("Reels / Shorts", preset(1080, 30, VideoCodec.H264, AspectRatio.PORTRAIT_9_16)),
    Preset("YouTube 1080p", preset(1080, 30, VideoCodec.H264, AspectRatio.LANDSCAPE_16_9)),
    Preset("4K HEVC", preset(2160, 30, VideoCodec.H265, AspectRatio.LANDSCAPE_16_9)),
    Preset("Small 720p", preset(720, 30, VideoCodec.H264, AspectRatio.LANDSCAPE_16_9)),
)

private fun preset(short: Int, fps: Int, codec: VideoCodec, aspect: AspectRatio) =
    ExportSettings(codec, short, fps, ExportSettings.recommendedBitrate(short, fps, codec), aspect)

/** Re-derive the bitrate whenever a quality-defining option changes, so choices stay sensible. */
private fun ExportSettings.withRecommendedBitrate() = copy(bitrateBps = ExportSettings.recommendedBitrate(shortSide, fps, codec))

/** Export options: presets first, then every knob, with a live size estimate (docs/UX.md). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExportSheet(
    settings: ExportSettings,
    durationUs: Long,
    hasCaptions: Boolean,
    hasHdr: Boolean = false,
    onChange: (ExportSettings) -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit,
    hasCover: Boolean = false,
    onCover: (() -> Unit)? = null,
    lanes: List<LaneExport.Lane> = emptyList(),
    laneId: String? = null,
    onLane: (String?) -> Unit = {},
    onExportCaptions: ((String) -> Unit)? = null,
    hasSecondaryCaptions: Boolean = false,
) {
    val audioLane = lanes.firstOrNull { it.trackId == laneId }?.kind == TrackKind.AUDIO
    StudioSheetFrame(
        title = "Export",
        onDismiss = onDismiss,
        headerActions = {
            if (onCover != null) {
                FilterChip(selected = hasCover, onClick = onCover, label = { Text(if (hasCover) "Cover set" else "Set cover") })
            }
        },
        footer = {
            val (w, h) = settings.size
            val size = if (settings.hasSizeEstimate) " · about ${formatBytes(settings.estimatedBytes(durationUs))}" else ""
            Text(
                when (settings.format) {
                    ExportFormat.MP4 -> "$w × $h · ${formatTime(durationUs)}$size"
                    ExportFormat.WEBM -> "$w × $h · ${formatTime(durationUs)}$size · VP9 + Opus, converted after rendering"
                    ExportFormat.GIF -> "Up to ${FfmpegArgs.GIF_MAX_SIDE} px, ${minOf(settings.fps, FfmpegArgs.GIF_MAX_FPS)} fps, no sound · ${formatTime(durationUs)}"
                    else -> "Sound only · ${formatTime(durationUs)}$size"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("Export") }
        },
    ) {
            if (lanes.size > 1) {
                // Each lane can be exported on its own (an overlay lane becomes a full video, an audio lane a sound file).
                ChipRow("Export", listOf<LaneExport.Lane?>(null) + lanes, { it?.trackId == laneId }, { it?.label ?: "Whole project" }) { onLane(it?.trackId) }
            }
            val audioOnly = !settings.format.video
            if (!audioLane) {
                // Sound-only export in one switch: picks M4A; off returns to MP4. Picture options hide while it is on.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Export audio only", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(checked = audioOnly, onCheckedChange = { on ->
                        onChange(settings.copy(format = if (on) ExportFormat.M4A else ExportFormat.MP4, social = if (on) false else settings.social))
                    })
                }
            }
            if (!audioOnly) {
            ChipRow(
                "Preset",
                PRESETS,
                { p ->
                    p.settings.codec == settings.codec &&
                        p.settings.shortSide == settings.shortSide &&
                        p.settings.fps == settings.fps &&
                        p.settings.bitrateBps == settings.bitrateBps &&
                        p.settings.aspect == settings.aspect &&
                        !settings.social
                },
                { it.label },
            ) {
                onChange(it.settings.copy(burnCaptions = settings.burnCaptions, format = settings.format, loudness = settings.loudness, sharpen = settings.sharpen))
            }
            // Clear Social Export: one tap for Facebook/Instagram/TikTok; keeps the current shape when it is a social one.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.social,
                    onClick = {
                        onChange(
                            if (settings.social) settings.copy(social = false, socialDenoise = false)
                            else ExportSettings.clearSocial(settings.aspect, originalW = settings.originalW, originalH = settings.originalH).copy(burnCaptions = settings.burnCaptions, loudness = settings.loudness),
                        )
                    },
                    label = { Text("✦ Clear Social Export") },
                )
                if (settings.social) {
                    Text("Denoise", style = MaterialTheme.typography.labelLarge)
                    Switch(checked = settings.socialDenoise, onCheckedChange = { onChange(settings.copy(socialDenoise = it)) })
                }
            }
            if (settings.social) {
                Text(
                    "1080p · 30 fps · H.264 High · VBR ${"%.1f".format(settings.bitrateBps / 1e6)} Mbps · Rec. 709 · fast start" +
                        if (settings.socialDenoise) " · grain removed" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            }
            ChipRow("Format", ExportFormat.entries.filter { (if (audioLane || audioOnly) !it.video else true) }, { it == settings.format }, { it.label }) { onChange(settings.copy(format = it)) }
            if (settings.format != ExportFormat.GIF) {
                // N-06: one loudness for the whole export, so clips from different sources play at the same level.
                ChipRow("Loudness", listOf(0) + ExportSettings.LOUDNESS_TARGETS.map { it.first }, { it == settings.loudness }, { lufs ->
                    if (lufs == 0) "As mixed" else "${ExportSettings.LOUDNESS_TARGETS.first { it.first == lufs }.second} $lufs LUFS"
                }) { onChange(settings.copy(loudness = it)) }
            }
            val format = settings.format
            if (!audioOnly) {
            ChipRow("Aspect", AspectRatio.entries.filter { it != AspectRatio.ORIGINAL || settings.originalW > 0 }, { it == settings.aspect }, { it.label }) {
                onChange(if (settings.social) ExportSettings.clearSocial(it, settings.socialDenoise, settings.originalW, settings.originalH).copy(burnCaptions = settings.burnCaptions, loudness = settings.loudness) else settings.copy(aspect = it))
            }
            ChipRow("Resolution", ExportSettings.SHORT_SIDES, { it == settings.shortSide }, { if (it == 2160) "4K" else "${it}p" }) {
                onChange(settings.copy(shortSide = it, social = false).withRecommendedBitrate())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sharpen detail (helps when upscaling)", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Switch(checked = settings.sharpen, onCheckedChange = { onChange(settings.copy(sharpen = it)) })
            }
            ChipRow("Frame rate", ExportSettings.FRAME_RATES, { it == settings.fps }, { "$it fps" }) {
                onChange(settings.copy(fps = it, social = false).withRecommendedBitrate())
            }
            }
            if (format == ExportFormat.MP4) {
                ChipRow("Codec", VideoCodec.entries, { it == settings.codec }, { if (it == VideoCodec.H264) "H.264" else "HEVC" }) {
                    onChange(settings.copy(codec = it, social = false, hdr = settings.hdr && it == VideoCodec.H265).withRecommendedBitrate())
                }
            }
            if (format == ExportFormat.MP4 || format == ExportFormat.WEBM) {
                val mbps = settings.bitrateBps / 1_000_000f
                Text("Bitrate ${"%.1f".format(mbps)} Mbps", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = mbps,
                    onValueChange = { onChange(settings.copy(bitrateBps = (it * 1_000_000).roundToInt(), social = false)) },
                    valueRange = MIN_MBPS..MAX_MBPS,
                )
            }
            if (hasHdr && format == ExportFormat.MP4) {
                // N-41: HDR/10-bit sources can stay HDR (16-bit float pipeline, 10-bit HEVC) instead of tone-mapping.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Keep HDR (10-bit HEVC)", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(checked = settings.hdr, onCheckedChange = { on ->
                        onChange(if (on) settings.copy(hdr = true, codec = VideoCodec.H265, social = false).withRecommendedBitrate() else settings.copy(hdr = false))
                    })
                }
                if (settings.hdr) {
                    Text(
                        "No banding on HDR/Log clips. Looks, tone sliders and vignette are left out in HDR; if the phone " +
                            "can't encode 10-bit, the export falls back to SDR.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (hasCaptions) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Burn in captions", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(checked = settings.burnCaptions, onCheckedChange = { onChange(settings.copy(burnCaptions = it)) })
                }
                if (onExportCaptions != null) {
                    // Captions as a separate text file: pick a format, then where to save it.
                    Text("Save captions as a file", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((ext, _) in SubtitleFormats.EXPORTS) {
                            OutlinedButton(onClick = { onExportCaptions(ext) }) { Text(".$ext") }
                        }
                        if (hasSecondaryCaptions) {
                            OutlinedButton(onClick = { onExportCaptions("bilingual-srt") }) { Text("Bilingual .srt") }
                            OutlinedButton(onClick = { onExportCaptions("bilingual-ass") }) { Text("Bilingual .ass") }
                        }
                    }
                }
            }
    }
}

@Composable
private fun <T> ChipRow(label: String, items: List<T>, selected: (T) -> Boolean, text: (T) -> String, onPick: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            FilterChip(selected = selected(item), onClick = { onPick(item) }, label = { Text(text(item)) })
        }
    }
}

/** Progress, result and error dialogs for the running export (VN-style: big percent, time left, cancel; share/open when done). */
@Composable
internal fun ExportStatusDialog(status: ExportManager.Status, onCancel: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    when (status) {
        ExportManager.Status.Idle -> Unit
        is ExportManager.Status.Running -> {
            val started = remember { System.currentTimeMillis() }
            val now by produceState(System.currentTimeMillis()) { while (true) { delay(1000); value = System.currentTimeMillis() } }
            val elapsed = now - started
            val left = if (status.percent >= 3) elapsed * (100 - status.percent) / status.percent / 1000 else -1L
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Exporting") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text("${status.percent}%", style = MaterialTheme.typography.displayMedium)
                        LinearProgressIndicator(progress = { status.percent / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(
                            if (left >= 0) "About ${if (left >= 60) "${left / 60} min " else ""}${left % 60} s left" else "Starting…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text("You can leave the app; the export keeps running.", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = onCancel) { Text("Cancel export") } },
            )
        }
        is ExportManager.Status.Done -> {
            val (w, h) = status.used.size
            val format = status.requested.format
            val bytes = remember(status.destination) {
                runCatching { context.contentResolver.openAssetFileDescriptor(status.destination, "r")?.use { it.length } }.getOrNull()
                    ?.takeIf { it > 0 }
            }
            val note = if (status.used != status.requested) "\nThe first attempt stalled, so it was saved at a lower resolution." else ""
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Export finished ✓") },
                text = {
                    val detail = (if (format.video) "$w × $h" else format.label) + (bytes?.let { " · ${formatBytes(it)}" } ?: "")
                    Text("Saved: $detail.$note")
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType(format.mimeType)
                                .putExtra(Intent.EXTRA_STREAM, status.destination)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }) { Text("Share") }
                        TextButton(onClick = {
                            val view = Intent(Intent.ACTION_VIEW).setDataAndType(status.destination, format.mimeType)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(view) }
                        }) { Text("Open") }
                    }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
            )
        }
        is ExportManager.Status.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Export failed") },
            text = { Text(status.reason) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
    }
}

/** "12.3 MB", "850 KB". */
internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    else -> "%d KB".format(maxOf(1L, bytes / 1000))
}

private const val MIN_MBPS = 2f
private const val MAX_MBPS = 80f

/** Like CreateDocument, but the MIME type is picked per launch (MP4, WebM, GIF, MP3, WAV): (file name, MIME type). */
internal class CreateTypedDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}
