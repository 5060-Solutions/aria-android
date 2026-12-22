@file:Suppress("DEPRECATION")

package com.solutions5060.aria

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.provisioning.DEFAULT_API_URL
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.service.AccountSetup
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.service.LineCredentials
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.service.PhoneLines
import com.solutions5060.aria.service.RestoreOutcome
import com.solutions5060.aria.service.RestoredAccounts
import com.solutions5060.aria.service.SavedCallingAccounts
import com.solutions5060.aria.service.TransferPreferences
import com.solutions5060.aria.service.TransferProtection
import com.solutions5060.aria.watch.PrefsWatchAutoSetupSetting
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.util.UUID

/** Real device storage, no real phone profile, Google account, PBX or network calls. */
@RunWith(AndroidJUnit4::class)
class PhoneTransferStorageTest {
    private val phone = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "restore-test-${UUID.randomUUID()}-"
    private val files = mutableSetOf<String>()
    private val owner = UUID.randomUUID().toString()
    private val work = UUID.randomUUID().toString()
    private val keyId = "YWNjb3VudC1rZXk"

    private fun device(side: String) = object : ContextWrapper(phone) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            phone.getSharedPreferences("$prefix$side-$name".also { files.add(it) }, mode)
    }

    private fun encrypted(): SharedPreferences {
        val key = MasterKey.Builder(phone, prefix).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        val file = "${prefix}secure".also { files.add(it) }
        return EncryptedSharedPreferences.create(
            phone, file, key, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    @After fun cleanTestFiles() {
        files.forEach { phone.deleteSharedPreferences(it) }
        KeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            if (containsAlias(prefix)) deleteEntry(prefix)
        }
    }

    private fun line(id: String) = LineCredentials(
        id, ProvisioningCredentials(
            server = "calls.example.net", port = 5061, username = "1002", password = "test-password-$id",
            displayName = "Team", transport = "tls", voicemail = "*97", apiUrl = DEFAULT_API_URL,
            tenantDomain = if (id == owner) "a.example.org" else "b.example.org",
        ), jwt = "", tenantId = UUID.randomUUID().toString(), restoring = true,
    )

    private fun marker(lock: Boolean = false): TransferPreferences {
        val old = device("old")
        val local = old.getSharedPreferences("control", 0)
        local.edit().putString("credential", keyId).putString("outbound", work).putString("language", "fr")
            .putString("jwt", "old-signin").commit()
        old.getSharedPreferences(EngineManager.PREFS_NAME, 0).edit()
            .putString("device_id", "old-device").putString("sip_password", "old-password")
            .putBoolean("video_calls", true).putBoolean("app_lock_enabled", lock)
            .putBoolean("require_encryption", false).putInt("app_lock_timeout_secs", 60).commit()
        old.getSharedPreferences("aria_ui_prefs", 0).edit().putString("theme_mode", "dark")
            .putBoolean("show_caller_verification", true).commit()
        old.getSharedPreferences("voice_quality", 0).edit().putBoolean("strong", true).commit()
        val text = requireNotNull(TransferPreferences.capture(old, local)).encode()
        assertFalse(text.contains("old-"))
        assertFalse(text.contains("password"))
        return TransferPreferences.parse(text)
    }

    @Test fun twoLinesSurviveAReopenUsingANewKeystoreAndNoOldSessions() {
        val accounts = RestoredAccounts(keyId, listOf(line(owner), line(work)), TransferProtection(true, true))
        val new = device("new")
        val secure = encrypted()
        secure.edit().putString("jwt", "discard").putString("gateway_token", "discard")
            .putString("fcm_token", "this-phone").commit()
        val marker = marker()
        assertEquals(RestoreOutcome.SAVED, AccountSetup.install(new, secure, accounts, marker, deviceSecure = true))
        assertEquals("fr", marker.language)
        assertTrue(AccountSetup.provisioned(new))
        val prefs = new.getSharedPreferences(EngineManager.PREFS_NAME, 0)
        assertEquals(owner, prefs.getString("extension_id", null))
        assertFalse(prefs.contains("device_id"))
        assertTrue(prefs.getBoolean("video_calls", false))
        assertTrue(prefs.getBoolean("require_encryption", false))
        assertTrue(prefs.getBoolean("app_lock_enabled", false))
        assertEquals(60, prefs.getInt("app_lock_timeout_secs", -1))
        assertEquals("dark", new.getSharedPreferences("aria_ui_prefs", 0).getString("theme_mode", null))
        assertTrue(new.getSharedPreferences("aria_ui_prefs", 0).getBoolean("show_caller_verification", false))
        assertTrue(new.getSharedPreferences("voice_quality", 0).getBoolean("strong", false))
        assertFalse(prefs.contains("sip_password"))
        val reopened = encrypted()
        assertEquals("test-password-$owner", reopened.getString("sip_password", null))
        assertEquals("this-phone", reopened.getString("fcm_token", null))
        assertFalse(reopened.contains("jwt"))
        assertFalse(reopened.contains("gateway_token"))
        val lines = SavedCallingAccounts.load(owner, reopened.getString(PhoneLines.KEY, null))
        assertEquals(work, lines.selected)
        val extra = lines.extra.single()
        assertTrue(extra.restoring && extra.jwt.isEmpty() && extra.deviceId.isEmpty() && extra.push.isEmpty())
        assertEquals("b.example.org", extra.config.tenantDomain)
        val login = PbxApiClient.LoginResult("local-new", owner, accounts.lines.first().tenantId)
        assertTrue(AccountSetup.acceptsLogin(prefs, login))
        assertFalse(AccountSetup.acceptsLogin(prefs, login.copy(extensionId = work)))
        assertFalse(AccountSetup.acceptsLogin(prefs, login.copy(tenantId = extra.tenantId)))
        val xml = File(phone.applicationInfo.dataDir, "shared_prefs/${prefix}secure.xml").readText()
        assertFalse(xml.contains("test-password") || xml.contains("example.org"))
        assertEquals(RestoreOutcome.NOT_RESTORED, AccountSetup.install(new, secure, accounts, marker, deviceSecure = true))
    }

    @Test fun protectedAccountsWaitForAScreenLockBeforeAnyWrite() {
        val new = device("locked")
        val secure = encrypted()
        val accounts = RestoredAccounts(keyId, listOf(line(owner), line(work)), TransferProtection(true, false))
        val marker = marker()
        assertEquals(RestoreOutcome.NEEDS_LOCK, AccountSetup.install(new, secure, accounts, marker, deviceSecure = false))
        assertFalse(secure.contains("sip_password"))
        assertFalse(secure.contains(PhoneLines.KEY))
        assertFalse(AccountSetup.provisioned(new))
        assertTrue(new.getSharedPreferences("aria_ui_prefs", 0).all.isEmpty())
        assertTrue(new.getSharedPreferences("aria_watch_pairing", 0).all.isEmpty())
        assertEquals(RestoreOutcome.SAVED, AccountSetup.install(new, secure, accounts, marker, deviceSecure = true))
        assertTrue(AccountSetup.provisioned(new))
    }

    @Test fun aMatchingFileCanRequireALockButAnUnrelatedFileCannot() {
        val new = device("lockfile")
        val secure = encrypted()
        val marker = marker(lock = true)
        fun setup(id: String) = AccountSetup.install(
            new, secure, RestoredAccounts(id, listOf(line(owner)), TransferProtection(false, false)),
            marker, deviceSecure = false,
        )
        assertEquals(RestoreOutcome.NEEDS_LOCK, setup(keyId))
        assertFalse(secure.contains("sip_password"))
        assertEquals(RestoreOutcome.SAVED, setup("b3RoZXI"))
        assertTrue(AccountSetup.provisioned(new))
    }

    @Test fun aFailedPreferenceWriteLeavesNoUnpublishedPasswordsOrLines() {
        val new = object : ContextWrapper(device("io-failure")) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                if (name == "aria_ui_prefs") throw IllegalStateException("simulate storage failure")
                return super.getSharedPreferences(name, mode)
            }
        }
        val secure = encrypted()
        val accounts = RestoredAccounts(keyId, listOf(line(owner), line(work)), TransferProtection(true, true))
        val marker = marker()
        val failed = runCatching { AccountSetup.install(new, secure, accounts, marker, deviceSecure = true) }
        assertEquals("simulate storage failure", failed.exceptionOrNull()?.message)
        assertFalse(AccountSetup.provisioned(new))
        assertFalse(encrypted().contains("sip_password"))
        assertFalse(encrypted().contains(PhoneLines.KEY))
    }

    @Test fun restoreHonorsWatchOptOutWithoutCopyingTheWatchIdentity() {
        val old = device("old").getSharedPreferences("aria_watch_pairing", 0)
        assertTrue(old.edit().putBoolean("auto_setup", false).putBoolean("paired", true)
            .putString("watch_name", "old-watch").putString("node_id", "old-node")
            .putString("device_id", "old-pairing").putLong("generation", 42).commit())
        val backup = marker()
        val new = device("new")
        val destination = new.getSharedPreferences("aria_watch_pairing", 0)
        val cached = PrefsWatchAutoSetupSetting(destination)
        assertTrue(cached.enabled.value)
        val accounts = RestoredAccounts(keyId, listOf(line(owner)), TransferProtection(false, false))
        assertEquals(RestoreOutcome.SAVED, AccountSetup.install(new, encrypted(), accounts, backup, deviceSecure = true))
        assertEquals(mapOf("auto_setup" to false), destination.all)
        cached.reload()
        assertFalse(cached.enabled.value)
        assertFalse(PrefsWatchAutoSetupSetting(destination).enabled.value)
    }

    @Test fun anEarlierBackupCannotUndoTheNewPhonesWatchOptOut() {
        val old = device("old").getSharedPreferences("aria_watch_pairing", 0)
        assertTrue(old.edit().putBoolean("auto_setup", true).commit())
        val new = device("new")
        val destination = new.getSharedPreferences("aria_watch_pairing", 0)
        assertTrue(destination.edit().putBoolean("auto_setup", false).putString("node_id", "new-node").commit())
        val accounts = RestoredAccounts(keyId, listOf(line(owner)), TransferProtection(false, false))
        assertEquals(RestoreOutcome.SAVED, AccountSetup.install(new, encrypted(), accounts, marker(), deviceSecure = true))
        assertFalse(destination.getBoolean("auto_setup", true))
        assertEquals("new-node", destination.getString("node_id", null))
    }

    @Test fun keyOnlyRestoreEnforcesSecurityAndSkipsUnrelatedPreferences() {
        assertTrue(device("old").getSharedPreferences("aria_watch_pairing", 0).edit().putBoolean("auto_setup", false).commit())
        val accounts = RestoredAccounts("b3RoZXI", listOf(line(owner)), TransferProtection(true, true))
        val new = device("other")
        val secure = encrypted()
        assertTrue(secure.edit().putString(PhoneLines.KEY, "stale-list").commit())
        assertEquals(RestoreOutcome.SAVED, AccountSetup.install(new, secure, accounts, marker(), deviceSecure = true))
        val prefs = new.getSharedPreferences(EngineManager.PREFS_NAME, 0)
        assertTrue(prefs.getBoolean("app_lock_enabled", false))
        assertTrue(prefs.getBoolean("require_encryption", false))
        assertFalse(prefs.contains("video_calls"))
        assertFalse(secure.contains(PhoneLines.KEY))
        assertTrue(new.getSharedPreferences("aria_ui_prefs", 0).all.isEmpty())
        assertTrue(new.getSharedPreferences("aria_watch_pairing", 0).all.isEmpty())
    }
}
