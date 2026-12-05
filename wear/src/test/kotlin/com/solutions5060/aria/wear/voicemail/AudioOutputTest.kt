package com.solutions5060.aria.wear.voicemail

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioOutputTest {
    @Test fun prefersBluetooth() =
        assertEquals(
            AudioOutput.BLUETOOTH,
            AudioOutputs.pick(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)),
        )

    @Test fun bleHeadsetCountsAsBluetooth() =
        assertEquals(AudioOutput.BLUETOOTH, AudioOutputs.pick(listOf(AudioDeviceInfo.TYPE_BLE_HEADSET)))

    @Test fun speakerWhenNoHeadset() =
        assertEquals(AudioOutput.SPEAKER, AudioOutputs.pick(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)))

    @Test fun noneWithoutSpeakerOrHeadset() = assertEquals(AudioOutput.NONE, AudioOutputs.pick(emptyList()))
}
