package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.fairytale2.FairytaleII
import org.rsmod.content.quests.fairytale2.FairytaleII.Companion.FAIRYTALE_II
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.content.skills.construction.ClockmakersBench
import org.rsmod.content.skills.construction.Construction
import org.rsmod.content.skills.construction.PohFurniture
import org.rsmod.content.skills.construction.PohHouse
import org.rsmod.content.skills.farming.SpiritTrees
import org.rsmod.content.travel.fairyrings.FairyRingScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.dbrow.DbRowTypeList
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Max-house group 2, the superior garden (OSRS Wiki "Superior garden"): each item is built at its
 * hotspot and then used, through the packets the client sends (OpLoc, resume_pausebutton on the
 * room menu, the furniture build menu and chat menus):
 * 1. The Rimmington house portal's "Build mode".
 * 2. The garden's north door hotspot "Build" -> room menu "Superior garden" (75,000 coins, level
 *    65).
 * 3. The hotspot's "Build" -> the furniture menu entry (pools: Restoration, then "Upgrade" x4).
 * 4. Out through the exit portal, back in with the house portal's "Enter" (no build-mode toggle
 *    exists in House Options here, so leaving is the client path), then the item's own ops.
 *
 * The test world has no map locs: the POH room templates (basic wood, plane 0) and the Rimmington
 * portal's zone are copied in from the booted server's map first, as strict playthroughs do
 * (StrictWalk.loadZone). Walking inside the house is not under test: the player is put next to each
 * target before the click (as non-strict playthroughs approach).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohSuperiorGardenTest {
    /** The last furniture menu's per-entry "greyed" flags (cs2 entry arg 3: 0 buildable). */
    private var lastGreyed: List<Int> = emptyList()

    class Deps
    @Inject
    constructor(
        val resume: ResumePauseButtonHandler,
        val regions: RegionRegistry,
        val collision: CollisionFlagMap,
        val dbRows: DbRowTypeList,
        val varbits: VarBitTypeList,
        val interfaces: InterfaceTypeList,
    )

    /**
     * Ryan's find (b146 live: "I can't upgrade any of the items in the house, like in the
     * workshop"; Upgrade on poh_tools1 did nothing). Wiki "Tool store": stores 2-5 are upgrades of
     * the one before. Builds a workshop north of the garden, Tool store 1 from its hotspot, then
     * "Upgrade" (op 4) on the built store makes Tool store 2.
     */
    @Test
    fun GameTestState.`tool store 1 upgrades to tool store 2`() =
        garden(room = "workshop") {
            val centre = superior(3 to 3)
            val storeA =
                findNear(centre, "poh_workshop_3a", 6)
                    ?: error("no tool store hotspot a in the workshop ${messages()}")
            val storeB =
                findNear(centre, "poh_workshop_3b", 6)
                    ?: error("no tool store hotspot b in the workshop ${messages()}")
            give(TOOLS + listOf("plank_oak" to 2))
            // Tool stores are wall decoration: built from the hotspot's own tile, facing the wall.
            standAt(storeA.coords)
            openFurnitureMenu { op(5, storeA) }
            resumeFurniture(1)
            idle(4)
            val built =
                findIn(storeA.coords, "poh_tools1") ?: error("tool store 1 not built ${messages()}")
            give(TOOLS + listOf("plank_oak" to 2))
            val menu = openFurnitureMenu { op(4, built) }
            // Every higher tier is listed (Ryan 2026-12-07); only the next, Tool store 2, can be
            // built.
            check(menu.size == 4) { "upgrade menu: ${menu.size} entries, expected Tool stores 2-5" }
            check(lastGreyed == listOf(0, 1, 1, 1)) {
                "upgrade menu greyed flags $lastGreyed, expected only store 2 buildable"
            }
            resumeFurniture(1)
            idle(4)
            check(findIn(storeA.coords, "poh_tools1") != null) {
                "tool store 2 keeps shelf a ${messages()}"
            }
            check(findIn(storeB.coords, "poh_tools2") != null) {
                "tool store 2: no poh_tools2 at ${storeB.coords} ${messages()}"
            }
        }

    /** Round 2: the throne room's bench space builds a Carved teak bench (44, 4 teak planks). */
    @Test
    fun GameTestState.`a throne room bench builds`() =
        garden(room = "throne") {
            val spot =
                findNear(superior(3 to 3), "poh_throne_room_5", 8)
                    ?: error("no throne bench hotspot ${messages()}")
            give(TOOLS + listOf("plank_teak" to 4))
            standAt(spot.coords)
            openFurnitureMenu { op(5, spot) }
            resumeFurniture(1)
            idle(4)
            check(findNear(spot.coords, "poh_throneroom_bench_1", 2) != null) {
                "no carved teak bench ${messages()}"
            }
        }

    /** Round 2: the outdoor menagerie's habitat space lays a Grassland habitat on every tile. */
    @Test
    fun GameTestState.`an outdoor menagerie grassland habitat builds`() =
        garden(room = "menagerie_out") {
            val spot =
                findNear(superior(3 to 3), "poh_menagerie_habitat_ground_middle", 8)
                    ?: error("no habitat hotspot ${messages()}")
            give(TOOLS + listOf("poh_sapling_tree_1" to 1, "bucket_compost" to 2))
            standAt(spot.coords)
            openFurnitureMenu { op(5, spot) }
            resumeFurniture(1)
            idle(4)
            check(findNear(spot.coords, "poh_menagerie_habitat_ground_middle_1", 1) != null) {
                "no grassland ground ${messages()}"
            }
            check(findNear(superior(3 to 3), "poh_menagerie_habitat_feature_1", 8) != null) {
                "no grassland feature ${messages()}"
            }
        }

    /** Round 2: the menagerie's arena space builds a Simple arena (ring and mats). */
    @Test
    fun GameTestState.`a menagerie simple arena builds`() =
        garden(room = "menagerie") {
            val spot =
                findNear(superior(3 to 3), "poh_menagerie_combatring_hotspot", 8)
                    ?: error("no arena hotspot ${messages()}")
            give(TOOLS + listOf("plank_oak" to 2, "cloth" to 1, "rope" to 1))
            standAt(spot.coords)
            openFurnitureMenu { op(5, spot) }
            resumeFurniture(1)
            idle(4)
            check(findNear(superior(3 to 3), "poh_menagerie_combatring_1", 8) != null) {
                "no simple arena ring ${messages()}"
            }
            check(findNear(superior(3 to 3), "poh_menagerie_combatring_mat", 8) != null) {
                "no arena mat ${messages()}"
            }
        }

    /**
     * Wiki "Topiary bush": Clip (secateurs) offers the bush and the shapes of bosses the player has
     * killed; the shape is saved and survives the house being rebuilt.
     */
    @Test
    fun GameTestState.`a topiary bush clips into a killed boss's shape`() = garden {
        val spot =
            findNear(superior(3 to 3), "poh_superior_garden_hotspot_topiary", 8)
                ?: error("no topiary hotspot ${messages()}")
        // Wiki "Superior garden" Topiary footnote: a watering can with at least 1 dose.
        give(TOOLS + listOf("poh_sapling_hedge4" to 1, "secateurs" to 1, "watering_can_8" to 1))
        standAt(spot.coords)
        openFurnitureMenu { op(5, spot) }
        resumeFurniture(1)
        idle(4)
        val bush = findIn(spot.coords, "poh_topiary_null") ?: error("no topiary bush ${messages()}")
        scope.player.collectionLog.kills["zulrah"] = 1
        op(locOpIndex(bush, "Clip"), bush)
        idle(2)
        // Shapes offered: Bush, Zulrah (the only kill).
        menu(1)
        idle(2)
        check(findIn(spot.coords, "poh_topiary_zulrah") != null) {
            "bush not clipped into Zulrah ${messages()}"
        }
    }

    /**
     * Ryan's P1 (2026-12-07): the superior garden's seating, theme, fence and topiary spaces build.
     * Seating a: a Teak garden bench (Construction 66, 6 teak planks) on both its halves.
     */
    @Test
    fun GameTestState.`a superior garden teak bench builds on both halves`() = garden {
        val left =
            findNear(superior(3 to 3), "poh_superior_garden_hotspot_seating_a_left", 8)
                ?: error("no seating a left hotspot ${messages()}")
        give(TOOLS + listOf("plank_teak" to 6))
        standAt(left.coords)
        val menu = openFurnitureMenu { op(5, left) }
        check(menu.size == 4) { "bench menu: ${menu.size} entries, expected 4 benches" }
        resumeFurniture(1)
        idle(4)
        check(findIn(left.coords, "poh_garden_bench_teak_left") != null) {
            "no teak bench left ${messages()}"
        }
        check(findNear(left.coords, "poh_garden_bench_teak_right", 3) != null) {
            "no teak bench right ${messages()}"
        }
        check(scope.player.inv.count(obj("plank_teak")) == 0) { "teak planks not used" }
    }

    /**
     * Ryan's P0 (2026-12-07): the kitchen's cat basket space had no furniture data, so Build did
     * nothing at all. It now builds a Cat blanket (Construction 5).
     */
    @Test
    fun GameTestState.`the kitchen cat basket space builds a cat blanket`() =
        garden(room = "kitchen") {
            val hotspot =
                findNear(superior(3 to 3), "poh_kitchen_4", 8)
                    ?: error("no cat basket hotspot ${messages()}")
            give(TOOLS + listOf("cloth" to 1))
            standAt(hotspot.coords)
            openFurnitureMenu { op(5, hotspot) }
            resumeFurniture(1)
            idle(4)
            check(findIn(hotspot.coords, "poh_pet_1") != null) { "no cat blanket ${messages()}" }
        }

    /**
     * Ryan's P0 (2026-12-07, "can't build anything"; his rooms are turned): in a rotated room,
     * Build through the 458 menu resume builds the tool store, and Upgrade builds the next one.
     */
    @Test
    fun GameTestState.`a rotated workshop builds and upgrades its tool store`() =
        garden(room = "workshop", turns = 1) {
            val centre = superior(3 to 3)
            val storeA =
                findNear(centre, "poh_workshop_3a", 6)
                    ?: error("no tool store hotspot a in the rotated workshop ${messages()}")
            give(TOOLS + listOf("plank_oak" to 4))
            standAt(storeA.coords)
            openFurnitureMenu { op(5, storeA) }
            resumeFurniture(1)
            idle(4)
            val built =
                findIn(storeA.coords, "poh_tools1")
                    ?: error("rotated room: tool store 1 not built ${messages()}")
            check(built.angleId == storeA.angleId) {
                "tool store 1 angle ${built.angleId}, hotspot ${storeA.angleId}"
            }
            openFurnitureMenu { op(4, built) }
            resumeFurniture(1)
            idle(4)
            check(findNear(centre, "poh_tools2", 6) != null) {
                "rotated room: tool store 2 not built ${messages()}"
            }
        }

    /**
     * Ryan's P0 (2026-12-07 16:47, "clockmaking bench reach refused"): in a rotated workshop the
     * built clockmaker's bench answers Craft from a couple of tiles off (the route walks up to it)
     * instead of "I can't reach that!".
     */
    @Test
    fun GameTestState.`a rotated workshop's clockmaking bench is reachable`() =
        garden(room = "workshop", turns = 1) {
            val centre = superior(3 to 3)
            val space =
                findNear(centre, "poh_workshop_2", 6)
                    ?: error("no clockmaking space in the rotated workshop ${messages()}")
            give(TOOLS + listOf("plank_oak" to 4))
            standAt(space.coords)
            openFurnitureMenu { op(5, space) }
            resumeFurniture(1)
            idle(4)
            val bench =
                findIn(space.coords, "poh_clockmaking_1")
                    ?: findNear(space.coords, "poh_clockmaking_1", 3)
                    ?: error("rotated room: crafting table 1 not built ${messages()}")
            standAt(centre)
            op(1, bench)
            val seen = mutableListOf<String>()
            repeat(12) {
                idle(1)
                seen += scope.client.filterIsInstance<MessageGame>().map { it.message }
            }
            check(seen.none { "reach" in it }) { "bench at ${bench.coords} refused: $seen" }
            check(seen.any { "useful on this table" in it }) {
                "no Craft answer from the bench at ${bench.coords} (player ${scope.player.coords}): $seen"
            }
        }

    /**
     * Ryan's P2 (2026-12-06: RuneLite's teleport-menu / nexus-map plugins need the real interface):
     * a crystalline nexus's Teleport opens telenexus_teleport with the added teleports in the cache
     * slots, and the client's resume_pausebutton on a row (rows1) or an alternative's row (rows2)
     * teleports there.
     */
    @Test
    fun GameTestState.`the portal nexus lists its teleports in the real interface`() =
        garden(room = "nexus") {
            val centre = superior(3 to 3)
            val spot =
                findNear(centre, "poh_telenexus_1", 6)
                    ?: error("no nexus hotspot in the nexus room ${messages()}")
            give(TOOLS + listOf("poh_magic_crystal" to 2, "gold_leaf" to 2))
            standAt(spot.coords.translate(0, -2))
            openFurnitureMenu { op(5, spot) }
            resumeFurniture(3)
            idle(4)
            findNear(spot.coords, "poh_nexus_portal_3", 2)
                ?: error("crystalline nexus not built ${messages()}")
            // Varrock (bit 0) and Camelot (bit 3) added: the saved bitset (one bit per teleport
            // spell).
            scope.player.vars.backing[PlaythroughNames.varp("poh_nexus_destinations")] = 0b1001
            fun open() {
                // Re-entering the house rebuilds it: find the nexus again rather than reuse the old
                // loc.
                val here =
                    findNear(superior(3 to 3), "poh_nexus_portal_3", 6)
                        ?: error("nexus gone after re-entering ${messages()}")
                standAt(here.coords.translate(0, -2))
                op(1, here)
                idle(2)
                val p = scope.player
                check(p.ui.containsModal(nexusInterface())) {
                    "telenexus_teleport not open ${messages()}"
                }
                check(varbit("poh_nexus_tele_1_temp") == 1) { "slot 1 = Varrock (enum 1377 key 1)" }
                check(varbit("poh_nexus_tele_2_temp") == 4) { "slot 2 = Camelot (key 4)" }
                check(varbit("poh_nexus_tele_3_temp") == 0) { "slot 3 empty" }
                check(varbit("poh_nexus_id") == 3) { "crystalline nexus id" }
            }
            open()
            resumeComponent("telenexus_teleport:rows1", 1)
            idle(2)
            expectNear(CAMELOT_TELE, 2, "nexus Camelot")
            // Back home: the alternatives list (Grand Exchange is Varrock's, index 0).
            enterFromPortal(op = 1)
            open()
            resumeComponent("telenexus_teleport:rows2", 0)
            idle(2)
            expectNear(GRAND_EXCHANGE_TELE, 2, "nexus Grand Exchange")
        }

    /**
     * Ryan's find (2026-12-06): the nexus wouldn't take his noted bananas for Ape Atoll. With his
     * save's 36 teleports (all but Ape Atoll), Configuration -> Add -> Ape Atoll takes 2,000 each
     * of law, fire and water runes and 1,000 NOTED bananas.
     */
    @Test
    fun GameTestState.`the portal nexus takes noted bananas for ape atoll`() =
        garden(room = "nexus") {
            val centre = superior(3 to 3)
            val spot =
                findNear(centre, "poh_telenexus_1", 6)
                    ?: error("no nexus hotspot in the nexus room ${messages()}")
            give(TOOLS + listOf("poh_magic_crystal" to 2, "gold_leaf" to 2))
            standAt(spot.coords.translate(0, -2))
            openFurnitureMenu { op(5, spot) }
            resumeFurniture(3)
            idle(4)
            val nexus =
                findNear(spot.coords, "poh_nexus_portal_3", 2)
                    ?: error("crystalline nexus not built ${messages()}")
            val p = scope.player
            p.vars.backing[PlaythroughNames.varp("poh_nexus_destinations")] = RYAN_NEXUS_1
            p.vars.backing[PlaythroughNames.varp("poh_nexus_destinations_2")] = RYAN_NEXUS_2
            // Wiki "Portal nexus": the same quest as the spell (Recipe for Disaster, King Awowogei freed).
            val awowogei = deps.varbits.getValue(PlaythroughNames.varbit("hundred_ilm_quest"))
            VarPlayerIntMapSetter.set(p, awowogei, 50)
            give(
                listOf(
                    "lawrune" to 2000,
                    "firerune" to 2000,
                    "waterrune" to 2000,
                    "cert_banana" to 1000,
                )
            )
            standAt(nexus.coords.translate(0, -2))
            op(3, nexus)
            idle(2)
            chatChoice(1) // Add a teleport
            menu(0) // Ape Atoll: the only one not added
            idle(1)
            val bits = p.vars.backing.get(PlaythroughNames.varp("poh_nexus_destinations"))
            check(bits and (1 shl APE_ATOLL_BIT) != 0) {
                "Ape Atoll not added: bits $bits ${messages()}"
            }
            check(p.inv.count(obj("cert_banana")) == 0) {
                "noted bananas left: ${p.inv.count(obj("cert_banana"))}"
            }
            check(p.inv.count(obj("lawrune")) == 0) { "law runes left" }
        }

    /**
     * Wiki "Player-owned house": a chosen room shows as a ghost that "will be able to rotate ...
     * provided that the doorways line up". The workshop (doors north and south) fits the garden's
     * north doorway facing 0 or 2: one "Rotate clockwise" then "Build" saves facing 2.
     */
    @Test
    fun GameTestState.`a rotated room preview builds with that rotation`() =
        garden(room = "workshop", turns = 1) {
            val saved =
                savedRoom(4, 5) ?: error("no workshop saved north of the garden ${messages()}")
            check(saved.second == 2) {
                "saved rotation ${saved.second}, expected 2 after one clockwise turn"
            }
            check(scope.player.inv.count(obj("coins")) == 0) {
                "the workshop's coins were not taken"
            }
        }

    /** Cancel on the ghost: nothing saved, no coins taken, the doorway still empty. */
    @Test
    fun GameTestState.`a cancelled room preview saves nothing`() =
        garden(room = "workshop", cancel = true) {
            check(savedRoom(4, 5) == null) { "a room was saved north of the garden after Cancel" }
            val coins = roomRow("workshop")[4].toInt()
            check(scope.player.inv.count(obj("coins")) == coins) {
                "coins ${scope.player.inv.count(obj("coins"))}, expected $coins"
            }
            check(findNear(superior(3 to 3), "poh_workshop_3a", 6) == null) {
                "the ghost workshop is still shown"
            }
        }

    /** The saved (room id, rotation) at room grid ([x], [z]) from the poh_layout varps. */
    private fun House.savedRoom(x: Int, z: Int): Pair<Int, Int>? {
        for (n in 1..LAYOUT_VARPS) {
            val value = scope.player.vars.backing[PlaythroughNames.varp("poh_layout_$n")]
            for (half in 0..1) {
                val bits = (value ushr (half * ROOM_SLOT_BITS)) and ((1 shl ROOM_SLOT_BITS) - 1)
                if (bits == 0 || bits and 0xF != x || (bits shr 4) and 0xF != z) continue
                return ((bits shr 8) and 0x1F) to ((bits shr 13) and 3)
            }
        }
        return null
    }

    private fun House.varbit(name: String): Int =
        scope.player.vars[deps.varbits.getValue(PlaythroughNames.varbit(name))]

    private fun House.nexusInterface() =
        deps.interfaces.getValue(PlaythroughNames.component("telenexus_teleport:rows1") ushr 16)

    private fun House.resumeComponent(name: String, sub: Int) {
        val packed = PlaythroughNames.component(name)
        scope.client.queue(
            deps.resume,
            ResumePauseButton(CombinedId(packed ushr 16, packed and 0xFFFF), sub),
        )
        idle(1)
    }

    @Test
    fun GameTestState.`ornate pool is built by upgrading and restores everything`() = garden {
        buildPool()
        leaveAndEnter()
        drain()
        val pool = loc(superior(POOL), "poh_pool_regeneration")
        standAt(superior(POOL).translate(-1, 0))
        op(1, pool)
        idle(4)
        val p = scope.player
        check(p.vars[varps.sa_energy] == SPECIAL_FULL) { "spec ${p.vars[varps.sa_energy]}" }
        check(p.runEnergy == constants.run_max_energy) { "run ${p.runEnergy}" }
        check(p.stat(stats.prayer) == 99) { "prayer ${p.stat(stats.prayer)}" }
        check(p.stat(stats.attack) == 99) { "attack ${p.stat(stats.attack)}" }
        check(p.stat(stats.hitpoints) == 99) { "hitpoints ${p.stat(stats.hitpoints)}" }
    }

    @Test
    fun GameTestState.`spirit tree is built with farming 83 and travels`() = garden {
        treeGnomeVillageDone()
        val farming = scope.player.statMap.getFineXP(stats.farming)
        buildRing(TIER_TREE, listOf("plantpot_spirit_tree_sapling" to 1))
        // Wiki "Spirit tree (Construction)": Farming xp as well.
        val gained = scope.player.statMap.getFineXP(stats.farming) - farming
        check(gained > 0) { "no Farming xp for building the spirit tree" }
        leaveAndEnter()
        val tree = loc(superior(RING), "poh_spirit_tree")
        standAt(superior(RING).translate(0, -1))
        op(1, tree)
        idle(2)
        menu(GRAND_EXCHANGE)
        idle(3)
        expectNear(GE_TREE, 5, "spirit tree Travel to the Grand Exchange")
    }

    @Test
    fun GameTestState.`fairy ring is built and its zanaris op travels`() = garden {
        fairyRingPermission()
        buildRing(TIER_RING, listOf("bittercap_mushroom" to 10, "poh_fairy_enchantment" to 1))
        leaveAndEnter()
        wieldDramen()
        val ring = loc(superior(RING), "poh_fairy_ring")
        standAt(superior(RING).translate(0, -1))
        op(1, ring)
        idle(6)
        expectNear(ZANARIS, 3, "fairy ring Zanaris")
    }

    @Test
    fun GameTestState.`spirit tree and fairy ring has both the tree and the ring`() = garden {
        treeGnomeVillageDone()
        fairyRingPermission()
        buildRing(
            TIER_COMBO,
            listOf(
                "plantpot_spirit_tree_sapling" to 1,
                "bittercap_mushroom" to 10,
                "poh_fairy_enchantment" to 1,
            ),
        )
        leaveAndEnter()
        wieldDramen()
        standAt(superior(RING).translate(0, -1))
        op(1, loc(superior(RING), "poh_spirit_ring"))
        idle(2)
        menu(GRAND_EXCHANGE)
        idle(3)
        expectNear(GE_TREE, 5, "spirit ring Tree")
        // Back home (house portal Enter) for the ring half.
        enterFromPortal(op = 1)
        standAt(superior(RING).translate(0, -1))
        op(2, loc(superior(RING), "poh_spirit_ring"))
        idle(6)
        expectNear(ZANARIS, 3, "spirit ring Ring-Zanaris")
    }

    @Test
    fun GameTestState.`obelisk is built and activate lands at a wilderness obelisk`() = garden {
        buildRing(TIER_OBELISK, listOf("wild_cave_obelisk_crystal" to 4, "marble_block" to 4))
        leaveAndEnter()
        standAt(superior(RING).translate(0, -1))
        op(1, loc(superior(RING), "poh_wilderness_obelisk"))
        idle(2)
        chatChoice(1)
        idle(3)
        val at = scope.player.coords
        check(WILDERNESS_OBELISKS.any { it.chebyshevDistance(at) <= 2 }) {
            "Activate landed at $at ${messages()}"
        }
    }

    /* House driver */

    private class House(
        val scope: GameTestScope,
        val deps: Deps,
        val mapLocs: LocRegistry,
        val real: CollisionFlagMap,
    )

    private fun GameTestState.garden(
        room: String = "superior",
        turns: Int = 0,
        cancel: Boolean = false,
        body: House.() -> Unit,
    ) {
        val mapLocs = realMapLocs() ?: error("no booted map loc registry")
        val real = realCollision() ?: error("no booted map collision")
        runInjectedGameTest(
            Deps::class,
            StrictScripts.childModule(all = false),
            Construction::class,
            PohFurniture::class,
            SpiritTrees::class,
            FairyRingScript::class,
            ClockmakersBench::class,
        ) { deps ->
            val house = House(this, deps, mapLocs, real)
            house.setUp(room, turns, cancel)
            house.body()
        }
    }

    private fun House.setUp(room: String, turns: Int, cancel: Boolean) {
        // The room templates (basic wood: zones 232..239 x 880..888, plane 0) and the void zone.
        for (x in TEMPLATE_X) for (z in TEMPLATE_Z) loadZone(ZoneKey(x, z, 0))
        val portal = PohHouse.LOCATIONS.first().outside
        for (dx in -1..1) for (dz in -1..1) loadZone(ZoneKey.from(portal.translate(dx * 8, dz * 8)))
        val tree =
            mapLocs.findAll(ZoneKey.from(SUPERIOR_TEMPLATE_RING)).any {
                it.coords == SUPERIOR_TEMPLATE_RING
            }
        check(tree) {
            "the booted map has no superior garden template loc at $SUPERIOR_TEMPLATE_RING"
        }
        val p = scope.player
        with(scope) {
            for (stat in listOf(stats.construction, stats.farming, stats.magic)) {
                p.setBaseLevel(stat, 99)
                p.setCurrentLevel(stat, 99)
            }
        }
        enterFromPortal(op = 3)
        check(findIn(garden(EXIT_PORTAL), "poh_exit_portal") != null) {
            "no exit portal in the garden at ${garden(EXIT_PORTAL)} (template not loaded); at ${p.coords} ${messages()}"
        }
        // The garden's north door hotspot: "Build" -> "Superior garden" (or [room]).
        give(listOf("coins" to roomRow(room)[4].toInt()))
        val door =
            findIn(garden(NORTH_DOOR), "poh_hotspot_doorr_rimmington")
                ?: error("no north door hotspot at ${garden(NORTH_DOOR)}")
        standAt(garden(NORTH_DOOR))
        op(5, door)
        idle(2)
        menu(roomMenuIndex(room))
        idle(2)
        // The ghost room: Rotate clockwise [turns] times, then Build (or Cancel).
        repeat(turns) {
            menu(PREVIEW_CLOCKWISE)
            idle(2)
        }
        menu(if (cancel) PREVIEW_CANCEL else PREVIEW_BUILD)
        idle(3)
        if (room != "superior" || cancel) return
        check(findIn(superior(RING), "poh_superior_garden_hotspot_treering") != null) {
            "no superior garden north of the garden (treering hotspot at ${superior(RING)}) ${messages()}"
        }
    }

    /** Copies zone [zone]'s real collision and locs into the test world (StrictWalk.loadZone). */
    private fun House.loadZone(zone: ZoneKey) {
        val base = zone.toCoords()
        if (real.isZoneAllocated(base.x, base.z, base.level)) {
            deps.collision.allocateIfAbsent(base.x, base.z, base.level)
            for (dx in 0 until 8) {
                for (dz in 0 until 8) {
                    val flags = real[base.x + dx, base.z + dz, base.level] and OCCUPANCY.inv()
                    if (flags != 0) deps.collision.add(base.x + dx, base.z + dz, base.level, flags)
                }
            }
        }
        val present = scope.findLocs(base).map { it.coords to it.layer }.toHashSet()
        for (loc in mapLocs.findAll(zone)) {
            if (!present.add(loc.coords to loc.layer)) continue
            val type = scope.locTypes.types[loc.id] ?: continue
            scope.placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        }
    }

    /** Clicks the house portal's [op] (1 Enter, 3 Build mode) from beside it. */
    private fun House.enterFromPortal(op: Int) {
        val portal =
            findNear(PORTAL, "poh_rimmington_portal", 4)
                ?: error("no Rimmington house portal near $PORTAL")
        standAt(PORTAL_FRONT)
        op(op, portal)
        idle(3)
        check(RegionRegistry.inWorkingArea(scope.player.coords)) {
            "portal op$op: still at ${scope.player.coords} ${messages()}"
        }
    }

    /** Out through the exit portal and back in with Enter: building mode off. */
    private fun House.leaveAndEnter() {
        val exit =
            findIn(garden(EXIT_PORTAL), "poh_exit_portal") ?: error("no exit portal ${messages()}")
        // West of the 2x2 portal (the build-mode garden spaces sit south of it).
        standAt(garden(EXIT_PORTAL).translate(-1, 0))
        op(1, exit)
        idle(3)
        check(!RegionRegistry.inWorkingArea(scope.player.coords)) {
            "exit portal: still in the house ${messages()}"
        }
        enterFromPortal(op = 1)
    }

    /** Builds group 0 (the tree ring) option [tier] (menu entry tier - 1) with [materials]. */
    private fun House.buildRing(tier: Int, materials: List<Pair<String, Int>>) {
        // Wiki "Superior garden" Teleport footnote: the spirit tree, fairy ring and both need a
        // watering can with at least 1 dose (tiers 1-3; the obelisk doesn't).
        give(TOOLS + materials + if (tier in 1..3) listOf("watering_can_8" to 1) else emptyList())
        val hotspot =
            findIn(superior(RING), "poh_superior_garden_hotspot_treering")
                ?: error("no treering hotspot")
        standAt(superior(RING).translate(0, -1))
        val menu = openFurnitureMenu { op(5, hotspot) }
        check(menu.size == RING_LOCS.size) {
            "tree ring menu: ${menu.size} entries, expected ${RING_LOCS.size}"
        }
        // Slot 0 has no row in the rev 243 menu: the client can't send it, and the server drops it.
        resumeFurniture(0)
        val menuInterface = PlaythroughNames.component("poh_furniture_creation:contents") ushr 16
        check(scope.player.ui.modals.backing.containsValue(menuInterface)) {
            "sub 0 closed the furniture menu ${messages()}"
        }
        resumeFurniture(tier)
        idle(4)
        check(findIn(superior(RING), RING_LOCS[tier - 1]) != null) {
            "tier $tier: ${RING_LOCS[tier - 1]} not built at ${superior(RING)} ${messages()}"
        }
    }

    /** Restoration from the hotspot, then "Upgrade" on each pool up to the ornate pool. */
    private fun House.buildPool() {
        give(TOOLS + POOL_MATERIALS[0])
        val hotspot =
            findIn(superior(POOL), "poh_superior_garden_hotspot_pool") ?: error("no pool hotspot")
        standAt(superior(POOL).translate(-1, 0))
        openFurnitureMenu { op(5, hotspot) }
        resumeFurniture(1)
        idle(4)
        for (tier in 1 until POOL_LOCS.size) {
            val built =
                findIn(superior(POOL), POOL_LOCS[tier - 1])
                    ?: error("${POOL_LOCS[tier - 1]} not built ${messages()}")
            give(TOOLS + POOL_MATERIALS[tier])
            standAt(superior(POOL).translate(-1, 0))
            openFurnitureMenu { op(4, built) }
            resumeFurniture(1)
            idle(4)
        }
        check(findIn(superior(POOL), POOL_LOCS.last()) != null) { "no ornate pool ${messages()}" }
    }

    private fun House.drain() {
        val p = scope.player
        with(scope) {
            for (stat in listOf(stats.prayer, stats.attack, stats.hitpoints)) p.setBaseLevel(
                stat,
                99,
            )
            p.setCurrentLevel(stats.prayer, 1)
            p.setCurrentLevel(stats.attack, 10)
            p.setCurrentLevel(stats.hitpoints, 20)
            p.setVarp(varps.sa_energy, 0)
        }
        p.runEnergy = 0
    }

    /** Tree Gnome Village complete: spirit trees only take you after it (OSRS Wiki). */
    private fun House.treeGnomeVillageDone() {
        scope.player.setQuestState(TREE_GNOME_VILLAGE, TREE_GNOME_VILLAGE.complete)
    }

    /**
     * Fairytale II as far as the Fairy Godfather's permission (Wiki: the fairy rings need partial
     * completion): its stage and `fairyring_permission`, as the quest's grant sets them.
     */
    private fun House.fairyRingPermission() {
        scope.player.setQuestState(FAIRYTALE_II, FairytaleII.PERMISSION)
        val permission = deps.varbits.getValue(PlaythroughNames.varbit("fairyring_permission"))
        VarPlayerIntMapSetter.set(scope.player, permission, 1)
    }

    private fun House.wieldDramen() {
        scope.player.worn[WEAPON_SLOT] = InvObj(obj("dramen_staff"), 1)
    }

    /* Coordinates: rooms by their layout zone (garden 4,4; the superior garden north of it). */

    private fun House.roomSw(x: Int, z: Int): CoordGrid {
        val region =
            deps.regions[scope.player.coords]
                ?: error("not in a house region: ${scope.player.coords}")
        val sw = region.southWest
        return sw.translate(x * 8, z * 8, GROUND_PLANE - sw.level)
    }

    private fun House.garden(local: Pair<Int, Int>): CoordGrid =
        roomSw(4, 4).translate(local.first, local.second)

    private fun House.superior(local: Pair<Int, Int>): CoordGrid =
        roomSw(4, 5).translate(local.first, local.second)

    /* Finding locs */

    private fun House.findIn(at: CoordGrid, name: String): BoundLocInfo? {
        val id = locId(name)
        val loc = scope.findLocs(at).firstOrNull { it.id == id && it.coords == at } ?: return null
        return BoundLocInfo(loc, scope.locTypes[loc])
    }

    /** [loc]'s 1-based op index for [label] (cache op text). */
    private fun House.locOpIndex(loc: BoundLocInfo, label: String): Int {
        val type = scope.locTypes[LocInfo(loc.layer, loc.coords, loc.entity)]
        val op = type.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        check(op in 1..5) { "${type.internalName} has no '$label' op: ${type.op.toList()}" }
        return op
    }

    private fun House.findNear(at: CoordGrid, name: String, radius: Int): BoundLocInfo? {
        val id = locId(name)
        for (dx in -1..1) {
            for (dz in -1..1) {
                val loc =
                    scope.findLocs(at.translate(dx * 8, dz * 8)).firstOrNull {
                        it.id == id && it.coords.chebyshevDistance(at) <= radius
                    } ?: continue
                return BoundLocInfo(loc, scope.locTypes[loc])
            }
        }
        return null
    }

    private fun House.loc(at: CoordGrid, name: String): BoundLocInfo =
        findIn(at, name)
            ?: error("no $name at $at (built and kept outside build mode?) ${messages()}")

    private fun House.locId(name: String): Int =
        scope.locTypes.types.values.firstOrNull { it.internalName == name }?.id
            ?: error("no loc type $name")

    private fun House.obj(name: String) =
        scope.objTypes.types.values.firstOrNull { it.internalName == name }
            ?: error("no obj type $name")

    /* Client actions */

    private fun House.standAt(at: CoordGrid) {
        with(scope) { player.teleport(at) }
        idle(1)
    }

    private fun House.idle(ticks: Int) = scope.advance(ticks)

    private fun House.give(items: List<Pair<String, Int>>) {
        val p = scope.player
        with(scope) { p.clearInv() }
        var slot = 0
        for ((name, count) in items) {
            val type = obj(name)
            if (type.isStackable || count == 1) {
                p.inv[slot++] = InvObj(type, count)
            } else {
                repeat(count) { p.inv[slot++] = InvObj(type, 1) }
            }
        }
    }

    private fun House.resume(button: ComponentType, sub: Int) =
        scope.client.queue(
            deps.resume,
            ResumePauseButton(CombinedId(button.interfaceId, button.component), sub),
        )

    /** A `menu()` list pick (menu:lj_layer1, sub = 0-based index). */
    private fun House.menu(index: Int) {
        resume(components.menu_list, index)
        idle(1)
    }

    /** A chat menu pick (chatmenu:options, sub = 1-based option). */
    private fun House.chatChoice(option: Int) {
        resume(components.chatmenu_pbutton, option)
        idle(1)
    }

    /**
     * Runs [open] (the hotspot's "Build" / the furniture's "Upgrade") and checks the build menu
     * against the rev 243 client scripts. Returns the entries as (slot, dbrow) pairs.
     * - cs2 1404 per entry: (slot 1..n, furniture dbrow, level, unavailable, "name|materials").
     *   Enum 1461 has rows for slots 1..31 only; the client draws the dbrow's model_obj and name.
     * - cs2 1406 (n, 0) after the last 1404: shows and lays out the rows and creates the
     *   poh_furniture_creation:contents children that "Build" (cs2 1405) resumes on.
     */
    private fun House.openFurnitureMenu(open: () -> Unit): List<Pair<Int, Int>> {
        scope.client.clearOutgoing()
        open()
        // advance() clears the capture each tick: collect what every tick sent.
        val sent = scope.client.filterIsInstance<RunClientScript>().toMutableList()
        repeat(2) {
            idle(1)
            sent += scope.client.filterIsInstance<RunClientScript>()
        }
        val entries = sent.filter { it.id == FURNITURE_ENTRY_SCRIPT }
        check(entries.isNotEmpty()) {
            "no furniture menu entries (cs2 $FURNITURE_ENTRY_SCRIPT) ${messages()}"
        }
        val slots = entries.map { it.values[0] as Int }
        check(slots == (1..entries.size).toList()) {
            "entry slots $slots, expected 1..${entries.size}"
        }
        for (entry in entries) {
            check(entry.values.size == 5) {
                "cs2 $FURNITURE_ENTRY_SCRIPT takes 5 args: ${entry.values}"
            }
            val row =
                deps.dbRows[entry.values[1] as Int]
                    ?: error("entry ${entry.values}: arg 1 is not a dbrow")
            val rowObj = row.data[0].orEmpty().filterIsInstance<Int>().firstOrNull()
            val rowName = row.data[1].orEmpty().filterIsInstance<String>().firstOrNull()
            check(rowObj != null && rowName != null) {
                "entry ${entry.values}: dbrow ${entry.values[1]} is no furniture row"
            }
            val text = entry.values[4] as String
            check(text.substringBefore('|') == rowName && '|' in text) {
                "entry text '$text' vs row name '$rowName'"
            }
        }
        val tables = entries.map { deps.dbRows.getValue(it.values[1] as Int).table }.toSet()
        check(tables.size == 1) { "entry rows from several tables $tables" }
        val layout =
            sent.lastOrNull { it.id == FURNITURE_LAYOUT_SCRIPT }
                ?: error("cs2 $FURNITURE_LAYOUT_SCRIPT not sent")
        check(layout.values == listOf<Any>(entries.size, 0)) {
            "cs2 $FURNITURE_LAYOUT_SCRIPT args ${layout.values}"
        }
        check(sent.indexOf(layout) > sent.indexOf(entries.last())) {
            "cs2 $FURNITURE_LAYOUT_SCRIPT before the entries"
        }
        lastGreyed = entries.map { it.values[3] as Int }
        return entries.map { (it.values[0] as Int) to (it.values[1] as Int) }
    }

    /**
     * "Build" on the menu row in [slot] (1-based): cs2 1405 runs
     * cc_find(poh_furniture_creation:contents, slot) + cc_resume_pausebutton, so the client sends
     * resume_pausebutton(contents, sub = slot).
     */
    private fun House.resumeFurniture(slot: Int) {
        val packed = PlaythroughNames.component("poh_furniture_creation:contents")
        scope.client.queue(
            deps.resume,
            ResumePauseButton(CombinedId(packed ushr 16, packed and 0xFFFF), slot),
        )
        idle(1)
    }

    private fun House.messages(): String =
        "messages=" + scope.client.filterIsInstance<MessageGame>().map { it.message }.takeLast(6)

    private fun House.expectNear(target: CoordGrid, radius: Int, what: String) {
        val at = scope.player.coords
        check(at.level == target.level && at.chebyshevDistance(target) <= radius) {
            "$what: landed at $at, not near $target ${messages()}"
        }
    }

    /** The client's OpLoc packet for op [n] on [loc]. */
    private fun House.op(n: Int, loc: BoundLocInfo) {
        with(scope) {
            when (n) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                else -> player.opLoc5(loc)
            }
        }
    }

    /**
     * The room's poh_rooms.tsv row: room, key, name, level, cost, template x, template z, doors.
     */
    private fun roomRow(room: String): List<String> {
        val text =
            PohHouse::class.java.getResourceAsStream("poh_rooms.tsv")?.bufferedReader()?.readText()
                ?: error("no poh_rooms.tsv")
        return text.lines().map { it.split('\t') }.first { it[0] == "room" && it[1] == room }
    }

    private fun House.roomMenuIndex(room: String): Int {
        // Construction's room menu: every ground-floor room in poh_rooms.tsv order.
        val text =
            PohHouse::class.java.getResourceAsStream("poh_rooms.tsv")?.bufferedReader()?.readText()
                ?: error("no poh_rooms.tsv")
        val rooms =
            text
                .lines()
                .map { it.split('\t') }
                .filter { it[0] == "room" }
                .map { it[1] }
                .filter { it !in DUNGEON_ROOMS }
        return rooms.indexOf(room).also { check(it >= 0) { "no $room room row" } }
    }

    private companion object {
        /** The room ghost's menu: Rotate clockwise, Rotate anticlockwise, Build, Cancel. */
        const val PREVIEW_CLOCKWISE = 0
        const val PREVIEW_BUILD = 2
        const val PREVIEW_CANCEL = 3
        /** Construction's saved layout: 2 rooms of 15 bits per poh_layout_N varp. */
        const val LAYOUT_VARPS = 19
        const val ROOM_SLOT_BITS = 15
        const val FURNITURE_ENTRY_SCRIPT = 1404
        const val FURNITURE_LAYOUT_SCRIPT = 1406
        val TEMPLATE_X = 231..241
        val TEMPLATE_Z = 879..889

        /** The superior garden template's teleport space (zone 237,880; tile 3,3). */
        /**
         * SpellObjs: Camelot Teleport (0_43_54_5_22) and Wiki "Varrock Teleport" Grand Exchange.
         */
        val CAMELOT_TELE = CoordGrid(0, 43, 54, 5, 22)
        val GRAND_EXCHANGE_TELE = CoordGrid(3165, 3479, 0)
        /**
         * Ryan's save (2026-12-06): poh_nexus_destinations / _2, every legacy bit but 15 (Ape
         * Atoll).
         */
        const val RYAN_NEXUS_1 = 2147450879
        const val RYAN_NEXUS_2 = 63
        const val APE_ATOLL_BIT = 15
        val SUPERIOR_TEMPLATE_RING = CoordGrid(1899, 7043, 0)
        val OCCUPANCY = CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
        /** The house ground floor's plane. */
        const val GROUND_PLANE = 1
        val PORTAL = CoordGrid(2951, 3222, 0)
        /** East of the 2x5 Rimmington portal (x 2951..2952, z 3222..3226). */
        val PORTAL_FRONT = CoordGrid(2953, 3224, 0)
        /** Room-local tiles (rotation 0, from the Rimmington template scan). */
        val EXIT_PORTAL = 3 to 3
        val NORTH_DOOR = 3 to 7
        val RING = 3 to 3
        val POOL = 6 to 0
        const val TIER_TREE = 1
        const val TIER_RING = 2
        const val TIER_COMBO = 3
        const val TIER_OBELISK = 4
        val RING_LOCS =
            listOf("poh_spirit_tree", "poh_fairy_ring", "poh_spirit_ring", "poh_wilderness_obelisk")
        val POOL_LOCS =
            listOf(
                "poh_pool_restoration",
                "poh_pool_revitalisation",
                "poh_pool_rejuvenation",
                "poh_pool_recovery",
                "poh_pool_regeneration",
            )
        /**
         * poh_rooms.tsv superior group 2 (Wiki "Superior garden" pools, each upgrading the last).
         */
        val POOL_MATERIALS =
            listOf(
                listOf(
                    "limestonebrick" to 5,
                    "bucket_water" to 5,
                    "soulrune" to 1000,
                    "bodyrune" to 1000,
                ),
                listOf("4dosestamina" to 10),
                listOf("4doseprayerrestore" to 10),
                listOf("4dose2restore" to 10, "marble_block" to 2),
                listOf("antivenom4" to 10, "gold_leaf" to 5, "bloodrune" to 1000),
            )
        val TOOLS = listOf("hammer" to 1, "poh_saw" to 1)
        val DUNGEON_ROOMS = setOf("oubliette", "corridor", "junction", "dstairs", "treasure")
        /**
         * SpiritTreeData.network order: Tree Gnome Village, Gnome Stronghold, Khazard, GE, Feldip.
         */
        const val GRAND_EXCHANGE = 3
        val GE_TREE = CoordGrid(3184, 3509, 0)
        /** Fairy ring BKS (the Zanaris hub). */
        val ZANARIS = CoordGrid(2412, 4434, 0)
        const val SPECIAL_FULL = 1000
        const val WEAPON_SLOT = 3
        val WILDERNESS_OBELISKS =
            listOf(
                CoordGrid(3156, 3620, 0),
                CoordGrid(3227, 3667, 0),
                CoordGrid(3035, 3732, 0),
                CoordGrid(3106, 3794, 0),
                CoordGrid(2980, 3866, 0),
                CoordGrid(3307, 3916, 0),
            )
    }
}
