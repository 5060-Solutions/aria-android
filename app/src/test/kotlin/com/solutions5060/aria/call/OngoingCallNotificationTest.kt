package com.solutions5060.aria.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OngoingCallNotificationTest {

    @Test
    fun promotionIsRequestedOnAndroid16AndLaterOnly() {
        assertFalse(OngoingCallNotification.requestsPromotion(35))
        assertTrue(OngoingCallNotification.requestsPromotion(36))
        assertTrue(OngoingCallNotification.requestsPromotion(37))
    }
}
