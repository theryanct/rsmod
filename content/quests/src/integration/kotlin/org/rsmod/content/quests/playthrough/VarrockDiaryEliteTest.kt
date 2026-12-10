package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.fletching.Fletching
import org.rsmod.content.skills.herblore.HerbloreMixes
import org.rsmod.content.skills.magic.utility.ExtraUtilitySpells
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Varrock Elite (QH VarrockElite bits 39-43). Not driven: the smithing interface (no test drives
 * it): the rune dart tips' part 0 is set up server-side for the fletching half.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VarrockDiaryEliteTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Varrock task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
        expectVarbit("varrock_elite_count", 1)
    }

    private fun PlaythroughBuilder.expectBits(vararg bits: Int) {
        server("Varrock task varps == QH bits ${bits.toList()}") { p ->
            assertEquals(bits.fold(0L) { acc, b -> acc or (1L shl b) }, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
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

    private fun PlaythroughBuilder.superCombatKit() {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual (QuestGates default on)
        setLevel("herblore", 90)
        give("torstol")
        give("4dose2attack")
        give("4dose2strength")
        give("4dose2defense")
    }

    @Test
    fun GameTestState.`39 a super combat potion in varrock west bank`() = task(HerbloreMixes::class) {
        superCombatKit()
        standAt(WEST_BANK, teleport = true)
        useOnHeld("torstol", "4dose2attack")
        idle(2)
        expectCarrying("4dose2combat")
        expectOnlyBit(39)
    }

    @Test
    fun GameTestState.`a super combat potion outside the bank sets nothing`() = task(HerbloreMixes::class) {
        superCombatKit()
        standAt(WEST_BANK.translateZ(20), teleport = true)
        useOnHeld("torstol", "4dose2attack")
        idle(2)
        expectCarrying("4dose2combat")
        expectNoBits()
    }

    @Test
    fun GameTestState.`40 the twentieth mahogany plank made in the lumber yard`() = task(ExtraUtilitySpells::class) {
        setLevel("magic", 86)
        setVarbit("spellbook", LUNAR)
        setVarbit("dream_prog", 28) // the spell is a Dream Mentor reward (unlock gate)
        give("astralrune", 10)
        give("naturerune", 10)
        give("earthrune", 100)
        give("coins", 5000)
        give("mahogany_logs")
        standAt(LUMBER_YARD, teleport = true)
        // Nineteen planks already made there (the WIDE counter in diary_counts3 slots 17-18).
        server("19 planks so far") { p -> repeat(19) { AchievementDiaries().progress(p, DiaryTask.VarrockPlankMake, need = 20) } }
        castOnHeld("magic_spellbook:plank_make", "mahogany_logs")
        idle(3)
        expectCarrying("plank_mahogany")
        expectOnlyBit(40)
    }

    @Test
    fun GameTestState.`41 a summer pie baked in the cooking guild`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("uncooked_summer_pie")
        standAt(GUILD_RANGE.translateZ(-1), teleport = true)
        pinRandom(0) // the burn roll (statRandom): 0 cooks it
        useOnLoc("uncooked_summer_pie", "fai_varrock_range", near = GUILD_RANGE, radius = 3)
        idle(10)
        expectCarrying("summer_pie")
        expectOnlyBit(41)
    }

    @Test
    fun GameTestState.`42 ten rune darts fletched in varrock after the tips`() = task(Fletching::class) {
        setLevel("fletching", 81)
        give("rune_dart_tip", 10)
        give("feather", 10)
        standAt(WEST_BANK, teleport = true)
        server("rune dart tips smithed at the west anvil (part 0)") { p ->
            AchievementDiaries().progressPart(p, DiaryTask.VarrockRuneDarts, part = 0, parts = 2)
        }
        useOnHeld("feather", "rune_dart_tip")
        idle(6)
        expectCarrying("rune_dart", 10)
        expectOnlyBit(42)
    }

    @Test
    fun GameTestState.`rune darts fletched without the smithing half set nothing`() = task(Fletching::class) {
        setLevel("fletching", 81)
        give("rune_dart_tip", 10)
        give("feather", 10)
        standAt(WEST_BANK, teleport = true)
        useOnHeld("feather", "rune_dart_tip")
        idle(6)
        expectCarrying("rune_dart", 10)
        expectNoBits()
    }

    @Test
    fun GameTestState.`43 a hundred earth runes in one craft`() = task(Runecraft::class) {
        // 78 Runecraft: four earth runes per essence (a multiple every 26 levels), 25 essence = 100.
        setLevel("runecrafting", 78)
        give("blankrune_high", 25)
        standAt(EARTH_ALTAR, teleport = true)
        locOp("earth_altar", "Craft-rune", near = EARTH_ALTAR, radius = 12)
        expectCarrying("earthrune", 100)
        // Varrock Easy's "Craft some Earth runes" (bit 12) lands with it.
        expectBits(12, 43)
    }

    @Test
    fun GameTestState.`ninety-six earth runes set nothing`() = task(Runecraft::class) {
        setLevel("runecrafting", 78)
        give("blankrune_high", 24)
        standAt(EARTH_ALTAR, teleport = true)
        locOp("earth_altar", "Craft-rune", near = EARTH_ALTAR, radius = 12)
        expectCarrying("earthrune", 96)
        expectBits(12) // only the Easy task
        expectVarbit("varrock_elite_count", 0)
    }

    private companion object {
        const val LUNAR = 2
        /** Varrock West Bank (Quest Helper VarrockElite bank zone 3179-3191 x 3432-3448). */
        val WEST_BANK = CoordGrid(3185, 3440, 0)
        /** Inside the Lumber Yard fence (QH lumb zone 3300-3313 x 3493-3501). */
        val LUMBER_YARD = CoordGrid(3306, 3497, 0)
        /** The Cooks' Guild ground-floor range (cache map 3145,3453). */
        val GUILD_RANGE = CoordGrid(3145, 3453, 0)
        /** The Earth Altar (LumbridgeDiaryMediumTest). */
        val EARTH_ALTAR = CoordGrid(2658, 4839, 0)
    }
}
