package com.solutions5060.aria.wear

import android.app.Application
import android.util.Log
import com.solutions5060.aria.pbx.RemovalReauth
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.service.WatchSignOut
import uniffi.aria_mobile.initRuntime

class WearApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Not fatal (the UI still opens), but a missing or unloadable native library must be diagnosable.
        runCatching { initRuntime() }
            .onFailure { Log.w(TAG, "Native runtime failed to initialize", it) }
        // A retry of removing this watch from the PBX may find its JWT expired: sign in again, but only as its owner.
        RemovalReauth.provider = WatchSignOut.removalReauth(this)
        WatchNotifications.createChannels(this)
        WatchCallManager.init(this)
    }

    private companion object {
        const val TAG = "WearApplication"
    }
}
