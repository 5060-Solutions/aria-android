package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.move.MoveJson
import com.solutions5060.aria.originate.CallReport
import com.solutions5060.aria.originate.OriginateApi
import com.solutions5060.aria.originate.OriginateError
import com.solutions5060.aria.originate.OriginateException
import com.solutions5060.aria.originate.OriginateJson
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient

/**
 * [OriginateApi] for the watch. Unlike the phone's, it still lists devices when
 * the watch has no registration of its own (the watch need not be able to take
 * calls to ask another device to place one).
 */
class WatchOriginateApi(
    private val client: () -> PbxApiClient,
    private val auth: PbxAuth,
    private val sipInstance: () -> String?,
    private val ownRegistrationId: () -> String?,
) : OriginateApi {

    override fun devices(): List<MoveDevice> {
        val own = ownRegistrationId()
        val body = wrap { auth.withAuth { client().devices(it, sipInstance()) } }
        return OriginateJson.offered(MoveJson.devices(body), own).filterNot { it.current }
    }

    override fun place(destination: String, device: MoveDevice): String {
        // Anything that is not a phone number or extension would only come back as a 400.
        val to = RemoteDestination.normalize(destination) ?: throw OriginateException(OriginateError.MALFORMED)
        return OriginateJson.callId(wrap { auth.withAuth { client().placeDeviceCall(it, to, device.registrationId) } })
    }

    override fun status(callId: String): CallReport {
        val tenant = auth.tenantId() ?: throw OriginateException(OriginateError.NETWORK, "No tenant")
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
