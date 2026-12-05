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
}
