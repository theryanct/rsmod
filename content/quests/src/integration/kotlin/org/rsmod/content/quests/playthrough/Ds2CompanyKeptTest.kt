package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.BOB_ESCAPED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.LEADERS_GATHERED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.TO_THE_FLEET
import org.rsmod.content.quests.dragonslayer2.Ds2Company
import org.rsmod.content.quests.dragonslayer2.Ds2Leaders
import org.rsmod.content.quests.dragonslayer2.Ds2Vault
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/**
 * Bob and Jardric (Ds2Company) are temp npcs with a lifetime: one whose lifetime runs out while the player is still
 * online at 150 or 161-169 comes back where he stood without a relog, and never as a second copy. The lifetime's end
 * is the repository's delete, as NpcRepository's lifecycle does it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2CompanyKeptTest {
    class Deps @Inject constructor(val company: Ds2Company, val spawns: TempSpawns, val npcRepo: NpcRepository)

    @Test
    fun GameTestState.`bob and jardric come back online at the gathering`() =
        kept(LEADERS_GATHERED, listOf(Ds2Leaders.BOB_KEY to Ds2Leaders.BOB_AT, Ds2Leaders.JARDRIC_KEY to Ds2Leaders.JARDRIC_AT)) { it.bring(player) }

    @Test
    fun GameTestState.`bob comes back online before his word outside`() =
        kept(TO_THE_FLEET - 1, listOf(Ds2Leaders.BOB_KEY to Ds2Leaders.BOB_AT), gone = listOf(Ds2Leaders.JARDRIC_KEY)) { it.bring(player) }

    @Test
    fun GameTestState.`bob and jardric come back online outside the vault`() =
        kept(BOB_ESCAPED, listOf(Ds2Vault.BOB_KEY to Ds2Vault.BOB_OUTSIDE, Ds2Vault.JARDRIC_KEY to Ds2Vault.JARDRIC_OUTSIDE)) { it.escaped(player) }

    private fun GameTestState.kept(
        state: Int,
        kept: List<Pair<String, CoordGrid>>,
        gone: List<String> = emptyList(),
        bring: org.rsmod.api.testing.scope.GameTestScope.(Ds2Company) -> Unit,
    ) {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            player.setQuestState(DRAGON_SLAYER_II, state)
            bring(deps.company)
            for (key in gone) assertNull(deps.spawns.active(player, key), "$key isn't there at $state")
            for ((key, at) in kept) {
                val first = checkNotNull(deps.spawns.active(player, key)) { "$key spawned at $state" }
                deps.npcRepo.del(first, Int.MAX_VALUE)
                advance(ticks = 2)
                val back: Npc = checkNotNull(deps.spawns.active(player, key)) { "$key back at $state without a relog" }
                assertNotSame(first, back)
                assertTrue(back.isSlotAssigned, "$key is in the world")
                assertEquals(at, back.coords, "$key where he stood")
            }
            // No second copy: bringing them again returns the live ones.
            val live = kept.map { (key, _) -> deps.spawns.active(player, key) }
            bring(deps.company)
            for ((i, key) in kept.map { it.first }.withIndex()) assertSame(live[i], deps.spawns.active(player, key), "one $key only")
        }
    }
}
