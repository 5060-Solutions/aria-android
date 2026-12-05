package com.solutions5060.aria.wear.status

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.solutions5060.aria.service.EnginePrefs
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.wear.account.WatchAccountStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WatchLineStatus { READY, NO_NETWORK, NOT_REGISTERED, NEEDS_PAIRING, UNPAIRED }

/** Whether the watch can take calls on its own, for the home screen. */
object WatchStatus {
    private val _current = MutableStateFlow(WatchLineStatus.UNPAIRED)
    val current: StateFlow<WatchLineStatus> = _current.asStateFlow()

    fun of(paired: Boolean, needsPairing: Boolean, gatewayDeviceId: String?, online: Boolean): WatchLineStatus = when {
        !paired -> WatchLineStatus.UNPAIRED
        needsPairing -> WatchLineStatus.NEEDS_PAIRING
        !online -> WatchLineStatus.NO_NETWORK
        gatewayDeviceId == null -> WatchLineStatus.NOT_REGISTERED
        else -> WatchLineStatus.READY
    }

    /** Reads the saved account and the network; call from a screen or a service, never from a tight loop. */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        val store = WatchAccountStore(appContext)
        val paired = store.account() != null
        // The gateway's own id only: GatewayDeviceIds.gateway() falls back to the PBX's.
        val gatewayId = appContext.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)
            .getString(GatewayDeviceIds.KEY_GATEWAY, null)?.ifEmpty { null }
        _current.value = of(paired, store.needsPairing, gatewayId, isOnline(appContext))
    }

    /** The PBX refused the saved account: remembered across restarts until the phone sets the watch up again. */
    fun markNeedsPairing(context: Context) {
        val store = WatchAccountStore(context.applicationContext)
        if (store.account() != null) store.needsPairing = true
        _current.value = if (store.account() != null) WatchLineStatus.NEEDS_PAIRING else WatchLineStatus.UNPAIRED
    }

    private fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val capabilities = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
