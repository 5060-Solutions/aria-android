package com.solutions5060.aria.service

import com.google.android.gms.common.ConnectionResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Google Play services often updates while Android reinstalls apps on a new phone. */
internal object RestoreServices {
    fun canStart(status: Int) = status == ConnectionResult.SUCCESS || status == ConnectionResult.SERVICE_UPDATING

    /** Only an in-progress update warrants a short wait. Never prompt, loop indefinitely,
     * or attempt sign-in after the user has chosen manual setup or signed out. */
    suspend fun awaitReady(stillCurrent: () -> Boolean, status: () -> Int): Boolean {
        for (wait in longArrayOf(0L, 250L, 750L, 1_500L, 2_500L)) {
            if (wait > 0) delay(wait)
            currentCoroutineContext().ensureActive()
            if (!stillCurrent()) return false
            when (status()) {
                ConnectionResult.SUCCESS -> return stillCurrent()
                ConnectionResult.SERVICE_UPDATING -> continue
                else -> return false
            }
        }
        return false
    }
}
