package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Corporeal Beast's visit on the real map with every live script (bosses specs/corporeal_beast.toml [arena];
 * generic-locs loc_transports_hand.tsv, the passage's rows): the cave entrance's Enter lands in the public copy's lobby
 * (the arena's entry, not the generated row's ironman copy at z 4382); the passage's Go-through lands in his room; the
 * world's own Corporeal Beast at his spawn (npcs_members.toml, staged by the runner from that spawn: no copy elsewhere)
 * takes the player's blows; the passage leads back and the cave exit lands on the surface. Every move is a real click or
 * a strict walk. The Attack is sent inside the held step (an npcOp step would tick until the player's fight ends).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class CorporealBeastRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - in by the cave and his passage, a fight with the world's beast, and back out`() {
        PlaythroughMode.strict = true
        // The runner only warns and stages a copy when a world spawn is missing: the world's spawn must be there.
        assertTrue(WorldNpcSpawns.all.any { it.npc == BEAST && it.coords == SPAWN }, "no world spawn of $BEAST at $SPAWN")
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(SURFACE_LAND, teleport = true)
                server("combat stats 99, a Zamorakian spear, hitpoints 99") { player ->
                    for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                        player.statMap.setBaseLevel(stat, 99.toByte())
                        player.statMap.setCurrentLevel(stat, 99.toByte())
                    }
                    with(checkNotNull(world)) {
                        // Base and current both: the health bar is current * 30 / base, and over 255 it throws on
                        // every hit (the error's recovery cancels the player's attack).
                        player.setBaseLevel(stats.hitpoints, HELD_HP)
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        // A spear on stab: the corpbane rule (api/combat NpcAttr.CorporealBeast), his def_stab 25.
                        player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == SPEAR })
                    }
                }
                locOp(CAVE, "Enter", near = CAVE_AT, radius = 0)
                expectNear(LOBBY_LAND, radius = 0, walkable = true)
                locOp(PASSAGE, "Go-through", near = PASSAGE_AT, radius = 0)
                expectNear(ROOM_LAND, radius = 0, walkable = true)
                worldNpc(BEAST, SPAWN)
                expectNpc(BEAST, near = SPAWN, radius = 0)
                server("the player's blows land on the one Corporeal Beast at his spawn") { player ->
                    val scope = checkNotNull(world)
                    val beasts = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 3).filter { it.type.internalName == BEAST }.toList()
                    check(beasts.size == 1 && beasts[0].coords == SPAWN) { "want one beast at $SPAWN, found ${beasts.map { it.coords }}" }
                    val beast = beasts[0]
                    val start = beast.hitpoints
                    with(scope) {
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        player.opNpc2(beast)
                    }
                    var t = 0
                    var resends = 0
                    while (beast.hitpoints >= start && t++ < FIGHT_TICKS) {
                        with(scope) {
                            player.setCurrentLevel(stats.hitpoints, HELD_HP)
                            // As a player clicks again once an attack ends (CountDraynorFightTest).
                            if (player.interaction == null) {
                                resends++
                                player.opNpc2(beast)
                            }
                        }
                        scope.advance()
                    }
                    println("CORP-ROUTE-FIGHT $t ticks, attack sent again $resends times")
                    check(beast.hitpoints < start) {
                        "no blow of the player's hurt him in $FIGHT_TICKS ticks; he is at ${beast.coords} hp ${beast.hitpoints}, " +
                            "the player at ${player.coords} hp ${player.hitpoints}, interaction ${player.interaction}, " +
                            "attack sent again $resends times"
                    }
                    // A fault that clears the attack after each hit must not hide behind the clicks again.
                    check(resends <= MAX_RESENDS) { "the attack was sent again $resends times (at most $MAX_RESENDS)" }
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                }
                locOp(PASSAGE, "Go-through", near = PASSAGE_AT, radius = 0)
                expectNear(OUT_LAND, radius = 0, walkable = true)
                locOp(CAVE_EXIT, "Exit", near = CAVE_EXIT_AT, radius = 0)
                expectNear(SURFACE_LAND, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        const val CAVE = "corp_cave_entrance"
        const val CAVE_EXIT = "corp_cave_exit"
        const val PASSAGE = "corp_beast_entrance"
        const val BEAST = "corp_beast"
        const val SPEAR = "zamorak_spear"
        /** generic-locs CorpRouteTest: the cave entrance, its exit and the passage (the public copy, level 2). */
        val CAVE_AT = CoordGrid(3201, 3679, 0)
        val CAVE_EXIT_AT = CoordGrid(2963, 4254, 2)
        val PASSAGE_AT = CoordGrid(2971, 4254, 2)
        /** specs/corporeal_beast.toml [arena]: entry land, exit land, his spawn (npcs_members.toml, his south-west tile). */
        val LOBBY_LAND = CoordGrid(2964, 4254, 2)
        val SURFACE_LAND = CoordGrid(3206, 3681, 0)
        val SPAWN = CoordGrid(2993, 4254, 2)
        /** loc_transports_hand.tsv: the passage's landings, the middle tile of each side. */
        val ROOM_LAND = CoordGrid(2974, 4256, 2)
        val OUT_LAND = CoordGrid(2970, 4256, 2)
        const val FIGHT_TICKS = 60
        const val MAX_RESENDS = 3
        /** Base and current, held each tick: above any of his hits after [stats.solo]'s 25% (16 at most, his spell). */
        const val HELD_HP = 99
    }
}
