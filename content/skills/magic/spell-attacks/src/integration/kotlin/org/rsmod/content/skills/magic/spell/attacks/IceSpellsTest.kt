package org.rsmod.content.skills.magic.spell.attacks

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.npcs.OpNpcT
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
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
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.category.CategoryTypeList
import org.rsmod.game.type.clientscript.ClientScriptTypeList
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.gameval.GameValNameMap
import org.rsmod.game.type.headbar.HeadbarTypeList
import org.rsmod.game.type.hitmark.HitmarkTypeList
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.jingle.JingleTypeList
import org.rsmod.game.type.midi.MidiTypeList
import org.rsmod.game.type.model.ModelTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.spot.SpotanimTypeList
import org.rsmod.game.type.varnbit.VarnBitTypeList
import org.rsmod.game.type.walktrig.WalkTriggerTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The four Ancient Magicks ice spells through the client's real cast path (spellbook overlay open,
 * an OpNpcT on `magic_spellbook:ice_*` handled by the real [OpNpcTHandler]), with the ancient
 * spellbook varbit set. Before [IceSpells] was bound in [SpellAttacksModule] they were never in the
 * SpellAttackRegistry and a cast did nothing, so "a [SpellHitEvent] is published for the matching
 * spell" is the registration regression guard.
 *
 * Freeze is only applied to player targets (npcs just take the hit), so it is not asserted on the
 * cow. The accuracy roll can splash (no [SpellHitEvent] by design), so each test recasts, one cast
 * per attack window, until a hit lands.
 */
@Execution(ExecutionMode.SAME_THREAD)
class IceSpellsTest {
    class Deps @Inject constructor(val opNpcT: OpNpcTHandler)

    @Test
    fun GameTestState.`ice rush lands a hit with xp and uses runes`() =
        ice("ice_rush", objs.spell_ice_rush, RUSH_COST)

    @Test
    fun GameTestState.`ice burst lands a hit with xp and uses runes`() =
        ice("ice_burst", objs.spell_ice_burst, BURST_COST)

    @Test
    fun GameTestState.`ice blitz lands a hit with xp and uses runes`() =
        ice("ice_blitz", objs.spell_ice_blitz, BLITZ_COST)

    @Test
    fun GameTestState.`ice barrage lands a hit with xp and uses runes`() =
        ice("ice_barrage", objs.spell_ice_barrage, BARRAGE_COST)

    private fun GameTestState.ice(name: String, spellObj: ObjType, cost: Map<String, Int>) =
        runSpellTest { deps ->
            castUntilHit(deps, spellButton("magic_spellbook:$name"), npcType("cow"), spellObj, cost)
        }

    private fun GameTestScope.castUntilHit(
        deps: Deps,
        button: UnpackedComponentType,
        cowType: UnpackedNpcType,
        spellObj: ObjType,
        cost: Map<String, Int>,
    ) {
        val componentName = button.internalName
        assertTrue(button.hasEvent(IfEvent.TgtNpc)) { "$componentName has no TgtNpc event" }
        prepare()
        val cow = spawn(cowType)
        val hits = ArrayList<Npc>()
        eventBus.subscribeUnbound(SpellHitEvent::class.java) {
            if (spell.id == spellObj.id && caster === player) {
                (target as? Npc)?.let { hits += it }
            }
        }
        val xpBefore = player.statMap.getXP(stats.magic)
        val runesBefore = RUNES.associateWith { player.inv.count(obj(it)) }

        val messages = ArrayList<String>()
        var attempts = 0
        while (hits.isEmpty() && attempts < MAX_ATTEMPTS) {
            attempts++
            cast(deps, button, cow)
            // One cast per attack window.
            repeat(CAST_WINDOW) {
                messages += messages()
                if (hits.isEmpty()) advance()
            }
        }

        assertTrue(hits.isNotEmpty()) {
            "No SpellHitEvent for $componentName in $attempts casts; messages=$messages"
        }
        assertTrue(hits.all { it === cow })
        assertTrue(player.statMap.getXP(stats.magic) > xpBefore) { "No magic xp gained" }
        // Exact Wiki cost per cast, one cast per attempt: a double charge or a missing rune shows
        // as a wrong delta.
        for (rune in RUNES) {
            val used = runesBefore.getValue(rune) - player.inv.count(obj(rune))
            assertEquals((cost[rune] ?: 0) * attempts, used) { "$componentName: $rune used over $attempts cast(s)" }
        }
        println("ICE: $componentName hit after $attempts cast(s), cow hp=${cow.hitpoints}")
    }

    private fun GameTestScope.prepare() {
        allocZoneCollision(OPEN_FROM)
        player.clearInv()
        // Runes are free by default (Feature.InfiniteRunes); this test pins their use.
        player.setFeature(Feature.InfiniteRunes, false)
        // Ancient Magicks: the ice spells are not castable from the standard book.
        VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Ancients.varValue)
        for (stat in listOf(stats.magic, stats.hitpoints)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        for ((slot, rune) in RUNES.withIndex()) {
            player.inv[slot] = InvObj(obj(rune), RUNE_SUPPLY)
        }
        player.teleport(OPEN_FROM)
        advance(ticks = 2)
        client.clearOutgoing()
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
        }
        advance()
        // Past the active-combat delay: on a fresh world every combat clock still reads "in combat"
        // ("I'm already under attack."), same as the bot server test.
        advance(ticks = WORLD_WARMUP_TICKS)
    }

    private fun GameTestScope.spawn(type: UnpackedNpcType): Npc =
        spawnNpc(OPEN_FROM.translateX(3), type)

    private fun GameTestState.npcType(internalName: String): UnpackedNpcType =
        cacheTypes.npcs.values.first { it.internalName == internalName }

    private fun GameTestScope.cast(deps: Deps, comp: UnpackedComponentType, npc: Npc) {
        client.clearOutgoing()
        val message = OpNpcT(npc.slotId, false, CombinedId(comp.interfaceId, comp.component), -1, -1)
        client.queue(deps.opNpcT, message)
        advance()
    }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    private fun GameTestScope.totalRunes(): Int = RUNES.sumOf { player.inv.count(obj(it)) }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.spellButton(name: String): UnpackedComponentType =
        cacheTypes.components.values.first { it.internalName == name }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, SpellTestModule, *scripts()) { body(it) }

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<KClass<out PluginScript>> {
        val internal =
            INTERNAL_SCRIPTS.map { (Class.forName(it) as Class<out PluginScript>).kotlin }
        val runes =
            listOf(
                ComboRuneScript::class,
                CompactRuneScript::class,
                FakeRuneScript::class,
                StaffSubstituteScript::class,
                RuneSubstituteScript::class,
                UnlimitedRuneScript::class,
            )
        return (internal + runes).toTypedArray()
    }

    /**
     * The live server's spell, rune and combat bindings. The combat modules and scripts are
     * internal to their projects, so they are created by name.
     */
    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            install(TypeListModule)
            install(MagicSpellModule())
            install(SpellAttacksModule())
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
        /** Every rune any ice spell can need (chaos/death/water for rush+burst, blood too for blitz+barrage). */
        val RUNES = listOf("chaosrune", "deathrune", "waterrune", "bloodrune")

        /** Wiki Ice Rush / Burst / Blitz / Barrage rune costs (OSRS Wiki spell pages, fetched 2026-12-14). */
        val RUSH_COST = mapOf("waterrune" to 2, "chaosrune" to 2, "deathrune" to 2)
        val BURST_COST = mapOf("waterrune" to 4, "chaosrune" to 4, "deathrune" to 2)
        val BLITZ_COST = mapOf("waterrune" to 3, "bloodrune" to 2, "deathrune" to 2)
        val BARRAGE_COST = mapOf("waterrune" to 6, "bloodrune" to 2, "deathrune" to 4)
        const val RUNE_SUPPLY = 200
        /** Ticks past the active-combat delay (a fresh world reads "already under attack"). */
        const val WORLD_WARMUP_TICKS = 20
        const val MAX_ATTEMPTS = 20
        const val CAST_WINDOW = 6

        /** An empty zone off the map: nothing in the way of a 3-tile cast. */
        val OPEN_FROM = CoordGrid(1609, 1610, 0)

        /** Same module set the quest playthrough runner's `combat = true` world loads. */
        val INTERNAL_MODULES =
            listOf(
                "org.rsmod.api.spells.attack.SpellAttackModule",
                "org.rsmod.api.combat.weapon.WeaponModule",
                "org.rsmod.api.combat.CombatModule",
                "org.rsmod.api.specials.SpecialAttackModule",
                "org.rsmod.content.other.special.attacks.SpecialAttackModule",
            )

        /** The registry fill and the PvN combat chain (see the quest runner's CombatScripts). */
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
