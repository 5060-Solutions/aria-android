package com.solutions5060.aria.proximity

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BleContractTest {

    private val token = "00112233445566778899aabb"

    private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun theServiceUuidIsTheContractsAndLittleEndianOnTheAirWhenSerialized() {
        assertEquals("a642376b-8d80-4796-94ab-c41817c6e2b7", BleContract.SERVICE_UUID.toString())
    }

    @Test
    fun thePayloadIsTheVersionByteAndTheTwelveTokenBytes() {
        val p = BleContract.payload(token)!!
        assertEquals(13, p.size)
        // The contract's worked example.
        assertArrayEquals(bytes("0100112233445566778899aabb"), p)
        assertEquals(token, BleContract.tokenFromPayload(p))
    }

    @Test
    fun onlyTwentyFourLowercaseHexDigitsAreAToken() {
        assertTrue(BleContract.isToken(token))
        assertFalse(BleContract.isToken(token.uppercase()))
        assertFalse(BleContract.isToken("00112233445566778899aab"))
        assertFalse(BleContract.isToken("00112233445566778899aabbcc"))
        assertFalse(BleContract.isToken("zz112233445566778899aabb"))
        assertFalse(BleContract.isToken(null))
        assertNull(BleContract.payload("00112233445566778899aabbccddeeff"))
    }

    @Test
    fun aPayloadOfAnotherVersionOrLengthIsIgnored() {
        assertNull(BleContract.tokenFromPayload(bytes("0200112233445566778899aabb")))
        assertNull(BleContract.tokenFromPayload(bytes("0100112233445566778899aa")))
        assertNull(BleContract.tokenFromPayload(bytes("0100112233445566778899aabbcc")))
        assertNull(BleContract.tokenFromPayload(null))
    }

    @Test
    fun theTokenUuidFormIsTheContractsExample() {
        val u = BleContract.tokenUuid(token)!!
        assertEquals("01001122-3344-5566-7788-99aabb000000", u.toString())
        assertEquals(token, BleContract.tokenFromUuid(u))
    }

    @Test
    fun otherUuidsAreNotTokenUuids() {
        assertNull(BleContract.tokenFromUuid(BleContract.SERVICE_UUID))
        // A standard 16-bit service (heart rate) is not one.
        assertNull(BleContract.tokenFromUuid(UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")))
        // Right version, no marker.
        assertNull(BleContract.tokenFromUuid(UUID.fromString("01001122-3344-5566-7788-99aabbccddee")))
        // Marker, wrong version.
        assertNull(BleContract.tokenFromUuid(UUID.fromString("02001122-3344-5566-7788-99aabb000000")))
    }

    @Test
    fun serviceDataIsReadBeforeTokenUuids() {
        val other = "ffeeddccbbaa998877665544"
        val uuids = listOf(BleContract.SERVICE_UUID, BleContract.tokenUuid(other)!!)
        assertEquals(token, BleContract.tokenFrom(BleContract.payload(token), uuids))
        assertEquals(other, BleContract.tokenFrom(null, uuids))
        assertNull(BleContract.tokenFrom(null, listOf(BleContract.SERVICE_UUID)))
        assertNull(BleContract.tokenFrom(null, null))
        // Service data that is present but not ours (a future version) is not replaced by a UUID guess.
        assertNull(BleContract.tokenFrom(bytes("02" + token), uuids))
    }
}
