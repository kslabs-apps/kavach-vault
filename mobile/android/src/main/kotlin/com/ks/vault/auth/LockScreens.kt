package com.ks.vault.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.utility.applock.BiometricResult
import com.ks.utility.applock.PatternPad
import com.ks.utility.applock.PatternPadLabels
import com.ks.utility.applock.PhoneLock
import com.ks.utility.applock.PinPad
import com.ks.utility.applock.PinPadLabels
import com.ks.utility.applock.RecoveryResult
import com.ks.utility.applock.Secrets
import com.ks.utility.applock.askBiometric
import com.ks.utility.applock.askPhoneLock
import com.ks.utility.applock.findFragmentActivity
import com.ks.utility.applock.phoneLock
import com.ks.utility.applock.rememberPhoneLock
import com.ks.utility.applock.wipe
import com.ks.vault.R
import com.ks.vault.crypto.SecretKind
import com.ks.vault.settings.RecoverySwitch
import kotlinx.coroutines.launch

/**
 * Entry of one secret: a password field with a button, or the pattern pad. [onSubmit] gets the
 * secret's characters (the caller wipes them). The typed text is cleared after each submit.
 */
@Composable
fun SecretEntry(
    kind: SecretKind,
    buttonText: String,
    enabled: Boolean,
    onSubmit: (CharArray) -> Unit,
    minLength: Int = 0,
) {
    when (kind) {
        SecretKind.PASSWORD -> {
            var text by remember { mutableStateOf("") }
            // A new password: the minimum shows under the field from the start; a too-short try turns it
            // red with the reason, and it clears by itself once the password is long enough.
            var triedShort by remember(minLength) { mutableStateOf(false) }
            val short = minLength > 0 && text.length < minLength
            val showError = triedShort && short
            val submit = {
                if (short && text.isNotEmpty()) {
                    triedShort = true
                } else if (text.isNotEmpty()) {
                    val chars = text.toCharArray()
                    text = ""
                    triedShort = false
                    onSubmit(chars)
                }
            }
            val minHint = stringResource(R.string.lock_password_min_hint, minLength.toString())
            val tooShort = stringResource(R.string.lock_password_too_short, minLength.toString())
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.lock_password)) },
                isError = showError,
                supportingText = if (minLength > 0) {
                    { Text(if (showError) tooShort else minHint, modifier = Modifier.testTag("passwordHint")) }
                } else {
                    null
                },
                singleLine = true,
                enabled = enabled,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().testTag("password"),
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = submit, enabled = enabled && text.isNotEmpty(), modifier = Modifier.fillMaxWidth().testTag("submit")) {
                Text(buttonText)
            }
        }
        SecretKind.PIN_4, SecretKind.PIN_6 -> {
            val res = LocalResources.current
            PinPad(
                length = checkNotNull(kind.pinLength),
                onDone = onSubmit,
                labels = PinPadLabels(
                    entered = { entered, length -> res.getString(R.string.lock_digits, entered.toString(), length.toString()) },
                    delete = stringResource(R.string.lock_delete_digit),
                ),
                enabled = enabled,
            )
        }
        SecretKind.PATTERN -> {
            val res = LocalResources.current
            PatternPad(
                onDone = onSubmit,
                labels = PatternPadLabels(
                    pad = stringResource(R.string.lock_pattern_pad),
                    dot = { res.getString(R.string.lock_dot, it.toString()) },
                    dotChosen = { dot, place -> res.getString(R.string.lock_dot_chosen, dot.toString(), place.toString()) },
                    clear = stringResource(R.string.lock_pattern_clear),
                    done = stringResource(R.string.common_done),
                ),
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun LockLayout(title: String, message: String?, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(16.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            if (message != null) {
                Spacer(Modifier.height(8.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.testTag("lockMessage"))
            }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                content()
            }
        }
    }
}

/**
 * Choosing a new secret: its kind, then entering it twice. Used for the first setup and for
 * changing the secret. [onChosen] gets the secret (the caller wipes it). [intro] is shown until there is
 * something to say about the entry. [present] is the kind chosen at first, [options] stands above the entry.
 */
@Composable
fun ChooseSecret(
    title: String,
    intro: String?,
    busy: Boolean,
    onChosen: (CharArray, SecretKind) -> Unit,
    present: SecretKind = SecretKind.PIN_4,
    options: @Composable () -> Unit = {},
    extra: @Composable () -> Unit = {},
) {
    var kind by remember { mutableStateOf(present) }
    var first by remember { mutableStateOf<CharArray?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { first?.wipe() } }
    val tooShortPassword = stringResource(R.string.lock_password_too_short, Passwords.MIN_LENGTH.toString())
    val tooShortPattern = stringResource(R.string.lock_pattern_too_short, Secrets.MIN_PATTERN_DOTS.toString())
    val again = stringResource(R.string.lock_enter_again)
    val mismatch = stringResource(R.string.lock_mismatch)

    fun accept(secret: CharArray) {
        val f = first
        if (f == null) {
            first = secret
            message = again
        } else {
            val same = f.contentEquals(secret)
            f.wipe()
            first = null
            if (same) {
                message = null
                onChosen(secret, kind)
            } else {
                secret.wipe()
                message = mismatch
            }
        }
    }

    LockLayout(title, if (busy) stringResource(R.string.lock_working) else message ?: intro) {
        if (busy) {
            CircularProgressIndicator()
        } else {
        // The kind stays on screen (fixed while confirming), so the entry does not move between the two tries.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            for ((k, label) in KINDS) {
                FilterChip(
                    selected = kind == k,
                    onClick = { kind = k; message = null },
                    enabled = first == null,
                    label = { Text(stringResource(label)) },
                    modifier = Modifier.testTag("kind_${k.name}"),
                )
            }
        }
        options()
        Spacer(Modifier.height(16.dp))
        SecretEntry(
            kind = kind,
            buttonText = stringResource(if (first == null) R.string.common_next else R.string.common_done),
            enabled = true,
            minLength = if (first == null && kind == SecretKind.PASSWORD) Passwords.MIN_LENGTH else 0,
            onSubmit = { secret ->
                val longEnough = when (kind) {
                    SecretKind.PASSWORD -> Passwords.longEnough(secret)
                    SecretKind.PATTERN -> Secrets.isPattern(secret)
                    SecretKind.PIN_4, SecretKind.PIN_6 -> Secrets.isPin(secret)
                }
                if (first == null && !longEnough) {
                    secret.wipe()
                    message = if (kind == SecretKind.PASSWORD) tooShortPassword else tooShortPattern
                } else {
                    accept(secret)
                }
            },
        )
        extra()
        }
    }
}

/** The kinds in the order they are offered. */
private val KINDS = listOf(
    SecretKind.PIN_4 to R.string.lock_kind_pin_four,
    SecretKind.PIN_6 to R.string.lock_kind_pin_six,
    SecretKind.PATTERN to R.string.lock_kind_pattern,
    SecretKind.PASSWORD to R.string.lock_kind_password,
)

/** First start: choosing the secret, and whether the phone's lock may set a new one; without that, the warning that nothing can. */
@Composable
fun SetupScreen(session: VaultSession) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var recovery by rememberSaveable { mutableStateOf(true) }
    val withRecovery = recovery && rememberPhoneLock() == PhoneLock.READY
    ChooseSecret(
        title = stringResource(R.string.setup_title),
        intro = stringResource(if (failed) R.string.lock_not_saved else if (withRecovery) R.string.setup_intro else R.string.setup_intro_no_recovery),
        busy = busy,
        onChosen = { secret, kind ->
            busy = true
            scope.launch {
                failed = !session.setUp(secret, kind, withRecovery)
                busy = false
            }
        },
        options = {
            Spacer(Modifier.height(8.dp))
            RecoverySwitch(recovery) { recovery = it }
        },
    )
}

/** After "Forgot PIN?" and the phone's lock: a new lock must be set. Going back leaves the vault locked as it was. */
@Composable
fun NewLockScreen(session: VaultSession, kind: SecretKind) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    BackHandler(enabled = !busy) { session.lock() }
    ChooseSecret(
        title = stringResource(R.string.recovery_prompt),
        intro = stringResource(if (failed) R.string.lock_not_saved else R.string.recovery_new_intro),
        busy = busy,
        present = kind,
        onChosen = { secret, newKind ->
            busy = true
            scope.launch {
                failed = !session.setNewLock(secret, newKind)
                busy = false
            }
        },
        extra = {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { session.lock() }) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
fun UnlockScreen(session: VaultSession, kind: SecretKind) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val notice = rememberLockNotice(session)
    var unreadable by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }
    /** Why the phone's lock did not help. Erasing is offered only where trying again cannot help either. */
    var noHelp by remember { mutableStateOf<Int?>(null) }

    val context = LocalContext.current
    val bioTitle = stringResource(R.string.bio_prompt_title)
    val bioNegative = stringResource(
        when (kind) {
            SecretKind.PASSWORD -> R.string.bio_use_password
            SecretKind.PATTERN -> R.string.bio_use_pattern
            SecretKind.PIN_4, SecretKind.PIN_6 -> R.string.bio_use_pin
        },
    )
    var bioOffered by remember { mutableStateOf(false) }
    suspend fun promptBiometric() {
        val activity = context.findFragmentActivity() ?: return
        session.unlockWithBiometric { cipher ->
            askBiometric(activity, bioTitle, bioNegative, cipher, session.lockout).also { if (it is BiometricResult.Confirmed) busy = true }
        }
        bioOffered = session.biometricOffered()
        busy = false
    }
    // The button comes and goes with the waits.
    LaunchedEffect(notice.canTry) { bioOffered = session.biometricOffered() }
    // Offer the fingerprint or face once, as soon as the lock screen shows.
    LaunchedEffect(Unit) { if (session.biometricOffered()) promptBiometric() }

    val phoneTitle = stringResource(R.string.recovery_prompt)
    suspend fun forgot() {
        noHelp = if (session.recovery.usable()) {
            val activity = context.findFragmentActivity() ?: return
            val result = session.recover { cipher ->
                askPhoneLock(activity, phoneTitle, cipher).also { if (it is BiometricResult.Confirmed) busy = true }
            }
            busy = false
            when (result) {
                RecoveryResult.OPENED -> null
                RecoveryResult.CLOSED -> R.string.forgot_closed
                RecoveryResult.GONE -> R.string.forgot_gone
                RecoveryResult.NOT_NOW -> R.string.forgot_not_now
            }
        } else {
            when (phoneLock(context)) {
                PhoneLock.READY -> R.string.forgot_off
                PhoneLock.NONE -> R.string.forgot_no_phone_lock
                PhoneLock.NOT_SUPPORTED -> R.string.forgot_old_android
            }
        }
    }

    LockLayout(stringResource(R.string.unlock_title), if (unreadable) stringResource(R.string.unlock_unreadable) else notice.text()) {
        if (busy) {
            CircularProgressIndicator()
        } else {
            SecretEntry(
                kind = kind,
                buttonText = stringResource(R.string.unlock_button),
                enabled = notice.canTry,
                onSubmit = { secret ->
                    busy = true
                    scope.launch {
                        val result = session.unlock(secret)
                        unreadable = result == VaultSession.TryResult.FAILED
                        notice.tried(wrong = result == VaultSession.TryResult.WRONG)
                        busy = false
                    }
                },
            )
        }
        if (bioOffered && !busy) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { scope.launch { promptBiometric() } }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.bio_unlock_button))
            }
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = { scope.launch { forgot() } }, enabled = !busy, modifier = Modifier.testTag("forgot")) {
            Text(
                stringResource(
                    when (kind) {
                        SecretKind.PASSWORD -> R.string.unlock_forgot_password
                        SecretKind.PATTERN -> R.string.unlock_forgot_pattern
                        SecretKind.PIN_4, SecretKind.PIN_6 -> R.string.unlock_forgot_pin
                    },
                ),
            )
        }
        val why = noHelp
        if (why != null && !busy) {
            Text(stringResource(why), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.testTag("noHelp"))
            if (why != R.string.forgot_closed && why != R.string.forgot_not_now) {
                Spacer(Modifier.height(24.dp))
                HorizontalDivider()
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.erase_offer), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                EraseButton { confirmErase = true }
            }
        }
    }

    if (confirmErase) EraseDialog(session) { confirmErase = false }
}

/** The vault's key file cannot be read. Nothing was deleted; trying again comes first, starting over is a choice of its own. */
@Composable
fun UnreadableScreen(session: VaultSession) {
    var tried by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }
    LockLayout(stringResource(R.string.unreadable_title), if (tried) stringResource(R.string.unreadable_still) else null) {
        Text(stringResource(R.string.unreadable_message), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = { session.readAgain(); tried = true }, modifier = Modifier.fillMaxWidth().testTag("readAgain")) {
            Text(stringResource(R.string.unreadable_try_again))
        }
        Spacer(Modifier.height(32.dp))
        HorizontalDivider()
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.erase_offer), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        EraseButton { confirmErase = true }
    }
    if (confirmErase) EraseDialog(session) { confirmErase = false }
}

@Composable
private fun EraseButton(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.testTag("erase"),
    ) { Text(stringResource(R.string.erase_open)) }
}

/** The one place that deletes the vault, after a clear question. */
@Composable
private fun EraseDialog(session: VaultSession, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.erase_title)) },
        text = { Text(stringResource(R.string.erase_message)) },
        confirmButton = {
            // The scope lives with this dialog, which goes only when the vault is gone.
            TextButton(
                onClick = { scope.launch { session.eraseEverything(); onClose() } },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("eraseConfirm"),
            ) {
                Text(stringResource(R.string.erase_button))
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.common_cancel)) } },
    )
}
