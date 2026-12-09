package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.game.interact.InteractionOp
import org.rsmod.map.CoordGrid

/**
 * Dream Mentor's reward (Wiki): "'Birds-Eye' Jack will now allow you to use the bank without a Seal
 * of Passage equipped or in your inventory." Before it, Lunar Diplomacy's seal check claims his
 * Bank and Collect ops (off the isle you go); after it, it lets them through. Talk-to still needs
 * the seal, as for every Moon Clan npc.
 */
// Isolated: OpInterceptors is a JVM-global registry.
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class JackSealBankGateTest {
    @Test
    fun GameTestState.`jack banks without a seal only after dream mentor`() {
        resetQuestTalk()
        runGameTest(LunarDiplomacy::class) {
            player.teleport(BY_JACK)
            player.setQuestState(LUNAR_DIPLOMACY, LUNAR_DIPLOMACY.complete)
            val type = npcTypes.values.first { it.internalName == "dream_birds_eye_jack" }
            val jack = spawnNpc(JACK, type)
            fun sealClaims(op: InteractionOp): Boolean =
                OpInterceptors.npc(player, jack, op)?.javaClass?.simpleName == "SealCheck"
            assertEquals(true, sealClaims(InteractionOp.Op3), "Bank without a seal allowed before Dream Mentor")
            assertEquals(true, sealClaims(InteractionOp.Op4), "Collect without a seal allowed before Dream Mentor")
            player.setQuestState(DREAM_MENTOR, DREAM_MENTOR.complete)
            assertEquals(false, sealClaims(InteractionOp.Op3), "Bank still refused after Dream Mentor")
            assertEquals(false, sealClaims(InteractionOp.Op4), "Collect still refused after Dream Mentor")
            assertEquals(true, sealClaims(InteractionOp.Op1), "Talk-to without a seal allowed (Wiki: only banking)")
        }
    }

    /**
     * Fremennik Diary Elite reward (Wiki): "The Seal of Passage is no longer needed to interact with
     * anyone on Lunar Isle". Without a seal, the check claims Talk-to before the tier and not after.
     */
    @Test
    fun GameTestState.`no seal needed on lunar isle after the fremennik elite diary`() {
        resetQuestTalk()
        runGameTest(LunarDiplomacy::class) {
            player.teleport(BY_JACK)
            player.setQuestState(LUNAR_DIPLOMACY, LUNAR_DIPLOMACY.complete)
            val type = npcTypes.values.first { it.internalName == "dream_birds_eye_jack" }
            val jack = spawnNpc(JACK, type)
            fun sealClaims(op: InteractionOp): Boolean =
                OpInterceptors.npc(player, jack, op)?.javaClass?.simpleName == "SealCheck"
            assertEquals(true, sealClaims(InteractionOp.Op1), "Talk-to without a seal allowed before the Elite diary")
            val diaries = AchievementDiaries()
            for (task in DiaryTask.of(DiaryRegion.Fremennik, DiaryTier.Elite)) diaries.complete(player, task)
            assertEquals(true, diaries.tierComplete(player, DiaryRegion.Fremennik, DiaryTier.Elite))
            assertEquals(false, sealClaims(InteractionOp.Op1), "Talk-to still refused after the Elite diary")
            assertEquals(false, sealClaims(InteractionOp.Op3), "Bank still refused after the Elite diary")
        }
    }

    private companion object {
        val JACK = CoordGrid(2099, 3921, 0)
        val BY_JACK = CoordGrid(2099, 3919, 0)
    }
}
