package com.solutions5060.aria.video

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.R
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aria_mobile.VideoCodec
import uniffi.aria_mobile.VideoFrame
import uniffi.aria_mobile.VideoInfo
import uniffi.aria_mobile.VideoSessionInterface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Run with -e syntheticCamera true only on an isolated AVD configured with emulated cameras. */
@RunWith(AndroidJUnit4::class)
class PreviewConsentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class Loopback(val codec: VideoCodec) : VideoSessionInterface {
        val pictures = AtomicInteger()
        val decodedInputs = AtomicInteger()
        val key = AtomicBoolean()
        val active = AtomicBoolean()
        val pending = ArrayBlockingQueue<VideoFrame>(2)
        override fun info() = VideoInfo(codec, true, true, true, active.get(), false, false, 0uL, 0uL, 0uL)
        override fun requestKeyframe() { key.set(true) }
        override fun takeKeyframeRequest() = key.getAndSet(false)
        override fun setSending(enabled: Boolean): Boolean {
            active.set(enabled)
            if (!enabled) pending.clear()
            return true
        }
        override fun sendFrame(data: ByteArray, captureTimeUs: ULong): Boolean {
            check(active.get())
            val sync = if (codec == VideoCodec.H264) Avc.hasParameters(data) else data.first().toInt() and 1 == 0
            pictures.incrementAndGet()
            return pending.offer(VideoFrame(data, captureTimeUs.toUInt(), sync))
        }
        override fun receiveFrame(): VideoFrame? = pending.poll()?.also { decodedInputs.incrementAndGet() }
    }

    @Test fun avcPreviewGate() = exercise(VideoCodec.H264)
    @Test fun vp8PreviewGate() = exercise(VideoCodec.VP8)

    private fun exercise(codec: VideoCodec) {
        assumeTrue(Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("syntheticCamera") == "true")
        val driver = InstrumentationRegistry.getInstrumentation()
        val app = driver.targetContext
        if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            driver.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        }
        val session = Loopback(codec)
        var show by mutableStateOf(true)
        var ended = false
        rule.setContent {
            MaterialTheme {
                if (show) VideoControls(session, session.info(), true, close = { show = false }, hangUp = { ended = true })
            }
        }
        fun button(id: Int) = rule.onNodeWithText(app.getString(id))
        fun waitUntilReady() {
            rule.waitUntil(15_000) {
                try {
                    button(R.string.video_share).assertIsEnabled()
                    true
                } catch (_: AssertionError) {
                    false
                }
            }
        }
        button(R.string.video_share).assertDoesNotExist()
        button(R.string.video_preview).performClick()
        waitUntilReady()
        button(R.string.video_preview_only).assertIsDisplayed()
        SystemClock.sleep(250)
        assertFalse(session.active.get())
        assertEquals(0, session.pictures.get())
        rule.onNodeWithContentDescription(app.getString(R.string.video_switch)).performClick()
        waitUntilReady()
        assertEquals(0, session.pictures.get())
        button(R.string.video_share).performClick()
        rule.waitUntil(12_000) { session.pictures.get() >= 4 && session.decodedInputs.get() >= 3 }
        rule.waitUntil(6_000) {
            try {
                button(R.string.video_camera_off).assertDoesNotExist()
                button(R.string.video_unavailable).assertDoesNotExist()
                true
            } catch (_: AssertionError) {
                false
            }
        }
        button(R.string.video_sharing).assertIsDisplayed()
        rule.onNodeWithContentDescription(app.getString(R.string.video_switch)).assertDoesNotExist()
        button(R.string.video_stop).performClick()
        assertFalse(session.active.get())
        val first = session.pictures.get()
        SystemClock.sleep(250)
        assertEquals(first, session.pictures.get())
        button(R.string.video_preview).performClick()
        waitUntilReady()
        assertEquals(first, session.pictures.get())
        button(R.string.video_share).performClick()
        rule.waitUntil(12_000) { session.pictures.get() >= first + 3 }
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(session.active.get())
        val afterPause = session.pictures.get()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        button(R.string.video_preview).assertIsDisplayed()
        assertFalse(session.active.get())
        assertEquals(afterPause, session.pictures.get())
        button(R.string.video_done).performClick()
        rule.waitForIdle()
        assertFalse(show)
        assertFalse(ended)
    }
}
