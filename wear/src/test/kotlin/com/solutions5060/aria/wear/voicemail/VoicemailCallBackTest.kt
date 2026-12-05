package com.solutions5060.aria.wear.voicemail

import com.solutions5060.aria.wear.ui.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoicemailCallBackTest {
    @Test fun sipUriCallsBackTheUserPart() = assertEquals("101", VoicemailCallBack.target("sip:101@pbx"))

    @Test fun numbersStayAsSent() = assertEquals("+15552014410", VoicemailCallBack.target("+15552014410"))

    @Test fun anonymousCannotBeCalledBack() = assertNull(VoicemailCallBack.target("anonymous"))

    @Test fun sipAnonymousCannotBeCalledBack() = assertNull(VoicemailCallBack.target("sip:anonymous@anonymous.invalid"))

    @Test fun unknownCannotBeCalledBack() = assertNull(VoicemailCallBack.target("Unknown"))

    @Test fun callBackGoesThroughTalkOnWithTapSemantics() =
        assertEquals("talk_on/101?quick=false&noWatch=false", Routes.talkOn(VoicemailCallBack.target("sip:101@pbx")!!))
}
