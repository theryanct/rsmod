package org.rsmod.content.skills.mining.scripts

import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.gatheredStacksInto
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onApLocU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeTicks
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Motherlode Mine (OSRS Wiki "Motherlode Mine", "Pay-dirt", "Prospector Percy's Nugget Shop"):
 * - The map places only depleted ore veins; the first login after boot makes every vein minable
 *   and fixes the struts and wheels ([MotherlodeData], from tools/mining/motherlode_scan.py).
 * - Ore veins (30 Mining, 57 on the upper level): any pickaxe, success chance 60-105/256, one
 *   pay-dirt and 60 xp per success. A vein depletes 23-27 s (upper level 36-40 s) after its first
 *   pay-dirt and returns [VEIN_RESPAWN] ticks later.
 * - Hopper: "Deposit" / use pay-dirt. Each pay-dirt rolls its ore by the Wiki's cascade (nugget,
 *   runite, adamantite, mithril, gold, else coal; each needs its rock's Mining level) and gives
 *   the bonus xp. The sack holds 108 (189 with the bigger sack). Ores arrive straight away while
 *   a water wheel turns; with both wheels broken, deposits wait until a strut is fixed.
 * - Struts break now and then on deposits (both struts of a wheel stop it); "Hammer" with a
 *   hammer repairs at 12% (level 1) to 27% (level 99 Smithing) per tick for 1.5x Smithing level xp.
 * - Sack "Search": ores into free inventory slots (best first), nuggets always.
 * - Rockfalls: mine them away (10 xp); they come back later.
 * - Prospector Percy: "Trade" is the generated Prospector Percy's Nugget Shop (generic-shops
 *   currency_shops.tsv: the shop interface paid in golden nuggets, Wiki stock and prices); "Talk-to"
 *   is his transcript, whose "anything else I can unlock" sells the upgrades below.
 * - The upper level: Percy sells the restricted mine (100 nuggets, 57 Mining unboosted) and its
 *   hopper (50); the ladder north of the bank chest climbs between the levels (multiloc on
 *   motherlode_in_restricted_area). Upper veins (motherlode.tsv column 6) need 57 Mining.
 * Not included: gems from veins, shortcuts, the Falador diary.
 */
class Motherlode
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private var initialised = false

    /** Strut tiles in [MotherlodeData.struts] order, fixed or not (world-wide, as in OSRS). */
    private val strutFixed = BooleanArray(MotherlodeData.struts.size) { true }

    /** Vein tile -> map clock at which it depletes (set by its first pay-dirt). */
    private val depleteAt = HashMap<CoordGrid, Int>()

    /** Depleted veins waiting to come back: (vein, respawn clock). */
    private val respawns = ArrayList<Pair<MotherlodeData.Vein, Int>>()

    private val veinsByCoords by lazy { MotherlodeData.veins.associateBy { it.coords } }

    override fun ScriptContext.startup() {
        onPlayerLogin {
            setUpMine()
            // The ladder's varbit sits on a temp varp: restore which ladder climbs from the saved flag.
            val upstairs = (player.vars[MotherlodeVarps.flags] and FLAG_UPSTAIRS) != 0
            VarPlayerIntMapSetter.set(player, MotherlodeVarBits.restricted, if (upstairs) 1 else 0)
        }
        for (active in MotherlodeLocs.active.values.distinct()) {
            bindLoc1(active) { mineVein(it) }
        }
        bindLoc1(MotherlodeLocs.hopper) { deposit(it) }
        onOpLocU(MotherlodeLocs.hopper, MotherlodeObjs.paydirt) { deposit(it.loc) }
        // The upper hopper is walled in on three sides (motherlode_wall) with an open rail to the west
        // (blockrange=no): no tile reaches it by walking, so it is used across the rail.
        onApLoc1(MotherlodeLocs.hopper) { if (isWithinApRange(it.loc, HOPPER_REACH)) deposit(it.loc) }
        onApLocU(MotherlodeLocs.hopper, MotherlodeObjs.paydirt) {
            if (isWithinApRange(it.loc, HOPPER_REACH)) deposit(it.loc)
        }
        bindLoc1(MotherlodeLocs.ladder_bottom) { climbUp() }
        bindLoc1(MotherlodeLocs.ladder_top) { climbDown() }
        bindLoc1(MotherlodeLocs.strut_broken) { repairStrut(it) }
        // Using a hammer on the strut repairs it too (Ryan's find: OpLocT was unhandled).
        onOpLocU(MotherlodeLocs.strut_broken, MotherlodeObjs.hammer) { repairStrut(it.loc) }
        onOpLocU(MotherlodeLocs.strut_broken, MotherlodeObjs.imcando_hammer) { repairStrut(it.loc) }
        bindLoc1(MotherlodeLocs.sack) { searchSack() }
        bindLoc1(MotherlodeLocs.rockfall_1) { clearRockfall(it) }
        bindLoc1(MotherlodeLocs.rockfall_2) { clearRockfall(it) }
        bindLoc1(MotherlodeLocs.entrance) {
            setUpstairs(false)
            telejump(arrival(INSIDE))
        }
        bindLoc1(MotherlodeLocs.exit) { telejump(arrival(OUTSIDE)) }
        bindLoc1(MotherlodeLocs.entrance_guild) { enterFromGuild() }
        bindLoc1(MotherlodeLocs.exit_guild) { telejump(arrival(GUILD_OUTSIDE)) }
        // Trade (op 3) is the generated Prospector Percy's Nugget Shop (generic-shops currency_shops.tsv).
        if (!isNpcOpBound(MotherlodeNpcs.percy, 1)) onOpNpc1(MotherlodeNpcs.percy) { talk(it.npc) }
        onPlayerQueueWithArgs<Int>(MiningQueues.strut_repair) { strutRoll(it.args) }
    }

    private fun ScriptContext.bindLoc1(type: LocType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (isLocOpBound(type, 1)) return
        onOpLoc1(type) { action(it.loc) }
    }

    /* World set-up */

    private fun setUpMine() {
        if (initialised) return
        initialised = true
        for (vein in MotherlodeData.veins) {
            val loc = locRepo.findExact(vein.coords, MotherlodeLocs.depleted.getValue(vein.depleted)) ?: continue
            locRepo.change(loc, MotherlodeLocs.active.getValue(vein.depleted), PERMANENT)
        }
        for (index in MotherlodeData.struts.indices) setStrut(index, fixed = true)
    }

    private fun setStrut(index: Int, fixed: Boolean) {
        strutFixed[index] = fixed
        val coords = MotherlodeData.struts[index]
        val current =
            locRepo.findExact(coords, MotherlodeLocs.strut_broken)
                ?: locRepo.findExact(coords, MotherlodeLocs.strut_fixed)
        if (current != null) {
            val into = if (fixed) MotherlodeLocs.strut_fixed else MotherlodeLocs.strut_broken
            locRepo.change(current, into, PERMANENT)
        }
        for ((wheel, coordsOfWheel) in MotherlodeData.wheels.withIndex()) {
            val turning = wheelTurns(wheel)
            val loc =
                locRepo.findExact(coordsOfWheel, MotherlodeLocs.wheel_broken)
                    ?: locRepo.findExact(coordsOfWheel, MotherlodeLocs.wheel_fixed)
                    ?: continue
            val into = if (turning) MotherlodeLocs.wheel_fixed else MotherlodeLocs.wheel_broken
            locRepo.change(loc, into, PERMANENT)
        }
    }

    /** A wheel turns while both of its struts (same row, z next to the wheel) are fixed. */
    private fun wheelTurns(wheel: Int): Boolean {
        val wheelCoords = MotherlodeData.wheels[wheel]
        return MotherlodeData.struts.withIndex().filter { (_, s) -> abs(s.z - wheelCoords.z) <= 2 }.all {
            strutFixed[it.index]
        }
    }

    private fun waterFlows(): Boolean = MotherlodeData.wheels.indices.any { wheelTurns(it) }

    private fun processRespawns() {
        val due = respawns.filter { it.second <= this@Motherlode.mapClock.cycle }
        if (due.isEmpty()) return
        respawns.removeAll(due.toSet())
        for ((vein, _) in due) {
            val loc = locRepo.findExact(vein.coords, MotherlodeLocs.depleted.getValue(vein.depleted)) ?: continue
            locRepo.change(loc, MotherlodeLocs.active.getValue(vein.depleted), PERMANENT)
        }
    }

    /* Veins */

    private fun ProtectedAccess.mineVein(loc: BoundLocInfo) {
        processRespawns()
        val vein = veinsByCoords[loc.coords] ?: return
        val upper = vein.upper
        val required = if (upper) UPPER_LEVEL else MINE_LEVEL
        if (player.miningLvl < required) {
            mes("You need a Mining level of $required to mine here.")
            return
        }
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine this rock.")
            return
        }
        if (inv.isFull()) {
            mes("Your inventory is too full to hold any more pay-dirt.")
            return
        }
        val carried = invTotal(inv, MotherlodeObjs.paydirt)
        if (oreTotal() + pending() + carried >= capacity()) {
            mes("You already have enough pay-dirt to fill the sack.")
            return
        }
        val pickaxeType = objTypes[pickaxe]
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(pickaxeType.pickaxeAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + pickaxeType.pickaxeTicks
            spam("You swing your pick at the rock.")
        } else if (actionDelay == mapClock) {
            if (statRandom(stats.mining, PAYDIRT_LOW, PAYDIRT_HIGH, invisibleLvls)) {
                invAdd(inv, MotherlodeObjs.paydirt)
                statAdvance(stats.mining, PAYDIRT_XP * xpMods.get(player, stats.mining))
                val at = depleteAt.getOrPut(vein.coords) {
                    this@Motherlode.mapClock.cycle + if (upper) random.of(60, 66) else random.of(38, 45)
                }
                val keep = player.isFeatureOn(Feature.ResourcesNeverDeplete)
                if (this@Motherlode.mapClock.cycle >= at && !keep) {
                    depleteAt.remove(vein.coords)
                    val current = locRepo.findExact(vein.coords, MotherlodeLocs.active.getValue(vein.depleted))
                    if (current != null) {
                        locRepo.change(current, MotherlodeLocs.depleted.getValue(vein.depleted), PERMANENT)
                        respawns += vein to (this@Motherlode.mapClock.cycle + VEIN_RESPAWN)
                    }
                    resetAnim()
                    return
                }
            }
            actionDelay = mapClock + pickaxeType.pickaxeTicks
        }
        opLoc1(loc)
    }

    /* Hopper and sack */

    private fun ProtectedAccess.capacity(): Int =
        if ((vars[MotherlodeVarps.flags] and FLAG_BIGGER_SACK) != 0) BIGGER_SACK else SACK

    private fun ProtectedAccess.sackTotal(): Int = MotherlodeVarps.sack.sumOf { vars[it] }

    /**
     * What fills the sack: ores only. Nuggets are a stack, and at a boosted minigame multiplier one
     * hit is 100 of them, which counted as 100 pay-dirt filled the 81-space sack (Ryan 12-07).
     */
    private fun ProtectedAccess.oreTotal(): Int =
        sackTotal() - vars[MotherlodeVarps.sack[MotherlodeData.NUGGET]]

    private fun ProtectedAccess.pending(): Int = vars[MotherlodeVarps.pending]

    private fun ProtectedAccess.deposit(hopper: BoundLocInfo) {
        if (hopper.coords == UPPER_HOPPER && !hasFlag(FLAG_HOPPER)) {
            // Authored (not Wiki): Percy sells the restricted hopper.
            mes("You need to buy access to this hopper from Prospector Percy first.")
            return
        }
        val carried = invTotal(inv, MotherlodeObjs.paydirt)
        if (carried == 0) {
            mes("You don't have any pay-dirt to put in the hopper.")
            return
        }
        val space = capacity() - oreTotal() - pending()
        val count = minOf(carried, space)
        if (count <= 0) {
            mes("The sack is full; search it before adding more pay-dirt.")
            return
        }
        invDel(inv, MotherlodeObjs.paydirt, count)
        anim(MotherlodeSeqs.deposit)
        vars[MotherlodeVarps.pending] = pending() + count
        if (random.of(1, STRUT_BREAK_CHANCE) == 1) {
            val fixed = strutFixed.indices.filter { strutFixed[it] }
            if (fixed.isNotEmpty()) setStrut(fixed[random.of(0, fixed.size - 1)], fixed = false)
        }
        if (waterFlows()) {
            flush()
            mes("You add the pay-dirt to the hopper.")
        } else {
            mes("You add the pay-dirt to the hopper, but the water wheels have stopped.")
        }
    }

    /** Pay-dirt waiting in the water circuit reaches the sack (ores rolled, bonus xp given). */
    private fun ProtectedAccess.flush() {
        val count = pending()
        if (count == 0 || !waterFlows()) return
        vars[MotherlodeVarps.pending] = 0
        var xp = 0.0
        val counts = IntArray(MotherlodeData.ores.size)
        var hits = 0
        repeat(count) {
            val ore = rollOre()
            // Golden nuggets are MLM's reward currency: x the minigame point multiplier (Ryan
            // 12-06; 1x = the Wiki's one per roll). Ores and xp are unchanged.
            if (ore == MotherlodeData.NUGGET) hits++
            counts[ore] += if (ore == MotherlodeData.NUGGET) player.minigamePoints(1) else 1
            xp += MotherlodeData.ores[ore].bonusXp
        }
        GameplayLog.reward(player) {
            "mlm=flush paydirt=$count nugget_hits=$hits nuggets=${counts[MotherlodeData.NUGGET]}"
        }
        for ((i, varp) in MotherlodeVarps.sack.withIndex()) vars[varp] = vars[varp] + counts[i]
        if (xp > 0) statAdvance(stats.mining, xp * xpMods.get(player, stats.mining))
        syncSack()
        if (oreTotal() >= capacity()) mes("Some ore is ready to be collected from the sack. It's getting full.")
    }

    /** Wiki cascade: try nugget, runite, adamantite, mithril, gold in turn; coal otherwise. */
    private fun ProtectedAccess.rollOre(): Int {
        val level = player.miningLvl
        for ((index, ore) in MotherlodeData.ores.withIndex()) {
            if (ore.low == null || level < ore.level) continue
            if (statRandom(stats.mining, ore.low, ore.high!!, invisibleLvls)) return index
        }
        return MotherlodeData.COAL
    }

    private fun ProtectedAccess.syncSack() {
        vars[MotherlodeVarBits.sack_transmit] = minOf(oreTotal(), 255)
    }

    private fun ProtectedAccess.searchSack() {
        flush()
        if (sackTotal() == 0) {
            mes(if (pending() > 0) "The water wheels need fixing before the pay-dirt reaches the sack." else "The sack is empty.")
            return
        }
        // Nuggets stack; ores fill the free slots, best ore first.
        val nuggets = vars[MotherlodeVarps.sack[MotherlodeData.NUGGET]]
        if (nuggets > 0) {
            // Nuggets stay in the sack when there is no room for them (no silent loss).
            val added = invAdd(inv, MotherlodeObjs.nugget, nuggets).success
            if (added) vars[MotherlodeVarps.sack[MotherlodeData.NUGGET]] = 0
            GameplayLog.reward(player) { "mlm=search nuggets=$nuggets added=$added" }
        }
        var taken = 0
        for (index in MotherlodeData.collectOrder) {
            val varp = MotherlodeVarps.sack[index]
            val type = MotherlodeObjs.ores.getValue(MotherlodeData.ores[index].obj)
            // Noted gathering: a held note stack keeps taking ore with a full inventory.
            while (vars[varp] > 0 && (!inv.isFull() || gatheredStacksInto(objTypes, type))) {
                invAddGathered(type)
                vars[varp] = vars[varp] - 1
                taken++
            }
        }
        syncSack()
        if (taken == 0 && nuggets == 0) {
            mes("You don't have any inventory space.")
        } else {
            mes("You collect your ore from the sack.")
        }
    }

    /* Struts and rockfalls */

    private suspend fun ProtectedAccess.repairStrut(loc: BoundLocInfo) {
        val index = MotherlodeData.struts.indexOf(loc.coords)
        if (index < 0 || strutFixed[index]) return
        if (MotherlodeObjs.hammer !in inv && MotherlodeObjs.imcando_hammer !in inv) {
            mes("You need a hammer to repair the strut.")
            return
        }
        mes("You start repairing the strut.")
        strutSwing(index)
    }

    /**
     * One hammer swing; the repair roll is next tick. Repeats on a weak queue until the strut is
     * fixed, so a walk or any click stops it (a `delay()` loop dropped those clicks).
     */
    private fun ProtectedAccess.strutSwing(index: Int) {
        if (strutFixed[index]) return
        anim(MotherlodeSeqs.hammer)
        weakQueue(MiningQueues.strut_repair, 1, index)
    }

    private fun ProtectedAccess.strutRoll(index: Int) {
        if (strutFixed[index]) return
        val level = player.smithingLvl
        val chance = 12 + (15 * (level - 1)) / 98
        if (random.of(1, 100) <= chance) {
            setStrut(index, fixed = true)
            statAdvance(stats.smithing, 1.5 * level * xpMods.get(player, stats.smithing))
            mes("You repair the strut.")
            // Falador Easy: "Repair a broken strut in the Motherlode Mine."
            diaries.complete(player, DiaryTask.FaladorStrut)
            flush()
            return
        }
        strutSwing(index)
    }

    private fun ProtectedAccess.clearRockfall(loc: BoundLocInfo) {
        if (Mining.findPickaxe(player, objTypes) == null) {
            mes("You need a pickaxe to clear the rockfall.")
            return
        }
        val current =
            locRepo.findExact(loc.coords, MotherlodeLocs.rockfall_1)
                ?: locRepo.findExact(loc.coords, MotherlodeLocs.rockfall_2)
                ?: return
        locRepo.del(current, ROCKFALL_RESPAWN)
        statAdvance(stats.mining, ROCKFALL_XP * xpMods.get(player, stats.mining))
        mes("You clear the rockfall.")
    }

    /* Travel */

    private fun ProtectedAccess.enterFromGuild() {
        if (player.miningLvl < GUILD_LEVEL) {
            mes("You need a Mining level of $GUILD_LEVEL to use this entrance.")
            return
        }
        setUpstairs(false)
        telejump(arrival(GUILD_INSIDE))
    }

    private fun arrival(pin: CoordGrid): CoordGrid {
        if ((collision[pin.x, pin.z, pin.level] and BLOCKED) == 0) return pin
        for (r in 1..ARRIVAL_RADIUS) {
            for (dz in -r..r) {
                for (dx in -r..r) {
                    if (maxOf(abs(dx), abs(dz)) != r) continue
                    val tile = pin.translate(dx, dz)
                    if ((collision[tile.x, tile.z, tile.level] and BLOCKED) == 0) return tile
                }
            }
        }
        return pin
    }

    /* Prospector Percy (Transcript:Prospector Percy, standard dialogue) */

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val access = this
        var trade = false
        startDialogue(npc) {
            chatNpc(
                angry,
                "Git back ter work, ye young varmint! There's treasure in them walls, and it's not gonna mine " +
                    "itself while ye stand here yappin'.",
            )
            while (true) {
                val pick =
                    choice5(
                        "How do I mine here?", 1,
                        "Would you like to trade?", 2,
                        "Tell me about yourself.", 3,
                        "Is there anything else I can unlock here?", 4,
                        "I'll leave you alone.", 5,
                    )
                when (pick) {
                    1 -> {
                        chatPlayer(quiz, "How do I mine here?")
                        chatNpc(
                            neutral,
                            "Git ahold of yer pickaxe, find a vein of ore, and set to work. If ye got a bit of " +
                                "skill, ye'll have a pocket o' pay- dirt in no time.",
                        )
                        chatNpc(
                            neutral,
                            "I've built me a contraption to wash the pay-dirt. Just drop yer pay-dirt in the " +
                                "hopper, an' wait fer it at the other end.",
                        )
                        chatNpc(
                            neutral,
                            "I won't charge ye fer usin' my contraption, but ye'd better fix it yerself when it " +
                                "breaks. A good whack with a hammer usually settles it.",
                        )
                        chatNpc(
                            angry,
                            "Now will ye be gettin' to work now, or are ye gonna keep yappin' like a doggone " +
                                "galoot?",
                        )
                    }
                    2 -> {
                        chatPlayer(quiz, "Would you like to trade?")
                        chatNpc(
                            neutral,
                            "If ye've found yerself some golden nuggets in this 'ere mine, I'll do you a swap, yeah.",
                        )
                        trade = true
                        return@startDialogue
                    }
                    3 -> {
                        chatPlayer(quiz, "Tell me about yourself.")
                        chatNpc(
                            happy,
                            "Why, I'm Percy. Prospector Percy, the roughest, toughest, gruffest miner in the land. " +
                                "I've been pannin' fer gold since I were a young-un, and here's where I've struck " +
                                "it lucky.",
                        )
                        val language =
                            choice2(
                                "Excuse me, but what language are you speaking?", true,
                                "You discovered this mine?", false,
                            )
                        if (language) {
                            chatPlayer(confused, "Excuse me, but what language are you speaking?")
                            chatNpc(
                                angry,
                                "Don't ye give me any of yer lip, ye dern varmint! Young'uns these days got no " +
                                    "respect.",
                            )
                            chatPlayer(neutral, "Do go on.")
                        } else {
                            chatPlayer(quiz, "You discovered this mine?")
                        }
                        chatNpc(
                            neutral,
                            "This here's the richest seam of ore I've found in all my days. After I built a " +
                                "contraption for washing the pay- dirt, the dwarves let me run things down here.",
                        )
                        chatNpc(
                            angry,
                            "Now, have ye any more idjit questions, or are ye ready to do some real work?",
                        )
                    }
                    4 -> if (unlocks(access)) return@startDialogue
                    else -> {
                        chatPlayer(neutral, "I'll leave you alone.")
                        chatNpc(angry, "Dern straight ye will.")
                        return@startDialogue
                    }
                }
            }
        }
        if (trade) ShopDirectory.open(this, NUGGET_SHOP)
    }

    /**
     * "Is there anything else I can unlock here?" (Transcript:Prospector Percy): the one-time
     * upgrades, the restricted mine (100 nuggets, 57 Mining unboosted), the bigger sack (200) and the
     * restricted hopper (50). True when the conversation ends.
     */
    private suspend fun Dialogue.unlocks(access: ProtectedAccess): Boolean {
        chatPlayer(quiz, "Is there anything else I can unlock here?")
        while (true) {
            val upper = access.hasFlag(FLAG_UPPER)
            val sack = access.hasFlag(FLAG_BIGGER_SACK)
            val hopper = access.hasFlag(FLAG_HOPPER)
            if (upper && sack && hopper) {
                chatNpc(neutral, ALL_OWNED)
                return false
            }
            chatNpc(neutral, "Let me have a think...")
            if (!upper) {
                chatNpc(
                    neutral,
                    "If ye've got level 57 Mining, ye could pay to use my restricted mine, up the ladder. 100 " +
                        "nuggets gives unlimited access.",
                )
            }
            if (!sack) {
                chatNpc(
                    neutral,
                    "How would ye like it if the sack were bigger? I'll let ye have more ore in there if ye pays " +
                        "me 200 nuggets.",
                )
            }
            if (!hopper) {
                chatNpc(
                    neutral,
                    if (upper) {
                        "I can give ye access to a special hopper in the restricted mine for 50 nuggets, it " +
                            "connects to the hopper down here."
                    } else {
                        "I can give ye access to a special hopper in the restricted mine for 50 nuggets, but you'll " +
                            "need access to the restricted mine first."
                    },
                )
            }
            val options = buildList {
                if (!upper) add("Restricted mine access: $UPPER_PRICE nuggets" to FLAG_UPPER)
                if (!sack) add("Bigger sack: $BIGGER_SACK_PRICE nuggets" to FLAG_BIGGER_SACK)
                if (!hopper) add("Restricted hopper: $HOPPER_PRICE nuggets" to FLAG_HOPPER)
                add("Cancel" to 0)
            }
            val bought =
                when (val flag = choose(options)) {
                    FLAG_UPPER -> buyUpper(access)
                    FLAG_BIGGER_SACK -> buySack(access)
                    FLAG_HOPPER -> buyHopper(access)
                    else -> return false.also { check(flag == 0) }
                }
            if (!bought) {
                chatPlayer(quiz, "Is there anything else I can unlock here?")
                continue
            }
            if (access.hasFlag(FLAG_UPPER) && access.hasFlag(FLAG_BIGGER_SACK) && access.hasFlag(FLAG_HOPPER)) {
                chatNpc(neutral, ALL_OWNED)
                return true
            }
            chatPlayer(quiz, "Is there anything else I can unlock here?")
        }
    }

    private suspend fun Dialogue.choose(options: List<Pair<String, Int>>): Int =
        when (options.size) {
            2 -> choice2(options[0].first, options[0].second, options[1].first, options[1].second)
            3 ->
                choice3(
                    options[0].first, options[0].second,
                    options[1].first, options[1].second,
                    options[2].first, options[2].second,
                )
            else ->
                choice4(
                    options[0].first, options[0].second,
                    options[1].first, options[1].second,
                    options[2].first, options[2].second,
                    options[3].first, options[3].second,
                )
        }

    private fun ProtectedAccess.hasFlag(flag: Int): Boolean = (vars[MotherlodeVarps.flags] and flag) != 0

    private fun ProtectedAccess.setFlag(flag: Int) {
        vars[MotherlodeVarps.flags] = vars[MotherlodeVarps.flags] or flag
    }

    /** "That'll be N nuggets..." when short: false. */
    private suspend fun Dialogue.pay(access: ProtectedAccess, price: Int): Boolean {
        if (access.invTotal(access.inv, MotherlodeObjs.nugget) < price) {
            chatNpc(
                neutral,
                "That'll be $price nuggets. If ye ain't got enough, ye'd better do some more mining - that's how " +
                    "ye gets stuff round here!",
            )
            return false
        }
        access.invDel(access.inv, MotherlodeObjs.nugget, price)
        objbox(MotherlodeObjs.nugget, "You pay Percy $price nuggets.")
        return true
    }

    private suspend fun Dialogue.buyUpper(access: ProtectedAccess): Boolean {
        chatPlayer(neutral, "I'd like to buy access to the restricted mine, please.")
        if (access.player.statBase(stats.mining) < UPPER_LEVEL) {
            chatNpc(
                angry,
                "Ye'll need level 57 Mining first. An' don't think ye can fool me with yer potions and fancy " +
                    "stat-boosts. Get yer level up for real.",
            )
            return false
        }
        if (!pay(access, UPPER_PRICE)) return false
        access.setFlag(FLAG_UPPER)
        chatNpc(
            happy,
            "Right, ye can go up there whenever ye likes. Just behave yerself, or my Ma will tan yer hide.",
        )
        return true
    }

    private suspend fun Dialogue.buySack(access: ProtectedAccess): Boolean {
        chatPlayer(neutral, "I'd like to get the bigger sack, please.")
        if (!pay(access, BIGGER_SACK_PRICE)) return false
        access.setFlag(FLAG_BIGGER_SACK)
        access.vars[MotherlodeVarBits.biggersack] = 1
        // Authored (not Wiki): the Wiki's purchase lines are missing; this follows the other unlocks'.
        chatNpc(happy, "There ye go. That sack'll hold a whole lot more ore now.")
        return true
    }

    private suspend fun Dialogue.buyHopper(access: ProtectedAccess): Boolean {
        if (!pay(access, HOPPER_PRICE)) return false
        access.setFlag(FLAG_HOPPER)
        chatNpc(happy, "Ye can now use that fancy new hopper in the restricted mine.")
        return true
    }

    /* The upper level (Wiki "Ladder (Motherlode Mine)", "Hopper (Motherlode Mine)") */

    /**
     * The ladder north of the bank chest: a multiloc on motherlode_in_restricted_area (0 = the
     * bottom ladder climbs, 1 = the top one). Up needs the restricted mine unlocked and 57 Mining.
     */
    private suspend fun ProtectedAccess.climbUp() {
        if (!hasFlag(FLAG_UPPER)) {
            // Authored (not Wiki): Percy sells the access.
            mes("You need to buy access to the restricted mine from Prospector Percy first.")
            return
        }
        if (player.statBase(stats.mining) < UPPER_LEVEL) {
            mes("You need a Mining level of $UPPER_LEVEL to climb up there.") // Authored.
            return
        }
        anim(MotherlodeSeqs.climb_up)
        delay(LADDER_TICKS)
        setUpstairs(true)
        telejump(arrival(LADDER_TOP_LANDING))
    }

    private suspend fun ProtectedAccess.climbDown() {
        anim(MotherlodeSeqs.climb_down)
        delay(LADDER_TICKS)
        setUpstairs(false)
        telejump(arrival(LADDER_BOTTOM_LANDING))
    }

    /** Which ladder climbs (the multiloc varbit) plus a saved copy, as that varbit isn't saved. */
    private fun ProtectedAccess.setUpstairs(upstairs: Boolean) {
        vars[MotherlodeVarBits.restricted] = if (upstairs) 1 else 0
        val flags = vars[MotherlodeVarps.flags]
        vars[MotherlodeVarps.flags] = if (upstairs) flags or FLAG_UPSTAIRS else flags and FLAG_UPSTAIRS.inv()
    }

    private companion object {
        const val PERMANENT = Int.MAX_VALUE
        const val MINE_LEVEL = 30
        const val UPPER_LEVEL = 57
        const val GUILD_LEVEL = 60
        const val PAYDIRT_LOW = 60
        const val PAYDIRT_HIGH = 105
        const val PAYDIRT_XP = 60.0
        const val ROCKFALL_XP = 10.0
        const val SACK = 108
        const val BIGGER_SACK = 189
        const val FLAG_BIGGER_SACK = 1
        const val FLAG_UPPER = 2
        const val FLAG_HOPPER = 4
        /** On the upper level (the ladder varbit's saved copy). */
        const val FLAG_UPSTAIRS = 8
        const val BIGGER_SACK_PRICE = 200
        const val UPPER_PRICE = 100
        const val HOPPER_PRICE = 50
        /** Tiles across the upper hopper's rail. */
        const val HOPPER_REACH = 1
        const val LADDER_TICKS = 2
        const val ALL_OWNED =
            "Well, now, I think ye've got everything already. Ye can already go climb the ladder to the " +
                "restricted mine, ye've got the bigger sack capacity too and ye have access to that restricted " +
                "hopper."
        /** Wiki map pins: lower ladder 3755,5673, upper 3755,5674; the upper hopper 3755,5677. */
        val LADDER_TOP_LANDING = CoordGrid(3755, 5675, 0)
        val LADDER_BOTTOM_LANDING = CoordGrid(3755, 5672, 0)
        val UPPER_HOPPER = CoordGrid(3755, 5677, 0)
        /** The Wiki store title (generic-shops currency_shops.tsv, paid in golden nuggets). */
        const val NUGGET_SHOP = "Prospector Percy's Nugget Shop"
        /** Not on the Wiki: veins come back ~45 s after depleting. */
        const val VEIN_RESPAWN = 75
        /** Not on the Wiki: rockfalls come back after ~2 minutes. */
        const val ROCKFALL_RESPAWN = 200
        /** Not on the Wiki: one deposit in this many breaks a strut. */
        const val STRUT_BREAK_CHANCE = 30
        const val ARRIVAL_RADIUS = 6
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC

        /** Just inside the north entrance's exit tunnel / outside the Dwarven Mine cave. */
        val INSIDE = CoordGrid(3728, 5691, 0)
        val OUTSIDE = CoordGrid(3060, 9767, 0)
        val GUILD_INSIDE = CoordGrid(3718, 5678, 0)
        val GUILD_OUTSIDE = CoordGrid(3054, 9743, 0)
    }
}

internal object MotherlodeData {
    /** [upper]: on the upper level (stored on plane 1 over bridged tiles, so level 0 in game). */
    class Vein(val depleted: String, val coords: CoordGrid, val upper: Boolean)

    /** [low]/[high] = the Wiki success chart (out of 256); null for the coal fallback. */
    class Ore(val obj: String, val level: Int, val bonusXp: Double, val low: Int?, val high: Int?)

    /** Sack slots (and roll order): nugget, runite, adamantite, mithril, gold, coal. */
    val ores: List<Ore> =
        listOf(
            Ore("motherlode_nugget", 30, 0.0, 7, 7),
            Ore("runite_ore", 85, 75.0, -20, 5),
            Ore("adamantite_ore", 70, 45.0, -90, 50),
            Ore("mithril_ore", 55, 30.0, -19, 90),
            Ore("gold_ore", 40, 15.0, -40, 126),
            Ore("coal", 30, 15.0, null, null),
        )

    const val NUGGET = 0
    const val COAL = 5

    /** Best ore first when collecting (nuggets are handled separately). */
    val collectOrder: List<Int> = listOf(1, 2, 3, 4, 5)

    private val lines: List<List<String>> by lazy {
        val input =
            MotherlodeData::class.java.getResourceAsStream("/org/rsmod/content/skills/mining/motherlode.tsv")
                ?: error("Mining resource not found: motherlode.tsv")
        input.bufferedReader().use { it.readLines() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
    }

    private fun List<String>.coords(): CoordGrid = CoordGrid(this[2].toInt(), this[3].toInt(), this[4].toInt())

    val veins: List<Vein> by lazy { lines.filter { it[0] == "vein" }.map { Vein(it[1], it.coords(), it.getOrNull(5) == "1") } }

    val struts: List<CoordGrid> by lazy { lines.filter { it[0] == "strut" }.map { it.coords() } }

    val wheels: List<CoordGrid> by lazy { lines.filter { it[0] == "wheel" }.map { it.coords() } }

    val depletedNames: List<String> =
        listOf("single", "left", "middle", "right").map { "motherlode_depleted_$it" }
}

internal object MotherlodeLocs : LocReferences() {
    val depleted: Map<String, LocType> = MotherlodeData.depletedNames.associateWith { find(it) }
    val active: Map<String, LocType> =
        MotherlodeData.depletedNames.associateWith { find(it.replace("_depleted_", "_ore_")) }
    val hopper = find("motherlode_hopper")
    val sack = find("motherlode_sack")
    val strut_broken = find("motherlode_wheel_strut_broken")
    val strut_fixed = find("motherlode_wheel_strut_fixed")
    val wheel_broken = find("motherlode_wheel_broken")
    val wheel_fixed = find("motherlode_wheel_fixed")
    val rockfall_1 = find("motherlode_rockfall_1")
    val rockfall_2 = find("motherlode_rockfall_2")
    val entrance = find("motherlode_entrance")
    val exit = find("motherlode_exit")
    val entrance_guild = find("motherlode_entrance_guild")
    val exit_guild = find("motherlode_exit_guild")
    val ladder_bottom = find("motherlode_ladder_bottom_active")
    val ladder_top = find("motherlode_ladder_top_active")
}

internal object MotherlodeObjs : ObjReferences() {
    val paydirt = find("paydirt")
    val nugget = find("motherlode_nugget")
    val hammer = find("hammer")
    val imcando_hammer = find("imcando_hammer")
    val ores: Map<String, ObjType> = MotherlodeData.ores.map { it.obj }.associateWith { find(it) }
}

internal object MotherlodeNpcs : NpcReferences() {
    val percy = find("motherlode_percy")
}

internal object MotherlodeSeqs : SeqReferences() {
    val deposit = find("human_pickupfloor")
    val hammer = find("human_hammer_hit")
    val climb_up = find("human_reachforladder")
    val climb_down = find("human_reachforladdertop")
}

internal object MotherlodeVarBits : VarBitReferences() {
    val sack_transmit = find("motherlode_sack_transmit")
    val biggersack = find("motherlode_biggersack")
    /** 1 on the upper level: the top ladder is the one that climbs. */
    val restricted = find("motherlode_in_restricted_area")
}

/** Saved per character (skilling symbol range 65666-65673). */
internal object MotherlodeVarpBuilds : VarpBuilder() {
    init {
        for (ore in SACK_NAMES) build("motherlode_sack_$ore")
        build("motherlode_pending")
        build("motherlode_flags")
    }
}

private val SACK_NAMES = listOf("nugget", "runite", "adamantite", "mithril", "gold", "coal")

internal object MotherlodeVarps : VarpReferences() {
    /** Ores waiting in the sack, in [MotherlodeData.ores] order. */
    val sack: List<VarpType> = SACK_NAMES.map { find("motherlode_sack_$it") }
    /** Pay-dirt in the water circuit while both wheels are stopped. */
    val pending = find("motherlode_pending")
    /** Bit 0: bigger sack bought. */
    val flags = find("motherlode_flags")
}
