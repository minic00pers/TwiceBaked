package com.twicebaked.launcher

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and imports the game's saves as a zip.
 *
 * The game's user:// folder is the app's private filesDir, which nothing else can open. It
 * holds Brotato's saves and settings, Mod Loader's mod configs, and our achievement store
 * (Brotato's challenge completions). Steam sign-in is in shared_prefs, outside this folder,
 * so it never ends up in an export.
 */
object SaveTransfer {
    private const val MARKER = "twicebaked-saves.json"

    /**
     * Regenerated, diagnostic or Android's own; not worth carrying between devices, and
     * left in place on import. Paths are relative to filesDir.
     */
    private fun skipped(path: String) =
        path.substringBefore('/') in setOf("logs", "companion_assets", "mod_loader_cache.json", "profileInstalled") ||
            path.startsWith("profileinstaller") || path == "user/log.txt"

    fun defaultFileName(): String =
        "TwiceBaked-saves-${SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date())}.zip"

    /** Files that would be exported. */
    private fun saveFiles(root: File): List<File> =
        root.walk().filter { it.isFile && !skipped(it.relativeTo(root).invariantSeparatorsPath) }.toList()

    fun hasSaves(context: Context) = saveFiles(context.filesDir).isNotEmpty()

    fun export(context: Context, uri: Uri) {
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the selected location")
        out.use { writeZip(context.filesDir, it) }
    }

    /**
     * Replaces the saves on this device with the ones in [uri]. The current saves are first
     * written to save-backups/ in the app's shared folder.
     * Returns the backup file.
     */
    fun import(context: Context, uri: Uri): File? {
        if (gameRunning(context)) throw IOException("Close the game first, then import.")
        val root = context.filesDir
        // Read the whole zip before touching anything: a bad file must not cost the old saves.
        val entries = context.contentResolver.openInputStream(uri)?.use(::readZip)
            ?: throw IOException("Could not open the selected file")
        if (MARKER !in entries) throw IOException("That zip wasn't made by TwiceBaked's Export saves.")

        val backup = if (saveFiles(root).isNotEmpty()) {
            val dir = File(Paths(context).root, "save-backups").apply { mkdirs() }
            File(dir, "before-import-" + defaultFileName().removePrefix("TwiceBaked-saves-"))
                .also { f -> f.outputStream().use { writeZip(root, it) } }
        } else null

        saveFiles(root).forEach { it.delete() }
        val rootPath = root.canonicalPath + File.separator
        for ((name, bytes) in entries) {
            if (name == MARKER || skipped(name)) continue
            val target = File(root, name)
            if (!target.canonicalPath.startsWith(rootPath)) continue // no ../ escapes
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        return backup
    }

    private fun writeZip(root: File, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MARKER))
            zip.write(JSONObject().put("format", 1).put("exported", System.currentTimeMillis())
                .toString().toByteArray())
            zip.closeEntry()
            for (f in saveFiles(root)) {
                zip.putNextEntry(ZipEntry(f.relativeTo(root).invariantSeparatorsPath).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun readZip(input: InputStream): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val bytes = zip.readBytes()
                total += bytes.size
                if (total > 256L shl 20) throw IOException("That zip is too large to be a save backup.")
                entries[e.name] = bytes
            }
        }
        return entries
    }

    /** The game runs in its own ":game" process; it rewrites saves while it's open. */
    private fun gameRunning(context: Context): Boolean =
        context.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
            .any { it.processName == context.packageName + ":game" }
}
