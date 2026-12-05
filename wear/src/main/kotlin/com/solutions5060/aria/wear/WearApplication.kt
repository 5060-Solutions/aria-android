package com.solutions5060.aria.wear

import android.app.Application
import uniffi.aria_mobile.initRuntime

class WearApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { initRuntime() }
        WatchNotifications.createChannels(this)
    }
}
