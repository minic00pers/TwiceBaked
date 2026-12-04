extends Node
# Reads Brotato's run state and pushes it to the Android second screen.
#
# !! Brotato internals (RunData fields, scene names, node paths) are guesses based on
# !! 1.1.x and MUST be checked against the decompiled scripts (tools/INSPECT_PCK.md).
# !! Every lookup goes through _get_or() so a wrong guess shows a blank field, not a crash.

const PUSH_INTERVAL := 0.25
const PROTOCOL_VERSION := 1

var _bridge: Object
var _accum := 0.0
var _speed_up := false

func _ready() -> void:
	pause_mode = Node.PAUSE_MODE_PROCESS   # keep updating the panel while paused
	_bridge = Engine.get_singleton("ReTatoCompanion")
	if _bridge.protocol_version() != PROTOCOL_VERSION:
		push_warning("ReTato: companion protocol mismatch")
	_bridge.connect("command", self, "_on_command")

func _process(delta: float) -> void:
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
	}
	var run_data = _autoload("RunData")
	if run_data == null:
		return state
	var player = _player_data(run_data)
	state["wave"] = _get_or(run_data, "current_wave", 0)
	state["materials"] = _get_or(player, "gold", 0)
	state["hp"] = _get_or(player, "current_health", 0)
	state["max_hp"] = _get_stat(run_data, "stat_max_hp")
	state["level"] = _get_or(player, "current_level", 0)
	state["xp"] = _get_or(player, "current_xp", 0)
	state["xp_next"] = _call_or(run_data, "get_next_level_xp_needed", [], 0)
	state["wave_time_left"] = _wave_time_left(scene)
	state["stats"] = _stats(run_data)
	state["weapons"] = _named_list(_get_or(player, "weapons", []))
	state["items"] = _item_counts(_get_or(player, "items", []))
	return state

func _scene_kind(n: String) -> String:
	match n:
		"Main": return "run"
		"Shop": return "shop"
		"TitleScreen", "MainMenu": return "menu"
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

func _stats(run_data) -> Array:
	var out := []
	for s in STATS:
		out.append({"name": s[1], "value": str(_get_stat(run_data, s[0]))})
	return out

func _get_stat(run_data, id: String):
	# Brotato 1.1 multiplayer API takes a player index; older builds don't.
	var v = _call_or(_autoload("Utils"), "get_stat", [id, 0], null)
	if v == null:
		v = _call_or(run_data, "get_stat", [id], 0)
	return v

func _player_data(run_data):
	var players = _get_or(run_data, "players_data", null)
	if players is Array and players.size() > 0:
		return players[0]
	return run_data

func _wave_time_left(scene) -> float:
	if scene == null:
		return 0.0
	var timer = scene.get_node_or_null("WaveTimer")
	return timer.time_left if timer is Timer else 0.0

func _named_list(arr) -> Array:
	var out := []
	for w in arr:
		out.append({"name": tr(str(_get_or(w, "name", "?"))), "tier": _get_or(w, "tier", 0)})
	return out

func _item_counts(arr) -> Array:
	var counts := {}
	for it in arr:
		var n := tr(str(_get_or(it, "name", "?")))
		counts[n] = counts.get(n, 0) + 1
	var out := []
	for n in counts:
		out.append({"name": n, "count": counts[n]})
	return out

# --- commands from the bottom-screen touch buttons -----------------------------------
func _on_command(name: String, arg: String) -> void:
	match name:
		"pause":
			# Simulate the pause action so the game's own pause menu opens.
			var ev := InputEventAction.new()
			ev.action = "ui_pause" if InputMap.has_action("ui_pause") else "ui_cancel"
			ev.pressed = true
			Input.parse_input_event(ev)
		"toggle_auto_aim":
			var progress = _autoload("ProgressData")
			if progress:
				var s = _get_or(progress, "settings", {})
				if s is Dictionary and s.has("manual_aim"):
					s["manual_aim"] = not s["manual_aim"]
		"toggle_speed":
			_speed_up = not _speed_up
			Engine.time_scale = 1.5 if _speed_up else 1.0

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
