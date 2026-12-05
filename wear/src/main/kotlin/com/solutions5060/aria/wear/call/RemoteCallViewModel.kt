package com.solutions5060.aria.wear.call

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.originate.OriginateFlow
import com.solutions5060.aria.originate.OriginateState
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.wear.account.WatchApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The user's other devices, and a call placed from one of them. Nothing here polls once the screen is gone. */
class RemoteCallViewModel(app: Application) : AndroidViewModel(app) {
    private val auth = WatchApi.auth(app)

    private val flow = OriginateFlow(
        api = WatchOriginateApi(
            client = { WatchApi.client(app) },
            auth = auth,
            sipInstance = { GatewayDeviceIds.of(app).sipInstance() },
            ownRegistrationId = { WatchOwnRegistration.resolve(app) },
        ),
        isEmergency = WatchEmergency::isEmergency,
        pause = { delay(it) },
    )

    val state: StateFlow<OriginateState> = flow.state

    private var job: Job? = null

    /** Lists the devices that can place a call. */
    fun load() {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) { flow.loadDevices() }
    }

    /** Rings [device], then dials [destination]. A second call while one is under way is ignored. */
    fun start(destination: String, device: MoveDevice) {
        if (flow.state.value != OriginateState.Idle) return
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) { flow.start(destination, device) }
    }

    fun reset() {
        job?.cancel()
        flow.reset()
    }

    override fun onCleared() {
        job?.cancel()
    }
}
