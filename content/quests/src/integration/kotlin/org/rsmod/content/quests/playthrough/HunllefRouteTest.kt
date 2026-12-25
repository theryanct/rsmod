package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Gauntlet and the Crystalline Hunllef on the real map with every live script (bosses specs/crystalline_hunllef.toml,
 * hunllef/Hunllef.kt, hunllef/HunllefGauntlet.kt): from the lobby the Teleport Platform's Channel lands by the Prifddinas
 * portal and the portal's Enter lands back in the lobby; the entrance's Enter, with nothing carried or worn, gives the
 * kit and lands in his room, where the arena spawns him; an egniol potion drinks down to nothing; the kit's bow fights
 * him for real until he dies (his hitpoints lowered once a blow has landed), which puts the player in the lobby without
 * the kit; the chest's Open pays the shards. The second test leaves by the barrier (Escape) instead.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class HunllefRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - portal, entrance, a real kill with the kit, the chest and back out by the platform`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(LOBBY, teleport = true)
                emptyHanded { world }
                locOp(PLATFORM, "Channel", near = PLATFORM_AT, radius = 1)
                expectNear(PRIF_OUT, radius = 2, walkable = true)
                locOp(PORTAL, "Enter", near = PRIF_OUT, radius = 1)
                expectNear(LOBBY, radius = 1, walkable = true)
                enterRoom()
                server("prayer 70 drained to 1, no run energy") { p ->
                    with(checkNotNull(world)) {
                        p.setBaseLevel(stats.prayer, 70)
                        p.setCurrentLevel(stats.prayer, 70)
                    }
                    p.statSub(stats.prayer, constant = 69, percent = 0)
                    p.runEnergy = 0
                }
                heldOp(POTION_3, "Drink")
                expectCarrying(POTION_2)
                server("the egniol potion restored prayer and energy") { p ->
                    // Wiki: 7 + 25% of base Prayer, 40% run energy.
                    val want = 1 + 7 + 70 * 25 / 100
                    check(p.stat(stats.prayer) == want) { "prayer ${p.stat(stats.prayer)}, want $want" }
                    check(p.runEnergy >= 4000) { "run energy ${p.runEnergy}, want 40% (4000)" }
                }
                idle(3)
                heldOp(POTION_2, "Drink")
                expectCarrying(POTION_1)
                idle(3)
                heldOp(POTION_1, "Drink")
                server("the last dose leaves nothing") { p ->
                    val names = p.inv.objs.mapNotNull { o -> o?.let { checkNotNull(world).objTypes[it].internalName } }
                    check(names.count { it == POTION_3 } == 1 && names.none { it == POTION_1 || it == "gauntlet_vial_empty" || it == "vial_empty" }) {
                        "inventory after the last dose: $names"
                    }
                }
                server("the kit's bow fights him until he dies") { p ->
                    val scope = checkNotNull(world)
                    val boss = hunllef(scope)
                    with(scope) {
                        for (stat in listOf(stats.ranged, stats.magic, stats.hitpoints, stats.defence)) {
                            p.setBaseLevel(stat, 99)
                            p.setCurrentLevel(stat, 99)
                        }
                        p.opNpc2(boss)
                    }
                    val start = boss.hitpoints
                    var lowered = false
                    var staffed = false
                    var t = 0
                    var resends = 0
                    while (p.coords != LOBBY && t++ < FIGHT_TICKS) {
                        with(scope) {
                            p.setCurrentLevel(stats.hitpoints, 99)
                            // Once he prays ranged the bow does nothing: the kit's staff takes over, as a player would.
                            if (!staffed && boss.visType.internalName == PRAYS_RANGED) {
                                val slot = p.inv.objs.indexOfFirst { it != null && objTypes[it].internalName == STAFF }
                                check(slot >= 0) { "he prays ranged and the staff isn't carried" }
                                val staff = checkNotNull(p.inv[slot])
                                p.inv[slot] = p.worn[Wearpos.RightHand.slot]
                                p.worn[Wearpos.RightHand.slot] = InvObj(staff.id, 1)
                                staffed = true
                                p.opNpc2(boss)
                            }
                            if (!lowered && boss.hitpoints < start) {
                                boss.hitpoints = 1
                                lowered = true
                            }
                            if (p.interaction == null && boss.isSlotAssigned && boss.hitpoints > 0) {
                                resends++
                                p.opNpc2(boss)
                            }
                        }
                        scope.advance()
                    }
                    println("HUNLLEF-ROUTE-FIGHT $t ticks, lowered=$lowered, staff=$staffed, attack sent again $resends times")
                    check(lowered) { "no blow of the bow hurt him in $FIGHT_TICKS ticks: ${fight(boss, p)}" }
                    check(p.coords == LOBBY) { "the kill didn't put the player in the lobby: ${fight(boss, p)}" }
                    check(resends <= MAX_RESENDS) { "the attack was sent again $resends times (at most $MAX_RESENDS)" }
                }
                expectNear(LOBBY, radius = 0, walkable = true)
                expectNotCarrying("gauntlet_food")
                expectNotCarrying("gauntlet_magic_t3")
                locOp(CHEST, "Open", near = CHEST_AT, radius = 1)
                expectCarrying("prif_crystal_shard", 5)
                server("paid once") { p -> check(owed(p) == 0) { "still owed after the chest paid" } }
                locOp(PLATFORM, "Channel", near = PLATFORM_AT, radius = 1)
                expectNear(PRIF_OUT, radius = 2, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`strict - in by the entrance and out by the barrier, the kit taken`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(LOBBY, teleport = true)
                emptyHanded { world }
                enterRoom()
                locOp(BARRIER, "Escape", near = BARRIER_AT, radius = 0)
                expectNear(LOBBY, radius = 0, walkable = true)
                expectNotCarrying("gauntlet_food")
                server("nothing worn, nothing owed") { p ->
                    check(p.worn.objs.all { it == null }) { "worn after Escape: ${p.worn.objs.toList()}" }
                    check(owed(p) == 0) { "an escape was owed the chest" }
                }
                idle(8)
                expectNpc(HUNLLEF, near = SPAWN, radius = 6, present = false)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** Wiki "Crystal staff (perfected)": its own spell, no runes; wielded and clicked on him, it hurts him. */
    @Test
    fun GameTestState.`strict - the kit's staff wielded by a click casts at him and hurts him`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(LOBBY, teleport = true)
                emptyHanded { world }
                enterRoom()
                heldOp(STAFF, "Wield")
                server("the staff is wielded, the bow carried") { p ->
                    val scope = checkNotNull(world)
                    check(p.worn.objs.any { it != null && scope.objTypes[it].internalName == STAFF }) { "the staff isn't wielded" }
                }
                server("the staff's spell hurts him") { p ->
                    val scope = checkNotNull(world)
                    val boss = hunllef(scope)
                    with(scope) {
                        for (stat in listOf(stats.magic, stats.hitpoints, stats.defence)) {
                            p.setBaseLevel(stat, 99)
                            p.setCurrentLevel(stat, 99)
                        }
                        p.opNpc2(boss)
                    }
                    val start = boss.hitpoints
                    var t = 0
                    while (boss.hitpoints >= start && t++ < STAFF_TICKS) {
                        with(scope) {
                            p.setCurrentLevel(stats.hitpoints, 99)
                            if (p.interaction == null && boss.isSlotAssigned) p.opNpc2(boss)
                        }
                        scope.advance()
                    }
                    println("HUNLLEF-ROUTE-STAFF $t ticks, his hp $start -> ${boss.hitpoints}")
                    check(boss.hitpoints < start) { "the staff never hurt him in $STAFF_TICKS ticks: ${fight(boss, p)}" }
                }
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** The Gauntlet takes nothing in: the start's items go. */
    private fun PlaythroughBuilder.emptyHanded(world: () -> GameTestScope?) {
        server("nothing carried or worn") { p ->
            with(checkNotNull(world())) {
                p.clearInv()
                p.clearInv(p.worn)
            }
        }
    }

    private fun PlaythroughBuilder.enterRoom() {
        locOp(ENTRANCE, "Enter", near = ENTRANCE_AT, radius = 1)
        expectNear(ROOM_LAND, radius = 0, walkable = true)
        expectCarrying("gauntlet_food", 16)
        expectCarrying(POTION_3, 2)
        expectNpc(HUNLLEF, near = SPAWN, radius = 6)
    }

    private fun hunllef(scope: GameTestScope): Npc {
        val found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 3).filter { it.type.internalName == HUNLLEF }.toList()
        check(found.size == 1) { "want one Hunllef near $SPAWN, found ${found.map { it.coords }}" }
        return found[0]
    }

    private fun fight(boss: Npc, p: Player): String {
        val him = "he is at ${boss.coords} as ${boss.visType.internalName} hp ${boss.hitpoints}"
        val them = "the player at ${p.coords} hp ${p.hitpoints}, interaction ${p.interaction}"
        return "$him, $them"
    }

    private fun GameTestState.owed(p: Player): Int =
        p.vars[checkNotNull(cacheTypes.varps.values.firstOrNull { it.internalName == "hunllef_owed" }) { "no varp hunllef_owed" }]

    private companion object {
        const val PORTAL = "gauntlet_lobby_entrance"
        const val PLATFORM = "gauntlet_lobby_exit"
        const val ENTRANCE = "gauntlet_entrance_hm_disabled"
        const val BARRIER = "gauntlet_blockade_escape"
        const val CHEST = "gauntlet_chest_closed"
        const val HUNLLEF = "crystal_hunllef_melee"
        /** His form while he protects from ranged. */
        const val PRAYS_RANGED = "crystal_hunllef_ranged"
        const val POTION_3 = "gauntlet_potion_3"
        const val POTION_2 = "gauntlet_potion_2"
        const val POTION_1 = "gauntlet_potion_1"
        const val STAFF = "gauntlet_magic_t3"
        /** Its speed 4: ten casts' room for splashes. */
        const val STAFF_TICKS = 40
        /** The lobby (level 1) and its locs (map probe). */
        val LOBBY = CoordGrid(3032, 6127, 1)
        val ENTRANCE_AT = CoordGrid(3032, 6128, 1)
        val PLATFORM_AT = CoordGrid(3032, 6123, 1)
        val CHEST_AT = CoordGrid(3027, 6123, 1)
        /** The Gauntlet Portal in Prifddinas (map probe). */
        val PRIF_OUT = CoordGrid(3229, 6114, 0)
        /** specs/crystalline_hunllef.toml [arena]: the entry's land, his spawn; the room's south barrier. */
        val ROOM_LAND = CoordGrid(1911, 5682, 1)
        val SPAWN = CoordGrid(1909, 5686, 1)
        val BARRIER_AT = CoordGrid(1911, 5681, 1)
        const val FIGHT_TICKS = 120
        const val MAX_RESENDS = 4
    }
}
