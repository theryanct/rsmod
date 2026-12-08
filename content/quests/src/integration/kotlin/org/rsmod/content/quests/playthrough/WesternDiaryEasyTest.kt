package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.WesternEasyScript
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.fletching.Fletching
import org.rsmod.content.skills.hunter.Hunter
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.runecraft.EssenceMine
import org.rsmod.content.travel.minigames.MinigameTeleportScript
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Western Provinces Easy (skilling 2026-12-06). Each task runs through its REAL hook; the region's
 * task varps (`western_achievement_diary`, Quest Helper WesternEasy bits 1-11) must then hold
 * exactly that task's bit. Pest Control, Gnome Ball and the chompy hat are blocked (BACKLOG): the
 * claim test sets the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WesternDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Western task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
        }
        expectVarbit("western_easy_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Western task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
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

    /**
     * The playthrough runner spawns npcs per step, so the snare's bird is placed first at its real
     * Piscatoris spawn (0_36_56_41_17; setup, not the task). The task itself is the real Lay and
     * Check ops.
     */
    @Test
    fun GameTestState.`1 a copper longtail in the piscatoris hunter area`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, Hunter::class) {
                longtail { world!! }
            }
        ) {
            world = this
            val bird = npcTypes.values.first { it.internalName == "hunting_bird_woodland" }
            // Held on its spawn so it stays within the snare's 8 tiles (as HunterNotedGatheringTest).
            NpcWanderRules.holdInPlace(bird.id)
            allocZoneCollision(LONGTAIL_SPAWN)
            spawnNpc(LONGTAIL_SPAWN, bird)
        }
    }

    private fun PlaythroughBuilder.longtail(world: () -> GameTestScope) {
        // 99 Hunter: the snare always catches (hunter.tsv chart, high 390/256).
        setLevel("hunter", 99)
        give("hunting_ojibway_bird_snare")
        standAt(LONGTAIL_STAND, teleport = true)
        heldOp("hunting_ojibway_bird_snare", "Lay")
        server("the snare is laid with a longtail in range") { p ->
            val scope = world()
            val locs = scope.findLocs(LONGTAIL_STAND).filter { it.coords == LONGTAIL_STAND }.map { scope.locTypes[it].internalName }.toList()
            val birds =
                scope.npcRepo.findAll(org.rsmod.map.zone.ZoneKey.from(LONGTAIL_STAND), 1)
                    .map { "${it.visType.internalName}@${it.coords} multi=${it.visType.isMultiNpc}" }
                    .toList()
            check("hunting_ojibway_trap" in locs) {
                "no laid snare on $LONGTAIL_STAND: locs=$locs player=${p.coords} birds=$birds"
            }
            check(p.queueList.isNotEmpty) { "the snare's check isn't queued (delayed=${p.isDelayed} coroutine=${p.activeCoroutine})" }
            check(birds.any { "hunting_bird_woodland" in it }) { "no longtail near the snare: $birds" }
        }
        idle(40)
        server("the snare caught") { p ->
            val scope = world()
            val locs = scope.findLocs(LONGTAIL_STAND).filter { it.coords == LONGTAIL_STAND }.map { scope.locTypes[it].internalName }.toList()
            val birds =
                scope.npcRepo.findAll(org.rsmod.map.zone.ZoneKey.from(LONGTAIL_STAND), 1)
                    .map { "${it.visType.internalName}@${it.coords}" }
                    .toList()
            check("full_woodland" in locs.joinToString()) {
                "the trap tile holds $locs after 40 ticks (player=${p.coords} birds=$birds " +
                    "queued=${p.queueList.isNotEmpty} delayed=${p.isDelayed} coroutine=${p.activeCoroutine} " +
                    "same player=${p === scope.player})"
            }
        }
        locOp("hunting_ojibway_trap_full_woodland", "Check", near = LONGTAIL_STAND, radius = 2)
        idle(4)
        expectCarrying("hunting_ojibway_bird_snare")
        expectOnlyBit(1)
    }

    @Test
    fun GameTestState.`3 iron ore at the piscatoris mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(PISCATORIS_IRON_STAND, teleport = true)
        locOp("ironrock1", "Mine", near = PISCATORIS_IRON, radius = 2)
        idle(60)
        expectCarrying("iron_ore")
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`4 a lap of the gnome agility course`() = task(Agility::class) {
        standAt(GNOME_START, teleport = true)
        locOp("gnome_log_balance1", "Walk-across", near = CoordGrid(2474, 3435, 0), radius = 2)
        idle(10)
        locOp("obstical_net2", "Climb-over", near = CoordGrid(2473, 3425, 0), radius = 3)
        idle(5)
        locOp("climbing_branch", "Climb", near = CoordGrid(2473, 3422, 1), radius = 3)
        idle(5)
        locOp("balancing_rope", "Walk-on", near = CoordGrid(2478, 3420, 2), radius = 3)
        idle(10)
        locOp("climbing_tree", "Climb-down", near = CoordGrid(2486, 3419, 2), radius = 3)
        idle(5)
        locOp("obstical_net3", "Climb-over", near = CoordGrid(2485, 3426, 0), radius = 3)
        idle(5)
        locOp("obstical_pipe3_1", "Squeeze-through", near = CoordGrid(2484, 3431, 0), radius = 2)
        idle(12)
        expectOnlyBit(4)
    }

    /**
     * The test world allocates zone collision lazily, and ProtectedAccess.telejump refuses an
     * unallocated zone ("Invalid teleport!"), so the landing's zone is allocated first (live, every
     * zone is loaded).
     */
    private fun GameTestState.pestTask(block: PlaythroughBuilder.(() -> GameTestScope) -> Unit) {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, MinigameTeleportScript::class) {
                block { world!! }
            }
        ) {
            world = this
            allocZoneCollision(PEST_CONTROL_LANDING)
        }
    }

    /** After the pick: what the client was sent since the spell click, if the teleport never happened. */
    private fun PlaythroughBuilder.castDiagnosis(world: () -> GameTestScope) {
        server("the cast finished") { p ->
            val sent = world().client.outgoingMessages
            check(p.coords.chebyshevDistance(PEST_CONTROL_LANDING) <= 3) {
                "no teleport: at ${p.coords}; sent ${sent.map { it::class.simpleName }.distinct()}; messages " +
                    "${world().client.filterIsInstance<MessageGame>().map { it.message }}"
            }
        }
    }

    @Test
    fun GameTestState.`7 the minigame teleport to pest control`() = pestTask { world ->
        // The Wiki's 40+ combat for the Pest Control destination.
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 60)
        // A fresh test world's map clock is within combat_activecombat_delay of lastcombat (0), so the
        // spell would say "You can't use this teleport while you are in combat."
        idle(10)
        ifButton("magic_spellbook:teleport_minigame_standard", settle = false)
        // The menu's coroutine is suspended here, so the server step leaves it open.
        server("the minigame menu is open") { p ->
            check(p.ui.modals.isNotEmpty() && p.activeCoroutine?.isSuspended == true) {
                "no menu after the spell click: modals=${p.ui.modals.values} overlays=${p.ui.overlays.values} " +
                    "coroutine=${p.activeCoroutine} delayed=${p.isDelayed} interaction=${p.interaction}"
            }
        }
        // The menu's 13th row (0-based 12): Pest Control.
        pauseButton("menu:lj_layer1", 12)
        server("the cast started") { p ->
            check(p.isDelayed || p.coords.chebyshevDistance(PEST_CONTROL_LANDING) <= 3) {
                "no cast after the pick: modals=${p.ui.modals.values} coroutine=${p.activeCoroutine} " +
                    "suspended=${p.activeCoroutine?.isSuspended} at ${p.coords}"
            }
        }
        idle(20)
        castDiagnosis(world)
        expectNear(PEST_CONTROL_LANDING, radius = 3)
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`7 the pest control teleport below 40 combat sets nothing`() = pestTask { world ->
        // A fresh test world's map clock is within combat_activecombat_delay of lastcombat (0), so the
        // spell would say "You can't use this teleport while you are in combat."
        idle(10)
        ifButton("magic_spellbook:teleport_minigame_standard", settle = false)
        // The menu's coroutine is suspended here, so the server step leaves it open.
        server("the minigame menu is open") { p ->
            check(p.ui.modals.isNotEmpty() && p.activeCoroutine?.isSuspended == true) {
                "no menu after the spell click: modals=${p.ui.modals.values} overlays=${p.ui.overlays.values} " +
                    "coroutine=${p.activeCoroutine} delayed=${p.isDelayed} interaction=${p.interaction}"
            }
        }
        pauseButton("menu:lj_layer1", 12)
        server("the cast started") { p ->
            check(p.isDelayed || p.coords.chebyshevDistance(PEST_CONTROL_LANDING) <= 3) {
                "no cast after the pick: modals=${p.ui.modals.values} coroutine=${p.activeCoroutine} " +
                    "suspended=${p.activeCoroutine?.isSuspended} at ${p.coords}"
            }
        }
        idle(20)
        castDiagnosis(world)
        expectNear(PEST_CONTROL_LANDING, radius = 3)
        expectNoBits()
    }

    @Test
    fun GameTestState.`8 a swamp toad from the pen north-west of the grand tree`() = task(WesternEasyScript::class) {
        pickUp("swamp_toad", near = TOAD_PEN, radius = 3)
        expectCarrying("swamp_toad")
        expectOnlyBit(8)
    }

    @Test
    fun GameTestState.`a swamp toad south of the stronghold sets nothing`() = task(WesternEasyScript::class) {
        pickUp("swamp_toad", near = SOUTH_TOADS, radius = 3)
        expectCarrying("swamp_toad")
        expectNoBits()
    }

    @Test
    fun GameTestState.`9 brimstail's essence mine teleport`() = task(EssenceMine::class) {
        completeOtherQuest(RUNE_MYSTERIES)
        npcOp("gnome_brimstail_2op", "Teleport", at = BRIMSTAIL, expectDialogue = false)
        expectOnlyBit(9)
    }

    @Test
    fun GameTestState.`10 an oak shortbow strung in the gnome stronghold`() = task(Fletching::class) {
        setLevel("fletching", 20)
        give("unstrung_oak_shortbow")
        give("bow_string")
        standAt(STRONGHOLD, teleport = true)
        useOnHeld("bow_string", "unstrung_oak_shortbow", expectDialogue = true)
        idle(4)
        expectCarrying("oak_shortbow")
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`an oak shortbow outside the stronghold sets nothing`() = task(Fletching::class) {
        setLevel("fletching", 20)
        give("unstrung_oak_shortbow")
        give("bow_string")
        useOnHeld("bow_string", "unstrung_oak_shortbow", expectDialogue = true)
        idle(4)
        expectCarrying("oak_shortbow")
        expectNoBits()
    }

    @Test
    fun GameTestState.`11 a terrorbird in the enclosure`() = task(WesternEasyScript::class) {
        npcKilled("terrorbird", at = ENCLOSURE_TERRORBIRD)
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`the terrorbird outside the enclosure sets nothing`() = task(WesternEasyScript::class) {
        npcKilled("terrorbird", at = OTHER_TERRORBIRD)
        expectNoBits()
    }

    @Test
    fun GameTestState.`the elder gnome child gives western banner 1 once all easy tasks are done`() =
        task(WesternEasyScript::class) {
            // QH WesternEasy bits 1-11.
            setVarp("western_achievement_diary", 0xFFE)
            relogHere()
            talk("western_gnome_child_diary", at = ELDER_GNOME_CHILD, options = listOf("Bye!"))
            expectCarrying("western_banner_easy")
            expectCarrying("diary_easy_lamp")
            expectVarbit("western_easy_reward", 1)
            relog()
            expectVarbit("western_easy_count", 11)
            expectVarbit("western_diary_easy_complete", 1)
        }

    /** Ryan stand-in 2026-12-06: crossing the novice lander's gangplank (40+ combat). */
    @Test
    fun GameTestState.`2 crossing the novice lander gangplank`() = task(WesternEasyScript::class) {
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 60)
        locOp("pest_lander_gangplank", "Cross", near = NOVICE_GANGPLANK, radius = 3)
        idle(3)
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`the novice gangplank below 40 combat sets nothing`() = task(WesternEasyScript::class) {
        locOp("pest_lander_gangplank", "Cross", near = NOVICE_GANGPLANK, radius = 3)
        idle(3)
        expectNoBits()
    }

    /** Ryan stand-in 2026-12-06: talking to the Gnome Coach. */
    @Test
    fun GameTestState.`5 talking to the gnome coach`() = task(WesternEasyScript::class) {
        npcOp("gnome_ball_coach", "Talk-to", at = GNOME_COACH)
        idle(3)
        expectOnlyBit(5)
    }

    /** Ryan stand-in 2026-12-06: Rantz's Claim-hats after Big Chompy Bird Hunting. */
    @Test
    fun GameTestState.`6 claiming a chompy bird hat from rantz`() = task(WesternEasyScript::class) {
        setOtherQuestState(BIG_CHOMPY, BigChompy.COMPLETE)
        npcOp("rantz_post_quest", "Claim-hats", at = RANTZ)
        idle(2)
        expectCarrying("cbhat1")
        // The same claim also ticks Western Medium's 125-kill hat (bit 19), Hard's 300-kill hat (bit
        // 33) and Elite's 1,000-kill hat (bit 45), same stand-in.
        server("Western task varps == bits 6, 19, 33 and 45") { p ->
            val bits = (1L shl 6) or (1L shl 19) or (1L shl 33) or (1L shl 45)
            assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
        }
    }

    @Test
    fun GameTestState.`rantz gives 25 ogre arrows once a day after the easy tier`() = task(WesternEasyScript::class) {
        setVarp("western_achievement_diary", 0xFFE)
        npcOp("rantz_pre_quest", "Claim-arrows", at = RANTZ)
        expectCarrying("ogre_arrow", 25)
        expectVarbit("western_rantz_arrows", 1)
        // Already claimed today: no more.
        npcOp("rantz_pre_quest", "Claim-arrows", at = RANTZ)
        expectCarrying("ogre_arrow", 25)
    }

    @Test
    fun GameTestState.`rantz gives no arrows before the easy tier`() = task(WesternEasyScript::class) {
        npcOp("rantz_pre_quest", "Claim-arrows", at = RANTZ, expectDialogue = false)
        expectNotCarrying("ogre_arrow")
        expectVarbit("western_rantz_arrows", 0)
    }

    private companion object {
        /** Beside the Piscatoris copper longtails (2341,3599-3604 and 2345,3601): short grass only. */
        val LONGTAIL_STAND = CoordGrid(2343, 3600, 0)
        val LONGTAIL_SPAWN = CoordGrid(2345, 3601, 0)
        /** ironrock1 (2339,3640) of the Piscatoris mine; the tile between its three iron rocks. */
        val PISCATORIS_IRON = CoordGrid(2339, 3640, 0)
        val PISCATORIS_IRON_STAND = CoordGrid(2338, 3640, 0)
        /** South of the gnome_log_balance1 (2474,3435), the course's first obstacle. */
        val GNOME_START = CoordGrid(2474, 3437, 0)
        /** Wiki Minigame Teleport: the Pest Control arrival spot. */
        val PEST_CONTROL_LANDING = CoordGrid(2658, 2663, 0)
        /** A swamp_toad spawn in the pen north-west of the Grand Tree (0_37_54_39_60). */
        val TOAD_PEN = CoordGrid(2407, 3516, 0)
        /** A swamp_toad spawn south of the Stronghold (0_37_53_13_22): not the pen. */
        val SOUTH_TOADS = CoordGrid(2381, 3414, 0)
        /** Brimstail's spawn in his cave under the Stronghold (0_37_153_41_25). */
        val BRIMSTAIL = CoordGrid(2409, 9817, 0)
        /** By the Grand Tree, inside Quest Helper's stronghold zone. */
        val STRONGHOLD = CoordGrid(2465, 3490, 0)
        /** Terrorbird spawns: the enclosure's (0_37_53_10_37) and the one north-east of it (0_38_53_4_42). */
        val ENCLOSURE_TERRORBIRD = CoordGrid(2378, 3429, 0)
        val OTHER_TERRORBIRD = CoordGrid(2436, 3434, 0)
        /** Wiki {{Map}} of the Elder Gnome child. */
        val ELDER_GNOME_CHILD = CoordGrid(2467, 3459, 0)
        /** Quest Helper WesternEasy's Rantz tile. */
        val RANTZ = CoordGrid(2628, 2979, 0)
        /** Cache map: the novice lander's gangplank (pest_lander_gangplank), Void Knights' Outpost. */
        val NOVICE_GANGPLANK = CoordGrid(2658, 2639, 0)
        /** npcs_members_infobox.toml gnome_ball_coach (0_37_54_38_42). */
        val GNOME_COACH = CoordGrid(2406, 3498, 0)
    }
}
