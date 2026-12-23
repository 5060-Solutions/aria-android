package com.solutions5060.aria.wear.account

import android.content.Context
import android.util.Log
import com.solutions5060.aria.provisioning.defaultSipPort
import com.solutions5060.aria.service.DeviceIdentity
import com.solutions5060.aria.service.GatewayTokenRenewal
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.wear.service.WatchEngine
import com.solutions5060.aria.wear.service.WatchPush
import com.solutions5060.aria.wear.status.WatchStatus
import uniffi.aria_mobile.MobileException
import uniffi.aria_mobile.SipCredentials
import java.io.IOException

sealed interface WatchRegistrationResult {
    data class Registered(val pbxDeviceId: String, val gatewayDeviceId: String) : WatchRegistrationResult

    /** The PBX or the gateway does not accept the "wearos" platform (yet). */
    data object PlatformUnsupported : WatchRegistrationResult

    /** The saved account can no longer sign in, or the PBX no longer knows this device. */
    data object NeedsPairing : WatchRegistrationResult

    /** A legacy server rejected registration while this watch is waiting for Firebase. */
    data object NoPushToken : WatchRegistrationResult

    data class Failed(val error: WatchPairError) : WatchRegistrationResult
}

/** The push gateway, as far as registration needs it. */
interface WatchGateway {
    /** Registers this watch with the gateway and returns the gateway's device id. Blocks. */
    fun register(gatewayUrl: String, gatewayToken: String, credentials: SipCredentials, pushToken: String): String
}

/**
 * Signs the watch in to the PBX itself, registers it there as its own device
 * (platform "wearos"), then registers it with the push gateway. There is no
 * fallback to another platform value. Blocks on the network.
 */
class WatchRegistration(
    private val client: () -> PbxApiClient,
    private val auth: WatchPbxAuth,
    private val store: WatchAccountStore,
    private val gateway: WatchGateway,
    private val pushToken: () -> String,
    /** The watch's model and app version, sent to the PBX with the registration. */
    private val identity: () -> DeviceIdentity,
    private val log: (String) -> Unit = { Log.w("WatchRegistration", it) },
) {
    fun register(): WatchRegistrationResult {
        // A new watch can sign in and dial while Firebase provisions incoming calls.
        // Only the delivery token is optional. Both authenticated registrations still have to succeed.
        val token = pushToken().ifBlank { store.pushToken.orEmpty() }
        store.pushSyncPending = true
        store.pushToken = token.ifEmpty { null }
        return try {
            val jwt = auth.relogin()
            val pbxClient = client()
            val device = try {
                registerWithPbx(store, pbxClient, jwt, token, identity())
            } catch (e: PbxApiClient.HttpException) {
                if (e.code == 400 && token.isEmpty()) return WatchRegistrationResult.NoPushToken
                if (e.code == 400) return WatchRegistrationResult.PlatformUnsupported
                throw e
            }
            if (device.deviceId.isBlank()) return WatchRegistrationResult.Failed(WatchPairError.NETWORK)
            val gatewayToken = device.gatewayToken?.takeIf { it.isNotBlank() }
                ?: pbxClient.renewGatewayToken(jwt, device.deviceId)
            if (gatewayToken.isBlank()) return WatchRegistrationResult.Failed(WatchPairError.SIGN_IN_FAILED)
            store.gatewayToken = gatewayToken
            val credentials = store.sipCredentials() ?: return needsPairing()
            val gatewayId = gateway.register(
                store.gatewayUrl ?: WearPlatform.DEFAULT_GATEWAY_URL,
                gatewayToken,
                credentials,
                token,
            )
            if (gatewayId.isBlank()) return WatchRegistrationResult.Failed(WatchPairError.NETWORK)
            store.pushSyncPending = token.isEmpty()
            WatchRegistrationResult.Registered(device.deviceId, gatewayId)
        } catch (_: NeedsPairingException) {
            needsPairing()
        } catch (e: PbxApiClient.HttpException) {
            when (e.code) {
                // The PBX no longer knows the device it issued: pairing starts over.
                404 -> needsPairing()
                401, 403 -> WatchRegistrationResult.Failed(WatchPairError.SIGN_IN_FAILED)
                else -> WatchRegistrationResult.Failed(WatchPairError.NETWORK)
            }
        } catch (_: IOException) {
            WatchRegistrationResult.Failed(WatchPairError.NETWORK)
        } catch (_: MobileException.AuthenticationException) {
            WatchRegistrationResult.Failed(WatchPairError.SIGN_IN_FAILED)
        } catch (e: Exception) {
            // The gateway refused or could not be reached. With today's core, the gateway
            // refusing "wearos" cannot be told apart from a network error.
            log("Registration failed: ${e.javaClass.simpleName}")
            WatchRegistrationResult.Failed(WatchPairError.NETWORK)
        }
    }

    /** The result and the persisted status agree: the account is unusable until the phone sets it up again. */
    private fun needsPairing(): WatchRegistrationResult {
        store.needsPairing = true
        return WatchRegistrationResult.NeedsPairing
    }

    companion object {
        /** The registration for the running app: real PBX, Firebase and gateway. */
        fun of(context: Context): WatchRegistration {
            val appContext = context.applicationContext
            val store = WatchAccountStore(appContext)
            val client = { PbxApiClient(store.account()?.apiUrl ?: throw NeedsPairingException("No account")) }
            val auth = WatchPbxAuth(store, client) { WatchStatus.markNeedsPairing(appContext) }
            return WatchRegistration(client, auth, store, WatchEngine.gateway(appContext), pushToken = {
                WatchPush.fetchToken()
            }, identity = { DeviceIdentity.current(appContext) })
        }

        /**
         * `POST /api/v1/devices/register` as a watch, saving the device id,
         * gateway URL and any transport it returns. A 502/503 that still
         * stored the device yields a registration without a gateway token:
         * the caller renews one. Other failures are thrown.
         */
        internal fun registerWithPbx(
            store: WatchAccountStore,
            client: PbxApiClient,
            jwt: String,
            pushToken: String,
            identity: DeviceIdentity,
        ): GatewayTokenRenewal.Registration {
            var gatewayUrl = store.gatewayUrl ?: WearPlatform.DEFAULT_GATEWAY_URL
            var gatewayToken: String? = null
            val deviceId = try {
                val device = client.registerDevice(
                    jwt,
                    pushToken,
                    WearPlatform.PLATFORM,
                    deviceName = identity.model,
                    appVersion = identity.appVersion,
                )
                gatewayUrl = device.gatewayUrl.ifEmpty { WearPlatform.DEFAULT_GATEWAY_URL }
                gatewayToken = device.gatewayToken.ifEmpty { null }
                device.sipTransport?.let { store.saveTransport(it, device.sipPort ?: defaultSipPort(it)) }
                device.deviceId
            } catch (e: PbxApiClient.HttpException) {
                // The PBX stored the device but got no gateway token (gateway down).
                val storedId = e.deviceId
                if ((e.code != 502 && e.code != 503) || storedId == null) throw e
                storedId
            }
            store.pbxDeviceId = deviceId
            store.gatewayUrl = gatewayUrl
            return GatewayTokenRenewal.Registration(deviceId, gatewayToken)
        }
    }
}
