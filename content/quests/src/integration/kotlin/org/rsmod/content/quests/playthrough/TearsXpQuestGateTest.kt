package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.tearsofguthix.TearsMinigameTesting
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix.Companion.TEARS_OF_GUTHIX
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the Tears of Guthix reward (Wiki: the xp goes to the lowest skill, but never
 * Runecraft before Rune Mysteries; Ryan 12-08 every quest unlock locked until the quest is done).
 * Every other skill is at level 50 and Runecraft at 0 xp, so Runecraft is the lowest skill both times:
 * before Rune Mysteries a visit's tears go elsewhere and Runecraft stays at 0; after it, Runecraft
 * gets them.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TearsXpQuestGateTest {
    @Test
    fun GameTestState.`tears of guthix gives no runecraft xp before rune mysteries`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, TearsOfGuthix::class) {
                server("every stream blue") { TearsMinigameTesting.allBlue = true }
                completeOtherQuest(TEARS_OF_GUTHIX)
                for (stat in OTHER_SKILLS) setLevel(stat, 50)
                setLevel("hitpoints", 99)

                var before = 0
                setVarp("qp", RUN_TICKS)
                server("xp before the first visit") { before = otherXp(it) }
                visit("the tears went to another skill") { otherXp(it) > before }
                server("no runecraft xp before rune mysteries") {
                    check(it.statMap.getXP(stats.runecrafting) == 0) {
                        "runecraft got tears before Rune Mysteries: ${it.statMap.getXP(stats.runecrafting)} xp"
                    }
                }

                completeOtherQuest(RUNE_MYSTERIES)
                setVarp("qp", RUN_TICKS)
                setVarp("tog_last_play", 0)
                visit("runecraft got the tears") { it.statMap.getXP(stats.runecrafting) > 0 }
            }
        )

    /** One weekly visit, as DeathToTheDorgeshuunPlaythroughTest's: Juna, then collect until [done]. */
    private fun PlaythroughBuilder.visit(desc: String, done: (Player) -> Boolean) {
        // Primes the runner's map-loc loading for the weeping walls (see the DttD playthrough).
        locOp("tog_weepingwall", "Collect-from", near = WEEPING_WALL, radius = 12, expectDialogue = false)
        standAt(JUNA_LEDGE, teleport = true)
        locOp("tog_juna_1op", "Talk-to", near = JUNA, radius = 6, expectDialogue = true, options = listOf("Okay..."))
        locOpFor("tog_weepingwall", "Collect-from", near = WEEPING_WALL, radius = 12, ticks = 150, untilDesc = desc, until = done)
    }

    private fun otherXp(player: Player): Int = otherStats().sumOf { player.statMap.getXP(it) }

    private companion object {
        /** One countdown tick per quest point. */
        const val RUN_TICKS = 60
        val JUNA_LEDGE = CoordGrid(3248, 9516, 2)
        val JUNA = CoordGrid(3252, 9516, 2)
        val WEEPING_WALL = CoordGrid(3257, 9517, 2)
        val OTHER_SKILLS =
            listOf(
                "attack", "defence", "strength", "ranged", "prayer", "magic", "cooking", "woodcutting",
                "fletching", "fishing", "firemaking", "crafting", "smithing", "mining", "herblore", "agility",
                "thieving", "slayer", "farming", "hunter", "construction", "sailing",
            )

        fun otherStats() =
            listOf(
                stats.attack, stats.defence, stats.strength, stats.hitpoints, stats.ranged, stats.prayer,
                stats.magic, stats.cooking, stats.woodcutting, stats.fletching, stats.fishing,
                stats.firemaking, stats.crafting, stats.smithing, stats.mining, stats.herblore,
                stats.agility, stats.thieving, stats.slayer, stats.farming, stats.hunter,
                stats.construction, stats.sailing,
            )
    }
}
