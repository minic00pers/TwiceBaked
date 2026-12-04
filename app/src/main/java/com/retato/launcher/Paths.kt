package com.retato.launcher

import android.content.Context
import java.io.File

/** All on-device locations in one place. Everything lives in app-specific storage. */
class Paths(context: Context) {
    private val root: File = context.getExternalFilesDir(null) ?: context.filesDir

    /** Files downloaded from the user's Steam depot. */
    val gameDir = File(root, "game")
    val pck = File(gameDir, "Brotato.pck")

    /** Every downloaded Workshop item, one folder per published file ID. */
    val workshopDir = File(root, "workshop")

    /**
     * What Godot Mod Loader actually reads: rebuilt before each launch from the enabled
     * mods, in load order (see ModManager.prepareForLaunch).
     */
    val activeMods = File(root, "mods")

    val companionModZip = File(root, "builtin/ReTato-Companion.zip")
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
    var syncAchievements: Boolean
        get() = prefs.getBoolean("achievements", false)
        set(v) = prefs.edit().putBoolean("achievements", v).apply()
}
