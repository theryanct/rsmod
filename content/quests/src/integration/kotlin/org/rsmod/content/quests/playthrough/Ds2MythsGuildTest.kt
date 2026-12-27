package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.WornObjEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.teleportjewellery.MythicalCapeScript
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.QuestEquipRequirements
import org.rsmod.content.quests.framework.QuestEquipRequirementsScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Myths' Guild's quest checks (Wiki "Myths' Guild", "Magical Barrier", "Mythic Statue", the three portals, "Mythical
 * cape"): only a player who completed Dragon Slayer II passes the barriers, goes down the statue, uses the portals, wears
 * the cape or uses its teleports. Each check counts only once the quest's release is open; while it is closed everything
 * answers as it did before the checks (the barriers, statue and portals had no handler, which gives "Nothing interesting
 * happens.", and the cape's teleports worked for any owner). Leaving through a barrier and the basement's ladder back up
 * work for everyone. Each landing is checked on the real map: the player can walk from it to the area around it.
 *
 * Same-thread: the release flag and the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2MythsGuildTest {
    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    /**
     * Closed release: each op says "Nothing interesting happens." and moves nobody, whatever the stage. Before these rules
     * the locs had no handler and the engine sent the same line (PlayerInteractionProcessor's dm_default, as an engine
     * message); the rule sends it as a game message, so a player sees the same text.
     */
    @Test
    fun GameTestState.`with the release closed the guild's barriers, statue and portals do what they did before`() {
        DragonSlayerII.Ds2Release.open = false
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                for (state in listOf(0, DragonSlayerII.COMPLETE)) {
                    forceState(state)
                    for (c in CLOSED_CASES) {
                        standAt(c.from, teleport = true)
                        locOp(c.loc, c.op, near = c.at, radius = 0, side = c.side)
                        expectMessage(NOTHING)
                        stillOnSide(c, "state $state, closed")
                    }
                }
            }
        )
    }

    /** The guild's barrier, from Alec's side (north): refused before and during the quest; through after it, and out. */
    @Test
    fun GameTestState.`the guild's barrier lets only a player who finished the quest in, and anyone out`() {
        DragonSlayerII.Ds2Release.open = true
        val real = realMap()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                for (state in listOf(0, DragonSlayerII.ONEIROMANCER)) {
                    forceState(state)
                    standAt(OUTSIDE_GUILD, teleport = true)
                    locOp(BARRIER, "Pass", near = BARRIER_AT, radius = 0, side = Side.North)
                    expectMessage(BARRIER_REFUSAL)
                    expectNear(OUTSIDE_GUILD, radius = 0)
                    // Out always works: a player inside who hasn't finished (there before the release opened).
                    standAt(INSIDE_GUILD, teleport = true)
                    locOp(BARRIER, "Pass", near = BARRIER_AT, radius = 0, side = Side.South)
                    expectNear(OUTSIDE_GUILD, radius = 0)
                }
                forceState(DragonSlayerII.COMPLETE)
                for (x in BARRIER_XS) {
                    standAt(CoordGrid(x, OUTSIDE_GUILD.z, 0), teleport = true)
                    locOp(BARRIER, "Pass", near = CoordGrid(x, BARRIER_AT.z, 0), radius = 0, side = Side.North)
                    expectNear(CoordGrid(x, INSIDE_GUILD.z, 0), radius = 0)
                    walksTo(real, LADDER_OUT, "the statue inside the guild")
                    standAt(CoordGrid(x, INSIDE_GUILD.z, 0), teleport = true)
                    locOp(BARRIER, "Pass", near = CoordGrid(x, BARRIER_AT.z, 0), radius = 0, side = Side.South)
                    expectNear(CoordGrid(x, OUTSIDE_GUILD.z, 0), radius = 0)
                    walksTo(real, ALEC, "Alec Kincade's island")
                }
            }
        )
    }

    /** The basement's barrier, from Ponts' side (east): the same rules; the guild's side is west. */
    @Test
    fun GameTestState.`the basement's barrier lets only a player who finished the quest in, and anyone out`() {
        DragonSlayerII.Ds2Release.open = true
        val real = realMap()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                for (state in listOf(0, DragonSlayerII.ONEIROMANCER)) {
                    forceState(state)
                    standAt(PONTS_SIDE, teleport = true)
                    locOp(DUNGEON_BARRIER, "Pass", near = DUNGEON_BARRIER_AT, radius = 0, side = Side.East)
                    expectMessage(BARRIER_REFUSAL)
                    expectNear(PONTS_SIDE, radius = 0)
                    standAt(BASEMENT_SIDE, teleport = true)
                    locOp(DUNGEON_BARRIER, "Pass", near = DUNGEON_BARRIER_AT, radius = 0, side = Side.West)
                    expectNear(PONTS_SIDE, radius = 0)
                }
                forceState(DragonSlayerII.COMPLETE)
                for (z in DUNGEON_BARRIER_ZS) {
                    standAt(CoordGrid(PONTS_SIDE.x, z, 1), teleport = true)
                    locOp(DUNGEON_BARRIER, "Pass", near = CoordGrid(DUNGEON_BARRIER_AT.x, z, 1), radius = 0, side = Side.East)
                    expectNear(CoordGrid(BASEMENT_SIDE.x, z, 1), radius = 0)
                    walksTo(real, STATUE_DOWN, "the basement's ladder")
                    standAt(CoordGrid(BASEMENT_SIDE.x, z, 1), teleport = true)
                    locOp(DUNGEON_BARRIER, "Pass", near = CoordGrid(DUNGEON_BARRIER_AT.x, z, 1), radius = 0, side = Side.West)
                    expectNear(CoordGrid(PONTS_SIDE.x, z, 1), radius = 0)
                }
            }
        )
    }

    /**
     * The statue down and the ladder back up: refused before and during the quest; after it, down beside the ladder (on
     * the basement's floor: it walks on to the basement's barrier) and up beside the statue (it walks on to the guild's
     * barrier). The ladder takes anyone up, finished or not.
     */
    @Test
    fun GameTestState.`the mythic statue takes only a player who finished the quest down, and the ladder anyone up`() {
        DragonSlayerII.Ds2Release.open = true
        val real = realMap()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                for (state in listOf(0, DragonSlayerII.ONEIROMANCER)) {
                    forceState(state)
                    standAt(LADDER_OUT, teleport = true)
                    locOp(STATUE, "Enter", near = STATUE_AT, radius = 1)
                    expectMessage("You need to have completed Dragon Slayer II to enter.")
                    expectNear(LADDER_OUT, radius = 1)
                    standAt(STATUE_DOWN, teleport = true)
                    locOp(BASEMENT_LADDER, "Climb-up", near = BASEMENT_LADDER_AT, radius = 0)
                    expectNear(LADDER_OUT, radius = 0)
                }
                forceState(DragonSlayerII.COMPLETE)
                standAt(LADDER_OUT, teleport = true)
                locOp(STATUE, "Enter", near = STATUE_AT, radius = 1)
                expectNear(STATUE_DOWN, radius = 0)
                walksTo(real, BASEMENT_SIDE, "the basement's barrier")
                standAt(STATUE_DOWN, teleport = true)
                locOp(BASEMENT_LADDER, "Climb-up", near = BASEMENT_LADDER_AT, radius = 0)
                expectNear(LADDER_OUT, radius = 0)
                walksTo(real, INSIDE_GUILD, "the guild's barrier")
            }
        )
    }

    /**
     * The guild's two staircases, up to Jack's top floor and back down, as a player climbs them: no transport row and no
     * content group, so LadderFallback carries them (a stair-like name, a bare Climb-up / Climb-down, level + 1 / - 1,
     * landing by the paired staircase). Each landing must walk on to the floor's own spot (Jack on the top floor, the
     * statue's tile on the ground floor). The cache's names and ops of all four are printed for the hand rows, if needed.
     */
    @Test
    fun GameTestState.`the guild's staircases take a player up to jack and back down`() {
        DragonSlayerII.Ds2Release.open = true
        // Strict: the live server's loc scripts (PlaythroughRunner's STRICT_LOC_SCRIPTS: LadderFallback among them).
        // Without it no handler takes the stairs' Climb-up ("Nothing interesting happens.", probe 52151261342).
        PlaythroughMode.strict = true
        val real = realMap()
        // The booted map's locs: the scope's own registry starts empty (the runner copies a locOp's target from this
        // one), so a scope-only lookup saw no loc at all (probe 52149855221).
        val mapLocs = checkNotNull(realMapLocs()) { "no real map locs loaded" }
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                forceState(DragonSlayerII.COMPLETE)
                // Inside the guild first: the last probe found no loc at all from Lumbridge (the map near the player).
                standAt(INSIDE_GUILD, teleport = true)
                server("every loc of the guild's zones as the cache has them") { _ -> with(checkNotNull(world)) {
                    // No name filter: where the staircases really stand, whatever they are called.
                    val zones = (GUILD_SW.x..GUILD_NE.x step 8).flatMap { x -> (GUILD_SW.z..GUILD_NE.z step 8).flatMap { z -> (0..2).map { l -> CoordGrid(x, z, l) } } }
                    val all = zones.flatMap { findLocs(it).toList() + mapLocs.findAll(ZoneKey.from(it)).toList() }
                        .distinctBy { Triple(it.coords, it.id, it.layer) }
                    println("DS2-GUILD-LOCS ${all.size} between $GUILD_SW and $GUILD_NE, levels 0-2")
                    for (loc in all.sortedWith(compareBy({ it.coords.level }, { it.coords.x }, { it.coords.z }))) {
                        val t = locTypes[loc]
                        println("DS2-GUILD-LOC ${t.internalName} id=${t.id} name='${t.name}' ops=${t.op.toList()} at=${loc.coords} size=${t.width}x${t.length} shape=${loc.shape} angle=${loc.angle}")
                    }
                    val missing = STAIRS_ALL.map { it.first }.filter { n -> all.none { locTypes[it].internalName == n } }
                    check(missing.isEmpty()) { "not in the guild's zones: $missing (${all.size} locs there, printed above)" }
                } }
                locOp(STAIRS_UP, "Climb-up", near = STAIRS_UP_AT, radius = STAIRS_SEARCH)
                walksTo(real, FLOOR_ONE, "the first floor's landing")
                locOp(MID_STAIRS, "Climb-up", near = MID_STAIRS_AT, radius = STAIRS_SEARCH)
                walksTo(real, JACK_FRONT, "Jack's store on the top floor")
                locOp(MID_STAIRS_TOP, "Climb-down", near = MID_STAIRS_AT.translateLevel(1), radius = STAIRS_SEARCH)
                walksTo(real, FLOOR_ONE, "the first floor, back down")
                locOp(STAIRS_DOWN, "Climb-down", near = STAIRS_UP_AT.translateLevel(1), radius = STAIRS_SEARCH)
                walksTo(real, LADDER_OUT, "the ground floor by the statue")
            }
        ) {
            world = this
        }
    }

    /**
     * The top floor's one-way portals: refused before and during the quest; after it, each to its guild (Wiki: the
     * Champions' and Heroes' Guilds' entrances, the Legends' Guild's front yard). Each landing walks on outside its
     * guild's building (the Champions' and Heroes' doors stay between), and the Legends' yard is the one past its gate.
     */
    @Test
    fun GameTestState.`the guild's portals take only a player who finished the quest to the other guilds`() {
        DragonSlayerII.Ds2Release.open = true
        val real = realMap()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                for (p in PORTALS) {
                    for (state in listOf(0, DragonSlayerII.ONEIROMANCER)) {
                        forceState(state)
                        standAt(TOP_FLOOR, teleport = true)
                        locOp(p.loc, "Enter", near = p.at, radius = 1)
                        expectMessage("You need to have completed Dragon Slayer II to use this portal.")
                        expectNear(p.at, radius = 4)
                    }
                    forceState(DragonSlayerII.COMPLETE)
                    standAt(TOP_FLOOR, teleport = true)
                    locOp(p.loc, "Enter", near = p.at, radius = 1)
                    expectNear(p.land, radius = 0)
                    walksTo(real, p.walksTo, p.walksToWhat)
                    notWalksTo(real, p.notTo, p.notToWhat)
                }
            }
        )
    }

    /**
     * The Legends' portal lands in the guild's front yard, behind its gate (Wiki). A player who finished Dragon Slayer II
     * has finished Legends' Quest (one of its requirements), and the gate lets them out from the yard.
     */
    @Test
    fun GameTestState.`the legends' portal's yard lets a player who finished the quest out through the gate`() {
        DragonSlayerII.Ds2Release.open = true
        val real = realMap()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS, LegendsQuest::class) {
                completeOtherQuest(LEGENDS_QUEST)
                forceState(DragonSlayerII.COMPLETE)
                standAt(TOP_FLOOR, teleport = true)
                locOp("ds2_guild_portal_legend", "Enter", near = CoordGrid(2459, 2853, 2), radius = 1)
                expectNear(CoordGrid(2728, 3351, 0), radius = 0)
                locOp("legendsguildgatel", "Open", near = CoordGrid(2728, 3349, 0), radius = 0, side = Side.North)
                // The gate is on its tile's north edge: through it, the player stands on that tile (2728,3349), outside.
                server("out of the yard, south of the gate") { player ->
                    check(player.coords.level == 0 && player.coords.z <= 3349) { "still in the yard at ${player.coords}" }
                }
                walksTo(real, CoordGrid(2726, 3347, 0), "outside the yard's gate")
            }
        )
    }

    /**
     * The cape's three teleports (held, worn, mounted) with the release closed: any owner, whatever the stage. With it
     * open: refused before and during the quest (the cape stays theirs), taken after it.
     */
    @Test
    fun GameTestState.`the mythical cape's teleports follow the release and the quest`() =
        runGameTest(MythicalCapeScript::class, QuestEquipRequirementsScript::class) {
            QuestEquipRequirements.install()
            player.setFeature(Feature.QuestGates, true)
            allocZoneCollision(LUMBRIDGE)
            allocZoneCollision(MythicalCapeScript.MYTHS_GUILD)
            val cases =
                listOf(
                    Triple(false, 0, true),
                    Triple(false, DragonSlayerII.ONEIROMANCER, true),
                    Triple(true, 0, false),
                    Triple(true, DragonSlayerII.ONEIROMANCER, false),
                    Triple(true, DragonSlayerII.COMPLETE, true),
                )
            for ((open, state, goes) in cases) {
                DragonSlayerII.Ds2Release.open = open
                player.setQuestState(DRAGON_SLAYER_II, state)
                for (way in listOf("held", "worn", "mounted")) {
                    player.teleport(LUMBRIDGE)
                    advance(ticks = 1)
                    when (way) {
                        "held" -> heldTeleport(cacheTypes)
                        "worn" -> wornTeleport(cacheTypes)
                        else -> mountedTeleport(cacheTypes)
                    }
                    val at = player.coords
                    val what = "release open=$open, state $state, $way"
                    if (goes) {
                        assertTrue(at.chebyshevDistance(MythicalCapeScript.MYTHS_GUILD) <= 3) { "$what: no teleport, at $at" }
                    } else {
                        assertEquals(LUMBRIDGE, at) { "$what: teleported to $at" }
                        assertTrue(player.inv.count(cape) + player.worn.count(cape) >= if (way == "mounted") 0 else 1) {
                            "$what: the cape is gone"
                        }
                    }
                    player.inv[0] = null
                    player.worn[CAPE_SLOT] = null
                }
            }
        }

    private val GameTestState.cape: UnpackedObjType
        get() = cacheTypes.objs.values.first { it.internalName == "mythical_cape" }

    private fun GameTestScope.heldTeleport(types: TypeListMap) {
        val type = types.objs.values.first { it.internalName == "mythical_cape" }
        val op = type.iop.indexOfFirst { it.equals("Teleport", ignoreCase = true) } + 1
        assertTrue(op > 0) { "mythical cape has no held Teleport: ${type.iop.toList()}" }
        player.inv[0] = InvObj(type)
        player.withProtectedAccess {
            when (op) {
                1 -> opHeld1(0)
                2 -> opHeld2(0)
                3 -> opHeld3(0)
                4 -> opHeld4(0)
                else -> opHeld5(0)
            }
        }
        advance(ticks = 8)
    }

    /** Worn op 2 (the first after Remove), as MythicalCapeScript binds it. */
    private fun GameTestScope.wornTeleport(types: TypeListMap) {
        val type = types.objs.values.first { it.internalName == "mythical_cape" }
        val obj = InvObj(type)
        player.worn[CAPE_SLOT] = obj
        val script = checkNotNull(eventBus.suspend[WornObjEvents.Op2::class.java, type.id]) { "no worn op 2 on the cape" }
        player.withProtectedAccess { script(this, WornObjEvents.Op2(CAPE_SLOT, obj)) }
        advance(ticks = 8)
    }

    private fun GameTestScope.mountedTeleport(types: TypeListMap) {
        val type: UnpackedLocType = types.locs.types.values.first { it.internalName == "poh_trophy_mythical_cape" }
        val op = type.op.indexOfFirst { it.equals("Teleport", ignoreCase = true) } + 1
        assertTrue(op in 1..5) { "poh_trophy_mythical_cape ops: ${type.op.toList()}" }
        val mount = placeMapLoc(LUMBRIDGE.translate(1, 0), type)
        when (op) {
            1 -> player.opLoc1(mount)
            2 -> player.opLoc2(mount)
            3 -> player.opLoc3(mount)
            4 -> player.opLoc4(mount)
            else -> player.opLoc5(mount)
        }
        advance(ticks = 8)
    }

    private fun GameTestState.realMap(): CollisionFlagMap = checkNotNull(realCollision()) { "no real map loaded" }

    /** After a closed-release op the player is still beside the loc, on its level and on the side they used it from. */
    private fun PlaythroughBuilder.stillOnSide(c: Case, what: String) {
        server("$what: ${c.loc} moved nobody") { player ->
            val at = player.coords
            val side =
                when (c.side) {
                    Side.North -> at.z > c.at.z
                    Side.East -> at.x > c.at.x
                    else -> true
                }
            check(at.level == c.at.level && at.chebyshevDistance(c.at) <= 4 && side) { "$what: ${c.loc} moved the player to $at" }
        }
    }

    /** The player can walk, from where they stand, exactly onto [to]. */
    private fun PlaythroughBuilder.walksTo(real: CollisionFlagMap, to: CoordGrid, what: String) {
        server("walks on to $what") { player ->
            val at = player.coords
            check(at.level == to.level) { "landed on $at: $what is on level ${to.level}" }
            val route = RouteFinding(real).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
            check(route.success && !route.alternative) { "landed on $at: no way on foot to $what ($to)" }
        }
    }

    /** The player can't walk from where they stand onto [to] (a closed door or gate is between). */
    private fun PlaythroughBuilder.notWalksTo(real: CollisionFlagMap, to: CoordGrid, what: String) {
        server("no way on foot to $what") { player ->
            val at = player.coords
            val route = RouteFinding(real).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
            check(!route.success || route.alternative) { "landed on $at: walked to $what ($to) without its door" }
        }
    }

    private class Case(val loc: String, val op: String, val at: CoordGrid, val from: CoordGrid, val side: Side?)

    private class Portal(
        val loc: String,
        val at: CoordGrid,
        val land: CoordGrid,
        val walksTo: CoordGrid,
        val walksToWhat: String,
        val notTo: CoordGrid,
        val notToWhat: String,
    )

    private companion object {
        val SCRIPTS = DragonSlayerIIPlaythroughTest.SCRIPTS

        const val NOTHING = "Nothing interesting happens."
        const val BARRIER_REFUSAL = "You need to have completed Dragon Slayer II to pass the barrier."

        const val BARRIER = "ds2_guild_bridge_entrance"
        const val DUNGEON_BARRIER = "ds2_guild_dungeon_entrance"
        const val STATUE = "ds2_guild_statue_entrance"
        const val BASEMENT_LADDER = "ds2_guild_dungeon_ladder"

        /** The cache's placements: the guild's barrier (three tiles on the bridge), the basement's (two), the statue. */
        val BARRIER_AT = CoordGrid(2457, 2861, 0)
        val BARRIER_XS = 2456..2458
        val DUNGEON_BARRIER_AT = CoordGrid(1968, 8986, 1)
        val DUNGEON_BARRIER_ZS = 8986..8987
        val STATUE_AT = CoordGrid(2456, 2846, 0)
        val BASEMENT_LADDER_AT = CoordGrid(1937, 9009, 1)

        /** Alec Kincade's spawn, on the island north of the guild's barrier. */
        val ALEC = CoordGrid(2457, 2868, 0)
        val OUTSIDE_GUILD = CoordGrid(2457, 2862, 0)
        val INSIDE_GUILD = CoordGrid(2457, 2860, 0)
        /** Ponts the Bridgemaster's side (east) and the basement's (west). */
        val PONTS_SIDE = CoordGrid(1969, 8986, 1)
        val BASEMENT_SIDE = CoordGrid(1967, 8986, 1)
        /** The statue's landing beside the basement's ladder, and the ladder's beside the statue. */
        val STATUE_DOWN = CoordGrid(1937, 9010, 1)
        val LADDER_OUT = CoordGrid(2457, 2849, 0)
        /** The top floor, by the weapon seller's spawn. */
        val TOP_FLOOR = CoordGrid(2464, 2847, 2)

        /** The staircases (Ds2WholeQuestPlaythroughTest's tiles: the ground's up at 2455,2836, the first floor's at 2450,2847). */
        const val STAIRS_UP = "ds2_guild_stairs_up"
        const val STAIRS_DOWN = "ds2_guild_stairs_down"
        const val MID_STAIRS = "ds2_guild_mid_stairs"
        const val MID_STAIRS_TOP = "ds2_guild_mid_stairs_top"
        val STAIRS_UP_AT = CoordGrid(2455, 2836, 0)
        val MID_STAIRS_AT = CoordGrid(2450, 2847, 1)
        /** Each staircase's search radius from the guessed tile: the whole guild's width. */
        const val STAIRS_SEARCH = 20
        /** The guild's corners, its island and bridge in (the barrier at 2457,2861). */
        val GUILD_SW = CoordGrid(2432, 2824, 0)
        val GUILD_NE = CoordGrid(2480, 2872, 0)
        val STAIRS_ALL =
            listOf(
                STAIRS_UP to STAIRS_UP_AT,
                STAIRS_DOWN to STAIRS_UP_AT.translateLevel(1),
                MID_STAIRS to MID_STAIRS_AT,
                MID_STAIRS_TOP to MID_STAIRS_AT.translateLevel(1),
            )
        /** The first floor's spot (the whole quest's landing) and the tile before Jack's spawn (2451,2847,2). */
        val FLOOR_ONE = CoordGrid(2457, 2840, 1)
        val JACK_FRONT = CoordGrid(2451, 2846, 2)

        val PORTALS =
            listOf(
                Portal(
                    "ds2_guild_portal_champ", CoordGrid(2456, 2856, 2), CoordGrid(3191, 3364, 0),
                    // Outside Varrock's south gate (the guard's spawn, 3205,3379, is inside a guardhouse behind its door).
                    CoordGrid(3211, 3379, 0), "outside Varrock's south gate", CoordGrid(3191, 3360, 0), "the guildmaster inside",
                ),
                Portal(
                    "ds2_guild_portal_hero", CoordGrid(2455, 2853, 2), CoordGrid(2903, 3510, 0),
                    CoordGrid(2916, 3523, 0), "Burthorpe (a townswoman's spawn)", CoordGrid(2896, 3510, 0), "the guild's hall",
                ),
                Portal(
                    "ds2_guild_portal_legend", CoordGrid(2459, 2853, 2), CoordGrid(2728, 3351, 0),
                    CoordGrid(2728, 3370, 0), "the guild's doors across the yard", CoordGrid(2726, 3347, 0), "outside the yard's gate",
                ),
            )

        val CLOSED_CASES =
            listOf(
                Case(BARRIER, "Pass", BARRIER_AT, OUTSIDE_GUILD, Side.North),
                Case(DUNGEON_BARRIER, "Pass", DUNGEON_BARRIER_AT, PONTS_SIDE, Side.East),
                Case(STATUE, "Enter", STATUE_AT, LADDER_OUT, null),
            ) + PORTALS.map { Case(it.loc, "Enter", it.at, TOP_FLOOR, null) }

        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
        /** The worn inventory's cape slot (wearpos 1). */
        const val CAPE_SLOT = 1
    }
}
