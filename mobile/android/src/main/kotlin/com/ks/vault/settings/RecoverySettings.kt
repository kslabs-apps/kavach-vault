package com.ks.vault.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ks.utility.applock.PhoneLock
import com.ks.utility.applock.RecoveryNotice
import com.ks.utility.applock.rememberPhoneLock
import com.ks.vault.R
import com.ks.vault.auth.SecretEntry
import com.ks.vault.auth.VaultSession
import com.ks.vault.auth.VaultSession.TryResult
import com.ks.vault.auth.rememberLockNotice
import com.ks.vault.crypto.SecretKind
import com.ks.vault.ui.Navigator
import com.ks.vault.ui.Route
import kotlinx.coroutines.launch

/** The switch "Reset with the phone's lock" with what it means, or why this phone cannot do it. */
@Composable
fun RecoverySwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val phone = rememberPhoneLock()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.recovery_setting), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(
                    when (phone) {
                        PhoneLock.READY -> R.string.recovery_hint
                        PhoneLock.NONE -> R.string.recovery_no_phone_lock
                        PhoneLock.NOT_SUPPORTED -> R.string.recovery_old_android
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(
            checked = on && phone == PhoneLock.READY,
            enabled = phone == PhoneLock.READY,
            onCheckedChange = onChange,
            modifier = Modifier.testTag("recoverySwitch"),
        )
    }
}

/** The Settings row; a change asks for the vault's own lock first. */
@Composable
fun RecoverySetting(session: VaultSession, nav: Navigator) {
    val state by session.recovery.state.collectAsStateWithLifecycle()
    RecoverySwitch(state.on) { nav.go(Route.ChangeRecovery(it)) }
}

/** The current secret, then the recovery goes on or off. */
@Composable
fun ChangeRecoveryScreen(session: VaultSession, nav: Navigator, kind: SecretKind, on: Boolean) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val notice = rememberLockNotice(session)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
            Text(stringResource(if (on) R.string.recovery_turn_on else R.string.recovery_turn_off), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.change_current), style = MaterialTheme.typography.bodyMedium)
            val message = if (failed) stringResource(R.string.recovery_failed) else notice.text()
            if (message != null) Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("lockMessage"))
            Spacer(Modifier.height(16.dp))
            SecretEntry(
                kind = kind,
                buttonText = stringResource(R.string.common_done),
                enabled = !busy && notice.canTry,
                onSubmit = { secret ->
                    busy = true
                    scope.launch {
                        val result = session.changeRecovery(secret, on)
                        if (result == TryResult.RIGHT) {
                            session.recovery.noticeSeen()
                            nav.back()
                            return@launch
                        }
                        failed = result == TryResult.FAILED
                        notice.tried(wrong = result == TryResult.WRONG)
                        busy = false
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { nav.back() }) { Text(stringResource(R.string.common_cancel)) }
        }
    }
}

/** One line above the list: the recovery was prepared by itself, or the phone's lock is gone. It stays until it is answered. */
@Composable
fun RecoveryNoticeCard(session: VaultSession, nav: Navigator) {
    val state by session.recovery.state.collectAsStateWithLifecycle()
    val notice = state.notice ?: return
    val scope = rememberCoroutineScope()
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("recoveryNotice")) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                stringResource(if (notice == RecoveryNotice.PREPARED) R.string.recovery_prepared else R.string.recovery_removed),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(end = 8.dp),
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (notice == RecoveryNotice.PREPARED) {
                    TextButton(onClick = { nav.go(Route.ChangeRecovery(false)) }) { Text(stringResource(R.string.recovery_switch_off)) }
                }
                TextButton(onClick = { scope.launch { session.recovery.noticeSeen() } }, modifier = Modifier.testTag("recoveryNoticeOk")) {
                    Text(stringResource(R.string.common_ok))
                }
            }
        }
    }
}
