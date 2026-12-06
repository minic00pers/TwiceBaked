package com.twicebaked.launcher.game

import android.app.Presentation
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.twicebaked.plugin.CompanionPlugin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One stat row, already formatted and colored by the companion mod like the game does. */
data class Stat(
    val label: String, val value: String, val color: Color, val icon: String,
    /** Evolution only: the two-sided bar. */
    val bar: Float? = null, val barPos: Color = Color.White, val barNeg: Color = Color.White,
    val dual: Boolean = false,
)

data class Weapon(val icon: String, val tierColor: Color?)

/** Snapshot sent by companion-mod (see companion-mod/.../companion.gd for the producer). */
data class RunState(
    val scene: String,
    val assets: File?,
    val font: String,
    val logo: String?,
    val waveLabel: String,
    val waveTimeLeft: Int,
    val hp: Int, val maxHp: Int, val shields: Int, val shieldIcon: String,
    val showHpLabel: Boolean, val showHpBar: Boolean,
    val weapons: List<Weapon>, val weaponCount: Int, val weaponSlots: Int,
    val evolution: Stat?,
    val curse: Stat?,
    val primary: List<List<Stat>>,
    val secondary: List<List<Stat>>,
) {
    companion object {
        fun parse(json: String): RunState? = runCatching {
            val o = JSONObject(json)
            val weapons = o.optJSONArray("weapons") ?: JSONArray()
            RunState(
                scene = o.optString("scene"),
                assets = o.optString("assets").takeIf { it.isNotEmpty() }?.let(::File),
                font = o.optString("font"),
                logo = o.optString("logo").takeIf { it.isNotEmpty() },
                waveLabel = o.optString("wave_label"),
                waveTimeLeft = o.optInt("wave_time_left", -1),
                hp = o.optInt("hp"), maxHp = o.optInt("max_hp"),
                shields = o.optInt("shields"), shieldIcon = o.optString("shield_icon"),
                showHpLabel = o.optBoolean("hp_label", true), showHpBar = o.optBoolean("hp_bar", true),
                weapons = List(weapons.length()) {
                    weapons.getJSONObject(it).let { w -> Weapon(w.optString("icon"), parseColor(w.optString("color"))) }
                },
                weaponCount = o.optInt("weapon_count"),
                weaponSlots = o.optInt("weapon_slots", 6),
                evolution = o.optJSONObject("evolution")?.let(::parseStat),
                curse = o.optJSONObject("curse")?.let(::parseStat),
                primary = parseColumns(o.optJSONArray("primary")),
                secondary = parseColumns(o.optJSONArray("secondary")),
            )
        }.getOrNull()

        private fun parseColumns(a: JSONArray?): List<List<Stat>> = List(a?.length() ?: 0) { c ->
            val col = a!!.getJSONArray(c)
            List(col.length()) { parseStat(col.getJSONObject(it)) }
        }

        private fun parseStat(s: JSONObject) = Stat(
            label = s.optString("label"), value = s.optString("value"),
            color = parseColor(s.optString("color")) ?: Color.White, icon = s.optString("icon"),
            bar = if (s.has("bar")) s.getDouble("bar").toFloat() else null,
            barPos = parseColor(s.optString("bar_pos")) ?: Color.White,
            barNeg = parseColor(s.optString("bar_neg")) ?: Color.White,
            dual = s.optBoolean("dual"),
        )

        /** Godot's Color.to_html(false): "rrggbb". */
        private fun parseColor(hex: String): Color? =
            hex.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
    }
}

/**
 * Bottom-screen panel: health, wave timer and weapons on top, and the pause screen's
 * Primary / Secondary stat pages below, always visible.
 *
 * The window never takes key focus, so touching it doesn't pull the gamepad away from
 * the game on the top screen.
 */
class SecondScreenPresentation(
    private val host: FragmentActivity,
    display: Display,
) : Presentation(host, display) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(host)
            setViewTreeSavedStateRegistryOwner(host)
            val assetDir = File(context.filesDir, "companion_assets") // the game's user:// is filesDir
            setContent { Panel(assetDir) }
        }
        setContentView(view)
    }
}

// --- look -----------------------------------------------------------------------------

private val Background = Color(0xFF15121A)
private const val LOGO_FILE = "logo.png"
private val LifeRed = Color(0xFFB80000)        // UILifeBar progress_color
private val LifeShield = Color(0xFFAD5AFF)     // its effect_colors["hit_protection"]
private val LifeBg = Color(0xFF424242)
private val EmptySlot = Color(0xFF242A28)
private val CommonSlot = Color(0xFF34413D)

/** The panel is laid out on the 1240-px-wide mockup grid; [u] is one mockup pixel. */
private class Scale(val u: Dp, val sp: (Float) -> TextUnit) {
    fun px(v: Float) = u * v
    fun px(v: Int) = u * v.toFloat()
}

@Composable
private fun Panel(assetDir: File) {
    val raw by CompanionPlugin.state.collectAsState()
    val state = remember(raw) { raw?.let(RunState::parse) }
    val secondaryTab = remember { mutableStateOf(false) }  // kept across menus and waves
    val inRun = state != null && state.scene in setOf("run", "shop", "level_up") && state.primary.isNotEmpty()

    Surface(Modifier.fillMaxSize(), color = Background, contentColor = Color.White) {
        if (!inRun) {
            // Menus and startup: the title-screen logo the mod saved (kept from the last launch).
            val logo = remember(state?.logo, state?.scene) {
                runCatching { BitmapFactory.decodeFile(File(assetDir, LOGO_FILE).path)?.asImageBitmap() }.getOrNull()
            }
            Box(Modifier.fillMaxSize().padding(48.dp), Alignment.Center) {
                if (logo != null) Image(
                    logo, "Brotato", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth(0.8f).aspectRatio(logo.width.toFloat() / logo.height),
                )
                else Text("TwiceBaked", color = Color.Gray)
            }
            return@Surface
        }
        val s = state!!
        val assets = remember(s.assets) { Assets(s.assets) }
        val font = remember(s.assets, s.font) { assets.font(s.font) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val u = minOf(maxWidth / 1240f, maxHeight / 1080f)
            val scale = remember(u, density) { Scale(u) { v -> with(density) { (u * v).toSp() } } }
            CompositionLocalProvider(
                LocalFont provides font, LocalScale provides scale, LocalAssets provides assets,
                LocalSecondaryTab provides secondaryTab,
            ) {
                Box(Modifier.width(scale.px(1240)).height(scale.px(1080)).align(Alignment.TopCenter)) {
                    Content(s)
                }
            }
        }
    }
}

private val LocalFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }
private val LocalScale = staticCompositionLocalOf<Scale> { error("Scale not provided") }
private val LocalAssets = staticCompositionLocalOf { Assets(null) }
private val LocalSecondaryTab = staticCompositionLocalOf<MutableState<Boolean>> { error("tab not provided") }

@Composable
private fun Content(s: RunState) {
    val k = LocalScale.current
    var secondary by LocalSecondaryTab.current
    Column(Modifier.fillMaxSize().padding(top = k.px(30)), horizontalAlignment = Alignment.CenterHorizontally) {
        if (s.showHpBar) LifeBar(s, Modifier.padding(horizontal = k.px(110)))
        else Spacer(Modifier.height(k.px(64)))
        Spacer(Modifier.height(k.px(36)))
        Row(Modifier.fillMaxWidth().height(k.px(272)), verticalAlignment = Alignment.Top) {
            WaveBlock(s, Modifier.width(k.px(570)).fillMaxHeight())
            WeaponGrid(s)
        }
        Spacer(Modifier.height(k.px(32)))
        TabToggle(secondary) { secondary = it }
        Spacer(Modifier.height(k.px(24)))
        if (secondary) SecondaryStats(s.secondary) else PrimaryStats(s)
    }
}

// --- top row ----------------------------------------------------------------------------

@Composable
private fun LifeBar(s: RunState, modifier: Modifier) {
    val k = LocalScale.current
    val shielded = s.shields > 0
    Row(modifier.fillMaxWidth().height(k.px(64)), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).fillMaxHeight().background(Color.Black).padding(k.px(6)).background(LifeBg),
            contentAlignment = Alignment.Center,
        ) {
            val frac = if (s.maxHp > 0) (s.hp.toFloat() / s.maxHp).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).align(Alignment.CenterStart)
                .background(if (shielded) LifeShield else LifeRed))
            if (s.showHpLabel) OutlinedText("${s.hp} / ${s.maxHp}", 40f)
        }
        if (shielded) {
            Spacer(Modifier.width(k.px(10)))
            AssetImage(s.shieldIcon, Modifier.size(k.px(60)))
            Spacer(Modifier.width(k.px(8)))
            OutlinedText(s.shields.toString(), 48f)
        }
    }
}

@Composable
private fun WaveBlock(s: RunState, modifier: Modifier) {
    // As tall as the weapon grid: the timer is the thing to read at a glance.
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        OutlinedText(s.waveLabel, 64f)
        if (s.waveTimeLeft >= 0) OutlinedText(s.waveTimeLeft.toString(), 170f)
    }
}

@Composable
private fun WeaponGrid(s: RunState) {
    val k = LocalScale.current
    val boxes = maxOf(s.weapons.size, minOf(s.weaponSlots, 6))
    val hidden = s.weaponCount - s.weapons.size
    Column(verticalArrangement = Arrangement.spacedBy(k.px(16))) {
        for (row in 0 until 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(k.px(16))) {
                for (col in 0 until 3) {
                    val i = row * 3 + col
                    if (i >= boxes) { Spacer(Modifier.size(k.px(128))); continue }
                    val w = s.weapons.getOrNull(i)
                    Box(
                        Modifier.size(k.px(128)).clip(RoundedCornerShape(k.px(14)))
                            .background(w?.let { it.tierColor ?: CommonSlot } ?: EmptySlot),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (w != null) AssetImage(w.icon, Modifier.fillMaxSize().padding(k.px(10)))
                        if (i == 5 && hidden > 0) {
                            Box(
                                Modifier.align(Alignment.BottomEnd).padding(k.px(4))
                                    .clip(RoundedCornerShape(k.px(10))).background(Color(0xE0000000))
                                    .padding(horizontal = k.px(8), vertical = k.px(2)),
                            ) { OutlinedText("+$hidden", 28f) }
                        }
                    }
                }
            }
        }
    }
}

// --- stats ------------------------------------------------------------------------------

@Composable
private fun TabToggle(secondary: Boolean, onChange: (Boolean) -> Unit) {
    val k = LocalScale.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(k.px(12)),
    ) {
        TabButton("Primary", !secondary) { onChange(false) }
        TabButton("Secondary", secondary) { onChange(true) }
    }
}

@Composable
private fun TabButton(text: String, selected: Boolean, onClick: () -> Unit) {
    val k = LocalScale.current
    val shape = RoundedCornerShape(k.px(12))
    Box(
        Modifier.width(k.px(210)).height(k.px(76)).clip(shape)
            .background(if (selected) Color(0xFFD0D0D0) else Color(0xFF0C0C0C))
            .border(k.px(2), if (selected) Color.White else Color(0xFF0C0C0C), shape)
            .clickable(remember { MutableInteractionSource() }, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GameText(text, 32f, if (selected) Color(0xFF1A1A1A) else Color.White)
    }
}

@Composable
private fun PrimaryStats(s: RunState) {
    val k = LocalScale.current
    val left = s.primary.getOrElse(0) { emptyList() }
    val right = s.primary.getOrElse(1) { emptyList() }
    val curse = s.curse
    Row(Modifier.fillMaxWidth().padding(horizontal = k.px(60)), horizontalArrangement = Arrangement.spacedBy(k.px(80))) {
        Column(Modifier.weight(1f)) {
            if (s.evolution != null || curse != null) {
                Box(Modifier.height(k.px(84))) { s.evolution?.let { EvolutionBox(it) } }
            }
            StatColumn(left, withIcons = true)
        }
        Column(Modifier.weight(1f)) {
            if (s.evolution != null || curse != null) {
                Box(Modifier.height(k.px(84)), contentAlignment = Alignment.TopStart) {
                    curse?.let { StatRow(it, withIcon = true) }
                }
            }
            StatColumn(right, withIcons = true)
        }
    }
}

@Composable
private fun SecondaryStats(columns: List<List<Stat>>) {
    val k = LocalScale.current
    Row(Modifier.fillMaxWidth().padding(horizontal = k.px(60)), horizontalArrangement = Arrangement.spacedBy(k.px(80))) {
        columns.forEach { col -> Column(Modifier.weight(1f)) { StatColumn(col, withIcons = false) } }
    }
}

@Composable
private fun StatColumn(stats: List<Stat>, withIcons: Boolean) {
    val k = LocalScale.current
    Column(Modifier.fillMaxWidth()) {
        stats.forEach { StatRow(it, withIcons) }
    }
}

@Composable
private fun StatRow(stat: Stat, withIcon: Boolean) {
    val k = LocalScale.current
    val size = if (withIcon) 36f else 34f
    Row(
        Modifier.fillMaxWidth().height(k.px(if (withIcon) 50 else 46)).padding(horizontal = k.px(6)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (withIcon) {
            AssetImage(stat.icon, Modifier.size(k.px(42)))
            Spacer(Modifier.width(k.px(14)))
        }
        GameText(stat.label, size, stat.color, Modifier.weight(1f))
        GameText(stat.value, size, stat.color)
    }
}

/** Evolution: label row, then the mutation (left) / mecha (right) bar from the center. */
@Composable
private fun EvolutionBox(stat: Stat) {
    val k = LocalScale.current
    val v = stat.bar ?: 0f
    val neg = (if (stat.dual) v else -v).coerceIn(0f, 100f) / 100f
    val pos = v.coerceIn(0f, 100f) / 100f
    Column(Modifier.fillMaxWidth()) {
        StatRow(stat, withIcon = true)
        Row(Modifier.fillMaxWidth().height(k.px(14)).padding(horizontal = k.px(4)), verticalAlignment = Alignment.CenterVertically) {
            HalfBar(stat.barNeg, neg, fromEnd = true, Modifier.weight(1f))
            Box(Modifier.width(k.px(24)), Alignment.Center) { Box(Modifier.size(k.px(6)).background(Color.White)) }
            HalfBar(stat.barPos, pos, fromEnd = false, Modifier.weight(1f))
        }
    }
}

@Composable
private fun HalfBar(color: Color, fill: Float, fromEnd: Boolean, modifier: Modifier) {
    // Stat bar styles: dark (0.149 grey) track and white fill, both tinted by the stat color.
    Box(modifier.fillMaxHeight().background(color.copy(red = color.red * 0.149f, green = color.green * 0.149f, blue = color.blue * 0.149f))) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(fill)
                .align(if (fromEnd) Alignment.CenterEnd else Alignment.CenterStart).background(color),
        )
    }
}

// --- text and images --------------------------------------------------------------------

@Composable
private fun GameText(text: String, size: Float, color: Color, modifier: Modifier = Modifier) {
    val k = LocalScale.current
    Text(
        text, modifier, color = color, maxLines = 1, overflow = TextOverflow.Clip,
        style = TextStyle(fontFamily = LocalFont.current, fontSize = k.sp(size)),
    )
}

/** White text with the black outline the game's HUD fonts use. */
@Composable
private fun OutlinedText(text: String, size: Float) {
    val k = LocalScale.current
    val base = TextStyle(
        fontFamily = LocalFont.current, fontSize = k.sp(size), lineHeight = k.sp(size),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
    )
    // Godot's outline_size is per side (3 px on the 60 px font); a stroke is centered on the edge.
    val stroke = with(LocalDensity.current) { (k.u * size * 0.12f).toPx() }
    Box {
        Text(text, maxLines = 1, style = base.copy(color = Color.Black, drawStyle = Stroke(width = stroke)))
        Text(text, maxLines = 1, style = base.copy(color = Color.White))
    }
}

@Composable
private fun AssetImage(name: String, modifier: Modifier) {
    val bmp = LocalAssets.current.image(name)
    if (bmp != null) Image(bmp, null, modifier) else Spacer(modifier)
}

/** Files the companion mod exported from the game: icons as PNG, and its font. */
private class Assets(private val dir: File?) {
    private val images = HashMap<String, ImageBitmap?>()

    fun image(name: String): ImageBitmap? {
        if (dir == null || name.isEmpty()) return null
        if (name !in images) {
            images[name] = runCatching { BitmapFactory.decodeFile(File(dir, name).path)?.asImageBitmap() }.getOrNull()
        }
        return images[name]
    }

    fun font(name: String): FontFamily {
        val f = dir?.let { File(it, name) }
        if (name.isEmpty() || f == null || !f.isFile) return FontFamily.Default
        return runCatching { FontFamily(Font(f)) }.getOrDefault(FontFamily.Default)
    }
}
