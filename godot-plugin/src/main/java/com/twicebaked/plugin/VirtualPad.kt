package com.twicebaked.plugin

import org.godotengine.godot.GodotLib

/**
 * A gamepad that exists only in software, driven by the on-screen touch sticks.
 *
 * Brotato aims with the right stick only while it believes a gamepad is in use, and any
 * mouse input (which is what touches become) switches it back. So the touch sticks feed
 * the engine joypad events exactly like a real controller would.
 *
 * It's connected once and never disconnected: Brotato treats a joypad disconnect as
 * "focus lost" and pauses. Calls go through the render thread, like GodotInputHandler's.
 */
object VirtualPad {
    /** Godot 3 supports joypad ids 0..15; real controllers are numbered from 0. */
    const val DEVICE = 15

    // Raw Android-gamepad numbering, as GodotInputHandler sends it: the engine runs every
    // unknown joypad through its "Default Android Gamepad" mapping, so these come out as
    // left/right stick axes and the Start button (raw 11 would be D-pad up).
    const val AXIS_LEFT_X = 0
    const val AXIS_LEFT_Y = 1
    const val AXIS_RIGHT_X = 2
    const val AXIS_RIGHT_Y = 3
    const val BUTTON_START = 6

    @Volatile private var connected = false

    fun axis(axis: Int, value: Float) = onRender {
        connectIfNeeded()
        GodotLib.joyaxis(DEVICE, axis, value)
    }

    /**
     * Press, then release a few frames later: Brotato pauses on is_action_just_released,
     * which never fires when the press and release land in the same frame.
     */
    fun tap(button: Int) {
        onRender {
            connectIfNeeded()
            GodotLib.joybutton(DEVICE, button, true)
        }
        mainHandler.postDelayed({ onRender { GodotLib.joybutton(DEVICE, button, false) } }, 100)
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun connectIfNeeded() {
        if (connected) return
        connected = true
        GodotLib.joyconnectionchanged(DEVICE, true, "TwiceBaked touch controls")
    }

    private fun onRender(block: () -> Unit) {
        CompanionPlugin.plugin?.onRenderThread(block)
    }
}
