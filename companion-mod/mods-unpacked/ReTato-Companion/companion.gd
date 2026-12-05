extends Node
# Reads Brotato's run state and pushes it to the Android second screen.
#
# Checked against Brotato 1.2.0.6 (multiplayer API: everything takes a player_index).
# Lookups still go through _get_or()/_call_or() so a future game update shows a blank
# field instead of crashing the game.

const PUSH_INTERVAL := 0.25
const PROTOCOL_VERSION := 1

var _bridge: Object
var _accum := 0.0
var _speed_up := false
const SPEED_UP_SCALE := 1.5

func _ready() -> void:
	pause_mode = Node.PAUSE_MODE_PROCESS   # keep updating the panel while paused
	_bridge = Engine.get_singleton("ReTatoCompanion")
	if _bridge.protocol_version() != PROTOCOL_VERSION:
		push_warning("ReTato: companion protocol mismatch")
	_bridge.connect("command", self, "_on_command")

func _process(delta: float) -> void:
	_apply_speed()
	_accum += delta
	if _accum < PUSH_INTERVAL:
		return
	_accum = 0.0
	_bridge.push_state(to_json(_snapshot()))

func _snapshot() -> Dictionary:
	var scene := get_tree().current_scene
	var scene_name: String = scene.name if scene else ""
	var state := {
		"v": PROTOCOL_VERSION,
		"scene": _scene_kind(scene_name),
		"paused": get_tree().paused,
		"auto_aim": _auto_aim(),
		"speed_up": _speed_up,
	}
	var run_data = _autoload("RunData")
	if run_data == null or _get_or(run_data, "players_data", []).empty():
		return state
	var p := 0  # player 1; the panel follows the local first player in co-op
	state["wave"] = _get_or(run_data, "current_wave", 0)
	state["materials"] = _call_or(run_data, "get_player_gold", [p], 0)
	state["hp"] = _call_or(run_data, "get_player_current_health", [p], 0)
	state["max_hp"] = _call_or(run_data, "get_player_max_health", [p], 0)
	state["level"] = _call_or(run_data, "get_player_level", [p], 0)
	state["xp"] = int(_call_or(run_data, "get_player_xp", [p], 0))
	state["xp_next"] = int(_call_or(run_data, "get_next_level_xp_needed", [p], 0))
	state["wave_time_left"] = _wave_time_left(run_data)
	state["stats"] = _stats(p)
	state["weapons"] = _named_list(_call_or(run_data, "get_player_weapons_ref", [p], []))
	state["items"] = _item_counts(_call_or(run_data, "get_player_items_ref", [p], []))
	return state

func _scene_kind(n: String) -> String:
	match n:
		"Main": return "run"
		"Shop", "CoopShop": return "shop"
		"TitleScreen": return "menu"
		_: return n.to_lower()

# --- stats shown on the panel; keys are Brotato stat ids, labels are ours -------------
const STATS := [
	["stat_max_hp", "Max HP"], ["stat_hp_regeneration", "HP Regen"],
	["stat_lifesteal", "% Life Steal"], ["stat_percent_damage", "% Damage"],
	["stat_melee_damage", "Melee Dmg"], ["stat_ranged_damage", "Ranged Dmg"],
	["stat_elemental_damage", "Elemental Dmg"], ["stat_attack_speed", "% Atk Speed"],
	["stat_crit_chance", "% Crit"], ["stat_engineering", "Engineering"],
	["stat_range", "Range"], ["stat_armor", "Armor"], ["stat_dodge", "% Dodge"],
	["stat_speed", "% Speed"], ["stat_luck", "Luck"], ["stat_harvesting", "Harvesting"],
]

const CAPPED_STATS := ["stat_max_hp", "stat_speed", "stat_dodge", "stat_crit_chance", "stat_curse"]

func _stats(p: int) -> Array:
	var out := []
	var utils = _autoload("Utils")
	var keys = _autoload("Keys")
	if utils == null or keys == null:
		return out
	for s in STATS:
		# Stats are keyed by hash (Keys.<id>_hash). Only a few stats have caps, and
		# get_capped_stat logs an error for the rest.
		var hsh = _get_or(keys, s[0] + "_hash", null)
		if hsh == null:
			continue
		var fn := "get_capped_stat" if s[0] in CAPPED_STATS else "get_stat"
		var v = _call_or(utils, fn, [hsh, p], 0)
		out.append({"name": s[1], "value": str(int(round(v)))})
	return out

func _wave_time_left(run_data) -> float:
	var timer = _get_or(run_data, "wave_timer", null)
	if timer is Timer and is_instance_valid(timer):
		return timer.time_left
	return 0.0

func _named_list(arr) -> Array:
	var out := []
	for w in arr:
		out.append({"name": tr(str(_get_or(w, "name", "?"))), "tier": _get_or(w, "tier", 0)})
	return out

func _item_counts(arr) -> Array:
	var counts := {}
	var order := []
	for it in arr:
		var n := tr(str(_get_or(it, "name", "?")))
		if not counts.has(n):
			order.append(n)
		counts[n] = counts.get(n, 0) + 1
	var out := []
	for n in order:
		out.append({"name": n, "count": counts[n]})
	return out

# --- commands from the bottom-screen touch buttons -----------------------------------
func _on_command(name: String, arg: String) -> void:
	match name:
		"pause":
			# main.gd opens its pause menu on Input.is_action_just_released("ui_pause").
			_tap_action("ui_pause")
		"toggle_auto_aim":
			var progress = _autoload("ProgressData")
			if progress:
				var s = _get_or(progress, "settings", {})
				if s is Dictionary and s.has("manual_aim"):
					s["manual_aim"] = not s["manual_aim"]
		"toggle_speed":
			_speed_up = not _speed_up
			_apply_speed()

# Speed-up only applies during waves; menus and the shop stay at normal speed.
func _apply_speed() -> void:
	var scene := get_tree().current_scene
	var want := SPEED_UP_SCALE if _speed_up and scene and scene.name == "Main" else 1.0
	if Engine.time_scale != want:
		Engine.time_scale = want

# The game's setting is "manual_aim"; auto-aim is its opposite.
func _auto_aim() -> bool:
	var progress = _autoload("ProgressData")
	var s = _get_or(progress, "settings", {}) if progress else {}
	return not (s is Dictionary and s.get("manual_aim", false))

func _tap_action(action: String) -> void:
	var ev := InputEventAction.new()
	ev.action = action
	ev.pressed = true
	Input.parse_input_event(ev)
	yield(get_tree().create_timer(0.05, true), "timeout")
	var up := InputEventAction.new()
	up.action = action
	up.pressed = false
	Input.parse_input_event(up)

# --- defensive helpers ---------------------------------------------------------------
func _has_autoload(n: String) -> bool:
	return get_tree().root.has_node(n)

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
