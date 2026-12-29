package dev.itedit.feature.editor

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps caption AI jobs (translation, cleanup) alive when the user switches apps or swipes ITEdit away: their
 * coroutines run in [scope] (not the editor's), and [AiJobService] holds the process in the foreground while any runs.
 */
object AiJobs {
    /** Process-wide scope: survives the editor screen and its ViewModel being cleared. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val count = MutableStateFlow(0)
    internal val active: MutableStateFlow<Int> get() = count

    fun begin(context: Context, label: String) {
        title = label
        count.value += 1
        try {
            ContextCompat.startForegroundService(context, Intent(context, AiJobService::class.java))
        } catch (_: IllegalStateException) {
            // The system refused a foreground start: the job still runs while the app is open.
        }
    }

    fun end() {
        count.value = (count.value - 1).coerceAtLeast(0)
    }

    @Volatile internal var title = "Working on captions"

    /** Posts "ready" only when ITEdit isn't on screen, so the user knows to come back. */
    fun notifyReady(context: Context, title: String, text: String) {
        val info = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(READY_CHANNEL, "Captions ready", NotificationManager.IMPORTANCE_DEFAULT))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        manager.notify(
            READY_ID,
            NotificationCompat.Builder(context, READY_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    private const val READY_CHANNEL = "captions_ready"
    private const val READY_ID = 12
}

/** Foreground service that exists while [AiJobs] has a running job, then stops itself. */
class AiJobService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Caption AI", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(AiJobs.title)
            .setContentText("Keeps going if you leave the app")
            .setProgress(100, 0, true)
            .setOngoing(true).setOnlyAlertOnce(true).build()
        // Not ServiceCompat.startForeground: it masks newer types (see CaptionService).
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            AiJobs.active.first { it == 0 }
            ServiceCompat.stopForeground(this@AiJobService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "caption_ai"
        const val NOTIFICATION_ID = 13
    }
}
