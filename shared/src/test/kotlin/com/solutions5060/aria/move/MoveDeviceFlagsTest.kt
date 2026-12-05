package com.solutions5060.aria.move

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveDeviceFlagsTest {
    @Test
    fun readsCurrentAndNearby() {
        val d = MoveJson.device(
            """{"registration_id":"r","label":"Pixel","online":true,"can_place_calls":true,"current":true,"nearby":true}""",
        )
        assertNotNull(d)
        assertTrue(d!!.current && d.nearby)
    }

    @Test
    fun absentFlagsAreFalse() {
        val d = MoveJson.device("""{"registration_id":"r","label":"Pixel","online":true}""")!!
        assertFalse(d.current)
        assertFalse(d.nearby)
    }
}
