package org.rsmod.content.skills.construction

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.interact.HeldSubOps
import org.rsmod.api.player.interact.WornSubOps
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.ui.FurnitureMenuEntry
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.region.RegionRepository
import org.rsmod.api.repo.region.RegionTemplate
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.spells.SpellQuestGates
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questDisplayStatus
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questPointsMax
import org.rsmod.content.skills.construction.ConstructionData.EDGE_EAST
import org.rsmod.content.skills.construction.ConstructionData.EDGE_NORTH
import org.rsmod.content.skills.construction.ConstructionData.EDGE_SOUTH
import org.rsmod.content.skills.construction.ConstructionData.EDGE_WEST
import org.rsmod.content.skills.construction.ConstructionData.Option
import org.rsmod.content.skills.construction.ConstructionData.Room
import org.rsmod.content.travel.minigames.MinigameTeleportScript
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.region.Region
import org.rsmod.game.type.dbrow.DbRowTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Construction PR2: a player-owned house of rooms on a grid (PR1 had a fixed garden + parlour).
 * - The layout is saved per player: up to 38 room slots (x, z, room type, rotation), two per
 *   `poh_layout_N` varp, plus one furniture varp per slot. A house that has never been saved is a
 *   garden with a parlour to its east; the PR1 parlour varp is moved into that parlour once.
 * - Entering builds a dynamic region from the cache's Rimmington-style room templates, each room
 *   zone turned by its rotation. Hotspots are found from the locs actually placed in each room's
 *   zone, so no tile rotation maths is needed. Doors on walls shared by two rooms that both have a
 *   door there are removed so the rooms connect (build mode keeps them: they don't block walking
 *   and are where rooms are built and removed).
 * - Build mode: "Build" on a door hotspot whose far side is empty offers the rooms (Wiki/cache
 *   level and coins, the Wiki's room count and yard size limits), then (Wiki "Player-owned house":
 *   "the player will see a ghost version of the new room and will be able to rotate the room to any
 *   desired rotation provided that the doorways line up") the room is shown unsaved in build mode
 *   with Rotate clockwise / Rotate anticlockwise / Build / Cancel, turning only through the facings
 *   that keep a door back through that doorway (a room built from stairs, out of sight on another
 *   floor, keeps the facing text menu); on a doorway to an existing room it offers to remove that
 *   room (never the first garden, which holds the exit portal). The house is rebuilt and the player
 *   put back at the same spot.
 * - Furniture: "Build" on any hotspot offers that hotspot group's options (cache levels and
 *   materials, Wiki xp; hammer and saw), "Remove" (build mode) puts the hotspots back.
 *
 * Teleport to House (P2a, Wiki "Teleport to House" / "Teleport to house (tablet)"): the standard
 * spell (40 Magic, law + air + earth, 30 xp from the cache) and the tablet's Break / Inside put the
 * player inside the house at its exit portal; the tablet's Outside lands by the Rimmington portal.
 * No house-teleport setting yet (always inside); "Group" isn't bound (no group teleports).
 *
 * Floors (P2a): every room slot also saves its floor (poh_room_floor_N, 2 bits a slot): ground,
 * upstairs or basement. The ground floor is region level 1, upstairs level 2 and the basement
 * (dungeon rooms only) level 0, as in OSRS. Upstairs rooms need a room under them and can't be
 * gardens. Stairs: Climb-up / Climb-down (spiral stairs: Climb asks) go to the room straight above
 * or below; in building mode an empty spot offers to build a room there. A room above or below
 * built stairs without its own shows the stairs' other end (the "stairs top" going down).
 *
 * Region lifetime: [RegionRepository.add] first reclaims every region with no players in it, so a
 * house left empty (including the old copy after a rebuild) is freed at the next house entry.
 */
class Construction
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val regionRepo: RegionRepository,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val protectedAccess: ProtectedAccessLauncher,
    private val dbRows: DbRowTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    /** A placed room: slot index, grid position, room and rotation. */
    private class Placed(
        val slot: Int,
        val x: Int,
        val z: Int,
        val room: Room,
        val rotation: Int,
        val floor: Int = GROUND,
    )

    /** A furniture hotspot tile in the live house: which slot / group it belongs to. */
    private class Tile(val slot: Int, val group: Int, val suffix: String, val hotspot: LocType)

    private class House(
        val region: Region,
        val buildMode: Boolean,
        val rooms: List<Placed>,
        /** Hotspot tiles by (coords, layer), recorded before furniture replaces them. */
        val tiles: Map<Pair<CoordGrid, Int>, Tile>,
    )

    /** The house each player is currently in, by player uid. */
    private val houses = HashMap<Int, House>()

    /** (room key, hotspot loc id) -> spot. */
    private val spotsByLoc by lazy {
        ConstructionData.spots.associateBy { it.room to loc(it.hotspot).id }
    }

    private val doorIds by lazy {
        setOf(locTypes[ConstructionLocs.door_dungeon].id) +
            EstateAgentLocs.doors.map { locTypes[it].id }
    }

    override fun ScriptContext.startup() {
        // Every town's house portal; only the house's own town lets you in (the estate agent moves
        // it).
        for (town in PohHouse.LOCATIONS) {
            val portal = town.portal()
            onLocOp(portal, "enter") { townPortal(town, buildMode = defaultBuildMode()) }
            onLocOp(portal, "home") { townPortal(town, buildMode = defaultBuildMode()) }
            onLocOp(portal, "build mode") { townPortal(town, buildMode = true) }
        }
        onLocOp(ConstructionLocs.exit_portal, "enter") { leaveHouse() }
        // Wiki "Quest list (Construction)": shows the house owner's progress through every quest,
        // in the cache's questdisplay interface (clientscript 5997: title, qp/max as a coord, and
        // one status character per quest id).
        onLocOp(ConstructionLocs.quest_list, "read") {
            ifOpenMainModal(ConstructionInterfaces.questdisplay)
            runClientScript(
                QUEST_DISPLAY_SCRIPT,
                "${player.displayName}'s Quest List", // Authored title.
                CoordGrid(player.questPoints, player.questPointsMax, 0).packed,
                player.questDisplayStatus(),
            )
        }
        for (door in EstateAgentLocs.doors) onLocOp(door, "build") { doorway(it) }
        onLocOp(ConstructionLocs.door_dungeon, "build") { doorway(it) }

        for (hotspot in ConstructionData.spots.map { it.hotspot }.distinct()) {
            onLocOp(loc(hotspot), "build") { buildFurniture(it) }
        }
        val builtNames = ConstructionData.options.flatMap { it.locs.values }
        for (name in (builtNames + ChapelWindows.variants(builtNames)).distinct()) {
            onLocOp(loc(name), "remove") { removeFurniture(it) }
        }
        // Wiki "Superior garden": each pool is an upgrade of the one before ("Upgrade" on the
        // built pool); the ornate pool is the last and has no Upgrade op.
        for ((room, group) in UPGRADE_GROUPS) {
            val tiers = ConstructionData.optionsByGroup[room to group].orEmpty()
            for (option in tiers.dropLast(1)) {
                for (name in option.locs.values.distinct()) onLocOp(loc(name), "upgrade") {
                    upgradeFurniture(it)
                }
            }
        }
        // Every other built furniture whose cache loc has an "Upgrade" op (tool stores 1-4,
        // workbenches, clockmaking benches, cape racks, ...): Upgrade builds the group's next tier
        // in
        // place (Wiki "Tool store": stores 2-5 are upgrades of the one before). The last tier has
        // no next option and says so.
        // Not here: the trophy mounts (hall) and achievement-gallery altars, whose groups aren't a
        // tier-by-tier chain (BACKLOG).
        // Wiki "Topiary bush": Clip (secateurs or magic secateurs) sculpts it into a boss the
        // player
        // has killed. Every shape keeps the Clip op.
        for (type in TopiaryLocs.byShape.values) onLocOp(type, "clip") { clipTopiary(it) }
        // Throne room trapdoors open onto the room below; the formal garden's dungeon entrance
        // leads down too (Wiki "Trapdoor", "Dungeon entrance").
        for ((closed, open) in PohPassageLocs.trapdoors) {
            onLocOp(closed, "open") { locRepo.change(it, open, PERMANENT) }
            onLocOp(open, "close") { locRepo.change(it, closed, PERMANENT) }
            onLocOp(open, "go-down") { climb(it, up = false) }
        }
        onLocOp(PohPassageLocs.dungeon_entrance, "enter") { climb(it, up = false) }
        for (bench in PohPassageLocs.benches) {
            onLocOp(bench, "sit-on") { anim(ConstructionSeqs.sit_throne) }
        }
        // The games room prize chest holds prizes for guests' games; guests can't visit here.
        for (chest in PohPassageLocs.prize_chests) {
            onLocOp(chest, "open") { mes("The chest is empty.") } // Authored (not Wiki).
        }
        // Dungeon and cage doors: the owner opens and closes them (Pick-lock and Force are for
        // guests, who can't visit here).
        for ((closed, open) in PohDoorLocs.pairs) {
            onLocOp(closed, "open") { locRepo.change(it, open, PERMANENT) }
            onLocOp(open, "close") { locRepo.change(it, closed, PERMANENT) }
            onLocOp(closed, "pick-lock") {
                mes("It's your own door; you can just open it.")
            } // Authored.
            onLocOp(closed, "force") {
                mes("It's your own door; you can just open it.")
            } // Authored.
        }
        val upgradeable =
            ConstructionData.options
                .filter { it.room !in NON_CHAIN_UPGRADE_ROOMS }
                .flatMap { it.locs.values }
                .distinct()
        for (name in upgradeable) {
            val type = loc(name)
            if (locTypes[type].op.any { it.equals("upgrade", ignoreCase = true) }) {
                onLocOp(type, "upgrade") { upgradeFurniture(it) }
            }
        }
        for (focus in PohFurnitureLocs.focus.values) {
            onLocOp(focus, "direct-portal") { directPortal(it) }
        }
        onIfOverlayButton(ConstructionComponents.house_teleport) {
            // Op1 "Cast" lands inside; op2 "Outside" by the house portal (Ryan 12-06, as in OSRS).
            val outside =
                when (op) {
                    IfButtonOp.Op1 -> false
                    IfButtonOp.Op2 -> true
                    else -> return@onIfOverlayButton
                }
            // Cast honours House Options' Teleport Inside (Wiki "Settings#House options").
            val lands = outside || player.vars[ConstructionVarps.teleport_outside] == 1
            protectedAccess.launch(player) { castHouseTeleport(lands) }
        }
        // House Options (Wiki "Settings#House options") opens in the side modal, so the client
        // sends
        // modal-button packets for it (overlay bindings logged UNHANDLED live, b146). Building Mode
        // works only inside the house: it rebuilds the house in (or out of) building mode with the
        // player on the same tile.
        onIfModalButton(ConstructionComponents.options_tele_on) { player.setTeleportInside(true) }
        onIfModalButton(ConstructionComponents.options_tele_off) { player.setTeleportInside(false) }
        onIfModalButton(ConstructionComponents.options_build_mode_on) { setBuildMode(true) }
        onIfModalButton(ConstructionComponents.options_build_mode_off) { setBuildMode(false) }
        onIfModalButton(ConstructionComponents.options_default_build_on) {
            player.setDefaultBuildMode(true)
        }
        onIfModalButton(ConstructionComponents.options_default_build_off) {
            player.setDefaultBuildMode(false)
        }
        // In the house, not only holding one: after a teleport out, Leave House took a player to their portal
        // from anywhere, and Call Servant brought the servant out (rsmod-backlog#1609).
        onIfModalButton(ConstructionComponents.options_leave_house) {
            if (inOwnHouse(player)) leaveHouse() else mes(NOT_IN_HOUSE)
        }
        // Guests can't enter houses here (no house visiting), so there is nobody to expel.
        onIfModalButton(ConstructionComponents.options_expel_guests) {
            mes("There are no guests in your house.")
        } // Authored (not Wiki).
        onIfModalButton(ConstructionComponents.options_call_servant) {
            if (inOwnHouse(player)) PohHouseApi.callServant(this) else mes(NOT_IN_HOUSE)
        }
        // Not built yet: the house viewer and door rendering (doors render as "no doors" today).
        onIfModalButton(ConstructionComponents.options_viewer) {
            mes("The house viewer isn't available yet.")
        } // Authored (not Wiki).
        for (doors in ConstructionComponents.options_doors) {
            onIfModalButton(doors) {
                mes("Door options aren't available yet; doorways have no doors.")
            } // Authored (not Wiki).
        }
        // Wiki "Construction cape": unlimited teleports. "Tele to POH" (inventory op4, worn op4)
        // lands inside the house; "Teleport" (op3) lists Home and the house portal towns, and its
        // right-click sub-menu (inventory isubop3, worn sub-ops in the same order) goes straight
        // there. Ryan 2026-12-06: the worn op did nothing.
        for (cape in ConstructionObjs.construction_capes) {
            onOpHeld4(cape) { capeTeleport(CAPE_HOME_INSIDE) }
            onOpWorn4(cape) { capeTeleport(CAPE_HOME_INSIDE) }
            onOpHeld3(cape) { capeTeleportMenu() }
            onOpWorn3(cape) { capeTeleportMenu() }
            HeldSubOps.register(cape) { _, label ->
                val index = CAPE_DESTINATIONS.indexOfFirst { it.equals(label, ignoreCase = true) }
                if (index < 0) return@register false
                capeTeleport(index)
                true
            }
            WornSubOps.register(cape) { _, op, subop ->
                if (op != CAPE_TELEPORT_OP || subop !in CAPE_DESTINATIONS.indices)
                    return@register false
                capeTeleport(subop)
                true
            }
        }
        val tab = ConstructionObjs.house_tab
        onOpHeldLabel(objTypes, tab, "Break") { breakTab(outside = false) }
        onOpHeldLabel(objTypes, tab, "Inside") { breakTab(outside = false) }
        onOpHeldLabel(objTypes, tab, "Outside") { breakTab(outside = true) }
        // For the servants (PohServants): beds in bedrooms, whether the player is home.
        PohHouseApi.bedroomsWithBeds = { player ->
            layout(player).count {
                it.room.key == "bedroom" && tier(player, it.slot, "bedroom", BED_GROUP) > 0
            }
        }
        // In the house's region, not only holding one: [houses] is cleared by the portal, Leave, login and
        // logout, so a teleport cast inside left the entry behind.
        PohHouseApi.inHouse = { player -> inOwnHouse(player) }
        // Wiki "Minigame Teleport": not from player-owned houses.
        MinigameTeleportScript.inHouse = { player -> inOwnHouse(player) }
        PohHouseApi.inBuildMode = { player -> houses[player.uid.packed]?.buildMode == true }
        PohHouseApi.furnitureLocs = { player ->
            val house = houses[player.uid.packed]
            house
                ?.tiles
                ?.keys
                ?.map { it.first }
                ?.distinct()
                ?.flatMap { coords -> locRepo.findAll(coords).filter { it.coords == coords } }
                ?.distinct()
                .orEmpty()
        }
        PohHouseApi.menageries = { player ->
            val house = houses[player.uid.packed]
            house
                ?.rooms
                ?.filter {
                    it.room.key in MENAGERIES &&
                        tier(player, it.slot, it.room.key, PET_HOUSE_GROUP) > 0
                }
                ?.map { house.region.zoneSw(it).translate(3, 3) }
                .orEmpty()
        }
        for (stairs in PohStairLocs.up) onLocOp(stairs, "climb-up") { climb(it, up = true) }
        for (stairs in PohStairLocs.top) onLocOp(stairs, "climb-down") { climb(it, up = false) }
        for (spiral in PohStairLocs.spiral) {
            onLocOp(spiral, "climb") { climbEither(it) }
            onLocOp(spiral, "climb-up") { climb(it, up = true) }
            onLocOp(spiral, "climb-down") { climb(it, up = false) }
        }
        onPlayerLogout { moveOutOfHouse(player) }
        onPlayerLogin { moveOutOfHouse(player) }
    }

    private fun loc(name: String): LocType = ConstructionLocs.byName.getValue(name)

    private fun ScriptContext.onLocOp(
        type: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val op = locTypes[type].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0) {
            logger.warn { "Construction: ${locTypes[type].name} has no \"$label\" op." }
            return
        }
        if (isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action(it.loc) }
            2 -> onOpLoc2(type) { action(it.loc) }
            3 -> onOpLoc3(type) { action(it.loc) }
            4 -> onOpLoc4(type) { action(it.loc) }
            5 -> onOpLoc5(type) { action(it.loc) }
        }
    }

    /* Saved layout */

    private fun layout(player: Player): List<Placed> {
        migrate(player)
        val rooms = ArrayList<Placed>()
        for (slot in 0 until ConstructionData.MAX_SLOTS) {
            val bits = slotBits(player, slot)
            val room = ConstructionData.roomsById[(bits shr 8) and 0x1F] ?: continue
            rooms +=
                Placed(
                    slot,
                    bits and 0xF,
                    (bits shr 4) and 0xF,
                    room,
                    (bits shr 13) and 3,
                    floorOf(player, slot),
                )
        }
        return rooms
    }

    /** The slot's floor ([GROUND], [UPSTAIRS], [BASEMENT]); 0 for every pre-floors house. */
    private fun floorOf(player: Player, slot: Int): Int {
        val varp = ConstructionVarps.floors[slot / FLOOR_SLOTS_PER_VARP]
        return (player.vars[varp] ushr ((slot % FLOOR_SLOTS_PER_VARP) * 2)) and 3
    }

    private fun setFloor(player: Player, slot: Int, floor: Int) {
        val varp = ConstructionVarps.floors[slot / FLOOR_SLOTS_PER_VARP]
        val shift = (slot % FLOOR_SLOTS_PER_VARP) * 2
        VarPlayerIntMapSetter.set(
            player,
            varp,
            (player.vars[varp] and (3 shl shift).inv()) or (floor shl shift),
        )
    }

    private fun slotBits(player: Player, slot: Int): Int {
        val value = player.vars[ConstructionVarps.layout[slot / 2]]
        return (value ushr ((slot % 2) * ROOM_SLOT_BITS)) and ((1 shl ROOM_SLOT_BITS) - 1)
    }

    private fun setSlot(player: Player, slot: Int, x: Int, z: Int, room: Room?, rotation: Int) {
        val bits = if (room == null) 0 else x or (z shl 4) or (room.id shl 8) or (rotation shl 13)
        val varp = ConstructionVarps.layout[slot / 2]
        val shift = (slot % 2) * ROOM_SLOT_BITS
        val mask = ((1 shl ROOM_SLOT_BITS) - 1) shl shift
        val updated = (player.vars[varp] and mask.inv()) or (bits shl shift)
        VarPlayerIntMapSetter.set(player, varp, updated)
    }

    /** A never-saved house is PR1's: a garden with a parlour east of it (PR1 furniture kept). */
    private fun migrate(player: Player) {
        if (ConstructionVarps.layout.any { player.vars[it] != 0 }) return
        val garden = ConstructionData.roomsByKey.getValue("garden")
        val parlour = ConstructionData.roomsByKey.getValue("parlour")
        setSlot(player, 0, PohTemplates.START_X, PohTemplates.START_Z, garden, 0)
        setSlot(player, 1, PohTemplates.START_X + 1, PohTemplates.START_Z, parlour, 0)
        // PR1 groups (3 bits each): chair1, chair2, chair3, bookcase, rug, fireplace, curtains;
        // the cache's parlour hotspots: chair x3, rug, bookcase, fireplace, curtains.
        val legacy = player.vars[ConstructionVarps.parlour]
        val groups = intArrayOf(0, 1, 2, 4, 3, 5, 6)
        for ((old, group) in groups.withIndex()) {
            val tier = (legacy shr (old * 3)) and 7
            if (tier > 0) setTier(player, 1, "parlour", group, tier)
        }
    }

    /* Furniture state: per slot, the room's furniture layout bits. */

    private fun tier(player: Player, slot: Int, room: String, group: Int): Int {
        val (_, shift, bits) =
            ConstructionData.furnitureLayout.getValue(room).firstOrNull { it.first == group }
                ?: return 0
        return (player.vars[ConstructionVarps.furniture[slot]] ushr shift) and ((1 shl bits) - 1)
    }

    private fun setTier(player: Player, slot: Int, room: String, group: Int, tier: Int) {
        val (_, shift, bits) =
            ConstructionData.furnitureLayout.getValue(room).firstOrNull { it.first == group }
                ?: return
        val varp = ConstructionVarps.furniture[slot]
        val mask = ((1 shl bits) - 1) shl shift
        val updated = (player.vars[varp] and mask.inv()) or ((tier shl shift) and mask)
        VarPlayerIntMapSetter.set(player, varp, updated)
    }

    /* House instance */

    /** [rooms] from the [style]'s room templates (the estate agent's redecoration). */
    private fun template(rooms: List<Placed>, style: PohHouse.Style): RegionTemplate =
        RegionTemplate.create {
            val used = HashSet<Pair<Int, Int>>()
            val usedAt = HashSet<Triple<Int, Int, Int>>()
            for (placed in rooms) {
                val zone = ZoneKey(placed.room.zoneX + style.dx, placed.room.zoneZ, style.plane)
                val level = planeOf(placed.floor)
                when (placed.rotation) {
                    1 -> this[placed.x, placed.z, level] = zone.rotate90()
                    2 -> this[placed.x, placed.z, level] = zone.rotate180()
                    3 -> this[placed.x, placed.z, level] = zone.rotate270()
                    else -> this[placed.x, placed.z, level] = zone
                }
                usedAt += Triple(placed.x, placed.z, level)
                if (placed.floor == GROUND) used += placed.x to placed.z
            }
            for (floor in rooms.map { it.floor }.distinct().filter { it != GROUND }) {
                val level = planeOf(floor)
                for (x in 0 until PohTemplates.REGION_ZONES) {
                    for (z in 0 until PohTemplates.REGION_ZONES) {
                        if (Triple(x, z, level) !in usedAt) this[x, z, level] = PohTemplates.void
                    }
                }
            }
            // Black void everywhere else on the ground level (unmapped zones render white), and on
            // the dungeon level below it: as in OSRS the ground floor is plane 1 over a plane-0
            // dungeon, and a plane 1 with nothing mapped under it may leave the client a black
            // screen (Ryan's find; hypothesis, manager 12-06).
            for (x in 0 until PohTemplates.REGION_ZONES) {
                for (z in 0 until PohTemplates.REGION_ZONES) {
                    if (x to z !in used) this[x, z, planeOf(GROUND)] = PohTemplates.void
                    val dungeon = planeOf(BASEMENT)
                    if (Triple(x, z, dungeon) !in usedAt) this[x, z, dungeon] = PohTemplates.void
                }
            }
        }

    private fun ProtectedAccess.setBuildMode(on: Boolean) {
        val house = houses[player.uid.packed]
        if (house == null || !inOwnHouse(player)) {
            mes(NOT_IN_HOUSE)
            return
        }
        if (house.buildMode == on) return
        rebuild(house, buildMode = on)
        mes(
            if (on) "You enter building mode." else "You leave building mode."
        ) // Authored (not Wiki).
    }

    private fun Player.setDefaultBuildMode(on: Boolean) {
        VarPlayerIntMapSetter.set(this, ConstructionVarps.default_build_mode, if (on) 1 else 0)
        VarPlayerIntMapSetter.set(
            this,
            ConstructionVarBits.teleport_building_mode,
            if (on) 1 else 0,
        )
        mes(
            if (on) "You will now enter your house in building mode."
            else "You will now enter your house normally."
        ) // Authored (not Wiki).
    }

    private fun Player.setTeleportInside(inside: Boolean) {
        VarPlayerIntMapSetter.set(this, ConstructionVarps.teleport_outside, if (inside) 0 else 1)
        mes(
            if (inside) "You will now teleport inside your house."
            else "You will now teleport outside your house."
        ) // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.castHouseTeleport(outside: Boolean) {
        val spell = spells.getObjSpell(objs.spell_poh_teleport) ?: return
        if (AreaBlocks.teleportBlocked(player)) return
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        if (runes.attemptCast(player, spell) is MagicRuneManager.CastResult.Failure) return
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        anim(ConstructionSeqs.cast_teleport)
        spotanim(ConstructionSpots.teleport, height = TELEPORT_SPOT_HEIGHT)
        delay(TELEPORT_DELAY)
        resetAnim()
        spotanim(null)
        if (outside) telejump(PohHouse.location(player).outside)
        else enterHouse(buildMode = defaultBuildMode())
    }

    private suspend fun ProtectedAccess.capeTeleportMenu() {
        val picked =
            menu(
                "Where would you like to teleport to?",
                hotkeys = true,
                choices = CAPE_DESTINATIONS,
            )
        if (picked in CAPE_DESTINATIONS.indices) capeTeleport(picked)
    }

    /**
     * [index] into [CAPE_DESTINATIONS] (0 = Home: outside the player's own house portal), or
     * [CAPE_HOME_INSIDE]. Aldarin and Prifddinas houses can't be reached here (no Varlamore portal,
     * no Song of the Elves), so those refuse. Anim and graphic are the house teleport spell's
     * (Authored: not the cape's own).
     */
    private suspend fun ProtectedAccess.capeTeleport(index: Int) {
        val town =
            when (index) {
                CAPE_HOME_INSIDE,
                0 -> null
                else -> PohHouse.LOCATIONS.firstOrNull { it.label == CAPE_DESTINATIONS[index] }
            }
        if (index > 0 && (town == null || town.key == "prifddinas")) {
            mes("You can't teleport there.") // Authored (not Wiki).
            return
        }
        if (AreaBlocks.teleportBlocked(player)) return
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        anim(ConstructionSeqs.cast_teleport)
        spotanim(ConstructionSpots.teleport, height = TELEPORT_SPOT_HEIGHT)
        delay(TELEPORT_DELAY)
        resetAnim()
        spotanim(null)
        when {
            index == CAPE_HOME_INSIDE -> enterHouse(buildMode = defaultBuildMode())
            town == null -> telejump(PohHouse.location(player).outside)
            else -> telejump(town.outside)
        }
    }

    private suspend fun ProtectedAccess.breakTab(outside: Boolean) {
        val slot =
            inv.indices.firstOrNull { inv[it]?.id == ConstructionObjs.house_tab.id } ?: return
        if (AreaBlocks.teleportBlocked(player)) return
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        invDel(inv, ConstructionObjs.house_tab, count = 1, slot = slot)
        anim(ConstructionSeqs.break_tablet)
        delay(TELEPORT_DELAY)
        resetAnim()
        if (outside) telejump(PohHouse.location(player).outside)
        else enterHouse(buildMode = defaultBuildMode())
    }

    /** House Options "Default Building Mode". */
    private fun ProtectedAccess.defaultBuildMode(): Boolean =
        vars[ConstructionVarps.default_build_mode] == 1

    private fun ProtectedAccess.enterHouse(buildMode: Boolean) {
        val house = buildHouse(player, buildMode) ?: return
        val portal =
            house.region.zoneSw(house.rooms.first()).let { sw ->
                locRepo.findAll(ZoneKey.from(sw)).firstOrNull {
                    it.id == locTypes[ConstructionLocs.exit_portal].id
                }
            }
        if (buildMode) {
            mes("You enter your house in building mode.")
        } else {
            mes("Welcome to your house.")
        }
        val arrive =
            portal?.coords?.translate(-1, -1)
                ?: house.region.zoneSw(house.rooms.first()).translate(2, 2)
        telejump(arrive)
        for (hook in PohHouseApi.onEnter) hook(player, arrive)
    }

    /** Builds the player's house region; null (with a message) when no region is free. */
    /** [preview]: an unsaved room shown in the house (the room-build ghost); never in the varps. */
    private fun ProtectedAccess.buildHouse(
        player: Player,
        buildMode: Boolean,
        preview: Placed? = null,
    ): House? {
        val rooms = layout(player) + listOfNotNull(preview)
        val region = regionRepo.add(template(rooms, PohHouse.style(player)))
        if (region == null) {
            mes("Your house can't be loaded right now. Try again in a few seconds.")
            return null
        }
        val tiles = HashMap<Pair<CoordGrid, Int>, Tile>()
        for (placed in rooms) {
            setUpRoom(player, region, rooms, placed, buildMode, tiles)
        }
        val house = House(region, buildMode, rooms, tiles)
        houses[player.uid.packed] = house
        vars[ConstructionVarBits.building_mode] = if (buildMode) 1 else 0
        return house
    }

    private fun setUpRoom(
        player: Player,
        region: Region,
        rooms: List<Placed>,
        placed: Placed,
        buildMode: Boolean,
        tiles: MutableMap<Pair<CoordGrid, Int>, Tile>,
    ) {
        val sw = region.zoneSw(placed)
        val locs = locRepo.findAll(ZoneKey.from(sw)).toList()
        val entrance = placed.slot == rooms.first().slot
        val window = EstateAgentLocs.windows.getValue(PohHouse.style(player).window)
        for (loc in locs) {
            if (loc.id == locTypes[EstateAgentLocs.dynamic_window].id) {
                locRepo.change(loc, window, PERMANENT)
                continue
            }
            if (loc.id in doorIds) {
                val edge = edgeOf(loc, sw) ?: continue
                if (!buildMode && connected(rooms, placed, edge)) locRepo.del(loc, PERMANENT)
                continue
            }
            if (
                placed.room.key == "garden" &&
                    loc.id == locTypes[ConstructionLocs.garden_centrepiece].id
            ) {
                setUpGardenCentrepiece(loc, entrance, buildMode)
                continue
            }
            val spot = spotsByLoc[placed.room.key to loc.id] ?: continue
            tiles[loc.coords to loc.layer] =
                Tile(placed.slot, spot.group, spot.suffix, loc(spot.hotspot))
            val tier = tier(player, placed.slot, placed.room.key, spot.group)
            val built =
                builtLoc(player, placed.slot, placed.room.key, spot.group, tier, spot.suffix)
                    ?: stairsFromNeighbour(player, rooms, placed, spot.group, spot.suffix)
            when {
                built != null -> locRepo.change(loc, built, PERMANENT)
                !buildMode && (placed.room.key to spot.group) !in WALL_SPOTS ->
                    locRepo.del(loc, PERMANENT)
            }
        }
    }

    /**
     * The garden's centrepiece space: the entrance garden's is its exit portal; elsewhere it shows
     * only in building mode (nothing can be built on it yet: its options aren't in the room data).
     * The garden's other spaces are ordinary furniture spots.
     */
    private fun setUpGardenCentrepiece(loc: LocInfo, entrance: Boolean, buildMode: Boolean) {
        when {
            entrance -> locRepo.change(loc, ConstructionLocs.exit_portal, PERMANENT)
            !buildMode -> locRepo.del(loc, PERMANENT)
        }
    }

    /**
     * A room with no stairs of its own over / under a room with built stairs shows their other end
     * on its stairs space ([STAIRS_GROUP], suffix [STAIRS_SUFFIX]).
     */
    private fun stairsFromNeighbour(
        player: Player,
        rooms: List<Placed>,
        placed: Placed,
        group: Int,
        suffix: String,
    ): LocType? {
        if (group != STAIRS_GROUP || suffix != STAIRS_SUFFIX) return null
        for (other in listOfNotNull(floorAbove(placed.floor), floorBelow(placed.floor))) {
            val room =
                rooms.firstOrNull { it.x == placed.x && it.z == placed.z && it.floor == other }
                    ?: continue
            val tier = tier(player, room.slot, room.room.key, STAIRS_GROUP)
            val name =
                option(room.room.key, STAIRS_GROUP, tier)?.locs?.get(STAIRS_SUFFIX) ?: continue
            val end = stairsOtherEnd(name) ?: continue
            return ConstructionLocs.byName[end] ?: PohStairLocs.byName[end]
        }
        return null
    }

    /** The wall a door hotspot sits on, from its tile in the (rotated) room zone. */
    private fun edgeOf(loc: LocInfo, sw: CoordGrid): Int? {
        val x = loc.coords.x - sw.x
        val z = loc.coords.z - sw.z
        return when {
            z == 7 -> EDGE_NORTH
            x == 7 -> EDGE_EAST
            z == 0 -> EDGE_SOUTH
            x == 0 -> EDGE_WEST
            else -> null
        }
    }

    private fun neighbour(placed: Placed, edge: Int): Pair<Int, Int> =
        when (edge) {
            EDGE_NORTH -> placed.x to placed.z + 1
            EDGE_EAST -> placed.x + 1 to placed.z
            EDGE_SOUTH -> placed.x to placed.z - 1
            else -> placed.x - 1 to placed.z
        }

    private fun connected(rooms: List<Placed>, placed: Placed, edge: Int): Boolean {
        val (nx, nz) = neighbour(placed, edge)
        val other =
            rooms.firstOrNull { it.x == nx && it.z == nz && it.floor == placed.floor }
                ?: return false
        return ((edge + 2) and 3) in other.room.doors(other.rotation)
    }

    private fun Region.zoneSw(placed: Placed): CoordGrid =
        southWest.translate(placed.x * 8, placed.z * 8, planeOf(placed.floor) - southWest.level)

    private fun ProtectedAccess.townPortal(town: PohHouse.Location, buildMode: Boolean) {
        if (PohHouse.location(player) != town) {
            mes("Your house isn't in ${town.label}.") // Authored (not Wiki).
            return
        }
        enterHouse(buildMode)
        // Kourend & Kebos Easy: "Enter your Player Owned House from Hosidius." (its house portal).
        if (town.key == "hosidius" && houses.containsKey(player.uid.packed)) {
            diaries.complete(player, DiaryTask.KourendPoh)
        }
        // Ardougne Hard: "Enter your POH from Yanille." (its house portal).
        if (town.key == "yanille" && houses.containsKey(player.uid.packed)) {
            diaries.complete(player, DiaryTask.ArdyYanillePoh)
        }
    }

    private fun ProtectedAccess.leaveHouse() {
        houses.remove(player.uid.packed)
        vars[ConstructionVarBits.building_mode] = 0
        for (hook in PohHouseApi.onLeave) hook(player)
        telejump(PohHouse.location(player).outside)
    }

    private fun moveOutOfHouse(player: Player) {
        houses.remove(player.uid.packed)
        for (hook in PohHouseApi.onLeave) hook(player)
        if (RegionRegistry.inWorkingArea(player.coords)) {
            player.coords = PohHouse.location(player).outside
        }
    }

    /** Rebuilds the house after a layout change and puts the player back on the same tile. */
    private fun ProtectedAccess.rebuild(
        old: House,
        at: CoordGrid = player.coords,
        buildMode: Boolean = old.buildMode,
        preview: Placed? = null,
    ) {
        val dx = at.x - old.region.southWest.x
        val dz = at.z - old.region.southWest.z
        val dl = at.level - old.region.southWest.level
        val house = buildHouse(player, buildMode, preview) ?: return
        val back = house.region.southWest.translate(dx, dz, dl)
        telejump(back)
        // Every rebuild is a new region: pets and the servant (clear-then-spawn hooks) follow it.
        for (hook in PohHouseApi.onEnter) hook(player, back)
    }

    /** The player has a live house and stands in its region. */
    private fun inOwnHouse(player: Player): Boolean {
        val region = houses[player.uid.packed]?.region ?: return false
        val c = player.coords
        return c.x >= region.southWest.x && c.x < region.northEast.x && c.z >= region.southWest.z &&
            c.z < region.northEast.z
    }

    /** The room whose zone holds [coords] in [house]. */
    private fun House.roomAt(coords: CoordGrid): Placed? {
        val x = (coords.x - region.southWest.x) / 8
        val z = (coords.z - region.southWest.z) / 8
        val floor = floorOfPlane(coords.level)
        return rooms.firstOrNull { it.x == x && it.z == z && it.floor == floor }
    }

    /* Floors and stairs */

    private suspend fun ProtectedAccess.climbEither(loc: BoundLocInfo) {
        val up =
            choice2(
                "Climb up.",
                true,
                "Climb down.",
                false,
                title = "Climb up or down the stairs?",
            ) // Authored.
        climb(loc, up)
    }

    private suspend fun ProtectedAccess.climb(loc: BoundLocInfo, up: Boolean) {
        val house = houses[player.uid.packed] ?: return
        val placed = house.roomAt(player.coords) ?: house.roomAt(loc.coords) ?: return
        val target = if (up) floorAbove(placed.floor) else floorBelow(placed.floor)
        if (target == null) {
            mes(if (up) "You can't build any higher." else "You can't dig any deeper.") // Authored.
            return
        }
        val there =
            house.rooms.firstOrNull { it.x == placed.x && it.z == placed.z && it.floor == target }
        val dl = planeOf(target) - player.coords.level
        if (there != null) {
            telejump(player.coords.translate(0, 0, dl))
            return
        }
        if (!house.buildMode) {
            mes(if (up) "There's nothing up there." else "There's nothing down there.") // Authored.
            return
        }
        val build =
            choice2(
                "Yes.",
                true,
                "No.",
                false,
                title =
                    if (up) "Build a room upstairs?"
                    else "Build a room in the basement?", // Authored.
            )
        if (!build) return
        addRoom(house, placed.x, placed.z, fromEdge = null, floor = target)
        val after = houses[player.uid.packed] ?: return
        if (after.rooms.any { it.x == placed.x && it.z == placed.z && it.floor == target }) {
            telejump(player.coords.translate(0, 0, planeOf(target) - player.coords.level))
        }
    }

    /** The stairs-top loc for the built stairs [built] (the end that leads back down / up). */
    private fun stairsOtherEnd(built: String): String? =
        STAIRS_TOPS[built] ?: built.takeIf { it in SPIRALS }

    /* Rooms */

    private suspend fun ProtectedAccess.doorway(loc: BoundLocInfo) {
        val house = houses[player.uid.packed]
        if (house == null || !house.buildMode) {
            mes("You can only build rooms in your own house in building mode.")
            return
        }
        val placed = house.roomAt(loc.coords) ?: return
        val sw = house.region.zoneSw(placed)
        val x = loc.coords.x - sw.x
        val z = loc.coords.z - sw.z
        val edge =
            when {
                z == 7 -> EDGE_NORTH
                x == 7 -> EDGE_EAST
                z == 0 -> EDGE_SOUTH
                x == 0 -> EDGE_WEST
                else -> return
            }
        val (nx, nz) = neighbour(placed, edge)
        val existing =
            house.rooms.firstOrNull { it.x == nx && it.z == nz && it.floor == placed.floor }
        if (existing != null) {
            removeRoom(house, existing)
        } else {
            addRoom(house, nx, nz, edge, placed.floor)
        }
    }

    private suspend fun ProtectedAccess.addRoom(
        house: House,
        x: Int,
        z: Int,
        fromEdge: Int?,
        floor: Int = GROUND,
    ) {
        val level = player.constructionLvl
        if (house.rooms.size >= ConstructionData.maxRooms(level)) {
            mes("You can't build any more rooms at your Construction level.")
            return
        }
        if (!fitsYard(house.rooms, x, z, ConstructionData.yardSize(level))) {
            mes("Your house can't be any bigger at your Construction level.")
            return
        }
        if (
            x !in 1 until PohTemplates.REGION_ZONES - 1 ||
                z !in 1 until PohTemplates.REGION_ZONES - 1
        ) {
            mes("You can't build any further in that direction.")
            return
        }
        if (
            floor == UPSTAIRS && house.rooms.none { it.x == x && it.z == z && it.floor == GROUND }
        ) {
            mes("You can only build upstairs over a room on the ground floor.") // Authored.
            return
        }
        val choices = ConstructionData.rooms.filter { roomFitsFloor(it, floor) }
        val labels =
            choices.map { room ->
                val colour = if (level >= room.level) "" else "<col=ff0000>"
                "$colour${room.name}: level ${room.level}, ${"%,d".format(room.coins)} coins"
            }
        val picked = menu("Choose a room", hotkeys = false, choices = labels + "Cancel")
        val room = choices.getOrNull(picked) ?: return
        if (level < room.level) {
            mes(
                "You need a Construction level of ${room.level} to build a ${room.name.lowercase()}."
            )
            return
        }
        if (invTotal(inv, ConstructionObjs.coins) < room.coins) {
            mes("You need ${"%,d".format(room.coins)} coins to build a ${room.name.lowercase()}.")
            return
        }
        // The new room must have a door facing back through the doorway it was built from (rooms
        // built from stairs have no doorway: any facing).
        val back = fromEdge?.let { (it + 2) and 3 }
        val rotations = (0..3).filter { back == null || back in room.doors(it) }
        if (rotations.isEmpty()) {
            mes("A ${room.name.lowercase()} has no door that could face that doorway.")
            return
        }
        val slot =
            (0 until ConstructionData.MAX_SLOTS).firstOrNull { s ->
                house.rooms.none { it.slot == s }
            } ?: return
        val rotation =
            when {
                fromEdge != null ->
                    previewRotation(
                        house,
                        Placed(slot, x, z, room, rotations.first(), floor),
                        rotations,
                    )
                rotations.size == 1 || room.doors.size == 4 -> rotations.first()
                else -> {
                    val facing =
                        rotations.map { r ->
                            "Doors: " + room.doors(r).sorted().joinToString(", ") { EDGE_NAMES[it] }
                        }
                    rotations.getOrNull(
                        menu("Which way should it face?", hotkeys = false, choices = facing)
                    )
                }
            } ?: return
        // The coins may have gone while the preview was up (the inventory is still usable).
        if (invTotal(inv, ConstructionObjs.coins) < room.coins) {
            mes("You need ${"%,d".format(room.coins)} coins to build a ${room.name.lowercase()}.")
            return
        }
        invDel(inv, ConstructionObjs.coins, room.coins)
        setSlot(player, slot, x, z, room, rotation)
        setFloor(player, slot, floor)
        VarPlayerIntMapSetter.set(player, ConstructionVarps.furniture[slot], 0)
        mes("You build a ${room.name.lowercase()}.")
        // A preview rebuilt the house: put the player back relative to the live one.
        rebuild(houses[player.uid.packed] ?: house)
    }

    /**
     * The room-build ghost: [ghost] shown unsaved in the house, turned through [rotations] (quarter
     * turns clockwise, the ones that keep a door back through the doorway) until Build (its
     * rotation) or Cancel (null, the house shown again without it). Option text authored (the Wiki
     * only says the room can be rotated before it is built).
     */
    private suspend fun ProtectedAccess.previewRotation(
        house: House,
        ghost: Placed,
        rotations: List<Int>,
    ): Int? {
        var index = 0
        var shown = false
        try {
            while (true) {
                val rotation = rotations[index]
                val live = houses[player.uid.packed] ?: house
                rebuild(
                    live,
                    preview =
                        Placed(ghost.slot, ghost.x, ghost.z, ghost.room, rotation, ghost.floor),
                )
                shown = true
                val picked =
                    menu(
                        "Select an Option",
                        hotkeys = false,
                        choices =
                            listOf("Rotate clockwise", "Rotate anticlockwise", "Build", "Cancel"),
                    )
                when (picked) {
                    0 -> index = (index + 1) % rotations.size
                    1 -> index = (index + rotations.size - 1) % rotations.size
                    2 -> {
                        shown = false
                        return rotation
                    }
                    else -> return null
                }
            }
        } finally {
            // Cancel, or the menu closed (walked off, logged out): the ghost goes. Never saved.
            if (shown) houses[player.uid.packed]?.let { runCatching { rebuild(it) } }
        }
    }

    /** The Wiki's yard limit: every room inside a [size] x [size] square. */
    private fun fitsYard(rooms: List<Placed>, x: Int, z: Int, size: Int): Boolean {
        val xs = rooms.map { it.x } + x
        val zs = rooms.map { it.z } + z
        return xs.max() - xs.min() < size && zs.max() - zs.min() < size
    }

    private suspend fun ProtectedAccess.removeRoom(house: House, placed: Placed) {
        if (placed.slot == house.rooms.first().slot) {
            mes("You can't remove the garden with your house's exit portal.")
            return
        }
        if (
            placed.floor == GROUND &&
                house.rooms.any { it.x == placed.x && it.z == placed.z && it.floor == UPSTAIRS }
        ) {
            mes("You can't remove a room with another room on top of it.") // Authored.
            return
        }
        var confirmed = false
        startDialogue {
            confirmed =
                choice2(
                    "Yes, remove it.",
                    true,
                    "No, keep it.",
                    false,
                    title = "Remove the ${placed.room.name.lowercase()} and everything in it?",
                )
        }
        if (!confirmed) return
        setSlot(player, placed.slot, 0, 0, null, 0)
        setFloor(player, placed.slot, GROUND)
        VarPlayerIntMapSetter.set(player, ConstructionVarps.furniture[placed.slot], 0)
        mes("You remove the ${placed.room.name.lowercase()}.")
        // Standing in the removed room: come back in the first garden instead of the void.
        val at =
            if (house.roomAt(player.coords)?.slot == placed.slot) {
                house.region.zoneSw(house.rooms.first()).translate(2, 2)
            } else {
                player.coords
            }
        rebuild(house, at)
    }

    /* Furniture */

    private fun option(room: String, group: Int, tier: Int): Option? =
        if (tier <= 0) null
        else ConstructionData.optionsByGroup[room to group]?.firstOrNull { it.tier == tier }

    /** The loc built on a hotspot tile; portal frames show their directed destination. */
    private fun builtLoc(
        player: Player,
        slot: Int,
        room: String,
        group: Int,
        tier: Int,
        suffix: String,
    ): LocType? {
        val built = option(room, group, tier)?.locs?.get(suffix) ?: return null
        val portal = group - FIRST_PORTAL_GROUP
        if (
            room == "portal" && portal in 0 until PORTALS && tier in 1..PohFurnitureData.frames.size
        ) {
            val dest = destination(player, slot, portal)
            if (dest > 0) {
                val name =
                    PohFurnitureData.portalLoc(tier, PohFurnitureData.destinationOrder[dest - 1])
                return PohFurnitureLocs.byName.getValue(name)
            }
        }
        // Chapel windows show the god of the chapel's icon (ChapelWindows).
        if (room == "chapel" && group == ChapelWindows.WINDOW_GROUP) {
            return loc(ChapelWindows.forIcon(built, tier(player, slot, room, ChapelWindows.ICON_GROUP)))
        }
        // Crest shields show the family crest Sir Renitee keeps (Saradomin until one is set).
        CrestShields.withCrest(built, player.vars[ConstructionVarps.family_crest])?.let { name ->
            ConstructionLocs.byName[name]?.let {
                return it
            }
        }
        if (built == TopiaryShape.Bush.loc) {
            val shape = TopiaryShape.entries.getOrNull(player.vars[ConstructionVarps.topiary_shape])
            if (shape != null) return TopiaryLocs.byShape.getValue(shape)
        }
        return loc(built)
    }

    /* Portal room: destinations saved above the furniture bits of the portal room's slot. */

    private fun destination(player: Player, slot: Int, portal: Int): Int =
        (player.vars[ConstructionVarps.furniture[slot]] ushr (PORTAL_SHIFT + portal * 3)) and 7

    private fun setDestination(player: Player, slot: Int, portal: Int, dest: Int) {
        val varp = ConstructionVarps.furniture[slot]
        val shift = PORTAL_SHIFT + portal * 3
        val updated = (player.vars[varp] and (7 shl shift).inv()) or (dest shl shift)
        VarPlayerIntMapSetter.set(player, varp, updated)
    }

    private fun title(key: String): String = key.replaceFirstChar { it.uppercase() }

    /**
     * Wiki "Portal chamber": the owner directs a portal from the focus (any mode) for 100x the
     * teleport spell's runes and the spell's Magic level, gaining 5x the spell's xp. Elemental
     * staves don't count; a spell's quest requirement (Kharyrll: Desert Treasure) applies.
     */
    private suspend fun ProtectedAccess.directPortal(loc: BoundLocInfo) {
        val house = houses[player.uid.packed] ?: return
        val placed = house.roomAt(loc.coords)?.takeIf { it.room.key == "portal" } ?: return
        val order = PohFurnitureData.destinationOrder
        val portalLabels =
            (0 until PORTALS).map { i ->
                val dest = destination(player, placed.slot, i)
                "Portal ${i + 1}: " + (order.getOrNull(dest - 1)?.let(::title) ?: "not directed")
            }
        val portal = menu("Direct which portal?", hotkeys = true, choices = portalLabels + "Cancel")
        if (portal !in 0 until PORTALS) return
        val labels =
            order.map { key ->
                val dest = PohFurnitureData.destinations.getValue(key)
                val colour = if (player.magicLvl >= dest.level) "" else "<col=ff0000>"
                "$colour${title(key)} (Magic ${dest.level})"
            }
        val picked = menu("Direct it to where?", hotkeys = true, choices = labels + "Cancel")
        val key = order.getOrNull(picked) ?: return
        val dest = PohFurnitureData.destinations.getValue(key)
        if (player.magicLvl < dest.level) {
            mes("You need a Magic level of ${dest.level} to direct a portal there.")
            return
        }
        val quest = dest.quest?.invoke()
        if (quest != null && !player.isQuestComplete(quest)) {
            mes("You need to complete ${quest.name} to direct a portal there.") // Authored (Wiki rule).
            return
        }
        val spellQuest = dest.spell?.let { SpellQuestGates.missingQuest(player, it()) }
        if (spellQuest != null) {
            mes("You need to complete $spellQuest to direct a portal there.") // Authored (Wiki rule).
            return
        }
        val runes =
            dest.runes.map { (name, count) -> PohFurnitureObjs.byName.getValue(name) to count }
        if (runes.any { (type, count) -> invTotal(inv, type) < count }) {
            val needed = dest.runes.joinToString(", ") { (n, c) -> "$c ${n.removeSuffix("rune")}" }
            mes("You need these runes to direct a portal there: $needed.")
            return
        }
        for ((type, count) in runes) invDel(inv, type, count)
        setDestination(player, placed.slot, portal, order.indexOf(key) + 1)
        statAdvance(stats.magic, dest.xp * xpMods.get(player, stats.magic))
        val group = FIRST_PORTAL_GROUP + portal
        val tier = tier(player, placed.slot, "portal", group)
        option("portal", group, tier)?.let { placeGroup(house, placed.slot, group, it) }
        mes("You direct the portal to ${title(key)}.")
    }

    private suspend fun ProtectedAccess.buildFurniture(loc: BoundLocInfo) {
        val house = houses[player.uid.packed]
        if (house == null || !house.buildMode) {
            mes("You can only build furniture in your own house in building mode.")
            return
        }
        // Never a silent return (Ryan's P0 2026-12-07: Build on superior garden hotspots did
        // nothing): every refusal says why, and the gaps are logged.
        val tile = house.tiles[loc.coords to loc.layer]
        val placed = tile?.let { t -> house.rooms.firstOrNull { it.slot == t.slot } }
        if (tile == null || placed == null) {
            logger.warn {
                "Build: no hotspot tile for ${loc.id} at ${loc.coords} layer ${loc.layer}"
            }
            mes("You can't build anything there.") // Authored (not Wiki).
            return
        }
        val room = placed.room.key
        if (tier(player, tile.slot, room, tile.group) > 0) {
            logger.warn {
                "Build: $room group ${tile.group} is built but shows hotspot ${loc.id} (suffix '${tile.suffix}')"
            }
            mes("Something is already built there; remove it first.") // Authored (not Wiki).
            return
        }
        // Trophy mounts (hall heads and fish): the cache lists each trophy's mahogany / gilded
        // mounts as rows of their own with the same name. Those are Upgrades of the built trophy
        // (Wiki "Head trophy space"), not separate builds: the menu showed each name 2-3 times.
        val options = ConstructionData.optionsByGroup[room to tile.group]?.let(::withoutVariants)
        if (options == null) {
            logger.warn {
                "Build: no furniture data for $room group ${tile.group} (hotspot ${loc.id})"
            }
            mes("That furniture can't be built yet.") // Authored (not Wiki): a data gap.
            return
        }
        // An upgrade chain (the pools) starts at its first tier; the rest are Upgrades.
        val chain = (room to tile.group) in UPGRADE_GROUPS
        val furniture = chooseFurniture(options) { !chain || it.tier == 1 } ?: return
        if (chain && furniture.tier != 1) {
            mes(
                "You need to build the ${options.first().name.lowercase()} first, then upgrade it."
            ) // Authored (not Wiki).
            return
        }
        buildOption(house, tile, room, furniture)
    }

    /** Wiki "Superior garden": Upgrade on a built pool builds the next pool in its place. */
    private suspend fun ProtectedAccess.upgradeFurniture(loc: BoundLocInfo) {
        val house = houses[player.uid.packed]
        if (house == null || !house.buildMode) {
            mes("You can only build furniture in your own house in building mode.")
            return
        }
        val tile = house.tiles[loc.coords to loc.layer]
        val placed = tile?.let { t -> house.rooms.firstOrNull { it.slot == t.slot } }
        if (tile == null || placed == null) {
            logger.warn {
                "Upgrade: no hotspot tile for ${loc.id} at ${loc.coords} layer ${loc.layer}"
            }
            mes("You can't upgrade that.") // Authored (not Wiki).
            return
        }
        val room = placed.room.key
        val tier = tier(player, tile.slot, room, tile.group)
        val group = ConstructionData.optionsByGroup[room to tile.group].orEmpty()
        val built = group.firstOrNull { it.tier == tier }
        if (built != null && group.any { it.name == built.name && it.tier != tier }) {
            upgradeVariant(house, tile, room, group, built)
            return
        }
        // Every higher tier is listed, as in the build menu (level and materials shown; Ryan
        // 2026-12-07), but an upgrade builds only the next one: the rest are greyed out.
        val higher =
            ConstructionData.optionsByGroup[room to tile.group].orEmpty()
                .filter { it.tier > tier }
                .sortedBy { it.tier }
        if (higher.isEmpty()) {
            mes("This can't be upgraded any further.") // Authored (not Wiki).
            return
        }
        val furniture = chooseFurniture(higher) { it.tier == tier + 1 } ?: return
        if (furniture.tier != tier + 1) {
            val next = higher.firstOrNull { it.tier == tier + 1 } ?: higher.first()
            mes(
                "You need to upgrade to the ${next.name.lowercase()} first."
            ) // Authored (not Wiki).
            return
        }
        buildOption(house, tile, room, furniture)
    }

    /**
     * A trophy's Upgrade: its same-name mounts above the built one (teak -> mahogany -> gilded),
     * listed in order; only the next can be built.
     */
    private suspend fun ProtectedAccess.upgradeVariant(
        house: House,
        tile: Tile,
        room: String,
        group: List<ConstructionData.Option>,
        built: ConstructionData.Option,
    ) {
        val higher =
            group.filter { it.name == built.name && it.level > built.level }.sortedBy { it.level }
        if (higher.isEmpty()) {
            mes("This can't be upgraded any further.") // Authored (not Wiki).
            return
        }
        val next = higher.first()
        val furniture = chooseFurniture(higher) { it === next } ?: return
        if (furniture !== next) {
            mes("You need to upgrade to the ${mountOf(next)} mount first.") // Authored (not Wiki).
            return
        }
        buildOption(house, tile, room, furniture)
    }

    /** The mount wood of a trophy row, from its built loc name (teak / mahogany / gilded). */
    private fun mountOf(option: ConstructionData.Option): String =
        option.locs.values.firstOrNull()?.substringAfterLast('_') ?: option.name.lowercase()

    private suspend fun ProtectedAccess.clipTopiary(loc: BoundLocInfo) {
        if (
            !player.hasTool(TopiaryObjs.secateurs) && !player.hasTool(TopiaryObjs.magic_secateurs)
        ) {
            mes("You need some secateurs to clip the bush.") // Authored (not Wiki).
            return
        }
        val shapes =
            TopiaryShape.entries.filter { shape ->
                shape.kills == null || (player.collectionLog.kills[shape.kills] ?: 0) > 0
            }
        val picked =
            menu(
                "Clip the bush into which shape?",
                hotkeys = true,
                choices = shapes.map { it.label },
            ) // Authored.
        val shape = shapes.getOrNull(picked) ?: return
        VarPlayerIntMapSetter.set(player, ConstructionVarps.topiary_shape, shape.ordinal)
        locRepo.change(loc, TopiaryLocs.byShape.getValue(shape), PERMANENT)
        mes(
            if (shape == TopiaryShape.Bush) "You clip the bush back to its natural shape."
            else "You clip the bush into the shape of ${shape.label}."
        ) // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.buildOption(
        house: House,
        tile: Tile,
        room: String,
        furniture: Option,
    ) {
        // Wiki "Flatpack": a carried flatpack builds the furniture without materials or xp.
        val pack =
            furniture.flatpack?.let { PohFlatpackObjs.byName[it] }?.takeIf { invTotal(inv, it) > 0 }
        if (!canBuild(furniture, flatpack = pack != null)) return
        if (pack != null) invDel(inv, pack, 1) else consumeMaterials(furniture)
        anim(ConstructionSeqs.build)
        delay(2)
        setTier(player, tile.slot, room, tile.group, furniture.tier)
        if (room == "treasure" && tile.group == TREASURE_GROUP) PohTreasureChest.onBuilt(player)
        // A newly built topiary bush starts unclipped.
        if (TopiaryShape.Bush.loc in furniture.locs.values) {
            VarPlayerIntMapSetter.set(player, ConstructionVarps.topiary_shape, 0)
        }
        placeGroup(house, tile.slot, tile.group, furniture)
        if (pack == null) {
            statAdvance(stats.construction, furniture.xp * xpMods.get(player, stats.construction))
            // Wiki "Spirit tree (Construction)", "Spirit tree & fairy ring": the same xp in
            // Farming.
            if (farmingNeeded(furniture) > 0)
                statAdvance(stats.farming, furniture.xp * xpMods.get(player, stats.farming))
            // Wiki "Tree space" / "Big Plant space 1" etc.: garden trees and plants give Farming xp
            // too.
            if (furniture.farmingXp > 0)
                statAdvance(stats.farming, furniture.farmingXp * xpMods.get(player, stats.farming))
        }
        mes("You build a ${furniture.name.lowercase()}.")
        // Western Hard: "Build an Isafdar painting in your POH Quest hall." (flatpacks count too)
        if (room == "questhall" && furniture.name == "Isafdar")
            diaries.complete(player, DiaryTask.WesternIsafdarPainting)
    }

    /** Puts [furniture] (or the hotspots back, when null) on every tile of the group. */
    private fun ProtectedAccess.placeGroup(
        house: House,
        slot: Int,
        group: Int,
        furniture: Option?,
    ) {
        val room = house.rooms.firstOrNull { it.slot == slot }?.room?.key ?: return
        for ((key, tile) in house.tiles) {
            if (tile.slot != slot || tile.group != group) continue
            val (coords, layer) = key
            val current = locRepo.findAll(coords).firstOrNull { it.layer == layer } ?: continue
            val built =
                furniture?.let { builtLoc(player, slot, room, group, it.tier, tile.suffix) }
                    ?: tile.hotspot
            if (current.id != locTypes[built].id) locRepo.change(current, built, PERMANENT)
        }
        // Wiki "Chapel": a changed icon updates the chapel's furniture theme (its windows).
        if (room == "chapel" && group == ChapelWindows.ICON_GROUP) {
            val window = tier(player, slot, room, ChapelWindows.WINDOW_GROUP)
            placeGroup(house, slot, ChapelWindows.WINDOW_GROUP, option(room, ChapelWindows.WINDOW_GROUP, window))
        }
    }

    /** The OSRS furniture build menu: model, name, level and materials per option. */
    private suspend fun ProtectedAccess.chooseFurniture(
        options: List<Option>,
        buildable: (Option) -> Boolean = { true },
    ): Option? {
        // The rev 243 client draws each entry from its furniture dbrow: an option without one
        // can't be shown (none today; logged so a data change can't silently break the menu).
        val shown =
            options
                .filter { option ->
                    (furnitureRow(option) != null).also {
                        if (!it)
                            logger.warn {
                                "No furniture dbrow for ${option.room} ${option.name} (${option.icon})"
                            }
                    }
                }
                .take(MENU_ENTRIES)
        if (shown.isEmpty()) return null
        val entries =
            shown.map { furniture ->
                FurnitureMenuEntry(
                    row = furnitureRow(furniture) ?: error("filtered above"),
                    name = furniture.name,
                    level = furniture.level,
                    materials = materialLines(furniture),
                    available =
                        buildable(furniture) &&
                            player.constructionLvl >= furniture.level &&
                            player.farmingLvl >= farmingNeeded(furniture) &&
                            (hasMaterials(furniture) || carriesFlatpack(furniture)),
                )
            }
        val index = furnitureMenu(entries) ?: return null
        return shown.getOrNull(index)
    }

    /**
     * `furniture` dbrows by (model_obj id, name). [Option.icon] is the row's model_obj and
     * [Option.name] its name (tools/construction/poh_data.py); a few rows share a model_obj
     * (staircase up/down, trophy variants), so the name picks the row.
     */
    private val furnitureRows: Map<Pair<Int, String>, Int> by lazy {
        val table = ConstructionDbTables.furniture.id
        val out = HashMap<Pair<Int, String>, Int>()
        for ((id, row) in dbRows) {
            if (row.table != table) continue
            val obj =
                row.data[FURNITURE_MODEL_OBJ].orEmpty().filterIsInstance<Int>().firstOrNull()
                    ?: continue
            val name =
                row.data[FURNITURE_NAME].orEmpty().filterIsInstance<String>().firstOrNull()
                    ?: continue
            out.putIfAbsent(obj to name, id)
        }
        out
    }

    /** By model_obj alone (lowest row id), for an option whose name differs from its row's. */
    private val furnitureRowsByObj: Map<Int, Int> by lazy {
        val out = HashMap<Int, Int>()
        for ((key, row) in furnitureRows) out.merge(key.first, row) { a, b -> minOf(a, b) }
        out
    }

    private fun furnitureRow(option: Option): Int? {
        val obj = ConstructionObjs.byName[option.icon]?.id ?: return null
        return furnitureRows[obj to option.name] ?: furnitureRowsByObj[obj]
    }

    private fun ProtectedAccess.carriesFlatpack(furniture: Option): Boolean =
        furniture.flatpack?.let { PohFlatpackObjs.byName[it] }?.let { invTotal(inv, it) > 0 } ==
            true

    /** "Plank: 2" style lines, green when carried and red when not (as the OSRS menu shows). */
    private fun ProtectedAccess.materialLines(furniture: Option): List<String> {
        val lines = ArrayList<String>()
        for ((name, count) in furniture.materials) {
            val type = alternatives(name).first()
            lines += colour("${objTypes[type].name}: $count", carried(name) >= count)
        }
        if (furniture.nails > 0) {
            lines += colour("Nails: ${furniture.nails}", nailCount() >= furniture.nails)
        }
        return lines
    }

    private fun colour(text: String, ok: Boolean): String =
        if (ok) "<col=00ff00>$text</col>" else "<col=ff0000>$text</col>"

    /**
     * A material may name alternatives, "a|b" (the KQ head takes the stuffed head or the stuffed
     * tattered head, Wiki "Kalphite Queen head (mounted)"): any one carried counts.
     */
    private fun alternatives(name: String): List<ObjType> = name.split('|').map { ConstructionObjs.byName.getValue(it) }

    private fun ProtectedAccess.carried(name: String): Int = alternatives(name).maxOf { invTotal(inv, it) }

    private fun ProtectedAccess.nailCount(): Int =
        ConstructionData.nails.sumOf { invTotal(inv, ConstructionObjs.byName.getValue(it)) }

    private fun ProtectedAccess.hasMaterials(furniture: Option): Boolean =
        furniture.materials.all { (name, count) -> carried(name) >= count } &&
            nailCount() >= furniture.nails &&
            (!needsWateringCan(furniture) || hasWateringCan())

    /**
     * Wiki "Bagged plant 1": "The player must have a filled watering can in their inventory to
     * plant it"; "Big Tree space" etc.: "A watering can with at least 1 dose is required." The
     * garden's trees and plants (built from the cache's poh_sapling_* bagged plants). The formal and
     * superior gardens' builds come from [WATERING_CAN_BUILDS]. The Wiki doesn't say a dose is
     * used, so none is.
     */
    private fun needsWateringCan(furniture: Option): Boolean =
        (furniture.room == "garden" && furniture.materials.any { it.first.startsWith("poh_sapling_") }) ||
            WATERING_CAN_BUILDS[furniture.room]?.get(furniture.group)?.let { tiers ->
                tiers.isEmpty() || furniture.tier in tiers
            } == true

    /**
     * Room → hotspot group → tiers (empty: every tier) whose Wiki recipe needs a watering can with
     * at least 1 dose. Builds not listed (pools, fences, benches, centrepieces, the tip jar, the
     * obelisk) list only a saw and hammer on the Wiki and need none.
     * - Formal garden: Wiki "Formal garden" Hedging footnote "A watering can with at least 1 dose
     *   is required." (group 2, the bagged hedges; "Fancy hedge" Recipe tools = Watering can) and
     *   Big/Small plant footnote "A watering can with at least 1 dose is required for placing
     *   bagged plants" (groups 3-6; "Bagged sunflower": "The player must have a filled watering
     *   can in their inventory to plant it").
     * - Superior garden: Wiki "Superior garden" Teleport footnote "The spirit tree, fairy ring, and
     *   spirit tree & fairy ring require a watering can with at least 1 dose." (group 0 tiers 1-3,
     *   not the obelisk, whose Recipe tools = Saw, Hammer); Topiary footnote (group 1; "Topiary
     *   bush" tools = Watering can); Theme footnote on the Materials header (group 3, all three
     *   themes; "Zen theme", "Otherworldly theme", "Volcanic theme" tools = Watering can).
     */
    private val WATERING_CAN_BUILDS: Map<String, Map<Int, Set<Int>>> =
        mapOf(
            "formal" to (2..6).associateWith { emptySet() },
            "superior" to mapOf(0 to setOf(1, 2, 3), 1 to emptySet(), 3 to emptySet()),
        )

    /**
     * By room and group (rsmod-backlog#1179): trees and plants are planted (the garden's saplings, the formal
     * garden's bagged hedges and plants: Wiki "Bagged sunflower": "to plant it", the superior garden's spirit
     * tree and spirit tree & fairy ring); the fairy ring alone, topiary and the themes are built.
     */
    private fun wateringCanVerb(furniture: Option): String =
        when (furniture.room) {
            "garden", "formal" -> "plant"
            "superior" -> if (furniture.group == 0 && furniture.tier != 2) "plant" else "build"
            else -> "build"
        }

    private fun ProtectedAccess.hasWateringCan(): Boolean =
        ConstructionObjs.watering_cans.any { invTotal(inv, it) > 0 }

    private fun ProtectedAccess.canBuild(furniture: Option, flatpack: Boolean = false): Boolean {
        if (player.farmingLvl < farmingNeeded(furniture)) {
            mes("You need a Farming level of ${farmingNeeded(furniture)} to build that.")
            return false
        }
        if (player.constructionLvl < furniture.level) {
            mes("You need a Construction level of ${furniture.level} to build that.")
            return false
        }
        val hasTools =
            player.hasTool(ConstructionObjs.hammer) && player.hasTool(ConstructionObjs.saw)
        if (!hasTools) {
            mes("You need a hammer and a saw to build furniture.")
            return false
        }
        if (flatpack) return true
        if (needsWateringCan(furniture) && !hasWateringCan()) {
            mes("You need a filled watering can to ${wateringCanVerb(furniture)} that.") // Authored (not Wiki).
            return false
        }
        if (
            !furniture.materials.all { (name, count) -> carried(name) >= count }
        ) {
            mes("You don't have the materials to build that.")
            return false
        }
        if (nailCount() < furniture.nails) {
            mes("You need ${furniture.nails} nails to build that.")
            return false
        }
        return true
    }

    private fun ProtectedAccess.consumeMaterials(furniture: Option) {
        for ((name, count) in furniture.materials) {
            val options = alternatives(name)
            invDel(inv, options.firstOrNull { invTotal(inv, it) >= count } ?: options.first(), count)
        }
        var nails = furniture.nails
        for (name in ConstructionData.nails) {
            if (nails == 0) break
            val type = ConstructionObjs.byName.getValue(name)
            val used = minOf(nails, invTotal(inv, type))
            if (used > 0) {
                invDel(inv, type, used)
                nails -= used
            }
        }
    }

    private suspend fun ProtectedAccess.removeFurniture(loc: BoundLocInfo) {
        val house = houses[player.uid.packed]
        if (house == null || !house.buildMode) {
            mes("You can only remove furniture in your own house in building mode.")
            return
        }
        val tile = house.tiles[loc.coords to loc.layer]
        val placed = tile?.let { t -> house.rooms.firstOrNull { it.slot == t.slot } }
        val built =
            if (tile == null || placed == null) null
            else
                option(
                    placed.room.key,
                    tile.group,
                    tier(player, tile.slot, placed.room.key, tile.group),
                )
        if (tile == null || placed == null || built == null) {
            logger.warn {
                "Remove: no built furniture for ${loc.id} at ${loc.coords} layer ${loc.layer}"
            }
            mes("There's nothing here you can remove.") // Authored (not Wiki).
            return
        }
        // The treasure chest's coins would be lost with it.
        if (
            placed.room.key == "treasure" &&
                tile.group == TREASURE_GROUP &&
                player.vars[ConstructionVarps.treasure_coins] > 0
        ) {
            mes("You should take the treasure out of the chest first.") // Authored (not Wiki).
            return
        }
        var confirmed = false
        startDialogue {
            confirmed =
                choice2("Yes, remove it.", true, "No, keep it.", false, title = "Really remove it?")
        }
        if (!confirmed) return
        anim(ConstructionSeqs.build)
        setTier(player, tile.slot, placed.room.key, tile.group, 0)
        placeGroup(house, tile.slot, tile.group, null)
        mes("You remove the ${built.name.lowercase()}.")
    }

    private companion object {
        const val PERMANENT = Int.MAX_VALUE
        /** Clientscript `questdisplay`. */
        const val QUEST_DISPLAY_SCRIPT = 5997
        /** The treasure room's treasure space (its chest holds coins). */
        const val TREASURE_GROUP = 0
        const val NOT_IN_HOUSE = "You can only do that in your own house." // Authored (not Wiki).
        /** The rev 243 build menu's rows (enum 1461: slots 1..31; the list scrolls). */
        const val MENU_ENTRIES = 31
        /** `furniture` dbtable columns. */
        const val FURNITURE_MODEL_OBJ = 0
        const val FURNITURE_NAME = 1
        /** Portal room hotspot groups 3-5 are its three portal frames. */
        const val FIRST_PORTAL_GROUP = 3
        const val PORTALS = 3
        /** Destinations (3 bits per portal) sit above the room's furniture bits (< 16). */
        const val PORTAL_SHIFT = 16
        val EDGE_NAMES = listOf("north", "east", "south", "west")
        /**
         * (room, group)s built tier by tier: the superior garden's pools (Wiki "Superior garden").
         */
        val UPGRADE_GROUPS = setOf("superior" to 2)
        val NON_CHAIN_UPGRADE_ROOMS = setOf("hall", "gallery")
    }
}

private const val TELEPORT_DELAY = 3

/** The cape's Teleport sub-menu (cache isubop3 of skillcape_construction), in order. */
private val CAPE_DESTINATIONS =
    listOf(
        "Home",
        "Rimmington",
        "Taverley",
        "Pollnivneach",
        "Hosidius",
        "Aldarin",
        "Rellekka",
        "Brimhaven",
        "Yanille",
        "Prifddinas",
    )
private const val CAPE_HOME_INSIDE = -1
/**
 * The worn "Teleport" op (If3Button op 3: op 1 Remove, op 2 Boost, op 3 Teleport, op 4 Tele to
 * POH).
 */
private const val CAPE_TELEPORT_OP = 3
private const val TELEPORT_SPOT_HEIGHT = 92

/** Beside the Rimmington house portal (the tablet's "Outside"). */

/** The cache's second level requirement on some furniture (the POH spirit trees: Farming 83). */
private fun farmingNeeded(furniture: Option): Int =
    if (furniture.name.startsWith("Spirit tree", ignoreCase = true)) SPIRIT_TREE_FARMING else 0

private const val SPIRIT_TREE_FARMING = 83

/**
 * Hotspot groups whose hotspot loc is the room's wall: the chapel's window spaces are the only loc
 * on their tiles (wall shape 0 in the template scan), so outside building mode an unbuilt one stays
 * (as it did before it was buildable) rather than leaving a hole in the wall. What OSRS shows there
 * outside building mode is unsourced.
 */
private val WALL_SPOTS = setOf("chapel" to 3)

/** The bedroom's bed space (poh_room hotspot 0). */
private const val BED_GROUP = 0

/* Floors (slot floor varps) and their region levels. */
private const val GROUND = 0
private const val UPSTAIRS = 1
private const val BASEMENT = 2
private const val FLOOR_SLOTS_PER_VARP = 15

private fun planeOf(floor: Int): Int =
    when (floor) {
        UPSTAIRS -> 2
        BASEMENT -> 0
        else -> 1
    }

private fun floorOfPlane(level: Int): Int =
    when (level) {
        2 -> UPSTAIRS
        0 -> BASEMENT
        else -> GROUND
    }

private fun floorAbove(floor: Int): Int? =
    when (floor) {
        BASEMENT -> GROUND
        GROUND -> UPSTAIRS
        else -> null
    }

private fun floorBelow(floor: Int): Int? =
    when (floor) {
        UPSTAIRS -> GROUND
        GROUND -> BASEMENT
        else -> null
    }

private val DUNGEON_ROOMS = setOf("oubliette", "corridor", "junction", "dstairs", "treasure")
private val GARDENS = setOf("garden", "superior", "menagerie_out", "formal")

private fun roomFitsFloor(room: Room, floor: Int): Boolean =
    when (floor) {
        BASEMENT -> room.key in DUNGEON_ROOMS
        UPSTAIRS -> room.key !in DUNGEON_ROOMS && room.key !in GARDENS
        else -> room.key !in DUNGEON_ROOMS
    }

/** The stairs space: group 0 of the halls and the dungeon stairs room, on its "_stairs_up" tile. */
private const val STAIRS_GROUP = 0
private const val STAIRS_SUFFIX = "_stairs_up"

/** Built stairs -> the loc at their other end (spiral stairs are the same both ways). */
private val STAIRS_TOPS =
    mapOf(
        "poh_stairs_3" to "poh_stairstop_3",
        "poh_stairs_4" to "poh_stairstop_4",
        "poh_stairs_5" to "poh_stairstop_5",
    )
private val SPIRALS = setOf("poh_spiralstairs", "poh_spiralstairs_2")

private val MENAGERIES = setOf("menagerie", "menagerie_out")

/** The menagerie's pet house space (poh_room hotspot 0). */
private const val PET_HOUSE_GROUP = 0

/** A group's rows minus same-name rows after the first (trophy mount upgrades). */
internal fun withoutVariants(
    options: List<ConstructionData.Option>
): List<ConstructionData.Option> {
    val seen = HashSet<String>()
    return options.sortedBy { it.tier }.filter { seen.add(it.name) }
}
