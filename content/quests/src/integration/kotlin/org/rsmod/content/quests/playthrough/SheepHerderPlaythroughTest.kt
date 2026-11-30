package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.sheepherder.SheepHerder
import org.rsmod.content.quests.sheepherder.SheepHerder.Companion.SHEEP_HERDER

/**
 * Sheep Herder (Wiki Quick guide). The four plague sheep are world-spawned field multinpcs
 * (`plaguesheep_1..4`, showing `herder_plaguesheep_1..4` while the Mourning's End varbits are 0)
 * at the Quick guide map's pins around the incinerator; each is prodded from that real spot (the
 * runner spawns the world base there and approaches it on the real map), then fed in the
 * enclosure through its enclosure multinpc (`herder_plaguesheep_N_enclosure`, shown once penned)
 * and its bones burned.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SheepHerderPlaythroughTest {
    /** The Quick guide map pins: red S, green E, blue NW, yellow N (sheepherder_sheep_a..d order). */
    private val sheep =
        listOf(
            Sheep("a", "0_40_52_48_18", "0_40_52_37_34"), // red 2608,3346
            Sheep("b", "0_40_52_60_40", "0_40_52_38_33"), // green 2620,3368
            Sheep("c", "0_40_52_9_55", "0_40_52_37_32"), // blue 2569,3383
            Sheep("d", "0_40_52_49_61", "0_40_52_36_31"), // yellow 2609,3389
        )

    private data class Sheep(val letter: String, val field: String, val pen: String)

    /**
     * From Ryan's save (2026-11-29 15:02: sheepherderquest 0, every sheepherder_sheep_* and
     * mourning_sheep_* varbit 0, no suit, prod or feed): the whole quest with real prods.
     */
    @Test
    fun GameTestState.`sheep herder playthrough from a fresh start`() =
        runPlaythrough(
            playthrough(SHEEP_HERDER, SheepHerder::class) {
                val halgrive = coords("0_40_51_57_36")
                // Quick guide 1: Councillor Halgrive, Ardougne: the poisoned feed.
                talk("councillor_halgrive", at = halgrive, options = listOf("What's wrong?", "Yes."))
                expectState(1)
                expectCarrying("poisoned_feed")
                // 2: Doctor Orbon's protective suit (100 coins).
                give("coins", 100)
                talk("doctor_orbon", options = listOf("Okay, I'll take it."))
                expectCarrying("plague_jacket")
                expectCarrying("plague_trousers")
                expectNotCarrying("coins")
                // Quest Helper's 2 ("burn the sheep"): the suit is bought.
                expectState(SheepHerder.GEARED)
                expectJournal("Put on the plague jacket and trousers")
                wear("plague_jacket")
                wear("plague_trousers")
                // 3: the cattleprod by the incinerator (world obj spawn 2604,3357).
                pickUp("cattleprod", near = coords("0_40_52_44_29"))
                expectCarrying("cattleprod")
                // 4-6: each sheep prodded from its field spot, fed in the pen, its bones burned.
                for ((i, s) in sheep.withIndex()) {
                    val n = i + 1
                    npcOp("herder_plaguesheep_$n", "Prod", at = coords(s.field), expectDialogue = false)
                    expectVarbit("sheepherder_sheep_${s.letter}", 1)
                    feedAndBurn(n, s)
                }
                // 7: back to Halgrive.
                talk("councillor_halgrive", at = halgrive)
                expectComplete()
                expectCarrying("coins", 3100)
            }
        )

    /**
     * Mid-quest (red already penned before the fix): feed it in the pen, then prod the rest. The
     * suit is bought, so the state is Orbon's 2 (QH 2: burn the sheep; 1 is talk to Orbon).
     */
    @Test
    fun GameTestState.`sheep herder resumes with a sheep already penned`() =
        runPlaythrough(
            playthrough(SHEEP_HERDER, SheepHerder::class) {
                forceState(SheepHerder.GEARED)
                give("poisoned_feed")
                give("plague_jacket")
                give("plague_trousers")
                wear("plague_jacket")
                wear("plague_trousers")
                give("cattleprod")
                setVarbit("sheepherder_sheep_a", 1)
                feedAndBurn(1, sheep[0])
                for ((i, s) in sheep.withIndex().drop(1)) {
                    npcOp("herder_plaguesheep_${i + 1}", "Prod", at = coords(s.field), expectDialogue = false)
                    expectVarbit("sheepherder_sheep_${s.letter}", 1)
                    feedAndBurn(i + 1, s)
                }
                talk("councillor_halgrive", at = coords("0_40_51_57_36"))
                expectComplete()
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, SHEEP_HERDER.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private fun PlaythroughBuilder.feedAndBurn(n: Int, s: Sheep) {
        useOnNpc("poisoned_feed", "herder_plaguesheep_${n}_enclosure", at = coords(s.pen), expectDialogue = false)
        expectCarrying("sheepbones${s.letter}")
        expectVarbit("sheepherder_sheep_${s.letter}", 2)
        useOnLoc("sheepbones${s.letter}", "plaguesheep_furnace", near = coords("0_40_52_46_32"))
        expectNotCarrying("sheepbones${s.letter}")
        expectVarbit("sheepherder_sheep_${s.letter}", 3)
    }

    /**
     * Exactly one field sheep of each colour, at its Quick guide pin, and no enclosure multinpc
     * outside the pen (the world-spawns "Blue Sheep" at 2561,3390 was an enclosure base: a second
     * blue sheep popped into the field the moment blue was penned).
     */
    @Test
    fun `sheep herder spawns one sheep per colour at the wiki spots`() {
        val problems = ArrayList<String>()
        for ((i, s) in sheep.withIndex()) {
            val n = i + 1
            val field = WorldNpcSpawns.byNpc["plaguesheep_$n"].orEmpty()
            val want = coords(s.field)
            if (field.size != 1 || field.single().coords != want) {
                problems += "plaguesheep_$n: want one spawn at $want, have ${field.map { "${it.file} ${it.coords}" }}"
            }
            val pens = WorldNpcSpawns.byNpc["herder_plaguesheep_${n}_enclosure"].orEmpty()
            if (pens.size != 1 || pens.single().coords != coords(s.pen)) {
                problems += "herder_plaguesheep_${n}_enclosure: want one at ${coords(s.pen)}, have " +
                    pens.map { "${it.file} ${it.coords}" }
            }
            val plain = WorldNpcSpawns.byNpc["herder_plaguesheep_$n"].orEmpty()
            if (plain.isNotEmpty()) problems += "herder_plaguesheep_$n is spawned directly: ${plain.map { it.coords }}"
        }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }
}
