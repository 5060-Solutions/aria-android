package com.solutions5060.aria.proximity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleControllerTest {

    private class FakeRunner : BleRunner {
        var running = false
        var starts = 0
        var stops = 0
        var retries = 0
        override fun start() { running = true; starts++ }
        override fun stop() { running = false; stops++ }
        override fun isRunning() = running
        override fun retryNow() { retries++ }
    }

    private class FakeListener : BleStateListener {
        var listening = false
        override fun listen() { listening = true }
        override fun unlisten() { listening = false }
    }

    private val all = BleInputs(optedIn = true, signedIn = true, supported = true, permissionsGranted = true, bluetoothOn = true, active = true)

    private val created = mutableListOf<FakeRunner>()
    private val listener = FakeListener()
    private val controller = BleController()

    private fun refresh(i: BleInputs) = controller.refresh(i, listener) { FakeRunner().also { created += it } }

    @Test
    fun signingOutStopsTheEngineAndTheListenerAtOnce() {
        refresh(all)
        assertTrue(created.single().running)
        assertTrue(listener.listening)
        refresh(all.copy(signedIn = false))
        assertFalse(created.single().running)
        assertFalse(listener.listening)
    }

    @Test
    fun signingInAgainStartsAFreshEngine() {
        refresh(all)
        refresh(all.copy(signedIn = false))
        refresh(all)
        assertEquals(2, created.size)
        assertTrue(created.last().running)
    }

    @Test
    fun bluetoothOffStopsTheEngineButKeepsListeningForItToComeBack() {
        refresh(all)
        refresh(all.copy(bluetoothOn = false))
        assertFalse(created.single().running)
        assertTrue(listener.listening)
        refresh(all)
        assertEquals(2, created.size)
        assertTrue(created.last().running)
    }

    @Test
    fun aRefreshWhileRunningKeepsTheEngineAndNudgesItsAdvertisement() {
        refresh(all)
        refresh(all)
        assertEquals(1, created.size)
        assertEquals(1, created.single().starts)
        assertEquals(1, created.single().retries)
    }

    @Test
    fun whatMayRunIsDecidedByTheGateAlone() {
        for (bits in 0 until 64) {
            val i = BleInputs(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0, bits and 16 != 0, bits and 32 != 0)
            val c = BleController()
            val runners = mutableListOf<FakeRunner>()
            c.refresh(i, FakeListener()) { FakeRunner().also { runners += it } }
            assertEquals("inputs $i", BleGate.mayRun(i.optedIn, i.signedIn, i.supported, i.permissionsGranted, i.bluetoothOn, i.active), runners.any { it.running })
        }
    }
}
