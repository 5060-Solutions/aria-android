package com.solutions5060.aria

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.provisioning.DeepLinks
import com.solutions5060.aria.ui.AriaApp
import com.solutions5060.aria.ui.splash.installBrandExit
import com.solutions5060.aria.ui.theme.AriaTheme

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // The system splash (Theme.Aria.Starting) is the only splash; it hands
        // over to Theme.Aria as soon as the first Compose frame is drawn.
        // The icon animates (Android 12+) and then glides into the dialer's
        // header; the exit never delays the app and is skipped with
        // "remove animations" (ui/splash).
        installSplashScreen().installBrandExit(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Debug builds only: `--es aria.fixture <scene>` shows sample data (see Fixtures).
        Fixtures.installFrom(intent)
        com.solutions5060.aria.service.AccountTransfer.onLaunch(this)
        // aria://provision, tel: and sip: links; not again after a configuration change.
        // A task reopened from Recents is relaunched with its original intent:
        // that link was handled then and must not prompt again.
        val fromHistory = (intent?.flags ?: 0) and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) {
            DeepLinks.offer(DeepLinks.parse(intent?.action, intent?.dataString))
            DeepLinks.offer(tabLink(intent))
            holdNotice(intent)
        }

        setContent {
            AriaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AriaApp()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // The activity that can host the app lock's OS prompt.
        com.solutions5060.aria.security.AppLock.attachActivity(this, this)
    }

    override fun onStop() {
        com.solutions5060.aria.security.AppLock.attachActivity(this, null)
        super.onStop()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        com.solutions5060.aria.security.AppLock.get(this).onInteraction()
    }

    /** The tab one of our own notifications asks for (not exported to other apps' data). */
    private fun tabLink(intent: android.content.Intent?): com.solutions5060.aria.provisioning.DeepLink? {
        com.solutions5060.aria.messaging.MessagingNotifier.threadLink(
            intent?.getStringExtra(com.solutions5060.aria.messaging.MessagingNotifier.EXTRA_THREAD_DID),
            intent?.getStringExtra(com.solutions5060.aria.messaging.MessagingNotifier.EXTRA_THREAD_NUMBER),
            com.solutions5060.aria.messaging.KnownInboxes.load(this),
        )?.let { return it }
        return intent?.getStringExtra(com.solutions5060.aria.voicemail.VoicemailMonitor.EXTRA_OPEN_TAB)
            ?.takeIf { it in com.solutions5060.aria.provisioning.DeepLink.OpenTab.ROUTES }
            ?.let { com.solutions5060.aria.provisioning.DeepLink.OpenTab(it) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // A new fixture scene on a running (singleTask) activity starts over.
        if (Fixtures.installFrom(intent)) recreate()
        DeepLinks.offer(DeepLinks.parse(intent.action, intent.dataString))
        DeepLinks.offer(tabLink(intent))
        holdNotice(intent)
    }

    /**
     * A tapped Hold for me notification: FCM puts the alert's data in the
     * intent's extras. It can only come from a PBX that offers the feature, so
     * the banner shows even before the flag has been read.
     */
    private fun holdNotice(intent: android.content.Intent?) {
        val extras = intent?.extras ?: return
        val data = extras.keySet().mapNotNull { k -> (extras.get(k) as? String)?.let { k to it } }.toMap()
        com.solutions5060.aria.hold.HoldNotificationJson.parse(data)
            ?.let(com.solutions5060.aria.hold.HoldForMeCoordinator::showNotice)
    }
}
