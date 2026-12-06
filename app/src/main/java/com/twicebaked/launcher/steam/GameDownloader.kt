package com.twicebaked.launcher.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import android.util.Log
import java.io.File

/**
 * Downloads Brotato from the signed-in account's own Steam depots.
 *
 * Uses JavaSteam's DepotDownloader: it picks the Windows depots (plus owned DLC depots),
 * fetches the manifest, verifies every chunk and resumes interrupted downloads.
 * It can't filter by file, so the whole Windows depot comes down (~380 MB): the Godot
 * engine .exe and Steam DLLs are unused on Android; only Brotato.pck is run.
 */
class GameDownloader(private val session: SteamSession, private val paths: com.twicebaked.launcher.Paths) {
    private val gameDir get() = paths.gameDir

    data class Progress(val file: String, val bytesDone: Long, val bytesTotal: Long)

    val pckFile get() = paths.pck

    /** Complete download or import; a pck copied in by hand (no download state) counts too. */
    val isInstalled get() =
        pckFile.isFile && pckFile.length() > 0 && (paths.gameComplete.isFile || !paths.depotState.exists())

    /** Branch and build of the files on disk; null for imports and pre-branch downloads. */
    val installedBuild get() = InstalledBuild.load(paths.installedBuild)

    /**
     * Downloads [branch] (or updates / switches the files already there: DepotDownloader
     * diffs against what's on disk and only fetches changed chunks).
     */
    suspend fun download(branch: String, buildId: Long, onProgress: (Progress) -> Unit) = withContext(Dispatchers.IO) {
        gameDir.mkdirs()
        // No completion marker = the last download didn't finish. DepotDownloader saves the
        // manifest before chunks land and then skips the depot as "up to date", leaving
        // zero-filled files. Drop its state so it re-checks the files against the manifest
        // (chunks already on disk are kept).
        if (!paths.gameComplete.isFile) paths.depotState.deleteRecursively()
        paths.gameComplete.delete()
        paths.installedBuild.delete()
        val licenses = session.licenses.await()
        DepotDownloader(
            session.client, licenses,
            debug = com.twicebaked.launcher.BuildConfig.DEBUG,
            androidEmulation = true, // pick Windows depots even though we run on Android
        ).use { dl ->
            var failure: Throwable? = null
            dl.addListener(object : IDownloadListener {
                // depotPercentComplete is a fraction, 0..1.
                override fun onFileCompleted(depotId: Int, fileName: String, depotPercentComplete: Float) {
                    Log.i(TAG, "depot $depotId: ${fileName.substringAfterLast('/')} done (${"%.1f".format(depotPercentComplete * 100)}%)")
                    onProgress(Progress(fileName.substringAfterLast('/'), (depotPercentComplete * 1000).toLong(), 1000))
                }

                override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) =
                    onProgress(Progress("depot $depotId", (depotPercentComplete * 1000).toLong(), 1000))

                override fun onDownloadFailed(item: DownloadItem, error: Throwable) {
                    Log.e(TAG, "download item failed: $item", error)
                    failure = error
                }
            })
            // verify: re-hash files already on disk rather than trusting their size.
            dl.add(AppItem(BROTATO_APP_ID, branch = branch, installDirectory = gameDir.absolutePath, os = "windows", verify = true))
            dl.finishAdding()
            dl.getCompletion().await()
            failure?.let { throw it }
        }
        check(pckFile.isFile && pckFile.length() > 0) { "Download finished but Brotato.pck is missing" }
        paths.gameComplete.createNewFile()
        InstalledBuild(branch, buildId, System.currentTimeMillis()).save(paths.installedBuild)
        Log.i(TAG, "Brotato.pck: ${pckFile.length()} bytes")
    }

    private companion object { const val TAG = "TwiceBaked.Download" }
}
