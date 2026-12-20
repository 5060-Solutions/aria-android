package com.solutions5060.aria.service

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.hold.HoldReturnPush
import kotlinx.coroutines.launch
import uniffi.aria_mobile.PushCallPayload

/**
 * Firebase Cloud Messaging service for receiving push notifications.
 *
 * When a VoIP push arrives, reports the call to the Telecom framework
 * via ConnectionService (Android's equivalent of CallKit). That is the only
 * path to an incoming-call UI.
 */
class AriaFirebaseMessagingService : FirebaseMessagingService() {

    companion object {
        private const val TAG = "AriaFCM"
    }

    override fun onNewToken(token: String) {
        // Do not log the token: it is what the gateway pushes calls to.
        Log.i(TAG, "FCM token refreshed")

        // Remember it now, so a registration that starts before the update
        // below finishes still uses the new token.
        val context = applicationContext
        EngineManager.rememberPushToken(context, token)

        // The PBX and gateway round-trips (and any token renewal) can outlast
        // this service, which Android may stop once this returns, so they run
        // in the process-wide scope. If the app was never provisioned the
        // token is only remembered for the eventual first registration.
        AppScope.scope.launch {
            try {
                EngineManager.updatePushToken(context, token)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update push token: ${e.message}")
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // Do not log message.data — it carries the call token and other secrets.
        Log.i(TAG, "FCM message received (${message.data.size} data keys)")

        val data = message.data
        val recipient = PhoneLines.accounts.value.recipient(data["lineId"]) ?: return
        val lineId = recipient.route
        // The message and hold inboxes belong to the signed-in account.
        if (!recipient.primary && data["callToken"] == null && data["call_token"] == null) return

        // A text message (`type: sms`): a notification that opens the thread.
        if (recipient.primary && com.solutions5060.aria.messaging.MessagingNotifier.handlePush(applicationContext, data)) return

        // A Hold for me alert (missed pickup and the like): a banner with Call again while the app is open,
        // carrying the push's own title and body since the system shows no notification in the foreground.
        // In the background the system's notification shows it and a tap delivers `data` to MainActivity.
        if (recipient.primary && data["type"] == "hold_wait") {
            com.solutions5060.aria.hold.HoldForMeCoordinator.onForegroundPush(
                data,
                message.notification?.title,
                message.notification?.body,
            )
            return
        }

        // Check if this is a VoIP call notification
        // Gateway sends camelCase keys
        val callToken = data["callToken"] ?: data["call_token"] ?: return
        val callerUri = data["callerUri"] ?: data["caller_uri"] ?: "Unknown"
        val callerName = data["callerName"] ?: data["caller_name"]
        val gatewayUrl = data["gatewayUrl"] ?: data["gateway_url"] ?: "https://push.ariaroute.com"

        val holdReturn = HoldReturnPush.from(data).takeIf { recipient.primary }
        // The PBX's verdict on the caller ID, and whether this ring is the PBX starting a call placed from this phone.
        val verification = com.solutions5060.aria.call.CallerVerification.fromPush(data)
        val originate = com.solutions5060.aria.originate.OriginatePush.from(data)

        // Record the token as coming from a genuine push so the exported
        // MainActivity will accept it (and reject any injected/fabricated token).
        IncomingCallService.expectCallToken(callToken)

        // Neither the token nor the caller is logged.
        Log.i(TAG, "Incoming call push")

        // Ring first; building the engine below can take a network round-trip.
        // A repeated push for a call already handled is dropped entirely.
        // An originate ring is shown as the user's own call: to the number, named "Your call to …" to Telecom.
        val shownUri = originate?.let { "sip:${it.to}" } ?: callerUri
        val shownName = originate?.let {
            com.solutions5060.aria.Txt.get(
                com.solutions5060.aria.R.string.originate_ringing, "Your call to %1\$s",
                com.solutions5060.aria.originate.OriginateCall.shownNumber(it.to),
            )
        } ?: callerName
        if (!CallManager.reportIncomingCall(
                applicationContext, callToken, shownUri, shownName, holdReturn?.id, holdReturn?.name,
                callerVerification = verification, originateTo = originate?.to, originateId = originate?.id,
                returning = com.solutions5060.aria.call.ReturningCall.fromPush(data), lineId = lineId,
            )
        ) return
        // The far party is back: the wait's transcript and state come from the socket and REST, which may not be running.
        if (holdReturn?.id != null) {
            com.solutions5060.aria.AppScope.scope.launch {
                com.solutions5060.aria.hold.HoldForMeCoordinator.ensureListening(applicationContext)
            }
        }

        // Fetch the offer so the engine knows the call: it is what lets the
        // engine report a caller who hangs up before we answer. This runs on
        // Firebase's background thread, so blocking here is fine.
        try {
            val engine = PhoneLines.ensure(applicationContext, lineId) ?: return
            val payload = PushCallPayload(
                callToken = callToken,
                callerUri = callerUri,
                callerName = callerName,
                gatewayUrl = gatewayUrl,
            )
            PhoneLines.withAuthRetry(applicationContext, lineId) { engine.handlePushNotification(payload) }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to handle push notification: $e")
        }
    }
}
