package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.soulsbane.SoulsBane
import org.rsmod.content.quests.soulsbane.SoulsBane.Companion.SOULS_BANE
import org.rsmod.map.CoordGrid

/**
 * A Soul's Bane, one step per OSRS Wiki Quick guide step: Launa by the rift east of Varrock, the
 * rope on the rift's edge, the Room of Rage (the weapon rack, six angry creatures), the Room of
 * Fear (a dark hole, five fear reapers), the Room of Confusion (five real confusion beasts, the
 * last door), the Room of Hopelessness (five hopeless creatures, the exit), Tolna's three heads,
 * human Tolna, and Tolna again on the surface.
 *
 * Npcs are the world spawns in the rift (map squares 46-48_81) and by the rift (Launa / Tolna
 * multinpc bases). Fights aren't simulated: each kill publishes the npc's kill event at its spawn
 * (the reapers, which a dark hole spawns on a 1-in-2 roll, at that hole); Tolna's heads, which the
 * quest spawns one after another, are killed where it put them (one big hit: the hit and death
 * scripts are loaded). Loc tiles are the real map's.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SoulsBanePlaythroughTest {
    @Test
    fun GameTestState.`a souls bane playthrough`() =
        runPlaythrough(
            playthrough(SOULS_BANE, SoulsBane::class, NpcHitScript::class, NpcDeathScript::class) {
                strictTeleportArea(2944..3135, 5120..5311, "Tolna's rift: the quest telejumps between its rooms")
                // Strict mode loads combat: the test player died in Tolna's last fight (strict 50774040529). Wiki "A Soul's
                // Bane": recommended Combat 30; all 24s is combat 30.
                setCombatStats(WIKI_LEVEL)
                // Starting out: Launa by the rift.
                talk("soulbane_launa_multi", at = LAUNA, options = listOf("Yes"))
                expectState(SoulsBane.STARTED)
                expectJournal("Enter the rift with your rope.")
                give("rope")
                useOnLoc("rope", "soulbane_falloff2", near = RIFT_EDGE, radius = 0)
                expectState(SoulsBane.ROPE)
                expectNotCarrying("rope")
                expectJournal("Enter the rift with your rope.")
                locOp("soulbane_falloff2_rope", "Enter", near = RIFT_EDGE, radius = 0, expectDialogue = true)
                expectState(SoulsBane.RAGE)
                expectJournal("Use weapons from the rack to kill monsters")
                // Room 1, Anger: a weapon from the rack, then six angry creatures.
                locOp("soulbane_rack_all", "Take-from", near = RACK, radius = 1, options = listOf("The Sword"), expectDialogue = true)
                expectCarrying("soulbane_anger_swordq")
                npcKilled("soulbane_anger_unicorn", at = UNICORN)
                npcKilled("soulbane_anger_bear", at = BEAR)
                npcKilled("soulbane_anger_rat", at = RAT)
                npcKilled("soulbane_anger_goblin", at = GOBLIN)
                npcKilled("soulbane_anger_unicorn", at = UNICORN)
                expectState(SoulsBane.RAGE)
                npcKilled("soulbane_anger_bear", at = BEAR)
                expectState(SoulsBane.RAGE_DONE)
                expectJournal("Head east to the next cave.")
                locOp("soul_bane_awall_void_exit", "Enter", near = RAGE_EXIT, radius = 1, expectDialogue = true)
                expectJournal("Look inside the dark holes")
                // Room 2, Fear: a dark hole, then five reapers.
                locOp("soul_bane_fwall_void6", "Look-inside", near = HOLE, radius = 1, expectDialogue = true)
                // Each kill counts when the reaper dies; the tally is checked after each so a closed chat is not re-killed.
                for (tally in 1..4) {
                    npcKilled("soulbane_fear_reaper", at = REAPER, scripted = true)
                    expectVarbit("soulbane_fear_killedtally", tally)
                }
                expectState(SoulsBane.RAGE_DONE)
                expectJournal("Kill 5 or 6 reapers to get a cutscene.")
                npcKilled("soulbane_fear_reaper", at = REAPER, scripted = true)
                expectState(SoulsBane.FEAR_DONE)
                expectJournal("Enter the black hole to the west.")
                locOp("soul_bane_fwall_exit", "Enter", near = FEAR_EXIT, radius = 1, expectDialogue = true)
                expectJournal("Defeat confusion beasts until you find the one that takes damage.")
                // Room 3, Confusion: the real beast, five times; the last door opens.
                for (door in 1..4) {
                    npcKilled("soulbane_confu_creeper", at = CREEPER)
                    expectVarbit("soulbane_confu_door${door}pres", 1)
                }
                expectState(SoulsBane.FEAR_DONE)
                expectJournal("Repeat until one door remains")
                npcKilled("soulbane_confu_creeper", at = CREEPER)
                expectState(SoulsBane.CONFUSION_DONE)
                expectJournal("Enter the remaining confusing door.")
                locOp("soul_bane_con_door6_open1", "Enter", near = LAST_DOOR, radius = 0, expectDialogue = true)
                expectJournal("Kill all the hopeless creatures 3 times each.")
                // Room 4, Hopelessness: five hopeless creatures, then the exit.
                npcKilled("soulbane_hope_monst1", at = HOPE_1)
                expectVarbit("soulbane_hope_killedtally", 1)
                npcKilled("soulbane_hope_monst2", at = HOPE_2)
                expectVarbit("soulbane_hope_killedtally", 2)
                npcKilled("soulbane_hope_monst3", at = HOPE_3)
                expectVarbit("soulbane_hope_killedtally", 3)
                npcKilled("soulbane_hope_monst1", at = HOPE_1)
                expectVarbit("soulbane_hope_killedtally", 4)
                expectState(SoulsBane.CONFUSION_DONE)
                npcKilled("soulbane_hope_monst2", at = HOPE_2)
                expectState(SoulsBane.HOPE_DONE)
                expectJournal("Cross the bridge and prepare to fight Tolna")
                // Tolna's three heads, one after another.
                locOp("soul_bane_hwall_void_exit", "Use", near = HOPE_EXIT, radius = 1, expectDialogue = true)
                expectJournal("Kill the 3 heads.")
                // Tolna's heads are fought for real at the Wiki's recommended level, with armour and food (the first room's
                // melee weapons are the quest's own, so the kit goes on only here).
                combat = true
                with(TOLNA_KIT) { pack() }
                fightToDeath("soulbane_final_tolna1", WIKI_LEVEL, at = FINAL_TOLNA, maxTicks = 1500, spawned = true, food = TOLNA_KIT.gear.food)
                fightToDeath("soulbane_final_tolna2", WIKI_LEVEL, at = FINAL_TOLNA, maxTicks = 1500, spawned = true, food = TOLNA_KIT.gear.food)
                expectState(SoulsBane.HOPE_DONE)
                fightToDeath("soulbane_final_tolna3", WIKI_LEVEL, at = FINAL_TOLNA, maxTicks = 1500, spawned = true, food = TOLNA_KIT.gear.food)
                expectState(SoulsBane.BODY_DONE)
                expectJournal("Talk to Tolna.")
                // Human Tolna sends you back up; Tolna again on the surface.
                npcOpFrom("soulbane_tolna", "Talk-to", dx = 1, dz = 0, expectDialogue = true)
                expectState(SoulsBane.FREED)
                expectJournal("Talk to him again on the surface.")
                talk("soulbane_tolna_multi", at = TOLNA_SURFACE)
                expectComplete()
                expectCarrying("coins", 500)
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, SOULS_BANE.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** Wiki "A Soul's Bane": recommended Combat 30; all 24s is combat 30. */
        val WIKI_LEVEL = CombatStats(attack = 24, strength = 24, defence = 24, hitpoints = 24, ranged = 24, magic = 24, prayer = 24)

        /** Mithril melee (every piece needs at most 20) with lobsters: the Wiki asks for armour, a weapon and food, no kind. */
        val TOLNA_KIT =
            FightKit(
                CombatGear(
                    "souls bane melee",
                    WIKI_LEVEL,
                    weapon = "mithril_scimitar",
                    armour = listOf("mithril_full_helm", "mithril_platebody", "mithril_platelegs", "mithril_kiteshield"),
                    food = "lobster",
                ),
                why = "Wiki: Combat 30, armour, a weapon and food; mithril and lobsters are our pick for that level",
                food = 15,
            )

        /** Launa by the rift (Quest Helper 3307,3454). */
        val LAUNA = coords("0_51_53_45_61")
        val TOLNA_SURFACE = coords("0_51_53_44_60")
        /** The rift's rope multiloc (`soulbane_falloff2_rope_multi`, Quest Helper 3310,3452). */
        val RIFT_EDGE = CoordGrid(3310, 3452, 0)
        /** `soulbane_rack_multi` (Quest Helper 3012,5244). */
        val RACK = CoordGrid(3012, 5243, 0)
        val UNICORN = coords("0_47_81_8_52")
        val BEAR = coords("0_47_81_14_56")
        val RAT = coords("0_47_81_20_52")
        val GOBLIN = coords("0_47_81_12_46")
        val RAGE_EXIT = CoordGrid(3038, 5228, 0)
        /** `soul_bane_fwall_void6` (Quest Helper 3046,5240). */
        val HOLE = CoordGrid(3046, 5239, 0)
        val REAPER = CoordGrid(3047, 5239, 0)
        /** `soulbane_fwall_exit_multi` (Quest Helper 3046,5236). */
        val FEAR_EXIT = CoordGrid(3046, 5235, 0)
        val CREEPER = coords("0_47_81_47_16")
        /** `soulbane_door_multi6` (Quest Helper 3051,5200). */
        val LAST_DOOR = CoordGrid(3051, 5200, 0)
        val HOPE_1 = coords("0_47_81_7_21")
        val HOPE_2 = coords("0_47_81_17_24")
        val HOPE_3 = coords("0_47_81_22_16")
        val HOPE_EXIT = CoordGrid(3020, 5188, 0)
        /** Where the quest spawns Tolna's heads and human Tolna. */
        val FINAL_TOLNA = CoordGrid(2976, 5214, 1)
    }
}
