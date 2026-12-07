package com.solutions5060.aria.wear.voicemail

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

enum class AudioOutput { SPEAKER, BLUETOOTH, NONE }

object AudioOutputs {
    private val BLUETOOTH_TYPES = setOf(
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    )

    /** A Bluetooth headset first, then the watch speaker, else nothing to listen on. */
    fun pick(deviceTypes: List<Int>): AudioOutput = when {
        deviceTypes.any { it in BLUETOOTH_TYPES } -> AudioOutput.BLUETOOTH
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER in deviceTypes -> AudioOutput.SPEAKER
        else -> AudioOutput.NONE
    }

    fun current(context: Context): AudioOutput {
        val audio = context.getSystemService(AudioManager::class.java)
        return pick(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type })
    }
}
