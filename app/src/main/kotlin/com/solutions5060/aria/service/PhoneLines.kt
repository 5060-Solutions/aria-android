package com.solutions5060.aria.service

import android.app.Application
import android.content.Context
import kotlinx.coroutines.Job
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.provisioning.validateProvisioning
import com.solutions5060.aria.security.SecurePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import uniffi.aria_mobile.AriaMobileEngine
import uniffi.aria_mobile.SipCredentials

enum class AddLineResult { ADDED, ALREADY_ADDED, SIGN_IN_REQUIRED, PUSH_REQUIRED, UNSUPPORTED, FAILED }

/**
 * Selecting a line changes one persisted routing preference, never a registration.
 * A null route represents the signed-in account, including on existing single-line installations.
 */
object PhoneLines {
    internal const val KEY = "additional_calling_accounts_v1"
    private val state = MutableStateFlow(CallingAccounts())
    val accounts = state.asStateFlow()
    val displayedAccounts: kotlinx.coroutines.flow.StateFlow<CallingAccounts>
        get() = if (Fixtures.active) Fixtures.phoneLines else accounts

    private val extra = linkedMapOf<String, AdditionalLine>()
    private val adding = mutableSetOf<String>()
    private val retiring = mutableMapOf<String, Job>()
    private var primary: CallingAccount? = null
    private var selected: String? = null
    private var generation = 0L
    private lateinit var app: Application

    private fun readPrimary(context: Context): CallingAccount? {
        val sip = EngineManager.savedCredentials(context) ?: return null
        val prefs = context.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)
        val id = lineUUID(prefs.getString("extension_id", null)).orEmpty()
        return CallingAccount(id, sip.displayName, sip.username, sip.domain, true)
    }

    /** Called synchronously before FCM or Telecom can deliver a cold call. No network I/O. */
    @Synchronized
    fun restore(context: Application) {
        app = context
        val account = readPrimary(app) ?: return
        // Foreground setup can win a race with the post-backup registration job.
        // Never create a second engine for an already loaded account.
        if (primary?.id == account.id) return
        primary = account
        val owner = account.id
        val saved = SavedCallingAccounts.load(owner, SecurePrefs.getString(app, KEY))
        selected = saved.selected
        saved.extra.forEach { extra[it.id] = AdditionalLine(app, it, ::changed) }
        publish()
        extra.values.forEach { it.refresh() }
    }

    @Synchronized
    fun primaryChanged(context: Context) {
        val current = readPrimary(context) ?: return
        if (primary?.id != current.id) {
            if (extra.isNotEmpty()) signOut()
            generation++
        }
        primary = current
        publish()
    }

    private fun publish() {
        state.value = CallingAccounts(
            listOfNotNull(primary) + extra.values.map { it.saved.account(it.status) },
            selected,
        )
    }

    private fun save() {
        val owner = primary?.id ?: return
        if (extra.isEmpty()) SecurePrefs.remove(app, KEY)
        else SecurePrefs.putString(app, KEY, SavedCallingAccounts(extra.values.map { it.saved }, selected).encode(owner))
        AccountTransfer.changed(app)
    }

    @Synchronized
    private fun changed(line: AdditionalLine) {
        if (extra[line.saved.id] !== line || line.removed) return
        save()
        publish()
    }

    @Synchronized
    fun select(route: String?) {
        if (Fixtures.active) {
            Fixtures.phoneLines.value = Fixtures.phoneLines.value.selecting(route)
            return
        }
        if (route != null && !extra.containsKey(route)) return
        selected = route
        save()
        publish()
    }

    // Keep monitors out of the coroutine state machine. In particular a pending DELETE
    // can suspend the add operation, and must never block the lock used by push delivery.
    @Synchronized
    private fun currentOwner(): Long? = generation.takeUnless { primary?.id.isNullOrEmpty() }

    @Synchronized
    private fun reserve(id: String, epoch: Long): Boolean =
        generation == epoch && primary?.id != id && id !in extra && adding.add(id)

    @Synchronized
    private fun previousRemoval(id: String) = retiring[id]

    @Synchronized
    private fun install(line: AdditionalLine, epoch: Long): AddLineResult {
        if (generation != epoch) return AddLineResult.SIGN_IN_REQUIRED
        extra[line.saved.id] = line
        save()
        publish()
        return AddLineResult.ADDED
    }

    @Synchronized
    private fun finishAdding(id: String, line: AdditionalLine) {
        adding.remove(id)
        if (extra[id] !== line && line.saved.deviceId.isNotEmpty()) retire(line)
    }

    /** Commit only after both servers accepted the line. A failed setup leaves every existing line intact. */
    suspend fun add(config: ProvisioningCredentials): AddLineResult = withContext(Dispatchers.IO) {
        if (Fixtures.active) return@withContext AddLineResult.FAILED
        if (validateProvisioning(config) != null || config.password.isEmpty()) return@withContext AddLineResult.FAILED
        val epoch = currentOwner() ?: return@withContext AddLineResult.SIGN_IN_REQUIRED
        try {
            val push = EngineManager.knownPushToken(app).ifEmpty { EngineManager.currentPushToken(app) }
            if (push.isEmpty()) return@withContext AddLineResult.PUSH_REQUIRED
            val login = PbxApiClient(config.apiUrl).extensionLogin(config.username, config.password, config.tenantDomain)
            val id = lineUUID(login.extensionId) ?: return@withContext AddLineResult.FAILED
            if (login.tenantId.isBlank()) return@withContext AddLineResult.FAILED
            val line = AdditionalLine(
                app, LineCredentials(id, config, login.jwt, push = push, tenantId = login.tenantId), ::changed,
            )
            if (!reserve(id, epoch)) {
                return@withContext if (currentOwner() == epoch) AddLineResult.ALREADY_ADDED else AddLineResult.SIGN_IN_REQUIRED
            }
            try {
                previousRemoval(id)?.join()
                if (currentOwner() != epoch) return@withContext AddLineResult.SIGN_IN_REQUIRED
                line.connect()
                install(line, epoch)
            } finally {
                finishAdding(id, line)
            }
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 400 || e.code == 422) AddLineResult.UNSUPPORTED else AddLineResult.FAILED
        } catch (_: Exception) {
            AddLineResult.FAILED
        }
    }

    private fun retire(line: AdditionalLine) {
        val job = line.retire()
        val id = line.saved.id
        retiring[id] = job
        job.invokeOnCompletion { synchronized(this@PhoneLines) { retiring.remove(id, job) } }
    }

    @Synchronized
    fun remove(id: String): Boolean {
        if (Fixtures.active) {
            Fixtures.phoneLines.value = Fixtures.phoneLines.value.without(id)
            return true
        }
        if (CallManager.calls.value.any { it.lineId == id }) return false
        val line = extra.remove(id) ?: return false
        if (selected == id) selected = null
        save()
        publish()
        retire(line)
        return true
    }

    @Synchronized
    fun signOut() {
        generation++
        selected = null
        extra.values.forEach(::retire)
        extra.clear()
        primary = null
        SecurePrefs.remove(app, KEY)
        publish()
    }

    /** Read one owner and all of its additional lines in a single snapshot. */
    @Synchronized
    internal fun forTransfer(owner: String): List<LineCredentials>? =
        if (primary?.id == owner) extra.values.map { it.saved } else null

    @Synchronized private fun sessions() = extra.values.toList()
    @Synchronized internal fun session(id: String) = extra[id]

    fun refresh() = sessions().forEach { it.refresh() }
    fun retryOffline() = sessions().filter { it.status == LineStatus.OFFLINE }.forEach { it.refresh() }
    fun retry(id: String) = session(id)?.refresh()
    fun engines() = sessions().mapNotNull { it.engine }

    fun credentials(context: Context, id: String?): SipCredentials? =
        if (id == null) EngineManager.savedCredentials(context) else session(id)?.saved?.sip

    fun engine(id: String?): AriaMobileEngine? =
        if (id == null) SipEngineHolder.engine else session(id)?.engine

    fun ensure(context: Context, id: String?): AriaMobileEngine? =
        if (id == null) EngineManager.ensureEngine(context) else session(id)?.connect()

    fun <T> withAuthRetry(context: Context, id: String?, call: () -> T): T =
        if (id == null) EngineManager.withAuthRetry(context, call)
        else checkNotNull(session(id)).renewal.retryOnAuthFailure(call)

    fun authRequired(context: Context, id: String?) {
        if (id == null) EngineManager.onAuthRequired(context) else session(id)?.renew()
    }
}
