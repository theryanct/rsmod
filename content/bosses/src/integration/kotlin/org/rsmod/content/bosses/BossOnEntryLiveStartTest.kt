package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.bryophyta.BryophytaScript
import org.rsmod.content.bosses.cerberus.CerberusScript
import org.rsmod.content.bosses.obor.OborScript
import org.rsmod.content.bosses.sarachnis.SarachnisScript
import org.rsmod.content.bosses.scurrius.ScurriusScript
import org.rsmod.content.bosses.skotizo.SkotizoScript
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.thermy.ThermyScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.toolkit.Bosses
import org.rsmod.content.bosses.wildbears.WildBearsScript
import org.rsmod.content.bosses.wildspiders.WildSpidersScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Every `spawn_mode = on_entry` boss (read from the specs, so a new one joins by itself) started as a player starts him
 * live, with nothing set on the boss by the test:
 * - the player uses the arena's own entry loc op (the spec's `entry.target` and first `entry.op`), and BossArenaScript
 *   spawns the boss (BossArena.spawnBoss: no spawnNpc, no BossArenas.adopt);
 * - one player.opNpc2, and he fights back: an attack of his lands or is attempted (NpcAttackHitEvent, a spec special
 *   fired, or the player loses Hitpoints);
 * - at 1 Hitpoint the player's attacks kill him: the kill counts (collection log kill count +1) and he drops something.
 * An entry with a `confirm` menu (Brutus's pen gate: "Release Brutus?") is entered with BossArenas.enter, the same
 * spawn; this test module can't answer a menu (no rsprot handlers here), and the row says so.
 * The only test-world settings: ObservedNpcInfo (the test client's npc info, not a game rule) and the player's levels.
 * Results come per boss in one failure message, so one red boss doesn't hide another.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossOnEntryLiveStartTest {
    class Deps @Inject constructor(val npcs: NpcList, val objRepo: ObjRepository, val varBitTypes: VarBitTypeList, val collision: CollisionFlagMap)

    @Test
    fun GameTestState.`every on-entry boss started by its own entry fights back, and his kill counts and drops`() {
        val specs = BossSpecLoader.loadAll().filter { it.arena.spawnMode == "on_entry" }
        check(specs.isNotEmpty()) { "no on_entry specs" }
        val rows = ArrayList<String>()
        for (spec in specs) {
            val result = runCatching { runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps -> liveStart(spec, deps) } }
            rows += "${spec.key}: " + (result.exceptionOrNull()?.let { "RED ${it.message?.take(ROW_CHARS)}" } ?: "green")
        }
        println("BossOnEntryLiveStartTest\n" + rows.joinToString("\n"))
        val red = rows.filter { "RED" in it }
        check(red.isEmpty()) { "${red.size} of ${rows.size} on-entry bosses red:\n" + rows.joinToString("\n") }
    }

    private fun GameTestScope.liveStart(spec: BossSpec, deps: Deps): String {
        val arena = spec.arena
        val spawn = checkNotNull(arena.spawn) { "no arena.spawn" }.let { CoordGrid(it.x, it.z, it.level) }
        val entryLand = land(arena.entry)
        // Outside: the exit's land when there is one, else a tile well away from the spawn.
        val outside = land(arena.exit) ?: spawn.translate(OUTSIDE_OFFSET, 0)
        for (c in listOfNotNull(spawn, entryLand, outside)) {
            for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(c.translate(dx, dz))
        }
        player.placeAt(outside)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.slayer, stats.ranged, stats.magic)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        meetRequirements(spec, deps)
        // Past isInPvpCombat's first ticks from clock 0 (ThermyFightTest's CLOCK_WARMUP).
        advance(ticks = WARMUP)
        BossSpecEngine.fired.clear()
        AttackRecorder.seen.clear()

        val how = enterByEntry(spec, deps)
        val boss =
            deps.npcs.firstOrNull { it.type.internalName == spec.npc.main && it.hitpoints > 0 }
                ?: error("entry ($how) spawned no ${spec.npc.main}; player at ${player.coords}; ${messages()}")
        check(BossArenas.isBoss(boss)) { "the spawned ${spec.npc.main} isn't the arena's boss" }
        boss.infoProtocol = ObservedNpcInfo
        val walkIn = walkInLoc(spec)
        if (walkIn != null) crossToHim(spec, walkIn)

        // One attack from the player; he must answer it.
        val hpBefore = player.hitpoints
        player.opNpc2(boss)
        val trace = ArrayList<String>()
        advanceUntil({
            if (trace.size < TRACE_TICKS) trace += "${player.coords.x},${player.coords.z} ${player.interaction?.javaClass?.simpleName} route=${player.routeDestination.toList().take(2).joinToString { "${it.x},${it.z}" }}"
            boss in AttackRecorder.seen || BossSpecEngine.fired.isNotEmpty() || player.hitpoints < hpBefore
        }, timeoutTicks = FIGHT_TICKS) {
            "he never fought back after one attack ($how); player by tick: ${trace.joinToString(" | ")}; " +
                "flags between: ${flagsBetween(deps, player.coords, boss.coords)}; ${state(boss)}"
        }

        // The kill: him at 1 Hitpoint, the player kept alive; it counts and drops.
        val kcName = Bosses.all.firstOrNull { spec.npc.main in it.npcs }?.kcName
        val kcBefore = kcName?.let { player.collectionLog.kills[it] } ?: 0
        var spot = boss.coords
        var ticks = 0
        while (boss.hitpoints > 0 && boss.isSlotAssigned && ticks < KILL_TICKS) {
            if (boss.hitpoints > 1) boss.hitpoints = 1
            player.setCurrentLevel(stats.hitpoints, 99)
            if (player.interaction == null) player.opNpc2(boss)
            spot = boss.coords
            advance(ticks = 1)
            ticks++
        }
        check(boss.hitpoints <= 0 || !boss.isSlotAssigned) { "not killed in $KILL_TICKS ticks at 1 hp; ${state(boss)}" }
        var dropped = emptySet<String>()
        var waited = 0
        while (dropped.isEmpty() && waited < DROP_TICKS) {
            advance(ticks = 1)
            waited++
            dropped = droppedNear(deps, spot) + droppedNear(deps, player.coords)
        }
        check(dropped.isNotEmpty()) { "no drop within $DROP_TICKS ticks near $spot or the player at ${player.coords}" }
        if (kcName != null) {
            val kc = player.collectionLog.kills[kcName] ?: 0
            check(kc == kcBefore + 1) { "kill count '$kcName' $kcBefore -> $kc; ${player.collectionLog.kills}" }
        } else {
            error("no BossDef names ${spec.npc.main}: no kill count to check")
        }
        return how
    }

    /** The entry loc's op, from beside it outside; a `confirm` menu goes through BossArenas.enter (see the class doc). */
    private fun GameTestScope.enterByEntry(spec: BossSpec, deps: Deps): String {
        val entry = spec.arena.entry
        if (entry["confirm"] != null) {
            // Beside his pen, where the gate is used from (the test map has no gate: see the class doc).
            val spawn = spec.arena.spawn!!.let { CoordGrid(it.x, it.z, it.level) }
            player.placeAt(spawn.translate(PEN_GAP, 0))
            advance(ticks = 1)
            BossArenas.enter(player, spec.key)
            advance(ticks = 2)
            return "BossArenas.enter (confirm menu), player $PEN_GAP tiles east of his spawn"
        }
        val name = targets(entry["target"]).firstOrNull() ?: error("entry has no target: $entry")
        val label = targets(entry["op"]).firstOrNull() ?: error("entry has no op: $entry")
        val type = findLocTypes { it.internalName == name }.firstOrNull() ?: error("no loc '$name'")
        val loc = placeMapLoc(player.coords.translate(1, 0), type)
        val op = type.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
        when (op) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("loc '$name' has no op '$label': ${type.op.toList()}")
        }
        val land = land(entry)
        val from = player.coords
        val spawned = { deps.npcs.any { it.type.internalName == spec.npc.main && it.hitpoints > 0 } }
        advanceUntil({ if (land != null) player.coords.chebyshev(land) <= 1 else spawned() }, timeoutTicks = ENTER_TICKS) {
            "'$label' on '$name' didn't lead in: at ${player.coords} (from $from) interaction=${player.interaction}; ${messages()}"
        }
        advance(ticks = 2)
        return "'$label' on $name"
    }

    /**
     * A lair whose entry lands the player in a safe zone they must cross to fight (Wiki Obor: "When the player first
     * enters Obor's lair, they will be in a safe zone, where they must climb down the rocks in order to fight him"):
     * the loc's op, as a player would, before the attack. CI 51214785554: from the entry land Obor's attacker stops at
     * the spiked fence (3091,9807; the rocks at 3091,9805-9806 on the map), as in the game.
     */
    private fun walkInLoc(spec: BossSpec): Triple<String, CoordGrid, String>? = WALK_IN[spec.key]

    private fun GameTestScope.crossToHim(spec: BossSpec, walkIn: Triple<String, CoordGrid, String>) {
        val (name, at, label) = walkIn
        // The injected test world has no map locs (CI 51216094667: none at $at), so the rocks are placed on their
        // cache tile (one of the four 1x1 placements of hillgiant_boss_climbingrocks, 3091-3092,9805-9806).
        val type = findLocTypes { it.internalName == name }.firstOrNull() ?: error("no loc '$name'")
        val bound = placeMapLoc(at, type)
        val op = type.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
        when (op) {
            1 -> player.opLoc1(bound)
            2 -> player.opLoc2(bound)
            3 -> player.opLoc3(bound)
            else -> error("$name has no op '$label': ${type.op.toList()}")
        }
        val from = player.coords
        advanceUntil({ player.coords != from && player.interaction == null }, timeoutTicks = ENTER_TICKS) {
            "${spec.key}: '$label' on $name at $at didn't take the player across: at ${player.coords}; ${messages()}"
        }
    }

    /** `requires`: a quest varbit at its value (a quest unlock stays; the test plays a player who has it). */
    private fun GameTestScope.meetRequirements(spec: BossSpec, deps: Deps) {
        val quest = spec.arena.requires["quest"] as? String ?: return
        val m = REQ.matchEntire(quest.trim()) ?: error("bad requires.quest '$quest'")
        val varbit = deps.varBitTypes.values.firstOrNull { it.internalName == m.groupValues[1] } ?: error("no varbit ${m.groupValues[1]}")
        VarPlayerIntMapSetter.set(player, varbit, m.groupValues[2].toInt())
    }

    /** Collision flags (hex) of each tile on the straight line from [from] to [to] (where a test-map block would show). */
    private fun flagsBetween(deps: Deps, from: CoordGrid, to: CoordGrid): String {
        val steps = maxOf(kotlin.math.abs(to.x - from.x), kotlin.math.abs(to.z - from.z)).coerceAtLeast(1)
        return (0..steps).joinToString(" ") { i ->
            val x = from.x + (to.x - from.x) * i / steps
            val z = from.z + (to.z - from.z) * i / steps
            "$x,$z=${Integer.toHexString(deps.collision[x, z, from.level])}"
        }
    }

    private fun land(t: Map<String, Any?>): CoordGrid? =
        (t["land"] as? List<*>)?.map { (it as Number).toInt() }?.let { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) }

    private fun targets(t: Any?): List<String> =
        when (t) {
            is String -> listOf(t)
            is List<*> -> t.map { it.toString() }
            else -> emptyList()
        }

    private fun CoordGrid.chebyshev(o: CoordGrid): Int =
        if (level != o.level) Int.MAX_VALUE else maxOf(kotlin.math.abs(x - o.x), kotlin.math.abs(z - o.z))

    private fun GameTestScope.droppedNear(deps: Deps, spot: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -DROP_RADIUS..DROP_RADIUS) for (dz in -DROP_RADIUS..DROP_RADIUS) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) objTypes[obj].internalName?.let(names::add)
        }
        return names
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} interaction=${player.interaction}; " +
            "boss hp=${boss.hitpoints} at ${boss.coords} mode=${boss.mode} interaction=${boss.interaction} " +
            "targetable=${boss.isTargetable} visible=${boss.isVisible} delayed=${boss.isDelayed} slot=${boss.isSlotAssigned}; " +
            "attacks=${AttackRecorder.seen.size} fired=${BossSpecEngine.fired}; ${messages()}"

    private fun GameTestScope.messages(): String =
        try {
            assertMessageSent("\u0000no such message")
            "messages: ?"
        } catch (e: AssertionError) {
            e.message.orEmpty().substringAfter("(messages=", "messages: ?").take(MESSAGE_CHARS)
        }

    /** Every npc attack on a player (landed or missed), from the combat scripts' NpcAttackHitEvent. */
    class AttackRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { seen += npc }
        }

        companion object {
            val seen: MutableList<Npc> = ArrayList()
        }
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val WARMUP = 10
        const val ENTER_TICKS = 20
        const val FIGHT_TICKS = 40
        const val KILL_TICKS = 80
        const val DROP_TICKS = 30
        const val TRACE_TICKS = 12
        const val DROP_RADIUS = 6
        const val OUTSIDE_OFFSET = 40
        const val PEN_GAP = 4
        const val MESSAGE_CHARS = 400
        const val ROW_CHARS = 3000
        /** Spec key -> the loc the player crosses after the entry, its tile and op (see [walkInLoc]). */
        val WALK_IN: Map<String, Triple<String, CoordGrid, String>> =
            mapOf("obor" to Triple("hillgiant_boss_climbingrocks", CoordGrid(3091, 9806, 0), "Climb"))
        val REQ = Regex("""(\w+)\s*>=\s*(\d+)""")

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        /** The combat scripts, the boss engine and arena, and every on-entry boss's own script (as the game boots them). */
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                CollectionLogScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                AttackRecorder::class,
                BryophytaScript::class,
                CerberusScript::class,
                OborScript::class,
                SarachnisScript::class,
                ScurriusScript::class,
                SkotizoScript::class,
                ThermyScript::class,
                WildBearsScript::class,
                WildSpidersScript::class,
            )
    }
}
