package com.solutions5060.aria.wear.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solutions5060.aria.wear.WearMainActivity
import com.solutions5060.aria.wear.ui.theme.WearTheme
import kotlinx.coroutines.delay

/**
 * The call on the watch: the full-screen ring, then the in-call controls,
 * then why the call ended; or "Moving here…" while the watch pulls a call to itself. Shown over the lock screen. Asks for the
 * microphone when a call needs it; a refusal ends the call with that reason.
 */
class WatchCallActivity : ComponentActivity() {

    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        WatchCallManager.onMicrophoneResult(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        WatchCallManager.init(this)
        handle(intent)
        setContent {
            WearTheme {
                val call by WatchCallManager.call.collectAsStateWithLifecycle()
                val offer by WatchCallManager.offer.collectAsStateWithLifecycle()
                val needsMicrophone by WatchCallManager.needsMicrophone.collectAsStateWithLifecycle()
                val movedTo by WatchCallManager.movedTo.collectAsStateWithLifecycle()
                val waitingForRefer by WatchCallManager.waitingForRefer.collectAsStateWithLifecycle()
                val pulling by WatchCallManager.pulling.collectAsStateWithLifecycle()

                LaunchedEffect(needsMicrophone) {
                    if (needsMicrophone) microphone.launch(Manifest.permission.RECORD_AUDIO)
                }
                val current = call
                val pull = pulling
                val ended = current == null || (!current.isLive && !waitingForRefer)
                // "Moving here…" (or its failure) holds the screen until the call arrives or the
                // user closes it.
                val showPull = pull != null && (current == null || !current.isLive)
                // An ended call closes by itself, unless it offers the user's other devices. With
                // no call at all, a short grace lets a "Move here" that opened this screen set
                // its progress first.
                LaunchedEffect(ended, offer, showPull) {
                    if (ended && offer == null && !showPull) {
                        delay(if (current == null) PULL_GRACE_MS else ENDED_SHOWN_MS)
                        finish()
                    }
                }
                when {
                    showPull && pull != null -> MovingHereScreen(
                        take = pull.take,
                        failed = pull.failed,
                        onTryAgain = { WatchCallManager.startPull(this@WatchCallActivity, pull.take) },
                        onClose = {
                            WatchCallManager.clearPull()
                            finish()
                        },
                    )
                    current == null -> Unit
                    current.phase == WatchCallPhase.Ringing -> IncomingCallScreen(
                        call = current,
                        onAnswer = WatchCallManager::answer,
                        onDecline = WatchCallManager::decline,
                    )
                    else -> InCallScreen(
                        call = current,
                        offer = offer,
                        movedTo = movedTo,
                        connecting = waitingForRefer,
                        onTalkElsewhere = { destination -> talkElsewhere(destination) },
                        onClose = {
                            WatchCallManager.clearOffer()
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The call screen is up: the notification that was there to bring it up is done.
        IncomingCallNotification.cancelMovedHere(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_ANSWER) WatchCallManager.answer()
    }

    /** The Talk on picker for the same number, with the watch left out. */
    private fun talkElsewhere(destination: String) {
        WatchCallManager.clearOffer()
        startActivity(WearMainActivity.talkElsewhereIntent(this, destination))
        finish()
    }

    companion object {
        const val ACTION_ANSWER = "com.solutions5060.aria.wear.action.ANSWER"
        private const val ENDED_SHOWN_MS = 2_000L
        private const val PULL_GRACE_MS = 500L

        fun intent(context: Context, action: String? = null): Intent =
            Intent(context, WatchCallActivity::class.java)
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Brings the call screen up; the system may refuse while the app is in the background (the ring's full-screen intent covers that). */
        fun show(context: Context) {
            try {
                context.startActivity(intent(context))
            } catch (e: Exception) {
                Log.w("WatchCallActivity", "Call screen not shown: ${e.javaClass.simpleName}")
            }
        }
    }
}
