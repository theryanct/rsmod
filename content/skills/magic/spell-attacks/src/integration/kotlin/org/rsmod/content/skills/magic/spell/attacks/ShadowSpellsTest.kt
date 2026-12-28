@file:OptIn(InternalApi::class)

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
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.net.rsprot.handlers.OpNpcTHandler
import org.rsmod.api.npc.owner.NpcOwners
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
import org.rsmod.game.area.AreaIndex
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
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * The four Ancient Magicks shadow spells ([ShadowSpells]) through the client's real cast path, as [IceSpellsTest]:
 * - each lands a hit with xp and uses its Wiki runes (a [SpellHitEvent] for that spell: before they were bound, a cast
 *   did nothing);
 * - a hit lowers the target's Attack by 10% (Rush) of its base, and a second hit doesn't lower it again;
 * - Barrage in multi-combat hits the npc beside its target too; in single combat only the target;
 * - on a large target, only the 3x3 centred on its south-west tile.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShadowSpellsTest {
    class Deps @Inject constructor(val opNpcT: OpNpcTHandler, val index: AreaIndex)

    @Test
    fun GameTestState.`shadow rush lands a hit with xp and uses runes`() =
        shadow("shadow_rush", objs.spell_shadow_rush, RUSH_COST)

    @Test
    fun GameTestState.`shadow burst lands a hit with xp and uses runes`() =
        shadow("shadow_burst", objs.spell_shadow_burst, BURST_COST)

    @Test
    fun GameTestState.`shadow blitz lands a hit with xp and uses runes`() =
        shadow("shadow_blitz", objs.spell_shadow_blitz, BLITZ_COST)

    @Test
    fun GameTestState.`shadow barrage lands a hit with xp and uses runes`() =
        shadow("shadow_barrage", objs.spell_shadow_barrage, BARRAGE_COST)

    @Test
    fun GameTestState.`shadow rush lowers attack by a tenth of its base, once`() =
        runSpellTest { deps ->
            prepare(OPEN_FROM)
            val cow = sturdy(spawnNpc(OPEN_FROM.translateX(3), npcType("cow")))
            cow.baseAttackLvl = DRAIN_BASE
            cow.attackLvl = DRAIN_BASE
            val button = spellButton("magic_spellbook:shadow_rush")
            hitOnce(deps, button, cow, objs.spell_shadow_rush)
            assertEquals(DRAIN_BASE - DRAIN_BASE * 10 / 100, cow.attackLvl) { "after one Shadow Rush" }
            hitOnce(deps, button, cow, objs.spell_shadow_rush)
            assertEquals(DRAIN_BASE - DRAIN_BASE * 10 / 100, cow.attackLvl) { "a second Shadow Rush lowered it again" }
        }

    @Test
    fun GameTestState.`shadow barrage hits the npc beside its target in multi-combat only`() =
        runSpellTest { deps ->
            deps.index.registerAll(ZoneKey.from(MULTI), listOf(areas.multiway.id.toShort()).iterator())
            prepare(MULTI)
            val target = sturdy(spawnNpc(MULTI.translateX(3), npcType("cow")))
            val beside = sturdy(spawnNpc(MULTI.translate(3, 1), npcType("cow")))
            val hit = hits(objs.spell_shadow_barrage)
            castUntil(deps, spellButton("magic_spellbook:shadow_barrage"), target) { target in hit && beside in hit }
            assertTrue(beside in hit) { "the npc beside the target wasn't hit in multi-combat: $hit" }
        }

    /** NpcOwners: an npc another player owns (the Warriors' Guild armour) is not one of the area's extra targets. */
    @Test
    fun GameTestState.`shadow barrage skips the npc beside its target that someone else owns`() =
        runSpellTest { deps ->
            deps.index.registerAll(ZoneKey.from(MULTI), listOf(areas.multiway.id.toShort()).iterator())
            prepare(MULTI)
            val target = sturdy(spawnNpc(MULTI.translateX(3), npcType("cow")))
            val owned = sturdy(spawnNpc(MULTI.translate(3, 1), npcType("cow")))
            val free = sturdy(spawnNpc(MULTI.translate(3, -1), npcType("cow")))
            val other = registerPlayer(MULTI.translate(6, 6))
            NpcOwners.claim(owned, other, "Not yours.")
            try {
                val hit = hits(objs.spell_shadow_barrage)
                castUntil(deps, spellButton("magic_spellbook:shadow_barrage"), target) { target in hit && free in hit }
                advance(ticks = CAST_WINDOW)
                assertTrue(owned !in hit) { "someone else's npc beside the target was hit: $hit" }
            } finally {
                NpcOwners.release(owned)
            }
        }

    /**
     * Wiki (Ancient Magicks, "Multicombat area"): the 3x3 is centred on the target's south-west tile, whatever its
     * size. Against a large target, an npc beside its east or north side is outside it; one beside its south-west tile
     * is inside.
     */
    @Test
    fun GameTestState.`shadow barrage on a large target hits the 3x3 round its south-west tile only`() =
        runSpellTest { deps ->
            deps.index.registerAll(ZoneKey.from(MULTI), listOf(areas.multiway.id.toShort()).iterator())
            prepare(MULTI)
            val big = npcType(LARGE_NPC)
            assertTrue(big.size >= 2) { "$LARGE_NPC is size ${big.size}: the test needs a large npc" }
            val at = MULTI.translateX(3)
            val target = sturdy(spawnNpc(at, big))
            val inside = sturdy(spawnNpc(at.translate(-1, 1), npcType("cow")))
            val east = sturdy(spawnNpc(at.translate(big.size, 0), npcType("cow")))
            val north = sturdy(spawnNpc(at.translate(0, big.size), npcType("cow")))
            val hit = hits(objs.spell_shadow_barrage)
            castUntil(deps, spellButton("magic_spellbook:shadow_barrage"), target) { target in hit && inside in hit }
            advance(ticks = CAST_WINDOW)
            assertTrue(east !in hit) { "the npc against the target's east side was hit" }
            assertTrue(north !in hit) { "the npc against the target's north side was hit" }
        }

    @Test
    fun GameTestState.`shadow barrage hits only its target in single combat`() =
        runSpellTest { deps ->
            prepare(OPEN_FROM)
            val target = sturdy(spawnNpc(OPEN_FROM.translateX(3), npcType("cow")))
            val beside = sturdy(spawnNpc(OPEN_FROM.translate(3, 1), npcType("cow")))
            val hit = hits(objs.spell_shadow_barrage)
            castUntil(deps, spellButton("magic_spellbook:shadow_barrage"), target) { target in hit }
            advance(ticks = CAST_WINDOW)
            assertTrue(beside !in hit) { "the npc beside the target was hit in single combat" }
        }

    private fun GameTestState.shadow(name: String, spellObj: ObjType, cost: Map<String, Int>) =
        runSpellTest { deps ->
            val button = spellButton("magic_spellbook:$name")
            assertTrue(button.hasEvent(IfEvent.TgtNpc)) { "$name has no TgtNpc event" }
            prepare(OPEN_FROM)
            val cow = sturdy(spawnNpc(OPEN_FROM.translateX(3), npcType("cow")))
            val hit = hits(spellObj)
            val xpBefore = player.statMap.getXP(stats.magic)
            val runesBefore = RUNES.associateWith { player.inv.count(obj(it)) }
            val attempts = castUntil(deps, button, cow) { hit.isNotEmpty() }
            assertTrue(hit.all { it === cow })
            assertTrue(player.statMap.getXP(stats.magic) > xpBefore) { "No magic xp gained" }
            for (rune in RUNES) {
                val used = runesBefore.getValue(rune) - player.inv.count(obj(rune))
                assertEquals((cost[rune] ?: 0) * attempts, used) { "$name: $rune used over $attempts cast(s)" }
            }
        }

    /** The npcs [spell] has landed on, as its [SpellHitEvent]s come. */
    private fun GameTestScope.hits(spell: ObjType): MutableList<Npc> {
        val out = ArrayList<Npc>()
        eventBus.subscribeUnbound(SpellHitEvent::class.java) {
            if (this.spell.id == spell.id && caster === player) (target as? Npc)?.let { out += it }
        }
        return out
    }

    /** One more landed hit of [spell] on [npc]. */
    private fun GameTestScope.hitOnce(deps: Deps, button: UnpackedComponentType, npc: Npc, spell: ObjType) {
        val hit = hits(spell)
        castUntil(deps, button, npc) { hit.isNotEmpty() }
        advance(ticks = LAND_TICKS)
    }

    /** Casts at [npc], one cast per attack window, until [done]; the casts it took. */
    private fun GameTestScope.castUntil(deps: Deps, button: UnpackedComponentType, npc: Npc, done: () -> Boolean): Int {
        val messages = ArrayList<String>()
        var attempts = 0
        while (!done() && attempts < MAX_ATTEMPTS) {
            attempts++
            client.clearOutgoing()
            client.queue(deps.opNpcT, OpNpcT(npc.slotId, false, CombinedId(button.interfaceId, button.component), -1, -1))
            advance()
            repeat(CAST_WINDOW) {
                messages += client.filterIsInstance<MessageGame>().map { it.message }
                if (!done()) advance()
            }
        }
        assertTrue(done()) { "${button.internalName}: not done in $attempts casts; messages=$messages" }
        return attempts
    }

    /** Hitpoints enough for every cast a test makes (a cow has 8). */
    private fun sturdy(npc: Npc): Npc {
        npc.baseHitpointsLvl = STURDY_HP
        npc.hitpoints = STURDY_HP
        return npc
    }

    private fun GameTestScope.prepare(at: CoordGrid) {
        allocZoneCollision(at)
        player.clearInv()
        // Runes are free by default (Feature.InfiniteRunes); this test pins their use.
        player.setFeature(Feature.InfiniteRunes, false)
        VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Ancients.varValue)
        for (stat in listOf(stats.magic, stats.hitpoints)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        for ((slot, rune) in RUNES.withIndex()) player.inv[slot] = InvObj(obj(rune), RUNE_SUPPLY)
        player.teleport(at)
        advance(ticks = 2)
        client.clearOutgoing()
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
        }
        advance()
        advance(ticks = WORLD_WARMUP_TICKS)
    }

    private fun GameTestState.npcType(internalName: String): UnpackedNpcType =
        cacheTypes.npcs.values.first { it.internalName == internalName }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.spellButton(name: String): UnpackedComponentType =
        cacheTypes.components.values.first { it.internalName == name }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, SpellTestModule, *scripts()) { body(it) }

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<KClass<out PluginScript>> {
        val internal = INTERNAL_SCRIPTS.map { (Class.forName(it) as Class<out PluginScript>).kotlin }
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
        val RUNES = listOf("airrune", "soulrune", "chaosrune", "deathrune", "bloodrune")

        /** Wiki Shadow Rush / Burst / Blitz / Barrage rune costs (the spell pages, fetched 2026-12-25). */
        val RUSH_COST = mapOf("soulrune" to 1, "deathrune" to 2, "chaosrune" to 2, "airrune" to 1)
        val BURST_COST = mapOf("soulrune" to 2, "chaosrune" to 4, "airrune" to 1, "deathrune" to 2)
        val BLITZ_COST = mapOf("soulrune" to 2, "bloodrune" to 2, "airrune" to 2, "deathrune" to 2)
        val BARRAGE_COST = mapOf("airrune" to 4, "soulrune" to 3, "bloodrune" to 2, "deathrune" to 4)
        /** A large npc with an Attack op (the size is checked in the test). */
        const val LARGE_NPC = "black_demon"
        const val RUNE_SUPPLY = 200
        const val DRAIN_BASE = 50
        const val STURDY_HP = 2000
        const val WORLD_WARMUP_TICKS = 20
        const val MAX_ATTEMPTS = 20
        const val CAST_WINDOW = 6
        /** A landed hit's delay from 3 tiles, with room. */
        const val LAND_TICKS = 3

        /** An empty zone off the map: nothing in the way of a 3-tile cast. */
        val OPEN_FROM = CoordGrid(1609, 1610, 0)
        /** A zone the multi-combat test registers as multiway (SweepingMeleeSpecialTest's). */
        val MULTI = CoordGrid(3264, 3264, 0)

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
