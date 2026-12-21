package com.ks.vault.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ks.vault.R
import com.ks.vault.auth.SecretEntry
import com.ks.vault.auth.VaultSession
import com.ks.vault.auth.rememberLockNotice
import com.ks.vault.core.Exchange
import com.ks.vault.core.ImportCounts
import com.ks.vault.core.ImportException
import com.ks.vault.core.SaveLock
import com.ks.vault.core.VaultRecord
import com.ks.vault.crypto.SecretKind
import com.ks.vault.data.VaultRepository
import com.ks.vault.ui.Navigator
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024

/**
 * Plain CSV or JSON, which anyone can read: the warning first, then the lock secret again, and only
 * then the file picker. The encrypted backup stays the way to keep a copy.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportScreen(vault: VaultRepository, session: VaultSession, nav: Navigator, kind: SecretKind) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notice = rememberLockNotice(session)
    var json by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.export_failed)
    val res = context.resources

    fun write(uri: Uri?, asJson: Boolean) {
        session.externalDone()
        if (uri == null) return
        busy = true
        scope.launch {
            message = try {
                val records = vault.exportRecords()
                withContext(Dispatchers.IO) {
                    val text = if (asJson) Exchange.toJson(records) else Exchange.toCsv(records)
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
                }
                res.getQuantityString(R.plurals.export_done, records.size, records.size.toString())
            } catch (_: Exception) {
                failed
            }
            busy = false
        }
    }

    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { write(it, false) }
    val createJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { write(it, true) }

    BackupLayout(stringResource(R.string.export_title), nav) {
        Text(
            stringResource(R.string.export_warning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("exportWarning"),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !json, onClick = { json = false }, label = { Text("CSV") })
            FilterChip(selected = json, onClick = { json = true }, label = { Text("JSON") })
        }
        if (busy) {
            CircularProgressIndicator()
        } else {
            Text(stringResource(R.string.export_confirm), style = MaterialTheme.typography.bodyMedium)
            notice.text()?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("lockMessage")) }
            SecretEntry(
                kind = kind,
                buttonText = stringResource(R.string.export_choose),
                enabled = notice.canTry,
                onSubmit = { secret ->
                    message = null
                    busy = true
                    scope.launch {
                        val result = session.check(secret)
                        notice.tried(wrong = result == VaultSession.TryResult.WRONG)
                        busy = false
                        if (result == VaultSession.TryResult.RIGHT) {
                            session.expectExternal()
                            val name = "Kavach-Vault-${LocalDate.now()}"
                            if (json) createJson.launch("$name.json") else createCsv.launch("$name.csv")
                        }
                    }
                },
            )
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("exportMessage")) }
    }
}

/** What an import or a restore would do, the choice for changed passwords, and the button that does it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImportPreview(counts: ImportCounts, updateExisting: Boolean, onChoice: (Boolean) -> Unit, onConfirm: () -> Unit) {
    Text(
        stringResource(R.string.import_preview, counts.new.toString(), counts.duplicates.toString()),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.testTag("importPreview"),
    )
    if (counts.conflicts > 0) {
        Text(
            pluralStringResource(R.plurals.import_conflicts, counts.conflicts, counts.conflicts.toString()),
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !updateExisting, onClick = { onChoice(false) }, label = { Text(stringResource(R.string.import_keep)) })
            FilterChip(selected = updateExisting, onClick = { onChoice(true) }, label = { Text(stringResource(R.string.import_update)) })
        }
    }
    Button(
        onClick = onConfirm,
        enabled = counts.new > 0 || (updateExisting && counts.conflicts > 0) || counts.duplicates > 0,
        modifier = Modifier.fillMaxWidth().testTag("importConfirm"),
    ) { Text(stringResource(R.string.import_confirm)) }
}

internal fun importDone(context: Context, counts: ImportCounts, updateExisting: Boolean): String = context.getString(
    R.string.import_done,
    counts.new.toString(),
    (counts.duplicates + if (updateExisting) 0 else counts.conflicts).toString(),
    (if (updateExisting) counts.conflicts else 0).toString(),
)

/** A CSV or JSON file: read, previewed, and written only after the user confirms. */
@Composable
fun ImportScreen(vault: VaultRepository, session: VaultSession, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf<List<VaultRecord>?>(null) }
    var counts by remember { mutableStateOf<ImportCounts?>(null) }
    var updateExisting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val saving = remember { SaveLock() }
    val unreadable = stringResource(R.string.import_unreadable)

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        session.externalDone()
        if (uri == null) return@rememberLauncherForActivityResult
        records = null
        counts = null
        message = null
        busy = true
        scope.launch {
            try {
                val read = withContext(Dispatchers.IO) { Exchange.read(readText(context, uri)) }
                records = read
                counts = vault.previewImport(read)
            } catch (_: Exception) {
                message = unreadable
            }
            busy = false
        }
    }

    BackupLayout(stringResource(R.string.import_title), nav) {
        Text(stringResource(R.string.import_intro), style = MaterialTheme.typography.bodyMedium)
        if (busy) {
            CircularProgressIndicator()
        } else {
            OutlinedButton(onClick = {
                session.expectExternal()
                open.launch(arrayOf("*/*"))
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_choose)) }
            val preview = counts
            if (preview != null) {
                ImportPreview(preview, updateExisting, { updateExisting = it }) {
                    val chosen = records ?: return@ImportPreview
                    if (!saving.tryLock()) return@ImportPreview
                    busy = true
                    scope.launch {
                        message = try {
                            importDone(context, vault.importRecords(chosen, updateExisting), updateExisting)
                        } catch (_: Exception) {
                            unreadable
                        }
                        records = null
                        counts = null
                        busy = false
                        saving.release()
                    }
                }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("importMessage")) }
    }
}

private fun readText(context: Context, uri: Uri): String =
    context.contentResolver.openInputStream(uri)!!.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_IMPORT_BYTES) throw ImportException("The file is too big")
        }
        out.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }
