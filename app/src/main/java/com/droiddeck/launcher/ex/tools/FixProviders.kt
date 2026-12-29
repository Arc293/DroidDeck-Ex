package com.droiddeck.launcher.ex.tools

import java.io.File
import java.net.URLEncoder
import kotlinx.serialization.json.*

abstract class FileFixProvider(protected val journal: FixJournal) : FixProvider {
    abstract fun changes(request: FixRequest): Map<String, ByteArray?>
    override fun preview(request: FixRequest): FixPreview {
        val paths = changes(request).keys.toList()
        paths.forEach { SafePaths.resolve(request.target.root, it) }
        return FixPreview(id, paths, journal.conflicts(request.target, id, paths))
    }
    override fun apply(request: FixRequest): FixReceipt = journal.applyComputed(request.target, id) { changes(request) }
    override fun rollback(target: FixTarget, operationId: String) = journal.rollback(target, operationId)
    protected fun payload(request: FixRequest, name: String): ByteArray {
        val root = requireNotNull(request.payloadDirectory) { "Import the $displayName tool payload first" }
        val matches = SafePaths.files(root).filter { it.name.equals(name, true) }
        require(matches.size == 1) { "Payload must contain exactly one $name (select the correct architecture)" }
        require(matches.single().length() <= 64L * 1024 * 1024) { "DLL payload exceeds 64 MiB" }
        return matches.single().readBytes().also { require(it.isNotEmpty()) { "Empty payload: $name" } }
    }
    protected fun relative(root: File, file: File) = file.canonicalFile.relativeTo(root.canonicalFile).invariantSeparatorsPath
    protected fun sibling(path: String, name: String) = path.substringBeforeLast('/', "").let { if (it.isEmpty()) name else "$it/$name" }
    protected fun dlcConfiguration(request: FixRequest): ByteArray {
        val ids = request.options["dlcIds"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(ids.all { it.matches(Regex("[0-9]+")) }) { "DLC ids must be comma-separated numbers" }
        return ("[app::dlcs]\nunlock_all=0\n" + ids.joinToString("\n") { "$it=DLC_$it" } + "\n").toByteArray()
    }
    protected fun appId(request: FixRequest): String = (request.options["appId"] ?: request.target.gameId).also { require(it.matches(Regex("[0-9]+"))) { "Numeric app id required" } }
}

class ImportedFixProvider(override val id: String, override val displayName: String, journal: FixJournal) : FileFixProvider(journal) {
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val root = requireNotNull(request.payloadDirectory) { "Import an extracted fix or archive first" }
        val files = SafePaths.files(root)
        require(files.sumOf { it.length() } <= 256L * 1024 * 1024) { "Fix exceeds 256 MiB" }
        return files.associate { relative(root, it) to it.readBytes() }
    }
    override fun preview(request: FixRequest): FixPreview {
        val url = if (id == "online-fix") onlineFixUrl(request.options["gameName"].orEmpty()) else null
        if (request.payloadDirectory == null) return FixPreview(id, emptyList(), warnings = listOf("Download the fix in your browser, then import its archive or extracted folder"), browserUrl = url)
        return super.preview(request).copy(browserUrl = url)
    }
    companion object {
        fun onlineFixUrl(gameName: String) = "https://online-fix.me/index.php?do=search&subaction=search&story=" + URLEncoder.encode(gameName, "UTF-8")
    }
}

class GoldbergProvider(journal: FixJournal, private val bundledPayload: (String) -> ByteArray) : FileFixProvider(journal) {
    override val id = "goldberg"
    override val displayName = "Goldberg / gbe_fork"
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val app = appId(request)
        val language = request.options["language"] ?: "english"
        require(language.matches(Regex("[a-z_]+")))
        val files = SafePaths.files(request.target.root).filter { it.name.lowercase() in setOf("steam_api.dll", "steam_api64.dll") }
        require(files.isNotEmpty()) { "No Steam API DLL found in this game" }
        return buildMap {
            files.forEach { dll ->
                val path = relative(request.target.root, dll)
                put(path, if (request.payloadDirectory != null) payload(request, dll.name.lowercase()) else bundledPayload(dll.name.lowercase()))
                put(sibling(path, "steam_appid.txt"), app.toByteArray())
                put(sibling(path, "steam_settings/steam_appid.txt"), app.toByteArray())
                put(sibling(path, "steam_settings/configs.app.ini"), dlcConfiguration(request))
                put(sibling(path, "steam_settings/configs.user.ini"), "[user::general]\naccount_name=DroidDeck-Ex\nlanguage=$language\n".toByteArray())
            }
        }
    }
}

class DlcFixProvider(override val id: String, journal: FixJournal) : FileFixProvider(journal) {
    init { require(id in setOf("smokeapi", "creamapi", "uplay-r1", "uplay-r2")) }
    override val displayName = mapOf("smokeapi" to "SmokeAPI", "creamapi" to "CreamAPI", "uplay-r1" to "Uplay R1", "uplay-r2" to "Uplay R2").getValue(id)
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val app = appId(request)
        val dlcs = request.options["dlcIds"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(dlcs.all { it.matches(Regex("[0-9]+")) }) { "DLC ids must be comma-separated numbers" }
        val names = when (id) { "uplay-r1" -> setOf("uplay_r1_loader.dll"); "uplay-r2" -> setOf("upc_r2_loader.dll"); else -> setOf("steam_api.dll", "steam_api64.dll") }
        val targets = SafePaths.files(request.target.root).filter { it.name.lowercase() in names }
        require(targets.isNotEmpty()) { "No compatible DLL found" }
        return buildMap {
            targets.forEach { dll ->
                val path = relative(request.target.root, dll)
                val sourceName = when (id) { "smokeapi" -> if (dll.name.contains("64")) "smoke_api64.dll" else "smoke_api32.dll"; "uplay-r2" -> "UplayR2Unlocker.dll"; else -> dll.name }
                put(path, payload(request, sourceName))
                val backupPath = sibling(path, dll.name.substringBeforeLast('.') + "_o.dll")
                check(!SafePaths.resolve(request.target.root, backupPath).exists()) { "Existing DLL backup found; uninstall the previous tool first" }
                put(backupPath, dll.readBytes())
                val config = when (id) {
                    "creamapi" -> "cream_api.ini" to "[steam]\nappid=$app\nunlockall=false\norgapi=steam_api_o.dll\norgapi64=steam_api64_o.dll\nextraprotection=false\nforceoffline=false\n\n[steam_misc]\ndisableuserinterface=false\n\n[dlc]\n${dlcs.joinToString("\n") { "$it=DLC_$it" }}\n"
                    "smokeapi" -> "SmokeAPI.config.json" to buildJsonObject {
                        put("\$version", 4); put("logging", false); put("log_steam_http", false); put("default_app_status", "unlocked")
                        putJsonObject("override_app_status") {}; putJsonObject("override_dlc_status") {}; put("auto_inject_inventory", true)
                        putJsonArray("extra_inventory_items") {}; putJsonObject("extra_dlcs") { dlcs.forEach { putJsonObject(it) {} } }
                    }.toString()
                    else -> (if (id == "uplay-r1") "UplayR1Unlocker.jsonc" else "UplayR2Unlocker.jsonc") to "{\"logging\":false,\"lang\":\"default\",\"blacklist\":[]}"
                }
                put(sibling(path, config.first), config.second.toByteArray())
            }
        }
    }
    fun status(target: FixTarget): List<ToolOperation> = journal.history(target.gameId).filter { it.providerId == id && it.state != "ROLLED_BACK" }
}
