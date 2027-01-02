package com.ks.vault.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ks.utility.applock.wipe
import com.ks.utility.lang.Translator
import com.ks.vault.core.Exchange
import com.ks.vault.core.ImportCounts
import com.ks.vault.core.ImportException
import com.ks.vault.core.SaveLock
import com.ks.vault.core.VaultRecord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024

private sealed interface VaultScreen {
    data object List : VaultScreen
    data class Detail(val syncId: String) : VaultScreen
    data class Edit(val existing: VaultRecord?) : VaultScreen
    data object Exchange : VaultScreen
}

/**
 * Desktop Vault home screen backed by [VaultStore] ([RecordDatabase]).
 * Covers list, search (never searches passwords), add/edit/delete for all 4 kinds including LOGIN
 * (masked password by default, Show toggle, clipboard auto-clear, password history, Layer 3 dedup),
 * CSV/JSON export (plaintext warning + lock secret re-auth) and import (preview + Keep/Update),
 * and `.ksvault` encrypted backup export/restore.
 */
@Composable
fun VaultHome(
    store: VaultStore,
    lock: DesktopLock,
    text: Translator,
    clipboard: DesktopClipboard = remember { DesktopClipboard() },
) {
    var screen by remember { mutableStateOf<VaultScreen>(VaultScreen.List) }
    var revision by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }

    when (val current = screen) {
        VaultScreen.List -> VaultListScreen(
            store = store,
            revision = revision,
            text = text,
            status = status,
            onOpen = { screen = VaultScreen.Detail(it.syncId); status = null },
            onAdd = { screen = VaultScreen.Edit(null); status = null },
            onExchange = { screen = VaultScreen.Exchange; status = null },
        )
        is VaultScreen.Detail -> {
            val record = remember(current.syncId, revision) { store.get(current.syncId) }
            if (record == null) {
                screen = VaultScreen.List
            } else {
                VaultDetailScreen(
                    record = record,
                    history = remember(current.syncId, revision) { store.historyOf(current.syncId) },
                    text = text,
                    clipboard = clipboard,
                    onBack = { screen = VaultScreen.List },
                    onEdit = { screen = VaultScreen.Edit(record) },
                    onDelete = {
                        store.delete(record.syncId)
                        revision++
                        status = text("desktop.vault.deleted")
                        screen = VaultScreen.List
                    },
                )
            }
        }
        is VaultScreen.Edit -> VaultEditScreen(
            store = store,
            existing = current.existing,
            text = text,
            onCancel = {
                screen = if (current.existing != null) VaultScreen.Detail(current.existing.syncId) else VaultScreen.List
            },
            onSaved = { saved ->
                revision++
                status = text("desktop.vault.saved")
                screen = VaultScreen.Detail(saved.syncId)
            },
        )
        VaultScreen.Exchange -> VaultExchangeScreen(
            store = store,
            lock = lock,
            text = text,
            onBack = { screen = VaultScreen.List },
            onChanged = { revision++ },
        )
    }
}

/** Convenience entry point that opens [RecordDatabase] under [dbFile] for the active [dataKey]. */
@Composable
fun VaultHomeForKey(
    dbFile: Path,
    dataKey: ByteArray,
    lock: DesktopLock,
    text: Translator,
    clipboard: DesktopClipboard = remember { DesktopClipboard() },
) {
    val store = remember(dbFile, dataKey) {
        VaultStore(RecordDatabase(dbFile, AesGcmRecordCipher(dataKey.copyOf())))
    }
    DisposableEffect(store) {
        onDispose { store.close() }
    }
    VaultHome(store, lock, text, clipboard)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultListScreen(
    store: VaultStore,
    revision: Int,
    text: Translator,
    status: String?,
    onOpen: (VaultRecord) -> Unit,
    onAdd: () -> Unit,
    onExchange: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var kindFilter by remember { mutableStateOf<String?>(null) }
    val items = remember(query, kindFilter, revision) { store.search(query, kindFilter) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onAdd, Modifier.testTag("addItem")) { Text(text("desktop.vault.add")) }
            OutlinedButton(onExchange, Modifier.testTag("openExchange")) { Text(text("desktop.exchange.title")) }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().testTag("search"),
            label = { Text(text("desktop.vault.search")) },
            singleLine = true,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = kindFilter == null,
                onClick = { kindFilter = null },
                label = { Text(text("desktop.vault.kind.all")) },
            )
            for (kind in VaultRecord.KINDS) {
                FilterChip(
                    selected = kindFilter == kind,
                    onClick = { kindFilter = kind },
                    label = { Text(kindLabel(text, kind)) },
                    modifier = Modifier.testTag("filter_$kind"),
                )
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (items.isEmpty()) {
            Text(text(if (query.isBlank() && kindFilter == null) "desktop.vault.empty" else "desktop.vault.noMatches"))
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in items) {
                    Surface(
                        tonalElevation = 1.dp,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().testTag("item_${item.syncId}").clickable { onOpen(item) },
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                                Text(kindLabel(text, item.kind), style = MaterialTheme.typography.labelSmall)
                            }
                            when (item.kind) {
                                VaultRecord.LOGIN -> {
                                    val meta = listOfNotNull(
                                        item.site?.takeIf { it.isNotBlank() },
                                        item.username?.takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall)
                                    if (!item.password.isNullOrEmpty()) Text("••••••••", style = MaterialTheme.typography.bodySmall)
                                }
                                "ID_CARD" -> listOfNotNull(item.idType, item.idNumber).joinToString(" · ")
                                    .takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                "TICKET" -> listOfNotNull(item.fromPlace, item.toPlace).joinToString(" → ")
                                    .takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                else -> item.notes.lineSequence().firstOrNull()?.take(80)?.takeIf { it.isNotBlank() }
                                    ?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultDetailScreen(
    record: VaultRecord,
    history: List<EarlierPassword>,
    text: Translator,
    clipboard: DesktopClipboard,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var showPassword by remember(record.syncId) { mutableStateOf(false) }
    var showHistory by remember(record.syncId) { mutableStateOf(false) }
    var confirmDelete by remember(record.syncId) { mutableStateOf(false) }
    var copiedNotice by remember(record.syncId) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onBack) { Text(text("desktop.settings.back")) }
            OutlinedButton(onEdit, Modifier.testTag("editItem")) { Text(text("desktop.vault.edit")) }
            OutlinedButton({ confirmDelete = true }, Modifier.testTag("deleteItem")) { Text(text("desktop.vault.delete")) }
        }
        Text(record.title, style = MaterialTheme.typography.headlineSmall)
        Text(kindLabel(text, record.kind), style = MaterialTheme.typography.labelMedium)
        if (record.kind == VaultRecord.LOGIN) {
            record.site?.takeIf { it.isNotBlank() }?.let {
                LabeledValue(text("desktop.vault.site"), it, text("desktop.vault.copy")) { clipboard.copySensitive(it); copiedNotice = true }
            }
            record.username?.takeIf { it.isNotBlank() }?.let {
                LabeledValue(text("desktop.vault.username"), it, text("desktop.vault.copy")) { clipboard.copySensitive(it); copiedNotice = true }
            }
            val pw = record.password.orEmpty()
            if (pw.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text("desktop.vault.password"), style = MaterialTheme.typography.labelSmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (showPassword) pw else "••••••••",
                            modifier = Modifier.testTag("detailPassword"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TextButton({ showPassword = !showPassword }, Modifier.testTag("togglePassword")) {
                            Text(text(if (showPassword) "desktop.vault.hide" else "desktop.vault.show"))
                        }
                        TextButton({ clipboard.copySensitive(pw); copiedNotice = true }, Modifier.testTag("copyPassword")) {
                            Text(text("desktop.vault.copy"))
                        }
                    }
                }
            }
            if (copiedNotice) {
                Text(text("desktop.vault.copiedAutoClear"), style = MaterialTheme.typography.bodySmall)
            }
            if (history.isNotEmpty()) {
                HorizontalDivider()
                TextButton({ showHistory = !showHistory }) {
                    Text(text("desktop.vault.historyCount", "count" to history.size))
                }
                if (showHistory) {
                    for (entry in history) {
                        var reveal by remember(entry.syncId) { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (reveal) entry.password else "••••••••")
                            TextButton({ reveal = !reveal }) {
                                Text(text(if (reveal) "desktop.vault.hide" else "desktop.vault.show"))
                            }
                            TextButton({ clipboard.copySensitive(entry.password); copiedNotice = true }) {
                                Text(text("desktop.vault.copy"))
                            }
                        }
                    }
                }
            }
        } else if (record.kind == "ID_CARD") {
            record.idType?.takeIf { it.isNotBlank() }?.let { Text("${text("desktop.vault.idType")}: $it") }
            record.idNumber?.takeIf { it.isNotBlank() }?.let {
                LabeledValue(text("desktop.vault.idNumber"), it, text("desktop.vault.copy")) { clipboard.copySensitive(it); copiedNotice = true }
            }
            record.idName?.takeIf { it.isNotBlank() }?.let { Text("${text("desktop.vault.idName")}: $it") }
        } else if (record.kind == "TICKET") {
            record.ticketType?.takeIf { it.isNotBlank() }?.let { Text("${text("desktop.vault.ticketType")}: $it") }
            record.fromPlace?.takeIf { it.isNotBlank() }?.let { Text("${text("desktop.vault.from")}: $it") }
            record.toPlace?.takeIf { it.isNotBlank() }?.let { Text("${text("desktop.vault.to")}: $it") }
            record.bookingRef?.takeIf { it.isNotBlank() }?.let {
                LabeledValue(text("desktop.vault.bookingRef"), it, text("desktop.vault.copy")) { clipboard.copySensitive(it); copiedNotice = true }
            }
            record.seat?.takeIf { it.isNotBlank() }?.let { Text("${text("desktop.vault.seat")}: $it") }
        }
        if (record.notes.isNotBlank()) {
            HorizontalDivider()
            Text(text("desktop.vault.notes"), style = MaterialTheme.typography.labelSmall)
            Text(record.notes)
        }
        if (confirmDelete) {
            HorizontalDivider()
            Text(text("desktop.vault.deleteConfirm"), color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onDelete, Modifier.testTag("confirmDelete")) { Text(text("desktop.vault.delete")) }
                OutlinedButton({ confirmDelete = false }) { Text(text("desktop.vault.cancel")) }
            }
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String, copyLabel: String, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$label: $value")
        TextButton(onCopy) { Text(copyLabel) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultEditScreen(
    store: VaultStore,
    existing: VaultRecord?,
    text: Translator,
    onCancel: () -> Unit,
    onSaved: (VaultRecord) -> Unit,
) {
    var kind by remember { mutableStateOf(existing?.kind ?: "NOTE") }
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    var site by remember { mutableStateOf(existing?.site.orEmpty()) }
    var username by remember { mutableStateOf(existing?.username.orEmpty()) }
    var password by remember { mutableStateOf(existing?.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    var idNumber by remember { mutableStateOf(existing?.idNumber.orEmpty()) }
    var idName by remember { mutableStateOf(existing?.idName.orEmpty()) }
    var fromPlace by remember { mutableStateOf(existing?.fromPlace.orEmpty()) }
    var toPlace by remember { mutableStateOf(existing?.toPlace.orEmpty()) }
    var bookingRef by remember { mutableStateOf(existing?.bookingRef.orEmpty()) }
    var seat by remember { mutableStateOf(existing?.seat.orEmpty()) }
    var pinned by remember { mutableStateOf(existing?.pinned ?: false) }
    var duplicate by remember { mutableStateOf<VaultRecord?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val saveLock = remember { SaveLock() }

    fun buildRecord(syncId: String = existing?.syncId.orEmpty()) = VaultRecord(
        kind = kind,
        title = title.trim(),
        notes = notes,
        site = if (kind == VaultRecord.LOGIN) site.trim().ifEmpty { null } else null,
        username = if (kind == VaultRecord.LOGIN) username.trim().ifEmpty { null } else null,
        password = if (kind == VaultRecord.LOGIN) password.ifEmpty { null } else null,
        idNumber = if (kind == "ID_CARD") idNumber.trim().ifEmpty { null } else null,
        idName = if (kind == "ID_CARD") idName.trim().ifEmpty { null } else null,
        fromPlace = if (kind == "TICKET") fromPlace.trim().ifEmpty { null } else null,
        toPlace = if (kind == "TICKET") toPlace.trim().ifEmpty { null } else null,
        bookingRef = if (kind == "TICKET") bookingRef.trim().ifEmpty { null } else null,
        seat = if (kind == "TICKET") seat.trim().ifEmpty { null } else null,
        pinned = pinned,
        syncId = syncId,
    )

    fun saveNow(updateExistingTarget: VaultRecord? = null) {
        if (!saveLock.tryLock()) return
        try {
            val candidate = buildRecord(updateExistingTarget?.syncId ?: existing?.syncId.orEmpty())
            if (candidate.title.isEmpty()) {
                error = text("desktop.vault.titleRequired")
                return
            }
            if (updateExistingTarget == null && existing == null && candidate.kind == VaultRecord.LOGIN) {
                val match = store.findDuplicateLogin(candidate)
                if (match != null) {
                    duplicate = match
                    return
                }
            }
            val saved = store.save(candidate)
            onSaved(saved)
        } finally {
            saveLock.release()
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text(if (existing == null) "desktop.vault.add" else "desktop.vault.edit"), style = MaterialTheme.typography.headlineSmall)
        if (existing == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in VaultRecord.KINDS) {
                    FilterChip(
                        selected = kind == choice,
                        onClick = { kind = choice; duplicate = null },
                        label = { Text(kindLabel(text, choice)) },
                        modifier = Modifier.testTag("kind_$choice"),
                    )
                }
            }
        }
        OutlinedTextField(title, { title = it; error = null }, Modifier.fillMaxWidth().testTag("fieldTitle"), label = { Text(text("desktop.vault.title")) }, singleLine = true)
        if (kind == VaultRecord.LOGIN) {
            OutlinedTextField(site, { site = it; duplicate = null }, Modifier.fillMaxWidth().testTag("fieldSite"), label = { Text(text("desktop.vault.site")) }, singleLine = true)
            OutlinedTextField(username, { username = it; duplicate = null }, Modifier.fillMaxWidth().testTag("fieldUsername"), label = { Text(text("desktop.vault.username")) }, singleLine = true)
            OutlinedTextField(
                password,
                { password = it },
                Modifier.fillMaxWidth().testTag("fieldPassword"),
                label = { Text(text("desktop.vault.password")) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton({ showPassword = !showPassword }) {
                        Text(text(if (showPassword) "desktop.vault.hide" else "desktop.vault.show"))
                    }
                },
            )
        } else if (kind == "ID_CARD") {
            OutlinedTextField(idNumber, { idNumber = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.vault.idNumber")) }, singleLine = true)
            OutlinedTextField(idName, { idName = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.vault.idName")) }, singleLine = true)
        } else if (kind == "TICKET") {
            OutlinedTextField(fromPlace, { fromPlace = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.vault.from")) }, singleLine = true)
            OutlinedTextField(toPlace, { toPlace = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.vault.to")) }, singleLine = true)
            OutlinedTextField(bookingRef, { bookingRef = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.vault.bookingRef")) }, singleLine = true)
            OutlinedTextField(seat, { seat = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.vault.seat")) }, singleLine = true)
        }
        OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth().testTag("fieldNotes"), label = { Text(text("desktop.vault.notes")) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(pinned, { pinned = it })
            Text(text("desktop.vault.pinned"))
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        duplicate?.let { match ->
            Text(text("desktop.vault.duplicateLogin"), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("duplicateLoginWarning"))
            Button({ saveNow(match) }, Modifier.testTag("updateExistingLogin")) {
                Text(text("desktop.vault.updateExisting"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ saveNow() }, Modifier.testTag("saveItem")) { Text(text("desktop.vault.save")) }
            OutlinedButton(onCancel) { Text(text("desktop.vault.cancel")) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultExchangeScreen(
    store: VaultStore,
    lock: DesktopLock,
    text: Translator,
    onBack: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var exportJson by remember { mutableStateOf(false) }
    var exportSecret by remember { mutableStateOf("") }
    var exportBusy by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<String?>(null) }

    var pendingRecords by remember { mutableStateOf<List<VaultRecord>?>(null) }
    var preview by remember { mutableStateOf<ImportCounts?>(null) }
    var updateExisting by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    val saveLock = remember { SaveLock() }

    var backupPassword by remember { mutableStateOf("") }
    var backupReplace by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onBack) { Text(text("desktop.settings.back")) }
        Text(text("desktop.exchange.title"), style = MaterialTheme.typography.headlineSmall)

        // Plain CSV / JSON Export (warning + lock secret re-auth)
        HorizontalDivider()
        Text(text("desktop.exchange.exportTitle"), style = MaterialTheme.typography.titleMedium)
        Text(
            text("desktop.exchange.plaintextWarning"),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("exportPlaintextWarning"),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!exportJson, { exportJson = false }, { Text("CSV") })
            FilterChip(exportJson, { exportJson = true }, { Text("JSON") })
        }
        fun runExport() {
            if (exportBusy || exportSecret.isEmpty()) return
            val secret = exportSecret.toCharArray()
            exportSecret = ""
            exportBusy = true
            exportMessage = null
            scope.launch {
                try {
                    when (val result = lock.unlock(secret)) {
                        is Unlock.Open -> {
                            result.dataKey.wipe()
                            val ext = if (exportJson) "json" else "csv"
                            val chosen = chooseFile(save = true, defaultName = "Kavach-Vault-${LocalDate.now()}.$ext")
                            if (chosen != null) {
                                val data = if (exportJson) store.exportJson() else store.exportCsv()
                                withContext(Dispatchers.IO) { Files.writeString(chosen, data, Charsets.UTF_8) }
                                exportMessage = text("desktop.exchange.exportDone", "count" to store.list().size)
                            }
                        }
                        is Unlock.Wrong -> exportMessage = text("desktop.lock.wrong")
                        is Unlock.Wait -> exportMessage = text("desktop.lock.wait", "seconds" to (result.waitMillis + 999) / 1000)
                        Unlock.Unavailable -> exportMessage = text("desktop.lock.unavailable")
                    }
                } finally {
                    secret.wipe()
                    exportBusy = false
                }
            }
        }
        OutlinedTextField(
            value = exportSecret,
            onValueChange = { exportSecret = it },
            modifier = Modifier.fillMaxWidth().testTag("exportReauthSecret"),
            label = { Text(text("desktop.exchange.reauthPrompt")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { runExport() }),
        )
        Button(::runExport, Modifier.testTag("exportButton"), enabled = !exportBusy) {
            Text(text("desktop.exchange.exportAction"))
        }
        exportMessage?.let { Text(it, modifier = Modifier.testTag("exportMessage")) }

        // Plain CSV / JSON Import (preview + confirm)
        HorizontalDivider()
        Text(text("desktop.exchange.importTitle"), style = MaterialTheme.typography.titleMedium)
        OutlinedButton({
            importMessage = null
            pendingRecords = null
            preview = null
            scope.launch {
                val chosen = chooseFile(save = false, defaultName = "") ?: return@launch
                try {
                    val parsed = withContext(Dispatchers.IO) {
                        val bytes = Files.readAllBytes(chosen)
                        if (bytes.size > MAX_IMPORT_BYTES) throw ImportException("File too large")
                        Exchange.read(bytes.decodeToString(throwOnInvalidSequence = true))
                    }
                    pendingRecords = parsed
                    preview = store.previewImport(parsed)
                } catch (_: Exception) {
                    importMessage = text("desktop.exchange.importError")
                }
            }
        }, Modifier.testTag("importChoose")) { Text(text("desktop.exchange.importChoose")) }
        preview?.let { counts ->
            Text(text("desktop.exchange.preview", "new" to counts.new, "dups" to counts.duplicates))
            if (counts.conflicts > 0) {
                Text(text("desktop.exchange.conflicts", "count" to counts.conflicts))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!updateExisting, { updateExisting = false }, { Text(text("desktop.exchange.keepExisting")) })
                    FilterChip(updateExisting, { updateExisting = true }, { Text(text("desktop.exchange.updateExisting")) })
                }
            }
            Button({
                val incoming = pendingRecords ?: return@Button
                if (!saveLock.tryLock()) return@Button
                try {
                    val done = store.importRecords(incoming, updateExisting)
                    importMessage = text(
                        "desktop.exchange.importDone",
                        "new" to done.new,
                        "dups" to (done.duplicates + if (updateExisting) 0 else done.conflicts),
                        "updated" to (if (updateExisting) done.conflicts else 0),
                    )
                    pendingRecords = null
                    preview = null
                    onChanged()
                } finally {
                    saveLock.release()
                }
            }, Modifier.testTag("importConfirm")) { Text(text("desktop.exchange.importConfirm")) }
        }
        importMessage?.let { Text(it, modifier = Modifier.testTag("importMessage")) }

        // Encrypted .ksvault Backup (format 1, 1.6.0 compatible)
        HorizontalDivider()
        Text(text("desktop.exchange.backupTitle"), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = backupPassword,
            onValueChange = { backupPassword = it },
            modifier = Modifier.fillMaxWidth().testTag("backupPassword"),
            label = { Text(text("desktop.exchange.backupPassword")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(backupReplace, { backupReplace = it })
            Text(text("desktop.exchange.backupReplace"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                backupMessage = null
                if (backupPassword.length < VaultBackup.MIN_PASSWORD) {
                    backupMessage = text("desktop.exchange.backupPasswordShort")
                    return@Button
                }
                val pw = backupPassword.toCharArray()
                scope.launch {
                    try {
                        val chosen = chooseFile(save = true, defaultName = "Kavach-Vault-${LocalDate.now()}.ksvault") ?: return@launch
                        val data = store.exportBackupData()
                        withContext(Dispatchers.IO) {
                            val bytes = ByteArrayOutputStream().also { VaultBackup.write(it, data, pw) }.toByteArray()
                            writeAtomically(chosen, bytes)
                        }
                        backupMessage = text("desktop.exchange.backupSaved")
                    } catch (_: Exception) {
                        backupMessage = text("desktop.exchange.backupFailed")
                    } finally {
                        pw.wipe()
                    }
                }
            }, Modifier.testTag("backupSave")) { Text(text("desktop.exchange.backupSave")) }
            OutlinedButton({
                backupMessage = null
                val pw = backupPassword.toCharArray()
                if (pw.isEmpty()) {
                    backupMessage = text("desktop.exchange.backupPasswordShort")
                    return@OutlinedButton
                }
                scope.launch {
                    try {
                        val chosen = chooseFile(save = false, defaultName = "") ?: return@launch
                        val data = withContext(Dispatchers.IO) {
                            VaultBackup.read(ByteArrayInputStream(Files.readAllBytes(chosen)), pw)
                        }
                        val done = store.restoreBackup(data, replace = backupReplace)
                        val restored = text("desktop.exchange.backupRestored", "new" to done.new, "dups" to done.duplicates)
                        backupMessage = if (data.skippedAttachments > 0) {
                            restored + " " + text("desktop.exchange.backupAttachmentsSkipped", "count" to data.skippedAttachments)
                        } else {
                            restored
                        }
                        onChanged()
                    } catch (_: WrongBackupPasswordException) {
                        backupMessage = text("desktop.exchange.backupWrongPassword")
                    } catch (_: Exception) {
                        backupMessage = text("desktop.exchange.backupFailed")
                    } finally {
                        pw.wipe()
                    }
                }
            }, Modifier.testTag("backupRestore")) { Text(text("desktop.exchange.backupRestore")) }
        }
        backupMessage?.let { Text(it, modifier = Modifier.testTag("backupMessage")) }
    }
}

private fun kindLabel(text: Translator, kind: String) = text("desktop.vault.kind.${kind.lowercase()}")

private suspend fun chooseFile(save: Boolean, defaultName: String): Path? = withContext(Dispatchers.IO) {
    var picked: Path? = null
    SwingUtilities.invokeAndWait {
        val chooser = JFileChooser().apply {
            if (save && defaultName.isNotEmpty()) selectedFile = java.io.File(defaultName)
        }
        val result = if (save) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
        if (result == JFileChooser.APPROVE_OPTION) picked = chooser.selectedFile?.toPath()
    }
    picked
}
