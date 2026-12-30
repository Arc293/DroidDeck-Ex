package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.ex.hubcap.*
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState
import kotlinx.coroutines.*

@Composable
internal fun rememberExGames(): List<ManifestBundle> {
    val repo = HubcapRepository.get(LocalContext.current)
    LaunchedEffect(repo) { repo.load() }
    return repo.registrations.collectAsState().value
}

internal fun ManifestBundle.libraryItem() = CatalogItem(
    Store.STEAM, appId.toString(), name, "https://cdn.cloudflare.steamstatic.com/steam/apps/$appId/header.jpg",
    tallImageUrl = "https://cdn.cloudflare.steamstatic.com/steam/apps/$appId/library_600x900.jpg",
    storeUrl = "https://store.steampowered.com/app/$appId/",
)

@Composable
internal fun ExHint(text: String) {
    Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ExCatalogButton() {
    var open by remember { mutableStateOf(false) }
    SecondaryButton(stringResource(R.string.ex_catalog), compact = true) { open = true }
    if (open) ExCatalog { open = false }
}

@Composable
internal fun ExCatalog(inSession: Boolean = false, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val repo = HubcapRepository.get(ctx)
    val registered = rememberExGames()
    val status by repo.tokenStatus.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var later by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var apiKey by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var page by remember { mutableStateOf<HubcapLibraryPage?>(null) }
    var extras by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var clean by remember { mutableStateOf<ManifestBundle?>(null) }
    val scope = rememberCoroutineScope()
    val shown = rememberShown(dismiss)
    val close = { shown.targetState = false }
    fun runTask(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = (e as? HubcapException)?.message ?: ctx.getString(R.string.ex_failed) }
            finally { busy = false }
        }
    }
    fun search(offset: Int) = runTask {
        val term = query.trim()
        val result = if (term.toIntOrNull() != null) repo.search(term).let { HubcapLibraryPage(it, it.size, 0, 50) }
            else repo.getLibrary(20, offset, term)
        val metadata = repo.metadata.lookup(result.games.map { it.appId })
        submitted = term
        page = result.copy(games = result.games.map { g ->
            metadata[g.appId]?.let { m -> g.copy(appType = m.type ?: g.appType, parentAppId = m.parentAppId ?: g.parentAppId,
                platforms = m.platforms.ifEmpty { g.platforms }, storeUnavailable = m.unavailable || g.storeUnavailable) } ?: g
        })
    }
    LaunchedEffect(repo) {
        runTask { repo.checkTokenStatus() }
        while (isActive) { delay(60000); now = System.currentTimeMillis() }
    }
    AppDialog(shown, close, "exCatalog", wide = true, maxWidth = 720.dp) {
        DialogTitleRow(stringResource(R.string.ex_catalog), close)
        if (inSession || registered.isNotEmpty()) ExHint(stringResource(R.string.ex_steam_sync))
        val token = status.at(now)
        val active = token is TokenStatus.Active
        SegmentedTabs(listOf(0 to stringResource(R.string.ex_search), 1 to stringResource(R.string.ex_registered),
            2 to stringResource(R.string.ex_key)), tab) { tab = it }
        when (token) {
            is TokenStatus.Active -> ExHint(token.remaining(now))
            is TokenStatus.Expired -> ExHint(token.reason)
            else -> Unit
        }
        if (token is TokenStatus.Active && token.deadline - now <= DAY_MS && !later && tab != 2) {
            Actions {
                SecondaryButton(stringResource(R.string.ex_discord)) { tab = 2; openUrl(ctx, "https://hubcapmanifest.com/") }
                SecondaryButton(stringResource(R.string.ex_later)) { later = true }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotBlank()) ExHint(message)
        if (tab == 2 || (!active && tab == 0)) {
            ExHint(stringResource(R.string.ex_setup))
            SecondaryButton(stringResource(R.string.ex_discord)) { openUrl(ctx, "https://hubcapmanifest.com/") }
            OutlinedTextField(apiKey, { apiKey = it.take(4096) }, Modifier.fillMaxWidth(), singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.ex_key)) })
            Actions {
                PrimaryButton(stringResource(R.string.ex_save), enabled = !busy && apiKey.isNotBlank()) {
                    runTask { repo.updateAndVerifyApiKey(apiKey); apiKey = ""; now = System.currentTimeMillis(); tab = 0 }
                }
                if (!busy && token !is TokenStatus.Missing) ConfirmButton(stringResource(R.string.ex_clear), stringResource(R.string.ex_confirm)) {
                    runTask { repo.clearApiKey(); apiKey = ""; page = null }
                }
            }
            if (tab == 2) ExSettings()
        } else {
            if (tab == 0) {
                AdbTextField(query, { query = it.take(300) }, stringResource(R.string.ex_query), KeyboardType.Text,
                    ImeAction.Search, Modifier.fillMaxWidth(), compact = true, onDone = { search(0) })
                Actions {
                    PrimaryButton(stringResource(R.string.ex_search), enabled = !busy) { search(0) }
                    SecondaryButton(stringResource(if (extras) R.string.ex_games else R.string.ex_extras)) { extras = !extras }
                }
            }
            val rows = if (tab == 1) registered.map { HubcapGame(it.appId, it.name) }
                else CatalogCuration.visible(page?.games.orEmpty(), submitted, extras)
            if (rows.isEmpty() && (tab == 1 || page != null)) ExHint(stringResource(R.string.ex_empty))
            for (game in rows) key(game.appId) {
                val saved = registered.find { it.appId == game.appId }
                val owned = StoresState.library[Store.STEAM]?.find { it.id == game.appId.toString() && it.accessible }
                Column(Modifier.fillMaxWidth().tabPanel(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(game.name, color = MaterialTheme.colorScheme.onSurface)
                    ExHint("Steam · ${game.appId}" + (saved?.let { " · " + stringResource(R.string.ex_count, it.depots.size) }.orEmpty()))
                    Actions {
                        SecondaryButton(stringResource(if (saved == null) R.string.ex_import else R.string.ex_refresh), enabled = !busy && active, compact = true) {
                            runTask {
                                repo.importGame(game.appId, game.name)
                                if (saved == null && !inSession) LibraryView.showOwned(ctx, Store.STEAM)
                                message = ctx.getString(R.string.ex_saved, game.name)
                            }
                        }
                        if (!inSession && owned != null) PrimaryButton(stringResource(R.string.ex_install), enabled = !busy && active, compact = true) {
                            runTask {
                                val bundle = repo.importGame(game.appId, game.name)
                                val versions = bundle.depots.associate { it.depotId.toString() to it.manifestId }
                                val pins = org.json.JSONObject().put("build", bundle.buildId).put("depots", org.json.JSONObject(versions))
                                StoresState.requestInstall(ctx, owned.copy(extra = owned.extra + ("exPins" to pins.toString())))
                                close()
                            }
                        }
                        if (saved != null) {
                            SecondaryButton(stringResource(R.string.ex_clean), compact = true) { clean = saved }
                            if (tab == 1 && !busy) ConfirmButton(stringResource(R.string.ex_remove), stringResource(R.string.ex_confirm), compact = true) {
                                runTask { repo.remove(game.appId) }
                            }
                        }
                    }
                }
            }
            if (tab == 0) page?.let { p ->
                Actions {
                    if (p.offset > 0) SecondaryButton(stringResource(R.string.ex_previous), enabled = !busy) { search(p.offset - p.limit) }
                    if (p.offset + p.limit < p.total) SecondaryButton(stringResource(R.string.ex_next), enabled = !busy) { search(p.offset + p.limit) }
                }
            }
        }
    }
    clean?.let { bundle -> CleanDialog(bundle.appId, bundle.name, bundle) { clean = null } }
}
