package com.solutions5060.aria.wear

import com.solutions5060.aria.wear.ui.Routes
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WearRoutesTest {
    @Test
    fun spacesBecomePercentTwentyNotPlus() {
        val route = Routes.number("+1 555", "John Smith")
        assertFalse(route.contains("+1"))
        assertEquals("number/%2B1%20555?name=John%20Smith", route)
    }

    @Test
    fun roundTripsThroughPercentDecoding() {
        val name = "Zoë & Co/Ltd+1"
        // No raw '+' remains, so URLDecoder matches what Uri.decode does for this output.
        assertEquals(name, URLDecoder.decode(Routes.enc(name), "UTF-8"))
    }

    @Test
    fun talkOnCanLeaveTheWatchOut() {
        assertEquals("talk_on/102?quick=false&noWatch=true", Routes.talkOn("102", noWatch = true))
        assertEquals("talk_on/102?quick=true&noWatch=false", Routes.talkOn("102", quick = true))
    }

    @Test
    fun threadAndChatRoutesEncodeTheirArguments() {
        assertEquals("thread/d1/%2B13035550100", Routes.thread("d1", "+13035550100"))
        assertEquals("chat/e%202", Routes.chat("e 2"))
    }
}
