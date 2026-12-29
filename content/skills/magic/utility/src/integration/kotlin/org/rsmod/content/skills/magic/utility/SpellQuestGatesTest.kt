package org.rsmod.content.skills.magic.utility

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.SpellQuestGates
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.varbit.VarBitType

/**
 * The one table of quest-unlocked teleports ([SpellQuestGates]), which the spell, its tablet, the
 * house portal nexus and the portal chamber all ask (Ryan: always lock, no early access): refused
 * before the quest, open after, and the QuestGates switch changes nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpellQuestGatesTest {
    private fun GameTestScope.spell(name: String): Int = firstObjType { it.internalName == name }.id

    @Test
    fun GameTestState.`ancient and lunar teleports are locked before their quest, even with quest gates off`() =
        runGameTest {
            player.setFeature(Feature.QuestGates, false)
            val cases: List<Triple<Int, VarBitType, Pair<String, Int>>> =
                listOf(
                    Triple(spell("54_paddewwa_teleport"), TeleportQuestVarBits.desert_treasure, "Desert Treasure I" to SpellQuestGates.DESERT_TREASURE_COMPLETE),
                    Triple(spell("69_tele_moonclan"), TeleportQuestVarBits.lunar_diplomacy, "Lunar Diplomacy" to SpellQuestGates.LUNAR_DIPLOMACY_COMPLETE),
                )
            for ((spell, varbit, quest) in cases) {
                val (name, complete) = quest
                assertEquals(name, SpellQuestGates.missingQuest(player, spell)) { "$name: open before the quest with gates off" }
                VarPlayerIntMapSetter.set(player, varbit, complete - 1)
                assertEquals(name, SpellQuestGates.missingQuest(player, spell)) { "$name: open a step early" }
                VarPlayerIntMapSetter.set(player, varbit, complete)
                assertNull(SpellQuestGates.missingQuest(player, spell)) { "$name: still locked after the quest" }
            }
            player.setFeature(Feature.QuestGates, true)
            assertNull(SpellQuestGates.missingQuest(player, spell("25_varrock_teleport"))) { "Varrock Teleport gated" }
        }
}
