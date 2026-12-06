package com.twicebaked.launcher.steam

import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import kotlinx.coroutines.future.await
import org.json.JSONObject
import java.io.File

/** A Steam branch of Brotato ("public" is the normal release). */
data class Branch(
    val name: String,
    val buildId: Long,
    val description: String,
    val timeUpdated: Long,
    val passwordRequired: Boolean,
)

object Branches {
    const val PUBLIC = "public"

    /** Branches listed in the app's PICS info, "public" first, then newest first. */
    suspend fun list(session: SteamSession): List<Branch> {
        val tokens = session.apps.picsGetAccessTokens(BROTATO_APP_ID, null).toFuture().await()
        val request = PICSRequest(BROTATO_APP_ID, tokens.appTokens[BROTATO_APP_ID] ?: 0L)
        val info = session.apps.picsGetProductInfo(listOf(request), emptyList()).toFuture().await()
        val app = info.results.firstNotNullOfOrNull { it.apps[BROTATO_APP_ID] } ?: return emptyList()
        return app.keyValues["depots"]["branches"].children.map { b ->
            Branch(
                name = b.name.orEmpty(),
                buildId = b["buildid"].asLong(0),
                description = b["description"].value.orEmpty(),
                timeUpdated = b["timeupdated"].asLong(0),
                passwordRequired = b["pwdrequired"].asInteger(0) != 0,
            )
        }.sortedWith(compareBy<Branch> { it.name != PUBLIC }.thenByDescending { it.timeUpdated })
    }
}

/** What's on disk: written after a download completes (see GameDownloader). */
data class InstalledBuild(val branch: String, val buildId: Long, val installedAt: Long) {
    fun save(file: File) = file.writeText(
        JSONObject().put("branch", branch).put("buildid", buildId).put("installed_at", installedAt).toString()
    )

    companion object {
        fun load(file: File): InstalledBuild? = runCatching {
            val o = JSONObject(file.readText())
            InstalledBuild(o.getString("branch"), o.optLong("buildid"), o.optLong("installed_at"))
        }.getOrNull()
    }
}
