package dev.itedit.core.ffmpeg

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.FfmpegArgs
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Runs FFmpeg commands off the main thread. One command at a time, cancellable with the calling coroutine. */
object Ffmpeg {

    /**
     * Runs [args]. [durationUs] is the expected output length, used for [onProgress] (0..1, FFmpeg's thread).
     * Throws [IOException] with the last log lines when FFmpeg fails.
     */
    suspend fun run(args: List<String>, durationUs: Long, onProgress: (Float) -> Unit = {}) {
        suspendCancellableCoroutine { cont ->
            val session = FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                { s ->
                    val code = s.returnCode
                    when {
                        ReturnCode.isSuccess(code) -> cont.resume(Unit)
                        ReturnCode.isCancel(code) -> cont.cancel()
                        else -> {
                            val tail = s.allLogsAsString.orEmpty().lines().filter { it.isNotBlank() }.takeLast(3).joinToString(" | ")
                            cont.resumeWithException(IOException("FFmpeg failed ($code): $tail"))
                        }
                    }
                },
                null,
                { stats -> onProgress(FfmpegArgs.progress(stats.time, durationUs)) },
            )
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }
    }

    /** Converts the rendered MP4 [input] into [format] at [output]. */
    suspend fun convert(
        input: File,
        output: File,
        format: ExportFormat,
        settings: ExportSettings,
        durationUs: Long,
        onProgress: (Float) -> Unit,
    ) {
        output.delete()
        run(FfmpegArgs.convert(format, input.absolutePath, output.absolutePath, settings), durationUs, onProgress)
        if (!output.isFile || output.length() == 0L) throw IOException("FFmpeg wrote no ${format.label} file")
    }

    /** An FFmpeg input for [uri]: a plain path for app files, a SAF handle for content URIs. Call off the main thread. */
    fun input(context: Context, uri: android.net.Uri): String =
        if (uri.scheme == "file") requireNotNull(uri.path) else FFmpegKitConfig.getSafParameterForRead(context, uri)

    /** Scratch folder for FFmpeg outputs. */
    fun workDir(context: Context): File = File(context.cacheDir, "ffmpeg").apply { mkdirs() }
}
