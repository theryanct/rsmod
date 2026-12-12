package org.rsmod.content.skills.farming

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A quest-only patch whose state is a cache varbit that drives its multiloc directly (Garden of
 * Tranquillity's delphiniums, rose bushes, orchid pots, white tree...). Values follow the cache
 * multilocs: 0-2 weeds (3 left -> none left), [WEEDED] raked, [SEED] just planted, one value per
 * growth stage up to [grown]; then, for a fruit patch, [fruit] = 1..N fruit on the plant.
 * A plant pot ([pot]) has no weeds: 0 is the empty pot, [POT_COMPOST] once compost is added.
 *
 * @param period growth ticks (5 minutes each, the Wiki growth tick) per stage.
 * @param sapling planted with a spade from a sapling (the plant pot comes back), else a dibber.
 */
public class QuestPatch(
    public val key: String,
    public val noun: String,
    public val loc: LocType,
    public val varbit: VarBitType,
    public val seed: ObjType,
    public val seeds: Int,
    public val grown: Int,
    public val period: Int = 1,
    public val pot: Boolean = false,
    public val sapling: Boolean = false,
    public val fruit: IntRange? = null,
    public val fruitObj: ObjType? = null,
)

/** What a quest garden tells its owner, so the quest can answer in its own (Wiki) words. */
public enum class QuestPatchEvent {
    /** The player may not plant here yet (e.g. the quest isn't started). */
    NotAllowed,
    Planted,
    /** A watering can on any patch. */
    Water,
    /** Compost on a patch that isn't a plant pot. */
    Compost,
    /** A spade on a planted patch. */
    Spade,
    /** A soil-filled plant pot used on a plant pot. */
    SoilPot,
    /** Seeds on a plant pot that has no compost yet. */
    NeedsCompost,
    /** Another pot's seeds on a plant pot. */
    WrongPot,
    Inspect,
    PickedFruit,
}

/**
 * A quest's set of [QuestPatch]es. Growth uses one server varp, [clock]: the last growth tick
 * processed. Every growing patch advances on the shared 5-minute ticks since then, on demand (any
 * action, [QuestPatches.isGrown]) and on the farming refresh timer, so it also grows while the
 * player is logged out.
 *
 * @param events the quest's answer to a [QuestPatchEvent]; return `false` for the default message.
 */
public class QuestGarden(
    public val clock: VarpType,
    public val patches: List<QuestPatch>,
    public val canPlant: (Player) -> Boolean,
    public val canFruit: (Player) -> Boolean,
    public val events: suspend ProtectedAccess.(QuestPatchEvent, QuestPatch) -> Boolean,
)

/** Binding and growth for [QuestGarden]s (the farming rules, applied to cache-varbit patches). */
public object QuestPatches {
    public const val WEEDED: Int = 3
    public const val SEED: Int = 4
    public const val POT_COMPOST: Int = 1

    /** Chance per growth tick (1 in N) that a fruit regrows: about the Wiki's 40 minutes. */
    private const val FRUIT_REGROW_ODDS = 8

    /** Growth ticks processed at most per catch-up (a patch never needs more). */
    private const val MAX_CATCH_UP = 64

    private val gardens = ConcurrentHashMap<Int, QuestGarden>()

    /**
     * Binds [garden]'s patches from the quest's own script: rake / inspect / pick-fruit on the
     * stage locs, and seeds, compost, watering cans, soil pots and a spade on the patch locs.
     */
    public fun ScriptContext.bindGarden(
        garden: QuestGarden,
        locTypes: LocTypeList,
        objTypes: ObjTypeList,
        xpMods: XpModifiers,
    ) {
        gardens[garden.clock.id] = garden
        val byLoc = garden.patches.associateBy { it.loc.id }
        val bound = HashSet<Int>()
        for (patch in garden.patches) {
            onOpLocU(patch.loc, patch.seed) { plant(garden, patch) }
            for (can in FarmingObjs.watering_cans) {
                onOpLocU(patch.loc, can) { event(garden, QuestPatchEvent.Water, patch) }
            }
            onOpLocU(patch.loc, FarmingObjs.spade) { spade(garden, patch) }
            for (bucket in listOf(FarmingObjs.compost, FarmingObjs.supercompost, FarmingObjs.ultracompost)) {
                onOpLocU(patch.loc, bucket) { compost(garden, patch, bucket) }
            }
            if (patch.pot) {
                onOpLocU(patch.loc, FarmingObjs.soil_pot) { event(garden, QuestPatchEvent.SoilPot, patch) }
                for (other in garden.patches) {
                    if (other.pot && other !== patch && other.seed.id != patch.seed.id) {
                        onOpLocU(patch.loc, other.seed) { event(garden, QuestPatchEvent.WrongPot, patch) }
                    }
                }
            }
            for (child in locTypes[patch.loc].multiLoc) {
                val id = child.toInt() and 0xFFFF
                if (id == 0xFFFF || !bound.add(id)) continue
                val type = locTypes[id] ?: continue
                bindStage(type, byLoc, garden, objTypes, xpMods)
            }
        }
    }

    /** Whether [patch] is fully grown (growth caught up first). */
    public fun isGrown(player: Player, patch: QuestPatch, random: GameRandom): Boolean {
        advance(player, random)
        return player.vars[patch.varbit] >= patch.grown
    }

    /** Whether [patch] has been planted (it may still be growing). */
    public fun isPlanted(player: Player, patch: QuestPatch): Boolean =
        player.vars[patch.varbit] >= SEED

    /** Catches every registered garden up to the current growth tick. */
    public fun advance(player: Player, random: GameRandom) {
        for (garden in gardens.values) advance(player, garden, random)
    }

    private fun advance(player: Player, garden: QuestGarden, random: GameRandom) {
        val tick = FarmingClock.nowMinutes() / FarmingClock.GROWTH_TICK_MINUTES
        val last = player.vars[garden.clock]
        // Nothing growing: leave the clock alone (planting starts it), so a login changes nothing.
        if (garden.patches.none { player.isGrowing(it, garden) }) return
        if (last <= 0 || tick < last) {
            VarPlayerIntMapSetter.set(player, garden.clock, tick)
            return
        }
        if (tick == last) return
        val steps = min(tick - last, MAX_CATCH_UP)
        for (t in (tick - steps + 1)..tick) {
            for (patch in garden.patches) {
                val value = player.vars[patch.varbit]
                val fruit = patch.fruit
                when {
                    value in SEED until patch.grown ->
                        if (t % patch.period == 0) set(player, patch, value + 1)
                    fruit != null && value >= patch.grown && value < fruit.last && garden.canFruit(player) ->
                        if (random.ambient().of(FRUIT_REGROW_ODDS) == 0) {
                            set(player, patch, if (value < fruit.first) fruit.first else value + 1)
                        }
                }
            }
        }
        VarPlayerIntMapSetter.set(player, garden.clock, tick)
    }

    private fun Player.isGrowing(patch: QuestPatch, garden: QuestGarden): Boolean {
        val value = vars[patch.varbit]
        if (value in SEED until patch.grown) return true
        val fruit = patch.fruit ?: return false
        return value >= patch.grown && value < fruit.last && garden.canFruit(this)
    }

    private fun set(player: Player, patch: QuestPatch, value: Int) {
        VarPlayerIntMapSetter.set(player, patch.varbit, value)
    }

    private suspend fun ProtectedAccess.event(garden: QuestGarden, event: QuestPatchEvent, patch: QuestPatch) {
        if (garden.events(this, event, patch)) return
        when (event) {
            QuestPatchEvent.Water -> mes("This patch doesn't need watering.")
            QuestPatchEvent.Compost -> mes("This patch doesn't need compost.")
            QuestPatchEvent.Inspect -> mes(describe(patch))
            // Authored (not Wiki) fallbacks for a quest that leaves these to farming.
            QuestPatchEvent.PickedFruit -> mes("You pick a fruit.")
            QuestPatchEvent.Planted -> mes("You plant the ${if (patch.sapling) "sapling" else "seeds"} in the ${patch.noun}.")
            else -> mes("Nothing interesting happens.")
        }
    }

    /** Authored inspect text in the farming patches' style. */
    private fun ProtectedAccess.describe(patch: QuestPatch): String {
        advance(player, random)
        val value = player.vars[patch.varbit]
        val status =
            when {
                patch.pot && value == 0 -> "The plant pot is empty."
                patch.pot && value < SEED -> "The plant pot has been filled with compost."
                value < WEEDED -> "The patch needs weeding."
                value == WEEDED -> "The patch is empty and weeded."
                value < patch.grown -> "The patch has something growing in it."
                else -> "The patch is fully grown."
            }
        return "This is a ${patch.noun}. $status"
    }

    private fun ScriptContext.bindStage(
        type: UnpackedLocType,
        byLoc: Map<Int, QuestPatch>,
        garden: QuestGarden,
        objTypes: ObjTypeList,
        xpMods: XpModifiers,
    ) {
        for ((index, text) in type.op.withIndex()) {
            val label = text?.trim()?.lowercase() ?: continue
            val op = index + 1
            val action: suspend ProtectedAccess.(BoundLocInfo) -> Unit =
                when {
                    label == "rake" -> { loc -> byLoc[loc.id]?.let { rake(loc, it, op, objTypes, xpMods) } }
                    label == "inspect" -> { loc -> byLoc[loc.id]?.let { event(garden, QuestPatchEvent.Inspect, it) } }
                    label.startsWith("pick") -> { loc -> byLoc[loc.id]?.let { pickFruit(it, garden, objTypes) } }
                    else -> continue
                }
            if (eventBus.isClaimed(opEvent(op), type.id)) continue
            when (op) {
                1 -> onOpLoc1(type) { action(it.loc) }
                2 -> onOpLoc2(type) { action(it.loc) }
                3 -> onOpLoc3(type) { action(it.loc) }
                4 -> onOpLoc4(type) { action(it.loc) }
                5 -> onOpLoc5(type) { action(it.loc) }
            }
        }
    }

    private fun opEvent(op: Int): Class<out LocEvents.Op> =
        when (op) {
            1 -> LocEvents.Op1::class.java
            2 -> LocEvents.Op2::class.java
            3 -> LocEvents.Op3::class.java
            4 -> LocEvents.Op4::class.java
            else -> LocEvents.Op5::class.java
        }

    /** Farming's raking ([Farming] rake): one weed stage per few ticks, weeds and 4 xp each. */
    private fun ProtectedAccess.rake(
        loc: BoundLocInfo,
        patch: QuestPatch,
        op: Int,
        objTypes: ObjTypeList,
        xpMods: XpModifiers,
    ) {
        advance(player, random)
        val value = player.vars[patch.varbit]
        if (patch.pot || value >= WEEDED) {
            mes("This patch doesn't need weeding right now.")
            return
        }
        if (!player.hasTool(FarmingObjs.rake)) {
            mes("You need a rake to weed a farming patch.")
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(FarmingSeqs.rake)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + RAKE_TICKS
        } else if (actionDelay == mapClock) {
            set(player, patch, value + 1)
            // As farming's rake: a full inventory still takes weeds onto a held note stack.
            if (!invFullForGathering(objTypes, listOf(FarmingObjs.weeds))) invAddGathered(FarmingObjs.weeds)
            statAdvance(stats.farming, FarmingData.RAKE_XP * xpMods.get(player, stats.farming))
            if (value + 1 >= WEEDED) {
                resetAnim()
                mes("You've cleared the ${patch.noun} of weeds.")
                return
            }
            actionDelay = mapClock + RAKE_TICKS
        }
        when (op) {
            1 -> opLoc1(loc)
            2 -> opLoc2(loc)
            3 -> opLoc3(loc)
            4 -> opLoc4(loc)
        }
    }

    private suspend fun ProtectedAccess.plant(garden: QuestGarden, patch: QuestPatch) {
        advance(player, random)
        if (!garden.canPlant(player)) {
            event(garden, QuestPatchEvent.NotAllowed, patch)
            return
        }
        val value = player.vars[patch.varbit]
        if (patch.pot && value < POT_COMPOST) {
            event(garden, QuestPatchEvent.NeedsCompost, patch)
            return
        }
        if (value >= SEED) {
            mes("You can only plant in an empty ${patch.noun}.") // Authored (not Wiki).
            return
        }
        if (!patch.pot && value < WEEDED) {
            mes("This ${patch.noun} needs weeding first.")
            return
        }
        val tool = if (patch.sapling) FarmingObjs.spade else FarmingObjs.dibber
        if (!player.hasTool(tool)) {
            mes("You need a ${if (patch.sapling) "spade" else "seed dibber"} to plant that.")
            return
        }
        if (invTotal(inv, patch.seed) < patch.seeds) {
            mes("You need ${patch.seeds} seeds to plant a ${patch.noun}.")
            return
        }
        invDel(inv, patch.seed, patch.seeds)
        if (patch.sapling) {
            invAdd(inv, FarmingObjs.plantpot)
            anim(FarmingSeqs.dig)
        } else {
            anim(FarmingSeqs.dibbing)
        }
        // Start the growth clock now if nothing else here is growing (no instant first stage).
        if (garden.patches.none { player.isGrowing(it, garden) }) {
            VarPlayerIntMapSetter.set(player, garden.clock, FarmingClock.nowMinutes() / FarmingClock.GROWTH_TICK_MINUTES)
        }
        set(player, patch, SEED)
        event(garden, QuestPatchEvent.Planted, patch)
    }

    private suspend fun ProtectedAccess.compost(garden: QuestGarden, patch: QuestPatch, bucket: ObjType) {
        if (!patch.pot) {
            event(garden, QuestPatchEvent.Compost, patch)
            return
        }
        if (player.vars[patch.varbit] != 0) {
            mes("This plant pot has already been filled with compost.") // Authored (not Wiki).
            return
        }
        invDel(inv, bucket)
        invAdd(inv, FarmingObjs.bucket)
        anim(FarmingSeqs.compost)
        set(player, patch, POT_COMPOST)
        mes("You fill the plant pot with compost.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.spade(garden: QuestGarden, patch: QuestPatch) {
        if (player.vars[patch.varbit] >= SEED) {
            event(garden, QuestPatchEvent.Spade, patch)
        } else {
            mes("Nothing interesting happens.")
        }
    }

    private suspend fun ProtectedAccess.pickFruit(patch: QuestPatch, garden: QuestGarden, objTypes: ObjTypeList) {
        advance(player, random)
        val fruit = patch.fruit ?: return
        val obj = patch.fruitObj ?: return
        val value = player.vars[patch.varbit]
        if (value < fruit.first) return
        if (invFullForGathering(objTypes, listOf(obj))) {
            mes("You don't have enough room in your inventory.")
            return
        }
        anim(FarmingSeqs.pick)
        invAddGathered(obj)
        set(player, patch, if (value == fruit.first) patch.grown else value - 1)
        event(garden, QuestPatchEvent.PickedFruit, patch)
    }

    private const val RAKE_TICKS = 4
}
