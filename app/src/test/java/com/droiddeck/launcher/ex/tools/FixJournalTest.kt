package com.droiddeck.launcher.ex.tools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class FixJournalTest {
    @Test fun rejectedRollbackGuardLeavesAppliedFilesAndHistoryIntact() {
        val target = FixTarget("42", temp())
        val journal = FixJournal(temp(), beforeRollback = { error("launching") })
        val operation = journal.apply(target, "test", mapOf("game.dll" to byteArrayOf(1)))
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, operation.operationId) }
        assertArrayEquals(byteArrayOf(1), File(target.root, "game.dll").readBytes())
        assertEquals("APPLIED", journal.history("42").single().state)
    }

    private fun temp() = Files.createTempDirectory("fix-journal-test").toFile()
    @Test fun rollbackRestoresOriginalAndDeletesNewFilesAfterReopen() {
        val game = temp(); val storage = temp()
        File(game, "steam_api64.dll").writeText("original")
        val target = FixTarget("42", game)
        val receipt = FixJournal(storage).apply(target, "goldberg", mapOf(
            "steam_api64.dll" to "patched".toByteArray(), "steam_settings/config.ini" to "new".toByteArray()))
        assertEquals("patched", File(game, "steam_api64.dll").readText())
        FixJournal(storage).rollback(target, receipt.operationId)
        assertEquals("original", File(game, "steam_api64.dll").readText())
        assertFalse(File(game, "steam_settings/config.ini").exists())
        assertFalse(File(game, "steam_settings").exists())
    }
    @Test fun refusesTraversalAndSymlinkParentsBeforeAnyMutation() {
        val game = temp(); val outside = temp(); val journal = FixJournal(temp()); val target = FixTarget("42", game)
        Files.createSymbolicLink(File(game, "link").toPath(), outside.toPath())
        for (path in listOf("../escape.dll", "/absolute.dll", "C:/escape.dll", "link/escape.dll", "safe/../../escape")) {
            assertThrows(IllegalArgumentException::class.java) { journal.apply(target, "test", mapOf(path to byteArrayOf(1))) }
        }
        assertTrue(outside.listFiles()!!.isEmpty())
    }
    @Test fun refusesProviderConflictsAndRollbackOverExternalUpdates() {
        val target = FixTarget("42", temp()); val journal = FixJournal(temp())
        val first = journal.apply(target, "one", mapOf("steam_api.dll" to "first".toByteArray()))
        assertThrows(IllegalStateException::class.java) { journal.apply(target, "two", mapOf("steam_api.dll" to "second".toByteArray())) }
        File(target.root, "steam_api.dll").writeText("updated by Steam")
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, first.operationId) }
        assertEquals("updated by Steam", File(target.root, "steam_api.dll").readText())
    }
    @Test fun settingsTransferExcludesUnknownAndSecretFields() {
        val json = SettingsTransfer.export(mapOf("theme" to "dark", "refreshToken" to "secret", "apiKey" to "secret", "downloadConcurrency" to "2"))
        assertFalse(json.contains("secret"))
        assertEquals(mapOf("theme" to "dark", "downloadConcurrency" to "2"), SettingsTransfer.import(json))
        assertThrows(IllegalArgumentException::class.java) { SettingsTransfer.import("{\"version\":99,\"settings\":{}}") }
    }
    @Test fun saveRestoreRemovesOnlyNewFilesWithinSelectedFoldersAndCanBeRolledBack() {
        val target = FixTarget("43", temp()); val journal = FixJournal(temp()); val saves = SaveBackupService(temp(), journal)
        File(target.root, "saves").mkdir()
        File(target.root, "saves/slot.dat").writeText("saved")
        File(target.root, "game.exe").writeText("game")
        val id = saves.backup(target, listOf("saves"))
        File(target.root, "saves/slot.dat").writeText("later")
        File(target.root, "saves/new.dat").writeText("new")
        val restore = saves.restore(target, id)
        assertEquals("saved", File(target.root, "saves/slot.dat").readText())
        assertFalse(File(target.root, "saves/new.dat").exists())
        assertEquals("game", File(target.root, "game.exe").readText())
        journal.rollback(target, restore.operationId)
        assertEquals("later", File(target.root, "saves/slot.dat").readText())
        assertEquals("new", File(target.root, "saves/new.dat").readText())
    }
    @Test fun creamApiDeploysOriginalForwarderAndSelectedDlcConfigThenRollsBack() {
        val target = FixTarget("44", temp()); val journal = FixJournal(temp()); val payload = temp()
        File(target.root, "bin").mkdir()
        File(target.root, "bin/steam_api64.dll").writeText("original")
        File(payload, "steam_api64.dll").writeText("cream")
        val provider = DlcFixProvider("creamapi", journal)
        val request = FixRequest(target, payload, mapOf("dlcIds" to "45,46"))
        assertEquals(3, provider.preview(request).paths.size)
        val receipt = provider.apply(request)
        assertEquals("original", File(target.root, "bin/steam_api64_o.dll").readText())
        assertTrue(File(target.root, "bin/cream_api.ini").readText().contains("45=DLC_45"))
        provider.rollback(target, receipt.operationId)
        assertEquals("original", File(target.root, "bin/steam_api64.dll").readText())
        assertFalse(File(target.root, "bin/steam_api64_o.dll").exists())
    }
    @Test fun damagedBackupAbortsRollbackBeforeChangingAnyFile() {
        val target = FixTarget("45", temp()); val storage = temp(); val journal = FixJournal(storage)
        File(target.root, "one.dll").writeText("one"); File(target.root, "two.dll").writeText("two")
        val receipt = journal.apply(target, "test", mapOf("one.dll" to "patched one".toByteArray(), "two.dll" to "patched two".toByteArray()))
        File(storage, "${receipt.operationId}/backup/one.dll").writeText("corrupt")
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, receipt.operationId) }
        assertEquals("patched one", File(target.root, "one.dll").readText())
        assertEquals("patched two", File(target.root, "two.dll").readText())
    }
    @Test fun interruptedApplyRecoveryRefusesUnrecognizedFileContent() {
        val target = FixTarget("46", temp()); val storage = temp(); val journal = FixJournal(storage)
        File(target.root, "game.dll").writeText("original")
        val receipt = journal.apply(target, "test", mapOf("game.dll" to "patched".toByteArray()))
        val manifest = File(storage, "${receipt.operationId}/operation.json")
        manifest.writeText(manifest.readText().replace("APPLIED", "PREPARED"))
        File(target.root, "game.dll").writeText("external update")
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, receipt.operationId) }
        assertEquals("external update", File(target.root, "game.dll").readText())
    }
    @Test fun replacementAndRollbackPreserveFilePermissions() {
        val target = FixTarget("47", temp()); val journal = FixJournal(temp())
        val executable = File(target.root, "game.exe").apply { writeText("original") }
        val mode = java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")
        Files.setPosixFilePermissions(executable.toPath(), mode)
        val receipt = journal.apply(target, "test", mapOf("game.exe" to "replacement".toByteArray()))
        assertEquals(mode, Files.getPosixFilePermissions(executable.toPath()))
        journal.rollback(target, receipt.operationId)
        assertEquals(mode, Files.getPosixFilePermissions(executable.toPath()))
    }
    @Test fun importedPayloadRejectsLinksAndDlcRejectsConfigurationInjection() {
        val target = FixTarget("48", temp()); val journal = FixJournal(temp()); val payload = temp()
        val outside = File(temp(), "foreign.dll").apply { writeText("foreign") }
        Files.createSymbolicLink(File(payload, "steam_api.dll").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { ImportedFixProvider("online-fix", "Online Fix", journal).apply(FixRequest(target, payload)) }
        File(target.root, "steam_api.dll").writeText("original")
        assertThrows(IllegalArgumentException::class.java) {
            DlcFixProvider("creamapi", journal).apply(FixRequest(target, payload, mapOf("dlcIds" to "12\n[steam]\nunlockall=true")))
        }
        assertEquals("original", File(target.root, "steam_api.dll").readText())
        assertTrue(journal.history(target.gameId).isEmpty())
    }
    @Test fun rollbackCannotUseSameGameIdAgainstDifferentFolder() {
        val journal = FixJournal(temp()); val first = FixTarget("49", temp()); val second = FixTarget("49", temp())
        val receipt = journal.apply(first, "test", mapOf("game.dll" to "first".toByteArray()))
        File(second.root, "game.dll").writeText("second")
        assertThrows(IllegalStateException::class.java) { journal.rollback(second, receipt.operationId) }
        assertEquals("second", File(second.root, "game.dll").readText())
    }
}
