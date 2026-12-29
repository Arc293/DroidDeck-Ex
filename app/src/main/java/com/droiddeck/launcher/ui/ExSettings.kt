package com.droiddeck.launcher.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ex.tools.SettingsTransfer
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.stores.StoreLanguage
import com.droiddeck.launcher.stores.download.DownloadQueue
import kotlinx.coroutines.*

@Composable
internal fun ExSettings() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun transfer(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                action()
                status = ctx.getString(R.string.ex_transferred)
            } catch (e: Exception) {
                status = ctx.getString(R.string.ex_invalid)
            } finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer {
            val text = SettingsTransfer.export(mapOf(
                "downloadConcurrency" to DownloadQueue.parallel(ctx).toString(),
                "language" to SessionPrefs.storesInstallLanguage(ctx),
            ))
            withContext(Dispatchers.IO) {
                requireNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }
            }
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer {
            val values = withContext(Dispatchers.IO) {
                requireNotNull(ctx.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val text = StringBuilder()
                    val buf = CharArray(4096)
                    while (true) {
                        val count = reader.read(buf)
                        if (count < 0) break
                        require(text.length + count <= 65536)
                        text.append(buf, 0, count)
                    }
                    SettingsTransfer.import(text.toString())
                }
            }
            val count = values.getValue("downloadConcurrency").toInt()
            val language = values.getValue("language")
            require(count in 1..4 && (language.isEmpty() || language in StoreLanguage.KNOWN))
            SessionPrefs.setStoresInstallLanguage(ctx, language)
            DownloadQueue.setParallel(ctx, count)
        }
    }
    ExHint(stringResource(R.string.ex_preferences))
    Actions {
        SecondaryButton(stringResource(R.string.ex_export_settings), enabled = !busy) { export.launch("DroidDeck-Ex.json") }
        SecondaryButton(stringResource(R.string.ex_load_settings), enabled = !busy) { load.launch(arrayOf("application/json")) }
    }
    if (status.isNotBlank()) ExHint(status)
}
