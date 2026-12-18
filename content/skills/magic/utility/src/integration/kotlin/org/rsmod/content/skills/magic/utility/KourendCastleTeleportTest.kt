package org.rsmod.content.skills.magic.utility

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.MagicSpellRegistry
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
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Kourend Castle Teleport (OSRS Wiki): "Completion of Client of Kourend is required to cast the
 * spell." Level 48, 58 xp, {{RuneReq|Law=2|Water=1|Fire=1}}, landing in the Wiki map polygon
 * 1639-1644 x 3671-3676. Cast end to end through its spellbook button: refused (no runes, no move)
 * before the quest, cast after.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KourendCastleTeleportTest {
    class Deps @Inject constructor(val spells: MagicSpellRegistry)

    @Test
    fun GameTestState.`kourend castle teleport is refused before client of kourend and casts after`() =
        runSpellTest { button, deps ->
            prepare()
            // The cache spell (what MagicRuneManager charges) matches the Wiki infobox.
            val spell = checkNotNull(deps.spells.getObjSpell(obj("cert_deadman_level99_lamp")))
            assertEquals(48, spell.levelReq) { "cache level" }
            assertEquals(58.0, spell.castXp) { "cache xp" }
            val wikiRunes = mapOf("lawrune" to 2, "waterrune" to 1, "firerune" to 1)
            assertEquals(wikiRunes, spell.objReqs.associate { objName(it.obj.id) to it.count }) { "cache runes" }
            wikiRunes.entries.forEachIndexed { slot, (name, count) -> player.inv[slot] = InvObj(obj(name), count) }

            // Before the quest: refused, runes kept, player stays.
            VarPlayerIntMapSetter.set(player, TeleportQuestVarBits.client_of_kourend, TeleportQuestGate.CLIENT_OF_KOUREND_COMPLETE - 1)
            val refused = cast(button, watchFor = "You need to complete Client of Kourend to cast this spell.")
            assertTrue(refused) { "no refusal before Client of Kourend; messages by tick: $castTrail" }
            assertEquals(TILE, player.coords) { "teleported before Client of Kourend" }
            for ((name, count) in wikiRunes) assertEquals(count, player.inv.count(obj(name))) { "$name used while refused" }

            // After the quest: lands on the Wiki tile, uses the runes, gives the xp.
            VarPlayerIntMapSetter.set(player, TeleportQuestVarBits.client_of_kourend, TeleportQuestGate.CLIENT_OF_KOUREND_COMPLETE)
            val xpBefore = player.statMap.getFineXP(stats.magic)
            cast(button)
            val at = player.coords
            assertTrue(at.level == 0 && at.x in 1639..1644 && at.z in 3671..3676) { "landed at $at; messages by tick: $castTrail" }
            for (name in wikiRunes.keys) assertEquals(0, player.inv.count(obj(name))) { "$name not used" }
            assertEquals(580, player.statMap.getFineXP(stats.magic) - xpBefore) { "magic xp (fine, x10)" }
        }

    private fun GameTestScope.prepare() {
        allocZoneCollision(TILE)
        allocZoneCollision(CoordGrid(0, 25, 57, 41, 25))
        player.clearInv()
        player.setBaseLevel(stats.magic, 48)
        player.setCurrentLevel(stats.magic, 48)
        player.setFeature(Feature.InfiniteRunes, false)
        player.teleport(TILE)
        advance(ticks = 2)
    }

    /** Every message seen during the last [cast], by tick (0 = right after the click). */
    private val castTrail = ArrayList<String>()

    /** Clicks the spell and advances 8 ticks; true when [watchFor] was sent on any of them. */
    private fun GameTestScope.cast(button: ComponentType, watchFor: String? = null): Boolean {
        castTrail.clear()
        eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
        var seen = false
        for (t in 0..8) {
            if (t > 0) advance(ticks = 1)
            val messages = client.mapOf(MessageGame::message)
            if (messages.isNotEmpty()) castTrail += "t$t $messages"
            if (watchFor != null && watchFor in messages) seen = true
        }
        return seen
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestScope.objName(id: Int): String = firstObjType { it.id == id }.internalName ?: "obj_$id"

    private fun GameTestState.runSpellTest(body: GameTestScope.(ComponentType, Deps) -> Unit) {
        val button = cacheTypes.components.values.first { it.internalName == "magic_spellbook:kourend_teleport" }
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
        ) { deps ->
            body(button, deps)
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
