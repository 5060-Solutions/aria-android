package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.wear.status.WatchLineStatus

/** Where the user talks: on the watch itself, or on another of their devices. */
sealed interface TalkOn {
    data object Watch : TalkOn
    data class Device(val registrationId: String, val label: String) : TalkOn
}

/** Why a "Talk on" choice cannot be used now. */
enum class TalkOnReason { NO_NETWORK, NOT_REGISTERED, NEEDS_PAIRING, NOT_A_NUMBER, DEVICE_UNAVAILABLE, NO_DEVICES }

data class TalkOnOption(val target: TalkOn, val enabled: Boolean, val reason: TalkOnReason?)

object TalkOnOptions {
    /** Watch first (disabled with the reason when it cannot dial), then each device that can place calls and is not current/own. */
    fun build(
        destination: String,
        watch: WatchLineStatus,
        devices: List<MoveDevice>,
        ownRegistrationId: String?,
    ): List<TalkOnOption> {
        val watchReason = when (watch) {
            WatchLineStatus.READY, WatchLineStatus.WAITING_FOR_PUSH -> null
            WatchLineStatus.NO_NETWORK -> TalkOnReason.NO_NETWORK
            WatchLineStatus.NOT_REGISTERED -> TalkOnReason.NOT_REGISTERED
            WatchLineStatus.NEEDS_PAIRING, WatchLineStatus.UNPAIRED -> TalkOnReason.NEEDS_PAIRING
        }
        // Another device is asked over the PBX's REST API, which takes phone numbers and extensions only.
        val remoteOk = RemoteDestination.normalize(destination) != null
        val options = mutableListOf(TalkOnOption(TalkOn.Watch, watchReason == null, watchReason))
        for (d in devices) {
            if (!d.canPlaceCalls || d.current || d.registrationId == ownRegistrationId) continue
            val reason = when {
                !remoteOk -> TalkOnReason.NOT_A_NUMBER
                !d.online -> TalkOnReason.DEVICE_UNAVAILABLE
                else -> null
            }
            options += TalkOnOption(TalkOn.Device(d.registrationId, d.label), reason == null, reason)
        }
        return options
    }
}
