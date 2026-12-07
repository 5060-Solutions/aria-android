package com.solutions5060.aria

import com.solutions5060.aria.service.EnginePrefs
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineBoundaryTest {
    @Test fun engineSourcesDoNotReachIntoTheApp() {
        val forbidden = listOf("com.solutions5060.aria.R", "EngineManager", "CallManager", "AppScope", "com.solutions5060.aria.Txt")
        val offenders = File("src/main/kotlin").walk().filter { it.extension == "kt" }
            .filter { f -> forbidden.any { f.readText().contains(it) } }.map { it.path }.toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun gatewayIdsUseTheAppPrefsFile() = assertEquals("aria_prefs", EnginePrefs.NAME)
}
