package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.incoming.buttons.If3Button
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.other.pets.PetForms
import org.rsmod.content.other.pets.Pets
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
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
            player.inv[0] = InvObj(objType("skillpetfish"), 1)
            val args = checkProbita(deps)
            assertEquals(HERON_BIT, args[0], "insured: $args")
            assertEquals(HERON_BIT, args[3], "owned: $args")
            // Key 24: int 6 + 24 / 8 = 9, bits (24 % 8) * 4 = 0..3.
            assertEquals(INVENTORY, args[9], "heron location: $args")
        }
    }

    /** Reclaim (row child 6 + 5 x key, op 1) then Confirm (confirm_click child 0): the pet comes back, now had. */
    @Test
    fun GameTestState.`reclaiming a lost pet gives it back and lists it as had`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            val before = checkProbita(deps)
            assertEquals(0, before[3], "reclaimable before: $before")
            val after = reclaim(deps, HERON_KEY)
            assertEquals(1, heronsCarried(), "heron reclaimed into the inventory")
            assertEquals(HERON_BIT, after?.get(3), "listed as had after: $after")
            assertEquals(INVENTORY, after?.get(9), "heron location after: $after")
        }
    }

    /** A full inventory refuses the reclaim and loses nothing: with room, the same pick works. */
    @Test
    fun GameTestState.`a full inventory doesn't lose the reclaim`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            val bonesType = objType("bones")
            val bones = bonesType.id
            for (slot in player.inv.indices) player.inv[slot] = InvObj(bonesType, 1)
            checkProbita(deps)
            reclaim(deps, HERON_KEY)
            assertEquals(0, heronsCarried(), "no room: no heron")
            assertEquals(player.inv.size, player.inv.count { it?.id == bones }, "nothing else changed")
            player.inv[0] = null
            confirm(deps)
            assertEquals(1, heronsCarried(), "with room, the kept pick reclaims")
        }
    }

    /** A pet the player still has (carried) can't be reclaimed: no second copy. */
    @Test
    fun GameTestState.`a pet you still have can't be reclaimed`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            player.inv[0] = InvObj(objType("skillpetfish"), 1)
            checkProbita(deps)
            reclaim(deps, HERON_KEY)
            assertEquals(1, heronsCarried(), "still exactly one heron")
        }
    }

    /** A banked pet is had (location 1, enum 169 Bank): Reclaim + Confirm adds nothing. */
    @Test
    fun GameTestState.`a banked pet can't be reclaimed`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            val bank = player.invMap.getOrPut(cacheTypes.invs[invs.bank])
            bank[0] = InvObj(objType("skillpetfish"), 1)
            val args = checkProbita(deps)
            assertEquals(HERON_BIT, args[3], "banked heron is had: $args")
            assertEquals(BANK, args[9], "heron location: $args")
            reclaim(deps, HERON_KEY)
            assertEquals(0, heronsCarried(), "no heron added to the inventory")
            assertEquals(1, bank.count { it?.id == objType("skillpetfish").id }, "the banked heron stays")
        }
    }

    /** A pet out as the follower is had (location 3, enum 169 Follower): Reclaim + Confirm adds nothing. */
    @Test
    fun GameTestState.`a pet out as a follower can't be reclaimed`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, ArdougneEasyScript::class, Pets::class) { deps ->
            logged("skillpetfish")
            allocZoneCollision(TILE)
            player.teleport(TILE)
            advance(ticks = 1)
            val heron = objType("skillpetfish")
            player.inv[0] = InvObj(heron, 1)
            val letOut = PetForms.letOutOp(heron.iop)
            player.withProtectedAccess {
                when (letOut) {
                    1 -> opHeld1(0)
                    2 -> opHeld2(0)
                    3 -> opHeld3(0)
                    4 -> opHeld4(0)
                    else -> opHeld5(0)
                }
            }
            advance(ticks = 2)
            assertEquals(0, heronsCarried(), "the heron was let out")
            val args = checkProbita(deps)
            assertEquals(HERON_BIT, args[3], "following heron is had: $args")
            assertEquals(FOLLOWER, args[9], "heron location: $args")
            reclaim(deps, HERON_KEY)
            assertEquals(0, heronsCarried(), "no heron added to the inventory")
            assertEquals(0, player.inv.count { it != null }, "the inventory is unchanged")
        }
    }

    private fun GameTestScope.objType(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.heronsCarried(): Int =
        player.inv.count { it?.id == PlaythroughNames.obj("skillpetfish") }

    /** Reclaim on [key]'s row, then Confirm; the list sent after, if any. */
    private fun GameTestScope.reclaim(deps: PlaythroughDeps, key: Int): List<Int>? {
        button(deps, "pet_insurance:pets", FIRST_ROW + key * CHILDREN_PER_ROW)
        return confirm(deps)
    }

    private fun GameTestScope.confirm(deps: PlaythroughDeps): List<Int>? = button(deps, "pet_insurance:confirm_click", 0)

    /** Op 1 on [component] child [sub]; the last pet_insurance_init args sent within 3 ticks. */
    private fun GameTestScope.button(deps: PlaythroughDeps, component: String, sub: Int): List<Int>? {
        val packed = PlaythroughNames.component(component)
        client.queue(deps.if3Button, If3Button(CombinedId(packed ushr 16, packed and 0xFFFF), sub, obj = -1, op = 1))
        val sent = mutableListOf<RunClientScript>()
        repeat(3) {
            advance(ticks = 1)
            sent += client.filterIsInstance<RunClientScript>()
        }
        return sent.lastOrNull { it.id == INIT_SCRIPT }?.values?.map { it as Int }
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
        const val BANK = 1
        const val INVENTORY = 2
        const val FOLLOWER = 3
        const val MAX_TICKS = 12
        const val HERON_KEY = 24
        const val FIRST_ROW = 6
        const val CHILDREN_PER_ROW = 5
    }
}
