package com.solutions5060.aria.originate

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.move.MoveJson
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** `GET /tenants/{tid}/calls/{call_id}`: where a call from a device is. */
enum class OriginateStatus(val wire: String) {
    PENDING("pending"),
    RINGING("ringing"),
    CONNECTED("connected"),
    FAILED("failed"),
    EXPIRED("expired");

    val terminal: Boolean get() = this == CONNECTED || this == FAILED || this == EXPIRED

    companion object {
        fun fromWire(value: String?): OriginateStatus? = entries.firstOrNull { it.wire == value }
    }
}

/** The PBX's word on a call: its [status] and, when it gives one, a human-readable [detail] (shown when the call failed). */
data class CallReport(val status: OriginateStatus, val detail: String? = null)

/** Why a call from another device did not start or did not connect. */
enum class OriginateError {
    /** 400. */
    MALFORMED,

    /** 403: the account has no extension to call from. */
    NO_EXTENSION,

    /** 404: that is not one of the user's devices. */
    NOT_YOUR_DEVICE,

    /** 409: the device is offline or cannot place calls. */
    DEVICE_OFFLINE,

    /** 422: the calling rules refuse the number; emergency numbers are among them. */
    CALLING_RULES,

    /** The destination is an emergency number: refused here, before asking the PBX. */
    EMERGENCY,

    /** 429. */
    LIMITS,

    /**
     * The PBX gave no usable call status (401/403/404, or a reply with no known
     * `status`). The call may still be ringing; this phone cannot follow it.
     */
    STATUS_UNAVAILABLE,

    /** The PBX could not start the call (status `failed`). */
    CALL_FAILED,

    /** Nobody answered the device in time (status `expired`). */
    EXPIRED,

    /** The PBX could not be reached, or answered something unexpected. */
    NETWORK;

    companion object {
        fun forCode(code: Int): OriginateError = when (code) {
            400 -> MALFORMED
            403 -> NO_EXTENSION
            404 -> NOT_YOUR_DEVICE
            409 -> DEVICE_OFFLINE
            422 -> CALLING_RULES
            429 -> LIMITS
            else -> NETWORK
        }

        /** The same for the status poll, where 401/403/404 mean no status is available. */
        fun forStatusCode(code: Int): OriginateError = when (code) {
            401, 403, 404 -> STATUS_UNAVAILABLE
            else -> forCode(code)
        }
    }
}

class OriginateException(val error: OriginateError, message: String? = null) : Exception(message ?: error.name)

/** The PBX calls the flow needs. Blocking; a fake stands in for it in tests. */
interface OriginateApi {
    /** The user's devices that can place calls. */
    fun devices(): List<MoveDevice>

    /** Rings only [device], then dials [destination]; returns the PBX's call id. */
    fun place(destination: String, device: MoveDevice): String

    fun status(callId: String): CallReport
}

/** [OriginateApi] over the PBX's REST API. */
class PbxOriginateApi(
    /** Built per request: the PBX address may not be known until the user has signed in. */
    private val client: () -> PbxApiClient,
    private val auth: PbxAuth,
    private val sipInstance: () -> String,
    /** This phone's registration id; it is never offered as a device to call from. */
    private val ownRegistrationId: () -> String?,
) : OriginateApi {

    override fun devices(): List<MoveDevice> {
        // Fail closed: without this phone's own id it could be listed as its own caller.
        val own = ownRegistrationId() ?: throw OriginateException(OriginateError.NETWORK, "This device is not registered")
        return wrap { auth.withAuth { client().devices(it, sipInstance()) } }
            .let { MoveJson.devices(it) }
            .let { OriginateJson.offered(it, own) }
    }

    override fun place(destination: String, device: MoveDevice): String =
        OriginateJson.callId(wrap { auth.withAuth { client().placeDeviceCall(it, destination, device.registrationId) } })

    override fun status(callId: String): CallReport {
        val tenant = auth.tenantId() ?: throw OriginateException(OriginateError.NETWORK, "No tenant")
        // 401/403/404 here mean the PBX does not serve the call's status to this account.
        val body = wrap(OriginateError::forStatusCode) { auth.withAuth { client().tenantCall(it, tenant, callId) } }
        return OriginateJson.status(body)
    }

    private fun wrap(errorFor: (Int) -> OriginateError = OriginateError::forCode, block: () -> String): String = try {
        block()
    } catch (e: PbxApiClient.HttpException) {
        throw OriginateException(errorFor(e.code), e.message)
    } catch (e: java.io.IOException) {
        throw OriginateException(OriginateError.NETWORK, e.javaClass.simpleName)
    }
}

object OriginateJson {

    /** Devices to offer: those that can place calls, other than this phone. */
    fun offered(devices: List<MoveDevice>, ownRegistrationId: String?): List<MoveDevice> =
        devices.filter { it.canPlaceCalls && it.registrationId != ownRegistrationId }

    /** `{"call_id":"<uuid>"}` from the 201. */
    fun callId(json: String): String = try {
        JSONObject(json).optString("call_id", "").ifEmpty { throw OriginateException(OriginateError.NETWORK, "No call id") }
    } catch (e: org.json.JSONException) {
        throw OriginateException(OriginateError.NETWORK, "Unreadable reply")
    }

    /**
     * The one place the call-status reply (`ClickCall`) is read: a top-level
     * `status` and a nullable `detail`. A missing or unknown status is a
     * clear failure, never a silent wait.
     */
    fun status(json: String): CallReport {
        val obj: JSONObject
        val raw = try {
            obj = JSONObject(json)
            obj.optString("status", "")
        } catch (e: org.json.JSONException) {
            throw OriginateException(OriginateError.STATUS_UNAVAILABLE, "Unreadable reply")
        }
        val status = OriginateStatus.fromWire(raw)
            ?: throw OriginateException(OriginateError.STATUS_UNAVAILABLE, "Unknown status")
        val detail = if (obj.isNull("detail")) null else obj.optString("detail", "").trim().ifEmpty { null }
        return CallReport(status, detail)
    }
}

/** Whether the dialer offers "Call from another device". */
object OriginateOffer {
    /** Only once the PBX has named a device to call from, with a number that is not an emergency number. */
    fun visible(canOffer: Boolean, number: String, isEmergency: (String) -> Boolean): Boolean =
        canOffer && number.isNotEmpty() && !isEmergency(number)
}

/** What the "Call from another device" sheet shows. */
sealed interface OriginateState {
    data object Idle : OriginateState
    data object Loading : OriginateState

    /** The devices to pick from; empty means none can place calls now. */
    data class Choosing(val devices: List<MoveDevice>) : OriginateState

    /** The PBX has been asked; [status] is its last word, null until it says. */
    data class Progress(val device: MoveDevice, val status: OriginateStatus?) : OriginateState

    /** Connected: the call is on [device]. */
    data class Connected(val device: MoveDevice) : OriginateState

    /** [detail] is the PBX's own explanation of a failed call, when it gave one. */
    data class Failed(val error: OriginateError, val detail: String? = null) : OriginateState
}

/**
 * Places a call from one of the user's other devices: lists the devices that
 * can, asks the PBX, then follows its status until it connects, fails or
 * expires. The OS and network are behind [OriginateApi], [isEmergency] and
 * [pause], so tests drive it with fakes.
 */
class OriginateFlow(
    private val api: OriginateApi,
    private val isEmergency: (String) -> Boolean,
    private val pause: suspend (millis: Long) -> Unit,
    private val pollMillis: Long = 1_000L,
    private val maxPolls: Int = 45,
    private val maxStatusErrors: Int = 3,
) {
    private val _state = MutableStateFlow<OriginateState>(OriginateState.Idle)
    val state: StateFlow<OriginateState> = _state.asStateFlow()

    private val _canOffer = MutableStateFlow(false)

    /** True once the PBX has returned at least one device that can place calls for this account. */
    val canOffer: StateFlow<Boolean> = _canOffer.asStateFlow()

    /** Asks the PBX quietly whether any device can place a call; no PBX or an error means no. */
    suspend fun probe() {
        _canOffer.value = try {
            api.devices().isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun loadDevices() {
        _state.value = OriginateState.Loading
        _state.value = try {
            OriginateState.Choosing(api.devices())
        } catch (e: CancellationException) {
            throw e
        } catch (e: OriginateException) {
            OriginateState.Failed(e.error)
        } catch (_: Exception) {
            OriginateState.Failed(OriginateError.NETWORK)
        }
    }

    /** Asks the PBX to ring [device] and dial [destination], then follows the call. */
    suspend fun start(destination: String, device: MoveDevice) {
        val to = destination.trim()
        // An emergency number is never dialed from anywhere but this phone.
        if (isEmergency(to)) {
            _state.value = OriginateState.Failed(OriginateError.EMERGENCY)
            return
        }
        _state.value = OriginateState.Progress(device, null)
        val callId = try {
            api.place(to, device)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OriginateException) {
            _state.value = OriginateState.Failed(e.error)
            return
        } catch (_: Exception) {
            _state.value = OriginateState.Failed(OriginateError.NETWORK)
            return
        }
        follow(callId, device)
    }

    private suspend fun follow(callId: String, device: MoveDevice) {
        var errors = 0
        repeat(maxPolls) {
            val report = try {
                api.status(callId).also { errors = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OriginateException) {
                if (e.error == OriginateError.STATUS_UNAVAILABLE) {
                    _state.value = OriginateState.Failed(e.error)
                    return
                }
                if (++errors >= maxStatusErrors) {
                    _state.value = OriginateState.Failed(OriginateError.NETWORK)
                    return
                }
                null
            } catch (_: Exception) {
                if (++errors >= maxStatusErrors) {
                    _state.value = OriginateState.Failed(OriginateError.NETWORK)
                    return
                }
                null
            }
            if (report != null) {
                val status = report.status
                when (status) {
                    OriginateStatus.CONNECTED -> { _state.value = OriginateState.Connected(device); return }
                    OriginateStatus.FAILED -> { _state.value = OriginateState.Failed(OriginateError.CALL_FAILED, report.detail); return }
                    OriginateStatus.EXPIRED -> { _state.value = OriginateState.Failed(OriginateError.EXPIRED); return }
                    else -> _state.value = OriginateState.Progress(device, status)
                }
            }
            pause(pollMillis)
        }
        // Still not connected after the wait: the PBX gives an unanswered ring up on its own.
        _state.value = OriginateState.Failed(OriginateError.EXPIRED)
    }

    fun reset() {
        _state.value = OriginateState.Idle
    }
}
