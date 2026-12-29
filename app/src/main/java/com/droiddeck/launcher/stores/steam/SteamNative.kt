package com.droiddeck.launcher.stores.steam

object SteamNative {
    @JvmStatic external fun nativeInspectManifest(bytes: ByteArray, key: ByteArray, depotId: Int, manifestId: Long, root: String): String
    @JvmStatic external fun nativeSignIn(steamRootsJson: String, registryVdfPath: String, caBundlePath: String, stop: java.util.concurrent.atomic.AtomicBoolean?): String
    @JvmStatic external fun nativeSignOut()
    @JvmStatic external fun nativeSignOutIfIdle(): Boolean
    @JvmStatic external fun nativeLibrary(): String
    @JvmStatic external fun nativePlan(appId: Int, language: String, stop: java.util.concurrent.atomic.AtomicBoolean?): String
    @JvmStatic external fun nativeStartPinned(appId: Int, language: String, steamRoot: String, gameLibraryHost: String, gameLibraryGuest: String, libraryRootsJson: String, pins: String, journalDir: String, caBundlePath: String, maxWorkers: Int, processWorkers: Int, listener: Any): Long
    @JvmStatic external fun nativePlanFor(appId: Int, language: String, os: String, branch: String, stop: java.util.concurrent.atomic.AtomicBoolean?): String
    @JvmStatic external fun nativeExportSelected(appId: Int, language: String, os: String, branch: String, depot: Int, manifest: Long, targetDir: String, journalDir: String, caBundlePath: String, maxWorkers: Int, processWorkers: Int, listener: Any): Long
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeRelease(handle: Long)
    @JvmStatic external fun nativeUninstall(appId: Int, steamRoot: String, gameLibraryHost: String, gameLibraryGuest: String, libraryRootsJson: String): String
}
