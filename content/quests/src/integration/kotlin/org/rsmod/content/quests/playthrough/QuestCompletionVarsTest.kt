package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.belowicemountain.BelowIceMountain
import org.rsmod.content.quests.belowicemountain.BelowIceMountain.Companion.BELOW_ICE_MOUNTAIN
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestCommands
import org.rsmod.content.quests.framework.QuestCompletionVarsScript
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.cheat.CheatCommandMap
import org.rsmod.game.entity.Player
import org.rsmod.game.type.mod.ModLevelTypeList

class CompletionVarsDeps
@Inject
constructor(val cheats: CheatCommandMap, val modLevels: ModLevelTypeList)

/**
 * QuestDef completionVars (Ryan 2026-11-29: Elena hidden after `::questcomplete Plague City`, no
 * Flex emote after `::questcomplete Below Ice Mountain`): `::questcomplete <quest>` on a fresh
 * player leaves every declared var at its post-quest value, and a completed quest missing one gets
 * it back on login (QuestCompletionVarsScript).
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestCompletionVarsTest {
    @Test
    fun GameTestState.`questcomplete sets every declared completion var`() {
        resetQuestTalk()
        runInjectedGameTest(CompletionVarsDeps::class, null, QuestCommands::class) { deps ->
            player.modLevel = deps.modLevels[modlevels.admin]
            val quests = BuiltQuests.all.filter { it.completionVars.isNotEmpty() }
            assertTrue(quests.isNotEmpty(), "no quest declares completionVars")
            val wrong = mutableListOf<String>()
            for (quest in quests) {
                player.freshFor(quest)
                deps.cheats.execute(player, "questcomplete", listOf(quest.name, "norewards"))
                advance()
                for (completionVar in quest.completionVars) {
                    val varbit = completionVar.varbit()
                    val value = player.vars[varbit]
                    if (value < completionVar.value) {
                        wrong += "${quest.name}: ${varbit.internalName ?: varbit.id} = $value, " +
                            "want >= ${completionVar.value}"
                    }
                }
            }
            assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
        }
    }

    @Test
    fun GameTestState.`questcomplete below ice mountain unlocks the flex emote`() {
        resetQuestTalk()
        runInjectedGameTest(CompletionVarsDeps::class, null, QuestCommands::class) { deps ->
            player.modLevel = deps.modLevels[modlevels.admin]
            player.freshFor(BELOW_ICE_MOUNTAIN)
            deps.cheats.execute(player, "questcomplete", listOf("below", "ice", "mountain"))
            advance()
            val flex = BELOW_ICE_MOUNTAIN.completionVars.single().varbit()
            assertEquals(1, player.vars[flex], "emote_flex after ::questcomplete")
        }
    }

    @Test
    fun GameTestState.`a completed below ice mountain gets the flex emote back on login`() =
        runPlaythrough(
            playthrough(
                BELOW_ICE_MOUNTAIN,
                BelowIceMountain::class,
                QuestCompletionVarsScript::class,
            ) {
                forceState(BelowIceMountain.COMPLETE)
                setVarbit("emote_flex", 0)
                relogHere(restart = false)
                expectVarbit("emote_flex", 1)
            }
        )

    /** Unstarted [quest] with its completion vars back at the default. */
    private fun Player.freshFor(quest: QuestDef) {
        setQuestState(quest, 0)
        for (completionVar in quest.completionVars) {
            VarPlayerIntMapSetter.set(this, completionVar.varbit(), 0)
        }
    }
}
