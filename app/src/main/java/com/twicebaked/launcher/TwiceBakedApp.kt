package com.twicebaked.launcher

import android.app.Application
import com.twicebaked.launcher.steam.GameDownloader
import com.twicebaked.launcher.steam.SteamSession
import com.twicebaked.launcher.steam.WorkshopClient

/** Launcher-process singletons. The game runs in its own process and doesn't touch these. */
class TwiceBakedApp : Application() {
    lateinit var steam: SteamSession; private set
    lateinit var paths: Paths; private set
    val downloader by lazy { GameDownloader(steam, paths) }
    val workshop by lazy { WorkshopClient(steam, paths.workshopDir) }
    val mods by lazy { ModManager(this) }

    override fun onCreate() {
        super.onCreate()
        // The engine process (":game") must not open a Steam connection.
        if (Application.getProcessName().endsWith(":game")) return
        installFullBouncyCastle()
        if (BuildConfig.DEBUG) {
            // JavaSteam's internal log (connection, CDN, DepotDownloader) -> logcat "JavaSteam".
            `in`.dragonbra.javasteam.util.log.LogManager.addListener(object : `in`.dragonbra.javasteam.util.log.LogListener {
                override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) {
                    android.util.Log.d("JavaSteam", "${clazz.simpleName}: $message", throwable)
                }
                override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) {
                    android.util.Log.e("JavaSteam", "${clazz.simpleName}: $message", throwable)
                }
            })
        }
        paths = Paths(this)
        migrateLegacyGameDir(paths)
        steam = SteamSession(this)
        BuiltinMods.install(this, paths)
        if (steam.hasSavedLogin) steam.resume()
    }
}

/**
 * JavaSteam asks for algorithms from the provider named "BC" (e.g. SHA-1 for depot
 * manifests). Android registers its own cut-down "BC" provider under that name, which
 * lacks them, and JavaSteam's own addProvider() is then a no-op. Swap in the full library.
 * Only "BC"-by-name lookups are affected; the provider is added last, not preferred.
 */
private fun installFullBouncyCastle() {
    java.security.Security.removeProvider("BC")
    java.security.Security.addProvider(org.bouncycastle.jce.provider.BouncyCastleProvider())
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
            app.assets.open("TwiceBaked-Companion.zip").use { input ->
                paths.companionModZip.outputStream().use { input.copyTo(it) }
            }
        }
    }
}
