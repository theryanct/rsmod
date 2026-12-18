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
 * Civitas illa Fortis Teleport (OSRS Wiki): "This spell can only be cast after completion of
 * Twilight's Promise." Level 54, 64 xp, {{RuneReq|Law=2|Earth=1|Fire=1}}, landing in the Wiki map
 * polygon 1679-1684 x 3131-3136. Cast end to end through its spellbook button: refused (no runes,
 * no move) before the quest, cast after. Ape Atoll Teleport (standard, Wiki infobox): level 64, 74
 * xp, {{RuneReq|Law=2|Fire=2|Water=2|Banana=1}}; its quest (RFD Awowogei) isn't built, so only its
 * cache data is checked here.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CivitasTeleportTest {
    class Deps @Inject constructor(val spells: MagicSpellRegistry)

    @Test
    fun GameTestState.`civitas teleport is refused before twilights promise and casts after`() =
        runSpellTest("magic_spellbook:fortis_teleport") { button, deps ->
            prepare()
            // The cache spell (what MagicRuneManager charges) matches the Wiki infobox.
            val spell = checkNotNull(deps.spells.getObjSpell(obj("placeholder_blighted_sack_snare")))
            assertEquals(54, spell.levelReq) { "cache level" }
            assertEquals(64.0, spell.castXp) { "cache xp" }
            val wikiRunes = mapOf("lawrune" to 2, "earthrune" to 1, "firerune" to 1)
            assertEquals(wikiRunes, spell.objReqs.associate { objName(it.obj.id) to it.count }) { "cache runes" }
            wikiRunes.entries.forEachIndexed { slot, (name, count) -> player.inv[slot] = InvObj(obj(name), count) }

            // Before the quest: refused, runes kept, player stays.
            VarPlayerIntMapSetter.set(player, TeleportQuestVarBits.twilights_promise, TeleportQuestGate.TWILIGHTS_PROMISE_COMPLETE - 1)
            val refused = cast(button, watchFor = "You need to complete Twilight's Promise to cast this spell.")
            assertTrue(refused) { "no refusal before Twilight's Promise; messages by tick: $castTrail" }
            assertEquals(TILE, player.coords) { "teleported before Twilight's Promise" }
            for ((name, count) in wikiRunes) assertEquals(count, player.inv.count(obj(name))) { "$name used while refused" }

            // After the quest: lands on the Wiki tile, uses the runes, gives the xp.
            VarPlayerIntMapSetter.set(player, TeleportQuestVarBits.twilights_promise, TeleportQuestGate.TWILIGHTS_PROMISE_COMPLETE)
            val xpBefore = player.statMap.getFineXP(stats.magic)
            cast(button)
            val at = player.coords
            assertTrue(at.level == 0 && at.x in 1679..1684 && at.z in 3131..3136) { "landed at $at; messages by tick: $castTrail" }
            for (name in wikiRunes.keys) assertEquals(0, player.inv.count(obj(name))) { "$name not used" }
            assertEquals(640, player.statMap.getFineXP(stats.magic) - xpBefore) { "magic xp (fine, x10)" }
        }

    @Test
    fun GameTestState.`ape atoll teleport cache data matches the wiki`() =
        runSpellTest("magic_spellbook:ape_teleport") { _, deps ->
            val spell = checkNotNull(deps.spells.getObjSpell(obj("64_ape_atoll_teleport")))
            assertEquals(64, spell.levelReq) { "cache level" }
            assertEquals(74.0, spell.castXp) { "cache xp" }
            val wikiRunes = mapOf("lawrune" to 2, "firerune" to 2, "waterrune" to 2, "banana" to 1)
            assertEquals(wikiRunes, spell.objReqs.associate { objName(it.obj.id) to it.count }) { "cache runes" }
        }

    private fun GameTestScope.prepare() {
        allocZoneCollision(TILE)
        allocZoneCollision(CoordGrid(0, 26, 48, 17, 61))
        player.clearInv()
        player.setBaseLevel(stats.magic, 54)
        player.setCurrentLevel(stats.magic, 54)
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

    private fun GameTestState.runSpellTest(buttonName: String, body: GameTestScope.(ComponentType, Deps) -> Unit) {
        val button = cacheTypes.components.values.first { it.internalName == buttonName }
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
