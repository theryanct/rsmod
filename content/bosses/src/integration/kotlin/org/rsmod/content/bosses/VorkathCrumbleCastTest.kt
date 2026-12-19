package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.npcs.OpNpcT
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.net.rsprot.handlers.OpNpcTHandler
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vorkath.VorkathFight
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.Hit
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.category.CategoryTypeList
import org.rsmod.game.type.clientscript.ClientScriptTypeList
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.gameval.GameValNameMap
import org.rsmod.game.type.headbar.HeadbarTypeList
import org.rsmod.game.type.hitmark.HitmarkTypeList
import org.rsmod.game.type.jingle.JingleTypeList
import org.rsmod.game.type.midi.MidiTypeList
import org.rsmod.game.type.model.ModelTypeList
import org.rsmod.game.type.spot.SpotanimTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varnbit.VarnBitTypeList
import org.rsmod.game.type.walktrig.WalkTriggerTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Vorkath's zombified spawn against the real Crumble Undead cast: the client's OpNpcT packet on
 * `magic_spellbook:crumble_undead`, the real PvN combat (his crater is single-way combat) and the
 * real spell. Wiki "Zombified Spawn": the spell is "guaranteed to instantly kill it".
 *
 * The world wiring follows CrumbleUndeadTest (content/skills/magic/spell-attacks).
 */
@Execution(ExecutionMode.SAME_THREAD)
class VorkathCrumbleCastTest {
    class Deps @Inject constructor(val varbits: VarBitTypeList, val opNpcT: OpNpcTHandler)

    @Test
    fun GameTestState.`one crumble undead cast kills the zombified spawn before it arrives (stage set by hand)`() =
        runCastTest { deps, crumble ->
            val boss = wake(deps)
            val spawn = zombiePhase(boss)
            assertTrue(spawn.hitpoints > SPELL_MAX) { "the spawn has ${spawn.hitpoints} hp: a plain hit could kill it" }

            val messages = cast(deps, crumble, spawn)
            for (tick in 1..KILL_TICKS) {
                if (spawn.hitpoints <= 0 || VorkathFight.phase(boss) != "zombie") break
                messages += step()
            }

            assertTrue(messages.none { it == UNDER_ATTACK }) { "the cast on the spawn was refused: $messages; ${state(boss)}" }
            // An exploding spawn is removed with its health left, so this is the spell's kill.
            assertTrue(spawn.hitpoints <= 0) { "one cast left the spawn at ${spawn.hitpoints} hp; messages=$messages; ${state(boss)}" }
        }

    /**
     * The cast queues one hit, for all of the spawn's health, and pays for that damage: 24.5 for the
     * cast, then 2 Magic and 1.33 Hitpoints xp per damage (Wiki "Magic", "Combat"; the spawn's page
     * gives it no xp bonus). Paying for the spell's own 0-15 roll would be too little.
     */
    @Test
    fun GameTestState.`the cast that kills the spawn is one hit and pays xp for all its health (stage set by hand)`() =
        runCastTest { deps, crumble ->
            val boss = wake(deps)
            val spawn = zombiePhase(boss)
            // AiSpawnScript (not loaded here) sets this at spawn.
            spawn.combatXpMultiplier = 1000
            val health = spawn.hitpoints
            assertTrue(health == SPAWN_HEALTH) { "the spawn has $health hp, not the Wiki's $SPAWN_HEALTH" }

            val (hits, gained) = castOnce(deps, crumble, spawn)

            assertTrue(hits == listOf(health)) { "hits queued on the spawn: $hits; ${state(boss)}" }
            assertTrue(spawn.hitpoints <= 0) { "the hit left the spawn at ${spawn.hitpoints} hp; ${state(boss)}" }
            assertTrue(gained == xpFor(health)) { "fine Magic and Hitpoints xp $gained, expected ${xpFor(health)} for $health damage" }
        }

    /** The same on an undead npc no script watches: one hit for the spell's roll, paid once. */
    @Test
    fun GameTestState.`a cast on an ordinary undead npc is one hit and pays xp once (stage set by hand)`() =
        runCastTest { deps, crumble ->
            prepare(deps)
            val zombie = spawnNpc(player.coords.translate(0, 3), npcTypes.values.first { it.internalName == "zombie_unarmed" })
            zombie.baseHitpointsLvl = 500
            zombie.hitpoints = 500
            zombie.combatXpMultiplier = 1000
            // The zombie fights back: no punch from the player may join the cast's hit.
            VarPlayerIntMapSetter.set(player, varps.option_nodef, 1)
            // Every roll pinned: the cast lands and deals 5 (castOnce drops the rest).
            repeat(PINS) { random.next = ROLL }
            val (hits, gained) = castOnce(deps, crumble, zombie)

            assertTrue(hits == listOf(ROLL)) { "hits queued on the zombie: $hits" }
            assertTrue(zombie.hitpoints == 500 - ROLL) { "the zombie has ${zombie.hitpoints} of 500 hp after one hit of $ROLL" }
            assertTrue(gained == xpFor(ROLL)) { "fine Magic and Hitpoints xp $gained, expected ${xpFor(ROLL)} for $ROLL damage" }
        }

    @Test
    fun GameTestState.`vorkath can be attacked again once the spawn is dead (stage set by hand)`() =
        runCastTest { deps, crumble ->
            val boss = wake(deps)
            val spawn = zombiePhase(boss)
            cast(deps, crumble, spawn)
            for (tick in 1..PHASE_TICKS) {
                if (VorkathFight.phase(boss) == "none") break
                step()
            }
            assertTrue(VorkathFight.phase(boss) == "none") { "the phase never ended; ${state(boss)}" }
            // Held off, so his own next attack cannot repair a wrong attacker mark.
            boss.actionDelay = mapClock.cycle + QUIET
            while (player.actionDelay > mapClock.cycle) step()

            val messages = cast(deps, crumble, boss)
            if (player.actionDelay <= mapClock.cycle) messages += step()
            assertTrue(messages.none { it == UNDER_ATTACK }) { "the cast on Vorkath was refused: $messages; ${state(boss)}" }
            assertTrue(player.actionDelay > mapClock.cycle) { "no cast on Vorkath went off; messages=$messages; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`any other undead npc is still refused while vorkath fights the player (stage set by hand)`() =
        runCastTest { deps, crumble ->
            val boss = wake(deps)
            zombiePhase(boss)
            val other = spawnNpc(player.coords.translate(0, 3), npcTypes.values.first { it.internalName == "zombie_unarmed" })
            val hp = other.hitpoints
            val messages = cast(deps, crumble, other)
            messages += step()
            assertTrue(UNDER_ATTACK in messages) { "the cast on another npc was not refused: $messages; ${state(boss)}" }
            assertTrue(other.hitpoints == hp) { "the other npc was hurt ($hp -> ${other.hitpoints})" }
        }

    /** Arms the zombie special and runs to the first tick its spawn exists. */
    private fun GameTestScope.zombiePhase(boss: Npc): Npc {
        VorkathFight.arm(boss, acid = false)
        repeat(SPECIAL_TICKS) {
            VorkathFight.spawn(boss)?.let { return it }
            step()
        }
        return VorkathFight.spawn(boss) ?: error("no zombie phase; ${state(boss)}")
    }

    /** One cast, run until it has landed: every hit it queued on [npc], and the fine Magic and Hitpoints xp. */
    private fun GameTestScope.castOnce(deps: Deps, crumble: UnpackedComponentType, npc: Npc): Pair<List<Int>, Pair<Int, Int>> {
        val magic = player.statMap.getFineXP(stats.magic)
        val hitpoints = player.statMap.getFineXP(stats.hitpoints)
        val hits = ArrayList<Hit>()
        cast(deps, crumble, npc)
        for (tick in 1..KILL_TICKS) {
            hits += queuedHits(npc).filter { queued -> hits.none { it === queued } }
            // The cast has made its rolls: what the npc does next rolls for itself.
            if (hits.isNotEmpty()) random.clearQueued()
            if (npc.hitpoints <= 0) break
            step()
        }
        val xp = player.statMap.getFineXP(stats.magic) - magic to player.statMap.getFineXP(stats.hitpoints) - hitpoints
        return hits.map { it.damage } to xp
    }

    /** Fine xp (xp x 10, floored) for one cast that deals [damage]. */
    private fun xpFor(damage: Int): Pair<Int, Int> = CAST_FINE_XP + damage * 20 to damage * 133 / 10

    private fun queuedHits(npc: Npc): List<Hit> {
        val queue = npc.queueList.iterator() ?: return emptyList()
        return buildList { while (queue.hasNext()) (queue.next().args as? Hit)?.let { add(it) } }
    }

    /** One tick with the player topped up; returns the messages sent in it. */
    private fun GameTestScope.step(): List<String> {
        client.clearOutgoing()
        player.setCurrentLevel(stats.hitpoints, LEVEL)
        advance(ticks = 1)
        return client.filterIsInstance<MessageGame>().map { it.message }
    }

    private fun GameTestScope.cast(deps: Deps, comp: UnpackedComponentType, npc: Npc): MutableList<String> {
        client.queue(deps.opNpcT, OpNpcT(npc.slotId, false, CombinedId(comp.interfaceId, comp.component), -1, -1))
        return step().toMutableList()
    }

    /** The player ready to cast, past the first ticks that read "in combat". */
    private fun GameTestScope.prepare(deps: Deps) {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.magic, stats.hitpoints)) {
            player.setBaseLevel(stat, LEVEL)
            player.setCurrentLevel(stat, LEVEL)
        }
        VarPlayerIntMapSetter.set(player, deps.varbits.values.first { it.internalName == "ds2" }, DS2_COMPLETE)
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
        }
        // A fresh world's combat clocks read "in combat" for the first ticks.
        advance(ticks = WORLD_WARMUP_TICKS)
    }

    /** A woken Vorkath; every warm-up is before the Poke, so the fight itself is not waited out. */
    private fun GameTestScope.wake(deps: Deps): Npc {
        prepare(deps)
        val type = npcTypes.values.first { it.internalName == "vorkath_sleeping" }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        when (type.op.indexOfFirst { !it.isNullOrBlank() } + 1) {
            1 -> player.opNpc1(boss)
            2 -> player.opNpc2(boss)
            3 -> player.opNpc3(boss)
            4 -> player.opNpc4(boss)
            5 -> player.opNpc5(boss)
            else -> error("vorkath_sleeping has no op")
        }
        advanceUntil({ boss.visType.internalName == "vorkath" }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss ${boss.visType.internalName} hp=${boss.hitpoints} at ${boss.coords}; " +
            "phase ${VorkathFight.phase(boss)}, spawn ${VorkathFight.spawn(boss)?.let { "${it.hitpoints} hp at ${it.coords}" }}"

    private fun GameTestState.runCastTest(body: GameTestScope.(Deps, UnpackedComponentType) -> Unit) {
        val crumble = cacheTypes.components.values.first { it.internalName == "magic_spellbook:crumble_undead" }
        runInjectedGameTest(Deps::class, CastModule, *scripts()) { body(it, crumble) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<KClass<out PluginScript>> {
        val internal = INTERNAL_SCRIPTS.map { (Class.forName(it) as Class<out PluginScript>).kotlin }
        val visible =
            listOf(
                ComboRuneScript::class,
                CompactRuneScript::class,
                FakeRuneScript::class,
                StaffSubstituteScript::class,
                RuneSubstituteScript::class,
                UnlimitedRuneScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                VorkathScript::class,
            )
        return (internal + visible).toTypedArray()
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    /** The live server's spell, rune and combat bindings; the internal modules are created by name. */
    private object CastModule : AbstractModule() {
        override fun configure() {
            install(TypeListModule)
            install(MagicSpellModule())
            install(PrayerModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
            for (name in INTERNAL_MODULES) {
                val ctor = Class.forName(name).getDeclaredConstructor()
                ctor.isAccessible = true
                install(ctor.newInstance() as AbstractModule)
            }
        }
    }

    private object TypeListModule : AbstractModule() {
        @Provides fun spotanims(map: TypeListMap): SpotanimTypeList = map.spotanims

        @Provides fun jingles(map: TypeListMap): JingleTypeList = map.jingles

        @Provides fun walkTriggers(map: TypeListMap): WalkTriggerTypeList = map.walkTriggers

        @Provides fun varnbits(map: TypeListMap): VarnBitTypeList = map.varnbits

        @Provides fun headbars(map: TypeListMap): HeadbarTypeList = map.headbars

        @Provides fun hitmarks(map: TypeListMap): HitmarkTypeList = map.hitmarks

        @Provides fun categories(map: TypeListMap): CategoryTypeList = map.categories

        @Provides fun midis(map: TypeListMap): MidiTypeList = map.midis

        @Provides fun models(map: TypeListMap): ModelTypeList = map.models

        @Provides fun gameVals(map: TypeListMap): GameValNameMap = map.gameVals

        @Provides fun clientscripts(map: TypeListMap): ClientScriptTypeList = map.clientscripts
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val UNDER_ATTACK = "I'm already under attack."
        const val DS2_COMPLETE = 215
        const val LEVEL = 99
        const val GAP = 3
        /** Wiki: Crumble Undead's own max hit, far under the spawn's 38 hp. */
        const val SPELL_MAX = 15
        /** Wiki "Zombified Spawn", post-quest. */
        const val SPAWN_HEALTH = 38
        /** Wiki "Crumble Undead" `exp = 24.5`, in fine xp (xp x 10). */
        const val CAST_FINE_XP = 245
        const val ROLL = 5
        const val PINS = 64
        const val WORLD_WARMUP_TICKS = 20
        const val SPECIAL_TICKS = 60
        const val KILL_TICKS = 8
        const val PHASE_TICKS = 100
        const val QUIET = 100

        val INTERNAL_MODULES =
            listOf(
                "org.rsmod.content.skills.magic.spell.attacks.SpellAttacksModule",
                "org.rsmod.api.spells.attack.SpellAttackModule",
                "org.rsmod.api.combat.weapon.WeaponModule",
                "org.rsmod.api.combat.CombatModule",
                "org.rsmod.api.specials.SpecialAttackModule",
                "org.rsmod.content.other.special.attacks.SpecialAttackModule",
            )

        val INTERNAL_SCRIPTS =
            listOf(
                "org.rsmod.api.spells.attack.scripts.SpellAttackScript",
                "org.rsmod.api.combat.scripts.PvNCombatScript",
                "org.rsmod.api.combat.scripts.NvPCombatScript",
                "org.rsmod.api.combat.scripts.NpcRetaliateScript",
                "org.rsmod.api.combat.scripts.PlayerRetaliateScript",
                "org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript",
                "org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript",
                "org.rsmod.api.specials.scripts.SpecialAttackScript",
                "org.rsmod.api.specials.scripts.SpecialEnergyScript",
                "org.rsmod.content.interfaces.combat.tab.CombatTabScript",
                "org.rsmod.api.hit.plugin.PlayerHitScript",
                "org.rsmod.api.hit.plugin.NpcHitScript",
                "org.rsmod.api.death.plugin.NpcDeathScript",
            )
    }
}
