package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseConstructionLvl
import org.rsmod.api.player.stat.baseCraftingLvl
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Port Piscarilius fishing cranes (Wiki "Fishing Crane"): 30 Crafting and 30 Construction (not
 * boostable), a hammer, three planks of one type and at least nine nails of any kind. An attempt
 * on the first tick and every ten ticks after (a weak queue: any click stops it), each succeeding
 * on the Wiki chart (41/256 at 1 to 76/256 at 99, rolled off the higher of Crafting and
 * Construction); a failure bends a nail. Success: 3 planks and 9 nails used, 4 x each level as
 * xp, the crane repaired for 30-60 seconds. Kourend & Kebos Medium: "Repair a Piscarilius crane."
 */
class FishingCraneScript
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, CraneLocs.broken, "Repair") { attempt(it) }
        onPlayerQueueWithArgs<BoundLocInfo>(CraneQueues.repair) { attempt(it.args) }
    }

    private fun ProtectedAccess.attempt(crane: BoundLocInfo) {
        if (locRepo.findExact(crane.coords, CraneLocs.broken) == null) {
            return
        }
        if (player.baseCraftingLvl < LEVEL || player.baseConstructionLvl < LEVEL) {
            mes("You need level $LEVEL Crafting and level $LEVEL Construction to repair the crane.") // Authored (not Wiki).
            return
        }
        if (CraneObjs.hammer !in inv) {
            mes("You need a hammer to repair the crane.") // Authored (not Wiki).
            return
        }
        val plank = CraneObjs.planks.firstOrNull { invTotal(inv, it) >= PLANKS }
        val nails = CraneObjs.nails.sumOf { invTotal(inv, it) }
        if (plank == null || nails < NAILS) {
            mes("You need three planks of the same type and at least nine nails to repair the crane.") // Authored (not Wiki).
            return
        }
        val stat = if (player.craftingLvl >= player.constructionLvl) stats.crafting else stats.construction
        if (!statRandom(stat, LOW, HIGH, invisibleBoost = 0)) {
            useNails(1)
            mes("You accidentally bend a nail.") // Authored (not Wiki).
            weakQueue(CraneQueues.repair, RETRY_TICKS, crane)
            return
        }
        invDel(inv, plank, count = PLANKS)
        useNails(NAILS)
        statAdvance(stats.crafting, 4.0 * player.baseCraftingLvl * xpMods.get(player, stats.crafting))
        statAdvance(stats.construction, 4.0 * player.baseConstructionLvl * xpMods.get(player, stats.construction))
        locRepo.change(crane, CraneLocs.repaired, random.of(REPAIRED_TICKS))
        mes("You repair the crane.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.KourendCrane)
    }

    private fun ProtectedAccess.useNails(count: Int) {
        var left = count
        for (type in CraneObjs.nails) {
            if (left == 0) return
            val take = minOf(left, invTotal(inv, type))
            if (take > 0 && invDel(inv, type, count = take).success) left -= take
        }
    }

    private companion object {
        const val LEVEL = 30
        const val PLANKS = 3
        const val NAILS = 9
        const val RETRY_TICKS = 10
        /** Wiki "Fishing Crane" success chart. */
        const val LOW = 41
        const val HIGH = 76
        /** Wiki: "30 to 60 seconds after having fixed a fishing crane, it will once again fall into disrepair." */
        val REPAIRED_TICKS = 50..100
    }
}

internal object CraneLocs : LocReferences() {
    val broken = find("piscarilius_fishingcrane_broken")
    val repaired = find("piscarilius_fishingcrane_repaired")
}

internal object CraneObjs : ObjReferences() {
    val hammer = find("hammer")
    val planks = listOf(find("woodplank"), find("plank_oak"), find("plank_teak"), find("plank_mahogany"))
    /** Wiki: nails of any kind (high-tier ones are no better). */
    val nails =
        listOf(
            find("nails_bronze"), find("nails_iron"), find("nails"), find("nails_black"), find("nails_mithril"),
            find("nails_adamant"), find("nails_rune"), find("nails_dragon"),
        )
}

internal object CraneQueues : QueueReferences() {
    val repair = find("fishing_crane_repair")
}
