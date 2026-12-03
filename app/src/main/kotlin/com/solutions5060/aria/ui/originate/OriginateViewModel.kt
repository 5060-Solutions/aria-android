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
        ),
        isEmergency = EmergencyRouting::isEmergency,
        pause = { delay(it) },
    )

    val state: StateFlow<OriginateState> = flow.state

    private var job: Job? = null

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
