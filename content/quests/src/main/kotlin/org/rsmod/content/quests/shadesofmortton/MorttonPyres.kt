package org.rsmod.content.quests.shadesofmortton

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.BURNED
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.LOGS_ON_PYRE
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.PYRE_LOGS
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.REMAINS_ON_PYRE
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SACRED
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SHADES_OF_MORTTON
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.pairBound
import org.rsmod.events.EventBus
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Pyre logs, the funeral pyres and the Shade Catacombs (Shades of Mort'ton minigame, OSRS Wiki):
 * - sacred oil on logs makes pyre logs (2-4 doses by log, 5 Firemaking XP a dose; the oil works
 *   only for players who made their own, i.e. reached the quest's sacred-oil stage);
 * - a funeral pyre takes pyre logs ("Build" picks the best carried), then shade remains the logs
 *   can burn (Loar < Phrin < Riyl < Asyn < Fiyr < Urium), then is lit with a tinderbox: Wiki
 *   Firemaking XP by log and Prayer XP by log and remains, and a shade key (Wiki odds by remains)
 *   or coins (21%) appears on the nearest stone stand for that player for five minutes;
 * - the catacomb doors north of the town open with any shade key; inside, each metal door needs a
 *   key of that metal or better (not used up); a chest takes its matching key (used up).
 *
 * Simplified: no spirit-rising graphic; arctic pine / redwood pyres show the willow / magic logs;
 * the chests use compact authored loot tables (armour/runes by metal, the colour favouring the
 * better entries, the Wiki coin formula, swamp paste, fine cloth, a Flamtaer bag, rarely the
 * amulet of the damned) with no clue scrolls, coffins, locks, runescrolls, zealot robes or Undead
 * Zealots; the arrival room's north bronze door leads back out.
 */
class MorttonPyres
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Pyre(val log: PyreLog, var remains: Int)

    /** Pyres with logs on them, by the pyre's coords. */
    private val pyres = HashMap<CoordGrid, Pyre>()

    override fun ScriptContext.startup() {
        for (log in LOGS) {
            for (oil in SmObjs.sacred_oil) {
                if (!pairBound(eventBus, oil, log.logs())) onOpHeldU(oil, log.logs()) { makePyreLogs(log) }
            }
        }

        if (!isLocOpBound(SmLocs.pyre, 1)) onOpLoc1(SmLocs.pyre) { placeLogs(it.loc, null) }
        for (log in LOGS) locU(SmLocs.pyre, log.pyre()) { placeLogs(it, log) }
        for ((visual, type) in SmLocs.pyre_logs.withIndex()) {
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { placeRemains(it.loc, visual, null) }
            for ((tier, remains) in SmObjs.remains.withIndex()) locU(type, remains) { placeRemains(it, visual, tier) }
        }
        for ((visual, type) in SmLocs.pyre_bones.withIndex()) {
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { lightPyre(it.loc, visual) }
            locU(type, SmObjs.tinderbox) { lightPyre(it, visual) }
        }

        for (door in SmLocs.lair_entrance) {
            if (!isLocOpBound(door, 1)) onOpLoc1(door) { enterCatacombs() }
            for (key in SmObjs.keys.flatten()) locU(door, key) { enterCatacombs() }
        }
        for ((tier, door) in SmLocs.lair_doors.withIndex()) {
            if (!isLocOpBound(door, 1)) onOpLoc1(door) { openDoor(it.loc, tier) }
        }
        for ((metal, row) in SmLocs.chests.withIndex()) {
            for ((colour, chest) in row.withIndex()) {
                if (!isLocOpBound(chest, 1)) onOpLoc1(chest) { openChest(metal, colour) }
                locU(chest, SmObjs.keys[metal][colour]) { openChest(metal, colour) }
            }
        }
    }

    private fun ScriptContext.locU(loc: LocType, obj: ObjType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))) return
        onOpLocU(loc, obj) { action(it.loc) }
    }

    /* Pyre logs */

    private suspend fun ProtectedAccess.makePyreLogs(log: PyreLog) {
        if (player.questState(SHADES_OF_MORTTON) < SACRED) {
            mes("This sacred oil doesn't seem fresh. You should make your own.") // Wiki {{mes}}
            return
        }
        var made = 0
        // Wiki: a make-all; each log takes [PyreLog.doses] doses from the carried sacred oil.
        while (carries(log.logs()) && dosesCarried(SmObjs.sacred_oil) >= log.doses) {
            anim(SmSeqs.take)
            weakDelay(PYRE_LOG_DELAY)
            if (!carries(log.logs()) || !takeOil(log.doses)) break
            invDel(inv, log.logs())
            invAdd(inv, log.pyre())
            statAdvance(stats.firemaking, OIL_XP_PER_DOSE * log.doses * xpMods.get(player, stats.firemaking))
            made++
        }
        if (made == 0) {
            mes("You need ${log.doses} doses of sacred oil to treat these logs.") // Authored (not Wiki).
            return
        }
        mes("You use the sacred oil on the logs and get pyre logs.") // Wiki {{mes}}
        if (player.questState(SHADES_OF_MORTTON) == SACRED) player.setQuestState(SHADES_OF_MORTTON, PYRE_LOGS)
    }

    /** Takes [doses] doses of sacred oil, smallest vials first; false if not enough. */
    private fun ProtectedAccess.takeOil(doses: Int): Boolean {
        if (dosesCarried(SmObjs.sacred_oil) < doses) return false
        var left = doses
        while (left > 0) {
            val index = SmObjs.sacred_oil.indices.firstOrNull { carries(SmObjs.sacred_oil[it]) } ?: return false
            val have = index + 1
            val used = min(have, left)
            invDel(inv, SmObjs.sacred_oil[index])
            val rest = have - used
            invAdd(inv, if (rest == 0) SmObjs.vial else SmObjs.sacred_oil[rest - 1])
            left -= used
        }
        return true
    }

    /* The funeral pyres */

    private suspend fun ProtectedAccess.placeLogs(loc: BoundLocInfo, chosen: PyreLog?) {
        val log = chosen ?: LOGS.lastOrNull { carries(it.pyre()) }
        if (log == null) {
            mes("You need some pyre logs to build the pyre.") // Authored (not Wiki).
            return
        }
        anim(SmSeqs.take)
        delay(1)
        if (!carries(log.pyre())) return
        val info = locRepo.findExact(loc.coords, LocShape.CentrepieceStraight) ?: return
        if (info.id != SmLocs.pyre.id) return
        invDel(inv, log.pyre())
        locRepo.change(info, SmLocs.pyre_logs[log.visual], Int.MAX_VALUE)
        pyres[loc.coords] = Pyre(log, -1)
        mes("You put some logs on the pyre.") // Wiki {{mes}}
        if (player.questState(SHADES_OF_MORTTON) == PYRE_LOGS) player.setQuestState(SHADES_OF_MORTTON, LOGS_ON_PYRE)
    }

    private fun pyreAt(coords: CoordGrid, visual: Int): Pyre =
        pyres.getOrPut(coords) { Pyre(LOGS.first { it.visual == visual }, -1) }

    private suspend fun ProtectedAccess.placeRemains(loc: BoundLocInfo, visual: Int, chosen: Int?) {
        val pyre = pyreAt(loc.coords, visual)
        val tier = chosen ?: SmObjs.remains.indices.lastOrNull { it <= pyre.log.maxRemains && carries(SmObjs.remains[it]) }
        if (tier == null) {
            mes("You need some shade remains these logs can burn.") // Authored (not Wiki).
            return
        }
        if (tier > pyre.log.maxRemains) {
            mes("These pyre logs aren't good enough to cremate those remains.") // Authored (not Wiki).
            return
        }
        anim(SmSeqs.take)
        delay(1)
        if (!carries(SmObjs.remains[tier])) return
        val info = locRepo.findExact(loc.coords, LocShape.CentrepieceStraight) ?: return
        if (info.id != SmLocs.pyre_logs[visual].id) return
        invDel(inv, SmObjs.remains[tier])
        pyre.remains = tier
        locRepo.change(info, SmLocs.pyre_bones[visual], Int.MAX_VALUE)
        mes("You place the shade's remains on the logs.") // Wiki {{mes}}
        if (player.questState(SHADES_OF_MORTTON) == LOGS_ON_PYRE) {
            player.setQuestState(SHADES_OF_MORTTON, REMAINS_ON_PYRE)
        }
    }

    private suspend fun ProtectedAccess.lightPyre(loc: BoundLocInfo, visual: Int) {
        val pyre = pyreAt(loc.coords, visual)
        if (pyre.remains < 0) pyre.remains = 0
        if (!player.hasTool(SmObjs.tinderbox)) {
            mes("You need a tinderbox to light the pyre.") // Authored (not Wiki).
            return
        }
        if (stat(stats.firemaking) < pyre.log.level) {
            mes("You need a Firemaking level of ${pyre.log.level} to light these pyre logs.") // Authored (not Wiki).
            return
        }
        anim(SmSeqs.light)
        delay(LIGHT_DELAY)
        val info = locRepo.findExact(loc.coords, LocShape.CentrepieceStraight) ?: return
        if (info.id != SmLocs.pyre_bones[visual].id) return
        locRepo.change(info, SmLocs.pyre, Int.MAX_VALUE)
        pyres.remove(loc.coords)
        val remains = pyre.remains
        statAdvance(stats.firemaking, pyre.log.xp * xpMods.get(player, stats.firemaking))
        val prayer = pyre.log.prayer.getOrElse(remains) { pyre.log.prayer.last() }
        statAdvance(stats.prayer, prayer * xpMods.get(player, stats.prayer))
        // The transcript's {{tact|A reward appears on the stand}}.
        val (obj, count) = pyreReward(remains)
        val stand = STANDS.minByOrNull { it.chebyshevDistance(loc.coords) } ?: loc.coords
        objRepo.add(obj, stand, REWARD_TICKS, receiver = player, count = count)
        // Morytania Elite: "Cremate any Shade remains on a Magic or Redwood pyre."
        val pyreObj = pyre.log.pyre()
        if (pyreObj.id == SmObjs.magic_pyre.id || pyreObj.id == SmObjs.redwood_pyre.id) {
            diaries.complete(player, DiaryTask.MorytaniaCremateShade)
        }
        if (player.questState(SHADES_OF_MORTTON) == REMAINS_ON_PYRE) player.setQuestState(SHADES_OF_MORTTON, BURNED)
    }

    /** Wiki (minigame page, "Obtaining keys"): 21% coins, else a key of that remains' metals. */
    private fun pyreReward(remains: Int): Pair<ObjType, Int> {
        val reward = REWARDS[remains]
        if (rng.of(100) < COIN_CHANCE) return SmObjs.coins to rng.of(reward.coinsMin, reward.coinsMax)
        val total = reward.lowChance + reward.highChance
        val (metal, colours) =
            if (reward.low.isNotEmpty() && rng.of(total) < reward.lowChance) {
                reward.lowMetal to reward.low
            } else {
                reward.highMetal to reward.high
            }
        val colour = colours[rng.of(colours.size)]
        return SmObjs.keys[metal][colour] to 1
    }

    /* The Shade Catacombs */

    private fun ProtectedAccess.bestKeyTier(): Int =
        SmObjs.keys.indices.lastOrNull { metal -> SmObjs.keys[metal].any { carries(it) } } ?: -1

    private suspend fun ProtectedAccess.enterCatacombs() {
        if (!player.isQuestComplete(SHADES_OF_MORTTON) || bestKeyTier() < 0) {
            mes("You need a shade key to open these doors.") // Authored (not Wiki).
            return
        }
        telejump(CATACOMB_ARRIVAL)
        delay(1)
    }

    private suspend fun ProtectedAccess.openDoor(door: BoundLocInfo, tier: Int) {
        if (door.coords == EXIT_DOOR) {
            telejump(SURFACE)
            delay(1)
            return
        }
        if (bestKeyTier() < tier) {
            mes("You need a ${METALS[tier]} key or better to open this door.") // Authored (not Wiki).
            return
        }
        passThroughWall(door)
    }

    private suspend fun ProtectedAccess.openChest(metal: Int, colour: Int) {
        val key = SmObjs.keys[metal][colour]
        if (!carries(key)) {
            mes("This chest needs a matching ${METALS[metal]} key.") // Authored (not Wiki).
            return
        }
        anim(SmSeqs.open_chest)
        delay(1)
        if (!carries(key)) return
        invDel(inv, key)
        for ((obj, count) in chestLoot(metal, colour)) invAddOrDrop(objRepo, obj, count)
    }

    private fun ProtectedAccess.chestLoot(metal: Int, colour: Int): List<Pair<ObjType, Int>> {
        val loot = ArrayList<Pair<ObjType, Int>>()
        val table = CHEST_LOOT[metal]
        // Better colours roll more times and keep the best (later) entry.
        val rolls = 1 + colour / 2
        val pick = (0 until rolls).maxOf { rng.of(table.size) }
        val main = table[pick]
        val count = rng.of(main.min, main.max)
        loot += main.obj() to count
        val value = objTypes[main.obj()].cost * count
        val (low, high) = CHEST_COINS[metal]
        val roll = rng.of(low, high)
        if (roll > value) loot += SmObjs.coins to (roll - value) / 3
        if (rng.of(2) == 0) loot += SmObjs.paste to rng.of(10, 50)
        if (rng.of(FINE_CLOTH_CHANCE[metal]) == 0) loot += SmObjs.fine_cloth to 1
        if (metal > 0 && rng.of(BAG_CHANCE) == 0 && !smOwns(SmObjs.flamtaer_bag)) loot += SmObjs.flamtaer_bag to 1
        if (metal >= 3 && rng.of(DAMNED_CHANCE[metal]) == 0) loot += SmObjs.damned_amulet to 1
        return loot
    }

    private class PyreLog(
        val logs: () -> ObjType,
        val pyre: () -> ObjType,
        val doses: Int,
        val level: Int,
        val xp: Double,
        val maxRemains: Int,
        val visual: Int,
        val prayer: List<Double>,
    )

    private class KeyReward(
        val coinsMin: Int,
        val coinsMax: Int,
        val lowMetal: Int,
        val low: List<Int>,
        val lowChance: Int,
        val highMetal: Int,
        val high: List<Int>,
        val highChance: Int,
    )

    private class Loot(val obj: () -> ObjType, val min: Int, val max: Int)

    private companion object {
        const val PYRE_LOG_DELAY = 2
        const val LIGHT_DELAY = 3
        const val OIL_XP_PER_DOSE = 5.0
        const val REWARD_TICKS = 500
        const val COIN_CHANCE = 21
        const val BAG_CHANCE = 50

        const val RED = 0
        const val BROWN = 1
        const val CRIMSON = 2
        const val BLACK = 3
        const val PURPLE = 4

        val METALS = listOf("bronze", "steel", "black", "silver", "gold")

        /**
         * Wiki pyre tables (minigame page): log, oil doses, Firemaking level / XP, best remains it
         * burns (0 Loar .. 5 Urium), the pyre loc shown, and Prayer XP by remains.
         */
        val LOGS =
            listOf(
                PyreLog({ SmObjs.logs }, { SmObjs.pyre_logs }, 2, 5, 50.0, 1, 0, listOf(25.0, 37.5)),
                PyreLog({ SmObjs.oak_logs }, { SmObjs.oak_pyre }, 2, 20, 70.0, 1, 1, listOf(33.0, 45.5)),
                PyreLog({ SmObjs.willow_logs }, { SmObjs.willow_pyre }, 3, 35, 100.0, 2, 2, listOf(33.5, 46.0, 61.0)),
                PyreLog({ SmObjs.teak_logs }, { SmObjs.teak_pyre }, 3, 40, 120.0, 2, 3, listOf(33.7, 46.2, 61.2)),
                PyreLog({ SmObjs.arctic_logs }, { SmObjs.arctic_pyre }, 2, 47, 158.5, 2, 2, listOf(33.9, 46.4, 61.4)),
                PyreLog({ SmObjs.maple_logs }, { SmObjs.maple_pyre }, 3, 50, 175.0, 2, 4, listOf(34.0, 46.5, 61.5)),
                PyreLog(
                    { SmObjs.mahogany_logs },
                    { SmObjs.mahogany_pyre },
                    3,
                    55,
                    210.0,
                    2,
                    5,
                    listOf(34.3, 46.8, 61.8),
                ),
                PyreLog({ SmObjs.yew_logs }, { SmObjs.yew_pyre }, 4, 65, 255.0, 3, 6, listOf(34.5, 47.0, 62.0, 79.5)),
                PyreLog(
                    { SmObjs.magic_logs },
                    { SmObjs.magic_pyre },
                    4,
                    80,
                    404.5,
                    4,
                    7,
                    listOf(35.0, 47.5, 62.5, 80.0, 100.0),
                ),
                PyreLog(
                    { SmObjs.redwood_logs },
                    { SmObjs.redwood_pyre },
                    4,
                    95,
                    500.0,
                    5,
                    7,
                    listOf(35.5, 48.0, 63.0, 80.5, 100.5, 120.5),
                ),
            )

        /** Wiki "Obtaining keys": coins, then the low / high metal keys and their chances. */
        val REWARDS =
            listOf(
                KeyReward(200, 300, 0, emptyList(), 0, 0, listOf(RED, BROWN, CRIMSON), 79),
                KeyReward(400, 500, 0, listOf(BLACK, PURPLE), 125, 1, listOf(RED, BROWN, CRIMSON), 665),
                KeyReward(600, 700, 1, listOf(BLACK, PURPLE), 125, 2, listOf(RED, BROWN, CRIMSON), 665),
                KeyReward(800, 900, 2, listOf(CRIMSON, BLACK, PURPLE), 282, 3, listOf(RED, BROWN), 508),
                KeyReward(2000, 4000, 3, listOf(BROWN, CRIMSON, BLACK, PURPLE), 634, 4, listOf(RED), 156),
                KeyReward(2000, 7000, 0, emptyList(), 0, 4, listOf(RED, BROWN, CRIMSON, BLACK, PURPLE), 79),
            )

        /** Wiki "Coin amounts": the chest's coin roll bounds by metal. */
        val CHEST_COINS = listOf(400 to 600, 900 to 1100, 1500 to 2000, 3600 to 7000, 4500 to 9500)

        val FINE_CLOTH_CHANCE = intArrayOf(40, 30, 20, 12, 8)
        val DAMNED_CHANCE = intArrayOf(0, 0, 0, 150, 100)

        /** Compact main-loot tables by metal (Wiki tiers: steel-mithril .. adamant-dragon), worst first. */
        val CHEST_LOOT =
            listOf(
                listOf(
                    Loot({ SmObjs.chaos_rune }, 15, 25),
                    Loot({ SmObjs.cosmic_rune }, 10, 20),
                    Loot({ SmObjs.steel_full_helm }, 1, 1),
                    Loot({ SmObjs.steel_kiteshield }, 1, 1),
                    Loot({ SmObjs.steel_platelegs }, 1, 1),
                    Loot({ SmObjs.steel_platebody }, 1, 1),
                    Loot({ SmObjs.nature_rune }, 8, 15),
                    Loot({ SmObjs.mithril_full_helm }, 1, 1),
                    Loot({ SmObjs.mithril_kiteshield }, 1, 1),
                ),
                listOf(
                    Loot({ SmObjs.steel_platelegs }, 1, 1),
                    Loot({ SmObjs.steel_platebody }, 1, 1),
                    Loot({ SmObjs.nature_rune }, 15, 25),
                    Loot({ SmObjs.mithril_platelegs }, 1, 1),
                    Loot({ SmObjs.mithril_platebody }, 1, 1),
                    Loot({ SmObjs.law_rune }, 10, 20),
                    Loot({ SmObjs.death_rune }, 10, 15),
                    Loot({ SmObjs.adamant_full_helm }, 1, 1),
                    Loot({ SmObjs.adamant_kiteshield }, 1, 1),
                ),
                listOf(
                    Loot({ SmObjs.black_full_helm }, 1, 1),
                    Loot({ SmObjs.black_kiteshield }, 1, 1),
                    Loot({ SmObjs.black_platelegs }, 1, 1),
                    Loot({ SmObjs.black_platebody }, 1, 1),
                    Loot({ SmObjs.law_rune }, 15, 25),
                    Loot({ SmObjs.death_rune }, 15, 25),
                    Loot({ SmObjs.adamant_platelegs }, 1, 1),
                    Loot({ SmObjs.blood_rune }, 8, 15),
                    Loot({ SmObjs.adamant_platebody }, 1, 1),
                ),
                listOf(
                    Loot({ SmObjs.black_platebody }, 1, 1),
                    Loot({ SmObjs.adamant_platelegs }, 1, 1),
                    Loot({ SmObjs.adamant_platebody }, 1, 1),
                    Loot({ SmObjs.death_rune }, 30, 50),
                    Loot({ SmObjs.rune_full_helm }, 1, 1),
                    Loot({ SmObjs.blood_rune }, 20, 30),
                    Loot({ SmObjs.rune_kiteshield }, 1, 1),
                    Loot({ SmObjs.rune_platelegs }, 1, 1),
                ),
                listOf(
                    Loot({ SmObjs.adamant_platebody }, 1, 1),
                    Loot({ SmObjs.death_rune }, 50, 80),
                    Loot({ SmObjs.rune_kiteshield }, 1, 1),
                    Loot({ SmObjs.blood_rune }, 40, 60),
                    Loot({ SmObjs.rune_platelegs }, 1, 1),
                    Loot({ SmObjs.rune_platebody }, 1, 1),
                    Loot({ SmObjs.dragon_dagger }, 1, 1),
                    Loot({ SmObjs.dragon_med_helm }, 1, 1),
                    Loot({ SmObjs.dragon_longsword }, 1, 1),
                ),
            )

        /** The stone stands beside the funeral pyres (rev 243 map, `pyre_stand`). */
        val STANDS =
            listOf(
                CoordGrid(3461, 3282, 0),
                CoordGrid(3461, 3294, 0),
                CoordGrid(3463, 3270, 0),
                CoordGrid(3465, 3278, 0),
                CoordGrid(3465, 3286, 0),
                CoordGrid(3465, 3290, 0),
                CoordGrid(3465, 3298, 0),
                CoordGrid(3467, 3266, 0),
                CoordGrid(3467, 3274, 0),
                CoordGrid(3469, 3282, 0),
                CoordGrid(3469, 3294, 0),
                CoordGrid(3471, 3270, 0),
                CoordGrid(3472, 3268, 0),
                CoordGrid(3476, 3264, 0),
                CoordGrid(3476, 3272, 0),
                CoordGrid(3480, 3268, 0),
                CoordGrid(3496, 3268, 0),
                CoordGrid(3500, 3264, 0),
                CoordGrid(3500, 3272, 0),
                CoordGrid(3503, 3275, 0),
                CoordGrid(3504, 3268, 0),
                CoordGrid(3507, 3271, 0),
                CoordGrid(3507, 3279, 0),
                CoordGrid(3511, 3275, 0),
            )

        /** Rev 243 map: the catacombs' arrival room (between the braziers) and its north door. */
        val CATACOMB_ARRIVAL = CoordGrid(3493, 9723, 0)
        val EXIT_DOOR = CoordGrid(3493, 9726, 0)
        /** Outside the hillside doors (`shadelairentrance*` 3484-3485,3320-3321): north, their only free side. */
        val SURFACE = CoordGrid(3484, 3322, 0)
    }
}
