package com.solutions5060.aria.wear

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class WearManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun isAWatchApp() = assertTrue(manifest.contains("android.hardware.type.watch"))

    @Test
    fun needsThePhoneApp() = assertTrue(
        Regex("com.google.android.wearable.standalone\"\\s+android:value=\"false\"").containsMatchIn(manifest),
    )

    @Test
    fun declaresTheWatchCapability() =
        assertTrue(File("src/main/res/values/wear.xml").readText().contains("<item>aria_wear_app</item>"))

    @Test
    fun callServiceIsForPhoneCallsAndTheMicrophone() = assertTrue(
        Regex("WatchCallService\"\\s+android:exported=\"false\"\\s+android:foregroundServiceType=\"phoneCall\\|microphone\"")
            .containsMatchIn(manifest),
    )

    @Test
    fun callScreenShowsOverTheLockScreen() {
        val activity = Regex("<activity\\s+android:name=\"\\.call\\.WatchCallActivity\"[^>]*>").find(manifest)?.value.orEmpty()
        assertTrue(activity.contains("android:showWhenLocked=\"true\""))
        assertTrue(activity.contains("android:turnScreenOn=\"true\""))
        assertTrue(activity.contains("android:exported=\"false\""))
    }

    @Test
    fun replyReceiverIsPrivate() = assertTrue(
        Regex("MessageReplyReceiver\"\\s+android:exported=\"false\"").containsMatchIn(manifest),
    )
}
