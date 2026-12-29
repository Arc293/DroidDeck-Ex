package com.droiddeck.launcher.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ex.tools.*
import com.droiddeck.launcher.stores.steam.SteamClient
import kotlinx.coroutines.*
import java.io.File
import java.io.InputStream

@Composable
internal fun FixDialog(id: Int, title: String, folder: File, idle: Boolean, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val target = remember(id, folder) { FixTarget(id.toString(), folder.canonicalFile) }
    val journal = remember { FixJournal(File(ctx.noBackupFilesDir, "ex-backups")) }
    val saves = remember { SaveBackupService(File(ctx.noBackupFilesDir, "ex-saves"), journal) }
    var snapshots by remember { mutableStateOf(emptyList<SaveBackup>()) }
    var relative by remember { mutableStateOf("") }
    var saveMode by remember { mutableStateOf(false) }
    val shown = rememberShown(dismiss)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var history by remember { mutableStateOf(emptyList<ToolOperation>()) }
    var preview by remember { mutableStateOf<ArchiveFix?>(null) }
    var provider by remember { mutableStateOf("ZIP") }
    var dlc by remember { mutableStateOf("") }
    var query by remember { mutableStateOf(title) }
    var matches by remember { mutableStateOf(emptyList<CrakGame>()) }
    val close = { if (!busy) shown.targetState = false }
    val ready = !busy && idle
    fun work(action: suspend () -> Unit) {
        if (!ready) return
        busy = true
        note = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { note = e.message ?: ctx.getString(R.string.ex_failed) }
            finally { busy = false; revision++ }
        }
    }
    fun read(input: InputStream) = input.use { ArchiveFix.preview(it, ctx.cacheDir, target, journal, provider, dlc) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work {
            preview = null
            preview = withContext(Dispatchers.IO) { read(requireNotNull(ctx.contentResolver.openInputStream(uri))) }
        }
    }
    LaunchedEffect(revision) {
        try {
            snapshots = withContext(Dispatchers.IO) { saves.list(target.gameId).filter { it.rootPath == target.root.path } }
            history = withContext(Dispatchers.IO) { journal.history(target.gameId).filter { it.rootPath == target.root.path } } }
        catch (e: Exception) { note = e.message.orEmpty() }
    }
    AppDialog(shown, close, "exFixes", wide = true, maxWidth = 680.dp) {
        DialogTitleRow(stringResource(R.string.ex_fixes), close)
        SegmentedTabs(listOf(false to stringResource(R.string.ex_fixes), true to stringResource(R.string.ex_backups)),
            saveMode, enabled = !busy) { saveMode = it }
        ExHint(stringResource(if (saveMode) R.string.ex_backup_hint else R.string.ex_trust))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (note.isNotEmpty()) ExHint(note)
        if (saveMode) {
            AdbTextField(relative, { relative = it }, stringResource(R.string.ex_relative), KeyboardType.Text, ImeAction.Done,
                Modifier.fillMaxWidth(), compact = true)
            PrimaryButton(stringResource(R.string.ex_backup), enabled = ready && relative.isNotBlank()) {
                work { withContext(Dispatchers.IO) { saves.backup(target, listOf(relative.trim())) } }
            }
            for (snapshot in snapshots) key(snapshot.id) {
                FactRow(snapshot.folders.joinToString(), java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snapshot.timestamp)))
                if (ready) ConfirmButton(stringResource(R.string.ex_restore), stringResource(R.string.ex_replace)) {
                    work {
                        withContext(Dispatchers.IO) {
                            check(!SteamClient.clientMayRun()) { ctx.getString(R.string.steam_store_close_steam) }
                            saves.restore(target, snapshot.id)
                        }
                    }
                }
            }
        } else if (preview == null) {
            Actions {
                for ((mode, label) in listOf("ZIP" to "ZIP", "CrakFiles" to "CrakFiles", "goldberg" to "Goldberg",
                    "smokeapi" to "SmokeAPI", "creamapi" to "CreamAPI", "uplay-r1" to "Uplay R1", "uplay-r2" to "Uplay R2")) {
                    SecondaryButton(if (provider == mode) "✓ $label" else label, enabled = ready, compact = true) { provider = mode }
                }
            }
            if (provider == "CrakFiles") {
                AdbTextField(query, { query = it }, "CrakFiles", KeyboardType.Text, ImeAction.Done, Modifier.fillMaxWidth(), compact = true)
                SecondaryButton(stringResource(R.string.ex_search), enabled = ready && query.isNotBlank()) {
                    work {
                        matches = withContext(Dispatchers.IO) { CrakFilesCatalog().run { search(query, fetch()).take(20) } }
                        if (matches.isEmpty()) note = ctx.getString(R.string.ex_empty)
                    }
                }
                for (game in matches) for (fix in game.fixes) {
                    SecondaryButton("${game.name} · ${fix.filename}", enabled = ready) {
                        work {
                            preview = withContext(Dispatchers.IO) {
                                CrakFilesCatalog().withDownloadedArchive(fix, ctx.cacheDir) { read(it.inputStream()) }
                            }
                        }
                    }
                }
            } else if (provider != "ZIP") {
                AdbTextField(dlc, { dlc = it }, stringResource(R.string.ex_dlc), KeyboardType.Text, ImeAction.Done, Modifier.fillMaxWidth(), compact = true)
            }
            Actions {
                PrimaryButton(stringResource(R.string.ex_preview), enabled = ready) { picker.launch(arrayOf("application/zip", "application/x-zip-compressed")) }
                SecondaryButton("Online Fix", enabled = ready) { openUrl(ctx, ImportedFixProvider.onlineFixUrl(title)) }
            }
        }
        if (!saveMode) preview?.let { fix ->
            ExHint(fix.files.keys.joinToString("\n"))
            if (fix.conflicts.isNotEmpty()) ExHint(fix.conflicts.joinToString("\n"))
            Actions {
                PrimaryButton(stringResource(R.string.ex_apply), enabled = ready && fix.conflicts.isEmpty()) {
                    work {
                        withContext(Dispatchers.IO) {
                            check(!SteamClient.clientMayRun()) { ctx.getString(R.string.steam_store_close_steam) }
                            journal.apply(target, fix.provider, fix.files)
                        }
                        preview = null
                        note = ctx.getString(R.string.ex_applied)
                    }
                }
                SecondaryButton(stringResource(R.string.ex_cancel), enabled = !busy) { preview = null }
            }
        }
        for (op in history.filter { (it.providerId == "save-restore") == saveMode }) key(op.operationId) {
            FactRow(op.providerId, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(op.timestamp)))
            ExHint(op.entries.joinToString("\n") { it.path })
            if (op.state == "ROLLED_BACK") ExHint(stringResource(R.string.ex_restored))
            else if (ready) ConfirmButton(stringResource(R.string.ex_restore), stringResource(R.string.ex_confirm)) {
                work {
                    withContext(Dispatchers.IO) {
                        check(!SteamClient.clientMayRun()) { ctx.getString(R.string.steam_store_close_steam) }
                        journal.rollback(target, op.operationId)
                    }
                    preview = null
                }
            }
        }
    }
}
