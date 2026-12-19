package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.DesertEliteScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.construction.Taxidermist
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.fletching.Fletching
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Desert Elite (QH DesertElite, varp2 bits 2, 4-8 = 34, 36-40). Not driven: the Grand Gold Chest
 * (a Pyramid Plunder run to room 8). The KQ head: stuffed by the Canifis taxidermist, then the
 * mounted head's Talk-to (placed directly: the Skill Hall build is Construction's own test).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertDiaryEliteTest {
    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("desert task bits") { p -> assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits") }
    }

    @Test
    fun GameTestState.`34 a wild pie baked in the nardah clay oven`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("uncooked_wild_pie")
        standAt(OVEN.translate(0, -1), teleport = true)
        pinRandom(0) // the burn roll (statRandom): 0 cooks it
        useOnLoc("uncooked_wild_pie", "elid_clay_oven", near = OVEN, radius = 3)
        idle(10)
        expectCarrying("wild_pie")
        expectBits(1L shl 34)
    }

    @Test
    fun GameTestState.`36 ice barrage on a foe in the desert`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, DesertEliteScript::class) {
                standAt(VULTURES, teleport = true)
                server("an ice barrage lands") { p ->
                    val scope = world!!
                    val barrage = scope.objTypes.values.first { it.internalName == "94_ice_barrage" }
                    scope.eventBus.publish(SpellHitEvent(p, p, barrage))
                }
                expectBits(1L shl 36)
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`37 dragon darts at the bedabin camp`() = task(Fletching::class) {
        setLevel("fletching", 95)
        give("dragon_dart_tip", 10)
        give("feather", 10)
        standAt(BEDABIN, teleport = true)
        useOnHeld("feather", "dragon_dart_tip")
        idle(6)
        expectCarrying("dragon_dart", 10)
        expectBits(1L shl 37)
    }

    @Test
    fun GameTestState.`the taxidermist stuffs a kq head for 50,000 coins`() = task(Taxidermist::class) {
        give("poh_trophydrop_kalphitequeen")
        give("coins", 50_000)
        useOnNpc("poh_trophydrop_kalphitequeen", "poh_taxidermist", options = listOf("Yes please"), at = TAXIDERMIST)
        idle(2)
        expectCarrying("poh_trophydrop_kalphitequeen_stuffed")
        expectNotCarrying("coins")
        expectNotCarrying("poh_trophydrop_kalphitequeen")
    }

    @Test
    fun GameTestState.`38 talking to the mounted kq head`() = task(Taxidermist::class) {
        placeLoc("poh_trophy_kalphitequeen_gilded", KQ_HEAD)
        standAt(KQ_HEAD.translate(0, -1), teleport = true)
        locOp("poh_trophy_kalphitequeen_gilded", "Talk-to", near = KQ_HEAD, radius = 1, options = listOf("You don't scare me!"))
        expectBits(1L shl 38)
    }

    @Test
    fun GameTestState.`40 85 prayer restored at the sophanem altar`() = task(AltarPraying::class) {
        setLevel("prayer", 99)
        server("drain prayer by 90") { it.statSub(stats.prayer, constant = 90, percent = 0) }
        standAt(SOPHANEM_ALTAR.translate(0, -1), teleport = true)
        locOp("contact_high_priest_temple_altar", "Pray-at", near = SOPHANEM_ALTAR, radius = 2, expectDialogue = false)
        idle(2)
        expectBits(1L shl 40)
    }

    @Test
    fun GameTestState.`fewer than 85 points at the sophanem altar sets nothing`() = task(AltarPraying::class) {
        setLevel("prayer", 99)
        server("drain prayer by 50") { it.statSub(stats.prayer, constant = 50, percent = 0) }
        standAt(SOPHANEM_ALTAR.translate(0, -1), teleport = true)
        locOp("contact_high_priest_temple_altar", "Pray-at", near = SOPHANEM_ALTAR, radius = 2, expectDialogue = false)
        idle(2)
        expectBits(0)
    }

    private companion object {
        /** elid_clay_oven, Nardah (cache map). */
        val OVEN = CoordGrid(3433, 2885, 0)
        /** Quest Helper DesertElite's rag vultures. */
        val VULTURES = CoordGrid(3334, 2865, 0)
        /** Inside Quest Helper DesertElite's bed zone (Bedabin Camp). */
        val BEDABIN = CoordGrid(3171, 3035, 0)
        /** poh_taxidermist spawn (construction taxidermist_npcs.toml, Wiki map 3479,3484). */
        val TAXIDERMIST = CoordGrid(3479, 3484, 0)
        /** Open desert: the trophy stays on the real map for the tests after this one (rsmod-backlog#1101), so nobody may walk here. */
        val KQ_HEAD = CoordGrid(3358, 2874, 0)
        /** contact_high_priest_temple_altar (cache map). */
        val SOPHANEM_ALTAR = CoordGrid(3280, 2774, 0)
    }
}
