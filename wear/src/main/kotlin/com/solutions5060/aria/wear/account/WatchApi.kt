package com.solutions5060.aria.wear.account

import android.content.Context
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.status.WatchStatus

/**
 * The PBX client and auth for the saved account, built the same way everywhere
 * so screens do not each repeat the wiring. A refused sign-in marks the watch
 * as needing to be set up again.
 */
object WatchApi {
    fun client(context: Context): PbxApiClient {
        val store = WatchAccountStore(context.applicationContext)
        return PbxApiClient(store.account()?.apiUrl ?: throw NeedsPairingException("No account"))
    }

    fun auth(context: Context): WatchPbxAuth {
        val appContext = context.applicationContext
        val store = WatchAccountStore(appContext)
        return WatchPbxAuth(store, { client(appContext) }) { WatchStatus.markNeedsPairing(appContext) }
    }
}
