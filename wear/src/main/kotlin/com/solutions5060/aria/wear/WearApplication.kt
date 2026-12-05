package com.solutions5060.aria.wear

import android.app.Application
import android.util.Log
import com.solutions5060.aria.wear.call.WatchCallManager
import uniffi.aria_mobile.initRuntime

class WearApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Not fatal (the UI still opens), but a missing or unloadable native library must be diagnosable.
        runCatching { initRuntime() }
            .onFailure { Log.w(TAG, "Native runtime failed to initialize", it) }
        WatchNotifications.createChannels(this)
        WatchCallManager.init(this)
    }

    private companion object {
        const val TAG = "WearApplication"
    }
}
