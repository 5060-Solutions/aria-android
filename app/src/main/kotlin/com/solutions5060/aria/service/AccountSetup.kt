package com.solutions5060.aria.service

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.SharedPreferences
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.security.SecurePrefs

internal enum class RestoreOutcome { SAVED, NEEDS_LOCK, NOT_RESTORED }

/** The same primary account layout for QR, setup links, manual entry and device transfer. */
internal object AccountSetup {
    private fun prefs(context: Context) = context.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)

    fun provisioned(context: Context) = !prefs(context).getString("sip_username", null).isNullOrEmpty()

    private fun primary(context: Context, config: ProvisioningCredentials): SharedPreferences.Editor =
        prefs(context).edit()
            .putString("sip_username", config.username)
            .putString("sip_domain", config.tenantDomain.ifEmpty { config.server })
            .putString("sip_registrar", config.server)
            .putString("sip_display_name", config.displayName)
            .putString("sip_transport", config.transport)
            .putString("sip_port", config.port.toString())
            .putString("api_url", config.apiUrl)
            .putString("tenant_domain", config.tenantDomain)
            .putString("voicemail_access", config.voicemail)

    @Synchronized
    fun manual(context: Context, config: ProvisioningCredentials) {
        SecurePrefs.putString(context, "sip_password", config.password)
        primary(context, config).remove("awaiting_restore_login").apply()
        PhoneLines.primaryChanged(context)
        AccountTransfer.signedIn(context)
    }

    /** Publish the owner last. A failed write must never expose an incomplete account to the UI. */
    @Synchronized
    fun restore(context: Context, accounts: RestoredAccounts, marker: TransferPreferences?): RestoreOutcome {
        if (provisioned(context) || !AccountTransfer.canRestore(context)) return RestoreOutcome.NOT_RESTORED
        val verified = TransferPreferences.newest(accounts, marker)
        val deviceSecure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        val result = install(context, SecurePrefs.get(context), accounts, verified, deviceSecure)
        if (result == RestoreOutcome.SAVED) AccountTransfer.accepted(context, verified?.language)
        return result
    }

    /** Install already verified provisioning on a fresh phone. The encrypted store
     * and Android preferences can be exercised in isolation on an emulator. */
    @Synchronized
    @SuppressLint("ApplySharedPref")
    internal fun install(
        context: Context, secure: SharedPreferences, accounts: RestoredAccounts, marker: TransferPreferences?,
        deviceSecure: Boolean,
    ): RestoreOutcome {
        if (provisioned(context)) return RestoreOutcome.NOT_RESTORED
        val verified = TransferPreferences.newest(accounts, marker)
        // Restore Credentials can sign silently even without a secure lock on
        // this phone. Respect an enabled app lock before persisting any secrets.
        if (!deviceSecure && (accounts.protection.appLock || verified?.appLock == true)) {
            return RestoreOutcome.NEEDS_LOCK
        }
        val owner = accounts.lines.first()
        val additional = accounts.lines.drop(1)
        val selected = verified?.selected(additional)
        // EncryptedSharedPreferences encodes null as a value. Explicitly remove
        // a stale line list when the server confirms only the primary account.
        val secrets = secure.edit().putString("sip_password", owner.config.password)
            .remove("jwt").remove("gateway_token")
        if (additional.isEmpty()) secrets.remove(PhoneLines.KEY)
        else secrets.putString(PhoneLines.KEY, SavedCallingAccounts(additional, selected).encode(owner.id))
        // Keep only the FCM token already issued to this installation, if any.
        var saved = false
        try {
            check(secrets.commit())
            verified?.apply(context)
            saved = primary(context, owner.config)
                .putString("extension_id", owner.id).putString("tenant_id", owner.tenantId)
                .putBoolean("awaiting_restore_login", true)
                .apply {
                    // A missing or older marker can never relax the source phone's verified protection settings.
                    if (accounts.protection.appLock) putBoolean("app_lock_enabled", true)
                    if (accounts.protection.encryption) putBoolean("require_encryption", true)
                }
                .remove("device_id").remove("gateway_url").commit()
        } finally {
            if (!saved) {
                secure.commitTransfer { remove("sip_password").remove(PhoneLines.KEY) }
                prefs(context).commitTransfer { remove("sip_username") }
            }
        }
        return if (saved) RestoreOutcome.SAVED else RestoreOutcome.NOT_RESTORED
    }

    /** Another extension could eventually be assigned the same number. A fresh
     * login for a restored phone must match both identifiers from the server. */
    fun acceptsLogin(prefs: SharedPreferences, login: PbxApiClient.LoginResult): Boolean =
        !prefs.getBoolean("awaiting_restore_login", false) ||
            (lineUUID(login.extensionId) == prefs.getString("extension_id", null) &&
                lineUUID(login.tenantId) == prefs.getString("tenant_id", null) &&
                lineUUID(login.extensionId) != null && lineUUID(login.tenantId) != null)
}
