extends Node
# Menus stop at the ends instead of wrapping straight around.
#
# Brotato links some menus' last button back to the first (and vice versa), so moving
# past the end jumps to the other end. Here a move that would wrap is held back once: the
# first press at the end does nothing, the next separate press wraps as before. Holding the
# stick or D-pad never wraps; let go and press again. Only vertical moves are affected, and
# menus that don't wrap behave exactly as before.
#
# Brotato moves focus in two ways, and both are covered:
# - Godot's own focus navigation (title screen): handled in _input below.
# - Its "focus emulator" (pause menu and other in-run menus): the script extension
#   extensions/ui/menus/global/focus_emulator.gd asks this node through Engine meta.

const META_KEY := "twicebaked_menu_edge_stop"

# What an input event means for one action.
enum Press { NONE, RELEASED, REPEAT, FRESH }

const DIRECTIONS := {
	"ui_up": MARGIN_TOP,
	"ui_down": MARGIN_BOTTOM,
}

var _held := {}  # action -> true while that direction is held
var _armed_control: Control = null
var _armed_action := ""


func _init() -> void:
	# The pause menu runs with the game paused; keep receiving input then too.
	pause_mode = PAUSE_MODE_PROCESS
	Engine.set_meta(META_KEY, self)


# --- Shared logic -------------------------------------------------------------------------

## Records the event for `action` and says whether it is a new press, a repeat (stick or key
## held), a release, or unrelated.
func track(event: InputEvent, action: String) -> int:
	if not event.is_action(action):
		return Press.NONE
	if not event.is_action_pressed(action):
		_held[action] = false
		return Press.RELEASED
	var fresh: bool = not _held.get(action, false) and not event.is_echo()
	_held[action] = true
	return Press.FRESH if fresh else Press.REPEAT


## True when moving `direction` ("ui_up"/"ui_down") from one control to the other jumps to
## the far end of the list.
func is_wrap(from: Control, to: Control, direction: String) -> bool:
	if from == null or to == null or from == to:
		return false
	var here := _center_y(from)
	var there := _center_y(to)
	return there < here if direction == "ui_down" else there > here


## Called for a move that would wrap. False on the first press at the end (and while the
## direction is held); true for the next separate press.
func allow_wrap(from: Control, action: String, fresh: bool) -> bool:
	if fresh and _armed_control == from and _armed_action == action:
		disarm()
		return true
	_armed_control = from
	_armed_action = action
	return false


func disarm() -> void:
	_armed_control = null
	_armed_action = ""


# --- Godot's own focus navigation ---------------------------------------------------------

func _input(event: InputEvent) -> void:
	for action in DIRECTIONS:
		var press := track(event, action)
		if press == Press.NONE:
			continue
		if press == Press.RELEASED:
			return
		var focused = get_viewport().gui_get_focus_owner()
		if focused == null:
			return
		_link_title_menu_ends(focused)
		var target := _explicit_neighbour(focused, action)
		if not is_wrap(focused, target, action):
			disarm()
			return
		if not allow_wrap(focused, action, press == Press.FRESH):
			get_tree().set_input_as_handled()
		return


# Only explicit links can wrap: Godot's automatic neighbour search never jumps to the far end.
func _explicit_neighbour(control: Control, action: String) -> Control:
	var path: NodePath = control.get_focus_neighbour(DIRECTIONS[action])
	if path.is_empty():
		return null
	var target = control.get_node_or_null(path)
	if target is Control and target.is_visible_in_tree():
		return target
	return null


# The title screen's left list links Resume up to Quit, but not Start (the top button when
# there's no run to resume), and Quit always links down to Start, skipping Resume. Link
# whichever button is on top and Quit to each other, so the list wraps both ways.
func _link_title_menu_ends(focused: Control) -> void:
	var list = focused.get_parent()
	if list == null or list.name != "ButtonsLeft":
		return
	var quit = list.get_node_or_null("QuitButton")
	if not (quit is Control):
		return
	var top: Control = null
	for child in list.get_children():
		if child is BaseButton and child.is_visible_in_tree():
			top = child
			break
	if top == null or top == quit:
		return
	top.focus_neighbour_top = top.get_path_to(quit)
	quit.focus_neighbour_bottom = quit.get_path_to(top)


func _center_y(control: Control) -> float:
	var r: Rect2 = control.get_global_rect()
	return r.position.y + r.size.y / 2.0
