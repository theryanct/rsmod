package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.ArdougneHardScript
import org.rsmod.content.other.diaries.ArdougneMediumScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.handinthesand.HandInTheSand.Companion.HAND_IN_THE_SAND
import org.rsmod.content.quests.toweroflife.CreatureCreation
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.skills.agility.Agility
import org.rsmod.map.CoordGrid

/**
 * Diary gaps, Ardougne + Falador (skilling 2026-12-08): each new hook sets exactly its Quest Helper
 * bit (DiaryTask bit numbers).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryGapsArdFalTest {
    private fun GameTestState.task(vararg extra: kotlin.reflect.KClass<out org.rsmod.plugin.scripts.PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *extra, block = block)
        )

    private fun PlaythroughBuilder.expectBits(region: DiaryRegion, bits: Long) {
        server("$region task bits") { p -> assertEquals(bits, AchievementDiaries().taskBits(p, region), "bits") }
    }

    private fun PlaythroughBuilder.grappleKit() {
        give("xbows_crossbow_mithril")
        give("xbows_grapple_tip_bolt_mithril_rope")
        wear("xbows_crossbow_mithril")
        wear("xbows_grapple_tip_bolt_mithril_rope")
    }

    @Test
    fun GameTestState.`14 grappling over yanille's south wall`() = task(Agility::class) {
        setLevel("agility", 39)
        setLevel("strength", 38)
        setLevel("ranged", 21)
        grappleKit()
        standAt(YANILLE_OUTSIDE, teleport = true)
        locOp("xbows_yanille_castlewall", "Grapple", near = YANILLE_WALL, radius = 2, from = YANILLE_OUTSIDE)
        idle(4)
        // Shortest Path: onto the wall top (down is the Jump op).
        expectNear(YANILLE_TOP, radius = 0)
        expectBits(DiaryRegion.Ardougne, 1L shl 14)
    }

    @Test
    fun GameTestState.`yanille grapple refuses without the kit`() = task(Agility::class) {
        // Wiki "Mith grapple": both items must be equipped (barehanded is the wallclimb loc).
        setLevel("agility", 69)
        setLevel("strength", 38)
        setLevel("ranged", 21)
        standAt(YANILLE_OUTSIDE, teleport = true)
        locOp("xbows_yanille_castlewall", "Grapple", near = YANILLE_WALL, radius = 2, from = YANILLE_OUTSIDE)
        idle(4)
        expectNear(YANILLE_OUTSIDE, radius = 0)
        expectBits(DiaryRegion.Ardougne, 0)
    }

    @Test
    fun GameTestState.`17 grappling the north falador wall`() = task(Agility::class) {
        setLevel("agility", 11)
        setLevel("strength", 37)
        setLevel("ranged", 19)
        grappleKit()
        standAt(FALADOR_OUTSIDE, teleport = true)
        locOp(
            "xbows_fai_falador_castle_walls_hillskew", "Grapple", near = FALADOR_WALL, radius = 3,
            from = FALADOR_OUTSIDE,
        )
        idle(4)
        // Shortest Path: 17049 3033,3390,0 -> 3033,3389,1 (the wall top).
        expectNear(FALADOR_TOP, radius = 0)
        expectBits(DiaryRegion.Falador, 1L shl 17)
    }

    @Test
    fun GameTestState.`18 bert delivers 84 buckets of sand once a day`() = task(ArdougneMediumScript::class) {
        setOtherQuestState(HAND_IN_THE_SAND, HAND_IN_THE_SAND.complete)
        talk("handsand_bert", at = BERT, options = listOf("Can you deliver my sand to my bank, please?"))
        server("84 buckets of sand in the bank") { p ->
            val bank = p.invMap.values.first { it.type.id == invs.bank.id }
            assertEquals(84, bank.objs.filterNotNull().filter { it.id == SAND }.sumOf { it.count }, "sand")
        }
        expectBits(DiaryRegion.Ardougne, 1L shl 18)
        expectVarbit("yanille_sand_claimed", 1)
    }

    @Test
    fun GameTestState.`24 the dark mage upgrades an iban staff`() = task(ArdougneMediumScript::class) {
        setOtherQuestState(UNDERGROUND_PASS, UNDERGROUND_PASS.complete)
        give("ibanstaff")
        give("coins", 200_000)
        talk(
            "upassmage",
            at = DARK_MAGE,
            options = listOf("Can you upgrade my Staff of Iban?", "Here's 200,000 coins. Please upgrade the staff."),
        )
        expectCarrying("ibanstaff_upgraded")
        expectNotCarrying("ibanstaff")
        expectNotCarrying("coins")
        expectBits(DiaryRegion.Ardougne, 1L shl 24)
    }

    @Test
    fun GameTestState.`23 a swordchick from the creature creation altar`() = task(CreatureCreation::class) {
        setOtherQuestState(TOWER_OF_LIFE, TOWER_OF_LIFE.complete)
        setLevel("attack", 99)
        setLevel("strength", 99)
        setLevel("defence", 99)
        setLevel("hitpoints", 99)
        give("raw_swordfish")
        give("raw_chicken")
        standAt(SWORDCHICK_ALTAR.translate(1, 1), teleport = true)
        locOp("tol_lifesymbol_alter", "Activate", near = SWORDCHICK_ALTAR, radius = 1, expectDialogue = true)
        expectNotCarrying("raw_swordfish")
        expectNotCarrying("raw_chicken")
        expectNpc("tol_swordchick", near = SWORDCHICK_ALTAR, radius = 4)
        killSpawned("tol_swordchick", near = SWORDCHICK_ALTAR, radius = 4)
        idle(3)
        expectBits(DiaryRegion.Ardougne, 1L shl 23)
    }

    @Test
    fun GameTestState.`the altar takes the first ingredient on its own`() = task(CreatureCreation::class) {
        setOtherQuestState(TOWER_OF_LIFE, TOWER_OF_LIFE.complete)
        give("raw_swordfish")
        standAt(SWORDCHICK_ALTAR.translate(1, 1), teleport = true)
        locOp("tol_lifesymbol_alter", "Activate", near = SWORDCHICK_ALTAR, radius = 1, expectDialogue = true)
        expectNotCarrying("raw_swordfish")
        expectVarbit("tol_symbol_obj7", 1)
        expectNpc("tol_swordchick", near = SWORDCHICK_ALTAR, radius = 4, present = false)
    }

    @Test
    fun GameTestState.`26 the legends guild totem recharges a skills necklace`() = task(ArdougneHardScript::class) {
        setVarp("legendsquest", 75)
        give("jewl_necklace_of_skills")
        standAt(TOTEM.translate(0, -2), teleport = true)
        useOnLoc("jewl_necklace_of_skills", "lg_totem_pole_legends", near = TOTEM, radius = 2)
        expectCarrying("jewl_necklace_of_skills_4")
        expectBits(DiaryRegion.Ardougne, 1L shl 26)
    }

    private companion object {
        val YANILLE_WALL = CoordGrid(2556, 3073, 0)
        val YANILLE_OUTSIDE = CoordGrid(2556, 3072, 0)
        val YANILLE_TOP = CoordGrid(2556, 3073, 1)
        val FALADOR_WALL = CoordGrid(3033, 3390, 0)
        val FALADOR_OUTSIDE = CoordGrid(3033, 3390, 0)
        val FALADOR_TOP = CoordGrid(3033, 3389, 1)
        /** Bert, Yanille (HandInTheSandTest). */
        val BERT = CoordGrid(2551, 3100, 0)
        /** The Dark Mage, West Ardougne (Wiki map pin). */
        val DARK_MAGE = CoordGrid(2458, 3311, 0)
        val SWORDCHICK_ALTAR = CoordGrid(3034, 4361, 0)
        val TOTEM = CoordGrid(2729, 3378, 0)
        const val SAND = 1783
    }
}
