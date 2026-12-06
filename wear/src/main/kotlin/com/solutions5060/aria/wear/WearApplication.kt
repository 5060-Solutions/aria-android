package com.solutions5060.aria.wear

import android.app.Application
import android.util.Log
import com.solutions5060.aria.pbx.RemovalReauth
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.call.WatchCallManager
import uniffi.aria_mobile.initRuntime

class WearApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Not fatal (the UI still opens), but a missing or unloadable native library must be diagnosable.
        runCatching { initRuntime() }
            .onFailure { Log.w(TAG, "Native runtime failed to initialize", it) }
        // A retry of removing this watch from the PBX may find its JWT expired: sign in only while an account exists.
        RemovalReauth.provider = { removal ->
            val store = WatchAccountStore(this)
            val account = store.account()
            if (account != null && account.apiUrl == removal.apiUrl) {
                val client = PbxApiClient(account.apiUrl)
                WatchPbxAuth(store, { client }) { }.relogin()
            } else {
                null
            }
        }
        WatchNotifications.createChannels(this)
        WatchCallManager.init(this)
    }

    private companion object {
        const val TAG = "WearApplication"
    }
}
