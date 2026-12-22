package com.solutions5060.aria.ui.call

import androidx.compose.foundation.clickable
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.R
import com.solutions5060.aria.call.AudioRouteOption
import com.solutions5060.aria.call.AudioRouteType
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.video.VideoOptions
import com.solutions5060.aria.video.CallVideoTile
import com.solutions5060.aria.call.CallStateMapping
import com.solutions5060.aria.call.CallUiState
import com.solutions5060.aria.call.CallWaiting
import com.solutions5060.aria.call.EndedLine
import com.solutions5060.aria.call.ProximityScreenOff
import com.solutions5060.aria.call.ProximityScreenOffEffect
import com.solutions5060.aria.call.Conference
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.ui.SecureWindow
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.hold.HoldReturn
import com.solutions5060.aria.hold.stillOnHoldDeadline
import com.solutions5060.aria.hold.stillOnHoldVisible
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaSnackbarHost
import com.solutions5060.aria.ui.components.LocalSnackbarHostState
import com.solutions5060.aria.ui.components.Avatar
import com.solutions5060.aria.ui.components.CallActionButton
import com.solutions5060.aria.ui.components.CallActionKind
import com.solutions5060.aria.ui.components.CallControlButton
import com.solutions5060.aria.ui.components.CappedFontScale
import com.solutions5060.aria.ui.components.isAccessibilityFontScale
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.AriaShapes
import com.solutions5060.aria.ui.theme.AriaType
import com.solutions5060.aria.ui.theme.LocalAriaColors
import com.solutions5060.aria.ui.theme.LocalReducedMotion
import com.solutions5060.aria.ui.theme.Sizes
import com.solutions5060.aria.ui.theme.Spacing
import com.solutions5060.aria.call.CallEncryption
import com.solutions5060.aria.call.CallerBadge
import com.solutions5060.aria.call.CallerBadges
import com.solutions5060.aria.call.CallerVerificationSetting
import com.solutions5060.aria.call.UnencryptedCallNotices
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the call screen can ask for. Every action names the call shown when it was tapped. */
data class CallActions(
    val onAnswer: () -> Unit = {},
    val onAnswerVideo: () -> Unit = {},
    val onDecline: () -> Unit = {},
    val onEndAndAnswer: () -> Unit = {},
    val onHangup: () -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onToggleHold: () -> Unit = {},
    val onDtmf: (String) -> Unit = {},
    val onSelectAudioRoute: (AudioRouteOption) -> Unit = {},
    val onTransfer: (String) -> Unit = {},
    val onConsult: (String) -> Unit = {},
    val onCompleteTransfer: () -> Unit = {},
    val onDismissTransferError: () -> Unit = {},
    /** Returns why the call could not be placed, or null. */
    val onAddCall: (String) -> String? = { null },
    val onSwapTo: (String) -> Unit = {},
    val onHangupOther: (String) -> Unit = {},
    /** Returns why not, or null. */
    val onMerge: () -> String? = { null },
    /** Returns why not, or null. */
    val onSplit: () -> String? = { null },
    /** Starts recording; [consentGiven] when the notice was just confirmed. Returns why not, or null. */
    val onStartRecording: (consentGiven: Boolean) -> String? = { null },
    val onStopRecording: () -> Unit = {},
    val recordingConsentNeeded: () -> Boolean = { false },
    /** The user's other online devices this call can move to. */
    val loadMoveTargets: suspend () -> List<com.solutions5060.aria.move.MoveDevice> = { emptyList() },
    val onMoveTo: (com.solutions5060.aria.move.MoveDevice) -> Unit = {},
    /** "Move to watch": the paired watch takes the call to itself. */
    val onMoveToWatch: () -> Unit = {},
    /** Hold for me's settings, for its greeting sheet. */
    val loadHoldSettings: suspend () -> com.solutions5060.aria.hold.HoldSettings = { com.solutions5060.aria.hold.HoldSettings.Fallback },
    /** Start Hold for me on this call with the greeting the user picked, or null for the account's default. */
    val onHoldForMe: (com.solutions5060.aria.hold.HoldGreeting?) -> Unit = {},
    /** The default greeting last mirrored on this phone, for the sheet's first selection. */
    val holdGreetingMirror: () -> com.solutions5060.aria.hold.HoldGreeting? = { null },
    /** "Still on hold" on a hold-return call: tell the PBX, then (while ringing) reject the ring. */
    val onStillOnHold: () -> Unit = {},
)

/** What else is going on around the call on screen. */
data class CallContext(
    val otherCalls: List<CallUiState> = emptyList(),
    val canAddCall: Boolean = false,
    val canConsult: Boolean = false,
    val canMerge: Boolean = false,
    val canSplit: Boolean = false,
    val canSwap: Boolean = true,
    val transferPair: CallWaiting.TransferPair? = null,
    /** The core's live `call_stats` for this call, re-read about once a second; null before media. */
    val stats: uniffi.aria_mobile.CallStats? = null,
    /** Mic gaps the last few seconds added ([MicGapWindow]); null until there is a window to judge. */
    val recentMicGaps: ULong? = null,
    /** The phone's thermal status and Battery Saver, read with [stats]; hints only, never the rating. */
    val device: DeviceConditions = DeviceConditions.UNKNOWN,
    /** The network the phone is on, for the stats sheet. */
    val network: com.solutions5060.aria.service.NetworkSnapshot? = null,
    /** Errors to show once each (call setup, merge/record failures). */
    val errors: List<String> = emptyList(),
    /** Hold for me is on for this account and this call can use it (an outgoing, connected call, not in a conference). */
    val holdForMeAvailable: Boolean = false,
    /** What the assistant heard, for a hold-return call; empty until there is a transcript. */
    val holdTranscript: List<com.solutions5060.aria.hold.TranscriptLine> = emptyList(),
    /** Why a hold return rings (`human`, `rejoin`, `max_wait`), once its wait is known; else null. */
    val holdRingReason: String? = null,
    /** The wait's maximum, for the final ring's "Still waiting after N hours"; null while unknown. */
    val holdMaxWaitSecs: Int? = null,
    /** The device this phone's call is being moved to, while the move is under way; else null. */
    val movingTo: String? = null,
    /** The paired watch's name while it is connected and has Aria: "Move to watch" shows; else null. */
    val watchName: String? = null,
)

/**
 * DESIGN.md §5 call screen: SRTP lock at the top, avatar · name · number ·
 * timer in the middle, the other call (or conference) as a tonal card, the
 * 3×2 control grid with Record and Merge/Split in overflow, and Hang-up.
 * Incoming calls get Decline/Answer (plus Hold & Answer / End & Answer when
 * a call is already up).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CallScreen(
    call: CallUiState,
    actions: CallActions,
    context: CallContext = CallContext(),
    onDismissError: (String) -> Unit = {},
) {
    // Shown over the lock screen for incoming calls: keep it out of screenshots.
    SecureWindow()

    var showTransfer by rememberSaveable { mutableStateOf(false) }
    var showAddCall by rememberSaveable { mutableStateOf(false) }
    var addCallError by remember { mutableStateOf<String?>(null) }
    var consultRequested by remember { mutableStateOf(false) }
    // Per call: a later call starts with the grid and no digits.
    var showKeypad by rememberSaveable(call.key) { mutableStateOf(Fixtures.current?.openSheet == "keypad") }
    var sentDigits by rememberSaveable(call.key) { mutableStateOf("") }
    var showAudio by rememberSaveable { mutableStateOf(false) }
    var showMove by rememberSaveable { mutableStateOf(Fixtures.current?.openSheet == "move") }
    // Keyed on the call: when another call takes the screen, its stats sheet starts closed.
    var showStats by rememberSaveable(call.key) { mutableStateOf(Fixtures.current?.openSheet == "stats") }
    var showHold by rememberSaveable { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showRecordingNotice by remember { mutableStateOf(false) }
    // The app's snackbar host, so notices posted elsewhere ("Call dropped") show here too.
    val snackbar = LocalSnackbarHostState.current
    /** A result from a tap on this screen (merge refused, recording notice…), shown once. */
    var localMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(localMessage) {
        val message = localMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        localMessage = null
    }

    val phase = call.phase
    val active = phase == CallPhase.ACTIVE || phase == CallPhase.HELD
    // Near the ear on the earpiece the screen goes dark, so a cheek cannot press End or Mute.
    ProximityScreenOffEffect(ProximityScreenOff.wanted(phase == CallPhase.ACTIVE, call.audio.current?.type, keypadOpen = showKeypad) && !Fixtures.active)
    val incoming = phase == CallPhase.INCOMING
    val offerVideo = incoming && call.videoOffered && context.otherCalls.isEmpty()

    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(call.connectedAtElapsed, phase) {
        val connectedAt = call.connectedAtElapsed ?: return@LaunchedEffect
        while (phase == CallPhase.ACTIVE || phase == CallPhase.HELD) {
            elapsed = (SystemClock.elapsedRealtime() - connectedAt) / 1000
            delay(1000)
        }
    }

    // Errors and action results go to one snackbar on the call screen.
    LaunchedEffect(context.errors) {
        context.errors.firstOrNull()?.let { message ->
            snackbar.showSnackbar(message)
            onDismissError(message)
        }
    }

    // Spoken state changes (DESIGN.md §7): "Call connected", "Call on hold", "Recording started".
    val announcement = announcementFor(call, context.holdRingReason)
    // A hold return: the label stands in for the name ("They're back" only when a person is), and the status line says what to do.
    val holdLabel = if (incoming) HoldReturn.label(stringResource(R.string.ui_hold_theyre_back), call, context.holdRingReason) else null
    val holdStatus = if (holdLabel != null) {
        when (val st = HoldReturn.status(context.holdRingReason, context.holdMaxWaitSecs)) {
            is HoldReturn.Status.StillWaiting -> stringResource(R.string.ui_hold_still_waiting_hours, st.hours)
            HoldReturn.Status.TapToRejoin -> stringResource(R.string.ui_hold_tap_to_rejoin)
            HoldReturn.Status.Incoming -> null
        }
    } else {
        null
    }
    // "Still on hold" shows while ringing and for 10 s after joining; recompose when the window closes.
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(call.holdReturnId, call.joinedAtMillis, phase) {
        val deadline = stillOnHoldDeadline(call) ?: return@LaunchedEffect
        nowMillis = System.currentTimeMillis()
        delay((deadline - nowMillis).coerceAtLeast(0L))
        nowMillis = System.currentTimeMillis()
    }
    val stillOnHold = stillOnHoldVisible(call, nowMillis, context.holdRingReason)

    // An unencrypted call is called out once per call: when it connects
    // unencrypted, or the first time it drops to unencrypted later. The
    // snackbar host is a polite live region, so TalkBack reads it out.
    val encryption = CallEncryption.of(call)
    val unencryptedNotice = stringResource(R.string.ui_call_unencrypted_notice)
    val noticeScope = rememberCoroutineScope()
    val explainUnencrypted: () -> Unit = {
        noticeScope.launch {
            snackbar.showSnackbar(unencryptedNotice, withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }
    LaunchedEffect(call.key, encryption) {
        val notices = UnencryptedCallNotices.shared
        notices.retainOnly(context.otherCalls.map { it.key }.toSet() + call.key)
        if (notices.shouldNotify(call.key, encryption)) explainUnencrypted()
    }

    // Sheets
    if (showTransfer && !active) showTransfer = false
    if (consultRequested && context.otherCalls.isNotEmpty()) {
        consultRequested = false
        showTransfer = false
    }
    if (showTransfer) {
        NumberEntrySheet(
            title = stringResource(R.string.ui_call_transfer_title),
            confirmLabel = stringResource(R.string.ui_call_transfer),
            confirmIcon = AriaIcons.Transfer,
            busy = call.transferring,
            busyText = stringResource(R.string.ui_call_transferring),
            error = call.transferError,
            onConfirm = actions.onTransfer,
            onDismiss = {
                if (!call.transferring) {
                    showTransfer = false
                    consultRequested = false
                    actions.onDismissTransferError()
                }
            },
            secondaryLabel = if (context.canConsult) stringResource(R.string.ui_call_consult_first) else null,
            onSecondary = {
                consultRequested = true
                actions.onConsult(it)
            },
        )
    }
    if (showMove && !active) showMove = false
    if (showMove) {
        MoveToSheet(
            loadTargets = actions.loadMoveTargets,
            onSelect = {
                showMove = false
                actions.onMoveTo(it)
            },
            onDismiss = { showMove = false },
        )
    }
    if (showStats && !active) showStats = false
    if (showStats) {
        CallStatsSheet(
            stats = context.stats,
            recentMicGaps = context.recentMicGaps,
            device = context.device,
            network = context.network,
            durationSeconds = elapsed,
            onDismiss = { showStats = false },
        )
    }
    if (showHold && !(active && context.holdForMeAvailable)) showHold = false
    if (showHold) {
        // Opens at once on the default; the account's settings replace it when they arrive.
        var holdSettings by remember {
            mutableStateOf(com.solutions5060.aria.hold.HoldSettings.opening(actions.holdGreetingMirror()))
        }
        LaunchedEffect(Unit) {
            holdSettings = try {
                actions.loadHoldSettings()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                com.solutions5060.aria.hold.HoldSettings.Fallback
            }
        }
        HoldForMeSheet(
            settings = holdSettings,
            onStart = {
                showHold = false
                actions.onHoldForMe(it)
            },
            onDismiss = { showHold = false },
        )
    }
    if (showAddCall && !context.canAddCall) showAddCall = false
    if (showAddCall) {
        NumberEntrySheet(
            title = stringResource(R.string.ui_call_add_call),
            confirmLabel = stringResource(R.string.ui_dialer_call),
            confirmIcon = AriaIcons.Call,
            busy = false,
            busyText = null,
            error = addCallError,
            onConfirm = { number ->
                addCallError = actions.onAddCall(number)
                if (addCallError == null) showAddCall = false
            },
            onDismiss = {
                showAddCall = false
                addCallError = null
            },
        )
    }
    // The keypad replaces the control grid in place; it ends with the call being up.
    LaunchedEffect(active) { if (!active) showKeypad = false }
    if (showAudio) {
        AudioRouteSheet(
            audio = call.audio,
            onSelect = {
                actions.onSelectAudioRoute(it)
                showAudio = false
            },
            onDismiss = { showAudio = false },
        )
    }
    if (showRecordingNotice) {
        RecordingNoticeDialog(
            onConfirm = {
                showRecordingNotice = false
                actions.onStartRecording(true)?.let { localMessage = it }
            },
            onDismiss = { showRecordingNotice = false },
        )
    }

    fun startRecording() {
        if (actions.recordingConsentNeeded()) {
            showRecordingNotice = true
        } else {
            actions.onStartRecording(false)?.let { localMessage = it }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Hang up, Answer and Decline live outside the scrollable area. Reduce
        // decoration first so the controls still fit on a short phone.
        val landscape = maxWidth > maxHeight && maxWidth >= LandscapeCallWidth && active
        val short = active && maxHeight < 600.dp
        val multiple = context.otherCalls.isNotEmpty()
        val largeText = isAccessibilityFontScale()
        val compact = maxHeight < CompactCallHeight || largeText || (multiple && maxHeight < 810.dp)
        val keypadOpen = showKeypad && active
        val showVideo = !keypadOpen && context.movingTo == null &&
            VideoOptions.eligible(call, context.otherCalls.isEmpty())
        val roomForAvatar = maxHeight >= 480.dp && !short && !largeText &&
            (!multiple || maxHeight >= 960.dp)
        val showAvatar = showVideo || (roomForAvatar && !(keypadOpen && keypadHidesAvatar(maxHeight)))
        val callGap = when {
            short -> Spacing.xxs
            compact -> Spacing.xs
            else -> Spacing.xl
        }
        val identityGap = if (keypadOpen) Spacing.xxs else callGap
        val dialSize = when {
            compact -> Sizes.iconButton
            maxHeight < 920.dp -> CompactKeySize
            else -> Sizes.dialKey
        }
        AmbientBlobs(ringing = incoming || phase == CallPhase.RINGING || phase == CallPhase.CONNECTING)
        val topRow: @Composable () -> Unit = {
            // Top: SRTP lock, overflow.
            TopRow(
                call = call,
                quality = context.stats?.let { CallQuality.of(it) },
                onExplainUnencrypted = explainUnencrypted,
                onOpenStats = { showStats = true },
                showMenu = active,
                menuOpen = showMore,
                onMenu = { showMore = it },
            ) {
                MoreMenuItems(
                    call = call,
                    context = context,
                    onRecord = {
                        showMore = false
                        if (call.recording) actions.onStopRecording() else startRecording()
                    },
                    onMerge = {
                        showMore = false
                        actions.onMerge()?.let { localMessage = it }
                    },
                    onSplit = {
                        showMore = false
                        actions.onSplit()?.let { localMessage = it }
                    },
                    onAudio = {
                        showMore = false
                        showAudio = true
                    },
                    onTransfer = {
                        showMore = false
                        showTransfer = true
                    },
                    onHoldForMe = {
                        showMore = false
                        showHold = true
                    },
                )
            }
        }
        val otherCalls: @Composable () -> Unit = {
            // Other call / conference
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                context.otherCalls.forEach { other ->
                    OtherCallCard(
                        call = other,
                        foreground = call,
                        canSwap = context.canSwap,
                        canMerge = context.canMerge,
                        onSwap = { actions.onSwapTo(other.key) },
                        onMerge = { actions.onMerge()?.let { localMessage = it } },
                        onHangup = { actions.onHangupOther(other.key) },
                    )
                }
            }
        }
        val identity: @Composable (Modifier) -> Unit = { identityModifier ->
            // Middle: who and how long
            Column(
                modifier = identityModifier
                    .fillMaxWidth()
                    .semantics { isTraversalGroup = true; traversalIndex = -1f },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Spacer(Modifier.height(identityGap))
                AnimatedVisibility(showAvatar, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showVideo) {
                            CallVideoTile(requireNotNull(call.callId), actions.onHangup, call.lineId)
                        } else {
                            CallerAvatar(call, animate = incoming, compact = compact && active)
                        }
                        Spacer(Modifier.height(if (compact) Spacing.xs else Spacing.lg))
                    }
                }
                // The PBX is ringing this phone to place the user's own call: say whose call it is.
                val originateTitle = call.originateTo?.takeIf { call.phase == CallPhase.INCOMING }
                    ?.let { stringResource(R.string.originate_ringing, call.displayName.ifEmpty { it }) }
                Text(
                    if (call.inConference) {
                        stringResource(R.string.ui_call_conference)
                    } else {
                        holdLabel ?: originateTitle ?: call.displayName.ifEmpty { stringResource(R.string.ui_call_unknown) }
                    },
                    style = if (compact && active) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading(); traversalIndex = -1f },
                )
                call.lineLabel?.let { line ->
                    val label = if (call.direction == uniffi.aria_mobile.CallDirection.INBOUND) {
                        R.string.line_incoming
                    } else R.string.line_from
                    Text(
                        stringResource(label, line),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val number = remoteNumber(call)?.takeIf { it != call.displayName }
                // Keep the elapsed time alongside the number on short screens
                // with two parties, leaving room for the transfer action.
                val inlineTime = short && multiple && !largeText && phase == CallPhase.ACTIVE && number != null
                if (inlineTime) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text(
                            number,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Box(Modifier.size(Spacing.xxs).background(MaterialTheme.colorScheme.outline, CircleShape))
                        StateLine(call, elapsed, compact = true)
                    }
                } else if (number != null) {
                    Text(
                        number,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.xxs),
                    )
                }
                // What the network says about the caller ID, for those who asked to see it.
                val verificationContext = LocalContext.current
                val callerBadge = CallerVerificationSetting.badgeToShow(
                    remember { CallerVerificationSetting.isEnabled(verificationContext) },
                    call.callerVerification,
                )
                if (callerBadge != null && call.phase != CallPhase.ENDED) {
                    Text(
                        stringResource(CallerBadges.stringRes(callerBadge)),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (callerBadge == CallerBadge.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.xxs).testTag(CallScreenTags.CALLER_VERIFICATION),
                    )
                }
                if (!inlineTime) {
                    Spacer(Modifier.height(if (compact) Spacing.xxs else Spacing.sm))
                    StateLine(
                        call, elapsed,
                        holdStatus ?: if (call.returning) stringResource(R.string.call_coming_back) else null,
                        compact = keypadOpen || compact && (multiple || largeText),
                    )
                }
                HoldReturnTranscript(
                    context.holdTranscript,
                    Modifier.padding(top = Spacing.md),
                )
                call.originalStartMillis?.takeIf { call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HELD }?.let { start ->
                    Text(
                        stringResource(
                            R.string.move_started_at,
                            android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(start)),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                call.movingFrom?.takeIf { call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HELD }?.let { from ->
                    Text(
                        stringResource(R.string.move_moved_from, from),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                call.movingFrom?.takeIf { call.phase == CallPhase.INCOMING }?.let { from ->
                    Text(
                        stringResource(R.string.move_incoming_from, from),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                AnimatedVisibility(call.recording) {
                    RecordingBadge(Modifier.padding(top = Spacing.sm))
                }
                Spacer(Modifier.height(identityGap))
            }
        }
        val announce: @Composable () -> Unit = {
            // Spoken announcements only (invisible).
            Text(
                announcement,
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )

        }
        val controls: @Composable () -> Unit = {
            // Controls: the grid, or in its place the keypad
            AnimatedVisibility(
                visible = active,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (CallStateMapping.showsReconnecting(call)) ReconnectingStatus(Modifier.padding(bottom = Spacing.md))
                    context.movingTo?.let { MovingStatus(it, Modifier.padding(bottom = Spacing.md)) }
                    if (context.movingTo == null && context.watchName != null && !showKeypad && call.phase == CallPhase.ACTIVE) {
                        MoveToWatchButton(onClick = actions.onMoveToWatch, modifier = Modifier.padding(bottom = Spacing.md))
                    }
                    if (showKeypad) {
                        InCallKeypad(
                            sent = sentDigits,
                            onDigit = {
                                sentDigits += it
                                actions.onDtmf(it)
                            },
                            playTone = call.audio.current?.type != AudioRouteType.SPEAKER,
                            keySize = dialSize,
                            modifier = Modifier.testTag(KeypadTags.PANEL),
                        )
                    } else {
                        ControlGrid(
                            call = call,
                            compact = compact,
                            canAddCall = context.canAddCall,
                            moving = context.movingTo != null,
                            onMute = actions.onToggleMute,
                            onKeypad = { showKeypad = true },
                            onSpeaker = {
                                if (call.audio.options.any { it.type == AudioRouteType.BLUETOOTH || it.type == AudioRouteType.WIRED_HEADSET }) {
                                    showAudio = true
                                } else {
                                    call.audio.speakerToggleTarget()?.let(actions.onSelectAudioRoute)
                                }
                            },
                            onHold = actions.onToggleHold,
                            onAddCall = {
                                addCallError = null
                                showAddCall = true
                            },
                            onMove = { showMove = true },
                        )
                    }
                    if (!keypadOpen) context.transferPair?.let { pair ->
                        CompleteTransfer(pair, compact = compact, onComplete = actions.onCompleteTransfer)
                    }
                }
            }
        }
        val bottom: @Composable () -> Unit = {
            // Bottom actions
            if (showKeypad && active) {
                TextButton(
                    onClick = {
                        showKeypad = false
                        sentDigits = ""
                    },
                    modifier = Modifier
                        .padding(bottom = Spacing.xs)
                        .heightIn(min = Sizes.iconButton)
                        .testTag(KeypadTags.HIDE),
                ) {
                    Text(stringResource(R.string.ui_call_hide_keypad), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (stillOnHold) {
                AriaButton(
                    text = stringResource(R.string.ui_hold_still_on_hold),
                    onClick = actions.onStillOnHold,
                    style = AriaButtonStyle.Standard,
                    modifier = Modifier
                        .padding(bottom = Spacing.md)
                        .testTag(HoldTags.STILL_ON_HOLD),
                )
            }
            if (offerVideo) {
                AriaButton(
                    text = stringResource(R.string.video_answer),
                    onClick = actions.onAnswerVideo,
                    style = AriaButtonStyle.Standard,
                    modifier = Modifier.padding(bottom = Spacing.md),
                )
            }
            AnimatedContent(
                targetState = when {
                    incoming && context.otherCalls.isNotEmpty() -> BottomMode.Waiting
                    incoming -> BottomMode.Incoming
                    phase == CallPhase.ENDED -> BottomMode.Ended
                    else -> BottomMode.HangUp
                },
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "callActions",
            ) { mode ->
                BottomActions(mode, actions, offerVideo)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Spacing.screen),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!incoming) topRow()
            if (landscape) {
                // Put the fixed actions below the caller. The dial pad can
                // then use the full height on the right, even with Hide open.
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                ) {
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            if (!keypadOpen) otherCalls()
                            identity(Modifier)
                            announce()
                        }
                        bottom()
                        Spacer(Modifier.height(callGap))
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        controls()
                    }
                }
            } else {
                if (keypadOpen) {
                    // Each key must stay tappable. Give the caller the remaining
                    // space and restore the other call and transfer with Hide.
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        identity(Modifier)
                        announce()
                    }
                    controls()
                } else {
                    Column(
                        Modifier.weight(1f).fillMaxWidth()
                            .padding(bottom = if (active && !multiple && compact) Spacing.lg else callGap)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        otherCalls()
                        Column {
                            identity(Modifier)
                            announce()
                        }
                        Box { controls() }
                    }
                }
                bottom()
                Spacer(Modifier.height(callGap))
            }
        }
        AriaSnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = Sizes.callAction + Spacing.xxl),
        )
    }
}

/** Use the compact avatar, spacing and controls on short screens. */
private val CompactCallHeight = 760.dp

/** Intermediate key size between a short phone and a tall one. */
private val CompactKeySize = 64.dp

/**
 * Below this height the open in-call keypad, in one column, leaves no room for
 * the caller's avatar as well as the name, number and timer: the avatar folds
 * away while the keypad is up (it returns with Hide keypad).
 */
internal val KeypadWithAvatarHeight = 1040.dp

/** True when the open keypad replaces the avatar in a column [height] tall. */
internal fun keypadHidesAvatar(height: Dp): Boolean = height < KeypadWithAvatarHeight

/** From this width, a window wider than tall lays the call out in two columns. */
private val LandscapeCallWidth = 560.dp

private enum class BottomMode { Incoming, Waiting, HangUp, Ended }

@Composable
private fun announcementFor(call: CallUiState, holdRingReason: String?): String {
    val connected = stringResource(R.string.ui_call_announce_connected)
    val held = stringResource(R.string.ui_call_announce_held)
    val ended = stringResource(R.string.ui_call_announce_ended)
    val recording = stringResource(R.string.ui_call_announce_recording)
    val back = HoldReturn.announcement(stringResource(R.string.ui_hold_announce_back), call, holdRingReason)
    val movedLine = CallStateMapping.endedLine(call)
    val moved = when (movedLine) {
        is EndedLine.MovedTo -> stringResource(R.string.move_moved_to, movedLine.device)
        EndedLine.MovedElsewhere -> stringResource(R.string.move_moved_elsewhere)
        is EndedLine.StayedOn -> stayedText(movedLine)
        else -> null
    }
    return when {
        call.phase == CallPhase.INCOMING && back != null -> back
        call.phase == CallPhase.ENDED && moved != null -> moved
        call.recording -> recording
        call.phase == CallPhase.HELD -> held
        call.phase == CallPhase.ACTIVE -> connected
        call.phase == CallPhase.ENDED -> ended
        else -> ""
    }
}

/** The dialable part of the remote URI ("+15552014410", "1017"). */
private fun remoteNumber(call: CallUiState): String? {
    if (call.direction == uniffi.aria_mobile.CallDirection.INBOUND) {
        return com.solutions5060.aria.call.IncomingCaller(call.remoteUri, call.remoteName).formattedNumber
    }
    val user = call.remoteUri.removePrefix("sip:").removePrefix("sips:").substringBefore("@").takeIf { it.isNotBlank() }
        ?: return null
    if (user.length < 7 || user.any { !it.isDigit() && it != '+' }) return user
    return android.telephony.PhoneNumberUtils.formatNumber(user, java.util.Locale.getDefault().country) ?: user
}

/**
 * Slow colour blobs behind the call (DESIGN.md §5 Android background):
 * primary-container and brand-indigo glows drifting over the background.
 * Still when animations are off.
 */
@Composable
private fun AmbientBlobs(ringing: Boolean) {
    val aria = LocalAriaColors.current
    val reduced = LocalReducedMotion.current
    val t = if (reduced) {
        0.25f
    } else {
        val transition = rememberInfiniteTransition(label = "blobs")
        val v by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(if (ringing) 6_000 else 14_000, easing = LinearEasing), RepeatMode.Reverse),
            label = "blobT",
        )
        v
    }
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val w = size.width
                val h = size.height
                val a = Offset(w * (0.15f + 0.5f * t), h * (0.22f + 0.08f * t))
                val b = Offset(w * (0.85f - 0.45f * t), h * (0.55f - 0.1f * t))
                drawCircle(
                    Brush.radialGradient(listOf(aria.callGlowA.copy(alpha = 0.55f), Color.Transparent), a, w * 0.75f),
                    radius = w * 0.75f,
                    center = a,
                )
                drawCircle(
                    Brush.radialGradient(listOf(aria.callGlowB.copy(alpha = 0.5f), Color.Transparent), b, w * 0.7f),
                    radius = w * 0.7f,
                    center = b,
                )
            },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CallerAvatar(call: CallUiState, animate: Boolean, compact: Boolean) {
    val size = if (compact) Sizes.listRowWithAvatar else Sizes.avatarLarge
    val reduced = LocalReducedMotion.current
    val rotation = if (animate && !reduced) {
        val transition = rememberInfiniteTransition(label = "avatarSpin")
        val r by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(20_000, easing = LinearEasing)), label = "spin")
        r
    } else {
        0f
    }
    Box(contentAlignment = Alignment.Center) {
        // An Expressive cookie behind the avatar; it turns slowly while ringing.
        Box(
            Modifier
                .size(size + if (compact) Spacing.md else Spacing.xl)
                .rotate(rotation)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f), MaterialShapes.Cookie12Sided.toShape()),
        )
        val hidden = call.direction == uniffi.aria_mobile.CallDirection.INBOUND &&
            com.solutions5060.aria.call.IncomingCaller(call.remoteUri, call.remoteName).isWithheld
        Avatar(
            name = if (call.inConference || hidden) null else call.displayName,
            key = if (hidden) "" else call.remoteUri,
            size = size,
            // A colleague's directory photo, unless a personal contact named the caller.
            photo = com.solutions5060.aria.ui.components.rememberDirectoryPhoto(
                call.company?.takeIf { !call.inConference && !hidden && call.contactName.isNullOrBlank() },
                com.solutions5060.aria.directory.DirectoryRepository.MEDIUM,
            ),
        )
    }
}

@Composable
private fun StateLine(call: CallUiState, elapsed: Long, incomingOverride: String? = null, compact: Boolean = false) {
    val text = when (call.phase) {
        CallPhase.INCOMING -> incomingOverride ?: stringResource(R.string.ui_call_incoming)
        CallPhase.CONNECTING, CallPhase.RINGING, CallPhase.EARLY_MEDIA -> when {
            call.phase == CallPhase.EARLY_MEDIA && !call.pulling -> stringResource(R.string.diag_status_connecting)
            CallStateMapping.showsMovingHere(call) -> stringResource(R.string.move_moving_here)
            call.phase == CallPhase.CONNECTING -> stringResource(R.string.ui_call_calling)
            else -> stringResource(R.string.ui_call_ringing)
        }
        CallPhase.HELD -> stringResource(R.string.ui_call_on_hold)
        CallPhase.ENDED -> when (val line = CallStateMapping.endedLine(call)) {
            is EndedLine.MovedTo -> stringResource(R.string.move_moved_to, line.device)
            EndedLine.MovedElsewhere -> stringResource(R.string.move_moved_elsewhere)
            is EndedLine.StayedOn -> stayedText(line)
            EndedLine.HeldForYou -> stringResource(R.string.ui_hold_holding_for_you)
            EndedLine.Ended -> stringResource(R.string.ui_call_ended)
        }
        CallPhase.ACTIVE -> CallStateMapping.statusText(CallPhase.ACTIVE, elapsed)
    }
    val timer = call.phase == CallPhase.ACTIVE
    Text(
        text,
        style = when {
            !timer -> MaterialTheme.typography.titleMedium
            compact -> MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum")
            else -> AriaType.display.copy(fontFeatureSettings = "tnum")
        },
        color = when (call.phase) {
            CallPhase.HELD -> MaterialTheme.colorScheme.tertiary
            CallPhase.ENDED -> when {
                call.movedTo != null || call.moved || call.stayedElsewhere -> MaterialTheme.colorScheme.primary
                call.heldForYou -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.error
            }
            else -> if (timer) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

/** "REC" with a pulsing dot, in the brand accent (DESIGN.md §5). */
@Composable
private fun RecordingBadge(modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val alpha = if (reduced) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "rec")
        val a by transition.animateFloat(1f, 0.3f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "recAlpha")
        a
    }
    val label = stringResource(R.string.ui_call_recording)
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = label },
        shape = AriaShapes.chip,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(Sizes.statusDot)
                    .alpha(alpha)
                    .background(LocalAriaColors.current.brandAccent, CircleShape),
            )
            Text(stringResource(R.string.ui_call_rec), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun TopRow(
    call: CallUiState,
    quality: CallQuality?,
    onExplainUnencrypted: () -> Unit,
    onOpenStats: () -> Unit,
    showMenu: Boolean,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    menu: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.iconButton),
    ) {
        val encryption = CallEncryption.of(call)
        if (call.phase != CallPhase.INCOMING && (encryption != CallEncryption.UNKNOWN || quality != null)) {
            CallCapsule(
                encryption = encryption,
                quality = quality,
                onExplainUnencrypted = onExplainUnencrypted,
                onOpenStats = onOpenStats,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (showMenu) {
            Box(Modifier.align(Alignment.CenterEnd)) {
                IconButton(onClick = { onMenu(true) }) {
                    AriaIcon(AriaIcons.More, stringResource(R.string.ui_call_more))
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { onMenu(false) },
                    shape = AriaShapes.contentRow,
                ) { menu() }
            }
        }
    }
}

/** Test tags of the call screen's encryption capsule. */
object CallScreenTags {
    const val ENCRYPTED = "call_encrypted"
    const val CALLER_VERIFICATION = "call_caller_verification"
    const val NOT_ENCRYPTED = "call_not_encrypted"
    const val MOVING = "call_moving"

    /** "Reconnecting…" while the core recovers the call's audio. */
    const val RECONNECTING = "call_reconnecting"

    /** The capsule's quality bars, which open the stats sheet. */
    const val QUALITY = "call_quality"
    const val MOVE_TO_WATCH = "call_move_to_watch"
}

/**
 * "🔒 Encrypted | ▂▄▆ Good": security and call quality in one capsule
 * (DESIGN.md §5, parity with iOS). A call that is not encrypted gets an amber
 * capsule with an open lock instead, never the encrypted look, for as long as
 * it lasts; tapping it explains why. The quality segment is its own button:
 * it opens the live stats sheet.
 */
@Composable
private fun CallCapsule(
    encryption: CallEncryption,
    quality: CallQuality?,
    onExplainUnencrypted: () -> Unit,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val secureLabel = when (encryption) {
        CallEncryption.ENCRYPTED -> stringResource(R.string.ui_call_encrypted)
        CallEncryption.UNENCRYPTED -> stringResource(R.string.ui_call_not_encrypted)
        CallEncryption.UNKNOWN -> null
    }
    val secureDescription = when (encryption) {
        CallEncryption.ENCRYPTED -> stringResource(R.string.ui_call_encrypted)
        CallEncryption.UNENCRYPTED -> stringResource(R.string.ui_call_not_encrypted_description)
        CallEncryption.UNKNOWN -> null
    }
    val explainLabel = stringResource(R.string.ui_call_unencrypted_explain)
    // A one-line capsule: grows with the font scale only up to 1.3x.
    CappedFontScale(max = 1.3f) {
        CapsuleBody(
            encryption = encryption,
            secureLabel = secureLabel,
            description = secureDescription,
            explainLabel = explainLabel,
            onExplainUnencrypted = onExplainUnencrypted,
            modifier = modifier,
            quality = quality?.let { q -> { QualitySegment(q, onOpenStats) } },
        )
    }
}

@Composable
private fun CapsuleBody(
    encryption: CallEncryption,
    secureLabel: String?,
    description: String?,
    explainLabel: String,
    onExplainUnencrypted: () -> Unit,
    modifier: Modifier,
    quality: (@Composable () -> Unit)?,
) {
    val aria = LocalAriaColors.current
    val unencrypted = encryption == CallEncryption.UNENCRYPTED
    val textColor = if (unencrypted) aria.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant
    // The quality segment is a separate button with its own description, outside this merge.
    val semanticsModifier = modifier
        .testTag(if (unencrypted) CallScreenTags.NOT_ENCRYPTED else CallScreenTags.ENCRYPTED)
        .semantics(mergeDescendants = true) { description?.let { contentDescription = it } }
    val body: @Composable () -> Unit = {
        CompositionLocalProvider(LocalContentColor provides textColor) {
            Row(
                Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (encryption != CallEncryption.UNKNOWN && secureLabel != null) {
                    Row(
                        Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AriaIcon(
                            if (unencrypted) AriaIcons.NotSecure else AriaIcons.Secure,
                            contentDescription = null,
                            size = Sizes.iconSmall,
                            tint = if (unencrypted) aria.warning else aria.success,
                        )
                        Text(secureLabel, style = MaterialTheme.typography.labelLarge, color = textColor)
                    }
                }
                if (encryption != CallEncryption.UNKNOWN && secureLabel != null && quality != null) {
                    Box(
                        Modifier
                            .padding(vertical = Spacing.xs)
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(if (unencrypted) aria.onWarningContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant),
                    )
                }
                quality?.invoke()
            }
        }
    }
    if (unencrypted) {
        // Solid amber, not translucent: the label keeps its contrast over the
        // call screen's moving color.
        Surface(
            modifier = semanticsModifier
                .minimumInteractiveComponentSize()
                .clip(AriaShapes.chip)
                .clickable(onClickLabel = explainLabel, role = Role.Button, onClick = onExplainUnencrypted),
            shape = AriaShapes.chip,
            color = aria.warningContainer,
        ) { body() }
    } else {
        Surface(
            // Room for the quality button's 48dp touch target, as the amber capsule has.
            modifier = semanticsModifier.minimumInteractiveComponentSize(),
            shape = AriaShapes.chip,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
        ) { body() }
    }
}

/**
 * The quality bars and label ("▂▄▆ Good"), a button that opens the stats
 * sheet. [CallQuality.Unknown] (on hold, or too early to judge) shows unlit
 * bars without a label.
 */
@Composable
private fun QualitySegment(quality: CallQuality, onOpenStats: () -> Unit) {
    val label = if (quality == CallQuality.Unknown) null else stringResource(qualityLabelRes(quality))
    val description = label?.let { stringResource(R.string.ui_call_quality, it) }
        ?: stringResource(R.string.call_stats_quality_unknown_description)
    val openLabel = stringResource(R.string.call_stats_open)
    Row(
        Modifier
            .fillMaxHeight()
            .clip(AriaShapes.chip)
            .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpenStats)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .testTag(CallScreenTags.QUALITY)
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QualityBars(quality)
        if (label != null) Text(label, style = MaterialTheme.typography.labelLarge, color = LocalContentColor.current)
    }
}

/** Three rising bars, [CallQuality.bars] of them lit (success, amber or error); none for unknown. */
@Composable
private fun QualityBars(quality: CallQuality) {
    val aria = LocalAriaColors.current
    val lit = when (quality) {
        CallQuality.Good -> aria.success
        CallQuality.Fair -> aria.statusConnecting
        CallQuality.Poor -> MaterialTheme.colorScheme.error
        CallQuality.Unknown -> MaterialTheme.colorScheme.outlineVariant
    }
    val off = MaterialTheme.colorScheme.outlineVariant
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        listOf(6.dp, 10.dp, 14.dp).forEachIndexed { i, h ->
            Box(
                Modifier
                    .width(4.dp)
                    .height(h)
                    .background(if (i < quality.bars) lit else off, androidx.compose.foundation.shape.RoundedCornerShape(1.dp)),
            )
        }
    }
}

/** "Opus", "G.711 µ-law" … for an SDP codec name. */
internal fun codecDisplayName(sdp: String): String = when (sdp.lowercase()) {
    "opus" -> "Opus"
    "pcmu" -> "G.711 µ-law"
    "pcma" -> "G.711 A-law"
    "g729" -> "G.729"
    "g722" -> "G.722"
    "g722" -> "G.722"
    else -> sdp
}

@Composable
private fun MoreMenuItems(
    call: CallUiState,
    context: CallContext,
    onRecord: () -> Unit,
    onMerge: () -> Unit,
    onSplit: () -> Unit,
    onAudio: () -> Unit,
    onTransfer: () -> Unit,
    onHoldForMe: () -> Unit,
) {
    call.codec?.let { codec ->
        DropdownMenuItem(
            text = { Text(stringResource(R.string.ui_call_codec, codecDisplayName(codec))) },
            leadingIcon = { AriaIcon(AriaIcons.Codecs, null) },
            enabled = false,
            onClick = {},
        )
    }
    DropdownMenuItem(
        text = { Text(stringResource(if (call.recording) R.string.ui_call_stop_recording else R.string.ui_call_record)) },
        leadingIcon = {
            AriaIcon(
                if (call.recording) AriaIcons.StopRecord else AriaIcons.Record,
                null,
                tint = LocalAriaColors.current.brandAccent,
            )
        },
        enabled = call.phase == CallPhase.ACTIVE || call.recording,
        onClick = onRecord,
    )
    if (context.canSplit) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.ui_call_split)) },
            leadingIcon = { AriaIcon(AriaIcons.Split, null) },
            onClick = onSplit,
        )
    } else {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.ui_call_merge)) },
            leadingIcon = { AriaIcon(AriaIcons.Merge, null) },
            enabled = context.canMerge,
            onClick = onMerge,
        )
    }
    DropdownMenuItem(
        text = { Text(stringResource(R.string.ui_call_transfer)) },
        leadingIcon = { AriaIcon(AriaIcons.Transfer, null) },
        enabled = call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HELD,
        onClick = onTransfer,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.ui_call_audio_output)) },
        leadingIcon = { AriaIcon(routeIcon(call.audio.current?.type ?: AudioRouteType.EARPIECE), null) },
        onClick = onAudio,
    )
    if (context.holdForMeAvailable) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.ui_hold_title)) },
            leadingIcon = { AriaIcon(AriaIcons.Hourglass, null) },
            enabled = call.phase == CallPhase.ACTIVE,
            onClick = onHoldForMe,
            modifier = Modifier.testTag(HoldTags.OVERFLOW),
        )
    }
}

/**
 * The 3×2 control grid, the Phone app's order: Mute, Keypad, Speaker over
 * Hold, Add call, Move (Transfer is in the overflow menu). Every cell is the
 * same size; at accessibility font sizes the same six go two to a row.
 */
@Composable
private fun ControlGrid(
    call: CallUiState,
    compact: Boolean,
    canAddCall: Boolean,
    moving: Boolean,
    onMute: () -> Unit,
    onKeypad: () -> Unit,
    onSpeaker: () -> Unit,
    onHold: () -> Unit,
    onAddCall: () -> Unit,
    onMove: () -> Unit,
) {
    val columns = if (isAccessibilityFontScale()) 2 else 3
    val route = call.audio.current
    val speakerLabel = when (route?.type) {
        null, AudioRouteType.EARPIECE, AudioRouteType.SPEAKER -> stringResource(R.string.ui_call_speaker)
        else -> route.label
    }
    val speakerIcon = when (route?.type) {
        AudioRouteType.BLUETOOTH, AudioRouteType.WIRED_HEADSET, AudioRouteType.STREAMING -> routeIcon(route.type)
        else -> AriaIcons.Speaker
    }
    val connected = call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HELD
    val cells: List<@Composable () -> Unit> = listOf(
        {
            CallControlButton(
                compact = compact,
                icon = AriaIcons.Mic,
                checkedIcon = AriaIcons.MicOff,
                label = stringResource(R.string.ui_call_mute),
                checked = call.muted,
                onClick = onMute,
            )
        },
        { CallControlButton(compact = compact, icon = AriaIcons.Keypad, label = stringResource(R.string.ui_call_keypad), onClick = onKeypad) },
        {
            CallControlButton(
                compact = compact,
                icon = speakerIcon,
                label = speakerLabel,
                checked = route?.type == AudioRouteType.SPEAKER,
                onClick = onSpeaker,
            )
        },
        {
            CallControlButton(
                compact = compact,
                icon = AriaIcons.Hold,
                checkedIcon = AriaIcons.Play,
                label = stringResource(R.string.ui_call_hold),
                checked = call.onHold,
                onClick = onHold,
            )
        },
        {
            CallControlButton(
                compact = compact,
                icon = AriaIcons.AddCall,
                label = stringResource(R.string.ui_call_add_call),
                enabled = canAddCall,
                onClick = onAddCall,
            )
        },
        {
            CallControlButton(
                compact = compact,
                icon = AriaIcons.Swap,
                label = stringResource(R.string.move_button),
                enabled = connected && !moving,
                onClick = onMove,
            )
        },
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) Spacing.xs else Spacing.md),
    ) {
        (if (call.lineId == null) cells else cells.dropLast(1)).chunked(columns).forEach { row ->
            Row(
                Modifier.widthIn(max = Sizes.callControlCell * columns + Spacing.xs * (columns - 1)).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                row.forEach { cell -> Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { cell() } }
            }
        }
    }
}

/** One tap to send the call to the paired watch, above the controls while the watch is connected. */
@Composable
private fun MoveToWatchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    AriaButton(
        text = stringResource(R.string.move_to_watch),
        onClick = onClick,
        modifier = modifier.testTag(CallScreenTags.MOVE_TO_WATCH),
        icon = R.drawable.ic_watch,
    )
}

/** "Moving to <device>…" with a spinner, in place of the controls' header while a move is under way. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MovingStatus(device: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .testTag(CallScreenTags.MOVING)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularWavyProgressIndicator(modifier = Modifier.size(Sizes.icon + Spacing.xs))
        Text(
            stringResource(R.string.move_moving_to, device),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** "The call stayed on <device>: audio didn't connect here". */
@Composable
private fun stayedText(line: EndedLine.StayedOn): String =
    line.device?.let { stringResource(R.string.move_stayed_on, it) } ?: stringResource(R.string.move_stayed_elsewhere)

/** "Reconnecting…" with a spinner while the core brings the call's audio back (the core plays the beep). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReconnectingStatus(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .testTag(CallScreenTags.RECONNECTING)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularWavyProgressIndicator(
            modifier = Modifier.size(Sizes.icon + Spacing.xs),
            color = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            stringResource(R.string.ui_call_reconnecting),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

@Composable
private fun BottomActions(mode: BottomMode, actions: CallActions, offerVideo: Boolean) {
    when (mode) {
        BottomMode.Incoming -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CallActionButton(
                kind = CallActionKind.Decline,
                onClick = actions.onDecline,
                contentDescription = stringResource(R.string.ui_call_decline),
                label = stringResource(R.string.ui_call_decline),
            )
            CallActionButton(
                kind = CallActionKind.Answer,
                onClick = actions.onAnswer,
                contentDescription = stringResource(if (offerVideo) R.string.video_audio else R.string.ui_call_answer),
                label = stringResource(if (offerVideo) R.string.video_audio else R.string.ui_call_answer),
            )
        }
        BottomMode.Waiting -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CallActionButton(
                kind = CallActionKind.Decline,
                onClick = actions.onDecline,
                contentDescription = stringResource(R.string.ui_call_decline),
                label = stringResource(R.string.ui_call_decline),
            )
            CallActionButton(
                kind = CallActionKind.HangUp,
                icon = AriaIcons.Swap,
                onClick = actions.onEndAndAnswer,
                contentDescription = stringResource(R.string.ui_call_end_and_answer),
                label = stringResource(R.string.ui_call_end_and_answer),
            )
            CallActionButton(
                kind = CallActionKind.Answer,
                icon = AriaIcons.Hold,
                onClick = actions.onAnswer,
                contentDescription = stringResource(R.string.ui_call_hold_and_answer),
                label = stringResource(R.string.ui_call_hold_and_answer),
            )
        }
        BottomMode.HangUp -> CallActionButton(
            kind = CallActionKind.HangUp,
            onClick = actions.onHangup,
            contentDescription = stringResource(R.string.ui_call_hang_up),
        )
        BottomMode.Ended -> Spacer(Modifier.height(Sizes.callAction))
    }
}

/**
 * The call that is not on screen, as a tonal card: avatar, name and state,
 * then Swap · Merge · End (DESIGN.md §5 "other-call row").
 */
@Composable
private fun OtherCallCard(
    call: CallUiState,
    foreground: CallUiState,
    canSwap: Boolean,
    canMerge: Boolean,
    onSwap: () -> Unit,
    onMerge: () -> Unit,
    onHangup: () -> Unit,
) {
    val canResume = canSwap && CallWaiting.isConnected(call) && call.phase == CallPhase.HELD &&
        foreground.phase != CallPhase.INCOMING
    val stateText = when {
        call.inConference -> stringResource(R.string.ui_call_in_conference)
        call.phase == CallPhase.HELD -> stringResource(R.string.ui_call_on_hold)
        call.phase == CallPhase.ACTIVE -> stringResource(R.string.ui_call_active)
        else -> CallStateMapping.statusText(call.phase, 0)
    }
    val stacked = isAccessibilityFontScale()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AriaShapes.card,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
    ) {
        val who: @Composable RowScope.() -> Unit = {
            // Three 48dp actions otherwise leave only a few letters on
            // narrow phones. The held caller's name has priority.
            if (stacked || !canResume || !canMerge) Avatar(name = call.displayName, key = call.remoteUri)
            Column(
                Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(
                    call.displayName.ifEmpty { stringResource(R.string.ui_call_unknown) },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = if (stacked) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stateText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (call.phase == CallPhase.HELD) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val actions: @Composable RowScope.() -> Unit = {
            if (canResume) SmallAction(AriaIcons.Swap, stringResource(R.string.ui_call_swap), onSwap)
            if (canMerge) SmallAction(AriaIcons.Merge, stringResource(R.string.ui_call_merge), onMerge)
            val endLabel = stringResource(R.string.ui_call_end_other, call.displayName)
            FilledTonalIconButton(
                onClick = onHangup,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                modifier = Modifier.size(Sizes.iconButton),
            ) {
                AriaIcon(AriaIcons.HangUp, endLabel)
            }
        }
        if (stacked) {
            // Accessibility font sizes: the name gets the full width, actions go underneath.
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm), content = who)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.End),
                    content = actions,
                )
            }
        } else {
            Row(
                Modifier.padding(start = Spacing.sm, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                who()
                actions()
            }
        }
    }
}

@Composable
private fun SmallAction(icon: Int, label: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(Sizes.iconButton)) {
        AriaIcon(icon, label)
    }
}

/** Attended transfer: joins the transferred call and the consultation call. */
@Composable
private fun CompleteTransfer(pair: CallWaiting.TransferPair, compact: Boolean, onComplete: () -> Unit) {
    val busy = pair.transferred.transferring || pair.consult.transferring
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = if (compact) Spacing.xxs else Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) Spacing.xxs else Spacing.xs),
    ) {
        AriaButton(
            text = stringResource(R.string.ui_call_complete_transfer),
            onClick = onComplete,
            icon = AriaIcons.Transfer,
            loading = busy,
        )
        Text(
            stringResource(R.string.ui_call_complete_transfer_detail, pair.transferred.displayName, pair.consult.displayName),
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RecordingNoticeDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AriaIcon(AriaIcons.Record, null, tint = LocalAriaColors.current.brandAccent) },
        title = { Text(stringResource(R.string.ui_call_record_notice_title)) },
        text = { Text(stringResource(R.string.ui_call_record_notice_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.ui_call_record)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        shape = AriaShapes.card,
    )
}

/** [CallScreen] driven by [CallManager]: used by the app and by the lock-screen call activity. */
@Composable
fun ManagedCallScreen(call: CallUiState) {
    val context = LocalContext.current
    // An incoming call can be the first call ever: ask for the microphone
    // while it rings, so the answered call does not send silence.
    val micLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(call.key) {
        if (Fixtures.active) return@LaunchedEffect
        if (!com.solutions5060.aria.ui.permissions.Permissions.hasMicrophone(context)) {
            micLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    val calls by CallManager.calls.collectAsState()
    val callError by CallManager.error.collectAsState()
    val actionError by CallManager.actionError.collectAsState()
    val (stats, recentMicGaps, device) = rememberCallStats(call)
    val network by com.solutions5060.aria.service.NetworkStatus.state.collectAsState()
    val moving by com.solutions5060.aria.move.CallMoveCoordinator.movingTo.collectAsState()
    // Only the call that was being moved shows it: a later call does not inherit it.
    val movingTo = moving?.takeIf { call.lineId == null && it.appliesTo(call.remoteUri) }?.label
    // "Move to watch" while the paired watch is connected (kept current while the call is on screen).
    DisposableEffect(Unit) { onDispose(com.solutions5060.aria.watch.WatchPresence.listen(context)) }
    val watchName by remember { com.solutions5060.aria.watch.WatchHandoff.watchName(context) }.collectAsState(initial = null)
    val key = call.key
    // The button follows the flag and the PBX's list of calls, which arrive after the call does.
    val holdAvailable by com.solutions5060.aria.hold.HoldForMeCoordinator.available.collectAsState()
    val pbxCalls by com.solutions5060.aria.move.CallMoveCoordinator.calls.collectAsState()
    val holdForMe = remember(holdAvailable, pbxCalls, call, calls) {
        com.solutions5060.aria.hold.HoldForMeCoordinator.canHoldForMe(call, call.inConference || Conference.canSplit(calls))
    }
    // The item needs the PBX's record of this call: read the list once as the call connects rather than at the next poll.
    val connectedOutgoing = call.phase == CallPhase.ACTIVE &&
        (call.direction == uniffi.aria_mobile.CallDirection.OUTBOUND || call.holdReturnId != null)
    LaunchedEffect(call.key, connectedOutgoing, holdAvailable) {
        if (!Fixtures.active && connectedOutgoing && holdAvailable) com.solutions5060.aria.move.CallMoveCoordinator.refresh()
    }
    // A refusal: the call is untouched and the banner says why.
    val refusal by com.solutions5060.aria.hold.HoldForMeCoordinator.refusal.collectAsState()
    val refusalText = refusal?.let { stringResource(it.message) }
    val snackbar = com.solutions5060.aria.ui.components.LocalSnackbarHostState.current
    LaunchedEffect(refusalText) {
        refusalText?.let {
            // Show first: clearing changes the key and would cancel the snackbar mid-show.
            try {
                snackbar.showSnackbar(it)
            } finally {
                com.solutions5060.aria.hold.HoldForMeCoordinator.clearRefusal()
            }
        }
    }
    // A hold return's wait arrives over the socket or REST, maybe after the ring: absent until then.
    val holdWaits by com.solutions5060.aria.hold.HoldForMeCoordinator.waits.collectAsState()
    val holdTranscripts by com.solutions5060.aria.hold.HoldForMeCoordinator.transcripts.collectAsState()
    val holdWait = remember(holdWaits, call.holdReturnId) {
        call.holdReturnId?.let { com.solutions5060.aria.hold.HoldForMeCoordinator.waitForHoldReturn(it) }
    }
    val holdTranscript = remember(holdWait, holdTranscripts) {
        holdWait?.let { holdTranscripts[it.callId] }.orEmpty()
    }
    CallScreen(
        call = call,
        context = CallContext(
            otherCalls = CallWaiting.others(calls, call),
            canAddCall = CallWaiting.canAddCall(call, calls),
            canConsult = CallWaiting.canConsult(call, calls),
            canMerge = Conference.canMerge(calls),
            canSplit = Conference.canSplit(calls),
            canSwap = Conference.canSwap(calls),
            transferPair = CallWaiting.attendedTransferPair(calls),
            errors = listOfNotNull(callError, actionError),
            stats = stats,
            recentMicGaps = recentMicGaps,
            device = device,
            network = network,
            holdForMeAvailable = holdForMe && call.lineId == null,
            holdTranscript = holdTranscript,
            holdRingReason = holdWait?.ringReason,
            holdMaxWaitSecs = holdWait?.maxWaitSecs,
            movingTo = movingTo,
            watchName = watchName.takeIf { call.lineId == null },
        ),
        onDismissError = { message ->
            if (message == callError) CallManager.clearError()
            if (message == actionError) CallManager.clearActionError()
        },
        actions = CallActions(
            onAnswer = { CallManager.answerByKey(key) },
            onAnswerVideo = { CallManager.answerByKey(key, video = true) },
            onDecline = { CallManager.rejectByKey(key) },
            onEndAndAnswer = { CallManager.endOthersAndAnswer(key) },
            onHangup = { CallManager.hangup(key) },
            onToggleMute = { CallManager.setMuted(key, !call.muted) },
            onToggleHold = { CallManager.setHold(key, !call.onHold) },
            onDtmf = { CallManager.sendDtmf(key, it) },
            onSelectAudioRoute = { CallManager.selectAudioRoute(key, it) },
            onTransfer = { CallManager.transfer(key, it) },
            onConsult = { CallManager.consult(key, it) },
            onCompleteTransfer = { CallManager.transferAttended() },
            onDismissTransferError = { CallManager.clearTransferError() },
            onAddCall = { CallManager.placeCall(context, it) },
            onSwapTo = { CallManager.swapTo(it) },
            onHangupOther = { CallManager.hangup(it) },
            onMerge = { CallManager.mergeCalls() },
            onSplit = { CallManager.splitConference() },
            onStartRecording = { consent -> CallManager.startRecording(key, consentGiven = consent) },
            onStopRecording = { CallManager.stopRecording(key) },
            recordingConsentNeeded = { CallManager.recordingConsentNeeded() },
            loadMoveTargets = {
                Fixtures.current?.moveTargets ?: com.solutions5060.aria.move.CallMoveCoordinator.targets(call.remoteUri)
            },
            onMoveTo = { if (!Fixtures.active) com.solutions5060.aria.move.CallMoveCoordinator.moveTo(call.remoteUri, it) },
            onMoveToWatch = {
                val watch = watchName
                if (!Fixtures.active && watch != null) {
                    val started = call.connectedAtElapsed?.let { System.currentTimeMillis() - (SystemClock.elapsedRealtime() - it) }
                    com.solutions5060.aria.watch.WatchHandoff.moveToWatch(context, call.remoteUri, call.remoteName, started, watch)
                }
            },
            loadHoldSettings = { com.solutions5060.aria.hold.HoldForMeCoordinator.service()?.settings() ?: com.solutions5060.aria.hold.HoldSettings.Fallback },
            onHoldForMe = { com.solutions5060.aria.hold.HoldForMeCoordinator.startAsync(call, it) },
            holdGreetingMirror = { com.solutions5060.aria.hold.PrefsGreetingMirror(context).get() },
            onStillOnHold = {
                call.holdReturnId?.let { holdId ->
                    val ringing = call.phase == CallPhase.INCOMING
                    com.solutions5060.aria.AppScope.scope.launch {
                        if (ringing) {
                            // Tell the PBX first (bounded), then drop this ring whether or not it got through.
                            if (com.solutions5060.aria.hold.HoldForMeCoordinator.stillOnHoldThenProceed(holdId)) {
                                CallManager.rejectByKey(key)
                            }
                        } else {
                            com.solutions5060.aria.hold.HoldForMeCoordinator.stillOnHoldForReturn(holdId)
                        }
                    }
                }
            },
        ),
    )
}

/** One read of the stats behind the bars and the sheet. */
private data class LiveCallStats(
    val stats: uniffi.aria_mobile.CallStats? = null,
    val recentMicGaps: ULong? = null,
    val device: DeviceConditions = DeviceConditions.UNKNOWN,
)

/**
 * Reads `call_stats` about once a second while the call has media (connected
 * or held) and this screen is started, off the main thread, with the phone's
 * thermal status and Battery Saver. The quality bars and the stats sheet both
 * follow it. Reading stops when the call ends, the screen leaves, or the app
 * goes to the background.
 */
@Composable
private fun rememberCallStats(call: CallUiState): LiveCallStats {
    val fixture = Fixtures.current
    if (Fixtures.active && fixture != null) {
        if (call.phase != CallPhase.ACTIVE && call.phase != CallPhase.HELD) return LiveCallStats()
        return LiveCallStats(
            stats = com.solutions5060.aria.fixtures.FixtureData.callStats(fixture.scene, call),
            recentMicGaps = com.solutions5060.aria.fixtures.FixtureData.recentMicGaps(fixture.scene),
            device = com.solutions5060.aria.fixtures.FixtureData.deviceConditions,
        )
    }
    var live by remember(call.key) { mutableStateOf(LiveCallStats()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val power = LocalContext.current.getSystemService(android.os.PowerManager::class.java)
    val hasMedia = call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HELD
    LaunchedEffect(call.callId, hasMedia, lifecycle) {
        val id = call.callId
        if (id == null || !hasMedia) {
            live = LiveCallStats()
            return@LaunchedEffect
        }

        // A new call (or a new call id) never shows the previous one's figures.
        live = LiveCallStats()
        val gaps = MicGapWindow()
        val heavyLoad = HeavyLoadHold()
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                val (stats, device) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.solutions5060.aria.service.PhoneLines.engine(call.lineId)?.callStats(id) }.getOrNull() to
                        readDeviceConditions(power)
                }
                // A failed read keeps the last figures rather than blanking the bars and the sheet.
                if (stats != null) {
                    val now = SystemClock.elapsedRealtime()
                    // Busy stays busy for a few seconds, so the hint and the row do not flicker.
                    val held = stats.copy(heavyLoad = heavyLoad.add(now, stats.heavyLoad))
                    live = LiveCallStats(held, gaps.add(now, stats.micGaps), device)
                }
                delay(1_000)
            }
        }
    }
    return live
}

/** The phone's thermal status (API 29+) and Battery Saver; what cannot be read stays null. */
private fun readDeviceConditions(power: android.os.PowerManager?): DeviceConditions {
    if (power == null) return DeviceConditions.UNKNOWN
    val thermal = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        runCatching { power.currentThermalStatus }.getOrNull()
    } else {
        null
    }
    return DeviceConditions(thermalStatus = thermal, batterySaver = runCatching { power.isPowerSaveMode }.getOrNull())
}
