package org.rsmod.content.skills.magic.utility

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.magic.utility.TeleportQuestGate.teleportQuestLocked
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varp.VarpType

/** Quest-unlocked teleports (Wiki rewards; Ryan 12-08): refused until the quest is complete. */
@Execution(ExecutionMode.SAME_THREAD)
class TeleportQuestGateTest {
    private fun GameTestScope.spell(name: String): ObjType = firstObjType { it.internalName == name }

    @Test
    fun GameTestState.`quest teleports are refused before their quest and allowed after`() =
        runGameTest {
            val cases: List<Triple<ObjType, VarpType, Int>> =
                listOf(
                    Triple(spell("61_trollheim_teleport"), TeleportQuestVarps.eadgars_ruse, 110),
                    Triple(spell("51_ardougne_teleport"), TeleportQuestVarps.plague_city, 30),
                    Triple(spell("58_watchtower_teleport"), TeleportQuestVarps.watchtower, 14),
                )
            for ((spell, varp, complete) in cases) {
                player.withProtectedAccess { assertTrue(teleportQuestLocked(spell)) { "$spell open before its quest" } }
                VarPlayerIntMapSetter.set(player, varp, complete - 1)
                player.withProtectedAccess { assertTrue(teleportQuestLocked(spell)) { "$spell open a step early" } }
                VarPlayerIntMapSetter.set(player, varp, complete)
                player.withProtectedAccess { assertFalse(teleportQuestLocked(spell)) { "$spell still locked after" } }
            }
            // Ape Atoll (standard book) is Recipe for Disaster's: locked even after Monkey Madness I.
            VarPlayerIntMapSetter.set(player, TeleportQuestVarps.monkey_madness, 9)
            player.withProtectedAccess { assertTrue(teleportQuestLocked(spell("64_ape_atoll_teleport"))) { "Ape Atoll open without RFD" } }
            VarPlayerIntMapSetter.set(player, TeleportQuestVarBits.rfd_awowogei, TeleportQuestGate.RFD_AWOWOGEI_COMPLETE)
            player.withProtectedAccess { assertFalse(teleportQuestLocked(spell("64_ape_atoll_teleport"))) { "Ape Atoll locked after RFD" } }
            player.withProtectedAccess {
                assertFalse(teleportQuestLocked(spell("25_varrock_teleport"))) { "Varrock Teleport gated" }
            }
        }
}
