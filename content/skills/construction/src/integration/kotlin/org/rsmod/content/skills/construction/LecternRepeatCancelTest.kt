package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.input.ResumePCountDialogInput
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * The lecterns' "make N tablets" used a `delay()` loop, so a delayed player's walk click was dropped
 * until the batch ended (rsmod-backlog#887). The Arceuus lectern (same loop as the POH lectern)
 * now waits with `weakDelay`, which a walk click cancels; the block and runes are only taken after
 * the wait, so a stopped tablet costs nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LecternRepeatCancelTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`walking away stops making arceuus tablets`() =
        runInjectedGameTest(Deps::class, SpellModule, ArceuusLectern::class) {
            allocZoneCollision(SQUARE)
            val lectern = placeMapLoc(SQUARE, findLocTypes { it.internalName == "arceuus_lectern" }.first())
            player.teleport(SQUARE.translateX(-1))
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            player.setBaseLevel(stats.magic, 99)
            player.setCurrentLevel(stats.magic, 99)
            VarPlayerIntMapSetter.set(player, varbits.spellbook, ARCEUUS)
            val block = firstObjType { it.internalName == "arceuus_essence_block_dark" }
            val tablet = firstObjType { it.internalName == LIBRARY_TABLET }
            player.clearInv()
            repeat(BLOCKS) { player.inv[it] = InvObj(block) }
            advance(ticks = 1)

            player.opLoc1(lectern)
            advanceUntil({ player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) == true }, timeoutTicks = 20)
            // What the client sends for "Arceuus library teleport" (menu row 0), then "How many?" 5.
            player.resumeActiveCoroutine(ResumePauseButtonInput(components.menu_list, 0))
            assertTrue(player.activeCoroutine?.isAwaiting(ResumePCountDialogInput::class) == true, "no count dialog after the menu")
            player.resumeActiveCoroutine(ResumePCountDialogInput(BLOCKS))

            // Right after a tablet: under the old delay() loop the player is delayed here.
            advanceUntil({ player.count(tablet) >= 1 }, timeoutTicks = 20)
            val blocks = player.count(block)
            val made = player.count(tablet)
            assertTrue(blocks in 1 until BLOCKS, "expected a partial run, $blocks blocks left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(blocks, player.count(block), "the lectern kept taking blocks after the walk")
            assertEquals(made, player.count(tablet), "the lectern kept making tablets after the walk")
            // The block goes after the wait: the tablet stopped mid-wait cost nothing.
            assertEquals(BLOCKS, player.count(block) + player.count(tablet), "a block was lost to the stopped tablet")
        }

    private object SpellModule : AbstractModule() {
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
        const val BLOCKS = 5
        /** Spellbook.Arceuus.varValue. */
        const val ARCEUUS = 3
        /** ArceuusLecternObjs.library (19613): the Arceuus library teleport tablet. */
        const val LIBRARY_TABLET = "teletab_lumbridge"
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
