package com.solutions5060.aria.wear.keypad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class RingGeometryTest {
    private val size = 192f
    private val c = size / 2

    /** A point [r] from the center at [degrees] clockwise from 12 o'clock. */
    private fun at(degrees: Double, r: Float = c * 0.8f): Pair<Float, Float> {
        val rad = Math.toRadians(degrees)
        return (c + r * sin(rad)).toFloat() to (c - r * cos(rad)).toFloat()
    }

    private fun key(degrees: Double, r: Float = c * 0.8f): Char? = at(degrees, r).let { (x, y) -> RingGeometry.keyAt(x, y, size) }

    @Test
    fun keysSitWhereTheClockNumbersAre() {
        assertEquals('0', key(0.0))
        assertEquals('0', RingGeometry.keyAt(c, 4f, size))
        assertEquals('1', key(30.0))
        assertEquals('3', key(90.0))
        assertEquals('6', key(180.0))
        assertEquals('9', key(270.0))
        assertEquals('*', key(300.0))
        assertEquals('#', key(330.0))
    }

    @Test
    fun wedgeBoundariesSplitHalfwayBetweenKeys() {
        assertEquals('0', key(14.0))
        assertEquals('1', key(16.0))
        assertEquals('0', key(346.0))
        assertEquals('#', key(344.0))
    }

    @Test
    fun centerIsNotAKey() {
        assertNull(RingGeometry.keyAt(c, c, size))
        assertNull(key(90.0, r = c * 0.4f))
    }

    @Test
    fun pointsAtOrBeyondTheEdgeStillMapByAngle() {
        assertEquals('3', key(90.0, r = c))
        assertEquals('3', key(90.0, r = c * 1.2f))
        assertEquals('6', RingGeometry.keyAt(c, size + 10f, size))
    }

    @Test
    fun everyKeyCenterMapsToItsKey() {
        for (k in RingGeometry.KEYS) {
            val (x, y) = RingGeometry.keyCenter(k, size)
            assertEquals(k, RingGeometry.keyAt(x, y, size))
        }
    }

    @Test
    fun keysAreBigEnoughOnBothWatchSizes() {
        // 41 mm class (192 dp) and 45 mm class (227 dp) round screens.
        assertTrue(RingGeometry.keyArea(192f) >= 1_900f)
        assertTrue(RingGeometry.keyArea(227f) >= 2_300f)
        // At the bezel, where a finger rests, each key is at least 48 dp wide.
        assertTrue(RingGeometry.outerArc(192f) >= 48f)
    }
}
