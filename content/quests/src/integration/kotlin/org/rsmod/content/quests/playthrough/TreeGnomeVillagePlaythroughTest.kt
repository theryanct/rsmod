package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.map.CoordGrid

/**
 * Tree Gnome Village, one step per Quick guide step.
 *
 * Not covered: the maze walk and Elkoy's Follow (the runner teleports next to each target), the
 * stronghold door and the ladder to the orb chest, and the fight itself (the personal combat
 * warlord dies to one hit). The ballista's x coordinate is rolled when Montai sends
 * you to the trackers; the test pins it to 0001 with the `ballista` varbit.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TreeGnomeVillagePlaythroughTest {
    @Test
    fun GameTestState.`tree gnome village playthrough`() =
        runPlaythrough(
            playthrough(
                TREE_GNOME_VILLAGE,
                TreeGnomeVillage::class,
                NpcHitScript::class,
                NpcDeathScript::class,
                TempSpawnsScript::class,
            ) {
                val bolren = coords("0_39_49_46_34") // 2542,3170
                val montai = coords("0_39_50_24_13") // 2520,3213
                val warlord = coords("0_38_51_25_38") // 2457,3302
                // Quick guide 1: King Bolren, in the middle of the maze.
                talk("king_bolren", at = bolren, options = listOf("Can I help at all?", "Yes."))
                expectState(1)
                // 2: Commander Montai, on the battlefield, wants six logs.
                talk(
                    "commander_montai",
                    at = montai,
                    options = listOf("Ok, I'll gather some wood."),
                )
                expectState(2)
                give("logs", 6)
                talk("commander_montai")
                expectState(3)
                expectNotCarrying("logs")
                // 3: Montai sends you to the three tracker gnomes for the stronghold's coordinates.
                talk("commander_montai", options = listOf("I'll try my best."))
                expectState(4)
                // Early warlord (Ryan, live): Talk-to swaps in a personal combat warlord at any
                // stage, but he has no orbs before Bolren has the first one. Afterwards the Talk-to
                // warlord must be back (the varbit that hides him resets), not gone for good.
                // (He attacks once challenged: levels to outlast him until the one-hit kills.)
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
                talk("khazard_warlord", at = warlord)
                expectVarbit("khazard_warlord_fighting", 1)
                expectNpc("khazard_warlord_combat", near = warlord)
                killSpawned(
                    "khazard_warlord_combat",
                    near = warlord,
                    mes = "The warlord has nothing of interest on him yet.",
                )
                expectState(4)
                expectVarbit("khazard_warlord_fighting", 0)
                expectNotCarrying("orbs_of_protection")
                // Challenged again, he dies uncredited (as a timed-out despawn ends him): the watch
                // timer resets the varbit.
                talk("khazard_warlord", at = warlord)
                expectVarbit("khazard_warlord_fighting", 1)
                killSpawned("khazard_warlord_combat", near = warlord, credit = false)
                idle(8)
                expectVarbit("khazard_warlord_fighting", 0)
                expectNpc("khazard_warlord_combat", near = warlord, present = false)
                // The mad tracker's x coordinate is random (0-3): pin it to 0001.
                setVarbit("ballista", 0)
                talk("tracker1", at = coords("0_39_50_8_63")) // 2504,3263
                expectVarbit("gnometracker_h", 1)
                // 2524,3257, in the jail cell behind the railing (2522-2526,3256): players talk
                // across the bars from the tile south of it (Ryan's find; the approach used to
                // stand inside the cell). The railing is copied in, so this needs the ap trigger.
                talk("tracker2", at = coords("0_39_50_28_57"), from = CoordGrid(2524, 3256, 0))
                expectVarbit("gnometracker_y", 1)
                talk("tracker3", at = coords("0_38_50_60_31")) // 2492,3231
                expectVarbit("gnometracker_x", 1)
                // 4: fire the ballista with the right x coordinate.
                locOp(
                    "catabow",
                    "Fire",
                    near = CoordGrid(2509, 3211, 0),
                    options = listOf("0001"),
                    radius = 12,
                )
                expectState(5)
                // 5: climb over the wrecked wall and take the orb from the stronghold chest.
                locOp("khazzacklowwall", "Climb-over", near = CoordGrid(2509, 3253, 0), radius = 12)
                locOp("chestclosed_khazard", "Open", near = CoordGrid(2504, 3255, 1), radius = 12)
                locOp("chestopen_khazard", "Search", near = CoordGrid(2504, 3255, 1), radius = 12)
                expectState(6)
                expectCarrying("orb_of_protection")
                // 6: the orb back to Bolren; the village was raided and the warlord has the rest.
                talk(
                    "king_bolren",
                    at = bolren,
                    options = listOf("I will find the warlord and bring back the orbs."),
                )
                expectState(7)
                expectNotCarrying("orb_of_protection")
                // 7: the Khazard warlord, west of the battlefield: talk, then kill him.
                talk("khazard_warlord", at = warlord)
                expectVarbit("khazard_warlord_fighting", 1)
                // A server restart mid-fight (he's gone) must not strand the quest: the fight flag
                // is cleared and talking to him again sends a new warlord.
                relogHere()
                expectState(7)
                expectVarbit("khazard_warlord_fighting", 0)
                expectNpc("khazard_warlord_combat", near = warlord, radius = 16, present = false)
                talk("khazard_warlord", at = warlord)
                expectVarbit("khazard_warlord_fighting", 1)
                // That he stays through a long fight (Ryan, live: gone at 10% hp) is in PersonalQuestBossTest,
                // where he really fights; here he doesn't attack.
                idle(8)
                expectNpc("khazard_warlord_combat", near = warlord, radius = 16)
                killSpawned("khazard_warlord_combat", near = warlord)
                expectState(8)
                expectVarbit("khazard_warlord_fighting", 0)
                pickUp("orbs_of_protection", near = warlord)
                expectCarrying("orbs_of_protection")
                // 8: the orbs back to Bolren.
                talk("king_bolren", at = bolren)
                expectComplete()
                expectNotCarrying("orbs_of_protection")
                expectCarrying("gnome_amulet")
            }
        )
}
