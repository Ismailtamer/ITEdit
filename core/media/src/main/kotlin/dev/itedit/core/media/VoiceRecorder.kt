package dev.itedit.core.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import java.io.File
import java.util.UUID

/**
 * Records the microphone to AAC in app storage `files/voiceover` (N-01). One recording at a time; needs the
 * RECORD_AUDIO permission. [stop] returns a [MediaRef] ready for `ImportPlanner.place`.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    val isRecording: Boolean get() = recorder != null

    /** Peak since the last call (0..32767), for the level meter. */
    fun maxAmplitude(): Int = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)

    /**
     * [cleanup] records through the phone's voice-recognition path, which applies the device's own noise suppression
     * and gain control live; off uses the raw microphone.
     */
    fun start(cleanup: Boolean = true) {
        check(recorder == null) { "Already recording" }
        val dir = File(context.filesDir, "voiceover").apply { mkdirs() }
        val out = File(dir, "${UUID.randomUUID()}.m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            r.setAudioSource(if (cleanup) MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(48_000)
            r.setAudioChannels(1)
            r.setAudioEncodingBitRate(128_000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            out.delete()
            throw e
        }
        recorder = r
        file = out
        startedAt = SystemClock.elapsedRealtime()
    }

    /** Stops and returns the take, or null when it was too short to keep (the file is deleted). */
    fun stop(name: String): MediaRef? {
        val r = recorder ?: return null
        val out = file!!
        val elapsedUs = (SystemClock.elapsedRealtime() - startedAt) * 1_000
        recorder = null
        file = null
        val ok = runCatching { r.stop() }.isSuccess // throws when stopped right after start
        r.release()
        if (!ok || !out.exists() || out.length() == 0L) {
            out.delete()
            return null
        }
        val durationUs = runCatching {
            MediaMetadataRetriever().run {
                try {
                    setDataSource(out.absolutePath)
                    extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()?.times(1_000)
                } finally {
                    release()
                }
            }
        }.getOrNull() ?: elapsedUs
        return MediaRef(
            id = out.nameWithoutExtension,
            kind = MediaKind.AUDIO,
            displayName = name,
            originalUri = Uri.fromFile(out).toString(),
            sizeBytes = out.length(),
            durationUs = durationUs,
            audioSampleRate = 48_000,
        )
    }

    /** Stops without keeping anything. */
    fun cancel() {
        val r = recorder ?: return
        recorder = null
        runCatching { r.stop() }
        r.release()
        file?.delete()
        file = null
    }
}
