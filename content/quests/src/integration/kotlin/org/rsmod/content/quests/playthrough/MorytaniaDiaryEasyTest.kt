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
import org.rsmod.content.other.diaries.MorytaniaEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.naturespirit.NatureSpirit
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.crafting.Crafting
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Achievement Diaries: Morytania Easy. Each task runs through its REAL hook and the task varp must
 * then hold exactly that Quest Helper bit (MorytaniaEasy: bits 1-11 of
 * `morytania_achievement_diary`). Then Le-sabrè's claim (+ relog) and the legs' Ecto Teleports.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MorytaniaDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Morytania task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits")
        }
        expectVarbit("morytania_easy_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Morytania task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, MorytaniaEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`1 crafting a snelm in morytania`() = task(Crafting::class) {
        setLevel("crafting", 99)
        give("chisel")
        give("shellround_swamp")
        standAt(CANIFIS, teleport = true)
        useOnHeld("chisel", "shellround_swamp", expectDialogue = true)
        idle(6)
        expectCarrying("snelm_round_swamp")
        expectOnlyBit(1)
    }

    @Test
    fun GameTestState.`2 cooking a thin snail on the port phasmatys range`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("snail_corpse1")
        standAt(PHASMATYS_RANGE, teleport = true)
        useOnLoc("snail_corpse1", "ahoy_range", near = PHASMATYS_RANGE, radius = 4)
        idle(10)
        expectCarrying("snail_corpse_cooked1")
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`4 a banshee killed in the slayer tower`() = task {
        npcKilled("slayer_banshee_1", at = SLAYER_TOWER)
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`4 a banshee killed outside the slayer tower does not count`() = task {
        // No banshee spawns outside the tower, so the test stages one in Canifis itself
        // (scripted: placed at the given tile, not a world spawn).
        npcKilled("slayer_banshee_1", at = CANIFIS, scripted = true)
        expectNoBits()
    }

    @Test
    fun GameTestState.`6 entering mort myre through the gate`() =
        runPlaythrough(
            playthrough(NATURE_SPIRIT, NatureSpirit::class, MorytaniaEasyScript::class, DiaryTabScript::class) {
                forceState(NatureSpirit.COMPLETE)
                locOp(
                    "mortmyre_metalgateclosed_l",
                    "Open",
                    near = MORT_MYRE_GATE,
                    radius = 1,
                    options = listOf("Enter the swamp."),
                    expectDialogue = true,
                    side = Side.North,
                )
                expectNear(MORT_MYRE_SOUTH, radius = 0, walkable = true)
                expectOnlyBit(6)
            }
        )

    @Test
    fun GameTestState.`7 killing a ghoul`() = task {
        npcKilled("ghoul", at = GHOULS)
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`8 a scarecrow built and placed in the morytania flower patch`() = task(Farming::class) {
        setLevel("farming", 23)
        give("sack_empty")
        give("bronze_spear")
        give("watermelon")
        give("rake")
        give("spade")
        standAt(DRAYNOR_HAYSTACK, teleport = true)
        useOnLoc("sack_empty", "haystack", near = DRAYNOR_HAYSTACK, radius = 2)
        expectCarrying("scarecrow_torso")
        useOnHeld("bronze_spear", "scarecrow_torso")
        expectCarrying("scarecrow_torso_spear")
        useOnHeld("watermelon", "scarecrow_torso_spear")
        expectCarrying("scarecrow_complete")
        expectNoBits()
        standAt(MORYTANIA_PATCHES.translate(-2, 0), teleport = true)
        server("farming refresh") { player -> FarmingHooks.refresh(player) }
        locOp("farming_flower_patch_4", "Rake", near = MORYTANIA_PATCHES, radius = 6)
        server("drop the weeds") { player ->
            for (slot in player.inv.indices) if (player.inv[slot]?.id in WEED_IDS) player.inv[slot] = null
        }
        useOnLoc("scarecrow_complete", "farming_flower_patch_4", near = MORYTANIA_PATCHES, radius = 6)
        expectNotCarrying("scarecrow_complete")
        expectOnlyBit(8)
        useOnLoc("spade", "farming_flower_patch_4", near = MORYTANIA_PATCHES, radius = 6)
        expectCarrying("scarecrow_complete")
    }

    @Test
    fun GameTestState.`10 a werewolf killed in human form with the wolfbane dagger`() = task {
        give("dagger_wolfbane")
        wear("dagger_wolfbane")
        npcKilled("canafis_man1", at = CANIFIS)
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`a canifis citizen killed without wolfbane sets nothing`() = task {
        npcKilled("canafis_woman1", at = CANIFIS)
        expectNoBits()
    }

    @Test
    fun GameTestState.`le-sabre gives morytania legs 1 once all easy tasks are done`() = task {
        // QH MorytaniaEasy bits 1-11.
        setVarp("morytania_achievement_diary", 0xFFE)
        relogHere()
        talk("lesabre_mort_diary", at = LE_SABRE, options = listOf("Bye!"))
        expectCarrying("morytania_legs_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("morytania_easy_reward", 1)
        relog()
        expectVarbit("morytania_easy_count", 11)
        expectVarbit("morytania_diary_easy_complete", 1)
        expectVarbit("morytania_easy_reward", 1)
    }

    @Test
    fun GameTestState.`morytania legs 1 ecto teleport twice a day`() = task {
        give("morytania_legs_easy")
        standAt(CANIFIS, teleport = true)
        heldOp("morytania_legs_easy", "Ecto Teleport")
        idle(6)
        expectNear(SLIME_PIT, radius = 2)
        expectVarbit("morytania_legs_last_teleport", 1)
        standAt(CANIFIS, teleport = true)
        heldOp("morytania_legs_easy", "Ecto Teleport")
        idle(6)
        expectNear(SLIME_PIT, radius = 2)
        expectVarbit("morytania_legs_last_teleport", 2)
        standAt(CANIFIS, teleport = true)
        heldOp("morytania_legs_easy", "Ecto Teleport")
        idle(6)
        expectNear(CANIFIS, radius = 1)
        expectVarbit("morytania_legs_last_teleport", 2)
    }

    private companion object {
        val CANIFIS = CoordGrid(3493, 3488, 0)
        /** Le-sabrè's spawn (0_54_54_9_22). */
        val LE_SABRE = CoordGrid(3465, 3478, 0)
        /** Quest Helper's ahoy_range in Port Phasmatys. */
        val PHASMATYS_RANGE = CoordGrid(3676, 3468, 0)
        val SLAYER_TOWER = CoordGrid(3428, 3550, 0)
        val GHOULS = CoordGrid(3430, 3460, 0)
        val MORT_MYRE_GATE = CoordGrid(3444, 3458, 0)
        val MORT_MYRE_SOUTH = CoordGrid(3444, 3457, 0)
        /** farming_flower_patch_4's map placement (the Morytania flower patch). */
        val MORYTANIA_PATCHES = CoordGrid(3601, 3525, 0)
        /** A "Search" haystack (loc 298) north of Draynor Village. */
        val DRAYNOR_HAYSTACK = CoordGrid(3139, 3300, 0)
        val SLIME_PIT = CoordGrid(3683, 9888, 0)
        val WEED_IDS = setOf(6055, 6056)
    }
}
