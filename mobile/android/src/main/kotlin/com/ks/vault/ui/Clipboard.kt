package com.ks.vault.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import com.ks.vault.R

/**
 * Copies one field. The copy is marked sensitive, so Android does not show it in its preview,
 * and is cleared after [CLEAR_AFTER_MS] unless something else was copied since.
 */
object Clipboard {
    const val CLEAR_AFTER_MS = 60_000L
    internal const val EXTRA_IS_SENSITIVE_KEY = "android.content.extra.IS_SENSITIVE"
    private const val LABEL_PREFIX = "Kavach Vault "
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var generation = 0L

    internal fun makeClipLabel(token: Long, timestampMs: Long): String = "$LABEL_PREFIX$token-$timestampMs"

    internal fun shouldClearClipboard(
        generationMatches: Boolean,
        expectedLabel: String,
        descriptionAvailable: Boolean,
        currentLabel: CharSequence?,
    ): Boolean {
        if (!generationMatches) return false
        return !descriptionAvailable || currentLabel?.toString() == expectedLabel
    }

    fun copySensitive(context: Context, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val mine = ++generation
        val copiedAt = android.os.SystemClock.elapsedRealtime()
        val label = makeClipLabel(mine, System.currentTimeMillis())
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else EXTRA_IS_SENSITIVE_KEY, true)
        }
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            val currentDesc = try {
                cm.primaryClipDescription
            } catch (_: SecurityException) {
                null
            }
            val replacedByOther = if (currentDesc != null) {
                currentDesc.label?.toString() != label
            } else {
                // Our own copy may be reported just after it is made; a later change means the user
                // copied something else, which must not be cleared.
                android.os.SystemClock.elapsedRealtime() - copiedAt > 1_000
            }
            if (replacedByOther && generation == mine) generation++
        }
        cm.addPrimaryClipChangedListener(listener)
        cm.setPrimaryClip(clip)
        handler.postDelayed({
            cm.removePrimaryClipChangedListener(listener)
            val currentDesc = try {
                cm.primaryClipDescription
            } catch (_: SecurityException) {
                null
            }
            if (shouldClearClipboard(generation == mine, label, currentDesc != null, currentDesc?.label)) {
                if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }, CLEAR_AFTER_MS)
        // Android 13 and later show their own confirmation.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.copy_done, Toast.LENGTH_SHORT).show()
    }
}
