package com.solutions5060.aria.wear.account

import com.solutions5060.aria.service.PbxApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchAccountStoreTest {
    private val plain = MapKeyValueStore()
    private val secure = MapKeyValueStore()

    private fun store() = WatchAccountStore(plain, secure)

    @Test
    fun needsPairingSurvivesANewStoreAndClearsOnWipe() {
        store().apply { save(testPayload()); needsPairing = true }
        assertTrue(store().needsPairing)
        store().wipe()
        assertFalse(store().needsPairing)
    }

    @Test
    fun saveClearsNeedsPairing() {
        store().apply { save(testPayload()); needsPairing = true; save(testPayload(generation = 101)) }
        assertFalse(store().needsPairing)
    }

    @Test
    fun wipeKeepsLastUnpairedGenerationAndClearsSecrets() {
        store().apply {
            save(testPayload())
            saveLogin(PbxApiClient.LoginResult("jwt", "e", "t"))
            gatewayToken = "gt"
            lastUnpairedGeneration = 7
            wipe()
        }
        assertEquals(7L, store().lastUnpairedGeneration)
        assertTrue(secure.map.isEmpty())
        assertEquals(setOf("watch_last_unpaired_generation"), plain.map.keys)
        assertNull(store().account())
    }
}
