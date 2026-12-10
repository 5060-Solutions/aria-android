package com.solutions5060.aria.ui.security

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.solutions5060.aria.R
import com.solutions5060.aria.call.RequireEncryption
import com.solutions5060.aria.security.AppLock
import com.solutions5060.aria.security.AppLockAvailability
import com.solutions5060.aria.ui.components.AriaSwitchRow
import com.solutions5060.aria.ui.components.ConnectedToggleGroup
import com.solutions5060.aria.ui.components.EmptyState
import com.solutions5060.aria.ui.components.RowIcon
import com.solutions5060.aria.ui.components.SectionCard
import com.solutions5060.aria.ui.components.ToggleOption
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing
import kotlinx.coroutines.launch

object SecurityTags {
    const val APP_LOCK = "settings_app_lock"
    const val REQUIRE_ENCRYPTION = "settings_require_encryption"
    const val COVER = "app_lock_cover"
    const val UNLOCK = "app_lock_unlock"
}

/**
 * What stands in for a screen the app lock covers. The tab bar around it
 * stays usable, and a call never goes through here: it replaces the whole
 * shell with the call screen. The OS prompt opens by itself once each time
 * the cover appears; "Unlock" asks again after a cancel.
 */
@Composable
fun AppLockCover(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lock = remember { AppLock.get(context) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { lock.unlock() }
    // Blank recents thumbnail while locked.
    com.solutions5060.aria.ui.SecureWindow()
    Surface(modifier = modifier.fillMaxSize().testTag(SecurityTags.COVER), color = MaterialTheme.colorScheme.background) {
        EmptyState(
            icon = AriaIcons.Secure,
            title = stringResource(R.string.app_lock_cover_title),
            body = stringResource(R.string.app_lock_cover_body),
            actionLabel = stringResource(R.string.app_lock_cover_button),
            onAction = { scope.launch { lock.unlock() } },
            modifier = Modifier.testTag(SecurityTags.UNLOCK),
        )
    }
}

/**
 * Shows [AppLockCover] instead of [content] while the lock covers [route].
 * [content] is not composed at all then, so a protected screen is not drawn
 * under the cover, not read by TalkBack, and loads nothing until unlock.
 */
@Composable
fun AppLockGate(route: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val lock = AppLock.get(LocalContext.current)
    val locked by lock.locked.collectAsState()
    AppLockGateContent(covered = locked && lock.covers(route), modifier = modifier, content = content)
}

/** The gate's switch, apart from the lock state so it can be tested on its own. */
@Composable
internal fun AppLockGateContent(covered: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier) {
        if (covered) AppLockCover() else content()
    }
}

/** Settings > Security: the app lock (off by default) and, while it is on, how soon it locks. */
@Composable
fun AppLockRow() {
    val context = LocalContext.current
    val lock = remember { AppLock.get(context) }
    val scope = rememberCoroutineScope()
    var lockOn by remember { mutableStateOf(lock.isEnabled) }
    var timeout by remember { mutableIntStateOf(lock.timeoutSeconds) }
    val available = lock.availability() == AppLockAvailability.AVAILABLE

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.rowGap)) {
        AriaSwitchRow(
            headline = stringResource(R.string.app_lock_title),
            supporting = stringResource(if (available || lockOn) R.string.app_lock_desc else R.string.app_lock_unavailable),
            checked = lockOn,
            enabled = available || lockOn,
            onCheckedChange = { on ->
                scope.launch {
                    val ok = if (on) lock.enable() else lock.disable()
                    if (ok) lockOn = on
                }
            },
            leading = { RowIcon(AriaIcons.Secure) },
            modifier = Modifier.testTag(SecurityTags.APP_LOCK),
        )
        if (lockOn) {
            SectionCard {
                Text(
                    stringResource(R.string.app_lock_timeout_title),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = Spacing.sm),
                )
                val choices = AppLock.TIMEOUT_CHOICES
                ConnectedToggleGroup(
                    options = listOf(
                        ToggleOption(stringResource(R.string.app_lock_timeout_now)),
                        ToggleOption(stringResource(R.string.app_lock_timeout_1)),
                        ToggleOption(stringResource(R.string.app_lock_timeout_5)),
                    ),
                    selectedIndex = choices.indexOf(timeout).coerceAtLeast(0),
                    onSelect = {
                        timeout = choices[it]
                        lock.setTimeoutSeconds(choices[it])
                    },
                    fill = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Settings > Security: "Require encryption" (off by default; desktop's
 * default is best-effort encryption too).
 */
@Composable
fun RequireEncryptionRow() {
    val context = LocalContext.current
    var requireEncryption by remember { mutableStateOf(RequireEncryption.isEnabled(context)) }
    AriaSwitchRow(
        headline = stringResource(R.string.require_encryption_title),
        supporting = stringResource(R.string.require_encryption_desc),
        checked = requireEncryption,
        onCheckedChange = {
            requireEncryption = it
            RequireEncryption.setEnabled(context, it)
        },
        leading = { RowIcon(AriaIcons.Secure) },
        modifier = Modifier.testTag(SecurityTags.REQUIRE_ENCRYPTION),
    )
}
