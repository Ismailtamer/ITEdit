package dev.itedit.feature.editor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.itedit.core.media.BurnInCaptionLayer
import dev.itedit.core.media.BurnInCaptions
import dev.itedit.core.media.CoverPainter
import dev.itedit.core.media.Exporter
import dev.itedit.core.media.SpectrumStore
import dev.itedit.core.media.StickerFrames
import dev.itedit.core.ffmpeg.Ffmpeg
import dev.itedit.core.project.BilingualMode
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.FfmpegArgs
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.project.VideoCover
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

    /** One subtitle track's cues and style to burn into a video export. */
    data class CaptionLayer(
        val cues: List<CaptionWords.Cue>,
        val style: SubtitleStyle = SubtitleStyle(),
    )

    data class Request(
        val plan: RenderPlan,
        val settings: ExportSettings,
        val destination: Uri?,
        val title: String,
        /** Cues to burn in (empty for none) and their style (legacy single-track fields; see [captionLayers]). */
        val captions: List<CaptionWords.Cue> = emptyList(),
        val captionStyle: SubtitleStyle = SubtitleStyle(),
        /** Simultaneous caption layers to burn in (Layer 0 = primary/bottom, Layer 1 = stacked/top). */
        val captionLayers: List<CaptionLayer> = emptyList(),
        /** Layout mode for [captionLayers]. */
        val bilingualMode: BilingualMode = BilingualMode.STACKED_BOTTOM,
        /** Cover art to embed (MP4 and M4A only). */
        val cover: Cover? = null,
    )

    /** [atUs]: timeline frame of the render to use, unless [image] (a cropped-to-fill photo) is set. */
    data class Cover(val cover: VideoCover, val atUs: Long, val image: File?, val homeFile: File)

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

/** Strips video-only rendering flags, captions, and titles for audio-only export formats. */
internal fun ExportManager.Request.sanitizedForFormat(): ExportManager.Request =
    if (settings.format.video) {
        this
    } else {
        copy(
            plan = plan.copy(titles = emptyList()),
            captions = emptyList(),
            captionLayers = emptyList(),
            settings = settings.copy(
                burnCaptions = false,
                hdr = false,
                social = false,
                socialDenoise = false,
            ),
        )
    }

/**
 * Foreground service that keeps an export alive when the app is backgrounded (docs/ARCHITECTURE.md: one heavy job
 * at a time). Renders to app cache, then copies into the user's SAF destination.
 */
class ExportService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var lastNotified = -1

    /** Progress from Media3 or FFmpeg threads; posted to main and dropped once the export has ended. */
    private fun report(percent: Int, settings: ExportSettings) {
        scope.launch {
            if (!ExportManager.isRunning) return@launch
            ExportManager.update(ExportManager.Status.Running(percent, settings))
            if (percent / 5 != lastNotified / 5) {
                try {
                    goForeground(percent)
                } catch (_: RuntimeException) {
                    // Notification update failed; keep the export running.
                }
            }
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
        try {
            goForeground(0)
        } catch (e: RuntimeException) {
            ExportManager.take()
            ExportManager.update(ExportManager.Status.Failed(e.message ?: "Export could not start"))
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        val request = ExportManager.take() ?: run { stopSelf(); return START_NOT_STICKY }
        job = scope.launch { run(request) }
        return START_NOT_STICKY
    }

    private suspend fun run(rawRequest: ExportManager.Request) {
        val request = rawRequest.sanitizedForFormat()
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ITEdit:export")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        val runDir = File(Ffmpeg.workDir(this), "run-${System.nanoTime()}").apply { mkdirs() }
        val temp = File(runDir, "render.mp4")
        try {
            val destination = request.destination ?: error("No export destination")
            val used = HeavyJobGate.withExclusive("export") {
                val effectiveCaptionLayers = when {
                    request.captionLayers.isNotEmpty() -> request.captionLayers
                    request.captions.isNotEmpty() -> listOf(ExportManager.CaptionLayer(request.captions, request.captionStyle))
                    else -> emptyList()
                }
                val captions = effectiveCaptionLayers.takeIf { layers -> layers.any { it.cues.isNotEmpty() } }?.let { layers ->
                    val library = FontLibrary(this)
                    val burnLayers = layers.map { layer ->
                        val typeface = layer.style.fontKey?.let { library.typeface(it) }
                        val faces = layer.cues.mapNotNull { it.look?.fontKey }.distinct()
                            .mapNotNull { key -> library.typeface(key)?.let { key to it } }.toMap()
                        BurnInCaptionLayer(layer.cues, layer.style, typeface, faces)
                    }
                    BurnInCaptions(burnLayers, request.bilingualMode)
                }
                val titles = request.plan.titles
                val titleFonts = if (titles.isEmpty()) emptyMap() else {
                    val library = FontLibrary(this)
                    titles.mapNotNull { it.style.fontKey }.distinct()
                        .mapNotNull { key -> library.typeface(key)?.let { key to it } }.toMap()
                }
                val titleLogos = if (titles.isEmpty()) emptyMap() else {
                    val brand = BrandStore(this)
                    titles.mapNotNull { it.style.logo }.distinct()
                        .mapNotNull { key -> brand.logo(key)?.let { key to it } }.toMap()
                }
                val titleStickers = titles.takeIf { t -> t.any { it.style.sticker != null } }
                    ?.let { StickerFrames(File(filesDir, "stickers")) }
                // Visualizer layers need their audio analysed before the first frame is drawn.
                titles.mapNotNull { it.style.viz }.distinctBy { it.sourceKey }
                    .forEach { SpectrumStore.ensure(this, it.sourceKey, it.sourceUri) }
                val format = request.settings.format
                val converted = format != ExportFormat.MP4
                val removeVideo = !format.video
                // Audio-only formats skip video rendering entirely; video formats render at requested settings.
                val render = request.settings
                val finish = !removeVideo && FfmpegArgs.needsFinish(request.settings)
                val share = if (converted) RENDER_SHARE else if (finish) SOCIAL_SHARE else 100
                val exportedSettings = Exporter(this).export(
                    plan = request.plan,
                    settings = render,
                    output = temp,
                    captions = captions,
                    titleFonts = titleFonts,
                    titleLogos = titleLogos,
                    titleStickers = titleStickers,
                    removeVideo = removeVideo,
                ) { percent ->
                    report(percent * share / 100, request.settings)
                }.let { if (converted) request.settings else it }
                val result = if (converted) {
                    File(runDir, "export.${format.extension}").also { out ->
                        Ffmpeg.convert(temp, out, format, request.settings, request.plan.durationUs) { f ->
                            report(share + (f * (100 - share)).toInt(), request.settings)
                        }
                    }
                } else if (finish) {
                    // Clear Social Export (Rec. 709 tags, optional denoise) and/or loudness target, plus faststart.
                    File(runDir, "social.mp4").also { out ->
                        out.delete()
                        Ffmpeg.run(FfmpegArgs.socialFinish(temp.absolutePath, out.absolutePath, request.settings), request.plan.durationUs) { f ->
                            report(SOCIAL_SHARE + (f * (100 - SOCIAL_SHARE)).toInt(), request.settings)
                        }
                        if (!out.isFile || out.length() == 0L) error("FFmpeg wrote no file")
                    }
                } else temp
                val output = request.cover?.takeIf { format == ExportFormat.MP4 || format == ExportFormat.M4A }
                    ?.let { withCover(result, temp, it, request, runDir) } ?: result
                withContext(Dispatchers.IO) {
                    val out = contentResolver.openOutputStream(destination, "wt")
                        ?: error("Could not open the chosen file for writing")
                    out.use { o -> output.inputStream().use { it.copyTo(o) } }
                }
                exportedSettings
            }
            ExportManager.update(ExportManager.Status.Done(destination, used, request.settings))
        } catch (e: CancellationException) {
            request.destination?.let(::deleteDestination)
            ExportManager.update(ExportManager.Status.Idle)
            throw e
        } catch (e: Throwable) {
            request.destination?.let(::deleteDestination)
            ExportManager.update(ExportManager.Status.Failed(e.message ?: e.javaClass.simpleName))
        } finally {
            runDir.deleteRecursively()
            if (wakeLock.isHeld) wakeLock.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /**
     * Embeds the cover as cover art (stream copy, a second or two). The picture is the exact rendered frame, or the
     * photo cropped to the frame, with the cover text. Also refreshes the home-screen cover. A failure keeps the
     * export without cover art rather than failing it.
     */
    private suspend fun withCover(
        result: File,
        render: File,
        job: ExportManager.Cover,
        request: ExportManager.Request,
        runDir: File,
    ): File? = try {
        val jpg = File(runDir, COVER_JPG)
        val saved = withContext(Dispatchers.IO) {
            var picture: Bitmap? = null
            var painted: Bitmap? = null
            try {
                val (w, h) = request.settings.size
                picture = if (job.image != null) {
                    val decoded = BitmapFactory.decodeFile(job.image.path)
                    try {
                        decoded?.let { CoverPainter.frame(it, w, h, crop = true) }
                    } finally {
                        decoded?.recycle()
                    }
                } else MediaMetadataRetriever().run {
                    try {
                        setDataSource(render.path)
                        getFrameAtTime(job.atUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    } finally {
                        release()
                    }
                }
                val pic = picture ?: return@withContext false
                val paintedBitmap = CoverPainter.paint(pic, job.cover)
                painted = paintedBitmap
                CoverPainter.save(paintedBitmap, jpg, COVER_MAX_SIDE)
                CoverPainter.save(paintedBitmap, job.homeFile, HOME_COVER_PX, quality = 85)
                true
            } finally {
                if (painted != null && painted !== picture) painted.recycle()
                picture?.recycle()
            }
        }
        if (!saved) null else {
            val out = File(runDir, "covered.${request.settings.format.extension}").apply { delete() }
            Ffmpeg.run(FfmpegArgs.attachCover(result.absolutePath, jpg.absolutePath, out.absolutePath, request.settings.format.video), request.plan.durationUs)
            out.takeIf { it.isFile && it.length() > 0 }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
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
        private const val COVER_JPG = "cover.jpg"
        /** Cover art is a picture, not a frame: 1920 px keeps it sharp without bloating the file. */
        private const val COVER_MAX_SIDE = 1920
        private const val HOME_COVER_PX = 480
    }
}
