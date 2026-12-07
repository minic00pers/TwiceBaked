extends "res://ui/menus/global/focus_emulator.gd"
# Brotato's pause menu (and other in-run menus) move focus through this script rather than
# Godot's own navigation. Apply the same "stop at the end, wrap on the next press" rule
# here; the rule itself lives in menu_edge_stop.gd.

const _EDGE_META := "twicebaked_menu_edge_stop"
const _EDGE_DIRECTIONS := ["ui_up", "ui_down"]
# menu_edge_stop.gd's Press values.
const _PRESS_REPEAT := 2
const _PRESS_FRESH := 3


func _get_focus_neighbour_for_event(event: InputEvent, target: Control) -> GetFocusNeighbourForEventResult:
	var edge = Engine.get_meta(_EDGE_META) if Engine.has_meta(_EDGE_META) else null
	var presses := {}
	if edge != null:
		for direction in _EDGE_DIRECTIONS:
			presses[direction] = edge.track(event, "%s_%s" % [direction, _device])

	var result = ._get_focus_neighbour_for_event(event, target)
	if edge == null or result.control == null:
		return result

	for direction in _EDGE_DIRECTIONS:
		var press: int = presses[direction]
		if press != _PRESS_FRESH and press != _PRESS_REPEAT:
			continue
		if not edge.is_wrap(target, result.control, direction):
			edge.disarm()
		elif not edge.allow_wrap(target, "%s_%s" % [direction, _device], press == _PRESS_FRESH):
			result.control = null  # stay put; the press still counts as handled
		break
	return result
