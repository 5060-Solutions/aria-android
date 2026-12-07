package com.solutions5060.aria.wear.messages

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import androidx.wear.input.RemoteInputIntentHelper

/** Dictation and the keyboard: the system's text input screen, asked for through a [RemoteInput]. */
object ReplyInput {
    /** The result key, shared with the notification's reply action. */
    const val KEY = "reply"

    /** Start with `startActivityForResult`; [label] is the prompt the input screen shows. */
    fun intent(context: Context, label: String): Intent {
        val input = RemoteInput.Builder(KEY).setLabel(label).build()
        return RemoteInputIntentHelper.createActionRemoteInputIntent().also {
            RemoteInputIntentHelper.putRemoteInputsExtra(it, listOf(input))
        }
    }

    /** The text that was dictated or typed, or null when the input was canceled or empty. */
    fun result(data: Intent?): String? =
        data?.let { RemoteInput.getResultsFromIntent(it) }
            ?.getCharSequence(KEY)?.toString()?.trim()?.ifEmpty { null }
}
