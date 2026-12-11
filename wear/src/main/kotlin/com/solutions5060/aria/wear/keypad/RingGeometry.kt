package com.solutions5060.aria.wear.keypad

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The clock-face ring: twelve keys around the edge of a round screen, clockwise from
 * 12 o'clock: 0 at the top, 1 to 9 where a clock's numbers are, * at 10 and # at 11.
 * Pure arithmetic in any unit (px or dp), so it can be unit tested. Outside the inner
 * circle a point maps by its angle only, so a touch at or past the bezel still lands
 * on the key under it.
 */
object RingGeometry {
    val KEYS: List<Char> = listOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '*', '#')

    /** The inner circle's radius as a fraction of the screen's; inside it is the center content. */
    const val INNER_RADIUS_FRACTION = 0.45f

    private const val WEDGE_DEGREES = 360.0 / 12

    /** Degrees clockwise from 12 o'clock of the point ([x], [y]) on a [size] by [size] square. */
    fun angleOf(x: Float, y: Float, size: Float): Double {
        val c = size / 2
        val degrees = Math.toDegrees(atan2((x - c).toDouble(), (c - y).toDouble()))
        return (degrees + 360.0) % 360.0
    }

    /** The key under ([x], [y]), or null inside the inner circle. */
    fun keyAt(x: Float, y: Float, size: Float, innerRadiusFraction: Float = INNER_RADIUS_FRACTION): Char? {
        val c = size / 2
        if (hypot((x - c).toDouble(), (y - c).toDouble()) < c * innerRadiusFraction) return null
        val index = floor((angleOf(x, y, size) + WEDGE_DEGREES / 2) / WEDGE_DEGREES).toInt() % KEYS.size
        return KEYS[index]
    }

    /** The middle of [key]'s wedge: halfway between the inner circle and the edge, on the wedge's center line. */
    fun keyCenter(key: Char, size: Float, innerRadiusFraction: Float = INNER_RADIUS_FRACTION): Pair<Float, Float> {
        val index = KEYS.indexOf(key)
        require(index >= 0) { "Not a ring key: $key" }
        val c = size / 2
        val r = c * (1 + innerRadiusFraction) / 2
        val radians = Math.toRadians(index * WEDGE_DEGREES)
        return (c + r * sin(radians)).toFloat() to (c - r * cos(radians)).toFloat()
    }

    /** The touch area of one key: its annular wedge from the inner circle to the screen's edge. */
    fun keyArea(size: Float, innerRadiusFraction: Float = INNER_RADIUS_FRACTION): Float {
        val r = size / 2
        val inner = r * innerRadiusFraction
        return (PI * (r * r - inner * inner) / KEYS.size).toFloat()
    }

    /** The length of a key's arc at the screen's edge. */
    fun outerArc(size: Float): Float = (PI * size / KEYS.size).toFloat()

    /** Start angle of [key]'s wedge, in degrees clockwise from 12 o'clock. */
    fun startAngle(key: Char): Float = (KEYS.indexOf(key) * WEDGE_DEGREES - WEDGE_DEGREES / 2).toFloat()
}
