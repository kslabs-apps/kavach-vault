package com.ks.vault.desktop

import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Abstraction over the system clipboard so tests never touch the user's clipboard. */
interface ClipboardAccess {
    fun getText(): String?
    fun setText(text: String)
}

object SystemClipboardAccess : ClipboardAccess {
    private val clipboard get() = Toolkit.getDefaultToolkit().systemClipboard

    override fun getText(): String? = runCatching {
        if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            clipboard.getData(DataFlavor.stringFlavor) as? String
        } else {
            null
        }
    }.getOrNull()

    override fun setText(text: String) {
        clipboard.setContents(StringSelection(text), null)
    }
}

/**
 * Copies sensitive fields (like login passwords) and clears them after [clearAfterMillis] unless the
 * user copied something else in the meantime.
 */
class DesktopClipboard(
    private val access: ClipboardAccess = SystemClipboardAccess,
    private val clearAfterMillis: Long = CLEAR_AFTER_MS,
    private val scheduler: ScheduledExecutorService = defaultScheduler,
) {
    private val generation = AtomicInteger(0)

    fun copySensitive(text: String) {
        val mine = generation.incrementAndGet()
        access.setText(text)
        scheduler.schedule(
            {
                if (generation.get() == mine && access.getText() == text) {
                    access.setText("")
                }
            },
            clearAfterMillis,
            TimeUnit.MILLISECONDS,
        )
    }

    companion object {
        const val CLEAR_AFTER_MS = 60_000L
        private val defaultScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "vault-clipboard-clear").apply { isDaemon = true }
        }
    }
}
