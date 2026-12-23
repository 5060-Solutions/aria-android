package com.solutions5060.aria.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import android.Manifest
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Voicemail
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Voicemail
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.solutions5060.aria.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.solutions5060.aria.call.CallAlertSetup
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.EmergencyRouting
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.history.CallHistoryStore
import com.solutions5060.aria.provisioning.DeepLink
import com.solutions5060.aria.provisioning.DeepLinks
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.service.PhoneLines
import com.solutions5060.aria.ui.settings.AddAccountProgress
import com.solutions5060.aria.ui.setup.ManualSetupScreen
import com.solutions5060.aria.ui.setup.SetupLinkScreen
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.service.AccountSetup
import com.solutions5060.aria.service.AccountTransfer
import com.solutions5060.aria.service.NetworkSnapshot
import com.solutions5060.aria.service.NetworkStatus
import com.solutions5060.aria.service.RestoreOutcome
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.messaging.from
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.solutions5060.aria.service.SipEngineHolder
import com.solutions5060.aria.service.ConnectionStatus
import com.solutions5060.aria.service.GatewayConnection
import com.solutions5060.aria.ui.connection.ConnectionViewModel
import com.solutions5060.aria.pbx.SelfServiceState
import com.solutions5060.aria.ui.forwarding.ForwardingScreen
import com.solutions5060.aria.ui.forwarding.SelfServiceViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.solutions5060.aria.ui.call.ManagedCallScreen
import com.solutions5060.aria.ui.shell.AriaShell
import com.solutions5060.aria.ui.contacts.ContactsScreen
import com.solutions5060.aria.ui.dialer.DialerScreen
import com.solutions5060.aria.ui.history.HistoryScreen
import com.solutions5060.aria.ui.permissions.Permissions
import com.solutions5060.aria.ui.settings.SettingsScreen
import com.solutions5060.aria.ui.settings.TranscriptionScreen
import com.solutions5060.aria.ui.setup.SetupScreen
import com.solutions5060.aria.ui.transcripts.TranscriptsScreen
import com.solutions5060.aria.ui.voicemail.VoicemailScreen
import com.solutions5060.aria.ui.messages.MessagesScreen
import com.solutions5060.aria.ui.messages.ThreadScreen

private const val TAG = "AriaApp"

/** Test tag on the "Call" button of the tel:/sip: confirmation. */
const val DIAL_LINK_CONFIRM_TAG = "dial_link_confirm"
private const val PREFS_NAME = "aria_prefs"
private const val KEY_SIP_USERNAME = "sip_username"
private const val KEY_SIP_DOMAIN = "sip_domain"
private const val KEY_SIP_DISPLAY_NAME = "sip_display_name"

private enum class AppPhase {
    SETUP,
    MAIN,
}

@Composable
fun AriaApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    // Permissions are requested where they are needed (microphone before the
    // first call, camera at QR scan or preview, contacts on the Contacts tab,
    // notifications once signed in), never all at once on first launch.
    val fixture = Fixtures.current
    var phase by remember {
        mutableStateOf(
            when {
                fixture != null -> if (fixture.account == null) AppPhase.SETUP else AppPhase.MAIN
                (prefs.getString(KEY_SIP_USERNAME, "") ?: "").isEmpty() -> AppPhase.SETUP
                else -> AppPhase.MAIN
            },
        )
    }

    // Saves an account from any setup path (QR, setup link, manual) the same way.
    fun saveCredentials(creds: ProvisioningCredentials) {
        AccountSetup.manual(context, creds)
    }

    fun clearAccount() {
        // First, while the JWT is still here: the watch goes with the account,
        // along with any extra calling lines.
        AccountTransfer.signOut(context)
        PhoneLines.signOut()
        com.solutions5060.aria.watch.WatchPairing.signOut(context)
        prefs.edit().clear().apply()
        SecurePrefs.clear(context)
        CallHistoryStore.clear(context)
        // Transcripts belong to the account too (the speech models stay).
        SipEngineHolder.engine?.let { engine ->
            com.solutions5060.aria.AppScope.scope.launch {
                runCatching { engine.aiClearInsights() }
            }
        }
        EngineManager.reset()
        GatewayConnection.onSignedOut()
        // Recordings are this account's calls; they go with it.
        com.solutions5060.aria.recording.RecordingsRepository(context).deleteAll()
        com.solutions5060.aria.voicemail.VoicemailMonitor.clear(context)
        com.solutions5060.aria.messaging.MessagesMonitor.clear(context)
        com.solutions5060.aria.directory.CompanyDirectory.clear(context)
        com.solutions5060.aria.ui.messages.AttachmentCache.clear()
        SelfServiceState.clear()
        // The mirrored Hold for me default is the account's too.
        com.solutions5060.aria.hold.PrefsGreetingMirror(context).clear()
        // Signed out: Bluetooth proximity stops advertising and scanning now, not at the next trigger.
        com.solutions5060.aria.proximity.BleProximity.onSignedOut(context)
    }

    var manualSetup by rememberSaveable { mutableStateOf(false) }
    val pendingLink by DeepLinks.pending.collectAsState()
    val callNow by CallManager.state.collectAsState()
    var adding by remember { mutableStateOf<ProvisioningCredentials?>(null) }
    // A setup link or explicit setup on this phone always wins over automatic transfer.
    var checking by rememberSaveable {
        mutableStateOf(fixture == null && pendingLink !is DeepLink.Provision &&
            phase == AppPhase.SETUP && !manualSetup && AccountTransfer.shouldCheck(context))
    }
    if (checking && pendingLink is DeepLink.Provision) {
        AccountTransfer.cancelAttempt(context)
        checking = false
    }

    // Keep MainApp and its current call alive. A signed-in setup link always adds a line.
    if (callNow == null) (pendingLink as? DeepLink.Provision)?.let { link ->
        val signedIn = phase == AppPhase.MAIN
        val pending = adding
        if (pending != null) {
            AddAccountProgress(pending) {
                adding = null
                DeepLinks.consume(link)
            }
        } else {
            val confirm: @Composable () -> Unit = {
                SetupLinkScreen(
                    link = link.link,
                    addingAccount = signedIn,
                    onAccount = { creds ->
                        if (signedIn && fixture == null) {
                            adding = creds
                        } else {
                            if (fixture == null) saveCredentials(creds)
                            manualSetup = false
                            phase = AppPhase.MAIN
                            DeepLinks.consume(link)
                        }
                    },
                    onDismiss = { DeepLinks.consume(link) },
                )
            }
            if (signedIn) {
                androidx.compose.ui.window.Dialog(
                    onDismissRequest = { DeepLinks.consume(link) },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                ) { confirm() }
            } else {
                confirm()
                return
            }
        }
    }

    // Signed out, there is no call to protect: a version below the minimum
    // updates before setting up (signed in, MainApp keeps calls working first).
    val setupUpdates = com.solutions5060.aria.ui.updates.collectUpdateState()
    val startSetupUpdate = com.solutions5060.aria.ui.updates.rememberStoreUpdate()
    if (phase == AppPhase.SETUP && com.solutions5060.aria.updates.UpdatePolicy.showRequiredScreen(
            com.solutions5060.aria.updates.StoreUpdates.installedVersionCode,
            setupUpdates,
            callActive = callNow != null,
        )
    ) {
        com.solutions5060.aria.ui.updates.UpdateRequiredScreen(setupUpdates, onUpdate = { startSetupUpdate(true) })
        return
    }

    if (checking) {
        fun finishCheck() {
            checking = false
            if (AccountSetup.provisioned(context)) {
                com.solutions5060.aria.security.AppLock.get(context).lockIfEnabled()
                com.solutions5060.aria.ui.theme.UiPreferences.reload(context)
                PhoneLines.restore(context.applicationContext as android.app.Application)
                phase = AppPhase.MAIN
                AccountTransfer.applyLanguage(context)
            }
        }
        var retry by rememberSaveable { mutableStateOf(false) }
        var needsLock by rememberSaveable { mutableStateOf(false) }
        if (retry) {
            val security = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                retry = false
            }
            RestoringAccounts(needsLock = needsLock, onRetry = {
                if (needsLock) {
                    try {
                        security.launch(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
                    } catch (_: android.content.ActivityNotFoundException) {
                        retry = false
                    }
                } else retry = false
            }) {
                AccountTransfer.cancelAttempt(context)
                finishCheck()
            }
        } else {
            LaunchedEffect(Unit) {
                val app = context.applicationContext
                val saved = kotlinx.coroutines.withTimeoutOrNull(12_000) { AccountTransfer.restore(app) }
                needsLock = saved == RestoreOutcome.NEEDS_LOCK
                if (needsLock || (saved != RestoreOutcome.SAVED && AccountTransfer.hasPreviousSetup(app))) retry = true
                else finishCheck()
            }
            RestoringAccounts {
                AccountTransfer.cancelAttempt(context)
                finishCheck()
            }
        }
        return
    }

    when (phase) {
        AppPhase.SETUP -> {
            if (manualSetup) {
                ManualSetupScreen(
                    onBack = { manualSetup = false },
                    onSignedIn = { creds ->
                        saveCredentials(creds)
                        manualSetup = false
                        phase = AppPhase.MAIN
                    },
                )
            } else {
                SetupScreen(
                    onCredentialsScanned = { creds ->
                        saveCredentials(creds)
                        phase = AppPhase.MAIN
                    },
                    onManualSetup = { manualSetup = true },
                    onSetupLinkScanned = { link -> DeepLinks.offer(DeepLink.Provision(link)) },
                )
            }
        }

        AppPhase.MAIN -> {
            MainApp(
                prefs = prefs,
                onSignOut = {
                    if (fixture != null) {
                        phase = AppPhase.SETUP
                        return@MainApp
                    }
                    clearAccount()
                    com.solutions5060.aria.move.CallMoveCoordinator.reset()
                    com.solutions5060.aria.hold.HoldForMeCoordinator.reset()
                    phase = AppPhase.SETUP
                },
            )
        }
    }
}

@Composable
internal fun RestoringAccounts(
    onRetry: (() -> Unit)? = null,
    needsLock: Boolean = false,
    network: StateFlow<NetworkSnapshot> = NetworkStatus.state,
    onManual: () -> Unit,
) {
    if (onRetry != null && !needsLock) {
        // Only a real reconnect triggers a retry. A rejected or busy server
        // on a healthy connection must never leave the user in a retry loop.
        LaunchedEffect(network) {
            network.first { !it.online || it.validated == false }
            network.first { it.online && it.validated != false }
            onRetry()
        }
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        if (onRetry == null) {
            CircularProgressIndicator()
            Text(stringResource(R.string.transfer_checking), style = MaterialTheme.typography.titleMedium)
        } else {
            Text(
                stringResource(if (needsLock) R.string.transfer_lock_needed else R.string.transfer_retry),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
            )
            Button(onClick = onRetry, modifier = Modifier.testTag("transfer_retry")) {
                Text(stringResource(if (needsLock) R.string.transfer_security_settings else R.string.action_retry))
            }
        }
        TextButton(onClick = onManual, modifier = Modifier.testTag("transfer_manual")) {
            Text(stringResource(R.string.transfer_manual))
        }
    }
}

@Composable
private fun MainApp(
    prefs: android.content.SharedPreferences,
    onSignOut: () -> Unit,
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val context = LocalContext.current
    val fixture = Fixtures.current
    var callError by remember { mutableStateOf<String?>(null) }
    val connectionViewModel = viewModel<ConnectionViewModel>()
    val liveConnection by connectionViewModel.state.collectAsState()
    val connection = fixture?.account?.let { Fixtures.connectionState(it) } ?: liveConnection
    // DND moon and forwarding arrow on the status chip.
    val selfServiceViewModel = viewModel<SelfServiceViewModel>()
    val selfService by selfServiceViewModel.state.collectAsState()
    val voicemailUnread by com.solutions5060.aria.voicemail.VoicemailMonitor.unread.collectAsState()
    val visual by com.solutions5060.aria.voicemail.VoicemailMonitor.visual.collectAsState()
    val hasInbox by com.solutions5060.aria.messaging.MessagesMonitor.hasInbox.collectAsState()
    val account = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val managed = !account.getString("api_url", null).isNullOrBlank()
    val dialIn = !account.getString("voicemail_access", null).isNullOrBlank()
    val showVoicemail = fixture != null || dialIn || (managed && visual != false)
    val showMessages = fixture != null || (managed && hasInbox != false)
    LaunchedEffect(currentRoute, showVoicemail, showMessages) {
        val texting = currentRoute == "messages" || currentRoute?.startsWith("messages/") == true
        if ((!showVoicemail && currentRoute == "voicemail") || (!showMessages && texting)) {
            navController.navigate("dialer") {
                popUpTo(navController.graph.startDestinationId)
                launchSingleTop = true
            }
        }
    }
    // "Call dropped — connection lost" after the core ends a call it could not keep.
    val callNotice by CallManager.notice.collectAsState()
    val snackbar = com.solutions5060.aria.ui.components.LocalSnackbarHostState.current
    val droppedText = stringResource(R.string.call_dropped_connection_lost)
    val encryptionRequiredText = stringResource(R.string.call_ended_encryption_required)
    LaunchedEffect(callNotice) {
        when (callNotice) {
            com.solutions5060.aria.call.CallNotice.DROPPED -> {
                CallManager.clearNotice()
                snackbar.showSnackbar(droppedText)
            }
            com.solutions5060.aria.call.CallNotice.ENCRYPTION_REQUIRED -> {
                CallManager.clearNotice()
                snackbar.showSnackbar(encryptionRequiredText)
            }
            null -> {}
        }
    }
    // App lock: relock after the app has been idle in the foreground (leaving it is handled in AriaApplication).
    LaunchedEffect(Unit) {
        val lock = com.solutions5060.aria.security.AppLock.get(context)
        while (true) {
            kotlinx.coroutines.delay(10_000)
            lock.tick()
        }
    }
    // A tab named by a notification (new voicemail).
    val tabLink by DeepLinks.pending.collectAsState()
    (tabLink as? DeepLink.OpenTab)?.let { link ->
        LaunchedEffect(link) {
            if (link.route != "voicemail" || showVoicemail) {
                navController.navigate(link.route) { launchSingleTop = true }
            }
            DeepLinks.consume(link)
        }
    }
    LaunchedEffect(Unit) { selfServiceViewModel.refresh() }
    val messagesUnread by com.solutions5060.aria.messaging.MessagesMonitor.unread.collectAsState()
    // Text messages: the unread count and the event socket, only while the app is in the foreground.
    if (fixture == null) {
        androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
            val job = com.solutions5060.aria.AppScope.scope.launch {
                com.solutions5060.aria.messaging.MessagesMonitor.run(context)
            }
            onStopOrDispose { job.cancel() }
        }
        // The company directory: refreshed each time the app comes to the foreground and on its change event.
        androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
            val job = com.solutions5060.aria.AppScope.scope.launch {
                com.solutions5060.aria.directory.CompanyDirectory.run(context)
            }
            onStopOrDispose { job.cancel() }
        }
    }
    // A conversation named by a text-message notification.
    (tabLink as? DeepLink.OpenThread)?.let { link ->
        LaunchedEffect(link) {
            if (showMessages) {
                navController.navigate("messages/thread/${link.didId}/${android.net.Uri.encode(link.number)}") { launchSingleTop = true }
            }
            DeepLinks.consume(link)
        }
    }
    val call by CallManager.state.collectAsState()
    val callSetupError by CallManager.error.collectAsState()

    // Store updates: the banner, the restart snackbar and "Update required" (updates/StoreUpdates).
    val updates = com.solutions5060.aria.ui.updates.collectUpdateState()
    val installedVersionCode = com.solutions5060.aria.updates.StoreUpdates.installedVersionCode
    val startStoreUpdate = com.solutions5060.aria.ui.updates.rememberStoreUpdate()
    val restartText = stringResource(R.string.update_restart_message)
    val restartAction = stringResource(R.string.update_restart_action)
    // Installing restarts the app, so the snackbar is only offered with no call, and goes away when one starts.
    // Long rather than indefinite, so it never holds up the app's other snackbars; it comes back on each resume.
    var resumes by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    LaunchedEffect(updates.downloaded, call == null, resumes) {
        if (!updates.downloaded || call != null) return@LaunchedEffect
        val result = snackbar.showSnackbar(
            restartText,
            actionLabel = restartAction,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed &&
            com.solutions5060.aria.updates.UpdatePolicy.canRestartNow(callActive = CallManager.state.value != null)
        ) {
            com.solutions5060.aria.updates.StoreUpdates.completeUpdate()
        }
    }

    // Re-initialize the engine on cold start if we have saved credentials
    LaunchedEffect(Unit) {
        // Fixture mode never starts the engine.
        if (fixture != null) return@LaunchedEffect
        // Builds the engine if needed; later returns to the foreground are
        // handled process-wide (AriaApplication).
        GatewayConnection.onForeground(context)
    }

    // Ask once per launch for whatever stops incoming calls from alerting.
    var alertProblemDismissed by rememberSaveable { mutableStateOf(false) }
    var alertProblem by remember { mutableStateOf<CallAlertSetup.Problem?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        // Re-checked on every resume, so returning from settings clears it.
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && fixture == null) {
                alertProblem = CallAlertSetup.problems(context).firstOrNull()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Notifications: asked once after sign-in, with the reason first, because
    // without them an incoming call cannot ring outside the app.
    var showNotificationRationale by remember {
        mutableStateOf(fixture == null && Permissions.needsNotificationPrompt(context))
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        alertProblem = CallAlertSetup.problems(context).firstOrNull()
    }
    if (showNotificationRationale && call == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.perm_notifications_title)) },
            text = {
                Text(
                    stringResource(R.string.perm_notifications_body),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNotificationRationale = false
                    alertProblemDismissed = true
                    Permissions.markNotificationPromptShown(context)
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text(stringResource(R.string.perm_continue)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showNotificationRationale = false
                    Permissions.markNotificationPromptShown(context)
                }) { Text(stringResource(R.string.perm_not_now)) }
            },
        )
    }

    val problem = alertProblem
    if (problem != null && !alertProblemDismissed && !showNotificationRationale && call == null) {
        AlertDialog(
            onDismissRequest = { alertProblemDismissed = true },
            title = { Text(stringResource(R.string.alert_title)) },
            text = {
                Text(
                    when (problem) {
                        CallAlertSetup.Problem.NOTIFICATIONS_OFF ->
                            stringResource(R.string.alert_notifications_off)
                        CallAlertSetup.Problem.BACKGROUND_RESTRICTED ->
                            stringResource(R.string.alert_background_restricted)
                        CallAlertSetup.Problem.FULL_SCREEN_DENIED ->
                            stringResource(R.string.alert_full_screen_denied)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    alertProblemDismissed = true
                    try {
                        context.startActivity(CallAlertSetup.settingsIntent(context, problem))
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not open settings: ${e.message}")
                    }
                }) { Text(stringResource(R.string.alert_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { alertProblemDismissed = true }) { Text(stringResource(R.string.perm_not_now)) }
            },
        )
    }

    // Calls go through Telecom; CallManager reports any setup failure. The
    // microphone is requested before the first call, with the reason first.
    data class DialRequest(val number: String, val video: Boolean, val line: String?)
    var micRationaleFor by remember { mutableStateOf<DialRequest?>(null) }
    var pendingCall by remember { mutableStateOf<DialRequest?>(null) }
    val micDenied = stringResource(R.string.mic_denied)
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val request = pendingCall
        pendingCall = null
        callError = when {
            !granted -> micDenied
            request != null -> CallManager.placeCall(context, request.number, request.video, request.line)
            else -> null
        }
    }
    fun placeCall(number: String, video: Boolean = false, line: String? = PhoneLines.accounts.value.outboundId) {
        // Fixture mode never places a call; the emergency hand-off to the
        // native dialer is not a call and still runs, so it can be tested.
        if (fixture != null && !EmergencyRouting.isEmergency(number)) return
        // Emergency numbers go to the native dialer, so no microphone prompt.
        if (Permissions.hasMicrophone(context) || EmergencyRouting.isEmergency(number)) {
            callError = CallManager.placeCall(context, number, video, line)
        } else {
            micRationaleFor = DialRequest(number, video, line)
        }
    }
    micRationaleFor?.let { request ->
        AlertDialog(
            onDismissRequest = { micRationaleFor = null },
            title = { Text(stringResource(R.string.mic_title)) },
            text = { Text(stringResource(R.string.mic_body)) },
            confirmButton = {
                TextButton(onClick = {
                    micRationaleFor = null
                    pendingCall = request
                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(stringResource(R.string.perm_continue)) }
            },
            dismissButton = { TextButton(onClick = { micRationaleFor = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    // tel:/sip: from another app: prefill the dialer and ask before calling.
    val pendingLink by DeepLinks.pending.collectAsState()
    var prefill by remember { mutableStateOf<String?>(null) }
    (pendingLink as? DeepLink.Dial)?.let { link ->
        LaunchedEffect(link) {
            prefill = link.target
            navController.navigate("dialer") { launchSingleTop = true }
        }
        if (call == null) {
            AlertDialog(
                onDismissRequest = { DeepLinks.consume(link) },
                title = { Text(stringResource(R.string.dial_link_title, link.target.removePrefix("sip:"))) },
                text = { Text(stringResource(R.string.dial_link_body)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            DeepLinks.consume(link)
                            placeCall(link.target)
                        },
                        modifier = Modifier.testTag(DIAL_LINK_CONFIRM_TAG),
                    ) { Text(stringResource(R.string.action_call)) }
                },
                dismissButton = {
                    TextButton(onClick = { DeepLinks.consume(link) }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
    }

    val wide = com.solutions5060.aria.ui.adaptive.isWideWindow()
    val twoPane = com.solutions5060.aria.ui.adaptive.isTwoPaneWindow()
    val activeCall = call
    if (activeCall != null) {
        ManagedCallScreen(activeCall)
    } else if (com.solutions5060.aria.updates.UpdatePolicy.showRequiredScreen(installedVersionCode, updates, callActive = false)) {
        // Below the published minimum. The engine keeps running underneath, so a
        // call still rings and the call screen above replaces this one.
        com.solutions5060.aria.ui.updates.UpdateRequiredScreen(updates, onUpdate = { startStoreUpdate(true) })
    } else {
        AriaShell(
            currentRoute = currentRoute,
            showVoicemail = showVoicemail,
            showMessages = showMessages,
            voicemailUnread = fixture?.voicemail?.count { !it.read } ?: voicemailUnread,
            messagesUnread = fixture?.messages?.unread?.size ?: messagesUnread,
            showNavigation = wide || currentRoute?.startsWith("messages/thread/") != true,
            onSelectTab = { tab ->
                navController.navigate(tab.route) {
                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
        ) { innerPadding ->
            androidx.compose.foundation.layout.Column(Modifier.padding(innerPadding)) {
            // The banners sit above the tab content, which has no top inset of its own; when any shows, they
            // clear the status bar and the screens below skip that inset (so a top bar does not pad twice).
            val moveShown by com.solutions5060.aria.move.CallMoveCoordinator.banner.collectAsState()
            val holdAvailable by com.solutions5060.aria.hold.HoldForMeCoordinator.available.collectAsState()
            val holdWaits by com.solutions5060.aria.hold.HoldForMeCoordinator.waits.collectAsState()
            val holdNotice by com.solutions5060.aria.hold.HoldForMeCoordinator.notice.collectAsState()
            // "Use Aria on your watch?" sits at the top of the home (keypad) screen only.
            val watchCard = if (fixture == null && currentRoute == "dialer") {
                com.solutions5060.aria.ui.settings.rememberWatchSetupCard().value
            } else {
                null
            }
            val updateBanner = com.solutions5060.aria.updates.UpdatePolicy.showBanner(installedVersionCode, updates)
            val bannersShown = updateBanner || moveShown.isNotEmpty() ||
                (holdAvailable && holdWaits.values.any { it.isOpen }) || holdNotice != null || watchCard != null
            androidx.compose.foundation.layout.Column(
                if (bannersShown) Modifier.statusBarsPadding() else Modifier,
            ) {
                com.solutions5060.aria.ui.move.CallMoveBanner()
                com.solutions5060.aria.ui.hold.HoldWaitCards()
                com.solutions5060.aria.ui.hold.HoldNoticeBanner(onCallAgain = { placeCall(it, line = null) })
                watchCard?.let { com.solutions5060.aria.ui.settings.WatchSetupCardBanner(it) }
                if (updateBanner) {
                    com.solutions5060.aria.ui.updates.UpdateBanner(
                        onUpdate = { startStoreUpdate(false) },
                        onDismiss = com.solutions5060.aria.updates.StoreUpdates::dismissBanner,
                    )
                }
            }
            val moveSnackbar = com.solutions5060.aria.ui.components.LocalSnackbarHostState.current
            val moveTexts = com.solutions5060.aria.move.MoveMessage.entries.associateWith { stringResource(moveMessageRes(it)) }
            val moveWithDetail = stringResource(R.string.move_err_with_detail, "%1\$s", "%2\$s")
            val currentMoveTexts by androidx.compose.runtime.rememberUpdatedState(moveTexts to moveWithDetail)
            LaunchedEffect(Unit) {
                com.solutions5060.aria.move.CallMoveCoordinator.notices.collect { notice ->
                    val (texts, withDetail) = currentMoveTexts
                    val base = texts.getValue(notice.message)
                    val text = notice.detail?.let { withDetail.replace("%1\$s", base).replace("%2\$s", it) } ?: base
                    moveSnackbar.showSnackbar(text)
                }
            }
            // Recordings, transcripts, voicemail and message threads sit behind the app lock when it is on.
            com.solutions5060.aria.ui.security.AppLockGate(
                route = currentRoute,
                modifier = Modifier.weight(1f).then(
                    if (bannersShown) Modifier.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.Companion.statusBars) else Modifier,
                ),
            ) {
            NavHost(
                navController = navController,
                startDestination = fixture?.startTab ?: "dialer",
                modifier = Modifier.fillMaxSize(),
            ) {
                composable("dialer") {
                    DialerScreen(
                        onCall = { number -> placeCall(number) },
                        onVideoCall = { number -> placeCall(number, video = true) },
                        displayName = fixture?.account?.displayName ?: prefs.getString(KEY_SIP_DISPLAY_NAME, "") ?: "",
                        extensionNumber = fixture?.account?.extension ?: prefs.getString(KEY_SIP_USERNAME, "") ?: "",
                        domain = fixture?.account?.domain ?: prefs.getString(KEY_SIP_DOMAIN, "") ?: "",
                        connection = connection,
                        onOpenDiagnostics = { navController.navigate("diagnostics") },
                        dnd = selfService.doNotDisturb == true,
                        forwarding = selfService.forwardingOn,
                        prefill = prefill,
                        callError = callError ?: callSetupError,
                        onDismissError = {
                            callError = null
                            CallManager.clearError()
                        },
                    )
                }
                composable("contacts") {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val contactsSnackbar = com.solutions5060.aria.ui.components.LocalSnackbarHostState.current
                    val noTexting = stringResource(R.string.company_no_texting)
                    ContactsScreen(
                        onCall = { number -> placeCall(number) },
                        // A colleague's company number: a text conversation from the seat's first texting number.
                        onMessage = if (fixture == null && showMessages) {
                            { number ->
                                scope.launch {
                                    val inbox = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching {
                                            com.solutions5060.aria.messaging.MessagingRepository.from(context).inboxes().firstOrNull { it.enabled }
                                        }.getOrNull()
                                    }
                                    if (inbox == null) {
                                        contactsSnackbar.showSnackbar(noTexting)
                                    } else {
                                        navController.navigate("messages/thread/${inbox.didId}/${android.net.Uri.encode(number)}")
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
                composable("history") {
                    HistoryScreen(onCall = { target, line -> placeCall(target, line = line) })
                }
                composable("voicemail") {
                    VoicemailScreen(onCall = { number -> placeCall(number) }, onAccess = { placeCall(it, line = null) })
                }
                composable("messages") {
                    MessagesScreen(
                        onOpenThread = { did, number ->
                            navController.navigate("messages/thread/$did/${android.net.Uri.encode(number)}")
                        },
                        onCall = { placeCall(it) },
                    )
                }
                composable(
                    "messages/thread/{did}/{number}",
                    arguments = listOf(
                        androidx.navigation.navArgument("did") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("number") { type = androidx.navigation.NavType.StringType },
                    ),
                ) { entry ->
                    val did = entry.arguments?.getString("did").orEmpty()
                    val number = entry.arguments?.getString("number").orEmpty()
                    if (twoPane) {
                        // Windows with room for both panes show the thread beside the list.
                        MessagesScreen(
                            onOpenThread = { _, _ -> },
                            onCall = { placeCall(it) },
                            initialThread = did to number,
                        )
                    } else ThreadScreen(
                        didId = did,
                        number = number,
                        onBack = { navController.popBackStack() },
                        onCall = { placeCall(it) },
                    )
                }
                composable("settings") {
                    SettingsScreen(
                        onSignOut = onSignOut,
                        onOpenForwarding = { navController.navigate("forwarding") },
                        onOpenCallHandoff = { navController.navigate("call-handoff") },
                        onOpenRecordings = { navController.navigate("recordings") },
                        onOpenTranscription = { navController.navigate("transcription") },
                        onOpenTranscripts = { navController.navigate("transcripts") },
                        onOpenCodecs = { navController.navigate("codecs") },
                        onOpenDiagnostics = { navController.navigate("diagnostics") },
                    )
                }
                composable("recordings") {
                    com.solutions5060.aria.ui.recordings.RecordingsScreen(onBack = { navController.popBackStack() })
                }
                composable("diagnostics") {
                    com.solutions5060.aria.ui.connection.DiagnosticsScreen(onBack = { navController.popBackStack() })
                }
                composable("codecs") {
                    com.solutions5060.aria.ui.settings.CodecsScreen(onBack = { navController.popBackStack() })
                }
                composable("call-handoff") {
                    com.solutions5060.aria.ui.settings.CallHandoffScreen(onBack = { navController.popBackStack() })
                }
                composable("forwarding") {
                    ForwardingScreen(onBack = { navController.popBackStack() })
                }
                composable("transcription") {
                    TranscriptionScreen(onBack = { navController.popBackStack() })
                }
                composable("transcripts") {
                    TranscriptsScreen(onBack = { navController.popBackStack() })
                }
            }
            }
            // Fixture mode (debug only): the messages-thread scene opens its conversation once.
            var fixtureThreadOpened by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                val (did, number) = fixture?.openThread ?: return@LaunchedEffect
                if (!fixtureThreadOpened) {
                    fixtureThreadOpened = true
                    navController.navigate("messages/thread/$did/${android.net.Uri.encode(number)}")
                }
            }
            }
        }
    }
}

private fun moveMessageRes(m: com.solutions5060.aria.move.MoveMessage): Int = when (m) {
    com.solutions5060.aria.move.MoveMessage.NOT_FOUND -> R.string.move_err_not_found
    com.solutions5060.aria.move.MoveMessage.NOT_MOVABLE -> R.string.move_err_not_movable
    com.solutions5060.aria.move.MoveMessage.DEVICE_UNAVAILABLE -> R.string.move_err_device_unavailable
    com.solutions5060.aria.move.MoveMessage.FAILED -> R.string.move_err_failed
    com.solutions5060.aria.move.MoveMessage.BUSY -> R.string.move_err_busy
}
