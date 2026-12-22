package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.scorpioncatcher.ScorpionCatcher
import org.rsmod.content.quests.scorpioncatcher.ScorpionCatcher.Companion.SCORPION_CATCHER
import org.rsmod.map.CoordGrid

/**
 * Scorpion Catcher, one step per OSRS Wiki Quick guide step: Thormac's cage, the Seer, the three
 * Kharid scorpions (Taverley Dungeon, the Barbarian Outpost, the Edgeville Monastery's upper floor)
 * and the full cage back to Thormac. Needs Alfred Grimhand's Barcrawl and 31 Prayer (the Abbot).
 *
 * The runner puts the player next to each scorpion, so the old wall, the dusty-key gate, the
 * outpost door and the monastery ladder aren't walked; the dusty key is still fetched (jailer,
 * jail key, Velrak) as the Quick guide's sub-step.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ScorpionCatcherPlaythroughTest {
    @Test
    fun GameTestState.`scorpion catcher playthrough`() =
        runPlaythrough(
            playthrough(
                SCORPION_CATCHER,
                ScorpionCatcher::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                toFullCage()
                // Finishing up: the full cage to Thormac.
                talk("thormac")
                expectComplete()
                expectNotCarrying("scorpioncagefull")
            }
        )

    /** Interruption: walking off from Thormac's hand-in keeps the full cage; talking again ends it. */
    @Test
    fun GameTestState.`scorpion catcher close the hand-in then talk again`() =
        runPlaythrough(
            playthrough(
                SCORPION_CATCHER,
                ScorpionCatcher::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                toFullCage()
                talkAndClose("thormac", closeAfter = 1)
                expectState(ScorpionCatcher.SEER_AGAIN)
                expectCarrying("scorpioncagefull")
                talk("thormac")
                expectComplete()
                expectNotCarrying("scorpioncagefull")
            }
        )

    /** Quick guide: getting started and the three scorpions. */
    private fun PlaythroughBuilder.toFullCage() {
        completeOtherQuest(BARCRAWL)
        setLevel("prayer", 31)
        // Getting started 1: Thormac, top floor of the Sorcerer's Tower.
        talk("thormac", at = THORMAC, options = listOf("What do you need assistance with?", "Yes."))
        expectState(ScorpionCatcher.STARTED)
        expectCarrying("scorpioncageempty")
        // 2: a Seer in Seers' Village (transcript label; the Quick guide's wording differs).
        talk("seer", at = SEER, options = listOf("I need to locate some scorpions."))
        expectState(ScorpionCatcher.SEER)
        // First scorpion: the dusty key (jailer -> jail key -> Velrak), then Taverley Dungeon.
        // The jail key the jailer drops opens Velrak's cell (strict play: the door said "This door is locked."
        // without it, B4 strict run 50774040529 step 9).
        kill("jailer", at = JAILER)
        pickUp("jail_key", near = JAILER, radius = 8, placeIfMissing = false)
        expectCarrying("jail_key")
        locOp("dungeonjail", "Open", near = VELRAK, radius = 4)
        talk(
            "velrak_the_explorer",
            at = VELRAK,
            options = listOf("So... do you know anywhere good to explore?", "Yes please!"),
        )
        expectCarrying("dusty_key")
        // Out of the cell again, and through the dusty-key gate to the first scorpion (strict play stopped there next).
        locOp("dungeonjail", "Open", near = VELRAK, radius = 4)
        locOp("deepdungeondoor", "Open", near = DUSTY_GATE, radius = 2)
        // Quick guide: south of the Agility shortcut, search the old wall into the scorpion's small room.
        locOp("scorpionwall", "Search", near = OLD_WALL, radius = 2)
        // Catching opens no dialogue (just "You catch a scorpion!").
        useOnNpc("scorpioncageempty", "questscorpiona", at = SCORPION_A, expectDialogue = false)
        expectCarrying("scorpioncagea")
        // The Seer places the other two (only once the first is caged).
        talk("seer", options = listOf("I've retrieved the scorpion from near the spiders."))
        expectState(ScorpionCatcher.SEER_AGAIN)
        // Second scorpion: the Barbarian Outpost (Ivor's bed).
        useOnNpc("scorpioncagea", "questscorpionb", at = SCORPION_B, expectDialogue = false)
        expectCarrying("scorpioncageab")
        // Third scorpion: join the monastery's order (31 Prayer), then its upper floor.
        talk(
            "abbot_langley",
            at = ABBOT,
            options = listOf("How do I get further into the monastery?", "Well can I join your order?"),
        )
        useOnNpc("scorpioncageab", "questscorpionc", at = SCORPION_C, expectDialogue = false)
        expectCarrying("scorpioncagefull")
        expectState(ScorpionCatcher.SEER_AGAIN)
    }

    private companion object {
        val THORMAC = coords("3_42_53_14_14")
        val SEER = coords("0_42_54_17_27")
        val JAILER = coords("0_45_151_53_29")
        val VELRAK = coords("0_45_151_51_22")
        /** The dusty-key gate (deepdungeondoor, cache map). */
        val DUSTY_GATE = coords("0_45_153_44_11")
        /** The old wall (scorpionwall, cache map: 2875,9799, south edge). */
        val OLD_WALL = CoordGrid(2875, 9799, 0)
        val ABBOT = coords("0_47_54_44_34")
        /** Kharid scorpions (quests npcs.toml; match the Quick guide's maps). */
        val SCORPION_A = coords("0_44_153_61_4")
        val SCORPION_B = coords("0_39_55_57_50")
        val SCORPION_C = coords("1_47_54_50_32")
    }
}
