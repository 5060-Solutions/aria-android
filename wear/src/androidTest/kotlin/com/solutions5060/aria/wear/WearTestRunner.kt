package com.solutions5060.aria.wear

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.runner.AndroidJUnitRunner

/** Let Wear OS finish opening its charging screen before our first test takes focus. */
class WearTestRunner : AndroidJUnitRunner() {
    override fun onStart() {
        // Both ChargingActivity (API 34) and ChargingComposeActivity (API 36)
        // can cover a test after sys.boot_completed. Wait once on a cold
        // emulator, before any activity launches. Never retry a failed test.
        if (Build.HARDWARE == "ranchu") {
            val remaining = 45_000L - SystemClock.elapsedRealtime()
            if (remaining > 0) {
                Log.i("WearTestRunner", "Waiting ${remaining}ms for the cold emulator to settle")
                SystemClock.sleep(remaining)
            }
        }
        super.onStart()
    }
}
