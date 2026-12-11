package com.solutions5060.aria.updates

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.requestAppUpdateInfo
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Store updates (Google Play In-App Updates) and the minimum version from
 * https://aria-softphone.com/app-versions.json.
 *
 * - Play offers a newer version: a dismissible banner; Update starts a
 *   FLEXIBLE update and, once downloaded, a "Restart to update" snackbar.
 * - The installed versionCode is below the published minimum: a full-screen
 *   "Update required" (never during a call) whose Update starts an IMMEDIATE
 *   update, or opens the Play listing when Play cannot update this install.
 *
 * Off in debug builds and fixture mode: their versionCode is not a Play one.
 */
object StoreUpdates {
    private const val TAG = "StoreUpdates"
    const val CONFIG_URL = "https://aria-softphone.com/app-versions.json"

    private val idle = MutableStateFlow(UpdateState())
    private var checker: UpdateChecker? = null
    private var manager: AppUpdateManager? = null
    private var listener: InstallStateUpdatedListener? = null

    /** Debug builds only: shows the prompts without Play (instrumented tests, screenshots). */
    private val override = MutableStateFlow<UpdateState?>(null)

    val enabled: Boolean get() = !BuildConfig.DEBUG

    val installedVersionCode: Int get() = BuildConfig.VERSION_CODE

    val state: StateFlow<UpdateState> get() = checker?.state ?: idle

    /** Debug builds only: replaces [state] in the UI when set ([showForTest]). */
    val testOverride: StateFlow<UpdateState?> get() = override

    fun init(context: Context) {
        if (!enabled || checker != null) return
        val app = context.applicationContext
        val updates = AppUpdateManagerFactory.create(app)
        manager = updates
        checker = UpdateChecker(HttpConfigSource(), GooglePlaySource(updates), PrefsUpdateStore(app), installedVersionCode)
        // For the whole process, so a download started before a restart is still noticed when it finishes.
        watchDownload(updates)
    }

    /** Process start and every return to the foreground. */
    fun onForeground() {
        val c = checker ?: return
        AppScope.scope.launch { runCatching { c.onForeground() }.onFailure { Log.w(TAG, "Update check failed: ${it.javaClass.simpleName}") } }
    }

    fun dismissBanner() {
        if (override.value != null) {
            override.value = override.value?.let { it.copy(dismissedVersionCode = it.availableVersionCode) }
            return
        }
        checker?.dismissBanner()
    }

    /**
     * Starts Play's update flow. Returns false when Play has no update to give
     * this install (sideloaded, internal build, staged rollout not reached):
     * the caller then opens the Play listing. Called only with no call up
     * (the banner and "Update required" are not shown during one), so an
     * update that has already downloaded is installed at once.
     */
    suspend fun startUpdate(launcher: ActivityResultLauncher<IntentSenderRequest>, immediate: Boolean): Boolean {
        val m = manager ?: return false
        return try {
            val info = m.requestAppUpdateInfo()
            if (info.installStatus() == InstallStatus.DOWNLOADED) {
                m.completeUpdate()
                return true
            }
            val inProgress = info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
            // A flexible download already running: nothing to start, and no reason to open the listing.
            if (!immediate && inProgress) return true
            val type = if (immediate) AppUpdateType.IMMEDIATE else AppUpdateType.FLEXIBLE
            val offered = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE || (immediate && inProgress)
            if (!offered || !info.isUpdateTypeAllowed(type)) return false
            m.startUpdateFlowForResult(info, launcher, AppUpdateOptions.newBuilder(type).build())
        } catch (e: Exception) {
            Log.w(TAG, "Play update flow unavailable: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun watchDownload(m: AppUpdateManager) {
        if (listener != null) return
        val l = InstallStateUpdatedListener { s ->
            when (s.installStatus()) {
                InstallStatus.DOWNLOADED -> checker?.onDownloaded()
                InstallStatus.FAILED, InstallStatus.CANCELED -> checker?.onDownloadEnded()
                else -> {}
            }
        }
        listener = l
        m.registerListener(l)
    }

    /** Installs the downloaded update, which restarts the app. Callers check there is no call first. */
    fun completeUpdate() {
        manager?.completeUpdate()
    }

    /** The Play listing: the Play app, else the web page. */
    fun openStoreListing(context: Context) {
        val pkg = context.packageName
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))
        if (context !is android.app.Activity) {
            market.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(market)
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(web)
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No app to open the Play listing")
            }
        }
    }

    /** Debug builds only. */
    fun showForTest(state: UpdateState?) {
        if (BuildConfig.DEBUG) override.value = state
    }
}

private class HttpConfigSource(private val url: String = StoreUpdates.CONFIG_URL) : UpdateConfigSource {
    private val client = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun fetch(): AppVersionConfig? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) null else AppVersionConfig.parse(r.body.string())
            }
        } catch (_: Exception) {
            null
        }
    }
}

private class GooglePlaySource(private val manager: AppUpdateManager) : PlayUpdateSource {
    override suspend fun availableVersionCode(): Int? = try {
        val info = manager.requestAppUpdateInfo()
        if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE) info.availableVersionCode() else null
    } catch (_: Exception) {
        null
    }

    override suspend fun isDownloaded(): Boolean = try {
        manager.requestAppUpdateInfo().installStatus() == InstallStatus.DOWNLOADED
    } catch (_: Exception) {
        false
    }
}

/** Its own file, so signing out (which clears aria_prefs) does not reset it. */
private class PrefsUpdateStore(context: Context) : UpdateStore {
    private val prefs = context.getSharedPreferences("aria_updates", Context.MODE_PRIVATE)

    override fun load(): UpdateState = UpdateState(
        minimumVersionCode = prefs.getInt(KEY_MIN, -1).takeIf { it >= 0 },
        message = prefs.getString(KEY_MESSAGE, null)?.let(::decode) ?: emptyMap(),
        availableVersionCode = prefs.getInt(KEY_AVAILABLE, -1).takeIf { it >= 0 },
        dismissedVersionCode = prefs.getInt(KEY_DISMISSED, -1).takeIf { it >= 0 },
    )

    override fun save(state: UpdateState) {
        prefs.edit()
            .putInt(KEY_MIN, state.minimumVersionCode ?: -1)
            .putString(KEY_MESSAGE, org.json.JSONObject(state.message).toString())
            .putInt(KEY_AVAILABLE, state.availableVersionCode ?: -1)
            .putInt(KEY_DISMISSED, state.dismissedVersionCode ?: -1)
            .apply()
    }

    override var lastCheckMs: Long?
        get() = prefs.getLong(KEY_LAST, -1L).takeIf { it >= 0 }
        set(value) {
            prefs.edit().putLong(KEY_LAST, value ?: -1L).apply()
        }

    private fun decode(s: String): Map<String, String> = try {
        val o = org.json.JSONObject(s)
        o.keys().asSequence().associateWith { o.getString(it) }
    } catch (_: Exception) {
        emptyMap()
    }

    private companion object {
        const val KEY_MIN = "minimum_version_code"
        const val KEY_MESSAGE = "message"
        const val KEY_AVAILABLE = "available_version_code"
        const val KEY_DISMISSED = "dismissed_version_code"
        const val KEY_LAST = "last_check_ms"
    }
}
