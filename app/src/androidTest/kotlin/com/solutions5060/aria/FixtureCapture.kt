package com.solutions5060.aria

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.solutions5060.aria.fixtures.Fixtures
import java.io.File
import java.util.UUID
import org.junit.Assert.assertTrue

// On a reused emulator, scoped storage can still own the previous installation's
// media files. A per-run directory keeps filenames stable without overwriting them.
private val runDirectory = "aria-${UUID.randomUUID()}"

/** Only export the test fixtures to Gradle's instrumentation output directory. */
internal fun captureFixture(label: String) {
    check(Fixtures.active)
    val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    device.waitForIdle()
    val output = File(dir, "$runDirectory/$label.png")
    output.parentFile?.mkdirs()
    assertTrue("Could not save $label", device.takeScreenshot(output))
}
