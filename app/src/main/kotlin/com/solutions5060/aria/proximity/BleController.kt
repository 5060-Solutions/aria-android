package com.solutions5060.aria.proximity

/** Every condition [BleGate] looks at, read at one moment. */
data class BleInputs(
    val optedIn: Boolean,
    val signedIn: Boolean,
    val supported: Boolean,
    val permissionsGranted: Boolean,
    val bluetoothOn: Boolean,
    val active: Boolean,
) {
    /** [BleGate] is the single rule for whether Bluetooth proximity may run. */
    fun mayRun(): Boolean = BleGate.mayRun(optedIn, signedIn, supported, permissionsGranted, bluetoothOn, active)

    /** Would run were Bluetooth on: worth hearing about it coming on. Decided by the same gate. */
    fun mayRunWhenBluetoothIsOn(): Boolean = copy(bluetoothOn = true).mayRun()
}

/** Follows the Bluetooth on/off broadcast. */
interface BleStateListener {
    fun listen()
    fun unlisten()
}

/**
 * Starts and stops one engine to match [BleGate]. Pure logic: Android reaches
 * it through [BleProximity.refresh].
 */
class BleController {
    private var runner: BleRunner? = null

    @Synchronized
    fun refresh(inputs: BleInputs, listener: BleStateListener, create: () -> BleRunner) {
        if (inputs.mayRunWhenBluetoothIsOn()) listener.listen() else listener.unlisten()
        if (inputs.mayRun()) {
            val current = runner
            if (current != null && current.isRunning()) {
                // Already running: Bluetooth may just have come back, so an advertisement that failed is tried again.
                current.retryNow()
            } else {
                runner = create().also { it.start() }
            }
        } else {
            runner?.stop()
            runner = null
        }
    }

    /** The engine ended itself (the PBX said so); forget it. */
    @Synchronized
    fun engineEnded() {
        runner = null
    }
}
