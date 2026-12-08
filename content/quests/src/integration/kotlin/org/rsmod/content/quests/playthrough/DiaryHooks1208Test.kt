package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.WildernessGodSpellScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.fletching.Fletching
import org.rsmod.map.CoordGrid

/**
 * The 2026-12-08 diary hooks (manager, from devops' DIARY-STATUS): Kourend Elite's Farming Guild
 * battlestaff and Wilderness Hard's god spell (Ryan's rule: any target in the Wilderness).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryHooks1208Test {
    @Test
    fun GameTestState.`a battlestaff fletched in the farming guild is kourend elite's`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, Fletching::class) {
                setLevel("fletching", 40)
                give("knife")
                give("celastrus_wood")
                standAt(FARMING_GUILD, teleport = true)
                useOnHeld("knife", "celastrus_wood", expectDialogue = true)
                idle(6)
                expectCarrying("battlestaff")
                expectDone(DiaryTask.KourendBattlestaff, true)
            }
        )

    @Test
    fun GameTestState.`a god spell in the wilderness is wilderness hard's, outside it is not`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, WildernessGodSpellScript::class) {
                standAt(LUMBRIDGE, teleport = true)
                strike(lazy { world!! })
                expectDone(DiaryTask.WildernessGodSpell, false)
                standAt(WILDERNESS, teleport = true)
                strike(lazy { world!! })
                expectDone(DiaryTask.WildernessGodSpell, true)
            }
        ) {
            world = this
        }
    }

    private fun PlaythroughBuilder.strike(world: Lazy<GameTestScope>) {
        server("a saradomin strike lands") { p ->
            val scope = world.value
            val spell = scope.objTypes.values.first { it.internalName == "60_saradomin_strike" }
            scope.eventBus.publish(SpellHitEvent(p, p, spell))
        }
    }

    private fun PlaythroughBuilder.expectDone(task: DiaryTask, done: Boolean) {
        server("$task done == $done") { p -> assertEquals(done, AchievementDiaries().isDone(p, task), "$task") }
    }

    private companion object {
        /** Inside the Farming Guild, north of its main door (1248,3723). */
        val FARMING_GUILD = CoordGrid(1248, 3730, 0)
        val WILDERNESS = CoordGrid(3100, 3600, 0)
        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
    }
}
