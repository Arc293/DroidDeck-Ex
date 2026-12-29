package com.droiddeck.launcher.ex

import java.io.File
import java.nio.file.Files

internal data class CleanDepot(val appId: Int, val os: String, val depot: Int, val manifest: String) {
    init {
        require(appId > 0 && depot > 0 && os in listOf("windows", "linux", "macos"))
        require(manifest.toULong() > 0uL && manifest.toULong().toString() == manifest)
    }
    val id = "clean-$appId-$depot-$manifest"
    val path = "clean-files/$appId/depot_$depot/$manifest"

    fun claim(base: File) {
        val folder = File(base, path)
        check(folder.canonicalFile == File(base.canonicalFile, path))
        val marker = File(folder.parentFile, ".$manifest.owner")
        check(!Files.isSymbolicLink(marker.toPath()))
        if (!folder.exists()) {
            check(!marker.exists()) { "Original download folder missing" }
            check(folder.mkdirs())
            check(marker.createNewFile())
            marker.writeText(id)
        }
        check(folder.isDirectory && marker.isFile && marker.length() < 128 && marker.readText() == id) {
            "Unrecognized clean files folder"
        }
    }
}
