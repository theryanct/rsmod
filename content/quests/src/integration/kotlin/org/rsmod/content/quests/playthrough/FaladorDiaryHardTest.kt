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
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.roguesden.RoguesDenScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FaladorEasyScript
import org.rsmod.content.other.diaries.FaladorHardScript
import org.rsmod.content.other.diaries.WarriorsGuildDoor
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.grimtales.GrimTales.Companion.GRIM_TALES
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Falador Hard (world 2026-12-07): each hook runs through its real handler and the task varps must
 * then hold exactly that Quest Helper bit (FaladorHard: bits 26-31, then 32-36 in the second varp).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FaladorDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Falador task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
        expectVarbit("falador_hard_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Falador task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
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
    fun GameTestState.`27 sir renitee changes the crest to saradomin`() = task(FaladorEasyScript::class) {
        setLevel("construction", 16)
        setLevel("prayer", 70)
        give("coins", 5000)
        talk("poh_herald_of_falador", at = RENITEE, options = CREST_CHANGE + "Saradomin")
        expectHeard("Ah, the great god Saradomin!")
        expectNotCarrying("coins")
        // Asking Sir Renitee about the crest is also Easy 0 ("Find out what your family crest is").
        server("Falador bits 0 (crest asked) + 27") { p ->
            assertEquals((1L shl 27) or 1L, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
        expectVarbit("falador_hard_count", 1)
    }

    @Test
    fun GameTestState.`a saradomin crest needs 70 prayer`() = task(FaladorEasyScript::class) {
        setLevel("construction", 16)
        setLevel("prayer", 69)
        give("coins", 5000)
        talk("poh_herald_of_falador", at = RENITEE, options = CREST_CHANGE + "Saradomin")
        expectHeard("I will not let you have a divine symbol unless you have level 70 prayer.")
        expectCarrying("coins", 5000)
        // Only Easy 0 (the crest asked about), not Hard 27.
        server("Falador bit 0 only") { p ->
            assertEquals(1L, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
    }

    @Test
    fun GameTestState.`33 cracking a lobby wall safe in the rogues' den`() = task(RoguesDenScript::class) {
        setLevel("thieving", 99)
        standAt(SAFE.translateZ(-1), teleport = true)
        // The crack roll (statRandom), then the loot roll: 0 = 10 coins.
        pinRandom(0, 0)
        locOp("roguesden_walldecor_safe", "Crack", near = SAFE, radius = 1)
        idle(6)
        expectCarrying("coins", 10)
        expectOnlyBit(33)
    }

    @Test
    fun GameTestState.`34 recharging prayer at the port sarim church in full proselyte`() =
        task(AltarPraying::class) {
            // Proselyte armour's wear requirements: 30 Defence, 20 Prayer (cache params), The Slug Menace (Wiki).
            setLevel("defence", 30)
            setLevel("prayer", 52)
            completeOtherQuest(SLUG_MENACE)
            for (piece in listOf("basic_tk_rank2_helm", "basic_tk_rank2_body", "basic_tk_rank2_plateskirt")) {
                give(piece)
                wear(piece)
            }
            server("prayer below full") { p -> p.statSub(stats.prayer, 10, 0) }
            standAt(SARIM_ALTAR.translateZ(-2), teleport = true)
            locOp("altar", "Pray-at", near = SARIM_ALTAR, radius = 2)
            idle(2)
            expectOnlyBit(34)
        }

    @Test
    fun GameTestState.`35 entering the warriors' guild`() = task(WarriorsGuildDoor::class) {
        setLevel("attack", 65)
        setLevel("strength", 65)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("warguild_door_front", "Open", near = GUILD_OUTSIDE, radius = 1, from = GUILD_OUTSIDE)
        idle(3)
        expectNear(GUILD_INSIDE, 0)
        expectOnlyBit(35)
    }

    @Test
    fun GameTestState.`the warriors' guild turns away 129 combined`() = task(WarriorsGuildDoor::class) {
        setLevel("attack", 65)
        setLevel("strength", 64)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("warguild_door_front", "Open", near = GUILD_OUTSIDE, radius = 1, from = GUILD_OUTSIDE)
        idle(3)
        expectNear(GUILD_OUTSIDE, 0)
        expectNoBits()
    }

    /**
     * Stands at [at], then equips [hat]. The dwarven helmet's Wiki wear requirements (50 Defence,
     * Grim Tales) are met first; the item leaving the inventory proves the equip happened.
     */
    private fun PlaythroughBuilder.equipHatAt(at: CoordGrid, hat: String) {
        setLevel("defence", 50)
        completeOtherQuest(GRIM_TALES)
        standAt(at, teleport = true)
        give(hat)
        wear(hat)
        expectNotCarrying(hat)
    }

    @Test
    fun GameTestState.`36 equipping a dwarven helmet in the dwarven mine`() =
        task(FaladorHardScript::class) {
            equipHatAt(DWARVEN_MINE, "grim_wear_helmet")
            expectOnlyBit(36)
        }

    @Test
    fun GameTestState.`36 equipping a dwarven helmet in the mining guild`() =
        task(FaladorHardScript::class) {
            equipHatAt(MINING_GUILD, "grim_wear_helmet")
            expectOnlyBit(36)
        }

    @Test
    fun GameTestState.`a dwarven helmet equipped on falador's surface doesn't count`() =
        task(FaladorHardScript::class) {
            equipHatAt(FALADOR_SURFACE, "grim_wear_helmet")
            expectNoBits()
        }

    @Test
    fun GameTestState.`another hat equipped in the dwarven mine doesn't count`() =
        task(FaladorHardScript::class) {
            equipHatAt(DWARVEN_MINE, "bronze_med_helm")
            expectNoBits()
        }

    private companion object {
        /** The Dwarven Mine crevice's west tile, as FaladorDiaryMediumTest's CREVICE_WEST. */
        val DWARVEN_MINE = CoordGrid(3028, 9806, 0)
        /**
         * Inside the Mining Guild (MiningGuild.kt box), south of RockCommon's mine box (z 9760+):
         * the Motherlode exit tile, Motherlode.kt GUILD_OUTSIDE.
         */
        val MINING_GUILD = CoordGrid(3054, 9743, 0)
        /** Falador, as FaladorDiaryEasyTest's SARAH. */
        val FALADOR_SURFACE = CoordGrid(3036, 3294, 0)
        /** Sir Renitee (Wiki map 2982,3341 plane 1), as FaladorDiaryEasyTest. */
        val RENITEE = CoordGrid(2982, 3341, 1)
        val CREST_CHANGE =
            listOf(
                "I don't know, what can you do for me?",
                "Can you see if I have a family crest?",
                "I don't like that crest. Can I have a different one?",
            )
        /** A lobby wall safe (cache map: 3055,4977 plane 1). */
        val SAFE = CoordGrid(3055, 4977, 1)
        /** The Port Sarim (Rimmington) church altar (cache map). */
        val SARIM_ALTAR = CoordGrid(2995, 3177, 0)
        val GUILD_OUTSIDE = CoordGrid(2877, 3546, 0)
        val GUILD_INSIDE = CoordGrid(2876, 3546, 0)
    }
}
