package com.homefolio.app

import android.app.Application

/** Installs the crash recorder as early as possible; no other work here. */
class HomefolioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        StartupCheckpoint.write(this, "app_oncreate")
    }
}
