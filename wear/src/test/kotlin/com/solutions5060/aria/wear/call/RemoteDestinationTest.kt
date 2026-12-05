package com.solutions5060.aria.wear.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteDestinationTest {
    @Test fun stripsFormatting() = assertEquals("+13035550100", RemoteDestination.normalize("+1 (303) 555-0100"))

    @Test fun acceptsExtension() = assertEquals("102", RemoteDestination.normalize("102"))

    @Test fun stripsTel() = assertEquals("3035550100", RemoteDestination.normalize("tel:303.555.0100"))

    @Test fun refusesFeatureCode() = assertNull(RemoteDestination.normalize("*97"))

    @Test fun refusesSipUser() = assertNull(RemoteDestination.normalize("alice"))

    @Test fun refusesTooLong() = assertNull(RemoteDestination.normalize("1".repeat(33)))

    @Test fun refusesEmpty() = assertNull(RemoteDestination.normalize("  "))

    @Test fun refusesTelWithLetters() = assertNull(RemoteDestination.normalize("tel:1800FLOWERS"))
}
