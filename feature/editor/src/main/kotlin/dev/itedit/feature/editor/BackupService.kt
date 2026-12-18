package dev.itedit.feature.editor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.itedit.core.storage.ProjectDatabase
import dev.itedit.core.storage.ProjectStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Library backup to a file the user picked (normally in Google Drive, which uploads it) and restore from one.
 * Runs in a foreground service so a long backup with media survives leaving the app.
 */
object Backups {

    sealed interface Status {
        data object Idle : Status
        data class Running(val restoring: Boolean, val percent: Int) : Status
        data class Done(val message: String) : Status
        data class Failed(val reason: String) : Status
    }

    /** null = back up; otherwise restore [backup] into the [projectsFolder] tree. */
    internal data class Request(val backup: Uri? = null, val projectsFolder: Uri? = null)

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile internal var pending: Request? = null
        private set

    val isRunning: Boolean get() = _status.value is Status.Running

    fun backUp(context: Context) = start(context, Request())

    fun restore(context: Context, backup: Uri, projectsFolder: Uri) = start(context, Request(backup, projectsFolder))

    private fun start(context: Context, request: Request) {
        if (isRunning) return
        pending = request
        _status.value = Status.Running(restoring = request.backup != null, percent = 0)
        try {
            ContextCompat.startForegroundService(context, Intent(context, BackupService::class.java))
        } catch (e: IllegalStateException) {
            // Android refuses foreground services started from the background; the next change retries.
            pending = null
            _status.value = Status.Idle
        }
    }

    fun clear() {
        if (!isRunning) _status.value = Status.Idle
    }

    internal fun take(): Request? = pending.also { pending = null }
    internal fun update(status: Status) {
        _status.value = status
    }
}

class BackupService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = Backups.take()
        try {
            goForeground(request?.backup != null, 0)
        } catch (e: RuntimeException) {
            Backups.update(Backups.Status.Failed(e.message ?: "Backup could not start"))
            stopSelf()
            return START_NOT_STICKY
        }
        if (request == null) {
            stop()
            return START_NOT_STICKY
        }
        scope.launch { run(request) }
        return START_NOT_STICKY
    }

    private suspend fun run(request: Backups.Request) {
        val store = ProjectStore(applicationContext, ProjectDatabase.get(applicationContext))
        val restoring = request.backup != null
        var last = -1
        val progress = { p: Int ->
            if (p != last) {
                last = p
                scope.launch {
                    if (!Backups.isRunning) return@launch
                    Backups.update(Backups.Status.Running(restoring, p))
                    try {
                        goForeground(restoring, p)
                    } catch (_: RuntimeException) {
                        // Notification update failed; keep backup running.
                    }
                }
            }
        }
        try {
            val message = HeavyJobGate.withExclusive("backup", yieldProxy = false) {
                if (request.backup != null && request.projectsFolder != null) {
                    val r = store.restoreBackup(request.projectsFolder, request.backup, progress)
                    buildString {
                        append("Restored ${r.restored} ${if (r.restored == 1) "project" else "projects"}")
                        if (r.alreadyHere > 0) append(". ${r.alreadyHere} were already here")
                        if (r.failed > 0) append(". ${r.failed} could not be restored")
                    }
                } else {
                    val w = store.backUp(progress)
                    if (w.skippedProjects == 0) "Backed up ${w.projects} projects"
                    else "Backed up ${w.projects} projects. ${w.skippedProjects} couldn't be read (folder moved or deleted)"
                }
            }
            Backups.update(Backups.Status.Done(message))
        } catch (e: CancellationException) {
            Backups.update(Backups.Status.Idle)
            throw e
        } catch (e: Throwable) {
            Backups.update(Backups.Status.Failed(e.message ?: e.javaClass.simpleName))
        } finally {
            stop()
        }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun goForeground(restoring: Boolean, percent: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Backup", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(if (restoring) "Restoring projects" else "Backing up projects")
            .setContentText("$percent%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "backup"
        const val NOTIFICATION_ID = 14
    }
}
