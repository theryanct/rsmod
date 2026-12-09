package org.rsmod.content.skills.magic.teleports

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.skills.magic.teleports.TeletabQuestGate.tabletQuestLocked
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varp.VarpType

/** Quest tablets (Wiki tablet pages; Ryan 12-08): refused until their quest is complete. */
@Execution(ExecutionMode.SAME_THREAD)
class TeletabQuestGateTest {
    @Test
    fun GameTestState.`quest tablets are refused before their quest and allowed after`() =
        runGameTest(TeletabScript::class) {
            val cases: List<Triple<ObjType, VarpType, Int>> =
                listOf(
                    Triple(TeletabObjs.ardougne, TeletabQuestVarps.plague_city, TeletabQuestGate.PLAGUE_CITY_COMPLETE),
                    Triple(TeletabObjs.watchtower, TeletabQuestVarps.watchtower, TeletabQuestGate.WATCHTOWER_COMPLETE),
                    Triple(TeletabObjs.ape_atoll, TeletabQuestVarps.monkey_madness, TeletabQuestGate.MM1_COMPLETE),
                )
            for ((tablet, varp, complete) in cases) {
                player.withProtectedAccess { assertTrue(tabletQuestLocked(tablet)) { "$tablet open before its quest" } }
                VarPlayerIntMapSetter.set(player, varp, complete - 1)
                player.withProtectedAccess { assertTrue(tabletQuestLocked(tablet)) { "$tablet open a step early" } }
                VarPlayerIntMapSetter.set(player, varp, complete)
                player.withProtectedAccess { assertFalse(tabletQuestLocked(tablet)) { "$tablet still locked after" } }
            }
        }
}
