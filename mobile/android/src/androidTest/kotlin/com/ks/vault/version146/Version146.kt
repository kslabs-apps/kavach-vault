package com.ks.vault.version146

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings

/**
 * What version 1.4.6 (the last release before the shared app lock) wrote to the phone, copied from its source
 * so that a test can start from data its own code made: the count of wrong tries and its time in the app's
 * settings, the boot in which the secret was last right, and the characters of a pattern.
 * `UpdateFromVersion146Test` uses it. Nothing in the app uses it.
 */

/** Where the count was kept. */
interface LockoutStore {
    var failures: Int
    var lastFailureAt: Long
}

/** 5 free tries, then 30 s, 1 min, 5 min, 15 min, then 1 hour before each further try. */
class Lockout(private val store: LockoutStore, private val now: () -> Long) {
    fun waitMillis(): Long {
        val delay = delayAfter(store.failures)
        if (delay == 0L) return 0
        val elapsed = now() - store.lastFailureAt
        if (elapsed < 0) {
            store.lastFailureAt = now()
            return delay
        }
        return (delay - elapsed).coerceAtLeast(0)
    }

    fun recordFailure() {
        store.failures = store.failures + 1
        store.lastFailureAt = now()
    }

    fun recordSuccess() {
        store.failures = 0
        store.lastFailureAt = 0
    }

    val failures: Int get() = store.failures

    companion object {
        const val FREE_TRIES = 5
        private val STEPS = longArrayOf(30_000, 60_000, 5 * 60_000, 15 * 60_000)
        private const val MAX = 60 * 60_000L

        fun delayAfter(failures: Int): Long = when {
            failures < FREE_TRIES + 1 -> 0
            failures - FREE_TRIES - 1 < STEPS.size -> STEPS[failures - FREE_TRIES - 1]
            else -> MAX
        }
    }
}

@SuppressLint("ApplySharedPref")
class PrefsLockoutStore(context: Context) : LockoutStore {
    private val prefs = context.getSharedPreferences("lockout", Context.MODE_PRIVATE)
    override var failures: Int
        get() = prefs.getInt("failures", 0)
        set(v) { prefs.edit().putInt("failures", v).commit() }
    override var lastFailureAt: Long
        get() = prefs.getLong("lastFailureAt", 0)
        set(v) { prefs.edit().putLong("lastFailureAt", v).commit() }
}

/** The settings the lock used, as the version wrote them. */
class Version146Lock(private val context: Context) {
    val lockout = Lockout(PrefsLockoutStore(context), System::currentTimeMillis)
    private val session = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    private fun bootCount(): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull()

    /** What the version did after every right secret, and when a vault was set up. */
    fun rightSecret() {
        lockout.recordSuccess()
        bootCount()?.let { session.edit().putInt("bootCountAtSecretUnlock", it).apply() }
    }

    /** The boot in which the secret was last right, as an older boot count (the phone has restarted since). */
    fun rightSecretInEarlierBoot() {
        lockout.recordSuccess()
        bootCount()?.let { session.edit().putInt("bootCountAtSecretUnlock", it - 1).apply() }
    }
}

/** How a pattern became the characters of its secret. */
object PatternChars {
    /** Dots 0 to 8 (left to right, top to bottom) as the characters '1' to '9'. */
    fun of(dots: List<Int>): CharArray = CharArray(dots.size) { ('1' + dots[it]) }

    /** Adds dot [i], with the dot passed over on the way from the last one first, as on Android's own lock screen. */
    fun add(dots: MutableList<Int>, i: Int) {
        if (i in dots) return
        val last = dots.lastOrNull()
        if (last != null) {
            val (r1, c1) = last / 3 to last % 3
            val (r2, c2) = i / 3 to i % 3
            if ((r1 + r2) % 2 == 0 && (c1 + c2) % 2 == 0) {
                val mid = (r1 + r2) / 2 * 3 + (c1 + c2) / 2
                if (mid != last && mid != i && mid !in dots) dots.add(mid)
            }
        }
        dots.add(i)
    }

    /** The dots of a drawing through [points], as the pad drew them. */
    fun drawn(points: List<Int>): List<Int> = mutableListOf<Int>().also { dots -> points.forEach { add(dots, it) } }
}
