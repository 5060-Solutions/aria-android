package com.solutions5060.aria

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedBoundaryTest {
    @Test fun sharedSourcesDoNotReachIntoTheApp() {
        val forbidden = listOf("com.solutions5060.aria.R", "EngineManager", "CallManager", "AppScope", "com.solutions5060.aria.Txt", "StoredPbxAuth")
        val offenders = File("src/main/kotlin").walk().filter { it.extension == "kt" }
            .filter { f -> forbidden.any { f.readText().contains(it) } }.map { it.path }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
