package com.droiddeck.launcher.ex

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CleanDepotTest {
    @get:Rule val temp = TemporaryFolder()
    private val depot = CleanDepot(10, "linux", 11, "18446744073709551615")

    @Test fun canReopenOwnFolderButNotAReplacement() {
        val base = temp.newFolder()
        depot.claim(base)
        depot.claim(base)
        val folder = File(base, depot.path)
        assertTrue(folder.delete())
        assertThrows(IllegalStateException::class.java) { depot.claim(base) }
    }

    @Test fun refusesUnknownDirectoriesAndLinks() {
        val base = temp.newFolder()
        val folder = File(base, depot.path)
        assertTrue(folder.mkdirs())
        assertThrows(IllegalStateException::class.java) { depot.claim(base) }
        assertTrue(folder.delete())
        Files.createSymbolicLink(folder.toPath(), temp.newFolder().toPath())
        assertThrows(IllegalStateException::class.java) { depot.claim(base) }
    }

    @Test fun rejectsInvalidDestinations() {
        for (pin in listOf("1/2", "00", "0", "-1", "+1", "18446744073709551616")) {
            assertThrows(IllegalArgumentException::class.java) { depot.copy(manifest = pin) }
        }
    }
}
