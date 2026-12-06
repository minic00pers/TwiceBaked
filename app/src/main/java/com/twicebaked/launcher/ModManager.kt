package com.twicebaked.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Installed mods: enable/disable, order, and building the folder Godot Mod Loader reads.
 *
 * Godot Mod Loader orders mods itself from the dependencies / load_before fields in each
 * mod's manifest.json; our order is only a tie-breaker (zip names are prefixed with it).
 */
class ModManager(context: Context) {
    private val paths = Paths(context)
    private val stateFile = File(paths.workshopDir, "modlist.json")

    data class InstalledMod(
        val workshopId: Long,
        val zip: File,
        val name: String,       // from manifest.json "name"
        val namespace: String,  // from manifest.json "namespace"
        val version: String,
        var enabled: Boolean,
    )

    fun installed(): List<InstalledMod> {
        val saved = load()
        val mods = paths.workshopDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.toLongOrNull() != null }
            .mapNotNull { dir ->
                val zip = dir.walk().firstOrNull { it.extension.equals("zip", true) } ?: return@mapNotNull null
                val manifest = readManifest(zip)
                InstalledMod(
                    workshopId = dir.name.toLong(),
                    zip = zip,
                    name = manifest?.optString("name") ?: zip.nameWithoutExtension,
                    namespace = manifest?.optString("namespace").orEmpty(),
                    version = manifest?.optString("version_number").orEmpty(),
                    enabled = saved.enabled[dir.name.toLong()] ?: true,
                )
            }
        return mods.sortedBy { saved.order.indexOf(it.workshopId).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    }

    fun save(mods: List<InstalledMod>) {
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(JSONObject().apply {
            put("order", JSONArray(mods.map { it.workshopId }))
            put("enabled", JSONObject().apply { mods.forEach { put(it.workshopId.toString(), it.enabled) } })
        }.toString())
    }

    fun uninstall(id: Long) {
        File(paths.workshopDir, id.toString()).deleteRecursively()
    }

    /**
     * Rebuilds the folder Godot Mod Loader reads with our companion mod plus exactly the
     * enabled mods.
     *
     * The loader only loads workshop folders whose names appear in Steam.getSubscribedItems(),
     * and real Workshop IDs (~3 billion) don't fit the 32-bit ints Godot 3's JNI can return.
     * So each mod gets a small alias folder: 1 = companion, 2..N = enabled mods in our order.
     * The Steam stub reports those folder names (see GameActivity / SteamBridge).
     * Mod Loader itself orders mods from their manifests; our order is only a tie-breaker.
     */
    fun prepareForLaunch() {
        if (!paths.steamDataJson.isFile) {
            paths.steamDataJson.parentFile?.mkdirs()
            paths.steamDataJson.writeText("""{ "app_id": "1942280" }""")
        }
        val dir = paths.loaderWorkshop.apply { deleteRecursively(); mkdirs() }
        val zips = buildList {
            if (paths.companionModZip.isFile) add(paths.companionModZip)
            installed().filter { it.enabled }.forEach { add(it.zip) }
        }
        zips.forEachIndexed { i, zip -> zip.copyTo(File(dir, "${i + 1}/${zip.name}")) }
    }

    /** Mod zips hold <namespace>-<name>/manifest.json under mods-unpacked/. */
    private fun readManifest(zip: File): JSONObject? = runCatching {
        ZipFile(zip).use { z ->
            val entry = z.entries().asSequence().firstOrNull { it.name.endsWith("manifest.json") }
                ?: return null
            JSONObject(z.getInputStream(entry).bufferedReader().readText())
        }
    }.getOrNull()

    private data class Saved(val order: List<Long>, val enabled: Map<Long, Boolean>)

    private fun load(): Saved = runCatching {
        val o = JSONObject(stateFile.readText())
        val order = o.getJSONArray("order").let { a -> List(a.length()) { a.getLong(it) } }
        val en = o.getJSONObject("enabled").let { e -> e.keys().asSequence().associate { it.toLong() to e.getBoolean(it) } }
        Saved(order, en)
    }.getOrDefault(Saved(emptyList(), emptyMap()))
}
