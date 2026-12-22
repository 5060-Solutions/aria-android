package com.solutions5060.aria.service

import android.content.Context
import android.content.SharedPreferences
import com.solutions5060.aria.AppLanguage
import com.solutions5060.aria.call.CodecOrder
import com.solutions5060.aria.security.AppLock
import com.solutions5060.aria.ui.theme.ThemeMode
import com.solutions5060.aria.watch.PrefsWatchAutoSetupSetting
import com.solutions5060.aria.watch.WatchPairing
import org.json.JSONObject
import java.io.File

/**
 * The only Auto Backup file. Booleans, enums and opaque IDs are allowlisted in
 * both directions. Do not copy arbitrary preferences, URLs, push or login data.
 * Only apply this file after the PBX has verified the matching restore key.
 */
internal class TransferPreferences private constructor(
    val keyId: String,
    val outbound: String?,
    val language: String?,
    private val options: JSONObject,
    val revision: Long,
) {
    fun encode(): String = JSONObject()
        .put("v", 1).put("credential", keyId).put("outbound", outbound)
        .put("language", language).put("options", options).put("revision", revision).toString()

    val appLock get() = options.getJSONObject("calling").optBoolean("app_lock_enabled")

    fun selected(lines: List<LineCredentials>) = outbound?.takeIf { id -> lines.any { it.id == id } }

    fun apply(context: Context) {
        fun copy(file: String, group: String) {
            val values = options.getJSONObject(group)
            check(context.getSharedPreferences(file, Context.MODE_PRIVATE).commitTransfer {
                for (key in values.keys()) when (val value = values.get(key)) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                }
            })
        }
        copy(EngineManager.PREFS_NAME, "calling")
        copy("aria_ui_prefs", "appearance")
        copy("voice_quality", "voice")
        // A transfer can preserve an opt-out but must never enable a new watch
        // against the user's choice on this phone.
        if (options.opt(WATCH_AUTO_SETUP) == false) {
            val prefs = context.getSharedPreferences(PrefsWatchAutoSetupSetting.FILE, Context.MODE_PRIVATE)
            check(prefs.commitTransfer { putBoolean(PrefsWatchAutoSetupSetting.KEY, false) })
            WatchPairing.reloadAutoSetupSetting()
        }
    }

    companion object {
        const val NAME = "aria-transfer.json"
        const val MAX_BYTES = 8192L
        private val calling = setOf("video_calls", "app_lock_enabled", "require_encryption")
        private val appearance = setOf("dynamic_color", "show_caller_verification")
        private val voice = setOf("light", "strong")
        private const val WATCH_AUTO_SETUP = "watch_auto_setup"

        private fun filter(input: JSONObject, keys: Set<String>) = JSONObject().apply {
            for (key in keys) (input.opt(key) as? Boolean)?.let { put(key, it) }
        }

        /** Sanitize on write and on restore, including unknown keys in future backups. */
        fun parse(text: String): TransferPreferences {
            require(text.length <= MAX_BYTES)
            val root = JSONObject(text)
            require(root.getInt("v") == 1)
            val id = root.getString("credential")
            require(validRestoreId(id))
            val prefs = root.getJSONObject("options")
            val phone = prefs.getJSONObject("calling")
            val display = prefs.getJSONObject("appearance")
            val options = JSONObject()
                .put("calling", filter(phone, calling).apply {
                    val codecs = phone.opt("codec_order") as? String
                    if (codecs != null) put("codec_order", CodecOrder.encode(CodecOrder.decode(codecs)))
                    (phone.opt("app_lock_timeout_secs") as? Int)?.takeIf { it in AppLock.TIMEOUT_CHOICES }
                        ?.let { put("app_lock_timeout_secs", it) }
                })
                .put("appearance", filter(display, appearance).apply {
                    (display.opt("theme_mode") as? String)?.let { put("theme_mode", ThemeMode.fromKey(it).key) }
                })
                .put("voice", filter(prefs.getJSONObject("voice"), voice))
            if (prefs.opt(WATCH_AUTO_SETUP) == false) options.put(WATCH_AUTO_SETUP, false)
            return TransferPreferences(
                id, lineUUID(root.optString("outbound")),
                root.optString("language").takeIf { it in AppLanguage.TAGS }, options,
                root.optLong("revision", 0L).coerceAtLeast(0L),
            )
        }

        fun capture(context: Context, local: SharedPreferences): TransferPreferences? {
            val id = local.getString("credential", null)?.takeIf(::validRestoreId) ?: return null
            fun read(file: String, keys: Set<String>): JSONObject {
                val values = context.getSharedPreferences(file, Context.MODE_PRIVATE).all
                return JSONObject().apply { keys.forEach { key -> put(key, values[key]) } }
            }
            val raw = JSONObject()
                .put("calling", read(EngineManager.PREFS_NAME, calling + setOf("codec_order", "app_lock_timeout_secs")))
                .put("appearance", read("aria_ui_prefs", appearance + "theme_mode"))
                .put("voice", read("voice_quality", voice))
            // Read one switch. The rest of this file identifies a particular watch.
            val watch = context.getSharedPreferences(PrefsWatchAutoSetupSetting.FILE, Context.MODE_PRIVATE)
            if (!watch.getBoolean(PrefsWatchAutoSetupSetting.KEY, true)) raw.put(WATCH_AUTO_SETUP, false)
            return parse(TransferPreferences(
                id, local.getString("outbound", null), local.getString("language", null), raw,
                local.getLong("revision", 0L),
            ).encode())
        }

        // Both copies come from the source phone. Compare their revisions, never
        // the two phones' clocks, and never apply a copy from another account.
        fun newest(accounts: RestoredAccounts, file: TransferPreferences?): TransferPreferences? =
            listOfNotNull(file, accounts.preferences).filter { it.keyId == accounts.id }.maxByOrNull { it.revision }

        fun file(context: Context) = File(context.filesDir, NAME)

        fun read(context: Context): TransferPreferences? = runCatching {
            val file = file(context)
            require(file.length() in 1L..MAX_BYTES)
            parse(file.readText())
        }.getOrNull()
    }
}

/** A backup callback may be killed immediately after it returns. Check disk
 * completion before publishing a new account, key, snapshot or retry flag. */
@android.annotation.SuppressLint("UseKtx") // The KTX edit helper discards commit()’s Boolean result.
internal inline fun SharedPreferences.commitTransfer(change: SharedPreferences.Editor.() -> Unit): Boolean =
    edit().apply(change).commit()
