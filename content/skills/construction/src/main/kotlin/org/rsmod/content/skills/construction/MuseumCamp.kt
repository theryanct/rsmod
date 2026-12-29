package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Museum Camp improvements on Fossil Island (map square 14907). Source: OSRS Wiki "Museum Camp"
 * "Base camp" table, the linked pages' Recipe templates ("Chest pieces (Fossil Island)", "Ring of
 * Stones", "Fire pit (Museum Camp)", "Broken Spinning Wheel (Fossil Island)", "Half-built Loom"),
 * and for the cleaning bench (its Wiki page has no Recipe) the cache examine of
 * `fossil_cleaning_bench_notbuilt`: "Requires Construction level 5, 5 planks, 5 nails and a hammer.":
 *
 * | Build             | Con | Materials                                  | Xp    |
 * |-------------------|-----|--------------------------------------------|-------|
 * | Cleaning bench    | 5   | 5 planks, 5 nails                          | 100   |
 * | Bank chest        | 21  | 2 oak planks, iron bar, 5 nails            | 250   |
 * | Well              | 22  | 2 oak planks, bucket, rope, 5 nails        | 500   |
 * | Cooking pot       | 24  | 2 logs, iron bar, 3 soft clay              | 800   |
 * | Spinning wheel    | 28  | 4 oak planks, 5 nails                      | 1,000 |
 * | Loom              | 29  | 2 oak planks, 5 nails, rope                | 1,000 |
 *
 * - Every build needs a hammer (Recipe `tools`; the cache examine texts in locs.toml end "... and
 *   a hammer"); no saw is listed. The cooking pot's Recipe lists `tools = "Hammer, tinderbox"`, so
 *   the tinderbox is kept, not used up. The level is boostable (`skill1boostable = Yes`).
 * - No quest requirement on the Wiki pages (the island itself is reached by Bone Voyage's barge).
 * - Each base loc (cache 31427-31432) is a multiloc on one varbit of varp `fossil_perm_transmit`
 *   (cache varbits 5800-5805, bits 0-5): 0 shows the unbuilt child, 1 the built one, so the built
 *   state is per player and persists (the varp is Perm). Build is op1 on each unbuilt child.
 * - The built children keep their generic content, bound by name elsewhere: "Bank chest" Use
 *   (BankBooth), "Well" bucket fill (WaterSources), "Cooking pot" Cook as a range (Cooking; Wiki
 *   "functions like a normal range"), "Spinning Wheel" Spin and "Loom" Weave (Crafting). The
 *   cleaning bench's "Use" needs fossil cleaning, which is not built yet.
 *
 * Nails: Wiki "Half-built Loom": "5 [[nails]] of any type" (the Recipe tables link bronze nails).
 *   Only the loom's page says "any type"; the other builds' pages and the Museum Camp table give
 *   just "5 nails", so taking any type for them too is ours (Authored, not Wiki).
 *
 * Unsourced (no Wiki or cache source; tagged where used): the messages,
 * the build anim and the build delay for builds other than the Ring of Stones (Wiki "3" ticks).
 * Not built: Peter's five unidentified small fossils for building everything (no Wiki transcript).
 */
class MuseumCamp @Inject constructor(private val xpMods: XpModifiers) : PluginScript() {
    override fun ScriptContext.startup() {
        for (build in BUILDS) {
            onOpLoc1(build.unbuilt) { build(build) }
        }
    }

    private suspend fun ProtectedAccess.build(build: Build) {
        if (player.vars[build.varbit] != 0) return
        if (!canBuild(build)) return
        // Unsourced: the POH build anim (no Wiki/cache source for these builds' anim).
        anim(ConstructionSeqs.build)
        // Wiki "Ring of Stones" Recipe: ticks = 3; the other Recipes leave ticks blank (unsourced: 3).
        delay(BUILD_TICKS)
        if (player.vars[build.varbit] != 0 || !canBuild(build)) return
        for ((obj, count) in build.materials) invDel(inv, obj, count)
        useNails(build.nails)
        VarPlayerIntMapSetter.set(player, build.varbit, 1)
        statAdvance(stats.construction, build.xp * xpMods.get(player, stats.construction))
    }

    private fun ProtectedAccess.canBuild(build: Build): Boolean {
        if (player.constructionLvl < build.level) {
            mes("You need a Construction level of ${build.level} to build that.") // Authored (not Wiki).
            return false
        }
        if (!player.hasTool(CampObjs.hammer)) {
            mes("You need a hammer to build that.") // Authored (not Wiki).
            return false
        }
        if (build.tinderbox && !player.hasTool(CampObjs.tinderbox)) {
            mes("You need a tinderbox to build that.") // Authored (not Wiki).
            return false
        }
        val materials = build.materials.all { (obj, count) -> invTotal(inv, obj) >= count }
        if (!materials || nailCount() < build.nails) {
            mes("You don't have the materials to build that.") // Authored (not Wiki).
            return false
        }
        return true
    }

    private fun ProtectedAccess.nailCount(): Int = CampObjs.nails.sumOf { invTotal(inv, it) }

    private fun ProtectedAccess.useNails(count: Int) {
        var left = count
        for (type in CampObjs.nails) {
            if (left == 0) return
            val take = minOf(left, invTotal(inv, type))
            if (take > 0 && invDel(inv, type, count = take).success) left -= take
        }
    }

    /** One camp improvement: its unbuilt multiloc child, the varbit that builds it, and the cost. */
    private class Build(
        val unbuilt: LocType,
        val varbit: VarBitType,
        val level: Int,
        val xp: Double,
        val materials: List<Pair<ObjType, Int>>,
        val nails: Int,
        val tinderbox: Boolean = false,
    )

    private companion object {
        /** See [build]: the Ring of Stones' Wiki ticks, used for all six (unsourced for the others). */
        const val BUILD_TICKS = 3

        val BUILDS =
            listOf(
                // Wiki Museum Camp table + cache examine: 5 Con, 5 planks, 5 nails, 100 xp.
                Build(CampLocs.bench, CampVarBits.bench, 5, 100.0, listOf(CampObjs.plank to 5), nails = 5),
                // Wiki "Chest pieces (Fossil Island)": 21 Con, 2 oak planks, iron bar, 5 nails, 250 xp.
                Build(
                    CampLocs.bank_chest,
                    CampVarBits.bank,
                    21,
                    250.0,
                    listOf(CampObjs.oak_plank to 2, CampObjs.iron_bar to 1),
                    nails = 5,
                ),
                // Wiki "Ring of Stones": 22 Con, 2 oak planks, rope, bucket, 5 nails, 500 xp.
                Build(
                    CampLocs.well,
                    CampVarBits.well,
                    22,
                    500.0,
                    listOf(CampObjs.oak_plank to 2, CampObjs.bucket to 1, CampObjs.rope to 1),
                    nails = 5,
                ),
                // Wiki "Fire pit (Museum Camp)": 24 Con, 3 soft clay, iron bar, 2 logs, 800 xp;
                // tools hammer and tinderbox. No nails.
                Build(
                    CampLocs.range,
                    CampVarBits.range,
                    24,
                    800.0,
                    listOf(CampObjs.soft_clay to 3, CampObjs.iron_bar to 1, CampObjs.logs to 2),
                    nails = 0,
                    tinderbox = true,
                ),
                // Wiki "Broken Spinning Wheel (Fossil Island)": 28 Con, 4 oak planks, 5 nails, 1,000 xp.
                Build(
                    CampLocs.spinning_wheel,
                    CampVarBits.spinning_wheel,
                    28,
                    1000.0,
                    listOf(CampObjs.oak_plank to 4),
                    nails = 5,
                ),
                // Wiki "Half-built Loom": 29 Con, 2 oak planks, 5 nails, rope, 1,000 xp.
                Build(
                    CampLocs.loom,
                    CampVarBits.loom,
                    29,
                    1000.0,
                    listOf(CampObjs.oak_plank to 2, CampObjs.rope to 1),
                    nails = 5,
                ),
            )
    }
}

/** The unbuilt multiloc children (cache; base locs 31427-31432 resolve to them at varbit 0). */
internal object CampLocs : LocReferences() {
    val bank_chest = find("fossil_bank_chest_notbuilt")
    val bench = find("fossil_cleaning_bench_notbuilt")
    val well = find("fossil_well_notbuilt")
    val range = find("fossil_range_notbuilt")
    val spinning_wheel = find("fossil_spinning_wheel_notbuilt")
    val loom = find("fossil_loom_notbuilt")
}

/** Cache varbits 5800-5805 on varp `fossil_perm_transmit` (1632), bits 0-5; the base locs' multivars. */
internal object CampVarBits : VarBitReferences() {
    val bank = find("fossil_bank")
    val bench = find("fossil_bench")
    val well = find("fossil_well")
    val range = find("fossil_range")
    val spinning_wheel = find("fossil_spinning_wheel")
    val loom = find("fossil_loom")
}

internal object CampObjs : ObjReferences() {
    val hammer = find("hammer")
    val tinderbox = find("tinderbox")
    val plank = find("woodplank")
    val oak_plank = find("plank_oak")
    val iron_bar = find("iron_bar")
    val bucket = find("bucket_empty")
    val rope = find("rope")
    val logs = find("logs")
    val soft_clay = find("softclay")

    /**
     * Wiki "Half-built Loom": "5 [[nails]] of any type" (the Recipe tables link bronze nails).
     * Used cheapest first.
     */
    val nails =
        listOf(
            find("nails_bronze"), find("nails_iron"), find("nails"), find("nails_black"), find("nails_mithril"),
            find("nails_adamant"), find("nails_rune"), find("nails_dragon"),
        )
}
