package com.retato.plugin

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.godotengine.godot.Dictionary
import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.UsedByGodot
import java.io.File
import java.util.Locale

/**
 * Stands in for the GodotSteam "Steam" singleton.
 *
 * Brotato's singletons/platforms/steam.gd calls Steam methods without a null check, and
 * the Steam pack's "steam" feature tag selects that script on Android too. So every
 * method it (and progress_data.gd) calls must exist here, with the same name and
 * argument count.
 *
 * Godot 3's JNI bridge only maps these return types: void, boolean, int, float, double,
 * String, int[], byte[], float[], String[], org.godotengine.godot.Dictionary. Anything
 * else (long, Map, Object[]) is silently treated as void and the game gets null.
 */
class SteamStubPlugin(godot: Godot) : GodotPlugin(godot) {

    private val ctx: Context get() = activity!!.applicationContext
    private val achievements by lazy { AchievementStore(File(ctx.filesDir, "achievements")) }

    override fun getPluginName() = "Steam"

    // --- steam.gd _init() -------------------------------------------------------------

    /** Never relaunch through a Steam client. */
    @UsedByGodot fun restartAppIfNecessary(appId: Int): Boolean = false

    /** status 0 = OK, so steam.gd keeps init_error = false and uses this singleton. */
    @UsedByGodot fun steamInitEx(appId: Int, retrieveStats: Boolean): Dictionary =
        Dictionary().apply { put("status", 0); put("verbal", "ReTato: Steam emulated") }

    /** ReTato checks ownership at sign-in, before the game files can even be downloaded. */
    @UsedByGodot fun isSubscribed(): Boolean = true

    @UsedByGodot fun loggedOn(): Boolean = false

    /**
     * Steam IDs don't fit Godot 3's JNI int, so return 0: steam.gd then uses "user" as the
     * user id (affects the save folder name only).
     */
    @UsedByGodot fun getSteamID(): Int = 0

    // --- language ---------------------------------------------------------------------

    /** Steam language API names, as mapped in steam.gd's steam_languages_map. */
    @UsedByGodot fun getCurrentGameLanguage(): String {
        val l = Locale.getDefault()
        return when (l.language) {
            "fr" -> "french"; "ja" -> "japanese"; "ko" -> "koreana"; "ru" -> "russian"
            "pl" -> "polish"; "es" -> "spanish"; "pt" -> "brazilian"; "de" -> "german"
            "tr" -> "turkish"; "it" -> "italian"
            "zh" -> if (l.country in setOf("TW", "HK", "MO") || l.script == "Hant") "tchinese" else "schinese"
            else -> "english"
        }
    }

    // --- DLC --------------------------------------------------------------------------

    /** Answered from the signed-in account's real licenses (passed in by GameActivity). */
    @UsedByGodot fun isDLCInstalled(appId: Int): Boolean = SteamBridge.ownedDlc.contains(appId)

    /** Debug-only path in progress_data.gd. */
    @UsedByGodot fun debugAddDlc(appId: Int) {}

    // --- achievements (Brotato "challenges") ------------------------------------------

    @UsedByGodot fun getAchievement(name: String): Dictionary =
        Dictionary().apply { put("ret", true); put("achieved", achievements.isUnlocked(name)) }

    @UsedByGodot fun setAchievement(name: String): Boolean {
        achievements.unlock(name)
        return true
    }

    @UsedByGodot fun storeStats(): Boolean = true

    @UsedByGodot fun resetAllStats(achievementsToo: Boolean): Boolean {
        if (achievementsToo) achievements.reset()
        return true
    }

    // --- overlay / Workshop -----------------------------------------------------------

    /** Store and Workshop pages: open in the browser instead of the Steam overlay. */
    @UsedByGodot fun activateGameOverlayToWebPage(url: String, mode: Int) {
        val act = activity ?: return
        runOnUiThread {
            runCatching {
                act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /**
     * The numbered mod folders ReTato prepared for this launch. Godot Mod Loader only
     * loads workshop folders listed here. (Real Workshop IDs exceed 32-bit ints, which is
     * all Godot 3's JNI can return, hence the aliases.)
     */
    @UsedByGodot fun getSubscribedItems(): IntArray = SteamBridge.subscribedItems
}

/** Values the launcher hands to the game process at start (see GameActivity). */
object SteamBridge {
    const val ABYSSAL_TERRORS = 2868390
    const val PRIMAL_DREAD = 4498220
    val ALL_DLC = intArrayOf(ABYSSAL_TERRORS, PRIMAL_DREAD)

    @Volatile var ownedDlc: Set<Int> = emptySet()
    @Volatile var subscribedItems: IntArray = IntArray(0)
}

/**
 * Achievements kept on the device. Brotato reads them back as challenge completions, so
 * they must persist. Unlocks are also appended to `pending.txt` for the launcher to send
 * to Steam when "Unlock Steam achievements" is on.
 */
class AchievementStore(private val dir: File) {
    private val unlockedFile = File(dir, "unlocked.txt")
    private val pendingFile = File(dir, "pending.txt")
    private val unlocked: MutableSet<String> by lazy {
        dir.mkdirs()
        (if (unlockedFile.isFile) unlockedFile.readLines().filter { it.isNotBlank() } else emptyList())
            .toMutableSet()
    }

    @Synchronized fun isUnlocked(name: String) = name in unlocked

    @Synchronized fun unlock(name: String) {
        if (unlocked.add(name)) {
            unlockedFile.appendText(name + "\n")
            pendingFile.appendText(name + "\n")
        }
    }

    @Synchronized fun reset() {
        unlocked.clear()
        unlockedFile.delete()
        pendingFile.delete()
    }
}
