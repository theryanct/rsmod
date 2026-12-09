package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.golem.TheGolem
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid.Companion.SPIRITS_OF_THE_ELID
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/** Diary gaps, Desert Medium (skilling 2026-12-08): Quest Helper bits 15, 18, 19. */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryGapsDesertTest {
    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("desert task bits") { p -> assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits") }
    }

    @Test
    fun GameTestState.`15 stealing a feather from the desert phoenix`() = task(TheGolem::class) {
        setLevel("thieving", 99)
        pinRandom(0) // the grab roll (statRandom): 0 succeeds (99 still fails ~6%)
        npcOp("golem_phoenix", "Grab-feather", at = PHOENIX, expectDialogue = false)
        idle(2)
        expectCarrying("golem_phoenixfeather")
        expectBits(1L shl 15)
    }

    @Test
    fun GameTestState.`the phoenix needs 25 thieving`() = task(TheGolem::class) {
        setLevel("thieving", 24)
        npcOp("golem_phoenix", "Grab-feather", at = PHOENIX, expectDialogue = false)
        idle(2)
        expectNotCarrying("golem_phoenixfeather")
        expectBits(0)
    }

    @Test
    fun GameTestState.`18 praying at the elidinis statuette with prayer missing`() = task(SpiritsOfTheElid::class) {
        setOtherQuestState(SPIRITS_OF_THE_ELID, SPIRITS_OF_THE_ELID.complete)
        setLevel("prayer", 50)
        server("drain prayer") { it.statSub(stats.prayer, constant = 20, percent = 0) }
        standAt(STATUETTE.translate(0, -2), teleport = true)
        locOp("elid_statuette_placed", "Pray-at", near = STATUETTE, radius = 2, expectDialogue = false)
        server("prayer restored") { p -> assertEquals(50, p.prayerLvl, "prayer") }
        expectBits(1L shl 18)
    }

    @Test
    fun GameTestState.`praying at full prayer sets nothing`() = task(SpiritsOfTheElid::class) {
        setOtherQuestState(SPIRITS_OF_THE_ELID, SPIRITS_OF_THE_ELID.complete)
        standAt(STATUETTE.translate(0, -2), teleport = true)
        locOp("elid_statuette_placed", "Pray-at", near = STATUETTE, radius = 2, expectDialogue = false)
        expectBits(0)
    }

    @Test
    fun GameTestState.`19 a combat potion in the desert`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 36)
        give("harralandervial")
        give("ground_desert_goat_horn")
        standAt(POLLNIVNEACH, teleport = true)
        useOnHeld("ground_desert_goat_horn", "harralandervial")
        idle(3)
        expectCarrying("3dosecombat")
        expectBits(1L shl 19)
    }

    @Test
    fun GameTestState.`a combat potion in lumbridge sets nothing`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 36)
        give("harralandervial")
        give("ground_desert_goat_horn")
        standAt(LUMBRIDGE, teleport = true)
        useOnHeld("ground_desert_goat_horn", "harralandervial")
        idle(3)
        expectCarrying("3dosecombat")
        expectBits(0)
    }

    private companion object {
        /** golem_phoenix spawn (npcs_members_infobox). */
        val PHOENIX = CoordGrid(3419, 3155, 0)
        /** Wiki "Elidinis Statuette" map pin, Nardah. */
        val STATUETTE = CoordGrid(3426, 2930, 0)
        val POLLNIVNEACH = CoordGrid(3359, 2970, 0)
        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
    }
}
