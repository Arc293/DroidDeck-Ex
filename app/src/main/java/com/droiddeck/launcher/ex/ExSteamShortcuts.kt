package com.droiddeck.launcher.ex

import android.content.Context
import com.droiddeck.launcher.ex.hubcap.HubcapRepository
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.session.SessionPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object ExSteamShortcuts {
    fun listing(context: Context, sessionDir: File): File? {
        val ids = HubcapRepository.get(context).registeredIds()
        if (ids.isEmpty()) return null
        val arch = SessionPrefs.steamClientArch(context)
        val cache = File(SessionPrefs.steamRoot(context, arch), "appcache/librarycache")
        val rows = JSONArray()
        for (game in Library.steamGames(context, arch = arch, onlyAppIds = ids, withShared = false)) {
            if (game.appId !in ids || game.gameFiles?.isDirectory != true || game.addedShortcutOrigin != null) continue
            val header = Library.steamCacheImage(cache, game.appId, listOf("header.jpg", "header.png"))
            val art = JSONObject()
            for ((key, file) in listOf("p" to game.art, "hero" to game.hero, "header" to (header ?: game.hero),
                "logo" to game.logo, "icon" to (game.icon ?: game.art))) {
                if (file != null && file.isFile) art.put(key, file.absolutePath)
            }
            rows.put(JSONObject().put("id", game.appId).put("name", game.name).put("art", art))
        }
        return File(sessionDir, "ex-shortcuts.json").apply { writeText(rows.toString()) }
    }
}
