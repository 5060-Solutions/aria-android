package com.solutions5060.aria.wear.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastChoiceStoreTest {
    @Test
    fun roundTrips() {
        for (c in listOf(TalkOn.Watch, TalkOn.Device("r1", "Pixel"))) {
            assertEquals(c, PrefsLastChoiceStore.decode(PrefsLastChoiceStore.encode(c)))
        }
    }

    @Test
    fun malformedOrEmptyIsNull() {
        assertNull(PrefsLastChoiceStore.decode(null))
        assertNull(PrefsLastChoiceStore.decode(""))
        assertNull(PrefsLastChoiceStore.decode("{not json"))
        assertNull(PrefsLastChoiceStore.decode("""{"kind":"device","id":"","label":"x"}"""))
        assertNull(PrefsLastChoiceStore.decode("""{"kind":"device","label":"x"}"""))
        assertNull(PrefsLastChoiceStore.decode("""{"kind":"other"}"""))
    }
}
