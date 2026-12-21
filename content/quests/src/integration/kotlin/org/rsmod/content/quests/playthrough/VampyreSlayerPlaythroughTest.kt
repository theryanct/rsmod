package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer.Companion.VAMPYRE_SLAYER
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Vampyre Slayer, one step per OSRS Wiki Quick guide step: Morgan in Draynor Village, garlic from
 * his upstairs cupboard, Dr Harlow's stake (for a beer) in the Blue Moon Inn, then the coffin in
 * the Draynor Manor basement and Count Draynor killed with a stake and a hammer carried. Npc
 * coords are the world spawns (`npcs.toml`); loc coords are the Wiki map's.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VampyreSlayerPlaythroughTest {
    @Test
    fun GameTestState.`vampyre slayer playthrough`() =
        runPlaythrough(
            playthrough(VAMPYRE_SLAYER, *SCRIPTS) {
                toHarlowAsked()
                // Quick guide 4: talk to him again with a beer; he hands over the stake.
                give("beer")
                talk("dr_harlow", options = listOf(HERE_YOU_GO, BEST_GET_GOING))
                expectState(STAKE)
                expectCarrying("stake")
                expectNotCarrying("beer")
                // Quick guide 5-7: the basement coffin, then the Count with stake and hammer.
                give("hammer")
                // The Count is fought for real at the Wiki's recommended level, with its combat gear and food.
                combat = true
                with(COUNT_KIT) { pack() }
                // PersonalQuestBossTest logs out in the fight, waits for the coffin to close and opens it again.
                timedRun("a logout takes the Count away, and the coffin stays open for 50 ticks") {
                    locOp("vampcoffin", "Open", near = COFFIN, radius = 3)
                    fightToDeath("count_draynor", WIKI_LEVEL, at = COFFIN, maxTicks = 1500, spawned = true, food = COUNT_KIT.gear.food)
                }
                expectComplete()
                expectNotCarrying("stake")
                expectCarrying("hammer")
            }
        )

    /*
     * Closing at the beer box keeps the beer: it leaves only at the stake box, with the stake
     * (VampyreSlayer.talkHarlow, commitOnClose; fixed on fix/world-wave4-finds).
     */
    @Test
    fun GameTestState.`vampyre slayer close the beer hand-in then talk again`() =
        runPlaythrough(
            playthrough(VAMPYRE_SLAYER, *SCRIPTS) {
                toHarlowAsked()
                give("beer")
                talk("dr_harlow", options = listOf(HERE_YOU_GO), closeAt = CloseAt.Box)
                // The beer leaves only with the stake.
                expectCarrying("beer")
                talk("dr_harlow", options = listOf(HERE_YOU_GO, BEST_GET_GOING))
                expectState(STAKE)
                expectCarrying("stake")
                expectNotCarrying("beer")
            }
        )

    /** Quick guide 1-3: Morgan, the garlic, Dr Harlow (no beer yet). */
    private fun PlaythroughBuilder.toHarlowAsked() {
        // Strict mode loads combat: the test player died to Count Draynor (strict 50774040529). Wiki "Vampyre Slayer":
        // recommended Combat 20; all 16s is combat 20.
        setCombatStats(WIKI_LEVEL)
        // Declining ("No.") starts nothing: only "Yes." moves the quest (ESC-139).
        talk("morgan", at = MORGAN, options = listOf("No."))
        expectState(0)
        // Quick guide 1: Morgan in Draynor Village (the low-combat warning box is clicked through).
        talk(
            "morgan",
            at = MORGAN,
            options = listOf("Yes.", "Alright, I'll see about paying him a visit."),
        )
        expectState(STARTED)
        // Quick guide 2: garlic from the cupboard upstairs in Morgan's house.
        locOp("garliccupboardshut", "Open", near = CUPBOARD, radius = 3)
        locOp("garliccupboardopen", "Search", near = CUPBOARD, radius = 3)
        expectCarrying("garlic")
        // Quick guide 3: Dr Harlow in the Blue Moon Inn wants a beer first.
        talk("dr_harlow", at = HARLOW, options = listOf("I need your help dealing with a vampyre."))
        expectState(STARTED)
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                VampyreSlayer::class,
                TempSpawnsScript::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        /** The `vampire` varp's stages (VampyreSlayer's KDoc: 1 Morgan asked, 2 stake given). */
        const val STARTED = 1
        const val STAKE = 2

        val MORGAN = coords("0_48_51_27_5")
        val HARLOW = coords("0_50_53_22_5")
        /** Morgan's garlic cupboard, first floor (Wiki map 3096,3269 L1). */
        val CUPBOARD = CoordGrid(3096, 3269, 1)
        /** Count Draynor's coffin, Draynor Manor basement (Wiki map 3078,9776). */
        val COFFIN = CoordGrid(3078, 9776, 0)

        /** Wiki "Vampyre Slayer": recommended Combat 20; all 16s is combat 20. */
        val WIKI_LEVEL = CombatStats(attack = 16, strength = 16, defence = 16, hitpoints = 16, ranged = 16, magic = 16, prayer = 16)

        /** Steel melee (every piece needs at most 5) with trout: the Wiki asks for combat equipment and food, no kind. */
        val COUNT_KIT =
            FightKit(
                CombatGear(
                    "vampyre slayer melee",
                    WIKI_LEVEL,
                    weapon = "steel_scimitar",
                    armour = listOf("steel_full_helm", "steel_platebody", "steel_platelegs", "steel_kiteshield"),
                    food = "trout",
                ),
                why = "Wiki: Combat 20, combat equipment; steel and trout are our pick for that level",
                food = 10,
            )

        const val HERE_YOU_GO = "Yes, here you go."
        const val BEST_GET_GOING = "I'd best get going."
    }
}

