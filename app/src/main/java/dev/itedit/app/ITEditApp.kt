package dev.itedit.app

import android.app.Application

class ITEditApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
    }
}
