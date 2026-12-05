package com.solutions5060.aria.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object WatchNotifications {
    const val CHANNEL_INCOMING = "wear_incoming_calls"
    const val CHANNEL_ONGOING = "wear_ongoing_call"
    const val CHANNEL_MESSAGES = "wear_messages"
    const val CHANNEL_VOICEMAIL = "wear_voicemail"
    const val CHANNEL_MISSED = "wear_missed_calls"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_INCOMING,
                    context.getString(R.string.wear_channel_incoming),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
                NotificationChannel(
                    CHANNEL_ONGOING,
                    context.getString(R.string.wear_channel_ongoing),
                    NotificationManager.IMPORTANCE_LOW,
                ),
                NotificationChannel(
                    CHANNEL_MISSED,
                    context.getString(R.string.wear_channel_missed),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
                NotificationChannel(
                    CHANNEL_MESSAGES,
                    context.getString(R.string.wear_channel_messages),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
                NotificationChannel(
                    CHANNEL_VOICEMAIL,
                    context.getString(R.string.wear_channel_voicemail),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            ),
        )
    }
}
