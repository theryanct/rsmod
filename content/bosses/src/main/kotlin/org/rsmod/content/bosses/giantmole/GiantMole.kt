package org.rsmod.content.bosses.giantmole

import jakarta.inject.Inject
import org.rsmod.api.player.dig.DigSpots
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Giant Mole (OSRS Wiki "Giant Mole", "Mole Hole", "Wyson the gardener"). Normal difficulty is the
 * cache's own stats (200 hp, max hit 21, crush, speed 4); drops come from drop_tables.tsv (Wiki).
 *
 * - Dig with a spade on a Falador Park mole hill to enter the Mole Hole; the rope at the south end
 *   leads back up. The instanced hill (25,000 coins) isn't built.
 * - The lair is dark: without a lit light source the player is bitten by bugs every few ticks.
 * - Between 5% and 50% health, every player hit that lands (a 0 counts; poison and splashes don't
 *   make a hit here) has a 1 in 4 chance to make her burrow to another part of the lair. Her dirt
 *   puts out open lights (candles, torches, oil lamps) of players next to her; lanterns are safe.
 * - Wyson trades each mole skin or claw (noted too) for a bird nest (72% Wyson seed nest, 20% ring,
 *   8% empty) and an immaculate mole skin for five.
 */
class GiantMoleScript
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val players: PlayerList,
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        DigSpots.register { digMoleHill() }
        // The toolkit owns the mole's one onNpcHit registration (a second one fails boot).
        BossHitHooks.register("mole_giant") {
            if (hit.isFromPlayer && hit.type != HitType.Typeless) {
                maybeBurrow(npc, hit.resolvePlayerSource(players))
            }
        }
        onPlayerSoftTimer(MoleTimers.lair_dark) { darkTick(player) }
        for (rope in listOf(MoleLocs.rope_01, MoleLocs.rope_02)) bindClimb(rope)
        val wyson = npcTypes[MoleNpcs.wyson]
        val talk = wyson.op.indexOfFirst { it?.trim().equals("Talk-to", ignoreCase = true) } + 1
        if (talk == 1 && !isNpcOpBound(MoleNpcs.wyson, 1)) {
            onOpNpc1(MoleNpcs.wyson) { talkWyson(it.npc) }
        }
    }

    /* Entry and exit */

    private suspend fun ProtectedAccess.digMoleHill(): Boolean {
        val here = player.coords
        if (MOLE_HILLS.none { it.level == here.level && it.chebyshevDistance(here) <= 1 }) return false
        mes("You fall through the hole...")
        telejumpNear(LAIR_LANDING, radius = 3)
        enteredLair(player)
        // Arena rules from specs/giant_mole.toml (reset when entering an empty lair, etc.).
        BossArenas.enter(player, "giant_mole")
        return true
    }

    private fun ScriptContext.bindClimb(rope: LocType) {
        val ops = locTypes[rope].op
        val op = ops.indexOfFirst { it?.trim()?.startsWith("Climb", ignoreCase = true) == true } + 1
        if (op == 0 || isLocOpBound(rope, op)) return
        when (op) {
            1 -> onOpLoc1(rope) { climbOut() }
            2 -> onOpLoc2(rope) { climbOut() }
            3 -> onOpLoc3(rope) { climbOut() }
        }
    }

    private fun ProtectedAccess.climbOut() {
        mes("You climb up the rope.")
        telejumpNear(PARK_EXIT, radius = 3)
        player.clearSoftTimer(MoleTimers.lair_dark)
    }

    /* Darkness */

    private fun enteredLair(player: Player) {
        if (!player.hasLight()) {
            player.mes("It's very dark down here. You can hear insects scuttling about...")
        }
        player.softTimer(MoleTimers.lair_dark, DARK_TICKS)
    }

    private fun darkTick(player: Player) {
        if (!inLair(player.coords)) {
            player.clearSoftTimer(MoleTimers.lair_dark)
            return
        }
        if (player.hasLight()) return
        player.mes("You are bitten by insects in the dark!")
        player.queueHit(delay = 1, type = HitType.Typeless, damage = random.of(1, 3))
    }

    private fun Player.hasLight(): Boolean =
        MoleObjs.lit_lights.any { light -> inv.objs.any { it.isType(light) } || worn.objs.any { it.isType(light) } }

    /* Burrowing */

    private fun maybeBurrow(npc: Npc, attacker: Player?) {
        val max = npc.baseHitpointsLvl.coerceAtLeast(1)
        val percent = npc.hitpoints * 100 / max
        if (npc.hitpoints <= 0 || percent < BURROW_MIN_PERCENT || percent > BURROW_MAX_PERCENT) return
        if (random.of(BURROW_CHANCE) != 0) return
        burrow(npc, attacker)
    }

    private fun burrow(npc: Npc, attacker: Player?) {
        npc.anim(MoleSeqs.burrow_down)
        // The dirt she throws puts out open lights next to her (lanterns are covered).
        for (player in players) {
            if (player.coords.level != npc.coords.level) continue
            if (npc.coords.chebyshevDistance(player.coords) > npc.type.size) continue
            if (extinguish(player)) {
                player.mes("Your light source has been extinguished by the mole's dirt!")
            }
        }
        attacker?.clearInteraction()
        val from = npc.coords
        val spots = BURROW_SPOTS.filter { it.chebyshevDistance(from) > BURROW_MIN_DISTANCE }
        val dest = spots[random.of(spots.size)]
        npc.resetMode()
        npc.telejump(collision, dest)
        npc.anim(MoleSeqs.burrow_up)
    }

    private fun extinguish(player: Player): Boolean {
        var changed = false
        for ((slot, obj) in player.inv.objs.withIndex()) {
            if (obj == null) continue
            val unlit = MoleObjs.open_lights.entries.firstOrNull { obj.isType(it.key) }?.value ?: continue
            player.inv[slot] = InvObj(unlit, obj.count)
            changed = true
        }
        return changed
    }

    /* Wyson */

    private suspend fun ProtectedAccess.talkWyson(npc: Npc) {
        val parts = moleParts()
        if (parts == 0) {
            startDialogue(npc) {
                chatNpc(neutral, "Those moles are ruining my park! If you bring me their skins or claws, I'll give you bird nests for them.")
            }
            return
        }
        var trade = false
        startDialogue(npc) {
            chatNpc(neutral, "Ooh, are those mole parts? I'll swap you a bird nest for each skin or claw, and five for an immaculate skin.")
            trade = choice2("Yes, trade them all.", true, "No thanks.", false)
        }
        if (trade) tradeMoleParts()
    }

    /** Nests owed for the mole parts in the inventory (noted ones too). */
    private fun ProtectedAccess.moleParts(): Int =
        MoleObjs.parts.sumOf { invTotal(inv, it) } + IMMACULATE_NESTS * invTotal(inv, MoleObjs.immaculate_skin)

    private fun ProtectedAccess.tradeMoleParts() {
        var given = 0
        for (part in MoleObjs.parts + MoleObjs.immaculate_skin) {
            val per = if (part === MoleObjs.immaculate_skin) IMMACULATE_NESTS else 1
            while (invTotal(inv, part) > 0 && inv.freeSpace() >= per) {
                invDel(inv, part, 1)
                repeat(per) { invAdd(inv, rollNest(), 1) }
                given += per
            }
        }
        if (given == 0) {
            mes("You need some free inventory space to take the bird nests.")
            return
        }
        mes("Wyson gives you $given bird ${if (given == 1) "nest" else "nests"}.")
        if (moleParts() > 0) mes("You need more inventory space to trade the rest.")
    }

    private fun rollNest(): ObjType {
        val roll = random.of(100)
        return when {
            roll < 72 -> MoleObjs.nest_seeds
            roll < 92 -> MoleObjs.nest_ring
            else -> MoleObjs.nest_empty
        }
    }

    private companion object {
        val MOLE_HILLS =
            listOf(
                CoordGrid(2984, 3387),
                CoordGrid(2987, 3387),
                CoordGrid(2989, 3378),
                CoordGrid(2996, 3377),
                CoordGrid(2999, 3375),
                CoordGrid(3005, 3376),
            )
        /** North end of the Mole Hole, where the mole hills lead. */
        val LAIR_LANDING = CoordGrid(1752, 5237)
        /** The lair rope leads up a well south of White Knights' Castle (fai_falador_well 2985,3314). */
        val PARK_EXIT = CoordGrid(2985, 3316)

        const val DARK_TICKS = 8
        const val BURROW_MIN_PERCENT = 5
        const val BURROW_MAX_PERCENT = 50
        const val BURROW_CHANCE = 4
        const val BURROW_MIN_DISTANCE = 10
        const val IMMACULATE_NESTS = 5

        /** Dug-up soil patches across the lair (mole_dugupsoil locs): where she surfaces. */
        val BURROW_SPOTS =
            listOf(
                CoordGrid(1760, 5164),
                CoordGrid(1777, 5237),
                CoordGrid(1752, 5234),
                CoordGrid(1737, 5195),
                CoordGrid(1744, 5195),
                CoordGrid(1777, 5157),
                CoordGrid(1753, 5209),
                CoordGrid(1737, 5180),
                CoordGrid(1771, 5233),
                CoordGrid(1777, 5212),
                CoordGrid(1779, 5226),
                CoordGrid(1776, 5184),
            )

        fun inLair(coords: CoordGrid): Boolean =
            coords.level == 0 && coords.x in 1728..1791 && coords.z in 5120..5247
    }
}

/** The Giant Mole's spawn (the Wiki spawn generator excludes bosses). */
object GiantMoleSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<GiantMoleSpawns>("spawns.toml")
    }
}

internal object MoleNpcs : NpcReferences() {
    val giant_mole = find("mole_giant")
    val wyson = find("wyson")
}

internal object MoleLocs : LocReferences() {
    val rope_01 = find("mole_rope_01")
    val rope_02 = find("mole_rope_02")
}

internal object MoleSeqs : SeqReferences() {
    val burrow_down = find("mole_burrow_down")
    val burrow_up = find("mole_burrow_up")
}

internal object MoleTimers : TimerReferences() {
    /** Custom timer (65730, world range): bug bites in the dark lair. */
    val lair_dark = find("mole_lair_dark")
}

internal object MoleObjs : ObjReferences() {
    val mole_skin = find("mole_skin")
    val mole_claw = find("mole_claw")
    val cert_mole_skin = find("cert_mole_skin")
    val cert_mole_claw = find("cert_mole_claw")
    val immaculate_skin = find("immaculate_mole_skin")
    val parts = listOf(mole_skin, mole_claw, cert_mole_skin, cert_mole_claw)

    val nest_seeds = find("bird_nest_decentseeds_jan2019")
    val nest_ring = find("bird_nest_ring")
    val nest_empty = find("bird_nest_empty")

    private val lit_candle = find("lit_candle")
    private val lit_black_candle = find("lit_black_candle")
    private val torch_lit = find("torch_lit")
    private val oil_lamp_lit = find("oil_lamp_lit")

    /** Open lights her dirt puts out, to their unlit form. */
    val open_lights: Map<ObjType, ObjType> =
        mapOf(
            lit_candle to find("unlit_candle"),
            lit_black_candle to find("unlit_black_candle"),
            torch_lit to find("torch_unlit"),
            oil_lamp_lit to find("oil_lamp_unlit"),
        )

    /** Lit light sources (Wiki "Light source"), held or worn. */
    val lit_lights: List<ObjType> =
        listOf(
            lit_candle,
            lit_black_candle,
            torch_lit,
            oil_lamp_lit,
            find("candle_lantern_lit"),
            find("candle_lantern_black_lit"),
            find("oil_lantern_lit"),
            find("bullseye_lantern_lit"),
            find("tog_sapphire_lantern_lit"),
            find("cave_goblin_mining_helmet_lit"),
        )
}
