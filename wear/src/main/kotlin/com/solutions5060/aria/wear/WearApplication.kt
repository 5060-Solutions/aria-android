package com.solutions5060.aria.wear

import android.app.Application
import android.util.Log
import com.solutions5060.aria.pbx.RemovalReauth
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.service.WatchSignOut
import com.solutions5060.aria.wear.settings.WatchLanguage
import kotlinx.coroutines.launch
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
        // Numbers are matched to colleagues in the company's country; the directory is read before a ring needs it.
        com.solutions5060.aria.pbx.DialCountry.init(this)
        WatchScope.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.solutions5060.aria.wear.directory.WatchDirectory.repository(this@WearApplication)
        }
        WatchCallManager.init(this)
        WatchLanguage.apply(this)
    }

    private companion object {
        const val TAG = "WearApplication"
    }
}
