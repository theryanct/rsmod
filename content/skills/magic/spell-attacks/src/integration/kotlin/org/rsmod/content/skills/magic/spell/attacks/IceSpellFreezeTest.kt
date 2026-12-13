package org.rsmod.content.skills.magic.spell.attacks

import com.google.inject.AbstractModule
import com.google.inject.Module
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.freeze.freezeResistance
import org.rsmod.api.npc.freeze.freezeTicksLeft
import org.rsmod.api.npc.freeze.isFrozen
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.spells.attack.SpellAttackMap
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
import org.rsmod.content.skills.magic.spell.attacks.ancient.IceSpells
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.interact.InteractionNpcT
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Ice spells cast on npcs through the spellbook path (OpNpcT, the PvN combat script, the rune
 * checks, the spell attack), with the freeze lengths from each spell's Wiki page: 8/16/24/32 ticks.
 */
@Execution(ExecutionMode.SAME_THREAD)
class IceSpellFreezeTest {
    class Deps @Inject constructor(val registry: MagicSpellRegistry, val runeManager: MagicRuneManager)

    @Test
    fun GameTestState.`each ice spell freezes an npc for the length on its wiki page`() {
        val state = this
        for ((spell, ticks) in FREEZE_TICKS) {
            runInjectedGameTest(Deps::class, SpellFightModule, *SCRIPTS) { deps ->
                val npc = setUp(state)
                repeat(PINS) { random.next = 1 }
                cast(deps, spell, npc)
                advanceUntil({ npc.isFrozen() }, timeoutTicks = 10) { "$spell did not freeze the npc" }
                // The tick the freeze is first seen still shows its full length.
                assertTrue(npc.freezeTicksLeft() == ticks) {
                    "$spell: a $ticks-tick freeze, ${npc.freezeTicksLeft()} left"
                }
                random.clearQueued()
            }
        }
    }

    @Test
    fun GameTestState.`a splashed ice barrage does not freeze`() {
        val state = this
        runInjectedGameTest(Deps::class, SpellFightModule, *SCRIPTS) { deps ->
            val npc = setUp(state)
            random.next = MISS
            cast(deps, objs.spell_ice_barrage, npc)
            advance(ticks = 6)
            assertEquals(250, npc.hitpoints, "the barrage was meant to splash (no damage)")
            assertFalse(npc.isFrozen(), "a splash froze the npc")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`ice barrage on a freeze-immune npc does not freeze`() {
        val state = this
        runInjectedGameTest(Deps::class, SpellFightModule, *SCRIPTS) { deps ->
            val npc = setUp(state, npcName = "vampyre_snail")
            assertEquals(100, npc.freezeResistance, "Wiki Category:Monsters immune to freeze")
            repeat(PINS) { random.next = 1 }
            cast(deps, objs.spell_ice_barrage, npc)
            advance(ticks = 6)
            assertTrue(npc.hitpoints < 250) { "the barrage was meant to hit (it would have frozen a non-immune npc)" }
            assertFalse(npc.isFrozen(), "an immune npc was frozen")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`ice barrage on a 33 percent resistant npc freezes 21 ticks`() {
        val state = this
        runInjectedGameTest(Deps::class, SpellFightModule, *SCRIPTS) { deps ->
            val npc = setUp(state, npcName = "muspah")
            assertEquals(33, npc.freezeResistance, "Wiki Freeze: Phantom Muspah 33%")
            repeat(PINS) { random.next = 1 }
            cast(deps, objs.spell_ice_barrage, npc)
            advanceUntil({ npc.isFrozen() }, timeoutTicks = 10) { "the barrage did not freeze the npc" }
            assertTrue(npc.freezeTicksLeft() == 21) { "32 * 67% = 21 ticks, ${npc.freezeTicksLeft()} left" }
            random.clearQueued()
        }
    }

    private fun GameTestScope.cast(deps: Deps, spellObj: ObjType, npc: Npc) {
        val spell = checkNotNull(deps.registry.getObjSpell(spellObj)) { "no spell $spellObj" }
        val runes = spell.objReqs.filter { it.wornSlot == null }
        for (req in runes) player.inv.add(InvObj(req.obj, req.count * RUNE_CASTS))
        val runesBefore = runes.associate { it.obj to count(it.obj) }
        check(deps.runeManager.canCastSpell(player, spell)) {
            "can't cast ${spell.name}: book ${player.vars[varbits.spellbook]} vs ${spell.spellbook}, " +
                "magic ${player.magicLvl} vs ${spell.levelReq}, reqs ${spell.objReqs}"
        }
        player.castOnNpc(npc, spell.component)
        val interaction = player.interaction as? InteractionNpcT
        val triggers = "op=${interaction?.hasOpTrigger} ap=${interaction?.hasApTrigger}"
        // advance() clears the captured messages: collect them tick by tick for the failure text.
        val heard = mutableListOf<String>()
        var cast = false
        repeat(CAST_TICKS) {
            if (cast) return@repeat
            advance(ticks = 1)
            heard += client.mapOf<MessageGame, String> { it.message }
            cast = runesBefore.any { (obj, n) -> count(obj) < n }
        }
        check(cast) {
            "${spell.name} was never cast (runes unchanged; $triggers; messages $heard; " +
                "attack delay ${player.actionDelay}, clock ${player.currentMapClock})"
        }
    }

    private fun GameTestScope.count(obj: ObjType): Int = player.inv.filter { it.isType(obj) }.sumOf { it?.count ?: 0 }

    private fun Inventory.add(obj: InvObj) {
        val slot = indexOfFirst { it == null }
        check(slot >= 0) { "inventory full" }
        this[slot] = obj
    }

    private fun GameTestScope.setUp(state: GameTestState, npcName: String = "man"): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.magic, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        // Runes are really spent (the local InfiniteRunes toggle defaults on): a cast is seen by them.
        player.setFeature(Feature.InfiniteRunes, false)
        // Ancient Magicks (varbit spellbook: 1).
        VarPlayerIntMapSetter.set(player, varbits.spellbook, 1)
        // Past the singles-combat window from the clock's start ("I'm already under attack." at 7).
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == npcName }
        val npc = spawnNpc(player.coords.translate(-(type.size + 2), 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = 250
        npc.hitpoints = 250
        return npc
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object SpellFightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
            // The spell attack module is internal to api/spells.
            install(Class.forName("org.rsmod.api.spells.attack.SpellAttackModule").getDeclaredConstructor().let {
                it.isAccessible = true
                it.newInstance() as Module
            })
            Multibinder.newSetBinder(binder(), SpellAttackMap::class.java).addBinding().to(IceSpells::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val MISS = 9999
        const val PINS = 40
        const val RUNE_CASTS = 10
        const val CAST_TICKS = 6

        /** Each spell's Wiki page: "unable to move for {{ticks|N}}". */
        val FREEZE_TICKS =
            listOf(
                objs.spell_ice_rush to 8,
                objs.spell_ice_burst to 16,
                objs.spell_ice_blitz to 24,
                objs.spell_ice_barrage to 32,
            )

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NvPCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                script("org.rsmod.api.spells.attack.scripts.SpellAttackScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                ComboRuneScript::class,
                CompactRuneScript::class,
                FakeRuneScript::class,
                StaffSubstituteScript::class,
                RuneSubstituteScript::class,
                UnlimitedRuneScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
