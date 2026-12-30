package com.droiddeck.launcher.ex.hubcap

import android.content.Context
import com.droiddeck.launcher.stores.StoresNative
import com.droiddeck.launcher.stores.steam.SteamNative
import java.io.File
import java.util.UUID
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject

internal class HubcapRepository private constructor(context: Context) {
    private val root = File(context.noBackupFilesDir, "hubcap")
    private val bundles = File(root, "bundles")
    private val client = HubcapClient()
    private val changes = Mutex()
    private val catalog = MutableStateFlow<List<ManifestBundle>>(emptyList())
    val registrations = catalog.asStateFlow()
    val metadata = SteamCatalogMetadata(File(context.cacheDir, "ex-steam.json"))

    private fun record(id: Int) = File(root, "$id.json")
    internal fun registeredIds(): Set<Int> = readBundles().map { it.appId }.toSet()

    private fun reload() {
        catalog.value = readBundles().sortedBy { it.name.lowercase() }
    }

    private fun readBundles() = root.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull {
        runCatching { Json.decodeFromString<ManifestBundle>(it.readText()) }.getOrNull()
    }

    suspend fun load() = withContext(Dispatchers.IO) { changes.withLock { reload() } }

    private val tokens = HubcapTokens(object : TokenStorage {
        private val file = File(root, "api-key.enc")
        private val store = HubcapKeyStore(file)
        private val timing = context.getSharedPreferences("ex-hubcap-expiry", Context.MODE_PRIVATE)
        override fun read() = store.read()
        override fun save(key: String) = store.save(key)
        override val savedAt get() = file.lastModified()
        override var serverExpiry: Long?
            get() = if (timing.getLong("savedAt", -1L) == savedAt && timing.contains("deadline"))
                timing.getLong("deadline", 0L) else null
            set(value) {
                val editor = timing.edit().clear()
                if (value != null) editor.putLong("savedAt", savedAt).putLong("deadline", value)
                editor.apply()
            }
    }, client::stats)

    internal val tokenStatus = tokens.status
    internal suspend fun checkTokenStatus() = withContext(Dispatchers.IO) { tokens.check() }
    internal suspend fun updateAndVerifyApiKey(input: String) = withContext(Dispatchers.IO) { tokens.update(input) }
    internal suspend fun clearApiKey() = withContext(Dispatchers.IO) { tokens.clear() }
    suspend fun stats(): HubcapUserStats = withContext(Dispatchers.IO) { tokens.stats() }
    suspend fun status(appId: Int): HubcapGameStatus = withContext(Dispatchers.IO) {
        tokens.request { client.status(it, appId) }
    }
    suspend fun search(query: String, limit: Int = 50): List<HubcapGame> = withContext(Dispatchers.IO) {
        tokens.request { client.search(it, query.trim(), limit) }
    }
    suspend fun getLibrary(limit: Int = 50, offset: Int = 0, search: String? = null): HubcapLibraryPage =
        withContext(Dispatchers.IO) { tokens.request { client.library(it, limit, offset, search) } }


    suspend fun importGame(appId: Int, name: String) = withContext(Dispatchers.IO) {
        check(bundles.mkdirs() || bundles.isDirectory)
        fetchFreshBundle(appId, name)
    }

    private fun discard(bundle: ManifestBundle?) {
        val dir = bundle?.depots?.firstOrNull()?.let { File(it.manifestPath).parentFile } ?: return
        if (dir.canonicalFile.parentFile == bundles.canonicalFile && dir.name.startsWith("${bundle.appId}-")) dir.deleteRecursively()
    }

    suspend fun remove(appId: Int) = withContext(Dispatchers.IO) {
        changes.withLock {
            val old = catalog.value.find { it.appId == appId }
            check(record(appId).delete())
            reload()
            discard(old)
        }
    }

    private suspend fun fetchFreshBundle(appId: Int, name: String): ManifestBundle {
        if (appId <= 0 || name.isBlank() || name.length > 500) throw HubcapException("Invalid game registration")
        val quota = tokens.stats()
        if (quota.canMakeRequests == false) throw HubcapException("Hubcap daily request limit reached (${quota.dailyUsage ?: "?"}/${quota.dailyLimit ?: "?"})")
        val archive = HubcapArchive.read(tokens.request { client.manifest(it, appId) })
        val luaFiles = archive.filterKeys { it.substringAfterLast('/').endsWith(".lua", ignoreCase = true) }
        if (luaFiles.size != 1) throw HubcapException("Hubcap bundle must contain exactly one Lua metadata file")
        val lua = try { luaFiles.values.single().decodeToString(throwOnInvalidSequence = true) }
        catch (e: Exception) { throw HubcapException("Hubcap Lua metadata is not valid UTF-8", e) }
        val parsed = HubcapLuaParser.parse(lua, appId)
        val manifestFiles = archive.filterKeys { it.endsWith(".manifest", ignoreCase = true) }.entries.groupBy { it.key.substringAfterLast('/') }
        return changes.withLock {
            val directory = File(bundles, "$appId-${UUID.randomUUID()}")
            if (!directory.mkdirs()) throw HubcapException("Could not create private manifest storage")
            var committed = false
            try {
                val depots = parsed.depots.map { depot ->
                    currentCoroutineContext().ensureActive()
                    val filename = "${depot.depotId}_${depot.manifestId}.manifest"
                    val entries = manifestFiles[filename] ?: throw HubcapException("Missing manifest for depot ${depot.depotId}")
                    if (entries.size != 1) throw HubcapException("Duplicate manifest for depot ${depot.depotId}")
                    val bytes = entries.single().value
                    inspect(bytes, depot, "")
                    val file = File(directory, filename)
                    file.outputStream().use { it.write(bytes); it.fd.sync() }
                    HubcapDepot(depot.depotId, depot.manifestId, depot.depotKeyHex, file.absolutePath, depot.dlcAppId)
                }
                val bundle = ManifestBundle(appId, name.trim(), depots, parsed.buildId)
                currentCoroutineContext().ensureActive()

                val old = catalog.value.find { it.appId == appId }
                val tmp = File(root, "$appId.tmp")
                tmp.outputStream().use { it.write(Json.encodeToString(bundle).toByteArray()); it.fd.sync() }
                Files.move(tmp.toPath(), record(appId).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                committed = true
                reload()
                discard(old)
                bundle
            } finally {
                if (!committed) directory.deleteRecursively()
            }
        }
    }

    private fun inspect(bytes: ByteArray, depot: HubcapDepot, folder: String): JSONObject {
        HubcapManifestFrame.validate(bytes)
        check(StoresNative.ensureLoaded()) { "Steam engine unavailable" }
        val key = depot.depotKeyHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val result = JSONObject(SteamNative.nativeInspectManifest(bytes, key, depot.depotId, depot.manifestId.toULong().toLong(), folder))
        check(result.optBoolean("ok")) { result.optString("error") }
        return result
    }

    suspend fun verify(appId: Int, folder: File, selected: Set<Int>) = withContext(Dispatchers.IO) {
        changes.withLock {
            val bundle = catalog.value.single { it.appId == appId }
            require(selected.isNotEmpty() && folder.isDirectory)
            var checked = 0L
            var failed = 0L
            for (depot in bundle.depots.filter { it.depotId in selected }) {
                currentCoroutineContext().ensureActive()
                val file = File(depot.manifestPath)
                require(file.canonicalPath.startsWith(bundles.canonicalPath + File.separator) && file.length() in 1..33554432L)
                val result = inspect(file.readBytes(), depot, folder.canonicalPath)
                checked += result.getLong("checked")
                failed += result.getLong("failed")
            }
            checked to failed
        }
    }

    companion object {
        @Volatile private var instance: HubcapRepository? = null
        fun get(context: Context): HubcapRepository = instance ?: synchronized(this) {
            instance ?: HubcapRepository(context.applicationContext).also { instance = it }
        }
    }
}
