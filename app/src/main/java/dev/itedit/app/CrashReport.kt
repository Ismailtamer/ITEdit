package dev.itedit.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Keeps the reason of the last crash so the next launch can show it and the user can copy it into a bug report.
 * Kotlin/Java crashes are written by an uncaught-exception handler; native crashes come from the system's exit
 * record (with the native stack on Android 12+). Nothing leaves the phone unless the user copies it.
 */
object CrashReport {

    private fun file(context: Context) = File(context.filesDir, "last-crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file(app).writeText("${header(app)}, thread ${thread.name}\n${error.stackTraceToString()}")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The last crash report not shown yet, or null. Reading it marks it shown. */
    fun take(context: Context): String? {
        val f = file(context)
        val java = f.takeIf { it.exists() }?.readText()?.also { f.delete() }
        val exit = nativeCrash(context) // also marks the exit record shown, so a Java crash isn't reported twice
        return java ?: exit
    }

    private fun nativeCrash(context: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val last = am.getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return null
        // Java crashes are normally in the file; the exit record covers one the handler missed, and a freeze (ANR).
        if (last.reason != ApplicationExitInfo.REASON_CRASH_NATIVE && last.reason != ApplicationExitInfo.REASON_CRASH &&
            last.reason != ApplicationExitInfo.REASON_ANR
        ) return null
        val prefs = context.getSharedPreferences("crash", Context.MODE_PRIVATE)
        if (prefs.getLong("shown", 0) == last.timestamp) return null
        prefs.edit().putLong("shown", last.timestamp).apply()
        // Android 12+ keeps the tombstone (a protobuf): its readable strings name the libraries and functions.
        val trace = if (Build.VERSION.SDK_INT >= 31 && last.reason != ApplicationExitInfo.REASON_CRASH) {
            runCatching { last.traceInputStream?.use { it.readBytes().toString(Charsets.ISO_8859_1) } }.getOrNull()
                ?.let { raw -> Regex("[\\x20-\\x7e]{6,}").findAll(raw).map { it.value }.filter { ".so" in it || "signal" in it || "Abort" in it || "itedit" in it }.distinct().take(40).joinToString("\n") }
        } else null
        val kind = when (last.reason) {
            ApplicationExitInfo.REASON_ANR -> "froze (not responding)"
            ApplicationExitInfo.REASON_CRASH -> "crash"
            else -> "native crash"
        }
        return "${header(context)}, $kind: ${last.description}\n${trace.orEmpty()}"
    }

    private fun header(context: Context): String {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        return "ITEdit $version, Android ${Build.VERSION.RELEASE} (${Build.MODEL})"
    }
}
