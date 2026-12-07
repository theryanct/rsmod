package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.SkullSceptreScript
import org.rsmod.content.other.diaries.VarrockHardScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Varrock Hard (world 2026-12-07): each hook runs through its real handler and the task varps must
 * then hold exactly that Quest Helper bit (VarrockHard: bits 29-31, then 32-38 in the second varp).
 */
@Execution(ExecutionMode.SAME_THREAD)
class VarrockDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Varrock task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
        expectVarbit("varrock_hard_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Varrock task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    @Test
    fun GameTestState.`29 asyff makes a spottier cape and it is worn`() = task(VarrockHardScript::class) {
        setLevel("hunter", 66)
        give("huntingbeast_speedy2_fur", 2)
        give("coins", 800)
        npcOp("tailorp", "Fur Clothing", options = listOf(SPOTTIER_LABEL), at = ASYFF)
        expectCarrying("hunting_lighter_cape")
        expectNotCarrying("huntingbeast_speedy2_fur")
        wear("hunting_lighter_cape")
        expectOnlyBit(29)
    }

    @Test
    fun GameTestState.`a spotted cape is made but sets no bit`() = task(VarrockHardScript::class) {
        setLevel("hunter", 40)
        give("huntingbeast_speedy_fur", 2)
        give("coins", 400)
        npcOp("tailorp", "Fur Clothing", options = listOf(SPOTTED_LABEL), at = ASYFF)
        expectCarrying("hunting_light_cape")
        wear("hunting_light_cape")
        expectNoBits()
    }

    @Test
    fun GameTestState.`33 a skull sceptre built from its four pieces teleports to barbarian village`() =
        task(SkullSceptreScript::class) {
            give("sos_half_skull1")
            give("sos_half_skull2")
            give("sos_half_sceptre1")
            give("sos_half_sceptre2")
            useOnHeld("sos_half_skull1", "sos_half_skull2")
            useOnHeld("sos_half_sceptre1", "sos_half_sceptre2")
            useOnHeld("sos_skull", "sos_sceptre")
            expectCarrying("sos_skull_sceptre")
            server("10 charges with no Varrock tier done") { p ->
                val sceptre = p.inv.objs.first { it?.id == SCEPTRE_ID }
                assertEquals(10, sceptre?.vars, "charges")
            }
            heldOp("sos_skull_sceptre", "Invoke")
            idle(5)
            expectNear(STRONGHOLD_ENTRANCE, 1)
            server("one charge used") { p ->
                assertEquals(9, p.inv.objs.first { it?.id == SCEPTRE_ID }?.vars, "charges")
            }
            expectOnlyBit(33)
        }

    @Test
    fun GameTestState.`37 praying at the palace altar with smite on`() = task(AltarPraying::class) {
        setLevel("prayer", 52)
        setVarbit("prayer_smite", 1)
        standAt(PALACE_ALTAR.translateZ(-2), teleport = true)
        locOp("altar", "Pray-at", near = PALACE_ALTAR, radius = 2)
        idle(2)
        expectOnlyBit(37)
    }

    @Test
    fun GameTestState.`the palace altar without smite sets nothing`() = task(AltarPraying::class) {
        setLevel("prayer", 52)
        standAt(PALACE_ALTAR.translateZ(-2), teleport = true)
        locOp("altar", "Pray-at", near = PALACE_ALTAR, radius = 2)
        idle(2)
        expectNoBits()
    }

    @Test
    fun GameTestState.`38 squeezing through the edgeville dungeon pipe`() = task(Agility::class) {
        setLevel("agility", 51)
        standAt(PIPE_WEST, teleport = true)
        locOp("varrock_dungeon_pipe_sc", "Squeeze-through", near = CoordGrid(3150, 9906, 0), radius = 1, from = PIPE_WEST)
        idle(9)
        expectNear(PIPE_EAST, 0)
        expectOnlyBit(38)
    }

    private companion object {
        const val SPOTTIER_LABEL = "Spottier cape (2 dashing kebbit fur, 800 coins)"
        const val SPOTTED_LABEL = "Spotted cape (2 spotted kebbit fur, 400 coins)"
        val ASYFF = CoordGrid(3281, 3398, 0)
        val STRONGHOLD_ENTRANCE = CoordGrid(3081, 3421, 0)
        /** sos_skull_sceptre (obj.sym). */
        const val SCEPTRE_ID = 9013
        val PALACE_ALTAR = CoordGrid(3208, 3494, 1)
        val PIPE_WEST = CoordGrid(3149, 9906, 0)
        val PIPE_EAST = CoordGrid(3154, 9906, 0)
    }
}
