package com.solutions5060.aria.ui.originate

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.call.EmergencyRouting
import com.solutions5060.aria.move.CallMoveCoordinator
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.originate.OriginateFlow
import com.solutions5060.aria.originate.OriginateState
import com.solutions5060.aria.originate.PbxOriginateApi
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** "Call from another device": the devices that can place a call, and the call's progress. */
class OriginateViewModel(application: Application) : AndroidViewModel(application) {

    private val auth = StoredPbxAuth(application)

    private val flow = OriginateFlow(
        api = PbxOriginateApi(
            client = { PbxApiClient(auth.apiUrl()) },
            auth = auth,
            sipInstance = { CallMoveCoordinator.sipInstance(application) },
            // This phone's own registration id (the PBX's `/me/devices/current`), so it is never offered.
            ownRegistrationId = { CallMoveCoordinator.resolveOwnRegistration() },
        ),
        isEmergency = EmergencyRouting::isEmergency,
        pause = { delay(it) },
    )

    val state: StateFlow<OriginateState> = flow.state

    /** Whether the dialer may offer "Call from another device" at all. */
    val canOffer: StateFlow<Boolean> = flow.canOffer

    private var job: Job? = null

    /** Quietly checks, once the PBX is known, whether any other device can place a call. */
    fun probe() {
        viewModelScope.launch(Dispatchers.IO) { flow.probe() }
    }

    fun load() {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) { flow.loadDevices() }
    }

    fun start(destination: String, device: MoveDevice) {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) { flow.start(destination, device) }
    }

    /** Back to the device list. */
    fun back() {
        job?.cancel()
        load()
    }

    fun close() {
        job?.cancel()
        flow.reset()
    }
}
