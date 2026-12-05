package com.retato.launcher

import android.app.Application
import com.retato.launcher.steam.GameDownloader
import com.retato.launcher.steam.SteamSession
import com.retato.launcher.steam.WorkshopClient

/** Launcher-process singletons. The game runs in its own process and doesn't touch these. */
class RetatoApp : Application() {
    lateinit var steam: SteamSession; private set
    lateinit var paths: Paths; private set
    val downloader by lazy { GameDownloader(steam, paths.gameDir) }
    val workshop by lazy { WorkshopClient(steam, paths.workshopDir) }
    val mods by lazy { ModManager(this) }

    override fun onCreate() {
        super.onCreate()
        // The engine process (":game") must not open a Steam connection.
        if (Application.getProcessName().endsWith(":game")) return
        paths = Paths(this)
        migrateLegacyGameDir(paths)
        steam = SteamSession(this)
        BuiltinMods.install(this, paths)
        if (steam.hasSavedLogin) steam.resume()
    }
}

/** 0.1.0-test1 kept the game in files/game/; move it into the steamapps layout. */
private fun migrateLegacyGameDir(paths: Paths) {
    val old = paths.legacyGameDir
    if (!old.isDirectory || paths.pck.isFile) return
    paths.gameDir.parentFile?.mkdirs()
    if (!paths.gameDir.exists() || paths.gameDir.delete()) old.renameTo(paths.gameDir)
}

/** Copies the companion mod zip shipped in assets/ to where ModManager expects it. */
object BuiltinMods {
    fun install(app: Application, paths: Paths) {
        runCatching {
            paths.companionModZip.parentFile?.mkdirs()
            app.assets.open("ReTato-Companion.zip").use { input ->
                paths.companionModZip.outputStream().use { input.copyTo(it) }
            }
        }
    }
}
