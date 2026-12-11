package com.solutions5060.aria.wear.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class CurvedTitleTest {
    @Test
    fun shortTitlesStayWhole() {
        assertEquals("(303) 555-0199", curvedTitle("(303) 555-0199"))
        assertEquals("Forwarding", curvedTitle("Forwarding"))
    }

    @Test
    fun longTitlesEndInAnEllipsisOnTheTopArc() {
        val cut = curvedTitle("Maria Gonzalez-Whitfield")
        assertEquals("Maria Gonzalez…", cut)
        assertEquals(CURVED_TITLE_MAX, cut.length)
    }
}
