package com.twicebaked.plugin

import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.SignalInfo
import org.godotengine.godot.plugin.UsedByGodot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Bridge between the game (our companion mod, in GDScript) and the Android side.
 *
 *   GDScript → Android:  Engine.get_singleton("TwiceBakedCompanion").push_state(json)
 *   Android → GDScript:  signal "command"(name: String, arg: String)
 *
 * The second-screen UI observes [Companion.state] and sends taps with [Companion.send].
 */
class CompanionPlugin(godot: Godot) : GodotPlugin(godot) {

    init { Companion.plugin = this }

    override fun getPluginName() = "TwiceBakedCompanion"

    override fun getPluginSignals() = setOf(
        SignalInfo("command", String::class.java, String::class.java)
    )

    /** Called by the companion mod a few times per second with a JSON snapshot of the run. */
    @UsedByGodot
    fun push_state(json: String) { Companion.mutableState.value = json }

    /** One-off events (level up, shop opened, wave ended...) for animations / haptics. */
    @UsedByGodot
    fun push_event(name: String, json: String) { Companion.mutableEvents.tryEmit(name to json) }

    @UsedByGodot
    fun protocol_version(): Int = PROTOCOL_VERSION

    internal fun sendCommand(name: String, arg: String) = emitSignal("command", name, arg)

    internal fun onRenderThread(block: () -> Unit) = runOnRenderThread(block)

    companion object Companion {
        const val PROTOCOL_VERSION = 1
        internal var plugin: CompanionPlugin? = null
        internal val mutableState = MutableStateFlow<String?>(null)
        internal val mutableEvents = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)

        val state: StateFlow<String?> get() = mutableState
        val events: SharedFlow<Pair<String, String>> get() = mutableEvents

        /** e.g. send("pause"), send("toggle_auto_aim"), send("select_upgrade", "2"). */
        fun send(name: String, arg: String = "") { plugin?.sendCommand(name, arg) }
    }
}
