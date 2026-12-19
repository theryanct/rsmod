package org.rsmod.content.quests.playthrough

/**
 * What a player of [stats] wears and carries into a test fight ([PlaythroughBuilder.putOn]): a low, medium and end
 * game set, each for melee, ranged and magic. Only items without a quest to wear them; their levels are the game's own
 * to check. [runes]: for [CASTS] casts of [spell], less what the staff supplies.
 */
class CombatGear(
    val name: String,
    val stats: CombatStats,
    val weapon: String,
    val armour: List<String>,
    val food: String,
    val ammo: String? = null,
    val spell: String? = null,
    val runes: Map<String, Int> = emptyMap(),
) {
    override fun toString(): String = name

    companion object {
        const val CASTS = 20
        const val AMMO = 100
        const val FOOD = 3

        val LOW_MELEE =
            CombatGear(
                "low melee",
                CombatStats.LOW,
                weapon = "rune_scimitar",
                armour = listOf("rune_full_helm", "rune_chainbody", "rune_platelegs", "rune_kiteshield", "amulet_of_power"),
                food = "lobster",
            )
        val LOW_RANGED =
            CombatGear(
                "low ranged",
                CombatStats.LOW,
                weapon = "yew_shortbow",
                ammo = "rune_arrow",
                armour = listOf("coif", "studded_body", "dragonhide_chaps", "dragon_vambraces", "amulet_of_power"),
                food = "lobster",
            )
        val LOW_MAGIC =
            CombatGear(
                "low magic",
                CombatStats.LOW,
                weapon = "mystic_fire_staff",
                armour = listOf("mystic_hat", "mystic_robe_top", "mystic_robe_bottom", "mystic_gloves", "mystic_boots", "amulet_of_magic"),
                food = "lobster",
                spell = "magic_spellbook:fire_bolt",
                runes = mapOf("airrune" to 3, "chaosrune" to 1),
            )
        val MEDIUM_MELEE =
            CombatGear(
                "medium melee",
                CombatStats.MEDIUM,
                weapon = "abyssal_whip",
                armour =
                    listOf(
                        "dragon_med_helm", "bandos_chestplate", "bandos_skirt", "dragon_parryingdagger", "dragon_boots",
                        "enchanted_onyx_amulet", "tzhaar_cape_fire",
                    ),
                food = "shark",
            )
        val MEDIUM_RANGED =
            CombatGear(
                "medium ranged",
                CombatStats.MEDIUM,
                weapon = "xbows_crossbow_runite",
                ammo = "xbows_crossbow_bolts_runite",
                armour =
                    listOf(
                        "armadyl_helmet", "black_dragonhide_body", "black_dragonhide_chaps", "black_dragon_vambraces",
                        "odium_ward", "enchanted_onyx_amulet",
                    ),
                food = "shark",
            )
        val MEDIUM_MAGIC =
            CombatGear(
                "medium magic",
                CombatStats.MEDIUM,
                weapon = "barrows_ahrim_weapon",
                armour =
                    listOf("barrows_ahrim_head", "barrows_ahrim_body", "barrows_ahrim_legs", "mystic_gloves", "mystic_boots", "occult_necklace"),
                food = "shark",
                spell = "magic_spellbook:fire_blast",
                runes = mapOf("firerune" to 5, "airrune" to 4, "deathrune" to 1),
            )
        val END_GAME_MELEE =
            CombatGear(
                "end game melee",
                CombatStats.END_GAME,
                weapon = "ghrazi_rapier",
                armour =
                    listOf(
                        "torva_helm", "torva_chest", "torva_legs", "infernal_defender", "primordial_boots", "ferocious_gloves",
                        "zenyte_amulet_enchanted", "infernal_cape", "berzerker_ring",
                    ),
                food = "anglerfish",
            )
        val END_GAME_RANGED =
            CombatGear(
                "end game ranged",
                CombatStats.END_GAME,
                weapon = "twisted_bow",
                ammo = "dragon_arrow",
                armour =
                    listOf(
                        "masori_mask_fortified", "masori_body_fortified", "masori_chaps_fortified", "zaryte_vambraces", "pegasian_boots",
                        "zenyte_necklace_enchanted", "ranger_ring",
                    ),
                food = "anglerfish",
            )
        val END_GAME_MAGIC =
            CombatGear(
                "end game magic",
                CombatStats.END_GAME,
                weapon = "kodai_wand",
                armour =
                    listOf(
                        "ancestral_hat", "ancestral_robe_top", "ancestral_robe_bottom", "elidinis_ward_fortified", "eternal_boots",
                        "zenyte_bracelet_enchanted", "occult_necklace", "seer_ring",
                    ),
                food = "anglerfish",
                spell = "magic_spellbook:fire_surge",
                runes = mapOf("firerune" to 10, "airrune" to 7, "wrathrune" to 1),
            )

        val ALL =
            listOf(
                LOW_MELEE, LOW_RANGED, LOW_MAGIC, MEDIUM_MELEE, MEDIUM_RANGED, MEDIUM_MAGIC, END_GAME_MELEE, END_GAME_RANGED, END_GAME_MAGIC,
            )
    }
}
