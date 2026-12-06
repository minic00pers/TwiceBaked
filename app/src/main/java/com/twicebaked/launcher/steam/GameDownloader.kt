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

    /**
     * [fraction] is 0..1 for the depot being downloaded, or null while there's nothing to
     * measure yet (connecting, fetching the manifest, checking files on disk).
     * [downloadedBytes] counts what came over the network so far.
     */
    data class Progress(val stage: String, val fraction: Float?, val downloadedBytes: Long = 0)

    val pckFile get() = paths.pck

    /**
     * Complete download or import; a pck copied in by hand (no download state) counts too.
     * The pck must also look real: an interrupted download leaves it zero-filled.
     */
    val isInstalled get() =
        (paths.gameComplete.isFile || !paths.depotState.exists()) && looksComplete(pckFile)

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
        // Same if the marker is there but the pck isn't really complete (releases up to
        // 0.1.0 could write the marker over a zero-filled pck).
        if (!paths.gameComplete.isFile || !looksComplete(pckFile)) paths.depotState.deleteRecursively()
        paths.gameComplete.delete()
        paths.installedBuild.delete()
        onProgress(Progress("Connecting to Steam", null))
        val licenses = session.licenses.await()
        // compressedBytes in onChunkCompleted is the depot's running total, not this chunk's.
        val downloadedPerDepot = java.util.concurrent.ConcurrentHashMap<Int, Long>()
        fun downloaded() = downloadedPerDepot.values.sum()
        DepotDownloader(
            session.client, licenses,
            debug = com.twicebaked.launcher.BuildConfig.DEBUG,
            androidEmulation = true, // pick Windows depots even though we run on Android
            // The defaults (8 downloads, 8 decompressions in flight) fill a 192 MB heap and
            // get the app killed on older handhelds; keep them only where memory allows.
            maxDownloads = if (lowMemory) 4 else 8,
            maxDecompress = if (lowMemory) 2 else 8,
        ).use { dl ->
            var failure: Throwable? = null
            dl.addListener(object : IDownloadListener {
                // depotPercentComplete is a fraction, 0..1.
                override fun onFileCompleted(depotId: Int, fileName: String, depotPercentComplete: Float) {
                    Log.i(TAG, "depot $depotId: ${fileName.substringAfterLast('/')} done (${"%.1f".format(depotPercentComplete * 100)}%)")
                    onProgress(Progress(depotName(depotId), depotPercentComplete, downloaded()))
                }

                override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) {
                    downloadedPerDepot.merge(depotId, compressedBytes, ::maxOf)
                    onProgress(Progress(depotName(depotId), depotPercentComplete, downloaded()))
                }

                override fun onDownloadFailed(item: DownloadItem, error: Throwable) {
                    Log.e(TAG, "download item failed: $item", error)
                    failure = error
                }
            })
            // verify: re-hash files already on disk rather than trusting their size.
            dl.add(AppItem(BROTATO_APP_ID, branch = branch, installDirectory = gameDir.absolutePath, os = "windows", verify = true))
            dl.finishAdding()
            onProgress(Progress("Checking game files", null))
            dl.getCompletion().await()
            failure?.let { throw it }
        }
        if (!looksComplete(pckFile)) {
            // Don't trust DepotDownloader's saved state next time: re-check every file.
            paths.depotState.deleteRecursively()
            error("Brotato.pck didn't download completely. Tap Download to try again.")
        }
        paths.gameComplete.createNewFile()
        InstalledBuild(branch, buildId, System.currentTimeMillis()).save(paths.installedBuild)
        Log.i(TAG, "Brotato.pck: ${pckFile.length()} bytes")
    }

    private fun depotName(depotId: Int) = when (depotId) {
        BROTATO_DEPOT -> "Brotato"
        else -> "DLC"
    }

    private companion object {
        const val TAG = "TwiceBaked.Download"
        const val BROTATO_DEPOT = 1942281

        /** Under 6 GB of RAM (the Retroid Pocket Flip has 4 GB; the AYN Thor 8 GB or more). */
        val lowMemory: Boolean by lazy {
            val kb = runCatching {
                File("/proc/meminfo").useLines { lines ->
                    lines.first { it.startsWith("MemTotal:") }.filter(Char::isDigit).toLong()
                }
            }.getOrNull()
            kb != null && kb < 6L * 1024 * 1024
        }

        /**
         * A Godot 3 pack starts with "GDPC". DepotDownloader creates files at full size before
         * any data arrives, so also require the file to really occupy its size on disk (an
         * untouched preallocation is sparse: ~0 blocks).
         */
        fun looksComplete(pck: File): Boolean {
            if (!pck.isFile || pck.length() < 16) return false
            val magic = ByteArray(4)
            val read = runCatching { pck.inputStream().use { it.read(magic) } }.getOrDefault(-1)
            if (read != 4 || String(magic, Charsets.US_ASCII) != "GDPC") return false
            val allocated = runCatching { android.system.Os.stat(pck.path).st_blocks * 512 }.getOrNull()
            return allocated == null || allocated >= pck.length() * 9 / 10
        }
    }
}
