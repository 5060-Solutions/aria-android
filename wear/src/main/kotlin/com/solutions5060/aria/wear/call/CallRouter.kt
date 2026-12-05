package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice

/** What to do with a call the user asked for. */
sealed interface CallRoute {
    data class OnWatch(val destination: String) : CallRoute
    data class OnDevice(val destination: String, val device: MoveDevice) : CallRoute

    /** Never placed over VoIP or through the PBX: handed to a phone's dialer. */
    data class Emergency(val destination: String) : CallRoute

    /** Ask the user; [note] says why the remembered choice was not used, or why the pick was refused. */
    data class Choose(val options: List<TalkOnOption>, val note: TalkOnReason?) : CallRoute
}

object CallRouter {
    /** Tap: always the picker (or Emergency). */
    fun pick(destination: String, options: List<TalkOnOption>, isEmergency: (String) -> Boolean): CallRoute =
        if (isEmergency(destination)) CallRoute.Emergency(destination) else CallRoute.Choose(options, null)

    /** Long-press: the remembered choice when it is still enabled, else the picker with the reason. */
    fun quick(
        destination: String,
        last: TalkOn?,
        options: List<TalkOnOption>,
        devices: List<MoveDevice>,
        isEmergency: (String) -> Boolean,
    ): CallRoute {
        if (isEmergency(destination)) return CallRoute.Emergency(destination)
        last ?: return CallRoute.Choose(options, null)
        val option = options.firstOrNull { sameChoice(it.target, last) }
            ?: return CallRoute.Choose(options, TalkOnReason.DEVICE_UNAVAILABLE)
        if (!option.enabled) return CallRoute.Choose(options, option.reason)
        return when (val target = option.target) {
            TalkOn.Watch -> CallRoute.OnWatch(destination)
            is TalkOn.Device -> {
                val device = devices.firstOrNull { it.registrationId == target.registrationId }
                    ?: return CallRoute.Choose(options, TalkOnReason.DEVICE_UNAVAILABLE)
                CallRoute.OnDevice(destination, device)
            }
        }
    }

    /** A picker choice. */
    fun chosen(
        destination: String,
        choice: TalkOn,
        devices: List<MoveDevice>,
        isEmergency: (String) -> Boolean,
    ): CallRoute {
        if (isEmergency(destination)) return CallRoute.Emergency(destination)
        return when (choice) {
            TalkOn.Watch -> CallRoute.OnWatch(destination)
            is TalkOn.Device -> {
                if (RemoteDestination.normalize(destination) == null) {
                    return CallRoute.Choose(emptyList(), TalkOnReason.NOT_A_NUMBER)
                }
                val device = devices.firstOrNull { it.registrationId == choice.registrationId }
                    ?: return CallRoute.Choose(emptyList(), TalkOnReason.DEVICE_UNAVAILABLE)
                CallRoute.OnDevice(destination, device)
            }
        }
    }

    /** A remembered device is matched by registration id; its saved label may be out of date. */
    private fun sameChoice(a: TalkOn, b: TalkOn): Boolean =
        a == TalkOn.Watch && b == TalkOn.Watch ||
            a is TalkOn.Device && b is TalkOn.Device && a.registrationId == b.registrationId
}
