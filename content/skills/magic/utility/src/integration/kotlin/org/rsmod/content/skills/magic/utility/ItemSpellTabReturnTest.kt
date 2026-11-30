package org.rsmod.content.skills.magic.utility

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.stats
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
 * Ryan (2026-11-29): after High Alchemy the side panel stayed on the inventory. OSRS flips it back
 * to the spellbook once an item spell is cast (client script `toplevel_sidebutton_switch`,
 * tab [Constants.toplevel_magic]); a cast that fails (no runes) leaves the panel alone.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ItemSpellTabReturnTest {
    class Deps @Inject constructor()

    /** Resolved on the test state (the scope has no cache type lists or event bus of its own). */
    private class Cast(val bus: EventBus, val spell: Component, val inv: Component)

    @Test
    fun GameTestState.`high alchemy switches back to the spellbook`() = runSpellTest { cast ->
        prepare(withRunes = true)
        val switches = castHighAlch(cast)
        assertTrue(switches.isNotEmpty()) { "no toplevel_sidebutton_switch after High Alchemy" }
        assertEquals(listOf<Any>(Constants.toplevel_magic), switches.last().values)
    }

    @Test
    fun GameTestState.`a failed cast leaves the side panel alone`() = runSpellTest { cast ->
        prepare(withRunes = false)
        // Too low a level as well as no runes: the cast must fail whatever the test realm allows.
        player.setBaseLevel(stats.magic, 1)
        player.setCurrentLevel(stats.magic, 1)
        val switches = castHighAlch(cast)
        assertEquals(target().id, player.inv[0]?.id) { "the cast went ahead (the gold bar is gone)" }
        assertTrue(switches.isEmpty()) { "the panel switched although the cast failed" }
    }

    private fun GameTestScope.prepare(withRunes: Boolean) {
        allocZoneCollision(TILE)
        player.clearInv()
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        player.inv[0] = InvObj(target())
        if (withRunes) {
            player.inv[26] = InvObj(obj("firerune"), 5)
            player.inv[27] = InvObj(obj("naturerune"), 1)
        }
        player.teleport(TILE)
        advance(ticks = 2)
    }

    /** Casts High Alchemy on inventory slot 0 the way the client does; returns the tab switches. */
    private fun GameTestScope.castHighAlch(cast: Cast): List<RunClientScript> {
        client.clearOutgoing()
        cast.bus.publish(IfOverlayButtonT(player, -1, null, 0, target(), cast.spell, cast.inv))
        // advance() clears the capture at the start of each tick: read before and after.
        val sent = client.filterIsInstance<RunClientScript>().toMutableList()
        advance()
        sent += client.filterIsInstance<RunClientScript>()
        return sent.filter { it.id == TOPLEVEL_SIDEBUTTON_SWITCH }
    }

    private fun GameTestScope.target(): UnpackedObjType = obj("gold_bar")

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Cast) -> Unit) {
        val spell = cacheTypes.components.values.first { it.internalName == "magic_spellbook:high_alchemy" }
        val inv = cacheTypes.components.values.first { it.internalName == "inventory:items" }
        val cast = Cast(eventBus, Component(spell.interfaceId, spell.component), Component(inv.interfaceId, inv.component))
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
        /** clientscript.sym 915 `[clientscript,toplevel_sidebutton_switch]`. */
        const val TOPLEVEL_SIDEBUTTON_SWITCH = 915
        val TILE = CoordGrid(0, 50, 50, 0, 0)
    }
}
