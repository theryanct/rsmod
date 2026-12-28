package org.rsmod.content.skills.thieving

import jakarta.inject.Inject
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.ClueDrops
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.features.gatheredStacksInto
import org.rsmod.api.player.features.invAddGatheredOrDrop
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.thieving.ThievingData.Loot
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Thievable chests (OSRS Wiki "Thieving" > Thievable chests and each chest's page; data in
 * `thieving_chests.tsv` from tools/skills/thieving_chests.py): Ardougne/Rellekka/Rogues' Den
 * 10-coin and nature rune chests, 50-coin, steel arrowtips, Chaos Druid Tower blood runes,
 * Ardougne Castle, Dorgesh-Kaan average/rich, the Lizardman Temple stone chest and the Rogues'
 * Castle chests.
 * - "Search for traps" / "Pick-lock" (Thieving level) loots the chest: the Wiki loot (always
 *   lines plus one weighted roll) and xp; the chest is then empty for its Wiki respawn time.
 * - "Open" on a trapped chest springs the trap instead (damage scales with Hitpoints).
 * - The Rogues' Castle chest's loot follows the Wilderness Diary ([rogueLoot], rsmod-backlog#580).
 * Not included: the Ardougne Castle trap teleport to
 * Witchaven, lockpick requirements.
 */
class ThievingChests
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Chest tile -> map clock when it can be looted again (shared, as in OSRS). */
    private val cooldowns = HashMap<CoordGrid, Int>()

    override fun ScriptContext.startup() {
        for (chest in ChestData.chests) {
            for (name in chest.locs) {
                val type = ChestLocs.byName.getValue(name)
                val ops = locTypes[type].op
                for ((index, text) in ops.withIndex()) {
                    val label = text?.lowercase()?.replace("-", "")?.replace(" ", "") ?: continue
                    when (label) {
                        "searchfortraps", "picklock" -> bind(type, index + 1) { loot(it, chest) }
                        "open" -> bind(type, index + 1) { springTrap() }
                    }
                }
            }
        }
    }

    private fun ScriptContext.bind(type: LocType, op: Int, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action(it.loc) }
            2 -> onOpLoc2(type) { action(it.loc) }
            3 -> onOpLoc3(type) { action(it.loc) }
            4 -> onOpLoc4(type) { action(it.loc) }
            5 -> onOpLoc5(type) { action(it.loc) }
        }
    }

    private suspend fun ProtectedAccess.loot(loc: BoundLocInfo, chest: ChestData.Chest) {
        if (player.thievingLvl < chest.level) {
            mes("You need a Thieving level of ${chest.level} to open this chest.")
            return
        }
        val readyAt = cooldowns[loc.coords]
        if (readyAt != null && mapClock < readyAt) {
            mes("The chest is empty.")
            return
        }
        val table = lootFor(chest)
        if (table.isNotEmpty() && inv.freeSpace() < slotsNeeded(table)) {
            mes("You don't have enough inventory space.")
            return
        }
        mes("You search the chest for traps.")
        anim(seqs.human_pickuptable)
        delay(2)
        mes("You find a trap on the chest and disable it.")
        cooldowns[loc.coords] = mapClock + chest.respawnTicks
        giveLoot(table)
        statAdvance(stats.thieving, chest.xp * xpMods.get(player, stats.thieving))
        mes("You steal from the chest.")
        // Ardougne Hard: "Steal from a chest in Ardougne Castle." (trapchest5, the castle's first floor).
        if (ARDOUGNE_CASTLE_CHEST in chest.locs) diaries.complete(player, DiaryTask.ArdyCastleChest)
        // Lumbridge & Draynor Elite: "Steal from a Dorgesh-Kaan rich chest."
        if ("dorgesh_rich_chest_closed" in chest.locs) diaries.complete(player, DiaryTask.LumbRichChest)
        // Kandarin Medium: "Steal from the chest in Hemenster." (Wiki "Chest (steel arrowtips)":
        // the pickchest3 at 2639,3424)
        val at = loc.coords
        if ("pickchest3" in chest.locs && at.x in 2630..2650 && at.z in 3415..3435) {
            diaries.complete(player, DiaryTask.KandarinHemensterChest)
        }
        // Wilderness Elite: "Steal from the Rogues' chest."
        if (ROGUE_CHEST in chest.locs) diaries.complete(player, DiaryTask.WildernessRoguesChest)
    }


    private fun ProtectedAccess.lootFor(chest: ChestData.Chest): List<Loot> =
        if (ROGUE_CHEST in chest.locs) rogueLoot(chest.loot) else chest.loot

    /**
     * Wiki "Chest (Rogues' Castle)": "The medium Wilderness Diary set is now required in order to obtain loot from
     * the chests; it will not be provided otherwise", and the Hard Wilderness Diary's table ("increases most
     * resource drops by an additional 15-25%. This table is also rolled by players who have completed the elite").
     * The generated rows hold both tables in page order, the medium one first, in two equal halves; before this,
     * one roll ran over both.
     */
    private fun ProtectedAccess.rogueLoot(loot: List<Loot>): List<Loot> {
        if (!diaries.tierComplete(player, DiaryRegion.Wilderness, DiaryTier.Medium)) return emptyList()
        check(loot.size % 2 == 0) { "Rogues' chest: expected the medium and hard tables, ${loot.size} rows" }
        val half = loot.size / 2
        // "This table is also rolled by players who have completed the elite wilderness diary."
        val hard =
            diaries.tierComplete(player, DiaryRegion.Wilderness, DiaryTier.Hard) ||
                diaries.tierComplete(player, DiaryRegion.Wilderness, DiaryTier.Elite)
        return if (hard) loot.subList(half, loot.size) else loot.subList(0, half)
    }

    private fun ProtectedAccess.springTrap() {
        mes("You have activated a trap on the chest.")
        queueHit(1, HitType.Typeless, maxOf(1, player.hitpoints / 10))
    }

    /**
     * A slot per always line plus one for the roll; with noted gathering on, a line whose result
     * grows a stack already held needs none (the roll needs none when every result would).
     */
    private fun ProtectedAccess.slotsNeeded(loot: List<Loot>): Int {
        fun stacks(entry: Loot) = gatheredStacksInto(objTypes, ChestObjs.byName.getValue(entry.obj))
        val weighted = loot.filter { !it.always }
        val rollStacks = weighted.isNotEmpty() && weighted.all { stacks(it) }
        return loot.count { it.always && !stacks(it) } + if (rollStacks) 0 else 1
    }

    /**
     * Always lines are always given; a hard clue line is its own roll ([rollHardClue]); the rest is one weighted roll
     * (remainder = nothing).
     */
    private fun ProtectedAccess.giveLoot(loot: List<Loot>) {
        for (entry in loot) if (entry.always) give(entry)
        val (clues, weighted) = loot.filter { !it.always }.partition { it.obj.startsWith(HARD_CLUE) }
        for (clue in clues) rollHardClue(clue)
        if (weighted.isEmpty()) return
        val roll = random.of(PPM)
        var cumulative = 0L
        for (entry in weighted) {
            cumulative += entry.numerator.toLong() * PPM / entry.denominator
            if (roll < cumulative) {
                give(entry)
                return
            }
        }
    }

    /**
     * Wiki "Chest (Rogues' Castle)": Clue scroll (hard) 1/99, "The hard clue scroll drop rate increases to 2/99 if a
     * ring of wealth (i) is worn", and "A prayer potion(2) is also received if the player would have received a hard
     * clue scroll whilst already having one." Rolled beside the table: as a table row after rows that already fill it,
     * it practically never came (rsmod-backlog#1610). The clue itself comes from the treasure trails content
     * (ClueDrops.resolver, as the Sepulchre's): a new trail of the tier, or null while the player already has a hard
     * clue (any step, any name), which gives the prayer potion instead.
     */
    private fun ProtectedAccess.rollHardClue(clue: Loot) {
        val ring = player.worn[Wearpos.Ring.slot]
        val wealth = ring != null && objTypes[ring].internalName?.startsWith(RING_OF_WEALTH_I) == true
        val chance = clue.numerator * if (wealth) 2 else 1
        if (random.of(clue.denominator) >= chance) return
        val scroll = ClueDrops.resolver?.resolve(player, HARD_TIER)
        val obj = scroll ?: ChestObjs.byName.getValue(PRAYER_POTION_2)
        invAddGatheredOrDrop(objTypes, objRepo, obj, 1)
    }

    private fun ProtectedAccess.give(entry: Loot) {
        val obj = ChestObjs.byName.getValue(entry.obj)
        val count = if (entry.max > entry.min) random.of(entry.min, entry.max) else entry.min
        invAddGatheredOrDrop(objTypes, objRepo, obj, count)
    }

    private companion object {
        const val PPM = 1_000_000
        const val ARDOUGNE_CASTLE_CHEST = "trapchest5"
        const val ROGUE_CHEST = "wilderness_rogue_chest"
        /** The table's hard clue rows (the Wiki's "Clue scroll (hard)"); the scroll given is the resolver's. */
        const val HARD_CLUE = "trail_clue_hard"
        const val HARD_TIER = "hard"
        const val RING_OF_WEALTH_I = "ring_of_wealth_i"
        // The Rogues' chest's own row (both tables have it), so ChestObjs knows it.
        const val PRAYER_POTION_2 = "2doseprayerrestore"
    }
}

internal object ChestData {
    class Chest(
        val title: String,
        val locs: List<String>,
        val level: Int,
        val xp: Double,
        val respawnTicks: Int,
        val loot: List<Loot>,
    )

    val chests: List<Chest> by lazy {
        val input =
            ChestData::class.java.getResourceAsStream("thieving_chests.tsv")
                ?: error("Thieving resource not found: thieving_chests.tsv")
        val out = ArrayList<Chest>()
        var header: List<String>? = null
        var loot = ArrayList<Loot>()
        fun flush() {
            val h = header ?: return
            out += Chest(h[1], h[2].split(','), h[3].toInt(), h[4].toDouble(), h[5].toInt(), loot)
            header = null
            loot = ArrayList()
        }
        for (raw in input.bufferedReader().use { it.readLines() }) {
            val line = raw.trimEnd()
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('\t')
            when (p[0]) {
                "chest" -> {
                    flush()
                    header = p
                }
                "loot" ->
                    loot +=
                        Loot(p[1], p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5].toInt(), p[6] == "1")
                else -> error("Unknown chest line: $raw")
            }
        }
        flush()
        out
    }
}

internal object ChestLocs : LocReferences() {
    val byName: Map<String, LocType> =
        ChestData.chests.flatMap { it.locs }.distinct().associateWith { find(it) }
}

internal object ChestObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        ChestData.chests.flatMap { c -> c.loot.map { it.obj } }.distinct().associateWith { find(it) }
}
