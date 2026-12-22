package com.solutions5060.aria.wear

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.solutions5060.aria.wear.call.WatchEmergency
import com.solutions5060.aria.wear.messages.WatchMessageNotifier
import com.solutions5060.aria.wear.service.WatchPush
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.ui.StartRoute
import com.solutions5060.aria.wear.ui.WearNav
import com.solutions5060.aria.wear.ui.theme.WearTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WearMainActivity : ComponentActivity() {

    /** A number to pick another device for, after a call failed on the watch. */
    private var talkElsewhere by mutableStateOf<String?>(null)

    /** A conversation a message notification opened: the inbox id and the number. */
    private var openThread by mutableStateOf<Pair<String, String>?>(null)

    /** The first screen, once the saved account has been read. */
    private var startRoute by mutableStateOf<String?>(null)

    /** A screen a tile or complication tap asked for; only the four known routes are accepted. */
    private var openRoute by mutableStateOf<String?>(null)

    // Ask for notifications so missed calls and messages can reach the watch too.
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The account is read off the main thread; the first screen shows once it is known.
        lifecycleScope.launch {
            WatchStatus.refreshOffMain(this@WearMainActivity)
            startRoute = StartRoute.forStatus(WatchStatus.current.value)
        }
        if (savedInstanceState == null) {
            talkElsewhere = talkElsewhereNumber(intent)
            openThread = threadOf(intent)
            openRoute = StartRoute.routeOf(intent?.getStringExtra(StartRoute.EXTRA))
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContent {
            WearTheme {
                val start = startRoute ?: return@WearTheme
                WearNav(
                    startRoute = start,
                    talkElsewhere = talkElsewhere,
                    onTalkElsewhereShown = { talkElsewhere = null },
                    openThread = openThread,
                    onThreadShown = { openThread = null },
                    openRoute = openRoute,
                    onRouteShown = { openRoute = null },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch(Dispatchers.IO) { WatchPush.resumePending(applicationContext) }
        // Colleagues' names and photos, current each time the app comes to the front.
        lifecycleScope.launch { com.solutions5060.aria.wear.directory.WatchDirectory.refresh(this@WearMainActivity) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        talkElsewhereNumber(intent)?.let { talkElsewhere = it }
        threadOf(intent)?.let { openThread = it }
        StartRoute.routeOf(intent.getStringExtra(StartRoute.EXTRA))?.let { openRoute = it }
    }

    /**
     * Also from an exported activity: only an inbox id and a dialable number are accepted, and
     * the screen it opens shows what the PBX returns for this seat.
     */
    private fun threadOf(intent: Intent?): Pair<String, String>? = WatchMessageNotifier.thread(
        intent?.getStringExtra(WatchMessageNotifier.EXTRA_THREAD_DID),
        intent?.getStringExtra(WatchMessageNotifier.EXTRA_THREAD_NUMBER),
    )

    /**
     * This activity is exported (the launcher), so the extra only ever opens the
     * Talk on picker, where the user still chooses; emergency numbers are ignored.
     */
    private fun talkElsewhereNumber(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_TALK_ELSEWHERE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= MAX_NUMBER_LENGTH && !WatchEmergency.isEmergency(it) }

    companion object {
        private const val EXTRA_TALK_ELSEWHERE = "com.solutions5060.aria.wear.extra.TALK_ELSEWHERE"
        private const val MAX_NUMBER_LENGTH = 64

        /** The Talk on picker for [number], with the watch left out. */
        fun talkElsewhereIntent(context: Context, number: String): Intent =
            Intent(context, WearMainActivity::class.java)
                .putExtra(EXTRA_TALK_ELSEWHERE, number)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
