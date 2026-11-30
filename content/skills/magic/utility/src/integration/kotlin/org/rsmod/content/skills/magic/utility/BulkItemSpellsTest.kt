package org.rsmod.content.skills.magic.utility

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.ui.IfOverlayButtonT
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
import org.rsmod.events.EventBus
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid

/**
 * Ryan's "Bulk item spells" (::features, default on, 2026-11-29): High Alchemy on a stack casts on
 * all of it (as many as the runes allow: xp and coins per cast) and Superheat Item smelts every ore
 * set; off is one cast, as in OSRS.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BulkItemSpellsTest {
    class Deps @Inject constructor()

    private class Cast(val bus: EventBus, val alch: Component, val superheat: Component, val inv: Component)

    @Test
    fun GameTestState.`bulk on alchs the whole stack`() = runSpellTest { cast ->
        prepare(bulk = true, infinite = false)
        repeat(GOLD) { player.inv[it] = InvObj(obj("gold_bar")) }
        player.inv[26] = InvObj(obj("firerune"), 5 * GOLD)
        player.inv[27] = InvObj(obj("naturerune"), GOLD)
        castOn(cast, cast.alch, 0, obj("gold_bar"))
        assertEquals(0, player.inv.count(obj("gold_bar")))
        assertEquals(GOLD * alchValue("gold_bar"), player.inv.count(obj("coins")))
        assertEquals(0, player.inv.count(obj("naturerune")))
    }

    @Test
    fun GameTestState.`bulk on stops when the runes run out`() = runSpellTest { cast ->
        prepare(bulk = true, infinite = false)
        repeat(GOLD) { player.inv[it] = InvObj(obj("gold_bar")) }
        player.inv[26] = InvObj(obj("firerune"), 5 * GOLD)
        player.inv[27] = InvObj(obj("naturerune"), 4)
        castOn(cast, cast.alch, 0, obj("gold_bar"))
        assertEquals(GOLD - 4, player.inv.count(obj("gold_bar")))
        assertEquals(4 * alchValue("gold_bar"), player.inv.count(obj("coins")))
    }

    @Test
    fun GameTestState.`bulk off is one cast`() = runSpellTest { cast ->
        prepare(bulk = false, infinite = false)
        repeat(GOLD) { player.inv[it] = InvObj(obj("gold_bar")) }
        player.inv[26] = InvObj(obj("firerune"), 5 * GOLD)
        player.inv[27] = InvObj(obj("naturerune"), GOLD)
        castOn(cast, cast.alch, 0, obj("gold_bar"))
        assertEquals(GOLD - 1, player.inv.count(obj("gold_bar")))
        assertEquals(alchValue("gold_bar"), player.inv.count(obj("coins")))
    }

    @Test
    fun GameTestState.`bulk superheat smelts every ore set`() = runSpellTest { cast ->
        prepare(bulk = true, infinite = false)
        repeat(ORES) { player.inv[it] = InvObj(obj("iron_ore")) }
        player.inv[26] = InvObj(obj("firerune"), 4 * ORES)
        player.inv[27] = InvObj(obj("naturerune"), ORES)
        castOn(cast, cast.superheat, 0, obj("iron_ore"))
        assertEquals(0, player.inv.count(obj("iron_ore")))
        assertEquals(ORES, player.inv.count(obj("iron_bar")))
    }

    private fun GameTestScope.prepare(bulk: Boolean, infinite: Boolean) {
        allocZoneCollision(TILE)
        player.clearInv()
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        player.setBaseLevel(stats.smithing, 99)
        player.setCurrentLevel(stats.smithing, 99)
        player.setFeature(Feature.BulkItemSpells, bulk)
        player.setFeature(Feature.InfiniteRunes, infinite)
        player.teleport(TILE)
        advance(ticks = 2)
    }

    private fun GameTestScope.castOn(cast: Cast, spell: Component, slot: Int, target: UnpackedObjType) {
        cast.bus.publish(IfOverlayButtonT(player, -1, null, slot, target, spell, cast.inv))
        advance(ticks = 6)
    }

    private fun GameTestScope.alchValue(name: String): Int = obj(name).cost * 3 / 5

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Cast) -> Unit) {
        fun comp(name: String) = cacheTypes.components.values.first { it.internalName == name }.let { Component(it.interfaceId, it.component) }
        val cast = Cast(eventBus, comp("magic_spellbook:high_alchemy"), comp("magic_spellbook:superheat"), comp("inventory:items"))
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            MagicUtilityScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            body(cast)
        }
    }

    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        const val GOLD = 10
        const val ORES = 5
        val TILE = CoordGrid(0, 50, 50, 0, 0)
    }
}
