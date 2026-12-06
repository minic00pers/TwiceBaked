package com.twicebaked.launcher

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/** Copies a user-picked Brotato.pck into TwiceBaked's game folder. */
object PckImport {
    /** Godot pack files start with the magic bytes "GDPC". */
    private val MAGIC = "GDPC".toByteArray()

    fun import(context: Context, uri: Uri, target: File) {
        val resolver = context.contentResolver
        resolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(4)
            if (input.read(head) != 4 || !head.contentEquals(MAGIC)) {
                throw IOException("That file isn't a Godot .pck. Pick Brotato.pck from the Steam install folder.")
            }
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".part")
            tmp.outputStream().use { out ->
                out.write(head)
                input.copyTo(out, bufferSize = 1 shl 20)
            }
            if (!tmp.renameTo(target)) throw IOException("Could not save ${target.name}")
        } ?: throw IOException("Could not open the selected file")
    }
}
