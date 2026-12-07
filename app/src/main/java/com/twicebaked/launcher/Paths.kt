package com.twicebaked.launcher

import android.content.Context
import java.io.File

/** All on-device locations in one place. Everything lives in app-specific storage. */
class Paths(context: Context) {
    /** Android/data/com.twicebaked.launcher/files: reachable from a PC over USB. */
    val root: File = context.getExternalFilesDir(null) ?: context.filesDir

    /**
     * Laid out like a Steam library, because Brotato's bundled Godot Mod Loader (with its
     * "steam" options profile) finds mods at <game dir>/../../workshop/content/<app id>/,
     * reading the app id from <game dir>/steam_data.json.
     */
    val steamApps = File(root, "steamapps")

    /** Files downloaded from the user's Steam depot. */
    val gameDir = File(steamApps, "common/Brotato")
    val pck = File(gameDir, "Brotato.pck")
    val steamDataJson = File(gameDir, "steam_data.json")

    /**
     * Written once the game files are complete (Steam download finished, or a pck imported).
     * DepotDownloader preallocates files at full size, so "Brotato.pck exists" alone would
     * count a half-finished download as installed.
     */
    val gameComplete = File(gameDir, ".twicebaked-complete")
    /** Which Steam branch and build the files came from (see InstalledBuild). */
    val installedBuild = File(gameDir, ".twicebaked-build.json")
    /** DepotDownloader's state folder; its presence means files came from a Steam download. */
    val depotState = File(gameDir, ".DepotDownloader")

    /** Every downloaded Workshop item, one folder per published file ID. */
    val workshopDir = File(root, "workshop")

    /**
     * What Godot Mod Loader actually reads: rebuilt before each launch from the enabled
     * mods, as numbered folders 1..N (see ModManager.prepareForLaunch).
     */
    val loaderWorkshop = File(steamApps, "workshop/content/1942280")

    /** Before 0.1.0-test2 the game lived in files/game/. */
    val legacyGameDir = File(root, "game")

    val companionModZip = File(root, "builtin/TwiceBaked-Companion.zip")
}

/** Simple user settings. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var useSecondScreen: Boolean
        get() = prefs.getBoolean("second_screen", true)
        set(v) = prefs.edit().putBoolean("second_screen", v).apply()
    var forceGles2: Boolean
        get() = prefs.getBoolean("gles2", false)
        set(v) = prefs.edit().putBoolean("gles2", v).apply()

    enum class TouchControls(val label: String) { Auto("Auto"), On("On"), Off("Off") }

    /** On-screen sticks during waves. Auto: only when no controller is connected. */
    var touchControls: TouchControls
        get() = runCatching { TouchControls.valueOf(prefs.getString("touch_controls", null)!!) }
            .getOrDefault(TouchControls.Auto)
        set(v) = prefs.edit().putString("touch_controls", v.name).apply()

    /** Aim stick on the left half, movement on the right. */
    var swapSticks: Boolean
        get() = prefs.getBoolean("swap_sticks", false)
        set(v) = prefs.edit().putBoolean("swap_sticks", v).apply()
}
