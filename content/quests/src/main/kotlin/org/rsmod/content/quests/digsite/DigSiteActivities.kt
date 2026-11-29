package org.rsmod.content.quests.digsite

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.digsite.DigSite.Companion.BLOWN
import org.rsmod.content.quests.digsite.DigSite.Companion.B_POURED
import org.rsmod.content.quests.digsite.DigSite.Companion.B_SHAFTS
import org.rsmod.content.quests.digsite.DigSite.Companion.COMPLETE
import org.rsmod.content.quests.digsite.DigSite.Companion.HERBLORE_LEVEL
import org.rsmod.content.quests.digsite.DigSite.Companion.PASSED_1
import org.rsmod.content.quests.digsite.DigSite.Companion.PASSED_2
import org.rsmod.content.quests.digsite.DigSite.Companion.PASSED_3
import org.rsmod.content.quests.digsite.DigSite.Companion.TEDDY_RETURNED
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Dig Site's places and side content (see [DigSite] for the stages): the Exam Centre cupboards,
 * bookcase and sacks, the teddy's bush, panning (tea for the panning guide, the panning points and
 * searching the tray), the specimen trays, digging the soil (training / level 1-3 digs by where the
 * player stands, Wiki Soil), the barrel and chest of chemicals, mixing the compound, the two
 * winches and the dungeon, the bricks and the stone tablet.
 *
 * The dungeon has two copies in the rev 243 map: z 9810-9834 with the bricks (`digblastbrick`
 * 3378,9824 and the rock piles) and z 9746-9770 without them, where Doug and the item spawns are. The
 * west winch leads to the bricked copy until the explosion (stage 8) and to the open one after; the
 * north-east winch always leads to Doug's chamber (open copy; walled off from the rest). Landing
 * tiles are from a terrain + loc decode of the map.
 *
 * Simplified: dig finds, the specimen tray and the panning tray use the Wiki drop rates, with
 * authored find messages; the training digs need only a trowel; a dig with a missing certificate
 * gets the workman's "appropriate exam level" line; a rope tied to a winch stays in your pack (Wiki
 * Digsite Dungeon: not consumed); the chest gives powder whenever you carry none; dropping the
 * chemicals doesn't explode (the cache has no drop trigger for them); the cupboard, sacks and bushes
 * say "nothing of interest" when there's nothing to give (authored).
 */
class DigSiteActivities
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        // The Exam Centre.
        for ((index, shut) in DigLocs.cupboards_shut.withIndex()) {
            val open = DigLocs.cupboards_open[index]
            bindLoc(shut, "Open") { locRepo.change(it, open, CUPBOARD_TICKS) }
            bindLoc(open, "Search") { searchCupboard(it) }
            bindLoc(open, "Close") { locRepo.change(it, shut, 1) }
        }
        bindLoc(DigLocs.bookcase, "Search") { digSection(null, DigDialogues.quest, "Searching the bookcases") }
        bindLoc(DigLocs.sacks, "Search") { searchSacks() }

        // The teddy, panning and the specimen trays.
        bindLoc(DigLocs.teddy_bush, "Search") { searchTeddyBush() }
        bindLoc(DigLocs.bush, "Search") { mes(NOTHING_OF_INTEREST) }
        bindLoc(DigLocs.panning_point, "Pan") { pan() }
        onHeldOpLabel(objTypes, DigObjs.tray_mud, "Search") { searchTray() }
        onHeldOpLabel(objTypes, DigObjs.tray_gold, "Search") { searchTray() }
        onHeldOpLabel(objTypes, DigObjs.tray_empty, "Search") { mes("The tray is empty.") }
        bindLoc(DigLocs.specimen_tray, "Search") { searchSpecimenTray() }
        bindLocU(DigLocs.specimen_tray, DigObjs.trowel) { workmanSays("Using a trowel on the specimen tray") }

        // Digging.
        for (soil in DigLocs.soils) {
            bindLocU(soil, DigObjs.trowel) { useTrowel() }
            bindLocU(soil, DigObjs.rockpick) { useRockPick() }
            bindLocU(soil, DigObjs.specimen_brush) { workmanSays("Using a specimen brush on soil") }
            bindLocU(soil, DigObjs.spade) { workmanSays("Digging with a spade in soil") }
        }

        // The chemicals.
        bindLoc(DigLocs.barrel, "Open") { digSection(null, DigDialogues.quest, "Opening the barrel") }
        bindLoc(DigLocs.barrel, "Search") { digSection(null, DigDialogues.quest, "Searching the barrel") }
        bindLocU(DigLocs.barrel, DigObjs.trowel) { openBarrel() }
        bindLoc(DigLocs.barrel_open, "Search") { digSection(null, DigDialogues.quest, "Searching the barrel (2)") }
        bindLocU(DigLocs.barrel_open, DigObjs.vial) { fillVial() }
        bindLoc(DigLocs.chest_closed, "Open") { openChest(it) }
        bindLocU(DigLocs.chest_closed, DigObjs.chest_key) { openChest(it.loc) }
        bindLoc(DigLocs.chest_open, "Search") { searchChest() }
        bindLoc(DigLocs.chest_open, "Close") { locRepo.change(it, DigLocs.chest_closed, 1) }
        bindHeldU(DigObjs.pestle, DigObjs.charcoal) { grindCharcoal() }
        bindHeldU(DigObjs.nitroglycerin, DigObjs.ammonium_nitrate) { mixNitrate() }
        bindHeldU(DigObjs.mixed_chemicals, DigObjs.ground_charcoal) { mixCharcoal() }
        bindHeldU(DigObjs.mixed_charcoal, DigObjs.arcenia_root) { mixRoot() }

        // The winches and the dungeon.
        bindLoc(DigLocs.winch_west, "Operate") { operateWinch(west = true) }
        bindLoc(DigLocs.winch_north, "Operate") { operateWinch(west = false) }
        bindLocU(DigLocs.winch_west, DigObjs.rope) { tieRope(west = true) }
        bindLocU(DigLocs.winch_north, DigObjs.rope) { tieRope(west = false) }
        bindLoc(DigLocs.rope_west, "Climb-up") { telejumpFree(WEST_WINCH_TOP) }
        bindLoc(DigLocs.rope_north, "Climb-up") { telejumpFree(NORTH_WINCH_TOP) }
        bindLoc(DigLocs.bricks, "Search") { digSection(null, DigDialogues.quest, "Searching the bricks") }
        bindLocU(DigLocs.bricks, DigObjs.compound) { pourCompound() }
        bindLocU(DigLocs.bricks, DigObjs.tinderbox) { lightCompound() }
        bindLocU(DigLocs.bricks, DigObjs.rockpick) { digSection(null, DigDialogues.quest, "Using a rock pick on the bricks") }
        for (pickaxe in DigObjs.pickaxes) {
            bindLocU(DigLocs.bricks, pickaxe) { digSection(null, DigDialogues.quest, "Using a pickaxe on the bricks") }
        }
        bindLoc(DigLocs.tablet, "Take") { takeTablet() }

        // Reading.
        onHeldOpLabel(objTypes, DigObjs.invitation, "Read") { digSection(null, DigDialogues.quest, "Reading the invitation") }
        onHeldOpLabel(objTypes, DigObjs.tablet, "Read") { digSection(null, DigDialogues.quest, "Reading the stone tablet") }
    }

    /* Binding helpers (duplicate binds crash boot: skip what another script already owns). */

    private fun ScriptContext.bindLoc(loc: LocType, label: String, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label, action)
    }

    private fun ScriptContext.bindLocU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(LocUEvents.Op) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj, action)
    }

    private fun ScriptContext.bindHeldU(first: ObjType, second: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val type = HeldUEvents.Type::class.java
        if (eventBus.isClaimed(type, EventBus.composeLongKey(first.id, second.id))) return
        if (eventBus.isClaimed(type, EventBus.composeLongKey(second.id, first.id))) return
        onOpHeldU(first, second) { action() }
    }

    /* The Exam Centre */

    private suspend fun ProtectedAccess.searchCupboard(loc: BoundLocInfo) {
        // Wiki: the north wall cupboard holds the rock pick, the south wall one the specimen jar.
        val north = loc.coords.z >= CUPBOARD_NORTH_Z
        val obj = if (north) DigObjs.rockpick else DigObjs.specimen_jar
        if (carries(obj)) return mes(NOTHING_OF_INTEREST)
        player.invAddOrDrop(objRepo, obj)
        digSection(null, DigDialogues.quest, if (north) "Searching the north cupboard" else "Searching the south cupboard")
    }

    private fun ProtectedAccess.searchSacks() {
        if (carries(DigObjs.specimen_jar)) return mes(NOTHING_OF_INTEREST)
        player.invAddOrDrop(objRepo, DigObjs.specimen_jar)
        mes("You find a specimen jar.") // Wiki cupboard box text.
    }

    /* The teddy */

    private suspend fun ProtectedAccess.searchTeddyBush() {
        if (vars[DigVarBits.teddy] >= TEDDY_RETURNED || digOwns(DigObjs.teddy) || digStage >= COMPLETE) {
            return mes(NOTHING_OF_INTEREST)
        }
        player.invAddOrDrop(objRepo, DigObjs.teddy)
        digSection(null, DigDialogues.quest, "Searching the bush for the teddy")
    }

    /* Panning */

    private suspend fun ProtectedAccess.pan() {
        if (vars[DigVarBits.tea] != 1) {
            digSection(nearest(DigNpcs.panning_guide), DigDialogues.panning_guide, "Trying to pan before getting permission")
            return
        }
        if (carries(DigObjs.tray_mud) || carries(DigObjs.tray_gold)) {
            digSection(null, DigDialogues.quest, "Attempting to pan with a full tray")
            return
        }
        if (!carries(DigObjs.tray_empty)) return mes("You need a panning tray to pan here.") // Authored.
        anim(DigSeqs.panning)
        delay(PAN_TICKS)
        if (!carries(DigObjs.tray_empty)) return
        invReplace(inv, DigObjs.tray_empty, 1, DigObjs.tray_mud)
        // Wiki: panning gives 2 Fishing and 2 Mining XP.
        statAdvance(stats.fishing, PAN_XP * xpMods.get(player, stats.fishing))
        statAdvance(stats.mining, PAN_XP * xpMods.get(player, stats.mining))
        mes("You lift the full tray from the water.") // Authored.
    }

    private suspend fun ProtectedAccess.searchTray() {
        val tray = if (carries(DigObjs.tray_mud)) DigObjs.tray_mud else DigObjs.tray_gold
        if (!carries(tray)) return
        invReplace(inv, tray, 1, DigObjs.tray_empty)
        val cupWanted =
            digStage < COMPLETE && !digOwns(DigObjs.special_cup) && !digBit(DigSite.B_ORANGE_DONE)
        val find = roll(panningFinds) { it.obj.id != DigObjs.special_cup.id || cupWanted }
        when {
            find == null -> mes("The tray contains only plain mud.") // Authored.
            find.obj.id == DigObjs.special_cup.id -> {
                player.invAddOrDrop(objRepo, DigObjs.special_cup)
                digSection(null, DigDialogues.quest, "Finding the cup")
            }
            else -> give(find)
        }
    }

    /* The specimen trays */

    private suspend fun ProtectedAccess.searchSpecimenTray() {
        if (!carries(DigObjs.specimen_jar)) {
            workmanSays("Trying to search the specimen tray without a specimen jar")
            return
        }
        anim(DigSeqs.brush)
        delay(DIG_TICKS)
        statAdvance(stats.mining, TRAY_XP * xpMods.get(player, stats.mining))
        val find = roll(trayFinds) { true }
        if (find == null) mes(FOUND_NOTHING) else give(find)
    }

    /* Digging (Wiki Soil: the dig is decided by where the player stands) */

    private suspend fun ProtectedAccess.useTrowel() {
        val level = digLevel(player.coords) ?: return mes(NOTHING_HAPPENS)
        when (level) {
            LEVEL_2 -> workmanSays("Using a trowel on soil in a level 2 site")
            TRAINING -> dig(level, DigSeqs.trowel)
            LEVEL_1 -> {
                if (digStage < PASSED_1) return wrongLevel()
                if (invTotal(worn, DigObjs.leather_gloves) == 0) {
                    return workmanSays("Using a trowel on soil in a level 1 site without wearing leather gloves")
                }
                if (invTotal(worn, DigObjs.leather_boots) == 0) {
                    return workmanSays("Using a trowel on soil in a level 1 site while wearing leather gloves but not leather boots")
                }
                dig(level, DigSeqs.trowel)
            }
            else -> {
                if (digStage < PASSED_3) return wrongLevel()
                if (!carries(DigObjs.specimen_brush) || !carries(DigObjs.specimen_jar)) {
                    return mes("You need a specimen brush and a specimen jar to dig here.") // Authored.
                }
                dig(level, DigSeqs.trowel)
            }
        }
    }

    private suspend fun ProtectedAccess.useRockPick() {
        val level = digLevel(player.coords) ?: return mes(NOTHING_HAPPENS)
        when (level) {
            LEVEL_2 -> if (digStage < PASSED_2) wrongLevel() else dig(LEVEL_2, DigSeqs.rockpick)
            else -> workmanSays("Using a rock pick on a level 1 or 3 site")
        }
    }

    /** The workman's Wiki answer to "Can I dig around here?" (no certificate for this site yet). */
    private suspend fun ProtectedAccess.wrongLevel() {
        val line = Node.Line(WORKMAN, "You can only use a site you have the appropriate exam level for.")
        digNodes(nearest(DigNpcs.workman1, DigNpcs.workman3, DigNpcs.workman4), listOf(line))
    }

    private suspend fun ProtectedAccess.dig(level: Int, seq: SeqType) {
        anim(seq)
        delay(DIG_TICKS)
        statAdvance(stats.mining, (DIG_XP_BASE + level) * xpMods.get(player, stats.mining))
        val talismanWanted =
            level == LEVEL_3 && digStage == PASSED_3 && vars[DigVarBits.expert_letter] == 0 &&
                !digOwns(DigObjs.talisman)
        val table =
            when (level) {
                TRAINING -> trainingFinds
                LEVEL_1 -> levelOneFinds
                LEVEL_2 -> levelTwoFinds
                else -> levelThreeFinds
            }
        val find = roll(table) { true }
        when {
            find == null -> mes(FOUND_NOTHING)
            find.obj.id == DigObjs.talisman.id && talismanWanted -> {
                player.invAddOrDrop(objRepo, DigObjs.talisman)
                digSection(null, DigDialogues.quest, "Digging up the talisman")
            }
            // Wiki: the talisman's share becomes 10 coins once it's found.
            find.obj.id == DigObjs.talisman.id -> give(Find(DigObjs.coins, 1, TALISMAN_COINS, TALISMAN_COINS))
            else -> give(find)
        }
    }

    private fun digLevel(coords: CoordGrid): Int? {
        if (coords.level != 0) return null
        val (x, z) = coords.x to coords.z
        fun inside(x0: Int, z0: Int, x1: Int, z1: Int) = x in x0..x1 && z in z0..z1
        return when {
            inside(3350, 3404, 3358, 3413) || inside(3370, 3437, 3378, 3443) -> LEVEL_3
            inside(3350, 3424, 3364, 3431) || inside(3350, 3415, 3356, 3419) || inside(3367, 3423, 3373, 3431) -> LEVEL_2
            inside(3367, 3403, 3373, 3415) || inside(3360, 3402, 3364, 3415) -> LEVEL_1
            inside(3367, 3397, 3373, 3401) || inside(3352, 3396, 3358, 3401) -> TRAINING
            else -> null
        }
    }

    /* The barrel and the chest */

    private suspend fun ProtectedAccess.openBarrel() {
        setDigVar(DigVarBits.barrel, 1)
        digSection(null, DigDialogues.quest, "Using a trowel on the barrel")
    }

    private suspend fun ProtectedAccess.fillVial() {
        if (!carries(DigObjs.vial)) return
        invReplace(inv, DigObjs.vial, 1, DigObjs.liquid)
        setDigVar(DigVarBits.barrel, 0)
        digSection(null, DigDialogues.quest, "Using a vial on the barrel")
    }

    private fun ProtectedAccess.openChest(loc: BoundLocInfo) {
        if (!carries(DigObjs.chest_key)) return mes("The chest is locked.") // Authored.
        locRepo.change(loc, DigLocs.chest_open, CHEST_TICKS)
    }

    private suspend fun ProtectedAccess.searchChest() {
        if (carries(DigObjs.powder)) return mes(NOTHING_OF_INTEREST)
        player.invAddOrDrop(objRepo, DigObjs.powder)
        digSection(null, DigDialogues.quest, "Searching the chest")
    }

    /* Mixing the compound (Wiki: 2, 2.5 and 7.5 Herblore XP; the last needs 10 Herblore) */

    private fun ProtectedAccess.grindCharcoal() {
        invReplace(inv, DigObjs.charcoal, 1, DigObjs.ground_charcoal)
        mes("You grind the charcoal to a powder.") // Authored.
    }

    private fun ProtectedAccess.mixNitrate() {
        invDel(inv, DigObjs.ammonium_nitrate)
        invReplace(inv, DigObjs.nitroglycerin, 1, DigObjs.mixed_chemicals)
        statAdvance(stats.herblore, MIX_XP_1 * xpMods.get(player, stats.herblore))
        mes("You mix the nitrate powder into the liquid.") // Authored.
    }

    private fun ProtectedAccess.mixCharcoal() {
        invDel(inv, DigObjs.ground_charcoal)
        invReplace(inv, DigObjs.mixed_chemicals, 1, DigObjs.mixed_charcoal)
        statAdvance(stats.herblore, MIX_XP_2 * xpMods.get(player, stats.herblore))
        mes("You mix the charcoal into the liquid.") // Authored.
    }

    private suspend fun ProtectedAccess.mixRoot() {
        if (stat(stats.herblore) < HERBLORE_LEVEL) {
            return mes("You need a Herblore level of $HERBLORE_LEVEL to do that.") // Authored.
        }
        invDel(inv, DigObjs.arcenia_root)
        invReplace(inv, DigObjs.mixed_charcoal, 1, DigObjs.compound)
        statAdvance(stats.herblore, MIX_XP_3 * xpMods.get(player, stats.herblore))
        digSection(null, DigDialogues.quest, "Adding the arcenia root to the mixed chemicals")
    }

    /* The winches */

    private suspend fun ProtectedAccess.operateWinch(west: Boolean) {
        if (!digBit(B_SHAFTS) && digStage < COMPLETE) {
            workmanSays("Trying to use the western winch before getting permission")
            return
        }
        val roped = vars[if (west) DigVarBits.winch_west else DigVarBits.winch_north] == 1
        val agile = stat(stats.agility) >= DigSite.AGILITY_LEVEL
        anim(DigSeqs.winch)
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "Before using a rope:" to { !roped },
                        "After using a rope:" to { roped },
                        "Without 10 Agility:" to { !agile },
                        "With 10 Agility:" to { agile },
                    ),
            )
        digSection(null, DigDialogues.quest, "Operating the winch", hooks)
        if (!roped || !agile) return
        statAdvance(stats.agility, WINCH_XP * xpMods.get(player, stats.agility))
        // A tablet lost after the explosion can be taken again.
        if (digStage == BLOWN && !digOwns(DigObjs.tablet)) setDigVar(DigVarBits.tablet, 0)
        val dest =
            when {
                !west -> NORTH_CHAMBER
                digStage >= BLOWN -> WEST_CHAMBER_OPEN
                else -> WEST_CHAMBER_BRICKED
            }
        telejumpFree(dest)
    }

    private suspend fun ProtectedAccess.tieRope(west: Boolean) {
        val varbit = if (west) DigVarBits.winch_west else DigVarBits.winch_north
        if (vars[varbit] == 1) return mes(NOTHING_HAPPENS)
        setDigVar(varbit, 1)
        digSection(null, DigDialogues.quest, "Using a rope on the winch")
    }

    /* The bricks and the tablet */

    private suspend fun ProtectedAccess.pourCompound() {
        if (digStage != PASSED_3 || digBit(B_POURED) || !carries(DigObjs.compound)) return mes(NOTHING_HAPPENS)
        invDel(inv, DigObjs.compound)
        setDigBit(B_POURED)
        digSection(null, DigDialogues.quest, "Spreading the mixture")
    }

    private suspend fun ProtectedAccess.lightCompound() {
        if (!digBit(B_POURED) || digStage != PASSED_3) {
            // Wiki: an overhead line, not a chat box.
            val line =
                DigDialogues.quest.section("Using a tinderbox on the bricks before pouring the mixture on them")
                    .filterIsInstance<Node.Line>()
                    .firstOrNull()
            if (line != null) say(line.text)
            return
        }
        val nodes = DigDialogues.quest.section("Lighting the mixture")
        // The Wiki's {{qact}} (not in the converted file): the player runs to the dungeon entrance.
        val run = nodes.indexOfFirst { it is Node.Line && it.text.startsWith("Wow,") }.takeIf { it > 0 } ?: nodes.size
        digNodes(null, nodes.take(run))
        setDigBit(B_POURED, on = false)
        setDigStage(BLOWN)
        telejumpFree(WEST_CHAMBER_OPEN)
        if (run < nodes.size) digNodes(null, nodes.drop(run))
    }

    private fun ProtectedAccess.takeTablet() {
        if (digStage != BLOWN || digOwns(DigObjs.tablet)) return mes(NOTHING_HAPPENS)
        player.invAddOrDrop(objRepo, DigObjs.tablet)
        setDigVar(DigVarBits.tablet, 1)
    }

    /* Helpers */

    /** A digsite workman's line: the nearest one says it (his chathead when none is around). */
    private suspend fun ProtectedAccess.workmanSays(title: String) {
        digSection(nearest(DigNpcs.workman1, DigNpcs.workman3, DigNpcs.workman4), DigDialogues.workman, title)
    }

    private fun ProtectedAccess.nearest(vararg types: NpcType): Npc? {
        val here = player.coords
        val ids = types.map { it.id }
        return npcRepo.findAll(ZoneKey.from(here), NPC_ZONE_RADIUS)
            .filter { it.type.id in ids && it.coords.level == here.level }
            .filter { it.coords.chebyshevDistance(here) <= NPC_REACH }
            .minByOrNull { it.coords.chebyshevDistance(here) }
    }

    private fun ProtectedAccess.give(find: Find) {
        val count = if (find.max > find.min) random.of(find.min, find.max) else find.min
        player.invAddOrDrop(objRepo, find.obj, count)
        val name = objTypes[find.obj].name.lowercase()
        val article =
            when {
                count > 1 || name.endsWith("s") -> "some"
                name.first() in "aeiou" -> "an"
                else -> "a"
            }
        mes("You find $article $name.") // Authored.
    }

    /** A weighted roll over [table] (weights out of their sum); `null` is the "nothing" share. */
    private fun ProtectedAccess.roll(table: List<Find?>, allowed: (Find) -> Boolean): Find? {
        val weights = table.map { it?.weight ?: 1 }
        var pick = random.of(weights.sum())
        for ((index, weight) in weights.withIndex()) {
            if (pick < weight) return table[index]?.takeIf(allowed)
            pick -= weight
        }
        return null
    }

    private suspend fun ProtectedAccess.telejumpFree(target: CoordGrid) {
        telejump(freeTile(target) ?: target)
        delay(1)
    }

    private fun freeTile(target: CoordGrid): CoordGrid? {
        for (radius in 0..FREE_RADIUS) {
            for (dx in -radius..radius) {
                for (dz in -radius..radius) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != radius) continue
                    val tile = target.translate(dx, dz)
                    if (!collision.isZoneAllocated(tile.x, tile.z, tile.level)) continue
                    if (collision[tile.x, tile.z, tile.level] and BLOCKED == 0) return tile
                }
            }
        }
        return null
    }

    /** One drop-table row: [weight] shares of [obj] x [min]-[max]. */
    private class Find(val obj: ObjType, val weight: Int, val min: Int = 1, val max: Int = 1)

    /* Wiki drop tables ("nothing" rows are `null`, one share each). */

    private val panningFinds: List<Find?> by lazy {
        listOf(
            Find(DigObjs.coins, 4, 1, 10),
            Find(DigObjs.nuggets, 4),
            Find(DigObjs.oyster, 3),
            Find(DigObjs.uncut_opal, 3),
            Find(DigObjs.uncut_jade, 3),
            Find(DigObjs.special_cup, 3),
        ) + List(PAN_NOTHING) { null }
    }

    private val trayFinds: List<Find?> by lazy {
        listOf(
            Find(DigObjs.coins, 1),
            Find(DigObjs.iron_dagger, 1),
            Find(DigObjs.charcoal, 1),
            Find(DigObjs.bones, 2),
            Find(DigObjs.broken_arrow, 1),
            Find(DigObjs.broken_glass, 1),
            Find(DigObjs.ceramic_remains, 1),
            Find(DigObjs.cracked_sample, 1),
        ) + List(2) { null }
    }

    private val trainingFinds: List<Find?> by lazy {
        listOf(
            Find(DigObjs.charcoal, 1),
            Find(DigObjs.coins, 1),
            Find(DigObjs.broken_arrow, 1),
            Find(DigObjs.cracked_sample, 1),
            Find(DigObjs.vase, 1),
        ) + List(8) { null }
    }

    private val levelOneFinds: List<Find?> by lazy {
        listOf(
            DigObjs.buttons,
            DigObjs.vase,
            DigObjs.copper_ore,
            DigObjs.leather_boots,
            DigObjs.opal,
            DigObjs.old_tooth,
            DigObjs.rotten_apple,
            DigObjs.broken_glass,
            DigObjs.rusty_sword,
            DigObjs.bones,
        ).map { Find(it, 1) } + List(2) { null }
    }

    private val levelTwoFinds: List<Find?> by lazy {
        listOf(Find(DigObjs.bones, 2)) +
            listOf(
                DigObjs.damaged_armour,
                DigObjs.leather_boots,
                DigObjs.bowl,
                DigObjs.broken_staff,
                DigObjs.broken_armour,
                DigObjs.uncut_jade,
                DigObjs.broken_glass,
                DigObjs.jug,
                DigObjs.pot,
                DigObjs.clay,
                DigObjs.uncut_opal,
            ).map { Find(it, 1) } + List(3) { null }
    }

    private val levelThreeFinds: List<Find?> by lazy {
        listOf(Find(DigObjs.talisman, 1), Find(DigObjs.coins, 2, TALISMAN_COINS, TALISMAN_COINS)) +
            listOf(
                DigObjs.belt_buckle,
                DigObjs.black_med_helm,
                DigObjs.bones,
                DigObjs.broken_armour,
                DigObjs.broken_arrow,
                DigObjs.broken_staff,
                DigObjs.bronze_spear,
                DigObjs.buttons,
                DigObjs.ceramic_remains,
                DigObjs.clay,
                DigObjs.damaged_armour,
                DigObjs.iron_knife,
                DigObjs.leather_boots,
                DigObjs.needle,
                DigObjs.old_tooth,
                DigObjs.pie_dish,
            ).map { Find(it, 1) } + List(1) { null }
    }

    private companion object {
        const val TRAINING = 0
        const val LEVEL_1 = 1
        const val LEVEL_2 = 2
        const val LEVEL_3 = 3

        const val CUPBOARD_TICKS = 100
        const val CHEST_TICKS = 100
        /** The north wall cupboard (3355,3337); the south one is at z 3332. */
        const val CUPBOARD_NORTH_Z = 3335
        const val PAN_TICKS = 3
        const val DIG_TICKS = 3
        const val PAN_NOTHING = 20
        const val TALISMAN_COINS = 10
        const val PAN_XP = 2.0
        const val TRAY_XP = 0.5
        /** Wiki Soil: training 5, level 1 6, level 2 7, level 3 8 Mining XP. */
        const val DIG_XP_BASE = 5.0
        const val WINCH_XP = 2.0
        const val MIX_XP_1 = 2.0
        const val MIX_XP_2 = 2.5
        const val MIX_XP_3 = 7.5
        const val NPC_ZONE_RADIUS = 2
        const val NPC_REACH = 12
        const val FREE_RADIUS = 4
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        const val WORKMAN = "Digsite workman"
        const val NOTHING_OF_INTEREST = "You find nothing of interest."
        const val NOTHING_HAPPENS = "Nothing interesting happens."
        const val FOUND_NOTHING = "You dig but find nothing."

        /* Positions from the rev 243 map (terrain + loc decode). */
        /** Beside the west winch (3352,3417) and the north-east one (3370,3428). */
        val WEST_WINCH_TOP = CoordGrid(3352, 3416, 0)
        val NORTH_WINCH_TOP = CoordGrid(3370, 3427, 0)
        /** North of the west chamber's rope: the bricked copy (3369,9826) and the open one (3369,9762). */
        val WEST_CHAMBER_BRICKED = CoordGrid(3369, 9827, 0)
        val WEST_CHAMBER_OPEN = CoordGrid(3369, 9763, 0)
        /** North of the rope in Doug's chamber (3352,9752). */
        val NORTH_CHAMBER = CoordGrid(3352, 9753, 0)
    }
}
