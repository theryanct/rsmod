package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FremennikHardScript
import org.rsmod.content.other.diaries.FremennikMediumScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.smithing.scripts.BlastFurnace
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Fremennik Hard (skilling 2026-12-07): each task runs through its REAL hook; the region's task
 * varp (Quest Helper FremennikHard: `fremennik_achievement_diary` bits 21, 23-30) must then hold
 * exactly that task's bit. The claim test sets the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FremennikDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Fremennik task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits")
        }
        expectVarbit("fremennik_hard_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Fremennik task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`21 teleport to trollheim`() = task(MagicUtilityScript::class) {
        setLevel("magic", 61)
        setVarp("eadgar_quest", 110) // Trollheim Teleport needs Eadgar's Ruse (unlock gates)
        give("lawrune", 2)
        give("firerune", 2)
        ifButton("magic_spellbook:trollheim_teleport")
        idle(8)
        expectNear(TROLLHEIM_LANDING, radius = 3)
        expectOnlyBit(21)
    }

    /** Lunar book (set directly). Wiki cost: 2 astral, 1 water, 1 law. */
    @Test
    fun GameTestState.`29 teleport to waterbirth island`() = task(MagicUtilityScript::class) {
        setLevel("magic", 72)
        setVarbit("spellbook", 2)
        setVarbit("lunar_quest_main", 190) // Lunar teleports need Lunar Diplomacy (unlock gates)
        give("astralrune", 2)
        give("waterrune", 1)
        give("lawrune", 1)
        ifButton("magic_spellbook:tele_waterbirth")
        idle(8)
        expectNear(WATERBIRTH_LANDING, radius = 2)
        expectOnlyBit(29)
    }

    /** Wiki cost: 2 astral, 5 water, 1 law; the caster lands by Jarvald's ship too. */
    @Test
    fun GameTestState.`29 tele group waterbirth counts too`() = task(MagicUtilityScript::class) {
        setLevel("magic", 73)
        setVarbit("spellbook", 2)
        setVarbit("lunar_quest_main", 190) // Lunar teleports need Lunar Diplomacy (unlock gates)
        give("astralrune", 2)
        give("waterrune", 5)
        give("lawrune", 1)
        ifButton("magic_spellbook:tele_group_waterbirth")
        idle(8)
        expectNear(WATERBIRTH_LANDING, radius = 2)
        expectOnlyBit(29)
    }

    @Test
    fun GameTestState.`24 a super defence mixed in rellekka`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 66)
        give("cadantinevial")
        give("white_berries")
        standAt(RELLEKKA, teleport = true)
        useOnHeld("white_berries", "cadantinevial", expectDialogue = true)
        idle(3)
        expectCarrying("3dose2defense")
        expectOnlyBit(24)
    }

    @Test
    fun GameTestState.`a super defence mixed outside the province sets nothing`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 66)
        give("cadantinevial")
        give("white_berries")
        useOnHeld("white_berries", "cadantinevial", expectDialogue = true)
        idle(3)
        expectCarrying("3dose2defense")
        expectNoBits()
    }

    @Test
    fun GameTestState.`25 the keldagrim gem stall`() = task(Thieving::class) {
        setLevel("thieving", 99)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        locOp("dwarf_market_gems", "Steal-from", near = GEM_STALL, radius = 3)
        idle(5)
        expectOnlyBit(25)
    }

    @Test
    fun GameTestState.`27 the fifth adamantite ore on jatizso`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        // Four ores already counted: counted slot 14 = diary_counts2 bits 24-27.
        setVarp("diary_counts2", 4 shl JATIZSO_SHIFT)
        relogHere()
        locOp("adamantiterock1", "Mine", near = JATIZSO_ROCK, radius = 2)
        idle(120)
        expectCarrying("adamantite_ore")
        expectOnlyBit(27)
    }

    /**
     * Wiki "Blast Furnace Foreman": the permission "must be done through dialogue", options 1 "What?", 3 "Can I use
     * the furnace to smelt ore?", 1 "I have level 60!" (Smithing 60, not boostable).
     */
    @Test
    fun GameTestState.`30 the blast furnace foreman at 60 smithing`() = task(BlastFurnace::class) {
        setLevel("smithing", 60)
        talk("blast_furnace_instructor", at = FOREMAN, options = FOREMAN_PERMISSION)
        expectOnlyBit(30)
    }

    /** The same answers at 59: "I have level 60!" leads on to the fee, which is turned down. */
    @Test
    fun GameTestState.`the blast furnace foreman below 60 smithing sets nothing`() = task(BlastFurnace::class) {
        setLevel("smithing", 59)
        talk("blast_furnace_instructor", at = FOREMAN, options = FOREMAN_PERMISSION + "Maybe some other time.")
        expectNoBits()
    }

    @Test
    fun GameTestState.`thorodin gives sea boots 3 after the medium claim`() =
        task(NorthWestEasyScript::class, FremennikMediumScript::class, FremennikHardScript::class) {
            setVarp("fremennik_achievement_diary", ALL_EASY_MEDIUM_HARD)
            setVarbit("fremennik_easy_reward", 1)
            setVarbit("fremennik_medium_reward", 1)
            relogHere()
            talk("viking_frem_diary", at = THORODIN, options = listOf("Bye!"))
            expectCarrying("fremennik_boots_hard")
            expectCarrying("diary_hard_lamp")
            expectVarbit("fremennik_hard_reward", 1)
            relog()
            expectVarbit("fremennik_hard_count", 9)
            expectVarbit("fremennik_diary_hard_complete", 1)
        }

    private companion object {
        /** Wiki "Trollheim Teleport" map 2890,3679. */
        val TROLLHEIM_LANDING = CoordGrid(2890, 3679, 0)
        /** Wiki "Waterbirth Teleport" map 2546,3755 (r 2); SpellObjs 2546,3756. */
        val WATERBIRTH_LANDING = CoordGrid(2546, 3756, 0)
        /** Quest Helper FremennikHard's mixSuperDef step (Rellekka). */
        val RELLEKKA = CoordGrid(2662, 3657, 0)
        /** Cache map: dwarf_market_gems. */
        val GEM_STALL = CoordGrid(2887, 10210, 0)
        /** Cache map: adamantiterock1 in the mine under Jatizso. */
        val JATIZSO_ROCK = CoordGrid(2402, 10189, 0)
        /** blast_furnace_npcs.toml: the foreman at 0_30_77_24_30. */
        val FOREMAN = CoordGrid(30 * 64 + 24, 77 * 64 + 30, 0)
        /** Wiki "Blast Furnace Foreman" {{Chat option|1What?|3Can I use the furnace to smelt ore?|1I have level 60!}}. */
        val FOREMAN_PERMISSION = listOf("What?", "Can I use the furnace to smelt ore?", "I have level 60!")
        val THORODIN = CoordGrid(2659, 3627, 0)
        /** Counted slot 14 = diary_counts2 slot 6 = bits 24-27. */
        const val JATIZSO_SHIFT = 24
        /** QH FremennikEasy bits 1-10, Medium 11-20 (16 unused), Hard 21 + 23-30 (22 unused). */
        const val ALL_EASY_MEDIUM_HARD = (0x1FFFFE and (1 shl 16).inv()) or (1 shl 21) or (0xFF shl 23)
    }
}
