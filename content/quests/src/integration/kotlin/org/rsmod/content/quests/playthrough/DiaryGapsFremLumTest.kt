package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.RiverLumRaftScript
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.dorgesh.DorgeshCourse
import org.rsmod.content.skills.hunter.Hunter
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Diary gaps, Fremennik + Lumbridge (skilling 2026-12-08): Cerulean twitch (Fremennik Easy 1),
 * River Lum grapple (Lumbridge Medium 14), Ava's accumulator (Lumbridge Medium 15) and the
 * Dorgesh-Kaan pylon (Lumbridge Elite 37).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryGapsFremLumTest {
    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    private fun PlaythroughBuilder.expectBits(region: DiaryRegion, bits: Long) {
        server("$region task bits") { p -> assertEquals(bits, AchievementDiaries().taskBits(p, region), "bits") }
    }

    private fun PlaythroughBuilder.grappleKit() {
        give("crossbow")
        give("xbows_grapple_tip_bolt_mithril_rope")
        wear("crossbow")
        wear("xbows_grapple_tip_bolt_mithril_rope")
    }

    @Test
    fun GameTestState.`1 a cerulean twitch`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, Hunter::class) {
                // 99 Hunter: the snare always catches (hunter.tsv chart).
                setLevel("hunter", 99)
                give("hunting_ojibway_bird_snare")
                standAt(TWITCH_STAND, teleport = true)
                heldOp("hunting_ojibway_bird_snare", "Lay")
                idle(40)
                server("the snare caught") { _ ->
                    val scope = world!!
                    val locs = scope.findLocs(TWITCH_STAND).filter { it.coords == TWITCH_STAND }.map { scope.locTypes[it].internalName }.toList()
                    check("full_polar" in locs.joinToString()) { "the trap tile holds $locs" }
                }
                locOp("hunting_ojibway_trap_full_polar", "Check", near = TWITCH_STAND, radius = 2)
                idle(4)
                expectBits(DiaryRegion.Fremennik, 1L shl 1)
            }
        ) {
            world = this
            val bird = npcTypes.values.first { it.internalName == "hunting_bird_polar" }
            NpcWanderRules.holdInPlace(bird.id)
            allocZoneCollision(TWITCH_SPAWN)
            spawnNpc(TWITCH_SPAWN, bird)
        }
    }

    @Test
    fun GameTestState.`14 grappling across the river lum`() = task(RiverLumRaftScript::class) {
        setLevel("agility", 8)
        setLevel("strength", 19)
        setLevel("ranged", 37)
        grappleKit()
        standAt(RiverLum.WEST, teleport = true)
        locOp("xbows_raft_br", "Grapple", near = RiverLum.RAFT, radius = 4, from = RiverLum.WEST)
        idle(4)
        expectNear(RiverLum.EAST, radius = 1)
        expectBits(DiaryRegion.Lumbridge, 1L shl 14)
    }

    @Test
    fun GameTestState.`the raft barehanded at 48 agility crosses without the task`() = task(RiverLumRaftScript::class) {
        setLevel("agility", 48)
        standAt(RiverLum.WEST, teleport = true)
        locOp("xbows_raft_br", "Grapple", near = RiverLum.RAFT, radius = 4, from = RiverLum.WEST)
        idle(4)
        expectNear(RiverLum.EAST, radius = 1)
        expectBits(DiaryRegion.Lumbridge, 0)
    }

    @Test
    fun GameTestState.`15 buying an accumulator from ava`() = task(AnimalMagnetism::class) {
        setOtherQuestState(ANIMAL_MAGNETISM, ANIMAL_MAGNETISM.complete)
        setLevel("ranged", 50)
        give("steel_arrow", 75)
        give("coins", 999)
        talk(
            "anma_assistant",
            at = AVA,
            options = listOf("Devices, please.", "Ava's accumulator (75 steel arrows and 999 coins or an attractor)"),
        )
        idle(2)
        expectCarrying("anma_50_reward")
        expectNotCarrying("steel_arrow")
        expectNotCarrying("coins")
        expectBits(DiaryRegion.Lumbridge, 1L shl 15)
    }

    @Test
    fun GameTestState.`37 grappling a dorgesh-kaan pylon`() = task(DorgeshCourse::class) {
        setVarbit("dttd_main", 13)
        setLevel("agility", 70)
        setLevel("strength", 70)
        setLevel("ranged", 70)
        grappleKit()
        standAt(PYLON_FROM, teleport = true)
        locOp("dorgesh_pylon_grapple_base", "Grapple", near = PYLON, radius = 6, from = PYLON_FROM)
        idle(10)
        expectNear(PYLON_TO, radius = 1)
        expectBits(DiaryRegion.Lumbridge, 1L shl 37)
    }

    private object RiverLum {
        val RAFT = CoordGrid(3252, 3179, 0)
        val WEST = RiverLumRaftScript.WEST_BANK
        val EAST = RiverLumRaftScript.EAST_BANK
    }

    private companion object {
        /** A hunting_bird_polar spawn in the Rellekka Hunter area (npcs_members.toml). */
        val TWITCH_SPAWN = CoordGrid(2709, 3806, 0)
        val TWITCH_STAND = CoordGrid(2707, 3805, 0)
        /** Ava, generic-shops npcs.toml 0_48_52_22_29 (Draynor Manor). */
        val AVA = CoordGrid(3094, 3357, 0)
        /** DorgeshCourse.PYLONS[0]: Turgall's side to the first landing; the pylon between. */
        /** Within the 8-tile grapple range of the pylon (the landing tile itself is 11 away). */
        val PYLON_FROM = CoordGrid(2718, 5242, 3)
        val PYLON_TO = CoordGrid(2709, 5238, 3)
        val PYLON = CoordGrid(2710, 5241, 3)
    }
}
