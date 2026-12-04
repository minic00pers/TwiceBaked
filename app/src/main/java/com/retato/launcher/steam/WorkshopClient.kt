package com.retato.launcher.steam

import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.*
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.PubFileItem
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

/**
 * Browse and download Brotato Steam Workshop items through Steam's PublishedFile service
 * (authenticated as the signed-in user — no Web API key needed).
 *
 * Mods land in files/mods/<publishedfileid>/ as the .zip the uploader published, which is
 * what Godot Mod Loader expects. ModManager handles enable/disable and load order.
 */
class WorkshopClient(private val session: SteamSession, private val modsDir: File) {

    enum class Sort(val queryType: Int) {
        // EPublishedFileQueryType values
        Trending(3), MostSubscribed(9), Recent(1), TopRated(0)
    }

    data class Item(
        val id: Long,
        val title: String,
        val description: String,
        val previewUrl: String,
        val subscriptions: Long,
        val sizeBytes: Long,
        val timeUpdated: Long,
        val tags: List<String>,
        val manifestId: Long,   // hcontent_file
        val fileUrl: String,    // legacy single-file items
        val fileName: String,
    )

    data class Page(val items: List<Item>, val nextCursor: String?, val total: Int)

    private val service get() = session.unified.createService(PublishedFile::class.java)

    suspend fun query(
        sort: Sort = Sort.Trending,
        search: String = "",
        tags: List<String> = emptyList(),
        cursor: String = "*",
        pageSize: Int = 30,
    ): Page {
        val req = CPublishedFile_QueryFiles_Request.newBuilder()
            .setAppid(BROTATO_APP_ID)
            .setQueryType(sort.queryType)
            .setCursor(cursor)
            .setNumperpage(pageSize)
            .setSearchText(search)
            .addAllRequiredtags(tags)
            .setDays(if (sort == Sort.Trending) 7 else 0)
            .setReturnPreviews(true)
            .setReturnTags(true)
            .setReturnShortDescription(true)
            .setReturnMetadata(true)
            .build()
        val resp = service.queryFiles(req).toFuture().await().body.build()
        return Page(
            items = resp.publishedfiledetailsList.map(::toItem),
            nextCursor = resp.nextCursor.takeIf { it.isNotEmpty() && it != cursor },
            total = resp.total,
        )
    }

    suspend fun details(ids: List<Long>): List<Item> {
        val req = CPublishedFile_GetDetails_Request.newBuilder()
            .addAllPublishedfileids(ids)
            .setIncludetags(true)
            .setShortDescription(false)
            .build()
        return service.getDetails(req).toFuture().await().body.build()
            .publishedfiledetailsList.map(::toItem)
    }

    /** Downloads (or updates) one item. Returns the folder it was written to. */
    suspend fun download(item: Item, onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(modsDir, item.id.toString()).apply { mkdirs() }
        if (item.manifestId != 0L) {
            // Modern UGC: JavaSteam's DepotDownloader resolves and fetches the item.
            DepotDownloader(session.client, session.licenses.await()).use { dl ->
                dl.addListener(object : IDownloadListener {
                    override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) =
                        onProgress((depotPercentComplete * 10).toLong(), 1000)
                })
                dl.add(PubFileItem(BROTATO_APP_ID, item.id, installDirectory = dir.absolutePath))
                dl.finishAdding()
                dl.getCompletion().await()
            }
        } else if (item.fileUrl.isNotEmpty()) {
            val out = File(dir, item.fileName.ifEmpty { "${item.id}.zip" }.substringAfterLast('/'))
            URL(item.fileUrl).openStream().use { input -> out.outputStream().use { input.copyTo(it) } }
            onProgress(out.length(), out.length())
        } else error("Workshop item ${item.id} has no downloadable content")
        File(dir, ".timeupdated").writeText(item.timeUpdated.toString())
        dir
    }

    /** IDs of installed items whose Workshop version is newer than ours. */
    suspend fun outdated(): List<Item> {
        val installed = modsDir.listFiles().orEmpty().mapNotNull { it.name.toLongOrNull() }
        if (installed.isEmpty()) return emptyList()
        return details(installed).filter { item ->
            val local = File(modsDir, "${item.id}/.timeupdated").takeIf { it.isFile }
                ?.readText()?.toLongOrNull() ?: 0
            item.timeUpdated > local
        }
    }

    private fun toItem(d: PublishedFileDetails) = Item(
        id = d.publishedfileid,
        title = d.title,
        description = d.shortDescription.ifEmpty { d.fileDescription },
        previewUrl = d.previewUrl,
        subscriptions = d.subscriptions.toLong(),
        sizeBytes = d.fileSize,
        timeUpdated = d.timeUpdated.toLong(),
        tags = d.tagsList.map { it.tag },
        manifestId = d.hcontentFile,
        fileUrl = d.fileUrl,
        fileName = d.filename,
    )
}
