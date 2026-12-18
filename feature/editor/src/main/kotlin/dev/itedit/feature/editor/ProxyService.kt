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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.itedit.core.media.ProxyGenerator
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.Proxies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Process-wide proxy queue (P2-06), shared by [ProxyService] and the editor. Heavy sources get a 540p copy in
 * `files/proxies`; [ready] maps media id to the copy's URI for the preview. Export never uses proxies, and an
 * export interrupts the current proxy (one heavy job at a time); the proxy is redone after the export.
 */
object ProxyManager {

    data class Work(val mediaId: String, val source: String, val fileName: String, val highFrameRate: Boolean)

    private val queue = ArrayDeque<Work>()
    private val failed = HashSet<String>()
    @Volatile private var current: Work? = null
    @Volatile private var currentJob: Job? = null

    private val _ready = MutableStateFlow<Map<String, String>>(emptyMap())
    val ready: StateFlow<Map<String, String>> = _ready.asStateFlow()

    fun dir(context: Context): File = File(context.filesDir, "proxies")

    /**
     * Picks up proxies already on disk and queues the missing ones. [media] must carry playable URIs
     * (see `EditorUiState.playable`); items still pointing into the bundle are skipped.
     */
    fun request(context: Context, media: List<MediaRef>) {
        val dir = dir(context)
        val found = HashMap<String, String>()
        val todo = ArrayList<Work>()
        for (ref in media) {
            if (!Proxies.needsProxy(ref) || ref.bundledPath != null || ref.id in _ready.value) continue
            val file = File(dir, Proxies.fileName(ref))
            if (file.exists()) {
                found[ref.id] = Uri.fromFile(file).toString()
            } else {
                todo += Work(ref.id, ref.originalUri, file.name, ref.frameRateMilli > 61_000)
            }
        }
        if (found.isNotEmpty()) _ready.update { it + found }
        val added = synchronized(this) {
            val fresh = todo.filter { w -> w.mediaId !in failed && current?.mediaId != w.mediaId && queue.none { it.mediaId == w.mediaId } }
            queue.addAll(fresh)
            fresh.isNotEmpty()
        }
        if (!added) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, ProxyService::class.java))
        } catch (e: IllegalStateException) {
            // Not allowed from the background right now; the next edit or open asks again.
            synchronized(this) { queue.clear() }
        }
    }

    /** Called when an export starts: stop the proxy being made now so the export has the encoder to itself. */
    fun yieldToExport() {
        currentJob?.cancel()
    }

    /** Stop for this session (notification button). Proxies already made stay in use. */
    fun stopAll() = synchronized(this) {
        queue.forEach { failed += it.mediaId }
        queue.clear()
        current?.let { failed += it.mediaId }
        currentJob?.cancel()
    }

    internal fun clearPending() = synchronized(this) { queue.clear() }

    internal fun left(): Int = synchronized(this) { queue.size + if (current != null) 1 else 0 }

    internal fun next(): Work? = synchronized(this) { queue.removeFirstOrNull().also { current = it } }

    internal fun started(job: Job) {
        currentJob = job
    }

    internal fun finished(work: Work, file: File?, interrupted: Boolean) {
        synchronized(this) {
            current = null
            currentJob = null
            when {
                file != null -> Unit
                interrupted && work.mediaId !in failed -> queue.addFirst(work)
                else -> failed += work.mediaId
            }
        }
        if (file != null) _ready.update { it + (work.mediaId to Uri.fromFile(file).toString()) }
    }
}

/** Foreground service that works through [ProxyManager]'s queue one source at a time. */
class ProxyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ProxyManager.stopAll()
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }
        try {
            goForeground(0)
        } catch (e: RuntimeException) {
            ProxyManager.clearPending()
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        job = scope.launch { runQueue() }
        return START_NOT_STICKY
    }

    private suspend fun runQueue() {
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ITEdit:proxy")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        try {
            val dir = ProxyManager.dir(this)
            while (true) {
                while (ExportManager.isRunning || AutoCaptions.isRunning || ClipJobs.isRunning) delay(EXPORT_WAIT_MS)
                var hasWork = false
                HeavyJobGate.withExclusive("proxy", yieldProxy = false) {
                    if (ExportManager.isRunning || AutoCaptions.isRunning || ClipJobs.isRunning) {
                        hasWork = true
                        return@withExclusive
                    }
                    val work = ProxyManager.next() ?: return@withExclusive
                    hasWork = true
                    val output = File(dir, work.fileName)
                    var ok = false
                    var interrupted = false
                    var lastShown = -1
                    val item = scope.launch {
                        try {
                            ProxyGenerator(this@ProxyService).generate(Uri.parse(work.source), output, work.highFrameRate) { p ->
                                if (p / 10 != lastShown / 10) {
                                    lastShown = p
                                    try {
                                        goForeground(p)
                                    } catch (_: RuntimeException) {
                                        // Notification update failed; keep generating the proxy.
                                    }
                                }
                            }
                            ok = true
                        } catch (e: CancellationException) {
                            interrupted = true
                            throw e
                        } catch (e: Throwable) {
                            // A source the encoder can't take just plays from the original.
                        }
                    }
                    ProxyManager.started(item)
                    try {
                        item.join()
                    } finally {
                        ProxyManager.finished(work, output.takeIf { ok }, interrupted)
                    }
                }
                if (!hasWork) break
            }
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun goForeground(percent: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Smooth preview", NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, ProxyService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val left = ProxyManager.left().coerceAtLeast(1)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Preparing smooth preview")
            .setContentText(if (left == 1) "1 clip left, $percent%" else "$left clips left, $percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Stop", stop)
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

    private companion object {
        const val ACTION_STOP = "dev.itedit.proxy.STOP"
        const val CHANNEL_ID = "proxies"
        const val NOTIFICATION_ID = 10
        const val EXPORT_WAIT_MS = 2_000L
        const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L
    }
}
