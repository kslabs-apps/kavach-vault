package com.ks.vault.auth

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.ks.utility.applock.LockoutStorage
import com.ks.utility.applock.RecoveryStorage
import java.io.IOException

/**
 * Where the shared app lock keeps its count of wrong tries: one text in the app's private settings,
 * not secret and not backed up.
 *
 * A vault from before the shared app lock has the count in two values of its own. The first [read] turns them
 * into the new text in one save, which also removes them, so an end of the app at any moment leaves
 * either the old values or the new text, never neither.
 */
internal class PrefsLockoutStorage(
    private val context: Context,
    /** Called, before anything is saved, whenever there is no record of the new form yet. May throw: then nothing is read. */
    private val beforeFirstRecord: () -> Unit = {},
) : LockoutStorage {
    private val prefs = context.getSharedPreferences("lockout", Context.MODE_PRIVATE)

    override fun read(): String? {
        prefs.getString(RECORD, null)?.let { return it }
        beforeFirstRecord()
        val failures = prefs.all[OLD_FAILURES] as? Int ?: return null
        if (failures < 0) return null
        val moved = movedRecord(
            failures = failures,
            bootCount = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull(),
            uptime = SystemClock.elapsedRealtime(),
            secretBoot = context.getSharedPreferences(OLD_SESSION, Context.MODE_PRIVATE).all[OLD_SECRET_BOOT] as? Int,
        )
        write(moved)
        context.deleteSharedPreferences(OLD_SESSION)
        return moved
    }

    /** commit(), not apply(): the text must be on disk before the check it counts runs. */
    @SuppressLint("ApplySharedPref")
    override fun write(text: String) {
        val saved = prefs.edit().putString(RECORD, text).remove(OLD_FAILURES).remove(OLD_LAST_FAILURE).commit()
        if (!saved) throw IOException("The lock's count was not saved")
    }

    private companion object {
        const val RECORD = "record"
        const val OLD_FAILURES = "failures"
        const val OLD_LAST_FAILURE = "lastFailureAt"
        const val OLD_SESSION = "session"
        const val OLD_SECRET_BOOT = "bootCountAtSecretUnlock"
    }
}

/** Where the recovery through the phone's lock keeps its text: private to the app, and not backed up. */
internal class PrefsRecoveryStorage(context: Context) : RecoveryStorage {
    private val prefs = context.getSharedPreferences("recovery", Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString("record", null)

    @SuppressLint("ApplySharedPref")
    override fun write(text: String) {
        if (!prefs.edit().putString("record", text).commit()) throw IOException("The recovery was not saved")
    }

    /** As if nobody had decided about the recovery yet: the next normal unlock prepares it, and says so. */
    @SuppressLint("ApplySharedPref")
    fun undecided() {
        prefs.edit().remove("record").commit()
    }
}

/**
 * The old count as the shared app lock's text, `1;failures;boot;uptime;secret's boot` (its `Lockout`,
 * format 1). The count is kept, and a wait that belongs to it starts again in full. The boot in which
 * the secret was last right is kept too, so fingerprint or face unlock goes on working.
 */
internal fun movedRecord(failures: Int, bootCount: Int?, uptime: Long, secretBoot: Int?): String {
    fun boot(n: Int?) = n?.takeIf { it in 0..MAX_NUMBER }?.toString() ?: "-"
    return "1;${failures.coerceAtMost(MAX_NUMBER)};${boot(bootCount)};$uptime;${boot(secretBoot)}"
}

/** The format has room for nine digits. */
private const val MAX_NUMBER = 999_999_999
