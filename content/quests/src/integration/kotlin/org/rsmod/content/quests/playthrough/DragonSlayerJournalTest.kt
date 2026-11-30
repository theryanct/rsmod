package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.framework.QuestJournalText

/** Ryan: Dragon Slayer I's journal only said "I have started this quest". */
@Execution(ExecutionMode.SAME_THREAD)
class DragonSlayerJournalTest {
    @Test
    fun GameTestState.`dragon slayer journal shows the step and what is still needed`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, DragonSlayer::class) {
                forceState(DragonSlayer.EXPLAINED)
                give("mappart1")
                server("journal: map pieces, shield, ship, captain") { player ->
                    val lines = QuestJournalText.render(player, DRAGON_SLAYER.listRow)
                    check(lines.any { "three pieces of a map" in it && it.startsWith("<col=000080>") }) {
                        "current step missing: $lines"
                    }
                    check("<str>Map piece - Melzar's Maze, Rimmington</str>" in lines) { "$lines" }
                    check("<col=000080>Map piece - Wormbrain, Port Sarim jail</col>" in lines) { "$lines" }
                    check(lines.any { "Anti-dragonbreath shield" in it && !it.startsWith("<str>") }) { "$lines" }
                    check(lines.none { "I have started this quest" in it }) { "$lines" }
                }
                forceState(DragonSlayer.WRECKED)
                server("journal: Crandor") { player ->
                    val lines = QuestJournalText.render(player, DRAGON_SLAYER.listRow)
                    check(lines.any { "Elvarg" in it && it.startsWith("<col=000080>") }) { "$lines" }
                    check(lines.none { "Still to get" in it }) { "$lines" }
                }
            }
        )
}
