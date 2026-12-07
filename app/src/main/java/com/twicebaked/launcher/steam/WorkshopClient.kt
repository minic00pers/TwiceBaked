package com.twicebaked.launcher.steam

import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.*
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import android.util.Log
import com.twicebaked.launcher.ModManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URL

/**
 * Browse and download Brotato Steam Workshop items through Steam's PublishedFile service
 * (authenticated as the signed-in user — no Web API key needed).
 *
 * Mods land in files/workshop/<publishedfileid>/ as the .zip the uploader published, which is
 * what Godot Mod Loader expects. ModManager handles enable/disable and load order.
 *
 * Installs run in this object's own scope (not a screen's), so leaving the Mods screen
 * doesn't cancel them; the UI just observes [installs].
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

    sealed interface Install {
        data class Running(val fraction: Float) : Install
        data object Done : Install
        data class Failed(val reason: String) : Install
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadLock = Mutex() // one DepotDownloader at a time on the shared connection
    private val _installs = MutableStateFlow<Map<Long, Install>>(emptyMap())
    val installs: StateFlow<Map<Long, Install>> = _installs

    /** Starts installing [item] in the background (no-op if it's already running). */
    fun install(item: Item, onInstalled: () -> Unit = {}) {
        if (_installs.value[item.id] is Install.Running) return
        _installs.update { it + (item.id to Install.Running(0f)) }
        scope.launch {
            val result = runCatching {
                downloadLock.withLock {
                    download(item) { done, total ->
                        val f = if (total > 0) done / total.toFloat() else 0f
                        _installs.update { it + (item.id to Install.Running(f)) }
                    }
                }
            }
            result.onSuccess {
                Log.i(TAG, "installed ${item.id} (${item.title}): ${it.list()?.joinToString()}")
                _installs.update { m -> m + (item.id to Install.Done) }
                onInstalled()
            }.onFailure { e ->
                Log.e(TAG, "install ${item.id} (${item.title}) failed", e)
                _installs.update { m -> m + (item.id to Install.Failed(e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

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
            // Steam only applies search_text with the RankedByTextSearch query type (12).
            .setQueryType(if (search.isNotBlank()) QUERY_TEXT_SEARCH else sort.queryType)
            .setCursor(cursor)
            .setNumperpage(pageSize)
            .setSearchText(search.trim())
            .addAllRequiredtags(tags)
            .setDays(if (sort == Sort.Trending && search.isBlank()) 7 else 0)
            .setReturnPreviews(true)
            .setReturnTags(true)
            .setReturnShortDescription(true)
            .setReturnMetadata(true)
            .build()
        val resp = service.queryFiles(req).toFuture().await().body.build()
        Log.d(TAG, "query type=${req.queryType} search='${req.searchText}' -> ${resp.publishedfiledetailsCount} of ${resp.total}")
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

    /**
     * Downloads (or updates) one item. Returns the folder it was written to.
     *
     * Downloads into a separate folder and swaps it in only once complete, so a failed update
     * keeps the old version, and an update whose zip has a new file name doesn't leave the
     * old zip behind.
     */
    suspend fun download(item: Item, onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val target = File(modsDir, item.id.toString())
        val dir = File(modsDir, "${item.id}.part").apply { deleteRecursively(); mkdirs() }
        try {
            Log.i(TAG, "downloading ${item.id} (${item.title}), manifest=${item.manifestId}, url=${item.fileUrl.isNotEmpty()}")
            if (item.manifestId != 0L) {
                // Modern UGC: depot <appid> at manifest <hcontent_file>. JavaSteam's DepotDownloader
                // can't fetch these in 1.8.0 (see UgcFetch), so download them directly.
                UgcFetch.download(session, BROTATO_APP_ID, item.manifestId, dir, onProgress)
            } else if (item.fileUrl.isNotEmpty()) {
                val out = File(dir, item.fileName.ifEmpty { "${item.id}.zip" }.substringAfterLast('/'))
                URL(item.fileUrl).openStream().use { input -> out.outputStream().use { input.copyTo(it) } }
                onProgress(out.length(), out.length())
            } else error("Workshop item ${item.id} has no downloadable content")
            check(dir.walk().any { it.extension.equals("zip", true) }) { "No mod .zip in the downloaded files" }
            File(dir, ".timeupdated").writeText(item.timeUpdated.toString())
            target.deleteRecursively()
            if (!dir.renameTo(target)) error("Could not move the downloaded mod into place")
            target
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Installed Workshop items whose Workshop version is newer than ours. */
    suspend fun outdated(): List<Item> {
        val installed = modsDir.listFiles().orEmpty().mapNotNull { it.name.toLongOrNull() }
            .filter { it >= ModManager.IMPORTED_ID_LIMIT } // imported zips aren't on the Workshop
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

    private companion object {
        const val TAG = "TwiceBaked.Workshop"
        const val QUERY_TEXT_SEARCH = 12 // k_PublishedFileQueryType_RankedByTextSearch
    }
}
