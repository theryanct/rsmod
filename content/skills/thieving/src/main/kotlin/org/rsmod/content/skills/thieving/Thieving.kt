package org.rsmod.content.skills.thieving

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.spotanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.gatheredStacksInto
import org.rsmod.api.player.features.invAddGatheredOrDrop
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.freeze.stun
import org.rsmod.api.player.hit.takeStandardHit
import org.rsmod.api.player.isInCombat
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.skills.thieving.ThievingData.Loot
import org.rsmod.content.skills.thieving.ThievingData.Pickpocket
import org.rsmod.content.skills.thieving.ThievingData.Stall
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Thieving from OSRS Wiki data:
 * - **Pickpocketing**: success uses the wiki's low/high values with `statRandom`; success gives
 *   xp and one weighted loot roll (plus Always lines); failure makes the npc shout, hits for the
 *   wiki damage and stuns the player for the wiki stun time.
 * - **Stalls**: no failure roll (guard aggro is not modelled yet); a theft gives xp and a weighted
 *   loot roll, then the stall turns into its region's empty stall for the respawn time, or - when
 *   there is no empty variant - simply can't be stolen from until then.
 *
 * Auto-repeat thieving (feature toggle, default on): after a successful pickpocket the same npc
 * is pickpocketed again (until a stun, the npc leaves reach or dies, the inventory fills, or the
 * player walks or clicks); after a theft the player waits and steals again when that stall has
 * restocked.
 *
 * The op slot is whichever slot the npc/loc type labels "Pickpocket" / "Steal-from" (any
 * spelling of "steal from"); same-name variants of listed pickpocket targets are bound too.
 */
class Thieving
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val logger = InlineLogger()

    /**
     * Blackjacking (OSRS Wiki "Blackjack", "Blackjacking"): a knocked-out npc and the player who did
     * it, the map clock until which it stays out, and the guaranteed pickpockets left (two).
     */
    private val knockedOut = java.util.WeakHashMap<Npc, Knockout>()

    private class Knockout(val playerUid: Int, val until: Int, var picks: Int)

    /** Stall coords -> map clock cycle at which it can be stolen from again (no empty variant). */
    private val stallCooldowns = HashMap<CoordGrid, Int>()

    override fun ScriptContext.startup() {
        val registeredNpcs = HashSet<Int>()
        for (pickpocket in ThievingData.pickpockets) {
            for (name in pickpocket.npcs) {
                val npc = npcTypes[ThievingNpcs.byName.getValue(name)]
                if (bindPickpocket(npc, pickpocket, registeredNpcs)) listedNpcs++
            }
        }
        // The Wiki lists one or a few ids per target, but towns spawn many variants of e.g. Man,
        // Woman, Farmer or Guard. Bind every npc type with a Pickpocket op whose display name
        // matches a listed target (the lowest-level entry wins when a name is ambiguous).
        val byDisplayName = HashMap<String, Pickpocket>()
        for (pickpocket in ThievingData.pickpockets.sortedBy { it.level }) {
            for (name in pickpocket.npcs) {
                val display = npcTypes[ThievingNpcs.byName.getValue(name)].name.lowercase()
                byDisplayName.putIfAbsent(display, pickpocket)
            }
        }
        for (type in npcTypes.values) {
            val pickpocket = byDisplayName[type.name.lowercase()] ?: continue
            if (bindPickpocket(type, pickpocket, registeredNpcs)) extraNpcs++
        }
        val registeredLocs = HashSet<Int>()
        for (stall in ThievingData.stalls) {
            for ((index, name) in stall.locs.withIndex()) {
                val loc = ThievingLocs.byName.getValue(name)
                if (!registeredLocs.add(loc.id)) continue
                val empty = stall.empties.getOrNull(index)?.let { ThievingLocs.byName.getValue(it) }
                // Labels vary by stall: "Steal-from", "Steal-From", "Steal from" (Draynor seeds).
                val op = locTypes[loc].op.indexOfFirst { it?.normalizedOp() == "steal from" }
                when (op + 1) {
                    1 -> if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { steal(it.loc, stall, empty, 1) }
                    2 -> if (!isLocOpBound(loc, 2)) onOpLoc2(loc) { steal(it.loc, stall, empty, 2) }
                    3 -> if (!isLocOpBound(loc, 3)) onOpLoc3(loc) { steal(it.loc, stall, empty, 3) }
                    4 -> if (!isLocOpBound(loc, 4)) onOpLoc4(loc) { steal(it.loc, stall, empty, 4) }
                    5 -> if (!isLocOpBound(loc, 5)) onOpLoc5(loc) { steal(it.loc, stall, empty, 5) }
                    else -> {
                        unboundStalls++
                        continue
                    }
                }
                stalls++
            }
        }
        for (pickpocket in ThievingData.pickpockets) {
            for (name in pickpocket.npcs) {
                val type = npcTypes[ThievingNpcs.byName.getValue(name)]
                val slot = type.op.indexOfFirst { it?.normalizedOp() == "knock out" } + 1
                if (slot == 0) continue
                when (slot) {
                    4 -> if (!isNpcOpBound(type, 4)) onOpNpc4(type) { knockOut(it.npc, pickpocket, type.name) }
                    5 -> if (!isNpcOpBound(type, 5)) onOpNpc5(type) { knockOut(it.npc, pickpocket, type.name) }
                }
            }
        }
        onPlayerQueueWithArgs<PickpocketTarget>(ThievingQueues.pickpocket_repeat) {
            repeatPickpocket(it.args)
        }
        onPlayerQueueWithArgs<StallTarget>(ThievingQueues.stall_repeat) { repeatStall(it.args) }
        logger.info {
            "Thieving: pickpocket on $listedNpcs listed + $extraNpcs same-name npc types, " +
                "$stalls stall loc types ($unboundStalls without a steal op)."
        }
    }

    private var listedNpcs = 0
    private var extraNpcs = 0
    private var stalls = 0
    private var unboundStalls = 0

    private fun String.normalizedOp(): String = lowercase().replace('-', ' ').trim()

    /** Binds [type]'s "Pickpocket" op; `false` if already bound or the type has no such op. */
    private fun ScriptContext.bindPickpocket(
        type: UnpackedNpcType,
        pickpocket: Pickpocket,
        registered: MutableSet<Int>,
    ): Boolean {
        // Digsite workmen use "Steal-from" for the same mechanic.
        val op = type.op.indexOfFirst { it?.normalizedOp() == "pickpocket" || it?.normalizedOp() == "steal from" } + 1
        if (op == 0 || !registered.add(type.id)) return false
        val bound =
            when (op) {
                1 -> NpcEvents.Op1::class.java
                2 -> NpcEvents.Op2::class.java
                3 -> NpcEvents.Op3::class.java
                4 -> NpcEvents.Op4::class.java
                else -> NpcEvents.Op5::class.java
            }
        if (eventBus.isClaimed(bound, type.id)) return false
        when (op) {
            1 -> if (!isNpcOpBound(type, 1)) onOpNpc1(type) { pickpocket(it.npc, pickpocket, op, type.name) }
            2 -> if (!isNpcOpBound(type, 2)) onOpNpc2(type) { pickpocket(it.npc, pickpocket, op, type.name) }
            3 -> if (!isNpcOpBound(type, 3)) onOpNpc3(type) { pickpocket(it.npc, pickpocket, op, type.name) }
            4 -> if (!isNpcOpBound(type, 4)) onOpNpc4(type) { pickpocket(it.npc, pickpocket, op, type.name) }
            5 -> if (!isNpcOpBound(type, 5)) onOpNpc5(type) { pickpocket(it.npc, pickpocket, op, type.name) }
        }
        return true
    }

    /** [typeName] is the bound (visible) type's name: a multinpc base spawn has none of its own. */
    private suspend fun ProtectedAccess.pickpocket(
        npc: Npc,
        pickpocket: Pickpocket,
        op: Int,
        typeName: String,
    ) {
        val name = typeName.ifBlank { npc.name }.lowercase()
        if (player.thievingLvl < pickpocket.level) {
            mes("You need a Thieving level of ${pickpocket.level} to pick the $name's pocket.")
            return
        }
        val pouch = Pouches.pouchFor(pickpocket.title)
        if (noLootSpace(pickpocket.loot, pouch)) {
            mes("You don't have enough inventory space.")
            return
        }
        if (pouch != null && invTotal(inv, PouchObjs.byName.getValue(pouch)) >= Pouches.CAP) {
            mes("You need to empty your coin pouches before you can continue pickpocketing.")
            return
        }
        val knocked = knockedOut[npc]?.takeIf { it.playerUid == player.uid.packed && it.until >= mapClock && it.picks > 0 }
        if (knocked != null) {
            // Wiki "Blackjack": the guaranteed picks show the bury-bones animation.
            knocked.picks--
            anim(BlackjackSeqs.bury)
        } else {
            mes("You attempt to pick the $name's pocket.")
            anim(ThievingSeqs.pickpocket)
            delay(2)
        }
        if (knocked != null || pickpocketSucceeds(pickpocket.low, pickpocket.high)) {
            mes("You pick the $name's pocket.")
            giveLoot(pickpocket.loot, pouch)
            statAdvance(stats.thieving, pickpocket.xp * xpMods.get(player, stats.thieving))
            // Desert Hard: "Knock out and pickpocket a Menaphite Thug." (a pick while it's out)
            if (knocked != null && name == "menaphite thug") {
                diaries.complete(player, DiaryTask.DesertMenaphiteThug)
            }
            // Lumbridge & Draynor Easy: "Pickpocket a man or woman in Lumbridge."
            if ((name == "man" || name == "woman") && inLumbridge()) {
                diaries.complete(player, DiaryTask.LumbPickpocket)
            }
            // Falador Medium: "Pickpocket a Falador guard." (authored bounds: the city, 2935-3070 x
            // 3305-3400).
            if (name == "guard" && npc.coords.x in 2935..3070 && npc.coords.z in 3305..3400) {
                diaries.complete(player, DiaryTask.FaladorPickpocketGuard)
            }
            // Ardougne Medium: "Pickpocket the master farmer north of Ardougne." (authored bounds
            // around the farm patch's master farmer, 2636,3364).
            if (name == "master farmer" && npc.coords.x in 2625..2650 && npc.coords.z in 3352..3378) {
                diaries.complete(player, DiaryTask.ArdyMasterFarmer)
            }
            // Lumbridge & Draynor Medium: "Pickpocket Martin the Master Gardener."
            if (name == "martin the master gardener") diaries.complete(player, DiaryTask.LumbPickpocketMartin)
            // Western Hard: "Pickpocket a Gnome." (anywhere; the Gnome and Gnome woman rows)
            if (name == "gnome" || name == "gnome woman") diaries.complete(player, DiaryTask.WesternGnomePickpocket)
            // Ardougne Elite: "Pickpocket a Hero." (anywhere)
            if (name == "hero") diaries.complete(player, DiaryTask.ArdyPickpocketHero)
            // Western Provinces Elite: "Pickpocket an Elf." (the Elf rows; elves have their own names)
            if (pickpocket.title.startsWith("Elf")) diaries.complete(player, DiaryTask.WesternElfPickpocket)
            if (player.isFeatureOn(Feature.AutoRepeatThieving)) {
                weakQueue(ThievingQueues.pickpocket_repeat, 1, PickpocketTarget(npc, op))
            }
            return
        }
        npc.say("What do you think you're doing?")
        mes("You fail to pick the $name's pocket.")
        // Wiki: the stun damage lands with the stun. A queued hit can't run while this script's own
        // delay holds the player (queues wait for protected access), so it would land after the stun.
        takeStandardHit(HitType.Typeless, pickpocket.damage, source = npc)
        spotanim(spotanims.stunned, height = 100)
        mes("You have been stunned!")
        // Wiki "Stun (status)": a stun, not a bind (Auto Retaliate reads it; rsmod-backlog#1399).
        player.stun(pickpocket.stunTicks)
        delay(pickpocket.stunTicks)
    }

    /**
     * Knock-Out (Wiki "Blackjack"): a blackjack wielded and the npc's pickpocket level; not while
     * in combat (not built: the Wiki's "You can't knock-out the bandit during combat."; the player's own
     * op already counts as combat here). The knock-out chance is the
     * Wiki's chart (low 80, high 240 for the bandits and thugs); a knocked-out npc gives the next two
     * pickpockets for free within a few ticks; a failed blow makes the npc attack. Authored: the
     * knock-out / glancing-blow messages and the 12-tick window. Not built: Lure and other npcs seeing
     * the attack (Wiki: "Perhaps I shouldn't do this here, I think another bandit will see me.").
     */
    private suspend fun ProtectedAccess.knockOut(npc: Npc, pickpocket: Pickpocket, typeName: String) {
        val name = typeName.ifBlank { npc.name }.lowercase()
        val weapon = player.worn[org.rsmod.game.type.obj.Wearpos.RightHand.slot]?.let { objTypes[it] }
        if (weapon == null || !weapon.name.contains("blackjack", ignoreCase = true)) {
            mes("You need to wield a blackjack to knock out the $name.") // Authored (not Wiki).
            return
        }
        if (player.thievingLvl < pickpocket.level) {
            mes("You need a Thieving level of ${pickpocket.level} to knock out the $name.") // Authored.
            return
        }
        anim(BlackjackSeqs.strike)
        delay(1)
        if (with(ThievingHooks) { succeeds(thievingRate(KNOCKOUT_LOW, KNOCKOUT_HIGH)) }) {
            knockedOut[npc] = Knockout(player.uid.packed, mapClock + KNOCKOUT_TICKS, KNOCKOUT_PICKS)
            mes("You smack the $name over the head and render them unconscious.") // Authored (not Wiki).
            return
        }
        mes("Your blow only glances off the $name's head.") // Authored (not Wiki).
        npc.opPlayer2(player, aiInteractions)
    }

    /**
     * OSRS Wiki "Thieving" (Pickpocketing): the low/high success chart, then multiplied by each
     * boost: gloves of silence +5%, Thieving cape (or Max cape) +10%, Ardougne diary +10% (medium in
     * Ardougne, hard everywhere; Wiki "Ardougne Diary" rewards).
     */
    private fun ProtectedAccess.pickpocketSucceeds(low: Int, high: Int): Boolean {
        var rate = with(ThievingHooks) { thievingRate(low, high) }
        if (player.worn.any { it.isType(PickpocketBoostObjs.gloves_of_silence) }) rate *= 1.05
        if (PickpocketBoostObjs.capes.any { cape -> player.worn.any { it.isType(cape) } }) rate *= 1.10
        if (ardougneDiaryBoost()) rate *= 1.10
        return with(ThievingHooks) { succeeds(rate) }
    }

    /**
     * Ardougne Medium (within Ardougne) / Hard (anywhere): dormant until those tiers' tasks are
     * built ([AchievementDiaries.tierComplete] is false for a tier with no tasks).
     */
    private fun ProtectedAccess.ardougneDiaryBoost(): Boolean =
        diaries.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Hard) ||
            (diaries.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Medium) && inArdougne())

    /** East + West Ardougne and their market (approximate: map squares 39-41 x 50-51). */
    private fun ProtectedAccess.inArdougne(): Boolean =
        player.coords.x in ARDOUGNE_X && player.coords.z in ARDOUGNE_Z

    private suspend fun ProtectedAccess.steal(
        loc: BoundLocInfo,
        stall: Stall,
        empty: LocType?,
        op: Int,
    ) {
        if (player.thievingLvl < stall.level) {
            mes("You need a Thieving level of ${stall.level} to steal from this stall.")
            return
        }
        val readyAt = stallCooldowns[loc.coords]
        if (readyAt != null && mapClock < readyAt) {
            mes("There's nothing left to steal right now.")
            return
        }
        if (noLootSpace(stall.loot)) {
            mes("You don't have enough inventory space.")
            return
        }
        anim(seqs.human_pickuptable)
        delay(1)
        val given = giveLoot(stall.loot)
        statAdvance(stats.thieving, stall.xp * xpMods.get(player, stats.thieving))
        // Stall owners remember the thief (StallOwnerMemory): East Ardougne's market owners and the
        // Kourend Castle baker. The silver and bakery stalls share loc ids between the two, so the
        // place picks the owner.
        val market =
            when {
                loc.coords.x in ARDOUGNE_X && loc.coords.z in ARDOUGNE_Z ->
                    StallOwnerMemory.Market.Ardougne
                loc.coords.x in KOUREND_CASTLE_X && loc.coords.z in KOUREND_CASTLE_Z ->
                    StallOwnerMemory.Market.KourendCastle
                else -> null
            }
        if (market != null) StallOwnerMemory.remember(player, loc.id, market)
        // Ardougne Easy: "Steal a cake from the Ardougne market stalls."
        if (loc.id == ThievingDiaryLocs.ardougne_bakery.id && given.any { it.id == ThievingDiaryObjs.cake.id }) {
            diaries.complete(player, DiaryTask.ArdyCake)
        }
        // Varrock Easy: "Steal from the Tea stall in Varrock." (east Varrock, 3269,3410)
        if (stall.title.equals("Tea stall", ignoreCase = true) && loc.coords.x in 3200..3300 && loc.coords.z in 3380..3500) {
            diaries.complete(player, DiaryTask.VarrockTeaStall)
        }
        // Fremennik Easy: "Steal from the Keldagrim crafting or baker's stall."
        if (loc.id == ThievingDiaryLocs.keldagrim_bakery.id || loc.id == ThievingDiaryLocs.keldagrim_crafting.id) {
            diaries.complete(player, DiaryTask.FremennikStall)
        }
        // Fremennik Hard: "Steal from the Keldagrim Gem Stall."
        if (loc.id == ThievingDiaryLocs.keldagrim_gems.id) {
            diaries.complete(player, DiaryTask.FremennikGemStall)
        }
        // Kourend & Kebos Easy: "Steal from a Hosidius Food Stall." (Wiki: the Fruit Stall).
        if (ThievingDiaryLocs.hosidius_fruit.any { it.id == loc.id }) {
            diaries.complete(player, DiaryTask.KourendFruitStall)
        }
        // Fremennik Medium: "Steal from the Rellekka Fish stalls." (Rellekka's market, 2630-2680 x
        // 3660-3700)
        if (stall.title == "Fish stall" && loc.coords.x in 2630..2680 && loc.coords.z in 3660..3700) {
            diaries.complete(player, DiaryTask.FremennikFishStall)
        }
        // Wiki "Silk merchant": he won't buy silk for 10 minutes after the last theft from his
        // stall (logged-in time; a logout doesn't reset it). Read in ArdougneEasyScript. Only the
        // Ardougne market stalls are his: Kourend Castle's shares the loc id but not the owner.
        if (loc.id == ThievingDiaryLocs.silk_stall.id && loc.coords.x in ARDOUGNE_X && loc.coords.z in ARDOUGNE_Z) {
            player.silkThiefUntil = player.vars[varps.playtime] + SILK_MERCHANT_MEMORY_TICKS
        }
        mes("You steal from the ${stall.title.lowercase()}.")
        if (empty != null) {
            locRepo.change(loc, empty, stall.respawnTicks)
        } else {
            // ProtectedAccess.mapClock is the current map clock cycle (an Int).
            stallCooldowns[loc.coords] = mapClock + stall.respawnTicks
        }
        if (player.isFeatureOn(Feature.AutoRepeatThieving)) {
            val target = StallTarget(loc.coords, loc.id, op, STALL_RETRIES)
            weakQueue(ThievingQueues.stall_repeat, stall.respawnTicks + 1, target)
        }
    }

    /*
     * Auto-repeat (feature toggle, default on). The weak queues are cleared by walking or
     * clicking something else, like auto-resume gathering.
     */

    /** Pickpockets the same npc again unless it is gone, out of reach, or in combat with us. */
    private fun ProtectedAccess.repeatPickpocket(target: PickpocketTarget) {
        val npc = target.npc
        if (!npc.isSlotAssigned || player.isInCombat()) return
        if (player.coords.level != npc.coords.level) return
        if (player.coords.chebyshevDistance(npc.coords) > REPEAT_REACH) return
        when (target.op) {
            1 -> opNpc1(npc)
            2 -> opNpc2(npc)
            3 -> opNpc3(npc)
            4 -> opNpc4(npc)
            else -> opNpc5(npc)
        }
    }

    /** Steals again once the same stall has restocked (the respawn can lag a tick). */
    private fun ProtectedAccess.repeatStall(target: StallTarget) {
        if (player.isInCombat()) return
        if (player.coords.chebyshevDistance(target.coords) > REPEAT_REACH) return
        val type = locTypes[target.locId] ?: return
        val found = locRepo.findExact(target.coords, type)
        val readyAt = stallCooldowns[target.coords]
        if (found == null || (readyAt != null && mapClock < readyAt)) {
            if (target.retries > 0) {
                val next = target.copy(retries = target.retries - 1)
                weakQueue(ThievingQueues.stall_repeat, 1, next)
            }
            return
        }
        val loc = BoundLocInfo(found, type)
        when (target.op) {
            1 -> opLoc1(loc)
            2 -> opLoc2(loc)
            3 -> opLoc3(loc)
            4 -> opLoc4(loc)
            else -> opLoc5(loc)
        }
    }

    private class PickpocketTarget(val npc: Npc, val op: Int)

    private data class StallTarget(
        val coords: CoordGrid,
        val locId: Int,
        val op: Int,
        val retries: Int,
    )

    /**
     * Full inventory: with noted gathering on, the theft still goes ahead when every possible
     * result would grow a stack already held (its note, a stackable obj, or the coin pouch).
     */
    private fun ProtectedAccess.noLootSpace(loot: List<Loot>, pouch: String? = null): Boolean =
        inv.freeSpace() < 1 &&
            (loot.isEmpty() || !loot.all { gatheredStacksInto(objTypes, lootObj(it, pouch)) })

    private fun lootObj(entry: Loot, pouch: String?): ObjType =
        if (pouch != null && entry.obj == "coins") {
            PouchObjs.byName.getValue(pouch)
        } else {
            ThievingObjs.byName.getValue(entry.obj)
        }

    /** Always lines are always given; the rest is one weighted roll (remainder = nothing). */
    /** Gives [loot]; returns the objs given (diary tasks check what was stolen). */
    private fun ProtectedAccess.giveLoot(loot: List<Loot>, pouch: String? = null): List<ObjType> {
        val given = ArrayList<ObjType>()
        for (entry in loot) {
            if (entry.always) {
                give(entry, pouch)?.let { given += it }
            }
        }
        val weighted = loot.filter { !it.always }
        if (weighted.isEmpty()) {
            return given
        }
        val roll = random.of(PPM)
        var cumulative = 0L
        for (entry in weighted) {
            cumulative += entry.numerator.toLong() * PPM / entry.denominator
            if (roll < cumulative) {
                give(entry, pouch)?.let { given += it }
                return given
            }
        }
        return given
    }

    /** Coins from a pickpocket target with a Wiki coin pouch come as one pouch instead. */
    private fun ProtectedAccess.give(entry: Loot, pouch: String? = null): ObjType? {
        if (pouch != null && entry.obj == "coins") {
            invAddOrDrop(objRepo, PouchObjs.byName.getValue(pouch))
            return null
        }
        val obj = ThievingObjs.byName.getValue(entry.obj)
        val count = if (entry.max > entry.min) random.of(entry.min, entry.max) else entry.min
        invAddGatheredOrDrop(objTypes, objRepo, obj, count)
        return obj
    }

    private companion object {
        const val PPM = 1_000_000
        const val REPEAT_REACH = 2
        const val STALL_RETRIES = 10
    }
}

internal object PickpocketBoostObjs : ObjReferences() {
    val gloves_of_silence = find("hunting_silent_gloves")
    val capes =
        listOf(
            find("skillcape_thieving"),
            find("skillcape_thieving_trimmed"),
            find("skillcape_max"),
            find("skillcape_max_worn"),
        )
}

private val ARDOUGNE_X = 2496..2687

/** Lumbridge town (castle, church, shops, farms west to the swamp road); authored bounds. */
private val LUMBRIDGE_X = 3136..3263
private val LUMBRIDGE_Z = 3190..3299

private fun ProtectedAccess.inLumbridge(): Boolean =
    player.coords.x in LUMBRIDGE_X && player.coords.z in LUMBRIDGE_Z
private val ARDOUGNE_Z = 3200..3327

/**
 * Kourend Castle's courtyard market, authored bounds: map square 25_57, which holds its bakery stall
 * (Wiki "Bakery stall" 1638,3683) and the baker (Wiki "Baker" 1640,3684).
 */
private val KOUREND_CASTLE_X = 1600..1663
private val KOUREND_CASTLE_Z = 3648..3711

internal object ThievingDiaryLocs : LocReferences() {
    val keldagrim_bakery = find("dwarf_market_bakery")
    val keldagrim_crafting = find("dwarf_market_crafting")
    val keldagrim_gems = find("dwarf_market_gems")
    /** East Ardougne market's bakery stall (the diary's "Ardougne market stalls"). */
    val ardougne_bakery = find("cakethiefstall")

    /**
     * The silk stall loc (Wiki "Silk stall" id 11729: East Ardougne market and Kourend Castle);
     * only the Ardougne ones are the silk merchant's. Not the Prifddinas or Fortis silk stalls.
     */
    val silk_stall = find("silkthiefstall")

    /** Varrock's tea stall (the Varrock Easy "Steal from the Tea stall"). */
    val varrock_tea = find("tea_stall")

    /** Hosidius's fruit stalls (thieving.tsv "Fruit Stall": hos_fruit_stall_02, hos_fruit_stall). */
    val hosidius_fruit = listOf(find("hos_fruit_stall_02"), find("hos_fruit_stall"))
}

/**
 * Wiki "Silk merchant": "The silk merchant will remember thieves for 10 minutes since last
 * stealing from the silk stall. Logging out will not reset the duration". 10 min = 600 s / 0.6 s
 * per tick = 1000 ticks of `playtime` (counts only while logged in). The Wiki's "Silk stall" (20-30
 * min) and "Stall" (20 min, any owner) pages differ; the merchant's own page is used here.
 */
private const val SILK_MERCHANT_MEMORY_TICKS = 1000

/**
 * Saved per character (varp 65842, world range): the `playtime` until which the silk merchant
 * refuses the player; 0 = never stole.
 */
private var Player.silkThiefUntil by intVarp(SilkThiefVarps.until)

internal object SilkThiefVarps : VarpReferences() {
    val until = find("silk_stall_thief_until")
}

internal object SilkThiefVarpBuilds : VarpBuilder() {
    init {
        build("silk_stall_thief_until")
    }
}

internal object ThievingDiaryObjs : ObjReferences() {
    val cake = find("cake")
}

/** Wiki "Blackjack" knock-out chart (every bandit and thug: low 80, high 240). */
private const val KNOCKOUT_LOW = 80
private const val KNOCKOUT_HIGH = 240
private const val KNOCKOUT_TICKS = 12
private const val KNOCKOUT_PICKS = 2

internal object BlackjackSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val bury = find("human_pickupfloor")
    val strike = find("human_blunt_pound")
}
