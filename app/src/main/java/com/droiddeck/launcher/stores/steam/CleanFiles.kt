package com.droiddeck.launcher.stores.steam

import android.content.Context
import com.droiddeck.launcher.ex.CleanDepot
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadQueue
import com.droiddeck.launcher.stores.download.SavedQueue
import org.json.JSONObject
import java.io.File

internal object CleanFiles {
    fun resume(context: Context, job: JSONObject) {
        val selection = CleanDepot(job.getInt("cleanApp"), job.getString("os"), job.getInt("depot"), job.getString("manifest"))
        val external = job.getBoolean("external")
        check(root(context, external).canonicalPath == job.getString("root")) { "Original storage unavailable" }
        enqueue(context, selection, job.getString("label"), external)
    }

    fun root(context: Context, external: Boolean) =
        if (external) requireNotNull(context.getExternalFilesDir(null)) else context.filesDir

    fun enqueue(context: Context, selection: CleanDepot, label: String, external: Boolean) {
        val app = context.applicationContext
        val (appId, os, depot, manifest) = selection
        val base = root(app, external)
        val folder = File(base, selection.path)
        val entry = DownloadEntry(Store.STEAM, selection.id, label, location = folder.path, origin = "steam:$appId")
        val job = JSONObject().put("cleanApp", appId).put("os", os).put("label", label)
            .put("depot", depot).put("manifest", manifest).put("external", external).put("root", base.canonicalPath)
        DownloadQueue.enqueue(app, entry, { SavedQueue.rememberJob(app, entry.key, job) }) {
            SteamExportJob(app, appId, os, "public", folder, starting = {
                selection.claim(base)
            }, depot = depot, manifest = manifest.toULong().toLong())
        }
    }
}
