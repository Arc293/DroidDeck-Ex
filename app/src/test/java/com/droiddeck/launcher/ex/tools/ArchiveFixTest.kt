package com.droiddeck.launcher.ex.tools

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveFixTest {
    @get:Rule val temp = TemporaryFolder()

    private fun zip(vararg names: String) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { out ->
            for (name in names) {
                out.putNextEntry(ZipEntry(name))
                out.write("new".toByteArray())
                out.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    @Test fun previewIsReadOnlyAndRollbackSurvivesRestart() {
        val target = FixTarget("7", temp.newFolder())
        val backup = temp.newFolder()
        val journal = FixJournal(backup)
        val file = target.root.resolve("a")
        file.writeText("original")
        val fix = ArchiveFix.preview(zip("a", "data/b"), temp.root, target, journal, "ZIP", "")
        assertEquals("original", file.readText())
        assertFalse(target.root.resolve("data").exists())
        val op = journal.apply(target, fix.provider, fix.files)
        assertEquals("new", file.readText())
        val blocked = ArchiveFix.preview(zip("a"), temp.root, target, journal, "ZIP", "")
        assertTrue(blocked.conflicts.isNotEmpty())
        FixJournal(backup).rollback(target, op.operationId)
        assertEquals("original", file.readText())
        assertFalse(target.root.resolve("data/b").exists())
    }

    @Test fun rejectsTraversalAndWindowsAliases() {
        val target = FixTarget("7", temp.newFolder())
        val journal = FixJournal(temp.newFolder())
        for (input in listOf(zip("../escape"), zip("pkg/DLL", "pkg/dll"))) {
            assertThrows(java.io.IOException::class.java) {
                ArchiveFix.preview(input, temp.root, target, journal, "ZIP", "")
            }
        }
        assertTrue(journal.history().isEmpty())
    }
}
