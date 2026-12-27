@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.map.zone.ZoneKey

/**
 * Dragon Slayer II's Vorkath on the real map with every script (strict): the chunks lead a quest player to the quest's
 * Vorkath and back by the boat, and Ungael's boat is reached on foot from the crater's exit. Its own class (and
 * sweeps row) so the boss's route, VorkathStrictRouteTest, stays as it was. Helpers and numbers: VorkathStrictRouteTest's.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class VorkathQuestRouteTest {
    private companion object {
        /** Ticks waited by the chunks before the boat, so a hit already on its way lands first. */
        const val IN_FLIGHT_TICKS = 6
    }

    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /**
     * A player in Dragon Slayer II between Brundt's word and the quest's own Vorkath (`ds2` at the keys, `ds2_frem`
     * TALKED until DEFEATED) climbs the chunks to the quest's Vorkath, awake, with no boss Vorkath beside him. Hurt, he
     * is left by the chunks and the boat to Rellekka (the boat stands outside the crater): he goes, and Torfinn's talk ("I'm ready.":
     * at ds2_frem TALKED he shows torfinn_no_travel, Talk-to only) and the chunks find him again awake at full health. Once he is defeated in the quest, the chunks lead to the boss's
     * Vorkath, asleep.
     */
    @Test
    fun GameTestState.`in the quest before its own vorkath the chunks lead to it, after it to the boss asleep`() {
        with(VorkathStrictRouteTest) {
            PlaythroughMode.strict = true
            var world: GameTestScope? = null
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                    // The live kill's kit, potions and stance: the awake quest Vorkath breathes fire as he is left.
                    setVarp("option_nodef", 1)
                    with(KIT) { pack() }
                    give(VENOM_CURE + "4", VENOM_CURE_POTIONS)
                    give(ANTIFIRE, ANTIFIRES)
                    setVarp("com_mode", RAPID)
                    // Sailed as a player who completed the quest (the Wiki's gate once the release is open), then set back.
                    setVarbit(QUEST, DS2_COMPLETE)
                    standAt(RELLEKKA, teleport = true)
                    toUngael()
                    setVarbit(QUEST, DragonSlayerII.KEYS)
                    setVarbit(FREM, Ds2Ungael.TALKED)
                    heldOp(ANTIFIRE, "Drink")
                    climbIn()
                    server("the quest's Vorkath, awake, alone") { player ->
                        val scope = checkNotNull(world)
                        val npc = questVorkath(scope)
                        check(VorkathScript.live?.fightOf(npc)?.target === player) { "he isn't fighting the player" }
                        val boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }.toList()
                        check(boss.isEmpty()) { "the boss's Vorkath is out beside him: ${boss.map { it.coords }}" }
                        npc.hitpoints = npc.baseHitpointsLvl - HURT
                    }
                    locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                    server("just out of the crater: health and tile") { player ->
                        println("VORKATH-BOAT-QUEST out: hp ${player.hitpoints}/${player.baseHitpointsLvl} at ${player.coords}")
                    }
                    expectNear(SAFE_LOGOUT, radius = 0, walkable = true)
                    server("before the boat: health, tile, any death, and what the world lets the quest player do") { player ->
                        val scope = checkNotNull(world)
                        // A hit already on its way lands now, if one is: a few ticks before the click.
                        for (t in 1..IN_FLIGHT_TICKS) {
                            scope.advance()
                            if (player.hitpoints <= 0 || player.coords.chebyshevDistance(SAFE_LOGOUT) > 1) {
                                println("VORKATH-BOAT-QUEST DEATH or move ${t} ticks out: hp ${player.hitpoints} at ${player.coords}")
                                break
                            }
                        }
                        val (walk, reach) = boatReach(collision, player.coords)
                        println(
                            "VORKATH-BOAT-QUEST before: hp ${player.hitpoints}/${player.baseHitpointsLvl} at ${player.coords}, frozen ${player.isFrozen()}, " +
                                "delayed ${player.isDelayed}, walkable ${walk.size}, boat reached from ${reach.filter { it in walk }}"
                        )
                    }
                    locOp(BOAT, "Travel", near = BOAT_AT, radius = 2)
                    server("after the boat's click: health and tile") { player ->
                        println("VORKATH-BOAT-QUEST after: hp ${player.hitpoints}/${player.baseHitpointsLvl} at ${player.coords}")
                    }
                    expectNear(RELLEKKA, radius = 2, walkable = true)
                    server("by the boat: the quest's Vorkath gone, ds2_frem as it was") { player ->
                        val scope = checkNotNull(world)
                        val quest = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.QUEST_MAIN && it.isSlotAssigned }.toList()
                        check(quest.isEmpty()) { "the quest's Vorkath stayed after the boat: ${quest.map { it.coords }}" }
                        check(player.vars[cacheTypes.varbits.values.first { it.internalName == FREM }] == Ds2Ungael.TALKED) { "ds2_frem moved" }
                    }
                    // At ds2_frem TALKED the client shows torfinn_no_travel (Talk-to only): the quest's offer, as Ds2Ungael's talkTorfinn.
                    talk("torfinn_no_travel", at = TORFINN_AT, options = listOf("I'm ready."))
                    expectNear(UNGAEL, radius = 2, walkable = true)
                    climbIn()
                    server("back: the quest's Vorkath awake at full health") { player ->
                        val npc = questVorkath(checkNotNull(world))
                        check(npc.hitpoints == npc.baseHitpointsLvl) { "he came back hurt: ${npc.hitpoints}" }
                        check(VorkathScript.live?.fightOf(npc)?.target === player) { "he isn't fighting the player" }
                    }
                    locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                    expectNear(SAFE_LOGOUT, radius = 0, walkable = true)
                    setVarbit(FREM, Ds2Ungael.DEFEATED)
                    climbIn()
                    server("the boss's Vorkath, asleep, and the quest's gone") { _ ->
                        val scope = checkNotNull(world)
                        asleep(scope)
                        val quest = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.QUEST_MAIN && it.isSlotAssigned }.toList()
                        check(quest.isEmpty()) { "the quest's Vorkath stayed: ${quest.map { it.coords }}" }
                    }
                }
            ) {
                world = this
            }
        }
    }

    /**
     * The boat on Ungael's shore (ungael_boat, 6x2 at 2275,4032, shape 10, angle 2 in the map), as the engine reaches a loc:
     * the shore tiles beside it that reach it, and whether they walk from the crater's exit. Prints VORKATH-BOAT.
     */
    @Test
    fun GameTestState.`the boat on ungael's shore is reached on foot from the crater's exit`() {
        with(VorkathStrictRouteTest) {
            val flags = checkNotNull(realCollision()) { "no real collision loaded" }
            val (walk, reach) = boatReach(flags, SAFE_LOGOUT)
            val walked = reach.filter { it in walk }
            println("VORKATH-BOAT walkable from $SAFE_LOGOUT: ${walk.size}, arrival ${Ds2Ungael.ARRIVAL in walk}; reach ${reach.sortedWith(compareBy({ it.z }, { it.x }))}; walked to ${walked.size}")
            assertTrue(Ds2Ungael.ARRIVAL in walk) { "the arrival isn't walkable from the crater's exit" }
            assertTrue(walked.isNotEmpty()) { "no shore tile walked to from the crater's exit reaches the boat: reach $reach" }
        }
    }
}
