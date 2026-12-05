package com.solutions5060.aria.wear.call

import com.solutions5060.aria.wear.status.WatchLineStatus

/** What the Talk on screen does the moment it opens, before it asks the PBX for anything. */
sealed interface TalkOnStart {
    /** Leave at once: an emergency number, or a remembered Watch that works. */
    data class Go(val route: CallRoute) : TalkOnStart

    /** The remembered choice is the watch and its status has not been read yet. */
    data object NeedStatus : TalkOnStart

    /** Show the picker, with [note] saying why the remembered choice was not used. */
    data class Ask(val note: TalkOnReason?) : TalkOnStart

    /** Load the user's devices; then (on a long-press) [CallRouter.quick] decides, else the picker shows. */
    data object LoadDevices : TalkOnStart
}

object TalkOnEntry {
    /**
     * The emergency check comes first and needs nothing else: not the watch's status, not the device list.
     * [watch] is null until the status has been read.
     */
    fun start(
        destination: String,
        quick: Boolean,
        last: TalkOn?,
        watch: WatchLineStatus?,
        isEmergency: (String) -> Boolean,
    ): TalkOnStart {
        val picked = CallRouter.pick(destination, emptyList(), isEmergency)
        if (picked is CallRoute.Emergency) return TalkOnStart.Go(picked)
        // A remembered Watch needs no device list, so it goes straight on once the status is known.
        if (!quick || last != TalkOn.Watch) return TalkOnStart.LoadDevices
        watch ?: return TalkOnStart.NeedStatus
        val options = TalkOnOptions.build(destination, watch, emptyList(), ownRegistrationId = null)
        return when (val route = CallRouter.quick(destination, last, options, emptyList(), isEmergency)) {
            is CallRoute.Choose -> TalkOnStart.Ask(route.note)
            else -> TalkOnStart.Go(route)
        }
    }
}
