package com.solutions5060.aria.messaging

import android.content.Context
import androidx.core.content.edit
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.service.PbxApiClient

/** The messaging repository for the saved account; it remembers which inboxes the seat has. */
fun MessagingRepository.Companion.from(context: Context): MessagingRepository {
    val auth = StoredPbxAuth(context)
    return MessagingRepository(PbxApiClient(auth.apiUrl()), auth) { KnownInboxes.save(context.applicationContext, it.map(Inbox::didId)) }
}

/** [UnreadTracker.Store] over the app's preferences. */
class PrefsUnreadStore(context: Context) : UnreadTracker.Store {
    private val prefs = context.applicationContext.getSharedPreferences("aria_messages", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String) = prefs.edit { putString(key, value) }
}
