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
    fun receivesThePhonesSetupAnswer() =
        assertTrue(manifest.contains("android:path=\"/aria/setup-request-result\""))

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

    @Test
    fun tileIsBoundBySystemOnlyWithAPreview() {
        val service = Regex("<service\\s+android:name=\"\\.glance\\.AriaTileService\"[\\s\\S]*?</service>").find(manifest)?.value.orEmpty()
        assertTrue(service.contains("androidx.wear.tiles.action.BIND_TILE_PROVIDER"))
        assertTrue(service.contains("android:permission=\"com.google.android.wearable.permission.BIND_TILE_PROVIDER\""))
        assertTrue(service.contains("androidx.wear.tiles.PREVIEW"))
    }

    @Test
    fun complicationSupportsThreeTypesAndRefreshesEveryFifteenMinutes() {
        val service = Regex("<service\\s+android:name=\"\\.glance\\.AriaComplicationService\"[\\s\\S]*?</service>").find(manifest)?.value.orEmpty()
        assertTrue(service.contains("android.support.wearable.complications.ACTION_COMPLICATION_UPDATE_REQUEST"))
        assertTrue(service.contains("android:value=\"SHORT_TEXT,RANGED_VALUE,SMALL_IMAGE\""))
        assertTrue(Regex("UPDATE_PERIOD_SECONDS\"\\s+android:value=\"900\"").containsMatchIn(service))
        assertTrue(service.contains("android:permission=\"com.google.android.wearable.permission.BIND_COMPLICATION_PROVIDER\""))
    }
}
