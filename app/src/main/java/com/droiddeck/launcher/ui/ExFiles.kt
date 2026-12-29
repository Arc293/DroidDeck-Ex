package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ex.CleanDepot
import com.droiddeck.launcher.ex.hubcap.*
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.steam.*
import kotlinx.coroutines.*
import java.io.File

@Composable
private fun DepotChoice(label: String, selected: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
        ToggleSwitch(selected, label = label, onChange = onChange)
    }
}

@Composable
internal fun CleanDialog(id: Int, title: String, bundle: ManifestBundle?, dismiss: () -> Unit) {
    val shown = rememberShown(dismiss)
    val close = { shown.targetState = false }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var os by remember { mutableStateOf("windows") }
    var hub by remember { mutableStateOf(bundle != null) }
    var external by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var rows by remember(os, hub) { mutableStateOf(emptyList<CleanDepot>()) }
    var selected by remember(rows) { mutableStateOf(emptySet<CleanDepot>()) }
    val root = remember(external) { runCatching { CleanFiles.root(ctx, external) }.getOrNull() }
    AppDialog(shown, close, "cleanFiles", wide = true, maxWidth = 680.dp) {
        DialogTitleRow(stringResource(R.string.ex_clean), close)
        ExHint(title)
        ExHint(stringResource(R.string.ex_access))
        if (bundle != null) SegmentedTabs(listOf(false to "Steam", true to "Hubcap"), hub, enabled = !loading) { hub = it }
        SegmentedTabs(listOf("windows" to "Windows", "linux" to "Linux", "macos" to "macOS"), os, enabled = !loading) { os = it }
        SecondaryButton(stringResource(R.string.ex_load), enabled = !loading) {
            loading = true
            error = ""
            selected = emptySet()
            scope.launch {
                try {
                    rows = withContext(Dispatchers.IO) {
                        check(!SteamClient.clientMayRun()) { ctx.getString(R.string.steam_store_close_steam) }
                        val plan = SteamEngine.planFor(ctx, id, SteamClient.language(ctx), os, "public")
                        check(plan.optBoolean("ok")) { SteamStore.errorText(ctx, plan) }
                        val depots = plan.getJSONArray("depots")
                        (0 until depots.length()).mapNotNull { i ->
                            val depot = depots.getJSONObject(i)
                            val number = depot.getInt("depotId")
                            val pin = if (hub) bundle?.depots?.find { it.depotId == number }?.manifestId else depot.getString("manifestId")
                            pin?.let { CleanDepot(id, os, number, it) }
                        }
                    }
                    if (rows.isEmpty()) error = ctx.getString(R.string.ex_empty)
                } catch (e: Exception) { error = e.message.orEmpty() }
                finally { loading = false }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty()) ExHint(error)
        if (rows.isNotEmpty()) {
            SegmentedTabs(listOf(false to stringResource(R.string.ex_private), true to stringResource(R.string.ex_external)), external) { external = it }
            ExHint(root?.path ?: stringResource(R.string.ex_failed))
            for (row in rows) {
                DepotChoice(row.path, row in selected) { selected = if (it) selected + row else selected - row }
            }
            PrimaryButton(stringResource(R.string.ex_queue, selected.size), enabled = !loading && root != null && selected.isNotEmpty()) {
                runCatching {
                    for (row in selected) CleanFiles.enqueue(ctx, row, "$title · ${row.depot}", external)
                }.onSuccess { close() }.onFailure { error = ctx.getString(R.string.ex_failed) }
            }
        }
    }
}

@Composable
internal fun ExFiles(id: Int, title: String, folder: File?, bundle: ManifestBundle?, running: Boolean) {
    val ctx = LocalContext.current
    var clean by remember { mutableStateOf(false) }
    var fixes by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var selected by remember(bundle) { mutableStateOf(bundle?.depots.orEmpty().map { it.depotId }.toSet()) }
    val scope = rememberCoroutineScope()
    val idle = !running && !verifying && StoresState.download(SteamStore.key(id))?.isActive != true
    Column(Modifier.fillMaxWidth().tabPanel(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Actions {
            SecondaryButton(stringResource(R.string.ex_clean), enabled = idle) { clean = true }
            if (folder != null) SecondaryButton(stringResource(R.string.ex_fixes), enabled = idle) { fixes = true }
        }
        if (running) ExHint(stringResource(R.string.steam_store_close_steam))
        if (bundle != null) {
            ExHint(stringResource(R.string.ex_verify_hint))
            for (depot in bundle.depots) {
                DepotChoice("${depot.depotId} · ${depot.manifestId}", depot.depotId in selected) {
                    selected = if (it) selected + depot.depotId else selected - depot.depotId
                }
            }
            if (folder != null) PrimaryButton(stringResource(R.string.ex_verify), enabled = idle && selected.isNotEmpty()) {
                verifying = true
                result = ""
                scope.launch {
                    try {
                        val (total, failed) = HubcapRepository.get(ctx).verify(id, folder, selected)
                        result = ctx.getString(R.string.ex_checked, total, failed)
                    } catch (e: Exception) { result = e.message.orEmpty() }
                    finally { verifying = false }
                }
            }
            if (verifying) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (result.isNotBlank()) ExHint(result)
        }
    }
    if (clean) CleanDialog(id, title, bundle) { clean = false }
    if (fixes && folder != null) FixDialog(id, title, folder, idle) { fixes = false }
}
