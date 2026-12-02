package com.solutions5060.aria.proximity

/** One token heard, as the PBX takes it in `ble_seen`: whole seconds since it was heard (0 to 120), and the signal. */
data class BleSeen(val token: String, val ageSecs: Int, val rssi: Int)

/**
 * What this phone heard, in memory only (never on disk, never logged): per
 * distinct token, the monotonic time it was last heard and the strongest
 * signal. A token not heard for [RETAIN_MS] is forgotten. Rotations are not
 * joined: each token is its own entry.
 */
class BleSightings {

    private class Entry(var lastMs: Long, var rssi: Int, var reported: Boolean)

    private val entries = LinkedHashMap<String, Entry>()
    private val own = ArrayDeque<String>()

    /** This device's own tokens (current and recent) are never reported: the PBX would ignore them. */
    @Synchronized
    fun setOwn(token: String?) {
        if (token == null) return
        own.remove(token)
        own.addLast(token)
        while (own.size > 3) own.removeFirst()
        entries.remove(token)
    }

    /** Record a hearing; true when [token] is new (or heard again after being forgotten). */
    @Synchronized
    fun heard(token: String, rssi: Int, nowMs: Long): Boolean {
        if (!BleContract.isToken(token) || token in own) return false
        expire(nowMs)
        val e = entries[token]
        if (e == null) {
            entries[token] = Entry(nowMs, rssi, reported = false)
            return true
        }
        e.lastMs = nowMs
        if (rssi > e.rssi) e.rssi = rssi
        return false
    }

    /** The entries to report now: nothing older than [RETAIN_MS], at most [MAX_REPORT], the strongest first. */
    @Synchronized
    fun snapshot(nowMs: Long): List<BleSeen> {
        expire(nowMs)
        return entries.entries
            .sortedWith(compareByDescending<Map.Entry<String, Entry>> { it.value.rssi }.thenByDescending { it.value.lastMs })
            .take(MAX_REPORT)
            .map { BleSeen(it.key, ageSecs(nowMs - it.value.lastMs), it.value.rssi) }
    }

    /** Whether something heard has not been in a report yet. */
    @Synchronized
    fun hasUnreported(nowMs: Long): Boolean {
        expire(nowMs)
        return entries.values.any { !it.reported }
    }

    @Synchronized
    fun markReported(tokens: Collection<String>) {
        tokens.forEach { entries[it]?.reported = true }
    }

    @Synchronized
    fun isEmpty(nowMs: Long): Boolean {
        expire(nowMs)
        return entries.isEmpty()
    }

    @Synchronized
    fun clear() {
        entries.clear()
        own.clear()
    }

    private fun expire(nowMs: Long) {
        entries.values.removeAll { nowMs - it.lastMs > RETAIN_MS }
    }

    companion object {
        const val RETAIN_MS = 120_000L
        const val MAX_REPORT = 32

        fun ageSecs(elapsedMs: Long): Int = (elapsedMs.coerceAtLeast(0L) / 1000L).toInt().coerceAtMost(120)
    }
}

/**
 * When a report may go. A report with `ble_seen` goes when a token is first
 * heard (or heard again after being lost), then every [PERIOD_MS] while any is
 * heard (the contract asks for every 10 to 30 s and at least every 60 s),
 * never within [MIN_GAP_MS] of the last one: the PBX answers 429 and records
 * nothing. A refused or failed report counts as sent, so the retry waits.
 */
class BleReportGate {
    private var lastSentMs: Long? = null

    /** Milliseconds to wait before a report is due, 0 when it is due now. */
    @Synchronized
    fun waitMs(nowMs: Long, hasNew: Boolean): Long {
        val last = lastSentMs ?: return 0L
        val interval = if (hasNew) MIN_GAP_MS else PERIOD_MS
        return (last + interval - nowMs).coerceAtLeast(0L)
    }

    @Synchronized
    fun markSent(nowMs: Long) {
        lastSentMs = nowMs
    }

    @Synchronized
    fun reset() {
        lastSentMs = null
    }

    companion object {
        const val MIN_GAP_MS = 10_000L
        const val PERIOD_MS = 20_000L
    }
}

/**
 * Android starts at most 5 scans in 30 seconds per app and silently ignores
 * the rest. Never more than [MAX_STARTS] in any 30 seconds, and a restart not
 * sooner than [MIN_GAP_MS] after the last start.
 */
class BleScanStartLimiter {
    private val starts = ArrayDeque<Long>()

    /** Milliseconds to wait before a scan may start, 0 when it may now. */
    @Synchronized
    fun waitMs(nowMs: Long): Long {
        while (starts.isNotEmpty() && nowMs - starts.first() >= WINDOW_MS) starts.removeFirst()
        val gap = starts.lastOrNull()?.let { (it + MIN_GAP_MS - nowMs).coerceAtLeast(0L) } ?: 0L
        val window = if (starts.size >= MAX_STARTS) (starts.first() + WINDOW_MS - nowMs).coerceAtLeast(0L) else 0L
        return maxOf(gap, window)
    }

    @Synchronized
    fun recordStart(nowMs: Long) {
        starts.addLast(nowMs)
    }

    companion object {
        const val MAX_STARTS = 4
        const val WINDOW_MS = 30_000L
        const val MIN_GAP_MS = 10_000L
    }
}

/** Whether Bluetooth proximity may run at all. Every condition must hold; nothing scans or advertises otherwise. */
object BleGate {
    fun mayRun(
        optedIn: Boolean,
        signedIn: Boolean,
        supported: Boolean,
        permissionsGranted: Boolean,
        bluetoothOn: Boolean,
        active: Boolean,
    ): Boolean = optedIn && signedIn && supported && permissionsGranted && bluetoothOn && active
}
