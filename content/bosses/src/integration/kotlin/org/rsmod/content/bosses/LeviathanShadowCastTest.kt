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
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.net.rsprot.handlers.OpNpcTHandler
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.events.SpellHitEvent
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
import org.rsmod.content.bosses.leviathan.LeviathanScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.content.skills.magic.spell.attacks.SpellAttacksModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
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
import org.rsmod.game.type.varnbit.VarnBitTypeList
import org.rsmod.game.type.walktrig.WalkTriggerTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Leviathan stunned by a real Shadow Rush: the client's cast (spellbook open, an OpNpcT on
 * `magic_spellbook:shadow_rush` through the real [OpNpcTHandler]), the live spell and combat bindings, its arena and
 * its script. Wiki "The Leviathan": "Shadow spells will stun the Leviathan". Cast from the west of the pool, it is
 * stunned with its back to the east. (Its stun rules on queued hits: LeviathanFightTest.)
 */
@Execution(ExecutionMode.SAME_THREAD)
class LeviathanShadowCastTest {
    class Deps @Inject constructor(val opNpcT: OpNpcTHandler, val npcs: NpcList)

    @Test
    fun GameTestState.`a real shadow rush stuns it with its back to the far side`() =
        runInjectedGameTest(Deps::class, CastModule, *scripts()) { deps ->
            val boss = enter(deps)
            val fight = checkNotNull(script().fightOf(boss)) { "no fight" }
            val button = cacheTypes.components.values.first { it.internalName == "magic_spellbook:shadow_rush" }
            var landed = 0
            eventBus.subscribeUnbound(SpellHitEvent::class.java) {
                if (spell.id == objs.spell_shadow_rush.id && caster === player && target === boss) landed++
            }
            val messages = ArrayList<String>()
            var casts = 0
            while (fight.stunnedUntil < 0 && casts < MAX_CASTS) {
                casts++
                cast(deps, button, boss)
                repeat(CAST_WINDOW) {
                    topUp()
                    messages += client.filterIsInstance<MessageGame>().map { it.message }
                    if (fight.stunnedUntil < 0) advance()
                }
            }
            try {
                check(fight.stunnedUntil > 0) { "no stun in $casts casts ($landed landed); messages=$messages" }
                // "Shadow spells to stun the Leviathan (which will always succeed)": a splash stuns as well, so the first
                // cast does it, whether it landed or not.
                check(casts == 1) { "stunned only at cast $casts ($landed landed): a cast before it didn't stun" }
                check(fight.back == LeviathanScript.Side.East) { "cast from the west, its back is ${fight.back}" }
            } finally {
                // Its boulders' collision is shared with the next test (LeviathanFightTest.fightTest).
                script().end(fight)
            }
        }

    private fun script(): LeviathanScript = checkNotNull(LeviathanScript.live) { "the Leviathan's script isn't running" }

    private fun GameTestScope.topUp() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    /** In by the arena (on_entry spawns it), west of the pool, Ancient Magicks and the spellbook open. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        for (x in ARENA_ZONES_X) for (z in ARENA_ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.magic, stats.hitpoints)) {
            player.setBaseLevel(stat, PLAYER_HP)
            player.setCurrentLevel(stat, PLAYER_HP)
        }
        VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Ancients.varValue)
        // Past the active-combat delay on a fresh world ("I'm already under attack."), as the spell suite's tests.
        advance(ticks = WORLD_WARMUP_TICKS)
        player.placeAt(WEST)
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
        }
        BossArenas.enter(player, LeviathanScript.KEY)
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
                "no Leviathan spawned"
            }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        advance()
        return boss
    }

    private fun GameTestScope.cast(deps: Deps, comp: UnpackedComponentType, npc: Npc) {
        client.clearOutgoing()
        client.queue(deps.opNpcT, OpNpcT(npc.slotId, false, CombinedId(comp.interfaceId, comp.component), -1, -1))
        advance()
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<KClass<out PluginScript>> {
        val internal = INTERNAL_SCRIPTS.map { (Class.forName(it) as Class<out PluginScript>).kotlin }
        val own =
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
                BossArenaScript::class,
                BossMovesScript::class,
                LeviathanScript::class,
            )
        return (internal + own).toTypedArray()
    }

    /** The live server's spell, rune and combat bindings (the spell suite's), and the prayers. */
    private object CastModule : AbstractModule() {
        override fun configure() {
            install(TypeListModule)
            install(MagicSpellModule())
            install(SpellAttacksModule())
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
        const val MAIN = "leviathan"
        const val PLAYER_HP = 99
        const val WORLD_WARMUP_TICKS = 20
        const val MAX_CASTS = 20
        const val CAST_WINDOW = 6
        val ARENA_ZONES_X = listOf(2064, 2072, 2080, 2088)
        val ARENA_ZONES_Z = listOf(6360, 6368, 6376)
        /** West of the pool, off its edge (LeviathanFightTest's). */
        val WEST = CoordGrid(2073, 6372, 0)

        val INTERNAL_MODULES =
            listOf(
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
