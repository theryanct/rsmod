package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hunter pitfalls (OSRS Wiki "Pitfall" + creature pages): the 2x2 `hunting_pitfall_1..25` locs are
 * multilocs over the per-player varbits `hunt_pitfall_state1..25` (0 pit, 1 spiked pit, 2
 * collapsing, 3/4 collapsed with the creature in it, 4 being the 180-degree model), exactly as in
 * OSRS, so every player sees only their own traps.
 * - "Trap" a pit with a knife and logs (lowest tier first; not redwood or arctic pine) for a spiked
 *   pit. Trap limit 1 + level/20 (max 5), which matches the Wiki pitfall table at level 31+.
 * - "Tease" a spined larupia (31), horned graahk (41), sabre-toothed kyatt (55), sunlight (72) or
 *   moonlight antelope (91) with a teasing stick (or a worn hunter's spear).
 * - "Jump" over your spiked pit: the teased creature (within [LURE_RANGE] tiles) runs at it and
 *   either falls in or leaps over it; a creature never falls for the same pit twice in a row.
 *   Antelopes always fall in (Wiki).
 * - "Dismantle" a collapsed trap for xp and the Wiki loot; "Dismantle" a spiked pit to undo it.
 *
 * Authored: the big cats have no Wiki catch chart (low/high below are authored), the perfect vs
 * tatty fur split ("scales with Hunter level", Mod Ash) is authored as hunterLvl/99, the jump seq is
 * authored, the creature does not follow the player or attack after being teased, dismantling a
 * spiked pit refunds nothing, and spiked pits do not decay. Hunters' Rumour drops are left out.
 */
class Pitfalls
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Tease(val npc: Npc, val prey: Prey, var refusedPit: Int)

    /** Player uid -> the creature they last teased. */
    private val teased = HashMap<Int, Tease>()

    /** Player uid -> pit index -> the creature lying in it (lost on restart; see [preyFor]). */
    private val caught = HashMap<Int, HashMap<Int, Prey>>()

    override fun ScriptContext.startup() {
        if (!isLocOpBound(PitfallLocs.empty, 3)) onOpLoc3(PitfallLocs.empty) { setTrap(it.loc) }
        if (!isLocOpBound(PitfallLocs.set, 1)) onOpLoc1(PitfallLocs.set) { jump(it.loc) }
        if (!isLocOpBound(PitfallLocs.set, 2)) onOpLoc2(PitfallLocs.set) { dismantle(it.loc) }
        val collapsed = listOf(PitfallLocs.collapsed) + PitfallLocs.full
        for (loc in collapsed.distinctBy { it.id }) {
            if (!isLocOpBound(loc, 2)) onOpLoc2(loc) { dismantle(it.loc) }
        }
        for (prey in Prey.entries) {
            val npc = prey.npc()
            if (!isNpcOpBound(npc, 1)) onOpNpc1(npc) { tease(it.npc, prey) }
        }
    }

    /** Pit number (0-based) of a base `hunting_pitfall_N` loc, or -1. */
    private fun pitIndex(loc: BoundLocInfo): Int = PitfallLocs.pits.indexOfFirst { it.id == loc.id }

    private fun Player.pitState(index: Int): Int = vars[PitfallVarBits.state[index]]

    private fun setState(player: Player, index: Int, state: Int) =
        VarPlayerIntMapSetter.set(player, PitfallVarBits.state[index], state)

    private suspend fun ProtectedAccess.setTrap(loc: BoundLocInfo) {
        val index = pitIndex(loc)
        if (index < 0 || player.pitState(index) != 0) {
            return
        }
        val level = areaLevel(index)
        if (player.hunterLvl < level) {
            mes("You need a Hunter level of at least $level to set a pitfall trap here.")
            return
        }
        if (!player.hasTool(PitfallObjs.knife)) {
            mes("You need a knife to set up a pitfall trap.")
            return
        }
        val logs = PitfallObjs.logs.firstOrNull { invTotal(inv, it) > 0 }
        if (logs == null) {
            mes("You need some logs to set up a pitfall trap.")
            return
        }
        val limit = minOf(MAX_TRAPS, 1 + player.hunterLvl / 20)
        if (PitfallVarBits.state.indices.count { player.pitState(it) != 0 } >= limit) {
            mes("You can't lay more than $limit traps at your Hunter level.")
            return
        }
        anim(HunterSeqs.lay_trap)
        delay(2)
        if (invDel(inv, logs, 1).failure) {
            return
        }
        setState(player, index, STATE_SET)
    }

    private fun ProtectedAccess.tease(npc: Npc, prey: Prey) {
        if (player.hunterLvl < prey.level) {
            mes("You need a Hunter level of ${prey.level} to hunt a ${prey.title}.")
            return
        }
        val stick = invTotal(inv, PitfallObjs.teasing_stick) > 0
        val spear = invTotal(worn, PitfallObjs.hunter_spear) > 0
        if (!stick && !spear) {
            mes("You need a teasing stick to tease the ${prey.title}.")
            return
        }
        anim(PitfallSeqs.tease)
        npc.facePlayer(player)
        val previous = teased[player.uid.packed]
        val refused = if (previous != null && previous.npc === npc) previous.refusedPit else -1
        teased[player.uid.packed] = Tease(npc, prey, refused)
        mes("You tease the ${prey.title}.")
    }

    private suspend fun ProtectedAccess.jump(loc: BoundLocInfo) {
        val index = pitIndex(loc)
        if (index < 0 || player.pitState(index) != STATE_SET) {
            return
        }
        val from = player.coords
        val pit = loc.coords
        val landing = landing(from, pit)
        anim(PitfallSeqs.jump)
        exactMove(from, landing, 0, 2 * CLIENT_CYCLES_PER_TICK, direction(from, landing))
        delay(2)

        val tease = teased[player.uid.packed] ?: return
        val npc = tease.npc
        if (!npc.isSlotAssigned || npc.lifecycleRespawnCycle >= mapClock) {
            teased.remove(player.uid.packed)
            return
        }
        if (abs(npc.coords.x - pit.x) > LURE_RANGE || abs(npc.coords.z - pit.z) > LURE_RANGE) {
            return
        }
        npc.walk(pit)
        setState(player, index, STATE_CATCHING)
        delay(2)
        if (player.pitState(index) != STATE_CATCHING) {
            return
        }
        val fell =
            tease.refusedPit != index &&
                (tease.prey.low < 0 || statRandom(stats.hunter, tease.prey.low, tease.prey.high, 0))
        if (!fell) {
            setState(player, index, STATE_SET)
            tease.refusedPit = index
            mes("The ${tease.prey.title} leaps over your trap.")
            return
        }
        // State 4 is the same creature model turned 180 degrees: pick it by the side it ran in from.
        val flipped = landing.x < pit.x || landing.z < pit.z
        setState(player, index, if (flipped) STATE_FULL_180 else STATE_FULL)
        caught.getOrPut(player.uid.packed) { HashMap() }[index] = tease.prey
        tease.prey.fallAnim()?.let { npc.anim(it) }
        teased.remove(player.uid.packed)
        npcRepo.despawn(npc, RESPAWN)
        mes("The ${tease.prey.title} falls into your pit!")
    }

    private suspend fun ProtectedAccess.dismantle(loc: BoundLocInfo) {
        val index = pitIndex(loc)
        if (index < 0) {
            return
        }
        val state = player.pitState(index)
        if (state == 0) {
            return
        }
        anim(HunterSeqs.pick_up)
        delay(1)
        setState(player, index, 0)
        val stored = caught[player.uid.packed]?.remove(index)
        if (state != STATE_FULL && state != STATE_FULL_180) {
            return
        }
        val prey = stored ?: preyFor(index)
        for ((obj, count) in prey.loot(player.hunterLvl, random.of(1, 99), random.of(2, 6))) {
            invAddOrDrop(objRepo, obj, count)
        }
        statAdvance(stats.hunter, prey.xp * xpMods.get(player, stats.hunter))
        mes("You've caught a ${prey.title}.")
        // Western Medium: "Trap a Spined Larupia."
        if (prey == Prey.Larupia) diaries.complete(player, DiaryTask.WesternLarupia)
        // Karamja Medium: "Trap a horned graahk."
        if (prey == Prey.Graahk) diaries.complete(player, DiaryTask.KaramjaGraahk)
        // Fremennik Hard: "Catch a Sabre-toothed Kyatt."
        if (prey == Prey.Kyatt) diaries.complete(player, DiaryTask.FremennikKyatt)
    }

    /**
     * Fallback for a full pit whose creature was not recorded (server restart; the varbits persist):
     * pits 1-6 are Rellekka (kyatt), 7-11 Feldip (larupia), 12-16 Karamja (graahk) per the cache
     * multilocs; 17-25 share the generic full loc, so an underground player (the Burrow) gets the
     * moonlight antelope and anyone else the sunlight antelope.
     */
    private fun ProtectedAccess.preyFor(index: Int): Prey =
        when {
            index < 6 -> Prey.Kyatt
            index < 11 -> Prey.Larupia
            index < 16 -> Prey.Graahk
            player.coords.z > UNDERGROUND_Z -> Prey.MoonAntelope
            else -> Prey.SunAntelope
        }

    private fun areaLevel(index: Int): Int =
        when {
            index < 6 -> Prey.Kyatt.level
            index < 11 -> Prey.Larupia.level
            index < 16 -> Prey.Graahk.level
            else -> Prey.SunAntelope.level
        }

    /** The tile on the far side of the 2x2 pit from [from]. */
    private fun landing(from: CoordGrid, pit: CoordGrid): CoordGrid {
        val z = from.z.coerceIn(pit.z, pit.z + 1)
        val x = from.x.coerceIn(pit.x, pit.x + 1)
        return when {
            from.x < pit.x -> CoordGrid(pit.x + 2, z, pit.level)
            from.x > pit.x + 1 -> CoordGrid(pit.x - 1, z, pit.level)
            from.z < pit.z -> CoordGrid(x, pit.z + 2, pit.level)
            else -> CoordGrid(x, pit.z - 1, pit.level)
        }
    }

    private fun direction(from: CoordGrid, to: CoordGrid): Int {
        val dx = to.x - from.x
        val dz = to.z - from.z
        return if (abs(dz) >= abs(dx)) {
            if (dz > 0) Constants.em_face_north else Constants.em_face_south
        } else {
            if (dx > 0) Constants.em_face_east else Constants.em_face_west
        }
    }

    /**
     * Wiki levels, xp and "Always" drops. low/high < 0 means the Wiki's "always succeed"
     * (antelopes); the big cats' low/high are authored (no Wiki chart).
     */
    private enum class Prey(
        val title: String,
        val level: Int,
        val xp: Double,
        val low: Int,
        val high: Int,
        val npc: () -> NpcType,
        val meat: () -> ObjType,
        val furs: () -> List<ObjType>,
        val extra: () -> ObjType?,
    ) {
        Larupia("spined larupia", 31, 180.0, 60, 300, { PitfallNpcs.larupia }, { PitfallObjs.raw_larupia },
            { listOf(PitfallObjs.larupia_fur, PitfallObjs.tatty_larupia_fur) }, { null }),
        Graahk("horned graahk", 41, 240.0, 40, 290, { PitfallNpcs.graahk }, { PitfallObjs.raw_graahk },
            { listOf(PitfallObjs.graahk_fur, PitfallObjs.tatty_graahk_fur) }, { null }),
        Kyatt("sabre-toothed kyatt", 55, 300.0, 30, 280, { PitfallNpcs.kyatt }, { PitfallObjs.raw_kyatt },
            { listOf(PitfallObjs.kyatt_fur, PitfallObjs.tatty_kyatt_fur) }, { null }),
        SunAntelope("sunlight antelope", 72, 380.0, -1, -1, { PitfallNpcs.sun_antelope },
            { PitfallObjs.raw_sun_antelope }, { listOf(PitfallObjs.sun_antelope_fur) }, { PitfallObjs.sun_antler }),
        MoonAntelope("moonlight antelope", 91, 450.0, -1, -1, { PitfallNpcs.moon_antelope },
            { PitfallObjs.raw_moon_antelope }, { listOf(PitfallObjs.moon_antelope_fur) }, { PitfallObjs.moon_antler });

        fun fallAnim() = if (low >= 0) PitfallSeqs.cat_fall else null

        /** Big bones + meat + fur (+ antler, + 2-6 sunfire splinters for the sunlight antelope). */
        fun loot(hunterLvl: Int, roll: Int, splinters: Int): List<Pair<ObjType, Int>> {
            val fur = furs().let { if (it.size == 1 || roll <= hunterLvl) it[0] else it[1] }
            val drops = mutableListOf(PitfallObjs.big_bones to 1, meat() to 1, fur to 1)
            extra()?.let { drops += it to 1 }
            if (this == SunAntelope) {
                drops += PitfallObjs.sunfire_splinters to splinters
            }
            return drops
        }
    }

    private companion object {
        const val MAX_TRAPS = 5
        const val LURE_RANGE = 10
        const val RESPAWN = 50
        const val CLIENT_CYCLES_PER_TICK = 30
        const val UNDERGROUND_Z = 6400
        const val STATE_SET = 1
        const val STATE_CATCHING = 2
        const val STATE_FULL = 3
        const val STATE_FULL_180 = 4
    }
}

internal object PitfallLocs : LocReferences() {
    val empty = find("hunting_pitfall_invis_empty")
    val set = find("hunting_pitfall_invis_set")
    val collapsed = find("hunting_pitfall_invis_collpased")
    val full =
        listOf(
            find("hunter_pitfall_full_graahk"),
            find("hunter_pitfall_full_larupia"),
            find("hunter_pitfall_full_kyatt"),
            find("hunter_pitfall_full_graahk_180"),
            find("hunter_pitfall_full_larupia_180"),
            find("hunter_pitfall_full_kyatt_180"),
            find("hunter_pitfall_full"),
        )
    val pits = (1..PIT_COUNT).map { find("hunting_pitfall_$it") }
}

internal object PitfallVarBits : VarBitReferences() {
    val state: List<VarBitType> = (1..PIT_COUNT).map { find("hunt_pitfall_state$it") }
}

private const val PIT_COUNT = 25

internal object PitfallNpcs : NpcReferences() {
    val larupia = find("hunting_jaguar")
    val graahk = find("hunting_leopard")
    val kyatt = find("hunting_snow_tiger")
    val sun_antelope = find("sunlight_antelope")
    val moon_antelope = find("moonlight_antelope")
}

internal object PitfallObjs : ObjReferences() {
    val knife = find("knife")
    val teasing_stick = find("hunting_teasing_stick")
    val hunter_spear = find("hg_hunter_spear")
    /** Lowest tier first (Wiki); redwood and arctic pine logs cannot be used. */
    val logs =
        listOf(
            find("logs"),
            find("oak_logs"),
            find("willow_logs"),
            find("teak_logs"),
            find("maple_logs"),
            find("mahogany_logs"),
            find("yew_logs"),
            find("magic_logs"),
        )
    val big_bones = find("big_bones")
    val raw_larupia = find("hunting_larupia_meat")
    val raw_graahk = find("hunting_graahk_meat")
    val raw_kyatt = find("hunting_kyatt_meat")
    val raw_sun_antelope = find("hunting_antelopesun_meat")
    val raw_moon_antelope = find("hunting_antelopemoon_meat")
    val larupia_fur = find("hunting_fur_jaguar_perfect")
    val tatty_larupia_fur = find("hunting_fur_jaguar_shabby")
    val graahk_fur = find("hunting_fur_leopard_perfect")
    val tatty_graahk_fur = find("hunting_fur_leopard_shabby")
    val kyatt_fur = find("hunting_fur_tiger_perfect")
    val tatty_kyatt_fur = find("hunting_fur_tiger_shabby")
    val sun_antelope_fur = find("hunting_antelopesun_fur")
    val moon_antelope_fur = find("hunting_antelopemoon_fur")
    val sun_antler = find("hunting_antelopesun_horn")
    val moon_antler = find("hunting_antelopemoon_horn")
    val sunfire_splinters = find("sunfiresplinter")
}

internal object PitfallSeqs : SeqReferences() {
    val tease = find("hunting_teasing_animal")
    /** Authored: OSRS's pitfall jump seq is not identified; the hurdle jump reads right. */
    val jump = find("human_jump_hurdle")
    val cat_fall = find("hunter_bigcat_fall_in_pit")
}
