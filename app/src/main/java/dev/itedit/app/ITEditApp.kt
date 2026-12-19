package dev.itedit.app

import android.app.Application
import android.content.ComponentCallbacks2
import dev.itedit.core.media.ThumbnailCacheRegistry

class ITEditApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ThumbnailCacheRegistry.trim(aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        }
    }
}
