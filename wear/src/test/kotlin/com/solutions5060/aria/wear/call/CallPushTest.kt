package com.solutions5060.aria.wear.call

import com.solutions5060.aria.originate.OriginatePush
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallPushTest {
    @Test
    fun readsCamelCase() {
        val push = CallPush.from(
            mapOf(
                "callToken" to "t1",
                "callerUri" to "sip:+13035550100@pbx.example.com",
                "callerName" to "Alex",
                "gatewayUrl" to "https://gw.example.com",
            ),
        )
        assertEquals(CallPush("t1", "sip:+13035550100@pbx.example.com", "Alex", "https://gw.example.com", null), push)
    }

    @Test
    fun readsSnakeCase() {
        val push = CallPush.from(
            mapOf(
                "call_token" to "t1",
                "caller_uri" to "sip:102@pbx.example.com",
                "caller_name" to "Sam",
                "gateway_url" to "https://gw.example.com",
            ),
        )
        assertEquals(CallPush("t1", "sip:102@pbx.example.com", "Sam", "https://gw.example.com", null), push)
    }

    @Test
    fun noTokenIsNotACall() {
        assertNull(CallPush.from(mapOf("callerUri" to "sip:102@pbx.example.com", "type" to "sms")))
        assertNull(CallPush.from(mapOf("callToken" to "  ")))
    }

    @Test
    fun readsOriginateMarker() {
        val push = CallPush.from(
            mapOf(
                "callToken" to "t1",
                "callerUri" to "sip:pbx@pbx.example.com",
                OriginatePush.KEY_ID to "o-1",
                OriginatePush.KEY_TO to "+13035550100",
            ),
        )
        assertEquals(OriginatePush("o-1", "+13035550100"), push?.originate)
    }

    @Test
    fun readsReturning() {
        assertEquals(true, CallPush.from(mapOf("callToken" to "t1", "returning" to "move"))?.returning)
        assertEquals(false, CallPush.from(mapOf("callToken" to "t1", "returning" to ""))?.returning)
        assertEquals(false, CallPush.from(mapOf("callToken" to "t1"))?.returning)
    }

    @Test
    fun missingFieldsFallBackLikeThePhone() {
        val push = CallPush.from(mapOf("callToken" to "t1"))!!
        assertEquals("Unknown", push.callerUri)
        assertNull(push.callerName)
        assertEquals("https://push.ariaroute.com", push.gatewayUrl)
    }

    @Test
    fun noCallPushWithoutAnAccount() {
        val data = mapOf("callToken" to "t1", "callerUri" to "sip:102@pbx.example.com")
        assertNull(CallPush.forWatch(data, hasAccount = false))
        assertEquals("t1", CallPush.forWatch(data, hasAccount = true)?.callToken)
    }

    @Test
    fun readsTheMoveMarkerInBothSpellings() {
        val base = mapOf("callToken" to "t1", "callerUri" to "sip:102@pbx")
        val camel = CallPush.from(base + mapOf("moveId" to "m-1", "moveFrom" to "Pixel 9 Pro"))!!
        assertEquals("m-1", camel.moveId)
        assertEquals("Pixel 9 Pro", camel.moveFrom)
        val snake = CallPush.from(base + mapOf("move_id" to "m-2", "move_from" to "Desk"))!!
        assertEquals("m-2", snake.moveId)
        assertEquals("Desk", snake.moveFrom)
        val none = CallPush.from(base + mapOf("moveId" to " "))!!
        assertNull(none.moveId)
        assertNull(none.moveFrom)
    }
}
