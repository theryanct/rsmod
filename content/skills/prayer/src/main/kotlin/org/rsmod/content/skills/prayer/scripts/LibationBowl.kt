package org.rsmod.content.skills.prayer.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.basePrayerLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varlamore's blessed bone shards (OSRS Wiki "Libation bowl", "Exposed altar", "Blessed bone
 * shards", "Pay-to-play Prayer training"), Prayer 30:
 * - the exposed altar (Ralos' Rise) blesses every blessable bone, jug of wine and jug of sunfire
 *   wine carried (Bless, or one used on it);
 * - a chisel breaks blessed bones (and sun-kissed bones, unblessed) into shards (the Wiki's shards
 *   per bone), one bone per action, repeating;
 * - the libation bowl (the Teomat) is filled with blessed wine, 400 shards a jug (cache varbits
 *   `varlamore_prayer_winequant` / `_winetype`: 1 = sunfire), then each Sacrifice offers up to 100
 *   shards for 5 xp each (6 with sunfire), draining 2 Prayer points, repeating every 4 ticks.
 * Authored: the messages and the chisel's 3-tick pace (the Wiki gives neither). Not built: the
 * zealot's robes' save, a bowl holding both wines (filling with the other kind is refused).
 */
class LibationBowl @Inject constructor(private val xpMods: XpModifiers) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(LibationLocs.altar) { blessAll() }
        for (item in LibationData.blessable) onOpLocU(LibationLocs.altar, item) { blessAll() }
        for ((bone, _) in LibationData.shards) {
            onOpHeldU(LibationObjs.chisel, bone) { chisel(bone) }
        }
        onPlayerQueueWithArgs<ChiselJob>(LibationQueues.chisel) { chisel(it.args.bone) }
        onOpLoc1(LibationLocs.bowl_empty) { fill() }
        for (wine in LibationObjs.blessedWines) {
            onOpLocU(LibationLocs.bowl_empty, wine) { fill() }
            onOpLocU(LibationLocs.bowl_full, wine) { fill() }
        }
        onOpLoc1(LibationLocs.bowl_full) { sacrifice() }
        onOpLocU(LibationLocs.bowl_full, LibationObjs.shard) { sacrifice() }
        onOpLoc2(LibationLocs.bowl_full) { check() }
        onPlayerQueueWithArgs<Unit>(LibationQueues.sacrifice) { sacrifice() }
    }

    /* The exposed altar */

    private fun ProtectedAccess.blessAll() {
        if (player.basePrayerLvl < LEVEL) {
            mes("You need a Prayer level of $LEVEL to use this altar.") // Authored (not Wiki).
            return
        }
        var blessed = 0
        for ((plain, holy) in LibationData.blessings) {
            val count = invTotal(inv, plain)
            if (count <= 0) continue
            invDel(inv, plain, count)
            invAdd(inv, holy, count)
            blessed += count
        }
        if (blessed == 0) {
            mes("You have nothing the altar can bless.") // Authored (not Wiki).
            return
        }
        anim(LibationSeqs.pray)
        mes("Ralos blesses your offerings.") // Authored (not Wiki).
    }

    /* Chiselling */

    private fun ProtectedAccess.chisel(bone: ObjType) {
        if (invTotal(inv, bone) <= 0 || invTotal(inv, LibationObjs.chisel) <= 0) return
        val shards = LibationData.shards.first { it.first == bone }.second
        invDel(inv, bone, 1)
        invAdd(inv, LibationObjs.shard, shards)
        spam("You chisel the bones into $shards blessed bone shards.") // Authored (not Wiki).
        if (invTotal(inv, bone) > 0) weakQueue(LibationQueues.chisel, CHISEL_TICKS, ChiselJob(bone))
    }

    private data class ChiselJob(val bone: ObjType)

    /* The libation bowl */

    private fun ProtectedAccess.fill() {
        if (player.basePrayerLvl < LEVEL) {
            mes("You need a Prayer level of $LEVEL to use the libation bowl.") // Authored (not Wiki).
            return
        }
        val current = vars[LibationVarbits.quant]
        val sunfire = vars[LibationVarbits.type] == SUNFIRE
        val wine =
            when {
                current > 0 -> if (sunfire) LibationObjs.blessed_sunfire_wine else LibationObjs.blessed_wine
                invTotal(inv, LibationObjs.blessed_sunfire_wine) > 0 -> LibationObjs.blessed_sunfire_wine
                else -> LibationObjs.blessed_wine
            }
        val jugs = minOf(invTotal(inv, wine), (MAX_CHARGES - current) / CHARGES_PER_JUG)
        if (jugs <= 0) {
            val other = LibationObjs.blessedWines.any { it != wine && invTotal(inv, it) > 0 }
            mes(
                when {
                    current > 0 && other -> "The bowl already holds a different blessed wine." // Authored.
                    current + CHARGES_PER_JUG > MAX_CHARGES -> "The libation bowl is full." // Authored.
                    else -> "You need a jug of blessed wine to fill the bowl." // Authored (not Wiki).
                }
            )
            return
        }
        invDel(inv, wine, jugs)
        invAdd(inv, LibationObjs.jug_empty, jugs)
        VarPlayerIntMapSetter.set(player, LibationVarbits.type, if (wine == LibationObjs.blessed_sunfire_wine) SUNFIRE else 0)
        VarPlayerIntMapSetter.set(player, LibationVarbits.quant, current + jugs * CHARGES_PER_JUG)
        mes("You fill the libation bowl.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.sacrifice() {
        val charges = vars[LibationVarbits.quant]
        val shards = invTotal(inv, LibationObjs.shard)
        when {
            charges <= 0 -> mes("The libation bowl is empty.") // Authored (not Wiki).
            shards <= 0 -> mes("You have no blessed bone shards to sacrifice.") // Authored (not Wiki).
            player.prayerLvl < PRAYER_COST -> mes("You need at least $PRAYER_COST Prayer points to make an offering.") // Authored.
            else -> {
                val offered = minOf(PER_ACTION, shards, charges)
                val xp = if (vars[LibationVarbits.type] == SUNFIRE) SUNFIRE_XP else WINE_XP
                invDel(inv, LibationObjs.shard, offered)
                VarPlayerIntMapSetter.set(player, LibationVarbits.quant, charges - offered)
                if (charges - offered == 0) VarPlayerIntMapSetter.set(player, LibationVarbits.type, 0)
                statSub(stats.prayer, constant = PRAYER_COST, percent = 0)
                anim(LibationSeqs.pray)
                statAdvance(stats.prayer, offered * xp * xpMods.get(player, stats.prayer))
                if (charges - offered > 0 && invTotal(inv, LibationObjs.shard) > 0 && player.prayerLvl >= PRAYER_COST) {
                    weakQueue(LibationQueues.sacrifice, SACRIFICE_TICKS, Unit)
                }
            }
        }
    }

    private fun ProtectedAccess.check() {
        val charges = vars[LibationVarbits.quant]
        mes("The libation bowl has enough wine for $charges blessed bone shards.") // Authored (not Wiki).
    }

    private companion object {
        const val LEVEL = 30
        const val CHARGES_PER_JUG = 400
        /** `varlamore_prayer_winequant` is 13 bits. */
        const val MAX_CHARGES = 8191
        const val SUNFIRE = 1
        const val PER_ACTION = 100
        const val PRAYER_COST = 2
        const val WINE_XP = 5.0
        const val SUNFIRE_XP = 6.0
        const val SACRIFICE_TICKS = 4
        const val CHISEL_TICKS = 3
    }
}

internal object LibationData {
    /** Wiki "Blessed bone shards": shards per (blessed) bone. */
    val shards: List<Pair<ObjType, Int>> by lazy {
        listOf(
            LibationObjs.blessed_bones to 4,
            LibationObjs.blessed_bat_bones to 5,
            LibationObjs.blessed_big_bones to 12,
            LibationObjs.blessed_zogre_bones to 18,
            LibationObjs.blessed_babywyrm_bones to 21,
            LibationObjs.blessed_babydragon_bones to 24,
            LibationObjs.blessed_strykewyrm_bones to 37,
            LibationObjs.blessed_wyrm_bones to 42,
            LibationObjs.sun_kissed_bone to 45,
            LibationObjs.blessed_wyvern_bones to 58,
            LibationObjs.blessed_dragon_bones to 58,
            LibationObjs.blessed_drake_bones to 67,
            LibationObjs.blessed_fayrg_bones to 67,
            LibationObjs.blessed_lava_dragon_bones to 68,
            LibationObjs.blessed_raurg_bones to 77,
            LibationObjs.blessed_frost_dragon_bones to 84,
            LibationObjs.blessed_hydra_bones to 93,
            LibationObjs.blessed_dagannoth_bones to 100,
            LibationObjs.blessed_ourg_bones to 112,
        )
    }

    /** What the exposed altar blesses: bones and wines. */
    val blessings: List<Pair<ObjType, ObjType>> by lazy {
        listOf(
            LibationObjs.bones to LibationObjs.blessed_bones,
            LibationObjs.bat_bones to LibationObjs.blessed_bat_bones,
            LibationObjs.big_bones to LibationObjs.blessed_big_bones,
            LibationObjs.zogre_bones to LibationObjs.blessed_zogre_bones,
            LibationObjs.babywyrm_bones to LibationObjs.blessed_babywyrm_bones,
            LibationObjs.babydragon_bones to LibationObjs.blessed_babydragon_bones,
            LibationObjs.strykewyrm_bones to LibationObjs.blessed_strykewyrm_bones,
            LibationObjs.wyrm_bones to LibationObjs.blessed_wyrm_bones,
            LibationObjs.wyvern_bones to LibationObjs.blessed_wyvern_bones,
            LibationObjs.dragon_bones to LibationObjs.blessed_dragon_bones,
            LibationObjs.drake_bones to LibationObjs.blessed_drake_bones,
            LibationObjs.fayrg_bones to LibationObjs.blessed_fayrg_bones,
            LibationObjs.lava_dragon_bones to LibationObjs.blessed_lava_dragon_bones,
            LibationObjs.raurg_bones to LibationObjs.blessed_raurg_bones,
            LibationObjs.frost_dragon_bones to LibationObjs.blessed_frost_dragon_bones,
            LibationObjs.hydra_bones to LibationObjs.blessed_hydra_bones,
            LibationObjs.dagannoth_bones to LibationObjs.blessed_dagannoth_bones,
            LibationObjs.ourg_bones to LibationObjs.blessed_ourg_bones,
            LibationObjs.wine to LibationObjs.blessed_wine,
            LibationObjs.sunfire_wine to LibationObjs.blessed_sunfire_wine,
        )
    }

    val blessable: List<ObjType> by lazy { blessings.map { it.first } }
}

internal object LibationObjs : ObjReferences() {
    val chisel = find("chisel")
    val shard = find("blessed_bone_shard")
    val jug_empty = find("jug_empty")
    val wine = find("jug_wine")
    val sunfire_wine = find("jug_sunfire_wine")
    val blessed_wine = find("jug_wine_blessed")
    val blessed_sunfire_wine = find("jug_sunfire_wine_blessed")
    val blessedWines = listOf(blessed_wine, blessed_sunfire_wine)
    val sun_kissed_bone = find("sun_kissed_bone")

    val bones = find("bones")
    val bat_bones = find("bat_bones")
    val big_bones = find("big_bones")
    val zogre_bones = find("zogre_bones")
    val babywyrm_bones = find("babywyrm_bones")
    val babydragon_bones = find("babydragon_bones")
    val strykewyrm_bones = find("strykewyrm_bones")
    val wyrm_bones = find("wyrm_bones")
    val wyvern_bones = find("wyvern_bones")
    val dragon_bones = find("dragon_bones")
    val drake_bones = find("drake_bones")
    val fayrg_bones = find("zogre_ancestral_bones_fayg")
    val lava_dragon_bones = find("lava_dragon_bones")
    val raurg_bones = find("zogre_ancestral_bones_raurg")
    val frost_dragon_bones = find("frost_dragon_bones")
    val hydra_bones = find("hydra_bones")
    val dagannoth_bones = find("dagannoth_king_bones")
    val ourg_bones = find("zogre_ancestral_bones_ourg")

    val blessed_bones = find("blessed_bones")
    val blessed_bat_bones = find("blessed_bat_bones")
    val blessed_big_bones = find("blessed_big_bones")
    val blessed_zogre_bones = find("blessed_zogre_bones")
    val blessed_babywyrm_bones = find("blessed_babywyrm_bones")
    val blessed_babydragon_bones = find("blessed_babydragon_bones")
    val blessed_strykewyrm_bones = find("blessed_strykewyrm_bones")
    val blessed_wyrm_bones = find("blessed_wyrm_bones")
    val blessed_wyvern_bones = find("blessed_wyvern_bones")
    val blessed_dragon_bones = find("blessed_dragon_bones")
    val blessed_drake_bones = find("blessed_drake_bones")
    val blessed_fayrg_bones = find("blessed_fayrg_bones")
    val blessed_lava_dragon_bones = find("blessed_lava_dragon_bones")
    val blessed_raurg_bones = find("blessed_raurg_bones")
    val blessed_frost_dragon_bones = find("blessed_frost_dragon_bones")
    val blessed_hydra_bones = find("blessed_hydra_bones")
    val blessed_dagannoth_bones = find("blessed_dagannoth_bones")
    val blessed_ourg_bones = find("blessed_ourg_bones")
}

internal object LibationLocs : LocReferences() {
    val altar = find("varlamore_prayer_activity_altar")
    val bowl_empty = find("varlamore_libation_bowl_empty")
    val bowl_full = find("varlamore_libation_bowl_full")
}

internal object LibationVarbits : VarBitReferences() {
    val quant = find("varlamore_prayer_winequant")
    val type = find("varlamore_prayer_winetype")
}

internal object LibationQueues : QueueReferences() {
    val chisel = find("prayer_libation_chisel")
    val sacrifice = find("prayer_libation_sacrifice")
}

internal object LibationSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val pray = find("human_pray")
}
