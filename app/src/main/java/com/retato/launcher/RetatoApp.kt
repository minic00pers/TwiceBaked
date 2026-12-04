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
        steam = SteamSession(this)
        BuiltinMods.install(this, paths)
        if (steam.hasSavedLogin) steam.resume()
    }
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
