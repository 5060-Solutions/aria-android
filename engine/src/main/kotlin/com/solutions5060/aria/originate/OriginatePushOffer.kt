package com.solutions5060.aria.originate

/** The marker the gateway's offer carried (`x_aria_originate`), read by the same character rules. */
fun OriginatePush.Companion.fromOffer(marker: uniffi.aria_mobile.OriginateMarker?): OriginatePush? =
    marker?.let { from(mapOf(OriginatePush.KEY_ID to it.id, OriginatePush.KEY_TO to it.to)) }
