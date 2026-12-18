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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.itedit.core.ffmpeg.Ffmpeg
import dev.itedit.core.media.MediaProber
import dev.itedit.core.project.ClipProcess
import dev.itedit.core.project.ClipProcessing
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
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
import java.util.UUID
import kotlin.math.abs

/** Reverse, stabilize and smooth slow-mo renders (P2-18). One at a time, after any export or captions job. */
object ClipJobs {

    data class Request(
        val docId: String,
        val clipId: String,
        val process: ClipProcess,
        val media: MediaRef,
        /** Readable URI of the source. */
        val uri: String,
        val sourceStartUs: Long,
        val sourceEndUs: Long,
        /** Timeline speed factor, for smooth slow-mo. */
        val speed: Double,
    )

    sealed interface Status {
        data object Idle : Status
        data class Running(val process: ClipProcess, val percent: Int) : Status
        data class Done(val request: Request, val media: MediaRef) : Status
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
        _status.value = Status.Running(request.process, 0)
        try {
            ContextCompat.startForegroundService(context, Intent(context, ClipJobService::class.java))
        } catch (e: IllegalStateException) {
            pending = null
            _status.value = Status.Failed(e.message ?: "Could not start")
        }
    }

    fun cancel(context: Context) {
        context.startService(Intent(context, ClipJobService::class.java).setAction(ClipJobService.ACTION_CANCEL))
    }

    fun clear() {
        if (!isRunning) _status.value = Status.Idle
    }

    internal fun take(): Request? = pending.also { pending = null }
    internal fun update(status: Status) {
        _status.value = status
    }
}

class ClipJobService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var lastNotifiedPercent = -1
    private var lastNotifiedStage = ""
    private var lastNotifiedMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val running = job
            if (running != null) running.cancel() else stopSelf()
            return START_NOT_STICKY
        }
        try {
            goForeground("Preparing", 0)
        } catch (e: RuntimeException) {
            ClipJobs.take()
            ClipJobs.update(ClipJobs.Status.Failed(e.message ?: "Could not start"))
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        val request = ClipJobs.take() ?: run { stopSelf(); return START_NOT_STICKY }
        job = scope.launch { run(request) }
        return START_NOT_STICKY
    }

    private fun report(request: ClipJobs.Request, percent: Int) {
        val stage = request.process.label
        scope.launch {
            if (!ClipJobs.isRunning) return@launch
            ClipJobs.update(ClipJobs.Status.Running(request.process, percent))
            updateNotification(stage, percent)
        }
    }

    private fun updateNotification(stage: String, percent: Int) {
        val now = SystemClock.elapsedRealtime()
        val stageChanged = stage != lastNotifiedStage
        val percentDelta = abs(percent - lastNotifiedPercent) >= NOTIFY_PERCENT_STEP
        val elapsed = now - lastNotifiedMs >= NOTIFY_MIN_INTERVAL_MS
        if (stageChanged || percentDelta || elapsed) {
            lastNotifiedStage = stage
            lastNotifiedPercent = percent
            lastNotifiedMs = now
            try {
                goForeground(stage, percent)
            } catch (_: RuntimeException) {
                // Notification update failed; keep the clip job running.
            }
        }
    }

    private suspend fun run(request: ClipJobs.Request) {
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ITEdit:clipjob")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        val work = File(Ffmpeg.workDir(this), "job-${UUID.randomUUID()}").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val hasVideo = request.media.kind == MediaKind.VIDEO
        val out = File(File(filesDir, "processed").apply { mkdirs() }, if (hasVideo) "$id.mp4" else "$id.m4a")
        try {
            if (HeavyJobGate.activeKind.value != null) {
                updateNotification("Waiting for the current job", 0)
            }
            val media = HeavyJobGate.withExclusive("clip") {
                // A SAF handle serves one FFmpeg run, so every run asks for a fresh one.
                suspend fun input() = withContext(Dispatchers.IO) { Ffmpeg.input(this@ClipJobService, Uri.parse(request.uri)) }
                val bitrate = 10_000_000
                val from = request.sourceStartUs
                val to = request.sourceEndUs
                val length = to - from
                when (request.process) {
                    ClipProcess.REVERSE -> {
                        val chunks = ClipProcessing.reverseChunks(from, to)
                        val files = chunks.mapIndexed { i, (a, b) ->
                            File(work, "c$i.mp4").also { f ->
                                Ffmpeg.run(ClipProcessing.reverseChunkArgs(input(), f.absolutePath, a, b, bitrate), b - a) { p ->
                                    report(request, ((i + p) * 90 / chunks.size).toInt())
                                }
                            }
                        }
                        val list = File(work, "list.txt").apply { writeText(ClipProcessing.concatList(files.map { it.absolutePath })) }
                        Ffmpeg.run(ClipProcessing.concatArgs(list.absolutePath, out.absolutePath), length)
                    }
                    ClipProcess.STABILIZE -> Ffmpeg.run(ClipProcessing.stabilizeArgs(input(), out.absolutePath, from, to, bitrate), length) { p ->
                        report(request, (p * 100).toInt())
                    }
                    ClipProcess.CLEAN_AUDIO, ClipProcess.ISOLATE_VOICE, ClipProcess.NOISE_CANCEL, ClipProcess.REMOVE_WIND, ClipProcess.VOICE_ROBOT, ClipProcess.VOICE_CHIPMUNK,
                    ClipProcess.VOICE_DEEP, ClipProcess.VOICE_ECHO, ClipProcess.VOICE_RADIO ->
                        Ffmpeg.run(ClipProcessing.audioArgs(input(), out.absolutePath, request.process, hasVideo), request.media.durationUs.takeIf { it > 0 } ?: length) { p ->
                            report(request, (p * 100).toInt())
                        }
                    ClipProcess.SMOOTH_SLOWMO -> {
                        val fps = (request.media.frameRateMilli / 1000f).takeIf { it > 0 } ?: 30f
                        Ffmpeg.run(ClipProcessing.smoothArgs(input(), out.absolutePath, from, to, request.speed, fps, bitrate * 2), length) { p ->
                            report(request, (p * 100).toInt())
                        }
                    }
                }
                if (!out.isFile || out.length() == 0L) error("FFmpeg wrote no file")
                withContext(Dispatchers.IO) {
                    MediaProber(this@ClipJobService).probe(
                        Uri.fromFile(out), id, request.media.kind, "${request.process.label} · ${request.media.displayName}", out.length(),
                    )
                }
            }
            ClipJobs.update(ClipJobs.Status.Done(request, media))
        } catch (e: CancellationException) {
            out.delete()
            ClipJobs.update(ClipJobs.Status.Idle)
            throw e
        } catch (e: Throwable) {
            out.delete()
            ClipJobs.update(ClipJobs.Status.Failed(e.message ?: e.javaClass.simpleName))
        } finally {
            work.deleteRecursively()
            if (wakeLock.isHeld) wakeLock.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun goForeground(stage: String, percent: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Clip processing", NotificationManager.IMPORTANCE_LOW))
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, ClipJobService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_rew)
            .setContentTitle(stage)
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
        lastNotifiedStage = stage
        lastNotifiedPercent = percent
        lastNotifiedMs = SystemClock.elapsedRealtime()
        // Not ServiceCompat: it masks the type to Android 14 types, so mediaProcessing (Android 15) became "none".
        startForeground(NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "dev.itedit.clipjob.CANCEL"
        private const val CHANNEL_ID = "clipjobs"
        private const val NOTIFICATION_ID = 12
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L
        private const val NOTIFY_PERCENT_STEP = 5
        private const val NOTIFY_MIN_INTERVAL_MS = 500L
    }
}
