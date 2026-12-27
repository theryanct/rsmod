package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Finale
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage

/**
 * Dragon Slayer II's last two chapters played for real, strict (every live script), on the real map, no stage set past
 * each chapter's start: the grand ship's three fights (185 to 200), each dragon fought to its death; and Part V (200 to
 * the quest's end), Sir Tiffy's start, Galvek fought to his death on his live boss script, the ending by Bob's grave
 * and Alec. A relog inside a fight is a leave (the Wiki: no checkpoint mid-fight), so each fight is one timed run.
 *
 * Same-thread: the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2GrandShipPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    /**
     * 185 to 200: Torfinn takes the player to the grand ship's deck; Part III's four (two blue, two green), then the first
     * wave (black, steel, brutal red) and the second (mithril, adamant, rune), one at a time, each to its death.
     */
    @Test
    fun GameTestState.`dragon slayer ii chapter the grand ship`() {
        PlaythroughMode.strict = true
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                start(Ds2Voyage.GRAND_SHIP)
                byTorfinn()
                expectState(Ds2Voyage.GRAND_SHIP)
                timedRun("Part III's four: a relog mid-fight is a leave") {
                    for (dragon in Ds2GrandShipTest.FOUR) fight(dragon)
                }
                expectState(Ds2Battle.WAVE_ONE)
                timedRun("the first wave: a relog mid-wave is a leave") {
                    for (dragon in WAVE_ONE) fight(dragon)
                }
                expectState(Ds2Battle.WAVE_TWO)
                timedRun("the second wave: a relog mid-wave is a leave") {
                    for (dragon in WAVE_TWO) fight(dragon)
                }
                expectState(Ds2Finale.READY)
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = DECK_RADIUS)
            }
        )
    }

    /**
     * 200 to the end: Sir Tiffy's "The Final Fight Begins", Galvek fought to his death through his four phases; 205 by
     * Bob's grave, "End of the Battle" there; Alec hears it all and the quest completes.
     */
    @Test
    fun GameTestState.`dragon slayer ii chapter galvek and the end`() {
        PlaythroughMode.strict = true
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                start(Ds2Finale.READY)
                byTorfinn()
                expectState(Ds2Finale.READY)
                timedRun("Galvek's fight: a relog in it loses it, by design") {
                    worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                    talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectState(Ds2Finale.FIGHTING)
                    fightToDeath(GALVEK, Ds2WreckPlaythroughTest.GEAR.stats, spawned = true, maxTicks = GALVEK_TICKS, food = Ds2WreckPlaythroughTest.FOOD)
                    expectState(Ds2Finale.FINISHING)
                    expectNear(Ds2Finale.GRAVESIDE, radius = 1, walkable = true)
                    // "End of the Battle": Zorgoth, the player, six heroes.
                    pauseButton("chat_left:continue", -1)
                    pauseButton("chat_right:continue", -1)
                    repeat(HEROES) { pauseButton("chat_left:continue", -1) }
                }
                expectState(Ds2Finale.FINISHING)
                standAt(DragonSlayerIIPlaythroughTest.ALEC.translate(0, -1), teleport = true)
                talk("alec_kincade", at = DragonSlayerIIPlaythroughTest.ALEC, options = listOf("Let's talk about my quest."))
                expectHeard("You tell Alec about your quest and all that you discovered.")
                expectComplete()
            }
        )
    }

    /** The quest's requirements, the kit worn and packed, at [stage]; the battle's checkpoint declared. */
    private fun PlaythroughBuilder.start(stage: Int) {
        give(Ds2WreckPlaythroughTest.KIT_CLOG_ITEM)
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        setVarbit("ds2", stage)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        expectLoginRelocation(Ds2Battle.SQUARES_X, Ds2Battle.SQUARES_Z, Ds2Battle.GRAND_SHIP_DECK, "from 185 the grand ship's deck is the battle's checkpoint (Ds2Battle)")
        putOn(Ds2WreckPlaythroughTest.GEAR)
        give(Ds2WreckPlaythroughTest.FOOD, Ds2WreckPlaythroughTest.FOOD_COUNT - CombatGear.FOOD)
    }

    /** Torfinn at Rellekka's docks: the grand ship's deck. */
    private fun PlaythroughBuilder.byTorfinn() {
        standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
        talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
        expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
    }

    private fun PlaythroughBuilder.fight(dragon: String) {
        fightToDeath(dragon, Ds2WreckPlaythroughTest.GEAR.stats, spawned = true, maxTicks = DRAGON_TICKS, food = Ds2WreckPlaythroughTest.FOOD)
    }

    companion object {
        val WAVE_ONE = listOf(Ds2GrandShipTest.BLACK, Ds2GrandShipTest.STEEL, Ds2GrandShipTest.BRUTAL_RED)
        val WAVE_TWO = listOf(Ds2GrandShipTest.MITHRIL, Ds2GrandShipTest.ADAMANT, Ds2GrandShipTest.RUNE)
        const val GALVEK = "galvek_fire"
        /** A dragon's fight, the next one's coming included. */
        const val DRAGON_TICKS = 900
        /** His four phases, with room. */
        const val GALVEK_TICKS = 3000
        const val HEROES = 6
        /** A fight's last tile on the deck, wherever it ended. */
        const val DECK_RADIUS = 25
    }
}
