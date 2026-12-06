extends Node
# Loaded by Godot Mod Loader. Only activates when the TwiceBaked Android singleton exists,
# so the same zip is harmless on PC.

const MOD_DIR := "TwiceBaked-Companion"

func _init() -> void:
	if not Engine.has_singleton("TwiceBakedCompanion"):
		return
	ModLoaderMod.install_script_extension("res://mods-unpacked/%s/extensions/singletons/run_data.gd" % MOD_DIR)
	var companion = load("res://mods-unpacked/%s/companion.gd" % MOD_DIR).new()
	companion.name = "TwiceBakedCompanion"
	add_child(companion)
