package dev.itedit.feature.editor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.itedit.core.media.BurnInCaptions
import dev.itedit.core.media.Exporter
import dev.itedit.core.media.StickerFrames
import dev.itedit.core.ffmpeg.Ffmpeg
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.FfmpegArgs
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.storage.FontLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Process-wide export state, shared by [ExportService] and the editor UI. One export at a time. */
object ExportManager {

    data class Request(
        val plan: RenderPlan,
        val settings: ExportSettings,
        val destination: Uri,
        val title: String,
        /** Cues to burn in (empty for none) and their style. */
        val captions: List<CaptionWords.Cue> = emptyList(),
        val captionStyle: SubtitleStyle = SubtitleStyle(),
    )

    sealed interface Status {
        data object Idle : Status
        data class Running(val percent: Int, val settings: ExportSettings) : Status
        data class Done(val destination: Uri, val used: ExportSettings, val requested: ExportSettings) : Status
        data class Failed(val reason: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile internal var pending: Request? = null
        private set

    val isRunning: Boolean get() = _status.value is Status.Running

    fun start(context: Context, request: Request) {
        if (isRunning) return
        pending = request
        _status.value = Status.Running(0, request.settings)
        ProxyManager.yieldToExport()
        try {
            ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java))
        } catch (e: IllegalStateException) {
            // e.g. ForegroundServiceStartNotAllowedException: never leave the UI stuck on "Running".
            pending = null
            _status.value = Status.Failed(e.message ?: "Export could not start")
        }
    }

    fun cancel(context: Context) {
        context.startService(Intent(context, ExportService::class.java).setAction(ExportService.ACTION_CANCEL))
    }

    /** Dismiss a finished or failed result. */
    fun clear() {
        if (!isRunning) _status.value = Status.Idle
    }

    internal fun take(): Request? = pending.also { pending = null }
    internal fun update(status: Status) {
        _status.value = status
    }
}

/**
 * Foreground service that keeps an export alive when the app is backgrounded (docs/ARCHITECTURE.md: one heavy job
 * at a time). Renders to app cache, then copies into the user's SAF destination.
 */
class ExportService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var lastNotified = -1
    private var converting: File? = null

    /** Progress from Media3 or FFmpeg threads; posted to main and dropped once the export has ended. */
    private fun report(percent: Int, settings: ExportSettings) {
        scope.launch {
            if (!ExportManager.isRunning) return@launch
            ExportManager.update(ExportManager.Status.Running(percent, settings))
            if (percent / 5 != lastNotified / 5) goForeground(percent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val running = job
            if (running != null) running.cancel() else stopSelf()
            return START_NOT_STICKY
        }
        // Started with startForegroundService: must promote within a few seconds.
        goForeground(0)
        if (job?.isActive == true) return START_NOT_STICKY
        val request = ExportManager.take() ?: run { stopSelf(); return START_NOT_STICKY }
        job = scope.launch { run(request) }
        return START_NOT_STICKY
    }

    private suspend fun run(request: ExportManager.Request) {
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ITEdit:export")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        val temp = File(cacheDir, "export/render.mp4")
        try {
            val captions = request.captions.takeIf { it.isNotEmpty() }?.let { cues ->
                val typeface = request.captionStyle.fontKey?.let { FontLibrary(this).typeface(it) }
                BurnInCaptions(cues, request.captionStyle, typeface)
            }
            val library = FontLibrary(this)
            val titleFonts = request.plan.titles.mapNotNull { it.style.fontKey }.distinct()
                .mapNotNull { key -> library.typeface(key)?.let { key to it } }.toMap()
            val brand = BrandStore(this)
            val titleLogos = request.plan.titles.mapNotNull { it.style.logo }.distinct()
                .mapNotNull { key -> brand.logo(key)?.let { key to it } }.toMap()
            val titleStickers = request.plan.titles.takeIf { t -> t.any { it.style.sticker != null } }
                ?.let { StickerFrames(java.io.File(filesDir, "stickers")) }
            val format = request.settings.format
            val converted = format != ExportFormat.MP4
            // Audio-only formats don't need a sharp picture: render the cheapest video and keep the sound.
            val render = if (format.video) request.settings else request.settings.copy(
                shortSide = ExportSettings.SHORT_SIDES.first(),
                bitrateBps = ExportSettings.recommendedBitrate(ExportSettings.SHORT_SIDES.first(), request.settings.fps, request.settings.codec),
            )
            val share = if (converted) RENDER_SHARE else if (request.settings.social) SOCIAL_SHARE else 100
            val used = Exporter(this).export(request.plan, render, temp, captions, titleFonts, titleLogos, titleStickers) { percent ->
                report(percent * share / 100, request.settings)
            }.let { if (converted) request.settings else it }
            val result = if (converted) {
                File(Ffmpeg.workDir(this), "export.${format.extension}").also { out ->
                    converting = out
                    Ffmpeg.convert(temp, out, format, request.settings, request.plan.durationUs) { f ->
                        report(share + (f * (100 - share)).toInt(), request.settings)
                    }
                }
            } else if (request.settings.social) {
                // Clear Social Export: Rec. 709 tags + faststart (and optional denoise) as a final FFmpeg pass.
                File(Ffmpeg.workDir(this), "social.mp4").also { out ->
                    converting = out
                    out.delete()
                    Ffmpeg.run(FfmpegArgs.socialFinish(temp.absolutePath, out.absolutePath, request.settings), request.plan.durationUs) { f ->
                        report(SOCIAL_SHARE + (f * (100 - SOCIAL_SHARE)).toInt(), request.settings)
                    }
                    if (!out.isFile || out.length() == 0L) error("FFmpeg wrote no file")
                }
            } else temp
            withContext(Dispatchers.IO) {
                val out = contentResolver.openOutputStream(request.destination, "wt")
                    ?: error("Could not open the chosen file for writing")
                out.use { o -> result.inputStream().use { it.copyTo(o) } }
            }
            ExportManager.update(ExportManager.Status.Done(request.destination, used, request.settings))
        } catch (e: CancellationException) {
            deleteDestination(request.destination)
            ExportManager.update(ExportManager.Status.Idle)
        } catch (e: Exception) {
            deleteDestination(request.destination)
            ExportManager.update(ExportManager.Status.Failed(e.message ?: e.javaClass.simpleName))
        } finally {
            temp.delete()
            converting?.delete()
            converting = null
            if (wakeLock.isHeld) wakeLock.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** The picker already created an empty document; remove it so a failed export leaves nothing behind. */
    private fun deleteDestination(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
    }

    private fun goForeground(percent: Int) {
        lastNotified = percent
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Export", NotificationManager.IMPORTANCE_LOW),
        )
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Exporting video")
            .setContentText("$percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Cancel", cancel)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        // Not ServiceCompat: it masks the type to Android 14 types, so mediaProcessing (Android 15) became "none".
        startForeground(NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "dev.itedit.export.CANCEL"
        private const val CHANNEL_ID = "export"
        private const val NOTIFICATION_ID = 9
        /** Share of the progress bar for the render when the social finish pass follows. */
        private const val SOCIAL_SHARE = 85
        /** Share of the progress bar for the Media3 render when FFmpeg converts afterwards. */
        private const val RENDER_SHARE = 70
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L
    }
}
