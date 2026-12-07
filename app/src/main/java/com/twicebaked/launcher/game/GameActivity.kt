package com.twicebaked.launcher.game

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.InputDevice
import android.view.ViewGroup
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import com.twicebaked.launcher.Paths
import com.twicebaked.launcher.Settings
import com.twicebaked.plugin.CompanionPlugin
import com.twicebaked.plugin.SteamBridge
import kotlinx.coroutines.launch
import org.godotengine.godot.FullScreenGodotApp
import org.json.JSONObject

/**
 * Runs Brotato in the Godot 3 runtime on the main display, and the companion panel on
 * the secondary display (AYN Thor bottom screen) when there is one.
 *
 * Lives in its own process (":game") so the engine can be torn down cleanly on exit.
 *
 * Godot 3.x appends GodotHost.getCommandLine() to its own arguments, so overriding it is
 * enough to point the engine at the downloaded Brotato.pck.
 */
class GameActivity : FullScreenGodotApp() {

    private var presentation: SecondScreenPresentation? = null
    private val displayManager by lazy { getSystemService(DisplayManager::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        SteamBridge.ownedDlc = intent.getIntArrayExtra(EXTRA_OWNED_DLC)?.toSet().orEmpty()
        // Mod folders prepared by ModManager.prepareForLaunch (numbered aliases).
        SteamBridge.subscribedItems = Paths(this).loaderWorkshop.listFiles().orEmpty()
            .mapNotNull { it.name.toIntOrNull() }.sorted().toIntArray()
        // user://logs: Godot Mod Loader and Brotato's CrashReporter write there, but Android
        // builds have file logging off, so the engine never creates it.
        java.io.File(filesDir, "logs").mkdirs()
        // Draw into the cutout area too, so immersive mode really fills the screen.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        super.onCreate(savedInstanceState)
        displayManager.registerDisplayListener(displayListener, null)
        addTouchControls()
    }

    /** On-screen sticks over the game, live only while a wave is being played. */
    private fun addTouchControls() {
        val settings = Settings(this)
        val enabled = when (settings.touchControls) {
            Settings.TouchControls.On -> true
            Settings.TouchControls.Off -> false
            Settings.TouchControls.Auto -> !hasController()
        }
        if (!enabled) return
        val controls = TouchControls(this, settings.swapSticks)
        addContentView(controls, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        lifecycleScope.launch {
            CompanionPlugin.state.collect { json ->
                controls.active = json != null && runCatching { JSONObject(json).optBoolean("combat") }.getOrDefault(false)
            }
        }
    }

    /** A physical gamepad (built-in handheld controls count). */
    private fun hasController(): Boolean = InputDevice.getDeviceIds().any { id ->
        val sources = InputDevice.getDevice(id)?.sources ?: 0
        sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    override fun getCommandLine(): MutableList<String> {
        val paths = Paths(this)
        return mutableListOf(
            "--main-pack", paths.pck.absolutePath,
            // Godot 3's immersive-sticky mode: hides the status bar and navigation bar.
            "--use_immersive",
            // Engine patch 0002: makes OS.get_executable_path() = <game dir>/Brotato.exe.
            "--twicebaked-game-dir=${paths.gameDir.absolutePath}",
            // Mods: Brotato's "steam" Mod Loader profile ignores --mods-path and reads
            // <game dir>/../../workshop/content/1942280/ (see Paths.loaderWorkshop).
        ).apply {
            if (Settings(this@GameActivity).forceGles2) addAll(listOf("--video-driver", "GLES2"))
        }
    }

    override fun onResume() {
        super.onResume()
        showSecondScreen()
    }

    override fun onPause() {
        // Keep the panel up while the game is visible; hide it when we leave the game.
        if (isFinishing) hideSecondScreen()
        super.onPause()
    }

    override fun onDestroy() {
        displayManager.unregisterDisplayListener(displayListener)
        hideSecondScreen()
        super.onDestroy()
    }

    private fun secondaryDisplay(): Display? =
        displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }

    private fun showSecondScreen() {
        if (!Settings(this).useSecondScreen) return
        val target = secondaryDisplay() ?: return
        if (presentation?.display?.displayId == target.displayId) return
        hideSecondScreen()
        presentation = SecondScreenPresentation(this, target).also { it.show() }
    }

    private fun hideSecondScreen() {
        presentation?.dismiss()
        presentation = null
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = showSecondScreen()
        override fun onDisplayRemoved(id: Int) {
            if (presentation?.display?.displayId == id) hideSecondScreen()
        }
        override fun onDisplayChanged(id: Int) {}
    }

    companion object {
        const val EXTRA_OWNED_DLC = "owned_dlc"
        fun start(context: Context, ownedDlc: IntArray) {
            context.startActivity(
                Intent(context, GameActivity::class.java).putExtra(EXTRA_OWNED_DLC, ownedDlc)
            )
        }
    }
}
