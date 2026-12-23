package com.solutions5060.aria.security

import android.content.Context
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/** Whether the phone can check who is holding it. */
enum class AppLockAvailability {
    AVAILABLE,

    /** No fingerprint, face, PIN, pattern or password is set on the phone. */
    NOT_SET_UP,

    /** The hardware or the OS cannot do it right now. */
    UNAVAILABLE,
}

/** Why the prompt is shown; the prompt's wording follows. */
enum class AppLockReason { UNLOCK, ENABLE, DISABLE }

/** The OS check of who is holding the phone: BiometricPrompt on Android, a fake in tests. */
interface UserAuthenticator {
    fun availability(): AppLockAvailability

    /** Shows the OS prompt (biometric or the device credential). True only when the user passed it. */
    suspend fun authenticate(reason: AppLockReason): Boolean
}

/** The app lock's two settings. */
interface AppLockSettings {
    var enabled: Boolean

    /** How long the app may be away, or idle, before it locks. 0 locks as soon as the app is left. */
    var timeoutSeconds: Int
}

/**
 * The app lock (desktop's `app_lock.rs` and `useAppLockIdle`): off by default,
 * and when on it covers the recordings, transcripts, voicemail (with its
 * transcriptions) and message threads until the OS prompt is passed. It
 * relocks after the app has been away for [AppLockSettings.timeoutSeconds],
 * or has sat idle that long in the foreground.
 *
 * It never covers a call. Incoming and active calls are the system call UI
 * and the call screen, which sit outside the routes this covers, so a call can
 * always be answered, ended or reached.
 *
 * Fails closed: when the phone no longer has a credential to unlock with, the
 * lock stays closed; it does not open itself.
 */
class AppLock(
    private val settings: AppLockSettings,
    private val authenticator: UserAuthenticator,
    /** A monotonic clock: a wall-clock change must not skip or force a relock. */
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val _locked = MutableStateFlow(settings.enabled)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    @Volatile private var backgroundedAt: Long? = null
    private var lastInteraction = now()

    val isLocked: Boolean get() = _locked.value

    /** An account handoff can arrive from a service before onForeground has applied the timeout. */
    internal fun mayShareAccount(): Boolean {
        if (!settings.enabled) return true
        if (_locked.value) return false
        val left = backgroundedAt ?: return true
        return now() - left < settings.timeoutSeconds * 1000L
    }

    /** Foreground transfer may load the setting after the activity attached. */
    internal fun lockIfEnabled() {
        if (settings.enabled) _locked.value = true
    }

    val isEnabled: Boolean get() = settings.enabled

    /** Whether [route] is hidden right now. */
    fun covers(route: String?): Boolean = settings.enabled && _locked.value && isSensitiveRoute(route)

    fun availability(): AppLockAvailability = authenticator.availability()

    /** Shows the OS prompt; opens the lock when it is passed. */
    suspend fun unlock(): Boolean {
        if (authenticator.availability() != AppLockAvailability.AVAILABLE) return false
        if (!authenticator.authenticate(AppLockReason.UNLOCK)) return false
        _locked.value = false
        lastInteraction = now()
        return true
    }

    /** Turns the lock on after the user proves the prompt works. The app stays unlocked. */
    suspend fun enable(): Boolean {
        if (authenticator.availability() != AppLockAvailability.AVAILABLE) return false
        if (!authenticator.authenticate(AppLockReason.ENABLE)) return false
        settings.enabled = true
        _locked.value = false
        lastInteraction = now()
        return true
    }

    /** Turns it off; the prompt first, so a borrowed unlocked phone cannot drop it. */
    suspend fun disable(): Boolean {
        if (authenticator.availability() == AppLockAvailability.AVAILABLE && !authenticator.authenticate(AppLockReason.DISABLE)) return false
        settings.enabled = false
        _locked.value = false
        return true
    }

    fun setTimeoutSeconds(seconds: Int) {
        settings.timeoutSeconds = seconds
    }

    val timeoutSeconds: Int get() = settings.timeoutSeconds

    fun onBackground() {
        backgroundedAt = now()
    }

    fun onForeground() {
        val left = backgroundedAt
        if (settings.enabled && left != null && now() - left >= settings.timeoutSeconds * 1000L) _locked.value = true
        backgroundedAt = null
        lastInteraction = now()
    }

    /** Any touch or key press in the app. */
    fun onInteraction() {
        lastInteraction = now()
    }

    /** Call every few seconds while the app is in the foreground. */
    fun tick() {
        if (!settings.enabled || _locked.value) return
        // "Lock on leaving" still allows a minute of use before an idle lock.
        val idleMillis = maxOf(settings.timeoutSeconds, MIN_IDLE_SECONDS) * 1000L
        if (now() - lastInteraction >= idleMillis) _locked.value = true
    }

    companion object {
        const val MIN_IDLE_SECONDS = 60

        /** The choices offered, in seconds. */
        val TIMEOUT_CHOICES = listOf(0, 60, 300)

        /** The screens the lock covers: recordings, transcripts, voicemail and message threads. */
        fun isSensitiveRoute(route: String?): Boolean =
            route != null && (route == "recordings" || route == "transcripts" || route == "voicemail" || route == "messages" || route.startsWith("messages/"))

        // Holds the application context only (the authenticator keeps no activity strongly).
        @Volatile
        private var shared: AppLock? = null
        @android.annotation.SuppressLint("StaticFieldLeak")
        private var biometric: BiometricAuthenticator? = null

        fun get(context: Context): AppLock = shared ?: synchronized(this) {
            val app = context.applicationContext
            shared ?: run {
                val auth = BiometricAuthenticator(app)
                biometric = auth
                AppLock(PrefsAppLockSettings(app), auth).also { shared = it }
            }
        }

        /** The activity that can host the OS prompt (null when none is visible). */
        fun attachActivity(context: Context, activity: FragmentActivity?) {
            get(context)
            biometric?.attach(activity)
        }
    }
}

/** [AppLockSettings] in `aria_prefs`. Off by default. */
class PrefsAppLockSettings(context: Context) : AppLockSettings {
    private val prefs = context.getSharedPreferences("aria_prefs", Context.MODE_PRIVATE)

    override var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit(commit = true) { putBoolean(KEY_ENABLED, value) }

    override var timeoutSeconds: Int
        get() = prefs.getInt(KEY_TIMEOUT, AppLock.MIN_IDLE_SECONDS)
        set(value) = prefs.edit { putInt(KEY_TIMEOUT, value) }

    private companion object {
        const val KEY_ENABLED = "app_lock_enabled"
        const val KEY_TIMEOUT = "app_lock_timeout_secs"
    }
}

/**
 * BiometricPrompt with the device credential as the fallback, so the lock is
 * the phone's own: fingerprint or face, else the PIN, pattern or password.
 * It needs the activity to host the prompt; [attach] gives it the current one.
 */
class BiometricAuthenticator(private val context: Context) : UserAuthenticator {

    private var host = WeakReference<FragmentActivity>(null)

    /** Set by the activity in `onStart`, so the prompt has a window to show in. */
    fun attach(activity: FragmentActivity?) {
        host = WeakReference(activity)
    }

    override fun availability(): AppLockAvailability =
        when (BiometricManager.from(context).canAuthenticate(AUTHENTICATORS)) {
            BiometricManager.BIOMETRIC_SUCCESS -> AppLockAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> AppLockAvailability.NOT_SET_UP
            else -> AppLockAvailability.UNAVAILABLE
        }

    override suspend fun authenticate(reason: AppLockReason): Boolean {
        val activity = host.get() ?: return false
        return suspendCancellableCoroutine { cont ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (cont.isActive) cont.resume(false)
                }
            }
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), callback)
            val title = context.getString(
                when (reason) {
                    AppLockReason.UNLOCK -> com.solutions5060.aria.R.string.app_lock_prompt_unlock
                    AppLockReason.ENABLE -> com.solutions5060.aria.R.string.app_lock_prompt_enable
                    AppLockReason.DISABLE -> com.solutions5060.aria.R.string.app_lock_prompt_disable
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
            prompt.authenticate(info)
            cont.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }

    private companion object {
        // Weak biometrics (face unlock) count, as for the phone's own lock screen; the device credential is the fallback.
        const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    }
}
