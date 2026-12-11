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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.VideoCodec
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.FfmpegArgs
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
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Export", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (onCover != null) {
                    FilterChip(selected = hasCover, onClick = onCover, label = { Text(if (hasCover) "🖼 Cover set" else "🖼 Set cover") })
                }
            }
            ChipRow("Preset", PRESETS, { it.settings == settings.copy(burnCaptions = true, format = ExportFormat.MP4, loudness = 0) }, { it.label }) {
                onChange(it.settings.copy(burnCaptions = settings.burnCaptions, format = settings.format, loudness = settings.loudness))
            }
            // Clear Social Export: one tap for Facebook/Instagram/TikTok; keeps the current shape when it is a social one.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.social,
                    onClick = {
                        onChange(
                            if (settings.social) settings.copy(social = false, socialDenoise = false)
                            else ExportSettings.clearSocial(settings.aspect).copy(burnCaptions = settings.burnCaptions, loudness = settings.loudness),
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
            ChipRow("Format", ExportFormat.entries, { it == settings.format }, { it.label }) { onChange(settings.copy(format = it)) }
            if (settings.format != ExportFormat.GIF) {
                // N-06: one loudness for the whole export, so clips from different sources play at the same level.
                ChipRow("Loudness", listOf(0) + ExportSettings.LOUDNESS_TARGETS.map { it.first }, { it == settings.loudness }, { lufs ->
                    if (lufs == 0) "As mixed" else "${ExportSettings.LOUDNESS_TARGETS.first { it.first == lufs }.second} $lufs LUFS"
                }) { onChange(settings.copy(loudness = it)) }
            }
            val format = settings.format
            ChipRow("Aspect", AspectRatio.entries, { it == settings.aspect }, { it.label }) {
                onChange(if (settings.social) ExportSettings.clearSocial(it, settings.socialDenoise).copy(burnCaptions = settings.burnCaptions, loudness = settings.loudness) else settings.copy(aspect = it))
            }
            ChipRow("Resolution", ExportSettings.SHORT_SIDES, { it == settings.shortSide }, { if (it == 2160) "4K" else "${it}p" }) {
                onChange(settings.copy(shortSide = it, social = false).withRecommendedBitrate())
            }
            ChipRow("Frame rate", ExportSettings.FRAME_RATES, { it == settings.fps }, { "$it fps" }) {
                onChange(settings.copy(fps = it, social = false).withRecommendedBitrate())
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
            }
            val (w, h) = settings.size
            val mb = settings.estimatedBytes(durationUs) / 1_000_000.0
            Text(
                when (format) {
                    ExportFormat.MP4 -> "$w × $h · ${formatTime(durationUs)} · about ${"%.0f".format(mb)} MB"
                    ExportFormat.WEBM -> "$w × $h · ${formatTime(durationUs)} · VP9 + Opus, converted after rendering"
                    ExportFormat.GIF -> "Up to ${FfmpegArgs.GIF_MAX_SIDE} px, ${minOf(settings.fps, FfmpegArgs.GIF_MAX_FPS)} fps, no sound · ${formatTime(durationUs)}"
                    else -> "Sound only · ${formatTime(durationUs)}"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("Choose where to save") }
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

/** Progress, result and error dialogs for the running export. */
@Composable
internal fun ExportStatusDialog(status: ExportManager.Status, onCancel: () -> Unit, onDismiss: () -> Unit) {
    when (status) {
        ExportManager.Status.Idle -> Unit
        is ExportManager.Status.Running -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Exporting… ${status.percent}%") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { status.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("You can leave the app; the export keeps running.")
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
        )
        is ExportManager.Status.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Export finished") },
            text = {
                val (w, h) = status.used.size
                val note = if (status.used != status.requested) {
                    "\nThe first attempt stalled, so it was saved at a lower resolution."
                } else {
                    ""
                }
                Text("Saved at $w × $h.$note")
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
        is ExportManager.Status.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Export failed") },
            text = { Text(status.reason) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
    }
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
