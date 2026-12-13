package com.solutions5060.aria.call

import uniffi.aria_mobile.MobileException

/**
 * The core's `handle_push_notification` failure for a call that ended (answered on another device, or the
 * caller gave up) before this device fetched its offer. The core has then reported `Ended` for
 * `incoming-<call_token>` with the reason, so the ring ends from that event: never as a plain missed call.
 */
object EndedBeforeOffer {
    /** The core's `ENDED_BEFORE_OFFER`, inside the `CallFailed` message. */
    const val MESSAGE = "the call ended before its offer was fetched"

    fun matches(error: Throwable): Boolean =
        error is MobileException.CallFailed && error.message?.contains(MESSAGE) == true
}
