package com.solutions5060.aria.proximity

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The two clocks the engine needs: wall time for token windows, a monotonic one for sighting ages. */
interface BleClock {
    fun wallMillis(): Long
    fun monoMillis(): Long
}

/** The radio. The Android implementation is the only code that touches `android.bluetooth`. */
interface BleRadio {
    /** Start (or replace) advertising [payload]; the old advertisement is stopped first. False when it could not start. */
    fun startAdvertising(payload: ByteArray): Boolean

    fun stopAdvertising()

    /** Start a scan for the service UUID; each advertisement carrying a token is passed to [onHeard]. False when it could not start. */
    fun startScan(onHeard: (token: String, rssi: Int) -> Unit, onFailed: (code: Int) -> Unit): Boolean

    fun stopScan()
}

sealed interface BleTokenResult {
    data class Ok(val grant: BleGrant) : BleTokenResult
    /** 403: the PBX says Bluetooth is off for this extension. */
    data object OptedOut : BleTokenResult
    /** 404: this registration is gone. */
    data object NoRegistration : BleTokenResult
    /** 429: asked too soon. */
    data object RateLimited : BleTokenResult
    data object Failed : BleTokenResult
}

enum class BleReportResult { Ok, RateLimited, Failed }

/** The PBX calls. */
interface BleBackend {
    suspend fun fetchToken(): BleTokenResult
    suspend fun report(networkHash: String?, seen: List<BleSeen>): BleReportResult
}

/** Why the engine stopped itself, for the caller to act on. */
enum class BleStopReason { OptedOut, NoRegistration }

/**
 * Advertises the PBX-issued token, rotating it as the contract says, and
 * scans for the other devices' tokens and reports them. The caller starts it
 * only when [BleGate] allows and stops it when that stops holding.
 *
 * Fetches a token on [start] and once after each rotation (never more often
 * than every 5 s; a 403 or 404 stops everything), switches to `next` at
 * `rotates_at` by the wall clock, restarting the advertisement so the radio
 * address changes with the token, and sends at most one report per 10 s.
 */
class BleEngine(
    private val scope: CoroutineScope,
    private val radio: BleRadio,
    private val backend: BleBackend,
    private val clock: BleClock,
    private val networkHash: () -> String?,
    private val onStopped: (BleStopReason) -> Unit = {},
) {
    private val sightings = BleSightings()
    private val gate = BleReportGate()
    private val limiter = BleScanStartLimiter()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private var jobs: List<Job> = emptyList()
    private var scanJob: Job? = null
    private var advertised: String? = null

    @Synchronized
    fun isRunning(): Boolean = jobs.isNotEmpty()

    @Synchronized
    fun start() {
        if (jobs.isNotEmpty()) return
        gate.reset()
        jobs = listOf(scope.launch { advertiseLoop() }, scope.launch { reportLoop() })
        startScanning()
    }

    @Synchronized
    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        scanJob?.cancel()
        scanJob = null
        radio.stopScan()
        radio.stopAdvertising()
        advertised = null
        sightings.clear()
    }

    private fun stopFor(reason: BleStopReason) {
        stop()
        onStopped(reason)
    }

    // Scanning ------------------------------------------------------------

    @Synchronized
    private fun startScanning() {
        scanJob?.cancel()
        scanJob = scope.launch {
            while (isActive) {
                val wait = limiter.waitMs(clock.monoMillis())
                if (wait > 0) delay(wait)
                limiter.recordStart(clock.monoMillis())
                val started = radio.startScan(
                    onHeard = { token, rssi -> if (sightings.heard(token, rssi, clock.monoMillis())) wake.trySend(Unit) },
                    // A failed scan is started again, through the limiter.
                    onFailed = { restartScan() },
                )
                if (started) return@launch
                delay(BleScanStartLimiter.MIN_GAP_MS)
            }
        }
    }

    private fun restartScan() {
        scope.launch {
            radio.stopScan()
            synchronized(this@BleEngine) { if (jobs.isNotEmpty()) startScanning() }
        }
    }

    // Advertising ---------------------------------------------------------

    private suspend fun advertiseLoop() {
        var grant: BleGrant? = null
        var lastAttempt: Long? = null
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val now = clock.wallMillis()
            val step = BleRotation.step(grant, now)
            apply(step)
            val fetchIn = BleRotation.fetchDelayMs(grant, now, lastAttempt, failures)
            if (fetchIn <= 0L) {
                lastAttempt = now
                when (val result = backend.fetchToken()) {
                    is BleTokenResult.Ok -> {
                        grant = result.grant
                        // A window that is over by this clock is a clock far from the PBX's: back off, do not poll.
                        failures = if (result.grant.rotatesAtMillis > clock.wallMillis()) 0 else failures + 1
                    }
                    BleTokenResult.OptedOut -> return stopFor(BleStopReason.OptedOut)
                    BleTokenResult.NoRegistration -> return stopFor(BleStopReason.NoRegistration)
                    // Asked too soon: try again after the gap, which is not a failure.
                    BleTokenResult.RateLimited -> Unit
                    BleTokenResult.Failed -> failures++
                }
                continue
            }
            val switchIn = (step as? BleStep.Advertise)?.let { it.untilMillis - now }
            delay(if (switchIn != null) minOf(fetchIn, switchIn.coerceAtLeast(1L)) else fetchIn)
        }
    }

    private fun apply(step: BleStep) {
        when (step) {
            is BleStep.Advertise -> if (step.token != advertised) {
                val payload = BleContract.payload(step.token)
                // The old advertisement is stopped before the new one starts, never both on the air.
                if (advertised != null) radio.stopAdvertising()
                advertised = null
                if (payload != null && radio.startAdvertising(payload)) {
                    advertised = step.token
                    sightings.setOwn(step.token)
                }
            }
            BleStep.Idle -> if (advertised != null) {
                // An expired token is heard by nobody, and is never kept on the air.
                radio.stopAdvertising()
                advertised = null
            }
        }
    }

    // Reporting -----------------------------------------------------------

    private suspend fun reportLoop() {
        while (currentCoroutineContext().isActive) {
            val now = clock.monoMillis()
            if (sightings.isEmpty(now)) {
                wake.receive()
                continue
            }
            val wait = gate.waitMs(now, sightings.hasUnreported(now))
            if (wait > 0) {
                // A newly heard token shortens the wait to the 10 s minimum.
                withTimeoutOrNull(wait) { wake.receive() }
                val after = clock.monoMillis()
                if (gate.waitMs(after, sightings.hasUnreported(after)) > 0) continue
            }
            val at = clock.monoMillis()
            val seen = sightings.snapshot(at)
            if (seen.isEmpty()) continue
            gate.markSent(at)
            try {
                if (backend.report(networkHash(), seen) == BleReportResult.Ok) sightings.markReported(seen.map { it.token })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Counted as sent: the next report waits its turn.
            }
        }
    }
}
