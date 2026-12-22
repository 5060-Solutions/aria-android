package com.solutions5060.aria.pbx

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.service.AccountSetup
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.service.PbxApiClient

/** [PbxAuth] over the saved account (aria_prefs + SecurePrefs). */
class StoredPbxAuth(context: Context) : PbxAuth {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)

    fun apiUrl(): String = prefs.getString("api_url", "")?.ifEmpty { null }
        ?: throw IllegalStateException("No PBX configured")

    override fun savedJwt(): String? = SecurePrefs.getString(appContext, "jwt", null)?.ifEmpty { null }

    override fun relogin(): String {
        val credentials = EngineManager.savedCredentials(appContext)
            ?: throw IllegalStateException("Not signed in")
        Log.i("PbxAuth", "PBX session expired; logging in again")
        val login = PbxApiClient(apiUrl()).extensionLogin(
            credentials.username,
            credentials.password,
            prefs.getString("tenant_domain", "") ?: "",
        )
        check(AccountSetup.acceptsLogin(prefs, login)) { "The restored account has changed." }
        SecurePrefs.putString(appContext, "jwt", login.jwt)
        prefs.edit {
            putString("extension_id", login.extensionId)
            putString("tenant_id", login.tenantId)
        }
        return login.jwt
    }

    override fun extensionId(): String =
        prefs.getString("extension_id", null)?.ifEmpty { null } ?: run {
            relogin()
            prefs.getString("extension_id", null) ?: throw IllegalStateException("No extension")
        }

    override fun tenantId(): String? = prefs.getString("tenant_id", null)?.ifEmpty { null }
}

/** The self-service repository for the saved account. */
fun SelfServiceRepository.Companion.from(context: Context): SelfServiceRepository {
    val auth = StoredPbxAuth(context)
    return SelfServiceRepository(PbxApiClient(auth.apiUrl()), auth)
}
