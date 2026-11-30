package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FaladorEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries: Falador Easy (Ryan 2026-11-30), on the Quest Helper spine. Each task
 * runs through its REAL hook (the npc op / loc op / held use / kill event), then the region's task
 * varps must hold exactly that task's QH bit (FaladorEasy: bits 0-10) and nothing else. The
 * Motherlode strut (8) is hooked in Motherlode.strutRoll but not driven here: struts only break
 * at random on a hopper deposit (1 in 30) and the fixed/broken state is private. Not built yet (no
 * test): Sir Renitee's crest (0), the hairdresser (3), the security book (9), blurite limbs (10).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FaladorDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Falador task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
        expectVarbit("falador_easy_count", 1)
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, FaladorEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`1 climbing over the western falador wall`() = task(Agility::class) {
        setLevel("agility", 5)
        standAt(WALL_WEST, teleport = true)
        locOp("fai_falador_castle_crumble_mid", "Climb-over", near = WALL, radius = 3)
        idle(5)
        expectOnlyBit(1)
    }

    @Test
    fun GameTestState.`2 browsing sarah's farm shop`() = task(GenericShopsScript::class) {
        npcOp("farming_shopkeeper_1", "Trade", at = SARAH, expectDialogue = false)
        server("Sarah's shop is open") { check(it.openedShop != null) { "Trade opened no shop" } }
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`4 filling a bucket at the falador pump`() = task(WaterSources::class) {
        give("bucket_empty")
        standAt(PUMP_STAND, teleport = true)
        useOnLoc("bucket_empty", "fai_falador_waterpump", near = PUMP, radius = 3)
        idle(4)
        expectCarrying("bucket_water")
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`5 killing a duck in falador park`() = task {
        npcKilled("duck", at = PARK_POND)
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 making a mind tiara`() = task(Runecraft::class) {
        give("tiara")
        give("mind_talisman")
        standAt(MIND_ALTAR_ARRIVAL, teleport = true)
        useOnLoc("tiara", "mind_altar", near = MIND_ALTAR, radius = 3)
        expectCarrying("tiara_mind")
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 taking the boat to entrana`() = task(LostCity::class) {
        // No weapons or armour carried (the monks' rule).
        npcOp("shipmonk", "Take-boat", at = PORT_SARIM_MONK, expectDialogue = false)
        idle(10)
        server("on Entrana") { check(it.coords.x in 2800..2870 && it.coords.z in 3320..3400) { "at ${it.coords}" } }
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`a lumbridge duck sets no falador bit`() = task {
        npcKilled("duck", at = LUMBRIDGE_DUCK)
        server("no Falador bit outside Falador Park") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador))
        }
    }

    private companion object {
        /** The crumbling wall (2935,3355); agility.tsv sides 2934,3355 / 2936,3355. */
        val WALL = CoordGrid(2935, 3355, 0)
        val WALL_WEST = CoordGrid(2934, 3355, 0)
        val SARAH = CoordGrid(3036, 3294, 0)
        /** fai_falador_waterpump (2947,3382) and the grass tile north of it. */
        val PUMP = CoordGrid(2947, 3382, 0)
        val PUMP_STAND = CoordGrid(2947, 3383, 0)
        /** Falador Park's pond ducks (world-spawns npcs.toml 2989-2992 x 3383-3384). */
        val PARK_POND = CoordGrid(2992, 3383, 0)
        val LUMBRIDGE_DUCK = CoordGrid(3241, 3230, 0)
        /** The mind altar (2785,4840) and the temple's arrival tile (RunecraftData). */
        val MIND_ALTAR = CoordGrid(2785, 4840, 0)
        val MIND_ALTAR_ARRIVAL = CoordGrid(2793, 4828, 0)
        val PORT_SARIM_MONK = coords("0_47_50_39_35")
    }
}
