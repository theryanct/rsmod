package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.spells.events.CastleWarsBarrageEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.ArdougneEliteScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.YanilleBasementDoor
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.fletching.Fletching
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Ardougne Elite (QH ArdougneElite bits 38-45). Not driven here: the torstol harvest and rooftop lap
 * (one-line hooks beside tested Medium ones) and the string/limbs halves of the crossbow (set
 * server-side). The Salve is credited on wearing the imbued amulet; Ice Barrage via Castle Wars's event.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArdougneDiaryEliteTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Ardougne task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Ardougne), "bits")
        }
        expectVarbit("ardougne_elite_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Ardougne task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Ardougne), "bits")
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
    fun GameTestState.`38 a manta ray cooked in port khazard`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("raw_mantaray")
        standAt(KHAZARD_FIRE.translateZ(-1), teleport = true)
        pinRandom(0) // the burn roll: 0 cooks it
        useOnLoc("raw_mantaray", "fire_cook", near = KHAZARD_FIRE, radius = 3)
        idle(10)
        expectCarrying("mantaray")
        expectOnlyBit(38)
    }

    @Test
    fun GameTestState.`39 picking the yanille basement lock`() = task(YanilleBasementDoor::class) {
        setLevel("thieving", 82)
        give("lockpick")
        standAt(BASEMENT, teleport = true)
        locOp("toollock5", "Pick-lock", near = DOOR, radius = 2)
        idle(4)
        expectNear(DUNGEON, radius = 0)
        expectOnlyBit(39)
    }

    @Test
    fun GameTestState.`the yanille basement lock needs a lockpick`() = task(YanilleBasementDoor::class) {
        setLevel("thieving", 82)
        standAt(BASEMENT, teleport = true)
        locOp("toollock5", "Pick-lock", near = DOOR, radius = 2)
        idle(4)
        expectNear(BASEMENT, radius = 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`40 a rune crossbow strung in yanille completes the set`() = task(Fletching::class) {
        setLevel("fletching", 69)
        give("xbows_crossbow_unstrung_runite")
        give("xbows_crossbow_string")
        standAt(YANILLE, teleport = true)
        server("string, limbs, stock and unstrung done (parts 0-3)") { p ->
            repeat(4) { AchievementDiaries().progressPart(p, DiaryTask.ArdyRuneCrossbow, part = it, parts = 5) }
        }
        useOnHeld("xbows_crossbow_string", "xbows_crossbow_unstrung_runite")
        idle(4)
        expectCarrying("xbows_crossbow_runite")
        expectOnlyBit(40)
    }

    @Test
    fun GameTestState.`a rune crossbow strung without the earlier steps sets nothing`() = task(Fletching::class) {
        setLevel("fletching", 69)
        give("xbows_crossbow_unstrung_runite")
        give("xbows_crossbow_string")
        standAt(YANILLE, teleport = true)
        useOnHeld("xbows_crossbow_string", "xbows_crossbow_unstrung_runite")
        idle(4)
        expectCarrying("xbows_crossbow_runite")
        expectNoBits()
    }

    @Test
    fun GameTestState.`41 pickpocketing a hero`() = task(Thieving::class) {
        setLevel("thieving", 99)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        // A pickpocket can fail (stun); a few tries, as a player would.
        repeat(4) {
            npcOp("hero", "Pickpocket", at = HERO, expectDialogue = false)
            idle(12)
        }
        expectOnlyBit(41)
    }

    @Test
    fun GameTestState.`42 wearing a salve amulet imbued at nightmare zone`() = task(ArdougneEliteScript::class) {
        give("nzone_salve_amulet")
        wear("nzone_salve_amulet")
        expectOnlyBit(42)
    }

    @Test
    fun GameTestState.`a plain salve amulet sets nothing`() = task(ArdougneEliteScript::class) {
        give("crystalshard_necklace")
        wear("crystalshard_necklace")
        expectNoBits()
    }

    @Test
    fun GameTestState.`45 an ice barrage landing in castle wars`() =
        runGameTest(ArdougneEliteScript::class, DiaryTabScript::class) {
            assertEquals(0L, AchievementDiaries().taskBits(player, DiaryRegion.Ardougne), "before")
            // Castle Wars publishes this when a barrage lands on an opponent (CastleWarsTest covers that).
            eventBus.publish(CastleWarsBarrageEvent(player, player))
            assertEquals(1L shl 45, AchievementDiaries().taskBits(player, DiaryRegion.Ardougne), "bits")
        }

    private companion object {
        /** A cooking fire in Port Khazard (cache map 2661,3156). */
        val KHAZARD_FIRE = CoordGrid(2661, 3156, 0)
        val DOOR = CoordGrid(2601, 9482, 0)
        val BASEMENT = CoordGrid(2601, 9481, 0)
        val DUNGEON = CoordGrid(2601, 9482, 0)
        /** South-east Yanille by the anvils (Quest Helper's yanille zone). */
        val YANILLE = CoordGrid(2608, 3088, 0)
        /** The hero spawn in East Ardougne (npcs_members.toml 0_41_51_6_24). */
        val HERO = CoordGrid(2630, 3288, 0)
    }
}
