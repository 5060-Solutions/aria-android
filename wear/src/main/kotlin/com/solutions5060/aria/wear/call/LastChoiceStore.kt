package com.solutions5060.aria.wear.call

import android.content.Context
import com.solutions5060.aria.service.EnginePrefs
import org.json.JSONObject

interface LastChoiceStore {
    fun load(): TalkOn?
    fun save(choice: TalkOn)
}

/** Kept in the account's prefs file, so signing out (which wipes it) forgets the choice. */
class PrefsLastChoiceStore(context: Context) : LastChoiceStore {
    private val prefs = context.applicationContext.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)

    override fun load(): TalkOn? = decode(prefs.getString(KEY, null))

    override fun save(choice: TalkOn) {
        prefs.edit().putString(KEY, encode(choice)).apply()
    }

    companion object {
        const val KEY = "talk_on_last"

        internal fun encode(choice: TalkOn): String = when (choice) {
            TalkOn.Watch -> JSONObject().put("kind", "watch")
            is TalkOn.Device -> JSONObject().put("kind", "device").put("id", choice.registrationId).put("label", choice.label)
        }.toString()

        internal fun decode(raw: String?): TalkOn? {
            if (raw.isNullOrEmpty()) return null
            return try {
                val o = JSONObject(raw)
                when (o.optString("kind")) {
                    "watch" -> TalkOn.Watch
                    "device" -> TalkOn.Device(o.getString("id").ifEmpty { return null }, o.optString("label", ""))
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
