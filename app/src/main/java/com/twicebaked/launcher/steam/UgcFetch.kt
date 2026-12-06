package com.twicebaked.launcher.steam

import android.util.Log
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.cdn.Client
import `in`.dragonbra.javasteam.steam.cdn.Server
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import `in`.dragonbra.javasteam.types.DepotManifest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import java.io.File
import java.io.RandomAccessFile

/**
 * Downloads one Workshop item's content: depot <appid> at manifest <hcontent_file>, the way
 * upstream DepotDownloader handles "Community" items.
 *
 * Exists because JavaSteam-depotdownloader 1.8.0 can't: PubFileItem misreads file_type 0
 * and never completes, AppItem rejects depot <appid> ("not listed for app"), and UgcItem
 * uses a UFS request Steam no longer answers. Workshop mods are small, so this is a plain
 * sequential fetch: depot key → manifest request code → manifest → chunks.
 */
object UgcFetch {
    private const val TAG = "TwiceBaked.Workshop"

    suspend fun download(
        session: SteamSession,
        appId: Int,
        manifestId: Long,
        targetDir: File,
        onProgress: (Long, Long) -> Unit,
    ) = coroutineScope {
        val depotId = appId // Workshop content lives in the app's own depot id
        val key = session.apps.getDepotDecryptionKey(depotId, appId).toFuture().await()
        check(key.result == EResult.OK) { "No depot key for Workshop content (${key.result})" }

        val content = session.client.getHandler(SteamContent::class.java)!!
        val servers = content.getServersForSteamPipe(null, null, this).await()
            .filter { !it.steamChinaOnly && (it.type == "SteamCache" || it.type == "CDN") }
            .sortedBy { it.weightedLoad }
        check(servers.isNotEmpty()) { "No Steam content servers available" }

        val requestCode = content.getManifestRequestCode(depotId, appId, manifestId, "public", null, this).await()

        Client(session.client).use { cdn ->
            val manifest = firstWorking(servers) { server ->
                cdn.downloadManifestFuture(depotId, manifestId, requestCode, server, key.depotKey).await()
            }
            if (manifest.filenamesEncrypted) manifest.decryptFilenames(key.depotKey)
            writeFiles(cdn, servers, depotId, key.depotKey, manifest, targetDir, onProgress)
        }
    }

    private suspend fun writeFiles(
        cdn: Client, servers: List<Server>, depotId: Int, depotKey: ByteArray,
        manifest: DepotManifest, targetDir: File, onProgress: (Long, Long) -> Unit,
    ) {
        val total = manifest.files.sumOf { it.totalSize }
        var done = 0L
        for (file in manifest.files) {
            val out = File(targetDir, file.fileName.replace('\\', '/'))
            // Never write outside the item folder, whatever the manifest says.
            require(out.canonicalPath.startsWith(targetDir.canonicalPath + File.separator)) {
                "Unsafe path in Workshop manifest: ${file.fileName}"
            }
            if (EDepotFileFlag.Directory in file.flags) { out.mkdirs(); continue }
            out.parentFile?.mkdirs()
            RandomAccessFile(out, "rw").use { raf ->
                raf.setLength(file.totalSize)
                for (chunk in file.chunks) {
                    val buf = ByteArray(chunk.uncompressedLength)
                    val n = firstWorking(servers) { server ->
                        cdn.downloadDepotChunkFuture(depotId, chunk, server, buf, depotKey).await()
                    }
                    raf.seek(chunk.offset)
                    raf.write(buf, 0, n)
                    done += n
                    onProgress(done, total)
                }
            }
            Log.d(TAG, "  ${file.fileName} (${file.totalSize} bytes)")
        }
    }

    /** Tries [block] on each server until one succeeds. */
    private suspend fun <T> firstWorking(servers: List<Server>, block: suspend (Server) -> T): T {
        var last: Exception? = null
        for (server in servers.take(5)) {
            try { return block(server) } catch (e: Exception) {
                Log.w(TAG, "content server ${server.host} failed: ${e.message}")
                last = e
            }
        }
        throw last ?: IllegalStateException("No content server worked")
    }
}
