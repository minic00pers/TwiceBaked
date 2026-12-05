package com.retato.launcher.game

import android.app.Presentation
import android.os.Bundle
import android.view.Display
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.retato.plugin.CompanionPlugin
import org.json.JSONObject

/** Snapshot sent by companion-mod (see companion-mod/.../companion.gd for the producer). */
data class RunState(
    val scene: String,
    val wave: Int,
    val waveTimeLeft: Float,
    val hp: Int, val maxHp: Int,
    val level: Int, val xp: Float, val xpNext: Float,
    val materials: Int,
    val stats: List<Pair<String, String>>,
    val weapons: List<String>,
    val items: List<Pair<String, Int>>,
    val paused: Boolean,
    val autoAim: Boolean,
    val speedUp: Boolean,
) {
    companion object {
        fun parse(json: String): RunState? = runCatching {
            val o = JSONObject(json)
            val stats = o.optJSONArray("stats")
            val weapons = o.optJSONArray("weapons")
            val items = o.optJSONArray("items")
            RunState(
                scene = o.optString("scene"),
                wave = o.optInt("wave"),
                waveTimeLeft = o.optDouble("wave_time_left").toFloat(),
                hp = o.optInt("hp"), maxHp = o.optInt("max_hp"),
                level = o.optInt("level"),
                xp = o.optDouble("xp").toFloat(), xpNext = o.optDouble("xp_next").toFloat(),
                materials = o.optInt("materials"),
                stats = List(stats?.length() ?: 0) {
                    stats!!.getJSONObject(it).let { s -> s.getString("name") to s.getString("value") }
                },
                weapons = List(weapons?.length() ?: 0) { weapons!!.getJSONObject(it).getString("name") },
                items = List(items?.length() ?: 0) {
                    items!!.getJSONObject(it).let { i -> i.getString("name") to i.optInt("count", 1) }
                },
                paused = o.optBoolean("paused"),
                autoAim = o.optBoolean("auto_aim", true),
                speedUp = o.optBoolean("speed_up"),
            )
        }.getOrNull()
    }
}

/**
 * Bottom-screen panel. Shows what Brotato normally hides behind the pause/stats screen,
 * all the time: stats, weapons, items, wave timer — plus touch buttons.
 */
class SecondScreenPresentation(
    private val host: FragmentActivity,
    display: Display,
) : Presentation(host, display) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(host)
            setViewTreeSavedStateRegistryOwner(host)
            setContent { MaterialTheme(colorScheme = darkColorScheme()) { Panel() } }
        }
        setContentView(view)
    }
}

@Composable
private fun Panel() {
    val raw by CompanionPlugin.state.collectAsState()
    val state = remember(raw) { raw?.let(RunState::parse) }
    // Dim during menus / when no run is active, like FF7Recomp does in cutscenes.
    val inRun = state != null && state.scene in setOf("run", "shop", "level_up")

    // Surface supplies the light content color; without it Text defaults to black.
    Surface(
        Modifier.fillMaxSize(),
        color = if (inRun) Color(0xFF15121A) else Color.Black,
        contentColor = Color(0xFFE8E4EE),
    ) {
        Box(Modifier.fillMaxSize().padding(12.dp)) {
            if (state == null || !inRun) {
                Text(
                    if (state == null) "Waiting for game…" else "ReTato",
                    Modifier.align(Alignment.Center), color = Color.Gray,
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Header(state)
                            Spacer(Modifier.height(8.dp))
                            StatsGrid(state.stats, Modifier.weight(1f))
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Weapons", fontWeight = FontWeight.Bold)
                            Text(state.weapons.joinToString(" · "), fontSize = 13.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("Items", fontWeight = FontWeight.Bold)
                            Text(
                                state.items.joinToString(" · ") { (n, c) -> if (c > 1) "$n ×$c" else n },
                                fontSize = 13.sp,
                            )
                        }
                    }
                    Controls(state)
                }
            }
        }
    }
}

@Composable
private fun Header(s: RunState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Wave ${s.wave}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.width(12.dp))
        Text("${s.waveTimeLeft.toInt()}s", fontSize = 18.sp)
        Spacer(Modifier.weight(1f))
        Text("◆ ${s.materials}", color = Color(0xFF7CD67C))
    }
    LinearProgressIndicator(
        progress = { if (s.maxHp > 0) s.hp / s.maxHp.toFloat() else 0f },
        Modifier.fillMaxWidth().padding(top = 4.dp), color = Color(0xFFE04848),
    )
    Text("HP ${s.hp}/${s.maxHp}   Lv ${s.level}", fontSize = 12.sp)
    LinearProgressIndicator(
        progress = { if (s.xpNext > 0) s.xp / s.xpNext else 0f },
        Modifier.fillMaxWidth(), color = Color(0xFF5FA8E8),
    )
}

@Composable
private fun StatsGrid(stats: List<Pair<String, String>>, modifier: Modifier) {
    LazyVerticalGrid(GridCells.Fixed(2), modifier) {
        items(stats) { (name, value) ->
            Row(Modifier.padding(vertical = 2.dp, horizontal = 4.dp)) {
                Text(name, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Controls(s: RunState) {
    // Full-width row under both columns, so the three buttons always fit.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val m = Modifier.weight(1f).height(56.dp)
        FilledTonalButton(onClick = { CompanionPlugin.send("pause") }, m) {
            Text(if (s.paused) "Resume" else "Pause")
        }
        FilledTonalButton(onClick = { CompanionPlugin.send("toggle_auto_aim") }, m) {
            Text(if (s.autoAim) "Auto-aim: On" else "Auto-aim: Off")
        }
        FilledTonalButton(onClick = { CompanionPlugin.send("toggle_speed") }, m) {
            Text(if (s.speedUp) "Speed: 1.5×" else "Speed: 1×")
        }
    }
}
