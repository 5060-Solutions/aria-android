package com.solutions5060.aria.call

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallerVerificationTest {

    private fun badge(result: String?, attest: String? = null) = CallerVerification.of(result, attest)?.badge()

    @Test
    fun mapsResultsToBadges() {
        assertEquals(CallerBadge.VERIFIED, badge("passed", "A"))
        assertEquals(CallerBadge.PARTIAL, badge("passed", "B"))
        assertEquals(CallerBadge.PARTIAL, badge("passed", "C"))
        assertEquals(CallerBadge.PARTIAL, badge("passed"))
        assertEquals(CallerBadge.FAILED, badge("failed"))
        assertNull(badge("none"))
        assertNull(badge(null))
    }

    @Test
    fun anUnknownResultIsTreatedAsAbsent() {
        assertNull(CallerVerification.of("maybe", "A"))
    }

    @Test
    fun attestCountsOnlyWithPassedAndOnlyAsAbc() {
        assertNull(CallerVerification.of("failed", "A")!!.level)
        assertNull(CallerVerification.of("passed", "Z")!!.level)
        assertEquals("A", CallerVerification.of("passed", "a")!!.level)
        assertEquals(CallerBadge.FAILED, badge("failed", "A"))
    }

    @Test
    fun readsPushStrings() {
        val v = CallerVerification.fromPush(mapOf("callerVerification" to "passed", "callerAttest" to "A"))
        assertEquals(CallerBadge.VERIFIED, v!!.badge())
        assertNull(CallerVerification.fromPush(mapOf("callToken" to "t")))
    }

    @Test
    fun readsTheOfferObject() {
        val v = CallerVerification.fromJson(JSONObject("""{"result":"passed","attest":"B","extra":1}"""))
        assertEquals(CallerBadge.PARTIAL, v!!.badge())
        assertNull(CallerVerification.fromJson(null))
        assertEquals(CallerVerification(VerificationResult.NONE), CallerVerification.fromJson(JSONObject("""{"result":"none","attest":null}""")))
    }

    @Test
    fun roundTripsThroughJson() {
        val v = CallerVerification(VerificationResult.PASSED, "A")
        assertEquals(v, CallerVerification.fromJson(v.toJson()))
    }

    @Test
    fun theSettingGatesTheBadge() {
        val v = CallerVerification(VerificationResult.PASSED, "A")
        assertNull(CallerVerificationSetting.badgeToShow(false, v))
        assertEquals(CallerBadge.VERIFIED, CallerVerificationSetting.badgeToShow(true, v))
        assertNull(CallerVerificationSetting.badgeToShow(true, null))
    }
}
