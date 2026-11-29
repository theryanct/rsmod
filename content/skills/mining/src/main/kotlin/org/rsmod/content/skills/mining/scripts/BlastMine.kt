package org.rsmod.content.skills.mining.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lovakengj blast mine (OSRS Wiki "Blast mine", "Blasted ore", "Operator", "Dynamite"): at 43
 * Mining, chisel a hard rock (Excavate, 20 Mining xp) into a cavity, Load it with dynamite, Light it
 * with a tinderbox (50 Firemaking xp) and step away. The blast leaves one blasted ore (3 minutes on
 * the ground) and hits anyone still next to it for 15. Blasted ore goes into the ore sack, where it
 * is cleaned into coal, gold, mithril, adamantite or runite as if Mining were 10 levels higher; the
 * brown-haired Operator's Collect hands the sack over as noted ore with the Wiki Mining xp (33, 66,
 * 120, 190, 260 each). The sack is full at 900 of any one ore.
 *
 * The rock chain is temporary loc changes on the map's hard rock (wall_01/02 -> chiseled -> pot ->
 * burning -> destroyed); each change carries its own duration, and the newest one's expiry puts the
 * map rock back. The fuse is a per-player soft timer (blast_mine_fuse, 1 tick) over a per-player
 * list. The sack counts are the cache varbits lovakengj_ore_*_bigger (the HUD's), so they are saved.
 *
 * Authored (no Wiki values): the 7-tick fuse, the loc durations, the ore weights (the Wiki's level 99
 * distribution, used at every level over the ores the boosted level unlocks), cleaning at deposit
 * rather than at the blast, and blasted ore not disintegrating in the inventory. Not done: the HUD
 * overlay, the elite diary bonus, Operator/Thirus dialogue, and dynamite-on-cavity (use Load).
 */
class BlastMine
@Inject
constructor(
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
) : PluginScript() {
    private class Rock(val hard: LocType, val cavity: LocType, val pot: LocType, val burning: LocType, val shattered: LocType)

    private class Fuse(val rock: Rock, val coords: CoordGrid, val drop: CoordGrid, var ticks: Int)

    private class Ore(val level: Int, val ore: ObjType, val noted: ObjType, val xp: Double, val weight: Int, val count: VarBitType)

    private val rocks by lazy {
        listOf(
            Rock(BmLocs.wall_01, BmLocs.chiseled_01, BmLocs.pot_01, BmLocs.burning_01, BmLocs.destroyed_01),
            Rock(BmLocs.wall_02, BmLocs.chiseled_02, BmLocs.pot_02, BmLocs.burning_02, BmLocs.destroyed_02),
        )
    }

    /** Wiki ore table (level, base xp); weights are the Wiki's level 99 distribution (authored use). */
    private val ores by lazy {
        listOf(
            Ore(43, BmObjs.coal, BmObjs.cert_coal, 33.0, 45, BmVarBits.coal),
            Ore(43, BmObjs.gold_ore, BmObjs.cert_gold_ore, 66.0, 143, BmVarBits.gold),
            Ore(43, BmObjs.mithril_ore, BmObjs.cert_mithril_ore, 120.0, 314, BmVarBits.mithril),
            Ore(70, BmObjs.adamantite_ore, BmObjs.cert_adamantite_ore, 190.0, 386, BmVarBits.adamantite),
            Ore(85, BmObjs.runite_ore, BmObjs.cert_runite_ore, 260.0, 112, BmVarBits.runite),
        )
    }

    private val fuses = HashMap<Int, MutableList<Fuse>>()

    override fun ScriptContext.startup() {
        for (rock in rocks) {
            bindLoc(rock.hard) { excavate(it, rock) }
            bindLoc(rock.cavity) { load(it, rock) }
            bindLoc(rock.pot) { light(it, rock) }
        }
        bindLoc(BmLocs.ore_sack) { deposit() }
        if (!isNpcOpBound(BmNpcs.operator, 3)) onOpNpc3(BmNpcs.operator) { collect() }
        onPlayerSoftTimer(BmTimers.fuse) { tickFuses(player) }
        onPlayerLogin { fuses.remove(player.uid.packed) }
    }

    private fun ScriptContext.bindLoc(type: LocType, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (isLocOpBound(type, 1)) return
        onOpLoc1(type) { action(it.loc) }
    }

    private fun Player.sackFull(): Boolean = ores.any { vars[it.count] >= SACK_FULL }

    /* Excavate -> Load -> Light. */

    private suspend fun ProtectedAccess.excavate(loc: BoundLocInfo, rock: Rock) {
        if (player.miningLvl < LEVEL) {
            mes("You need a Mining level of $LEVEL to excavate this rock.") // Authored.
            return
        }
        if (player.sackFull()) {
            mes("The ore sack is full. Collect your ore from the operator first.") // Authored.
            return
        }
        if (!player.hasTool(BmObjs.chisel)) {
            mes("You need a chisel to excavate the hard rock.") // Authored.
            return
        }
        anim(BmSeqs.chisel)
        delay(3)
        if (locRepo.findExact(loc.coords, rock.hard) == null) return
        locRepo.change(loc, rock.cavity, CAVITY_TICKS)
        statAdvance(stats.mining, EXCAVATE_XP * xpMods.get(player, stats.mining))
        mes("You chisel a cavity in the hard rock.") // Authored.
    }

    private suspend fun ProtectedAccess.load(loc: BoundLocInfo, rock: Rock) {
        if (invTotal(inv, BmObjs.dynamite) <= 0) {
            mes("You need some dynamite to put in the cavity.") // Authored.
            return
        }
        anim(BmSeqs.place)
        delay(1)
        val cavity = locRepo.findExact(loc.coords, rock.cavity) ?: return
        if (invDel(inv, BmObjs.dynamite, 1).failure) return
        locRepo.change(cavity, rock.pot, POT_TICKS)
        mes("You place the dynamite in the cavity.") // Authored.
    }

    private suspend fun ProtectedAccess.light(loc: BoundLocInfo, rock: Rock) {
        if (!player.hasTool(BmObjs.tinderbox)) {
            mes("You need a tinderbox to light the fuse.") // Authored.
            return
        }
        anim(BmSeqs.light)
        delay(1)
        val pot = locRepo.findExact(loc.coords, rock.pot) ?: return
        locRepo.change(pot, rock.burning, FUSE_TICKS + BURNING_GRACE)
        statAdvance(stats.firemaking, LIGHT_XP * xpMods.get(player, stats.firemaking))
        mes("You light the fuse. Better get clear!") // Authored.
        val list = fuses.getOrPut(player.uid.packed) { ArrayList() }
        val wasIdle = list.isEmpty()
        list += Fuse(rock, loc.coords, player.coords, FUSE_TICKS)
        if (wasIdle) player.softTimer(BmTimers.fuse, 1)
    }

    private fun tickFuses(player: Player) {
        val list = fuses[player.uid.packed]
        if (list.isNullOrEmpty()) {
            player.clearSoftTimer(BmTimers.fuse)
            return
        }
        val iterator = list.iterator()
        while (iterator.hasNext()) {
            val fuse = iterator.next()
            if (--fuse.ticks > 0) continue
            iterator.remove()
            explode(player, fuse)
        }
        if (list.isEmpty()) {
            fuses.remove(player.uid.packed)
            player.clearSoftTimer(BmTimers.fuse)
        }
    }

    private fun explode(player: Player, fuse: Fuse) {
        val burning = locRepo.findExact(fuse.coords, fuse.rock.burning) ?: return
        // Resources never deplete (feature toggle, default on): the hard rock is back at once.
        val keep = player.isFeatureOn(Feature.ResourcesNeverDeplete)
        val after = if (keep) fuse.rock.hard else fuse.rock.shattered
        locRepo.change(burning, after, SHATTERED_TICKS)
        objRepo.add(BmObjs.blasted_ore, fuse.drop, ORE_TICKS, player)
        if (player.coords.level == fuse.coords.level && player.coords.chebyshevDistance(fuse.coords) <= 1) {
            player.queueHit(delay = 1, type = HitType.Typeless, damage = BLAST_DAMAGE)
            player.mes("You are caught in the blast!") // Authored.
        }
    }

    /* Ore sack and Operator. */

    private fun ProtectedAccess.deposit() {
        val held = invTotal(inv, BmObjs.blasted_ore)
        if (held <= 0) {
            mes("You don't have any blasted ore to deposit.") // Authored.
            return
        }
        if (player.sackFull()) {
            mes("The ore sack is full. Collect your ore from the operator first.") // Authored.
            return
        }
        if (invDel(inv, BmObjs.blasted_ore, held).failure) return
        val effective = player.miningLvl + LEVEL_BONUS
        val unlocked = ores.filter { effective >= it.level }
        repeat(held) {
            val ore = unlocked[weighted(unlocked.map { it.weight })]
            val count = player.vars[ore.count]
            VarPlayerIntMapSetter.set(player, ore.count, (count + 1).coerceAtMost(MAX_COUNT))
        }
        mes("You deposit $held blasted ore into the sack.") // Authored.
    }

    private fun ProtectedAccess.collect() {
        val waiting = ores.filter { player.vars[it.count] > 0 }
        if (waiting.isEmpty()) {
            mes("You don't have any ore waiting in the sack.") // Authored.
            return
        }
        for (ore in waiting) {
            val count = player.vars[ore.count]
            if (invAdd(inv, ore.noted, count).failure) {
                mes("You don't have enough inventory space to collect the rest of your ore.")
                return
            }
            VarPlayerIntMapSetter.set(player, ore.count, 0)
            statAdvance(stats.mining, ore.xp * count * xpMods.get(player, stats.mining))
        }
        mes("The operator hands you your cleaned ore.") // Authored.
    }

    private fun weighted(weights: List<Int>): Int {
        var r = random.of(weights.sum())
        for ((i, w) in weights.withIndex()) {
            if (r < w) return i
            r -= w
        }
        return weights.lastIndex
    }

    private companion object {
        const val LEVEL = 43
        const val LEVEL_BONUS = 10
        const val EXCAVATE_XP = 20.0
        const val LIGHT_XP = 50.0
        const val SACK_FULL = 900
        const val MAX_COUNT = 1023
        const val BLAST_DAMAGE = 15
        const val ORE_TICKS = 300
        const val FUSE_TICKS = 7
        const val BURNING_GRACE = 5
        const val CAVITY_TICKS = 100
        const val POT_TICKS = 100
        const val SHATTERED_TICKS = 50
    }
}

internal object BmLocs : LocReferences() {
    val wall_01 = find("blast_mining_wall_01")
    val wall_02 = find("blast_mining_wall_02")
    val chiseled_01 = find("blast_mining_wall_chiseled_01")
    val chiseled_02 = find("blast_mining_wall_chiseled_02")
    val pot_01 = find("blast_mining_wall_pot_01")
    val pot_02 = find("blast_mining_wall_pot_02")
    val burning_01 = find("blast_mining_wall_burning_01")
    val burning_02 = find("blast_mining_wall_burning_02")
    val destroyed_01 = find("blast_mining_wall_destroyed_01")
    val destroyed_02 = find("blast_mining_wall_destroyed_02")
    val ore_sack = find("blast_mining_sack_deposit")
}

internal object BmNpcs : NpcReferences() {
    /** The brown-haired Operator (Talk-to, Collect). */
    val operator = find("lovakengj_blast_oreguard")
}

internal object BmObjs : ObjReferences() {
    val chisel = find("chisel")
    val tinderbox = find("tinderbox")
    val dynamite = find("lovakengj_dynamite_fused")
    val blasted_ore = find("lovakengj_blasted_ore")
    val coal = find("coal")
    val cert_coal = find("cert_coal")
    val gold_ore = find("gold_ore")
    val cert_gold_ore = find("cert_gold_ore")
    val mithril_ore = find("mithril_ore")
    val cert_mithril_ore = find("cert_mithril_ore")
    val adamantite_ore = find("adamantite_ore")
    val cert_adamantite_ore = find("cert_adamantite_ore")
    val runite_ore = find("runite_ore")
    val cert_runite_ore = find("cert_runite_ore")
}

internal object BmVarBits : VarBitReferences() {
    val coal = find("lovakengj_ore_coal_bigger")
    val gold = find("lovakengj_ore_gold_bigger")
    val mithril = find("lovakengj_ore_mithril_bigger")
    val adamantite = find("lovakengj_ore_adamantite_bigger")
    val runite = find("lovakengj_ore_runite_bigger")
}

internal object BmSeqs : SeqReferences() {
    val chisel = find("enakh_player_chisel")
    val place = find("human_pickuptable")
    val light = find("human_createfire")
}

internal object BmTimers : TimerReferences() {
    val fuse = find("blast_mine_fuse")
}
