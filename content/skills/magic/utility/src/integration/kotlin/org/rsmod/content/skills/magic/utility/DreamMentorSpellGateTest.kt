package org.rsmod.content.skills.magic.utility

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.ui.IfOverlayButton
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
import org.rsmod.content.skills.magic.utility.DreamMentorSpellGate.dreamMentorLocked
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Dream Mentor's seven Lunar spells (Wiki reward) are refused until the quest is complete (Ryan
 * 12-08: no early access). Humidify end to end through its spellbook button; the shared gate the
 * other handlers (Monster Examine, Hunter Kit, Dream, Plank Make, Spellbook Swap) call, directly.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DreamMentorSpellGateTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`humidify is refused before dream mentor and works after`() = runSpellTest { humidify ->
        prepare()
        val bucket = obj("bucket_empty")
        player.inv[0] = InvObj(bucket)
        // The capture client clears each tick: look for the refusal on every tick of the cast.
        val refused = cast(humidify, watchFor = "You need to complete Dream Mentor to cast this spell.")
        assertEquals(1, player.inv.count(bucket)) { "Humidify filled a bucket before Dream Mentor" }
        assertTrue(refused) { "Humidify's refusal line not sent before Dream Mentor; messages by tick: $castTrail" }
        VarPlayerIntMapSetter.set(player, DreamMentorGateVarBits.dream_prog, DreamMentorSpellGate.COMPLETE)
        cast(humidify)
        assertEquals(0, player.inv.count(bucket)) { "Humidify still refused after Dream Mentor" }
        assertEquals(1, player.inv.count(obj("bucket_water")))
    }

    @Test
    fun GameTestState.`the shared gate locks until the quest is complete`() = runSpellTest { _ ->
        prepare()
        player.withProtectedAccess { assertTrue(dreamMentorLocked()) { "unlocked at state 0" } }
        VarPlayerIntMapSetter.set(player, DreamMentorGateVarBits.dream_prog, DreamMentorSpellGate.COMPLETE - 2)
        player.withProtectedAccess { assertTrue(dreamMentorLocked()) { "unlocked one step before complete" } }
        VarPlayerIntMapSetter.set(player, DreamMentorGateVarBits.dream_prog, DreamMentorSpellGate.COMPLETE)
        player.withProtectedAccess { assertFalse(dreamMentorLocked()) { "still locked after completing" } }
    }

    private fun GameTestScope.prepare() {
        allocZoneCollision(TILE)
        player.clearInv()
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        player.setFeature(Feature.InfiniteRunes, true)
        VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Lunars.varValue)
        player.teleport(TILE)
        advance(ticks = 2)
    }

    /** Every message seen during the last [cast], by tick (0 = right after the click, before any tick). */
    private val castTrail = ArrayList<String>()

    /**
     * Casts, advancing 6 ticks; true when [watchFor] was sent. The click's handler can run (and
     * send) synchronously on publish, and the capture client clears at each tick's start, so the
     * client is read after the publish and after every tick.
     */
    private fun GameTestScope.cast(humidify: ComponentType, watchFor: String? = null): Boolean {
        castTrail.clear()
        eventBus.publish(IfOverlayButton(player, humidify, -1, null, IfButtonOp.Op1))
        var seen = false
        for (t in 0..6) {
            if (t > 0) advance(ticks = 1)
            val messages = client.mapOf(MessageGame::message)
            if (messages.isNotEmpty()) castTrail += "t$t $messages"
            if (watchFor != null && watchFor in messages) seen = true
        }
        return seen
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.runSpellTest(body: GameTestScope.(ComponentType) -> Unit) {
        val humidify = cacheTypes.components.values.first { it.internalName == "magic_spellbook:humidify" }
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            LunarUtilityScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            body(humidify)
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
        val TILE = CoordGrid(0, 50, 50, 0, 0)
    }
}
