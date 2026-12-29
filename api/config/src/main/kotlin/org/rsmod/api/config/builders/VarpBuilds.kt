package org.rsmod.api.config.builders

import org.rsmod.api.type.builders.varp.VarpBuilder

internal object VarpBuilds : VarpBuilder() {
    init {
        build("music_playlist") { temporary = true }
        build("music_temp_state_3") { temporary = true }
        build("music_temp_state_2") { temporary = true }
        build("music_temp_state_1") { temporary = true }

        build("gameframe")
        // Achievement Diaries: "do X 5 times" counters for varp-bit tasks (4 bits each, saved).
        // Skilling 65697.
        build("diary_counts")
        // Slots 8-15 (world 65816).
        build("diary_counts2")
        // Slots 16-23 and 24-31 (world 65819, 65820).
        build("diary_counts3")
        build("diary_counts4")
        // Sir Renitee's family crest (1-16 = his list; 0 = not yet changed, the name-picked one) (world 65818).
        build("family_crest")
        // Xeric's talisman charges (skilling 65589): lizardman fangs added, one per teleport.
        build("xeric_talisman_charges")

        build("pk_prey1") { temporary = true }
        build("pk_prey2") { temporary = true }
        build("pk_predator1") { temporary = true }
        build("pk_predator2") { temporary = true }
        build("pk_predator3") { temporary = true }

        build("prayer_drain") { temporary = true }
        build("playtime")
        build("generic_temp_state_65516") { temporary = true }
        build("dinhs_passive_delay") { temporary = true }
        build("com_maxhit")
        build("forinthry_surge_expiration")
        build("saved_autocast_state_staff")
        build("saved_autocast_state_bladed_staff")
        build("lastcombat") { temporary = true }
        build("lastcombat_pvp") { temporary = true }
        build("aggressive_npc") { temporary = true }

        build("temp_restore_65527")
        build("generic_temp_coords_65529") { temporary = true }
        build("inv_capacity_65530")
        build("generic_storage_65531")

        // Local feature toggles (see org.rsmod.api.player.features). Perm: saved per character.
        // One-off save migrations already applied (see content/other/migrations). Perm.
        build("migration_flags")
        build("feature_flags")
        build("feature_flags_2")
        build("feature_skillxp_attack")
        build("feature_skillxp_defence")
        build("feature_skillxp_strength")
        build("feature_skillxp_hitpoints")
        build("feature_skillxp_ranged")
        build("feature_skillxp_prayer")
        build("feature_skillxp_magic")
        build("feature_skillxp_cooking")
        build("feature_skillxp_woodcutting")
        build("feature_skillxp_fletching")
        build("feature_skillxp_fishing")
        build("feature_skillxp_firemaking")
        build("feature_skillxp_crafting")
        build("feature_skillxp_smithing")
        build("feature_skillxp_mining")
        build("feature_skillxp_herblore")
        build("feature_skillxp_agility")
        build("feature_skillxp_thieving")
        build("feature_skillxp_slayer")
        build("feature_skillxp_farming")
        build("feature_skillxp_runecrafting")
        build("feature_skillxp_hunter")
        build("feature_skillxp_construction")
        build("feature_skillxp_sailing")
        build("feature_slayer_points")
        build("feature_minigame_points")
        build("feature_thieving_success")
        // Bosses: difficulty, auto-prayer, drop multiplier (world 65813); tips seen (65814).
        build("feature_boss")
        build("boss_tips_seen")
        build("boss_tips_seen_2") // 65817 (world range, given to skilling): boss tips bits 32-63.
        // Boss entry prompts answered "Yes, and don't ask again." (world 65851): one bit per boss index 0-31.
        build("boss_confirm_off")
        // Barrows run state (world 65815): tunnel brother, brothers spawned this run.
        build("barrows_run")
        // Chatbox public/private/trade filters (world 65831): org.rsmod.api.player.social.ChatFilters.
        build("chat_filters")
        // Valuable drop notification threshold (world 65832): Feature.LootDropNotifications.
        build("loot_notify_value")
        // The Gauntlet's reward chest (world 65847): 1 from a Crystalline Hunllef kill until the chest pays.
        build("hunllef_owed")
    }
}
