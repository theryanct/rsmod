package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.map.CoordGrid

/**
 * In Search of the Myreque moved to its spec (rsmod-backlog#1308): a save from before, at any stage the quest writes,
 * comes in by a login and takes its next step to the next stage. Every stage is loaded on its own (forceState, relog),
 * with only what the player would carry there and the vars the hand-written quest had set by then.
 */
@Execution(ExecutionMode.SAME_THREAD)
class InSearchOfTheMyrequeOldSaveTest {
    private var seedRolls: (() -> Unit)? = null

    @Test
    fun GameTestState.`an old save at every stage goes on to the next`() =
        runPlaythrough(
            playthrough(IN_SEARCH_OF_THE_MYREQUE, InSearchOfTheMyreque::class, TempSpawnsScript::class) {
                completeOtherQuest(NATURE_SPIRIT)
                setLevel("agility", 25)
                setLevel("hitpoints", 99)

                load(InSearchOfTheMyreque.STARTED)
                talk("route_cyreg_paddlehorn", at = CYREG, options = listOf("Okay, thanks."))
                expectState(InSearchOfTheMyreque.CYREG_TALKED)

                load(InSearchOfTheMyreque.CYREG_TALKED)
                talk("route_cyreg_paddlehorn", at = CYREG, options = CONVINCE)
                expectState(InSearchOfTheMyreque.CYREG)

                load(InSearchOfTheMyreque.CYREG)
                give("druid_pouch")
                give("woodplank", 3)
                talk("route_cyreg_paddlehorn", at = CYREG)
                expectState(InSearchOfTheMyreque.BOAT_FIXED)
                expectNotCarrying("woodplank")

                load(InSearchOfTheMyreque.BOAT_FIXED)
                give("coins", 10)
                locOp("route_rowboat_mortton", "Board", near = BOAT_MORTTON, radius = 2)
                expectState(InSearchOfTheMyreque.IN_HOLLOWS)
                expectNotCarrying("coins")

                // 25 -> 52 is the rope bridge, on the Hollows' real map: HollowsBridgeTest loads a save at 20 and 25.
                // Curpile still asks from 25 on (the bridge is the way to him, not a condition of his).
                for (stage in listOf(InSearchOfTheMyreque.IN_HOLLOWS, InSearchOfTheMyreque.BRIDGE_REPAIRED)) {
                    load(stage)
                    weapons()
                    seed()
                    talk("route_curpile_fyod_child", at = CURPILE, options = listOf("Sani Piliu.", "Ivan Strom.", "Veliaf Hurtz."))
                    expectState(InSearchOfTheMyreque.CURPILE)
                    server("drop the weapons") { player -> for (slot in 0 until 28) player.inv[slot] = null }
                }

                load(InSearchOfTheMyreque.CURPILE)
                locOp("freedomfighterentrancer", "Open", near = DOORS, radius = 1)
                locOp("route_cavewalltunnel", "Enter", near = TUNNEL_CAVE, radius = 1, expectDialogue = true)
                expectState(InSearchOfTheMyreque.ENTERED)
                expectNear(HIDEOUT, radius = 1)

                load(InSearchOfTheMyreque.ENTERED)
                talk("route_veliaf_hurtz", at = VELIAF)
                expectState(InSearchOfTheMyreque.VELIAF)

                load(InSearchOfTheMyreque.VELIAF)
                weapons()
                talk("route_veliaf_hurtz", at = VELIAF, options = listOf("Let's talk about the weapons."))
                expectState(InSearchOfTheMyreque.WEAPONS)
                expectNotCarrying("steel_longsword")
                killSpawned("skeleton_hellhound", near = HELLHOUND)
                expectState(InSearchOfTheMyreque.HELLHOUND_DEAD)

                // The hellhound lives in the script's memory: a save at 71 has none until Veliaf is asked again.
                load(InSearchOfTheMyreque.WEAPONS)
                npcOp("route_veliaf_hurtz", "Talk-to", at = VELIAF, expectDialogue = false)
                expectMessage("Watch out for the skeleton hellhound!")
                killSpawned("skeleton_hellhound", near = HELLHOUND)
                expectState(InSearchOfTheMyreque.HELLHOUND_DEAD)

                load(InSearchOfTheMyreque.HELLHOUND_DEAD)
                expectVarbit("thsfm_vanstrom_hide", 1)
                talk("route_veliaf_hurtz", at = VELIAF, options = listOf("How do I get out of here again?", "Okay, thanks."))
                expectState(InSearchOfTheMyreque.EXIT)

                load(InSearchOfTheMyreque.EXIT)
                expectVarbit("thsfm_vanstrom_hide", 1)
                standAt(HIDEOUT, teleport = true)
                locOp("route_cavewalltunnel", "Enter", near = HIDEOUT_CAVE, radius = 1)
                locOp("thrttavernbasementfalsewall", "Search", near = FALSE_WALL, radius = 1)
                locOp("thrttavernbasementladder", "Climb-up", near = LADDER, radius = 1)
                expectState(InSearchOfTheMyreque.ESCAPED)

                load(InSearchOfTheMyreque.ESCAPED)
                talk("canafis_stranger", at = VANSTROM)
                expectComplete()
            }
        ) {
            val scope = this
            seedRolls = { scope.random.fill(0, SEEDED_ROLLS) }
        }

    /**
     * A save from before: the stage, the Stranger's bit as the hand-written quest left it (set on the hellhound's kill,
     * so from 85 on), no bridge pieces, then a login.
     */
    private fun PlaythroughBuilder.load(stage: Int) {
        forceState(stage)
        setVarbit("thsfm_vanstrom_hide", if (stage >= InSearchOfTheMyreque.HELLHOUND_DEAD) 1 else 0)
        for (piece in 1..3) setVarbit("bridgerung$piece", 0)
        relog()
        expectState(stage)
    }

    private fun PlaythroughBuilder.weapons() {
        give("steel_longsword")
        give("steel_sword", 2)
        give("steel_mace")
        give("steel_warhammer")
        give("steel_dagger")
    }

    private fun PlaythroughBuilder.seed() {
        server("seed Curpile's question picks") { seedRolls?.invoke() ?: error("no seeded random") }
    }

    private companion object {
        const val SEEDED_ROLLS = 8

        val CONVINCE =
            listOf(
                "Well, I guess they'll just die without weapons.",
                "Resourceful enough to get their own steel weapons?",
                "If you don't tell me, their deaths are on your head!",
                "What kind of a man are you to say that you don't care?",
            )

        val VANSTROM = coords("0_54_54_47_21")
        val CYREG = coords("0_54_51_63_20")
        val CURPILE = coords("0_54_53_52_49")
        val VELIAF = coords("0_54_153_49_44")

        val BOAT_MORTTON = CoordGrid(3523, 3284, 0)
        val DOORS = CoordGrid(3509, 3447, 0)
        val TUNNEL_CAVE = CoordGrid(3492, 9823, 0)
        val HIDEOUT_CAVE = CoordGrid(3505, 9831, 0)
        val FALSE_WALL = CoordGrid(3480, 9837, 0)
        val LADDER = CoordGrid(3477, 9846, 0)
        val HIDEOUT = CoordGrid(3507, 9834, 0)
        val HELLHOUND = CoordGrid(3510, 9840, 0)
    }
}
