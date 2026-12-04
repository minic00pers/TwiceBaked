package com.retato.launcher.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Downloads Brotato from the signed-in account's own Steam depots.
 *
 * Uses JavaSteam's DepotDownloader: it picks the Windows depots (plus owned DLC depots),
 * fetches the manifest, verifies every chunk and resumes interrupted downloads.
 * It can't filter by file, so the whole Windows depot comes down (~380 MB): the Godot
 * engine .exe and Steam DLLs are unused on Android; only Brotato.pck is run.
 */
class GameDownloader(private val session: SteamSession, private val gameDir: File) {

    data class Progress(val file: String, val bytesDone: Long, val bytesTotal: Long)

    val pckFile get() = File(gameDir, "Brotato.pck")
    val isInstalled get() = pckFile.isFile && pckFile.length() > 0

    suspend fun download(onProgress: (Progress) -> Unit) = withContext(Dispatchers.IO) {
        gameDir.mkdirs()
        val licenses = session.licenses.await()
        DepotDownloader(
            session.client, licenses,
            androidEmulation = true, // pick Windows depots even though we run on Android
        ).use { dl ->
            dl.addListener(object : IDownloadListener {
                override fun onFileCompleted(depotId: Int, fileName: String, depotPercentComplete: Float) =
                    onProgress(Progress(fileName, (depotPercentComplete * 10).toLong(), 1000))

                override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) =
                    onProgress(Progress("depot $depotId", (depotPercentComplete * 10).toLong(), 1000))

                override fun onDownloadFailed(item: DownloadItem, error: Throwable) {}
            })
            dl.add(AppItem(BROTATO_APP_ID, installDirectory = gameDir.absolutePath, os = "windows"))
            dl.finishAdding()
            dl.getCompletion().await()
        }
        check(isInstalled) { "Download finished but Brotato.pck is missing" }
    }
}
