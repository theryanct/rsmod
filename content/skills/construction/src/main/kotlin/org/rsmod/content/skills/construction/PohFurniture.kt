package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.MagicSpell
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.poison.curePoison
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.spells.SpellQuestGates
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.struct.StructTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Working POH furniture (Construction PR2 part B, OSRS Wiki):
 * - Larders, kitchen shelves and tool stores: "Search" hands out one of the tier's unlimited items
 *   (Wiki "Larder space", "Shelf space", "Tool space"). Kitchen shelves give the tier's tea cup.
 * - Portal room portals: "Enter" teleports to the portal's city (the magic module's landing tiles).
 *   Directing portals at the teleport focus lives in [Construction] (it saves state).
 * - Superior garden pools (P2a utilities, Wiki "Restoration pool" .. "Ornate rejuvenation pool"):
 *   "Drink" restores, by tier: special attack; + run energy; + prayer; + reduced stats except
 *   Hitpoints; + Hitpoints and cures poison and venom. Boosted stats are left as they are.
 * - Achievement gallery spellbook altars (Wiki "Ancient altar", "Lunar altar", "Dark altar",
 *   "Occult altar"): "Venerate" on the ancient / lunar / dark altar swaps between that spellbook
 *   and the standard one; the occult altar's Venerate offers the other three, and its ops 2-4
 *   (named after a book) switch straight to it. Lunars need Lunar Diplomacy (Ryan 12-08); Ancients
 *   and Arceuus aren't quest-gated.
 * - Superior garden obelisk (Wiki "Obelisk (Construction)"): Activate teleports instantly to a
 *   random Wilderness obelisk; Set destination picks one and Teleport to destination goes there.
 *   The Wiki keeps choosing for the hard Wilderness Diary, which isn't in the game here, so it's
 *   open. Each asks first (the Wiki's warning before a Wilderness teleport).
 * - Portal nexus (Wiki "Portal nexus"): Configuration adds a teleport for 1,000 times its spell's
 *   runes (no xp, the spell's Magic level, no refund on removal) or removes one; Teleport /
 *   Teleport Menu open the real nexus interface (telenexus_teleport) listing the added ones. Marble
 *   holds 4, gilded 8, crystalline 41. The teleports are every cache teleport spell with a fixed
 *   destination (the Wiki's list is 41 of them).
 * - Chapel lamps: "Light" with a tinderbox (incense burners also take a clean marrentill each);
 *   they stay lit. Bone offering on POH altars is Prayer's AltarOffering (gilded-altar rate on
 *   every altar, Ryan's local tweak), so lit burners are cosmetic here.
 */
class PohFurniture
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val statTypes: StatTypeList,
    private val spells: MagicSpellRegistry,
    private val enumTypes: EnumTypeList,
    private val structTypes: StructTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for ((loc, items) in PohFurnitureData.larders) bindOp1(loc) { search("larder", items) }
        for ((loc, items) in PohFurnitureData.shelves) bindOp1(loc) { search("shelves", items) }
        for ((loc, items) in PohFurnitureData.toolStores) bindOp1(loc) {
            search("tool store", items)
        }
        for ((loc, dest) in PohFurnitureData.portals) bindOp1(loc) { enterPortal(dest) }
        for ((unlit, lit) in PohFurnitureData.lamps) bindOp1(unlit) { light(it, unlit, lit) }
        for ((altar, book) in PohAltarLocs.single) {
            if (!isLocOpBound(altar, 1)) onOpLoc1(altar) { venerate(book) }
        }
        for (variant in PohAltarLocs.occult) {
            val ops = locTypes[variant].op
            if (!isLocOpBound(variant, 1)) onOpLoc1(variant) { venerateOccult() }
            for (op in 2..4) {
                val book = BOOKS[ops.getOrNull(op - 1)?.lowercase()] ?: continue
                if (isLocOpBound(variant, op)) continue
                when (op) {
                    2 -> onOpLoc2(variant) { switchBook(book) }
                    3 -> onOpLoc3(variant) { switchBook(book) }
                    else -> onOpLoc4(variant) { switchBook(book) }
                }
            }
        }
        for ((tier, nexus) in PohNexusLocs.nexuses.withIndex()) {
            val slots = NEXUS_SLOTS[tier]
            if (!isLocOpBound(nexus, 1)) onOpLoc1(nexus) { nexusTeleport(tier) }
            if (!isLocOpBound(nexus, 2)) onOpLoc2(nexus) { nexusTeleport(tier) }
            if (!isLocOpBound(nexus, 3)) onOpLoc3(nexus) { nexusConfigure(slots) }
        }
        val obelisk = PohObeliskLocs.obelisk
        if (!isLocOpBound(obelisk, 1))
            onOpLoc1(obelisk) { obeliskTeleport(random.ambient().of(OBELISKS.indices)) }
        if (!isLocOpBound(obelisk, 2)) onOpLoc2(obelisk) { obeliskToDestination() }
        if (!isLocOpBound(obelisk, 3)) onOpLoc3(obelisk) { obeliskSetDestination() }
        for ((tier, pool) in PohPoolLocs.pools.withIndex()) {
            if (!isLocOpBound(pool, 1)) onOpLoc1(pool) { drinkPool(tier + 1) }
        }
    }

    private fun ScriptContext.bindOp1(
        name: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val type = PohFurnitureLocs.byName.getValue(name)
        if (isLocOpBound(type, 1)) return
        onOpLoc1(type) { action(it.loc) }
    }

    private suspend fun ProtectedAccess.search(what: String, items: List<String>) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        val types = items.map { PohFurnitureObjs.byName.getValue(it) }
        val labels = types.map { objTypes[it].name }
        val picked = menu("Take what from the $what?", hotkeys = true, choices = labels + "Nothing")
        val type: ObjType = types.getOrNull(picked) ?: return
        invAdd(inv, type)
    }

    /** Ancient / lunar / dark altar: that book, or back to the standard one if already on it. */
    private fun ProtectedAccess.venerate(book: Spellbook) {
        val current = Spellbook[vars[varbits.spellbook]] ?: Spellbook.Standard
        switchBook(if (current == book) Spellbook.Standard else book)
    }

    private suspend fun ProtectedAccess.venerateOccult() {
        val current = Spellbook[vars[varbits.spellbook]] ?: Spellbook.Standard
        val others = Spellbook.entries.filter { it != current }
        val book =
            choice3(
                BOOK_NAMES.getValue(others[0]),
                others[0],
                BOOK_NAMES.getValue(others[1]),
                others[1],
                BOOK_NAMES.getValue(others[2]),
                others[2],
                title = "Select a spellbook", // Authored title (not Wiki).
            )
        switchBook(book)
    }

    private fun ProtectedAccess.switchBook(book: Spellbook) {
        if ((Spellbook[vars[varbits.spellbook]] ?: Spellbook.Standard) == book) return
        // Ryan 12-08: Lunars are locked until Lunar Diplomacy (cache end state 190).
        if (book == Spellbook.Lunars && vars[PohQuestVarBits.lunar] < LUNAR_DIPLOMACY_COMPLETE) {
            mes("You need to complete Lunar Diplomacy to use the Lunar spellbook.") // Authored.
            return
        }
        // Ryan 12-08 (quest unlocks gated): Ancients are locked until Desert Treasure (stage 15).
        if (book == Spellbook.Ancients && vars[PohQuestVarBits.desert_treasure] < DESERT_TREASURE_COMPLETE) {
            mes("You need to complete Desert Treasure to use the Ancient spellbook.") // Authored.
            return
        }
        VarPlayerIntMapSetter.set(player, varbits.spellbook, book.varValue)
        mes(
            "You feel a change in your magical knowledge: ${BOOK_NAMES.getValue(book).lowercase()} spellbook."
        ) // Authored.
    }

    /** A teleport the nexus can hold: a cache teleport spell with a fixed destination. */
    private class NexusTeleport(val spell: MagicSpell, val obj: Int, val dest: CoordGrid)

    /**
     * Every teleport spell (all four books) whose cache obj has a real spell_telecoord, in obj id
     * order (the saved bit order: keep it stable). Not the house teleport (no coord).
     */
    private val nexusTeleports: List<NexusTeleport> by lazy {
        objTypes.values
            .sortedBy { it.id }
            .mapNotNull { type ->
                val dest = type.paramOrNull(params.spell_telecoord) ?: return@mapNotNull null
                if (dest.x == 0 && dest.z == 0) return@mapNotNull null
                val spell = spells.getObjSpell(type) ?: return@mapNotNull null
                NexusTeleport(spell, type.id, dest)
            }
            .take(NEXUS_BITS)
    }

    private fun ProtectedAccess.nexusBit(i: Int): Boolean {
        val varp = PohNexusVarps.destinations[i / BITS_PER_VARP]
        return (vars[varp] ushr (i % BITS_PER_VARP)) and 1 == 1
    }

    private fun ProtectedAccess.nexusAdded(): List<NexusTeleport> =
        nexusTeleports.filterIndexed { i, _ -> nexusBit(i) }

    private fun ProtectedAccess.setNexusBit(teleport: NexusTeleport, on: Boolean) {
        val i = nexusTeleports.indexOf(teleport)
        val varp = PohNexusVarps.destinations[i / BITS_PER_VARP]
        val bit = 1 shl (i % BITS_PER_VARP)
        val bits = vars[varp]
        VarPlayerIntMapSetter.set(player, varp, if (on) bits or bit else bits and bit.inv())
    }

    /**
     * A nexus destination in the cache's list (enum 1377: key -> struct; param 660 name, 2549 the
     * spell obj, 679 the alternative destination's struct, whose param 659 is its key).
     */
    private class NexusEntry(val key: Int, val altKey: Int?)

    /** [NexusEntry] by spell obj id (the link to [nexusTeleports]). */
    private val nexusEntries: Map<Int, NexusEntry> by lazy {
        val out = HashMap<Int, NexusEntry>()
        val entries = enumTypes[NEXUS_ENUM]?.primitiveMap ?: return@lazy out
        for ((key, struct) in entries) {
            if (key !is Int || struct !is Int || key > NEXUS_MAIN_KEYS) continue
            val params = structTypes[struct]?.paramMap?.primitiveMap ?: continue
            val obj = params[NEXUS_PARAM_OBJ] as? Int ?: continue
            val alt =
                (params[NEXUS_PARAM_ALT] as? Int)?.let {
                    structTypes[it]?.paramMap?.primitiveMap?.get(NEXUS_PARAM_KEY) as? Int
                }
            out[obj] = NexusEntry(key, alt)
        }
        out
    }

    /**
     * Teleport / Teleport Menu: the real nexus interface (telenexus_teleport, Ryan 2026-12-06: so
     * RuneLite's teleport-menu and nexus-map plugins see it). Its onLoad cs2 lists the slots from
     * `poh_nexus_tele_N_temp` (enum 1377 keys) up to the tier's capacity (`poh_nexus_id`); a pick
     * comes back as a resume_pausebutton on the row (mouse) or its key listener (hotkey), sub = the
     * entry's index. Destinations with an alternative (Grand Exchange, Seers', Yanille) get a
     * second list (rows2 / extra_key_listeners), indexed over the entries that have one. The added
     * teleports stay in our saved bitset ([PohNexusVarps.destinations]); the cache's own nexus
     * varps aren't saved, so the temp varbits are filled from it each time it opens.
     */
    private suspend fun ProtectedAccess.nexusTeleport(tier: Int) {
        val listed =
            nexusAdded()
                .mapNotNull { teleport -> nexusEntries[teleport.obj]?.let { teleport to it } }
                .take(NEXUS_SLOTS[tier])
        if (listed.isEmpty()) {
            mes("The portal nexus has no teleports yet. Add some with Configuration.") // Authored.
            return
        }
        for ((i, slot) in PohNexusVarBits.slots.withIndex()) {
            vars[slot] = listed.getOrNull(i)?.second?.key ?: 0
        }
        vars[PohNexusVarBits.nexus_id] = tier + 1
        vars[PohNexusVarBits.left_click] = 0
        ifOpenMainModal(PohNexusInterfaces.teleport)
        val main = listed.indices
        ifSetEvents(PohNexusComponents.rows1, main, IfEvent.PauseButton)
        ifSetEvents(PohNexusComponents.key_listeners, main, IfEvent.PauseButton)
        val withAlt = listed.filter { it.second.altKey != null }
        if (withAlt.isNotEmpty()) {
            ifSetEvents(PohNexusComponents.rows2, withAlt.indices, IfEvent.PauseButton)
            ifSetEvents(
                PohNexusComponents.extra_key_listeners,
                withAlt.indices,
                IfEvent.PauseButton,
            )
        }
        val input = pauseButton()
        val (teleport, dest) =
            when {
                input.isComponentType(PohNexusComponents.rows1) ||
                    input.isComponentType(PohNexusComponents.key_listeners) ->
                    listed.getOrNull(input.subcomponent)?.first?.let { it to it.dest }
                input.isComponentType(PohNexusComponents.rows2) ||
                    input.isComponentType(PohNexusComponents.extra_key_listeners) ->
                    withAlt.getOrNull(input.subcomponent)?.let { (t, entry) ->
                        entry.altKey?.let { NEXUS_ALT_DESTS[it] }?.let { t to it }
                    }
                else -> null
            } ?: return
        ifClose()
        // rsmod-backlog#1035: a teleport added before its quest gate existed stays in its slot and
        // costs nothing; it is refused until the quest is done.
        if (nexusQuestLocked(teleport)) return
        telejump(dest)
    }

    /**
     * Wiki "Portal nexus": "Directing a portal requires the same Magic level and quest requirements
     * (if any) as casting the teleport spell." The spell's own gate ([SpellQuestGates]), so the
     * nexus, the spell and its tablet can't drift apart.
     */
    private fun ProtectedAccess.nexusQuestLocked(teleport: NexusTeleport): Boolean {
        val quest = SpellQuestGates.missingQuest(player, teleport.obj) ?: return false
        mes("You need to complete $quest to use that teleport.") // Authored (not Wiki).
        return true
    }

    private suspend fun ProtectedAccess.nexusConfigure(slots: Int) {
        val add =
            choice3(
                "Add a teleport",
                1,
                "Remove a teleport",
                2,
                "Cancel",
                0,
                title = "Portal nexus",
            ) // Authored.
        when (add) {
            1 -> nexusAdd(slots)
            2 -> {
                val added = nexusAdded()
                if (added.isEmpty()) return
                val picked =
                    menu(
                        "Remove which teleport?",
                        hotkeys = true,
                        choices = added.map { it.spell.nexusName() } + "Cancel",
                    )
                val teleport = added.getOrNull(picked) ?: return
                setNexusBit(teleport, on = false)
                mes("You remove ${teleport.spell.nexusName()} from the portal nexus.") // Authored.
            }
        }
    }

    private suspend fun ProtectedAccess.nexusAdd(slots: Int) {
        val added = nexusAdded()
        if (added.size >= slots) {
            mes("Your portal nexus can't hold any more teleports.") // Authored.
            return
        }
        val free = nexusTeleports.filter { it !in added }
        if (free.isEmpty()) return
        val picked =
            menu(
                "Add which teleport?",
                hotkeys = true,
                choices = free.map { it.spell.nexusName() } + "Cancel",
            )
        val teleport = free.getOrNull(picked) ?: return
        val spell = teleport.spell
        if (player.magicLvl < spell.levelReq) {
            mes("You need a Magic level of ${spell.levelReq} to add that teleport.") // Authored.
            return
        }
        // Before anything is paid (rsmod-backlog#1035): the same quest as casting the spell.
        if (nexusQuestLocked(teleport)) return
        // Wiki: 1,000 times the spell's runes; no staves, combination runes or rune pouch.
        val cost = spell.objReqs.map { it.obj to it.count * NEXUS_CASTS }
        // Ryan 2026-12-06: noted items count too (1,000 bananas for Ape Atoll).
        if (cost.any { (rune, n) -> nexusHave(rune) < n }) {
            mes(
                "You need " +
                    cost.joinToString(", ") { (rune, n) ->
                        "%,d x ${objTypes[rune].name.lowercase()}".format(n)
                    } +
                    "."
            )
            return
        }
        for ((rune, n) in cost) {
            val plain = minOf(invTotal(inv, rune), n)
            if (plain > 0) invDel(inv, rune, count = plain, strict = false)
            val noted = nexusNoted(rune)
            if (n > plain && noted != null) invDel(inv, noted, count = n - plain, strict = false)
        }
        setNexusBit(teleport, on = true)
        mes("You add ${spell.nexusName()} to the portal nexus.") // Authored.
    }

    /** The noted form of [obj], if it has one (bananas; runes are stackable and have none). */
    private fun nexusNoted(obj: ObjType): ObjType? {
        val type = objTypes[obj]
        return if (type.certlink > 0 && type.certtemplate == 0) objTypes[type.certlink] else null
    }

    private fun ProtectedAccess.nexusHave(obj: ObjType): Int =
        invTotal(inv, obj) + (nexusNoted(obj)?.let { invTotal(inv, it) } ?: 0)

    private fun MagicSpell.nexusName(): String =
        name.removeSuffix(" Teleport").removeSuffix(" teleport")

    private suspend fun ProtectedAccess.obeliskTeleport(index: Int) {
        val sure =
            choice2(
                "Yes, teleport me into the Wilderness.",
                true,
                "No.",
                false,
                title = "Teleport into the Wilderness?", // Authored (the Wiki shows a warning box).
            )
        if (!sure) return
        telejump(OBELISKS[index].second)
        mes("Ancient magic teleports you somewhere in the Wilderness!")
    }

    private suspend fun ProtectedAccess.obeliskToDestination() {
        val chosen = vars[PohObeliskVarps.destination]
        if (chosen !in 1..OBELISKS.size) {
            mes("You haven't set a destination for the obelisk.") // Authored.
            return
        }
        obeliskTeleport(chosen - 1)
    }

    private suspend fun ProtectedAccess.obeliskSetDestination() {
        // Wiki "Wilderness Obelisk interface.png": the six levels only, closed with the scroll's
        // button.
        val picked =
            menu("Select Obelisk destination", hotkeys = true, choices = OBELISKS.map { it.first })
        if (picked !in OBELISKS.indices) return
        VarPlayerIntMapSetter.set(player, PohObeliskVarps.destination, picked + 1)
        mes("The obelisk will now take you to ${OBELISKS[picked].first}.") // Authored.
    }

    /** [tier] 1..5: restoration, revitalisation, rejuvenation, fancy, ornate. */
    private fun ProtectedAccess.drinkPool(tier: Int) {
        VarPlayerIntMapSetter.set(player, varps.sa_energy, SPECIAL_MAX)
        if (tier >= 2) player.runEnergy = constants.run_max_energy
        if (tier >= 3) restoreReduced(stats.prayer)
        if (tier >= 4) {
            for (stat in statTypes.types.values) if (stat.id != stats.hitpoints.id)
                restoreReduced(stat)
        }
        if (tier >= 5) {
            restoreReduced(stats.hitpoints)
            player.curePoison()
            player.cureVenom()
        }
        mes("You drink from the pool and feel refreshed.") // Authored (not Wiki).
    }

    /** Raises [stat] back to its base level if drained; boosts are kept. */
    private fun ProtectedAccess.restoreReduced(stat: StatType) {
        if (stat(stat) < statBase(stat)) statRestore(stat)
    }

    private fun ProtectedAccess.enterPortal(dest: String) {
        val destination = PohFurnitureData.destinations.getValue(dest)
        val quest = destination.spell?.let { SpellQuestGates.missingQuest(player, it()) }
        if (quest != null) {
            mes("You need to complete $quest to use that portal.") // Authored (not Wiki).
            return
        }
        val coords = destination.coords
        telejump(coords)
        // Morytania Hard: "Enter the Kharyrll Portal in your POH."
        if (dest == "kharyrll") diaries.complete(player, DiaryTask.MorytaniaKharyrll)
    }

    private fun ProtectedAccess.light(loc: BoundLocInfo, unlit: String, lit: String) {
        if (!player.hasTool(PohFurnitureObjs.tinderbox)) {
            mes("You need a tinderbox to light that.")
            return
        }
        val burner = unlit.substringAfterLast('_').toInt() >= FIRST_BURNER
        if (burner && PohFurnitureObjs.marrentill !in inv) {
            mes("You need a clean marrentill to light the incense burner.")
            return
        }
        if (burner) invDel(inv, PohFurnitureObjs.marrentill, 1)
        val current =
            locRepo.findExact(loc.coords, PohFurnitureLocs.byName.getValue(unlit)) ?: return
        locRepo.change(current, PohFurnitureLocs.byName.getValue(lit), Int.MAX_VALUE)
    }

    private companion object {
        /** poh_torch_5..7 are incense burners (1-4 are torches and candlesticks). */
        const val FIRST_BURNER = 5
    }
}

/** Item lists per furniture loc, from the OSRS Wiki tables. */
internal object PohFurnitureData {
    /**
     * [quest]: the spell's quest requirement, also needed to direct the portal (Wiki). [spell]: the
     * spell whose [SpellQuestGates] gate the portal shares (Wiki "Portal chamber": "Directing a
     * portal requires the same Magic level and quest requirements as casting the spell."); asked
     * on directing and on every use, so a portal directed before the gate is kept but refused.
     */
    class Destination(
        val coords: CoordGrid,
        val level: Int,
        val xp: Double,
        val runes: List<Pair<String, Int>>,
        val quest: (() -> QuestDef)? = null,
        val spell: (() -> Int)? = null,
    )

    private val larderItems =
        listOf(
            listOf("poh_tea_leaves", "bucket_milk"),
            listOf("poh_tea_leaves", "bucket_milk", "egg", "pot_flour"),
            listOf(
                "poh_tea_leaves",
                "bucket_milk",
                "egg",
                "pot_flour",
                "potato",
                "garlic",
                "onion",
                "cheese",
            ),
        )

    val larders: Map<String, List<String>> =
        larderItems.withIndex().associate { (i, items) -> "poh_larder_${i + 1}" to items }

    /** Wiki "Shelf space": cumulative cookware per tier, plus the tier's cup and teapot. */
    private val shelfExtras =
        listOf("beer_glass", "cake_tin", "bowl_empty", "piedish", "pot_empty", "chefs_hat")
    private val shelfCups = listOf("clay", "clay", "china", "clay", "china", "china", "giltchina")
    private val teapots =
        mapOf(
            "clay" to "poh_teapot_clay_empty",
            "china" to "poh_teapot_porcelain_empty",
            "giltchina" to "poh_teapot_giltporcelain_empty",
        )

    val shelves: Map<String, List<String>> =
        (1..7).associate { tier ->
            val cup = shelfCups[tier - 1]
            val extras = shelfExtras.take(tier - 1)
            val items =
                listOf(teapots.getValue(cup), "poh_kettle_empty", "poh_${cup}cup_empty") + extras
            "poh_kitchen_shelves_$tier" to items
        }

    /** Wiki "Tool space": tool store N holds its own tools (each store is a separate loc). */
    private val toolItems =
        listOf(
            listOf("poh_saw", "hammer", "chisel", "shears"),
            listOf("bucket_empty", "knife", "spade", "tinderbox"),
            listOf("brown_apron", "glassblowingpipe", "needle"),
            listOf(
                "amulet_mould",
                "necklace_mould",
                "ring_mould",
                "holy_symbol_mould",
                "jewl_bracelet_mould",
                "tiara_mould",
            ),
            listOf("rake", "spade", "trowel", "dibber", "watering_can_0", "secateurs"),
        )

    val toolStores: Map<String, List<String>> =
        toolItems.withIndex().associate { (i, items) -> "poh_tools${i + 1}" to items }

    /**
     * Portal room destinations (Wiki "Portal chamber/Portal costs": Magic level, 100x the spell's
     * runes, 5x its xp); landing tiles from the magic module's city teleports.
     */
    val destinations: Map<String, Destination> =
        mapOf(
            "varrock" to
                Destination(
                    CoordGrid(3213, 3424),
                    25,
                    175.0,
                    listOf("lawrune" to 100, "firerune" to 100, "airrune" to 300),
                ),
            "lumbridge" to
                Destination(
                    CoordGrid(3222, 3218),
                    31,
                    205.0,
                    listOf("lawrune" to 100, "earthrune" to 100, "airrune" to 300),
                ),
            "falador" to
                Destination(
                    CoordGrid(2964, 3378),
                    37,
                    240.0,
                    listOf("lawrune" to 100, "waterrune" to 100, "airrune" to 300),
                ),
            "camelot" to
                Destination(
                    CoordGrid(2757, 3479),
                    45,
                    277.5,
                    listOf("lawrune" to 100, "airrune" to 500),
                ),
            "ardougne" to
                Destination(
                    CoordGrid(2662, 3305),
                    51,
                    305.0,
                    listOf("lawrune" to 200, "waterrune" to 200),
                    spell = { objs.spell_ardougne_teleport.id },
                ),
            "yanille" to
                Destination(
                    CoordGrid(2546, 3114, 2),
                    58,
                    340.0,
                    listOf("lawrune" to 200, "earthrune" to 200),
                    spell = { objs.spell_watchtower_teleport.id },
                ),
            // Wiki "Kharyrll Teleport": Magic 66, 2 law + 1 blood (x100), 76 xp (x5), Desert
            // Treasure;
            // the portal doesn't need the Ancient spellbook. Lands at the spell's tile (3494,3473).
            "kharyrll" to
                Destination(
                    CoordGrid(3494, 3473),
                    66,
                    380.0,
                    listOf("lawrune" to 200, "bloodrune" to 100),
                    quest = { DESERT_TREASURE },
                ),
        )

    /** Saved destination ids (1-based, never reorder). */
    val destinationOrder: List<String> =
        listOf("varrock", "lumbridge", "falador", "camelot", "ardougne", "yanille", "kharyrll")

    /** Portal frame tier (1 teak, 2 mahogany, 3 marble) -> loc family. */
    val frames: List<String> = listOf("teak", "mag", "marble")

    fun portalLoc(tier: Int, dest: String): String = "poh_portal_${frames[tier - 1]}_$dest"

    val portals: Map<String, String> =
        frames.flatMap { frame -> destinationOrder.map { "poh_portal_${frame}_$it" to it } }.toMap()

    /** Chapel lamps: unlit -> lit (1-4 torches/candlesticks, 5-7 incense burners). */
    val lamps: Map<String, String> = (1..7).associate { "poh_torch_$it" to "poh_torch_${it}_lit" }
}

internal object PohFurnitureLocs : LocReferences() {
    val byName: Map<String, LocType> =
        (PohFurnitureData.larders.keys +
                PohFurnitureData.shelves.keys +
                PohFurnitureData.toolStores.keys +
                PohFurnitureData.portals.keys +
                PohFurnitureData.lamps.keys +
                PohFurnitureData.lamps.values)
            .distinct()
            .associateWith { find(it) }

    /** Portal room centrepieces (op "Direct-portal"). */
    val focus: Map<String, LocType> =
        listOf("poh_teleport_centrepiece", "poh_teleport_centrepiece_grand", "poh_scrying_pool")
            .associateWith { find(it) }
}

internal object PohNexusLocs : LocReferences() {
    /** Marble, gilded, crystalline. */
    val nexuses =
        listOf(find("poh_nexus_portal_1"), find("poh_nexus_portal_2"), find("poh_nexus_portal_3"))
}

internal object PohNexusVarBits : VarBitReferences() {
    /** The cache nexus slots the teleport interface lists (enum 1377 keys; 0 = empty). */
    val slots = (1..NEXUS_CACHE_SLOTS).map { find("poh_nexus_tele_${it}_temp") }
    /** 1 marble, 2 gilded, 3 crystalline: the client's slot count (4 / 8 / 41). */
    val nexus_id = find("poh_nexus_id")
    val left_click = find("poh_nexus_left_click_temp")
}

internal object PohNexusInterfaces : InterfaceReferences() {
    val teleport = find("telenexus_teleport")
}

internal object PohNexusComponents : ComponentReferences() {
    val rows1 = find("telenexus_teleport:rows1")
    val key_listeners = find("telenexus_teleport:key_listeners")
    val rows2 = find("telenexus_teleport:rows2")
    val extra_key_listeners = find("telenexus_teleport:extra_key_listeners")
}

private const val NEXUS_CACHE_SLOTS = 45
private const val NEXUS_ENUM = 1377
/** Keys 1-41 are the teleports; 151+ their alternatives. */
private const val NEXUS_MAIN_KEYS = 41
private const val NEXUS_PARAM_KEY = 659
private const val NEXUS_PARAM_OBJ = 2549
private const val NEXUS_PARAM_ALT = 679

/**
 * The alternatives' landing tiles (Wiki "Varrock Teleport", "Camelot Teleport", "Watchtower
 * Teleport").
 */
private val NEXUS_ALT_DESTS =
    mapOf(
        151 to CoordGrid(3165, 3479, 0),
        154 to CoordGrid(2757, 3479, 0),
        156 to CoordGrid(2584, 3097, 0),
    )

internal object PohNexusVarps : VarpReferences() {
    /** One bit per nexus teleport (PohFurniture.nexusTeleports order), 31 per varp. */
    val destinations = listOf(find("poh_nexus_destinations"), find("poh_nexus_destinations_2"))
}

private const val BITS_PER_VARP = 31
private const val NEXUS_BITS = 62

/** Teleports each nexus tier holds (Wiki: 4, 8, 41). */
private val NEXUS_SLOTS = listOf(4, 8, 41)

/** Wiki: adding a teleport costs 1,000 times its runes. */
private const val NEXUS_CASTS = 1000

internal object PohObeliskLocs : LocReferences() {
    val obelisk = find("poh_wilderness_obelisk")
}

internal object PohObeliskVarps : VarpReferences() {
    val destination = find("poh_obelisk_destination")
}

/** The six Wilderness obelisks' centre tiles (Wiki "Wilderness Obelisk"), by level. */
private val OBELISKS =
    listOf(
        "Level 13 Wilderness" to CoordGrid(3156, 3620, 0),
        "Level 19 Wilderness" to CoordGrid(3227, 3667, 0),
        "Level 27 Wilderness" to CoordGrid(3035, 3732, 0),
        "Level 35 Wilderness" to CoordGrid(3106, 3794, 0),
        "Level 44 Wilderness" to CoordGrid(2980, 3866, 0),
        "Level 50 Wilderness" to CoordGrid(3307, 3916, 0),
    )

/**
 * Lunar Diplomacy's progress varbit: the lunar altar (and the occult altar's Lunar) need it done.
 */
internal object PohQuestVarBits : VarBitReferences() {
    val lunar = find("lunar_quest_main")
    val desert_treasure = find("deserttreasure")
}

private const val LUNAR_DIPLOMACY_COMPLETE = 190
private const val DESERT_TREASURE_COMPLETE = 15 // DesertTreasure.COMPLETE

/** Achievement gallery spellbook altars. */
internal object PohAltarLocs : LocReferences() {
    val single =
        listOf(
            find("poh_altar_ancient") to Spellbook.Ancients,
            find("poh_altar_lunar") to Spellbook.Lunars,
            find("poh_altar_dark") to Spellbook.Arceuus,
        )

    /** The occult altar's multiloc variants (one per current spellbook; ops 2-4 = the others). */
    val occult =
        listOf(
            find("poh_altar_occult_standard"),
            find("poh_altar_occult_ancient"),
            find("poh_altar_occult_lunar"),
            find("poh_altar_occult_arceuus"),
        )
}

private val BOOK_NAMES =
    mapOf(
        Spellbook.Standard to "Standard",
        Spellbook.Ancients to "Ancient",
        Spellbook.Lunars to "Lunar",
        Spellbook.Arceuus to "Arceuus",
    )

/** The occult altar's op labels -> book. */
private val BOOKS = BOOK_NAMES.entries.associate { (book, name) -> name.lowercase() to book }

/** Superior garden pools, tier order (cache builddata: restoration .. "regeneration" = ornate). */
internal object PohPoolLocs : LocReferences() {
    val pools =
        listOf(
            find("poh_pool_restoration"),
            find("poh_pool_revitalisation"),
            find("poh_pool_rejuvenation"),
            find("poh_pool_recovery"),
            find("poh_pool_regeneration"),
        )
}

internal object PohFurnitureObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
    val marrentill = find("marentill")

    val byName: Map<String, ObjType> =
        (PohFurnitureData.larders.values.flatten() +
                PohFurnitureData.shelves.values.flatten() +
                PohFurnitureData.toolStores.values.flatten() +
                PohFurnitureData.destinations.values.flatMap { d -> d.runes.map { it.first } })
            .distinct()
            .associateWith { find(it) }
}

private const val SPECIAL_MAX = 1000
