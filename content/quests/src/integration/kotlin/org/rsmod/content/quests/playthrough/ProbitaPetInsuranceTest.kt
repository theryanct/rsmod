package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.other.pets.Pets
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Probita's "Check" opens the Pet Insurance list (theryanct/rsmod-backlog#885): cs2
 * pet_insurance_init (6126) gets 15 ints (osrs-dumps): 0-2 the insured pets, 3-5 those the player
 * still has, 6-14 their locations (4 bits each). A pet's bit is its enum 985 key: heron
 * (skillpetfish) 24, baby chinchompa (skillpethunter_red; the pets file's skillpethunter_grey is
 * the same pet) 27, both in the first int.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ProbitaPetInsuranceTest {
    @Test
    fun GameTestState.`probita's list has exactly the pets in the collection log`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            logged("skillpethunter_grey")
            val args = checkProbita(deps)
            assertEquals(HERON_BIT or CHINCHOMPA_BIT, args[0], "insured bitmask 1: $args")
            assertEquals(List(ARGS - 1) { 0 }, args.drop(1), "nothing else: $args")
        }
    }

    @Test
    fun GameTestState.`probita's list is empty without pets`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            val args = checkProbita(deps)
            assertEquals(List(ARGS) { 0 }, args, "no pets: $args")
        }
    }

    /** A carried pet is insured, not reclaimable: owned bit set, location 2 (enum 169 Inventory). */
    @Test
    fun GameTestState.`a carried pet is listed with its inventory location`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            player.inv[0] = InvObj(PlaythroughNames.obj("skillpetfish"), 1)
            val args = checkProbita(deps)
            assertEquals(HERON_BIT, args[0], "insured: $args")
            assertEquals(HERON_BIT, args[3], "owned: $args")
            // Key 24: int 6 + 24 / 8 = 9, bits (24 % 8) * 4 = 0..3.
            assertEquals(INVENTORY, args[9], "heron location: $args")
        }
    }

    private fun GameTestScope.logged(obj: String) {
        player.collectionLog.obtained[PlaythroughNames.obj(obj)] = 1
    }

    /** Probita's Check op, through her two lines; the 6126 args. */
    private fun GameTestScope.checkProbita(deps: PlaythroughDeps): List<Int> {
        allocZoneCollision(TILE)
        player.teleport(TILE)
        advance(ticks = 1)
        val type = npcTypes.values.first { it.internalName == "pet_insurance_broker" }
        val npc = spawnNpc(TILE.translate(1, 0), type)
        val op = type.op.indexOfFirst { it.equals("Check", ignoreCase = true) } + 1
        client.clearOutgoing()
        when (op) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            5 -> player.opNpc5(npc)
            else -> error("Probita has no Check op: ${type.op.toList()}")
        }
        val continueButton = PlaythroughNames.component("chat_left:continue")
        val sent = mutableListOf<RunClientScript>()
        repeat(MAX_TICKS) {
            advance(ticks = 1)
            sent += client.filterIsInstance<RunClientScript>()
            if (sent.any { it.id == INIT_SCRIPT }) return@repeat
            client.queue(
                deps.resumePauseButton,
                ResumePauseButton(CombinedId(continueButton ushr 16, continueButton and 0xFFFF), -1),
            )
        }
        val init = sent.lastOrNull { it.id == INIT_SCRIPT } ?: error("cs2 $INIT_SCRIPT not sent: ${sent.map { it.id }}")
        assertEquals(ARGS, init.values.size, "pet_insurance_init takes 15 ints: ${init.values}")
        return init.values.map { it as Int }
    }

    private companion object {
        val TILE = CoordGrid(0, 50, 50, 10, 10)
        const val INIT_SCRIPT = 6126
        const val ARGS = 15
        const val HERON_BIT = 1 shl 24
        const val CHINCHOMPA_BIT = 1 shl 27
        const val INVENTORY = 2
        const val MAX_TICKS = 12
    }
}
