package com.droiddeck.launcher.ex.tools

import com.droiddeck.launcher.ex.hubcap.HubcapArchive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files

internal class ArchiveFix(val provider: String, val files: Map<String, ByteArray>, val conflicts: List<String>) {
    companion object {
        fun preview(input: InputStream, cache: File, target: FixTarget, journal: FixJournal, provider: String, dlc: String): ArchiveFix {
            val buffer = ByteArrayOutputStream()
            val block = ByteArray(65536)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                require(buffer.size() + n <= HubcapArchive.MAX_DOWNLOAD_BYTES) { "ZIP exceeds 64 MiB" }
                buffer.write(block, 0, n)
            }
            val archive = HubcapArchive.read(buffer.toByteArray())
            val changes = if (provider == "ZIP" || provider == "CrakFiles") archive else {
                val tool = if (provider == "goldberg") GoldbergProvider(journal) { error("Missing payload") }
                    else DlcFixProvider(provider, journal)
                val dir = Files.createTempDirectory(cache.toPath(), "preview").toFile()
                try {
                    for ((name, bytes) in archive) {
                        val dest = SafePaths.resolve(dir, name)
                        dest.parentFile!!.mkdirs()
                        dest.writeBytes(bytes)
                    }
                    tool.changes(FixRequest(target, dir, mapOf("dlcIds" to dlc))).mapValues { requireNotNull(it.value) }
                } finally { dir.deleteRecursively() }
            }
            changes.keys.forEach { SafePaths.resolve(target.root, it) }
            return ArchiveFix(provider, changes, journal.conflicts(target, provider, changes.keys))
        }
    }
}
