extends "res://singletons/run_data.gd"
# Keeps the character's face on the player.
#
# Character select previews a character by adding it as an item and removing it again.
# On touch, the selection can land while a preview copy is still in the list, so the
# character is briefly held twice. Adding the second copy draws nothing (the game only
# draws appearances for the first copy), but removing the preview copy erases the
# character's appearances even though one copy remains, so the run starts faceless.
# Only erase a character's appearances once no copy of it is left.


func remove_item_displayed(removed_item: ItemData, player_index: int) -> void:
	# remove_item updates the item count before calling this, so this is the count left.
	if removed_item is CharacterData and get_nb_item(removed_item.my_id_hash, player_index) > 0:
		return
	.remove_item_displayed(removed_item, player_index)
