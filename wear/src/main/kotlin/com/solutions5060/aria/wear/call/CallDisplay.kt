package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import java.util.Locale

/** How a caller's name is set on the call screens: two set lines, never clipped. */
object NameLines {
    /**
     * Splits [name] into a first and second line at the space that best balances them
     * ("Alexandra Montgomery-Smith" is "Alexandra" / "Montgomery-Smith"). A single word, or
     * something with no letters (a phone number), stays on one line: the second is null.
     */
    fun split(name: String): Pair<String, String?> {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < 2 || words.none { word -> word.any { it.isLetter() } }) return name.trim() to null
        var best = 1
        var bestWidth = Int.MAX_VALUE
        for (cut in 1 until words.size) {
            val first = words.subList(0, cut).joinToString(" ").length
            val second = words.subList(cut, words.size).joinToString(" ").length
            val width = maxOf(first, second)
            // Ties keep the earlier cut, so the first name leads.
            if (width < bestWidth) {
                best = cut
                bestWidth = width
            }
        }
        return words.subList(0, best).joinToString(" ") to words.subList(best, words.size).joinToString(" ")
    }
}

/** The call timer: counted from when the call began on the other device when it was moved here. */
object CallClock {
    /**
     * Seconds the call has run, or null before it is answered. [originalStartMillis] (epoch ms,
     * set for a moved call) wins over [connectedAtElapsed] (elapsed-realtime ms of the answer here).
     */
    fun elapsedSeconds(connectedAtElapsed: Long?, nowElapsed: Long, originalStartMillis: Long?, nowEpochMillis: Long): Long? = when {
        originalStartMillis != null -> ((nowEpochMillis - originalStartMillis).coerceAtLeast(0L)) / 1_000L
        connectedAtElapsed != null -> ((nowElapsed - connectedAtElapsed).coerceAtLeast(0L)) / 1_000L
        else -> null
    }

    /** "1:27", or "1:02:05" past an hour. */
    fun format(seconds: Long): String {
        val h = seconds / 3_600
        val m = (seconds % 3_600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}

/** The one-tap move target on In call > More. */
object MoveTargets {
    /** The first device the PBX says is nearby, else the first one listed; null when there is none. */
    fun oneTap(targets: List<MoveDevice>): MoveDevice? = targets.firstOrNull { it.nearby } ?: targets.firstOrNull()
}

enum class DeviceKind { WATCH, PHONE, DESK, COMPUTER }

/** Which icon a device gets, judged from its name and SIP user agent. */
object DeviceKinds {
    private val DESK = words("desk", "yealink", "polycom", "poly", "cisco", "grandstream", "snom", "fanvil", "avaya", "mitel")
    private val COMPUTER = words("desktop", "laptop", "computer", "mac", "macbook", "windows", "linux", "browser", "web")

    private fun words(vararg w: String) = w.map { Regex("\\b${Regex.escape(it)}\\b") }

    fun of(label: String, userAgent: String? = null): DeviceKind {
        val text = "$label ${userAgent.orEmpty()}".lowercase(Locale.ROOT)
        return when {
            "watch" in text -> DeviceKind.WATCH
            DESK.any { it.containsMatchIn(text) } -> DeviceKind.DESK
            COMPUTER.any { it.containsMatchIn(text) } -> DeviceKind.COMPUTER
            else -> DeviceKind.PHONE
        }
    }
}

/** The call volume as a fraction of its range, for the crown's volume arc. */
object VolumeLevel {
    fun fraction(volume: Int, min: Int, max: Int): Float =
        if (max <= min) 0f else ((volume - min).toFloat() / (max - min)).coerceIn(0f, 1f)
}
