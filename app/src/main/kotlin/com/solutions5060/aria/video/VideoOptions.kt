package com.solutions5060.aria.video

import android.content.Context
import androidx.core.content.edit
import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.call.CallUiState
import com.solutions5060.aria.call.EmergencyRouting
import uniffi.aria_mobile.VideoCodec

/** The preference exposes controls. Requesting a video track and sending pictures are separate actions. */
internal object VideoOptions {
    private const val KEY = "video_calls"
    private fun prefs(context: Context) = context.getSharedPreferences("aria_prefs", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(KEY, false)
    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit { putBoolean(KEY, enabled) }

    fun dialable(target: String): Boolean =
        target.isNotBlank() && '*' !in target && '#' !in target && !EmergencyRouting.isEmergency(target)

    fun eligible(call: CallUiState, alone: Boolean): Boolean =
        alone && call.callId != null && call.videoRequested && call.phase == CallPhase.ACTIVE &&
            !call.onHold && !call.transferring && !call.inConference && !call.reconnecting &&
            !call.pulling && call.movingFrom == null && !call.returning && call.holdReturnId == null &&
            call.originateTo == null
}

/** The push and SDP may arrive in either order. Keep only codec names, keyed by the ringing call. */
internal class VideoOffers {
    private val pending = linkedMapOf<String, List<VideoCodec>>()

    fun update(token: String, codecs: List<VideoCodec>) {
        pending.remove(token)
        if (codecs.isEmpty() || token.isBlank()) return
        if (pending.size >= 8) pending.remove(pending.keys.first())
        pending[token] = codecs.distinct()
    }

    fun available(token: String?, ordinary: Boolean): List<VideoCodec> =
        if (ordinary) pending[token].orEmpty() else emptyList()

    fun forget(token: String?) {
        pending.remove(token)
    }
}
