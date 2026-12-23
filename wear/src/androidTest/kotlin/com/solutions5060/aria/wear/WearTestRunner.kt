package com.solutions5060.aria.wear

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.runner.AndroidJUnitRunner

/** Let Wear OS finish opening its charging screen before our first test takes focus. */
class WearTestRunner : AndroidJUnitRunner() {
    override fun onStart() {
        // On a cold Wear OS 6 AVD, ChargingComposeActivity can appear well after
        // sys.boot_completed and stop whichever test activity is on screen.
        // Wait once on the instrumentation thread. Never retry a failed test.
        if (Build.HARDWARE == "ranchu" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            val remaining = 45_000L - SystemClock.elapsedRealtime()
            if (remaining > 0) {
                Log.i("WearTestRunner", "Waiting ${remaining}ms for the cold emulator to settle")
                SystemClock.sleep(remaining)
            }
        }
        super.onStart()
    }
}
