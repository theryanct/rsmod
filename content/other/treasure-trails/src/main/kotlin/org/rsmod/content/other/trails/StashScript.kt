package org.rsmod.content.other.trails

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.game.type.dbrow.DbRowTypeList
import org.rsmod.game.type.dbtable.DbTableTypeList
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * STASH units, the POH-free version (they are world objects anyway): "Build" with the tier's
 * Construction level, a hammer, a saw, 2 of the tier's planks (+ 1 gold leaf for master) and 10
 * nails of one metal; "Search" then stores or takes back exactly the outfit of the emote clue that
 * uses that unit. Levels, materials and xp per tier: OSRS Wiki, STASH (table "Level / Exp").
 *
 * Built: the unit's own `hh_constructed_*` varbit. Stored outfit: one bit per unit in the tier's
 * `trail_stash_*` varp (every tier has at most 32 units).
 */
class StashScript
@Inject
constructor(
    private val dbRows: DbRowTypeList,
    private val dbTableTypes: DbTableTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val varBitTypes: VarBitTypeList,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val logger = InlineLogger()

    private class Stash(
        val loc: Int,
        val tier: ClueTier,
        val bit: Int,
        val outfit: List<Int>,
        val builtVarbit: Int?,
    )

    private val stashes: List<Stash> by lazy { loadStashes() }

    override fun ScriptContext.startup() {
        val bound = HashMap<ClueTier, Int>()
        for (stash in stashes) {
            val type = locTypes[stash.loc] ?: continue
            if (!isLocOpBound(type, 1)) {
                onOpLoc1(type) { build(stash) }
                bound.merge(stash.tier, 1, Int::plus)
            }
            if (!isLocOpBound(type, 2)) {
                onOpLoc2(type) { search(stash) }
            }
        }
        val byTier = stashes.groupingBy { it.tier }.eachCount()
        logger.info { "STASH units: loaded $byTier, Build bound $bound." }
    }

    private fun loadStashes(): List<Stash> {
        // Only emote STASH data is read here, so no box / fight allowlists are needed.
        // Names come from the type lists, not NameMapping: test worlds inject an empty
        // NameMapping, so a name lookup there loaded no units at all.
        val tables = dbTableTypes.values.mapNotNull { t -> t.internalName?.let { it to t.id } }
        val steps = ClueSteps.load(dbRows, tables.toMap(), emptySet(), emptySet())
        val varbitIds = varBitTypes.values.mapNotNull { t -> t.internalName?.let { it to t.id } }
        val varbits = varbitIds.toMap()
        val out = ArrayList<Stash>()
        for (tier in ClueTier.entries) {
            val byLoc =
                steps.byRow.values
                    .filter { it.tier == tier && it.kind == ClueKind.Emote && it.stashLoc != null }
                    .associateBy { checkNotNull(it.stashLoc) }
            for ((bit, loc) in byLoc.keys.sorted().withIndex()) {
                if (bit >= Int.SIZE_BITS) {
                    break
                }
                // hh_easy001 -> hh_constructed_easy001
                val varbit =
                    locTypes[loc]?.internalName?.removePrefix("hh_")?.let {
                        varbits["hh_constructed_$it"]
                    }
                out += Stash(loc, tier, bit, byLoc.getValue(loc).outfit, varbit)
            }
        }
        return out
    }

    private fun storedVarp(tier: ClueTier): VarpType =
        when (tier) {
            ClueTier.Beginner -> TrailVarps.stash_beginner
            ClueTier.Easy -> TrailVarps.stash_easy
            ClueTier.Medium -> TrailVarps.stash_medium
            ClueTier.Hard -> TrailVarps.stash_hard
            ClueTier.Elite -> TrailVarps.stash_elite
            ClueTier.Master -> TrailVarps.stash_master
        }

    /** Wiki, STASH: Construction level, plank, xp per tier; master also takes a gold leaf. */
    private class Build(val level: Int, val plank: ObjType, val planks: String, val xp: Double)

    private fun buildCost(tier: ClueTier): Build =
        when (tier) {
            ClueTier.Beginner -> Build(12, TrailObjs.plank, "planks", 150.0)
            ClueTier.Easy -> Build(27, TrailObjs.plank, "planks", 150.0)
            ClueTier.Medium -> Build(42, TrailObjs.oak_plank, "oak planks", 250.0)
            ClueTier.Hard -> Build(55, TrailObjs.teak_plank, "teak planks", 400.0)
            ClueTier.Elite -> Build(77, TrailObjs.mahogany_plank, "mahogany planks", 600.0)
            ClueTier.Master -> Build(88, TrailObjs.mahogany_plank, "mahogany planks", 1500.0)
        }

    private fun ProtectedAccess.isBuilt(stash: Stash): Boolean {
        val varbit = varBitTypes[stash.builtVarbit ?: return true] ?: return true
        return vars[varbit] != 0
    }

    private fun ProtectedAccess.isStored(stash: Stash): Boolean =
        vars[storedVarp(stash.tier)] and (1 shl stash.bit) != 0

    private fun ProtectedAccess.setStored(stash: Stash, stored: Boolean) {
        val varp = storedVarp(stash.tier)
        val bits = vars[varp]
        val value = if (stored) bits or (1 shl stash.bit) else bits and (1 shl stash.bit).inv()
        VarPlayerIntMapSetter.set(player, varp, value)
    }

    private suspend fun ProtectedAccess.build(stash: Stash) {
        if (isBuilt(stash)) {
            mes("This STASH unit has already been built.")
            return
        }
        val cost = buildCost(stash.tier)
        val level = cost.level
        if (player.constructionLvl < level) {
            mes("You need a Construction level of $level to build this STASH unit.")
            return
        }
        // Carried, worn or on the tool belt.
        if (!player.hasTool(TrailObjs.hammer) || !player.hasTool(TrailObjs.saw)) {
            mes("You need a hammer and a saw to build this STASH unit.")
            return
        }
        val nails = TrailObjs.nails.firstOrNull { invTotal(inv, it) >= NAILS }
        val leaf = stash.tier == ClueTier.Master
        if (
            invTotal(inv, cost.plank) < PLANKS ||
                nails == null ||
                (leaf && invTotal(inv, TrailObjs.gold_leaf) < 1)
        ) {
            val leafText = if (leaf) ", a gold leaf" else ""
            mes("You need $PLANKS ${cost.planks}$leafText and $NAILS nails of one metal to build it.")
            return
        }
        anim(TrailSeqs.build)
        delay(2)
        invDel(inv, cost.plank, PLANKS)
        invDel(inv, nails, NAILS)
        if (leaf) {
            invDel(inv, TrailObjs.gold_leaf, 1)
        }
        val varbit = stash.builtVarbit?.let { varBitTypes[it] }
        if (varbit != null) {
            VarPlayerIntMapSetter.set(player, varbit, 1)
        }
        statAdvance(stats.construction, cost.xp * xpMods.get(player, stats.construction))
        mes("You build a STASH unit.")
    }

    private fun ProtectedAccess.search(stash: Stash) {
        if (!isBuilt(stash)) {
            mes("You need to build this STASH unit first.")
            return
        }
        if (stash.outfit.isEmpty()) {
            mes("There is nothing to store in this STASH unit.")
            return
        }
        if (isStored(stash)) {
            if (inv.freeSpace() < stash.outfit.size) {
                mes("You don't have enough inventory space to take the items out.")
                return
            }
            for (obj in stash.outfit) {
                invAdd(inv, objTypes[obj] ?: continue)
            }
            setStored(stash, false)
            mes("You take the items out of the STASH unit.")
            return
        }
        val missing = stash.outfit.filter { obj -> inv.none { it?.id == obj } }
        if (missing.isNotEmpty()) {
            val needed = missing.mapNotNull { objTypes[it]?.name?.lowercase() }.joinToString(", ")
            mes("This STASH unit is for: $needed.")
            return
        }
        for (obj in stash.outfit) {
            invDel(inv, objTypes[obj] ?: continue, 1)
        }
        setStored(stash, true)
        mes("You store the items in the STASH unit.")
    }

    private companion object {
        private const val PLANKS = 2
        private const val NAILS = 10
    }
}
