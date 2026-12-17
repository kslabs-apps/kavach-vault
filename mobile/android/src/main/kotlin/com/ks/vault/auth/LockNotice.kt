package com.ks.vault.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.ks.utility.applock.Lockout
import com.ks.utility.applock.LockoutStatus
import com.ks.vault.R
import kotlinx.coroutines.delay

/**
 * What a screen that asks for the secret says about the tries: how many are left after a wrong one, the
 * countdown of a wait, or that the phone cannot save the count. Made with [rememberLockNotice].
 */
@Stable
class LockNotice internal constructor(private val lockout: Lockout) {
    private enum class Last { NONE, WRONG, WAITED }

    internal var status by mutableStateOf<LockoutStatus?>(null)
        private set
    private var last by mutableStateOf(Last.NONE)

    /** Goes up when there is something new to say, but not with every second of a countdown. */
    internal var news by mutableIntStateOf(0)
        private set

    /** Whether the entry is on. Until the status is known it is: the lock itself refuses a try during a wait. */
    val canTry: Boolean get() = status.let { it == null || it is LockoutStatus.Open }

    /** Call after each try, so the screen shows what the lock says now. */
    suspend fun tried(wrong: Boolean) {
        show(lockout.status())
        if (wrong) {
            last = Last.WRONG
            news++
        }
    }

    internal suspend fun refresh() = show(lockout.status())

    private fun show(now: LockoutStatus) {
        val before = status
        if (before is LockoutStatus.Wait && now is LockoutStatus.Open) last = Last.WAITED
        if (now::class != before?.let { it::class } && !(before == null && now is LockoutStatus.Open)) news++
        status = now
    }

    /** The line to show, or null when there is nothing to say. */
    @Composable
    fun text(): String? = when (val s = status) {
        null -> null
        is LockoutStatus.Wait -> stringResource(R.string.unlock_wait, Lockout.formatWait(s.waitMillis))
        LockoutStatus.Unavailable -> stringResource(R.string.lock_not_saved)
        is LockoutStatus.Open -> when {
            last == Last.NONE -> null
            last == Last.WAITED -> stringResource(R.string.unlock_wait_over)
            s.triesLeft > 0 -> pluralStringResource(R.plurals.unlock_wrong, s.triesLeft, s.triesLeft.toString())
            else -> stringResource(R.string.unlock_wrong_last)
        }
    }
}

/**
 * The [LockNotice] of this screen. It follows a running wait to its end, and tells a screen reader once
 * when a try was wrong, when a wait starts and when it is over.
 */
@Composable
fun rememberLockNotice(session: VaultSession): LockNotice {
    val notice = remember(session) { LockNotice(session.lockout) }
    val open = notice.status is LockoutStatus.Open
    LaunchedEffect(notice, open) {
        while (!open) {
            notice.refresh()
            delay(500)
        }
    }
    val view = LocalView.current
    val text = notice.text()
    LaunchedEffect(notice.news) {
        // A live region would read the countdown twice a second, so this speaks the line itself.
        @Suppress("DEPRECATION")
        if (notice.news > 0 && text != null) view.announceForAccessibility(text)
    }
    return notice
}
