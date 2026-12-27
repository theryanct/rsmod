package org.rsmod.content.quests.perilousmoon

// HOOK-owned locs: pmoon_supply_crate, pmoon_grub_sapling, pmoon_lizard_rock, pmoon_lizard_bush, river_fishing_spot

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Neypotzli's camp supplies, as far as Perilous Moons needs them (Wiki "Supply crates (Neypotzli)" and its Transcript,
 * "Grubby sapling", "Moss lizard", "Bush (Neypotzli, scenery)", "Fishing spot (river)", "Bream scales", "Moss lizard tail",
 * "Moonlight grub paste"):
 * - the camps' supply crates: Fishing (a knife and a big net), Hunting (rope and an insect net), Herblore (a pestle and
 *   mortar and two vials of water), and the plain Take-from's menu of the three;
 * - a grubby sapling's moonlight grub (0.05 x the Hunter level in xp), a pestle and mortar on it for the paste;
 * - a bream from the stream's fishing spot with a big net (3 Fishing xp), a knife on it for the scales;
 * - a moss lizard: a rope on a trappable rock sets the trap between it and its neighbour, rustling a bush sends a lizard
 *   into the set trap of its group, the raw moss lizard lands on the trap's tile; a knife on it for the tail.
 * At the camps' task (10-11), before the cavern's camp is built, the rocks, saplings, fishing spot and bushes refuse
 * with the Wiki's line; below 10 that refusal comes only with the whole quest's doors (QuestGates).
 *
 * Simplified (noted in PERILOUS_MOONS_WIP.md):
 * - One grub, one bream, one lizard each time. The Wiki has the extra catches ("Your hunting knowledge allows you to
 *   find an extra grub.", a bream double catch, two or three lizards) but gives no level or chance for any of them
 *   (Moss Lizard is marked incomplete on exactly that), so they are left out rather than guessed.
 * - The Herblore crate's "took herblore supplies too recently" refusal is left out: the Wiki gives no wait for it.
 * - The bream's net alignment is left out (the net catches after a short wait); the lizard's own walk to the trap is
 *   not shown; the rope stays with the player.
 * Authored lines are marked where they are used.
 */
@Singleton
class PmCamp
@Inject
constructor(private val locTypes: LocTypeList, private val objRepo: ObjRepository, private val xpMods: XpModifiers) {
    private val dialogue by lazy { QuestDialogue.load(PerilousMoons::class.java, "perilous_moons") }

    fun ScriptContext.bindCamp() {
        onLocOpLabel(locTypes, PmLocs.supply_crate, "Take-from") { crateMenu() }
        onLocOpLabel(locTypes, PmLocs.supply_crate, "Take-from <col=00ffff>Fishing") { takeFishing() }
        onLocOpLabel(locTypes, PmLocs.supply_crate, "Take-from <col=00ffff>Hunting") { takeHunting() }
        onLocOpLabel(locTypes, PmLocs.supply_crate, "Take-from <col=00ffff>Herblore") { takeHerblore() }
        onLocOpLabel(locTypes, PmLocs.grub_sapling, "Collect-from") { collectGrub(it.coords) }
        onLocOpLabel(locTypes, PmLocs.fishing_spot, "Fish") { fishBream(it.coords) }
        onLocOpLabel(locTypes, PmLocs.lizard_rock, "Trap") { setTrap(it.coords) }
        onLocOpLabel(locTypes, PmLocs.lizard_bush, "Rustle") { rustle(it.coords) }
        onOpHeldU(PmObjs.pestle, PmObjs.grub) { swap(PmObjs.grub, PmObjs.paste, PASTE_LINE) }
        onOpHeldU(PmObjs.knife, PmObjs.bream) { swap(PmObjs.bream, PmObjs.scales, SCALES_LINE) }
        onOpHeldU(PmObjs.knife, PmObjs.lizard) { swap(PmObjs.lizard, PmObjs.tail, TAIL_LINE) }
        // A trap sprung when the player left (a logout, a restart) never gave its lizard: it is free again.
        onPlayerLogin { clearSprung(player) }
    }

    /** Every trap left sprung (rustle's wait cut short) is unset: no lizard was dropped, the rocks can take a rope again. */
    internal fun clearSprung(player: Player) {
        for (trap in TRAPS) {
            if (player.vars[trap.varbit] == TRAP_SPRUNG) VarPlayerIntMapSetter.set(player, trap.varbit, 0)
        }
    }

    /* The supply crates (Wiki Transcript: Supply crates (Neypotzli)). */

    private suspend fun ProtectedAccess.crateMenu() {
        when (choice4("Take fishing supplies.", 1, "Take hunting supplies.", 2, "Take herblore supplies.", 3, "Take nothing.", 0, title = "Select an Option")) {
            1 -> takeFishing()
            2 -> takeHunting()
            3 -> takeHerblore()
        }
    }

    private suspend fun ProtectedAccess.takeFishing() = takeTools(FISHING)

    private suspend fun ProtectedAccess.takeHunting() = takeTools(HUNTING)

    /** A pair of tools, each given only if missing: the Transcript's boxes for both, one or none. */
    private suspend fun ProtectedAccess.takeTools(tools: Tools) {
        val first = !carries(tools.first)
        val second = !carries(tools.second)
        val needed = listOf(first, second).count { it }
        if (needed == 0) return mesbox(tools.already)
        if (inv.freeSpace() < needed) return mesbox(if (needed == 2) tools.noRoomTwo else tools.noRoomOne)
        if (first) invAdd(inv, tools.first, 1)
        if (second) invAdd(inv, tools.second, 1)
        mesbox(
            when {
                first && second -> tools.tookBoth
                first -> tools.tookFirst
                else -> tools.tookSecond
            },
        )
    }

    /** One crate kind's two tools and its Transcript boxes. */
    private class Tools(
        val first: ObjType,
        val second: ObjType,
        val already: String,
        val noRoomTwo: String,
        val noRoomOne: String,
        val tookBoth: String,
        val tookFirst: String,
        val tookSecond: String,
    )

    /** Simplified: no "too recently" refusal; the Wiki gives no wait for it. */
    private suspend fun ProtectedAccess.takeHerblore() {
        val pestle = !carries(PmObjs.pestle)
        if (inv.freeSpace() == 0) return mesbox("You don't have enough room to take everything you need from the crates. You need one free space.")
        if (pestle) invAdd(inv, PmObjs.pestle, 1)
        val vials = minOf(VIALS, inv.freeSpace())
        if (vials > 0) invAdd(inv, PmObjs.vial_water, vials)
        mesbox(
            when {
                pestle && vials == 2 -> "You take a pestle and mortar and some vials of water from the crates."
                pestle && vials == 1 -> "You take a pestle and mortar and a vial of water from the crates."
                pestle -> "You take a pestle and mortar from the crates."
                vials == 2 -> "You take some vials of water from the crates."
                else -> "You take a vial of water from the crates."
            },
        )
    }

    /* Gathering. */

    /** The camp of the cavern [at] is in (the Earthbound north-west, the Streambound north-east). */
    private fun campOf(at: CoordGrid): VarBitType = if (at.x < STREAMBOUND_WEST) PmVarBits.camp_earth else PmVarBits.camp_stream

    /**
     * At the camps' task (10-11), before the cavern's camp is built: the Wiki's refusal ("... before building the
     * camps"). Every other stage gathers as it can today; the refusal below 10 comes only with the whole quest's doors.
     */
    private suspend fun ProtectedAccess.campBuilt(at: CoordGrid): Boolean {
        val state = player.questState(PerilousMoons.PERILOUS_MOONS)
        if (state !in PerilousMoons.CAMPS..PerilousMoons.CAMPS + 1 || player.vars[campOf(at)] != 0) return true
        runQuestSection(null, dialogue, "Trapping rocks, collecting from grubby saplings, fishing, or rustling bushes before building the camps")
        return false
    }

    private suspend fun ProtectedAccess.roomFor(): Boolean {
        if (inv.freeSpace() > 0) return true
        mes("You don't have enough inventory space.") // Authored (not Wiki).
        return false
    }

    /** Simplified: always one grub; the Wiki's extra grub has no level or chance given. */
    private suspend fun ProtectedAccess.collectGrub(at: CoordGrid) {
        if (!campBuilt(at) || !roomFor()) return
        delay(GATHER_TICKS)
        invAdd(inv, PmObjs.grub, 1)
        xp(stats.hunter, player.statBase(stats.hunter) * GRUB_XP_PER_LEVEL)
        mes("You collect a moonlight grub.") // Authored (not Wiki).
    }

    /** Simplified: always one bream, no net alignment; the Wiki's double catch has no level or chance given. */
    private suspend fun ProtectedAccess.fishBream(at: CoordGrid) {
        // The same fishing spot type stands elsewhere in the cache map too: the bream is the Streambound's only.
        if (at.x !in NEYPOTZLI_X || at.z !in NEYPOTZLI_Z) return mes("Nothing interesting happens.")
        if (!campBuilt(at)) return
        if (!carries(PmObjs.big_net)) return mes("You need a big net to fish here.") // Authored (not Wiki).
        if (!roomFor()) return
        mes("You lower your net into the stream.") // Authored (not Wiki).
        delay(FISH_TICKS)
        invAdd(inv, PmObjs.bream, 1)
        xp(stats.fishing, BREAM_XP)
        mes("You catch a bream.") // Authored (not Wiki).
    }

    /** The trap between the rock at [at] and its neighbour: the trap loc tile nearest it, in either group. */
    private fun trapAt(at: CoordGrid): Trap = TRAPS.minBy { it.tile.chebyshevDistance(at) }

    private suspend fun ProtectedAccess.setTrap(at: CoordGrid) {
        if (!campBuilt(at)) return
        if (!carries(PmObjs.rope)) return mes("You need a rope to set a trap here.") // Authored (not Wiki).
        val trap = trapAt(at)
        // A sprung trap (its lizard on the way, or lost at a logout) counts as free: only a set one refuses.
        if (player.vars[trap.varbit] == TRAP_SET) return mes("There's already a trap set here.") // Authored (not Wiki).
        VarPlayerIntMapSetter.set(player, trap.varbit, TRAP_SET)
        mes("You set a trap between the rocks.") // Authored (not Wiki).
    }

    /** Simplified: always one lizard; the Wiki gives no level or chance for two or three (its page is incomplete). */
    private suspend fun ProtectedAccess.rustle(at: CoordGrid) {
        if (!campBuilt(at)) return
        val group = TRAPS.filter { it.group == groupOf(at) }
        val trap = group.firstOrNull { player.vars[it.varbit] == TRAP_SET }
            ?: return mes("A lizard darts out of the bush and away into the cavern.") // Authored (not Wiki).
        VarPlayerIntMapSetter.set(player, trap.varbit, TRAP_SPRUNG)
        delay(LIZARD_TICKS)
        VarPlayerIntMapSetter.set(player, trap.varbit, 0)
        objRepo.add(PmObjs.lizard, trap.tile, LIZARD_FLOOR_TICKS, receiver = player)
        xp(stats.hunter, minOf(player.statBase(stats.hunter), LIZARD_XP_CAP) * LIZARD_XP_PER_LEVEL)
        mes("A moss lizard runs into your trap.") // Authored (not Wiki).
    }

    /* Using a tool on a catch. */

    private suspend fun ProtectedAccess.swap(from: ObjType, to: ObjType, line: String) {
        invDel(inv, from, 1)
        invAdd(inv, to, 1)
        mes(line)
    }

    private fun ProtectedAccess.xp(stat: StatType, amount: Double) {
        statAdvance(stat, amount * xpMods.get(player, stat))
    }

    private class Trap(val varbit: VarBitType, val tile: CoordGrid, val group: Int)

    private companion object {
        val FISHING by lazy {
            Tools(
                PmObjs.knife,
                PmObjs.big_net,
                "You already have all of the fishing supplies you need.",
                "You don't have enough room to take all of the fishing supplies you need. You need two free spaces.",
                "You don't have enough room to take all of the fishing supplies you need. You need one free space.",
                "You take a knife and a big net from the crates.",
                "You take a knife from the crates.",
                "You take a big net from the crates.",
            )
        }
        val HUNTING by lazy {
            Tools(
                PmObjs.rope,
                PmObjs.insect_net,
                "You already have all of the hunting supplies you need.",
                "You don't have enough room to take all of the hunting supplies you need. You need two free spaces.",
                "You don't have enough room to take all of the hunting supplies you need. You need one free space.",
                "You take some rope and an insect net from the crates.",
                "You take some rope from the crates.",
                "You take an insect net from the crates.",
            )
        }

        const val VIALS = 2
        const val GATHER_TICKS = 2
        const val FISH_TICKS = 5
        const val LIZARD_TICKS = 3
        const val LIZARD_FLOOR_TICKS = 200
        const val TRAP_SET = 1
        const val TRAP_SPRUNG = 2

        /** Wiki Grubby sapling: "0.05x their Hunter level in Hunter experience for each grub". */
        const val GRUB_XP_PER_LEVEL = 0.05

        /** Wiki Fishing spot (river): "Catching a single fish produces 3 Fishing XP". */
        const val BREAM_XP = 3.0

        /** Wiki Moss lizard, Hunter info: xp 90% of the Hunter level, up to level 90. */
        const val LIZARD_XP_PER_LEVEL = 0.9
        const val LIZARD_XP_CAP = 90

        /** The Streambound Cavern starts east of this x (the Earthbound and its saplings are west). */
        const val STREAMBOUND_WEST = 1440

        /** Neypotzli's caverns on the cache map. */
        val NEYPOTZLI_X = 1340..1530
        val NEYPOTZLI_Z = 9530..9730

        /** Authored (not Wiki): the tool-on-catch messages. */
        const val PASTE_LINE = "You grind the grub into a paste."
        const val SCALES_LINE = "You scrape the scales off the bream."
        const val TAIL_LINE = "You cut the tail off the lizard."

        /** The two rock groups of the Earthbound Cavern: south (z below 9695) and north. */
        fun groupOf(at: CoordGrid): Int = if (at.z < 9695) 0 else 1

        /** The cache's pmoon_trap_1..3 tiles (map), one of each per group, each on its own varbit. */
        val TRAPS: List<Trap> by lazy {
            listOf(
                Trap(PmVarBits.trap_1, CoordGrid(1378, 9681, 0), 0),
                Trap(PmVarBits.trap_2, CoordGrid(1380, 9680, 0), 0),
                Trap(PmVarBits.trap_3, CoordGrid(1382, 9679, 0), 0),
                Trap(PmVarBits.trap_1, CoordGrid(1389, 9708, 0), 1),
                Trap(PmVarBits.trap_2, CoordGrid(1391, 9707, 0), 1),
                Trap(PmVarBits.trap_3, CoordGrid(1393, 9706, 0), 1),
            )
        }
    }
}

internal object PmLocs : LocReferences() {
    val supply_crate = find("pmoon_supply_crate")
    val grub_sapling = find("pmoon_grub_sapling")
    val fishing_spot = find("river_fishing_spot")
    val lizard_rock = find("pmoon_lizard_rock")
    val lizard_bush = find("pmoon_lizard_bush")
    val telebox = find("pmoon_telebox")
    val telebox_diagonal = find("pmoon_telebox_diagonal")
    val telebox_3x3 = find("pmoon_telebox_3x3")
}
