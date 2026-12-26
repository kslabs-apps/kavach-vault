package com.ks.vault.auth

import android.content.Context
import android.os.SystemClock
import com.ks.utility.applock.Attempt
import com.ks.utility.applock.BiometricCipher
import com.ks.utility.applock.BiometricKey
import com.ks.utility.applock.BiometricResult
import com.ks.utility.applock.Lockout
import com.ks.utility.applock.PhoneLockRecovery
import com.ks.utility.applock.RecoveryResult
import com.ks.vault.crypto.FileCipher
import com.ks.vault.crypto.KeystoreWrapper
import com.ks.vault.crypto.SecretKind
import com.ks.vault.crypto.VaultKeys
import com.ks.vault.crypto.VaultUnreadableException
import com.ks.vault.crypto.wipe
import com.ks.vault.data.VaultDatabase
import com.ks.vault.data.VaultRepository
import com.ks.vault.reminders.ExpiryReminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher

/**
 * Whether the vault is open, for the whole app. Unlocking opens the encrypted database; locking
 * closes it and drops the repository, so no decrypted data stays reachable. The process dying
 * locks it too.
 */
class VaultSession(private val context: Context, private val settings: VaultSettings) {

    sealed interface State {
        data object NeedsSetup : State

        /** There is a vault, but its key file cannot be read, or is missing. Nothing is deleted by itself. */
        data object Unreadable : State
        data class Locked(val kind: SecretKind) : State

        /** The phone's own lock was confirmed, and its copy of the key opens the vault: a new lock must be set now. */
        data class NewLock(val kind: SecretKind) : State
        data class Unlocked(val vault: VaultRepository, val kind: SecretKind) : State
    }

    /** What became of one try of the secret. */
    enum class TryResult {
        RIGHT,
        WRONG,
        /** Not checked: a wait is running, or the count cannot be saved ([Lockout.status] tells which). */
        REFUSED,
        /** The key file cannot be used now, or the new one could not be saved. */
        FAILED,
    }

    /** What became of turning fingerprint or face unlock on. */
    enum class BiometricSetup { ON, WRONG, NOT_DONE, FAILED }

    private val keys = VaultKeys(File(context.noBackupFilesDir, "vault.key"), KeystoreWrapper())
    private val files = FileCipher(File(context.noBackupFilesDir, "attachments"))
    /** The shared app lock (ks-utility, specs/applock-android.md). Every check of the secret runs inside its `attempt`. */
    private val earlier = EarlierPattern(context.noBackupFilesDir)
    val lockout = Lockout(PrefsLockoutStorage(context) { if (keys.kind() == SecretKind.PATTERN) earlier.mark() }, context)
    private val bioFile = File(context.noBackupFilesDir, "vault.bio")
    private val bioKey = BiometricKey("ks_vault_bio_v1")

    private val recoveryStorage = PrefsRecoveryStorage(context)

    /** "Forgot PIN?" through the phone's own lock (ks-core, specs/applock-android.md). */
    val recovery = PhoneLockRecovery("ks_vault_recovery_v1", recoveryStorage, context)

    /** The vault key from the phone's lock, only while [State.NewLock]. */
    private var recovered: ByteArray? = null

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var idleJob: Job? = null
    private var reminderJob: Job? = null
    @Volatile private var lastTouch = SystemClock.elapsedRealtime()

    /** Goes up with every lock; [open] compares it. */
    private var locks = 0

    /** Set while a picker the app opened is in front, so leaving the app for it does not lock. */
    @Volatile var externalUntil = 0L
        private set

    /**
     * The first-time setup is offered only where there is no vault: neither a key file, readable or not, nor a
     * database. Setting up over one would replace the only key to its data.
     */
    private fun initialState(): State {
        val kind = keys.kind()
        return when {
            kind != null -> State.Locked(kind)
            keys.exists() || context.getDatabasePath(VaultDatabase.NAME).exists() -> State.Unreadable
            else -> State.NeedsSetup
        }
    }

    /** From [State.Unreadable]: reads the key file again. */
    fun readAgain() {
        if (_state.value == State.Unreadable) _state.value = initialState()
    }

    /**
     * Sets up a new vault and opens it. [secret] is wiped. [withRecovery]: the phone's lock may set a new one
     * later. False when the phone could not save it.
     */
    suspend fun setUp(secret: CharArray, kind: SecretKind, withRecovery: Boolean = false): Boolean = withContext(NonCancellable) {
        val locksBefore = locks
        val vaultKey = try {
            if (initialState() != State.NeedsSetup) return@withContext false
            // Off first, and on only with the new key: a stop in between never leaves it on against the person's choice.
            if (!recovery.turnOff()) return@withContext false
            earlier.retire()
            // First, while there is nothing to protect: a vault never exists without its count.
            lockout.reset()
            withContext(Dispatchers.Default) { keys.create(secret, kind) }
        } catch (_: IOException) {
            return@withContext false
        } finally {
            secret.wipe()
        }
        // It was wanted: if it fails now, the next normal unlock tries again.
        if (withRecovery && !recovery.turnOn(vaultKey)) recoveryStorage.undecided()
        open(vaultKey, kind, locksBefore)
        true
    }

    /** The vault key, and the form of the pattern that opened it when that was not the drawing itself (it is wiped by [done]). */
    private class Opened(val key: ByteArray, val form: CharArray?) {
        fun done() {
            key.wipe()
            form?.wipe()
        }
    }

    /** [secret] opens the key file, or, while [earlier] is pending, one of its other forms does. Null: none does. */
    private fun openKey(secret: CharArray): Opened? {
        keys.unlock(secret)?.let { return Opened(it, null) }
        if (!earlier.pending() || keys.kind() != SecretKind.PATTERN) return null
        for (form in EarlierPattern.formsOf(secret)) {
            val key = try { keys.unlock(form) } catch (e: Exception) { form.wipe(); throw e }
            if (key != null) return Opened(key, form)
            form.wipe()
        }
        return null
    }

    /** After a right try: a pattern of an earlier version is saved as drawn, and the mark goes. */
    private fun settle(opened: Opened, secret: CharArray) {
        try {
            val form = opened.form
            if (form != null && !keys.change(form, secret, SecretKind.PATTERN)) return
            earlier.retire()
        } catch (_: IOException) {
            // The vault opens as it is; it is saved again at the next right try.
        } catch (_: VaultUnreadableException) {
        }
    }

    /** One counted try of [secret], which is wiped. The caller calls [Opened.done]; null when the key file cannot be used. */
    private suspend fun tryKey(secret: CharArray): Attempt<Opened>? = withContext(NonCancellable) {
        try {
            val tried = lockout.attempt { withContext(Dispatchers.Default) { openKey(secret) } }
            if (tried is Attempt.Right && earlier.pending()) withContext(Dispatchers.Default) { settle(tried.value, secret) }
            tried
        } catch (_: VaultUnreadableException) {
            null
        } finally {
            secret.wipe()
        }
    }

    private fun Attempt<*>?.result() = when (this) {
        is Attempt.Right -> TryResult.RIGHT
        is Attempt.Wrong -> TryResult.WRONG
        is Attempt.Wait, Attempt.Unavailable -> TryResult.REFUSED
        null -> TryResult.FAILED
    }

    /** Tries [secret], which is wiped, and opens the vault when it is right. */
    suspend fun unlock(secret: CharArray): TryResult = withContext(NonCancellable) {
        val locksBefore = locks
        val kind = keys.kind()
        if (kind == null) {
            secret.wipe()
            return@withContext TryResult.FAILED
        }
        val tried = tryKey(secret)
        if (tried is Attempt.Right) open(tried.value.key, kind, locksBefore).also { tried.value.form?.wipe() }
        tried.result()
    }

    /** Checks [current] and replaces it with [newSecret]. Both are wiped. */
    suspend fun changeSecret(current: CharArray, newSecret: CharArray, newKind: SecretKind): TryResult = withContext(NonCancellable) {
        val tried = try {
            lockout.attempt {
                withContext(Dispatchers.Default) {
                    if (!earlier.pending()) {
                        if (keys.change(current, newSecret, newKind)) Unit else null
                    } else {
                        val opened = openKey(current)
                        if (opened == null) {
                            null
                        } else {
                            try {
                                if (keys.change(opened.form ?: current, newSecret, newKind)) Unit else null
                            } finally {
                                opened.done()
                            }
                        }
                    }
                }
            }
        } catch (_: VaultUnreadableException) {
            null
        } catch (_: IOException) {
            null
        } finally {
            current.wipe()
            newSecret.wipe()
        }
        if (tried is Attempt.Right) {
            earlier.retire()
            _state.update {
                when (it) {
                    is State.Unlocked -> it.copy(kind = newKind)
                    is State.Locked -> it.copy(kind = newKind)
                    is State.NewLock, State.NeedsSetup, State.Unreadable -> it
                }
            }
        }
        tried.result()
    }

    /** Checks [secret], which is wiped, without changing the lock state (for confirming a change). */
    suspend fun check(secret: CharArray): TryResult {
        val tried = tryKey(secret)
        if (tried is Attempt.Right) tried.value.done()
        return tried.result()
    }

    /** Opens the vault with [vaultKey], which is wiped, unless it was locked or left since [locksBefore]. */
    private suspend fun open(vaultKey: ByteArray, kind: SecretKind, locksBefore: Int) {
        val keyCopy = vaultKey.copyOf()
        val repo = try {
            if (locks != locksBefore) {
                keyCopy.wipe()
                _state.value = initialState()
                return
            }
            withContext(Dispatchers.IO) {
                VaultRepository(VaultDatabase.open(context, vaultKey), files).also { it.removeStrayFiles() }
            }
        } catch (e: Exception) {
            keyCopy.wipe()
            throw e
        } finally {
            vaultKey.wipe()
        }
        if (locks != locksBefore) {
            keyCopy.wipe()
            withContext(Dispatchers.IO) { repo.close() }
            _state.value = initialState()
            return
        }
        lastTouch = SystemClock.elapsedRealtime()
        _state.value = State.Unlocked(repo, kind)
        startIdleTimer()
        // Not awaited: making a key can take a moment, and the vault is open already.
        scope.launch {
            recovery.afterUnlock(keyCopy)
            keyCopy.wipe()
        }
        // While the vault is open, keep the expiry reminder times in step with the ID cards.
        reminderJob?.cancel()
        reminderJob = scope.launch {
            combine(repo.expiryDays(), settings.reminders) { days, on -> days to on }.collect { (days, on) ->
                withContext(Dispatchers.IO) { ExpiryReminders.update(context, on, days) }
            }
        }
    }

    /** Locks now: closes the database and forgets the repository. */
    fun lock() {
        locks++
        idleJob?.cancel()
        reminderJob?.cancel()
        com.ks.vault.documents.ShareTokens.clear()
        externalUntil = 0
        recovered?.wipe()
        recovered = null
        val s = _state.value
        if (s is State.NewLock) _state.value = State.Locked(s.kind)
        if (s is State.Unlocked) {
            _state.value = State.Locked(s.kind)
            // The screens drop the repository with this state change; the database is closed just
            // after, so a query still running on the way out does not hit a closed database.
            scope.launch {
                delay(CLOSE_DELAY_MS)
                s.vault.close()
            }
        }
    }

    // ---- Forgotten secret ------------------------------------------------------------------------

    /**
     * "Forgot PIN?": [ask] shows the phone's own question. The vault stays locked and nothing is written; with
     * [RecoveryResult.OPENED] the state is [State.NewLock]. A wait after wrong tries goes on until [setNewLock].
     */
    suspend fun recover(ask: suspend (Cipher) -> BiometricResult): RecoveryResult {
        var works = false
        val result = recovery.open(ask) { key ->
            val locksBefore = locks
            works = withContext(Dispatchers.IO) { VaultDatabase.opensWith(context, key) }
            val s = _state.value
            if (works && locks == locksBefore && s is State.Locked) {
                recovered = key.copyOf()
                _state.value = State.NewLock(s.kind)
                touch()
                startIdleTimer()
            }
        }
        return if (result == RecoveryResult.OPENED && !works) RecoveryResult.NOT_NOW else result
    }

    /** After [recover]: seals the vault key with [secret] (wiped) and opens the vault. False: not saved, the old lock stays. */
    suspend fun setNewLock(secret: CharArray, kind: SecretKind): Boolean = withContext(NonCancellable) {
        val locksBefore = locks
        val key = recovered?.copyOf()
        if (key == null) {
            secret.wipe()
            return@withContext false
        }
        try {
            withContext(Dispatchers.Default) { keys.reseal(key, secret, kind) }
        } catch (_: IOException) {
            key.wipe()
            return@withContext false
        } finally {
            secret.wipe()
        }
        earlier.retire()
        // Only now, with the new lock in place, does a wait end. If this fails, the wait goes on.
        try { lockout.reset() } catch (_: IOException) { }
        recovered?.wipe()
        recovered = null
        open(key, kind, locksBefore)
        true
    }

    /** Switches the recovery on or off after a right [secret], which is wiped. */
    suspend fun changeRecovery(secret: CharArray, on: Boolean): TryResult = withContext(NonCancellable) {
        val tried = tryKey(secret)
        if (tried !is Attempt.Right) return@withContext tried.result()
        try {
            val done = if (on) recovery.turnOn(tried.value.key) else recovery.turnOff()
            if (done) TryResult.RIGHT else TryResult.FAILED
        } finally {
            tried.value.done()
        }
    }

    /** Erases the whole vault (forgotten secret): key file, Keystore key, database and attachments. Not stopped half-way. */
    suspend fun eraseEverything(): Unit = withContext(NonCancellable) {
        val open = (_state.value as? State.Unlocked)?.vault
        lock()
        withContext(Dispatchers.IO) {
            open?.close()
            disableBiometric()
            recovery.turnOff()
            ExpiryReminders.update(context, enabled = false, expiryDays = emptyList())
            keys.erase()
            earlier.retire()
            context.deleteDatabase(VaultDatabase.NAME)
            File(context.noBackupFilesDir, "attachments").deleteRecursively()
        }
        // Setting up the next vault starts the count again too, so a failure here changes nothing.
        try { lockout.reset() } catch (_: IOException) { }
        // Not simply the setup: a file that could not be deleted is still there.
        _state.value = initialState()
    }

    // ---- Fingerprint or face unlock --------------------------------------------------------------

    val biometricEnabled: Boolean get() = bioFile.isFile

    /** True when the unlock screen may offer the biometric prompt now; [unlockWithBiometric] asks again. */
    suspend fun biometricOffered(): Boolean = biometricEnabled && lockout.biometricAllowed()

    /**
     * Turns fingerprint or face unlock on: checks [secret] (wiped), then seals a copy of the vault key with
     * the cipher that [ask] has confirmed with the biometric prompt.
     */
    suspend fun enableBiometric(secret: CharArray, ask: suspend (Cipher) -> BiometricResult): BiometricSetup {
        val vaultKey = when (val tried = tryKey(secret)) {
            is Attempt.Right -> tried.value.key.also { tried.value.form?.wipe() }
            is Attempt.Wrong -> return BiometricSetup.WRONG
            is Attempt.Wait, Attempt.Unavailable -> return BiometricSetup.NOT_DONE
            null -> return BiometricSetup.FAILED
        }
        try {
            val fresh = withContext(Dispatchers.IO) { bioKey.newCipher() } as? BiometricCipher.Ready ?: return BiometricSetup.FAILED
            val confirmed = ask(fresh.cipher) as? BiometricResult.Confirmed ?: return BiometricSetup.NOT_DONE
            return withContext(NonCancellable + Dispatchers.IO) {
                try {
                    saveBiometricBox(bioKey.seal(confirmed.cipher, vaultKey))
                    BiometricSetup.ON
                } catch (_: Exception) {
                    disableBiometric()
                    BiometricSetup.FAILED
                }
            }
        } finally {
            vaultKey.wipe()
        }
    }

    /** Written beside the old file and renamed over it, so there is never half a box. */
    private fun saveBiometricBox(box: ByteArray) {
        val tmp = File(bioFile.path + ".new")
        tmp.outputStream().use {
            it.write(box)
            it.fd.sync()
        }
        if (!tmp.renameTo(bioFile)) throw IOException("Could not save the biometric box")
    }

    fun disableBiometric() {
        bioFile.delete()
        runCatching { bioKey.destroy() }
    }

    /**
     * Opens the vault with the copy of its key that only a confirmed fingerprint or face can open: [ask]
     * shows the prompt. When the prompt's key is gone for good (a new fingerprint was enrolled), biometric
     * unlock is turned off; after any other failure the password or pattern is used and the setting stays.
     */
    suspend fun unlockWithBiometric(ask: suspend (Cipher) -> BiometricResult) {
        val box = try {
            withContext(Dispatchers.IO) { bioFile.readBytes() }
        } catch (_: IOException) {
            return
        }
        val cipher = when (val c = withContext(Dispatchers.IO) { bioKey.cipherFor(box) }) {
            is BiometricCipher.Ready -> c.cipher
            BiometricCipher.Gone -> return disableBiometric()
            BiometricCipher.Unavailable -> return
        }
        val confirmed = ask(cipher) as? BiometricResult.Confirmed ?: return
        withContext(NonCancellable) {
            val locksBefore = locks
            // The key file read and the Keystore step run off the main thread, so the screen stays smooth.
            val kind = withContext(Dispatchers.IO) { keys.kind() } ?: return@withContext
            val vaultKey = try {
                withContext(Dispatchers.IO) { bioKey.open(confirmed.cipher, box) }
            } catch (_: AEADBadTagException) {
                disableBiometric()
                null
            } catch (_: Exception) {
                null
            }
            if (vaultKey != null) open(vaultKey, kind, locksBefore)
        }
    }

    // ---- Files shared into the vault ------------------------------------------------------------

    private val _shared = MutableStateFlow<List<android.net.Uri>>(emptyList())
    /** Photos and PDFs another app shared with "Save to KS Vault", waiting for the vault to be unlocked. */
    val shared: StateFlow<List<android.net.Uri>> = _shared.asStateFlow()

    fun receiveShared(uris: List<android.net.Uri>) {
        if (uris.isNotEmpty()) _shared.value = uris
    }

    fun clearShared() {
        _shared.value = emptyList()
    }

    /** The "Search the vault" shortcut was used: the list focuses its search field once. */
    @Volatile var searchRequested = false

    /** Any touch or key press: the idle timer starts again. */
    fun touch() {
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** Called before opening a picker: leaving the app for up to [EXTERNAL_GRACE_MS] does not lock. */
    fun expectExternal() {
        externalUntil = SystemClock.elapsedRealtime() + EXTERNAL_GRACE_MS
    }

    fun externalDone() {
        externalUntil = 0
        touch()
    }

    /** The app went to the background. */
    fun onBackground() {
        if (SystemClock.elapsedRealtime() < externalUntil) return
        lock()
    }

    /**
     * The app came back: lock if the grace for a picker or a share ran out while away; otherwise the
     * grace ends here, so leaving the app again locks at once.
     */
    fun onForeground() {
        if (externalUntil != 0L && SystemClock.elapsedRealtime() >= externalUntil) lock() else externalDone()
    }

    private fun startIdleTimer() {
        idleJob?.cancel()
        idleJob = scope.launch {
            while (isActive) {
                delay(5_000)
                val idle = SystemClock.elapsedRealtime() - lastTouch
                if (externalUntil == 0L && idle >= settings.autoLockMinutes * 60_000L) lock()
            }
        }
    }

    companion object {
        const val EXTERNAL_GRACE_MS = 3 * 60_000L
        private const val CLOSE_DELAY_MS = 300L
    }
}
