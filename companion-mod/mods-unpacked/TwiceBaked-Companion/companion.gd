extends Node
# Reads Brotato's run state and pushes it to the Android second screen.
#
# Checked against Brotato 1.2.0.6 (multiplayer API: everything takes a player_index).
# Lookups still go through _get_or()/_call_or() so a future game update shows a blank
# field instead of crashing the game.
#
# Pictures (weapon and stat icons) and the game's font are copied once into ASSET_DIR,
# and the snapshot refers to them by file name. Nothing from the game ships with TwiceBaked.

const PUSH_INTERVAL := 0.25
const PROTOCOL_VERSION := 1
const ASSET_DIR := "user://companion_assets"
const FONT_PATH := "res://resources/fonts/raw/Anybody-Medium.ttf"
const SHIELD_ICON := "res://ui/hud/hit_protection_icon.png"
const MAX_SHOWN_WEAPONS := 6
# The title-screen logo, rendered once per launch. Kept across launches so the panel can
# show it while the game is still starting.
const LOGO_FILE := "logo.png"
const LOGO_SIZE := Vector2(760, 440)

var _bridge: Object
var _accum := 0.0
var _exported := {}  # asset file name -> true, for files written this session
var _logo_captured := false
var _was_in_combat := false

func _ready() -> void:
	pause_mode = Node.PAUSE_MODE_PROCESS   # keep updating the panel while paused
	_bridge = Engine.get_singleton("TwiceBakedCompanion")
	if _bridge.protocol_version() != PROTOCOL_VERSION:
		push_warning("TwiceBaked: companion protocol mismatch")
	_reset_assets()

func _process(delta: float) -> void:
	_accum += delta
	# Push right away when a wave starts or ends: the touch sticks switch on and off on it.
	var scene := get_tree().current_scene
	var in_combat := _in_combat(scene, scene.name if scene else "")
	if _accum < PUSH_INTERVAL and in_combat == _was_in_combat:
		return
	_was_in_combat = in_combat
	_accum = 0.0
	_bridge.push_state(to_json(_snapshot()))

func _snapshot() -> Dictionary:
	var scene := get_tree().current_scene
	var scene_name: String = scene.name if scene else ""
	var state := {
		"v": PROTOCOL_VERSION,
		"scene": _scene_kind(scene_name),
		"paused": get_tree().paused,
		"combat": _in_combat(scene, scene_name),
		"assets": ProjectSettings.globalize_path(ASSET_DIR),
		"font": _export_file(FONT_PATH, "font.ttf"),
	}
	if scene_name == "TitleScreen" and not _logo_captured:
		_logo_captured = true
		_capture_logo(scene)
	if File.new().file_exists(ASSET_DIR + "/" + LOGO_FILE):
		state["logo"] = LOGO_FILE
	var run_data = _autoload("RunData")
	if run_data == null or _get_or(run_data, "players_data", []).empty():
		return state
	var p := 0  # player 1; the panel follows the local first player in co-op
	var wave = _get_or(run_data, "current_wave", 0)
	state["wave"] = wave
	state["wave_label"] = _wave_label(wave)
	state["wave_time_left"] = _wave_time_left(scene, scene_name)
	_add_health(state, run_data, scene, scene_name, p)
	_add_weapons(state, run_data, p)
	_add_stats(state, p)
	return state

func _scene_kind(n: String) -> String:
	match n:
		"Main": return "run"
		"Shop", "CoopShop": return "shop"
		"TitleScreen": return "menu"
		_: return n.to_lower()

# --- top row: health bar, wave and timer, weapons ------------------------------------

func _wave_label(wave) -> String:
	var text = _autoload("Text")
	if text and text.has_method("text"):
		return str(text.text("WAVE", [str(wave)])).to_upper()
	return (tr("WAVE") + " " + str(wave)).to_upper()

# Same number as the HUD timer (ui_wave_timer.gd): seconds left, rounded up.
# -1 outside a wave, where the HUD shows no timer.
# A wave is being played: the touch sticks take over the screen only then. The wave
# timer stops when the wave ends, before level-ups and the item boxes need taps.
func _in_combat(scene, scene_name: String) -> bool:
	if scene_name != "Main" or get_tree().paused or _get_or(scene, "_cleaning_up", false):
		return false
	var timer = _get_or(scene, "_wave_timer", null)
	return timer is Timer and is_instance_valid(timer) and not timer.is_stopped()

func _wave_time_left(scene, scene_name: String) -> int:
	if scene_name != "Main":
		return -1
	var timer = _get_or(scene, "_wave_timer", null)
	if timer is Timer and is_instance_valid(timer):
		return int(ceil(timer.time_left))
	return -1

# Mirrors PlayerUIElements.update_hud: the bar, its "13 / 15" label, and the
# Tardigrade hit-protection counter that turns the bar purple.
func _add_health(state: Dictionary, run_data, scene, scene_name: String, p: int) -> void:
	var hp = _call_or(run_data, "get_player_current_health", [p], 0)
	var max_hp = _call_or(run_data, "get_player_max_health", [p], 0)
	var shields = 0
	var keys = _autoload("Keys")
	var player = null
	if scene_name == "Main":
		var players = _get_or(scene, "_players", [])
		if players is Array and players.size() > p and is_instance_valid(players[p]):
			player = players[p]
	if player != null:
		var cur = _get_or(player, "current_stats", null)
		var mx = _get_or(player, "max_stats", null)
		hp = _get_or(cur, "health", hp)
		max_hp = _get_or(mx, "health", max_hp)
		shields = _get_or(player, "_hit_protection", 0)
	elif keys:
		# Between waves the player node is gone; show what the next wave starts with.
		shields = _call_or(run_data, "get_player_effect", [_get_or(keys, "hit_protection_hash", 0), p], 0)
	state["hp"] = int(max(hp, 0))
	state["max_hp"] = int(max_hp)
	state["shields"] = int(shields)
	if shields > 0 and ResourceLoader.exists(SHIELD_ICON):
		state["shield_icon"] = _export_texture(load(SHIELD_ICON), "hit_protection")
	if keys:
		state["hp_label"] = _call_or(run_data, "get_player_effect", [_get_or(keys, "die_in_one_hit_hash", 0), p], 0) != 1
	if player != null and player.has_method("uses_materials_as_health"):
		state["hp_bar"] = not player.uses_materials_as_health()

func _add_weapons(state: Dictionary, run_data, p: int) -> void:
	var weapons = _call_or(run_data, "get_player_weapons_ref", [p], [])
	var shown := []
	for w in weapons:
		if shown.size() >= MAX_SHOWN_WEAPONS:
			break
		var tier = _get_or(w, "tier", 0)
		shown.append({
			"icon": _export_texture(_get_or(w, "icon", null), str(_get_or(w, "my_id", ""))),
			"tier": tier,
			"color": _tier_color(tier),
		})
	state["weapons"] = shown
	state["weapon_count"] = weapons.size()
	var keys = _autoload("Keys")
	if keys:
		state["weapon_slots"] = int(_call_or(run_data, "get_player_effect", [_get_or(keys, "weapon_slot_hash", 0), p], 6))

# Inventory slot background, as ItemService.change_inventory_element_stylebox_from_tier.
# Common weapons have no tier color; "" tells the panel to use its neutral slot.
func _tier_color(tier: int) -> String:
	var items = _autoload("ItemService")
	if items == null or not items.has_method("get_color_from_tier"):
		return ""
	var c: Color = items.get_color_from_tier(tier)
	return "" if c == Color.white else c.to_html(false)

# --- stats, laid out like the pause screen's Primary / Secondary tabs ----------------
# [key, label key (or ""), reverse]. Hidden rows from stats_container.tscn are left out.

const PRIMARY_LEFT := ["STAT_MAX_HP", "STAT_HP_REGENERATION", "STAT_LIFESTEAL",
	"STAT_PERCENT_DAMAGE", "STAT_MELEE_DAMAGE", "STAT_RANGED_DAMAGE",
	"STAT_ELEMENTAL_DAMAGE", "STAT_ATTACK_SPEED"]
const PRIMARY_RIGHT := ["STAT_CRIT_CHANCE", "STAT_ENGINEERING", "STAT_RANGE", "STAT_ARMOR",
	"STAT_DODGE", "STAT_SPEED", "STAT_LUCK", "STAT_HARVESTING"]
const SECONDARY_LEFT := [
	["CONSUMABLE_HEAL", "", false], ["heal_when_pickup_gold", "CHANCE_HEAL_ON_GOLD", false],
	["XP_GAIN", "", false], ["PICKUP_RANGE", "", false], ["ITEMS_PRICE", "", true],
	["EXPLOSION_DAMAGE", "", false], ["EXPLOSION_SIZE", "", false], ["BOUNCE", "", false],
	["PIERCING", "", false], ["PIERCING_DAMAGE", "", false], ["DAMAGE_AGAINST_BOSSES", "", false]]
const SECONDARY_RIGHT := [
	["STRUCTURE_ATTACK_SPEED", "", false], ["STRUCTURE_RANGE", "", false],
	["BURNING_COOLDOWN_REDUCTION", "", false], ["BURNING_SPREAD", "", false],
	["KNOCKBACK", "", false], ["CHANCE_DOUBLE_GOLD", "", false], ["FREE_REROLLS", "", false],
	["TREES", "", false], ["NUMBER_OF_ENEMIES", "PCT_NUMBER_OF_ENEMIES", false],
	["ENEMY_SPEED", "PCT_ENEMY_SPEED", true], ["REROLL_PRICE", "", true]]

func _add_stats(state: Dictionary, p: int) -> void:
	var keys = _autoload("Keys")
	var utils = _autoload("Utils")
	if keys == null or utils == null:
		return
	var progress = _autoload("ProgressData")
	var primary_left := []
	var primary_right := []
	for k in PRIMARY_LEFT:
		primary_left.append(_primary_stat(k, p))
	for k in PRIMARY_RIGHT:
		primary_right.append(_primary_stat(k, p))
	# DLC stats sit at the top of the primary list in the game; the panel puts Evolution
	# above the left column and Curse above the right one.
	if progress and _call_or(progress, "is_evolution_active", [], false):
		state["evolution"] = _primary_stat("STAT_EVOLUTION", p)
	if progress and _call_or(progress, "is_curse_active", [], false):
		state["curse"] = _primary_stat("STAT_CURSE", p)
	var secondary_left := []
	var secondary_right := []
	for s in SECONDARY_LEFT:
		secondary_left.append(_secondary_stat(s[0], s[1], s[2], p))
	for s in SECONDARY_RIGHT:
		secondary_right.append(_secondary_stat(s[0], s[1], s[2], p))
	state["primary"] = [primary_left, primary_right]
	state["secondary"] = [secondary_left, secondary_right]

# Mirrors StatContainer.update_player_stat: value text with caps, and its colors.
func _primary_stat(key: String, p: int) -> Dictionary:
	var keys = _autoload("Keys")
	var run_data = _autoload("RunData")
	var hsh: int = keys.generate_hash(key.to_lower())
	var v: float = _autoload("Utils").get_stat(hsh, p)
	var text := str(int(v))
	var cap_effect := ""
	match key:
		"STAT_DODGE":
			var cap = run_data.get_player_effect(keys.dodge_cap_hash, p)
			if cap < v or cap < 60:
				text += " | " + str(int(cap))
		"STAT_MAX_HP": cap_effect = "hp_cap_hash"
		"STAT_SPEED": cap_effect = "speed_cap_hash"
		"STAT_CRIT_CHANCE": cap_effect = "crit_chance_cap_hash"
		"STAT_CURSE":
			if v < 0.0:
				text += " | " + str(int(run_data.get_player_effect(keys.curse_cap_hash, p)))
		"STAT_EVOLUTION":
			if v < 0.0:
				text = str(int(abs(v)))
	if cap_effect != "":
		var cap = run_data.get_player_effect(_get_or(keys, cap_effect, 0), p)
		if cap < _get_or(_autoload("Utils"), "LARGE_NUMBER", 1e9):
			text += " | " + str(int(cap))

	var stat = _call_or(_autoload("ItemService"), "get_stat", [hsh], null)
	var color := _value_color(v, false)
	var out := {"label": tr(key), "value": text}
	if stat:
		out["icon"] = _export_texture(_get_or(stat, "small_icon", null), key.to_lower())
		var over: Color = _get_or(stat, "color_override", Color.black)
		var neg: Color = _get_or(stat, "negative_color_override", Color.black)
		if over != Color.black and _get_or(stat, "has_negative_color_override", false):
			out["bar"] = v
			out["bar_pos"] = over.to_html(false)
			out["bar_neg"] = neg.to_html(false)
			if key == "STAT_EVOLUTION" and run_data.is_dual_evolution(p):
				color = "ffffff"
				out["dual"] = true
			elif v > 0:
				color = over.to_html(false)
			elif v < 0:
				color = neg.to_html(false)
			else:
				color = "ffffff"
		elif over != Color.black:
			color = over.to_html(false)
	out["color"] = color
	return out

# Mirrors SecondaryStatContainer.update_player_stat.
func _secondary_stat(key: String, label_key: String, reverse: bool, p: int) -> Dictionary:
	var keys = _autoload("Keys")
	var hsh: int = keys.generate_hash(key.to_lower())
	var v = _autoload("Utils").get_stat(hsh, p)
	if key == "STRUCTURE_ATTACK_SPEED":
		v = _call_or(_autoload("WeaponService"), "get_structure_attack_speed", [p], v)
	var text := str(int(v))
	if key == "ENEMY_SPEED" and v < Unit.MIN_ENEMY_SPEED:
		text += " | " + str(Unit.MIN_ENEMY_SPEED)
	return {
		"label": tr(label_key if label_key != "" else key),
		"value": text,
		"color": _value_color(v, reverse),
	}

func _value_color(v: float, reverse: bool) -> String:
	var settings = _get_or(_autoload("ProgressData"), "settings", {})
	if (v > 0 and not reverse) or (v < 0 and reverse):
		return Color(settings.get("color_positive", "00ff00")).to_html(false)
	if (v < 0 and not reverse) or (v > 0 and reverse):
		return Color(settings.get("color_negative", "ff0000")).to_html(false)
	return "ffffff"

# --- assets --------------------------------------------------------------------------

# Start each launch with an empty folder, so a game or mod update can't leave stale art.
func _reset_assets() -> void:
	var dir := Directory.new()
	if dir.open(ASSET_DIR) == OK:
		dir.list_dir_begin(true, true)
		var f := dir.get_next()
		while f != "":
			if f != LOGO_FILE:
				dir.remove(f)
			f = dir.get_next()
		dir.list_dir_end()
	else:
		dir.make_dir_recursive(ASSET_DIR)

# The main menu shows a logo scene that depends on the chosen key art (Primal Dread's has
# leaves and a subtitle over the Brotato logo). Render a fresh copy of that scene in an
# offscreen transparent viewport and save it, cropped to what was drawn.
func _capture_logo(scene) -> void:
	var container = scene.find_node("LogoContainer", true, false)
	if container == null or container.get_child_count() == 0:
		return
	var path: String = container.get_child(container.get_child_count() - 1).filename
	if path == "" or not ResourceLoader.exists(path):
		return
	var logo = load(path).instance()
	# The base-game logo is a single TextureRect: save its texture as is.
	if logo is TextureRect and logo.get_child_count() == 0 and logo.texture != null:
		var tex_img: Image = logo.texture.get_data()
		logo.free()
		if tex_img != null:
			if tex_img.is_compressed():
				tex_img.decompress()
			tex_img.save_png(ASSET_DIR + "/" + LOGO_FILE)
		return
	var vp := Viewport.new()
	vp.size = LOGO_SIZE
	vp.transparent_bg = true
	vp.usage = Viewport.USAGE_2D
	vp.render_target_v_flip = true
	vp.render_target_update_mode = Viewport.UPDATE_ALWAYS
	add_child(vp)
	vp.add_child(logo)
	if logo is Control:
		logo.rect_size = LOGO_SIZE
	for i in 3:
		yield(get_tree(), "idle_frame")
	var img: Image = vp.get_texture().get_data()
	vp.queue_free()
	if img == null:
		return
	var used := img.get_used_rect()
	if used.size.x > 0 and used.size.y > 0:
		img.get_rect(used).save_png(ASSET_DIR + "/" + LOGO_FILE)

# Writes the texture as PNG once and returns its file name ("" if it can't be read).
func _export_texture(tex, fallback_id: String) -> String:
	if not (tex is Texture):
		return ""
	var id: String = tex.resource_path if tex.resource_path != "" else fallback_id
	if id == "":
		return ""
	var name := "%x.png" % hash(id)
	if _exported.has(name):
		return name if _exported[name] else ""
	var img: Image = tex.get_data()
	var ok := false
	if img != null:
		if img.is_compressed():
			img.decompress()
		ok = not img.is_compressed() and img.save_png(ASSET_DIR + "/" + name) == OK
	_exported[name] = ok
	return name if ok else ""

func _export_file(src: String, name: String) -> String:
	if _exported.has(name):
		return name if _exported[name] else ""
	var ok := false
	var f := File.new()
	if f.open(src, File.READ) == OK:
		var bytes := f.get_buffer(f.get_len())
		f.close()
		var out := File.new()
		if out.open(ASSET_DIR + "/" + name, File.WRITE) == OK:
			out.store_buffer(bytes)
			out.close()
			ok = true
	_exported[name] = ok
	return name if ok else ""

# --- defensive helpers ---------------------------------------------------------------
func _autoload(n: String):
	return get_tree().root.get_node_or_null(n)

func _get_or(obj, prop: String, fallback):
	if obj == null:
		return fallback
	if obj is Dictionary:
		return obj.get(prop, fallback)
	if obj is Object and prop in obj:
		return obj.get(prop)
	return fallback

func _call_or(obj, method: String, args: Array, fallback):
	if obj is Object and obj.has_method(method):
		return obj.callv(method, args)
	return fallback
