extends Node
# Loaded by Godot Mod Loader. Only activates when the ReTato Android singleton exists,
# so the same zip is harmless on PC.

const MOD_DIR := "ReTato-Companion"

func _init() -> void:
	if not Engine.has_singleton("ReTatoCompanion"):
		return
	ModLoaderMod.install_script_extension("res://mods-unpacked/%s/extensions/singletons/run_data.gd" % MOD_DIR)
	var companion = load("res://mods-unpacked/%s/companion.gd" % MOD_DIR).new()
	companion.name = "ReTatoCompanion"
	add_child(companion)
