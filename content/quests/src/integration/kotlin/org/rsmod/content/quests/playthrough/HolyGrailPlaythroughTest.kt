package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.holygrail.HolyGrail
import org.rsmod.content.quests.holygrail.HolyGrail.Companion.HOLY_GRAIL
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal
import org.rsmod.map.CoordGrid

/**
 * Holy Grail, one step per Quick guide step. King Arthur only talks Grail once Merlin's Crystal is
 * complete, and its `arthur` varp has no varbit to set, so that quest is replayed first
 * ([merlinsCrystalSteps], unchecked).
 *
 * Not covered: the magic whistles' trips (blowing one between the Brimhaven pillars and back, the
 * runner can't walk to the pillars; the two whistles are taken from the Draynor Manor table), the Titan's chat
 * and the fight itself (`kill` deals one hit with Excalibur wielded), ringing the Grail bell by the
 * castle bricks (the runner teleports next to the Fisher King), the fisherman and the knights'
 * chatter, the magic feather's directions, prodding the sacks, and taking the Grail from the
 * restored castle (it is given).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HolyGrailPlaythroughTest {
    @Test
    fun GameTestState.`holy grail playthrough`() =
        runPlaythrough(
            playthrough(
                HOLY_GRAIL,
                MerlinsCrystal::class,
                HolyGrail::class,
                TempSpawnsScript::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                // Requirement: Merlin's Crystal (played through; Excalibur is kept for the Titan).
                merlinsCrystalSteps(check = false)
                expectState(0)
                val arthur = coords("0_43_54_12_59") // 2764,3515
                // Quick guide 1: King Arthur.
                talk("king_arthur", at = arthur, options = listOf("Tell me of this quest.", "Yes."))
                expectState(HolyGrail.STARTED)
                // 2: Merlin, in his workshop upstairs.
                talk(
                    "merlin2",
                    at = coords("1_43_54_15_45"), // 2767,3501,1
                    options = listOf("Thank you for the advice."),
                )
                expectState(HolyGrail.MERLIN)
                // 3: the High Priest of Entrana (the crone speaks of the Fisher King).
                talk(
                    "high_priest_of_entrana",
                    at = coords("0_44_52_34_21"), // 2850,3349
                    options = listOf("Ok, I will go searching."),
                )
                expectState(HolyGrail.PRIEST)
                // 4: Galahad, west of McGrubor's Wood: his holy table napkin.
                talk(
                    "brother_galahad",
                    at = coords("0_40_54_53_21"), // 2613,3477
                    options = listOf("Do you get lonely here on your own?"),
                )
                expectState(HolyGrail.PRIEST)
                expectCarrying("holy_table_napkin")
                // 5: two magic whistles, taken from the table on Draynor Manor's top floor (the
                // quest's objs.toml spawns, 2_48_52_35_31 = 3107,3359 plane 2; Quest Helper
                // takeWhistles, qh_steps.tsv 3107,3359,2); through the pillars to the Fisher
                // Realm, where the Black Knight Titan only falls to Excalibur.
                pickUp("magic_whistle", near = WHISTLE_TABLE, radius = 1)
                pickUp("magic_whistle", near = WHISTLE_TABLE, radius = 1)
                expectCarrying("magic_whistle", 2)
                setLevel("attack", 20)
                wear("excalibur")
                standAt(CoordGrid(2740, 3232, 0))
                heldOp("magic_whistle", "Blow")
                killSpawned("black_knight_titan", near = CoordGrid(2778, 4722, 0))
                // OSRS writes no state for the Titan (the kill lasts this visit only).
                expectState(HolyGrail.PRIEST)
                // The realm's unhappy peasant (Wiki transcript "Peasant").
                talk("unhappy_peasant", at = coords("0_43_73_13_50"))
                expectHeard("Woe is me! Our crops are all failing")
                // 6: the Fisher King, inside the castle; both talks (Grail, health), in either order and across talks on
                // one visit (rsmod-backlog#1084): his health first, then the Grail in a second talk: 4 -> 8.
                talk("fisher_king", at = coords("1_43_73_11_15"), options = listOf("You don't look too well.")) // 2763,4687,1
                expectState(HolyGrail.PRIEST)
                talk(
                    "fisher_king",
                    at = coords("1_43_73_11_15"),
                    options = listOf("I seek the Holy Grail.", "Do you mind if I have a look around?"),
                )
                expectState(HolyGrail.KING)
                // 7: King Arthur's magic golden feather.
                talk("king_arthur", at = arthur)
                expectState(HolyGrail.KING)
                expectCarrying("magic_golden_feather")
                // 8: Sir Percival in the sacks in Goblin Village; he takes a whistle.
                locOp(
                    "percy_sacks",
                    "Open",
                    near = CoordGrid(2962, 3506, 0),
                    options = listOf("Come with me, I shall make you a king."),
                    radius = 1,
                    expectDialogue = true,
                )
                expectState(HolyGrail.PERCIVAL)
                expectCarrying("magic_whistle", 1)
                // 9: King Percival in the restored realm; the Grail back to King Arthur.
                talk("king_percival", at = coords("1_41_73_10_16")) // 2634,4688,1
                give("holy_grail")
                talk("king_arthur", at = arthur)
                expectComplete()
                expectNotCarrying("holy_grail")
            }
        )

    private companion object {
        /** The magic whistles' spawn (quest objs.toml `2_48_52_35_31`): Draynor Manor's top-floor table. */
        val WHISTLE_TABLE = coords("2_48_52_35_31")
    }
}
