package com.solutions5060.aria.ui.call

import uniffi.aria_mobile.CallStats
import uniffi.aria_mobile.CallQuality as CoreQuality

/**
 * The call-quality segment of the top capsule ("▂▄▆ Good"). The core rates
 * the call from its estimated MOS (`call_stats`); [Unknown] is on hold or too
 * early to judge, shown as unlit bars.
 */
enum class CallQuality(val bars: Int) {
    Unknown(0),
    Good(3),
    Fair(2),
    Poor(1),
    ;

    companion object {
        /** The rating of [stats], or [Unknown] while there are none. */
        fun of(stats: CallStats?): CallQuality = when (stats?.quality) {
            CoreQuality.GOOD -> Good
            CoreQuality.FAIR -> Fair
            CoreQuality.POOR -> Poor
            CoreQuality.UNKNOWN, null -> Unknown
        }
    }
}
